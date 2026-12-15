package com.mikasa.optimizer.ui

import android.app.Activity
import android.graphics.Bitmap
import android.widget.Toast
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.FavoriteBorder
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material.icons.outlined.MoreHoriz
import androidx.compose.material.icons.outlined.OpenInNew
import androidx.compose.material.icons.outlined.SaveAlt
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.core.view.WindowCompat
import com.mikasa.optimizer.BuildConfig
import com.mikasa.optimizer.core.AndroidUpdateManager
import com.mikasa.optimizer.core.AndroidUpdateState
import com.mikasa.optimizer.core.DonationQrDecoder
import com.mikasa.optimizer.core.DonationLauncher
import com.mikasa.optimizer.core.DonationQrStore
import com.mikasa.optimizer.core.EngineBridgeProvider
import com.mikasa.optimizer.core.MikasaEngineBridge
import com.mikasa.optimizer.core.PaymentAppLauncher
import com.mikasa.optimizer.core.QrPayloadDecoder
import com.mikasa.optimizer.security.AndroidKeystoreCredentialStore
import com.mikasa.optimizer.ui.components.StatusPill
import com.mikasa.optimizer.ui.components.WingEmblem
import com.mikasa.optimizer.ui.components.WinChip
import com.mikasa.optimizer.ui.components.WinGhostButton
import com.mikasa.optimizer.ui.components.WinPrimaryButton
import com.mikasa.optimizer.ui.navigation.AppDestination
import com.mikasa.optimizer.ui.navigation.MoreDestinations
import com.mikasa.optimizer.ui.navigation.PrimaryDestinations
import com.mikasa.optimizer.ui.screens.AboutScreen
import com.mikasa.optimizer.ui.screens.ExportScreen
import com.mikasa.optimizer.ui.screens.GithubScreen
import com.mikasa.optimizer.ui.screens.HistoryScreen
import com.mikasa.optimizer.ui.screens.OverviewScreen
import com.mikasa.optimizer.ui.screens.RankingsScreen
import com.mikasa.optimizer.ui.screens.ScanScreen
import com.mikasa.optimizer.ui.screens.SettingsScreen
import com.mikasa.optimizer.ui.screens.SourcesScreen
import com.mikasa.optimizer.ui.theme.Mikasa
import com.mikasa.optimizer.ui.theme.MikasaPalette
import com.mikasa.optimizer.ui.theme.MikasaTheme
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

