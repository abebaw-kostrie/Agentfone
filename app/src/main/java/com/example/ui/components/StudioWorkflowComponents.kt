package com.example.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Bolt
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Difference
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.material.icons.filled.PhotoCamera
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Psychology
import androidx.compose.material.icons.filled.Undo
import androidx.compose.material.icons.filled.ZoomIn
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import coil.compose.AsyncImage
import coil.request.ImageRequest
import com.example.data.remote.TurnDiffFileItem
import com.example.data.remote.TurnDiffPayload
import com.example.data.remote.UiScreenshotPayload
import com.example.ui.theme.AmberBright
import com.example.ui.theme.AmberContainer
import com.example.ui.theme.ChatGptOnPrimary
import com.example.ui.theme.ChatGptPrimary
import com.example.ui.theme.ChatGptSecondarySurface
import com.example.ui.theme.CrimsonContainer
import com.example.ui.theme.CrimsonError
import com.example.ui.theme.CyanContainer
import com.example.ui.theme.CyanTertiary
import com.example.ui.theme.DiffAddBackground
import com.example.ui.theme.DiffAddText
import com.example.ui.theme.DiffHunkBackground
import com.example.ui.theme.DiffHunkText
import com.example.ui.theme.DiffRemoveBackground
import com.example.ui.theme.DiffRemoveText
import com.example.ui.theme.EmeraldBright
import com.example.ui.theme.EmeraldContainer
import com.example.ui.theme.EmeraldPrimary
import com.example.ui.theme.EnvoBranding
import com.example.ui.theme.InkMuted
import com.example.ui.theme.InkPrimary
import com.example.ui.theme.InkSecondary
import com.example.ui.theme.JetBrainsMonoFontFamily
import com.example.ui.theme.ObsidianBorder
import com.example.ui.theme.ObsidianBorderSubtle
import com.example.ui.theme.ObsidianCanvas
import com.example.ui.theme.ObsidianSurface
import com.example.ui.theme.ObsidianSurfaceElevated
import com.example.ui.theme.OnEmerald
import com.example.ui.viewmodel.PlanApprovalUi

/**
 * Sticky One-Tap Plan Approval Bar docked above the composer after a Plan Mode turn completes.
 * Recommends Envo-V1 Flash (Sol) for standard plans or Envo-V1 Pro (Astra) for complex plans,
 * while letting the user flip between them in 1 tap before approving.
 */
