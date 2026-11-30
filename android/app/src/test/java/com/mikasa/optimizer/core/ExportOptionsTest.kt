package com.mikasa.optimizer.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ExportOptionsTest {
    @Test
    fun defaultsKeepCoreSemantics() {
        val options = ExportOptions()

        assertEquals(ExportFormat.TXT, options.format)
        assertEquals(ExportScope.SELECTED_REGIONS, options.scope)
        assertEquals(emptyList<String>(), options.regions)
        assertEquals(0.0, options.minDownloadMbps, 0.0)
        assertEquals(0, options.maxLatencyMs)
        assertEquals(0, options.topPerRegion)
        assertTrue(options.includeRegion)
        assertTrue(options.includeCity)
        assertTrue(options.includeLatency)
        assertTrue(options.includeDownload)
        assertFalse(options.overwriteRemote)
    }

    @Test
    fun filtersCanExpressTopFiveAndSpeedThreshold() {
        val options = ExportOptions(
            minDownloadMbps = 5.0,
            maxLatencyMs = 300,
            topPerRegion = 5,
            includeCity = false,
        )

        assertEquals(5.0, options.minDownloadMbps, 0.0)
        assertEquals(300, options.maxLatencyMs)
        assertEquals(5, options.topPerRegion)
        assertFalse(options.includeCity)
    }
}