@Composable
fun MikasaApp() {
    var destinationName by rememberSaveable { mutableStateOf(AppDestination.Overview.name) }
    val destination = AppDestination.valueOf(destinationName)
    val context = LocalContext.current
    val bridge = remember { EngineBridgeProvider.get(context.applicationContext) }
    val secureStore = remember { AndroidKeystoreCredentialStore(context.applicationContext) }
    val updateManager = remember { AndroidUpdateManager(context.applicationContext) }
    var updateState by remember {
        mutableStateOf(
            AndroidUpdateState(autoCheckEnabled = updateManager.autoCheckEnabled),
        )
    }
    val snackbarHostState = remember { SnackbarHostState() }
    val scope = rememberCoroutineScope()

    fun notify(message: String) {
        scope.launch { snackbarHostState.showSnackbar(message) }
    }

    fun runUpdateCheck(silent: Boolean = false) {
        if (updateState.checking) return
        updateState = updateState.copy(checking = true, error = "")
        scope.launch {
            try {
                val info = updateManager.checkForUpdate()
                val sameDownloadedVersion =
                    updateState.info?.latestVersion == info.latestVersion
                updateState = updateState.copy(
                    checking = false,
                    info = info,
                    error = "",
                    checkedAt = System.currentTimeMillis(),
                    downloadProgress = if (sameDownloadedVersion) {
                        updateState.downloadProgress
                    } else {
                        -1
                    },
                    downloadedPath = if (sameDownloadedVersion) {
                        updateState.downloadedPath
                    } else {
                        ""
                    },
                )
                if (info.hasUpdate) {
                    notify("发现新版本 v${info.latestVersion}，可在设置中下载安装")
                } else if (!silent) {
                    notify("当前已是最新版本")
                }
            } catch (error: Throwable) {
                val detail = error.message ?: "检查更新失败"
                updateState = updateState.copy(checking = false, error = detail)
                if (!silent) notify(detail)
            }
        }
    }

    fun downloadOrInstallUpdate() {
        val info = updateState.info ?: return
        val existing = updateState.downloadedPath
            .takeIf { it.isNotBlank() && updateState.downloadProgress == 100 }
            ?.let(::File)
            ?.takeIf { it.isFile }
        if (existing != null) {
            updateManager.installDownloadedApk(existing).fold(
                onSuccess = { notify("已打开系统安装器，请确认安装") },
                onFailure = { notify(it.message ?: "无法安装更新") },
            )
            return
        }
        if (!updateManager.canInstallPackages()) {
            runCatching {
                context.startActivity(updateManager.createInstallPermissionIntent())
            }.onFailure {
                notify("无法打开“安装未知应用”设置")
            }
            notify("请允许本应用安装未知来源应用，返回后再次点击下载并安装")
            return
        }
        if (updateState.downloading) return
        updateState = updateState.copy(
            downloading = true,
            downloadProgress = 0,
            downloadedPath = "",
            error = "",
        )
        scope.launch {
            try {
                val file = updateManager.downloadApk(info) { progress ->
                    scope.launch {
                        updateState = updateState.copy(
                            downloadProgress = progress,
                        )
                    }
                }
                updateState = updateState.copy(
                    downloading = false,
                    downloadProgress = 100,
                    downloadedPath = file.absolutePath,
                )
                updateManager.installDownloadedApk(file).fold(
                    onSuccess = { notify("下载完成，已打开系统安装器") },
                    onFailure = {
                        updateState = updateState.copy(error = it.message ?: "无法安装更新")
                        notify(it.message ?: "无法安装更新")
                    },
                )
            } catch (error: Throwable) {
                val detail = error.message ?: "更新安装包下载失败"
                updateState = updateState.copy(
                    downloading = false,
                    downloadProgress = -1,
                    error = detail,
                )
                notify(detail)
            }
        }
    }

    LaunchedEffect(updateManager) {
        if (updateManager.autoCheckEnabled) {
            runUpdateCheck(silent = true)
        }
    }

    SystemBars()
    MikasaTheme {
        MikasaBackground {
            MikasaShell(
                bridge = bridge,
                secureStore = secureStore,
                destination = destination,
                snackbarHostState = snackbarHostState,
                onDestinationChange = { destinationName = it.name },
                onMessage = ::notify,
                updateManager = updateManager,
                updateState = updateState,
                onCheckUpdate = { runUpdateCheck(silent = false) },
                onDownloadUpdate = ::downloadOrInstallUpdate,
                onOpenReleasePage = {
                    updateManager.openReleasePage(updateState.info?.releaseUrl).onFailure {
                        notify(it.message ?: "无法打开发布页")
                    }
                },
                onAutoCheckChange = { enabled ->
                    updateManager.autoCheckEnabled = enabled
                    updateState = updateState.copy(autoCheckEnabled = enabled)
                },
            )
        }
    }
}

@Composable
private fun SystemBars() {
    val view = LocalView.current
    if (!view.isInEditMode) {
        SideEffect {
            val window = (view.context as? Activity)?.window ?: return@SideEffect
            WindowCompat.getInsetsController(window, view).apply {
                isAppearanceLightStatusBars = false
                isAppearanceLightNavigationBars = false
            }
        }
    }
}

@Composable
private fun MikasaBackground(content: @Composable () -> Unit) {
    val palette = Mikasa.palette
    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(palette.bg0),
    ) {
        Canvas(Modifier.fillMaxSize()) {
            drawRect(
                brush = Brush.verticalGradient(
                    if (palette.isDark) {
                        listOf(Color(0xFF040711), Color(0xFF060C20), Color(0xFF050916))
                    } else {
                        listOf(Color(0xFFF3F7FF), Color(0xFFEEF3FB), Color(0xFFF8FAFF))
                    },
                ),
            )
            drawCircle(
                brush = Brush.radialGradient(
                    listOf(
                        palette.blue.copy(alpha = if (palette.isDark) 0.29f else 0.14f),
                        Color.Transparent,
                    ),
                    center = Offset(size.width * 0.52f, -size.height * 0.07f),
                    radius = size.width * 0.82f,
                ),
                radius = size.width * 0.82f,
                center = Offset(size.width * 0.52f, -size.height * 0.07f),
            )
            drawCircle(
                brush = Brush.radialGradient(
                    listOf(
                        palette.violet.copy(alpha = if (palette.isDark) 0.19f else 0.08f),
                        Color.Transparent,
                    ),
                    center = Offset(size.width * 0.98f, size.height * 0.12f),
                    radius = size.width * 0.66f,
                ),
                radius = size.width * 0.66f,
                center = Offset(size.width * 0.98f, size.height * 0.12f),
            )
            drawCircle(
                brush = Brush.radialGradient(
                    listOf(
                        palette.pink.copy(alpha = if (palette.isDark) 0.08f else 0.06f),
                        Color.Transparent,
                    ),
                    center = Offset(size.width * 0.02f, size.height * 0.86f),
                    radius = size.width * 0.58f,
                ),
                radius = size.width * 0.58f,
                center = Offset(size.width * 0.02f, size.height * 0.86f),
            )
            val gridColor = palette.line.copy(alpha = if (palette.isDark) 0.18f else 0.22f)
            val step = 72.dp.toPx()
            var x = 0f
            while (x <= size.width) {
                drawLine(
                    color = gridColor,
                    start = Offset(x, 0f),
                    end = Offset(x, size.height),
                    strokeWidth = 0.7f,
                )
                x += step
            }
            var y = 0f
            while (y <= size.height) {
                drawLine(
                    color = gridColor,
                    start = Offset(0f, y),
                    end = Offset(size.width, y),
                    strokeWidth = 0.7f,
                )
                y += step
            }
            if (palette.isDark) {
                val stars = listOf(
                    0.08f to 0.12f,
                    0.18f to 0.28f,
                    0.33f to 0.08f,
                    0.65f to 0.18f,
                    0.79f to 0.05f,
                    0.91f to 0.34f,
                    0.55f to 0.90f,
                    0.23f to 0.73f,
                )
                stars.forEachIndexed { index, (sx, sy) ->
                    drawCircle(
                        color = Color.White.copy(alpha = if (index % 3 == 0) 0.34f else 0.18f),
                        radius = if (index % 2 == 0) 1.15.dp.toPx() else 0.8.dp.toPx(),
                        center = Offset(size.width * sx, size.height * sy),
                    )
                }
            }
        }
        content()
    }
}

