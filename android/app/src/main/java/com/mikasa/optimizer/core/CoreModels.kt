package com.mikasa.optimizer.core

enum class ScanPhase {
    IDLE,
    TCP_PROBE,
    HTTPS_PROBE,
    COLO_DETECT,
    LATENCY_PROBE,
    DOWNLOAD_PROBE,
    STABILITY_PROBE,
    FINALIZE,
    COMPLETED,
    FAILED,
    CANCELLED,
}

data class BootstrapInfo(
    val coreVersion: String,
    val schemaVersion: Int,
)

/**
 * Real native-core state reported by the UniFFI boundary.
 * [loaded] only becomes true after libmikasa_ffi.so was loaded and `coreInfo()` answered.
 * [scanExecutorWired] is the authoritative flag for whether a scan can actually run.
 */
data class NativeCoreStatus(
    val loaded: Boolean = false,
    val version: String? = null,
    val regionOrder: List<String> = emptyList(),
    val scanExecutorWired: Boolean = false,
    val detail: String? = null,
)

data class NetworkInfo(
    val provider: String? = null,
    val region: String? = null,
    val publicIp: String? = null,
    val proxyDetected: Boolean = false,
)

data class ImportSummary(
    val accepted: Int,
    val duplicates: Int,
    val invalid: Int,
)

data class SourceStatus(
    val id: String,
    val name: String,
    val kind: String,
    val enabled: Boolean,
    val lastUpdatedEpochMs: Long? = null,
    val candidateCount: Int? = null,
    val status: String,
)

data class ScanRequest(
    val regions: List<String>,
    val port: Int = 443,
    val concurrency: Int = 64,
    val perRegionTop: Int = 30,
    val latencyLimitMs: Int = 1500,
    val stabilityRounds: Int = 1,
    val downloadSeconds: Int = 10,
    val downloadConcurrency: Int = 4,
    val minDownloadMbps: Double = 1.0,
    val smartSupplement: Boolean = true,
)

data class ScanProgress(
    val phase: ScanPhase = ScanPhase.IDLE,
    val completed: Int = 0,
    val total: Int = 0,
    val passed: Int = 0,
    val currentRegion: String? = null,
    val message: String = "",
    val isRunning: Boolean = false,
    val isPaused: Boolean = false,
)

data class ScanLogEntry(
    val timestampEpochMs: Long,
    val level: String,
    val message: String,
)

data class ScanResultItem(
    val ip: String,
    val port: Int,
    val region: String,
    val regionName: String = region,
    val city: String? = null,
    val colo: String? = null,
    val latencyMs: Int? = null,
    val downloadMbS: Double? = null,
    val downloadMbps: Double? = null,
    val lossPercent: Double? = null,
    val score: Double? = null,
    val stabilityPercent: Double? = null,
    val status: String,
    val testedAt: String? = null,
    val downloadStability: Double? = null,
    val retestedAt: String? = null,
    val previousSpeedMbS: Double? = null,
    val speedDeltaPct: Double? = null,
    val retestStatus: String? = null,
    val retestCount: Int = 0,
    val rounds: List<TestRoundItem> = emptyList(),
)

data class TestRoundItem(
    val phase: String,
    val round: Int,
    val latencyMs: Double? = null,
    val speedMbS: Double? = null,
    val ok: Boolean,
    val message: String,
)

data class RetestOutcomeResult(
    val ok: Boolean,
    val message: String,
    val result: ScanResultItem? = null,
    val rounds: List<TestRoundItem> = emptyList(),
)

data class ResultFilter(
    val region: String? = null,
    val sortBy: String = "score",
    val descending: Boolean = true,
)

data class AppSettings(
    val networkProfile: String = "自动",
    val ipv4Enabled: Boolean = true,
    val ipv6Enabled: Boolean = true,
    val proxyMode: String = "自动检测",
    val defaultPort: Int = 443,
    val concurrency: Int = 64,
    val perRegionTop: Int = 20,
    val downloadTopPerRegion: Int = 30,
    val latencyLimitMs: Int = 1500,
    val downloadSeconds: Int = 10,
    val latencyRounds: Int = 4,
    val stabilityRounds: Int = 1,
    val downloadConcurrency: Int = 4,
    val scanBudget: Int = 1024,
    val downloadUrl: String = "https://speed.cloudflare.com/__down?bytes=99999999",
    val officialPerCidr: Int = 3,
    val githubUrls: String = "",
    val cmUrl: String = "",
    val customUrl: String = "",
    val customText: String = "",
    val fofaEmail: String = "",
    val fofaKey: String = "",
    val fofaMax: Int = 500,
    val censysToken: String = "",
    val censysMax: Int = 100,
    val theme: String = "dark",
)

enum class ExportFormat {
    TXT,
    CSV,
}

enum class ExportScope {
    SELECTED_REGIONS,
    ALL_REGIONS,
    GLOBAL_REGIONS,
    UNKNOWN_REGIONS,
}

data class ExportOptions(
    val format: ExportFormat = ExportFormat.TXT,
    val scope: ExportScope = ExportScope.SELECTED_REGIONS,
    val regions: List<String> = emptyList(),
    val minDownloadMbps: Double = 0.0,
    val maxLatencyMs: Int = 0,
    val topPerRegion: Int = 0,
    val includeRegion: Boolean = true,
    val includeCity: Boolean = true,
    val includeLatency: Boolean = true,
    val includeDownload: Boolean = true,
    val overwriteRemote: Boolean = false,
)

data class ExportFile(
    val name: String,
    val mimeType: String,
    val text: String,
)

data class ExportBundle(
    val files: List<ExportFile>,
    val previewText: String,
)

data class GithubRequest(
    val repository: String,
    val branch: String,
    val directory: String,
    val token: String,
    val overwrite: Boolean = false,
)

data class GithubCheckResult(
    val ok: Boolean,
    val repository: String,
    val branch: String,
    val defaultBranch: String? = null,
    val canWrite: Boolean = false,
    val message: String,
)

data class GithubUploadResult(
    val commitSha: String? = null,
    val uploadedPaths: List<String> = emptyList(),
    val rawUrls: List<String> = emptyList(),
    val message: String,
)

data class HistoryRecord(
    val id: String,
    val startedAtEpochMs: Long,
    val completedAtEpochMs: Long? = null,
    val testedCount: Int = 0,
    val passedCount: Int = 0,
    val averageLatencyMs: Int? = null,
    val averageDownloadMbps: Double? = null,
    val regionSummary: String = "",
)
