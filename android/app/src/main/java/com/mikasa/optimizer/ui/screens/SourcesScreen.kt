package com.mikasa.optimizer.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.CloudQueue
import androidx.compose.material.icons.outlined.Code
import androidx.compose.material.icons.outlined.Hub
import androidx.compose.material.icons.outlined.Public
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.Router
import androidx.compose.material.icons.outlined.TravelExplore
import androidx.compose.material3.Icon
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.mikasa.optimizer.core.BridgeResult
import com.mikasa.optimizer.core.MikasaEngineBridge
import com.mikasa.optimizer.core.SourceStatus
import com.mikasa.optimizer.core.displayMessage
import com.mikasa.optimizer.ui.components.EmptyState
import com.mikasa.optimizer.ui.components.InlineInfo
import com.mikasa.optimizer.ui.components.MikasaCard
import com.mikasa.optimizer.ui.components.ScreenColumn
import com.mikasa.optimizer.ui.components.ScreenHeader
import com.mikasa.optimizer.ui.components.SectionTitle
import com.mikasa.optimizer.ui.components.StatusPill
import com.mikasa.optimizer.ui.components.WinGhostButton
import com.mikasa.optimizer.ui.components.WinPrimaryButton
import com.mikasa.optimizer.ui.theme.Mikasa
import kotlinx.coroutines.launch

private data class SourceSpec(
    val id: String,
    val name: String,
    val kind: String,
    val description: String,
    val icon: ImageVector,
)

private val SourceSpecs = listOf(
    SourceSpec(
        "official",
        "官方 IP 段",
        "OFFICIAL",
        "Cloudflare 官方网段与基础来源",
        Icons.Outlined.Public,
    ),
    SourceSpec(
        "cm",
        "CM 来源",
        "COMMUNITY",
        "社区维护的候选 IP 数据",
        Icons.Outlined.Hub,
    ),
    SourceSpec(
        "fofa",
        "FOFA",
        "API",
        "Android 端保留入口，暂未接入查询",
        Icons.Outlined.TravelExplore,
    ),
    SourceSpec(
        "github",
        "GitHub",
        "REMOTE",
        "从公开仓库同步候选列表",
        Icons.Outlined.Code,
    ),
    SourceSpec(
        "censys",
        "Censys",
        "API",
        "Android 端保留入口，暂未接入查询",
        Icons.Outlined.CloudQueue,
    ),
    SourceSpec(
        "custom",
        "自定义来源",
        "MANUAL",
        "Android 端保留入口，暂未接入自定义 URL",
        Icons.Outlined.Router,
    ),
)

@Composable
fun SourcesScreen(
    bridge: MikasaEngineBridge,
    onMessage: (String) -> Unit,
) {
    val palette = Mikasa.palette
    var statuses by remember { mutableStateOf<Map<String, SourceStatus>>(emptyMap()) }
    var refreshing by remember { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()
    val enabledCount = statuses.values.count { it.enabled }

    LaunchedEffect(bridge) {
        when (val result = bridge.listSources()) {
            is BridgeResult.Success -> statuses = result.value.associateBy { it.id }
            else -> Unit
        }
    }

    ScreenColumn {
        ScreenHeader(
            title = "IP 来源",
            subtitle = "查看来源状态并同步 Android 端已接入的公开候选来源",
            trailing = {
                StatusPill(
                    text = bridge.coreStatusLabel,
                    tone = if (bridge.nativeCoreLoaded) palette.green else palette.pink,
                )
            },
        )

        MikasaCard {
            SectionTitle("来源矩阵", "6 个数据入口")
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = if (statuses.isEmpty()) "等待核心返回来源状态" else "已读取 ${statuses.size} 个来源",
                        style = MaterialTheme.typography.titleMedium,
                        color = palette.text0,
                    )
                    InlineInfo(
                        if (statuses.isEmpty()) {
                            "核心连接后显示来源可用状态与候选数量"
                        } else {
                            "$enabledCount 个内置来源可直接同步"
                        },
                    )
                }
                StatusPill(
                    text = if (statuses.isEmpty()) "PENDING" else if (refreshing != null) "SYNCING" else "READY",
                    tone = if (statuses.isEmpty()) palette.amber else palette.green,
                )
            }
            WinPrimaryButton(
                text = if (refreshing != null) "正在刷新…" else "一键刷新全部来源",
                icon = Icons.Outlined.Refresh,
                modifier = Modifier.fillMaxWidth(),
                enabled = refreshing == null,
                onClick = {
                    scope.launch {
                        refreshing = "all"
                        onMessage("正在并发刷新官方、GitHub 与 CM 来源…")
                        val message = bridge.refreshAllSources().displayMessage()
                            ?: "全部来源刷新完成"
                        onMessage(message)
                        (bridge.listSources() as? BridgeResult.Success)?.let {
                            statuses = it.value.associateBy { status -> status.id }
                        }
                        refreshing = null
                    }
                },
            )
            if (statuses.isEmpty()) {
                EmptyState(
                    title = "尚未读取来源状态",
                    detail = "来源请求与解析全部由 Rust 核心执行，Android 只展示真实结果",
                )
            }
        }

        SourceSpecs.forEach { spec ->
            SourceCard(
                spec = spec,
                status = statuses[spec.id],
                refreshEnabled = refreshing == null,
                onRefresh = {
                    scope.launch {
                        refreshing = spec.id
                        onMessage("正在刷新 ${spec.name}…")
                        val message = bridge.refreshSource(spec.id).displayMessage()
                            ?: "${spec.name} 刷新完成"
                        onMessage(message)
                        (bridge.listSources() as? BridgeResult.Success)?.let {
                            statuses = it.value.associateBy { status -> status.id }
                        }
                        refreshing = null
                    }
                },
            )
        }

        MikasaCard {
            SectionTitle("同步说明")
            InlineInfo("官方、CM 与 GitHub 来源由 Android 适配器拉取，再交给共享核心完成解析、去重、合并与计数。")
            InlineInfo("FOFA、Censys 与自定义来源目前在 Android 端仅保留配置入口，未提供可用的启停开关。")
            InlineInfo("没有候选统计时保持空状态，不显示示例 IP 或虚构数量。")
        }
    }
}

