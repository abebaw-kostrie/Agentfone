package com.example.ui.screens

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.Bolt
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Checklist
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Code
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.DataUsage
import androidx.compose.material.icons.filled.Description
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.Extension
import androidx.compose.material.icons.filled.GraphicEq
import androidx.compose.material.icons.filled.HealthAndSafety
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.Image
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.Language
import androidx.compose.material.icons.filled.Layers
import androidx.compose.material.icons.filled.Memory
import androidx.compose.material.icons.filled.PictureAsPdf
import androidx.compose.material.icons.filled.Psychology
import androidx.compose.material.icons.filled.RateReview
import androidx.compose.material.icons.filled.Replay
import androidx.compose.material.icons.filled.Shield
import androidx.compose.material.icons.filled.StopCircle
import androidx.compose.material.icons.filled.Terminal
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material.icons.filled.VolumeUp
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
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.data.local.ArtifactEntity
import com.example.data.local.ChatMessageEntity
import com.example.data.local.ToolCallEntity
import com.example.data.remote.TodoItemPayload
import com.example.data.remote.TurnDiffPayload
import com.example.data.remote.UiScreenshotPayload
import com.example.data.remote.WsConnectionState
import com.example.ui.components.ApprovalBottomSheet
import com.example.ui.components.ArtifactDownloadCard
import com.example.ui.components.CollapsibleToolCard
import com.example.ui.components.CollapsibleToolGroupCard
import com.example.ui.components.ConsoleComposerBar
import com.example.ui.components.ContextInspectorSheet
import com.example.ui.components.LiveStudioActivityCard
import com.example.ui.components.McpManagerSheet
import com.example.ui.components.MobileTerminalDrawerSheet
import com.example.ui.components.PlanApprovalBar
import com.example.ui.components.PlanReviewSheet
import com.example.ui.components.PresetsManagerSheet
import com.example.ui.components.PreviewOverlayScreen
import com.example.ui.components.ProjectMemorySheet
import com.example.ui.components.ScreenshotFullscreenDialog
import com.example.ui.components.StreamingMarkdownContent
import com.example.ui.components.TasksAndSubagentsSheet
import com.example.ui.components.ThinkingAccordion
import com.example.ui.components.TodosBottomSheet
import com.example.ui.components.TurnDiffBottomSheet
import com.example.ui.components.TurnDiffSummaryPill
import com.example.ui.components.UndoCheckpointSheet
import com.example.ui.components.VisualScreenshotCard
import com.example.ui.components.VoiceBuddyOverlay
import com.example.ui.theme.AmberBright
import com.example.ui.theme.AmberContainer
import com.example.ui.theme.AmberSecondary
import com.example.ui.theme.ChatGptOnPrimary
import com.example.ui.theme.ChatGptPrimary
import com.example.ui.theme.CrimsonContainer
import com.example.ui.theme.CrimsonError
import com.example.ui.theme.CyanTertiary
import com.example.ui.theme.DocxBlue
import com.example.ui.theme.EmeraldBright
import com.example.ui.theme.EmeraldContainer
import com.example.ui.theme.EmeraldPrimary
import com.example.ui.theme.EnvoBranding
import com.example.ui.theme.InkMuted
import com.example.ui.theme.InkPrimary
import com.example.ui.theme.InkSecondary
import com.example.ui.theme.ObsidianBorder
import com.example.ui.theme.ObsidianBorderSubtle
import com.example.ui.theme.ObsidianCanvas
import com.example.ui.theme.ObsidianSurface
import com.example.ui.theme.ObsidianSurfaceElevated
import com.example.ui.theme.PdfRed
import com.example.ui.viewmodel.ConsoleViewModel
import com.example.ui.viewmodel.LiveStreamUiState
import com.example.ui.viewmodel.VoiceAgentSignal
import com.example.voice.EnvoVoiceController
import com.example.voice.VoiceBuddyPhase
import com.example.widget.EnvoWidgetProvider
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch

private sealed interface ConsoleFeedItem {
    val sortKey: Long
    val orderPriority: Int
    val uniqueKey: String

    data class Message(val entity: ChatMessageEntity) : ConsoleFeedItem {
        override val sortKey: Long get() = entity.createdAt
        override val orderPriority: Int get() = if (entity.role == "user") 0 else 1
        override val uniqueKey: String get() = "msg_${entity.id}"
    }

    data class Tool(val entity: ToolCallEntity) : ConsoleFeedItem {
        override val sortKey: Long get() = entity.createdAt
        override val orderPriority: Int get() = 2
        override val uniqueKey: String get() = "tool_${entity.id}"
    }

    data class ToolGroup(val tools: List<ToolCallEntity>) : ConsoleFeedItem {
        override val sortKey: Long get() = tools.first().createdAt
        override val orderPriority: Int get() = 2
        override val uniqueKey: String get() = "toolgrp_${tools.first().id}_${tools.size}"
    }

    data class Artifact(val entity: ArtifactEntity) : ConsoleFeedItem {
        override val sortKey: Long get() = entity.createdAt
        override val orderPriority: Int get() = 3
        override val uniqueKey: String get() = "art_${entity.id}"
    }

    data class Screenshot(val payload: UiScreenshotPayload) : ConsoleFeedItem {
        override val sortKey: Long get() = payload.createdAtMs
        override val orderPriority: Int get() = 3
        override val uniqueKey: String get() = "shot_${payload.screenshotId}"
    }

    data class TurnDiff(val payload: TurnDiffPayload) : ConsoleFeedItem {
        override val sortKey: Long get() = payload.createdAtMs
        override val orderPriority: Int get() = 4
        override val uniqueKey: String get() = "diff_${payload.turnIndex}_${payload.checkpointId}"
    }
}

private val EXPLORE_GROUP_TOOLS = setOf(
    "read_file",
    "read_symbol",
    "read_document",
    "list_dir",
    "glob",
    "search",
    "search_output",
    "tool_search",
    "repo_map",
    "code_outline",
)

private fun groupConsecutiveExploreTools(sorted: List<ConsoleFeedItem>): List<ConsoleFeedItem> {
    if (sorted.size < 2) return sorted
    val out = ArrayList<ConsoleFeedItem>(sorted.size)
    var i = 0
    while (i < sorted.size) {
        val current = sorted[i]
        if (current is ConsoleFeedItem.Tool &&
            current.entity.status != "running" &&
            current.entity.name in EXPLORE_GROUP_TOOLS
        ) {
            val run = mutableListOf(current.entity)
            var j = i + 1
            while (j < sorted.size) {
                val next = sorted[j]
                if (next is ConsoleFeedItem.Tool &&
                    next.entity.status != "running" &&
                    next.entity.name in EXPLORE_GROUP_TOOLS
                ) {
                    run += next.entity
                    j++
                } else {
                    break
                }
            }
            if (run.size >= 2) {
                out += ConsoleFeedItem.ToolGroup(run)
            } else {
                out += current
            }
            i = j
        } else {
            out += current
            i++
        }
    }
    return out
}

private fun openLocalArtifact(context: Context, artifact: ArtifactEntity) {
    if (artifact.localUri.isBlank()) return
    val uri = Uri.parse(artifact.localUri)
    val ext = artifact.filename.substringAfterLast('.', "").lowercase()
    val mime = artifact.mimeType.ifBlank {
        when (ext) {
            "pdf" -> "application/pdf"
            "docx" -> "application/vnd.openxmlformats-officedocument.wordprocessingml.document"
            "xlsx", "xlsm" -> "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet"
            "pptx" -> "application/vnd.openxmlformats-officedocument.presentationml.presentation"
            "csv" -> "text/csv"
            "html", "htm" -> "text/html"
            "zip" -> "application/zip"
            "json" -> "application/json"
            "png" -> "image/png"
            "jpg", "jpeg" -> "image/jpeg"
            else -> "text/plain"
        }
    }
    val intent = Intent(Intent.ACTION_VIEW).apply {
        setDataAndType(uri, mime)
        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    }
    runCatching {
        context.startActivity(Intent.createChooser(intent, "Open ${artifact.filename}"))
    }.onFailure {
        Toast.makeText(context, "Saved in Downloads/Agentfone (${artifact.filename})", Toast.LENGTH_LONG).show()
    }
}

