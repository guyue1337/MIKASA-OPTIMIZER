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
import java.io.File
import java.net.HttpURLConnection
import java.net.URL

const val ANDROID_UPDATE_RELEASE_API =
    "https://api.github.com/repos/guyue1337/MIKASA-OPTIMIZER/releases/latest"
const val ANDROID_UPDATE_RELEASE_FALLBACK =
    "https://github.com/guyue1337/MIKASA-OPTIMIZER/releases/latest"
const val ANDROID_UPDATE_DOWNLOAD_PREFIX =
    "https://github.com/guyue1337/MIKASA-OPTIMIZER/releases/download/"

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
)

internal fun parseAndroidVersion(raw: String): AndroidVersionParts? {
    val trimmed = raw.trim().removePrefix("v").removePrefix("V")
    if (trimmed.isEmpty()) return null
    val core = trimmed.substringBefore('-').substringBefore('+')
    val chunks = core.split('.').take(3)
    if (chunks.isEmpty() || chunks[0].toIntOrNull() == null) return null
    return AndroidVersionParts(
        major = chunks[0].toIntOrNull() ?: return null,
        minor = chunks.getOrNull(1)?.toIntOrNull() ?: if (chunks.size > 1) return null else 0,
        patch = chunks.getOrNull(2)?.toIntOrNull() ?: if (chunks.size > 2) return null else 0,
        prerelease = trimmed.substringAfter(core, "").startsWith("-"),
    )
}

internal fun isNewerAndroidVersion(latest: String, current: String): Boolean {
    val latestParts = parseAndroidVersion(latest) ?: return false
    val currentParts = parseAndroidVersion(current) ?: return false
    val latestCore = listOf(latestParts.major, latestParts.minor, latestParts.patch)
    val currentCore = listOf(currentParts.major, currentParts.minor, currentParts.patch)
    for (index in latestCore.indices) {
        if (latestCore[index] != currentCore[index]) {
            return latestCore[index] > currentCore[index]
        }
    }
    return !latestParts.prerelease && currentParts.prerelease
}

internal fun parseAndroidReleasePayload(
    payload: String,
    currentVersion: String,
): AndroidUpdateInfo {
    val release = JSONObject(payload)
    val tag = release.optString("tag_name").trim()
    require(tag.isNotEmpty()) { "GitHub 发布信息缺少版本号" }
    val latestVersion = tag.removePrefix("v").removePrefix("V")
    val releaseUrl = release.optString("html_url")
        .takeIf { it.startsWith("https://github.com/guyue1337/MIKASA-OPTIMIZER/") }
        ?: ANDROID_UPDATE_RELEASE_FALLBACK
    val assets = release.optJSONArray("assets")
    var selectedUrl: String? = null
    var selectedName: String? = null
    var selectedSize = 0L
    if (assets != null) {
        for (index in 0 until assets.length()) {
            val asset = assets.optJSONObject(index) ?: continue
            val name = asset.optString("name").trim()
            val url = asset.optString("browser_download_url").trim()
            if (
                name.endsWith(".apk", ignoreCase = true) &&
                url.startsWith(ANDROID_UPDATE_DOWNLOAD_PREFIX)
            ) {
                selectedUrl = url
                selectedName = name
                selectedSize = asset.optLong("size", 0L)
                break
            }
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
        apkUrl = selectedUrl,
        apkName = selectedName,
        apkSize = selectedSize,
    )
}

class AndroidUpdateManager(context: Context) {
    private val appContext = context.applicationContext
    private val preferences = appContext.getSharedPreferences(
        "mikasa_update_preferences",
        Context.MODE_PRIVATE,
    )

    var autoCheckEnabled: Boolean
        get() = preferences.getBoolean(KEY_AUTO_CHECK, true)
        set(value) {
            preferences.edit().putBoolean(KEY_AUTO_CHECK, value).apply()
        }

    suspend fun checkForUpdate(): AndroidUpdateInfo = withContext(Dispatchers.IO) {
        val connection = openOfficialConnection(ANDROID_UPDATE_RELEASE_API)
        try {
            connection.setRequestProperty("Accept", "application/vnd.github+json")
            connection.setRequestProperty("X-GitHub-Api-Version", "2022-11-28")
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
        val url = info.apkUrl ?: error("当前版本没有可用的 Android 安装包")
        require(url.startsWith(ANDROID_UPDATE_DOWNLOAD_PREFIX)) {
            "安装包地址不属于官方 GitHub 仓库"
        }
        val safeName = info.apkName
            .orEmpty()
            .replace(Regex("[^A-Za-z0-9._-]"), "_")
            .takeIf { it.endsWith(".apk", ignoreCase = true) }
            ?: "MIKASA_OPTIMIZER_${info.latestVersion}_android.apk"
        val directory = File(appContext.filesDir, "updates").apply { mkdirs() }
        val target = File(directory, safeName)
        val partial = File(directory, "$safeName.part")
        if (partial.exists()) partial.delete()

        val connection = openOfficialConnection(url)
        try {
            connection.setRequestProperty("Accept", "application/octet-stream")
            val code = connection.responseCode
            if (code !in 200..299) error("下载安装包失败：HTTP $code")
            val total = connection.contentLengthLong
            var downloaded = 0L
            onProgress(if (total > 0) 0 else -1)
            connection.inputStream.use { input ->
                partial.outputStream().use { output ->
                    val buffer = ByteArray(64 * 1024)
                    while (true) {
                        val count = input.read(buffer)
                        if (count < 0) break
                        output.write(buffer, 0, count)
                        downloaded += count
                        if (total > 0) {
                            onProgress(((downloaded * 100L) / total).coerceIn(0L, 100L).toInt())
                        }
                    }
                }
            }
            if (downloaded <= 0L) error("下载到的安装包为空")
            if (total > 0 && downloaded != total) error("安装包下载不完整，请重试")
            if (target.exists()) target.delete()
            if (!partial.renameTo(target)) {
                partial.copyTo(target, overwrite = true)
                partial.delete()
            }
            onProgress(100)
            target
        } catch (error: Throwable) {
            partial.delete()
            throw error
        } finally {
            connection.disconnect()
        }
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
        val safeUrl = url?.takeIf {
            it.startsWith("https://github.com/guyue1337/MIKASA-OPTIMIZER/")
        } ?: ANDROID_UPDATE_RELEASE_FALLBACK
        appContext.startActivity(
            Intent(Intent.ACTION_VIEW, Uri.parse(safeUrl))
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
        )
    }

    private fun openOfficialConnection(
        initialUrl: String,
        redirects: Int = 0,
    ): HttpURLConnection {
        val connection = URL(initialUrl).openConnection() as HttpURLConnection
        connection.instanceFollowRedirects = false
        connection.connectTimeout = 15_000
        connection.readTimeout = 90_000
        connection.setRequestProperty(
            "User-Agent",
            "MikasaOptimizerAndroid/${BuildConfig.VERSION_NAME}",
        )
        val code = connection.responseCode
        if (code in 301..308 && redirects < 5) {
            val location = connection.getHeaderField("Location")
                ?: error("更新服务器返回了无效跳转")
            connection.disconnect()
            val nextUrl = URL(URL(initialUrl), location).toString()
            require(nextUrl.startsWith("https://")) { "更新地址必须使用 HTTPS" }
            return openOfficialConnection(nextUrl, redirects + 1)
        }
        return connection
    }

    private companion object {
        const val KEY_AUTO_CHECK = "auto_check_updates"
    }
}
