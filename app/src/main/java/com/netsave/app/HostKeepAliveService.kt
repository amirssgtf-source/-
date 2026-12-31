package com.netsave.app

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.IBinder

class HostKeepAliveService : Service() {
    private var peerServer: LocalPeerServer? = null
    private var discovery: LanDiscovery? = null

    override fun onCreate() {
        super.onCreate()
        createNotificationChannel()
        startForeground(NOTIFICATION_ID, buildNotification())
        try {
            peerServer = LocalPeerServer(applicationContext).also { it.start() }
            discovery = LanDiscovery(applicationContext).also { it.advertise(PORT) }
            isRunning = true
        } catch (error: Exception) {
            isRunning = false
            stopSelf()
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            stopSelf()
            return START_NOT_STICKY
        }
        return START_STICKY
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onTaskRemoved(rootIntent: Intent?) {
        // Keep the LAN host alive when the user dismisses the app from Recents.
        super.onTaskRemoved(rootIntent)
    }

    override fun onDestroy() {
        discovery?.stop()
        discovery = null
        peerServer?.stop()
        peerServer = null
        isRunning = false
        super.onDestroy()
    }

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                CHANNEL_ID,
                "میزبانی NET SAVE",
                NotificationManager.IMPORTANCE_LOW
            ).apply {
                description = "وضعیت سرویس میزبان در شبکه محلی"
                setShowBadge(false)
            }
            getSystemService(NotificationManager::class.java).createNotificationChannel(channel)
        }
    }

    private fun buildNotification(): Notification {
        val builder = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            Notification.Builder(this, CHANNEL_ID)
        } else {
            @Suppress("DEPRECATION")
            Notification.Builder(this)
        }
        return builder
            .setSmallIcon(android.R.drawable.stat_sys_upload_done)
            .setContentTitle("NET SAVE — میزبان فعال است")
            .setContentText("گوشی‌های دیگر می‌توانند به این میزبان متصل شوند.")
            .setOngoing(true)
            .build()
    }

    companion object {
        private const val CHANNEL_ID = "netsave_host_service"
        private const val NOTIFICATION_ID = 8787
        private const val PORT = 8787
        private const val ACTION_START = "com.netsave.app.action.START_HOST"
        private const val ACTION_STOP = "com.netsave.app.action.STOP_HOST"

        @Volatile
        var isRunning: Boolean = false
            private set

        fun start(context: Context) {
            val intent = Intent(context, HostKeepAliveService::class.java).setAction(ACTION_START)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) context.startForegroundService(intent)
            else context.startService(intent)
        }

        fun stop(context: Context) {
            context.startService(Intent(context, HostKeepAliveService::class.java).setAction(ACTION_STOP))
        }
    }
}
