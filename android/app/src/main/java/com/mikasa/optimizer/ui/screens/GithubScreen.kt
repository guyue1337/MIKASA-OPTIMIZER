package com.mikasa.optimizer.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.CloudUpload
import androidx.compose.material.icons.outlined.Save
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import com.mikasa.optimizer.core.BridgeResult
import com.mikasa.optimizer.core.ExportOptions
import com.mikasa.optimizer.core.GithubRequest
import com.mikasa.optimizer.core.GithubUploadResult
import com.mikasa.optimizer.core.MikasaEngineBridge
import com.mikasa.optimizer.core.displayMessage
import com.mikasa.optimizer.security.CredentialKeys
import com.mikasa.optimizer.security.SecureCredentialStore
import com.mikasa.optimizer.ui.components.EmptyState
import com.mikasa.optimizer.ui.components.InlineInfo
import com.mikasa.optimizer.ui.components.KeyValueRow
import com.mikasa.optimizer.ui.components.MikasaCard
import com.mikasa.optimizer.ui.components.ScreenColumn
import com.mikasa.optimizer.ui.components.ScreenHeader
import com.mikasa.optimizer.ui.components.SectionTitle
import com.mikasa.optimizer.ui.components.StatusPill
import com.mikasa.optimizer.ui.components.WinGhostButton
import com.mikasa.optimizer.ui.components.WinPrimaryButton
import com.mikasa.optimizer.ui.components.WinSwitch
import com.mikasa.optimizer.ui.components.WinTextField
import com.mikasa.optimizer.ui.theme.Mikasa
import kotlinx.coroutines.launch

