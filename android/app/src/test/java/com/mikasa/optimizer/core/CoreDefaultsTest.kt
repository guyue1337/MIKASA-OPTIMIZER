package com.mikasa.optimizer.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class CoreDefaultsTest {
    @Test
    fun scanRequestDefaultsMatchSharedCoreContract() {
        val request = ScanRequest(regions = listOf("hk", "jp"))

        assertEquals(443, request.port)
        assertEquals(64, request.concurrency)
        assertEquals(30, request.perRegionTop)
        assertEquals(1500, request.latencyLimitMs)
        assertEquals(10, request.downloadSeconds)
        assertEquals(4, request.downloadConcurrency)
        assertEquals(1.0, request.minDownloadMbps, 0.0)
    }

    @Test
    fun settingsDefaultsDoNotEnableDesktopOnlyBehavior() {
        val settings = AppSettings()

        assertTrue(settings.ipv4Enabled)
        assertTrue(settings.ipv6Enabled)
        assertEquals(64, settings.concurrency)
        assertEquals(20, settings.perRegionTop)
        assertEquals(4, settings.latencyRounds)
        assertEquals(1024, settings.scanBudget)
        assertEquals("dark", settings.theme)
    }
}
