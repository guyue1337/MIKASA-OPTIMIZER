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
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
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

    override fun onCreate() {
        super.onCreate()
        createNotificationChannel()
        serviceScope.launch {
            bridge.observeScanProgress().collect { progress ->
                val percent = if (progress.total > 0) {
                    (progress.completed * 100 / progress.total).coerceIn(0, 100)
                } else {
                    0
                }
                updateNotification(
                    text = progress.message.ifBlank { "正在准备测速任务" },
                    percent = percent,
                )
                if (progress.phase == ScanPhase.COMPLETED && !progress.isRunning) {
                    updateNotification("本轮优选已完成", 100)
                    delay(4_000)
                    stopForeground(STOP_FOREGROUND_REMOVE)
                    stopSelf()
                }
            }
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_START -> startAsForeground(getString(R.string.scan_notification_waiting))
            ACTION_PAUSE -> {
                serviceScope.launch { bridge.pauseScan() }
                updateNotification("已请求暂停")
            }
            ACTION_RESUME -> {
                serviceScope.launch { bridge.resumeScan() }
                updateNotification("已请求继续")
            }
            ACTION_CANCEL -> {
                serviceScope.launch { bridge.cancelScan() }
                stopForeground(STOP_FOREGROUND_REMOVE)
                stopSelf()
            }
            else -> startAsForeground(getString(R.string.scan_notification_waiting))
        }
        return START_NOT_STICKY
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onDestroy() {
        serviceScope.cancel()
        super.onDestroy()
    }

    private fun startAsForeground(text: String) {
        val notification = buildNotification(text)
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

    private fun updateNotification(text: String, percent: Int? = null) {
        val manager = getSystemService(NotificationManager::class.java)
        manager.notify(NOTIFICATION_ID, buildNotification(text, percent))
    }

    private fun buildNotification(text: String, percent: Int? = null): Notification {
        val openIntent = PendingIntent.getActivity(
            this,
            0,
            Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val pauseIntent = PendingIntent.getService(
            this,
            1,
            Intent(this, ScanForegroundService::class.java).setAction(ACTION_PAUSE),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val cancelIntent = PendingIntent.getService(
            this,
            2,
            Intent(this, ScanForegroundService::class.java).setAction(ACTION_CANCEL),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )

        val views = RemoteViews(packageName, R.layout.notification_scan).apply {
            setTextViewText(R.id.notification_title, "三笠优选 · 正在优选")
            setTextViewText(R.id.notification_text, text)
            setTextViewText(
                R.id.notification_percent,
                percent?.let { "$it%" } ?: "--",
            )
            setProgressBar(R.id.notification_progress, 100, percent ?: 0, percent == null)
        }

        return NotificationCompat.Builder(this, CHANNEL_ID)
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
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .addAction(0, "暂停", pauseIntent)
            .addAction(0, "取消", cancelIntent)
            .build()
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
