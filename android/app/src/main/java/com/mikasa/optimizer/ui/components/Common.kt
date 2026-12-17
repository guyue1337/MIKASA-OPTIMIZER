package com.mikasa.optimizer.ui.components

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.CloudOff
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.mikasa.optimizer.core.ScanLogEntry
import com.mikasa.optimizer.ui.theme.Mikasa
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

private val CardShape = RoundedCornerShape(14.dp)
private val ControlShape = RoundedCornerShape(10.dp)

@Composable
fun ScreenColumn(
    modifier: Modifier = Modifier,
    content: @Composable ColumnScope.() -> Unit,
) {
    Column(
        modifier = modifier
            .fillMaxSize()
            .statusBarsPadding()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp, vertical = 14.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
        content = content,
    )
}

@Composable
fun ScreenHeader(
    title: String,
    subtitle: String,
    trailing: (@Composable () -> Unit)? = null,
) {
    val palette = Mikasa.palette
    Column(verticalArrangement = Arrangement.spacedBy(9.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.Top,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Row(
                modifier = Modifier.weight(1f),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Box(
                    modifier = Modifier
                        .width(4.dp)
                        .height(26.dp)
                        .clip(RoundedCornerShape(4.dp))
                        .background(
                            Brush.verticalGradient(
                                listOf(
                                    palette.blueBright,
                                    palette.blue,
                                    palette.violet,
                                ),
                            ),
                        ),
                )
                Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                    Text(
                        text = title,
                        style = MaterialTheme.typography.headlineSmall,
                        color = palette.text0,
                        maxLines = 1,
                    )
                    Text(
                        text = subtitle,
                        style = MaterialTheme.typography.bodySmall,
                        color = palette.text2,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            trailing?.invoke()
        }
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(1.dp)
                .background(
                    Brush.horizontalGradient(
                        listOf(
                            palette.blue.copy(alpha = 0.36f),
                            palette.line.copy(alpha = 0.64f),
                            Color.Transparent,
                        ),
                    ),
                ),
        )
    }
}

@Composable
fun MikasaCard(
    modifier: Modifier = Modifier,
    content: @Composable ColumnScope.() -> Unit,
) {
    val palette = Mikasa.palette
    Box(
        modifier = modifier
            .fillMaxWidth()
            .clip(CardShape)
            .background(
                Brush.linearGradient(
                    listOf(
                        palette.panel2.copy(alpha = if (palette.isDark) 0.78f else 0.94f),
                        palette.panel.copy(alpha = if (palette.isDark) 0.82f else 0.9f),
                    ),
                ),
            )
            .border(1.dp, palette.line, CardShape),
    ) {
        Canvas(Modifier.matchParentSize()) {
            drawLine(
                brush = Brush.horizontalGradient(
                    listOf(
                        Color.Transparent,
                        palette.blue.copy(alpha = 0.28f),
                        palette.violet.copy(alpha = 0.16f),
                        Color.Transparent,
                    ),
                ),
                start = Offset(12.dp.toPx(), 0f),
                end = Offset(size.width - 12.dp.toPx(), 0f),
                strokeWidth = 1.dp.toPx(),
            )
        }
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
            content = content,
        )
    }
}