@Composable
private fun MikasaShell(
    bridge: MikasaEngineBridge,
    secureStore: AndroidKeystoreCredentialStore,
    destination: AppDestination,
    snackbarHostState: SnackbarHostState,
    onDestinationChange: (AppDestination) -> Unit,
    onMessage: (String) -> Unit,
    updateManager: AndroidUpdateManager,
    updateState: AndroidUpdateState,
    onCheckUpdate: () -> Unit,
    onDownloadUpdate: () -> Unit,
    onOpenReleasePage: () -> Unit,
    onAutoCheckChange: (Boolean) -> Unit,
) {
    var showMore by remember { mutableStateOf(false) }
    var showDonation by remember { mutableStateOf(false) }
    var donationOpening by remember { mutableStateOf(false) }
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    fun openDonationDirect() {
        if (donationOpening) return
        donationOpening = true
        scope.launch {
            onMessage("正在打开快捷打赏…")
            DonationLauncher.openDirect(context).fold(
                onSuccess = { kind ->
                    onMessage(
                        when (kind) {
                            DonationQrDecoder.Kind.ALIPAY -> "已打开支付宝收款页"
                            DonationQrDecoder.Kind.WECHAT -> "已打开微信"
                        },
                    )
                },
                onFailure = { error ->
                    onMessage(error.message ?: "快捷打赏打开失败")
                    showDonation = true
                },
            )
            donationOpening = false
        }
    }

    BoxWithConstraints(Modifier.fillMaxSize()) {
        val wideLayout = maxWidth >= 780.dp
        if (wideLayout) {
            Row(Modifier.fillMaxSize()) {
                MikasaSidebar(
                    destination = destination,
                    bridge = bridge,
                    onDestinationChange = onDestinationChange,
                    onDonate = { showDonation = true },
                    onDonateLongPress = ::openDonationDirect,
                )
                Column(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxHeight(),
                ) {
                    Box(Modifier.fillMaxSize()) {
                        MikasaPage(
                            destination = destination,
                            bridge = bridge,
                            secureStore = secureStore,
                            onDestinationChange = onDestinationChange,
                            onMessage = onMessage,
                            updateManager = updateManager,
                            updateState = updateState,
                            onCheckUpdate = onCheckUpdate,
                            onDownloadUpdate = onDownloadUpdate,
                            onOpenReleasePage = onOpenReleasePage,
                            onAutoCheckChange = onAutoCheckChange,
                        )
                        SnackbarHost(
                            hostState = snackbarHostState,
                            modifier = Modifier
                                .align(Alignment.BottomCenter)
                                .navigationBarsPadding()
                                .padding(16.dp),
                        )
                    }
                }
            }
        } else {
            Scaffold(
                modifier = Modifier.fillMaxSize(),
                containerColor = Color.Transparent,
                contentWindowInsets = WindowInsets(0, 0, 0, 0),
                snackbarHost = { SnackbarHost(snackbarHostState) },
                bottomBar = {
                    MikasaBottomBar(
                        destination = destination,
                        onDestinationChange = onDestinationChange,
                        onMore = { showMore = true },
                    )
                },
            ) { padding ->
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(padding),
                ) {
                    MikasaPage(
                        destination = destination,
                        bridge = bridge,
                        secureStore = secureStore,
                        onDestinationChange = onDestinationChange,
                        onMessage = onMessage,
                        updateManager = updateManager,
                        updateState = updateState,
                        onCheckUpdate = onCheckUpdate,
                        onDownloadUpdate = onDownloadUpdate,
                        onOpenReleasePage = onOpenReleasePage,
                        onAutoCheckChange = onAutoCheckChange,
                    )
                }
            }
        }

        if (showMore && !wideLayout) {
            MoreSheet(
                destination = destination,
                onDismiss = { showMore = false },
                onSelect = {
                    onDestinationChange(it)
                    showMore = false
                },
                onDonate = {
                    showMore = false
                    showDonation = true
                },
                onDonateLongPress = {
                    showMore = false
                    openDonationDirect()
                },
            )
        }

        if (showDonation) {
            DonationDialog(
                onDismiss = { showDonation = false },
                onMessage = onMessage,
            )
        }
    }
}

