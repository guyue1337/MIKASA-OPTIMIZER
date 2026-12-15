package com.mikasa.optimizer.core

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AndroidUpdateVersionTest {
    @Test
    fun comparesStableSemanticVersions() {
        assertTrue(isNewerAndroidVersion("1.1.2", "1.1.1"))
        assertTrue(isNewerAndroidVersion("v1.2.0", "1.1.9"))
        assertFalse(isNewerAndroidVersion("1.1.2", "1.1.2"))
        assertFalse(isNewerAndroidVersion("1.1.1", "1.1.2"))
    }

    @Test
    fun ignoresInvalidVersionStrings() {
        assertFalse(isNewerAndroidVersion("not-a-version", "1.1.1"))
        assertFalse(isNewerAndroidVersion("1.2", "invalid"))
        assertFalse(isNewerAndroidVersion("", "1.1.1"))
    }
}
