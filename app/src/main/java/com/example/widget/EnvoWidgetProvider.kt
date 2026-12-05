package com.example.widget

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.Context
import android.content.Intent
import android.view.View
import android.widget.RemoteViews
import com.example.MainActivity
import com.example.R

class EnvoWidgetProvider : AppWidgetProvider() {

    override fun onUpdate(
        context: Context,
        appWidgetManager: AppWidgetManager,
        appWidgetIds: IntArray,
    ) {
        val snapshot = WidgetStateStore.load(context)
        appWidgetIds.forEach { widgetId ->
            updateAppWidget(context, appWidgetManager, widgetId, snapshot)
        }
    }

    companion object {
        const val EXTRA_WIDGET_ACTION = "envo_widget_action"
        const val EXTRA_WIDGET_SESSION_ID = "envo_widget_session_id"
        const val EXTRA_WIDGET_PREVIEW_URL = "envo_widget_preview_url"

        const val ACTION_QUICK_PROMPT = "quick_prompt"
        const val ACTION_VOICE = "voice"
        const val ACTION_OPEN_PREVIEW = "open_preview"
        const val ACTION_OPEN_CONSOLE = "open_console"

        private fun buildLaunchPendingIntent(
            context: Context,
            requestCode: Int,
            actionKey: String,
            sessionId: String,
            previewUrl: String = "",
        ): PendingIntent {
            val intent = Intent(context, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP
                putExtra(EXTRA_WIDGET_ACTION, actionKey)
                if (sessionId.isNotBlank()) putExtra(EXTRA_WIDGET_SESSION_ID, sessionId)
                if (previewUrl.isNotBlank()) putExtra(EXTRA_WIDGET_PREVIEW_URL, previewUrl)
            }
            return PendingIntent.getActivity(
                context,
                requestCode,
                intent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
            )
        }

        fun updateAppWidget(
            context: Context,
            appWidgetManager: AppWidgetManager,
            appWidgetId: Int,
            snapshot: WidgetSnapshot,
        ) {
            val views = RemoteViews(context.packageName, R.layout.widget_envo_status)

            val statusPrefix = when {
                snapshot.isRunning -> "● ${snapshot.lifecycleStage.uppercase()}"
                snapshot.connected -> "● ONLINE"
                else -> "○ STANDBY"
            }
            val statusColor = when {
                snapshot.isRunning -> 0xFF34D399.toInt() // EmeraldBright
                snapshot.connected -> 0xFF38BDF8.toInt() // CyanTertiary
                else -> 0xFF9CA3AF.toInt() // InkMuted
            }
            views.setTextViewText(R.id.widget_status_badge, statusPrefix)
            views.setTextColor(R.id.widget_status_badge, statusColor)
            views.setTextViewText(R.id.widget_model_label, snapshot.modelLabel)
            views.setTextViewText(
                R.id.widget_subtitle,
                snapshot.statusSubtitle.ifBlank { "Ready on your RDP workstation" },
            )

            // Active live preview button when a preview is running
            if (snapshot.activePreviewUrl.isNotBlank()) {
                views.setViewVisibility(R.id.widget_preview_btn, View.VISIBLE)
                val label = snapshot.activePreviewTitle.ifBlank { "Live Preview" }.take(22)
                views.setTextViewText(R.id.widget_preview_btn, "▶ $label")
                views.setOnClickPendingIntent(
                    R.id.widget_preview_btn,
                    buildLaunchPendingIntent(
                        context = context,
                        requestCode = 301,
                        actionKey = ACTION_OPEN_PREVIEW,
                        sessionId = snapshot.sessionId,
                        previewUrl = snapshot.activePreviewUrl,
                    ),
                )
            } else {
                views.setViewVisibility(R.id.widget_preview_btn, View.GONE)
            }

            views.setOnClickPendingIntent(
                R.id.widget_root,
                buildLaunchPendingIntent(context, 300, ACTION_OPEN_CONSOLE, snapshot.sessionId),
            )
            views.setOnClickPendingIntent(
                R.id.widget_prompt_btn,
                buildLaunchPendingIntent(context, 302, ACTION_QUICK_PROMPT, snapshot.sessionId),
            )
            views.setOnClickPendingIntent(
                R.id.widget_voice_btn,
                buildLaunchPendingIntent(context, 303, ACTION_VOICE, snapshot.sessionId),
            )

            appWidgetManager.updateAppWidget(appWidgetId, views)
        }
    }
}
