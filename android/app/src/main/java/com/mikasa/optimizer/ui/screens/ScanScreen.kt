package com.mikasa.optimizer.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.Pause
import androidx.compose.material.icons.outlined.PlayArrow
import androidx.compose.material.icons.outlined.Stop
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.mikasa.optimizer.core.MikasaEngineBridge
import com.mikasa.optimizer.core.ScanLogEntry
import com.mikasa.optimizer.core.ScanPhase
import com.mikasa.optimizer.core.ScanProgress
import com.mikasa.optimizer.core.displayMessage
import com.mikasa.optimizer.service.ScanForegroundService
import com.mikasa.optimizer.ui.components.ConsolePanel
import com.mikasa.optimizer.ui.components.EmptyState
import com.mikasa.optimizer.ui.components.InlineInfo
import com.mikasa.optimizer.ui.components.MikasaCard
import com.mikasa.optimizer.ui.components.ScreenColumn
import com.mikasa.optimizer.ui.components.ScreenHeader
import com.mikasa.optimizer.ui.components.SectionTitle
import com.mikasa.optimizer.ui.components.StatusPill
import com.mikasa.optimizer.ui.components.WinGhostButton
import com.mikasa.optimizer.ui.components.WinProgress
import com.mikasa.optimizer.ui.theme.Mikasa
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

private data class ScanStage(
    val phase: ScanPhase,
    val title: String,
    val detail: String,
    val index: String,
)

private val ScanStages = listOf(
    ScanStage(ScanPhase.TCP_PROBE, "TCP 探测", "建立连接并筛除不可达地址", "01"),
    ScanStage(ScanPhase.HTTPS_PROBE, "HTTPS 探测", "确认 Cloudflare 入口与响应", "02"),
    ScanStage(ScanPhase.COLO_DETECT, "colo 识别", "解析边缘节点与地区信息", "03"),
    ScanStage(ScanPhase.LATENCY_PROBE, "延迟复测", "多轮采样并计算稳定性", "04"),
    ScanStage(ScanPhase.DOWNLOAD_PROBE, "下载测速", "按核心配额测试真实吞吐", "05"),
    ScanStage(ScanPhase.FINALIZE, "评分排序", "按共享评分规则生成最终结果", "06"),
)

@Composable
fun ScanScreen(
    bridge: MikasaEngineBridge,
    onMessage: (String) -> Unit,
) {
    val palette = Mikasa.palette
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val progress: ScanProgress by bridge.observeScanProgress()
        .collectAsState(initial = ScanProgress())
    var logs by remember { mutableStateOf<List<ScanLogEntry>>(emptyList()) }

    LaunchedEffect(bridge) {
        bridge.observeScanLogs().collect { entry ->
            logs = (logs + entry).takeLast(200)
        }
    }
    val fraction = if (progress.total > 0) {
        progress.completed.toFloat() / progress.total
    } else {
        0f
    }

    ScreenColumn {
        ScreenHeader(
            title = "扫描任务",
            subtitle = "真实阶段、地区进度、延迟、下载测速与错误日志",
            trailing = {
                StatusPill(
                    text = if (progress.isRunning) "运行中" else "等待任务",
                    tone = if (progress.isRunning) palette.green else palette.pink,
                )
            },
        )

        MikasaCard {
            SectionTitle("当前阶段", progress.phase.name)
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Box(
                    modifier = Modifier
                        .size(44.dp)
                        .clip(RoundedCornerShape(12.dp))
                        .background(
                            Brush.linearGradient(
                                listOf(
                                    palette.blue.copy(alpha = 0.22f),
                                    palette.violet.copy(alpha = 0.12f),
                                ),
                            ),
                        )
                        .border(1.dp, palette.blue.copy(alpha = 0.28f), RoundedCornerShape(12.dp)),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        text = "%02d".format(
                            ScanStages.indexOfFirst { it.phase == progress.phase }
                                .takeIf { it >= 0 }
                                ?.plus(1)
                                ?: 0,
                        ),
                        style = MaterialTheme.typography.titleLarge,
                        fontWeight = FontWeight.ExtraBold,
                        color = palette.blueBright,
                    )
                }
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = progress.message.ifBlank { "等待核心提交扫描任务" },
                        style = MaterialTheme.typography.bodyMedium,
                        color = palette.text1,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        text = "已完成 ${progress.completed} / ${progress.total} · 通过 ${progress.passed}",
                        style = MaterialTheme.typography.labelSmall,
                        color = palette.text2,
                    )
                }
                StatusPill(
                    text = "${(fraction * 100).toInt()}%",
                    tone = palette.cyan,
                )
            }
            WinProgress(fraction = fraction)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                ScanCounter("已完成", progress.completed.toString(), palette.cyan, Modifier.weight(1f))
                ScanCounter("已通过", progress.passed.toString(), palette.green, Modifier.weight(1f))
                ScanCounter("总计", progress.total.toString(), palette.violet, Modifier.weight(1f))
            }
            if (!bridge.nativeCoreStatus.scanExecutorWired) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(9.dp))
                        .background(palette.amber.copy(alpha = 0.08f))
                        .border(1.dp, palette.amber.copy(alpha = 0.2f), RoundedCornerShape(9.dp))
                        .padding(horizontal = 10.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(7.dp),
                ) {
                    StatusPill("CORE NOTICE", palette.amber)
                    Text(
                        text = "原生核心已加载，扫描执行器仍待接线",
                        style = MaterialTheme.typography.labelSmall,
                        color = palette.amber,
                        maxLines = 2,
                    )
                }
            }
        }

        MikasaCard {
            SectionTitle("扫描阶段", "由共享核心顺序驱动")
            ScanStages.forEach { stage ->
                ScanStageRow(stage = stage, currentPhase = progress.phase)
            }
        }

        MikasaCard {
            SectionTitle("地区进度", "未开始时保持空状态")
            EmptyState(
                title = "暂无地区进度",
                detail = "开始扫描后显示各地区 TCP、HTTPS、colo 与测速阶段",
            )
        }

        MikasaCard {
            SectionTitle("控制任务", "前台 Service 保持运行资格")
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                WinGhostButton(
                    text = "暂停",
                    icon = Icons.Outlined.Pause,
                    modifier = Modifier.weight(1f),
                    onClick = {
                        scope.launch {
                            onMessage(bridge.pauseScan().displayMessage() ?: "已请求暂停")
                            ScanForegroundService.pause(context)
                        }
                    },
                )
                WinGhostButton(
                    text = "继续",
                    icon = Icons.Outlined.PlayArrow,
                    modifier = Modifier.weight(1f),
                    onClick = {
                        scope.launch {
                            onMessage(bridge.resumeScan().displayMessage() ?: "已请求继续")
                            ScanForegroundService.resume(context)
                        }
                    },
                )
                WinGhostButton(
                    text = "取消",
                    icon = Icons.Outlined.Stop,
                    modifier = Modifier.weight(1f),
                    danger = true,
                    onClick = {
                        scope.launch {
                            onMessage(bridge.cancelScan().displayMessage() ?: "已请求取消")
                            ScanForegroundService.cancel(context)
                        }
                    },
                )
            }
            InlineInfo("Service 只承载 Android 前台生命周期与通知，扫描循环不在 Service 内执行。")
        }

        MikasaCard {
            SectionTitle("错误与日志", "真实输出")
            ConsolePanel(
                lines = logs.takeLast(40).map { entry ->
                    "${formatTime(entry.timestampEpochMs)} ${entry.level} ${entry.message}"
                },
                emptyTitle = "暂无日志",
                emptyDetail = "核心接入后显示阶段日志与错误信息",
                height = 176,
            )
        }
    }
}

