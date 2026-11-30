package com.mikasa.optimizer.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Bolt
import androidx.compose.material.icons.outlined.CloudUpload
import androidx.compose.material.icons.outlined.Download
import androidx.compose.material.icons.outlined.Pause
import androidx.compose.material.icons.outlined.PlayArrow
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.Stop
import androidx.compose.material.icons.outlined.Tune
import androidx.compose.material.icons.outlined.Wifi
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.mikasa.optimizer.core.BridgeResult
import com.mikasa.optimizer.core.MikasaEngineBridge
import com.mikasa.optimizer.core.NetworkInfo
import com.mikasa.optimizer.core.ScanLogEntry
import com.mikasa.optimizer.core.ScanProgress
import com.mikasa.optimizer.core.ScanRequest
import com.mikasa.optimizer.core.displayMessage
import com.mikasa.optimizer.service.ScanForegroundService
import com.mikasa.optimizer.ui.components.BrandBanner
import com.mikasa.optimizer.ui.components.ConsolePanel
import com.mikasa.optimizer.ui.components.EmptyChart
import com.mikasa.optimizer.ui.components.InlineInfo
import com.mikasa.optimizer.ui.components.MetricCard
import com.mikasa.optimizer.ui.components.MetricGrid
import com.mikasa.optimizer.ui.components.MikasaCard
import com.mikasa.optimizer.ui.components.ScreenColumn
import com.mikasa.optimizer.ui.components.ScreenHeader
import com.mikasa.optimizer.ui.components.SectionTitle
import com.mikasa.optimizer.ui.components.StatusPill
import com.mikasa.optimizer.ui.components.TextAction
import com.mikasa.optimizer.ui.components.WinGhostButton
import com.mikasa.optimizer.ui.components.WinPrimaryButton
import com.mikasa.optimizer.ui.components.WinProgress
import com.mikasa.optimizer.ui.components.WinSwitch
import com.mikasa.optimizer.ui.components.WinTextField
import com.mikasa.optimizer.ui.navigation.AppDestination
import com.mikasa.optimizer.ui.theme.Mikasa
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

private data class RegionOption(
    val code: String,
    val name: String,
    val flag: String,
    val short: String,
)

private val Regions = listOf(
    RegionOption("hk", "香港", "🇭🇰", "HK"),
    RegionOption("tw", "台湾", "🇹🇼", "TW"),
    RegionOption("jp", "日本", "🇯🇵", "JP"),
    RegionOption("sg", "新加坡", "🇸🇬", "SG"),
    RegionOption("kr", "韩国", "🇰🇷", "KR"),
    RegionOption("fr", "法国", "🇫🇷", "FR"),
    RegionOption("us", "美国", "🇺🇸", "US"),
)