private fun shareLocalArtifact(context: Context, artifact: ArtifactEntity) {
    if (artifact.localUri.isBlank()) return
    val uri = Uri.parse(artifact.localUri)
    val mime = artifact.mimeType.ifBlank { "*/*" }
    val intent = Intent(Intent.ACTION_SEND).apply {
        type = mime
        putExtra(Intent.EXTRA_STREAM, uri)
        putExtra(Intent.EXTRA_SUBJECT, artifact.title.ifBlank { artifact.filename })
        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    }
    runCatching {
        context.startActivity(Intent.createChooser(intent, "Share ${artifact.filename}"))
    }.onFailure {
        Toast.makeText(context, "Unable to share ${artifact.filename}", Toast.LENGTH_SHORT).show()
    }
}

@Composable
fun ConsoleScreen(
    viewModel: ConsoleViewModel,
    onGoToSessions: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val haptics = LocalHapticFeedback.current

    var externalPromptDraft by remember(state.sessionId) { mutableStateOf<Pair<Long, String>?>(null) }
    var showModeMenu by remember(state.sessionId) { mutableStateOf(false) }
    var showToolsMenu by remember(state.sessionId) { mutableStateOf(false) }
    var showModelMenu by remember(state.sessionId) { mutableStateOf(false) }
    var showTodosSheet by remember(state.sessionId) { mutableStateOf(false) }
    var showTasksSheet by remember(state.sessionId) { mutableStateOf(false) }
    var showUndoSheet by remember(state.sessionId) { mutableStateOf(false) }
    var showMemorySheet by remember(state.sessionId) { mutableStateOf(false) }
    var showContextSheet by remember(state.sessionId) { mutableStateOf(false) }
    var showTerminalSheet by remember(state.sessionId) { mutableStateOf(false) }
    var showMcpSheet by remember(state.sessionId) { mutableStateOf(false) }
    var showPresetsSheet by remember(state.sessionId) { mutableStateOf(false) }
    var zoomedScreenshot by remember(state.sessionId) { mutableStateOf<UiScreenshotPayload?>(null) }
    val promptFocusRequester = remember { FocusRequester() }

    // Hands-Free Voice Coding Buddy Engine (SpeechRecognizer + Streaming Text-to-Speech)
    val voiceController = remember(context) {
        EnvoVoiceController(
            context = context,
            onSendPrompt = { spokenPrompt -> viewModel.sendPrompt(spokenPrompt) },
            onCancelTurn = { viewModel.stopActiveTurn() },
        )
    }
    val voiceState by voiceController.state.collectAsStateWithLifecycle()

    DisposableEffect(voiceController) {
        onDispose { voiceController.release() }
    }

    LaunchedEffect(state.sessionId) {
        if (voiceController.state.value.phase != VoiceBuddyPhase.OFF ||
            voiceController.state.value.speakingMessageId != null
        ) {
            voiceController.exitHandsFreeSession()
        }
    }

    LaunchedEffect(state.isTurnRunning) {
        voiceController.onAgentTurnStateChanged(state.isTurnRunning)
    }

    LaunchedEffect(viewModel, voiceController, state.sessionId) {
        val boundSid = state.sessionId
        viewModel.voiceSignals.collect { signal ->
            if (boundSid == null || signal.sessionId != boundSid) return@collect
            when (signal) {
                is VoiceAgentSignal.TokenChunk -> voiceController.onAgentTokenChunk(signal.text)
                is VoiceAgentSignal.ActivityMilestone -> voiceController.onAgentMilestone(signal.phase, signal.label)
                is VoiceAgentSignal.TurnComplete -> voiceController.onAgentTurnComplete(signal.finalText, signal.reason)
                is VoiceAgentSignal.TurnError -> voiceController.onAgentTurnError(signal.message)
            }
        }
    }

    val voiceBuddyPermLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission(),
        onResult = { granted ->
            if (granted) {
                voiceController.startHandsFreeSession()
            } else {
                Toast.makeText(context, "Microphone permission is required for Hands-Free Voice Mode", Toast.LENGTH_SHORT).show()
            }
        },
    )

    fun launchVoiceBuddy() {
        haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
        val granted = ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
        if (granted) {
            voiceController.startHandsFreeSession()
        } else {
            voiceBuddyPermLauncher.launch(Manifest.permission.RECORD_AUDIO)
        }
    }

    LaunchedEffect(state.pendingWidgetAction, state.sessionId) {
        val action = state.pendingWidgetAction ?: return@LaunchedEffect
        if (state.sessionId == null) return@LaunchedEffect
        when (action) {
            EnvoWidgetProvider.ACTION_VOICE -> launchVoiceBuddy()
            EnvoWidgetProvider.ACTION_QUICK_PROMPT -> runCatching { promptFocusRequester.requestFocus() }
        }
        viewModel.consumeWidgetAction()
    }

    val boundIsTurnRunning = state.isStreamBoundToActiveSession && state.isTurnRunning

    val feedItems by remember(
        state.sessionId,
        state.messages,
        state.toolCalls,
        state.artifacts,
        state.turnDiffs,
        state.uiScreenshots,
    ) {
        derivedStateOf {
            val activeSid = state.sessionId ?: return@derivedStateOf emptyList()
            val sorted = (
                state.messages.asSequence().filter { it.sessionId == activeSid }.map { ConsoleFeedItem.Message(it) } +
                    state.toolCalls.asSequence().filter { it.sessionId == activeSid }.map { ConsoleFeedItem.Tool(it) } +
                    state.artifacts.asSequence().filter { it.sessionId == activeSid }.map { ConsoleFeedItem.Artifact(it) } +
                    state.uiScreenshots.asSequence().map { ConsoleFeedItem.Screenshot(it) } +
                    state.turnDiffs.asSequence().map { ConsoleFeedItem.TurnDiff(it) }
                ).sortedWith(compareBy<ConsoleFeedItem>({ it.sortKey }, { it.orderPriority }, { it.uniqueKey }))
                .toList()
            groupConsecutiveExploreTools(sorted)
        }
    }

    val lastAssistantId = remember(feedItems) {
        feedItems.filterIsInstance<ConsoleFeedItem.Message>()
            .lastOrNull { it.entity.role != "user" }?.entity?.id
    }

    val hasRunningToolRow = remember(state.toolCalls, state.sessionId) {
        state.toolCalls.any { it.sessionId == state.sessionId && it.status == "running" }
    }

    val listState = androidx.compose.runtime.key(state.sessionId) { rememberLazyListState() }
    val scrollScope = rememberCoroutineScope()
    val isNearBottom by remember {
        derivedStateOf {
            val total = listState.layoutInfo.totalItemsCount
            val lastVisible = listState.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: 0
            total == 0 || lastVisible >= (total - 3).coerceAtLeast(0)
        }
    }

    // Jump cleanly on session open/switch
    LaunchedEffect(state.sessionId) {
        val total = listState.layoutInfo.totalItemsCount
        if (total > 0) {
            listState.scrollToItem(total - 1)
        }
    }

    // Isolated smart auto-scroll observer for high-frequency token chunks
    LiveStreamAutoScrollObserver(
        liveStreamFlow = viewModel.liveStreamState,
        sessionId = state.sessionId,
        feedItemCount = feedItems.size,
        listState = listState,
        isNearBottom = { isNearBottom },
    )

    if (state.sessionId == null) {
        Box(
            modifier = modifier
                .fillMaxSize()
                .background(ObsidianCanvas)
                .drawWithCache {
                    val glowBrush = Brush.radialGradient(
                        colors = listOf(EmeraldPrimary.copy(alpha = 0.08f), Color.Transparent),
                        center = Offset(size.width * 0.5f, size.height * 0.3f),
                        radius = size.width * 0.85f,
                    )
                    onDrawBehind {
                        drawRect(brush = glowBrush)
                    }
                }
                .padding(32.dp),
            contentAlignment = Alignment.Center,
        ) {
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                Surface(
                    shape = RoundedCornerShape(22.dp),
                    color = EmeraldContainer,
                    border = BorderStroke(1.dp, EmeraldPrimary.copy(alpha = 0.45f)),
                    modifier = Modifier.size(68.dp),
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(Icons.Filled.AutoAwesome, contentDescription = null, tint = EmeraldBright, modifier = Modifier.size(32.dp))
                    }
                }
                Text("Start a chat with Agentfone", style = MaterialTheme.typography.headlineMedium, color = InkPrimary, textAlign = TextAlign.Center)
                Text(
                    "Choose or create a workspace session powered by ${EnvoBranding.DEFAULT_MODEL_DISPLAY}.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = InkSecondary,
                    textAlign = TextAlign.Center,
                )
                Spacer(Modifier.height(4.dp))
                Button(
                    onClick = onGoToSessions,
                    shape = CircleShape,
                    colors = ButtonDefaults.buttonColors(containerColor = ChatGptPrimary, contentColor = ChatGptOnPrimary),
                    modifier = Modifier.height(50.dp).testTag("console_pick_session_button"),
                ) {
                    Text("Open Chats", fontWeight = FontWeight.Bold, modifier = Modifier.padding(horizontal = 12.dp))
                }
            }
        }
        return
    }

    val displayModelName = EnvoBranding.displayModelName(
        rawModel = state.activeModel,
        fastBackend = state.fastBackendModel,
        plannerBackend = state.plannerBackendModel,
    )
    val hasActivePreview = state.previews.isNotEmpty() || state.detectedPorts.isNotEmpty()

    Box(modifier = modifier.fillMaxSize()) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .background(ObsidianCanvas)
                .drawWithCache {
                    val glowBrush = Brush.radialGradient(
                        colors = listOf(EmeraldPrimary.copy(alpha = 0.07f), Color.Transparent),
                        center = Offset(size.width * 0.5f, 0f),
                        radius = size.width * 0.9f,
                    )
                    onDrawBehind {
                        drawRect(brush = glowBrush)
                    }
                }
                .imePadding(),
        ) {
            // Obsidian Graphite & Emerald Top Bar
            val statusDotColor = when (state.connectionState) {
                WsConnectionState.CONNECTED -> EmeraldBright
                WsConnectionState.CONNECTING, WsConnectionState.RECONNECTING -> AmberBright
                WsConnectionState.DISCONNECTED -> CrimsonError
            }
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Box(modifier = Modifier.weight(1f)) {
                    Column(
                        modifier = Modifier
                            .clip(RoundedCornerShape(10.dp))
                            .clickable {
                                viewModel.refreshServerModels(force = true)
                                showModelMenu = true
                            }
                            .padding(horizontal = 4.dp, vertical = 4.dp)
                            .testTag("console_model_selector"),
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(7.dp)
                                    .clip(CircleShape)
                                    .background(statusDotColor),
                            )
                            Text(
                                text = displayModelName,
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.SemiBold,
                                color = InkPrimary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            Icon(
                                imageVector = Icons.Filled.ExpandMore,
                                contentDescription = "Switch Agentfone model",
                                tint = InkMuted,
                                modifier = Modifier.size(17.dp),
                            )
                        }
                        val subtitle = buildString {
                            append(state.sessionTitle)
                            append(" · ${state.permissionMode}")
                            if (state.telemetry.tokensPerSec >= 1.0) {
                                append(" · ${"%.0f".format(state.telemetry.tokensPerSec)} tok/s")
                            }
                        }
                        Text(
                            text = subtitle,
                            style = MaterialTheme.typography.labelSmall,
                            color = InkMuted,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }

                    DropdownMenu(expanded = showModelMenu, onDismissRequest = { showModelMenu = false }) {
                        val isProSelected = EnvoBranding.isProModel(
                            rawModel = state.activeModel,
                            fastBackend = state.fastBackendModel,
                            plannerBackend = state.plannerBackendModel,
                        )
                        val isFlashSelected = !isProSelected && EnvoBranding.isFlashModel(
                            rawModel = state.activeModel,
                            fastBackend = state.fastBackendModel,
                            plannerBackend = state.plannerBackendModel,
                        )
                        DropdownMenuItem(
                            leadingIcon = { Icon(Icons.Filled.Bolt, contentDescription = null, tint = EmeraldBright) },
                            text = {
                                Column {
                                    Text(
                                        text = if (isFlashSelected) "${EnvoBranding.DEFAULT_MODEL_DISPLAY}  ✓" else EnvoBranding.DEFAULT_MODEL_DISPLAY,
                                        fontWeight = FontWeight.SemiBold,
                                    )
                                    Text(
                                        text = EnvoBranding.tierSubtitle("fast", state.fastBackendModel),
                                        style = MaterialTheme.typography.labelSmall,
                                        color = InkSecondary,
                                    )
                                }
                            },
                            onClick = {
                                viewModel.switchModel("fast")
                                showModelMenu = false
                            },
                        )
                        DropdownMenuItem(
                            leadingIcon = { Icon(Icons.Filled.Psychology, contentDescription = null, tint = CyanTertiary) },
                            text = {
                                Column {
                                    Text(
                                        text = if (isProSelected) "${EnvoBranding.PRO_MODEL_DISPLAY}  ✓" else EnvoBranding.PRO_MODEL_DISPLAY,
                                        fontWeight = FontWeight.SemiBold,
                                    )
                                    Text(
                                        text = EnvoBranding.tierSubtitle("planner", state.plannerBackendModel),
                                        style = MaterialTheme.typography.labelSmall,
                                        color = InkSecondary,
                                    )
                                }
                            },
                            onClick = {
                                viewModel.switchModel("planner")
                                showModelMenu = false
                            },
                        )
                        val extraModels = state.availableModels.filterNot {
                            EnvoBranding.isCanonicalTierModel(
                                rawModel = it,
                                fastBackend = state.fastBackendModel,
                                plannerBackend = state.plannerBackendModel,
                            )
                        }
                        if (extraModels.isNotEmpty()) {
                            HorizontalDivider(color = ObsidianBorderSubtle)
                            extraModels.take(6).forEach { modelId ->
                                val isExtraSelected = state.activeModel.equals(modelId, ignoreCase = true)
                                val label = EnvoBranding.displayModelName(
                                    rawModel = modelId,
                                    fastBackend = state.fastBackendModel,
                                    plannerBackend = state.plannerBackendModel,
                                )
                                DropdownMenuItem(
                                    text = {
                                        Text(
                                            text = if (isExtraSelected) "$label  ✓" else label,
                                            style = MaterialTheme.typography.bodySmall,
                                            fontWeight = if (isExtraSelected) FontWeight.SemiBold else FontWeight.Normal,
                                        )
                                    },
                                    onClick = {
                                        viewModel.switchModel(modelId)
                                        showModelMenu = false
                                    },
                                )
                            }
                        }
                    }
                }

                // Emerald Thinking / Amber Fast Mode Toggle Pill
                Surface(
                    shape = CircleShape,
                    color = if (state.thinkingEnabled) EmeraldContainer.copy(alpha = 0.72f) else AmberContainer,
                    border = BorderStroke(
                        width = 1.dp,
                        color = if (state.thinkingEnabled) EmeraldPrimary.copy(alpha = 0.45f) else AmberSecondary.copy(alpha = 0.45f),
                    ),
                    modifier = Modifier
                        .clip(CircleShape)
                        .clickable {
                            haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                            viewModel.toggleThinking(!state.thinkingEnabled)
                        }
                        .testTag("console_thinking_toggle"),
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 11.dp, vertical = 7.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(5.dp),
                    ) {
                        Icon(
                            imageVector = if (state.thinkingEnabled) Icons.Filled.Psychology else Icons.Filled.Bolt,
                            contentDescription = if (state.thinkingEnabled) "Thinking mode on, tap for fast mode" else "Fast mode on, tap for deep thinking",
                            tint = if (state.thinkingEnabled) EmeraldBright else AmberBright,
                            modifier = Modifier.size(14.dp),
                        )
                        Text(
                            text = if (state.thinkingEnabled) "Think" else "Fast",
                            style = MaterialTheme.typography.labelSmall,
                            color = if (state.thinkingEnabled) EmeraldBright else AmberBright,
                            fontWeight = FontWeight.SemiBold,
                        )
                    }
                }

                // Live Preview Pill
                if (hasActivePreview) {
                    val primaryPort = state.previews.firstOrNull { it.port != null }?.port ?: state.detectedPorts.firstOrNull()
                    val previewChipLabel = if (primaryPort != null) ":$primaryPort" else "Preview"
                    Surface(
                        shape = CircleShape,
                        color = EmeraldContainer.copy(alpha = 0.72f),
                        border = BorderStroke(1.dp, EmeraldBright.copy(alpha = 0.4f)),
                        modifier = Modifier
                            .clip(CircleShape)
                            .clickable {
                                haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                viewModel.openPreviewModal()
                            }
                            .testTag("console_preview_button"),
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 7.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(5.dp),
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(6.dp)
                                    .clip(CircleShape)
                                    .background(EmeraldBright),
                            )
                            Text(
                                text = previewChipLabel,
                                style = MaterialTheme.typography.labelSmall,
                                fontWeight = FontWeight.SemiBold,
                                color = EmeraldBright,
                                maxLines = 1,
                            )
                        }
                    }
                } else {
                    IconButton(
                        onClick = {
                            haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                            viewModel.openPreviewModal()
                        },
                        modifier = Modifier.testTag("console_preview_button"),
                    ) {
                        Icon(
                            imageVector = Icons.Filled.Language,
                            contentDescription = "Open live web preview",
                            tint = InkSecondary,
                            modifier = Modifier.size(20.dp),
                        )
                    }
                }

                // Consolidated Controls Menu
                Box {
                    IconButton(
                        onClick = { showToolsMenu = true },
                        modifier = Modifier.testTag("console_tools_menu_button"),
                    ) {
                        Icon(Icons.Filled.Tune, contentDescription = "Session controls", tint = InkSecondary, modifier = Modifier.size(20.dp))
                    }
                    DropdownMenu(expanded = showToolsMenu, onDismissRequest = { showToolsMenu = false }) {
                        DropdownMenuItem(
                            leadingIcon = { Icon(Icons.Filled.Shield, contentDescription = null, tint = AmberBright) },
                            text = { Text("Permission Mode: ${state.permissionMode}") },
                            onClick = {
                                showToolsMenu = false
                                showModeMenu = true
                            },
                            modifier = Modifier.testTag("console_mode_chip"),
                        )
                        DropdownMenuItem(
                            leadingIcon = { Icon(Icons.Filled.GraphicEq, contentDescription = null, tint = EmeraldBright) },
                            text = { Text("Hands-Free Voice Buddy") },
                            onClick = {
                                showToolsMenu = false
                                launchVoiceBuddy()
                            },
                            modifier = Modifier.testTag("console_top_voice_buddy_button"),
                        )
                        DropdownMenuItem(
                            leadingIcon = { Icon(Icons.Filled.Terminal, contentDescription = null, tint = EmeraldBright) },
                            text = { Text("Interactive Terminal Drawer") },
                            onClick = {
                                showToolsMenu = false
                                showTerminalSheet = true
                            },
                            modifier = Modifier.testTag("menu_open_terminal"),
                        )
                        DropdownMenuItem(
                            leadingIcon = { Icon(Icons.Filled.Extension, contentDescription = null, tint = CyanTertiary) },
                            text = {
                                val totalTools = state.mcpServers.sumOf { it.toolCount }
                                Text(
                                    if (state.mcpServers.isNotEmpty()) {
                                        "MCP Tools (${state.mcpServers.size} · $totalTools tools)"
                                    } else {
                                        "MCP Tools & Integrations"
                                    },
                                )
                            },
                            onClick = {
                                showToolsMenu = false
                                viewModel.loadMcpServers()
                                showMcpSheet = true
                            },
                            modifier = Modifier.testTag("menu_open_mcp"),
                        )
                        DropdownMenuItem(
                            leadingIcon = { Icon(Icons.Filled.AutoAwesome, contentDescription = null, tint = AmberBright) },
                            text = { Text("Project Presets (${state.customPresets.size + 4})") },
                            onClick = {
                                showToolsMenu = false
                                showPresetsSheet = true
                            },
                            modifier = Modifier.testTag("menu_open_presets"),
                        )
                        DropdownMenuItem(
                            leadingIcon = { Icon(Icons.Filled.Language, contentDescription = null, tint = EmeraldBright) },
                            text = {
                                Text(
                                    if (state.previews.isNotEmpty()) "Live Preview (${state.previews.size} live)"
                                    else "Open Live Web Preview",
                                )
                            },
                            onClick = {
                                showToolsMenu = false
                                viewModel.openPreviewModal()
                            },
                        )
                        DropdownMenuItem(
                            leadingIcon = { Icon(Icons.Filled.Memory, contentDescription = null, tint = AmberBright) },
                            text = { Text("Project Memory (${state.memoryFilename})") },
                            onClick = {
                                showToolsMenu = false
                                viewModel.loadMemory()
                                showMemorySheet = true
                            },
                        )
                        DropdownMenuItem(
                            leadingIcon = { Icon(Icons.Filled.DataUsage, contentDescription = null, tint = CyanTertiary) },
                            text = { Text("Context & Cost (${"%.0f".format(state.telemetry.contextPercent)}%)") },
                            onClick = {
                                showToolsMenu = false
                                viewModel.loadContextBreakdown()
                                showContextSheet = true
                            },
                        )
                        DropdownMenuItem(
                            leadingIcon = { Icon(Icons.Filled.RateReview, contentDescription = null, tint = EmeraldBright) },
                            text = { Text("Code Review (/review)") },
                            onClick = {
                                showToolsMenu = false
                                viewModel.sendPrompt("/review")
                            },
                        )
                        DropdownMenuItem(
                            leadingIcon = { Icon(Icons.Filled.HealthAndSafety, contentDescription = null, tint = CyanTertiary) },
                            text = { Text("Run Doctor Diagnostics") },
                            onClick = {
                                showToolsMenu = false
                                viewModel.sendPrompt("/doctor")
                            },
                        )
                        HorizontalDivider(color = ObsidianBorderSubtle)
                        DropdownMenuItem(
                            leadingIcon = {
                                Icon(
                                    imageVector = if (state.thinkingEnabled) Icons.Filled.Bolt else Icons.Filled.Psychology,
                                    contentDescription = null,
                                    tint = if (state.thinkingEnabled) AmberBright else EmeraldBright,
                                )
                            },
                            text = {
                                Text(if (state.thinkingEnabled) "Switch to Fast Mode (No Think)" else "Enable Deep Thinking Mode")
                            },
                            onClick = {
                                showToolsMenu = false
                                viewModel.toggleThinking(!state.thinkingEnabled)
                            },
                        )
                        DropdownMenuItem(
                            leadingIcon = {
                                Icon(
                                    imageVector = Icons.Filled.AutoAwesome,
                                    contentDescription = null,
                                    tint = if (state.dynamicContextEnabled) EmeraldBright else InkSecondary,
                                )
                            },
                            text = {
                                val tierLabel = state.contextTier.replaceFirstChar { it.uppercase() }
                                val effK = (state.effectiveContextTokens / 1000).coerceAtLeast(1)
                                Text(
                                    if (state.dynamicContextEnabled) {
                                        "Auto Context: ON ($tierLabel · ${effK}K)"
                                    } else {
                                        "Auto Context: OFF (Fixed ${(state.configuredMaxContextTokens / 1000).coerceAtLeast(1)}K)"
                                    },
                                )
                            },
                            onClick = {
                                showToolsMenu = false
                                viewModel.toggleDynamicContext(!state.dynamicContextEnabled)
                            },
                        )
                        DropdownMenuItem(
                            leadingIcon = { Icon(Icons.Filled.AutoAwesome, contentDescription = null, tint = InkPrimary) },
                            text = { Text("Model ($displayModelName)") },
                            onClick = {
                                showToolsMenu = false
                                showModelMenu = true
                            },
                        )
                        DropdownMenuItem(
                            leadingIcon = { Icon(Icons.Filled.Checklist, contentDescription = null, tint = EmeraldBright) },
                            text = { Text("Todos (${state.todos.count { it.status == "completed" }}/${state.todos.size})") },
                            onClick = {
                                showToolsMenu = false
                                showTodosSheet = true
                            },
                        )
                        DropdownMenuItem(
                            leadingIcon = { Icon(Icons.Filled.Layers, contentDescription = null, tint = AmberBright) },
                            text = { Text("Tasks (${state.backgroundTasks.size + state.subagents.size})") },
                            onClick = {
                                showToolsMenu = false
                                showTasksSheet = true
                            },
                        )
                        DropdownMenuItem(
                            leadingIcon = { Icon(Icons.Filled.History, contentDescription = null, tint = InkSecondary) },
                            text = { Text("Undo Checkpoints (${state.checkpoints.size})") },
                            onClick = {
                                showToolsMenu = false
                                viewModel.refreshCheckpoints()
                                showUndoSheet = true
                            },
                        )
                    }
                    DropdownMenu(expanded = showModeMenu, onDismissRequest = { showModeMenu = false }) {
                        listOf("ask", "accept-edits", "plan", "auto").forEach { mode ->
                            DropdownMenuItem(
                                text = {
                                    Text(
                                        text = if (mode == state.permissionMode) "$mode  (active)" else mode,
                                        fontWeight = if (mode == state.permissionMode) FontWeight.SemiBold else FontWeight.Normal,
                                    )
                                },
                                onClick = {
                                    viewModel.switchPermissionMode(mode)
                                    showModeMenu = false
                                },
                            )
                        }
                    }
                }
            }

            // Isolated 2dp live progress / tappable context meter hairline
            LiveStreamProgressHairline(
                liveStreamFlow = viewModel.liveStreamState,
                sessionId = state.sessionId,
                contextPercent = state.telemetry.contextPercent,
                onClickContext = {
                    viewModel.loadContextBreakdown()
                    showContextSheet = true
                },
            )

            // Compact Todo Progress Pill (only when active)
            AnimatedVisibility(visible = state.todos.isNotEmpty()) {
                val done = state.todos.count { it.status == "completed" }
                val current = state.todos.firstOrNull { it.status == "in_progress" } ?: state.todos.last()
                Surface(
                    color = EmeraldContainer.copy(alpha = 0.72f),
                    border = BorderStroke(1.dp, EmeraldPrimary.copy(alpha = 0.35f)),
                    shape = CircleShape,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 6.dp)
                        .clickable { showTodosSheet = true },
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Icon(Icons.Filled.CheckCircle, contentDescription = null, tint = EmeraldBright, modifier = Modifier.size(15.dp))
                        Text(
                            text = "$done/${state.todos.size} · ${current.content}",
                            style = MaterialTheme.typography.labelSmall,
                            color = InkPrimary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f),
                        )
                    }
                }
            }

            // Live Running Tasks / Stuck-Shell Quick-Stop Bar
            val runningBgCount = state.backgroundTasks.count { it.status == "running" }
            val runningToolCount = state.toolCalls.count { it.status == "running" }
            AnimatedVisibility(visible = runningBgCount > 0 || runningToolCount > 0) {
                Surface(
                    color = CrimsonContainer.copy(alpha = 0.78f),
                    shape = RoundedCornerShape(14.dp),
                    border = BorderStroke(1.dp, CrimsonError.copy(alpha = 0.45f)),
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 4.dp),
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 7.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(13.dp),
                            strokeWidth = 2.dp,
                            color = AmberBright,
                        )
                        val summaryLabel = buildString {
                            if (runningToolCount > 0) append("$runningToolCount active shell")
                            if (runningToolCount > 0 && runningBgCount > 0) append(" · ")
                            if (runningBgCount > 0) append("$runningBgCount background task${if (runningBgCount > 1) "s" else ""}")
                        }
                        Text(
                            text = summaryLabel,
                            style = MaterialTheme.typography.labelSmall,
                            color = InkPrimary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier
                                .weight(1f)
                                .clickable { showTasksSheet = true },
                        )
                        Surface(
                            shape = CircleShape,
                            color = CrimsonError,
                            modifier = Modifier
                                .clickable {
                                    haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                                    viewModel.killAllBackgroundTasks()
                                }
                                .testTag("banner_stop_all_tasks"),
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(4.dp),
                            ) {
                                Icon(
                                    imageVector = Icons.Filled.StopCircle,
                                    contentDescription = "Stop running tasks",
                                    tint = InkPrimary,
                                    modifier = Modifier.size(13.dp),
                                )
                                Text(
                                    text = "Stop",
                                    style = MaterialTheme.typography.labelSmall,
                                    fontWeight = FontWeight.Bold,
                                    color = InkPrimary,
                                )
                            }
                        }
                    }
                }
            }

            // Status / Error Banner
            val bannerText = state.errorMessage ?: state.statusNotice
            if (bannerText != null) {
                val isErr = state.errorMessage != null
                Surface(
                    color = if (isErr) CrimsonContainer else EmeraldContainer,
                    border = BorderStroke(1.dp, if (isErr) CrimsonError.copy(alpha = 0.4f) else EmeraldPrimary.copy(alpha = 0.4f)),
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 4.dp),
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = bannerText,
                            style = MaterialTheme.typography.bodySmall,
                            color = if (isErr) CrimsonError else EmeraldBright,
                            modifier = Modifier.weight(1f),
                        )
                        IconButton(onClick = viewModel::dismissBanner, modifier = Modifier.size(28.dp)) {
                            Icon(Icons.Filled.Close, contentDescription = "Dismiss", tint = InkSecondary, modifier = Modifier.size(16.dp))
                        }
                    }
                }
            }

            // High-Performance Chat & Grouped Tool Timeline Feed
            val currentSessionIdKey = state.sessionId ?: "none"
            Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
                LazyColumn(
                    state = listState,
                    contentPadding = PaddingValues(horizontal = 14.dp, vertical = 12.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                    modifier = Modifier.fillMaxSize(),
                ) {
                    if (feedItems.isEmpty() && !boundIsTurnRunning) {
                        item(key = "${currentSessionIdKey}_empty_state", contentType = "EmptyState") {
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(top = 64.dp, bottom = 24.dp),
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.spacedBy(12.dp),
                            ) {
                                Surface(
                                    shape = RoundedCornerShape(18.dp),
                                    color = EmeraldContainer,
                                    border = BorderStroke(1.dp, EmeraldPrimary.copy(alpha = 0.5f)),
                                    modifier = Modifier.size(54.dp),
                                ) {
                                    Box(contentAlignment = Alignment.Center) {
                                        Icon(Icons.Filled.AutoAwesome, contentDescription = null, tint = EmeraldBright, modifier = Modifier.size(26.dp))
                                    }
                                }
                                Text(
                                    text = "What are we building?",
                                    style = MaterialTheme.typography.headlineMedium,
                                    fontWeight = FontWeight.SemiBold,
                                    color = InkPrimary,
                                    textAlign = TextAlign.Center,
                                )
                                Text(
                                    text = "$displayModelName · autonomous workstation agent",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = InkSecondary,
                                    textAlign = TextAlign.Center,
                                )
                            }
                        }
                    }

                    items(
                        items = feedItems,
                        key = { "${currentSessionIdKey}_${it.uniqueKey}" },
                        contentType = { it::class.simpleName },
                    ) { item ->
                        when (item) {
                            is ConsoleFeedItem.Message -> {
                                val entity = item.entity
                                val canSpeak = entity.role != "user" && entity.content.isNotBlank()
                                val onToggleSpeak = remember(entity.id, entity.content, canSpeak) {
                                    if (canSpeak) {
                                        {
                                            haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                            voiceController.toggleSpeakMessage(entity.id, entity.content)
                                        }
                                    } else {
                                        null
                                    }
                                }
                                val canRetry = entity.id == lastAssistantId &&
                                    !boundIsTurnRunning &&
                                    state.lastUserPrompt.isNotBlank()
                                val onRetry = remember(entity.id, canRetry) {
                                    if (canRetry) {
                                        {
                                            haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                            viewModel.retryLastPrompt()
                                        }
                                    } else {
                                        null
                                    }
                                }
                                ChatMessageItem(
                                    message = entity,
                                    modelDisplayName = displayModelName,
                                    isSpeaking = voiceState.speakingMessageId == entity.id,
                                    onToggleSpeak = onToggleSpeak,
                                    onRetry = onRetry,
                                )
                            }
                            is ConsoleFeedItem.Tool -> CollapsibleToolCard(
                                tool = item.entity,
                            )
                            is ConsoleFeedItem.ToolGroup -> CollapsibleToolGroupCard(
                                tools = item.tools,
                            )
                            is ConsoleFeedItem.Artifact -> {
                                val entity = item.entity
                                val onDownload = remember(entity.id) {
                                    {
                                        haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                        viewModel.downloadArtifact(entity)
                                    }
                                }
                                val onOpen = remember(entity.id, entity.localUri) {
                                    { openLocalArtifact(context, entity) }
                                }
                                val onShare = remember(entity.id, entity.localUri) {
                                    { shareLocalArtifact(context, entity) }
                                }
                                ArtifactDownloadCard(
                                    artifact = entity,
                                    isDownloading = entity.id in state.downloadingArtifactIds,
                                    onDownload = onDownload,
                                    onOpen = onOpen,
                                    onShare = onShare,
                                )
                            }
                            is ConsoleFeedItem.Screenshot -> {
                                val onZoom = remember(item.payload.screenshotId) {
                                    { shot: UiScreenshotPayload -> zoomedScreenshot = shot }
                                }
                                VisualScreenshotCard(
                                    screenshot = item.payload,
                                    serverBaseUrl = state.serverBaseUrl,
                                    authToken = state.serverAuthToken,
                                    onZoom = onZoom,
                                )
                            }
                            is ConsoleFeedItem.TurnDiff -> {
                                val payload = item.payload
                                val onViewDiff = remember(payload.turnIndex, payload.checkpointId) {
                                    { viewModel.openTurnDiff(payload) }
                                }
                                val onUndo = remember(payload.checkpointId) {
                                    { viewModel.undoTurnCheckpoint(payload.checkpointId) }
                                }
                                TurnDiffSummaryPill(
                                    diff = payload,
                                    onViewDiff = onViewDiff,
                                    onUndo = onUndo,
                                )
                            }
                        }
                    }

                    // Isolated Live Stream Footer: ONLY this item recomposes on streaming tokens!
                    item(key = "${currentSessionIdKey}_live_stream_footer", contentType = "LiveStreamFooter") {
                        LiveStreamFeedFooter(
                            liveStreamFlow = viewModel.liveStreamState,
                            sessionId = state.sessionId,
                            modelDisplayName = displayModelName,
                            permissionMode = state.permissionMode,
                            todos = state.todos,
                            hasRunningToolRow = hasRunningToolRow,
                        )
                    }
                }

                // Floating Jump-to-Bottom Pill when scrolled up
                androidx.compose.animation.AnimatedVisibility(
                    visible = !isNearBottom && feedItems.isNotEmpty(),
                    modifier = Modifier
                        .align(Alignment.BottomEnd)
                        .padding(end = 16.dp, bottom = 12.dp),
                ) {
                    Surface(
                        shape = CircleShape,
                        color = ObsidianSurfaceElevated,
                        border = BorderStroke(1.dp, EmeraldPrimary.copy(alpha = 0.45f)),
                        shadowElevation = 4.dp,
                        modifier = Modifier
                            .size(48.dp)
                            .clip(CircleShape)
                            .clickable {
                                scrollScope.launch {
                                    val target = (listState.layoutInfo.totalItemsCount - 1).coerceAtLeast(0)
                                    listState.animateScrollToItem(target)
                                }
                            }
                            .testTag("console_jump_to_bottom"),
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Icon(
                                imageVector = Icons.Filled.KeyboardArrowDown,
                                contentDescription = "Jump to latest message",
                                tint = EmeraldBright,
                                modifier = Modifier.size(22.dp),
                            )
                        }
                    }
                }
            }

            // Sticky One-Tap Plan Approval Bar
            val pendingPlanBar = state.planApproval
            AnimatedVisibility(visible = pendingPlanBar != null && !boundIsTurnRunning) {
                if (pendingPlanBar != null) {
                    PlanApprovalBar(
                        approval = pendingPlanBar,
                        onToggleModel = viewModel::togglePlanApprovalModel,
                        onApproveAndBuild = viewModel::approveAndBuildPlan,
                        onRevise = {
                            viewModel.dismissPlanApproval()
                            externalPromptDraft = System.currentTimeMillis() to "Revise the plan: "
                        },
                        onDismiss = viewModel::dismissPlanApproval,
                    )
                }
            }

            val mcpToolCount = remember(state.mcpServers) { state.mcpServers.sumOf { it.toolCount } }
            ConsoleComposerBar(
                sessionId = state.sessionId,
                isTurnRunning = boundIsTurnRunning,
                isUploadingAttachments = state.isUploadingAttachments,
                stagedAttachments = state.stagedAttachments,
                customCommands = state.customCommands,
                filesEntries = state.filesEntries,
                customPresets = state.customPresets,
                showEmptyPresetsStrip = feedItems.isEmpty(),
                contextPercent = state.telemetry.contextPercent,
                mcpToolCount = mcpToolCount,
                externalPromptDraft = externalPromptDraft,
                promptFocusRequester = promptFocusRequester,
                onConsumeExternalPromptDraft = { externalPromptDraft = null },
                onSendPrompt = viewModel::sendPrompt,
                onStopActiveTurn = viewModel::stopActiveTurn,
                onStageAttachment = viewModel::stageAttachment,
                onRemoveStagedAttachment = viewModel::removeStagedAttachment,
                onLaunchVoiceBuddy = ::launchVoiceBuddy,
                onRunPreset = viewModel::runPromptPreset,
                onOpenTerminal = { showTerminalSheet = true },
                onOpenContext = {
                    viewModel.loadContextBreakdown()
                    showContextSheet = true
                },
                onOpenMcp = {
                    viewModel.loadMcpServers()
                    showMcpSheet = true
                },
                onOpenPresets = { showPresetsSheet = true },
                onOpenMemory = {
                    viewModel.loadMemory()
                    showMemorySheet = true
                },
            )
        }

        state.pendingApproval?.let { approval ->
            ApprovalBottomSheet(
                approval = approval,
                onDecision = viewModel::respondApproval,
            )
        }

        state.pendingPlan?.let { plan ->
            PlanReviewSheet(
                plan = plan,
                onDecision = viewModel::respondPlan,
            )
        }

        if (showTodosSheet) {
            TodosBottomSheet(todos = state.todos, onDismiss = { showTodosSheet = false })
        }

        if (showTasksSheet) {
            TasksAndSubagentsSheet(
                tasks = state.backgroundTasks,
                subagents = state.subagents,
                isTurnRunning = state.isTurnRunning,
                onStopTurn = {
                    haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                    viewModel.stopActiveTurn()
                },
                onKillTask = viewModel::killBackgroundTask,
                onKillAllTasks = {
                    haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                    viewModel.killAllBackgroundTasks()
                },
                onDismiss = { showTasksSheet = false },
            )
        }

        if (showUndoSheet) {
            UndoCheckpointSheet(
                checkpoints = state.checkpoints,
                onSelectCheckpoint = viewModel::undoToCheckpoint,
                onDismiss = { showUndoSheet = false },
            )
        }

        if (showMemorySheet) {
            ProjectMemorySheet(
                filename = state.memoryFilename,
                content = state.memoryContent,
                isLoading = state.isLoadingMemory,
                isSaving = state.isSavingMemory,
                onSave = { updated ->
                    viewModel.saveMemory(updated)
                    showMemorySheet = false
                },
                onAutoGenerate = { viewModel.initMemory() },
                onRefresh = { viewModel.loadMemory() },
                onDismiss = { showMemorySheet = false },
            )
        }

        if (showContextSheet) {
            ContextInspectorSheet(
                breakdown = state.contextBreakdown,
                telemetry = state.telemetry,
                dynamicContextEnabled = state.dynamicContextEnabled,
                effectiveContextTokens = state.effectiveContextTokens,
                configuredMaxContextTokens = state.configuredMaxContextTokens,
                contextTier = state.contextTier,
                isLoading = state.isLoadingContext,
                isTurnRunning = state.isTurnRunning,
                onToggleDynamicContext = { enabled -> viewModel.toggleDynamicContext(enabled) },
                onRefresh = { viewModel.loadContextBreakdown() },
                onCompactContext = { viewModel.compactContextNow() },
                onRunDoctor = { viewModel.sendPrompt("/doctor") },
                onDismiss = { showContextSheet = false },
            )
        }

        if (voiceState.phase != VoiceBuddyPhase.OFF) {
            val liveStream by viewModel.liveStreamState.collectAsStateWithLifecycle()
            val boundVoiceActivity = if (liveStream.streamSessionId == state.sessionId) liveStream.liveActivity else null
            VoiceBuddyOverlay(
                voiceState = voiceState,
                liveActivity = boundVoiceActivity ?: state.liveActivity,
                isTurnRunning = state.isTurnRunning,
                activePreviews = state.previews,
                modelDisplayName = displayModelName,
                onInterruptAndListen = { voiceController.interruptAndListen() },
                onPause = { voiceController.pauseListening() },
                onStopTurn = {
                    haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                    viewModel.stopActiveTurn()
                    voiceController.pauseListening()
                },
                onCycleSpeed = { voiceController.cycleSpeechRate() },
                onToggleAutoContinue = { voiceController.toggleAutoContinue() },
                onToggleAnnounceProgress = { voiceController.toggleAnnounceProgress() },
                onOpenPreview = { preview ->
                    voiceController.pauseListening()
                    viewModel.openExistingPreview(preview)
                },
                onExit = { voiceController.exitHandsFreeSession() },
            )
        }

        state.viewingTurnDiff?.let { diff ->
            TurnDiffBottomSheet(
                diff = diff,
                onUndo = viewModel::undoTurnCheckpoint,
                onDismiss = viewModel::closeTurnDiff,
            )
        }

        if (showTerminalSheet) {
            MobileTerminalDrawerSheet(
                entries = state.terminalEntries,
                activeRunId = state.activeTerminalRunId,
                history = state.terminalHistory,
                onRunCommand = viewModel::runTerminalCommand,
                onCancelCommand = viewModel::cancelTerminalCommand,
                onClear = viewModel::clearTerminal,
                onAskAgentToFix = { fixPrompt ->
                    showTerminalSheet = false
                    viewModel.sendPrompt(fixPrompt)
                },
                onDismiss = { showTerminalSheet = false },
            )
        }

        if (showMcpSheet) {
            McpManagerSheet(
                servers = state.mcpServers,
                templates = state.mcpTemplates,
                isLoading = state.isLoadingMcp,
                errorMessage = state.mcpError,
                onRefresh = viewModel::reloadMcpServers,
                onSaveServer = viewModel::saveMcpServer,
                onDeleteServer = viewModel::deleteMcpServer,
                onToggleServer = viewModel::toggleMcpServer,
                onDismiss = { showMcpSheet = false },
            )
        }

        if (showPresetsSheet) {
            PresetsManagerSheet(
                customPresets = state.customPresets,
                onRunPreset = { title, prompt, mode, model ->
                    if (prompt.endsWith(" ")) {
                        externalPromptDraft = System.currentTimeMillis() to prompt
                    } else {
                        viewModel.runPromptPreset(title, prompt, mode, model)
                    }
                },
                onSavePreset = viewModel::savePromptPreset,
                onDeletePreset = viewModel::deletePromptPreset,
                onDismiss = { showPresetsSheet = false },
            )
        }

        zoomedScreenshot?.let { shot ->
            ScreenshotFullscreenDialog(
                screenshot = shot,
                serverBaseUrl = state.serverBaseUrl,
                authToken = state.serverAuthToken,
                onDismiss = { zoomedScreenshot = null },
            )
        }

        if (state.showPreviewModal) {
            PreviewOverlayScreen(
                activePreview = state.activePreview,
                activePreviewUrl = state.activePreviewUrl,
                previews = state.previews,
                detectedPorts = state.detectedPorts,
                staticPreviewEntry = state.staticPreviewEntry,
                isLoading = state.isLoadingPreviews,
                errorMessage = state.previewError,
                onSelectPreview = viewModel::openExistingPreview,
                onLaunchPort = { port, title -> viewModel.launchPortPreview(port, title) },
                onLaunchStatic = { entry, title -> viewModel.launchStaticPreview(entry, title) },
                onRefreshScan = viewModel::refreshPreviews,
                onSendErrorToEnvo = viewModel::sendPreviewErrorToChat,
                onDismiss = viewModel::dismissPreviewModal,
            )
        }
    }
}

