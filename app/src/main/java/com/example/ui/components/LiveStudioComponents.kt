package com.example.ui.components

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.Language
import androidx.compose.material.icons.filled.OpenInBrowser
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.data.remote.PreviewItemDto
import com.example.data.remote.TodoItemPayload
import com.example.ui.theme.AmberBright
import com.example.ui.theme.ChatGptOnPrimary
import com.example.ui.theme.ChatGptPrimary
import com.example.ui.theme.ChatGptSecondarySurface
import com.example.ui.theme.CyanTertiary
import com.example.ui.theme.EmeraldBright
import com.example.ui.theme.EmeraldContainer
import com.example.ui.theme.InkMuted
import com.example.ui.theme.InkPrimary
import com.example.ui.theme.InkSecondary
import com.example.ui.theme.JetBrainsMonoFontFamily
import com.example.ui.theme.ObsidianBorder
import com.example.ui.theme.ObsidianBorderSubtle
import com.example.ui.theme.ObsidianSurface
import com.example.ui.viewmodel.LiveActivityUi
import com.example.ui.viewmodel.LiveToolDraftUi
import kotlinx.coroutines.delay

/**
 * Sleek, borderless Antigravity-style live action trace row + streaming code rail.
 * Outputs what the agent/tool is doing right now in the same clean inline rhythm as tool rows,
 * with zero clunky multi-box stage bars.
 */
