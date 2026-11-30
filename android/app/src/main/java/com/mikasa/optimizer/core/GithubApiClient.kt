package com.mikasa.optimizer.core

import android.util.Base64
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder

data class GithubCheck(
    val ok: Boolean,
    val canWrite: Boolean,
    val defaultBranch: String?,
    val message: String,
)

private data class RepoRef(val owner: String, val name: String)

private data class GithubResponse(val code: Int, val body: String)

private data class ExistingFile(val sha: String, val content: String)

/**
 * Minimal GitHub Contents API client. The token is passed in memory only and
 * is never logged, persisted or included in user-facing errors.
 */
object GithubApiClient {
    private const val API_ROOT = "https://api.github.com"
    private const val USER_AGENT = "MIKASA-OPTIMIZER-Android/0.1"
    private const val MAX_CONTENT_BYTES = 5 * 1024 * 1024
    private const val COMMIT_MESSAGE = "chore: update mikasa results"

    fun check(repo: String, branch: String, token: String): Result<GithubCheck> = runCatching {
        require(token.isNotBlank()) { "GitHub Token 为空" }
        val ref = parseRepo(repo)
        val repository = request(
            method = "GET",
            url = "$API_ROOT/repos/${ref.owner}/${ref.name}",
            token = token,
        )
        if (repository.code !in 200..299) {
            return@runCatching GithubCheck(
                ok = false,
                canWrite = false,
                defaultBranch = null,
                message = githubError("仓库不可访问", repository),
            )
        }

        val repoJson = JSONObject(repository.body)
        val defaultBranch = repoJson.optString("default_branch").ifBlank { "main" }
        val targetBranch = branch.trim().ifBlank { defaultBranch }
        val branchResponse = request(
            method = "GET",
            url = "$API_ROOT/repos/${ref.owner}/${ref.name}/branches/${encodePath(targetBranch)}",
            token = token,
        )
        val branchOk = branchResponse.code in 200..299
        val canWrite = repoJson.optJSONObject("permissions")?.optBoolean("push", false) ?: false
        GithubCheck(
            ok = branchOk,
            canWrite = canWrite,
            defaultBranch = defaultBranch,
            message = when {
                !branchOk -> "分支 $targetBranch 不存在或无权限访问"
                canWrite -> "仓库与分支可写"
                else -> "仓库可访问，但 Token 未返回 push 权限，请确认 Contents 读写权限"
            },
        )
    }

    fun upload(
        repo: String,
        branch: String,
        directory: String,
        token: String,
        files: List<ExportFile>,
        overwrite: Boolean,
    ): Result<GithubUploadResult> = runCatching {
        require(token.isNotBlank()) { "GitHub Token 为空" }
        require(files.isNotEmpty()) { "没有可上传的文件" }
        val ref = parseRepo(repo)
        val targetBranch = branch.trim().ifBlank { "main" }
        val uploadedPaths = mutableListOf<String>()
        val rawUrls = mutableListOf<String>()
        var lastCommitSha: String? = null
        var skipped = 0

        for (file in files) {
            val path = joinPath(directory, file.name)
            val bytes = file.text.toByteArray(Charsets.UTF_8)
            require(bytes.size <= MAX_CONTENT_BYTES) {
                "文件 $path 超过 5MB，请减少导出数量后再上传"
            }

            val existing = existingFile(ref, targetBranch, path, token)
            val content = if (overwrite || existing == null) {
                file.text
            } else {
                mergeContent(file.name, existing.content, file.text)
            }
            if (existing != null && content == existing.content) {
                uploadedPaths += path
                rawUrls += rawUrl(ref, targetBranch, path)
                skipped += 1
                continue
            }

            val payload = JSONObject().apply {
                put("message", COMMIT_MESSAGE)
                put(
                    "content",
                    Base64.encodeToString(content.toByteArray(Charsets.UTF_8), Base64.NO_WRAP),
                )
                put("branch", targetBranch)
                if (existing != null) put("sha", existing.sha)
            }
            val response = request(
                method = "PUT",
                url = contentsUrl(ref, path),
                token = token,
                body = payload.toString(),
            )
            if (response.code !in 200..201) {
                error("上传 $path 失败：${githubError("GitHub 拒绝写入", response)}")
            }

            val json = runCatching { JSONObject(response.body) }.getOrNull()
            val commitSha = json?.optJSONObject("commit")?.optString("sha").orEmpty()
            if (commitSha.isNotBlank()) lastCommitSha = commitSha
            uploadedPaths += path
            rawUrls += rawUrl(ref, targetBranch, path)
        }

        GithubUploadResult(
            commitSha = lastCommitSha,
            uploadedPaths = uploadedPaths,
            rawUrls = rawUrls,
            message = "已上传 ${uploadedPaths.size - skipped} 个文件" +
                if (skipped > 0) "，跳过 $skipped 个未变化文件" else "",
        )
    }

