package com.mikasa.optimizer.core

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.net.URI
import java.nio.file.Files
import java.security.MessageDigest

class AndroidUpdateDownloadTest {
    @Test
    fun downloadsApkVerifiesSha256FromSameReleaseAndFollowsRedirects() {
        val releasePath = "/guyue1337/MIKASA-OPTIMIZER/releases/download/v1.2.3"
        val manifest = """
            27941e9913749fcaf9a885b455d40e1dab28050b4089933b5c589736f9ac00a8  MIKASA_OPTIMIZER_1.2.3_x64_setup.exe
            $APK_SHA256  $APK_NAME
        """.trimIndent()
        LocalHttpTestServer { request ->
            when (request.target) {
                "$releasePath/$APK_NAME" -> LocalHttpTestServer.Response(
                    status = 302,
                    headers = mapOf("Location" to "/assets/$APK_NAME?sig=abc"),
                )
                "/assets/$APK_NAME?sig=abc" -> LocalHttpTestServer.Response(
                    status = 200,
                    headers = mapOf("Content-Type" to "application/vnd.android.package-archive"),
                    body = APK_BYTES,
                )
                "$releasePath/SHA256SUMS.txt" -> LocalHttpTestServer.Response(
                    status = 200,
                    headers = mapOf("Content-Type" to "text/plain; charset=utf-8"),
                    body = manifest.toByteArray(),
                )
                else -> LocalHttpTestServer.Response(status = 404)
            }
        }.use { server ->
            val tempDir = createTempDir()
            try {
                val progress = mutableListOf<Int>()
                val file = localDownloader(server).download(
                    updateInfo(
                        apkUrl = "${server.baseUrl}$releasePath/$APK_NAME",
                        checksumsUrl = "${server.baseUrl}$releasePath/SHA256SUMS.txt",
                    ),
                    tempDir,
                ) { progress += it }

                assertEquals(File(tempDir, APK_NAME).absolutePath, file.absolutePath)
                assertTrue(file.isFile)
                assertArrayEquals(APK_BYTES, file.readBytes())
                assertFalse(File(tempDir, "$APK_NAME.part").exists())
                assertEquals(100, progress.last())

                assertEquals(
                    listOf(
                        "$releasePath/$APK_NAME",
                        "/assets/$APK_NAME?sig=abc",
                        "$releasePath/SHA256SUMS.txt",
                    ),
                    server.recordedRequests.map { it.target },
                )
                assertTrue(
                    server.recordedRequests.all {
                        it.headers["user-agent"] == "MikasaOptimizerAndroid/test"
                    },
                )
                assertEquals(
                    "application/octet-stream",
                    server.recordedRequests.first().headers["accept"],
                )
                assertEquals(
                    "application/octet-stream",
                    server.recordedRequests[1].headers["accept"],
                )
            } finally {
                tempDir.deleteRecursively()
            }
        }
    }

    @Test
    fun deletesPartialAndExistingTargetWhenSha256Mismatch() {
        val releasePath = "/guyue1337/MIKASA-OPTIMIZER/releases/download/v1.2.3"
        val badManifest = "${"f".repeat(64)}  $APK_NAME"
        LocalHttpTestServer { request ->
            when (request.target) {
                "$releasePath/$APK_NAME" -> LocalHttpTestServer.Response(status = 200, body = APK_BYTES)
                "$releasePath/SHA256SUMS.txt" -> LocalHttpTestServer.Response(
                    status = 200,
                    body = badManifest.toByteArray(),
                )
                else -> LocalHttpTestServer.Response(status = 404)
            }
        }.use { server ->
            val tempDir = createTempDir()
            try {
                val target = File(tempDir, APK_NAME).apply { writeText("stale-apk") }
                val partial = File(tempDir, "$APK_NAME.part")

                val error = expectThrows<IllegalStateException> {
                    localDownloader(server).download(
                        updateInfo(
                            apkUrl = "${server.baseUrl}$releasePath/$APK_NAME",
                            checksumsUrl = "${server.baseUrl}$releasePath/SHA256SUMS.txt",
                        ),
                        tempDir,
                    ) {}
                }

                assertTrue(error.message.orEmpty().contains("SHA-256 校验失败"))
                assertFalse(target.exists())
                assertFalse(partial.exists())
            } finally {
                tempDir.deleteRecursively()
            }
        }
    }

