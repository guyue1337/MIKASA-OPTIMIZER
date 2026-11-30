package com.mikasa.optimizer.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.background
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.History
import androidx.compose.material.icons.outlined.Refresh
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
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.mikasa.optimizer.core.BridgeResult
import com.mikasa.optimizer.core.HistoryRecord
import com.mikasa.optimizer.core.MikasaEngineBridge
import com.mikasa.optimizer.core.displayMessage
import com.mikasa.optimizer.ui.components.EmptyState
import com.mikasa.optimizer.ui.components.InlineInfo
import com.mikasa.optimizer.ui.components.MikasaCard
import com.mikasa.optimizer.ui.components.ScreenColumn
import com.mikasa.optimizer.ui.components.ScreenHeader
import com.mikasa.optimizer.ui.components.SectionTitle
import com.mikasa.optimizer.ui.components.StatusPill
import com.mikasa.optimizer.ui.components.WinGhostButton
import com.mikasa.optimizer.ui.theme.Mikasa
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@Composable
fun HistoryScreen(
    bridge: MikasaEngineBridge,
    onMessage: (String) -> Unit,
) {
    val palette = Mikasa.palette
    val scope = rememberCoroutineScope()
    var history by remember { mutableStateOf<List<HistoryRecord>>(emptyList()) }
    var loaded by remember { mutableStateOf(false) }

    suspend fun loadHistory() {
        when (val result = bridge.getHistory()) {
            is BridgeResult.Success -> history = result.value
            else -> {
                history = emptyList()
                result.displayMessage()?.let(onMessage)
            }
        }
        loaded = true
    }

    LaunchedEffect(bridge) {
        loadHistory()
    }

    val latest = history.maxByOrNull { it.startedAtEpochMs }
    val passedTotal = history.sumOf { it.passedCount.coerceAtLeast(0) }

    ScreenColumn {
        ScreenHeader(
            title = "历史记录",
            subtitle = "扫描任务、历史 IP、网络档案与复测记录",
            trailing = {
                StatusPill(
                    text = if (history.isEmpty()) "暂无记录" else "${history.size} 轮",
                    tone = if (history.isEmpty()) palette.pink else palette.green,
                )
            },
        )

        MikasaCard {
            SectionTitle("任务概览", "来自核心数据库")
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(9.dp),
            ) {
                HistorySummary(
                    label = "扫描轮次",
                    value = if (loaded) history.size.toString() else "—",
                    accent = palette.blue,
                    modifier = Modifier.weight(1f),
                )
                HistorySummary(
                    label = "过测 IP",
                    value = if (loaded) passedTotal.toString() else "—",
                    accent = palette.green,
                    modifier = Modifier.weight(1f),
                )
                HistorySummary(
                    label = "最近一次",
                    value = latest?.let { shortDate(it.startedAtEpochMs) } ?: "—",
                    accent = palette.cyan,
                    modifier = Modifier.weight(1f),
                )
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Box(
                    modifier = Modifier.weight(1f),
                ) {
                    InlineInfo("历史数据仅保存在应用私有目录，不虚构同步记录。")
                }
                WinGhostButton(
                    text = "刷新记录",
                    icon = Icons.Outlined.Refresh,
                    onClick = {
                        scope.launch {
                            loaded = false
                            loadHistory()
                            onMessage("历史记录已刷新")
                        }
                    },
                )
            }
        }

        MikasaCard {
            SectionTitle("扫描历史", "按开始时间倒序显示")
            if (history.isEmpty()) {
                EmptyState(
                    title = if (loaded) "暂无历史记录" else "正在读取历史",
                    detail = "完成扫描后保留本轮结果、网络档案和复测数据",
                )
            } else {
                history.sortedByDescending { it.startedAtEpochMs }.forEachIndexed { index, record ->
                    if (index > 0) {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(1.dp)
                                .background(
                                    Brush.horizontalGradient(
                                        listOf(
                                            palette.line,
                                            palette.line.copy(alpha = 0.26f),
                                            androidx.compose.ui.graphics.Color.Transparent,
                                        ),
                                    ),
                                ),
                        )
                    }
                    HistoryRow(record = record, index = index + 1)
                }
            }
        }

        MikasaCard {
            SectionTitle("数据管理", "应用私有存储")
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(11.dp),
            ) {
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .background(
                            palette.blue.copy(alpha = 0.06f),
                            RoundedCornerShape(11.dp),
                        )
                        .padding(12.dp),
                ) {
                    Column(verticalArrangement = Arrangement.spacedBy(5.dp)) {
                        Text(
                            text = "本机历史库",
                            style = MaterialTheme.typography.labelLarge,
                            color = palette.text0,
                        )
                        InlineInfo("Android 历史库位于应用私有目录，默认不开启系统明文备份。")
                    }
                }
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .background(
                            palette.violet.copy(alpha = 0.06f),
                            RoundedCornerShape(11.dp),
                        )
                        .padding(12.dp),
                ) {
                    Column(verticalArrangement = Arrangement.spacedBy(5.dp)) {
                        Text(
                            text = "跨端迁移",
                            style = MaterialTheme.typography.labelLarge,
                            color = palette.text0,
                        )
                        InlineInfo("桌面数据库不会自动同步到手机，需单独设计迁移格式。")
                    }
                }
            }
        }
    }
}

@Composable
private fun HistorySummary(
    label: String,
    value: String,
    accent: androidx.compose.ui.graphics.Color,
    modifier: Modifier = Modifier,
) {
    val palette = Mikasa.palette
    Column(
        modifier = modifier
            .background(palette.panel.copy(alpha = 0.48f), RoundedCornerShape(10.dp))
            .padding(horizontal = 10.dp, vertical = 9.dp),
        verticalArrangement = Arrangement.spacedBy(3.dp),
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            color = palette.text2,
            maxLines = 1,
        )
        Text(
            text = value,
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.Bold,
            color = accent,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun HistoryRow(record: HistoryRecord, index: Int) {
    val palette = Mikasa.palette
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 2.dp),
        verticalAlignment = Alignment.Top,
        horizontalArrangement = Arrangement.spacedBy(11.dp),
    ) {
        Box(
            modifier = Modifier
                .background(
                    palette.blue.copy(alpha = 0.1f),
                    RoundedCornerShape(9.dp),
                )
                .padding(horizontal = 9.dp, vertical = 7.dp),
        ) {
            Text(
                text = index.toString().padStart(2, '0'),
                style = MaterialTheme.typography.labelMedium,
                color = palette.blueBright,
            )
        }
        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Text(
                text = formatDateTime(record.startedAtEpochMs),
                style = MaterialTheme.typography.titleMedium,
                color = palette.text0,
            )
            Text(
                text = "测试 ${record.testedCount} · 通过 ${record.passedCount} · ${record.regionSummary}",
                style = MaterialTheme.typography.bodySmall,
                color = palette.text2,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                StatusPill(
                    text = record.averageLatencyMs?.let { "$it ms" } ?: "延迟 —",
                    tone = palette.cyan,
                )
                StatusPill(
                    text = record.averageDownloadMbps?.let { "%.2f MB/s".format(it) } ?: "速度 —",
                    tone = palette.green,
                )
            }
        }
        Icon(
            imageVector = Icons.Outlined.History,
            contentDescription = null,
            modifier = Modifier.padding(top = 4.dp),
            tint = palette.text3,
        )
    }
}

private fun formatDateTime(epochMs: Long): String =
    SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.getDefault()).format(Date(epochMs))

private fun shortDate(epochMs: Long): String =
    SimpleDateFormat("MM-dd HH:mm", Locale.getDefault()).format(Date(epochMs))
