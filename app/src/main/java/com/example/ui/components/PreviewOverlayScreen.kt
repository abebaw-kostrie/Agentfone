package com.example.ui.components

import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.webkit.ConsoleMessage
import android.webkit.CookieManager
import android.webkit.WebChromeClient
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.ArrowForward
import androidx.compose.material.icons.filled.BugReport
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.DesktopWindows
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.material.icons.filled.Language
import androidx.compose.material.icons.filled.OpenInBrowser
import androidx.compose.material.icons.filled.PhoneAndroid
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Send
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import com.example.data.remote.DetectedPortDto
import com.example.data.remote.PreviewItemDto
import com.example.ui.theme.AmberBright
import com.example.ui.theme.ChatGptOnPrimary
import com.example.ui.theme.ChatGptPrimary
import com.example.ui.theme.ChatGptSecondarySurface
import com.example.ui.theme.CrimsonContainer
import com.example.ui.theme.CrimsonError
import com.example.ui.theme.CyanContainer
import com.example.ui.theme.CyanTertiary
import com.example.ui.theme.EmeraldBright
import com.example.ui.theme.EmeraldContainer
import com.example.ui.theme.InkMuted
import com.example.ui.theme.InkPrimary
import com.example.ui.theme.InkSecondary
import com.example.ui.theme.JetBrainsMonoFontFamily
import com.example.ui.theme.ObsidianBorder
import com.example.ui.theme.ObsidianCanvas
import com.example.ui.theme.ObsidianSurface
import com.example.ui.theme.ObsidianSurfaceElevated

fun openUrlInExternalBrowser(context: Context, url: String) {
    if (url.isBlank()) return
    runCatching {
        val intent = Intent(Intent.ACTION_VIEW, Uri.parse(url))
        context.startActivity(intent)
    }.onFailure {
        Toast.makeText(context, "Unable to open browser for preview URL.", Toast.LENGTH_SHORT).show()
    }
}

private data class PreviewConsoleEntry(
    val level: String,
    val message: String,
    val source: String,
)

/**
 * Full-screen Built-in Live Website & Web App Preview screen supporting Node.js, Express,
 * React/Vite, Next.js, Python (Flask/FastAPI/Django/Streamlit), and static HTML projects.
 * Includes Mobile/Desktop viewport toggle, live JS console capture ("Fix in Chat"),
 * running-port scanner, and one-tap "Open in Browser".
 */
