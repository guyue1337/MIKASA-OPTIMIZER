package com.mikasa.optimizer.core

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import androidx.core.content.FileProvider
import com.mikasa.optimizer.BuildConfig
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URI
import java.net.URISyntaxException
import java.net.URL
import java.net.URLDecoder
import java.security.MessageDigest
import java.util.Locale

const val ANDROID_UPDATE_RELEASE_API =
    "https://api.github.com/repos/guyue1337/MIKASA-OPTIMIZER/releases/latest"
const val ANDROID_UPDATE_RELEASE_FALLBACK =
    "https://github.com/guyue1337/MIKASA-OPTIMIZER/releases/latest"
const val ANDROID_UPDATE_DOWNLOAD_PREFIX =
    "https://github.com/guyue1337/MIKASA-OPTIMIZER/releases/download/"

private const val SHA256SUMS_ASSET_NAME = "SHA256SUMS.txt"
private const val RELEASE_DOWNLOAD_PATH_PREFIX =
    "/guyue1337/MIKASA-OPTIMIZER/releases/download/"
private const val MAX_REDIRECTS = 5
private const val MAX_CHECKSUM_MANIFEST_BYTES = 256 * 1024

internal val OFFICIAL_GITHUB_UPDATE_HOSTS: Set<String> = setOf(
    "api.github.com",
    "github.com",
    "objects.githubusercontent.com",
    "release-assets.githubusercontent.com",
)

internal val REDIRECT_HTTP_CODES: Set<Int> = setOf(301, 302, 303, 307, 308)

data class AndroidUpdateInfo(
    val currentVersion: String,
    val latestVersion: String,
    val hasUpdate: Boolean,
    val releaseUrl: String,
    val releaseName: String,
    val publishedAt: String,
    val notes: String,
    val apkUrl: String?,
    val apkName: String?,
    val apkSize: Long,
    val checksumsUrl: String? = null,
)

data class AndroidUpdateState(
    val checking: Boolean = false,
    val info: AndroidUpdateInfo? = null,
    val error: String = "",
    val checkedAt: Long = 0L,
    val autoCheckEnabled: Boolean = true,
    val downloading: Boolean = false,
    val downloadProgress: Int = -1,
    val downloadedPath: String = "",
)

internal data class AndroidVersionParts(
    val major: Int,
    val minor: Int,
    val patch: Int,
    val prerelease: Boolean,
    val prereleaseIdentifiers: List<String> = emptyList(),
)

private val SEMVER_PATTERN = Regex(
    """^[vV]?(0|[1-9]\d*)\.(0|[1-9]\d*)\.(0|[1-9]\d*)""" +
        """(?:-((?:0|[1-9]\d*|\d*[A-Za-z-][0-9A-Za-z-]*)""" +
        """(?:\.(?:0|[1-9]\d*|\d*[A-Za-z-][0-9A-Za-z-]*))*))?""" +
        """(?:\+([0-9A-Za-z-]+(?:\.[0-9A-Za-z-]+)*))?$""",
)

internal fun parseAndroidVersion(raw: String): AndroidVersionParts? {
    val match = SEMVER_PATTERN.matchEntire(raw.trim()) ?: return null
    val major = match.groupValues[1].toIntOrNull() ?: return null
    val minor = match.groupValues[2].toIntOrNull() ?: return null
    val patch = match.groupValues[3].toIntOrNull() ?: return null
    val prerelease = match.groupValues[4]
    return AndroidVersionParts(
        major = major,
        minor = minor,
        patch = patch,
        prerelease = prerelease.isNotEmpty(),
        prereleaseIdentifiers = if (prerelease.isEmpty()) emptyList() else prerelease.split('.'),
    )
}