@Composable
private fun MikasaTopBar(
    destination: AppDestination,
    bridge: MikasaEngineBridge,
) {
    val palette = Mikasa.palette
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .background(
                Brush.horizontalGradient(
                    listOf(
                        palette.bg1.copy(alpha = 0.96f),
                        palette.bg1.copy(alpha = 0.86f),
                        palette.bg2.copy(alpha = 0.9f),
                    ),
                ),
            )
            .statusBarsPadding(),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(56.dp)
                .padding(horizontal = 14.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            WingEmblem(Modifier.size(31.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = destination.title,
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                    color = palette.text0,
                    maxLines = 1,
                )
                Text(
                    text = "三笠优选 · MIKASA OPTIMIZER",
                    style = MaterialTheme.typography.labelSmall,
                    color = palette.text2,
                    letterSpacing = 0.6.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            StatusPill(
                text = bridge.coreStatusLabel,
                tone = if (bridge.nativeCoreLoaded) palette.green else palette.pink,
            )
        }
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(1.dp)
                .background(
                    Brush.horizontalGradient(
                        listOf(
                            Color.Transparent,
                            palette.blue.copy(alpha = 0.34f),
                            palette.violet.copy(alpha = 0.2f),
                            Color.Transparent,
                        ),
                    ),
                ),
        )
    }
}

@Composable
private fun MikasaSidebar(
    destination: AppDestination,
    bridge: MikasaEngineBridge,
    onDestinationChange: (AppDestination) -> Unit,
    onDonate: () -> Unit,
    onDonateLongPress: () -> Unit,
) {
    val palette = Mikasa.palette
    Column(
        modifier = Modifier
            .width(218.dp)
            .fillMaxHeight()
            .background(
                Brush.verticalGradient(
                    listOf(
                        palette.bg2.copy(alpha = 0.92f),
                        palette.bg1.copy(alpha = 0.98f),
                        palette.bg0,
                    ),
                ),
            )
            .border(1.dp, palette.line)
            .statusBarsPadding()
            .navigationBarsPadding(),
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 17.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            WingEmblem(Modifier.size(36.dp))
            Column {
                Text(
                    text = "三笠优选",
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.ExtraBold,
                    color = palette.text0,
                    letterSpacing = 1.sp,
                )
                Text(
                    text = "MIKASA OPTIMIZER",
                    style = MaterialTheme.typography.labelSmall,
                    color = palette.text3,
                    letterSpacing = 1.25.sp,
                )
            }
        }
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(1.dp)
                .background(
                    Brush.horizontalGradient(
                        listOf(Color.Transparent, palette.line, Color.Transparent),
                    ),
                ),
        )
        Column(
            modifier = Modifier
                .weight(1f)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 11.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            AppDestination.entries.forEach { item ->
                SidebarItem(
                    item = item,
                    selected = destination == item,
                    onClick = { onDestinationChange(item) },
                )
            }
        }
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(1.dp)
                .background(
                    Brush.horizontalGradient(
                        listOf(Color.Transparent, palette.line, Color.Transparent),
                    ),
                ),
        )
        Column(
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 14.dp),
            verticalArrangement = Arrangement.spacedBy(7.dp),
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(9.dp))
                    .background(palette.pink.copy(alpha = 0.06f))
                    .border(1.dp, palette.pink.copy(alpha = 0.16f), RoundedCornerShape(9.dp))
                    .pointerInput(onDonate, onDonateLongPress) {
                        detectTapGestures(
                            onTap = { onDonate() },
                            onLongPress = { onDonateLongPress() },
                        )
                    }
                    .padding(horizontal = 10.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Icon(
                    imageVector = Icons.Outlined.FavoriteBorder,
                    contentDescription = null,
                    modifier = Modifier.size(15.dp),
                    tint = palette.pink,
                )
                Text(
                    text = "打赏作者",
                    style = MaterialTheme.typography.labelMedium,
                    color = palette.text1,
                )
            }
            Text(
                text = "点击看收款码，长按直达快捷打赏。",
                style = MaterialTheme.typography.bodySmall,
                color = palette.text2,
            )
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Box(
                    modifier = Modifier
                        .size(5.dp)
                        .clip(RoundedCornerShape(50))
                        .background(if (bridge.nativeCoreLoaded) palette.green else palette.pink),
                )
                Text(
                    text = "v${BuildConfig.VERSION_NAME} · LOCAL ENGINE",
                    style = MaterialTheme.typography.labelSmall,
                    color = palette.text3,
                )
            }
        }
    }
}

