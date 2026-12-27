package com.mikasa.optimizer.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class RegionCatalogSupportTest {
    @Test
    fun parsesCatalogAndOrdersGlobalAndUnknownAfterKnownRegions() {
        val entries = RegionCatalogSupport.parse(
            listOf(
                "hk|香港|🇭🇰",
                "de|德国|🇩🇪",
                "bd|孟加拉国|🇧🇩",
            ),
        )
        assertEquals(3, entries.size)
        assertEquals("德国", RegionCatalogSupport.label(entries, "de"))
        assertEquals("孟加拉国", RegionCatalogSupport.label(entries, "BD"))
        assertEquals("未知地区", RegionCatalogSupport.label(entries, "not-a-region"))
        assertEquals("全球其他地区", RegionCatalogSupport.label(entries, "global"))
        assertEquals(1, RegionCatalogSupport.sortPosition(entries, "de"))
        assertEquals(3, RegionCatalogSupport.sortPosition(entries, "global"))
        assertEquals(4, RegionCatalogSupport.sortPosition(entries, "unknown"))
        assertEquals(5, RegionCatalogSupport.sortPosition(entries, "not-a-region"))
        assertTrue(entries.last().flag.isNotBlank())
    }
}
