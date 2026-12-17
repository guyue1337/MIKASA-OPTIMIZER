package com.mikasa.optimizer.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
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

    @Test
    fun rejectsExtraCoreSegmentsAndNonSemverStrings() {
        val invalidVersions = listOf(
            "1.2.3.4",
            "1.2",
            "1",
            "1..3",
            "01.2.3",
            "1.02.3",
            "1.2.03",
            "1.2.3-",
            "1.2.3+",
            "1.2.3-01",
            "1.2.3-alpha..1",
            "v1.2.3.0",
            "vv1.2.3",
            "1.2.x",
        )
        for (version in invalidVersions) {
            assertNull("应拒绝非法版本：$version", parseAndroidVersion(version))
            assertFalse(isNewerAndroidVersion(version, "1.2.3"))
            assertFalse(isNewerAndroidVersion("1.2.3", version))
        }
    }

    @Test
    fun parsesStrictSemverWithPrereleaseAndBuildMetadata() {
        val stable = parseAndroidVersion(" v1.2.3 ")
        assertNotNull(stable)
        assertEquals(1, stable?.major)
        assertEquals(2, stable?.minor)
        assertEquals(3, stable?.patch)
        assertEquals(false, stable?.prerelease)
        assertEquals(emptyList<String>(), stable?.prereleaseIdentifiers)

        val prerelease = parseAndroidVersion("1.2.3-rc.1+build.5")
        assertNotNull(prerelease)
        assertEquals(true, prerelease?.prerelease)
        assertEquals(listOf("rc", "1"), prerelease?.prereleaseIdentifiers)

        val numericPrerelease = parseAndroidVersion("1.2.3-0.01a")
        assertNotNull(numericPrerelease)
        assertEquals(listOf("0", "01a"), numericPrerelease?.prereleaseIdentifiers)
    }

    @Test
    fun followsSemverPrereleasePrecedence() {
        val ordered = listOf(
            "1.0.0-alpha",
            "1.0.0-alpha.1",
            "1.0.0-alpha.beta",
            "1.0.0-beta",
            "1.0.0-beta.2",
            "1.0.0-beta.11",
            "1.0.0-rc.1",
            "1.0.0",
        )
        for (index in 0 until ordered.lastIndex) {
            assertTrue(
                "${ordered[index + 1]} 应新于 ${ordered[index]}",
                isNewerAndroidVersion(ordered[index + 1], ordered[index]),
            )
            assertFalse(
                "${ordered[index]} 不应新于 ${ordered[index + 1]}",
                isNewerAndroidVersion(ordered[index], ordered[index + 1]),
            )
        }
    }

    @Test
    fun ignoresBuildMetadataWhenComparingVersions() {
        assertFalse(isNewerAndroidVersion("1.2.3+build.2", "1.2.3+build.1"))
        assertFalse(isNewerAndroidVersion("1.2.3", "1.2.3+build.1"))
        assertTrue(isNewerAndroidVersion("1.2.4+build.1", "1.2.3+build.9"))
    }

    @Test
    fun selectsExactVersionedAndroidApkWhenReleaseContainsOtherApks() {
        val assets = listOf(
            asset("legacy.apk"),
            asset("MIKASA_OPTIMIZER_1.2.3_android.apk"),
            asset("MIKASA_OPTIMIZER_1.2.3_x64_setup.exe"),
            asset("OTHER_android.apk"),
        )

        val selected = selectAndroidApkAsset("1.2.3", assets)

        assertEquals("MIKASA_OPTIMIZER_1.2.3_android.apk", selected?.name)
    }

    @Test
    fun refusesAmbiguousAndroidApksWhenExactVersionedAssetIsMissing() {
        val assets = listOf(
            asset("MIKASA_OPTIMIZER_1.2.2_android.apk"),
            asset("MIKASA_OPTIMIZER_1.2.3_arm64.apk"),
            asset("MIKASA_OPTIMIZER_1.2.3_x64_setup.exe"),
        )

        assertNull(selectAndroidApkAsset("1.2.3", assets))
    }

    @Test
    fun doesNotSelectUnversionedApkWhenExactAssetIsMissing() {
        val assets = listOf(
            asset("MIKASA_OPTIMIZER_x64_setup.exe"),
            asset("MIKASA_OPTIMIZER_android.apk"),
        )

        assertNull(selectAndroidApkAsset("1.2.3", assets))
    }

    private fun asset(name: String): AndroidReleaseAsset = AndroidReleaseAsset(
        name = name,
        url = "${ANDROID_UPDATE_DOWNLOAD_PREFIX}v1.2.3/$name",
        size = 1024L,
    )
}