@Composable
private fun LiveStreamAutoScrollObserver(
    liveStreamFlow: StateFlow<LiveStreamUiState>,
    sessionId: String?,
    feedItemCount: Int,
    listState: LazyListState,
    isNearBottom: () -> Boolean,
) {
    val live by liveStreamFlow.collectAsStateWithLifecycle()
    val isBound = sessionId != null && live.streamSessionId == sessionId
    val contentBucket = if (isBound) live.streamingContent.length / 160 else 0
    val thinkBucket = if (isBound) live.streamingThinking.length / 160 else 0
    val draftBucket = if (isBound) (live.liveToolDraft?.code?.length ?: 0) / 220 else 0
    val activityLabel = if (isBound) live.liveActivity?.label else null
    val isRunning = isBound && live.isTurnRunning

    LaunchedEffect(feedItemCount, contentBucket, thinkBucket, draftBucket, activityLabel, isRunning) {
        if (listState.isScrollInProgress || !isNearBottom()) return@LaunchedEffect
        delay(80L)
        if (listState.isScrollInProgress || !isNearBottom()) return@LaunchedEffect
        val total = listState.layoutInfo.totalItemsCount
        if (total > 0) {
            listState.scrollToItem(total - 1)
        }
    }
}

@Composable
private fun LiveStreamProgressHairline(
    liveStreamFlow: StateFlow<LiveStreamUiState>,
    sessionId: String?,
    contextPercent: Float,
    onClickContext: () -> Unit,
) {
    val live by liveStreamFlow.collectAsStateWithLifecycle()
    val isStreaming = sessionId != null && live.streamSessionId == sessionId && live.isTurnRunning
    val ctxFraction = (contextPercent / 100f).coerceIn(0f, 1f)

    if (isStreaming) {
        LinearProgressIndicator(
            color = EmeraldBright,
            trackColor = ObsidianSurface,
            modifier = Modifier
                .fillMaxWidth()
                .height(2.dp),
        )
    } else if (ctxFraction > 0.01f) {
        LinearProgressIndicator(
            progress = { ctxFraction },
            color = if (ctxFraction >= 0.7f) AmberSecondary else EmeraldPrimary,
            trackColor = ObsidianSurface,
            modifier = Modifier
                .fillMaxWidth()
                .height(2.dp)
                .clickable(onClick = onClickContext),
        )
    } else {
        HorizontalDivider(color = ObsidianBorderSubtle)
    }
}