    private fun existingFile(
        ref: RepoRef,
        branch: String,
        path: String,
        token: String,
    ): ExistingFile? {
        val response = request(
            method = "GET",
            url = "${contentsUrl(ref, path)}?ref=${URLEncoder.encode(branch, "UTF-8")}",
            token = token,
        )
        if (response.code == 404) return null
        if (response.code !in 200..299) {
            error("读取 $path 失败：${githubError("读取远端文件失败", response)}")
        }
        val json = JSONObject(response.body)
        if (json.optString("type") != "file") return null
        val sha = json.optString("sha")
        require(sha.isNotBlank()) { "远端文件 $path 缺少 sha" }
        val encoding = json.optString("encoding")
        val encoded = json.optString("content")
        if (encoding != "base64" && encoded.isBlank()) {
            error("远端文件 $path 过大，无法安全合并；请勾选覆盖全部内容")
        }
        val content = if (encoded.isBlank()) {
            ""
        } else {
            String(Base64.decode(encoded, Base64.DEFAULT), Charsets.UTF_8)
        }
        return ExistingFile(sha, content)
    }

    private fun mergeContent(name: String, old: String, new: String): String =
        if (name.endsWith(".csv", ignoreCase = true)) {
            mergeCsv(old, new)
        } else {
            mergeTxt(old, new)
        }

    private fun mergeTxt(old: String, new: String): String {
        val rows = old.lineSequence().filter { it.isNotBlank() }.toMutableList()
        val seen = rows.toHashSet()
        var added = 0
        new.lineSequence().filter { it.isNotBlank() }.forEach { line ->
            if (seen.add(line)) {
                rows += line
                added += 1
            }
        }
        if (added == 0) return old
        return rows.joinToString("\n") + "\n"
    }

    private fun mergeCsv(old: String, new: String): String {
        val oldLines = old.lineSequence().toList()
        val oldHeader = oldLines.firstOrNull()?.takeIf { it.startsWith("IP,") }
        val newLines = new.lineSequence().toList()
        val newHeader = newLines.firstOrNull()?.takeIf { it.startsWith("IP,") }
        val header = oldHeader ?: newHeader ?: ""
        val existingRows = oldLines
            .drop(if (oldHeader != null) 1 else 0)
            .filter { it.isNotBlank() }
            .toMutableList()
        val seen = existingRows.toHashSet()
        var added = 0
        newLines.drop(if (newHeader != null) 1 else 0)
            .filter { it.isNotBlank() }
            .forEach { line ->
                if (seen.add(line)) {
                    existingRows += line
                    added += 1
                }
            }
        if (added == 0 && oldHeader != null) return old
        return buildString {
            if (header.isNotBlank()) append(header).append('\n')
            existingRows.forEach { append(it).append('\n') }
        }
    }

    private fun request(
        method: String,
        url: String,
        token: String,
        body: String? = null,
    ): GithubResponse {
        val connection = (URL(url).openConnection() as HttpURLConnection).apply {
            requestMethod = method
            connectTimeout = 15_000
            readTimeout = 30_000
            instanceFollowRedirects = true
            setRequestProperty("Authorization", "Bearer $token")
            setRequestProperty("Accept", "application/vnd.github+json")
            setRequestProperty("X-GitHub-Api-Version", "2022-11-28")
            setRequestProperty("User-Agent", USER_AGENT)
        }
        try {
            if (body != null) {
                connection.doOutput = true
                connection.setRequestProperty("Content-Type", "application/json; charset=utf-8")
                connection.outputStream.use { output ->
                    output.write(body.toByteArray(Charsets.UTF_8))
                }
            }
            val code = connection.responseCode
            val stream = if (code in 200..299) connection.inputStream else connection.errorStream
            val text = stream
                ?.bufferedReader(Charsets.UTF_8)
                ?.use { it.readText() }
                .orEmpty()
            return GithubResponse(code, text)
        } finally {
            connection.disconnect()
        }
    }

    private fun parseRepo(input: String): RepoRef {
        val trimmed = input.trim().removeSuffix(".git").trimEnd('/')
        require(trimmed.isNotBlank()) { "仓库地址为空" }
        val path = if (trimmed.startsWith("https://") || trimmed.startsWith("http://")) {
            runCatching { java.net.URI(trimmed).path }.getOrNull().orEmpty()
        } else {
            trimmed
        }
        val parts = path.trim('/').split('/').filter { it.isNotBlank() }
        require(parts.size >= 2) { "仓库格式应为 owner/repo 或 GitHub 仓库链接" }
        return RepoRef(parts[0], parts[1])
    }

    private fun contentsUrl(ref: RepoRef, path: String): String =
        "$API_ROOT/repos/${ref.owner}/${ref.name}/contents/${encodePath(path)}"

    private fun rawUrl(ref: RepoRef, branch: String, path: String): String =
        "https://raw.githubusercontent.com/${ref.owner}/${ref.name}/" +
            "${encodePath(branch)}/${encodePath(path)}"

    private fun joinPath(directory: String, name: String): String =
        listOf(directory.trim().trim('/'), name.trim().trim('/'))
            .filter { it.isNotBlank() }
            .joinToString("/")

    private fun encodePath(value: String): String =
        value.split('/').joinToString("/") { segment ->
            URLEncoder.encode(segment, "UTF-8").replace("+", "%20")
        }

    private fun githubError(prefix: String, response: GithubResponse): String {
        val detail = runCatching {
            JSONObject(response.body).optString("message")
        }.getOrNull().orEmpty()
        return if (detail.isBlank()) {
            "$prefix（HTTP ${response.code}）"
        } else {
            "$prefix（HTTP ${response.code}：$detail）"
        }
    }
}