    @Test
    fun deletesDownloadedFileWhenChecksumEntryIsMissing() {
        val releasePath = "/guyue1337/MIKASA-OPTIMIZER/releases/download/v1.2.3"
        val manifest = "${"a".repeat(64)}  MIKASA_OPTIMIZER_1.2.3_x64_setup.exe"
        LocalHttpTestServer { request ->
            when (request.target) {
                "$releasePath/$APK_NAME" -> LocalHttpTestServer.Response(status = 200, body = APK_BYTES)
                "$releasePath/SHA256SUMS.txt" -> LocalHttpTestServer.Response(
                    status = 200,
                    body = manifest.toByteArray(),
                )
                else -> LocalHttpTestServer.Response(status = 404)
            }
        }.use { server ->
            val tempDir = createTempDir()
            try {
                val error = expectThrows<IllegalStateException> {
                    localDownloader(server).download(
                        updateInfo(
                            apkUrl = "${server.baseUrl}$releasePath/$APK_NAME",
                            checksumsUrl = "${server.baseUrl}$releasePath/SHA256SUMS.txt",
                        ),
                        tempDir,
                    ) {}
                }
                assertTrue(error.message.orEmpty().contains("未找到"))
                assertFalse(File(tempDir, APK_NAME).exists())
                assertFalse(File(tempDir, "$APK_NAME.part").exists())
            } finally {
                tempDir.deleteRecursively()
            }
        }
    }

    @Test
    fun rejectsMissingOrCrossReleaseChecksums() {
        val tempDir = createTempDir()
        try {
            val downloader = localDownloader(server = null)
            val missing = expectThrows<IllegalStateException> {
                downloader.download(
                    updateInfo(
                        apkUrl = "http://127.0.0.1:1/guyue1337/MIKASA-OPTIMIZER/releases/download/v1.2.3/$APK_NAME",
                        checksumsUrl = null,
                    ),
                    tempDir,
                ) {}
            }
            assertTrue(missing.message.orEmpty().contains("SHA256SUMS.txt"))

            val crossRelease = expectThrows<IllegalArgumentException> {
                downloader.download(
                    updateInfo(
                        apkUrl = "http://127.0.0.1:1/guyue1337/MIKASA-OPTIMIZER/releases/download/v1.2.3/$APK_NAME",
                        checksumsUrl = "http://127.0.0.1:1/guyue1337/MIKASA-OPTIMIZER/releases/download/v1.2.2/SHA256SUMS.txt",
                    ),
                    tempDir,
                ) {}
            }
            assertTrue(crossRelease.message.orEmpty().contains("不属于同一发布版本"))
        } finally {
            tempDir.deleteRecursively()
        }
    }

    @Test
    fun defaultPolicyRejectsUntrustedAssetAndChecksumHosts() {
        val tempDir = createTempDir()
        try {
            val downloader = AndroidUpdateDownloader(
                httpClient = AndroidUpdateHttpClient(),
                userAgent = "MikasaOptimizerAndroid/test",
            )
            val untrustedApk = expectThrows<IllegalArgumentException> {
                downloader.download(
                    updateInfo(
                        apkUrl = "https://evil.example/MIKASA_OPTIMIZER_1.2.3_android.apk",
                        checksumsUrl = "${ANDROID_UPDATE_DOWNLOAD_PREFIX}v1.2.3/SHA256SUMS.txt",
                    ),
                    tempDir,
                ) {}
            }
            assertTrue(untrustedApk.message.orEmpty().contains("安装包地址不属于官方 GitHub 仓库"))

            val untrustedChecksums = expectThrows<IllegalArgumentException> {
                downloader.download(
                    updateInfo(
                        apkUrl = "${ANDROID_UPDATE_DOWNLOAD_PREFIX}v1.2.3/$APK_NAME",
                        checksumsUrl = "https://evil.example/SHA256SUMS.txt",
                    ),
                    tempDir,
                ) {}
            }
            assertTrue(untrustedChecksums.message.orEmpty().contains("SHA256SUMS.txt 地址不属于官方 GitHub 仓库"))
        } finally {
            tempDir.deleteRecursively()
        }
    }