@Composable
private fun LiveStreamFeedFooter(
    liveStreamFlow: StateFlow<LiveStreamUiState>,
    sessionId: String?,
    modelDisplayName: String,
    permissionMode: String,
    todos: List<TodoItemPayload>,
    hasRunningToolRow: Boolean,
) {
    val live by liveStreamFlow.collectAsStateWithLifecycle()
    if (sessionId == null || live.streamSessionId != sessionId) return

    val boundContent = live.streamingContent
    val boundThinking = live.streamingThinking
    val boundIsTurnRunning = live.isTurnRunning
    val boundActivity = live.liveActivity
    val boundToolDraft = live.liveToolDraft

    val showLiveStream = boundContent.isNotEmpty() || boundThinking.isNotEmpty()
    val alreadyShowingLiveThinking = boundThinking.isNotEmpty() &&
        boundContent.isEmpty() &&
        boundToolDraft == null &&
        (boundActivity == null || boundActivity.phase in setOf("thinking", "connecting", "planning"))

    val showLiveActionRow = boundIsTurnRunning &&
        !alreadyShowingLiveThinking &&
        (!hasRunningToolRow || boundToolDraft != null)

    if (!showLiveStream && !showLiveActionRow) return

    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        if (showLiveStream) {
            AssistantResponseCard(
                content = boundContent,
                thinking = boundThinking,
                modelDisplayName = modelDisplayName,
                isStreaming = true,
                isPlanMode = permissionMode == "plan",
                thinkingStartedAtMs = live.thinkingStartedAtMs,
                thinkingDurationSec = live.thinkingDurationSec,
            )
        }
        if (showLiveActionRow) {
            LiveStudioActivityCard(
                activity = boundActivity,
                toolDraft = boundToolDraft,
                turnStartedAtMs = live.turnStartedAtMs,
                permissionMode = permissionMode,
                todos = todos,
            )
        }
    }
}