@Composable
private fun SidebarItem(
    item: AppDestination,
    selected: Boolean,
    onClick: () -> Unit,
) {
    val palette = Mikasa.palette
    val shape = RoundedCornerShape(9.dp)
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .height(42.dp)
            .clip(shape)
            .background(
                if (selected) {
                    Brush.horizontalGradient(
                        listOf(
                            palette.blue.copy(alpha = 0.95f),
                            Color(0xFF494DD6).copy(alpha = 0.9f),
                            Color(0xFF5131A5).copy(alpha = 0.68f),
                        ),
                    )
                } else {
                    Brush.horizontalGradient(listOf(Color.Transparent, Color.Transparent))
                },
            )
            .border(
                1.dp,
                if (selected) palette.blueBright.copy(alpha = 0.8f) else Color.Transparent,
                shape,
            )
            .clickable(onClick = onClick)
            .padding(horizontal = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(11.dp),
    ) {
        Icon(
            imageVector = item.icon,
            contentDescription = null,
            modifier = Modifier.size(17.dp),
            tint = if (selected) Color.White else palette.text2,
        )
        Text(
            text = item.title,
            style = MaterialTheme.typography.bodyMedium,
            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
            color = if (selected) Color.White else palette.text1,
        )
        Spacer(Modifier.weight(1f))
        if (selected) {
            Box(
                modifier = Modifier
                    .size(5.dp)
                    .clip(RoundedCornerShape(50))
                    .background(Color.White.copy(alpha = 0.8f)),
            )
        }
    }
}

@Composable
private fun MikasaBottomBar(
    destination: AppDestination,
    onDestinationChange: (AppDestination) -> Unit,
    onMore: () -> Unit,
) {
    val palette = Mikasa.palette
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .background(
                Brush.verticalGradient(
                    listOf(
                        palette.bg1.copy(alpha = 0.97f),
                        palette.bg0.copy(alpha = 0.99f),
                    ),
                ),
            )
            .border(1.dp, palette.line)
            .navigationBarsPadding(),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(64.dp)
                .padding(horizontal = 5.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            PrimaryDestinations.forEach { item ->
                BottomItem(
                    item = item,
                    selected = destination == item,
                    modifier = Modifier.weight(1f),
                    onClick = { onDestinationChange(item) },
                )
            }
            BottomItem(
                item = null,
                selected = destination in MoreDestinations,
                modifier = Modifier.weight(1f),
                onClick = onMore,
            )
        }
    }
}