    @Test
    fun parsesSha256ChecksumManifestAndRejectsConflicts() {
        val manifest = """
            # release checksums
            ${"a".repeat(64)}  MIKASA_OPTIMIZER_1.2.3_android.apk
            ${"b".repeat(64)} *MIKASA_OPTIMIZER_1.2.3_x64_portable.zip
            ${"c".repeat(64)}  ./MIKASA_OPTIMIZER_1.2.3_x64_setup.exe
            malformed line
        """.trimIndent()
        val entries = parseSha256ChecksumManifest(manifest)
        assertEquals("a".repeat(64), entries["MIKASA_OPTIMIZER_1.2.3_android.apk"])
        assertEquals("b".repeat(64), entries["MIKASA_OPTIMIZER_1.2.3_x64_portable.zip"])
        assertEquals("c".repeat(64), entries["MIKASA_OPTIMIZER_1.2.3_x64_setup.exe"])
        assertEquals(3, entries.size)
        assertEquals(
            "a".repeat(64),
            parseSha256ForAsset(manifest, "MIKASA_OPTIMIZER_1.2.3_android.apk"),
        )

        val conflicting = """
            ${"a".repeat(64)}  app.apk
            ${"b".repeat(64)}  app.apk
        """.trimIndent()
        val error = expectThrows<IllegalStateException> { parseSha256ChecksumManifest(conflicting) }
        assertTrue(error.message.orEmpty().contains("冲突"))
    }

    private fun localDownloader(server: LocalHttpTestServer?): AndroidUpdateDownloader =
        AndroidUpdateDownloader(
            httpClient = AndroidUpdateHttpClient(
                urlParser = { rawUrl ->
                    val uri = URI(rawUrl)
                    require(uri.host == "127.0.0.1") { "测试仅允许本地主机" }
                    uri.toURL()
                },
                connectTimeoutMs = 3_000,
                readTimeoutMs = 3_000,
            ),
            userAgent = "MikasaOptimizerAndroid/test",
            isTrustedAssetUrl = { rawUrl ->
                server == null || rawUrl.startsWith(server.baseUrl)
            },
        )

    private fun updateInfo(
        apkUrl: String?,
        checksumsUrl: String?,
    ): AndroidUpdateInfo = AndroidUpdateInfo(
        currentVersion = "1.1.2",
        latestVersion = "1.2.3",
        hasUpdate = true,
        releaseUrl = "https://github.com/guyue1337/MIKASA-OPTIMIZER/releases/tag/v1.2.3",
        releaseName = "MIKASA OPTIMIZER v1.2.3",
        publishedAt = "2026-12-17T00:00:00Z",
        notes = "test release",
        apkUrl = apkUrl,
        apkName = APK_NAME,
        apkSize = APK_BYTES.size.toLong(),
        checksumsUrl = checksumsUrl,
    )

    private fun createTempDir(): File =
        Files.createTempDirectory("mikasa-update-test-").toFile()

    private companion object {
        const val APK_NAME = "MIKASA_OPTIMIZER_1.2.3_android.apk"
        val APK_BYTES: ByteArray = ByteArray(70_000) { index -> (index * 31 + 7).toByte() }
        val APK_SHA256: String = MessageDigest.getInstance("SHA-256")
            .digest(APK_BYTES)
            .joinToString("") { "%02x".format(it.toInt() and 0xFF) }
    }
}
