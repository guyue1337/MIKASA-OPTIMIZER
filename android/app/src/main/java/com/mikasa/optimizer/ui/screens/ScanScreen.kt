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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.mikasa.optimizer.core.MikasaEngineBridge
import com.mikasa.optimizer.core.ScanLogEntry
import com.mikasa.optimizer.core.ScanPhase
import com.mikasa.optimizer.core.ScanProgress
import com.mikasa.optimizer.core.displayMessage
import com.mikasa.optimizer.ui.components.InlineInfo
import com.mikasa.optimizer.ui.components.MikasaCard
import com.mikasa.optimizer.ui.components.ScanLogPanel
import com.mikasa.optimizer.ui.components.ScreenColumn
import com.mikasa.optimizer.ui.components.ScreenHeader
import com.mikasa.optimizer.ui.components.SectionTitle
import com.mikasa.optimizer.ui.components.StatusPill
import com.mikasa.optimizer.ui.components.WinGhostButton
import com.mikasa.optimizer.ui.components.WinProgress
import com.mikasa.optimizer.ui.theme.Mikasa
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

private data class ScanStage(
    val phase: ScanPhase,
    val title: String,
    val detail: String,
    val index: String,
)

private val ScanStages = listOf(
    ScanStage(ScanPhase.TCP_PROBE, "TCP 探测", "建立连接并筛除不可达地址", "01"),
    ScanStage(ScanPhase.HTTPS_PROBE, "HTTPS / colo / 真连接延迟", "校验 Cloudflare 入口并多轮 HTTPS 实连", "02"),
    ScanStage(ScanPhase.DOWNLOAD_PROBE, "下载测速", "按核心配额测试真实吞吐", "03"),
    ScanStage(ScanPhase.STABILITY_PROBE, "稳定性复测", "真实 HTTPS 请求成功率复测", "04"),
    ScanStage(ScanPhase.FINALIZE, "评分排序", "按共享评分规则生成最终结果", "05"),
)

