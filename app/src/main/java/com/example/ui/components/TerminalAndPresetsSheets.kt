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
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.BugReport
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.DeleteSweep
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.PhotoCamera
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Science
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material.icons.filled.Terminal
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.data.local.PromptPresetEntity
import com.example.ui.theme.AmberBright
import com.example.ui.theme.ChatGptOnPrimary
import com.example.ui.theme.ChatGptPrimary
import com.example.ui.theme.ChatGptSecondarySurface
import com.example.ui.theme.CrimsonContainer
import com.example.ui.theme.CrimsonError
import com.example.ui.theme.CyanTertiary
import com.example.ui.theme.EmeraldBright
import com.example.ui.theme.EmeraldContainer
import com.example.ui.theme.EmeraldPrimary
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
import com.example.ui.viewmodel.TerminalEntryUi

private val TERMINAL_QUICK_COMMANDS = listOf(
    "git status",
    "git diff --stat",
    "npm test",
    "pytest",
    "dir",
    "python --version",
)

data class BuiltinProjectPreset(
    val title: String,
    val prompt: String,
    val preferredMode: String = "",
    val preferredModel: String = "",
    val iconKey: String = "spark",
)

val BUILTIN_PROJECT_PRESETS = listOf(
    BuiltinProjectPreset(
        title = "Fix Build Errors",
        prompt = "Run the project build/tests, find every error, fix the root causes cleanly, and re-verify.",
        preferredMode = "accept-edits",
        preferredModel = "fast",
        iconKey = "bug",
    ),
    BuiltinProjectPreset(
        title = "Visual UI Check",
        prompt = "Start or locate the running web app, inspect the UI on mobile & desktop viewports with inspect_preview_ui, fix any visual layout issues or console errors, and confirm it looks polished.",
        preferredMode = "accept-edits",
        preferredModel = "fast",
        iconKey = "ui",
    ),
    BuiltinProjectPreset(
        title = "Plan Architecture",
        prompt = "Analyze this repository and create a crisp, step-by-step architectural plan for ",
        preferredMode = "plan",
        preferredModel = "planner",
        iconKey = "refactor",
    ),
    BuiltinProjectPreset(
        title = "Write Tests",
        prompt = "Write thorough unit and edge-case tests for the recent changes in this workspace and verify they pass.",
        preferredMode = "accept-edits",
        preferredModel = "fast",
        iconKey = "test",
    ),
)

private fun presetIcon(iconKey: String): Pair<ImageVector, Color> = when (iconKey) {
    "bug" -> Icons.Filled.BugReport to CrimsonError
    "ui" -> Icons.Filled.PhotoCamera to CyanTertiary
    "test" -> Icons.Filled.Science to EmeraldBright
    "refactor" -> Icons.Filled.Tune to AmberBright
    "terminal" -> Icons.Filled.Terminal to CyanTertiary
    else -> Icons.Filled.AutoAwesome to EmeraldBright
}

