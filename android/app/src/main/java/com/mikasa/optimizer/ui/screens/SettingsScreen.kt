package com.mikasa.optimizer.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import com.mikasa.optimizer.core.AppSettings
import com.mikasa.optimizer.core.MikasaEngineBridge
import com.mikasa.optimizer.core.displayMessage
import com.mikasa.optimizer.security.CredentialKeys
import com.mikasa.optimizer.security.SecureCredentialStore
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
fun SettingsScreen(
    bridge: MikasaEngineBridge,
    secureStore: SecureCredentialStore,
    darkTheme: Boolean,
    onThemeChange: (Boolean) -> Unit,
    onMessage: (String) -> Unit,
) {
    val palette = Mikasa.palette
    val scope = rememberCoroutineScope()
    var settings by remember { mutableStateOf(AppSettings()) }
    var githubToken by remember { mutableStateOf("") }
    var fofaKey by remember { mutableStateOf("") }
    var censysKey by remember { mutableStateOf("") }

    LaunchedEffect(secureStore) {
        githubToken = secureStore.get(CredentialKeys.GITHUB_TOKEN).orEmpty()
        fofaKey = secureStore.get(CredentialKeys.FOFA_API_KEY).orEmpty()
        censysKey = secureStore.get(CredentialKeys.CENSYS_API_KEY).orEmpty()
    }

    ScreenColumn {
        ScreenHeader(
            title = "设置",
            subtitle = "网络档案、IPv4/IPv6、测速策略、并发与数据源",
            trailing = {
                StatusPill(
                    text = bridge.coreStatusLabel,
                    tone = if (bridge.nativeCoreLoaded) palette.green else palette.pink,
                )
            },
        )

        MikasaCard {
            SectionTitle("外观", "默认夜间主题")
            SettingSwitch(
                title = "深色主题",
                detail = "关闭后切换为完整浅色主题",
                checked = darkTheme,
                onCheckedChange = {
                    onThemeChange(it)
                    settings = settings.copy(theme = if (it) "dark" else "light")
                },
            )
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(palette.blue.copy(alpha = 0.06f), RoundedCornerShape(9.dp))
                    .padding(horizontal = 11.dp, vertical = 8.dp),
            ) {
                InlineInfo("Android 遵循系统字体缩放与触控尺寸，不复制桌面窗口缩放。")
            }
        }

        MikasaCard {
            SectionTitle("共享核心", "UniFFI 原生绑定")
            val core = bridge.nativeCoreStatus
            KeyValueRow(
                label = "状态",
                value = if (core.loaded) "原生核心已加载" else "未加载",
                valueColor = if (core.loaded) palette.green else palette.pink,
            )
            KeyValueRow("版本", core.version ?: "—")
            KeyValueRow(
                label = "扫描执行器",
                value = if (core.scanExecutorWired) "已接线" else "待接线",
                valueColor = if (core.scanExecutorWired) palette.green else palette.amber,
            )
            if (core.regionOrder.isNotEmpty()) {
                KeyValueRow("地区顺序", core.regionOrder.joinToString(" · "))
            }
            core.detail?.let { InlineInfo(it) }
        }

        MikasaCard {
            SectionTitle("网络配置", "由共享核心读取")
            WinTextField(
                value = settings.networkProfile,
                onValueChange = { settings = settings.copy(networkProfile = it) },
                label = "网络档案",
                singleLine = true,
            )
            WinTextField(
                value = settings.proxyMode,
                onValueChange = { settings = settings.copy(proxyMode = it) },
                label = "代理检测",
                singleLine = true,
            )
            SettingSwitch(
                title = "IPv4",
                detail = "启用 IPv4 候选地址",
                checked = settings.ipv4Enabled,
                onCheckedChange = { settings = settings.copy(ipv4Enabled = it) },
            )
            SettingSwitch(
                title = "IPv6",
                detail = "启用 IPv6 候选地址",
                checked = settings.ipv6Enabled,
                onCheckedChange = { settings = settings.copy(ipv6Enabled = it) },
            )
        }

        MikasaCard {
            SectionTitle("测速策略", "不改变核心评分权重")
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                IntField(
                    label = "并发",
                    value = settings.concurrency,
                    onValueChange = { settings = settings.copy(concurrency = it) },
                    modifier = Modifier.weight(1f),
                )
                IntField(
                    label = "每地区前 N",
                    value = settings.perRegionTop,
                    onValueChange = { settings = settings.copy(perRegionTop = it) },
                    modifier = Modifier.weight(1f),
                )
            }
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                IntField(
                    label = "延迟上限 ms",
                    value = settings.latencyLimitMs,
                    onValueChange = { settings = settings.copy(latencyLimitMs = it) },
                    modifier = Modifier.weight(1f),
                )
                IntField(
                    label = "下载测速秒数",
                    value = settings.downloadSeconds,
                    onValueChange = { settings = settings.copy(downloadSeconds = it) },
                    modifier = Modifier.weight(1f),
                )
            }
            IntField(
                label = "扫描预算 / 深度候选",
                value = settings.scanBudget,
                onValueChange = { settings = settings.copy(scanBudget = it) },
                modifier = Modifier.fillMaxWidth(),
            )
            IntField(
                label = "下载并发（1 = 单连接精准）",
                value = settings.downloadConcurrency,
                onValueChange = { settings = settings.copy(downloadConcurrency = it) },
                modifier = Modifier.fillMaxWidth(),
            )
            IntField(
                label = "稳定性复测轮次（0 = 关闭）",
                value = settings.stabilityRounds,
                onValueChange = { settings = settings.copy(stabilityRounds = it.coerceIn(0, 5)) },
                modifier = Modifier.fillMaxWidth(),
            )
            InlineInfo("保存时由核心校验，Android 不自行改写排序或评分。")
        }

        MikasaCard {
            SectionTitle("数据源", "在 IP 来源页管理")
            Column(verticalArrangement = Arrangement.spacedBy(7.dp)) {
                listOf("官方 IP 段", "CM", "FOFA", "GitHub", "Censys", "自定义").chunked(3).forEach { row ->
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(7.dp),
                    ) {
                        row.forEach { name ->
                            Box(
                                modifier = Modifier
                                    .weight(1f)
                                    .background(
                                        palette.blue.copy(alpha = 0.07f),
                                        RoundedCornerShape(7.dp),
                                    )
                                    .padding(horizontal = 8.dp, vertical = 7.dp),
                                contentAlignment = Alignment.Center,
                            ) {
                                Text(
                                    text = name,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = palette.text1,
                                    maxLines = 1,
                                )
                            }
                        }
                    }
                }
            }
            InlineInfo("来源启停、刷新和候选统计由共享核心统一提供。")
        }

        MikasaCard {
            SectionTitle("凭据安全", "Android Keystore / AES-GCM")
            WinTextField(
                value = githubToken,
                onValueChange = { githubToken = it },
                label = "GitHub Token",
                singleLine = true,
                visualTransformation = PasswordVisualTransformation(),
            )
            WinTextField(
                value = fofaKey,
                onValueChange = { fofaKey = it },
                label = "FOFA API Key",
                singleLine = true,
                visualTransformation = PasswordVisualTransformation(),
            )
            WinTextField(
                value = censysKey,
                onValueChange = { censysKey = it },
                label = "Censys Token",
                singleLine = true,
                visualTransformation = PasswordVisualTransformation(),
            )
            WinGhostButton(
                text = "保存凭据",
                modifier = Modifier.fillMaxWidth(),
                onClick = {
                    scope.launch {
                        saveOrRemove(secureStore, CredentialKeys.GITHUB_TOKEN, githubToken)
                        saveOrRemove(secureStore, CredentialKeys.FOFA_API_KEY, fofaKey)
                        saveOrRemove(secureStore, CredentialKeys.CENSYS_API_KEY, censysKey)
                        onMessage("凭据已保存到 Android Keystore 加密存储")
                    }
                },
            )
            InlineInfo("凭据不会写入日志、SQLite、导出文件或 SharedPreferences 明文。")
        }

        WinPrimaryButton(
            text = "保存设置",
            modifier = Modifier.fillMaxWidth(),
            onClick = {
                scope.launch {
                    val result = bridge.saveSettings(settings)
                    onMessage(result.displayMessage() ?: "设置已保存")
                }
            },
        )
        InlineInfo("核心未接入时，保存业务设置会明确返回不可用，不会伪造成功。")
    }
}

@Composable
private fun SettingSwitch(
    title: String,
    detail: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
) {
    val palette = Mikasa.palette
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .background(palette.panel.copy(alpha = 0.34f), RoundedCornerShape(10.dp))
            .padding(horizontal = 11.dp, vertical = 9.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = title,
                style = MaterialTheme.typography.labelLarge,
                fontWeight = FontWeight.SemiBold,
                color = palette.text0,
            )
            Text(
                text = detail,
                style = MaterialTheme.typography.labelSmall,
                color = palette.text2,
            )
        }
        WinSwitch(checked = checked, onCheckedChange = onCheckedChange)
    }
}

@Composable
private fun IntField(
    label: String,
    value: Int,
    onValueChange: (Int) -> Unit,
    modifier: Modifier = Modifier,
) {
    WinTextField(
        modifier = modifier,
        value = value.toString(),
        onValueChange = { text ->
            text.filter(Char::isDigit).take(6).toIntOrNull()?.let(onValueChange)
        },
        label = label,
        singleLine = true,
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
    )
}

private suspend fun saveOrRemove(
    store: SecureCredentialStore,
    key: String,
    value: String,
) {
    if (value.isBlank()) store.remove(key) else store.put(key, value)
}
