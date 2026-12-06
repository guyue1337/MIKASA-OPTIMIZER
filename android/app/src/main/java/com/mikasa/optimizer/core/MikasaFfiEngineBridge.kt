package com.mikasa.optimizer.core

import android.content.Context
import com.mikasa.optimizer.core.generated.CoreInfo
import com.mikasa.optimizer.core.generated.ExportFileDto
import com.mikasa.optimizer.core.generated.ExportOptionsDto
import com.mikasa.optimizer.core.generated.FfiScanObserver
import com.mikasa.optimizer.core.generated.FinishedEventDto
import com.mikasa.optimizer.core.generated.LogEventDto
import com.mikasa.optimizer.core.generated.MikasaEngine
import com.mikasa.optimizer.core.generated.ProgressEventDto
import com.mikasa.optimizer.core.generated.ScanConfigDto
import com.mikasa.optimizer.core.generated.ScanSession
import com.mikasa.optimizer.core.generated.coreInfo
import com.mikasa.optimizer.core.generated.defaultScanConfig
import com.mikasa.optimizer.core.generated.regionForColoCode
import com.mikasa.optimizer.core.generated.scoreNode
import com.mikasa.optimizer.security.AndroidKeystoreCredentialStore
import java.util.Locale
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import org.json.JSONObject

/**
 * Real UniFFI-backed engine bridge.
 *
 * All scan, candidate, ranking, export and history data comes from the shared
 * Rust core. Android only owns platform capabilities (network probe, HTTP
 * source fetching and GitHub transport).
 */