/**
 * Interactive Mobile Terminal Drawer executing live streaming shell commands directly in the RDP
 * workspace over WebSocket without triggering an LLM turn.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MobileTerminalDrawerSheet(
    entries: List<TerminalEntryUi>,
    activeRunId: String?,
    history: List<String>,
    onRunCommand: (String) -> Unit,
    onCancelCommand: () -> Unit,
    onClear: () -> Unit,
    onAskAgentToFix: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val haptics = LocalHapticFeedback.current
    var commandText by remember { mutableStateOf("") }
    val listState = rememberLazyListState()

    LaunchedEffect(entries.size, entries.lastOrNull()?.output?.length) {
        if (entries.isNotEmpty()) {
            listState.scrollToItem(entries.lastIndex)
        }
    }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = ObsidianCanvas,
        dragHandle = null,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .imePadding()
                .padding(horizontal = 14.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Icon(Icons.Filled.Terminal, contentDescription = null, tint = EmeraldBright, modifier = Modifier.size(19.dp))
                Text(
                    text = "RDP Workspace Terminal",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = InkPrimary,
                    modifier = Modifier.weight(1f),
                )
                if (activeRunId != null) {
                    Surface(
                        shape = CircleShape,
                        color = CrimsonContainer,
                        border = BorderStroke(1.dp, CrimsonError.copy(alpha = 0.5f)),
                        modifier = Modifier
                            .clip(CircleShape)
                            .clickable {
                                haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                                onCancelCommand()
                            }
                            .testTag("terminal_cancel_button"),
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(4.dp),
                        ) {
                            Icon(Icons.Filled.Stop, contentDescription = null, tint = CrimsonError, modifier = Modifier.size(13.dp))
                            Text("Stop", style = MaterialTheme.typography.labelSmall, color = CrimsonError, fontWeight = FontWeight.Bold)
                        }
                    }
                }
                IconButton(
                    onClick = onClear,
                    modifier = Modifier.testTag("terminal_clear_button"),
                ) {
                    Icon(Icons.Filled.DeleteSweep, contentDescription = "Clear terminal", tint = InkSecondary, modifier = Modifier.size(19.dp))
                }
                IconButton(onClick = onDismiss) {
                    Icon(Icons.Filled.Close, contentDescription = "Close terminal", tint = InkSecondary, modifier = Modifier.size(19.dp))
                }
            }

            // Quick commands + recent history chips
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                TERMINAL_QUICK_COMMANDS.forEach { cmd ->
                    Surface(
                        shape = CircleShape,
                        color = ObsidianSurfaceElevated,
                        border = BorderStroke(1.dp, ObsidianBorder),
                        modifier = Modifier
                            .clip(CircleShape)
                            .clickable {
                                haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                onRunCommand(cmd)
                            }
                            .testTag("terminal_quick_${cmd.replace(' ', '_')}"),
                    ) {
                        Text(
                            text = cmd,
                            fontFamily = JetBrainsMonoFontFamily,
                            fontSize = 11.sp,
                            color = InkPrimary,
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                        )
                    }
                }
                history.take(5).filterNot { it in TERMINAL_QUICK_COMMANDS }.forEach { histCmd ->
                    Surface(
                        shape = CircleShape,
                        color = ObsidianSurface,
                        border = BorderStroke(1.dp, ObsidianBorderSubtle),
                        modifier = Modifier
                            .clip(CircleShape)
                            .clickable { commandText = histCmd },
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 9.dp, vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(4.dp),
                        ) {
                            Icon(Icons.Filled.History, contentDescription = null, tint = InkMuted, modifier = Modifier.size(12.dp))
                            Text(
                                text = histCmd.take(24),
                                fontFamily = JetBrainsMonoFontFamily,
                                fontSize = 11.sp,
                                color = InkSecondary,
                            )
                        }
                    }
                }
            }

            // Streaming Terminal Log Pane
            Surface(
                shape = RoundedCornerShape(12.dp),
                color = ObsidianSurface,
                border = BorderStroke(1.dp, ObsidianBorder),
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 240.dp, max = 380.dp),
            ) {
                if (entries.isEmpty()) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(24.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            text = "Run live shell commands directly in your RDP workspace.\nTap a quick chip above or type below.",
                            fontFamily = JetBrainsMonoFontFamily,
                            fontSize = 12.sp,
                            color = InkMuted,
                        )
                    }
                } else {
                    LazyColumn(
                        state = listState,
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(10.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        items(entries, key = { it.runId }) { entry ->
                            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                                ) {
                                    Text(
                                        text = "$ ${entry.command}",
                                        fontFamily = JetBrainsMonoFontFamily,
                                        fontSize = 12.sp,
                                        fontWeight = FontWeight.Bold,
                                        color = EmeraldBright,
                                        modifier = Modifier.weight(1f),
                                    )
                                    if (entry.isRunning) {
                                        CircularProgressIndicator(
                                            modifier = Modifier.size(12.dp),
                                            strokeWidth = 1.6.dp,
                                            color = CyanTertiary,
                                        )
                                    } else if (entry.exitCode != null) {
                                        val ok = entry.exitCode == 0
                                        Text(
                                            text = if (ok) "ok · ${entry.durationMs}ms" else "exit ${entry.exitCode}",
                                            fontFamily = JetBrainsMonoFontFamily,
                                            fontSize = 10.sp,
                                            color = if (ok) InkMuted else CrimsonError,
                                        )
                                    }
                                }
                                if (entry.output.isNotBlank()) {
                                    Text(
                                        text = entry.output.trimEnd(),
                                        fontFamily = JetBrainsMonoFontFamily,
                                        fontSize = 11.5.sp,
                                        lineHeight = 16.sp,
                                        color = InkPrimary,
                                    )
                                }
                                if (!entry.isRunning && (entry.exitCode ?: 0) != 0) {
                                    Surface(
                                        shape = RoundedCornerShape(8.dp),
                                        color = EmeraldContainer,
                                        border = BorderStroke(1.dp, EmeraldBright.copy(alpha = 0.4f)),
                                        modifier = Modifier
                                            .clip(RoundedCornerShape(8.dp))
                                            .clickable {
                                                val snippet = entry.output.takeLast(1600)
                                                onAskAgentToFix(
                                                    "Fix the error from running `${entry.command}` (exit ${entry.exitCode}):\n```\n$snippet\n```",
                                                )
                                            }
                                            .testTag("terminal_ask_agent_fix_${entry.runId}"),
                                    ) {
                                        Row(
                                            modifier = Modifier.padding(horizontal = 9.dp, vertical = 5.dp),
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(5.dp),
                                        ) {
                                            Icon(Icons.Filled.AutoAwesome, contentDescription = null, tint = EmeraldBright, modifier = Modifier.size(13.dp))
                                            Text(
                                                text = "Ask Agentfone to Fix",
                                                style = MaterialTheme.typography.labelSmall,
                                                fontWeight = FontWeight.SemiBold,
                                                color = EmeraldBright,
                                            )
                                        }
                                    }
                                }
                                HorizontalDivider(color = ObsidianBorderSubtle)
                            }
                        }
                    }
                }
            }

            // Command Input Row
            Surface(
                shape = RoundedCornerShape(16.dp),
                color = ObsidianSurfaceElevated,
                border = BorderStroke(1.dp, ObsidianBorder),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 8.dp, vertical = 2.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = "$",
                        fontFamily = JetBrainsMonoFontFamily,
                        fontWeight = FontWeight.Bold,
                        color = EmeraldBright,
                        modifier = Modifier.padding(start = 6.dp),
                    )
                    TextField(
                        value = commandText,
                        onValueChange = { commandText = it },
                        placeholder = {
                            Text(
                                "Enter command (e.g. git log -5)…",
                                fontFamily = JetBrainsMonoFontFamily,
                                fontSize = 12.sp,
                                color = InkMuted,
                            )
                        },
                        singleLine = true,
                        textStyle = MaterialTheme.typography.bodySmall.copy(
                            fontFamily = JetBrainsMonoFontFamily,
                            color = InkPrimary,
                        ),
                        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send),
                        keyboardActions = KeyboardActions(
                            onSend = {
                                if (commandText.isNotBlank()) {
                                    onRunCommand(commandText)
                                    commandText = ""
                                }
                            },
                        ),
                        colors = TextFieldDefaults.colors(
                            focusedContainerColor = Color.Transparent,
                            unfocusedContainerColor = Color.Transparent,
                            focusedIndicatorColor = Color.Transparent,
                            unfocusedIndicatorColor = Color.Transparent,
                            cursorColor = EmeraldBright,
                        ),
                        modifier = Modifier
                            .weight(1f)
                            .testTag("terminal_command_input"),
                    )
                    IconButton(
                        onClick = {
                            if (commandText.isNotBlank()) {
                                haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                onRunCommand(commandText)
                                commandText = ""
                            }
                        },
                        modifier = Modifier
                            .size(40.dp)
                            .background(EmeraldPrimary, CircleShape)
                            .testTag("terminal_run_button"),
                    ) {
                        Icon(Icons.Filled.PlayArrow, contentDescription = "Run command", tint = OnEmerald, modifier = Modifier.size(19.dp))
                    }
                }
            }
        }
    }
}

/**
 * Horizontal strip of Built-in + Custom Room Project Presets shown on empty sessions.
 */
