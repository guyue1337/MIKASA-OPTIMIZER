package com.mikasa.optimizer.ui.screens

import com.mikasa.optimizer.core.HistoryRecord
import com.mikasa.optimizer.core.ScanResultItem
import java.util.Locale

internal data class OverviewTotals(
    val testedCount: Int?,
    val passedCount: Int?,
    val averageLatencyMs: Double?,
    val averageDownloadMbS: Double?,
)

internal data class RegionSummary(
    val region: String,
    val label: String,
    val ipCount: Int,
    val averageLatencyMs: Double,
    val averageDownloadMbS: Double,
)

internal fun summarizeOverviewResults(
    results: List<ScanResultItem>,
    latestHistory: HistoryRecord?,
): OverviewTotals {
    val passedResults = results.filter { row -> row.status.equals("passed", ignoreCase = true) }
    val latencies = passedResults.mapNotNull { row -> row.latencyMs?.toDouble() }
    val downloads = passedResults.mapNotNull { row -> row.downloadMbS }
    val tested = latestHistory?.testedCount ?: results.size.takeIf { results.isNotEmpty() }
    val passed = latestHistory?.passedCount ?: passedResults
        .size
        .takeIf { results.isNotEmpty() }
    return OverviewTotals(
        testedCount = tested,
        passedCount = passed,
        averageLatencyMs = latencies.takeIf { it.isNotEmpty() }?.average(),
        averageDownloadMbS = downloads.takeIf { it.isNotEmpty() }?.average(),
    )
}

internal fun aggregateOverviewRegions(results: List<ScanResultItem>): List<RegionSummary> {
    val grouped = results
        .filter { row -> row.status.equals("passed", ignoreCase = true) }
        .groupBy { row -> row.region.ifBlank { "unknown" } }
    return grouped.map { (region, rows) ->
        val latencies = rows.mapNotNull { row -> row.latencyMs?.toDouble() }
        val downloads = rows.mapNotNull { row -> row.downloadMbS }
        RegionSummary(
            region = region,
            label = overviewRegionLabel(region),
            ipCount = rows.size,
            averageLatencyMs = latencies.takeIf { it.isNotEmpty() }?.average() ?: 0.0,
            averageDownloadMbS = downloads.takeIf { it.isNotEmpty() }?.average() ?: 0.0,
        )
    }.sortedWith(
        compareBy<RegionSummary> { overviewRegionOrder(it.region) }
            .thenBy { it.label },
    )
}

internal fun formatOverviewNumber(value: Double?, decimals: Int): String {
    if (value == null || !value.isFinite()) return "—"
    return String.format(Locale.US, "%.${decimals}f", value)
}

private fun overviewRegionLabel(key: String): String = when (key.lowercase(Locale.ROOT)) {
    "hk" -> "香港"
    "tw" -> "台湾"
    "jp" -> "日本"
    "sg" -> "新加坡"
    "kr" -> "韩国"
    "fr" -> "法国"
    "us" -> "美国"
    "global" -> "全球其他"
    "unknown" -> "未知"
    else -> key.uppercase(Locale.ROOT)
}

private fun overviewRegionOrder(key: String): Int {
    val normalized = key.lowercase(Locale.ROOT)
    val index = REGION_CHART_ORDER.indexOf(normalized)
    return if (index >= 0) index else Int.MAX_VALUE
}

private val REGION_CHART_ORDER = listOf(
    "hk",
    "tw",
    "jp",
    "sg",
    "kr",
    "fr",
    "us",
    "global",
    "unknown",
)
