package com.mikasa.optimizer.ui.screens

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Download
import androidx.compose.material.icons.outlined.Save
import androidx.compose.material.icons.outlined.Visibility
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.mikasa.optimizer.core.BridgeResult
import com.mikasa.optimizer.core.ExportFormat
import com.mikasa.optimizer.core.ExportOptions
import com.mikasa.optimizer.core.ExportScope
import com.mikasa.optimizer.core.MikasaEngineBridge
import com.mikasa.optimizer.core.RegionCatalogSupport
import com.mikasa.optimizer.core.RegionOptionItem
import com.mikasa.optimizer.core.ResultFilter
import com.mikasa.optimizer.core.ScanPhase
import com.mikasa.optimizer.core.ScanProgress
import com.mikasa.optimizer.core.ScanResultItem
import com.mikasa.optimizer.core.displayMessage
import com.mikasa.optimizer.ui.components.EmptyState
import com.mikasa.optimizer.ui.components.FieldLabel
import com.mikasa.optimizer.ui.components.InlineInfo
import com.mikasa.optimizer.ui.components.MikasaCard
import com.mikasa.optimizer.ui.components.ScreenColumn
import com.mikasa.optimizer.ui.components.ScreenHeader
import com.mikasa.optimizer.ui.components.SectionTitle
import com.mikasa.optimizer.ui.components.StatusPill
import com.mikasa.optimizer.ui.components.WinChip
import com.mikasa.optimizer.ui.components.WinGhostButton
import com.mikasa.optimizer.ui.components.WinPrimaryButton
import com.mikasa.optimizer.ui.components.WinSwitch
import com.mikasa.optimizer.ui.components.WinTextField
import com.mikasa.optimizer.ui.theme.Mikasa
import kotlinx.coroutines.launch
import java.util.Locale

private fun ExportScope.label(): String = when (this) {
    ExportScope.SELECTED_REGIONS -> "指定地区"
    ExportScope.ALL_REGIONS -> "全部地区"
    ExportScope.GLOBAL_REGIONS -> "全球其他"
    ExportScope.UNKNOWN_REGIONS -> "未知地区"
}

