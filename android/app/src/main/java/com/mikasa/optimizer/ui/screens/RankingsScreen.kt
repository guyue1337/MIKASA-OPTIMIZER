package com.mikasa.optimizer.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Refresh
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
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.mikasa.optimizer.core.BridgeResult
import com.mikasa.optimizer.core.MikasaEngineBridge
import com.mikasa.optimizer.core.RegionCatalogSupport
import com.mikasa.optimizer.core.ResultFilter
import com.mikasa.optimizer.core.ScanPhase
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
import com.mikasa.optimizer.ui.components.WinGhostButton
import com.mikasa.optimizer.ui.theme.Mikasa
import com.mikasa.optimizer.ui.theme.MikasaPalette
import kotlinx.coroutines.launch
import java.time.Duration
import java.time.LocalDateTime
import java.util.Locale

private val SortOptions = listOf(
    "score" to "综合评分",
    "latency" to "延迟",
    "download" to "下载速度",
    "loss" to "丢包率",
)

private const val RETEST_INTERVAL_HOURS = 24L
private const val MAX_BATCH_RETESTS = 12
private const val RESULT_PAGE_SIZE = 40

@Composable
fun RankingsScreen(
    bridge: MikasaEngineBridge,
    onMessage: (String) -> Unit,
) {
    val palette = Mikasa.palette
    val scope = rememberCoroutineScope()
    val preferredRegions = remember(bridge.preferredRegions, bridge.regionCatalog) {
        val keys = bridge.preferredRegions
            .ifEmpty { bridge.regionCatalog.take(RegionCatalogSupport.defaultPreferredKeys.size).map { it.key } }
            .ifEmpty { RegionCatalogSupport.defaultPreferredKeys }
        keys.map { key -> key to bridge.regionLabel(key) }
    }
    val preferredRegionKeys = remember(preferredRegions) {
        preferredRegions.map { it.first }.toSet()
    }
    var selectedRegion by remember { mutableStateOf<String?>(null) }
    var sortBy by remember { mutableStateOf("score") }
    var allResults by remember { mutableStateOf<List<ScanResultItem>>(emptyList()) }
    var loadedOnce by remember { mutableStateOf(false) }
    var reloadVersion by remember { mutableStateOf(0) }
    var retestingKey by remember { mutableStateOf<String?>(null) }
    var batchRunning by remember { mutableStateOf(false) }
    var batchDone by remember { mutableStateOf(0) }
    var batchTotal by remember { mutableStateOf(0) }
    var visibleLimit by remember { mutableStateOf(RESULT_PAGE_SIZE) }
    val progress: ScanProgress by bridge.observeScanProgress()
        .collectAsState(initial = ScanProgress())
    val scanRunning = progress.isRunning
    val settledPhase = if (progress.isRunning) ScanPhase.IDLE else progress.phase

    suspend fun reload() {
        when (
            val result = bridge.getResults(
                ResultFilter(sortBy = sortBy, descending = true),
            )
        ) {
            is BridgeResult.Success -> allResults = result.value
            is BridgeResult.Failure -> {
                allResults = emptyList()
                onMessage(result.message)
            }
            is BridgeResult.Unavailable -> {
                allResults = emptyList()
                onMessage(result.message)
            }
        }
        loadedOnce = true
    }

    suspend fun executeRetest(item: ScanResultItem): Boolean {
        val key = item.nodeKey()
        retestingKey = key
        return try {
            when (val result = bridge.retestResult(item.ip, item.port)) {
                is BridgeResult.Success -> {
                    val outcome = result.value
                    val updated = outcome.result
                    if (updated != null) {
                        allResults = allResults.map { current ->
                            if (current.nodeKey() == key) {
                                updated.copy(rounds = outcome.rounds)
                            } else {
                                current
                            }
                        }
                    }
                    onMessage(outcome.message)
                    reloadVersion += 1
                    outcome.ok
                }
                is BridgeResult.Failure -> {
                    onMessage(result.message)
                    false
                }
                is BridgeResult.Unavailable -> {
                    onMessage(result.message)
                    false
                }
            }
        } finally {
            retestingKey = null
        }
    }

    LaunchedEffect(bridge, sortBy, settledPhase, reloadVersion) {
        reload()
    }

    val extraRegions = remember(allResults, bridge.regionCatalog, preferredRegionKeys) {
        allResults
            .groupBy { it.region.trim().lowercase(Locale.US).ifBlank { "unknown" } }
            .filterKeys {
                it !in preferredRegionKeys && it != "unknown" && it != "global" && it.isNotBlank()
            }
            .map { (key, rows) ->
                val catalogLabel = bridge.regionCatalog.firstOrNull { it.key == key }?.name
                val storedLabel = rows.firstOrNull()?.regionName
                    ?.trim()
                    ?.takeIf { it.isNotEmpty() && it != "未知地区" && it != key.uppercase(Locale.US) }
                key to (catalogLabel ?: storedLabel ?: bridge.regionLabel(key))
            }
            .sortedWith(
                compareBy<Pair<String, String>> { bridge.regionSortPosition(it.first) }
                    .thenBy { it.first },
            )
    }
    val visibleResults = remember(allResults, selectedRegion, preferredRegionKeys) {
        allResults.filter { item ->
            val key = item.region.trim().lowercase(Locale.US).ifBlank { "unknown" }
            when (selectedRegion) {
                null, "all" -> true
                "global" -> key !in preferredRegionKeys && key != "unknown"
                "unknown" -> key == "unknown"
                else -> key == selectedRegion
            }
        }
    }
    val targetsForBatch = remember(visibleResults) {
        visibleResults
            .filter { it.status.equals("passed", ignoreCase = true) && it.needsRetest() }
            .take(MAX_BATCH_RETESTS)
    }
    val degradedCount = visibleResults.count {
        it.status.equals("passed", ignoreCase = true) &&
            (it.retestStatus.equals("degraded", ignoreCase = true) || it.isStale())
    }
    val shownResults = remember(visibleResults, visibleLimit) {
        visibleResults.take(visibleLimit)
    }

    LaunchedEffect(selectedRegion, sortBy, reloadVersion) {
        visibleLimit = RESULT_PAGE_SIZE
    }

    ScreenColumn {
        ScreenHeader(
            title = "地区排名",
            subtitle = "真实 colo 识别国家与城市；支持两次下载复测、降速提醒与过期节点复测",
            trailing = {
                StatusPill(
                    text = if (visibleResults.isEmpty()) "暂无结果" else "${visibleResults.size} 条",
                    tone = if (visibleResults.isEmpty()) palette.pink else palette.green,
                )
            },
        )

        MikasaCard {
            SectionTitle("地区筛选", "首选地区 · 全球真实 colo · 未知地区")
            val baseRegions: List<Pair<String?, String>> = buildList {
                add(null to "全部")
                preferredRegions.forEach { (key, label) -> add(key to label) }
                add("global" to "全球其他")
                add("unknown" to "未知地区")
            }
            baseRegions.chunked(4).forEach { rowItems ->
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
            if (extraRegions.isNotEmpty()) {
                SectionTitle("全球其他已识别地区", "${extraRegions.size} 个国家 / 地区")
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(7.dp),
                ) {
                    extraRegions.forEach { (code, label) ->
                        WinChip(
                            text = label,
                            selected = selectedRegion == code,
                            onClick = { selectedRegion = code },
                        )
                    }
                }
            }

            SectionTitle("排序方式", if (sortBy == "download") "速度优先" else "真实指标")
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
            InlineInfo(
                "正式通过的结果始终排在参考结果之前。安卓复测使用与桌面相同的双下载样本：" +
                    "两次完整测速取均值，并要求一致率不低于 60%，不会为了提速缩短下载时间。",
            )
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
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                WinGhostButton(
                    text = when {
                        batchRunning -> "复测中 $batchDone/$batchTotal"
                        degradedCount > 0 -> "复测降速/过期 ($degradedCount)"
                        else -> "复测降速/过期"
                    },
                    onClick = {
                        if (targetsForBatch.isEmpty()) {
                            onMessage("当前列表没有降速或超过 24 小时未复测的正式结果")
                        } else {
                            scope.launch {
                                batchRunning = true
                                batchTotal = targetsForBatch.size
                                batchDone = 0
                                var passed = 0
                                for (item in targetsForBatch) {
                                    if (executeRetest(item)) passed += 1
                                    batchDone += 1
                                }
                                batchRunning = false
                                onMessage(
                                    "批量复测完成：通过 $passed，未通过 ${targetsForBatch.size - passed}",
                                )
                            }
                        }
                    },
                    enabled = !scanRunning && !batchRunning && retestingKey == null,
                )
                WinGhostButton(
                    text = "刷新",
                    onClick = { reloadVersion += 1 },
                    enabled = !batchRunning && retestingKey == null,
                    icon = Icons.Outlined.Refresh,
                )
            }
            Text(
                text = if (scanRunning) {
                    "扫描任务运行中，结束后才能复测，避免带宽竞争影响结果。"
                } else {
                    "批量复测最多 ${MAX_BATCH_RETESTS} 条，依次单线程执行以保持速度准确；单条约需 25–35 秒。"
                },
                style = MaterialTheme.typography.labelSmall,
                color = if (scanRunning) palette.amber else palette.text2,
            )
            if (!loadedOnce || visibleResults.isEmpty()) {
                EmptyState(
                    title = if (loadedOnce) "本轮暂无排名结果" else "正在读取结果",
                    detail = "完成一轮扫描后，这里会从最好的 IP 开始显示地区、延迟、速度、稳定性与复测状态",
                )
            } else {
                Column(verticalArrangement = Arrangement.spacedBy(9.dp)) {
                    shownResults.forEachIndexed { index, item ->
                        ResultCard(
                            index = index + 1,
                            item = item,
                            retesting = retestingKey == item.nodeKey(),
                            retestEnabled = !scanRunning && !batchRunning && retestingKey == null,
                            onRetest = {
                                scope.launch {
                                    executeRetest(item)
                                }
                            },
                        )
                    }
                    if (visibleResults.size > shownResults.size) {
                        WinGhostButton(
                            text = "再显示 ${minOf(RESULT_PAGE_SIZE, visibleResults.size - shownResults.size)} 条（${shownResults.size}/${visibleResults.size}）",
                            onClick = { visibleLimit += RESULT_PAGE_SIZE },
                        )
                    }
                }
            }
        }
    }
}

