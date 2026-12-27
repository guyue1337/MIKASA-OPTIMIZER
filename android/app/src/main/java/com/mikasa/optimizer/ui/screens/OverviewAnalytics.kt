package com.mikasa.optimizer.ui.screens

import com.mikasa.optimizer.core.HistoryRecord
import com.mikasa.optimizer.core.RegionCatalogSupport
import com.mikasa.optimizer.core.RegionOptionItem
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

internal fun aggregateOverviewRegions(
    results: List<ScanResultItem>,
    catalog: List<RegionOptionItem> = emptyList(),
): List<RegionSummary> {
    val grouped = results
        .filter { row -> row.status.equals("passed", ignoreCase = true) }
        .groupBy { row -> row.region.trim().lowercase(Locale.US).ifBlank { "unknown" } }
    return grouped.map { (region, rows) ->
        val latencies = rows.mapNotNull { row -> row.latencyMs?.toDouble() }
        val downloads = rows.mapNotNull { row -> row.downloadMbS }
        RegionSummary(
            region = region,
            label = RegionCatalogSupport.label(catalog, region),
            ipCount = rows.size,
            averageLatencyMs = latencies.takeIf { it.isNotEmpty() }?.average() ?: 0.0,
            averageDownloadMbS = downloads.takeIf { it.isNotEmpty() }?.average() ?: 0.0,
        )
    }.sortedWith(
        compareBy<RegionSummary> { RegionCatalogSupport.sortPosition(catalog, it.region) }
            .thenBy { it.label },
    )
}

internal fun formatOverviewNumber(value: Double?, decimals: Int): String {
    if (value == null || !value.isFinite()) return "—"
    return String.format(Locale.US, "%.${decimals}f", value)
}
