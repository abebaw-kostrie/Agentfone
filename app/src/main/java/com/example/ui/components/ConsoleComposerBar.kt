package com.example.ui.components

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Bundle
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.ArrowUpward
import androidx.compose.material.icons.filled.AttachFile
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.BugReport
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Code
import androidx.compose.material.icons.filled.DataUsage
import androidx.compose.material.icons.filled.Description
import androidx.compose.material.icons.filled.Extension
import androidx.compose.material.icons.filled.GraphicEq
import androidx.compose.material.icons.filled.HealthAndSafety
import androidx.compose.material.icons.filled.Image
import androidx.compose.material.icons.filled.Memory
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.MicOff
import androidx.compose.material.icons.filled.PictureAsPdf
import androidx.compose.material.icons.filled.RateReview
import androidx.compose.material.icons.filled.Science
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material.icons.filled.Terminal
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import coil.compose.AsyncImage
import com.example.R
import com.example.data.local.PromptPresetEntity
import com.example.data.remote.FileEntryDto
import com.example.ui.theme.AmberBright
import com.example.ui.theme.ChatGptOnPrimary
import com.example.ui.theme.ChatGptPrimary
import com.example.ui.theme.ChatGptSecondarySurface
import com.example.ui.theme.CrimsonError
import com.example.ui.theme.CyanContainer
import com.example.ui.theme.CyanTertiary
import com.example.ui.theme.DocxBlue
import com.example.ui.theme.DocxContainer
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
import com.example.ui.theme.PdfContainer
import com.example.ui.theme.PdfRed
import com.example.ui.viewmodel.BUILTIN_SLASH_COMMANDS
import com.example.ui.viewmodel.PendingAttachmentUi
import com.example.ui.viewmodel.SlashCommandSpec

