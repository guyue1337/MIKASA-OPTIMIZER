package com.mikasa.optimizer.core

import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.math.BigInteger
import java.net.HttpURLConnection
import java.net.InetAddress
import java.net.URL
import java.util.Random
import java.util.concurrent.Callable
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

data class SourceFetchResult(
    val sourceId: String,
    val text: String,
    val region: String,
    val status: String,
)

data class SourceFetchBatch(
    val results: List<SourceFetchResult>,
    val failures: Map<String, String>,
)

/**
 * Fetches public candidate lists on the Android side and hands the raw text to
 * the Rust core for parsing, deduplication and region/colo handling.
 *
 * No scoring, sorting or region inference is duplicated here.
 */
object AndroidSourceFetcher {
    private const val USER_AGENT = "MIKASA-OPTIMIZER-Android/0.1"
    private const val TIMEOUT_MS = 8_000
    private const val MAX_BYTES = 8 * 1024 * 1024
    private const val CM_TXT_URL = "https://zip.cm.edu.kg/all.txt"
    private const val CM_JSON_URL = "https://zip.cm.edu.kg/all.json"
    private const val CLOUDFLARE_IPS_URL = "https://api.cloudflare.com/client/v4/ips"

    private val communityUrls = listOf(
        "https://cdn.jsdelivr.net/gh/DustinWin/BestCF@bestcf/bestcf-ip.txt",
        "https://cdn.jsdelivr.net/gh/DustinWin/BestCF@bestcf/cmcc-ip.txt",
        "https://cdn.jsdelivr.net/gh/DustinWin/BestCF@bestcf/cucc-ip.txt",
        "https://cdn.jsdelivr.net/gh/DustinWin/BestCF@bestcf/ctcc-ip.txt",
        "https://cdn.jsdelivr.net/gh/DustinWin/BestCF@bestcf/proxy-ip.txt",
        "https://cdn.jsdelivr.net/gh/LancelotRar/best-cf-ips@main/best-cf-ip-scanned-top400.txt",
        "https://ipdb.api.030101.xyz/?type=bestcf",
        "https://cdn.jsdelivr.net/gh/ymyuuu/IPDB@main/BestCF/ipv4.csv",
        "https://cdn.jsdelivr.net/gh/ymyuuu/IPDB@main/BestCF/ipv6.csv",
        "https://ips.gaoji.uk/full_ips.txt",
        "https://ips.gaoji.uk/best_ips.txt",
        "https://raw.githubusercontent.com/joname1/BestCFip/main/ipv4.txt",
        "https://raw.githubusercontent.com/joname1/BestCFip/main/ipv6.txt",
        "https://bestcf.pages.dev/uouin/all.txt",
        "https://bestcf.pages.dev/s5gy/all.txt",
        "https://bestcf.pages.dev/lzj/all.txt",
        "https://bestcf.pages.dev/nirevil/ipv4.txt",
        "https://cdn.jsdelivr.net/gh/XIU2/CloudflareSpeedTest@master/ip.txt",
        "https://cdn.jsdelivr.net/gh/XIU2/CloudflareSpeedTest@master/ipv6.txt",
        "https://bestcf.tools12345.com/tiancheng/all.txt",
        "https://bestcf.tools12345.com/cmliu/all.txt",
        "https://bestcf.tools12345.com/vvhan/ipv4.txt",
        "https://bestcf.tools12345.com/gslege/Cfxyz.txt",
        "https://bestcf.tools12345.com/zhixuanwang/ipv4-onlyip.txt",
    )

    fun fetchSource(sourceId: String, settings: AppSettings): Result<SourceFetchResult> =
        when (sourceId) {
            "official" -> fetchOfficial(settings)
            "github" -> fetchGithub()
            "cm" -> fetchCm()
            "custom" -> Result.failure(
                IllegalStateException("尚未配置自定义来源 URL"),
            )
            "fofa" -> Result.failure(
                IllegalStateException("尚未配置 FOFA 凭据"),
            )
            "censys" -> Result.failure(
                IllegalStateException("尚未配置 Censys 凭据"),
            )
            else -> Result.failure(IllegalArgumentException("未知来源：$sourceId"))
        }