@Composable
fun ScanScreen(
    bridge: MikasaEngineBridge,
    onMessage: (String) -> Unit,
) {
    val palette = Mikasa.palette
    val scope = rememberCoroutineScope()
    val progress: ScanProgress by bridge.observeScanProgress()
        .collectAsState(initial = ScanProgress())
    var logs by remember { mutableStateOf<List<ScanLogEntry>>(emptyList()) }

    LaunchedEffect(bridge) {
        val pending = ArrayDeque<ScanLogEntry>()
        val flushJob = launch {
            while (isActive) {
                delay(120)
                if (pending.isNotEmpty()) {
                    val batch = pending.toList()
                    pending.clear()
                    logs = (logs + batch).takeLast(200)
                }
            }
        }
        try {
            bridge.observeScanLogs().collect { entry ->
                pending.addLast(entry)
            }
        } finally {
            flushJob.cancel()
            if (pending.isNotEmpty()) {
                logs = (logs + pending.toList()).takeLast(200)
            }
        }
    }
    val completed = progress.phase == ScanPhase.COMPLETED && !progress.isRunning
    val fraction = when {
        completed -> 1f
        progress.total > 0 -> (progress.completed.toFloat() / progress.total).coerceIn(0f, 1f)
        else -> 0f
    }
    val statusText = when {
        progress.isPaused -> "已暂停"
        progress.isRunning -> "运行中"
        progress.phase == ScanPhase.COMPLETED -> "已完成"
        progress.phase == ScanPhase.FAILED -> "失败"
        progress.phase == ScanPhase.CANCELLED -> "已取消"
        else -> "等待任务"
    }
    val statusTone = when {
        progress.isPaused -> palette.amber
        progress.isRunning -> palette.green
        progress.phase == ScanPhase.COMPLETED -> palette.green
        progress.phase == ScanPhase.FAILED -> palette.red
        progress.phase == ScanPhase.CANCELLED -> palette.amber
        else -> palette.pink
    }

    ScreenColumn {
        ScreenHeader(
            title = "扫描任务",
            subtitle = "真实阶段、真连接延迟、下载测速与错误日志",
            trailing = {
                StatusPill(text = statusText, tone = statusTone)
            },
        )

        MikasaCard {
            SectionTitle("当前阶段", phaseLabel(progress.phase, completed))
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
                            when {
                                completed -> ScanStages.size
                                else -> ScanStages.indexOfFirst {
                                    it.phase == normalizedStagePhase(progress.phase)
                                }.takeIf { it >= 0 }?.plus(1) ?: 0
                            },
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
                        text = if (completed) {
                            "本轮已结束 · 通过 ${progress.passed}"
                        } else {
                            "当前阶段 ${progress.completed} / ${progress.total} · 通过 ${progress.passed}"
                        },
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
            ScanStages.forEachIndexed { index, stage ->
                ScanStageRow(
                    stage = stage,
                    stageIndex = index,
                    currentPhase = processedStagePhase(progress.phase, completed),
                )
            }
        }

        MikasaCard {
            SectionTitle("控制任务", "前台 Service 保持运行资格")
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                WinGhostButton(
                    text = "暂停",
                    icon = Icons.Outlined.Pause,
                    modifier = Modifier.weight(1f),
                    enabled = progress.isRunning && !progress.isPaused,
                    onClick = {
                        scope.launch {
                            val result = bridge.pauseScan()
                            onMessage(result.displayMessage() ?: "已请求暂停")
                        }
                    },
                )
                WinGhostButton(
                    text = "继续",
                    icon = Icons.Outlined.PlayArrow,
                    modifier = Modifier.weight(1f),
                    enabled = progress.isRunning && progress.isPaused,
                    onClick = {
                        scope.launch {
                            val result = bridge.resumeScan()
                            onMessage(result.displayMessage() ?: "已请求继续")
                        }
                    },
                )
                WinGhostButton(
                    text = "取消",
                    icon = Icons.Outlined.Stop,
                    modifier = Modifier.weight(1f),
                    danger = true,
                    enabled = progress.isRunning,
                    onClick = {
                        scope.launch {
                            val result = bridge.cancelScan()
                            onMessage(result.displayMessage() ?: "已请求取消")
                        }
                    },
                )
            }
            InlineInfo("前台 Service 仅承载通知与进程保活，控制操作统一由共享核心处理。")
        }

        MikasaCard {
            SectionTitle("错误与日志", "真实输出")
            ScanLogPanel(
                entries = logs,
                emptyTitle = "暂无日志",
                emptyDetail = "开始扫描后实时显示阶段日志与错误信息",
                height = 300,
            )
        }
    }
}

private fun normalizedStagePhase(phase: ScanPhase): ScanPhase = when (phase) {
    ScanPhase.COLO_DETECT, ScanPhase.LATENCY_PROBE -> ScanPhase.HTTPS_PROBE
    else -> phase
}

private fun processedStagePhase(phase: ScanPhase, completed: Boolean): ScanPhase =
    if (completed) ScanPhase.COMPLETED else normalizedStagePhase(phase)

private fun phaseLabel(phase: ScanPhase, completed: Boolean): String {
    if (completed) return "已完成"
    return when (normalizedStagePhase(phase)) {
        ScanPhase.IDLE -> "等待开始"
        ScanPhase.TCP_PROBE -> "TCP 探测"
        ScanPhase.HTTPS_PROBE -> "HTTPS / colo / 真连接延迟"
        ScanPhase.DOWNLOAD_PROBE -> "下载测速"
        ScanPhase.STABILITY_PROBE -> "稳定性复测"
        ScanPhase.FINALIZE -> "评分排序"
        ScanPhase.COMPLETED -> "已完成"
        ScanPhase.FAILED -> "扫描失败"
        ScanPhase.CANCELLED -> "已取消"
        else -> phase.name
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
    stageIndex: Int,
    currentPhase: ScanPhase,
) {
    val palette = Mikasa.palette
    val activeIndex = ScanStages.indexOfFirst { it.phase == currentPhase }
    val active = activeIndex == stageIndex
    val complete = when {
        currentPhase == ScanPhase.COMPLETED -> true
        currentPhase == ScanPhase.IDLE ||
            currentPhase == ScanPhase.FAILED ||
            currentPhase == ScanPhase.CANCELLED -> false
        activeIndex >= 0 -> activeIndex > stageIndex
        else -> false
    }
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