@Composable
fun SectionTitle(
    text: String,
    hint: String? = null,
) {
    val palette = Mikasa.palette
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Box(
            modifier = Modifier
                .size(5.dp)
                .clip(RoundedCornerShape(2.dp))
                .background(palette.blueBright),
        )
        Text(
            text = text,
            modifier = Modifier.weight(1f),
            style = MaterialTheme.typography.titleMedium,
            color = palette.text0,
        )
        if (hint != null) {
            Text(
                text = hint,
                style = MaterialTheme.typography.labelSmall,
                color = palette.text2,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
fun StatusPill(
    text: String,
    tone: Color = Mikasa.palette.blue,
) {
    val palette = Mikasa.palette
    val visibleTone = if (palette.isDark) tone else lerp(tone, Color.Black, 0.34f)
    Box(
        modifier = Modifier
            .clip(RoundedCornerShape(50))
            .background(visibleTone.copy(alpha = if (palette.isDark) 0.12f else 0.09f))
            .border(
                1.dp,
                visibleTone.copy(alpha = if (palette.isDark) 0.3f else 0.24f),
                RoundedCornerShape(50),
            )
            .padding(horizontal = 9.dp, vertical = 4.dp),
    ) {
        Text(
            text = text,
            style = MaterialTheme.typography.labelSmall,
            fontWeight = FontWeight.SemiBold,
            color = visibleTone,
            maxLines = 1,
        )
    }
}

@Composable
fun EmptyState(
    title: String,
    detail: String,
    modifier: Modifier = Modifier,
) {
    val palette = Mikasa.palette
    Column(
        modifier = modifier
            .fillMaxWidth()
            .padding(vertical = 18.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Box(
            modifier = Modifier
                .size(42.dp)
                .clip(RoundedCornerShape(12.dp))
                .background(palette.blue.copy(alpha = 0.1f))
                .border(1.dp, palette.line, RoundedCornerShape(12.dp)),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                imageVector = Icons.Outlined.CloudOff,
                contentDescription = null,
                modifier = Modifier.size(23.dp),
                tint = palette.blueBright.copy(alpha = 0.72f),
            )
        }
        Text(
            text = title,
            style = MaterialTheme.typography.titleMedium,
            color = palette.text1,
        )
        Text(
            text = detail,
            style = MaterialTheme.typography.bodySmall,
            color = palette.text2,
        )
    }
}

@Composable
fun MetricCard(
    label: String,
    value: String,
    unit: String = "",
    accent: Color = Mikasa.palette.blue,
    modifier: Modifier = Modifier,
) {
    val palette = Mikasa.palette
    val visibleAccent = if (palette.isDark) accent else lerp(accent, Color.Black, 0.28f)
    Box(
        modifier = modifier
            .clip(RoundedCornerShape(12.dp))
            .background(
                Brush.linearGradient(
                    listOf(
                        palette.panel2.copy(alpha = if (palette.isDark) 0.82f else 0.96f),
                        palette.bg1.copy(alpha = if (palette.isDark) 0.62f else 0.8f),
                    ),
                ),
            )
            .border(1.dp, palette.line, RoundedCornerShape(12.dp)),
    ) {
        Canvas(Modifier.matchParentSize()) {
            drawCircle(
                brush = Brush.radialGradient(
                    listOf(visibleAccent.copy(alpha = 0.14f), Color.Transparent),
                    center = Offset(size.width * 0.88f, size.height * 0.16f),
                    radius = size.width * 0.7f,
                ),
                radius = size.width * 0.7f,
                center = Offset(size.width * 0.88f, size.height * 0.16f),
            )
        }
        Column(
            modifier = Modifier.padding(horizontal = 13.dp, vertical = 11.dp),
            verticalArrangement = Arrangement.spacedBy(5.dp),
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(7.dp),
            ) {
                Box(
                    modifier = Modifier
                        .size(15.dp)
                        .clip(RoundedCornerShape(5.dp))
                        .background(visibleAccent.copy(alpha = 0.13f)),
                    contentAlignment = Alignment.Center,
                ) {
                    Box(
                        modifier = Modifier
                            .size(5.dp)
                            .clip(RoundedCornerShape(2.dp))
                            .background(visibleAccent),
                    )
                }
                Text(
                    text = label,
                    style = MaterialTheme.typography.labelSmall,
                    color = palette.text2,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Row(verticalAlignment = Alignment.Bottom) {
                Text(
                    text = value,
                    style = MaterialTheme.typography.headlineSmall,
                    fontWeight = FontWeight.ExtraBold,
                    color = palette.text0,
                )
                if (unit.isNotBlank()) {
                    Spacer(Modifier.width(4.dp))
                    Text(
                        text = unit,
                        modifier = Modifier.padding(bottom = 2.dp),
                        style = MaterialTheme.typography.labelSmall,
                        color = visibleAccent,
                    )
                }
            }
            Box(
                modifier = Modifier
                    .fillMaxWidth(0.42f)
                    .height(1.dp)
                    .background(
                        Brush.horizontalGradient(
                            listOf(visibleAccent.copy(alpha = 0.55f), Color.Transparent),
                        ),
                    ),
            )
        }
    }
}

@Composable
fun MetricGrid(
    first: @Composable () -> Unit,
    second: @Composable () -> Unit,
    third: @Composable () -> Unit,
    fourth: @Composable () -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Box(Modifier.weight(1f)) { first() }
            Box(Modifier.weight(1f)) { second() }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Box(Modifier.weight(1f)) { third() }
            Box(Modifier.weight(1f)) { fourth() }
        }
    }
}

@Composable
fun BrandBanner(
    statusText: String = "ANDROID · CORE PENDING",
    compact: Boolean = false,
    content: @Composable ColumnScope.() -> Unit = {},
) {
    val palette = Mikasa.palette
    val shape = RoundedCornerShape(16.dp)
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .clip(shape)
            .background(
                Brush.linearGradient(
                    if (palette.isDark) {
                        listOf(
                            palette.bg1,
                            palette.blue.copy(alpha = 0.38f),
                            palette.violet.copy(alpha = 0.24f),
                            palette.bg1,
                        )
                    } else {
                        listOf(
                            palette.bg2,
                            palette.blue.copy(alpha = 0.16f),
                            palette.violet.copy(alpha = 0.12f),
                            palette.bg2,
                        )
                    },
                ),
            )
            .border(1.dp, palette.blue.copy(alpha = 0.34f), shape),
    ) {
        Canvas(Modifier.matchParentSize()) {
            drawCircle(
                brush = Brush.radialGradient(
                    listOf(palette.blue.copy(alpha = 0.36f), Color.Transparent),
                    center = Offset(size.width * 0.82f, size.height * 0.24f),
                    radius = size.width * 0.62f,
                ),
                radius = size.width * 0.62f,
                center = Offset(size.width * 0.82f, size.height * 0.24f),
            )
            drawCircle(
                brush = Brush.radialGradient(
                    listOf(palette.pink.copy(alpha = 0.15f), Color.Transparent),
                    center = Offset(size.width * 0.97f, size.height * 0.03f),
                    radius = size.width * 0.36f,
                ),
                radius = size.width * 0.36f,
                center = Offset(size.width * 0.97f, size.height * 0.03f),
            )
            val stars = listOf(
                0.47f to 0.18f,
                0.58f to 0.64f,
                0.71f to 0.30f,
                0.86f to 0.72f,
                0.93f to 0.20f,
                0.79f to 0.86f,
            )
            stars.forEachIndexed { index, (x, y) ->
                drawCircle(
                    color = Color.White.copy(alpha = if (index % 2 == 0) 0.58f else 0.32f),
                    radius = if (index % 2 == 0) 1.3.dp.toPx() else 0.9.dp.toPx(),
                    center = Offset(size.width * x, size.height * y),
                )
            }
            drawCircle(
                color = palette.blue.copy(alpha = 0.23f),
                radius = size.width * 0.34f,
                center = Offset(size.width * 0.92f, -size.height * 0.08f),
                style = Stroke(width = 1.dp.toPx()),
            )
            drawCircle(
                color = palette.violet.copy(alpha = 0.16f),
                radius = size.width * 0.46f,
                center = Offset(size.width * 0.98f, -size.height * 0.18f),
                style = Stroke(width = 1.dp.toPx()),
            )
        }
        Column {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(
                        horizontal = if (compact) 12.dp else 16.dp,
                        vertical = if (compact) 10.dp else 15.dp,
                    ),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(if (compact) 10.dp else 14.dp),
            ) {
                Box(
                    modifier = Modifier
                        .size(if (compact) 42.dp else 58.dp)
                        .clip(RoundedCornerShape(50))
                        .background(palette.blue.copy(alpha = 0.13f))
                        .border(1.dp, palette.blue.copy(alpha = 0.46f), RoundedCornerShape(50)),
                    contentAlignment = Alignment.Center,
                ) {
                    WingEmblem(Modifier.size(if (compact) 31.dp else 43.dp))
                }
                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(3.dp),
                ) {
                    Text(
                        text = "三笠优选",
                        style = if (compact) {
                            MaterialTheme.typography.titleMedium
                        } else {
                            MaterialTheme.typography.headlineSmall
                        },
                        fontWeight = FontWeight.ExtraBold,
                    color = if (palette.isDark) Color(0xFFF2F6FF) else palette.text0,
                        letterSpacing = 0.8.sp,
                    )
                    Text(
                        text = "MIKASA OPTIMIZER",
                        style = MaterialTheme.typography.labelSmall,
                    color = if (palette.isDark) Color(0xFF8EA4D8) else palette.text2,
                        letterSpacing = 2.2.sp,
                    )
                    if (!compact) {
                        Text(
                            text = "为每一次连接，选择更好的路径",
                            style = MaterialTheme.typography.bodySmall,
                        color = if (palette.isDark) Color(0xFFB1C1E6) else palette.text1,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    Spacer(Modifier.height(if (compact) 1.dp else 2.dp))
                    StatusPill(
                        text = statusText,
                        tone = palette.cyan,
                    )
                }
            }
            content()
        }
    }
}

@Composable
fun EmptyChart(
    modifier: Modifier = Modifier,
    title: String = "等待本轮数据",
    detail: String = "完成优选后由真实数据绘制",
    height: Int = 118,
) {
    val palette = Mikasa.palette
    Box(
        modifier = modifier
            .fillMaxWidth()
            .height(height.dp)
            .clip(RoundedCornerShape(11.dp))
            .background(palette.bg1.copy(alpha = if (palette.isDark) 0.5f else 0.55f))
            .border(1.dp, palette.line.copy(alpha = 0.7f), RoundedCornerShape(11.dp)),
        contentAlignment = Alignment.Center,
    ) {
        Canvas(Modifier.fillMaxSize().padding(12.dp)) {
            val dash = PathEffect.dashPathEffect(floatArrayOf(6f, 9f), 0f)
            val lineColor = palette.line.copy(alpha = 0.72f)
            repeat(4) { index ->
                val y = size.height * (index + 1) / 5f
                drawLine(
                    color = lineColor,
                    start = Offset(0f, y),
                    end = Offset(size.width, y),
                    strokeWidth = 1f,
                    pathEffect = dash,
                )
            }
            repeat(5) { index ->
                val x = size.width * index / 4f
                drawLine(
                    color = lineColor.copy(alpha = 0.55f),
                    start = Offset(x, 0f),
                    end = Offset(x, size.height),
                    strokeWidth = 1f,
                    pathEffect = dash,
                )
            }
            val glowCenter = Offset(size.width * 0.73f, size.height * 0.32f)
            drawCircle(
                color = palette.blue.copy(alpha = 0.18f),
                radius = size.minDimension * 0.16f,
                center = glowCenter,
                style = Stroke(width = 1.5f),
            )
            drawCircle(
                color = palette.violet.copy(alpha = 0.13f),
                radius = size.minDimension * 0.25f,
                center = glowCenter,
                style = Stroke(width = 1f),
            )
        }
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Text(
                text = title,
                style = MaterialTheme.typography.titleMedium,
                color = palette.text1,
            )
            Text(
                text = detail,
                style = MaterialTheme.typography.labelSmall,
                color = palette.text3,
            )
        }
    }
}

