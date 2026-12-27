package com.mikasa.optimizer.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.URI
import java.net.URL

class AndroidUpdateHttpTest {
    @Test
    fun sendsHeadersBeforeConnectAndKeepsThemAcrossRedirects() {
        LocalHttpTestServer { request ->
            when (request.target) {
                "/repos/guyue1337/MIKASA-OPTIMIZER/releases/latest" -> LocalHttpTestServer.Response(
                    status = 302,
                    headers = mapOf("Location" to "/assets/final.apk"),
                )
                "/assets/final.apk" -> LocalHttpTestServer.Response(
                    status = 200,
                    headers = mapOf("Content-Type" to "application/octet-stream"),
                    body = "verified-apk".toByteArray(),
                )
                else -> LocalHttpTestServer.Response(status = 404)
            }
        }.use { server ->
            val client = AndroidUpdateHttpClient(
                urlParser = localUrlParser(),
                connectTimeoutMs = 3_000,
                readTimeoutMs = 3_000,
            )
            val headers = mapOf(
                "User-Agent" to "MikasaOptimizerAndroid/test",
                "Accept" to "application/octet-stream",
                "X-GitHub-Api-Version" to "2022-11-28",
            )
            val connection = client.open(
                "${server.baseUrl}/repos/guyue1337/MIKASA-OPTIMIZER/releases/latest",
                headers,
            )
            try {
                assertEquals(200, connection.responseCode)
                val body = connection.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
                assertEquals("verified-apk", body)
            } finally {
                connection.disconnect()
            }

            assertEquals(2, server.recordedRequests.size)
            for (request in server.recordedRequests) {
                assertEquals("MikasaOptimizerAndroid/test", request.headers["user-agent"])
                assertEquals("application/octet-stream", request.headers["accept"])
                assertEquals("2022-11-28", request.headers["x-github-api-version"])
            }
        }
    }

    @Test
    fun rejectsRedirectToUntrustedHostWithoutRequestingIt() {
        LocalHttpTestServer { request ->
            when (request.target) {
                "/release" -> LocalHttpTestServer.Response(
                    status = 302,
                    headers = mapOf("Location" to "https://evil.example/payload.apk"),
                )
                else -> LocalHttpTestServer.Response(status = 200, body = "unexpected".toByteArray())
            }
        }.use { server ->
            val client = AndroidUpdateHttpClient(
                urlParser = { rawUrl ->
                    val uri = URI(rawUrl)
                    if (uri.host == "127.0.0.1") uri.toURL() else parseOfficialUpdateUrl(rawUrl)
                },
                connectTimeoutMs = 3_000,
                readTimeoutMs = 3_000,
            )
            val error = expectThrows<IllegalArgumentException> {
                client.open("${server.baseUrl}/release", mapOf("User-Agent" to "test"))
            }
            assertTrue(error.message.orEmpty().contains("主机不受信任"))
            assertEquals(1, server.recordedRequests.size)
        }
    }

    @Test
    fun rejectsRedirectToNonHttpsOfficialUrl() {
        LocalHttpTestServer { request ->
            when (request.target) {
                "/release" -> LocalHttpTestServer.Response(
                    status = 302,
                    headers = mapOf("Location" to "http://github.com/guyue1337/MIKASA-OPTIMIZER/releases/download/v1.2.3/app.apk"),
                )
                else -> LocalHttpTestServer.Response(status = 200)
            }
        }.use { server ->
            val client = AndroidUpdateHttpClient(
                urlParser = { rawUrl ->
                    val uri = URI(rawUrl)
                    if (uri.host == "127.0.0.1") uri.toURL() else parseOfficialUpdateUrl(rawUrl)
                },
                connectTimeoutMs = 3_000,
                readTimeoutMs = 3_000,
            )
            val error = expectThrows<IllegalArgumentException> {
                client.open("${server.baseUrl}/release", mapOf("User-Agent" to "test"))
            }
            assertTrue(error.message.orEmpty().contains("HTTPS"))
            assertEquals(1, server.recordedRequests.size)
        }
    }

    @Test
    fun failsAfterTooManyRedirects() {
        LocalHttpTestServer { request ->
            LocalHttpTestServer.Response(
                status = 302,
                headers = mapOf("Location" to "/loop?from=${request.target}"),
            )
        }.use { server ->
            val client = AndroidUpdateHttpClient(
                urlParser = localUrlParser(),
                connectTimeoutMs = 3_000,
                readTimeoutMs = 3_000,
                maxRedirects = 2,
            )
            val error = expectThrows<IllegalStateException> {
                client.open("${server.baseUrl}/loop", mapOf("User-Agent" to "test"))
            }
            assertTrue(error.message.orEmpty().contains("重定向次数过多"))
            assertEquals(3, server.recordedRequests.size)
        }
    }

