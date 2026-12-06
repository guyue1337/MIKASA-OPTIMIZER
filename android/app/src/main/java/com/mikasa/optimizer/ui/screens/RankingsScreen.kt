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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Leaderboard
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.mikasa.optimizer.core.BridgeResult
import com.mikasa.optimizer.core.MikasaEngineBridge
import com.mikasa.optimizer.core.ResultFilter
import com.mikasa.optimizer.core.ScanProgress
import com.mikasa.optimizer.core.ScanResultItem
import com.mikasa.optimizer.ui.components.EmptyState
import com.mikasa.optimizer.ui.components.InlineInfo
import com.mikasa.optimizer.ui.components.MikasaCard
import com.mikasa.optimizer.ui.components.ScreenColumn
import com.mikasa.optimizer.ui.components.ScreenHeader
import com.mikasa.optimizer.ui.components.SectionTitle
import com.mikasa.optimizer.ui.components.StatusPill
import com.mikasa.optimizer.ui.components.WinChip
import com.mikasa.optimizer.ui.theme.Mikasa
import java.util.Locale

private val RankingRegions = listOf(
    null to "全部",
    "hk" to "香港",
    "tw" to "台湾",
    "jp" to "日本",
    "sg" to "新加坡",
    "kr" to "韩国",
    "fr" to "法国",
    "us" to "美国",
)

private val SortOptions = listOf(
    "score" to "综合评分",
    "latency" to "延迟",
    "download" to "下载速度",
    "loss" to "丢包率",
)

@Composable
fun RankingsScreen(
    bridge: MikasaEngineBridge,
    onMessage: (String) -> Unit,
) {
    val palette = Mikasa.palette
    var selectedRegion by remember { mutableStateOf<String?>(null) }
    var sortBy by remember { mutableStateOf("score") }
    var results by remember { mutableStateOf<List<ScanResultItem>>(emptyList()) }
    var loadedOnce by remember { mutableStateOf(false) }
    val progress: ScanProgress by bridge.observeScanProgress()
        .collectAsState(initial = ScanProgress())

    LaunchedEffect(bridge, selectedRegion, sortBy, progress.phase, progress.passed) {
        when (
            val result = bridge.getResults(
                ResultFilter(
                    region = selectedRegion,
                    sortBy = sortBy,
                    descending = true,
                ),
            )
        ) {
            is BridgeResult.Success -> results = result.value
            else -> results = emptyList()
        }
        loadedOnce = true
    }

    ScreenColumn {
        ScreenHeader(
            title = "地区排名",
            subtitle = "从最好结果开始，按综合评分、延迟、下载速度或丢包率查看",
            trailing = {
                StatusPill(
                    text = if (results.isEmpty()) "暂无结果" else "${results.size} 条",
                    tone = if (results.isEmpty()) palette.pink else palette.green,
                )
            },
        )

        MikasaCard {
            SectionTitle("地区筛选", "七地区与全球补充")
            RankingRegions.chunked(4).forEach { rowItems ->
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(7.dp),
                ) {
                    rowItems.forEach { (code, label) ->
                        WinChip(
                            text = label,
                            selected = selectedRegion == code,
                            modifier = Modifier.weight(1f),
                            onClick = { selectedRegion = code },
                        )
                    }
                    repeat(4 - rowItems.size) {
                        Spacer(Modifier.weight(1f))
                    }
                }
            }
            SectionTitle("排序方式", "不改写核心评分")
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(7.dp),
            ) {
                SortOptions.forEach { (value, label) ->
                    WinChip(
                        text = label,
                        selected = sortBy == value,
                        modifier = Modifier.weight(1f),
                        onClick = { sortBy = value },
                    )
                }
            }
            InlineInfo("排序与评分只使用核心返回结果，Android 不复制或改动桌面评分公式。")
        }

        MikasaCard {
            SectionTitle(
                "本轮排名",
                when (sortBy) {
                    "latency" -> "延迟优先"
                    "download" -> "速度优先"
                    "loss" -> "丢包优先"
                    else -> "综合评分优先"
                },
            )
            if (results.isEmpty()) {
                EmptyState(
                    title = if (loadedOnce) "本轮暂无排名结果" else "正在读取结果",
                    detail = "完成一轮扫描后，这里会从最好的 IP 开始显示地区、延迟、速度与稳定性",
                )
            } else {
                Column(verticalArrangement = Arrangement.spacedBy(9.dp)) {
                    results.forEachIndexed { index, item ->
                        ResultCard(index = index + 1, item = item)
                    }
                }
            }
        }
    }
}

