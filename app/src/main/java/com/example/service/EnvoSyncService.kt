package com.example.service

import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat
import com.example.R

/**
 * Play-compliant dataSync foreground service keeping active RDP coding turns observable
 * when the phone is locked or app is backgrounded.
 */
class EnvoSyncService : Service() {

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            stopForeground(STOP_FOREGROUND_REMOVE)
            stopSelf()
            return START_NOT_STICKY
        }

        val sessionTitle = intent?.getStringExtra(EXTRA_SESSION_TITLE) ?: "Active coding session"
        EnvoNotificationHelper.ensureChannels(this)
        val notification = NotificationCompat.Builder(this, EnvoNotificationHelper.CHANNEL_SYNC)
            .setSmallIcon(R.mipmap.ic_launcher)
            .setContentTitle("Agentfone Active")
            .setContentText(sessionTitle)
            .setOngoing(true)
            .build()

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            startForeground(
                EnvoNotificationHelper.NOTIF_ID_SYNC,
                notification,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC,
            )
        } else {
            startForeground(EnvoNotificationHelper.NOTIF_ID_SYNC, notification)
        }
        return START_NOT_STICKY
    }

    companion object {
        const val ACTION_START = "com.example.action.START_SYNC"
        const val ACTION_STOP = "com.example.action.STOP_SYNC"
        const val EXTRA_SESSION_TITLE = "session_title"

        fun start(context: Context, sessionTitle: String) {
            val intent = Intent(context, EnvoSyncService::class.java).apply {
                action = ACTION_START
                putExtra(EXTRA_SESSION_TITLE, sessionTitle)
            }
            try {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                    context.startForegroundService(intent)
                } else {
                    context.startService(intent)
                }
            } catch (_: Throwable) {
                // Gracefully ignore if OS restricts FGS launch in background
            }
        }

        fun stop(context: Context) {
            val intent = Intent(context, EnvoSyncService::class.java).apply {
                action = ACTION_STOP
            }
            try {
                context.startService(intent)
            } catch (_: Throwable) {
            }
        }
    }
}