@Composable
fun PlanApprovalBar(
    approval: PlanApprovalUi,
    onToggleModel: () -> Unit,
    onApproveAndBuild: () -> Unit,
    onRevise: () -> Unit,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val haptics = LocalHapticFeedback.current
    val isProSelected = approval.selectedModel == "planner"
    val selectedDisplay = EnvoBranding.displayModelName(approval.selectedModel)
    val recommendedDisplay = EnvoBranding.displayModelName(approval.recommendedModel)

    Surface(
        shape = RoundedCornerShape(18.dp),
        color = ObsidianSurfaceElevated,
        border = BorderStroke(1.dp, EmeraldPrimary.copy(alpha = 0.55f)),
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 14.dp, vertical = 4.dp)
            .testTag("plan_approval_bar"),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Surface(
                    shape = CircleShape,
                    color = EmeraldContainer,
                    border = BorderStroke(1.dp, EmeraldBright.copy(alpha = 0.4f)),
                ) {
                    Text(
                        text = if (approval.stepCount > 0) "PLAN READY · ${approval.stepCount} STEPS" else "PLAN READY",
                        style = MaterialTheme.typography.labelSmall,
                        fontSize = 10.sp,
                        fontWeight = FontWeight.Bold,
                        color = EmeraldBright,
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
                    )
                }
                Text(
                    text = "Rec: $recommendedDisplay",
                    style = MaterialTheme.typography.labelSmall,
                    color = InkSecondary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                IconButton(
                    onClick = onDismiss,
                    modifier = Modifier
                        .size(28.dp)
                        .testTag("plan_approval_dismiss"),
                ) {
                    Icon(
                        imageVector = Icons.Filled.Close,
                        contentDescription = "Dismiss plan approval bar",
                        tint = InkMuted,
                        modifier = Modifier.size(16.dp),
                    )
                }
            }

            if (approval.reason.isNotBlank()) {
                Text(
                    text = approval.reason,
                    style = MaterialTheme.typography.labelSmall,
                    color = InkMuted,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                // 1-Tap Flash (Sol) / Pro (Astra) toggle chip
                Surface(
                    shape = RoundedCornerShape(10.dp),
                    color = if (isProSelected) CyanContainer else ChatGptSecondarySurface,
                    border = BorderStroke(
                        1.dp,
                        if (isProSelected) CyanTertiary.copy(alpha = 0.6f) else ObsidianBorder,
                    ),
                    modifier = Modifier
                        .clip(RoundedCornerShape(10.dp))
                        .clickable {
                            haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                            onToggleModel()
                        }
                        .testTag("plan_approval_model_toggle"),
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        Icon(
                            imageVector = if (isProSelected) Icons.Filled.Psychology else Icons.Filled.Bolt,
                            contentDescription = "Switch build model",
                            tint = if (isProSelected) CyanTertiary else EmeraldBright,
                            modifier = Modifier.size(15.dp),
                        )
                        Text(
                            text = if (isProSelected) "Pro" else "Flash",
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.SemiBold,
                            color = InkPrimary,
                        )
                    }
                }

                // Revise shortcut
                OutlinedButton(
                    onClick = onRevise,
                    shape = RoundedCornerShape(10.dp),
                    border = BorderStroke(1.dp, ObsidianBorder),
                    modifier = Modifier
                        .height(40.dp)
                        .testTag("plan_approval_revise"),
                ) {
                    Icon(
                        imageVector = Icons.Filled.Edit,
                        contentDescription = null,
                        tint = InkSecondary,
                        modifier = Modifier.size(14.dp),
                    )
                    Spacer(Modifier.width(4.dp))
                    Text("Revise", style = MaterialTheme.typography.labelMedium, color = InkPrimary)
                }

                // Primary Approve & Build CTA
                Button(
                    onClick = {
                        haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                        onApproveAndBuild()
                    },
                    shape = RoundedCornerShape(10.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = EmeraldPrimary,
                        contentColor = OnEmerald,
                    ),
                    modifier = Modifier
                        .weight(1f)
                        .height(40.dp)
                        .testTag("plan_approval_confirm"),
                ) {
                    Icon(
                        imageVector = Icons.Filled.PlayArrow,
                        contentDescription = null,
                        modifier = Modifier.size(16.dp),
                    )
                    Spacer(Modifier.width(4.dp))
                    Text(
                        text = "Approve & Build",
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            Text(
                text = "Will switch to accept-edits with $selectedDisplay",
                style = MaterialTheme.typography.labelSmall,
                fontSize = 10.5.sp,
                color = InkMuted,
            )
        }
    }
}

/**
 * Compact inline pill appended after a coding turn summarizing modified files, +additions / -deletions,
 * with instant View Diff and One-Tap Undo buttons.
 */
@Composable
fun TurnDiffSummaryPill(
    diff: TurnDiffPayload,
    onViewDiff: () -> Unit,
    onUndo: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val haptics = LocalHapticFeedback.current
    var showUndoConfirm by remember { mutableStateOf(false) }

    Surface(
        shape = RoundedCornerShape(14.dp),
        color = ObsidianSurface,
        border = BorderStroke(1.dp, ObsidianBorder),
        modifier = modifier
            .fillMaxWidth()
            .testTag("turn_diff_pill_${diff.turnIndex}"),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 9.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Icon(
                imageVector = Icons.Filled.Difference,
                contentDescription = null,
                tint = EmeraldBright,
                modifier = Modifier.size(16.dp),
            )
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = "${diff.filesChanged} file${if (diff.filesChanged == 1) "" else "s"} changed",
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = InkPrimary,
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        text = "+${diff.additions}",
                        fontFamily = JetBrainsMonoFontFamily,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Bold,
                        color = DiffAddText,
                    )
                    Text(
                        text = "-${diff.deletions}",
                        fontFamily = JetBrainsMonoFontFamily,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Bold,
                        color = DiffRemoveText,
                    )
                }
            }

            Surface(
                shape = RoundedCornerShape(8.dp),
                color = ChatGptSecondarySurface,
                border = BorderStroke(1.dp, ObsidianBorderSubtle),
                modifier = Modifier
                    .clip(RoundedCornerShape(8.dp))
                    .clickable {
                        haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                        onViewDiff()
                    }
                    .testTag("turn_diff_open_${diff.turnIndex}"),
            ) {
                Text(
                    text = "Diff",
                    style = MaterialTheme.typography.labelSmall,
                    fontWeight = FontWeight.SemiBold,
                    color = InkPrimary,
                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 7.dp),
                )
            }

            if (diff.checkpointId.isNotBlank()) {
                Surface(
                    shape = RoundedCornerShape(8.dp),
                    color = CrimsonContainer.copy(alpha = 0.7f),
                    border = BorderStroke(1.dp, CrimsonError.copy(alpha = 0.4f)),
                    modifier = Modifier
                        .clip(RoundedCornerShape(8.dp))
                        .clickable {
                            haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                            showUndoConfirm = true
                        }
                        .testTag("turn_diff_undo_${diff.turnIndex}"),
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 7.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        Icon(
                            imageVector = Icons.Filled.Undo,
                            contentDescription = "Undo turn changes",
                            tint = CrimsonError,
                            modifier = Modifier.size(13.dp),
                        )
                        Text(
                            text = "Undo",
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.SemiBold,
                            color = CrimsonError,
                        )
                    }
                }
            }
        }
    }

    if (showUndoConfirm) {
        AlertDialog(
            onDismissRequest = { showUndoConfirm = false },
            containerColor = ObsidianSurfaceElevated,
            title = { Text("Revert Turn Changes?", color = InkPrimary) },
            text = {
                Text(
                    "Rewind ${diff.filesChanged} modified file${if (diff.filesChanged == 1) "" else "s"} back to checkpoint ${diff.checkpointId}?",
                    color = InkSecondary,
                )
            },
            confirmButton = {
                Button(
                    onClick = {
                        showUndoConfirm = false
                        onUndo()
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = CrimsonError, contentColor = Color.White),
                ) {
                    Text("Revert")
                }
            },
            dismissButton = {
                TextButton(onClick = { showUndoConfirm = false }) {
                    Text("Cancel", color = InkSecondary)
                }
            },
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TurnDiffBottomSheet(
    diff: TurnDiffPayload,
    onUndo: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = ObsidianSurface,
        dragHandle = null,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .padding(horizontal = 16.dp, vertical = 14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Icon(Icons.Filled.Difference, contentDescription = null, tint = EmeraldBright)
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "Turn Changes (${diff.filesChanged} file${if (diff.filesChanged == 1) "" else "s"})",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold,
                        color = InkPrimary,
                    )
                    Text(
                        text = "+${diff.additions} additions · -${diff.deletions} deletions",
                        fontFamily = JetBrainsMonoFontFamily,
                        fontSize = 11.sp,
                        color = InkSecondary,
                    )
                }
                if (diff.checkpointId.isNotBlank()) {
                    OutlinedButton(
                        onClick = { onUndo(diff.checkpointId) },
                        border = BorderStroke(1.dp, CrimsonError.copy(alpha = 0.6f)),
                        shape = RoundedCornerShape(10.dp),
                        modifier = Modifier.testTag("turn_diff_sheet_undo"),
                    ) {
                        Icon(Icons.Filled.Undo, contentDescription = null, tint = CrimsonError, modifier = Modifier.size(15.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("Undo Turn", color = CrimsonError, style = MaterialTheme.typography.labelMedium)
                    }
                }
                IconButton(onClick = onDismiss) {
                    Icon(Icons.Filled.Close, contentDescription = "Close diff sheet", tint = InkSecondary)
                }
            }

            HorizontalDivider(color = ObsidianBorderSubtle)

            LazyColumn(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 480.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                items(diff.files, key = { it.path }) { file ->
                    DiffFileCard(file)
                }
            }
        }
    }
}