@Composable
fun OverviewScreen(
    bridge: MikasaEngineBridge,
    onNavigate: (AppDestination) -> Unit,
    onMessage: (String) -> Unit,
) {
    val palette = Mikasa.palette
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val selectedRegions = remember { mutableStateListOf("hk", "tw", "jp", "sg", "kr", "fr", "us") }
    var port by rememberSaveable { mutableStateOf("443") }
    var concurrency by rememberSaveable { mutableStateOf("64") }
    var perRegionTop by rememberSaveable { mutableStateOf("20") }
    var latencyLimit by rememberSaveable { mutableStateOf("1500") }
    var downloadSeconds by rememberSaveable { mutableStateOf("10") }
    var downloadConcurrency by rememberSaveable { mutableStateOf("4") }
    var smartSupplement by rememberSaveable { mutableStateOf(true) }
    var networkInfo by remember { mutableStateOf<NetworkInfo?>(null) }
    var networkError by remember { mutableStateOf<String?>(null) }
    var networkLoading by remember { mutableStateOf(true) }
    val progress: ScanProgress by bridge.observeScanProgress()
        .collectAsState(initial = ScanProgress())
    var logs by remember { mutableStateOf<List<ScanLogEntry>>(emptyList()) }

    fun refreshNetwork(force: Boolean) {
        if (networkLoading) return
        networkLoading = true
        networkError = null
        scope.launch {
            when (val result = bridge.detectNetwork(force)) {
                is BridgeResult.Success -> {
                    networkInfo = result.value
                    networkError = null
                    onMessage("网络检测完成")
                }
                is BridgeResult.Failure -> {
                    networkError = result.message
                    onMessage(result.message)
                }
                is BridgeResult.Unavailable -> {
                    networkError = result.message
                    onMessage(result.message)
                }
            }
            networkLoading = false
        }
    }

    LaunchedEffect(bridge) {
        networkLoading = true
        when (val result = bridge.detectNetwork(force = false)) {
            is BridgeResult.Success -> {
                networkInfo = result.value
                networkError = null
            }
            is BridgeResult.Failure -> networkError = result.message
            is BridgeResult.Unavailable -> networkError = result.message
        }
        networkLoading = false
    }

    LaunchedEffect(bridge) {
        val saved = (bridge.loadSettings() as? BridgeResult.Success)?.value ?: return@LaunchedEffect
        port = saved.defaultPort.toString()
        concurrency = saved.concurrency.toString()
        perRegionTop = saved.perRegionTop.toString()
        latencyLimit = saved.latencyLimitMs.toString()
        downloadSeconds = saved.downloadSeconds.toString()
        downloadConcurrency = saved.downloadConcurrency.toString()
    }

    LaunchedEffect(bridge) {
        bridge.observeScanLogs().collect { entry ->
            logs = (logs + entry).takeLast(200)
        }
    }

    fun beginScan() {
        scope.launch {
            val request = ScanRequest(
                regions = selectedRegions.toList(),
                port = port.toIntOrNull() ?: 443,
                concurrency = concurrency.toIntOrNull() ?: 64,
                perRegionTop = perRegionTop.toIntOrNull() ?: 30,
                latencyLimitMs = latencyLimit.toIntOrNull() ?: 1500,
                downloadSeconds = downloadSeconds.toIntOrNull() ?: 10,
                downloadConcurrency = downloadConcurrency.toIntOrNull() ?: 4,
            )
            when (val result = bridge.startScan(request)) {
                is BridgeResult.Success -> {
                    ScanForegroundService.start(context)
                    onMessage("扫描任务已提交，可在扫描任务页查看实时进度")
                }
                else -> onMessage(result.displayMessage() ?: "无法启动扫描")
            }
        }
    }

    ScreenColumn {
        BrandBanner(
            statusText = if (bridge.nativeCoreLoaded) "ANDROID · NATIVE CORE" else "ANDROID · CORE PENDING",
            compact = true,
        ) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp)
                    .height(1.dp)
                    .background(
                        Brush.horizontalGradient(
                            listOf(
                                Color.Transparent,
                                palette.blue.copy(alpha = 0.38f),
                                palette.cyan.copy(alpha = 0.22f),
                                Color.Transparent,
                            ),
                        ),
                    ),
            )
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(9.dp),
            ) {
                Box(
                    modifier = Modifier
                        .size(30.dp)
                        .clip(RoundedCornerShape(9.dp))
                        .background(palette.cyan.copy(alpha = 0.1f))
                        .border(1.dp, palette.cyan.copy(alpha = 0.2f), RoundedCornerShape(9.dp)),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        imageVector = Icons.Outlined.Wifi,
                        contentDescription = null,
                        modifier = Modifier.size(16.dp),
                        tint = palette.cyan,
                    )
                }
                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(1.dp),
                ) {
                    Text(
                        text = when {
                            networkLoading && networkInfo == null -> "正在检测网络…"
                            networkInfo != null -> buildString {
                                append(networkInfo?.region ?: "网络环境未知")
                                append(" · ")
                                append(networkInfo?.provider ?: "运营商未知")
                            }
                            else -> "网络检测失败"
                        },
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.SemiBold,
                        color = palette.text0,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        text = when {
                            networkLoading -> "正在识别网络"
                            networkInfo?.proxyDetected == true -> "代理 / VPN 已开启"
                            networkInfo != null -> "直连网络"
                            networkError != null -> networkError.orEmpty()
                            else -> "点击重新检测"
                        },
                        style = MaterialTheme.typography.labelSmall,
                        color = if (!networkLoading && networkInfo == null && networkError != null) {
                            palette.red
                        } else {
                            palette.text2
                        },
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                Box(
                    modifier = Modifier
                        .size(32.dp)
                        .clip(RoundedCornerShape(9.dp))
                        .background(palette.panel2.copy(alpha = 0.52f))
                        .border(1.dp, palette.line, RoundedCornerShape(9.dp))
                        .clickable(enabled = !networkLoading) {
                            refreshNetwork(force = true)
                        },
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        imageVector = Icons.Outlined.Refresh,
                        contentDescription = "重新检测网络",
                        modifier = Modifier.size(16.dp),
                        tint = if (networkLoading) palette.text3 else palette.text1,
                    )
                }
            }
            WinPrimaryButton(
                text = if (progress.isRunning) {
                    val percent = if (progress.total > 0) {
                        (progress.completed * 100 / progress.total).coerceIn(0, 100)
                    } else {
                        0
                    }
                    "优选进行中 · $percent%"
                } else {
                    "开始优选"
                },
                icon = Icons.Outlined.Bolt,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp),
                enabled = !progress.isRunning,
                onClick = ::beginScan,
            )
            Text(
                text = "已选 ${selectedRegions.size} / 7 地区 · 端口 ${port.ifBlank { "443" }} · " +
                    "并发 ${concurrency.ifBlank { "64" }} · 每地区保留 ${perRegionTop.ifBlank { "20" }}",
                modifier = Modifier.padding(horizontal = 12.dp, vertical = 9.dp),
                style = MaterialTheme.typography.labelSmall,
                color = palette.text2,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }

        MikasaCard {
            SectionTitle("地区选择", "已选 ${selectedRegions.size} / 7")
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Regions.chunked(2).forEach { pair ->
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        pair.forEach { region ->
                            RegionTile(
                                region = region,
                                selected = selectedRegions.contains(region.code),
                                modifier = Modifier.weight(1f),
                                onClick = {
                                    if (selectedRegions.contains(region.code)) {
                                        selectedRegions.remove(region.code)
                                    } else {
                                        selectedRegions.add(region.code)
                                    }
                                },
                            )
                        }
                        if (pair.size == 1) {
                            Spacer(Modifier.weight(1f))
                        }
                    }
                }
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                TextAction("全部选择") {
                    selectedRegions.clear()
                    Regions.forEach { selectedRegions.add(it.code) }
                }
                TextAction("取消选择") {
                    selectedRegions.clear()
                }
                Spacer(Modifier.weight(1f))
                StatusPill("${selectedRegions.size} ACTIVE", palette.cyan)
            }
        }

        MikasaCard {
            SectionTitle("优选参数", "沿用共享核心默认语义")
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                NumberField(
                    label = "测试端口",
                    value = port,
                    onValueChange = { port = it },
                    modifier = Modifier.weight(1f),
                )
                NumberField(
                    label = "并发数量",
                    value = concurrency,
                    onValueChange = { concurrency = it },
                    modifier = Modifier.weight(1f),
                )
            }
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                NumberField(
                    label = "每地区保留",
                    value = perRegionTop,
                    onValueChange = { perRegionTop = it },
                    modifier = Modifier.weight(1f),
                )
                NumberField(
                    label = "延迟上限 ms",
                    value = latencyLimit,
                    onValueChange = { latencyLimit = it },
                    modifier = Modifier.weight(1f),
                )
            }
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                NumberField(
                    label = "下载测速秒数",
                    value = downloadSeconds,
                    onValueChange = { downloadSeconds = it },
                    modifier = Modifier.weight(1f),
                )
                Row(
                    modifier = Modifier
                        .weight(1f)
                        .height(57.dp)
                        .clip(RoundedCornerShape(10.dp))
                        .background(palette.bg1.copy(alpha = 0.62f))
                        .border(1.dp, palette.line, RoundedCornerShape(10.dp))
                        .padding(horizontal = 11.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "智能补充",
                            style = MaterialTheme.typography.labelMedium,
                            color = palette.text1,
                        )
                        Text(
                            text = if (smartSupplement) "已开启" else "已关闭",
                            style = MaterialTheme.typography.labelSmall,
                            color = palette.text2,
                        )
                    }
                    WinSwitch(
                        checked = smartSupplement,
                        onCheckedChange = { smartSupplement = it },
                    )
                }
            }
            NumberField(
                label = "下载并发（1 = 单连接精准）",
                value = downloadConcurrency,
                onValueChange = { downloadConcurrency = it },
                modifier = Modifier.fillMaxWidth(),
            )
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(7.dp),
            ) {
                Icon(
                    imageVector = Icons.Outlined.Tune,
                    contentDescription = null,
                    modifier = Modifier.size(14.dp),
                    tint = palette.text3,
                )
                InlineInfo("TCP/HTTPS 超时、稳定性轮次与最低下载量沿用核心默认值；下载并发 1 最接近客户端单连接速度。")
            }
        }

        MikasaCard {
            SectionTitle("本轮统计", "没有数据时保持空值")
            MetricGrid(
                first = {
                    MetricCard(
                        label = "测试 IP 数量",
                        value = progress.completed.takeIf { progress.isRunning }?.toString() ?: "—",
                        accent = palette.cyan,
                    )
                },
                second = {
                    MetricCard(
                        label = "可用 IP 数量",
                        value = progress.passed.takeIf { progress.isRunning }?.toString() ?: "—",
                        accent = palette.green,
                    )
                },
                third = {
                    MetricCard(
                        label = "平均延迟",
                        value = "—",
                        unit = "ms",
                        accent = palette.pink,
                    )
                },
                fourth = {
                    MetricCard(
                        label = "平均下载",
                        value = "—",
                        unit = "MB/s",
                        accent = palette.violet,
                    )
                },
            )
            SectionTitle("地区数据图表", "完成优选后自动绘制")
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                ChartTile("地区平均延迟", Modifier.width(232.dp))
                ChartTile("地区平均下载", Modifier.width(232.dp))
                ChartTile("地区 IP 数量", Modifier.width(232.dp))
            }
        }

        MikasaCard {
            SectionTitle(
                "实时任务日志",
                if (progress.isRunning) progress.message else "等待任务",
            )
            WinProgress(
                fraction = if (progress.total > 0) {
                    progress.completed.toFloat() / progress.total
                } else {
                    0f
                },
            )
            ConsolePanel(
                lines = logs.map { entry ->
                    "${formatTime(entry.timestampEpochMs)}  ${entry.message}"
                },
                emptyTitle = "暂无任务日志",
                emptyDetail = "扫描执行器接入后，阶段输出会实时显示在这里",
                height = 164,
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                WinGhostButton(
                    text = "暂停",
                    icon = Icons.Outlined.Pause,
                    modifier = Modifier.weight(1f),
                    onClick = {
                        scope.launch {
                            onMessage(bridge.pauseScan().displayMessage() ?: "已请求暂停")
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
                        }
                    },
                )
            }
        }

        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            WinGhostButton(
                text = "结果导出",
                icon = Icons.Outlined.Download,
                modifier = Modifier.weight(1f),
                onClick = { onNavigate(AppDestination.Export) },
            )
            WinGhostButton(
                text = "GitHub 上传",
                icon = Icons.Outlined.CloudUpload,
                modifier = Modifier.weight(1f),
                onClick = { onNavigate(AppDestination.Github) },
            )
        }
        Spacer(Modifier.height(6.dp))
    }
}

