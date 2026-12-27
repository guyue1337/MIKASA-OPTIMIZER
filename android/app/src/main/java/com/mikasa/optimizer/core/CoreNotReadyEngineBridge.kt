package com.mikasa.optimizer.core

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emptyFlow

/**
 * Placeholder until src-tauri exposes a UniFFI-generated Kotlin binding.
 * It intentionally returns no fabricated candidates, results or history.
 */
class CoreNotReadyEngineBridge : MikasaEngineBridge {
    override val isCoreReady: Boolean = false

    override suspend fun bootstrap(): BridgeResult<BootstrapInfo> = unavailable()

    override suspend fun detectNetwork(force: Boolean): BridgeResult<NetworkInfo> = unavailable()

    override suspend fun importText(
        text: String,
        port: Int,
        region: String?,
        source: String,
    ): BridgeResult<ImportSummary> = unavailable()

    override suspend fun listSources(): BridgeResult<List<SourceStatus>> = unavailable()

    override suspend fun refreshSource(sourceId: String): BridgeResult<Unit> = unavailable()

    override suspend fun refreshAllSources(): BridgeResult<Unit> = unavailable()

    override suspend fun startScan(request: ScanRequest): BridgeResult<Unit> = unavailable()

    override suspend fun pauseScan(): BridgeResult<Unit> = unavailable()

    override suspend fun resumeScan(): BridgeResult<Unit> = unavailable()

    override suspend fun cancelScan(): BridgeResult<Unit> = unavailable()

    override fun observeScanProgress(): Flow<ScanProgress> = emptyFlow()

    override fun observeScanLogs(): Flow<ScanLogEntry> = emptyFlow()

    override suspend fun getResults(filter: ResultFilter): BridgeResult<List<ScanResultItem>> =
        unavailable()

    override suspend fun retestResult(ip: String, port: Int): BridgeResult<RetestOutcomeResult> =
        unavailable()

    override suspend fun loadSettings(): BridgeResult<AppSettings> = unavailable()

    override suspend fun saveSettings(settings: AppSettings): BridgeResult<AppSettings> =
        unavailable()

    override suspend fun buildExport(options: ExportOptions): BridgeResult<ExportBundle> =
        unavailable()

    override suspend fun buildGithubBundle(options: ExportOptions): BridgeResult<ExportBundle> =
        unavailable()

    override suspend fun githubCheck(request: GithubRequest): BridgeResult<GithubCheckResult> =
        unavailable()

    override suspend fun githubUpload(
        request: GithubRequest,
        files: List<ExportFile>,
    ): BridgeResult<GithubUploadResult> = unavailable()

    override suspend fun getHistory(limit: Int): BridgeResult<List<HistoryRecord>> = unavailable()

    private fun <T> unavailable(): BridgeResult<T> = BridgeResult.Unavailable()
}