private fun ScanResultItem.nodeKey(): String = "$ip:$port"

private fun parseLocalTime(text: String?): LocalDateTime? {
    val normalized = text?.trim()?.takeIf { it.isNotEmpty() } ?: return null
    return runCatching { LocalDateTime.parse(normalized.replace(' ', 'T')) }.getOrNull()
}

private fun ScanResultItem.latestTestTime(): LocalDateTime? =
    parseLocalTime(retestedAt) ?: parseLocalTime(testedAt)

private fun ScanResultItem.isStale(): Boolean {
    val tested = latestTestTime() ?: return false
    return Duration.between(tested, LocalDateTime.now()).toHours() >= RETEST_INTERVAL_HOURS
}

private fun ScanResultItem.needsRetest(): Boolean =
    retestStatus.equals("degraded", ignoreCase = true) || isStale()

private fun statusLabel(status: String): String = when (status.lowercase(Locale.US)) {
    "passed" -> "可用"
    "latency_below" -> "未达延迟"
    "speed_below" -> "速度偏低"
    "latency_unstable" -> "延迟不稳"
    "speed_unstable" -> "速度不稳"
    "latency_failed" -> "延迟失败"
    "download_failed" -> "下载失败"
    "quota_full" -> "超出配额"
    "https_failed" -> "HTTPS 失败"
    "failed" -> "复测失败"
    "" -> "参考"
    else -> status
}