internal fun isNewerAndroidVersion(latest: String, current: String): Boolean {
    val latestParts = parseAndroidVersion(latest) ?: return false
    val currentParts = parseAndroidVersion(current) ?: return false
    val majorComparison = latestParts.major.compareTo(currentParts.major)
    if (majorComparison != 0) return majorComparison > 0
    val minorComparison = latestParts.minor.compareTo(currentParts.minor)
    if (minorComparison != 0) return minorComparison > 0
    val patchComparison = latestParts.patch.compareTo(currentParts.patch)
    if (patchComparison != 0) return patchComparison > 0
    return comparePrerelease(latestParts.prereleaseIdentifiers, currentParts.prereleaseIdentifiers) > 0
}

private fun comparePrerelease(latest: List<String>, current: List<String>): Int {
    if (latest.isEmpty() && current.isEmpty()) return 0
    if (latest.isEmpty()) return 1
    if (current.isEmpty()) return -1
    val shared = minOf(latest.size, current.size)
    for (index in 0 until shared) {
        val left = latest[index]
        val right = current[index]
        if (left == right) continue
        val leftNumeric = left.all { it.isDigit() }
        val rightNumeric = right.all { it.isDigit() }
        return when {
            leftNumeric && rightNumeric ->
                if (left.length != right.length) {
                    left.length.compareTo(right.length)
                } else {
                    left.compareTo(right)
                }
            leftNumeric -> -1
            rightNumeric -> 1
            else -> left.compareTo(right)
        }
    }
    return latest.size.compareTo(current.size)
}

internal fun parseOfficialUpdateUrl(rawUrl: String): URL {
    val uri = try {
        URI(rawUrl)
    } catch (error: URISyntaxException) {
        throw IllegalArgumentException("更新地址格式无效：$rawUrl", error)
    }
    require(uri.scheme.equals("https", ignoreCase = true)) { "更新地址必须使用 HTTPS" }
    require(uri.userInfo == null) { "更新地址不能包含用户信息" }
    val host = uri.host?.lowercase(Locale.ROOT)
    require(!host.isNullOrEmpty() && host in OFFICIAL_GITHUB_UPDATE_HOSTS) {
        "更新地址主机不受信任：${host ?: "unknown"}（仅允许 GitHub 官方主机）"
    }
    require(uri.port == -1 || uri.port == 443) { "更新地址端口不受信任：${uri.port}" }
    return try {
        uri.toURL()
    } catch (error: Exception) {
        throw IllegalArgumentException("更新地址格式无效：$rawUrl", error)
    }
}

internal fun isOfficialReleaseAssetUrl(rawUrl: String): Boolean {
    val uri = runCatching { URI(rawUrl) }.getOrNull() ?: return false
    if (!uri.scheme.equals("https", ignoreCase = true)) return false
    if (!uri.host.equals("github.com", ignoreCase = true)) return false
    if (uri.userInfo != null) return false
    if (uri.port != -1 && uri.port != 443) return false
    val path = uri.rawPath ?: return false
    if (!path.startsWith(RELEASE_DOWNLOAD_PATH_PREFIX)) return false
    if (path.length <= RELEASE_DOWNLOAD_PATH_PREFIX.length) return false
    val remainder = path.removePrefix(RELEASE_DOWNLOAD_PATH_PREFIX)
    val segments = remainder.split('/')
    if (segments.size < 2) return false
    return segments.none { segment ->
        if (segment.isEmpty()) return@none true
        val decoded = runCatching { URLDecoder.decode(segment, "UTF-8") }.getOrDefault(segment)
        decoded == "." || decoded == ".." || decoded.contains('/') || decoded.contains('\\')
    }
}

internal fun isSameReleaseAssetDirectory(firstUrl: String, secondUrl: String): Boolean {
    val firstDirectory = firstUrl.substringBeforeLast('/', "")
    val secondDirectory = secondUrl.substringBeforeLast('/', "")
    return firstDirectory.isNotEmpty() && firstDirectory == secondDirectory
}

