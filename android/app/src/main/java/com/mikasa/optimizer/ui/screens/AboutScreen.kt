package com.mikasa.optimizer.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.mikasa.optimizer.BuildConfig
import com.mikasa.optimizer.core.MikasaEngineBridge
import com.mikasa.optimizer.ui.components.BrandBanner
import com.mikasa.optimizer.ui.components.InlineInfo
import com.mikasa.optimizer.ui.components.KeyValueRow
import com.mikasa.optimizer.ui.components.MikasaCard
import com.mikasa.optimizer.ui.components.ScreenColumn
import com.mikasa.optimizer.ui.components.ScreenHeader
import com.mikasa.optimizer.ui.components.SectionTitle
import com.mikasa.optimizer.ui.components.StatusPill
import com.mikasa.optimizer.ui.components.WingEmblem
import com.mikasa.optimizer.ui.theme.Mikasa

@Composable
fun AboutScreen(bridge: MikasaEngineBridge) {
    val palette = Mikasa.palette
    val core = bridge.nativeCoreStatus

    ScreenColumn {
        ScreenHeader(
            title = "关于软件",
            subtitle = "三笠优选 · MIKASA OPTIMIZER · Android",
            trailing = {
                StatusPill(
                    text = "v${BuildConfig.VERSION_NAME}",
                    tone = palette.cyan,
                )
            },
        )
        BrandBanner(
            statusText = core.version
                ?.let { "ANDROID · NATIVE CORE v$it" }
                ?: "ANDROID · CORE PENDING",
        )

        MikasaCard {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(13.dp),
            ) {
                Box(
                    modifier = Modifier
                        .size(58.dp)
                        .background(
                            palette.blue.copy(alpha = 0.1f),
                            RoundedCornerShape(14.dp),
                        )
                        .border(1.dp, palette.line, RoundedCornerShape(14.dp))
                        .padding(7.dp),
                ) {
                    WingEmblem(Modifier.size(44.dp))
                }
                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(3.dp),
                ) {
                    Text(
                        text = "三笠优选",
                        style = MaterialTheme.typography.titleLarge,
                        fontWeight = FontWeight.ExtraBold,
                        color = palette.text0,
                    )
                    Text(
                        text = "版本 ${BuildConfig.VERSION_NAME}  ·  versionCode ${BuildConfig.VERSION_CODE}",
                        style = MaterialTheme.typography.bodySmall,
                        color = palette.text2,
                    )
                    Text(
                        text = BuildConfig.APPLICATION_ID,
                        style = MaterialTheme.typography.labelSmall,
                        color = palette.text3,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                StatusPill(
                    text = bridge.coreStatusLabel,
                    tone = if (bridge.nativeCoreLoaded) palette.green else palette.pink,
                )
            }
            InlineInfo("支持 Android 8.0（API 26）及以上，目标 API 35。")
        }

        MikasaCard {
            SectionTitle("运行信息", "真实读取当前客户端")
            KeyValueRow("桌面共享核心", if (core.loaded) "已加载" else "未加载")
            KeyValueRow("原生核心版本", core.version ?: "—")
            KeyValueRow(
                label = "扫描执行器",
                value = if (core.scanExecutorWired) "已接线" else "待接线",
                valueColor = if (core.scanExecutorWired) palette.green else palette.amber,
            )
            KeyValueRow(
                label = "地区顺序",
                value = if (core.regionOrder.isEmpty()) "—" else core.regionOrder.joinToString(" · "),
            )
            core.detail?.let { InlineInfo(it) }
        }

        MikasaCard {
            SectionTitle("功能范围", "九个页面使用统一 Android 主题")
            val features = listOf(
                "总览" to "网络状态、全球地区识别、参数、统计图表与任务日志",
                "来源" to "官方、CM、FOFA、GitHub、Censys 与自定义来源",
                "扫描" to "阶段进度、地区进度、控制与错误日志",
                "排名" to "地区筛选、评分/延迟/速度/丢包排序",
                "导出" to "TXT/CSV、筛选、字段后缀与真实预览",
                "GitHub" to "仓库配置、权限检查、上传与链接结果",
                "历史" to "扫描任务、测试数量、结果和复测记录",
                "设置" to "网络档案、IPv4/IPv6、测速策略与安全凭据",
                "关于" to "品牌、版本、运行状态与许可证",
            )
            features.forEachIndexed { index, (title, detail) ->
                FeatureRow(index + 1, title, detail)
            }
        }

        MikasaCard {
            SectionTitle("实现状态", "不伪造未完成能力")
            StatusRow("Compose 九页导航", true)
            StatusRow("Android 领域桥接接口", true)
            StatusRow("Android Keystore 凭据存储", true)
            StatusRow("前台扫描 Service 骨架", true)
            StatusRow("UniFFI Rust 核心绑定", core.loaded)
            StatusRow("完整扫描执行器", core.scanExecutorWired)
            InlineInfo("原生核心已加载并不等于扫描闭环已完成；未接线能力会明确显示待接线或不可用。")
        }

        MikasaCard {
            SectionTitle("许可证与声明")
            InlineInfo("本项目采用项目根目录所载 CC BY-NC-ND 4.0 许可证。")
            InlineInfo("禁止商业使用；转载、发布视频或教程须注明项目名称与来源；不得删除品牌、署名与许可证声明。")
            InlineInfo("自由之翼风格标识仅作为《进击的巨人》主题视觉适配，不复制第三方插画或动画原片。")
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                StatusPill("NON-COMMERCIAL", palette.green)
                StatusPill("SEE LICENSE", palette.cyan)
            }
        }
    }
}

@Composable
private fun FeatureRow(index: Int, title: String, detail: String) {
    val palette = Mikasa.palette
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .background(palette.panel.copy(alpha = 0.3f), RoundedCornerShape(9.dp))
            .padding(horizontal = 10.dp, vertical = 8.dp),
        verticalAlignment = Alignment.Top,
        horizontalArrangement = Arrangement.spacedBy(9.dp),
    ) {
        Box(
            modifier = Modifier
                .size(22.dp)
                .background(palette.blue.copy(alpha = 0.1f), RoundedCornerShape(6.dp)),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                text = index.toString().padStart(2, '0'),
                style = MaterialTheme.typography.labelSmall,
                color = palette.blueBright,
            )
        }
        Text(
            text = title,
            modifier = Modifier.padding(top = 2.dp),
            style = MaterialTheme.typography.labelLarge,
            color = palette.text0,
        )
        Text(
            text = detail,
            modifier = Modifier.weight(1f),
            style = MaterialTheme.typography.bodySmall,
            color = palette.text2,
        )
    }
}

@Composable
private fun StatusRow(title: String, implemented: Boolean) {
    val palette = Mikasa.palette
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .background(palette.panel.copy(alpha = 0.28f), RoundedCornerShape(8.dp))
            .padding(horizontal = 10.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Box(
            modifier = Modifier
                .size(6.dp)
                .background(
                    if (implemented) palette.green else palette.amber,
                    RoundedCornerShape(50),
                ),
        )
        Text(
            text = title,
            modifier = Modifier.weight(1f),
            style = MaterialTheme.typography.bodySmall,
            color = palette.text1,
        )
        StatusPill(
            text = if (implemented) "已建立" else "待接入",
            tone = if (implemented) palette.green else palette.amber,
        )
    }
}