@SuppressLint("SetJavaScriptEnabled")
@Composable
fun PreviewOverlayScreen(
    activePreview: PreviewItemDto?,
    activePreviewUrl: String?,
    previews: List<PreviewItemDto>,
    detectedPorts: List<DetectedPortDto>,
    staticPreviewEntry: String,
    isLoading: Boolean,
    errorMessage: String?,
    onSelectPreview: (PreviewItemDto) -> Unit,
    onLaunchPort: (Int, String?) -> Unit,
    onLaunchStatic: (String, String?) -> Unit,
    onRefreshScan: () -> Unit,
    onSendErrorToEnvo: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    val context = LocalContext.current
    val haptics = LocalHapticFeedback.current

    var isDesktopMode by remember { mutableStateOf(false) }
    var showTargetMenu by remember { mutableStateOf(false) }
    var showConsoleDrawer by remember { mutableStateOf(false) }
    var showLauncherView by remember(activePreviewUrl) { mutableStateOf(activePreviewUrl.isNullOrBlank()) }
    var customPortInput by remember { mutableStateOf("") }
    var loadProgress by remember { mutableIntStateOf(0) }
    var currentPageUrl by remember(activePreviewUrl) { mutableStateOf(activePreviewUrl.orEmpty()) }
    var webViewRef by remember { mutableStateOf<WebView?>(null) }
    var canGoBack by remember { mutableStateOf(false) }
    var canGoForward by remember { mutableStateOf(false) }
    val consoleLogs = remember(activePreviewUrl) { mutableStateListOf<PreviewConsoleEntry>() }

    BackHandler {
        if (showConsoleDrawer) {
            showConsoleDrawer = false
        } else if (!showLauncherView && webViewRef?.canGoBack() == true) {
            webViewRef?.goBack()
        } else {
            onDismiss()
        }
    }

    DisposableEffect(Unit) {
        onDispose {
            webViewRef?.stopLoading()
            webViewRef?.destroy()
            webViewRef = null
        }
    }

    val errorLogsCount = consoleLogs.count { it.level == "ERROR" }

    Surface(
        modifier = Modifier
            .fillMaxSize()
            .testTag("live_preview_overlay_screen"),
        color = ObsidianCanvas,
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .statusBarsPadding()
                .navigationBarsPadding(),
        ) {
            // 1. Sleek Top Studio Preview Bar
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(ObsidianSurface)
                    .padding(horizontal = 8.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                IconButton(
                    onClick = onDismiss,
                    modifier = Modifier.testTag("preview_close_button"),
                ) {
                    Icon(
                        imageVector = Icons.Filled.Close,
                        contentDescription = "Close live preview",
                        tint = InkPrimary,
                    )
                }

                // Target / Server Switcher pill
                Box(modifier = Modifier.weight(1f)) {
                    Surface(
                        shape = RoundedCornerShape(12.dp),
                        color = ObsidianSurfaceElevated,
                        border = BorderStroke(1.dp, ObsidianBorder),
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(12.dp))
                            .clickable {
                                showTargetMenu = true
                                onRefreshScan()
                            }
                            .testTag("preview_target_switcher"),
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(7.dp)
                                    .clip(CircleShape)
                                    .background(if (activePreview != null && !showLauncherView) EmeraldBright else InkMuted),
                            )
                            Text(
                                text = when {
                                    showLauncherView -> "Choose Preview Target"
                                    activePreview != null -> activePreview.title.ifBlank { "Port :${activePreview.port}" }
                                    else -> "Live Preview"
                                },
                                style = MaterialTheme.typography.labelLarge,
                                fontWeight = FontWeight.SemiBold,
                                color = InkPrimary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f),
                            )
                            Icon(
                                imageVector = Icons.Filled.ExpandMore,
                                contentDescription = "Switch preview server",
                                tint = InkSecondary,
                                modifier = Modifier.size(16.dp),
                            )
                        }
                    }

                    DropdownMenu(
                        expanded = showTargetMenu,
                        onDismissRequest = { showTargetMenu = false },
                        containerColor = ObsidianSurfaceElevated,
                    ) {
                        DropdownMenuItem(
                            text = { Text("All Targets & Custom Port…", color = CyanTertiary, fontWeight = FontWeight.SemiBold) },
                            leadingIcon = { Icon(Icons.Filled.Language, null, tint = CyanTertiary, modifier = Modifier.size(18.dp)) },
                            onClick = {
                                showTargetMenu = false
                                showLauncherView = true
                                onRefreshScan()
                            },
                        )
                        if (staticPreviewEntry.isNotBlank()) {
                            DropdownMenuItem(
                                text = { Text("Static Workspace ($staticPreviewEntry)", color = InkPrimary) },
                                leadingIcon = { Icon(Icons.Filled.FolderOpen, null, tint = EmeraldBright, modifier = Modifier.size(18.dp)) },
                                onClick = {
                                    showTargetMenu = false
                                    showLauncherView = false
                                    onLaunchStatic(".", "Static · $staticPreviewEntry")
                                },
                            )
                        }
                        previews.forEach { item ->
                            DropdownMenuItem(
                                text = {
                                    Text(
                                        text = "${item.title} (${if (item.kind == "static") "static" else ":${item.port}"})",
                                        color = if (item.previewId == activePreview?.previewId) EmeraldBright else InkPrimary,
                                    )
                                },
                                onClick = {
                                    showTargetMenu = false
                                    showLauncherView = false
                                    onSelectPreview(item)
                                },
                            )
                        }
                        detectedPorts.filter { dp -> previews.none { it.kind == "port" && it.port == dp.port } }.forEach { dp ->
                            DropdownMenuItem(
                                text = { Text("Port :${dp.port} — ${dp.label}", color = InkSecondary) },
                                onClick = {
                                    showTargetMenu = false
                                    showLauncherView = false
                                    onLaunchPort(dp.port, dp.label)
                                },
                            )
                        }
                    }
                }

                // Mobile / Desktop Viewport Toggle
                IconButton(
                    onClick = {
                        haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                        isDesktopMode = !isDesktopMode
                        webViewRef?.let { wv ->
                            applyViewportMode(wv, isDesktopMode)
                            wv.reload()
                        }
                    },
                    modifier = Modifier.testTag("preview_viewport_toggle"),
                ) {
                    Icon(
                        imageVector = if (isDesktopMode) Icons.Filled.DesktopWindows else Icons.Filled.PhoneAndroid,
                        contentDescription = if (isDesktopMode) "Switch to mobile view" else "Switch to desktop view",
                        tint = if (isDesktopMode) CyanTertiary else InkPrimary,
                    )
                }

                // Reload
                IconButton(
                    onClick = {
                        haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                        if (showLauncherView) onRefreshScan() else webViewRef?.reload()
                    },
                    modifier = Modifier.testTag("preview_reload_button"),
                ) {
                    Icon(
                        imageVector = Icons.Filled.Refresh,
                        contentDescription = "Reload preview",
                        tint = InkPrimary,
                    )
                }

                // Open in External Browser (Chrome)
                IconButton(
                    onClick = {
                        val url = currentPageUrl.ifBlank { activePreviewUrl.orEmpty() }
                        if (url.isNotBlank()) {
                            haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                            openUrlInExternalBrowser(context, url)
                        }
                    },
                    enabled = !activePreviewUrl.isNullOrBlank(),
                    modifier = Modifier.testTag("preview_open_external_browser_button"),
                ) {
                    Icon(
                        imageVector = Icons.Filled.OpenInBrowser,
                        contentDescription = "Open in phone browser",
                        tint = if (!activePreviewUrl.isNullOrBlank()) EmeraldBright else InkMuted,
                    )
                }
            }

            // Slim secondary navigation + console strip when viewing a live preview
            if (!showLauncherView && !activePreviewUrl.isNullOrBlank()) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(ObsidianCanvas)
                        .padding(horizontal = 10.dp, vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    IconButton(
                        onClick = { webViewRef?.goBack() },
                        enabled = canGoBack,
                        modifier = Modifier.size(32.dp),
                    ) {
                        Icon(
                            Icons.AutoMirrored.Filled.ArrowBack,
                            contentDescription = "Back",
                            tint = if (canGoBack) InkPrimary else InkMuted.copy(alpha = 0.4f),
                            modifier = Modifier.size(17.dp),
                        )
                    }
                    IconButton(
                        onClick = { webViewRef?.goForward() },
                        enabled = canGoForward,
                        modifier = Modifier.size(32.dp),
                    ) {
                        Icon(
                            Icons.AutoMirrored.Filled.ArrowForward,
                            contentDescription = "Forward",
                            tint = if (canGoForward) InkPrimary else InkMuted.copy(alpha = 0.4f),
                            modifier = Modifier.size(17.dp),
                        )
                    }

                    Text(
                        text = buildString {
                            append(if (isDesktopMode) "DESKTOP" else "MOBILE")
                            activePreview?.let {
                                append(" · ")
                                append(if (it.kind == "static") "STATIC" else "127.0.0.1:${it.port}")
                            }
                        },
                        fontFamily = JetBrainsMonoFontFamily,
                        fontSize = 10.5.sp,
                        color = InkMuted,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f),
                    )

                    // Console errors pill
                    Surface(
                        shape = RoundedCornerShape(999.dp),
                        color = if (errorLogsCount > 0) CrimsonContainer else ObsidianSurface,
                        border = BorderStroke(
                            1.dp,
                            if (errorLogsCount > 0) CrimsonError.copy(alpha = 0.55f) else ObsidianBorder,
                        ),
                        modifier = Modifier
                            .clip(RoundedCornerShape(999.dp))
                            .clickable { showConsoleDrawer = !showConsoleDrawer }
                            .testTag("preview_console_toggle"),
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 9.dp, vertical = 4.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(4.dp),
                        ) {
                            Icon(
                                imageVector = Icons.Filled.BugReport,
                                contentDescription = "Toggle preview console",
                                tint = if (errorLogsCount > 0) CrimsonError else InkSecondary,
                                modifier = Modifier.size(13.dp),
                            )
                            Text(
                                text = if (errorLogsCount > 0) "$errorLogsCount err" else "Console",
                                fontFamily = JetBrainsMonoFontFamily,
                                fontSize = 10.5.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = if (errorLogsCount > 0) CrimsonError else InkSecondary,
                            )
                        }
                    }
                }
            }

            if (isLoading || (loadProgress in 1..99 && !showLauncherView)) {
                LinearProgressIndicator(
                    progress = { if (isLoading) 0.35f else loadProgress / 100f },
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(2.5.dp),
                    color = EmeraldBright,
                    trackColor = ObsidianSurface,
                )
            } else {
                HorizontalDivider(color = ObsidianBorder)
            }

            if (!errorMessage.isNullOrBlank()) {
                Surface(
                    color = CrimsonContainer,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text(
                        text = errorMessage,
                        style = MaterialTheme.typography.labelMedium,
                        color = CrimsonError,
                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp),
                    )
                }
            }

            // 2. Main Body: Either Target Launcher Hub OR Live Android WebView
            if (showLauncherView || activePreviewUrl.isNullOrBlank()) {
                PreviewTargetLauncher(
                    previews = previews,
                    detectedPorts = detectedPorts,
                    staticPreviewEntry = staticPreviewEntry,
                    isLoading = isLoading,
                    customPortInput = customPortInput,
                    onCustomPortChange = { customPortInput = it.filter { ch -> ch.isDigit() }.take(5) },
                    onLaunchPort = { port, title ->
                        showLauncherView = false
                        onLaunchPort(port, title)
                    },
                    onLaunchStatic = { path, title ->
                        showLauncherView = false
                        onLaunchStatic(path, title)
                    },
                    onSelectPreview = { item ->
                        showLauncherView = false
                        onSelectPreview(item)
                    },
                    onRefreshScan = onRefreshScan,
                    modifier = Modifier.weight(1f),
                )
            } else {
                Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
                    AndroidView(
                        modifier = Modifier
                            .fillMaxSize()
                            .testTag("preview_webview"),
                        factory = { ctx ->
                            WebView(ctx).apply {
                                setBackgroundColor(android.graphics.Color.parseColor("#0D1015"))
                                CookieManager.getInstance().setAcceptCookie(true)
                                CookieManager.getInstance().setAcceptThirdPartyCookies(this, true)
                                settings.javaScriptEnabled = true
                                settings.domStorageEnabled = true
                                settings.databaseEnabled = true
                                settings.mixedContentMode = WebSettings.MIXED_CONTENT_COMPATIBILITY_MODE
                                settings.builtInZoomControls = true
                                settings.displayZoomControls = false
                                settings.cacheMode = WebSettings.LOAD_NO_CACHE
                                applyViewportMode(this, isDesktopMode)

                                webViewClient = object : WebViewClient() {
                                    override fun shouldOverrideUrlLoading(
                                        view: WebView?,
                                        request: WebResourceRequest?,
                                    ): Boolean {
                                        val target = request?.url?.toString().orEmpty()
                                        if (target.startsWith("http://") || target.startsWith("https://")) {
                                            currentPageUrl = target
                                            return false
                                        }
                                        return true
                                    }

                                    override fun onPageFinished(view: WebView?, url: String?) {
                                        canGoBack = view?.canGoBack() == true
                                        canGoForward = view?.canGoForward() == true
                                        if (!url.isNullOrBlank()) currentPageUrl = url
                                    }

                                    override fun onReceivedError(
                                        view: WebView?,
                                        request: WebResourceRequest?,
                                        error: WebResourceError?,
                                    ) {
                                        if (request?.isForMainFrame == true) {
                                            consoleLogs.add(
                                                PreviewConsoleEntry(
                                                    level = "ERROR",
                                                    message = "Page load error (${error?.errorCode}): ${error?.description}",
                                                    source = request.url?.toString().orEmpty(),
                                                ),
                                            )
                                        }
                                    }
                                }

                                webChromeClient = object : WebChromeClient() {
                                    override fun onProgressChanged(view: WebView?, newProgress: Int) {
                                        loadProgress = newProgress
                                    }

                                    override fun onConsoleMessage(cm: ConsoleMessage?): Boolean {
                                        if (cm != null) {
                                            val lvl = when (cm.messageLevel()) {
                                                ConsoleMessage.MessageLevel.ERROR -> "ERROR"
                                                ConsoleMessage.MessageLevel.WARNING -> "WARN"
                                                else -> "LOG"
                                            }
                                            if (consoleLogs.size > 80) consoleLogs.removeAt(0)
                                            consoleLogs.add(
                                                PreviewConsoleEntry(
                                                    level = lvl,
                                                    message = cm.message().orEmpty(),
                                                    source = "${cm.sourceId().substringAfterLast('/')}:${cm.lineNumber()}",
                                                ),
                                            )
                                        }
                                        return true
                                    }
                                }
                                webViewRef = this
                                loadUrl(activePreviewUrl)
                            }
                        },
                        update = { webView ->
                            webViewRef = webView
                            if (webView.tag != activePreviewUrl) {
                                webView.tag = activePreviewUrl
                                webView.loadUrl(activePreviewUrl)
                            }
                        },
                    )
                }

                // Expandable Browser Console & One-Tap "Fix in Chat" Drawer
                AnimatedVisibility(visible = showConsoleDrawer) {
                    Surface(
                        color = ObsidianSurface,
                        border = BorderStroke(1.dp, ObsidianBorder),
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 120.dp, max = 260.dp),
                    ) {
                        Column(modifier = Modifier.fillMaxWidth()) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .background(ObsidianSurfaceElevated)
                                    .padding(horizontal = 12.dp, vertical = 8.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween,
                            ) {
                                Text(
                                    text = "BROWSER CONSOLE (${consoleLogs.size})",
                                    fontFamily = JetBrainsMonoFontFamily,
                                    fontSize = 10.5.sp,
                                    fontWeight = FontWeight.Bold,
                                    color = InkSecondary,
                                )
                                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    if (errorLogsCount > 0) {
                                        Surface(
                                            shape = RoundedCornerShape(8.dp),
                                            color = ChatGptPrimary,
                                            modifier = Modifier
                                                .clip(RoundedCornerShape(8.dp))
                                                .clickable {
                                                    val combined = consoleLogs
                                                        .filter { it.level == "ERROR" }
                                                        .takeLast(6)
                                                        .joinToString("\n") { "[${it.source}] ${it.message}" }
                                                    onSendErrorToEnvo(combined)
                                                }
                                                .testTag("preview_fix_error_in_chat"),
                                        ) {
                                            Row(
                                                modifier = Modifier.padding(horizontal = 9.dp, vertical = 5.dp),
                                                verticalAlignment = Alignment.CenterVertically,
                                                horizontalArrangement = Arrangement.spacedBy(4.dp),
                                            ) {
                                                Icon(Icons.Filled.Send, null, tint = ChatGptOnPrimary, modifier = Modifier.size(12.dp))
                                                Text(
                                                    text = "Fix in Chat",
                                                    style = MaterialTheme.typography.labelSmall,
                                                    fontWeight = FontWeight.SemiBold,
                                                    color = ChatGptOnPrimary,
                                                )
                                            }
                                        }
                                    }
                                    Text(
                                        text = "Clear",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = InkMuted,
                                        modifier = Modifier
                                            .clickable { consoleLogs.clear() }
                                            .padding(4.dp),
                                    )
                                }
                            }

                            if (consoleLogs.isEmpty()) {
                                Box(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(20.dp),
                                    contentAlignment = Alignment.Center,
                                ) {
                                    Text(
                                        text = "No console logs or errors yet.",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = InkMuted,
                                    )
                                }
                            } else {
                                LazyColumn(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(horizontal = 10.dp, vertical = 6.dp),
                                    verticalArrangement = Arrangement.spacedBy(4.dp),
                                ) {
                                    items(consoleLogs) { entry ->
                                        val color = when (entry.level) {
                                            "ERROR" -> CrimsonError
                                            "WARN" -> AmberBright
                                            else -> InkSecondary
                                        }
                                        Text(
                                            text = "[${entry.level}] ${entry.message} (${entry.source})",
                                            fontFamily = JetBrainsMonoFontFamily,
                                            fontSize = 11.sp,
                                            lineHeight = 15.sp,
                                            color = color,
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

private fun applyViewportMode(webView: WebView, desktop: Boolean) {
    val s = webView.settings
    if (desktop) {
        s.useWideViewPort = true
        s.loadWithOverviewMode = true
        s.userAgentString =
            "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36"
    } else {
        s.useWideViewPort = true
        s.loadWithOverviewMode = false
        s.userAgentString = WebSettings.getDefaultUserAgent(webView.context)
    }
}

@Composable
private fun PreviewTargetLauncher(
    previews: List<PreviewItemDto>,
    detectedPorts: List<DetectedPortDto>,
    staticPreviewEntry: String,
    isLoading: Boolean,
    customPortInput: String,
    onCustomPortChange: (String) -> Unit,
    onLaunchPort: (Int, String?) -> Unit,
    onLaunchStatic: (String, String?) -> Unit,
    onSelectPreview: (PreviewItemDto) -> Unit,
    onRefreshScan: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier
            .fillMaxWidth()
            .verticalScroll(rememberScrollState())
            .padding(18.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(
                text = "Universal Live Preview",
                style = MaterialTheme.typography.headlineSmall,
                fontWeight = FontWeight.Bold,
                color = InkPrimary,
            )
            Text(
                text = "Preview Node.js, React, Vite, Next.js, Flask, FastAPI, Streamlit, or static HTML projects running on your RDP over Tailscale.",
                style = MaterialTheme.typography.bodyMedium,
                color = InkSecondary,
            )
        }

        // Static Workspace One-Tap Card
        Surface(
            shape = RoundedCornerShape(16.dp),
            color = ObsidianSurface,
            border = BorderStroke(1.dp, EmeraldBright.copy(alpha = 0.4f)),
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(16.dp))
                .clickable {
                    val label = if (staticPreviewEntry.isNotBlank()) "Static · $staticPreviewEntry" else "Static Workspace"
                    onLaunchStatic(".", label)
                }
                .testTag("launch_static_workspace_preview"),
        ) {
            Row(
                modifier = Modifier.padding(14.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Box(
                    modifier = Modifier
                        .size(42.dp)
                        .background(EmeraldContainer, RoundedCornerShape(12.dp)),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(Icons.Filled.FolderOpen, null, tint = EmeraldBright, modifier = Modifier.size(22.dp))
                }
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "Serve Workspace Static Site",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold,
                        color = InkPrimary,
                    )
                    Text(
                        text = if (staticPreviewEntry.isNotBlank()) {
                            "Detected $staticPreviewEntry — starts instantly"
                        } else {
                            "Serves HTML/CSS/JS files from this session folder"
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = InkSecondary,
                    )
                }
                Icon(Icons.Filled.PlayArrow, contentDescription = "Launch static preview", tint = EmeraldBright)
            }
        }

        // Detected Running Local Dev Servers
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = "DETECTED RUNNING SERVERS",
                fontFamily = JetBrainsMonoFontFamily,
                fontSize = 11.sp,
                fontWeight = FontWeight.Bold,
                color = InkMuted,
            )
            if (isLoading) {
                CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp, color = CyanTertiary)
            } else {
                Text(
                    text = "Scan Ports",
                    style = MaterialTheme.typography.labelMedium,
                    color = CyanTertiary,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier
                        .clip(RoundedCornerShape(6.dp))
                        .clickable(onClick = onRefreshScan)
                        .padding(horizontal = 6.dp, vertical = 4.dp),
                )
            }
        }

        if (previews.isEmpty() && detectedPorts.isEmpty()) {
            Surface(
                shape = RoundedCornerShape(14.dp),
                color = ObsidianSurface,
                border = BorderStroke(1.dp, ObsidianBorder),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Text(
                    text = "No running dev servers detected on common ports (3000, 5173, 8000, 8080…) yet. Ask Agentfone to start your Node.js/Python app, or enter a custom port below.",
                    style = MaterialTheme.typography.bodySmall,
                    color = InkSecondary,
                    modifier = Modifier.padding(14.dp),
                )
            }
        } else {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                previews.forEach { item ->
                    Surface(
                        shape = RoundedCornerShape(14.dp),
                        color = ObsidianSurface,
                        border = BorderStroke(1.dp, EmeraldBright.copy(alpha = 0.35f)),
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(14.dp))
                            .clickable { onSelectPreview(item) },
                    ) {
                        Row(
                            modifier = Modifier.padding(14.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(9.dp)
                                    .clip(CircleShape)
                                    .background(EmeraldBright),
                            )
                            Column(modifier = Modifier.weight(1f)) {
                                Text(item.title, style = MaterialTheme.typography.titleSmall, color = InkPrimary)
                                Text(
                                    text = if (item.kind == "static") "Active static preview" else "Active proxy · 127.0.0.1:${item.port}",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = EmeraldBright,
                                )
                            }
                            Icon(Icons.Filled.PlayArrow, null, tint = EmeraldBright)
                        }
                    }
                }

                detectedPorts
                    .filter { dp -> previews.none { it.kind == "port" && it.port == dp.port } }
                    .forEach { dp ->
                        Surface(
                            shape = RoundedCornerShape(14.dp),
                            color = ObsidianSurface,
                            border = BorderStroke(1.dp, ObsidianBorder),
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(14.dp))
                                .clickable { onLaunchPort(dp.port, dp.label) },
                        ) {
                            Row(
                                modifier = Modifier.padding(14.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(10.dp),
                            ) {
                                Box(
                                    modifier = Modifier
                                        .size(34.dp)
                                        .background(CyanContainer, RoundedCornerShape(10.dp)),
                                    contentAlignment = Alignment.Center,
                                ) {
                                    Text(
                                        text = ":${dp.port}",
                                        fontFamily = JetBrainsMonoFontFamily,
                                        fontSize = 10.sp,
                                        fontWeight = FontWeight.Bold,
                                        color = CyanTertiary,
                                    )
                                }
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(dp.label.ifBlank { "Local Server" }, style = MaterialTheme.typography.titleSmall, color = InkPrimary)
                                    Text("Listening on 127.0.0.1:${dp.port}", style = MaterialTheme.typography.labelSmall, color = InkSecondary)
                                }
                                Icon(Icons.Filled.PlayArrow, null, tint = CyanTertiary)
                            }
                        }
                    }
            }
        }

        // Custom Port Connection Input
        Text(
            text = "CONNECT TO ANY CUSTOM PORT",
            fontFamily = JetBrainsMonoFontFamily,
            fontSize = 11.sp,
            fontWeight = FontWeight.Bold,
            color = InkMuted,
        )
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            OutlinedTextField(
                value = customPortInput,
                onValueChange = onCustomPortChange,
                placeholder = { Text("e.g. 3000, 5173, 8000", color = InkMuted) },
                singleLine = true,
                keyboardOptions = KeyboardOptions(
                    keyboardType = KeyboardType.Number,
                    imeAction = ImeAction.Go,
                ),
                keyboardActions = KeyboardActions(
                    onGo = {
                        val p = customPortInput.toIntOrNull()
                        if (p != null && p in 1..65535) onLaunchPort(p, "Custom Port :$p")
                    },
                ),
                colors = OutlinedTextFieldDefaults.colors(
                    focusedBorderColor = EmeraldBright,
                    unfocusedBorderColor = ObsidianBorder,
                    focusedTextColor = InkPrimary,
                    unfocusedTextColor = InkPrimary,
                    cursorColor = EmeraldBright,
                ),
                shape = RoundedCornerShape(12.dp),
                modifier = Modifier
                    .weight(1f)
                    .testTag("preview_custom_port_input"),
            )
            Button(
                onClick = {
                    val p = customPortInput.toIntOrNull()
                    if (p != null && p in 1..65535) onLaunchPort(p, "Local App :$p")
                },
                enabled = customPortInput.toIntOrNull()?.let { it in 1..65535 } == true,
                shape = RoundedCornerShape(12.dp),
                colors = ButtonDefaults.buttonColors(
                    containerColor = ChatGptPrimary,
                    contentColor = ChatGptOnPrimary,
                ),
                modifier = Modifier
                    .height(54.dp)
                    .testTag("preview_connect_port_button"),
            ) {
                Text("Preview", fontWeight = FontWeight.SemiBold)
            }
        }
    }
}