    @Test
    fun officialUrlPolicyAllowsOnlyTrustedGitHubHttpsHosts() {
        val allowed = listOf(
            "https://api.github.com/repos/guyue1337/MIKASA-OPTIMIZER/releases/latest",
            "https://github.com/guyue1337/MIKASA-OPTIMIZER/releases/download/v1.2.3/app.apk",
            "https://objects.githubusercontent.com/github-production-release-asset/abc?token=1",
            "https://release-assets.githubusercontent.com/github-production-release-asset/abc?se=2026-12-17",
            "https://github.com:443/guyue1337/MIKASA-OPTIMIZER/releases/latest",
        )
        for (rawUrl in allowed) {
            assertEquals(URI(rawUrl).host, parseOfficialUpdateUrl(rawUrl).host)
        }

        val rejected = listOf(
            "http://github.com/guyue1337/MIKASA-OPTIMIZER/releases/download/v1.2.3/app.apk",
            "https://evil.example/app.apk",
            "https://github.com.evil.example/app.apk",
            "https://evil-github.com/app.apk",
            "https://raw.githubusercontent.com/guyue1337/MIKASA-OPTIMIZER/main/app.apk",
            "https://objects.githubusercontent.com.evil.example/asset",
            "https://github.com:8443/app.apk",
            "https://github.com@evil.example/app.apk",
            "https://github.com./app.apk",
            "ftp://github.com/app.apk",
        )
        for (rawUrl in rejected) {
            expectThrows<IllegalArgumentException> { parseOfficialUpdateUrl(rawUrl) }
        }
    }

    @Test
    fun releaseAssetPolicyRequiresOfficialRepoAndSafePath() {
        val valid = "${ANDROID_UPDATE_DOWNLOAD_PREFIX}v1.2.3/MIKASA_OPTIMIZER_1.2.3_android.apk"
        assertTrue(isOfficialReleaseAssetUrl(valid))
        assertTrue(isOfficialReleaseAssetUrl("${ANDROID_UPDATE_DOWNLOAD_PREFIX}v1.2.3/SHA256SUMS.txt"))

        val invalid = listOf(
            "http://github.com/guyue1337/MIKASA-OPTIMIZER/releases/download/v1.2.3/app.apk",
            "https://github.com/other-user/MIKASA-OPTIMIZER/releases/download/v1.2.3/app.apk",
            "https://github.com/guyue1337/OTHER/releases/download/v1.2.3/app.apk",
            "https://github.com/guyue1337/MIKASA-OPTIMIZER/releases/download/v1.2.3",
            "https://github.com/guyue1337/MIKASA-OPTIMIZER/releases/download/v1.2.3/../../other/app.apk",
            "https://github.com/guyue1337/MIKASA-OPTIMIZER/releases/download/v1.2.3/%2e%2e/other.apk",
            "https://github.com/guyue1337/MIKASA-OPTIMIZER/releases/download/v1.2.3//app.apk",
            "https://github.com:8443/guyue1337/MIKASA-OPTIMIZER/releases/download/v1.2.3/app.apk",
            "https://github.com@evil.example/guyue1337/MIKASA-OPTIMIZER/releases/download/v1.2.3/app.apk",
            "https://evil.example/guyue1337/MIKASA-OPTIMIZER/releases/download/v1.2.3/app.apk",
        )
        for (rawUrl in invalid) {
            assertFalse("应拒绝非官方或路径异常的资产地址：$rawUrl", isOfficialReleaseAssetUrl(rawUrl))
        }
    }

    @Test
    fun releasePagePolicyRequiresOfficialGitHubReleasesPath() {
        val valid = listOf(
            "https://github.com/guyue1337/MIKASA-OPTIMIZER/releases/latest",
            "https://github.com/guyue1337/MIKASA-OPTIMIZER/releases/tag/v1.2.0",
            "https://github.com:443/guyue1337/MIKASA-OPTIMIZER/releases",
        )
        for (rawUrl in valid) {
            assertTrue("应允许官方发布页地址：$rawUrl", isOfficialReleasePageUrl(rawUrl))
        }

        val invalid = listOf(
            "http://github.com/guyue1337/MIKASA-OPTIMIZER/releases/latest",
            "https://github.com/guyue1337/MIKASA-OPTIMIZER.evil/releases/latest",
            "https://github.com.evil.example/guyue1337/MIKASA-OPTIMIZER/releases/latest",
            "https://github.com/other/MIKASA-OPTIMIZER/releases/latest",
            "https://github.com/guyue1337/OTHER/releases/latest",
            "https://github.com/guyue1337/MIKASA-OPTIMIZER/issues",
            "https://github.com:8443/guyue1337/MIKASA-OPTIMIZER/releases/latest",
            "https://github.com@evil.example/guyue1337/MIKASA-OPTIMIZER/releases/latest",
        )
        for (rawUrl in invalid) {
            assertFalse("应拒绝非官方发布页地址：$rawUrl", isOfficialReleasePageUrl(rawUrl))
        }
    }

    private fun localUrlParser(
        allowedHosts: Set<String> = setOf("127.0.0.1"),
    ): (String) -> URL = { rawUrl ->
        val uri = URI(rawUrl)
        require(uri.host in allowedHosts) { "更新地址主机不受信任：${uri.host}" }
        uri.toURL()
    }
}