@Composable
private fun ChatMessageItem(
    message: ChatMessageEntity,
    modelDisplayName: String,
    isSpeaking: Boolean = false,
    onToggleSpeak: (() -> Unit)? = null,
    onRetry: (() -> Unit)? = null,
) {
    if (message.role == "user") {
        val parsedAttachments = remember(message.attachmentsSummary) {
            if (message.attachmentsSummary.isBlank()) emptyList()
            else message.attachmentsSummary.split("||").mapNotNull { entry ->
                val parts = entry.split("|")
                if (parts.size >= 2) Triple(parts[0], parts[1], parts.getOrNull(2)?.toLongOrNull() ?: 0L)
                else null
            }
        }
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(top = 6.dp),
            horizontalArrangement = Arrangement.End,
        ) {
            Surface(
                shape = RoundedCornerShape(20.dp, 20.dp, 6.dp, 20.dp),
                color = ObsidianSurfaceElevated,
                border = BorderStroke(1.dp, EmeraldPrimary.copy(alpha = 0.28f)),
                modifier = Modifier.widthIn(max = 320.dp),
            ) {
                Column(
                    modifier = Modifier.padding(horizontal = 15.dp, vertical = 11.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    if (parsedAttachments.isNotEmpty()) {
                        Row(
                            modifier = Modifier.horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            parsedAttachments.forEach { (kind, name, _) ->
                                val chipColor = when (kind) {
                                    "pdf" -> PdfRed
                                    "docx" -> DocxBlue
                                    "image" -> CyanTertiary
                                    "code" -> EmeraldBright
                                    else -> InkSecondary
                                }
                                Surface(
                                    shape = RoundedCornerShape(8.dp),
                                    color = ObsidianSurface,
                                    border = BorderStroke(1.dp, ObsidianBorder),
                                ) {
                                    Row(
                                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(5.dp),
                                    ) {
                                        Icon(
                                            imageVector = when (kind) {
                                                "pdf" -> Icons.Filled.PictureAsPdf
                                                "image" -> Icons.Filled.Image
                                                "code" -> Icons.Filled.Code
                                                else -> Icons.Filled.Description
                                            },
                                            contentDescription = null,
                                            tint = chipColor,
                                            modifier = Modifier.size(13.dp),
                                        )
                                        Text(
                                            text = name,
                                            style = MaterialTheme.typography.labelSmall,
                                            color = InkPrimary,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                            modifier = Modifier.widthIn(max = 140.dp),
                                        )
                                    }
                                }
                            }
                        }
                    }

                    Text(
                        text = message.content.replace("\r\n", "\n"),
                        style = MaterialTheme.typography.bodyLarge,
                        lineHeight = 22.sp,
                        color = InkPrimary,
                    )
                }
            }
        }
    } else {
        AssistantResponseCard(
            content = message.content,
            thinking = message.thinking,
            modelDisplayName = modelDisplayName,
            isStreaming = false,
            isSpeaking = isSpeaking,
            onToggleSpeak = onToggleSpeak,
            onRetry = onRetry,
        )
    }
}

