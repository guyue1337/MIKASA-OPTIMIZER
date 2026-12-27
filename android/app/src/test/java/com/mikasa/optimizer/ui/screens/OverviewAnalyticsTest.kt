package com.mikasa.optimizer.ui.screens

import com.mikasa.optimizer.core.HistoryRecord
import com.mikasa.optimizer.core.RegionCatalogSupport
import com.mikasa.optimizer.core.ScanResultItem
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class OverviewAnalyticsTest {
    @Test
    fun summaryUsesLatestHistoryCountsAndResultAverages() {
        val results = listOf(
            result("jp", latency = 40, download = 6.0, status = "passed"),
            result("jp", latency = 60, download = 8.0, status = "passed"),
            result("us", latency = 120, download = 2.0, status = "speed_below"),
        )
        val history = HistoryRecord(
            id = "scan-latest",
            startedAtEpochMs = 1L,
            completedAtEpochMs = 2L,
            testedCount = 42,
            passedCount = 7,
        )

        val summary = summarizeOverviewResults(results, history)

        assertEquals(42, summary.testedCount)
        assertEquals(7, summary.passedCount)
        assertEquals(50.0, summary.averageLatencyMs ?: 0.0, 0.001)
        assertEquals(7.0, summary.averageDownloadMbS ?: 0.0, 0.001)
    }

    @Test
    fun summaryFallsBackToStoredResultsWhenHistoryIsAbsent() {
        val results = listOf(
            result("hk", latency = 30, download = 10.0, status = "passed"),
            result("tw", latency = 50, download = 4.0, status = "latency_below"),
        )

        val summary = summarizeOverviewResults(results, latestHistory = null)

        assertEquals(2, summary.testedCount)
        assertEquals(1, summary.passedCount)
        assertEquals(30.0, summary.averageLatencyMs ?: 0.0, 0.001)
        assertEquals(10.0, summary.averageDownloadMbS ?: 0.0, 0.001)

        val empty = summarizeOverviewResults(emptyList(), latestHistory = null)
        assertNull(empty.testedCount)
        assertNull(empty.passedCount)
        assertNull(empty.averageLatencyMs)
        assertNull(empty.averageDownloadMbS)
    }

    @Test
    fun regionsAggregateByStableOrderAndAverages() {
        val results = listOf(
            result("us", latency = 100, download = 2.0),
            result("jp", latency = 40, download = 6.0),
            result("jp", latency = 60, download = 10.0),
            result("hk", latency = 20, download = 12.0),
            result("hk", latency = 500, download = 0.1, status = "latency_below"),
        )

        val regions = aggregateOverviewRegions(results)

        assertEquals(listOf("hk", "jp", "us"), regions.map { it.region })
        assertEquals(listOf("香港", "日本", "美国"), regions.map { it.label })
        val japan = regions.first { it.region == "jp" }
        assertEquals(2, japan.ipCount)
        assertEquals(listOf(1, 2, 1), regions.map { it.ipCount })
        assertEquals(50.0, japan.averageLatencyMs, 0.001)
        assertEquals(8.0, japan.averageDownloadMbS, 0.001)
    }

    @Test
    fun fullCatalogLabelsGlobalCountriesAndKeepsUnknownSeparate() {
        val catalog = RegionCatalogSupport.parse(
            listOf(
                "hk|香港|🇭🇰",
                "jp|日本|🇯🇵",
                "de|德国|🇩🇪",
                "bd|孟加拉国|🇧🇩",
            ),
        )
        val results = listOf(
            result("unknown", latency = 80, download = 1.0),
            result("bd", latency = 70, download = 3.0),
            result("de", latency = 60, download = 5.0),
            result("jp", latency = 40, download = 8.0),
            result("hk", latency = 20, download = 12.0),
        )

        val regions = aggregateOverviewRegions(results, catalog)

        assertEquals(listOf("hk", "jp", "de", "bd", "unknown"), regions.map { it.region })
        assertEquals(
            listOf("香港", "日本", "德国", "孟加拉国", "未知地区"),
            regions.map { it.label },
        )
    }

    private fun result(
        region: String,
        latency: Int,
        download: Double,
        status: String = "passed",
    ): ScanResultItem = ScanResultItem(
        ip = "203.0.113.1",
        port = 443,
        region = region,
        latencyMs = latency,
        downloadMbS = download,
        status = status,
    )
}