@Composable
fun ConsolePanel(
    lines: List<String>,
    modifier: Modifier = Modifier,
    emptyTitle: String = "暂无日志",
    emptyDetail: String = "任务输出会显示在这里",
    height: Int = 154,
) {
    val palette = Mikasa.palette
    Column(
        modifier = modifier
            .fillMaxWidth()
            .height(height.dp)
            .clip(RoundedCornerShape(11.dp))
            .background(palette.bg0.copy(alpha = if (palette.isDark) 0.62f else 0.5f))
            .border(1.dp, palette.line, RoundedCornerShape(11.dp)),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .background(palette.panel2.copy(alpha = 0.68f))
                .padding(horizontal = 11.dp, vertical = 7.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            listOf(palette.red, palette.amber, palette.green).forEach { color ->
                Box(
                    modifier = Modifier
                        .size(6.dp)
                        .clip(RoundedCornerShape(50))
                        .background(color.copy(alpha = 0.82f)),
                )
            }
            Spacer(Modifier.weight(1f))
            Text(
                text = "RUNTIME CONSOLE",
                style = MaterialTheme.typography.labelSmall,
                color = palette.text3,
                letterSpacing = 1.sp,
            )
        }
        if (lines.isEmpty()) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(18.dp),
                verticalArrangement = Arrangement.Center,
            ) {
                Text(
                    text = emptyTitle,
                    style = MaterialTheme.typography.titleMedium,
                    color = palette.text1,
                )
                Text(
                    text = emptyDetail,
                    style = MaterialTheme.typography.bodySmall,
                    color = palette.text2,
                )
            }
        } else {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 11.dp, vertical = 5.dp),
            ) {
                lines.forEachIndexed { index, line ->
                    Row(
                        modifier = Modifier.padding(vertical = 3.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Text(
                            text = (index + 1).toString().padStart(2, '0'),
                            style = MaterialTheme.typography.labelSmall.copy(
                                fontFamily = FontFamily.Monospace,
                            ),
                            color = palette.blue.copy(alpha = 0.65f),
                        )
                        Text(
                            text = line,
                            style = MaterialTheme.typography.labelSmall.copy(
                                fontFamily = FontFamily.Monospace,
                            ),
                            color = palette.text1,
                        )
                    }
                }
            }
        }
    }
}

