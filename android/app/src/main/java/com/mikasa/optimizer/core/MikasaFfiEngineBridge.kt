package com.mikasa.optimizer.core

import android.content.Context
import com.mikasa.optimizer.core.generated.CoreInfo
import com.mikasa.optimizer.core.generated.ExportFileDto
import com.mikasa.optimizer.core.generated.ExportOptionsDto
import com.mikasa.optimizer.core.generated.FfiException
import com.mikasa.optimizer.core.generated.FfiScanObserver
import com.mikasa.optimizer.core.generated.FinishedEventDto
import com.mikasa.optimizer.core.generated.LogEventDto
import com.mikasa.optimizer.core.generated.MikasaEngine
import com.mikasa.optimizer.core.generated.ProgressEventDto
import com.mikasa.optimizer.core.generated.ScanConfigDto
import com.mikasa.optimizer.core.generated.ScanResultDto
import com.mikasa.optimizer.core.generated.ScanSession
import com.mikasa.optimizer.core.generated.coreInfo
import com.mikasa.optimizer.core.generated.defaultScanConfig
import com.mikasa.optimizer.core.generated.regionCatalog as nativeRegionCatalog
import com.mikasa.optimizer.core.generated.regionForColoCode
import com.mikasa.optimizer.core.generated.scoreNode
import com.mikasa.optimizer.security.AndroidKeystoreCredentialStore
import com.mikasa.optimizer.security.CredentialKeys
import java.util.Locale
import java.util.concurrent.atomic.AtomicLong
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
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

    override val regionCatalog: List<RegionOptionItem> =
        RegionCatalogSupport.parse(nativeRegionCatalog())

    override val preferredRegions: List<String> = info.regionOrder

    val scoreFormula: String = "speed*0.60 + latency*0.30 + loss*0.10"

    private val preferences =
        appContext.getSharedPreferences("mikasa_engine_bridge", Context.MODE_PRIVATE)
    private val credentials by lazy { AndroidKeystoreCredentialStore(appContext) }

    private val progressFlow = MutableStateFlow(ScanProgress())
    private val logFlow = MutableSharedFlow<ScanLogEntry>(extraBufferCapacity = 256)
    private val scanLock = Any()
    private val scanGeneration = AtomicLong(0L)

    @Volatile
    private var session: ScanSession? = null

    @Volatile
    private var lastScanRunning: Boolean = false

    @Volatile
    private var retestRunning: Boolean = false

    @Volatile
    private var activeScanId: String? = null

    @Volatile
    private var terminalScanId: String? = null

    @Volatile
    private var pausedRequested: Boolean = false

    @Volatile
    private var cancelRequested: Boolean = false

    fun score(speedMbS: Double, latencyMs: Double, lossPct: Double): Double =
        scoreNode(speedMbS, latencyMs, lossPct, defaults.speedLimitMbS)

    fun regionForColo(colo: String): String? = regionForColoCode(colo)

    private fun ScanResultDto.toUiResult(
        rounds: List<TestRoundItem> = emptyList(),
    ): ScanResultItem = ScanResultItem(
        ip = ip,
        port = port.toInt(),
        region = region,
        regionName = regionName,
        city = city.ifBlank { regionName.takeIf { name -> name != region } },
        colo = colo.ifBlank { null },
        latencyMs = latencyMs.toInt(),
        downloadMbS = speedMbS,
        downloadMbps = speedMbps,
        lossPercent = lossPct,
        score = score,
        stabilityPercent = stability,
        status = status,
        testedAt = testedAt.ifBlank { null },
        downloadStability = downloadStability,
        retestedAt = retestedAt.ifBlank { null },
        previousSpeedMbS = previousSpeedMbS,
        speedDeltaPct = speedDeltaPct,
        retestStatus = retestStatus.ifBlank { null },
        retestCount = retestCount.toInt(),
        rounds = rounds,
    )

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
            val claimed = synchronized(scanLock) {
                if (lastScanRunning || retestRunning) {
                    false
                } else {
                    lastScanRunning = true
                    true
                }
            }
            if (!claimed) {
                return@withContext BridgeResult.Failure(
                    code = "SCAN_BUSY",
                    message = "已有扫描或复测任务正在运行，请等待结束后再试",
                )
            }
            val generation = scanGeneration.incrementAndGet()
            val previousProgress = progressFlow.value
            val previousSession = synchronized(scanLock) {
                val old = session
                session = null
                activeScanId = null
                terminalScanId = null
                pausedRequested = false
                cancelRequested = false
                old
            }
            runCatching {
                previousSession?.cancel()
                val settings = currentSettings()
                val observer = object : FfiScanObserver {
                    override fun onProgress(progress: ProgressEventDto) {
                        if (generation != scanGeneration.get()) return
                        val normalized = progress.status.lowercase(Locale.US)
                        synchronized(scanLock) {
                            if (generation != scanGeneration.get()) return
                            val currentActive = activeScanId
                            if (terminalScanId == progress.scanId ||
                                (currentActive != null && progress.scanId != currentActive)
                            ) {
                                return
                            }
                            val currentProgress = progressFlow.value
                            if (normalized in ACTIVE_SCAN_STATUSES &&
                                !currentProgress.isRunning &&
                                isTerminalPhase(currentProgress.phase)
                            ) {
                                return
                            }
                            if (normalized !in ACTIVE_SCAN_STATUSES) {
                                lastScanRunning = false
                            }
                            val mapped = progress.toUi(
                                pausedRequested && normalized == STATUS_RUNNING,
                            )
                            progressFlow.value = if (cancelRequested && normalized in ACTIVE_SCAN_STATUSES) {
                                mapped.copy(
                                    isRunning = true,
                                    isPaused = false,
                                    message = "正在取消扫描…",
                                )
                            } else {
                                mapped
                            }
                        }
                    }

                    override fun onLog(event: LogEventDto) {
                        if (generation != scanGeneration.get()) return
                        val currentActive = activeScanId
                        if (terminalScanId == event.scanId ||
                            (currentActive != null && event.scanId != currentActive)
                        ) {
                            return
                        }
                        logFlow.tryEmit(
                            ScanLogEntry(
                                timestampEpochMs = event.time.toLongOrNull() ?: System.currentTimeMillis(),
                                level = event.level,
                                message = event.message,
                            ),
                        )
                    }

                    override fun onFinished(outcome: FinishedEventDto) {
                        if (generation != scanGeneration.get()) return
                        val finalPhase = phaseForFinalStatus(outcome.status)
                        synchronized(scanLock) {
                            if (generation != scanGeneration.get()) return
                            val currentActive = activeScanId
                            if (terminalScanId == outcome.scanId ||
                                (currentActive != null && outcome.scanId != currentActive)
                            ) {
                                return
                            }
                            terminalScanId = outcome.scanId
                            lastScanRunning = false
                            pausedRequested = false
                            cancelRequested = false
                            session = null
                            activeScanId = null
                            progressFlow.update { current ->
                                val completed = when (finalPhase) {
                                    ScanPhase.COMPLETED -> maxOf(current.completed, current.total)
                                    else -> current.completed
                                }
                                current.copy(
                                    isRunning = false,
                                    isPaused = false,
                                    phase = finalPhase,
                                    completed = completed,
                                    message = outcome.message.ifBlank { current.message },
                                    passed = if (finalPhase == ScanPhase.COMPLETED) {
                                        outcome.count.toInt()
                                    } else {
                                        current.passed
                                    },
                                )
                            }
                        }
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
                    latencyRounds = settings.latencyRounds.coerceIn(1, 10).toUInt(),
                    stabilityRounds = settings.stabilityRounds.coerceIn(0, 5).toUInt(),
                    downloadThreads = request.downloadConcurrency.toUInt(),
                    smartSupplement = request.smartSupplement,
                    maxCandidates = settings.scanBudget.toUInt(),
                    sourceFilter = emptyList(),
                    downloadUrl = settings.downloadUrl.ifBlank { null },
                )
                progressFlow.value = ScanProgress(
                    phase = ScanPhase.TCP_PROBE,
                    message = "扫描任务已启动",
                    isRunning = true,
                )
                val startedSession = engine.startScan(config, observer)
                val scanId = startedSession.scanId()
                synchronized(scanLock) {
                    if (generation == scanGeneration.get()) {
                        activeScanId = scanId
                        if (terminalScanId == scanId) {
                            session = null
                            lastScanRunning = false
                        } else {
                            session = startedSession
                            lastScanRunning = true
                        }
                    } else {
                        runCatching { startedSession.cancel() }
                    }
                }
            }.fold(
                onSuccess = { BridgeResult.Success(Unit) },
                onFailure = { error ->
                    scanGeneration.incrementAndGet()
                    synchronized(scanLock) {
                        lastScanRunning = false
                        pausedRequested = false
                        cancelRequested = false
                        session = null
                        activeScanId = null
                        terminalScanId = null
                    }
                    progressFlow.value = previousProgress.copy(
                        isRunning = false,
                        isPaused = false,
                    )
                    BridgeResult.Failure(
                        code = "SCAN_START_FAILED",
                        message = coreErrorMessage(error, "扫描启动失败"),
                    )
                },
            )
        }

    override suspend fun pauseScan(): BridgeResult<Unit> = withContext(Dispatchers.IO) {
        val current: ScanSession
        val alreadyPaused: Boolean
        synchronized(scanLock) {
            current = session ?: return@withContext BridgeResult.Failure(
                code = "SCAN_NOT_RUNNING",
                message = "当前没有正在运行的扫描任务",
            )
            if (!lastScanRunning || terminalScanId != null) {
                return@withContext BridgeResult.Failure(
                    code = "SCAN_NOT_RUNNING",
                    message = "当前没有正在运行的扫描任务",
                )
            }
            alreadyPaused = pausedRequested
        }
        if (alreadyPaused) {
            progressFlow.update { progress ->
                if (progress.isRunning && !progress.isPaused) {
                    progress.copy(isPaused = true)
                } else {
                    progress
                }
            }
            return@withContext BridgeResult.Success(Unit)
        }
        runCatching {
            current.pause()
        }.fold(
            onSuccess = {
                synchronized(scanLock) {
                    pausedRequested = true
                }
                progressFlow.update { progress ->
                    if (progress.isRunning && !isTerminalPhase(progress.phase)) {
                        progress.copy(
                            isRunning = true,
                            isPaused = true,
                            message = "扫描已暂停，点击「继续」恢复",
                        )
                    } else {
                        progress
                    }
                }
                BridgeResult.Success(Unit)
            },
            onFailure = {
                BridgeResult.Failure(
                    "SCAN_PAUSE_FAILED",
                    coreErrorMessage(it, "暂停失败"),
                )
            },
        )
    }

    override suspend fun resumeScan(): BridgeResult<Unit> = withContext(Dispatchers.IO) {
        val current: ScanSession
        val wasPaused: Boolean
        synchronized(scanLock) {
            current = session ?: return@withContext BridgeResult.Failure(
                code = "SCAN_NOT_RUNNING",
                message = "当前没有可继续的扫描任务",
            )
            if (!lastScanRunning || terminalScanId != null) {
                return@withContext BridgeResult.Failure(
                    code = "SCAN_NOT_RUNNING",
                    message = "当前没有可继续的扫描任务",
                )
            }
            wasPaused = pausedRequested
        }
        if (!wasPaused) {
            return@withContext BridgeResult.Success(Unit)
        }
        runCatching {
            current.resume()
        }.fold(
            onSuccess = {
                synchronized(scanLock) {
                    pausedRequested = false
                }
                progressFlow.update { progress ->
                    if (progress.isRunning && !isTerminalPhase(progress.phase)) {
                        progress.copy(
                            isPaused = false,
                            isRunning = true,
                            message = "扫描已继续",
                        )
                    } else {
                        progress
                    }
                }
                BridgeResult.Success(Unit)
            },
            onFailure = {
                BridgeResult.Failure(
                    "SCAN_RESUME_FAILED",
                    coreErrorMessage(it, "继续失败"),
                )
            },
        )
    }

    override suspend fun cancelScan(): BridgeResult<Unit> = withContext(Dispatchers.IO) {
        val current: ScanSession
        val alreadyCancelling: Boolean
        synchronized(scanLock) {
            current = session ?: return@withContext BridgeResult.Failure(
                code = "SCAN_NOT_RUNNING",
                message = "当前没有正在运行的扫描任务",
            )
            if (!lastScanRunning || terminalScanId != null) {
                return@withContext BridgeResult.Failure(
                    code = "SCAN_NOT_RUNNING",
                    message = "当前没有正在运行的扫描任务",
                )
            }
            alreadyCancelling = cancelRequested
        }
        if (alreadyCancelling) {
            return@withContext BridgeResult.Success(Unit)
        }
        runCatching {
            current.cancel()
        }.fold(
            onSuccess = {
                synchronized(scanLock) {
                    pausedRequested = false
                    cancelRequested = true
                }
                progressFlow.update { progress ->
                    if (progress.isRunning && !isTerminalPhase(progress.phase)) {
                        progress.copy(
                            isRunning = true,
                            isPaused = false,
                            message = "正在取消扫描…",
                        )
                    } else {
                        progress
                    }
                }
                BridgeResult.Success(Unit)
            },
            onFailure = {
                BridgeResult.Failure(
                    "SCAN_CANCEL_FAILED",
                    coreErrorMessage(it, "取消失败"),
                )
            },
        )
    }

    override fun observeScanProgress(): Flow<ScanProgress> = progressFlow.asStateFlow()

    override fun observeScanLogs(): Flow<ScanLogEntry> = logFlow

    override suspend fun getResults(filter: ResultFilter): BridgeResult<List<ScanResultItem>> =
        withContext(Dispatchers.IO) {
            guarded {
                val preferred = preferredRegions
                    .map { key -> key.trim().lowercase(Locale.US) }
                    .toSet()
                val selectedRegion = filter.region?.trim()?.lowercase(Locale.US).orEmpty()
                val metricComparator: Comparator<ScanResultItem> =
                    when (filter.sortBy.lowercase(Locale.US)) {
                        "latency" -> compareBy { it.latencyMs ?: Int.MAX_VALUE }
                        "speed" -> compareByDescending<ScanResultItem> { it.downloadMbS ?: -1.0 }
                            .thenByDescending { it.score ?: 0.0 }
                        "loss" -> compareBy { it.lossPercent ?: Double.MAX_VALUE }
                        else -> compareByDescending { it.score ?: 0.0 }
                    }
                val rows = engine.results()
                    .asSequence()
                    .filter { row ->
                        val key = row.region.trim().lowercase(Locale.US)
                        when (selectedRegion) {
                            "", "all" -> true
                            "global" -> key != "unknown" && key !in preferred
                            "unknown" -> key == "unknown" || key.isBlank()
                            else -> key == selectedRegion
                        }
                    }
                    .map { row -> row.toUiResult() }
                    .sortedWith(
                        compareBy<ScanResultItem> {
                            if (it.status.equals("passed", ignoreCase = true)) 0 else 1
                        }.then(metricComparator),
                    )
                    .toList()
                rows
            }
        }

    override suspend fun retestResult(
        ip: String,
        port: Int,
    ): BridgeResult<RetestOutcomeResult> = withContext(Dispatchers.IO) {
        if (port !in 1..65535) {
            return@withContext BridgeResult.Failure(
                code = "PORT_INVALID",
                message = "端口必须在 1–65535 之间",
            )
        }
        val claimed = synchronized(scanLock) {
            if (lastScanRunning || retestRunning || progressFlow.value.isRunning) {
                false
            } else {
                retestRunning = true
                true
            }
        }
        if (!claimed) {
            return@withContext BridgeResult.Failure(
                code = "SCAN_RUNNING",
                message = "扫描或复测任务正在运行，请等待结束后再执行复测，避免带宽竞争影响测速结果",
            )
        }
        try {
            guarded {
                val outcome = engine.retestResult(ip, port.toUShort())
                val rounds = outcome.rounds.map { round ->
                    TestRoundItem(
                        phase = round.phase,
                        round = round.round.toInt(),
                        latencyMs = round.latencyMs,
                        speedMbS = round.speedMbS,
                        ok = round.ok,
                        message = round.message,
                    )
                }
                RetestOutcomeResult(
                    ok = outcome.ok,
                    message = outcome.message,
                    result = outcome.result?.toUiResult(rounds),
                    rounds = rounds,
                )
            }
        } finally {
            synchronized(scanLock) {
                retestRunning = false
            }
        }
    }

    override suspend fun loadSettings(): BridgeResult<AppSettings> = withContext(Dispatchers.IO) {
        val fofaKey = runCatching { credentials.get(CredentialKeys.FOFA_API_KEY) }.getOrNull().orEmpty()
        val censysToken = runCatching { credentials.get(CredentialKeys.CENSYS_API_KEY) }.getOrNull().orEmpty()
        guarded {
            val json = JSONObject(engine.getSettingsJson())
            val androidPrefs = androidSettingsPrefs()
            AppSettings(
                networkProfile = preferences.getString("network_profile", "自动") ?: "自动",
                ipv4Enabled = androidPrefs.optBoolean(
                    "ipv4Enabled",
                    json.optBoolean("ipv4Enabled", true),
                ),
                ipv6Enabled = androidPrefs.optBoolean(
                    "ipv6Enabled",
                    json.optBoolean("ipv6Enabled", true),
                ),
                proxyMode = preferences.getString("proxy_mode", "自动检测") ?: "自动检测",
                defaultPort = json.optInt("defaultPort", 443),
                concurrency = json.optInt("concurrency", 64),
                perRegionTop = json.optInt("perRegionTop", 20),
                downloadTopPerRegion = json.optInt("downloadTopPerRegion", 30),
                latencyLimitMs = json.optInt("latencyLimitMs", 1500),
                downloadSeconds = json.optInt("downloadSeconds", 10),
                latencyRounds = json.optInt("latencyRounds", 4).coerceIn(1, 10),
                stabilityRounds = json.optInt("stabilityRounds", 1),
                downloadConcurrency = json.optInt("downloadThreads", 4),
                scanBudget = json.optInt("maxCandidates", 1024),
                downloadUrl = json.optString(
                    "downloadUrl",
                    "https://speed.cloudflare.com/__down?bytes=99999999",
                ),
                officialPerCidr = androidPrefs.optInt("officialPerCidr", 3),
                githubUrls = androidPrefs.optString("githubUrls", ""),
                cmUrl = androidPrefs.optString("cmUrl", ""),
                customUrl = androidPrefs.optString("customUrl", ""),
                customText = androidPrefs.optString("customText", ""),
                fofaEmail = json.optString("fofaEmail", ""),
                fofaKey = fofaKey,
                fofaMax = androidPrefs.optInt("fofaMax", 500),
                censysToken = censysToken,
                censysMax = androidPrefs.optInt("censysMax", 100),
                theme = preferences.getString("theme", "dark") ?: "dark",
            )
        }
    }

    override suspend fun saveSettings(settings: AppSettings): BridgeResult<AppSettings> =
        withContext(Dispatchers.IO) {
            validateEditableSettings(settings)?.let { detail ->
                return@withContext BridgeResult.Failure(
                    code = "SETTINGS_INVALID",
                    message = detail,
                )
            }
            guarded {
                val json = JSONObject(engine.getSettingsJson())
                json.put("concurrency", settings.concurrency)
                json.put("defaultPort", settings.defaultPort)
                json.put("perRegionTop", settings.perRegionTop)
                json.put("downloadTopPerRegion", settings.downloadTopPerRegion)
                json.put("latencyLimitMs", settings.latencyLimitMs)
                json.put("downloadSeconds", settings.downloadSeconds)
                json.put("latencyRounds", settings.latencyRounds)
                json.put("stabilityRounds", settings.stabilityRounds)
                json.put("downloadThreads", settings.downloadConcurrency)
                json.put("maxCandidates", settings.scanBudget)
                json.put("downloadUrl", settings.downloadUrl)
                json.put("fofaEmail", settings.fofaEmail)
                val savedJson = JSONObject(engine.setSettingsJson(json.toString()))
                if (settings.fofaKey.isBlank()) {
                    credentials.remove(CredentialKeys.FOFA_API_KEY)
                } else {
                    credentials.put(CredentialKeys.FOFA_API_KEY, settings.fofaKey)
                }
                if (settings.censysToken.isBlank()) {
                    credentials.remove(CredentialKeys.CENSYS_API_KEY)
                } else {
                    credentials.put(CredentialKeys.CENSYS_API_KEY, settings.censysToken)
                }
                val androidPrefs = JSONObject()
                androidPrefs.put("ipv4Enabled", settings.ipv4Enabled)
                androidPrefs.put("ipv6Enabled", settings.ipv6Enabled)
                androidPrefs.put("officialPerCidr", settings.officialPerCidr)
                androidPrefs.put("githubUrls", settings.githubUrls)
                androidPrefs.put("cmUrl", settings.cmUrl)
                androidPrefs.put("customUrl", settings.customUrl)
                androidPrefs.put("customText", settings.customText)
                androidPrefs.put("fofaMax", settings.fofaMax)
                androidPrefs.put("censysMax", settings.censysMax)
                preferences.edit()
                    .putString("network_profile", settings.networkProfile)
                    .putString("proxy_mode", settings.proxyMode)
                    .putString("theme", settings.theme)
                    .putString(KEY_ANDROID_SETTINGS, androidPrefs.toString())
                    .apply()
                settings.copy(
                    defaultPort = savedJson.optInt("defaultPort", settings.defaultPort),
                    concurrency = savedJson.optInt("concurrency", settings.concurrency),
                    perRegionTop = savedJson.optInt("perRegionTop", settings.perRegionTop),
                    downloadTopPerRegion = savedJson.optInt(
                        "downloadTopPerRegion",
                        settings.downloadTopPerRegion,
                    ),
                    latencyLimitMs = savedJson.optInt("latencyLimitMs", settings.latencyLimitMs),
                    downloadSeconds = savedJson.optInt("downloadSeconds", settings.downloadSeconds),
                    latencyRounds = savedJson.optInt("latencyRounds", settings.latencyRounds),
                    stabilityRounds = savedJson.optInt("stabilityRounds", settings.stabilityRounds),
                    downloadConcurrency = savedJson.optInt(
                        "downloadThreads",
                        settings.downloadConcurrency,
                    ),
                    scanBudget = savedJson.optInt("maxCandidates", settings.scanBudget),
                    downloadUrl = savedJson.optString("downloadUrl", settings.downloadUrl),
                    fofaEmail = savedJson.optString("fofaEmail", settings.fofaEmail),
                )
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

    private fun androidSettingsPrefs(): JSONObject =
        runCatching {
            JSONObject(preferences.getString(KEY_ANDROID_SETTINGS, "{}") ?: "{}")
        }.getOrDefault(JSONObject())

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
            val configured = id in BUILT_IN_SOURCE_IDS
            SourceStatus(
                id = id,
                name = name,
                kind = kind,
                enabled = configured,
                lastUpdatedEpochMs = updated,
                candidateCount = counts[id],
                status = when {
                    !configured -> "Android 端暂未接入"
                    updated != null -> "已同步"
                    else -> "待刷新"
                },
            )
        }
    }

    private fun ProgressEventDto.toUi(paused: Boolean = false): ScanProgress {
        val normalizedStatus = status.lowercase(Locale.US)
        val mappedPhase = phaseForFinalStatus(normalizedStatus).takeIf {
            it != ScanPhase.IDLE
        } ?: when (phase.lowercase(Locale.US)) {
            "tcp" -> ScanPhase.TCP_PROBE
            "https" -> ScanPhase.HTTPS_PROBE
            "colo" -> ScanPhase.COLO_DETECT
            "latency" -> ScanPhase.LATENCY_PROBE
            "download" -> ScanPhase.DOWNLOAD_PROBE
            "stability" -> ScanPhase.STABILITY_PROBE
            "finalize" -> ScanPhase.FINALIZE
            "completed" -> ScanPhase.COMPLETED
            "failed" -> ScanPhase.FAILED
            "cancelled", "canceled" -> ScanPhase.CANCELLED
            else -> ScanPhase.IDLE
        }
        val active = normalizedStatus == STATUS_RUNNING || normalizedStatus == STATUS_PAUSED
        return ScanProgress(
            phase = mappedPhase,
            completed = tested.toInt(),
            total = total.toInt(),
            passed = passed.toInt(),
            message = message,
            isRunning = active,
            isPaused = active &&
                (normalizedStatus == STATUS_PAUSED || (paused && normalizedStatus == STATUS_RUNNING)),
        )
    }

    private fun validateEditableSettings(settings: AppSettings): String? = when {
        settings.downloadSeconds !in 2..60 -> "下载测速时长必须在 2-60 秒之间"
        settings.latencyRounds !in 1..10 -> "真连接延迟轮数必须在 1-10 之间"
        settings.stabilityRounds !in 0..5 -> "稳定性复测轮数必须在 0-5 之间"
        else -> null
    }

    private fun phaseForFinalStatus(rawStatus: String): ScanPhase =
        when (rawStatus.lowercase(Locale.US)) {
            STATUS_COMPLETED -> ScanPhase.COMPLETED
            "cancelled", "canceled" -> ScanPhase.CANCELLED
            "failed" -> ScanPhase.FAILED
            else -> ScanPhase.IDLE
        }

    private fun isTerminalPhase(phase: ScanPhase): Boolean =
        phase == ScanPhase.COMPLETED ||
            phase == ScanPhase.FAILED ||
            phase == ScanPhase.CANCELLED

    private fun ExportOptions.toCore(): ExportOptionsDto {
        val regionKey = when (scope) {
            ExportScope.ALL_REGIONS -> "all"
            ExportScope.GLOBAL_REGIONS -> "global"
            ExportScope.UNKNOWN_REGIONS -> "unknown"
            ExportScope.SELECTED_REGIONS -> regions
                .firstOrNull()
                ?.trim()
                ?.lowercase(Locale.US)
                ?.takeIf { it.isNotEmpty() }
                ?: "all"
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

    private fun coreErrorMessage(error: Throwable, fallback: String): String = when (error) {
        is FfiException.Validation -> error.detail
        is FfiException.NotFound -> error.detail
        is FfiException.NotImplemented -> error.detail
        is FfiException.Internal -> error.detail
        else -> error.message?.takeIf { it.isNotBlank() } ?: fallback
    }

    private inline fun <T> guarded(block: () -> T): BridgeResult<T> = runCatching(block).fold(
        onSuccess = { BridgeResult.Success(it) },
        onFailure = { error ->
            BridgeResult.Failure(
                code = "CORE_ERROR",
                message = coreErrorMessage(error, error::class.java.simpleName),
            )
        },
    )

    companion object {
        private const val SCHEMA_VERSION = 1
        private const val MIN_DOWNLOAD_BYTES = 3 * 1024 * 1024
        private const val PREVIEW_LIMIT = 6000
        private const val KEY_ANDROID_SETTINGS = "android_ui_settings_json"
        private const val STATUS_RUNNING = "running"
        private const val STATUS_PAUSED = "paused"
        private const val STATUS_COMPLETED = "completed"
        private val ACTIVE_SCAN_STATUSES = setOf(STATUS_RUNNING, STATUS_PAUSED)
        private val BUILT_IN_SOURCE_IDS = setOf("official", "cm", "github")

        fun create(context: Context): Result<MikasaFfiEngineBridge> = runCatching {
            val info = coreInfo()
            val defaults = defaultScanConfig()
            val dataDir = context.filesDir.resolve("mikasa-core").apply { mkdirs() }
            val engine = MikasaEngine(dataDir.absolutePath)
            MikasaFfiEngineBridge(context.applicationContext, info, defaults, engine)
        }
    }
}