@Composable
fun LiveStudioActivityCard(
    activity: LiveActivityUi?,
    toolDraft: LiveToolDraftUi?,
    turnStartedAtMs: Long?,
    permissionMode: String = "ask",
    todos: List<TodoItemPayload> = emptyList(),
    @Suppress("UNUSED_PARAMETER") onStop: () -> Unit = {},
    modifier: Modifier = Modifier,
) {
    val haptics = LocalHapticFeedback.current
    var userToggledCode by remember { mutableStateOf(false) }
    var codeExpanded by remember { mutableStateOf(true) }

    val anchorMs = activity?.startedAtMs ?: turnStartedAtMs ?: remember { System.currentTimeMillis() }
    var elapsedSec by remember(anchorMs) {
        mutableIntStateOf(((System.currentTimeMillis() - anchorMs) / 1000L).toInt().coerceAtLeast(0))
    }
    LaunchedEffect(anchorMs) {
        while (true) {
            elapsedSec = ((System.currentTimeMillis() - anchorMs) / 1000L).toInt().coerceAtLeast(0)
            delay(1000L)
        }
    }

    val phase = when {
        toolDraft != null -> "drafting"
        activity != null -> activity.phase
        permissionMode == "plan" -> "planning"
        else -> "working"
    }
    val hasLiveCode = toolDraft != null && toolDraft.code.isNotBlank()
    LaunchedEffect(toolDraft?.toolId) {
        if (!userToggledCode) {
            codeExpanded = true
        }
    }

    val activeToolName = toolDraft?.name?.ifBlank { activity?.toolName.orEmpty() }
        ?: activity?.toolName.orEmpty()

    val accent = when {
        activeToolName in setOf("write_file", "edit_file", "multi_edit", "apply_patch") || phase == "drafting" -> EmeraldBright
        activeToolName in setOf("read_file", "read_symbol", "search", "search_output", "tool_search", "glob", "list_dir", "repo_map", "code_outline") -> CyanTertiary
        activeToolName in setOf("run_command", "task_start", "call_tool") || phase == "tool" -> CyanTertiary
        phase == "verifying" -> EmeraldBright
        phase == "retrying" -> AmberBright
        phase == "planning" || permissionMode == "plan" -> CyanTertiary
        else -> InkSecondary
    }

    val activeTodo = remember(todos) {
        todos.firstOrNull { it.status == "in_progress" }
            ?: todos.firstOrNull { it.status != "completed" }
    }
    val completedCount = remember(todos) { todos.count { it.status == "completed" } }

    // Build Antigravity two-tone (verb + monospace target) live step display
    val (actionVerb, actionTarget, actionMeta) = remember(toolDraft, activity, permissionMode, activeTodo, completedCount, todos.size) {
        when {
            toolDraft != null -> {
                val shortFile = toolDraft.target
                    .replace("\\", "/")
                    .split("/")
                    .takeLast(2)
                    .joinToString("/")
                    .ifBlank { toolDraft.name.replace('_', ' ') }
                val verb = when (toolDraft.name) {
                    "write_file" -> "Writing"
                    "edit_file", "multi_edit" -> "Editing"
                    "apply_patch" -> "Patching"
                    "run_command", "task_start" -> "Running"
                    "read_file" -> "Reading"
                    "read_symbol" -> "Reading symbol"
                    "code_outline" -> "Outlining"
                    "search", "search_output" -> "Searching"
                    "tool_search" -> "Finding tools"
                    else -> "Running"
                }
                val lines = if (toolDraft.lineCount > 0) "${toolDraft.lineCount} lines" else ""
                Triple(verb, shortFile, lines)
            }
            !activity?.toolName.isNullOrBlank() -> {
                val tName = activity!!.toolName
                val shortTarget = activity.target
                    .replace("\\", "/")
                    .let { raw ->
                        if (tName in setOf("run_command", "task_start")) raw.take(56)
                        else raw.split("/").takeLast(2).joinToString("/")
                    }
                    .ifBlank { activity.label }
                val verb = when (tName) {
                    "read_file", "read_document" -> "Reading"
                    "read_symbol" -> "Reading symbol"
                    "code_outline" -> "Outlining"
                    "search" -> "Searching"
                    "search_output" -> "Searching logs"
                    "tool_search" -> "Finding tools"
                    "call_tool" -> "Running"
                    "glob", "list_dir" -> "Listing"
                    "repo_map" -> "Mapping"
                    "write_file" -> "Writing"
                    "edit_file", "multi_edit" -> "Editing"
                    "apply_patch" -> "Patching"
                    "delete_file" -> "Deleting"
                    "run_command", "task_start" -> "Running"
                    "git_helper" -> "Git"
                    "web_search", "web_fetch" -> "Fetching"
                    "inspect_preview_ui" -> "Inspecting UI"
                    "open_preview", "web_preview_open" -> "Opening preview"
                    else -> tName.removePrefix("mcp__").replace("__", " · ").replace('_', ' ')
                        .replaceFirstChar { it.uppercase() }
                }
                Triple(verb, shortTarget, "")
            }
            !activity?.label.isNullOrBlank() -> {
                val lbl = activity!!.label
                val stepMeta = if (activeTodo != null && todos.isNotEmpty()) {
                    "Step ${(completedCount + 1).coerceAtMost(todos.size)}/${todos.size}"
                } else ""
                Triple(lbl, "", stepMeta)
            }
            activeTodo != null -> {
                val stepNum = (completedCount + 1).coerceAtMost(todos.size)
                Triple("Step $stepNum/${todos.size}", activeTodo.content, "")
            }
            permissionMode == "plan" -> Triple("Planning architecture & steps…", "", "")
            else -> Triple("Working…", "", "")
        }
    }

    val infinite = rememberInfiniteTransition(label = "antigravity_live_pulse")
    val pulseAlpha by infinite.animateFloat(
        initialValue = 0.45f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(
            animation = tween(800),
            repeatMode = RepeatMode.Reverse,
        ),
        label = "pulse_alpha",
    )

    val formattedTimer = remember(elapsedSec) {
        when {
            elapsedSec <= 0 -> ""
            elapsedSec < 60 -> "${elapsedSec}s"
            else -> "${elapsedSec / 60}:${(elapsedSec % 60).toString().padStart(2, '0')}"
        }
    }

    Column(
        modifier = modifier
            .fillMaxWidth()
            .testTag("live_studio_activity_card"),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        // Borderless Antigravity inline step trace line (matches CollapsibleToolCard rhythm)
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(10.dp))
                .clickable(enabled = hasLiveCode) {
                    haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                    userToggledCode = true
                    codeExpanded = !codeExpanded
                }
                .padding(horizontal = 4.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            CircularProgressIndicator(
                strokeWidth = 1.8.dp,
                color = accent,
                modifier = Modifier.size(14.dp),
            )

            Row(
                modifier = Modifier.weight(1f),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                AnimatedContent(
                    targetState = actionVerb to actionTarget,
                    transitionSpec = { fadeIn(tween(140)) togetherWith fadeOut(tween(100)) },
                    label = "antigravity_step_swap",
                    modifier = Modifier.weight(1f, fill = false),
                ) { (verb, target) ->
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Text(
                            text = verb,
                            style = MaterialTheme.typography.bodySmall,
                            fontWeight = FontWeight.Medium,
                            color = if (phase == "retrying") AmberBright else InkSecondary.copy(alpha = 0.78f + (pulseAlpha * 0.22f)),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = if (target.isBlank()) Modifier.weight(1f, fill = false) else Modifier,
                        )
                        if (target.isNotBlank()) {
                            Surface(
                                shape = RoundedCornerShape(6.dp),
                                color = ObsidianSurface.copy(alpha = 0.75f),
                                border = BorderStroke(1.dp, ObsidianBorderSubtle),
                                modifier = Modifier.weight(1f, fill = false),
                            ) {
                                Text(
                                    text = target,
                                    fontFamily = JetBrainsMonoFontFamily,
                                    fontSize = 11.5.sp,
                                    fontWeight = FontWeight.Medium,
                                    color = InkPrimary.copy(alpha = 0.94f),
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
                                )
                            }
                        }
                    }
                }
                if (actionMeta.isNotBlank()) {
                    Text(
                        text = actionMeta,
                        fontFamily = JetBrainsMonoFontFamily,
                        fontSize = 10.5.sp,
                        color = EmeraldBright,
                        maxLines = 1,
                    )
                }
            }

            if (formattedTimer.isNotBlank()) {
                Text(
                    text = formattedTimer,
                    fontFamily = JetBrainsMonoFontFamily,
                    fontSize = 10.5.sp,
                    color = InkMuted,
                )
            }

            if (hasLiveCode && toolDraft != null) {
                Row(
                    modifier = Modifier
                        .clip(RoundedCornerShape(6.dp))
                        .clickable {
                            haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                            userToggledCode = true
                            codeExpanded = !codeExpanded
                        }
                        .padding(horizontal = 4.dp, vertical = 2.dp)
                        .testTag("toggle_live_code_stream"),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(2.dp),
                ) {
                    Text(
                        text = if (codeExpanded) "Hide" else "Code",
                        style = MaterialTheme.typography.labelSmall,
                        color = InkSecondary,
                    )
                    Icon(
                        imageVector = if (codeExpanded) Icons.Filled.ExpandLess else Icons.Filled.ExpandMore,
                        contentDescription = if (codeExpanded) "Hide live code" else "View live code",
                        tint = InkSecondary,
                        modifier = Modifier.size(14.dp),
                    )
                }
            }
        }

        // Live Streaming Code Preview with Antigravity vertical rail
        AnimatedVisibility(
            visible = hasLiveCode && codeExpanded && toolDraft != null,
            enter = expandVertically(spring(dampingRatio = 0.85f)) + fadeIn(),
            exit = shrinkVertically() + fadeOut(),
        ) {
            if (toolDraft != null) {
                val vScroll = rememberScrollState()
                val hScroll = rememberScrollState()
                val draftCode = remember(toolDraft.code) {
                    if (toolDraft.code.length > 2000) toolDraft.code.takeLast(2000) else toolDraft.code
                }
                LaunchedEffect(draftCode.length) {
                    if (!vScroll.isScrollInProgress) {
                        vScroll.scrollTo(vScroll.maxValue)
                    }
                }
                val railColor = EmeraldBright.copy(alpha = 0.55f)
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(start = 10.dp, top = 2.dp, bottom = 4.dp)
                        .drawBehind {
                            val barW = 2.dp.toPx()
                            drawRoundRect(
                                color = railColor,
                                topLeft = Offset.Zero,
                                size = Size(barW, size.height),
                                cornerRadius = CornerRadius(barW / 2f, barW / 2f),
                            )
                        }
                        .padding(start = 12.dp),
                ) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 56.dp, max = 185.dp)
                            .clip(RoundedCornerShape(10.dp))
                            .background(ObsidianSurface.copy(alpha = 0.72f))
                            .verticalScroll(vScroll)
                            .horizontalScroll(hScroll)
                            .padding(10.dp),
                    ) {
                        // Plain monospace during active streaming avoids main-thread syntax highlighter stalls
                        Text(
                            text = draftCode,
                            fontFamily = JetBrainsMonoFontFamily,
                            fontSize = 11.sp,
                            lineHeight = 16.sp,
                            color = InkPrimary.copy(alpha = 0.92f),
                            softWrap = false,
                        )
                    }
                }
            }
        }
    }
}