@Composable
fun ScanLogPanel(
    entries: List<ScanLogEntry>,
    modifier: Modifier = Modifier,
    emptyTitle: String = "暂无日志",
    emptyDetail: String = "任务输出会显示在这里",
    height: Int = 300,
) {
    val palette = Mikasa.palette
    val scrollState = rememberScrollState()
    val timeFormat = remember { SimpleDateFormat("HH:mm:ss", Locale.getDefault()) }
    val lastEntry = entries.lastOrNull()
    val lastEntryKey = lastEntry?.let { "${it.timestampEpochMs}:${it.level}:${it.message}" }
    LaunchedEffect(lastEntryKey, scrollState.maxValue) {
        if (entries.isNotEmpty()) {
            scrollState.animateScrollTo(scrollState.maxValue)
        }
    }
    Column(
        modifier = modifier
            .fillMaxWidth()
            .height(height.dp)
            .clip(RoundedCornerShape(11.dp))
            .background(palette.bg0.copy(alpha = if (palette.isDark) 0.62f else 0.5f))
            .border(1.dp, palette.line, RoundedCornerShape(11.dp)),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .background(palette.panel2.copy(alpha = 0.68f))
                .padding(horizontal = 11.dp, vertical = 7.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            listOf(palette.red, palette.amber, palette.green).forEach { color ->
                Box(
                    modifier = Modifier
                        .size(6.dp)
                        .clip(RoundedCornerShape(50))
                        .background(color.copy(alpha = 0.82f)),
                )
            }
            Spacer(Modifier.weight(1f))
            Text(
                text = "RUNTIME CONSOLE",
                style = MaterialTheme.typography.labelSmall,
                color = palette.text3,
                letterSpacing = 1.sp,
            )
        }
        if (entries.isEmpty()) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(18.dp),
                verticalArrangement = Arrangement.Center,
            ) {
                Text(
                    text = emptyTitle,
                    style = MaterialTheme.typography.titleMedium,
                    color = palette.text1,
                )
                Text(
                    text = emptyDetail,
                    style = MaterialTheme.typography.bodySmall,
                    color = palette.text2,
                )
            }
        } else {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .verticalScroll(scrollState)
                    .padding(horizontal = 11.dp, vertical = 6.dp),
                verticalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                entries.forEach { entry ->
                    val normalized = entry.level.lowercase(Locale.US)
                    val levelLabel: String
                    val levelColor: Color
                    when (normalized) {
                        "success", "ok" -> {
                            levelLabel = "OK"
                            levelColor = palette.green
                        }
                        "warn", "warning" -> {
                            levelLabel = "WARN"
                            levelColor = palette.amber
                        }
                        "error" -> {
                            levelLabel = "ERR"
                            levelColor = palette.red
                        }
                        else -> {
                            levelLabel = "INFO"
                            levelColor = palette.blueBright
                        }
                    }
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 2.dp),
                        verticalAlignment = Alignment.Top,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Text(
                            text = runCatching {
                                timeFormat.format(Date(entry.timestampEpochMs))
                            }.getOrDefault("--:--:--"),
                            modifier = Modifier.width(54.dp),
                            style = MaterialTheme.typography.labelSmall.copy(
                                fontFamily = FontFamily.Monospace,
                            ),
                            color = palette.text3,
                            maxLines = 1,
                        )
                        Text(
                            text = levelLabel,
                            modifier = Modifier.width(36.dp),
                            style = MaterialTheme.typography.labelSmall.copy(
                                fontFamily = FontFamily.Monospace,
                                fontWeight = FontWeight.Bold,
                            ),
                            color = levelColor,
                            maxLines = 1,
                        )
                        Text(
                            text = entry.message,
                            modifier = Modifier.weight(1f),
                            style = MaterialTheme.typography.bodySmall.copy(
                                fontFamily = FontFamily.Monospace,
                                lineHeight = 18.sp,
                            ),
                            color = palette.text1,
                            softWrap = true,
                        )
                    }
                }
            }
        }
    }
}