@Composable
fun ProjectPresetsStrip(
    customPresets: List<PromptPresetEntity>,
    onSelectPreset: (title: String, prompt: String, mode: String, model: String) -> Unit,
    onFillPrompt: (String) -> Unit,
    onOpenManager: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val haptics = LocalHapticFeedback.current
    Row(
        modifier = modifier
            .fillMaxWidth()
            .horizontalScroll(rememberScrollState())
            .padding(horizontal = 16.dp, vertical = 6.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        customPresets.forEach { preset ->
            val (icon, tint) = presetIcon(preset.iconKey)
            PresetPill(
                title = preset.title,
                icon = icon,
                tint = tint,
                testTag = "preset_custom_${preset.id}",
                onClick = {
                    haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                    if (preset.prompt.endsWith(" ")) {
                        onFillPrompt(preset.prompt)
                    } else {
                        onSelectPreset(preset.title, preset.prompt, preset.preferredMode, preset.preferredModel)
                    }
                },
            )
        }
        BUILTIN_PROJECT_PRESETS.forEach { preset ->
            val (icon, tint) = presetIcon(preset.iconKey)
            PresetPill(
                title = preset.title,
                icon = icon,
                tint = tint,
                testTag = "preset_builtin_${preset.title.lowercase().replace(' ', '_')}",
                onClick = {
                    haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                    if (preset.prompt.endsWith(" ")) {
                        onFillPrompt(preset.prompt)
                    } else {
                        onSelectPreset(preset.title, preset.prompt, preset.preferredMode, preset.preferredModel)
                    }
                },
            )
        }
        Surface(
            shape = CircleShape,
            color = ObsidianSurface,
            border = BorderStroke(1.dp, ObsidianBorder),
            modifier = Modifier
                .clip(CircleShape)
                .clickable(onClick = onOpenManager)
                .testTag("presets_manage_button"),
        ) {
            Row(
                modifier = Modifier.padding(horizontal = 12.dp, vertical = 9.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(5.dp),
            ) {
                Icon(Icons.Filled.Settings, contentDescription = "Manage presets", tint = InkSecondary, modifier = Modifier.size(14.dp))
                Text("Presets", style = MaterialTheme.typography.labelMedium, color = InkSecondary)
            }
        }
    }
}

@Composable
private fun PresetPill(
    title: String,
    icon: ImageVector,
    tint: Color,
    testTag: String,
    onClick: () -> Unit,
) {
    Surface(
        shape = CircleShape,
        color = ObsidianSurfaceElevated,
        border = BorderStroke(1.dp, ObsidianBorder),
        modifier = Modifier
            .clip(CircleShape)
            .clickable(onClick = onClick)
            .testTag(testTag),
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 13.dp, vertical = 9.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Icon(icon, contentDescription = null, tint = tint, modifier = Modifier.size(14.dp))
            Text(
                text = title,
                style = MaterialTheme.typography.labelMedium,
                color = InkPrimary,
                fontWeight = FontWeight.Medium,
            )
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PresetsManagerSheet(
    customPresets: List<PromptPresetEntity>,
    onRunPreset: (title: String, prompt: String, mode: String, model: String) -> Unit,
    onSavePreset: (title: String, prompt: String, mode: String, model: String, iconKey: String) -> Unit,
    onDeletePreset: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    var showAddDialog by remember { mutableStateOf(false) }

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
            ) {
                Text(
                    text = "Project Presets & Quick Prompts",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = InkPrimary,
                    modifier = Modifier.weight(1f),
                )
                Button(
                    onClick = { showAddDialog = true },
                    shape = CircleShape,
                    colors = ButtonDefaults.buttonColors(containerColor = ChatGptPrimary, contentColor = ChatGptOnPrimary),
                    modifier = Modifier.testTag("presets_add_new_button"),
                ) {
                    Icon(Icons.Filled.Add, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(4.dp))
                    Text("New", style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.Bold)
                }
                IconButton(onClick = onDismiss) {
                    Icon(Icons.Filled.Close, contentDescription = "Close presets", tint = InkSecondary)
                }
            }

            LazyColumn(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 440.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                if (customPresets.isNotEmpty()) {
                    item {
                        Text(
                            text = "MY SAVED PRESETS",
                            style = MaterialTheme.typography.labelSmall,
                            color = EmeraldBright,
                            fontWeight = FontWeight.Bold,
                        )
                    }
                    items(customPresets, key = { it.id }) { preset ->
                        PresetManagerRow(
                            title = preset.title,
                            prompt = preset.prompt,
                            badge = listOfNotNull(
                                preset.preferredMode.takeIf { it.isNotBlank() },
                                preset.preferredModel.takeIf { it.isNotBlank() }?.let {
                                    if (it == "planner") "Pro" else "Flash"
                                },
                            ).joinToString(" · "),
                            iconKey = preset.iconKey,
                            onRun = {
                                onRunPreset(preset.title, preset.prompt, preset.preferredMode, preset.preferredModel)
                                onDismiss()
                            },
                            onDelete = { onDeletePreset(preset.id) },
                        )
                    }
                }
                item {
                    Text(
                        text = "WORKSPACE PRESETS",
                        style = MaterialTheme.typography.labelSmall,
                        color = InkMuted,
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier.padding(top = 4.dp),
                    )
                }
                items(BUILTIN_PROJECT_PRESETS, key = { it.title }) { preset ->
                    PresetManagerRow(
                        title = preset.title,
                        prompt = preset.prompt,
                        badge = listOfNotNull(
                            preset.preferredMode.takeIf { it.isNotBlank() },
                            preset.preferredModel.takeIf { it.isNotBlank() }?.let {
                                if (it == "planner") "Pro" else "Flash"
                            },
                        ).joinToString(" · "),
                        iconKey = preset.iconKey,
                        onRun = {
                            onRunPreset(preset.title, preset.prompt, preset.preferredMode, preset.preferredModel)
                            onDismiss()
                        },
                        onDelete = null,
                    )
                }
            }
        }
    }

    if (showAddDialog) {
        AddPresetDialog(
            onSave = { title, prompt, mode, model, icon ->
                onSavePreset(title, prompt, mode, model, icon)
                showAddDialog = false
            },
            onDismiss = { showAddDialog = false },
        )
    }
}

@Composable
private fun PresetManagerRow(
    title: String,
    prompt: String,
    badge: String,
    iconKey: String,
    onRun: () -> Unit,
    onDelete: (() -> Unit)?,
) {
    val (icon, tint) = presetIcon(iconKey)
    Surface(
        shape = RoundedCornerShape(12.dp),
        color = ObsidianSurfaceElevated,
        border = BorderStroke(1.dp, ObsidianBorder),
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .clickable(onClick = onRun),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Icon(icon, contentDescription = null, tint = tint, modifier = Modifier.size(18.dp))
            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Text(title, style = MaterialTheme.typography.titleSmall, color = InkPrimary, fontWeight = FontWeight.SemiBold)
                    if (badge.isNotBlank()) {
                        Text(
                            text = badge,
                            style = MaterialTheme.typography.labelSmall,
                            color = CyanTertiary,
                            fontSize = 10.sp,
                        )
                    }
                }
                Text(
                    text = prompt,
                    style = MaterialTheme.typography.bodySmall,
                    color = InkSecondary,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            if (onDelete != null) {
                IconButton(onClick = onDelete) {
                    Icon(Icons.Filled.DeleteOutline, contentDescription = "Delete preset", tint = CrimsonError, modifier = Modifier.size(18.dp))
                }
            }
        }
    }
}

