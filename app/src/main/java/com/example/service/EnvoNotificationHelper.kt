package com.example.service

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import com.example.MainActivity
import com.example.R
import com.example.widget.EnvoWidgetProvider
import java.util.concurrent.atomic.AtomicBoolean

object EnvoNotificationHelper {
    const val CHANNEL_SYNC = "envo_sync_channel"
    const val CHANNEL_APPROVALS = "envo_approvals_channel"
    const val CHANNEL_TASKS = "envo_tasks_channel"

    const val NOTIF_ID_SYNC = 1001
    private const val NOTIF_ID_APPROVAL = 2001
    private const val NOTIF_ID_TASK_DONE = 2002

    private val isAppInForeground = AtomicBoolean(true)

    fun setAppForeground(inForeground: Boolean) {
        isAppInForeground.set(inForeground)
    }

    fun isInBackground(): Boolean = !isAppInForeground.get()

    fun ensureChannels(context: Context) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        val nm = context.getSystemService(NotificationManager::class.java) ?: return
        nm.createNotificationChannel(
            NotificationChannel(CHANNEL_SYNC, "Agent Connection", NotificationManager.IMPORTANCE_LOW).apply {
                description = "Live lifecycle progress while an agent turn runs in the background"
            },
        )
        nm.createNotificationChannel(
            NotificationChannel(CHANNEL_APPROVALS, "Approval Requests", NotificationManager.IMPORTANCE_HIGH).apply {
                description = "Alerts when the coding agent needs approval to edit files or run commands"
            },
        )
        nm.createNotificationChannel(
            NotificationChannel(CHANNEL_TASKS, "Task Completion", NotificationManager.IMPORTANCE_HIGH).apply {
                description = "Alerts when a long-running agent plan, coding turn, or build finishes"
            },
        )
    }

    private fun canPostNotifications(context: Context): Boolean {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) ==
                PackageManager.PERMISSION_GRANTED
        } else {
            true
        }
    }

    private fun launchIntent(context: Context, sessionId: String = ""): PendingIntent {
        val intent = Intent(context, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
            if (sessionId.isNotBlank()) {
                putExtra(EnvoWidgetProvider.EXTRA_WIDGET_SESSION_ID, sessionId)
                putExtra(EnvoWidgetProvider.EXTRA_WIDGET_ACTION, EnvoWidgetProvider.ACTION_OPEN_CONSOLE)
            }
        }
        return PendingIntent.getActivity(
            context,
            sessionId.hashCode(),
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
    }

    fun updateOngoingStage(context: Context, stage: String, detail: String, sessionId: String = "") {
        ensureChannels(context)
        if (!canPostNotifications(context)) return
        val notification = NotificationCompat.Builder(context, CHANNEL_SYNC)
            .setSmallIcon(R.mipmap.ic_launcher)
            .setContentTitle("Agentfone · $stage")
            .setContentText(detail.take(120))
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setContentIntent(launchIntent(context, sessionId))
            .build()
        NotificationManagerCompat.from(context).notify(NOTIF_ID_SYNC, notification)
    }

    fun notifyApprovalNeeded(
        context: Context,
        toolName: String,
        risk: String,
        summary: String,
        sessionId: String = "",
    ) {
        ensureChannels(context)
        if (!canPostNotifications(context)) return
        val notification = NotificationCompat.Builder(context, CHANNEL_APPROVALS)
            .setSmallIcon(R.mipmap.ic_launcher)
            .setContentTitle("Approval needed ($risk): $toolName")
            .setContentText(summary.take(140))
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setAutoCancel(true)
            .setContentIntent(launchIntent(context, sessionId))
            .build()
        NotificationManagerCompat.from(context).notify(NOTIF_ID_APPROVAL, notification)
    }

    fun notifyTaskFinished(
        context: Context,
        title: String,
        detail: String,
        sessionId: String = "",
        onlyWhenBackground: Boolean = true,
    ) {
        if (onlyWhenBackground && !isInBackground()) return
        ensureChannels(context)
        if (!canPostNotifications(context)) return
        val notification = NotificationCompat.Builder(context, CHANNEL_TASKS)
            .setSmallIcon(R.mipmap.ic_launcher)
            .setContentTitle(title)
            .setContentText(detail.take(160))
            .setStyle(NotificationCompat.BigTextStyle().bigText(detail.take(300)))
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setAutoCancel(true)
            .setContentIntent(launchIntent(context, sessionId))
            .build()
        NotificationManagerCompat.from(context).notify(NOTIF_ID_TASK_DONE, notification)
    }
}