@Composable
private fun DiffFileCard(file: TurnDiffFileItem) {
    Surface(
        shape = RoundedCornerShape(12.dp),
        color = ObsidianCanvas,
        border = BorderStroke(1.dp, ObsidianBorder),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(modifier = Modifier.fillMaxWidth()) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(ObsidianSurfaceElevated)
                    .padding(horizontal = 10.dp, vertical = 7.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text(
                    text = file.path,
                    fontFamily = JetBrainsMonoFontFamily,
                    fontSize = 11.5.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = InkPrimary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                Text("+${file.additions}", fontFamily = JetBrainsMonoFontFamily, fontSize = 11.sp, color = DiffAddText)
                Text("-${file.deletions}", fontFamily = JetBrainsMonoFontFamily, fontSize = 11.sp, color = DiffRemoveText)
            }
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState())
                    .padding(vertical = 6.dp),
            ) {
                file.diff.lines().take(180).forEach { line ->
                    val (bg, fg) = when {
                        line.startsWith("+++") || line.startsWith("---") -> Color.Transparent to InkMuted
                        line.startsWith("@@") -> DiffHunkBackground to DiffHunkText
                        line.startsWith("+") -> DiffAddBackground to DiffAddText
                        line.startsWith("-") -> DiffRemoveBackground to DiffRemoveText
                        else -> Color.Transparent to InkSecondary
                    }
                    Text(
                        text = line.ifEmpty { " " },
                        fontFamily = JetBrainsMonoFontFamily,
                        fontSize = 11.sp,
                        lineHeight = 16.sp,
                        color = fg,
                        softWrap = false,
                        modifier = Modifier
                            .fillMaxWidth()
                            .background(bg)
                            .padding(horizontal = 10.dp, vertical = 1.dp),
                    )
                }
            }
        }
    }
}

