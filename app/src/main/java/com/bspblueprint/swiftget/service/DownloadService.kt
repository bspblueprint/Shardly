package com.bspblueprint.swiftget.service

import com.bspblueprint.swiftget.data.Brand

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.net.wifi.WifiManager
import android.os.Build
import android.os.PowerManager
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.lifecycle.LifecycleService
import androidx.lifecycle.lifecycleScope
import com.bspblueprint.swiftget.MainActivity
import com.bspblueprint.swiftget.R
import com.bspblueprint.swiftget.SwiftGetApp
import com.bspblueprint.swiftget.data.Status
import com.bspblueprint.swiftget.ui.Format
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * Keeps downloads going while the app is in the background, with the ongoing notification
 * Android requires for that. Stops itself when nothing is downloading.
 */
class DownloadService : LifecycleService() {
    private var wakeLock: PowerManager.WakeLock? = null
    private var wifiLock: WifiManager.WifiLock? = null
    private var started = false

    override fun onCreate() {
        super.onCreate()
        createChannels(this)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        super.onStartCommand(intent, flags, startId)
        val engine = (application as SwiftGetApp).engine
        if (intent?.action == ACTION_PAUSE_ALL) engine.pauseAll()
        ServiceCompat.startForeground(
            this, NOTIFICATION_ID, build(engine),
            if (Build.VERSION.SDK_INT >= 29) ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC else 0,
        )
        if (!started) {
            started = true
            hold()
            lifecycleScope.launch {
                var idle = 0
                while (true) {
                    delay(1000)
                    if (engine.hasWork()) {
                        idle = 0
                        getSystemService(NotificationManager::class.java)?.notify(NOTIFICATION_ID, build(engine))
                    } else if (++idle >= 2) {
                        ServiceCompat.stopForeground(this@DownloadService, ServiceCompat.STOP_FOREGROUND_REMOVE)
                        stopSelf()
                        break
                    }
                }
            }
        }
        return START_NOT_STICKY
    }

    /** Android 15 stops "data sync" work after 6 hours a day. Pause cleanly instead of crashing. */
    override fun onTimeout(startId: Int, fgsType: Int) {
        (application as SwiftGetApp).engine.pauseForSystem("Android paused this after 6 hours in the background. Tap Resume to carry on.")
        ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    @Suppress("DEPRECATION")
    private fun hold() {
        val pm = getSystemService(PowerManager::class.java)
        wakeLock = pm?.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "${Brand.NAME}:downloads")?.apply {
            setReferenceCounted(false)
            acquire(6 * 60 * 60 * 1000L)
        }
        val wm = applicationContext.getSystemService(WifiManager::class.java)
        val mode = if (Build.VERSION.SDK_INT >= 29) WifiManager.WIFI_MODE_FULL_HIGH_PERF else WifiManager.WIFI_MODE_FULL
        wifiLock = wm?.createWifiLock(mode, "${Brand.NAME}:downloads")?.apply {
            setReferenceCounted(false)
            acquire()
        }
    }

    override fun onDestroy() {
        runCatching { wakeLock?.release() }
        runCatching { wifiLock?.release() }
        super.onDestroy()
    }

    private fun build(engine: com.bspblueprint.swiftget.data.DownloadEngine): Notification {
        val items = engine.store.items.value.filter { it.status == Status.RUNNING }
        val live = engine.live.value
        val speed = items.sumOf { live[it.id]?.speed ?: 0L }
        val size = items.sumOf { it.size.coerceAtLeast(0) }
        val done = items.sumOf { it.downloaded }
        val title = when (items.size) {
            0 -> "Getting ready…"
            1 -> items[0].fileName.ifBlank { "Downloading" }
            else -> "Downloading ${items.size} files"
        }
        val text = buildString {
            if (size > 0) append(Format.bytes(done)).append(" of ").append(Format.bytes(size)).append(" · ")
            append(Format.speed(speed))
        }
        val open = PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
        // A foreground-service intent, so "Pause all" works while the app is in the background.
        val pause = PendingIntent.getForegroundService(this, 1, Intent(this, DownloadService::class.java).setAction(ACTION_PAUSE_ALL), PendingIntent.FLAG_IMMUTABLE)
        return NotificationCompat.Builder(this, CHANNEL_ACTIVE)
            .setSmallIcon(R.drawable.ic_stat_download)
            .setContentTitle(title)
            .setContentText(text)
            .setOnlyAlertOnce(true)
            .setOngoing(true)
            .setSilent(true)
            .setContentIntent(open)
            .setProgress(1000, if (size > 0) (done * 1000 / size).toInt() else 0, size <= 0)
            .addAction(0, "Pause all", pause)
            .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
            .build()
    }

    companion object {
        const val CHANNEL_ACTIVE = "active"
        const val CHANNEL_DONE = "done"
        const val NOTIFICATION_ID = 7
        const val ACTION_PAUSE_ALL = "com.bspblueprint.swiftget.PAUSE_ALL"

        fun createChannels(context: Context) {
            val nm = context.getSystemService(NotificationManager::class.java) ?: return
            nm.createNotificationChannel(NotificationChannel(CHANNEL_ACTIVE, "Downloads in progress", NotificationManager.IMPORTANCE_LOW))
            nm.createNotificationChannel(NotificationChannel(CHANNEL_DONE, "Finished downloads", NotificationManager.IMPORTANCE_DEFAULT))
        }
    }
}