@Composable
private fun AddPresetDialog(
    onSave: (title: String, prompt: String, mode: String, model: String, iconKey: String) -> Unit,
    onDismiss: () -> Unit,
) {
    var title by remember { mutableStateOf("") }
    var prompt by remember { mutableStateOf("") }
    var selectedMode by remember { mutableStateOf("accept-edits") }
    var selectedModel by remember { mutableStateOf("fast") }

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = ObsidianSurfaceElevated,
        title = { Text("New Quick Prompt Preset", color = InkPrimary) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlinedTextField(
                    value = title,
                    onValueChange = { title = it },
                    label = { Text("Preset title") },
                    placeholder = { Text("e.g. Deploy & Smoke Test") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                OutlinedTextField(
                    value = prompt,
                    onValueChange = { prompt = it },
                    label = { Text("Prompt instructions") },
                    placeholder = { Text("What should Agentfone do when you tap this preset?") },
                    minLines = 3,
                    maxLines = 5,
                    modifier = Modifier.fillMaxWidth(),
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilterChip(
                        selected = selectedModel == "fast",
                        onClick = { selectedModel = "fast" },
                        label = { Text("Flash (Sol)") },
                    )
                    FilterChip(
                        selected = selectedModel == "planner",
                        onClick = { selectedModel = "planner" },
                        label = { Text("Pro (Astra)") },
                    )
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilterChip(
                        selected = selectedMode == "accept-edits",
                        onClick = { selectedMode = "accept-edits" },
                        label = { Text("Build") },
                    )
                    FilterChip(
                        selected = selectedMode == "plan",
                        onClick = { selectedMode = "plan" },
                        label = { Text("Plan") },
                    )
                }
            }
        },
        confirmButton = {
            Button(
                onClick = { onSave(title, prompt, selectedMode, selectedModel, "spark") },
                enabled = title.isNotBlank() && prompt.isNotBlank(),
                colors = ButtonDefaults.buttonColors(containerColor = EmeraldPrimary, contentColor = OnEmerald),
            ) {
                Text("Save Preset")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("Cancel", color = InkSecondary)
            }
        },
    )
}