internal fun isOfficialReleasePageUrl(rawUrl: String): Boolean {
    val uri = runCatching { URI(rawUrl) }.getOrNull() ?: return false
    if (!uri.scheme.equals("https", ignoreCase = true)) return false
    if (!uri.host.equals("github.com", ignoreCase = true)) return false
    if (uri.userInfo != null) return false
    if (uri.port != -1 && uri.port != 443) return false
    val path = uri.rawPath ?: return false
    return path == "/guyue1337/MIKASA-OPTIMIZER/releases" ||
        path.startsWith("/guyue1337/MIKASA-OPTIMIZER/releases/")
}

internal fun releaseAssetFileName(rawUrl: String): String {
    val path = runCatching { URI(rawUrl).rawPath }.getOrNull() ?: rawUrl.substringBefore('?')
    return path.substringAfterLast('/')
}

internal class AndroidUpdateHttpClient(
    private val urlParser: (String) -> URL = ::parseOfficialUpdateUrl,
    private val connectTimeoutMs: Int = 15_000,
    private val readTimeoutMs: Int = 90_000,
    private val maxRedirects: Int = MAX_REDIRECTS,
) {
    fun open(initialUrl: String, headers: Map<String, String>): HttpURLConnection {
        var currentUrl = urlParser(initialUrl)
        var redirects = 0
        while (true) {
            val connection = currentUrl.openConnection() as? HttpURLConnection
                ?: throw IllegalArgumentException("更新地址不支持 HTTP 协议：$currentUrl")
            try {
                connection.instanceFollowRedirects = false
                connection.useCaches = false
                connection.connectTimeout = connectTimeoutMs
                connection.readTimeout = readTimeoutMs
                for ((name, value) in headers) {
                    connection.setRequestProperty(name, value)
                }
                val code = connection.responseCode
                if (code in REDIRECT_HTTP_CODES) {
                    if (redirects >= maxRedirects) error("更新地址重定向次数过多")
                    val location = connection.getHeaderField("Location")
                        ?.trim()
                        ?.takeIf { it.isNotEmpty() }
                        ?: error("更新服务器返回了无效跳转")
                    val nextUrl = urlParser(resolveRedirectUrl(currentUrl, location))
                    connection.disconnect()
                    currentUrl = nextUrl
                    redirects += 1
                    continue
                }
                return connection
            } catch (error: Throwable) {
                connection.disconnect()
                throw error
            }
        }
    }

    private fun resolveRedirectUrl(currentUrl: URL, location: String): String {
        val resolved = try {
            URI(currentUrl.toExternalForm()).resolve(location)
        } catch (error: Exception) {
            throw IllegalArgumentException("更新服务器返回了无效跳转：$location", error)
        }
        return resolved.toString()
    }
}

private val SHA256SUMS_LINE_PATTERN = Regex("""^([0-9a-fA-F]{64})[ \t]+\*?(.+)$""")

internal fun parseSha256ChecksumManifest(content: String): Map<String, String> {
    val entries = LinkedHashMap<String, String>()
    for (rawLine in content.lineSequence()) {
        val line = rawLine.trim()
        if (line.isEmpty() || line.startsWith("#")) continue
        val match = SHA256SUMS_LINE_PATTERN.matchEntire(line) ?: continue
        val fileName = match.groupValues[2].trim().removePrefix("./")
        if (fileName.isEmpty()) continue
        val hash = match.groupValues[1].lowercase(Locale.ROOT)
        val existing = entries[fileName]
        if (existing != null && existing != hash) {
            error("SHA256SUMS.txt 中 $fileName 存在冲突的校验值")
        }
        entries[fileName] = hash
    }
    return entries
}

internal fun parseSha256ForAsset(
    content: String,
    expectedAssetName: String,
    fallbackName: String? = null,
): String? {
    val entries = parseSha256ChecksumManifest(content)
    entries[expectedAssetName]?.let { return it }
    if (!fallbackName.isNullOrBlank()) entries[fallbackName]?.let { return it }
    return null
}

