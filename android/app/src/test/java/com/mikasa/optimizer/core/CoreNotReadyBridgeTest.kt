package com.mikasa.optimizer.core

import kotlinx.coroutines.flow.firstOrNull
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CoreNotReadyBridgeTest {
    @Test
    fun bridgeReportsUnavailableWithoutFabricatingData() = runBlocking {
        val bridge = CoreNotReadyEngineBridge()

        assertFalse(bridge.isCoreReady)
        assertTrue(bridge.bootstrap() is BridgeResult.Unavailable)
        assertTrue(bridge.startScan(ScanRequest(listOf("hk", "jp"))) is BridgeResult.Unavailable)
        assertTrue(bridge.getResults(ResultFilter()) is BridgeResult.Unavailable)
        assertTrue(bridge.buildExport(ExportOptions()) is BridgeResult.Unavailable)
        assertTrue(bridge.getHistory() is BridgeResult.Unavailable)
        assertNull(bridge.observeScanProgress().firstOrNull())
        assertNull(bridge.observeScanLogs().firstOrNull())
    }
}