@Composable
private fun BottomItem(
    item: AppDestination?,
    selected: Boolean,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
) {
    val palette = Mikasa.palette
    val icon: ImageVector = item?.icon ?: Icons.Outlined.MoreHoriz
    val label = item?.navLabel ?: "更多"
    Column(
        modifier = modifier
            .fillMaxHeight()
            .clip(RoundedCornerShape(10.dp))
            .background(
                if (selected) {
                    Brush.verticalGradient(
                        listOf(
                            palette.blue.copy(alpha = 0.24f),
                            palette.violet.copy(alpha = 0.12f),
                        ),
                    )
                } else {
                    Brush.verticalGradient(listOf(Color.Transparent, Color.Transparent))
                },
            )
            .border(
                1.dp,
                if (selected) palette.blue.copy(alpha = 0.32f) else Color.Transparent,
                RoundedCornerShape(10.dp),
            )
            .clickable(onClick = onClick),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        Icon(
            imageVector = icon,
            contentDescription = label,
            modifier = Modifier.size(21.dp),
            tint = if (selected) palette.blueBright else palette.text2,
        )
        Spacer(Modifier.height(3.dp))
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            color = if (selected) palette.text0 else palette.text2,
            maxLines = 1,
        )
        if (selected) {
            Spacer(Modifier.height(2.dp))
            Box(
                modifier = Modifier
                    .width(14.dp)
                    .height(2.dp)
                    .clip(RoundedCornerShape(50))
                    .background(
                        Brush.horizontalGradient(listOf(palette.blue, palette.violet)),
                    ),
            )
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun MoreSheet(
    destination: AppDestination,
    onDismiss: () -> Unit,
    onSelect: (AppDestination) -> Unit,
    onDonate: () -> Unit,
    onDonateLongPress: () -> Unit,
) {
    val palette = Mikasa.palette
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        containerColor = palette.bg2,
        contentColor = palette.text0,
        dragHandle = {
            Box(
                modifier = Modifier
                    .padding(top = 10.dp, bottom = 5.dp)
                    .width(42.dp)
                    .height(4.dp)
                    .clip(RoundedCornerShape(50))
                    .background(palette.lineStrong),
            )
        },
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp)
                .padding(bottom = 22.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                WingEmblem(Modifier.size(28.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "更多功能",
                        style = MaterialTheme.typography.titleLarge,
                        color = palette.text0,
                    )
                    Text(
                        text = "导出、上传、历史、设置与关于",
                        style = MaterialTheme.typography.bodySmall,
                        color = palette.text2,
                    )
                }
                StatusPill("9 PAGES", palette.cyan)
            }
            MoreDestinations.chunked(2).forEach { rowItems ->
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    rowItems.forEach { item ->
                        MoreItem(
                            item = item,
                            selected = destination == item,
                            modifier = Modifier.weight(1f),
                            onClick = { onSelect(item) },
                        )
                    }
                    if (rowItems.size == 1) {
                        Spacer(Modifier.weight(1f))
                    }
                }
            }
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(1.dp)
                    .background(
                        Brush.horizontalGradient(
                            listOf(Color.Transparent, palette.line, Color.Transparent),
                        ),
                    ),
            )
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(58.dp)
                    .clip(RoundedCornerShape(12.dp))
                    .background(
                        Brush.horizontalGradient(
                            listOf(
                                palette.pink.copy(alpha = 0.14f),
                                palette.violet.copy(alpha = 0.09f),
                            ),
                        ),
                    )
                    .border(1.dp, palette.pink.copy(alpha = 0.24f), RoundedCornerShape(12.dp))
                    .pointerInput(onDonate, onDonateLongPress) {
                        detectTapGestures(
                            onTap = { onDonate() },
                            onLongPress = { onDonateLongPress() },
                        )
                    }
                    .padding(horizontal = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Box(
                    modifier = Modifier
                        .size(32.dp)
                        .clip(RoundedCornerShape(9.dp))
                        .background(palette.pink.copy(alpha = 0.12f)),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        imageVector = Icons.Outlined.FavoriteBorder,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp),
                        tint = palette.pink,
                    )
                }
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "打赏作者",
                        style = MaterialTheme.typography.bodyMedium,
                        fontWeight = FontWeight.SemiBold,
                        color = palette.text0,
                    )
                    Text(
                        text = "点击看码，长按直达快捷打赏",
                        style = MaterialTheme.typography.labelSmall,
                        color = palette.text2,
                    )
                }
                Text(
                    text = "♥",
                    style = MaterialTheme.typography.titleMedium,
                    color = palette.pink,
                )
            }
        }
    }
}

