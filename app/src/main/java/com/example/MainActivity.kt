package com.example

import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import com.example.service.EnvoNotificationHelper
import com.example.ui.EnvoAppRoot
import com.example.ui.WidgetLaunchRequest
import com.example.ui.theme.EnvoTheme
import com.example.widget.EnvoWidgetProvider
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow

class MainActivity : ComponentActivity() {

    private val _widgetLaunchRequest = MutableStateFlow<WidgetLaunchRequest?>(null)
    private val widgetLaunchRequest = _widgetLaunchRequest.asStateFlow()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT),
        )
        handleIncomingIntent(intent)
        val container = (application as EnvoApplication).container
        setContent {
            EnvoTheme {
                EnvoAppRoot(
                    container = container,
                    widgetLaunchFlow = widgetLaunchRequest,
                    onConsumeWidgetLaunch = { _widgetLaunchRequest.value = null },
                )
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleIncomingIntent(intent)
    }

    override fun onStart() {
        super.onStart()
        EnvoNotificationHelper.setAppForeground(true)
    }

    override fun onStop() {
        super.onStop()
        EnvoNotificationHelper.setAppForeground(false)
    }

    private fun handleIncomingIntent(intent: Intent?) {
        val action = intent?.getStringExtra(EnvoWidgetProvider.EXTRA_WIDGET_ACTION).orEmpty()
        val sessionId = intent?.getStringExtra(EnvoWidgetProvider.EXTRA_WIDGET_SESSION_ID).orEmpty()
        val previewUrl = intent?.getStringExtra(EnvoWidgetProvider.EXTRA_WIDGET_PREVIEW_URL).orEmpty()
        if (action.isNotBlank() || sessionId.isNotBlank()) {
            _widgetLaunchRequest.value = WidgetLaunchRequest(
                action = action.ifBlank { EnvoWidgetProvider.ACTION_OPEN_CONSOLE },
                sessionId = sessionId,
                previewUrl = previewUrl,
            )
            intent?.removeExtra(EnvoWidgetProvider.EXTRA_WIDGET_ACTION)
            intent?.removeExtra(EnvoWidgetProvider.EXTRA_WIDGET_SESSION_ID)
            intent?.removeExtra(EnvoWidgetProvider.EXTRA_WIDGET_PREVIEW_URL)
        }
    }
}