internal class AndroidUpdateDownloader(
    private val httpClient: AndroidUpdateHttpClient,
    private val userAgent: String,
    private val isTrustedAssetUrl: (String) -> Boolean = ::isOfficialReleaseAssetUrl,
    private val maxChecksumBytes: Int = MAX_CHECKSUM_MANIFEST_BYTES,
) {
    fun download(
        info: AndroidUpdateInfo,
        directory: File,
        onProgress: (Int) -> Unit,
    ): File {
        val apkUrl = info.apkUrl ?: error("当前版本没有可用的 Android 安装包")
        require(isTrustedAssetUrl(apkUrl)) { "安装包地址不属于官方 GitHub 仓库" }
        val checksumsUrl = info.checksumsUrl
            ?: error("该版本发布缺少 SHA256SUMS.txt，无法校验安装包完整性")
        require(isTrustedAssetUrl(checksumsUrl)) { "SHA256SUMS.txt 地址不属于官方 GitHub 仓库" }
        require(isSameReleaseAssetDirectory(apkUrl, checksumsUrl)) {
            "SHA256SUMS.txt 与安装包不属于同一发布版本"
        }
        require(releaseAssetFileName(checksumsUrl).equals(SHA256SUMS_ASSET_NAME, ignoreCase = true)) {
            "校验文件地址不是 SHA256SUMS.txt"
        }

        val desiredName = info.apkName?.trim().orEmpty().ifEmpty {
            "MIKASA_OPTIMIZER_${info.latestVersion}_android.apk"
        }
        val safeName = desiredName
            .substringAfterLast('/')
            .substringAfterLast('\\')
            .replace(Regex("[^A-Za-z0-9._-]"), "_")
            .takeIf { it.endsWith(".apk", ignoreCase = true) && it.length > 4 }
            ?: "MIKASA_OPTIMIZER_update_android.apk"
        val expectedAssetName = info.apkName?.trim()?.takeIf { it.isNotEmpty() } ?: safeName

        if (!directory.exists() && !directory.mkdirs()) {
            error("无法创建更新目录：${directory.absolutePath}")
        }
        val target = File(directory, safeName)
        val partial = File(directory, "$safeName.part")
        if (partial.exists()) partial.delete()

        try {
            val digest = MessageDigest.getInstance("SHA-256")
            var downloaded = 0L
            val connection = httpClient.open(
                apkUrl,
                mapOf(
                    "User-Agent" to userAgent,
                    "Accept" to "application/octet-stream",
                    "Accept-Encoding" to "identity",
                ),
            )
            try {
                val code = connection.responseCode
                if (code !in 200..299) error("下载安装包失败：HTTP $code")
                val total = connection.contentLengthLong
                onProgress(if (total > 0) 0 else -1)
                connection.inputStream.use { input ->
                    partial.outputStream().use { output ->
                        val buffer = ByteArray(64 * 1024)
                        while (true) {
                            val count = input.read(buffer)
                            if (count < 0) break
                            output.write(buffer, 0, count)
                            digest.update(buffer, 0, count)
                            downloaded += count
                            if (total > 0) {
                                onProgress(((downloaded * 100L) / total).coerceIn(0L, 99L).toInt())
                            }
                        }
                    }
                }
                if (downloaded <= 0L) error("下载到的安装包为空")
                if (total > 0 && downloaded != total) error("安装包下载不完整，请重试")
                if (info.apkSize > 0L && downloaded != info.apkSize) {
                    error("安装包大小与发布信息不一致，请重试")
                }
            } finally {
                connection.disconnect()
            }

            val expectedSha256 = fetchExpectedSha256(checksumsUrl, expectedAssetName, safeName)
            val actualSha256 = digest.digest().toLowerHex()
            if (!expectedSha256.equals(actualSha256, ignoreCase = true)) {
                error(
                    "安装包 SHA-256 校验失败（期望 $expectedSha256，实际 $actualSha256），" +
                        "已删除未通过校验的文件，请重试",
                )
            }

            if (target.exists() && !target.delete()) {
                error("无法替换旧的更新安装包：${target.absolutePath}")
            }
            if (!partial.renameTo(target)) {
                partial.copyTo(target, overwrite = true)
                partial.delete()
            }
            onProgress(100)
            return target
        } catch (error: Throwable) {
            partial.delete()
            target.delete()
            throw error
        }
    }

    private fun fetchExpectedSha256(
        checksumsUrl: String,
        expectedAssetName: String,
        safeName: String,
    ): String {
        val connection = httpClient.open(
            checksumsUrl,
            mapOf(
                "User-Agent" to userAgent,
                "Accept" to "text/plain, */*",
                "Accept-Encoding" to "identity",
            ),
        )
        try {
            val code = connection.responseCode
            if (code !in 200..299) error("获取 SHA256SUMS.txt 失败：HTTP $code")
            val text = readLimitedText(connection.inputStream, maxChecksumBytes)
            return parseSha256ForAsset(text, expectedAssetName, safeName)
                ?: error("SHA256SUMS.txt 中未找到 $expectedAssetName 的 SHA-256 校验值")
        } finally {
            connection.disconnect()
        }
    }

    private fun readLimitedText(stream: InputStream, maxBytes: Int): String {
        val output = ByteArrayOutputStream()
        val buffer = ByteArray(8 * 1024)
        stream.use { input ->
            while (true) {
                val count = input.read(buffer)
                if (count < 0) break
                if (output.size() + count > maxBytes) {
                    error("SHA256SUMS.txt 内容异常（超过大小限制）")
                }
                output.write(buffer, 0, count)
            }
        }
        return output.toString(Charsets.UTF_8.name())
    }
}