private fun statusTone(status: String, palette: MikasaPalette): Color = when (status.lowercase(Locale.US)) {
    "passed" -> palette.green
    "speed_below", "latency_below", "quota_full" -> palette.amber
    "latency_unstable", "speed_unstable" -> palette.pink
    else -> palette.red
}

private fun formatDelta(value: Double): String =
    String.format(Locale.US, "%+.0f%%", value)

@Composable
private fun ResultCard(
    index: Int,
    item: ScanResultItem,
    retesting: Boolean,
    retestEnabled: Boolean,
    onRetest: () -> Unit,
) {
    val palette = Mikasa.palette
    val tone = when (index) {
        1 -> palette.amber
        2 -> palette.cyan
        3 -> palette.violet
        else -> palette.blue
    }
    val degraded = item.retestStatus.equals("degraded", ignoreCase = true)
    val stale = item.isStale()
    val locationParts = buildList {
        item.regionName.trim().takeIf { it.isNotEmpty() }?.let(::add)
        val city = item.city?.trim().orEmpty()
        if (city.isNotEmpty() && none { it.contains(city) }) add(city)
        item.colo?.trim().orEmpty().takeIf { it.isNotEmpty() }?.let(::add)
    }.joinToString(" · ").ifBlank { "地区待识别" }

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
                if (degraded) palette.pink.copy(alpha = 0.4f)
                else if (index <= 3) tone.copy(alpha = 0.22f)
                else palette.line,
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
                        text = locationParts,
                        style = MaterialTheme.typography.labelSmall,
                        color = palette.text2,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                Column(
                    horizontalAlignment = Alignment.End,
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    StatusPill(
                        text = statusLabel(item.status),
                        tone = statusTone(item.status, palette),
                    )
                    when {
                        degraded -> StatusPill(
                            text = "降速 " + (item.speedDeltaPct?.let(::formatDelta) ?: "明显"),
                            tone = palette.pink,
                        )
                        stale -> StatusPill(text = "超过 24h", tone = palette.amber)
                        item.retestCount > 0 -> StatusPill(text = "已复测", tone = palette.cyan)
                    }
                }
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
                text = buildString {
                    append("真连接稳定性 ")
                    append(
                        item.stabilityPercent?.let {
                            String.format(Locale.US, "%.0f%%", it)
                        } ?: "—",
                    )
                    if ((item.downloadStability ?: 0.0) > 0.0) {
                        append(" · 两次下载一致率 ")
                        append(String.format(Locale.US, "%.0f%%", item.downloadStability))
                    }
                    if (item.speedDeltaPct != null && !degraded) {
                        append(" · 较上次 ")
                        append(formatDelta(item.speedDeltaPct))
                    }
                },
                style = MaterialTheme.typography.labelSmall,
                color = if (degraded) palette.pink else palette.text2,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Text(
                    text = buildString {
                        append(if (item.retestCount > 0) "上次复测 " else "本轮测试 ")
                        append(item.latestTestTime()?.toString()?.replace('T', ' ') ?: "时间未知")
                        if (item.retestCount > 0) append(" · 第 ${item.retestCount} 次")
                    },
                    modifier = Modifier.weight(1f),
                    style = MaterialTheme.typography.labelSmall,
                    color = palette.text3,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                WinGhostButton(
                    text = if (retesting) "复测中…" else "复测下载/延迟",
                    onClick = onRetest,
                    enabled = retestEnabled,
                    icon = Icons.Outlined.Refresh,
                )
            }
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