/**
 * Isolated composer bar so typing, slash/@file autocomplete, and opening the `+` Actions sheet
 * NEVER trigger recompositions of the chat message feed or top bar.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ConsoleComposerBar(
    sessionId: String?,
    isTurnRunning: Boolean,
    isUploadingAttachments: Boolean,
    stagedAttachments: List<PendingAttachmentUi>,
    customCommands: List<SlashCommandSpec>,
    filesEntries: List<FileEntryDto>,
    customPresets: List<PromptPresetEntity>,
    showEmptyPresetsStrip: Boolean,
    contextPercent: Float,
    mcpToolCount: Int,
    externalPromptDraft: Pair<Long, String>?,
    promptFocusRequester: FocusRequester,
    onConsumeExternalPromptDraft: () -> Unit,
    onSendPrompt: (String) -> Unit,
    onStopActiveTurn: () -> Unit,
    onStageAttachment: (Uri) -> Unit,
    onRemoveStagedAttachment: (String) -> Unit,
    onLaunchVoiceBuddy: () -> Unit,
    onRunPreset: (title: String, prompt: String, mode: String, model: String) -> Unit,
    onOpenTerminal: () -> Unit,
    onOpenContext: () -> Unit,
    onOpenMcp: () -> Unit,
    onOpenPresets: () -> Unit,
    onOpenMemory: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val haptics = LocalHapticFeedback.current

    var promptText by remember(sessionId) { mutableStateOf("") }
    var showActionsSheet by remember(sessionId) { mutableStateOf(false) }
    var isListeningVoice by remember(sessionId) { mutableStateOf(false) }

    LaunchedEffect(externalPromptDraft) {
        val draft = externalPromptDraft ?: return@LaunchedEffect
        promptText = draft.second
        onConsumeExternalPromptDraft()
        runCatching { promptFocusRequester.requestFocus() }
    }

    val photoPicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.PickVisualMedia(),
        onResult = { uri -> uri?.let(onStageAttachment) },
    )

    val docPicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument(),
        onResult = { uri -> uri?.let(onStageAttachment) },
    )

    var speechRecognizer by remember { mutableStateOf<SpeechRecognizer?>(null) }
    DisposableEffect(Unit) {
        onDispose { speechRecognizer?.destroy() }
    }

    fun startVoiceRecognition() {
        val sr = speechRecognizer ?: if (SpeechRecognizer.isRecognitionAvailable(context)) {
            SpeechRecognizer.createSpeechRecognizer(context).also { speechRecognizer = it }
        } else {
            null
        } ?: return
        sr.setRecognitionListener(
            object : RecognitionListener {
                override fun onReadyForSpeech(params: Bundle?) { isListeningVoice = true }
                override fun onBeginningOfSpeech() {}
                override fun onRmsChanged(rmsdB: Float) {}
                override fun onBufferReceived(buffer: ByteArray?) {}
                override fun onEndOfSpeech() { isListeningVoice = false }
                override fun onError(error: Int) { isListeningVoice = false }
                override fun onResults(results: Bundle?) {
                    isListeningVoice = false
                    val spoken = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull()
                    if (!spoken.isNullOrBlank()) {
                        promptText = if (promptText.isBlank()) spoken else "$promptText $spoken"
                    }
                }
                override fun onPartialResults(partialResults: Bundle?) {}
                override fun onEvent(eventType: Int, params: Bundle?) {}
            },
        )
        val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
            putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, false)
        }
        sr.startListening(intent)
    }

    val micPermLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission(),
        onResult = { granted -> if (granted) startVoiceRecognition() },
    )

    val allCommands = remember(customCommands) { customCommands + BUILTIN_SLASH_COMMANDS }
    val slashSuggestions by remember(allCommands) {
        derivedStateOf {
            if (!promptText.startsWith("/")) emptyList()
            else {
                val query = promptText.trim()
                allCommands.filter { it.command.startsWith(query, ignoreCase = true) }.take(7)
            }
        }
    }

    val atToken by remember {
        derivedStateOf {
            val idx = promptText.lastIndexOf('@')
            if (idx >= 0 && (idx == 0 || promptText[idx - 1].isWhitespace())) {
                val query = promptText.substring(idx + 1)
                if (!query.contains(' ')) query else null
            } else {
                null
            }
        }
    }

    val fileSuggestions by remember(filesEntries) {
        derivedStateOf {
            val q = atToken ?: return@derivedStateOf emptyList()
            filesEntries
                .filter { q.isEmpty() || it.name.contains(q, ignoreCase = true) || it.path.contains(q, ignoreCase = true) }
                .take(5)
        }
    }

    Column(modifier = modifier.fillMaxWidth()) {
        // Project Presets strip ONLY when chat is empty & idle
        AnimatedVisibility(visible = showEmptyPresetsStrip && !isTurnRunning && promptText.isEmpty()) {
            ProjectPresetsStrip(
                customPresets = customPresets,
                onSelectPreset = onRunPreset,
                onFillPrompt = { promptText = it },
                onOpenManager = onOpenPresets,
            )
        }

        // Slash Command Autocomplete
        AnimatedVisibility(visible = slashSuggestions.isNotEmpty()) {
            Surface(
                color = ObsidianSurfaceElevated,
                shape = RoundedCornerShape(16.dp),
                border = BorderStroke(1.dp, ObsidianBorder),
                modifier = Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 4.dp),
            ) {
                Column(Modifier.fillMaxWidth().padding(vertical = 4.dp)) {
                    slashSuggestions.forEach { spec ->
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable { promptText = "${spec.command} " }
                                .padding(horizontal = 14.dp, vertical = 10.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(spec.command, style = MaterialTheme.typography.titleSmall, fontFamily = JetBrainsMonoFontFamily, color = EmeraldBright)
                            Spacer(Modifier.width(10.dp))
                            Text(spec.description, style = MaterialTheme.typography.labelSmall, color = InkSecondary, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                    }
                }
            }
        }

        // @ File Mention Autocomplete
        AnimatedVisibility(visible = fileSuggestions.isNotEmpty()) {
            Surface(
                color = ObsidianSurfaceElevated,
                shape = RoundedCornerShape(16.dp),
                border = BorderStroke(1.dp, ObsidianBorder),
                modifier = Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 4.dp),
            ) {
                Column(Modifier.fillMaxWidth().padding(vertical = 4.dp)) {
                    fileSuggestions.forEach { entry ->
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable {
                                    val idx = promptText.lastIndexOf('@')
                                    if (idx >= 0) {
                                        promptText = promptText.substring(0, idx) + "@${entry.path} "
                                    }
                                }
                                .padding(horizontal = 14.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Icon(Icons.Filled.Description, contentDescription = null, tint = AmberBright, modifier = Modifier.size(16.dp))
                            Text("@${entry.path}", style = MaterialTheme.typography.titleSmall, fontFamily = JetBrainsMonoFontFamily, color = InkPrimary)
                        }
                    }
                }
            }
        }

        // Streamlined Obsidian Graphite & Emerald Floating Composer Pill
        val isDirectShellMode = promptText.startsWith("!")
        val isQuickMemoryMode = promptText.startsWith("#") && !promptText.startsWith("##")
        val canSend = promptText.isNotBlank() || stagedAttachments.isNotEmpty()
        val composerBorderColor = when {
            isDirectShellMode -> CyanTertiary.copy(alpha = 0.8f)
            isQuickMemoryMode -> AmberBright.copy(alpha = 0.8f)
            canSend -> EmeraldPrimary.copy(alpha = 0.5f)
            else -> ObsidianBorder
        }

        Surface(
            shape = RoundedCornerShape(26.dp),
            color = ObsidianSurfaceElevated,
            border = BorderStroke(if (isDirectShellMode || isQuickMemoryMode) 1.4.dp else 1.dp, composerBorderColor),
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 10.dp),
        ) {
            Column(modifier = Modifier.fillMaxWidth()) {
                AnimatedVisibility(visible = isDirectShellMode || isQuickMemoryMode) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 0.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Icon(
                            imageVector = if (isDirectShellMode) Icons.Filled.Terminal else Icons.Filled.Memory,
                            contentDescription = null,
                            tint = if (isDirectShellMode) CyanTertiary else AmberBright,
                            modifier = Modifier.size(13.dp),
                        )
                        Text(
                            text = if (isDirectShellMode) {
                                "DIRECT RDP SHELL · Runs immediately without LLM wait"
                            } else {
                                "QUICK MEMORY · Saves permanently into ENVO.md"
                            },
                            fontFamily = JetBrainsMonoFontFamily,
                            fontSize = 10.sp,
                            fontWeight = FontWeight.Bold,
                            color = if (isDirectShellMode) CyanTertiary else AmberBright,
                        )
                    }
                }

                AnimatedVisibility(visible = stagedAttachments.isNotEmpty()) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState())
                            .padding(start = 12.dp, end = 12.dp, top = 10.dp, bottom = 4.dp)
                            .testTag("staged_attachments_tray"),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        stagedAttachments.forEach { item ->
                            StagedAttachmentChip(
                                item = item,
                                onRemove = { onRemoveStagedAttachment(item.id) },
                            )
                        }
                    }
                }

                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 8.dp, vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    IconButton(
                        onClick = {
                            if (isListeningVoice) {
                                speechRecognizer?.stopListening()
                                isListeningVoice = false
                            } else {
                                showActionsSheet = true
                            }
                        },
                        modifier = Modifier.size(44.dp).testTag("attach_menu_button"),
                    ) {
                        Icon(
                            imageVector = if (isListeningVoice) Icons.Filled.MicOff else Icons.Filled.Add,
                            contentDescription = if (isListeningVoice) "Stop voice dictation" else "Open attachments, tools, and quick commands",
                            tint = if (isListeningVoice) CrimsonError else EmeraldBright,
                        )
                    }

                    TextField(
                        value = promptText,
                        onValueChange = { promptText = it },
                        placeholder = {
                            Text(
                                text = if (stagedAttachments.isNotEmpty()) {
                                    "Add instructions for attached files…"
                                } else {
                                    "Message Agentfone… (/ cmds, !shell, #memory)"
                                },
                                color = InkMuted,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        },
                        maxLines = 4,
                        colors = TextFieldDefaults.colors(
                            focusedContainerColor = Color.Transparent,
                            unfocusedContainerColor = Color.Transparent,
                            focusedIndicatorColor = Color.Transparent,
                            unfocusedIndicatorColor = Color.Transparent,
                            cursorColor = EmeraldBright,
                        ),
                        modifier = Modifier
                            .weight(1f)
                            .focusRequester(promptFocusRequester)
                            .testTag("console_prompt_input"),
                    )

                    if (isTurnRunning) {
                        IconButton(
                            onClick = {
                                haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                                onStopActiveTurn()
                            },
                            modifier = Modifier
                                .size(44.dp)
                                .background(CrimsonError, CircleShape)
                                .testTag("console_stop_button"),
                        ) {
                            Icon(
                                Icons.Filled.Stop,
                                contentDescription = stringResource(R.string.cd_stop_agent),
                                tint = InkPrimary,
                                modifier = Modifier.size(20.dp),
                            )
                        }
                    } else if (isUploadingAttachments) {
                        Box(
                            modifier = Modifier
                                .size(44.dp)
                                .background(ChatGptSecondarySurface, CircleShape),
                            contentAlignment = Alignment.Center,
                        ) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(18.dp),
                                strokeWidth = 2.dp,
                                color = EmeraldBright,
                            )
                        }
                    } else if (canSend) {
                        IconButton(
                            onClick = {
                                haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                onSendPrompt(promptText)
                                promptText = ""
                            },
                            modifier = Modifier
                                .size(44.dp)
                                .background(ChatGptPrimary, CircleShape)
                                .testTag("console_send_button"),
                        ) {
                            Icon(
                                imageVector = Icons.Filled.ArrowUpward,
                                contentDescription = stringResource(R.string.cd_send_prompt),
                                tint = ChatGptOnPrimary,
                                modifier = Modifier.size(20.dp),
                            )
                        }
                    } else {
                        Surface(
                            shape = CircleShape,
                            color = ObsidianSurface,
                            border = BorderStroke(1.dp, EmeraldPrimary.copy(alpha = 0.5f)),
                            modifier = Modifier
                                .size(44.dp)
                                .clip(CircleShape)
                                .clickable {
                                    if (isListeningVoice) {
                                        speechRecognizer?.stopListening()
                                        isListeningVoice = false
                                    }
                                    onLaunchVoiceBuddy()
                                }
                                .testTag("console_voice_buddy_button"),
                        ) {
                            Box(contentAlignment = Alignment.Center) {
                                Icon(
                                    imageVector = Icons.Filled.GraphicEq,
                                    contentDescription = "Launch hands-free voice coding buddy",
                                    tint = EmeraldBright,
                                    modifier = Modifier.size(21.dp),
                                )
                            }
                        }
                    }
                }
            }
        }
    }

    if (showActionsSheet) {
        ModalBottomSheet(
            onDismissRequest = { showActionsSheet = false },
            sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
            containerColor = ObsidianSurface,
            contentColor = InkPrimary,
            shape = RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp),
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 20.dp)
                    .padding(bottom = 28.dp),
                verticalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                Text(
                    text = "Quick Actions & Tools",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = InkPrimary,
                )

                // Section 1: Attach & Voice
                ActionSheetSectionLabel("Attach & Voice")
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    ActionSheetTile(
                        label = "Image",
                        icon = Icons.Filled.Image,
                        accent = CyanTertiary,
                        testTag = "attach_image_button",
                        modifier = Modifier.weight(1f),
                        onClick = {
                            showActionsSheet = false
                            photoPicker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
                        },
                    )
                    ActionSheetTile(
                        label = "File",
                        icon = Icons.Filled.AttachFile,
                        accent = DocxBlue,
                        testTag = "attach_file_button",
                        modifier = Modifier.weight(1f),
                        onClick = {
                            showActionsSheet = false
                            docPicker.launch(arrayOf("*/*"))
                        },
                    )
                    ActionSheetTile(
                        label = "Voice",
                        icon = Icons.Filled.GraphicEq,
                        accent = EmeraldBright,
                        testTag = "attach_voice_buddy_button",
                        modifier = Modifier.weight(1f),
                        onClick = {
                            showActionsSheet = false
                            onLaunchVoiceBuddy()
                        },
                    )
                    ActionSheetTile(
                        label = "Dictate",
                        icon = Icons.Filled.Mic,
                        accent = AmberBright,
                        testTag = "voice_input_button",
                        modifier = Modifier.weight(1f),
                        onClick = {
                            showActionsSheet = false
                            val granted = ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
                            if (granted) startVoiceRecognition() else micPermLauncher.launch(Manifest.permission.RECORD_AUDIO)
                        },
                    )
                }

                HorizontalDivider(color = ObsidianBorderSubtle)

                // Section 2: Developer Tools
                ActionSheetSectionLabel("Developer Tools")
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        ActionSheetRowCard(
                            title = "Terminal",
                            subtitle = "Live RDP shell",
                            icon = Icons.Filled.Terminal,
                            accent = EmeraldBright,
                            testTag = "quick_chip_terminal",
                            modifier = Modifier.weight(1f),
                            onClick = {
                                showActionsSheet = false
                                onOpenTerminal()
                            },
                        )
                        ActionSheetRowCard(
                            title = if (contextPercent > 0f) "Context (${"%.0f".format(contextPercent)}%)" else "Context & Cost",
                            subtitle = "Token budget",
                            icon = Icons.Filled.DataUsage,
                            accent = if (contextPercent >= 70f) AmberBright else CyanTertiary,
                            testTag = "quick_chip_context",
                            modifier = Modifier.weight(1f),
                            onClick = {
                                showActionsSheet = false
                                onOpenContext()
                            },
                        )
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        ActionSheetRowCard(
                            title = if (mcpToolCount > 0) "MCP ($mcpToolCount)" else "MCP Tools",
                            subtitle = "Integrations",
                            icon = Icons.Filled.Extension,
                            accent = CyanTertiary,
                            testTag = "quick_chip_mcp",
                            modifier = Modifier.weight(1f),
                            onClick = {
                                showActionsSheet = false
                                onOpenMcp()
                            },
                        )
                        ActionSheetRowCard(
                            title = "Presets",
                            subtitle = "Saved workflows",
                            icon = Icons.Filled.AutoAwesome,
                            accent = AmberBright,
                            testTag = "quick_chip_presets",
                            modifier = Modifier.weight(1f),
                            onClick = {
                                showActionsSheet = false
                                onOpenPresets()
                            },
                        )
                    }
                    ActionSheetRowCard(
                        title = "Project Instructions (ENVO.md)",
                        subtitle = "Custom AI persona, system prompt & project rules",
                        icon = Icons.Filled.Memory,
                        accent = EmeraldBright,
                        testTag = "quick_chip_memory",
                        modifier = Modifier.fillMaxWidth(),
                        onClick = {
                            showActionsSheet = false
                            onOpenMemory()
                        },
                    )
                }

                HorizontalDivider(color = ObsidianBorderSubtle)

                // Section 3: Quick Slash Commands
                ActionSheetSectionLabel("Quick Commands")
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    ActionSheetTile(
                        label = "Review",
                        icon = Icons.Filled.RateReview,
                        accent = EmeraldBright,
                        testTag = "quick_chip_review",
                        modifier = Modifier.weight(1f),
                        onClick = {
                            showActionsSheet = false
                            onSendPrompt("/review")
                        },
                    )
                    ActionSheetTile(
                        label = "Test",
                        icon = Icons.Filled.Science,
                        accent = CyanTertiary,
                        testTag = "quick_chip_test",
                        modifier = Modifier.weight(1f),
                        onClick = {
                            showActionsSheet = false
                            onSendPrompt("/test")
                        },
                    )
                    ActionSheetTile(
                        label = "Fix",
                        icon = Icons.Filled.BugReport,
                        accent = AmberBright,
                        testTag = "quick_chip_fix",
                        modifier = Modifier.weight(1f),
                        onClick = {
                            showActionsSheet = false
                            onSendPrompt("/fix")
                        },
                    )
                    ActionSheetTile(
                        label = "Doctor",
                        icon = Icons.Filled.HealthAndSafety,
                        accent = EmeraldBright,
                        testTag = "quick_chip_doctor",
                        modifier = Modifier.weight(1f),
                        onClick = {
                            showActionsSheet = false
                            onSendPrompt("/doctor")
                        },
                    )
                }
            }
        }
    }
}

