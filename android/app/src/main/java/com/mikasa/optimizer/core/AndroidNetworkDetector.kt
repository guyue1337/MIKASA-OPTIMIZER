package com.mikasa.optimizer.core

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

object AndroidNetworkDetector {
    private val provinces = listOf(
        "北京" to "北京市",
        "上海" to "上海市",
        "天津" to "天津市",
        "重庆" to "重庆市",
        "河北" to "河北省",
        "山西" to "山西省",
        "辽宁" to "辽宁省",
        "吉林" to "吉林省",
        "黑龙江" to "黑龙江省",
        "江苏" to "江苏省",
        "浙江" to "浙江省",
        "安徽" to "安徽省",
        "福建" to "福建省",
        "江西" to "江西省",
        "山东" to "山东省",
        "河南" to "河南省",
        "湖北" to "湖北省",
        "湖南" to "湖南省",
        "广东" to "广东省",
        "海南" to "海南省",
        "四川" to "四川省",
        "贵州" to "贵州省",
        "云南" to "云南省",
        "陕西" to "陕西省",
        "甘肃" to "甘肃省",
        "青海" to "青海省",
        "台湾" to "台湾省",
        "内蒙古" to "内蒙古自治区",
        "广西" to "广西壮族自治区",
        "西藏" to "西藏自治区",
        "宁夏" to "宁夏回族自治区",
        "新疆" to "新疆维吾尔自治区",
        "香港" to "香港特别行政区",
        "澳门" to "澳门特别行政区",
    )

    private val carriers = listOf(
        "电信" to "中国电信",
        "联通" to "中国联通",
        "移动" to "中国移动",
        "广电" to "中国广电",
        "铁通" to "中国铁通",
        "教育网" to "中国教育网",
        "China Telecom" to "中国电信",
        "China Unicom" to "中国联通",
        "China Mobile" to "中国移动",
        "Unicom" to "中国联通",
        "Telecom" to "中国电信",
        "Mobile" to "中国移动",
    )

    fun detect(context: Context): NetworkInfo {
        val proxyDetected = detectProxy(context)
        val failures = mutableListOf<String>()

        runCatching { detectByIpip(proxyDetected) }
            .onSuccess { return it }
            .onFailure { failures += "ipip.net" }

        runCatching { detectByIpSb(proxyDetected) }
            .onSuccess { return it }
            .onFailure { failures += "ip.sb" }

        runCatching { detectByIpinfo(proxyDetected) }
            .onSuccess { return it }
            .onFailure { failures += "ipinfo.io" }

        throw IllegalStateException(
            "公网出口识别失败（${failures.joinToString("/")}），请检查网络或代理",
        )
    }

    private fun detectByIpip(proxyDetected: Boolean): NetworkInfo {
        val text = fetchText("https://myip.ipip.net")
        require(text.contains("来自于")) { "ipip response missing location" }
        val tail = text.substringAfter("来自于").substringBefore("\n").trim()
        val ip = Regex("""\b(?:\d{1,3}\.){3}\d{1,3}\b""")
            .find(text)
            ?.value
            .orEmpty()
        val province = normalizeProvince(tail).ifBlank { "网络环境未知" }
        val carrier = normalizeCarrier(tail).ifBlank { "运营商未知" }
        return NetworkInfo(
            provider = carrier,
            region = province,
            publicIp = ip.ifBlank { null },
            proxyDetected = proxyDetected,
        )
    }

    private fun detectByIpSb(proxyDetected: Boolean): NetworkInfo {
        val json = JSONObject(fetchText("https://api.ip.sb/geoip"))
        val region = json.optString("region")
            .ifBlank { json.optString("city") }
        val isp = json.optString("isp")
            .ifBlank { json.optString("organization") }
        val province = normalizeProvince(region)
        val carrier = normalizeCarrier(isp)
        require(province.isNotBlank() || carrier.isNotBlank() || json.optString("ip").isNotBlank())
        return NetworkInfo(
            provider = carrier.ifBlank { isp.ifBlank { "运营商未知" } },
            region = province.ifBlank { region.ifBlank { "网络环境未知" } },
            publicIp = json.optString("ip").ifBlank { null },
            proxyDetected = proxyDetected,
        )
    }

    private fun detectByIpinfo(proxyDetected: Boolean): NetworkInfo {
        val json = JSONObject(fetchText("https://ipinfo.io/json"))
        val region = json.optString("region")
            .ifBlank { json.optString("city") }
        val org = json.optString("org")
        val province = normalizeProvince(region)
        val carrier = normalizeCarrier(org)
        require(province.isNotBlank() || carrier.isNotBlank() || json.optString("ip").isNotBlank())
        return NetworkInfo(
            provider = carrier.ifBlank { org.ifBlank { "运营商未知" } },
            region = province.ifBlank { region.ifBlank { "网络环境未知" } },
            publicIp = json.optString("ip").ifBlank { null },
            proxyDetected = proxyDetected,
        )
    }

    private fun fetchText(address: String): String {
        val connection = (URL(address).openConnection() as HttpURLConnection).apply {
            requestMethod = "GET"
            connectTimeout = 6_000
            readTimeout = 8_000
            instanceFollowRedirects = true
            setRequestProperty("Accept", "application/json,text/plain,*/*")
            setRequestProperty("Accept-Language", "zh-CN,zh;q=0.9,en;q=0.7")
            setRequestProperty("User-Agent", "MIKASA-OPTIMIZER-Android/0.1")
        }
        try {
            val code = connection.responseCode
            require(code in 200..299) { "HTTP $code" }
            return connection.inputStream.bufferedReader(Charsets.UTF_8).use { reader ->
                val buffer = CharArray(8_192)
                val output = StringBuilder()
                while (output.length < 64_000) {
                    val count = reader.read(buffer)
                    if (count <= 0) break
                    output.append(buffer, 0, count)
                }
                output.toString()
            }
        } finally {
            connection.disconnect()
        }
    }

    private fun detectProxy(context: Context): Boolean {
        val manager = context.getSystemService(ConnectivityManager::class.java) ?: return false
        val network = manager.activeNetwork ?: return false
        val capabilities = manager.getNetworkCapabilities(network) ?: return false
        val vpn = capabilities.hasTransport(NetworkCapabilities.TRANSPORT_VPN)
        val httpProxy = runCatching {
            manager.defaultProxy?.host?.isNotBlank() == true
        }.getOrDefault(false)
        return vpn || httpProxy
    }

    private fun normalizeProvince(text: String): String =
        provinces.firstOrNull { (needle, _) -> text.contains(needle, ignoreCase = true) }
            ?.second
            .orEmpty()

    private fun normalizeCarrier(text: String): String =
        carriers.firstOrNull { (needle, _) -> text.contains(needle, ignoreCase = true) }
            ?.second
            .orEmpty()
}