private fun ByteArray.toLowerHex(): String {
    val digits = "0123456789abcdef"
    return buildString(size * 2) {
        for (byte in this@toLowerHex) {
            val value = byte.toInt() and 0xFF
            append(digits[value ushr 4])
            append(digits[value and 0x0F])
        }
    }
}

internal data class AndroidReleaseAsset(
    val name: String,
    val url: String,
    val size: Long,
)

internal fun selectAndroidApkAsset(
    latestVersion: String,
    assets: List<AndroidReleaseAsset>,
): AndroidReleaseAsset? {
    val expectedName = "MIKASA_OPTIMIZER_${latestVersion}_android.apk"
    val apkAssets = assets.filter { asset ->
        asset.name.endsWith(".apk", ignoreCase = true)
    }
    return apkAssets.firstOrNull { asset ->
        asset.name.equals(expectedName, ignoreCase = true)
    }
}

internal fun parseAndroidReleasePayload(
    payload: String,
    currentVersion: String,
): AndroidUpdateInfo {
    val release = JSONObject(payload)
    val tag = release.optString("tag_name").trim()
    require(tag.isNotEmpty()) { "GitHub 发布信息缺少版本号" }
    val latestVersion = if (tag.startsWith("v", ignoreCase = true)) tag.substring(1) else tag
    val releaseUrl = release.optString("html_url")
        .takeIf { it.startsWith("https://github.com/guyue1337/MIKASA-OPTIMIZER/") }
        ?: ANDROID_UPDATE_RELEASE_FALLBACK
    val assets = release.optJSONArray("assets")
    val availableAssets = mutableListOf<AndroidReleaseAsset>()
    if (assets != null) {
        for (index in 0 until assets.length()) {
            val asset = assets.optJSONObject(index) ?: continue
            val name = asset.optString("name").trim()
            val url = asset.optString("browser_download_url").trim()
            if (name.isNotEmpty() && isOfficialReleaseAssetUrl(url)) {
                availableAssets += AndroidReleaseAsset(
                    name = name,
                    url = url,
                    size = asset.optLong("size", 0L),
                )
            }
        }
    }
    val apkAsset = selectAndroidApkAsset(latestVersion, availableAssets)
    val apkDirectory = apkAsset?.url?.substringBeforeLast('/', "")
    val checksumsAsset = apkAsset?.let {
        availableAssets.firstOrNull { candidate ->
            candidate.name.equals(SHA256SUMS_ASSET_NAME, ignoreCase = true) &&
                candidate.url.substringBeforeLast('/', "") == apkDirectory
        }
    }
    return AndroidUpdateInfo(
        currentVersion = currentVersion,
        latestVersion = latestVersion,
        hasUpdate = isNewerAndroidVersion(latestVersion, currentVersion),
        releaseUrl = releaseUrl,
        releaseName = release.optString("name").trim().ifEmpty {
            "MIKASA OPTIMIZER v$latestVersion"
        },
        publishedAt = release.optString("published_at").trim(),
        notes = release.optString("body").trim().take(3000),
        apkUrl = apkAsset?.url,
        apkName = apkAsset?.name,
        apkSize = apkAsset?.size ?: 0L,
        checksumsUrl = checksumsAsset?.url,
    )
}