@Composable
fun GithubScreen(
    bridge: MikasaEngineBridge,
    secureStore: SecureCredentialStore,
    onMessage: (String) -> Unit,
) {
    val palette = Mikasa.palette
    val scope = rememberCoroutineScope()
    var repository by rememberSaveable { mutableStateOf("") }
    var branch by rememberSaveable { mutableStateOf("main") }
    var directory by rememberSaveable { mutableStateOf("mikasa") }
    var token by remember { mutableStateOf("") }
    var overwrite by rememberSaveable { mutableStateOf(false) }
    var checkMessage by remember { mutableStateOf("") }
    var uploadMessage by remember { mutableStateOf("") }
    var uploadError by remember { mutableStateOf<String?>(null) }
    var uploadResult by remember { mutableStateOf<GithubUploadResult?>(null) }
    var uploadedRepository by remember { mutableStateOf("") }
    var uploadedBranch by remember { mutableStateOf("") }
    var uploadedDirectory by remember { mutableStateOf("") }
    var uploading by remember { mutableStateOf(false) }

    LaunchedEffect(secureStore) {
        token = secureStore.get(CredentialKeys.GITHUB_TOKEN).orEmpty()
    }

    fun request(): GithubRequest = GithubRequest(
        repository = repository.trim(),
        branch = branch.trim().ifBlank { "main" },
        directory = directory.trim().trim('/'),
        token = token,
        overwrite = overwrite,
    )

    ScreenColumn {
        ScreenHeader(
            title = "GitHub 上传",
            subtitle = "上传本轮筛选结果，Token 只进入 Android Keystore 加密存储",
            trailing = {
                StatusPill(
                    text = if (bridge.isCoreReady) "可检查" else bridge.coreStatusLabel,
                    tone = if (bridge.isCoreReady) palette.green else palette.amber,
                )
            },
        )

        MikasaCard {
            SectionTitle("仓库配置", "不使用历史仓库或旧 Token")
            WinTextField(
                value = repository,
                onValueChange = { repository = it },
                label = "仓库 owner/repo",
            )
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                WinTextField(
                    modifier = Modifier.weight(1f),
                    value = branch,
                    onValueChange = { branch = it },
                    label = "分支",
                )
                WinTextField(
                    modifier = Modifier.weight(1f),
                    value = directory,
                    onValueChange = { directory = it },
                    label = "远端目录",
                )
            }
            WinTextField(
                value = token,
                onValueChange = { token = it },
                label = "GitHub Token",
                visualTransformation = PasswordVisualTransformation(),
            )
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(10.dp))
                    .background(palette.bg1.copy(alpha = if (palette.isDark) 0.42f else 0.5f))
                    .border(1.dp, palette.line, RoundedCornerShape(10.dp))
                    .padding(horizontal = 11.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "覆盖远端内容",
                        style = MaterialTheme.typography.labelLarge,
                        fontWeight = FontWeight.SemiBold,
                        color = palette.text0,
                    )
                    Text(
                        text = if (overwrite) "覆盖目标目录中的同名文件" else "按核心追加策略更新",
                        style = MaterialTheme.typography.labelSmall,
                        color = palette.text2,
                    )
                }
                WinSwitch(checked = overwrite, onCheckedChange = { overwrite = it })
            }
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                WinGhostButton(
                    text = "保存 Token",
                    icon = Icons.Outlined.Save,
                    modifier = Modifier.weight(1f),
                    onClick = {
                        scope.launch {
                            secureStore.put(CredentialKeys.GITHUB_TOKEN, token)
                            onMessage("Token 已保存到 Android Keystore 加密存储")
                        }
                    },
                )
                WinGhostButton(
                    text = "检查权限",
                    modifier = Modifier.weight(1f),
                    onClick = {
                        scope.launch {
                            when (val result = bridge.githubCheck(request())) {
                                is BridgeResult.Success -> {
                                    checkMessage = result.value.message
                                    onMessage(checkMessage)
                                }
                                else -> onMessage(result.displayMessage() ?: "检查失败")
                            }
                        }
                    },
                )
            }
        }

        MikasaCard {
            SectionTitle("上传内容", "先构建筛选后的结果包")
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(10.dp))
                    .background(palette.blue.copy(alpha = 0.07f))
                    .border(1.dp, palette.blue.copy(alpha = 0.16f), RoundedCornerShape(10.dp))
                    .padding(11.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(9.dp),
            ) {
                Box(
                    modifier = Modifier
                        .height(20.dp)
                        .fillMaxWidth(0.012f)
                        .clip(RoundedCornerShape(50))
                        .background(palette.blueBright),
                )
                InlineInfo(
                    text = "文件数量、字段后缀与筛选条件由共享核心生成，Android 不自行拼接结果。",
                    modifier = Modifier.weight(1f),
                )
            }
            WinPrimaryButton(
                text = if (uploading) "正在上传…" else "上传本轮结果",
                icon = Icons.Outlined.CloudUpload,
                modifier = Modifier.fillMaxWidth(),
                enabled = !uploading,
                onClick = {
                    uploading = true
                    uploadError = null
                    uploadMessage = ""
                    uploadResult = null
                    scope.launch {
                        try {
                            when (val bundle = bridge.buildGithubBundle(ExportOptions())) {
                                is BridgeResult.Success -> {
                                    val target = request()
                                    when (val uploaded = bridge.githubUpload(target, bundle.value.files)) {
                                        is BridgeResult.Success -> {
                                            val result = uploaded.value
                                            uploadResult = result
                                            uploadedRepository = target.repository
                                            uploadedBranch = target.branch
                                            uploadedDirectory = target.directory
                                            uploadMessage = result.message
                                            uploadError = null
                                            onMessage(uploadMessage.ifBlank { "上传完成" })
                                        }
                                        else -> {
                                            val message = uploaded.displayMessage() ?: "上传失败"
                                            uploadError = message
                                            onMessage(message)
                                        }
                                    }
                                }
                                else -> {
                                    val message = bundle.displayMessage() ?: "无法构建上传包"
                                    uploadError = message
                                    onMessage(message)
                                }
                            }
                        } finally {
                            uploading = false
                        }
                    }
                },
            )
            if (checkMessage.isNotBlank() || uploadError != null) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(10.dp))
                        .background(palette.bg0.copy(alpha = if (palette.isDark) 0.5f else 0.42f))
                        .border(1.dp, palette.line, RoundedCornerShape(10.dp))
                        .padding(11.dp),
                    verticalArrangement = Arrangement.spacedBy(5.dp),
                ) {
                    if (checkMessage.isNotBlank()) {
                        Text(
                            text = checkMessage,
                            style = MaterialTheme.typography.bodySmall,
                            color = palette.text1,
                        )
                    }
                    if (uploadError != null) {
                        Text(
                            text = uploadError.orEmpty(),
                            style = MaterialTheme.typography.bodySmall,
                            color = palette.red,
                        )
                    }
                }
            }
        }

        MikasaCard {
            val preview = uploadResult
            SectionTitle(
                "上传预览",
                if (preview == null) "真实链接只在核心返回后展示" else "最近一次上传结果",
            )
            if (preview == null) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(174.dp)
                        .clip(RoundedCornerShape(11.dp))
                        .background(palette.bg0.copy(alpha = if (palette.isDark) 0.56f else 0.42f))
                        .border(1.dp, palette.line, RoundedCornerShape(11.dp)),
                ) {
                    EmptyState(
                        title = if (uploading) "正在上传结果包" else "暂无上传记录",
                        detail = if (uploading) {
                            "等待共享核心与 GitHub 返回提交结果"
                        } else {
                            "完成一轮优选并成功上传后，这里显示提交、文件路径与 raw 链接"
                        },
                        modifier = Modifier.align(Alignment.Center),
                    )
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    BottomStatusDot(if (uploading) palette.amber else palette.cyan)
                    Text(
                        text = if (uploading) "正在等待上传结果" else "尚未上传结果",
                        modifier = Modifier.weight(1f),
                        style = MaterialTheme.typography.labelSmall,
                        color = palette.text2,
                    )
                    StatusPill(if (uploading) "UPLOADING" else "EMPTY", if (uploading) palette.amber else palette.cyan)
                }
            } else {
                val hasCommit = !preview.commitSha.isNullOrBlank()
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(11.dp))
                        .background(palette.bg0.copy(alpha = if (palette.isDark) 0.56f else 0.42f))
                        .border(1.dp, palette.line, RoundedCornerShape(11.dp))
                        .padding(12.dp),
                    verticalArrangement = Arrangement.spacedBy(7.dp),
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        StatusPill(if (hasCommit) "UPLOADED" else "SYNCED", palette.green)
                        Text(
                            text = preview.message.ifBlank { uploadMessage.ifBlank { "上传完成" } },
                            modifier = Modifier.weight(1f),
                            style = MaterialTheme.typography.bodySmall,
                            color = palette.text1,
                        )
                    }
                    if (uploadedRepository.isNotBlank()) {
                        KeyValueRow("仓库", uploadedRepository)
                    }
                    if (uploadedBranch.isNotBlank()) {
                        KeyValueRow("分支", uploadedBranch)
                    }
                    if (uploadedDirectory.isNotBlank()) {
                        KeyValueRow("远端目录", uploadedDirectory)
                    }
                    preview.commitSha?.takeIf { it.isNotBlank() }?.let { sha ->
                        KeyValueRow("提交 SHA", sha, valueColor = palette.green)
                    }
                    if (preview.uploadedPaths.isNotEmpty()) {
                        Text(
                            text = "已上传文件（${preview.uploadedPaths.size}）",
                            style = MaterialTheme.typography.labelSmall,
                            color = palette.text2,
                        )
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(max = 132.dp)
                                .verticalScroll(rememberScrollState()),
                            verticalArrangement = Arrangement.spacedBy(3.dp),
                        ) {
                            preview.uploadedPaths.forEach { path ->
                                Text(
                                    text = "· $path",
                                    style = MaterialTheme.typography.labelSmall.copy(
                                        fontFamily = FontFamily.Monospace,
                                    ),
                                    color = palette.text1,
                                    softWrap = true,
                                )
                            }
                        }
                    }
                    if (preview.rawUrls.isNotEmpty()) {
                        Text(
                            text = "Raw 链接（${preview.rawUrls.size}）",
                            style = MaterialTheme.typography.labelSmall,
                            color = palette.text2,
                        )
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(max = 160.dp)
                                .verticalScroll(rememberScrollState()),
                            verticalArrangement = Arrangement.spacedBy(4.dp),
                        ) {
                            preview.rawUrls.forEach { url ->
                                Text(
                                    text = url,
                                    style = MaterialTheme.typography.labelSmall.copy(
                                        fontFamily = FontFamily.Monospace,
                                    ),
                                    color = palette.blueBright,
                                    softWrap = true,
                                )
                            }
                        }
                    }
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    BottomStatusDot(palette.green)
                    Text(
                        text = if (hasCommit) {
                            "已返回提交与 ${preview.uploadedPaths.size} 个文件路径"
                        } else {
                            "远端文件已核对，无新增提交"
                        },
                        modifier = Modifier.weight(1f),
                        style = MaterialTheme.typography.labelSmall,
                        color = palette.text2,
                    )
                    StatusPill(if (hasCommit) "UPLOADED" else "SYNCED", palette.green)
                }
            }
        }

        MikasaCard {
            SectionTitle("安全边界", "凭据不落明文")
            SecurityRow(
                title = "Token 存储",
                detail = "由 Android Keystore 与 AES-GCM 加密保护",
                tone = palette.green,
            )
            SecurityRow(
                title = "日志隔离",
                detail = "Token 不写入日志、SQLite 或导出文件",
                tone = palette.blueBright,
            )
            SecurityRow(
                title = "私有仓库",
                detail = "raw.githubusercontent.com 需要公开仓库或认证下载方案",
                tone = palette.amber,
            )
        }
    }
}

@Composable
private fun BottomStatusDot(color: androidx.compose.ui.graphics.Color) {
    Box(
        modifier = Modifier
            .height(5.dp)
            .fillMaxWidth(0.012f)
            .clip(RoundedCornerShape(50))
            .background(color),
    )
}

@Composable
private fun SecurityRow(
    title: String,
    detail: String,
    tone: androidx.compose.ui.graphics.Color,
) {
    val palette = Mikasa.palette
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(9.dp))
            .background(palette.panel2.copy(alpha = 0.38f))
            .padding(horizontal = 10.dp, vertical = 8.dp),
        verticalAlignment = Alignment.Top,
        horizontalArrangement = Arrangement.spacedBy(9.dp),
    ) {
        Box(
            modifier = Modifier
                .padding(top = 4.dp)
                .height(5.dp)
                .fillMaxWidth(0.014f)
                .clip(RoundedCornerShape(50))
                .background(tone),
        )
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = title,
                style = MaterialTheme.typography.labelLarge,
                color = palette.text1,
            )
            Text(
                text = detail,
                style = MaterialTheme.typography.labelSmall,
                color = palette.text2,
            )
        }
    }
}