class MikasaFfiEngineBridge private constructor(
    private val appContext: Context,
    val info: CoreInfo,
    val defaults: ScanConfigDto,
    val engine: MikasaEngine,
) : MikasaEngineBridge {

    override val isCoreReady: Boolean = info.scanExecutorWired

    override val nativeCoreStatus: NativeCoreStatus = NativeCoreStatus(
        loaded = true,
        version = info.version,
        regionOrder = info.regionOrder,
        scanExecutorWired = info.scanExecutorWired,
        detail = "原生核心已加载，扫描执行器已接线",
    )

    val scoreFormula: String = "speed*0.60 + latency*0.30 + loss*0.10"

    private val preferences =
        appContext.getSharedPreferences("mikasa_engine_bridge", Context.MODE_PRIVATE)
    private val credentials by lazy { AndroidKeystoreCredentialStore(appContext) }

    private val progressFlow = MutableStateFlow(ScanProgress())
    private val logFlow = MutableSharedFlow<ScanLogEntry>(extraBufferCapacity = 256)

    @Volatile
    private var session: ScanSession? = null

    @Volatile
    private var lastScanRunning: Boolean = false

    fun score(speedMbS: Double, latencyMs: Double, lossPct: Double): Double =
        scoreNode(speedMbS, latencyMs, lossPct, defaults.speedLimitMbS)

    fun regionForColo(colo: String): String? = regionForColoCode(colo)

    override suspend fun bootstrap(): BridgeResult<BootstrapInfo> =
        BridgeResult.Success(
            BootstrapInfo(coreVersion = info.version, schemaVersion = SCHEMA_VERSION),
        )

    override suspend fun detectNetwork(force: Boolean): BridgeResult<NetworkInfo> =
        BridgeResult.Failure(
            code = "NETWORK_DETECT_DELEGATED",
            message = "网络检测由 Android 平台层提供",
        )

    override suspend fun importText(
        text: String,
        port: Int,
        region: String?,
        source: String,
    ): BridgeResult<ImportSummary> = withContext(Dispatchers.IO) {
        guarded {
            val result = engine.importText(
                text = text,
                port = port.toUShort(),
                region = region,
                source = source,
            )
            ImportSummary(
                accepted = result.added.toInt(),
                duplicates = result.duplicates.toInt(),
                invalid = 0,
            )
        }
    }

    override suspend fun listSources(): BridgeResult<List<SourceStatus>> =
        BridgeResult.Success(sourceCatalog())

    override suspend fun refreshSource(sourceId: String): BridgeResult<Unit> =
        withContext(Dispatchers.IO) {
            val settings = currentSettings()
            val fetched = AndroidSourceFetcher.fetchSource(sourceId, settings)
                .getOrElse { error ->
                    return@withContext BridgeResult.Failure(
                        code = "SOURCE_FETCH_FAILED",
                        message = error.message ?: "来源获取失败",
                    )
                }
            val imported = guarded {
                engine.importText(
                    text = fetched.text,
                    port = settings.defaultPort.toUShort(),
                    region = fetched.region,
                    source = sourceId,
                )
            }
            when (imported) {
                is BridgeResult.Success -> {
                    preferences.edit()
                        .putLong("source_updated_$sourceId", System.currentTimeMillis())
                        .apply()
                    logFlow.tryEmit(
                        ScanLogEntry(
                            timestampEpochMs = System.currentTimeMillis(),
                            level = "success",
                            message = "${sourceLabel(sourceId)} 已同步：新增 ${imported.value.added}，重复 ${imported.value.duplicates}",
                        ),
                    )
                    BridgeResult.Success(Unit)
                }
                is BridgeResult.Failure -> imported
                is BridgeResult.Unavailable -> BridgeResult.Unavailable(imported.message)
            }
        }

    override suspend fun refreshAllSources(): BridgeResult<Unit> =
        withContext(Dispatchers.IO) {
            val settings = currentSettings()
            val batch = AndroidSourceFetcher.fetchAll(settings)
            var imported = 0
            var candidates = 0
            val failures = batch.failures.toMutableMap()
            // 全量刷新：先清空旧候选，再用本轮抓取结果整体覆盖，避免候选池无限增长。
            // 只有至少一个来源成功时才清空，全部失败时保留旧数据。
            val validResults = batch.results.filter { it.text.isNotBlank() }
            var removed = 0u
            if (validResults.isNotEmpty()) {
                removed = runCatching { engine.clearCandidates() }.getOrDefault(0u)
            }
            validResults.forEach { result ->
                runCatching {
                    val outcome = engine.importText(
                        text = result.text,
                        port = settings.defaultPort.toUShort(),
                        region = result.region,
                        source = result.sourceId,
                    )
                    imported++
                    candidates += outcome.added.toInt()
                    preferences.edit()
                        .putLong("source_updated_${result.sourceId}", System.currentTimeMillis())
                        .apply()
                }.onFailure { error ->
                    failures[result.sourceId] = error.message ?: "导入失败"
                }
            }
            if (imported == 0) {
                BridgeResult.Failure(
                    code = "SOURCE_FETCH_FAILED",
                    message = failures.entries.joinToString("；") { "${sourceLabel(it.key)}：${it.value}" }
                        .ifBlank { "没有可刷新的来源" },
                )
            } else {
                logFlow.tryEmit(
                    ScanLogEntry(
                        timestampEpochMs = System.currentTimeMillis(),
                        level = "success",
                        message = "来源同步完成：$imported 个来源，清理旧候选 $removed 条，新增 $candidates 个候选" +
                            if (failures.isEmpty()) "" else "；${failures.size} 个来源未配置或失败",
                    ),
                )
                BridgeResult.Success(Unit)
            }
        }

    override suspend fun startScan(request: ScanRequest): BridgeResult<Unit> =
        withContext(Dispatchers.IO) {
            if (lastScanRunning) {
                return@withContext BridgeResult.Failure(
                    code = "SCAN_BUSY",
                    message = "已有扫描任务正在运行",
                )
            }
            val settings = currentSettings()
            val observer = object : FfiScanObserver {
                override fun onProgress(progress: ProgressEventDto) {
                    progressFlow.value = progress.toUi()
                    lastScanRunning = progress.status == "running"
                }

                override fun onLog(event: LogEventDto) {
                    logFlow.tryEmit(
                        ScanLogEntry(
                            timestampEpochMs = event.time.toLongOrNull() ?: System.currentTimeMillis(),
                            level = event.level,
                            message = event.message,
                        ),
                    )
                }

                override fun onFinished(outcome: FinishedEventDto) {
                    lastScanRunning = false
                    val current = progressFlow.value
                    progressFlow.value = current.copy(
                        isRunning = false,
                        phase = if (outcome.status == "completed") {
                            ScanPhase.COMPLETED
                        } else {
                            ScanPhase.IDLE
                        },
                        message = outcome.message,
                        passed = outcome.count.toInt(),
                    )
                }
            }
            val config = ScanConfigDto(
                regions = if (request.regions.isEmpty()) info.regionOrder else request.regions,
                perRegionTop = request.perRegionTop.toUInt(),
                downloadTopPerRegion = settings.downloadTopPerRegion.toUInt(),
                port = request.port.toUShort(),
                concurrency = request.concurrency.toUInt(),
                latencyLimitMs = request.latencyLimitMs.toDouble(),
                speedLimitMbS = request.minDownloadMbps,
                downloadSeconds = request.downloadSeconds.toULong(),
                minDownloadBytes = MIN_DOWNLOAD_BYTES.toULong(),
                latencyRounds = LATENCY_ROUNDS.toUInt(),
                stabilityRounds = settings.stabilityRounds.coerceIn(0, 5).toUInt(),
                downloadThreads = request.downloadConcurrency.toUInt(),
                smartSupplement = true,
                maxCandidates = settings.scanBudget.toUInt(),
                sourceFilter = emptyList(),
                downloadUrl = settings.downloadUrl.ifBlank { null },
            )
            runCatching {
                session?.cancel()
                session = engine.startScan(config, observer)
                lastScanRunning = true
                progressFlow.value = ScanProgress(
                    phase = ScanPhase.TCP_PROBE,
                    message = "扫描任务已启动",
                    isRunning = true,
                )
            }.fold(
                onSuccess = { BridgeResult.Success(Unit) },
                onFailure = { error ->
                    BridgeResult.Failure(
                        code = "SCAN_START_FAILED",
                        message = error.message ?: "扫描启动失败",
                    )
                },
            )
        }

    override suspend fun pauseScan(): BridgeResult<Unit> = withContext(Dispatchers.IO) {
        runCatching { session?.pause() }.fold(
            onSuccess = { BridgeResult.Success(Unit) },
            onFailure = { BridgeResult.Failure("SCAN_PAUSE_FAILED", it.message ?: "暂停失败") },
        )
    }

    override suspend fun resumeScan(): BridgeResult<Unit> = withContext(Dispatchers.IO) {
        runCatching { session?.resume() }.fold(
            onSuccess = { BridgeResult.Success(Unit) },
            onFailure = { BridgeResult.Failure("SCAN_RESUME_FAILED", it.message ?: "继续失败") },
        )
    }

    override suspend fun cancelScan(): BridgeResult<Unit> = withContext(Dispatchers.IO) {
        runCatching { session?.cancel() }.fold(
            onSuccess = { BridgeResult.Success(Unit) },
            onFailure = { BridgeResult.Failure("SCAN_CANCEL_FAILED", it.message ?: "取消失败") },
        )
    }

    override fun observeScanProgress(): Flow<ScanProgress> = progressFlow.asStateFlow()

    override fun observeScanLogs(): Flow<ScanLogEntry> = logFlow

    override suspend fun getResults(filter: ResultFilter): BridgeResult<List<ScanResultItem>> =
        withContext(Dispatchers.IO) {
            guarded {
                val rows = engine.results()
                    .asSequence()
                    .filter { filter.region.isNullOrBlank() || it.region == filter.region }
                    .map { row ->
                        ScanResultItem(
                            ip = row.ip,
                            port = row.port.toInt(),
                            region = row.region,
                            city = row.city.ifBlank {
                                row.regionName.takeIf { name -> name != row.region }
                            },
                            colo = row.colo.ifBlank { null },
                            latencyMs = row.latencyMs.toInt(),
                            downloadMbS = row.speedMbS,
                            downloadMbps = row.speedMbps,
                            lossPercent = row.lossPct,
                            score = row.score,
                            stabilityPercent = row.stability,
                            status = row.status,
                        )
                    }
                    .sortedWith(
                        when (filter.sortBy.lowercase(Locale.US)) {
                            "latency" -> compareBy { it.latencyMs ?: Int.MAX_VALUE }
                            "speed" -> compareByDescending { it.downloadMbS ?: 0.0 }
                            else -> compareByDescending { it.score ?: 0.0 }
                        },
                    )
                    .toList()
                rows
            }
        }

    override suspend fun loadSettings(): BridgeResult<AppSettings> = withContext(Dispatchers.IO) {
        val fofaKey = credentials.get("fofa_key").orEmpty()
        val censysToken = credentials.get("censys_token").orEmpty()
        guarded {
            val json = JSONObject(engine.getSettingsJson())
            AppSettings(
                networkProfile = preferences.getString("network_profile", "自动") ?: "自动",
                ipv4Enabled = json.optBoolean("ipv4Enabled", true),
                ipv6Enabled = json.optBoolean("ipv6Enabled", true),
                proxyMode = preferences.getString("proxy_mode", "自动检测") ?: "自动检测",
                defaultPort = json.optInt("defaultPort", 443),
                concurrency = json.optInt("concurrency", 64),
                perRegionTop = json.optInt("perRegionTop", 30),
                downloadTopPerRegion = json.optInt("downloadTopPerRegion", 30),
                latencyLimitMs = json.optInt("latencyLimitMs", 1500),
                downloadSeconds = json.optInt("downloadSeconds", 10),
                stabilityRounds = json.optInt("stabilityRounds", 1),
                downloadConcurrency = json.optInt("downloadThreads", 4),
                scanBudget = json.optInt("maxCandidates", 1024),
                downloadUrl = json.optString(
                    "downloadUrl",
                    "https://speed.cloudflare.com/__down?bytes=99999999",
                ),
                officialPerCidr = json.optInt("officialPerCidr", 3),
                githubUrls = json.optString("githubUrls", ""),
                cmUrl = json.optString("cmUrl", ""),
                customUrl = json.optString("customUrl", ""),
                customText = json.optString("customText", ""),
                fofaEmail = json.optString("fofaEmail", ""),
                fofaKey = fofaKey,
                fofaMax = json.optInt("fofaMax", 500),
                censysToken = censysToken,
                censysMax = json.optInt("censysMax", 100),
                theme = preferences.getString("theme", "dark") ?: "dark",
            )
        }
    }

    override suspend fun saveSettings(settings: AppSettings): BridgeResult<AppSettings> =
        withContext(Dispatchers.IO) {
            if (settings.fofaKey.isBlank()) {
                credentials.remove("fofa_key")
            } else {
                credentials.put("fofa_key", settings.fofaKey)
            }
            if (settings.censysToken.isBlank()) {
                credentials.remove("censys_token")
            } else {
                credentials.put("censys_token", settings.censysToken)
            }
            guarded {
                val json = JSONObject(engine.getSettingsJson())
                json.put("concurrency", settings.concurrency)
                json.put("defaultPort", settings.defaultPort)
                json.put("perRegionTop", settings.perRegionTop)
                json.put("downloadTopPerRegion", settings.downloadTopPerRegion)
                json.put("latencyLimitMs", settings.latencyLimitMs)
                json.put("downloadSeconds", settings.downloadSeconds)
                json.put("stabilityRounds", settings.stabilityRounds.coerceIn(0, 5))
                json.put("downloadThreads", settings.downloadConcurrency)
                json.put("maxCandidates", settings.scanBudget)
                json.put("downloadUrl", settings.downloadUrl)
                json.put("officialPerCidr", settings.officialPerCidr)
                json.put("githubUrls", settings.githubUrls)
                json.put("cmUrl", settings.cmUrl)
                json.put("customUrl", settings.customUrl)
                json.put("customText", settings.customText)
                json.put("fofaEmail", settings.fofaEmail)
                json.put("fofaMax", settings.fofaMax)
                json.put("censysMax", settings.censysMax)
                json.put("ipv4Enabled", settings.ipv4Enabled)
                json.put("ipv6Enabled", settings.ipv6Enabled)
                engine.setSettingsJson(json.toString())
                preferences.edit()
                    .putString("network_profile", settings.networkProfile)
                    .putString("proxy_mode", settings.proxyMode)
                    .putString("theme", settings.theme)
                    .apply()
                settings
            }
        }

    override suspend fun buildExport(options: ExportOptions): BridgeResult<ExportBundle> =
        withContext(Dispatchers.IO) {
            guarded {
                val files = engine.buildExport(options.toCore())
                files.toBundle()
            }
        }

    override suspend fun buildGithubBundle(options: ExportOptions): BridgeResult<ExportBundle> =
        withContext(Dispatchers.IO) {
            guarded {
                val files = engine.buildGithubFiles(options.toCore(), splitRegions = true)
                files.toBundle()
            }
        }

    override suspend fun githubCheck(request: GithubRequest): BridgeResult<GithubCheckResult> =
        withContext(Dispatchers.IO) {
            GithubApiClient.check(
                repo = request.repository,
                branch = request.branch,
                token = request.token,
            ).fold(
                onSuccess = { check ->
                    BridgeResult.Success(
                        GithubCheckResult(
                            ok = check.ok,
                            repository = request.repository,
                            branch = request.branch,
                            defaultBranch = check.defaultBranch,
                            canWrite = check.canWrite,
                            message = check.message,
                        ),
                    )
                },
                onFailure = { error ->
                    BridgeResult.Failure(
                        code = "GITHUB_CHECK_FAILED",
                        message = error.message ?: "GitHub 校验失败",
                    )
                },
            )
        }

    override suspend fun githubUpload(
        request: GithubRequest,
        files: List<ExportFile>,
    ): BridgeResult<GithubUploadResult> = withContext(Dispatchers.IO) {
        GithubApiClient.upload(
            repo = request.repository,
            branch = request.branch,
            directory = request.directory,
            token = request.token,
            files = files,
            overwrite = request.overwrite,
        ).fold(
            onSuccess = { BridgeResult.Success(it) },
            onFailure = { error ->
                BridgeResult.Failure(
                    code = "GITHUB_UPLOAD_FAILED",
                    message = error.message ?: "GitHub 上传失败",
                )
            },
        )
    }

    override suspend fun getHistory(limit: Int): BridgeResult<List<HistoryRecord>> =
        withContext(Dispatchers.IO) {
            guarded {
                engine.history()
                    .take(limit.coerceAtLeast(1))
                    .map { row ->
                        HistoryRecord(
                            id = row.scanId,
                            startedAtEpochMs = parseEpoch(row.startedAt),
                            completedAtEpochMs = parseEpoch(row.finishedAt),
                            testedCount = row.tested.toInt(),
                            passedCount = row.passed.toInt(),
                            averageLatencyMs = row.avgLatencyMs.toInt(),
                            averageDownloadMbps = row.avgSpeedMbS,
                            regionSummary = row.regions.joinToString(" / ") { regionLabel(it) },
                        )
                    }
            }
        }

    private suspend fun currentSettings(): AppSettings =
        (loadSettings() as? BridgeResult.Success)?.value ?: AppSettings()

    private fun sourceCatalog(): List<SourceStatus> {
        val counts = runCatching {
            val json = JSONObject(engine.sourceCountsJson())
            buildMap {
                json.keys().forEach { key ->
                    put(key, json.optInt(key, 0))
                }
            }
        }.getOrDefault(emptyMap())
        val rows = listOf(
            Triple("official", "Cloudflare 官方", "官方 IP 段"),
            Triple("cm", "CM 来源", "社区 TXT"),
            Triple("github", "GitHub 社区源", "社区仓库"),
            Triple("fofa", "FOFA", "需要 API 凭据"),
            Triple("censys", "Censys", "需要 API 凭据"),
            Triple("custom", "自定义来源", "需要自定义 URL"),
        )
        return rows.map { (id, name, kind) ->
            val updated = preferences.getLong("source_updated_$id", 0L).takeIf { it > 0L }
            val configured = id in setOf("official", "cm", "github")
            SourceStatus(
                id = id,
                name = name,
                kind = kind,
                enabled = configured,
                lastUpdatedEpochMs = updated,
                candidateCount = counts[id],
                status = when {
                    !configured -> "尚未配置"
                    updated != null -> "已同步"
                    else -> "待刷新"
                },
            )
        }
    }

    private fun ProgressEventDto.toUi(): ScanProgress = ScanProgress(
        phase = when (phase.lowercase(Locale.US)) {
            "tcp" -> ScanPhase.TCP_PROBE
            "https" -> ScanPhase.HTTPS_PROBE
            "colo" -> ScanPhase.COLO_DETECT
            "latency" -> ScanPhase.LATENCY_PROBE
            "download" -> ScanPhase.DOWNLOAD_PROBE
            "finalize" -> ScanPhase.FINALIZE
            "completed" -> ScanPhase.COMPLETED
            "failed" -> ScanPhase.FAILED
            else -> ScanPhase.IDLE
        },
        completed = tested.toInt(),
        total = total.toInt(),
        passed = passed.toInt(),
        message = message,
        isRunning = status == "running",
    )

    private fun ExportOptions.toCore(): ExportOptionsDto {
        val regionKey = when (scope) {
            ExportScope.ALL_REGIONS -> "all"
            ExportScope.GLOBAL_AND_UNKNOWN -> "all"
            ExportScope.SELECTED_REGIONS -> regions.singleOrNull() ?: "all"
        }
        return ExportOptionsDto(
            format = format.name.lowercase(Locale.US),
            region = regionKey,
            perRegionLimit = topPerRegion.toUInt(),
            minSpeedMbS = minDownloadMbps,
            maxLatencyMs = maxLatencyMs.toDouble(),
            includeSpeed = includeDownload,
            includeLatency = includeLatency,
            includeCity = includeCity,
            includeColo = true,
            includeSource = false,
        )
    }

    private fun List<ExportFileDto>.toBundle(): ExportBundle {
        val mapped = map { file ->
            ExportFile(
                name = file.name,
                mimeType = if (file.name.endsWith(".csv", ignoreCase = true)) {
                    "text/csv"
                } else {
                    "text/plain"
                },
                text = file.content,
            )
        }
        return ExportBundle(
            files = mapped,
            previewText = mapped.firstOrNull()?.text?.take(PREVIEW_LIMIT).orEmpty(),
        )
    }

    private fun regionLabel(key: String): String = when (key) {
        "hk" -> "香港"
        "tw" -> "台湾"
        "jp" -> "日本"
        "sg" -> "新加坡"
        "kr" -> "韩国"
        "fr" -> "法国"
        "us" -> "美国"
        "global" -> "全球其他"
        "unknown" -> "未知地区"
        else -> key
    }

    private fun sourceLabel(id: String): String = when (id) {
        "official" -> "Cloudflare 官方"
        "cm" -> "CM 来源"
        "github" -> "GitHub 社区源"
        "fofa" -> "FOFA"
        "censys" -> "Censys"
        "custom" -> "自定义来源"
        else -> id
    }

    private fun parseEpoch(text: String): Long =
        runCatching {
            java.time.LocalDateTime.parse(
                text.replace(' ', 'T'),
                java.time.format.DateTimeFormatter.ISO_LOCAL_DATE_TIME,
            ).atZone(java.time.ZoneId.systemDefault()).toInstant().toEpochMilli()
        }.getOrDefault(System.currentTimeMillis())

    private inline fun <T> guarded(block: () -> T): BridgeResult<T> = runCatching(block).fold(
        onSuccess = { BridgeResult.Success(it) },
        onFailure = { error ->
            BridgeResult.Failure(
                code = "CORE_ERROR",
                message = error.message ?: error::class.java.simpleName,
            )
        },
    )

    companion object {
        private const val SCHEMA_VERSION = 1
        private const val MIN_DOWNLOAD_BYTES = 3 * 1024 * 1024
        private const val LATENCY_ROUNDS = 4
        private const val PREVIEW_LIMIT = 6000

        fun create(context: Context): Result<MikasaFfiEngineBridge> = runCatching {
            val info = coreInfo()
            val defaults = defaultScanConfig()
            val dataDir = context.filesDir.resolve("mikasa-core").apply { mkdirs() }
            val engine = MikasaEngine(dataDir.absolutePath)
            MikasaFfiEngineBridge(context.applicationContext, info, defaults, engine)
        }
    }
}