@Composable
fun FieldLabel(text: String) {
    Text(
        text = text,
        style = MaterialTheme.typography.labelMedium,
        color = Mikasa.palette.text1,
    )
}

@Composable
fun InlineInfo(
    text: String,
    modifier: Modifier = Modifier,
) {
    Text(
        text = text,
        modifier = modifier,
        style = MaterialTheme.typography.bodySmall,
        color = Mikasa.palette.text2,
    )
}

@Composable
fun TextAction(
    text: String,
    onClick: () -> Unit,
) {
    TextButton(
        onClick = onClick,
        contentPadding = PaddingValues(horizontal = 4.dp, vertical = 0.dp),
    ) {
        Text(
            text = text,
            style = MaterialTheme.typography.labelLarge,
            color = Mikasa.palette.blueBright,
        )
    }
}

@Composable
fun WinPrimaryButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    icon: ImageVector? = null,
) {
    val palette = Mikasa.palette
    val shape = ControlShape
    Row(
        modifier = modifier
            .height(44.dp)
            .clip(shape)
            .background(
                if (enabled) {
                    Brush.horizontalGradient(
                        listOf(
                            Color(0xFF4E6CE4),
                            Color(0xFF7556E8),
                            Color(0xFF9B55FF),
                        ),
                    )
                } else {
                    Brush.horizontalGradient(
                        listOf(
                            palette.panel2.copy(alpha = 0.8f),
                            palette.panel2.copy(alpha = 0.8f),
                        ),
                    )
                },
            )
            .border(
                1.dp,
                if (enabled) {
                    palette.blueBright.copy(alpha = 0.48f)
                } else {
                    palette.line
                },
                shape,
            )
            .clickable(enabled = enabled, onClick = onClick)
            .padding(horizontal = 16.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.Center,
    ) {
        if (icon != null) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                modifier = Modifier.size(17.dp),
                tint = Color.White.copy(alpha = if (enabled) 0.94f else 0.45f),
            )
            Spacer(Modifier.width(7.dp))
        }
        Text(
            text = text,
            style = MaterialTheme.typography.labelLarge,
            fontWeight = FontWeight.Bold,
            color = Color.White.copy(alpha = if (enabled) 1f else 0.5f),
            maxLines = 1,
        )
    }
}