@Composable
private fun DonationDialog(
    onDismiss: () -> Unit,
    onMessage: (String) -> Unit,
) {
    val palette = Mikasa.palette
    val context = LocalContext.current
    var kind by remember { mutableStateOf(DonationQrDecoder.Kind.ALIPAY) }
    var qr by remember { mutableStateOf<Bitmap?>(null) }
    var payload by remember { mutableStateOf<String?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    var loading by remember { mutableStateOf(true) }

    LaunchedEffect(kind) {
        loading = true
        qr = null
        payload = null
        error = null
        val result = withContext(Dispatchers.IO) {
            DonationQrDecoder.decode(context.applicationContext, kind)
                .map { bitmap ->
                    bitmap to QrPayloadDecoder.decode(bitmap)
                }
        }
        result.fold(
            onSuccess = { (bitmap, decodedPayload) ->
                qr = bitmap
                payload = decodedPayload
            },
            onFailure = { error = it.message ?: "收款码加载失败" },
        )
        loading = false
    }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false),
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 18.dp, vertical = 24.dp),
            contentAlignment = Alignment.Center,
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState())
                    .clip(RoundedCornerShape(20.dp))
                    .background(
                        Brush.linearGradient(
                            listOf(palette.bg2, palette.bg1, palette.bg0),
                        ),
                    )
                    .border(1.dp, palette.pink.copy(alpha = 0.26f), RoundedCornerShape(20.dp))
                    .padding(18.dp),
                verticalArrangement = Arrangement.spacedBy(13.dp),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(11.dp),
                ) {
                    Box(
                        modifier = Modifier
                            .size(40.dp)
                            .clip(RoundedCornerShape(12.dp))
                            .background(
                                Brush.linearGradient(
                                    listOf(
                                        palette.pink.copy(alpha = 0.22f),
                                        palette.violet.copy(alpha = 0.14f),
                                    ),
                                ),
                            )
                            .border(
                                1.dp,
                                palette.pink.copy(alpha = 0.3f),
                                RoundedCornerShape(12.dp),
                            ),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.FavoriteBorder,
                            contentDescription = null,
                            modifier = Modifier.size(20.dp),
                            tint = palette.pink,
                        )
                    }
                    Column(
                        modifier = Modifier.weight(1f),
                        verticalArrangement = Arrangement.spacedBy(2.dp),
                    ) {
                        Text(
                            text = "打赏作者",
                            style = MaterialTheme.typography.titleLarge,
                            color = palette.text0,
                        )
                        Text(
                            text = "如果三笠优选帮到了你，欢迎请作者喝杯奶茶。",
                            style = MaterialTheme.typography.bodySmall,
                            color = palette.text2,
                        )
                    }
                    Box(
                        modifier = Modifier
                            .size(30.dp)
                            .clip(RoundedCornerShape(9.dp))
                            .border(1.dp, palette.line, RoundedCornerShape(9.dp))
                            .clickable(onClick = onDismiss),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.Close,
                            contentDescription = "关闭",
                            modifier = Modifier.size(16.dp),
                            tint = palette.text2,
                        )
                    }
                }

                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf(
                        DonationQrDecoder.Kind.ALIPAY,
                        DonationQrDecoder.Kind.WECHAT,
                    ).forEach { item ->
                        WinChip(
                            text = item.label,
                            selected = kind == item,
                            modifier = Modifier.weight(1f),
                            onClick = { kind = item },
                        )
                    }
                }
                if (kind == DonationQrDecoder.Kind.WECHAT) {
                    Text(
                        text = "微信个人收款码不支持外部直达：点击下方按钮会保存收款码并打开微信，请用扫一扫从相册选择。",
                        style = MaterialTheme.typography.bodySmall,
                        color = palette.text2,
                    )
                }

                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(286.dp)
                        .clip(RoundedCornerShape(16.dp))
                        .background(Color.White)
                        .padding(10.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    when {
                        loading -> Column(
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(28.dp),
                                color = Color(0xFF4F6FE8),
                                strokeWidth = 2.5.dp,
                            )
                            Text(
                                text = "正在安全加载收款码",
                                style = MaterialTheme.typography.labelMedium,
                                color = Color(0xFF23324D),
                            )
                        }
                        qr != null -> Image(
                            bitmap = qr!!.asImageBitmap(),
                            contentDescription = "${kind.label}收款码",
                            modifier = Modifier.fillMaxSize(),
                            contentScale = ContentScale.Fit,
                        )
                        else -> Column(
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            Icon(
                                imageVector = Icons.Outlined.Lock,
                                contentDescription = null,
                                modifier = Modifier.size(30.dp),
                                tint = Color(0xFF53627E),
                            )
                            Text(
                                text = "收款码不可用",
                                style = MaterialTheme.typography.titleMedium,
                                color = Color(0xFF23324D),
                            )
                            Text(
                                text = error ?: "请使用作者发布的正式安装包",
                                style = MaterialTheme.typography.bodySmall,
                                color = Color(0xFF53627E),
                                textAlign = TextAlign.Center,
                            )
                        }
                    }
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    WinPrimaryButton(
                        text = when (kind) {
                            DonationQrDecoder.Kind.WECHAT -> "保存并打开微信"
                            DonationQrDecoder.Kind.ALIPAY -> "在支付宝中打开"
                        },
                        icon = Icons.Outlined.OpenInNew,
                        modifier = Modifier.weight(1.25f),
                        enabled = qr != null,
                        onClick = {
                            val currentQr = qr
                            if (currentQr == null) {
                                onMessage("收款码尚未加载完成")
                            } else {
                                PaymentAppLauncher.open(
                                    context = context,
                                    kind = kind,
                                    payload = payload,
                                ).onSuccess {
                                    onMessage("已尝试打开${kind.label}")
                                }.onFailure {
                                    if (kind == DonationQrDecoder.Kind.WECHAT) {
                                        val saved = DonationQrStore.saveToGallery(
                                            context,
                                            currentQr,
                                            kind,
                                        )
                                        val opened = PaymentAppLauncher.openWeChatHome(context)
                                        if (opened.isSuccess) {
                                            Toast.makeText(
                                                context,
                                                if (saved.isSuccess) {
                                                    "收款码已保存：微信 → + → 扫一扫 → 相册"
                                                } else {
                                                    "请先保存收款码，再用微信扫一扫"
                                                },
                                                Toast.LENGTH_LONG,
                                            ).show()
                                            onMessage(
                                                if (saved.isSuccess) {
                                                    "微信不支持直达，收款码已保存；请在扫一扫→相册中选择"
                                                } else {
                                                    "微信不支持直达，请先保存收款码再用扫一扫"
                                                },
                                            )
                                        } else {
                                            onMessage("未安装微信，或系统未允许打开")
                                        }
                                    } else {
                                        onMessage("未安装${kind.label}，或系统未允许打开")
                                    }
                                }
                            }
                        },
                    )
                    WinGhostButton(
                        text = "保存收款码",
                        icon = Icons.Outlined.SaveAlt,
                        modifier = Modifier.weight(1f),
                        enabled = qr != null,
                        onClick = {
                            val currentQr = qr
                            if (currentQr != null) {
                                DonationQrStore.saveToGallery(context, currentQr, kind)
                                    .onSuccess(onMessage)
                                    .onFailure {
                                        onMessage(it.message ?: "收款码保存失败")
                                    }
                            }
                        },
                    )
                }

                Text(
                    text = "打赏完全自愿，不影响任何功能，也不会解锁额外功能或改变测速结果。",
                    style = MaterialTheme.typography.bodySmall,
                    color = palette.text2,
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Text(
                        text = "MIKASA OPTIMIZER · 感谢支持",
                        modifier = Modifier.weight(1f),
                        style = MaterialTheme.typography.labelSmall,
                        color = palette.text3,
                    )
                    WinGhostButton(
                        text = "关闭",
                        onClick = onDismiss,
                    )
                }
            }
        }
    }
}