@Composable
private fun AssistantResponseCard(
    content: String,
    thinking: String,
    @Suppress("UNUSED_PARAMETER") modelDisplayName: String,
    isStreaming: Boolean,
    isPlanMode: Boolean = false,
    thinkingStartedAtMs: Long? = null,
    thinkingDurationSec: Int = 0,
    isSpeaking: Boolean = false,
    onToggleSpeak: (() -> Unit)? = null,
    onRetry: (() -> Unit)? = null,
) {
    val clipboard = LocalClipboardManager.current
    var copied by remember(content) { mutableStateOf(false) }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 4.dp, vertical = 2.dp)
            .testTag(if (isStreaming) "assistant_stream_card" else "assistant_message_card"),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        if (thinking.isNotBlank()) {
            ThinkingAccordion(
                thinking = thinking,
                isStreaming = isStreaming && content.isEmpty(),
                isPlanMode = isPlanMode,
                startedAtMs = if (isStreaming) thinkingStartedAtMs else null,
                durationSec = if (isStreaming) thinkingDurationSec else 0,
            )
        }

        if (content.isNotBlank()) {
            StreamingMarkdownContent(
                markdown = content,
                isStreaming = isStreaming,
            )
        }

        if (!isStreaming && content.isNotBlank()) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp),
                modifier = Modifier.padding(top = 2.dp),
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier
                        .clip(RoundedCornerShape(8.dp))
                        .clickable {
                            clipboard.setText(AnnotatedString(content))
                            copied = true
                        }
                        .padding(horizontal = 6.dp, vertical = 4.dp),
                ) {
                    Icon(
                        imageVector = if (copied) Icons.Filled.CheckCircle else Icons.Filled.ContentCopy,
                        contentDescription = "Copy response",
                        tint = if (copied) EmeraldBright else InkMuted,
                        modifier = Modifier.size(14.dp),
                    )
                    Spacer(Modifier.width(4.dp))
                    Text(
                        text = if (copied) "Copied" else "Copy",
                        style = MaterialTheme.typography.labelSmall,
                        color = if (copied) EmeraldBright else InkMuted,
                    )
                }

                if (onToggleSpeak != null) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier
                            .clip(RoundedCornerShape(8.dp))
                            .clickable(onClick = onToggleSpeak)
                            .padding(horizontal = 6.dp, vertical = 4.dp)
                            .testTag("assistant_speak_button"),
                    ) {
                        Icon(
                            imageVector = if (isSpeaking) Icons.Filled.StopCircle else Icons.Filled.VolumeUp,
                            contentDescription = if (isSpeaking) "Stop reading aloud" else "Read response aloud",
                            tint = if (isSpeaking) EmeraldBright else InkMuted,
                            modifier = Modifier.size(14.dp),
                        )
                        Spacer(Modifier.width(4.dp))
                        Text(
                            text = if (isSpeaking) "Stop" else "Listen",
                            style = MaterialTheme.typography.labelSmall,
                            color = if (isSpeaking) EmeraldBright else InkMuted,
                            fontWeight = if (isSpeaking) FontWeight.SemiBold else FontWeight.Normal,
                        )
                    }
                }

                if (onRetry != null) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier
                            .clip(RoundedCornerShape(8.dp))
                            .clickable(onClick = onRetry)
                            .padding(horizontal = 6.dp, vertical = 4.dp)
                            .testTag("assistant_retry_button"),
                    ) {
                        Icon(
                            imageVector = Icons.Filled.Replay,
                            contentDescription = "Retry last prompt",
                            tint = InkMuted,
                            modifier = Modifier.size(14.dp),
                        )
                        Spacer(Modifier.width(4.dp))
                        Text(
                            text = "Retry",
                            style = MaterialTheme.typography.labelSmall,
                            color = InkMuted,
                        )
                    }
                }
            }
        }
    }
}