@Composable
private fun ScanCounter(
    label: String,
    value: String,
    color: Color,
    modifier: Modifier = Modifier,
) {
    val palette = Mikasa.palette
    Column(
        modifier = modifier
            .clip(RoundedCornerShape(9.dp))
            .background(palette.bg1.copy(alpha = if (palette.isDark) 0.44f else 0.52f))
            .border(1.dp, palette.line, RoundedCornerShape(9.dp))
            .padding(horizontal = 10.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        Text(
            text = value,
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.Bold,
            color = color,
        )
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            color = palette.text3,
        )
    }
}

@Composable
private fun ScanStageRow(
    stage: ScanStage,
    currentPhase: ScanPhase,
) {
    val palette = Mikasa.palette
    val active = currentPhase == stage.phase
    val complete = currentPhase.ordinal > stage.phase.ordinal &&
        currentPhase != ScanPhase.FAILED
    val tone = when {
        active -> palette.blueBright
        complete -> palette.green
        else -> palette.text3
    }
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(10.dp))
            .background(
                if (active) palette.blue.copy(alpha = 0.09f) else Color.Transparent,
            )
            .border(
                1.dp,
                if (active) palette.blue.copy(alpha = 0.22f) else Color.Transparent,
                RoundedCornerShape(10.dp),
            )
            .padding(horizontal = 9.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Box(
            modifier = Modifier
                .size(26.dp)
                .clip(RoundedCornerShape(8.dp))
                .background(tone.copy(alpha = 0.11f))
                .border(1.dp, tone.copy(alpha = 0.24f), RoundedCornerShape(8.dp)),
            contentAlignment = Alignment.Center,
        ) {
            if (complete) {
                Icon(
                    imageVector = Icons.Outlined.Check,
                    contentDescription = null,
                    modifier = Modifier.size(14.dp),
                    tint = tone,
                )
            } else {
                Text(
                    text = stage.index,
                    style = MaterialTheme.typography.labelSmall,
                    fontWeight = FontWeight.Bold,
                    color = tone,
                )
            }
        }
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = stage.title,
                style = MaterialTheme.typography.labelLarge,
                color = if (active || complete) palette.text0 else palette.text1,
            )
            Text(
                text = stage.detail,
                style = MaterialTheme.typography.labelSmall,
                color = palette.text3,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        StatusPill(
            text = when {
                active -> "进行中"
                complete -> "完成"
                else -> "待开始"
            },
            tone = tone,
        )
    }
}

private fun formatTime(epochMs: Long): String =
    SimpleDateFormat("HH:mm:ss", Locale.getDefault()).format(Date(epochMs))