@Composable
private fun MoreItem(
    item: AppDestination,
    selected: Boolean,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
) {
    val palette = Mikasa.palette
    Row(
        modifier = modifier
            .height(62.dp)
            .clip(RoundedCornerShape(12.dp))
            .background(
                if (selected) palette.blue.copy(alpha = 0.16f)
                else palette.panel.copy(alpha = 0.56f),
            )
            .border(
                1.dp,
                if (selected) palette.blue.copy(alpha = 0.5f) else palette.line,
                RoundedCornerShape(12.dp),
            )
            .clickable(onClick = onClick)
            .padding(horizontal = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Box(
            modifier = Modifier
                .size(32.dp)
                .clip(RoundedCornerShape(9.dp))
                .background(palette.blue.copy(alpha = 0.1f)),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                imageVector = item.icon,
                contentDescription = null,
                modifier = Modifier.size(18.dp),
                tint = if (selected) palette.blueBright else palette.text2,
            )
        }
        Text(
            text = item.title,
            style = MaterialTheme.typography.bodyMedium,
            fontWeight = FontWeight.SemiBold,
            color = if (selected) palette.text0 else palette.text1,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun MikasaPage(
    destination: AppDestination,
    bridge: MikasaEngineBridge,
    secureStore: AndroidKeystoreCredentialStore,
    onDestinationChange: (AppDestination) -> Unit,
    onMessage: (String) -> Unit,
    updateManager: AndroidUpdateManager,
    updateState: AndroidUpdateState,
    onCheckUpdate: () -> Unit,
    onDownloadUpdate: () -> Unit,
    onOpenReleasePage: () -> Unit,
    onAutoCheckChange: (Boolean) -> Unit,
) {
    when (destination) {
        AppDestination.Overview -> OverviewScreen(
            bridge = bridge,
            onNavigate = onDestinationChange,
            onMessage = onMessage,
        )
        AppDestination.Sources -> SourcesScreen(
            bridge = bridge,
            onMessage = onMessage,
        )
        AppDestination.Scan -> ScanScreen(
            bridge = bridge,
            onMessage = onMessage,
        )
        AppDestination.Rankings -> RankingsScreen(
            bridge = bridge,
            onMessage = onMessage,
        )
        AppDestination.Export -> ExportScreen(
            bridge = bridge,
            onMessage = onMessage,
        )
        AppDestination.Github -> GithubScreen(
            bridge = bridge,
            secureStore = secureStore,
            onMessage = onMessage,
        )
        AppDestination.History -> HistoryScreen(
            bridge = bridge,
            onMessage = onMessage,
        )
        AppDestination.Settings -> SettingsScreen(
            bridge = bridge,
            secureStore = secureStore,
            onMessage = onMessage,
            updateManager = updateManager,
            updateState = updateState,
            onCheckUpdate = onCheckUpdate,
            onDownloadUpdate = onDownloadUpdate,
            onOpenReleasePage = onOpenReleasePage,
            onAutoCheckChange = onAutoCheckChange,
        )
        AppDestination.About -> AboutScreen(bridge)
    }
}