@Composable
fun ExportScreen(
    bridge: MikasaEngineBridge,
    onMessage: (String) -> Unit,
) {
    val palette = Mikasa.palette
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val progress: ScanProgress by bridge.observeScanProgress()
        .collectAsState(initial = ScanProgress())
    val settledPhase = if (progress.isRunning) ScanPhase.IDLE else progress.phase
    var format by rememberSaveable { mutableStateOf(ExportFormat.TXT) }
    var exportScope by rememberSaveable { mutableStateOf(ExportScope.SELECTED_REGIONS) }
    var selectedRegion by rememberSaveable { mutableStateOf("all") }
    var storedResults by remember { mutableStateOf<List<ScanResultItem>>(emptyList()) }
    var minDownload by rememberSaveable { mutableStateOf("") }
    var maxLatency by rememberSaveable { mutableStateOf("") }
    var topPerRegion by rememberSaveable { mutableIntStateOf(0) }
    var includeRegion by rememberSaveable { mutableStateOf(true) }
    var includeCity by rememberSaveable { mutableStateOf(true) }
    var includeLatency by rememberSaveable { mutableStateOf(true) }
    var includeDownload by rememberSaveable { mutableStateOf(true) }
    var previewText by remember { mutableStateOf("") }
    var pendingText by remember { mutableStateOf("") }
    var pendingName by remember { mutableStateOf("mikasa-results.txt") }

    val preferredKeys = remember(bridge.preferredRegions, bridge.regionCatalog) {
        bridge.preferredRegions
            .ifEmpty { bridge.regionCatalog.take(RegionCatalogSupport.defaultPreferredKeys.size).map { it.key } }
            .ifEmpty { RegionCatalogSupport.defaultPreferredKeys }
    }
    val preferredRegionItems = remember(preferredKeys, bridge.regionCatalog) {
        preferredKeys.map { key ->
            bridge.regionCatalog.firstOrNull { it.key == key }
                ?: RegionOptionItem(
                    key = key,
                    name = bridge.regionLabel(key),
                    flag = "🌐",
                )
        }
    }
    val extraRegions = remember(storedResults, preferredKeys, bridge.regionCatalog) {
        val preferred = preferredKeys.toSet()
        storedResults
            .asSequence()
            .filter { it.status.equals("passed", ignoreCase = true) }
            .map { row -> row.region.trim().lowercase(Locale.US).ifBlank { "unknown" } }
            .filter { key -> key.isNotBlank() && key != "global" && key != "unknown" && key !in preferred }
            .distinct()
            .map { key ->
                key to (
                    bridge.regionCatalog.firstOrNull { it.key == key }?.name
                        ?: storedResults.firstOrNull {
                            it.region.trim().equals(key, ignoreCase = true) &&
                                it.regionName.isNotBlank() &&
                                it.regionName != "未知地区"
                        }?.regionName
                        ?: bridge.regionLabel(key)
                    )
            }
            .sortedWith(
                compareBy<Pair<String, String>> { bridge.regionSortPosition(it.first) }
                    .thenBy { it.first },
            )
            .toList()
    }

    LaunchedEffect(bridge, settledPhase) {
        when (val result = bridge.getResults(ResultFilter())) {
            is BridgeResult.Success -> storedResults = result.value
            else -> storedResults = emptyList()
        }
    }

    val saver = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("text/plain"),
    ) { uri: Uri? ->
        if (uri == null) return@rememberLauncherForActivityResult
        runCatching {
            context.contentResolver.openOutputStream(uri)?.use { stream ->
                stream.write(pendingText.toByteArray(Charsets.UTF_8))
            } ?: error("无法打开输出流")
        }.onSuccess {
            onMessage("已保存 $pendingName")
        }.onFailure {
            onMessage("保存失败：${it.message ?: "未知错误"}")
        }
    }

    fun options(): ExportOptions = ExportOptions(
        format = format,
        scope = exportScope,
        regions = if (selectedRegion == "all") emptyList() else listOf(selectedRegion),
        minDownloadMbps = minDownload.toDoubleOrNull() ?: 0.0,
        maxLatencyMs = maxLatency.toIntOrNull() ?: 0,
        topPerRegion = topPerRegion,
        includeRegion = includeRegion,
        includeCity = includeCity,
        includeLatency = includeLatency,
        includeDownload = includeDownload,
    )

    ScreenColumn {
        ScreenHeader(
            title = "结果导出",
            subtitle = "TXT、CSV、地区筛选与字段后缀统一由共享核心生成",
            trailing = {
                StatusPill(
                    text = if (previewText.isBlank()) "暂无预览" else "预览就绪",
                    tone = if (previewText.isBlank()) palette.amber else palette.green,
                )
            },
        )

        MikasaCard {
            SectionTitle("输出格式", "客户端后缀尽量短")
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                WinChip(
                    text = "TXT",
                    selected = format == ExportFormat.TXT,
                    onClick = { format = ExportFormat.TXT },
                )
                WinChip(
                    text = "CSV",
                    selected = format == ExportFormat.CSV,
                    onClick = { format = ExportFormat.CSV },
                )
            }
            SectionTitle("导出范围", "支持全部地区、全球其他国家与未知地区")
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                ExportScope.entries.forEach { option ->
                    WinChip(
                        text = option.label(),
                        selected = exportScope == option,
                        onClick = { exportScope = option },
                    )
                }
            }
            if (exportScope == ExportScope.SELECTED_REGIONS) {
                val selectableRegions = buildList {
                    add("all" to "全部地区")
                    preferredRegionItems.forEach { add(it.key to it.name) }
                }
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    selectableRegions.chunked(4).forEach { rowRegions ->
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            rowRegions.forEach { (code, label) ->
                                WinChip(
                                    text = label,
                                    selected = selectedRegion == code,
                                    modifier = Modifier.weight(1f),
                                    onClick = { selectedRegion = code },
                                )
                            }
                            repeat(4 - rowRegions.size) {
                                Spacer(Modifier.weight(1f))
                            }
                        }
                    }
                    if (extraRegions.isNotEmpty()) {
                        SectionTitle("全球已识别国家 / 地区", "${extraRegions.size} 个")
                    }
                    extraRegions.chunked(4).forEach { rowRegions ->
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            rowRegions.forEach { (code, label) ->
                                WinChip(
                                    text = label,
                                    selected = selectedRegion == code,
                                    modifier = Modifier.weight(1f),
                                    onClick = { selectedRegion = code },
                                )
                            }
                            repeat(4 - rowRegions.size) {
                                Spacer(Modifier.weight(1f))
                            }
                        }
                    }
                }
            }
        }

        MikasaCard {
            SectionTitle("结果筛选", "留空表示不限制")
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                WinTextField(
                    modifier = Modifier.weight(1f),
                    value = minDownload,
                    onValueChange = { text ->
                        minDownload = text.filter { char -> char.isDigit() || char == '.' }
                    },
                    label = "最低速度 MB/s",
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                )
                WinTextField(
                    modifier = Modifier.weight(1f),
                    value = maxLatency,
                    onValueChange = { maxLatency = it.filter(Char::isDigit).take(5) },
                    label = "最高延迟 ms",
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                )
            }
            FieldLabel("每地区导出条数")
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf(0 to "全部", 5 to "前 5", 10 to "前 10", 30 to "前 30").forEach { (value, label) ->
                    WinChip(
                        text = label,
                        selected = topPerRegion == value,
                        onClick = { topPerRegion = value },
                    )
                }
            }
            InlineInfo("筛选在共享核心内执行，Android 不自行复制评分或排序逻辑。")
        }

        MikasaCard {
            SectionTitle("后缀字段", "按需保留客户端可读信息")
            ToggleRow(
                label = "地区",
                detail = "例如 香港、日本",
                checked = includeRegion,
                onCheckedChange = { includeRegion = it },
            )
            ToggleRow(
                label = "城市",
                detail = "例如 东京、洛杉矶",
                checked = includeCity,
                onCheckedChange = { includeCity = it },
            )
            ToggleRow(
                label = "延迟",
                detail = "显示实测延迟，单位 ms",
                checked = includeLatency,
                onCheckedChange = { includeLatency = it },
            )
            ToggleRow(
                label = "下载速度",
                detail = "显示实测吞吐，单位 MB/s",
                checked = includeDownload,
                onCheckedChange = { includeDownload = it },
            )
        }

        WinGhostButton(
            text = "生成导出预览",
            icon = Icons.Outlined.Visibility,
            modifier = Modifier.fillMaxWidth(),
            onClick = {
                scope.launch {
                    when (val result = bridge.buildExport(options())) {
                        is BridgeResult.Success -> {
                            previewText = result.value.previewText.ifBlank {
                                result.value.files.firstOrNull()?.text.orEmpty()
                            }
                            onMessage("预览已生成")
                        }
                        else -> onMessage(result.displayMessage() ?: "无法生成预览")
                    }
                }
            },
        )
        WinPrimaryButton(
            text = "选择保存位置",
            icon = Icons.Outlined.Save,
            modifier = Modifier.fillMaxWidth(),
            onClick = {
                scope.launch {
                    when (val result = bridge.buildExport(options())) {
                        is BridgeResult.Success -> {
                            val file = result.value.files.firstOrNull()
                            if (file == null) {
                                onMessage("核心没有返回可保存文件")
                            } else {
                                previewText = result.value.previewText.ifBlank { file.text }
                                pendingText = file.text
                                pendingName = file.name
                                saver.launch(file.name)
                            }
                        }
                        else -> onMessage(result.displayMessage() ?: "无法导出")
                    }
                }
            },
        )

        MikasaCard {
            SectionTitle("导出预览", "实际内容来自共享核心")
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(208.dp)
                    .clip(RoundedCornerShape(11.dp))
                    .background(palette.bg0.copy(alpha = if (palette.isDark) 0.62f else 0.45f))
                    .border(1.dp, palette.line, RoundedCornerShape(11.dp)),
            ) {
                if (previewText.isBlank()) {
                    EmptyState(
                        title = "暂无导出内容",
                        detail = "选择筛选条件并生成预览，或完成一轮优选后直接导出",
                        modifier = Modifier.align(Alignment.Center),
                    )
                } else {
                    Column(
                        modifier = Modifier
                            .fillMaxSize()
                            .verticalScroll(rememberScrollState())
                            .padding(12.dp),
                    ) {
                        Text(
                            text = previewText,
                            style = MaterialTheme.typography.bodySmall.copy(
                                fontFamily = FontFamily.Monospace,
                            ),
                            color = palette.text1,
                        )
                    }
                }
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Box(
                    modifier = Modifier
                        .height(3.dp)
                        .weight(1f)
                        .clip(RoundedCornerShape(50))
                        .background(palette.blue.copy(alpha = 0.42f)),
                )
                StatusPill(
                    text = if (format == ExportFormat.TXT) "TXT · UTF-8" else "CSV · UTF-8",
                    tone = palette.cyan,
                )
            }
            InlineInfo("Android 使用系统文件选择器保存，不申请全盘存储权限。")
        }

        Spacer(Modifier.height(4.dp))
    }
}

@Composable
private fun ToggleRow(
    label: String,
    detail: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
) {
    val palette = Mikasa.palette
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(10.dp))
            .background(palette.bg1.copy(alpha = if (palette.isDark) 0.42f else 0.5f))
            .border(1.dp, palette.line.copy(alpha = 0.8f), RoundedCornerShape(10.dp))
            .padding(horizontal = 11.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = label,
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