    /**
     * Runs the host-fetchable sources in a fixed order. A failed source does not
     * prevent the remaining sources from being fetched.
     */
    fun fetchAll(settings: AppSettings): SourceFetchBatch {
        val results = mutableListOf<SourceFetchResult>()
        val failures = linkedMapOf<String, String>()
        val sourceIds = listOf("official", "github", "cm", "custom")
        val executor = Executors.newFixedThreadPool(sourceIds.size) { runnable ->
            Thread(runnable, "mikasa-source-batch").apply { isDaemon = true }
        }
        try {
            val tasks = sourceIds.map { sourceId ->
                Callable { sourceId to fetchSource(sourceId, settings) }
            }
            val futures = executor.invokeAll(tasks, 35, TimeUnit.SECONDS)
            futures.forEachIndexed { index, future ->
                val sourceId = sourceIds[index]
                val outcome = runCatching { future.get() }.getOrNull()
                if (outcome == null) {
                    failures[sourceId] = "请求超时"
                    return@forEachIndexed
                }
                outcome.second.fold(
                    onSuccess = { results += it },
                    onFailure = { error ->
                        failures[sourceId] = error.message ?: "来源抓取失败"
                    },
                )
            }
        } finally {
            executor.shutdownNow()
        }
        return SourceFetchBatch(results, failures)
    }

    private fun fetchOfficial(settings: AppSettings): Result<SourceFetchResult> = runCatching {
        require(settings.ipv4Enabled || settings.ipv6Enabled) {
            "IPv4 与 IPv6 均未启用"
        }
        val body = fetchText(CLOUDFLARE_IPS_URL).getOrThrow()
        val result = JSONObject(body).optJSONObject("result")
            ?: error("Cloudflare 返回缺少 result")
        val lines = linkedSetOf<String>()
        if (settings.ipv4Enabled) {
            val cidrs = result.optJSONArray("ipv4_cidrs")
            for (index in 0 until (cidrs?.length() ?: 0)) {
                sampleIpv4(cidrs?.optString(index).orEmpty())?.let(lines::add)
            }
        }
        if (settings.ipv6Enabled) {
            val cidrs = result.optJSONArray("ipv6_cidrs")
            for (index in 0 until (cidrs?.length() ?: 0)) {
                sampleIpv6(cidrs?.optString(index).orEmpty())?.let { lines.add("[$it]") }
            }
        }
        require(lines.isNotEmpty()) { "Cloudflare 官方网段解析结果为空" }
        SourceFetchResult(
            sourceId = "official",
            text = lines.joinToString("\n"),
            region = "",
            status = "官方网段已同步，共 ${lines.size} 个候选",
        )
    }

    private fun fetchGithub(): Result<SourceFetchResult> = runCatching {
        val fetched = fetchConcurrently(communityUrls)
        require(fetched.isNotEmpty()) {
            val reasons = fetchConcurrentlyFailures.take(3).joinToString("；")
            "GitHub 社区来源全部失败${if (reasons.isBlank()) "" else "：$reasons"}"
        }
        val text = fetched
            .map { it.second }
            .filter { it.isNotBlank() }
            .joinToString("\n")
        require(text.isNotBlank()) { "GitHub 社区来源返回空内容" }
        SourceFetchResult(
            sourceId = "github",
            text = text,
            region = "",
            status = "社区来源已同步，${fetched.size}/${communityUrls.size} 个文件",
        )
    }

    private fun fetchCm(): Result<SourceFetchResult> = runCatching {
        val text = fetchText(CM_TXT_URL).getOrElse {
            fetchText(CM_JSON_URL).getOrThrow()
        }
        require(text.isNotBlank()) { "CM 来源返回空内容" }
        SourceFetchResult(
            sourceId = "cm",
            text = text,
            region = "",
            status = "CM 来源已同步",
        )
    }

    @Volatile
    private var fetchConcurrentlyFailures: List<String> = emptyList()

    private fun fetchConcurrently(urls: List<String>): List<Pair<String, String>> {
        val failures = java.util.Collections.synchronizedList(mutableListOf<String>())
        fetchConcurrentlyFailures = failures
        val executor = Executors.newFixedThreadPool(4) { runnable ->
            Thread(runnable, "mikasa-source-fetch").apply { isDaemon = true }
        }
        return try {
            val tasks = urls.map { url ->
                Callable {
                    fetchText(url).fold(
                        onSuccess = { url to it },
                        onFailure = {
                            failures += "$url：${it.message ?: "请求失败"}"
                            null
                        },
                    )
                }
            }
            val futures = executor.invokeAll(tasks, 15, TimeUnit.SECONDS)
            futures.mapNotNull { future ->
                runCatching { future.get() }.getOrNull()
            }
        } finally {
            executor.shutdownNow()
        }
    }

