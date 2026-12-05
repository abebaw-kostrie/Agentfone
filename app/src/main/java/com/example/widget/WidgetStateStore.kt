package com.example.widget

import android.appwidget.AppWidgetManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent

data class WidgetSnapshot(
    val connected: Boolean = false,
    val isRunning: Boolean = false,
    val lifecycleStage: String = "Idle",
    val statusSubtitle: String = "Tap to open Agentfone",
    val modelLabel: String = "Agentfone Flash",
    val activePreviewTitle: String = "",
    val activePreviewUrl: String = "",
    val sessionId: String = "",
    val updatedAtMs: Long = 0L,
)

object WidgetStateStore {
    private const val PREFS_NAME = "envo_widget_state"
    private const val KEY_CONNECTED = "connected"
    private const val KEY_RUNNING = "running"
    private const val KEY_STAGE = "stage"
    private const val KEY_SUBTITLE = "subtitle"
    private const val KEY_MODEL = "model"
    private const val KEY_PREVIEW_TITLE = "preview_title"
    private const val KEY_PREVIEW_URL = "preview_url"
    private const val KEY_SESSION_ID = "session_id"
    private const val KEY_UPDATED_AT = "updated_at"

    fun load(context: Context): WidgetSnapshot {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        return WidgetSnapshot(
            connected = prefs.getBoolean(KEY_CONNECTED, false),
            isRunning = prefs.getBoolean(KEY_RUNNING, false),
            lifecycleStage = prefs.getString(KEY_STAGE, "Idle") ?: "Idle",
            statusSubtitle = prefs.getString(KEY_SUBTITLE, "Ready for your next prompt") ?: "Ready for your next prompt",
            modelLabel = prefs.getString(KEY_MODEL, "Agentfone Flash") ?: "Agentfone Flash",
            activePreviewTitle = prefs.getString(KEY_PREVIEW_TITLE, "") ?: "",
            activePreviewUrl = prefs.getString(KEY_PREVIEW_URL, "") ?: "",
            sessionId = prefs.getString(KEY_SESSION_ID, "") ?: "",
            updatedAtMs = prefs.getLong(KEY_UPDATED_AT, 0L),
        )
    }

    fun saveAndRefresh(context: Context, snapshot: WidgetSnapshot) {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        prefs.edit()
            .putBoolean(KEY_CONNECTED, snapshot.connected)
            .putBoolean(KEY_RUNNING, snapshot.isRunning)
            .putString(KEY_STAGE, snapshot.lifecycleStage)
            .putString(KEY_SUBTITLE, snapshot.statusSubtitle)
            .putString(KEY_MODEL, snapshot.modelLabel)
            .putString(KEY_PREVIEW_TITLE, snapshot.activePreviewTitle)
            .putString(KEY_PREVIEW_URL, snapshot.activePreviewUrl)
            .putString(KEY_SESSION_ID, snapshot.sessionId)
            .putLong(KEY_UPDATED_AT, System.currentTimeMillis())
            .apply()
        requestWidgetUpdate(context)
    }

    fun requestWidgetUpdate(context: Context) {
        runCatching {
            val manager = AppWidgetManager.getInstance(context)
            val component = ComponentName(context, EnvoWidgetProvider::class.java)
            val ids = manager.getAppWidgetIds(component)
            if (ids.isNotEmpty()) {
                val intent = Intent(context, EnvoWidgetProvider::class.java).apply {
                    action = AppWidgetManager.ACTION_APPWIDGET_UPDATE
                    putExtra(AppWidgetManager.EXTRA_APPWIDGET_IDS, ids)
                }
                context.sendBroadcast(intent)
            }
        }
    }
}
