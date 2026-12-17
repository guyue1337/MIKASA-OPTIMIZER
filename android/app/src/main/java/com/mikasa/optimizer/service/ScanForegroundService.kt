package com.mikasa.optimizer.service

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import android.widget.RemoteViews
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import com.mikasa.optimizer.MainActivity
import com.mikasa.optimizer.R
import com.mikasa.optimizer.core.EngineBridgeProvider
import com.mikasa.optimizer.core.ScanPhase
import com.mikasa.optimizer.core.ScanProgress
import com.mikasa.optimizer.core.BridgeResult
import com.mikasa.optimizer.core.displayMessage
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * Foreground lifecycle owner for long-running scans.
 *
 * Binding points for the future Rust/UniFFI integration:
 * - ACTION_START is issued by the scan repository immediately after the core
 *   accepts ScanRequest. The service then calls startForeground().
 * - ACTION_PAUSE / RESUME / CANCEL call the same engine bridge used by the UI.
 * - The Rust core owns TCP/HTTPS/download work; this service only keeps the
 *   process eligible to run and mirrors progress in the notification.
 * - Do not put the scan loop inside the service; keep it in Rust core.
 */
class ScanForegroundService : Service() {

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val bridge by lazy { EngineBridgeProvider.get(applicationContext) }
    private val stopLock = Any()
    @Volatile
    private var stopping = false
    private var stopped = false
    @Volatile
    private var cancelRequested = false
    @Volatile
    private var latestProgress: ScanProgress? = null
    @Volatile
    private var finishJob: Job? = null
    @Volatile
    private var scanEpoch: Long = 0L

