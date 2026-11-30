package com.mikasa.optimizer.ui.navigation

import org.junit.Assert.assertEquals
import org.junit.Test

class NavigationDestinationsTest {
    @Test
    fun exposesNineUniqueDestinations() {
        assertEquals(9, AppDestination.entries.size)
        assertEquals(9, AppDestination.entries.map { it.name }.distinct().size)
        assertEquals(9, AppDestination.entries.map { it.title }.distinct().size)
    }

    @Test
    fun primaryAndMorePartitionAllDestinations() {
        val grouped = PrimaryDestinations + MoreDestinations

        assertEquals(AppDestination.entries.size, grouped.size)
        assertEquals(AppDestination.entries.toSet(), grouped.toSet())
    }
}
