package com.mikasa.optimizer.core

import kotlinx.coroutines.flow.Flow

interface MikasaEngineBridge {
    val isCoreReady: Boolean

    val nativeCoreStatus: NativeCoreStatus
        get() = NativeCoreStatus(detail = CORE_NOT_READY_MESSAGE)

    val regionCatalog: List<RegionOptionItem>
        get() = emptyList()

    val preferredRegions: List<String>
        get() = nativeCoreStatus.regionOrder

    fun regionLabel(key: String): String =
        RegionCatalogSupport.label(regionCatalog, key)

    fun regionSortPosition(key: String): Int =
        RegionCatalogSupport.sortPosition(regionCatalog, key)

    val nativeCoreLoaded: Boolean
        get() = nativeCoreStatus.loaded

    val coreStatusLabel: String
        get() = when {
            isCoreReady -> "核心已连接"
            nativeCoreLoaded -> "原生核心已加载"
            else -> "核心待接入"
        }

    suspend fun bootstrap(): BridgeResult<BootstrapInfo>

    suspend fun detectNetwork(force: Boolean = false): BridgeResult<NetworkInfo>

    suspend fun importText(
        text: String,
        port: Int,
        region: String? = null,
        source: String = "manual",
    ): BridgeResult<ImportSummary>

    suspend fun listSources(): BridgeResult<List<SourceStatus>>

    suspend fun refreshSource(sourceId: String): BridgeResult<Unit>

    suspend fun refreshAllSources(): BridgeResult<Unit>

    suspend fun startScan(request: ScanRequest): BridgeResult<Unit>

    suspend fun pauseScan(): BridgeResult<Unit>

    suspend fun resumeScan(): BridgeResult<Unit>

    suspend fun cancelScan(): BridgeResult<Unit>

    fun observeScanProgress(): Flow<ScanProgress>

    fun observeScanLogs(): Flow<ScanLogEntry>

    suspend fun getResults(filter: ResultFilter): BridgeResult<List<ScanResultItem>>

    suspend fun retestResult(ip: String, port: Int): BridgeResult<RetestOutcomeResult>

    suspend fun loadSettings(): BridgeResult<AppSettings>

    suspend fun saveSettings(settings: AppSettings): BridgeResult<AppSettings>

    suspend fun buildExport(options: ExportOptions): BridgeResult<ExportBundle>

    suspend fun buildGithubBundle(options: ExportOptions): BridgeResult<ExportBundle>

    suspend fun githubCheck(request: GithubRequest): BridgeResult<GithubCheckResult>

    suspend fun githubUpload(
        request: GithubRequest,
        files: List<ExportFile>,
    ): BridgeResult<GithubUploadResult>

    suspend fun getHistory(limit: Int = 100): BridgeResult<List<HistoryRecord>>
}
