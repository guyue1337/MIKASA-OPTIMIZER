package com.mikasa.optimizer.ui.navigation

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.CloudUpload
import androidx.compose.material.icons.outlined.Download
import androidx.compose.material.icons.outlined.History
import androidx.compose.material.icons.outlined.Home
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.outlined.Leaderboard
import androidx.compose.material.icons.outlined.Public
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.ui.graphics.vector.ImageVector

enum class AppDestination(
    val title: String,
    val navLabel: String,
    val icon: ImageVector,
) {
    Overview("总览", "总览", Icons.Outlined.Home),
    Sources("IP 来源", "来源", Icons.Outlined.Public),
    Scan("扫描任务", "扫描", Icons.Outlined.Search),
    Rankings("地区排名", "排名", Icons.Outlined.Leaderboard),
    Export("结果导出", "导出", Icons.Outlined.Download),
    Github("GitHub 上传", "上传", Icons.Outlined.CloudUpload),
    History("历史记录", "历史", Icons.Outlined.History),
    Settings("设置", "设置", Icons.Outlined.Settings),
    About("关于软件", "关于", Icons.Outlined.Info),
}

val PrimaryDestinations = listOf(
    AppDestination.Overview,
    AppDestination.Sources,
    AppDestination.Scan,
    AppDestination.Rankings,
)

val MoreDestinations = listOf(
    AppDestination.Export,
    AppDestination.Github,
    AppDestination.History,
    AppDestination.Settings,
    AppDestination.About,
)