@Composable
private fun ResultCard(
    index: Int,
    item: ScanResultItem,
) {
    val palette = Mikasa.palette
    val tone = when (index) {
        1 -> palette.amber
        2 -> palette.cyan
        3 -> palette.violet
        else -> palette.blue
    }
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .background(
                Brush.linearGradient(
                    listOf(
                        palette.panel2.copy(alpha = if (palette.isDark) 0.72f else 0.88f),
                        palette.bg1.copy(alpha = if (palette.isDark) 0.48f else 0.72f),
                    ),
                ),
            )
            .border(
                1.dp,
                if (index <= 3) tone.copy(alpha = 0.22f) else palette.line,
                RoundedCornerShape(12.dp),
            )
            .padding(12.dp),
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(9.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.Top,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Box(
                    modifier = Modifier
                        .size(32.dp)
                        .clip(RoundedCornerShape(9.dp))
                        .background(tone.copy(alpha = 0.12f))
                        .border(1.dp, tone.copy(alpha = 0.26f), RoundedCornerShape(9.dp)),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        text = "#$index",
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.ExtraBold,
                        color = tone,
                    )
                }
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "${item.ip}:${item.port}",
                        style = MaterialTheme.typography.bodyMedium.copy(
                            fontFamily = FontFamily.Monospace,
                            fontWeight = FontWeight.SemiBold,
                        ),
                        color = palette.text0,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        text = listOfNotNull(
                            item.region.ifBlank { null },
                            item.city,
                            item.colo,
                        ).joinToString(" · ").ifBlank { "地区待识别" },
                        style = MaterialTheme.typography.labelSmall,
                        color = palette.text2,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                StatusPill(
                    text = if (item.status.equals("passed", ignoreCase = true)) "可用" else item.status,
                    tone = if (item.status.equals("passed", ignoreCase = true)) palette.green else palette.pink,
                )
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(7.dp),
            ) {
                ResultMetric("延迟", item.latencyMs?.let { "$it ms" } ?: "—", palette.cyan, Modifier.weight(1f))
                ResultMetric(
                    "下载 MB/s",
                    item.downloadMbS?.let { String.format(Locale.US, "%.2f", it) } ?: "—",
                    palette.green,
                    Modifier.weight(1f),
                    secondary = item.downloadMbps?.let {
                        String.format(Locale.US, "%.1f Mbps", it)
                    },
                )
                ResultMetric(
                    "丢包",
                    item.lossPercent?.let { String.format(Locale.US, "%.1f%%", it) } ?: "—",
                    palette.pink,
                    Modifier.weight(1f),
                )
                ResultMetric(
                    "评分",
                    item.score?.let { String.format(Locale.US, "%.1f", it) } ?: "—",
                    tone,
                    Modifier.weight(1f),
                )
            }
            Text(
                text = "稳定性 " + (
                    item.stabilityPercent?.let {
                        String.format(Locale.US, "%.0f%%", it)
                    } ?: "—"
                    ),
                style = MaterialTheme.typography.labelSmall,
                color = palette.text2,
                maxLines = 1,
            )
        }
    }
}

@Composable
private fun ResultMetric(
    label: String,
    value: String,
    color: Color,
    modifier: Modifier = Modifier,
    secondary: String? = null,
) {
    val palette = Mikasa.palette
    Column(
        modifier = modifier
            .clip(RoundedCornerShape(8.dp))
            .background(palette.bg0.copy(alpha = if (palette.isDark) 0.36f else 0.35f))
            .padding(horizontal = 7.dp, vertical = 6.dp),
        verticalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            color = palette.text3,
            maxLines = 1,
        )
        Text(
            text = value,
            style = MaterialTheme.typography.labelMedium,
            fontWeight = FontWeight.SemiBold,
            color = color,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        if (secondary != null) {
            Text(
                text = secondary,
                style = MaterialTheme.typography.labelSmall,
                color = palette.text3,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}