@Composable
private fun RegionTile(
    region: RegionOption,
    selected: Boolean,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
) {
    val palette = Mikasa.palette
    val shape = RoundedCornerShape(11.dp)
    Row(
        modifier = modifier
            .height(48.dp)
            .clip(shape)
            .background(
                if (selected) {
                    Brush.horizontalGradient(
                        listOf(
                            palette.blue.copy(alpha = 0.2f),
                            palette.violet.copy(alpha = 0.12f),
                        ),
                    )
                } else {
                    Brush.horizontalGradient(
                        listOf(
                            palette.panel2.copy(alpha = 0.58f),
                            palette.panel.copy(alpha = 0.5f),
                        ),
                    )
                },
            )
            .border(
                1.dp,
                if (selected) palette.blue.copy(alpha = 0.58f) else palette.line,
                shape,
            )
            .clickable(onClick = onClick)
            .padding(horizontal = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(9.dp),
    ) {
        Text(
            text = region.flag,
            style = MaterialTheme.typography.titleLarge,
        )
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = region.name,
                style = MaterialTheme.typography.labelLarge,
                color = if (selected) palette.text0 else palette.text1,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = region.short,
                style = MaterialTheme.typography.labelSmall,
                color = palette.text3,
            )
        }
        Box(
            modifier = Modifier
                .size(15.dp)
                .clip(RoundedCornerShape(50))
                .background(
                    if (selected) palette.blue.copy(alpha = 0.9f)
                    else Color.Transparent,
                )
                .border(
                    1.dp,
                    if (selected) palette.blueBright else palette.lineStrong,
                    RoundedCornerShape(50),
                ),
            contentAlignment = Alignment.Center,
        ) {
            if (selected) {
                Box(
                    modifier = Modifier
                        .size(5.dp)
                        .clip(RoundedCornerShape(50))
                        .background(Color.White),
                )
            }
        }
    }
}

@Composable
private fun ChartTile(title: String, modifier: Modifier = Modifier) {
    Column(
        modifier = modifier,
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Text(
            text = title,
            style = MaterialTheme.typography.labelMedium,
            color = Mikasa.palette.text1,
        )
        EmptyChart()
    }
}

@Composable
private fun NumberField(
    label: String,
    value: String,
    onValueChange: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    WinTextField(
        modifier = modifier,
        value = value,
        onValueChange = { next -> onValueChange(next.filter(Char::isDigit).take(6)) },
        label = label,
        singleLine = true,
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
    )
}

private fun formatTime(epochMs: Long): String =
    SimpleDateFormat("HH:mm:ss", Locale.getDefault()).format(Date(epochMs))