@Composable
fun WinGhostButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    icon: ImageVector? = null,
    danger: Boolean = false,
) {
    val palette = Mikasa.palette
    val shape = RoundedCornerShape(9.dp)
    val tone = if (danger) palette.red else palette.text1
    Row(
        modifier = modifier
            .height(36.dp)
            .clip(shape)
            .background(palette.blue.copy(alpha = if (palette.isDark) 0.07f else 0.05f))
            .border(1.dp, if (danger) palette.red.copy(alpha = 0.24f) else palette.line, shape)
            .clickable(enabled = enabled, onClick = onClick)
            .padding(horizontal = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.Center,
    ) {
        if (icon != null) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                modifier = Modifier.size(15.dp),
                tint = tone.copy(alpha = if (enabled) 0.92f else 0.42f),
            )
            Spacer(Modifier.width(6.dp))
        }
        Text(
            text = text,
            style = MaterialTheme.typography.labelLarge,
            color = tone.copy(alpha = if (enabled) 1f else 0.42f),
            maxLines = 1,
        )
    }
}

@Composable
fun WinChip(
    text: String,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
) {
    val palette = Mikasa.palette
    val shape = RoundedCornerShape(9.dp)
    Row(
        modifier = modifier
            .height(34.dp)
            .clip(shape)
            .background(
                if (selected) {
                    Brush.horizontalGradient(
                        listOf(
                            palette.blue.copy(alpha = 0.92f),
                            palette.violet.copy(alpha = 0.84f),
                        ),
                    )
                } else {
                    Brush.horizontalGradient(
                        listOf(
                            palette.panel2.copy(alpha = 0.8f),
                            palette.panel.copy(alpha = 0.82f),
                        ),
                    )
                },
            )
            .border(
                1.dp,
                if (selected) palette.blueBright.copy(alpha = 0.64f) else palette.line,
                shape,
            )
            .clickable(enabled = enabled, onClick = onClick)
            .padding(horizontal = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.Center,
    ) {
        Text(
            text = text,
            style = MaterialTheme.typography.labelMedium,
            fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
            color = if (selected) Color.White else palette.text1,
            maxLines = 1,
        )
    }
}

@Composable
fun WinTextField(
    value: String,
    onValueChange: (String) -> Unit,
    label: String,
    modifier: Modifier = Modifier,
    singleLine: Boolean = true,
    minLines: Int = 1,
    maxLines: Int = if (singleLine) 1 else 5,
    enabled: Boolean = true,
    keyboardOptions: KeyboardOptions = KeyboardOptions.Default,
    visualTransformation: VisualTransformation = VisualTransformation.None,
) {
    val palette = Mikasa.palette
    OutlinedTextField(
        modifier = modifier.fillMaxWidth(),
        value = value,
        onValueChange = onValueChange,
        label = {
            Text(
                text = label,
                style = MaterialTheme.typography.labelSmall,
            )
        },
        singleLine = singleLine,
        minLines = minLines,
        maxLines = maxLines,
        enabled = enabled,
        shape = ControlShape,
        textStyle = MaterialTheme.typography.bodyMedium.copy(color = palette.text0),
        keyboardOptions = keyboardOptions,
        visualTransformation = visualTransformation,
        colors = OutlinedTextFieldDefaults.colors(
            focusedTextColor = palette.text0,
            unfocusedTextColor = palette.text0,
            disabledTextColor = palette.text2,
            focusedContainerColor = palette.bg1.copy(alpha = if (palette.isDark) 0.66f else 0.7f),
            unfocusedContainerColor = palette.bg1.copy(alpha = if (palette.isDark) 0.52f else 0.62f),
            disabledContainerColor = palette.bg1.copy(alpha = 0.4f),
            cursorColor = palette.blueBright,
            focusedBorderColor = palette.blue.copy(alpha = 0.7f),
            unfocusedBorderColor = palette.line,
            disabledBorderColor = palette.line.copy(alpha = 0.5f),
            focusedLabelColor = palette.blueBright,
            unfocusedLabelColor = palette.text2,
            disabledLabelColor = palette.text3,
        ),
    )
}

@Composable
fun WinSwitch(
    checked: Boolean,
    onCheckedChange: ((Boolean) -> Unit)?,
    enabled: Boolean = true,
) {
    val palette = Mikasa.palette
    Switch(
        checked = checked,
        onCheckedChange = onCheckedChange,
        enabled = enabled,
        colors = SwitchDefaults.colors(
            checkedThumbColor = Color.White,
            checkedTrackColor = palette.blue.copy(alpha = 0.9f),
            checkedBorderColor = palette.blueBright.copy(alpha = 0.5f),
            uncheckedThumbColor = palette.text2,
            uncheckedTrackColor = palette.panel2,
            uncheckedBorderColor = palette.line,
            disabledCheckedTrackColor = palette.blue.copy(alpha = 0.34f),
            disabledUncheckedTrackColor = palette.panel2.copy(alpha = 0.7f),
        ),
    )
}

@Composable
fun WinProgress(
    fraction: Float,
    modifier: Modifier = Modifier,
) {
    val palette = Mikasa.palette
    Box(
        modifier = modifier
            .fillMaxWidth()
            .height(8.dp)
            .clip(RoundedCornerShape(50))
            .background(palette.bg0.copy(alpha = 0.72f))
            .border(1.dp, palette.line, RoundedCornerShape(50)),
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth(fraction.coerceIn(0f, 1f))
                .fillMaxSize()
                .clip(RoundedCornerShape(50))
                .background(
                    Brush.horizontalGradient(
                        listOf(palette.blue, palette.violet, palette.cyan),
                    ),
                ),
        )
    }
}

@Composable
fun KeyValueRow(
    label: String,
    value: String,
    valueColor: Color = Mikasa.palette.text0,
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.bodySmall,
            color = Mikasa.palette.text2,
        )
        Text(
            text = value,
            style = MaterialTheme.typography.labelMedium,
            color = valueColor,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
    }
}
