package com.example.service

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.net.wifi.WifiManager
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import com.example.BoltDmApp
import com.example.MainActivity
import com.example.R
import com.example.engine.Formatters
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

class DownloadService : Service() {
    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var wakeLock: PowerManager.WakeLock? = null
    private var wifiLock: WifiManager.WifiLock? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        ensureChannels(this)
        acquirePerformanceLocks()
    }

    private fun acquirePerformanceLocks() {
        runCatching {
            val pm = getSystemService(Context.POWER_SERVICE) as? PowerManager
            wakeLock = pm?.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "BoltDM:TurboDownload")?.apply {
                setReferenceCounted(false)
                acquire(60 * 60 * 1000L) // Safety timeout 1 hour
            }
        }
        runCatching {
            val wm = applicationContext.getSystemService(Context.WIFI_SERVICE) as? WifiManager
            val mode = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                WifiManager.WIFI_MODE_FULL_LOW_LATENCY
            } else {
                @Suppress("DEPRECATION")
                WifiManager.WIFI_MODE_FULL_HIGH_PERF
            }
            wifiLock = wm?.createWifiLock(mode, "BoltDM:TurboWifi")?.apply {
                setReferenceCounted(false)
                acquire()
            }
        }
    }

    private fun releasePerformanceLocks() {
        runCatching { wakeLock?.takeIf { it.isHeld }?.release() }
        runCatching { wifiLock?.takeIf { it.isHeld }?.release() }
        wakeLock = null
        wifiLock = null
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val app = application as BoltDmApp
        when (intent?.action) {
            ACTION_PAUSE_ALL -> app.coordinator.pauseAll()
            ACTION_RESUME_ALL -> app.coordinator.resumeAll()
            ACTION_STOP -> {
                releasePerformanceLocks()
                stopForeground(STOP_FOREGROUND_REMOVE)
                stopSelf()
                return START_NOT_STICKY
            }
        }

        val initialNotif = buildProgressNotification(0, 0L, 0L, 0, true)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            startForeground(NOTIF_ID_PROGRESS, initialNotif, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
        } else {
            startForeground(NOTIF_ID_PROGRESS, initialNotif)
        }

        monitorLoop(app)
        return START_STICKY
    }

    private fun monitorLoop(app: BoltDmApp) {
        serviceScope.launch {
            var idleTicks = 0
            while (isActive) {
                val items = app.repository.allDownloads.first()
                val active = items.filter { it.isActive }
                if (active.isEmpty()) {
                    idleTicks++
                    if (idleTicks >= 4) {
                        stopForeground(STOP_FOREGROUND_REMOVE)
                        stopSelf()
                        break
                    }
                } else {
                    idleTicks = 0
                    val downSpeed = active.sumOf { it.downloadSpeed }
                    val upSpeed = active.sumOf { it.uploadSpeed }
                    val totalBytes = active.sumOf { it.totalBytes.coerceAtLeast(0L) }
                    val doneBytes = active.sumOf { it.downloadedBytes.coerceAtLeast(0L) }
                    val indeterminate = totalBytes <= 0L
                    val progress = if (totalBytes > 0L) ((doneBytes * 100L) / totalBytes).toInt().coerceIn(0, 100) else 0

                    val nm = getSystemService(NotificationManager::class.java)
                    nm?.notify(
                        NOTIF_ID_PROGRESS,
                        buildProgressNotification(active.size, downSpeed, upSpeed, progress, indeterminate)
                    )
                }
                delay(1000L)
            }
        }
    }

    private fun buildProgressNotification(
        activeCount: Int,
        downSpeed: Long,
        upSpeed: Long,
        progressPercent: Int,
        indeterminate: Boolean
    ): Notification {
        val openIntent = PendingIntent.getActivity(
            this,
            0,
            Intent(this, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
            },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val pauseIntent = PendingIntent.getService(
            this,
            1,
            Intent(this, DownloadService::class.java).apply { action = ACTION_PAUSE_ALL },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val text = buildString {
            append("$activeCount active")
            if (downSpeed > 0L) append(" • ↓ ${Formatters.formatSpeed(downSpeed)}")
            if (upSpeed > 0L) append(" • ↑ ${Formatters.formatSpeed(upSpeed)}")
        }

        return NotificationCompat.Builder(this, CHANNEL_ACTIVE)
            .setSmallIcon(android.R.drawable.stat_sys_download)
            .setContentTitle(getString(R.string.notif_downloading_title))
            .setContentText(text)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setSilent(true)
            .setContentIntent(openIntent)
            .setProgress(100, progressPercent, indeterminate)
            .addAction(0, getString(R.string.notif_action_pause_all), pauseIntent)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .build()
    }

    override fun onDestroy() {
        releasePerformanceLocks()
        serviceScope.cancel()
        super.onDestroy()
    }

    companion object {
        const val CHANNEL_ACTIVE = "boltdm_active"
        const val CHANNEL_COMPLETED = "boltdm_completed"
        private const val NOTIF_ID_PROGRESS = 1001
        private const val ACTION_PAUSE_ALL = "com.example.action.PAUSE_ALL"
        private const val ACTION_RESUME_ALL = "com.example.action.RESUME_ALL"
        private const val ACTION_STOP = "com.example.action.STOP"

        fun start(context: Context) {
            val intent = Intent(context, DownloadService::class.java)
            ContextCompat.startForegroundService(context, intent)
        }

        fun ensureChannels(context: Context) {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                val nm = context.getSystemService(NotificationManager::class.java) ?: return
                val activeChannel = NotificationChannel(
                    CHANNEL_ACTIVE,
                    context.getString(R.string.notif_channel_downloads),
                    NotificationManager.IMPORTANCE_LOW
                ).apply {
                    description = context.getString(R.string.notif_channel_downloads_desc)
                    setShowBadge(false)
                }
                val doneChannel = NotificationChannel(
                    CHANNEL_COMPLETED,
                    context.getString(R.string.notif_channel_completed),
                    NotificationManager.IMPORTANCE_DEFAULT
                ).apply {
                    description = context.getString(R.string.notif_channel_completed_desc)
                }
                nm.createNotificationChannel(activeChannel)
                nm.createNotificationChannel(doneChannel)
            }
        }

        fun notifyCompleted(context: Context, fileName: String) {
            runCatching {
                ensureChannels(context)
                val openIntent = PendingIntent.getActivity(
                    context,
                    fileName.hashCode(),
                    Intent(context, MainActivity::class.java).apply {
                        flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
                    },
                    PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
                )
                val notif = NotificationCompat.Builder(context, CHANNEL_COMPLETED)
                    .setSmallIcon(android.R.drawable.stat_sys_download_done)
                    .setContentTitle("Download complete")
                    .setContentText(fileName)
                    .setAutoCancel(true)
                    .setContentIntent(openIntent)
                    .build()
                val nm = context.getSystemService(NotificationManager::class.java)
                nm?.notify(fileName.hashCode() and 0x7FFF, notif)
            }
        }
    }
}