@Composable
private fun ActionSheetSectionLabel(text: String) {
    Text(
        text = text.uppercase(),
        style = MaterialTheme.typography.labelSmall,
        fontFamily = JetBrainsMonoFontFamily,
        fontWeight = FontWeight.SemiBold,
        color = InkMuted,
        letterSpacing = 0.8.sp,
    )
}

@Composable
private fun ActionSheetTile(
    label: String,
    icon: ImageVector,
    accent: Color,
    testTag: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Surface(
        shape = RoundedCornerShape(14.dp),
        color = ObsidianSurfaceElevated,
        border = BorderStroke(1.dp, ObsidianBorder),
        modifier = modifier
            .clip(RoundedCornerShape(14.dp))
            .clickable(onClick = onClick)
            .testTag(testTag),
    ) {
        Column(
            modifier = Modifier.padding(vertical = 12.dp, horizontal = 6.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Icon(imageVector = icon, contentDescription = label, tint = accent, modifier = Modifier.size(20.dp))
            Text(
                text = label,
                style = MaterialTheme.typography.labelSmall,
                fontWeight = FontWeight.Medium,
                color = InkPrimary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
private fun ActionSheetRowCard(
    title: String,
    subtitle: String,
    icon: ImageVector,
    accent: Color,
    testTag: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Surface(
        shape = RoundedCornerShape(14.dp),
        color = ObsidianSurfaceElevated,
        border = BorderStroke(1.dp, ObsidianBorder),
        modifier = modifier
            .clip(RoundedCornerShape(14.dp))
            .clickable(onClick = onClick)
            .testTag(testTag),
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 11.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Box(
                modifier = Modifier
                    .size(34.dp)
                    .background(accent.copy(alpha = 0.14f), RoundedCornerShape(9.dp)),
                contentAlignment = Alignment.Center,
            ) {
                Icon(imageVector = icon, contentDescription = null, tint = accent, modifier = Modifier.size(18.dp))
            }
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.SemiBold,
                    color = InkPrimary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.labelSmall,
                    color = InkMuted,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

@Composable
private fun StagedAttachmentChip(
    item: PendingAttachmentUi,
    onRemove: () -> Unit,
) {
    val isImage = item.kind == "image"
    val (badgeIcon, badgeColor, badgeBg) = when (item.kind) {
        "pdf" -> Triple(Icons.Filled.PictureAsPdf, PdfRed, PdfContainer)
        "docx" -> Triple(Icons.Filled.Description, DocxBlue, DocxContainer)
        "code" -> Triple(Icons.Filled.Code, EmeraldBright, EmeraldContainer)
        "image" -> Triple(Icons.Filled.Image, CyanTertiary, CyanContainer)
        else -> Triple(Icons.Filled.AttachFile, InkSecondary, ChatGptSecondarySurface)
    }

    Surface(
        shape = RoundedCornerShape(14.dp),
        color = ObsidianSurface,
        border = BorderStroke(1.dp, ObsidianBorder),
        modifier = Modifier.testTag("staged_chip_${item.displayName}"),
    ) {
        Row(
            modifier = Modifier.padding(start = 6.dp, end = 4.dp, top = 6.dp, bottom = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            if (isImage) {
                AsyncImage(
                    model = item.uri,
                    contentDescription = item.displayName,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier
                        .size(38.dp)
                        .clip(RoundedCornerShape(8.dp)),
                )
            } else {
                Box(
                    modifier = Modifier
                        .size(34.dp)
                        .background(badgeBg, RoundedCornerShape(8.dp)),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(badgeIcon, contentDescription = null, tint = badgeColor, modifier = Modifier.size(18.dp))
                }
            }

            Column(modifier = Modifier.widthIn(max = 130.dp)) {
                Text(
                    text = item.displayName,
                    style = MaterialTheme.typography.labelSmall,
                    fontWeight = FontWeight.Medium,
                    color = InkPrimary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = if (item.sizeBytes > 0) "${item.kind.uppercase()} · ${EnvoBranding.formatFileSize(item.sizeBytes)}" else item.kind.uppercase(),
                    style = MaterialTheme.typography.labelSmall.copy(fontSize = 10.sp),
                    color = InkMuted,
                    maxLines = 1,
                )
            }

            IconButton(
                onClick = onRemove,
                modifier = Modifier.size(28.dp),
            ) {
                Icon(
                    imageVector = Icons.Filled.Close,
                    contentDescription = "Remove ${item.displayName}",
                    tint = InkSecondary,
                    modifier = Modifier.size(15.dp),
                )
            }
        }
    }
}