    private fun fetchText(url: String, maxBytes: Int = MAX_BYTES): Result<String> = runCatching {
        val connection = (URL(url).openConnection() as HttpURLConnection).apply {
            requestMethod = "GET"
            connectTimeout = TIMEOUT_MS
            readTimeout = TIMEOUT_MS
            instanceFollowRedirects = true
            setRequestProperty("User-Agent", USER_AGENT)
            setRequestProperty("Accept", "*/*")
        }
        try {
            val code = connection.responseCode
            if (code !in 200..299) {
                val detail = connection.errorStream
                    ?.bufferedReader(Charsets.UTF_8)
                    ?.use { it.readText().take(240) }
                    .orEmpty()
                error("HTTP $code${if (detail.isBlank()) "" else "：$detail"}")
            }
            val bytes = connection.inputStream.use { input ->
                val output = ByteArrayOutputStream()
                val buffer = ByteArray(16 * 1024)
                var total = 0
                while (true) {
                    val count = input.read(buffer)
                    if (count < 0) break
                    total += count
                    if (total > maxBytes) {
                        error("响应超过 ${maxBytes / 1024 / 1024}MB 限制")
                    }
                    output.write(buffer, 0, count)
                }
                output.toByteArray()
            }
            String(bytes, Charsets.UTF_8)
        } finally {
            connection.disconnect()
        }
    }

    private fun sampleIpv4(cidr: String): String? {
        val parts = cidr.split('/', limit = 2)
        if (parts.size != 2) return null
        val prefix = parts[1].toIntOrNull() ?: return null
        if (prefix !in 0..32) return null
        val address = runCatching { InetAddress.getByName(parts[0]) }.getOrNull() ?: return null
        val bytes = address.address
        if (bytes.size != 4) return null
        val base = ((bytes[0].toLong() and 0xFF) shl 24) or
            ((bytes[1].toLong() and 0xFF) shl 16) or
            ((bytes[2].toLong() and 0xFF) shl 8) or
            (bytes[3].toLong() and 0xFF)
        val hostBits = 32 - prefix
        if (hostBits <= 0) return formatIpv4(base)
        val maxOffset = (1L shl hostBits) - 1
        if (maxOffset <= 1) return formatIpv4(base)
        val offset = 1L + randomLongBounded(maxOffset - 1)
        return formatIpv4((base + offset) and 0xFFFFFFFFL)
    }

    private fun sampleIpv6(cidr: String): String? {
        val parts = cidr.split('/', limit = 2)
        if (parts.size != 2) return null
        val prefix = parts[1].toIntOrNull() ?: return null
        if (prefix !in 0..128) return null
        val address = runCatching { InetAddress.getByName(parts[0]) }.getOrNull() ?: return null
        val bytes = address.address
        if (bytes.size != 16) return null
        val base = BigInteger(1, bytes)
        val hostBits = 128 - prefix
        if (hostBits <= 0) return formatIpv6(base)
        val bound = BigInteger.ONE.shiftLeft(hostBits)
        val offset = BigInteger(hostBits.coerceAtLeast(1), Random()).mod(bound)
        return formatIpv6(base.add(offset))
    }

    private fun randomLongBounded(bound: Long): Long {
        if (bound <= 0) return 0
        val random = Random()
        var value: Long
        do {
            value = random.nextLong()
        } while (value < 0 || value > bound)
        return value
    }

    private fun formatIpv4(value: Long): String {
        val safe = value and 0xFFFFFFFFL
        return listOf(
            (safe ushr 24) and 0xFF,
            (safe ushr 16) and 0xFF,
            (safe ushr 8) and 0xFF,
            safe and 0xFF,
        ).joinToString(".")
    }

    private fun formatIpv6(value: BigInteger): String {
        val raw = value.toByteArray()
        val bytes = ByteArray(16)
        val source = if (raw.size > 16) raw.copyOfRange(raw.size - 16, raw.size) else raw
        source.copyInto(bytes, 16 - source.size)
        return InetAddress.getByAddress(bytes).hostAddress
    }
}