/**
 * Inline Visual Verification Card displayed whenever the agent inspects a running web app
 * via `inspect_preview_ui`. Loads the PNG from the RDP server with Bearer auth and supports
 * tap-to-zoom full-screen inspection.
 */
@Composable
fun VisualScreenshotCard(
    screenshot: UiScreenshotPayload,
    serverBaseUrl: String,
    authToken: String,
    onZoom: (UiScreenshotPayload) -> Unit,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val resolvedUrl = remember(serverBaseUrl, screenshot.imageUrl) {
        val base = serverBaseUrl.trimEnd('/')
        val rel = if (screenshot.imageUrl.startsWith("/")) screenshot.imageUrl else "/${screenshot.imageUrl}"
        if (screenshot.imageUrl.startsWith("http")) screenshot.imageUrl else "$base$rel"
    }
    val imageRequest = remember(resolvedUrl, authToken) {
        ImageRequest.Builder(context)
            .data(resolvedUrl)
            .apply {
                if (authToken.isNotBlank()) {
                    addHeader("Authorization", "Bearer $authToken")
                }
            }
            .crossfade(true)
            .build()
    }

    val aspectRatio = remember(screenshot.width, screenshot.height) {
        val w = screenshot.width.coerceAtLeast(320).toFloat()
        val h = screenshot.height.coerceAtLeast(240).toFloat()
        (w / h).coerceIn(0.62f, 1.85f)
    }

    Surface(
        shape = RoundedCornerShape(14.dp),
        color = ObsidianSurface,
        border = BorderStroke(
            1.dp,
            if (screenshot.consoleErrors.isNotEmpty()) AmberBright.copy(alpha = 0.45f) else ObsidianBorder,
        ),
        modifier = modifier
            .fillMaxWidth()
            .testTag("visual_screenshot_card_${screenshot.screenshotId}"),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(10.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Icon(
                    imageVector = Icons.Filled.PhotoCamera,
                    contentDescription = null,
                    tint = CyanTertiary,
                    modifier = Modifier.size(16.dp),
                )
                Text(
                    text = screenshot.caption.ifBlank { "Visual UI Check" },
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.SemiBold,
                    color = InkPrimary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                Surface(
                    shape = CircleShape,
                    color = CyanContainer,
                ) {
                    Text(
                        text = buildString {
                            append(screenshot.viewport.uppercase())
                            if (screenshot.totalFrames > 1) {
                                append(" · ${screenshot.frameIndex}/${screenshot.totalFrames}")
                            }
                        },
                        fontFamily = JetBrainsMonoFontFamily,
                        fontSize = 9.5.sp,
                        fontWeight = FontWeight.Bold,
                        color = CyanTertiary,
                        modifier = Modifier.padding(horizontal = 7.dp, vertical = 3.dp),
                    )
                }
            }

            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 320.dp)
                    .aspectRatio(aspectRatio)
                    .clip(RoundedCornerShape(10.dp))
                    .background(ObsidianCanvas)
                    .clickable { onZoom(screenshot) }
                    .testTag("visual_screenshot_zoom_${screenshot.screenshotId}"),
            ) {
                AsyncImage(
                    model = imageRequest,
                    contentDescription = screenshot.caption.ifBlank { "Captured app UI screenshot" },
                    contentScale = ContentScale.Fit,
                    modifier = Modifier.fillMaxSize(),
                )
                Surface(
                    shape = CircleShape,
                    color = ObsidianCanvas.copy(alpha = 0.78f),
                    border = BorderStroke(1.dp, ObsidianBorder),
                    modifier = Modifier
                        .align(Alignment.BottomEnd)
                        .padding(8.dp),
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        Icon(Icons.Filled.ZoomIn, contentDescription = null, tint = InkPrimary, modifier = Modifier.size(13.dp))
                        Text(
                            text = "${screenshot.width}×${screenshot.height}",
                            fontFamily = JetBrainsMonoFontFamily,
                            fontSize = 10.sp,
                            color = InkSecondary,
                        )
                    }
                }
            }

            if (screenshot.consoleErrors.isNotEmpty()) {
                Surface(
                    shape = RoundedCornerShape(8.dp),
                    color = AmberContainer.copy(alpha = 0.6f),
                    border = BorderStroke(1.dp, AmberBright.copy(alpha = 0.35f)),
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 9.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Icon(Icons.Filled.ErrorOutline, contentDescription = null, tint = AmberBright, modifier = Modifier.size(14.dp))
                        Text(
                            text = "${screenshot.consoleErrors.size} browser console error${if (screenshot.consoleErrors.size == 1) "" else "s"}: ${screenshot.consoleErrors.first().take(90)}",
                            style = MaterialTheme.typography.labelSmall,
                            color = AmberBright,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            } else {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(5.dp),
                ) {
                    Icon(Icons.Filled.Check, contentDescription = null, tint = EmeraldBright, modifier = Modifier.size(13.dp))
                    Text(
                        text = "${screenshot.url} · 0 console errors (${screenshot.engine})",
                        style = MaterialTheme.typography.labelSmall,
                        color = InkMuted,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
    }
}

@Composable
fun ScreenshotFullscreenDialog(
    screenshot: UiScreenshotPayload,
    serverBaseUrl: String,
    authToken: String,
    onDismiss: () -> Unit,
) {
    val context = LocalContext.current
    val resolvedUrl = remember(serverBaseUrl, screenshot.imageUrl) {
        val base = serverBaseUrl.trimEnd('/')
        val rel = if (screenshot.imageUrl.startsWith("/")) screenshot.imageUrl else "/${screenshot.imageUrl}"
        if (screenshot.imageUrl.startsWith("http")) screenshot.imageUrl else "$base$rel"
    }
    val imageRequest = remember(resolvedUrl, authToken) {
        ImageRequest.Builder(context)
            .data(resolvedUrl)
            .apply {
                if (authToken.isNotBlank()) {
                    addHeader("Authorization", "Bearer $authToken")
                }
            }
            .build()
    }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false),
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(ObsidianCanvas.copy(alpha = 0.96f))
                .clickable(onClick = onDismiss),
        ) {
            AsyncImage(
                model = imageRequest,
                contentDescription = screenshot.caption,
                contentScale = ContentScale.Fit,
                modifier = Modifier
                    .fillMaxSize()
                    .padding(16.dp),
            )
            Surface(
                shape = CircleShape,
                color = ObsidianSurfaceElevated,
                border = BorderStroke(1.dp, ObsidianBorder),
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .padding(18.dp),
            ) {
                IconButton(onClick = onDismiss) {
                    Icon(Icons.Filled.Close, contentDescription = "Close screenshot viewer", tint = InkPrimary)
                }
            }
            Surface(
                shape = RoundedCornerShape(12.dp),
                color = ObsidianSurfaceElevated.copy(alpha = 0.92f),
                border = BorderStroke(1.dp, ObsidianBorder),
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .padding(18.dp),
            ) {
                Text(
                    text = "${screenshot.caption.ifBlank { screenshot.url }} · ${screenshot.width}×${screenshot.height}",
                    style = MaterialTheme.typography.labelSmall,
                    color = InkPrimary,
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                )
            }
        }
    }
}