    override fun onCreate() {
        super.onCreate()
        createNotificationChannel()
        serviceScope.launch {
            bridge.observeScanProgress().collect { progress ->
                latestProgress = progress
                if (stopping) return@collect
                if (isTerminal(progress)) {
                    finishAfterTerminal(progress)
                } else {
                    cancelPendingFinish()
                    if (progress.phase == ScanPhase.IDLE && !progress.isRunning) {
                        updateNotification(
                            text = getString(R.string.scan_notification_waiting),
                            percent = null,
                            isPaused = false,
                            isRunning = true,
                        )
                    } else {
                        updateNotification(
                            text = when {
                                progress.isPaused -> progress.message.ifBlank { "扫描已暂停" }
                                progress.message.isNotBlank() -> progress.message
                                else -> "正在准备测速任务"
                            },
                            percent = percentFor(progress),
                            isPaused = progress.isPaused,
                            isRunning = progress.isRunning,
                        )
                    }
                }
            }
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_START -> {
                prepareForNewScan()
                startAsForeground()
            }
            ACTION_PAUSE -> {
                serviceScope.launch {
                    val result = bridge.pauseScan()
                    if (result !is BridgeResult.Success) {
                        handleControlFailure(result, "无法暂停扫描")
                    }
                }
            }
            ACTION_RESUME -> {
                serviceScope.launch {
                    val result = bridge.resumeScan()
                    if (result !is BridgeResult.Success) {
                        handleControlFailure(result, "无法继续扫描")
                    }
                }
            }
            ACTION_CANCEL -> {
                if (!cancelRequested) {
                    cancelRequested = true
                    val epoch = scanEpoch
                    updateNotification(
                        "正在取消扫描…",
                        percent = percentFor(latestProgress),
                        isPaused = false,
                        isRunning = true,
                    )
                    serviceScope.launch {
                        val result = bridge.cancelScan()
                        if (result !is BridgeResult.Success) {
                            stopNowSafely()
                        } else {
                            delay(8_000)
                            stopNowSafely(expectedEpoch = epoch)
                        }
                    }
                }
            }
            else -> {
                prepareForNewScan()
                startAsForeground()
            }
        }
        return START_NOT_STICKY
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onDestroy() {
        serviceScope.cancel()
        super.onDestroy()
    }

    private fun startAsForeground() {
        val progress = latestProgress
        val notification = if (progress == null ||
            (progress.phase == ScanPhase.IDLE && !progress.isRunning) ||
            isTerminal(progress)
        ) {
            buildNotification(
                text = getString(R.string.scan_notification_waiting),
                percent = null,
                isPaused = false,
                isRunning = true,
            )
        } else {
            buildNotification(
                text = when {
                    isTerminal(progress) -> terminalText(progress)
                    progress.isPaused -> progress.message.ifBlank { "扫描已暂停" }
                    progress.message.isNotBlank() -> progress.message
                    else -> "正在准备测速任务"
                },
                percent = if (progress.phase == ScanPhase.COMPLETED) 100 else percentFor(progress),
                isPaused = progress.isPaused && !isTerminal(progress),
                isRunning = progress.isRunning && !isTerminal(progress),
            )
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            startForeground(
                NOTIFICATION_ID,
                notification,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC,
            )
        } else {
            startForeground(NOTIFICATION_ID, notification)
        }
    }

    private fun isTerminal(progress: ScanProgress): Boolean =
        !progress.isRunning && progress.phase in setOf(
            ScanPhase.COMPLETED,
            ScanPhase.FAILED,
            ScanPhase.CANCELLED,
        )

    private fun prepareForNewScan() {
        synchronized(stopLock) {
            scanEpoch += 1
            stopping = false
            stopped = false
            cancelRequested = false
        }
        cancelPendingFinish()
    }

    private fun cancelPendingFinish() {
        val pending = synchronized(stopLock) {
            val old = finishJob
            finishJob = null
            old
        }
        pending?.cancel()
    }

    private fun finishAfterTerminal(progress: ScanProgress) {
        if (stopped) return
        val epoch = scanEpoch
        cancelPendingFinish()
        updateNotification(
            text = terminalText(progress),
            percent = if (progress.phase == ScanPhase.COMPLETED) 100 else percentFor(progress),
            isPaused = false,
            isRunning = false,
        )
        val delayMs = if (progress.phase == ScanPhase.COMPLETED) 4_000L else 1_200L
        val job = serviceScope.launch {
            delay(delayMs)
            stopNowSafely(expectedEpoch = epoch)
        }
        synchronized(stopLock) {
            if (scanEpoch == epoch && !stopped) {
                finishJob = job
            } else {
                job.cancel()
            }
        }
    }

    private fun stopNowSafely(expectedEpoch: Long? = null) {
        val alreadyStopped = synchronized(stopLock) {
            if (expectedEpoch != null && scanEpoch != expectedEpoch) {
                return@synchronized true
            }
            stopping = true
            val wasStopped = stopped
            stopped = true
            wasStopped
        }
        if (alreadyStopped) return
        runCatching { stopForeground(STOP_FOREGROUND_REMOVE) }
        runCatching { stopSelf() }
    }

    private suspend fun handleControlFailure(
        result: BridgeResult<Unit>,
        fallback: String,
    ) {
        val progress = latestProgress
        if (progress != null && isTerminal(progress)) {
            stopNowSafely()
            return
        }
        if (result is BridgeResult.Failure && result.code == "SCAN_NOT_RUNNING") {
            stopNowSafely()
            return
        }
        if (stopping || stopped) return
        updateNotification(
            text = result.displayMessage() ?: fallback,
            percent = percentFor(progress),
            isPaused = progress?.isPaused == true,
            isRunning = true,
        )
    }

    private fun percentFor(progress: ScanProgress?): Int? {
        if (progress == null) return null
        return when {
            progress.phase == ScanPhase.COMPLETED -> 100
            progress.total > 0 ->
                (progress.completed * 100 / progress.total).coerceIn(0, 100)
            else -> null
        }
    }

    private fun terminalText(progress: ScanProgress): String = when (progress.phase) {
        ScanPhase.COMPLETED -> "本轮优选已完成"
        ScanPhase.FAILED -> progress.message.ifBlank { "扫描失败" }
        ScanPhase.CANCELLED -> progress.message.ifBlank { "扫描已取消" }
        else -> progress.message.ifBlank { "任务已结束" }
    }

    private fun updateNotification(
        text: String,
        percent: Int? = null,
        isPaused: Boolean = false,
        isRunning: Boolean = true,
    ) {
        if (stopped) return
        val manager = getSystemService(NotificationManager::class.java)
        manager.notify(
            NOTIFICATION_ID,
            buildNotification(text, percent, isPaused, isRunning),
        )
    }

    private fun buildNotification(
        text: String,
        percent: Int? = null,
        isPaused: Boolean = false,
        isRunning: Boolean = true,
    ): Notification {
        val openIntent = PendingIntent.getActivity(
            this,
            0,
            Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val toggleAction = if (isPaused) ACTION_RESUME else ACTION_PAUSE
        val toggleLabel = if (isPaused) "继续" else "暂停"
        val toggleIntent = PendingIntent.getService(
            this,
            1,
            Intent(this, ScanForegroundService::class.java).setAction(toggleAction),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val cancelIntent = PendingIntent.getService(
            this,
            2,
            Intent(this, ScanForegroundService::class.java).setAction(ACTION_CANCEL),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )

        val title = "三笠优选 · " + when {
            !isRunning -> "任务已结束"
            isPaused -> "已暂停"
            else -> "正在优选"
        }
        val views = RemoteViews(packageName, R.layout.notification_scan).apply {
            setTextViewText(R.id.notification_title, title)
            setTextViewText(R.id.notification_text, text)
            setTextViewText(
                R.id.notification_percent,
                percent?.let { "$it%" } ?: "--",
            )
            setProgressBar(R.id.notification_progress, 100, percent ?: 0, percent == null)
        }

        val builder = NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle(getString(R.string.scan_notification_title))
            .setContentText(text)
            .setColor(0xFF4E6CE4.toInt())
            .setColorized(false)
            .setCategory(NotificationCompat.CATEGORY_PROGRESS)
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            .setStyle(NotificationCompat.DecoratedCustomViewStyle())
            .setCustomContentView(views)
            .setCustomBigContentView(views)
            .setProgress(100, percent ?: 0, percent == null)
            .setContentIntent(openIntent)
            .setOngoing(isRunning)
            .setOnlyAlertOnce(true)
        if (isRunning) {
            builder.addAction(0, toggleLabel, toggleIntent)
            builder.addAction(0, "取消", cancelIntent)
        }
        return builder.build()
    }

    private fun createNotificationChannel() {
        val manager = getSystemService(NotificationManager::class.java)
        val channel = NotificationChannel(
            CHANNEL_ID,
            getString(R.string.scan_channel_name),
            NotificationManager.IMPORTANCE_LOW,
        ).apply {
            description = getString(R.string.scan_channel_description)
            setShowBadge(false)
        }
        manager.createNotificationChannel(channel)
    }

    companion object {
        const val CHANNEL_ID = "mikasa_scan_progress"
        const val NOTIFICATION_ID = 4103
        const val ACTION_START = "com.mikasa.optimizer.scan.START"
        const val ACTION_PAUSE = "com.mikasa.optimizer.scan.PAUSE"
        const val ACTION_RESUME = "com.mikasa.optimizer.scan.RESUME"
        const val ACTION_CANCEL = "com.mikasa.optimizer.scan.CANCEL"

        fun start(context: Context) {
            val intent = Intent(context, ScanForegroundService::class.java)
                .setAction(ACTION_START)
            ContextCompat.startForegroundService(context, intent)
        }

        fun pause(context: Context) = sendAction(context, ACTION_PAUSE)

        fun resume(context: Context) = sendAction(context, ACTION_RESUME)

        fun cancel(context: Context) = sendAction(context, ACTION_CANCEL)

        private fun sendAction(context: Context, action: String) {
            context.startService(
                Intent(context, ScanForegroundService::class.java).setAction(action),
            )
        }
    }
}