@Composable
private fun SourceCard(
    spec: SourceSpec,
    status: SourceStatus?,
    refreshEnabled: Boolean,
    onRefresh: () -> Unit,
) {
    val palette = Mikasa.palette
    val enabled = status?.enabled == true
    val statusLabel = when {
        status == null -> "读取中"
        enabled -> "可同步"
        else -> "暂未接入"
    }
    val statusTone = when {
        status == null -> palette.text3
        enabled -> palette.green
        else -> palette.amber
    }
    MikasaCard {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Box(
                modifier = Modifier
                    .size(42.dp)
                    .clip(RoundedCornerShape(11.dp))
                    .background(
                        if (enabled) palette.cyan.copy(alpha = 0.11f)
                        else palette.blue.copy(alpha = 0.07f),
                    )
                    .border(
                        1.dp,
                        if (enabled) palette.cyan.copy(alpha = 0.22f) else palette.line,
                        RoundedCornerShape(11.dp),
                    ),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    imageVector = spec.icon,
                    contentDescription = null,
                    modifier = Modifier.size(21.dp),
                    tint = if (enabled) palette.cyan else palette.text2,
                )
            }
            Column(modifier = Modifier.weight(1f)) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Text(
                        text = spec.name,
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold,
                        color = palette.text0,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    StatusPill(
                        text = spec.kind,
                        tone = if (spec.kind == "API") palette.violet else palette.blue,
                    )
                }
                Spacer(Modifier.width(2.dp))
                Text(
                    text = spec.description,
                    style = MaterialTheme.typography.bodySmall,
                    color = palette.text2,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            StatusPill(
                text = statusLabel,
                tone = statusTone,
            )
        }
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .background(
                    palette.bg1.copy(alpha = if (palette.isDark) 0.42f else 0.48f),
                    RoundedCornerShape(10.dp),
                )
                .border(1.dp, palette.line, RoundedCornerShape(10.dp))
                .padding(horizontal = 11.dp, vertical = 9.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = status?.status ?: "核心未接入 / 待刷新",
                        style = MaterialTheme.typography.labelMedium,
                        color = when {
                            status == null -> palette.pink
                            enabled -> palette.green
                            else -> palette.amber
                        },
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        text = status?.candidateCount?.let { "候选 $it" } ?: "暂无候选统计",
                        style = MaterialTheme.typography.labelSmall,
                        color = palette.text3,
                    )
                }
                WinGhostButton(
                    text = "更新",
                    icon = Icons.Outlined.Refresh,
                    enabled = enabled && refreshEnabled,
                    onClick = onRefresh,
                )
            }
        }
    }
}