/**
 * Refined Antigravity-style inline preview card shown when Envo starts a web app server
 * or builds a static website.
 */
@Composable
fun LivePreviewReadyCard(
    preview: PreviewItemDto,
    onOpenInApp: () -> Unit,
    onOpenExternalBrowser: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val haptics = LocalHapticFeedback.current
    val isStatic = preview.kind == "static"
    val badgeText = if (isStatic) "STATIC SITE" else "LIVE :${preview.port}"

    Surface(
        modifier = modifier
            .fillMaxWidth()
            .testTag("live_preview_card_${preview.previewId}"),
        shape = RoundedCornerShape(14.dp),
        color = ObsidianSurface,
        border = BorderStroke(1.dp, ObsidianBorder),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Box(
                    modifier = Modifier
                        .size(36.dp)
                        .background(EmeraldContainer, RoundedCornerShape(10.dp)),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        imageVector = Icons.Filled.Language,
                        contentDescription = null,
                        tint = EmeraldBright,
                        modifier = Modifier.size(19.dp),
                    )
                }

                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(2.dp),
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Box(
                            modifier = Modifier
                                .size(6.dp)
                                .clip(CircleShape)
                                .background(EmeraldBright),
                        )
                        Text(
                            text = badgeText,
                            fontFamily = JetBrainsMonoFontFamily,
                            fontSize = 10.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = EmeraldBright,
                        )
                    }
                    Text(
                        text = preview.title.ifBlank { "Live Website Preview" },
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold,
                        color = InkPrimary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Surface(
                    shape = RoundedCornerShape(10.dp),
                    color = ChatGptPrimary,
                    modifier = Modifier
                        .weight(1f)
                        .clip(RoundedCornerShape(10.dp))
                        .clickable {
                            haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                            onOpenInApp()
                        }
                        .testTag("open_in_app_preview_${preview.previewId}"),
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 9.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.Center,
                    ) {
                        Icon(
                            imageVector = Icons.Filled.PlayArrow,
                            contentDescription = null,
                            tint = ChatGptOnPrimary,
                            modifier = Modifier.size(16.dp),
                        )
                        Spacer(Modifier.width(6.dp))
                        Text(
                            text = "Open Preview",
                            style = MaterialTheme.typography.labelLarge,
                            fontWeight = FontWeight.SemiBold,
                            color = ChatGptOnPrimary,
                        )
                    }
                }

                Surface(
                    shape = RoundedCornerShape(10.dp),
                    color = ChatGptSecondarySurface,
                    border = BorderStroke(1.dp, ObsidianBorderSubtle),
                    modifier = Modifier
                        .clip(RoundedCornerShape(10.dp))
                        .clickable {
                            haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                            onOpenExternalBrowser()
                        }
                        .testTag("open_external_browser_${preview.previewId}"),
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 9.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(5.dp),
                    ) {
                        Icon(
                            imageVector = Icons.Filled.OpenInBrowser,
                            contentDescription = "Open in phone browser",
                            tint = InkPrimary,
                            modifier = Modifier.size(15.dp),
                        )
                        Text(
                            text = "Browser",
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.Medium,
                            color = InkPrimary,
                        )
                    }
                }
            }
        }
    }
}