class AndroidUpdateManager(context: Context) {
    private val appContext = context.applicationContext
    private val preferences = appContext.getSharedPreferences(
        "mikasa_update_preferences",
        Context.MODE_PRIVATE,
    )
    private val userAgent = "MikasaOptimizerAndroid/${BuildConfig.VERSION_NAME}"
    private val httpClient = AndroidUpdateHttpClient()
    private val downloader = AndroidUpdateDownloader(httpClient, userAgent)

    var autoCheckEnabled: Boolean
        get() = preferences.getBoolean(KEY_AUTO_CHECK, true)
        set(value) {
            preferences.edit().putBoolean(KEY_AUTO_CHECK, value).apply()
        }

    suspend fun checkForUpdate(): AndroidUpdateInfo = withContext(Dispatchers.IO) {
        val connection = httpClient.open(
            ANDROID_UPDATE_RELEASE_API,
            mapOf(
                "User-Agent" to userAgent,
                "Accept" to "application/vnd.github+json",
                "X-GitHub-Api-Version" to "2022-11-28",
            ),
        )
        try {
            val code = connection.responseCode
            val stream = if (code in 200..299) connection.inputStream else connection.errorStream
            val body = stream?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }.orEmpty()
            if (code !in 200..299) {
                val detail = runCatching {
                    JSONObject(body).optString("message")
                }.getOrDefault("")
                when {
                    code == 404 -> error("未找到公开的版本发布记录（404）")
                    code == 403 && detail.contains("rate limit", ignoreCase = true) ->
                        error("GitHub API 请求过于频繁，请稍后再试")
                    else -> error(
                        "检查更新失败：GitHub 返回 HTTP $code" +
                            if (detail.isBlank()) "" else " · $detail",
                    )
                }
            }
            parseAndroidReleasePayload(body, BuildConfig.VERSION_NAME)
        } finally {
            connection.disconnect()
        }
    }

    suspend fun downloadApk(
        info: AndroidUpdateInfo,
        onProgress: (Int) -> Unit,
    ): File = withContext(Dispatchers.IO) {
        val directory = File(appContext.filesDir, "updates")
        downloader.download(info, directory, onProgress)
    }

    fun canInstallPackages(): Boolean = appContext.packageManager.canRequestPackageInstalls()

    fun createInstallPermissionIntent(): Intent = Intent(
        Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
        Uri.parse("package:${appContext.packageName}"),
    ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)

    fun installDownloadedApk(file: File): Result<Unit> = runCatching {
        require(file.isFile) { "更新安装包不存在，请重新下载" }
        require(canInstallPackages()) { "请先允许本应用安装未知来源应用" }
        val uri = FileProvider.getUriForFile(
            appContext,
            "${appContext.packageName}.fileprovider",
            file,
        )
        val intent = Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(uri, "application/vnd.android.package-archive")
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        appContext.startActivity(intent)
    }

    fun openReleasePage(url: String?): Result<Unit> = runCatching {
        val safeUrl = url?.takeIf(::isOfficialReleasePageUrl) ?: ANDROID_UPDATE_RELEASE_FALLBACK
        appContext.startActivity(
            Intent(Intent.ACTION_VIEW, Uri.parse(safeUrl))
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
        )
    }

    private companion object {
        const val KEY_AUTO_CHECK = "auto_check_updates"
    }
}
