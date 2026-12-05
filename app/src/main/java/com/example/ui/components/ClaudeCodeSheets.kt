package com.example.ui.components

import android.provider.OpenableColumns
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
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
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.Compress
import androidx.compose.material.icons.filled.DataUsage
import androidx.compose.material.icons.filled.Memory
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Save
import androidx.compose.material.icons.filled.UploadFile
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.data.remote.ContextBreakdownResponse
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import com.example.ui.theme.AmberBright
import com.example.ui.theme.AmberContainer
import com.example.ui.theme.AmberSecondary
import com.example.ui.theme.ChatGptOnPrimary
import com.example.ui.theme.ChatGptPrimary
import com.example.ui.theme.CrimsonError
import com.example.ui.theme.CyanContainer
import com.example.ui.theme.CyanTertiary
import com.example.ui.theme.EmeraldBright
import com.example.ui.theme.EmeraldContainer
import com.example.ui.theme.EmeraldPrimary
import com.example.ui.theme.EnvoBranding
import com.example.ui.theme.InkMuted
import com.example.ui.theme.InkPrimary
import com.example.ui.theme.InkSecondary
import com.example.ui.theme.JetBrainsMonoFontFamily
import com.example.ui.theme.ObsidianBorder
import com.example.ui.theme.ObsidianCanvas
import com.example.ui.theme.ObsidianSurface
import com.example.ui.theme.ObsidianSurfaceElevated
import com.example.ui.viewmodel.TelemetryUi

private val QUICK_MEMORY_RULES = listOf(
    "Custom AI Persona" to "## AI Character & Tone\n- Speak concisely in a direct senior-architect voice.\n- Prioritize practical solutions over long explanations.",
    "Always run tests after editing code" to "- Always run project tests after making code edits and report exact pass/fail results.",
    "Minimal focused diffs" to "- Keep changes minimal and focused; avoid refactoring unrelated files.",
    "Strict typing" to "- Prefer strict static types and avoid `any` or unsafe casts.",
    "Never leak secrets" to "- Never hardcode API keys or commit `.env` files.",
)

private const val MAX_IMPORT_INSTRUCTIONS_CHARS = 64_000

/**
 * Per-Project Custom System Instructions & Memory (`ENVO.md`) Editor Sheet.
 * Lets users write, import from a `.md`/`.txt` file, auto-generate (`/init`), or append quick
 * persona & engineering rules that Envo injects into every turn for this project workspace.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ProjectMemorySheet(
    filename: String,
    content: String,
    isLoading: Boolean,
    isSaving: Boolean,
    onSave: (String) -> Unit,
    onAutoGenerate: () -> Unit,
    onRefresh: () -> Unit,
    onDismiss: () -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    var draft by remember(content) { mutableStateOf(content) }
    var importNotice by remember { mutableStateOf<String?>(null) }
    var importError by remember { mutableStateOf<String?>(null) }

    val importDocumentLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument(),
    ) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        importError = null
        scope.launch {
            val result = withContext(Dispatchers.IO) {
                runCatching {
                    val displayName = context.contentResolver.query(
                        uri,
                        arrayOf(OpenableColumns.DISPLAY_NAME),
                        null,
                        null,
                        null,
                    )?.use { cursor ->
                        val idx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                        if (idx >= 0 && cursor.moveToFirst()) cursor.getString(idx) else null
                    } ?: "instructions.md"

                    val rawBytes = context.contentResolver.openInputStream(uri)?.use { stream ->
                        stream.readBytes()
                    } ?: error("Unable to read selected file.")

                    val text = rawBytes
                        .toString(Charsets.UTF_8)
                        .replace("\r\n", "\n")
                        .take(MAX_IMPORT_INSTRUCTIONS_CHARS)
                    displayName to text
                }
            }
            result.onSuccess { (pickedName, text) ->
                if (text.isBlank()) {
                    importError = "Selected file is empty."
                } else {
                    draft = text
                    importNotice = "Loaded $pickedName — tap Save Instructions to apply"
                }
            }.onFailure { err ->
                importError = err.message ?: "Failed to import file."
            }
        }
    }

    LaunchedEffect(content) {
        if (!isSaving) {
            draft = content
        }
    }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = ObsidianSurface,
        contentColor = InkPrimary,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp, vertical = 8.dp)
                .testTag("project_memory_sheet"),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Row(
                    modifier = Modifier.weight(1f),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Box(
                        modifier = Modifier
                            .size(36.dp)
                            .background(AmberContainer, RoundedCornerShape(10.dp)),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            imageVector = Icons.Filled.Memory,
                            contentDescription = null,
                            tint = AmberBright,
                            modifier = Modifier.size(20.dp),
                        )
                    }
                    Column {
                        Text(
                            text = "Project Instructions ($filename)",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.SemiBold,
                            color = InkPrimary,
                        )
                        Text(
                            text = "Custom AI persona, character & rules · loaded every turn",
                            style = MaterialTheme.typography.labelSmall,
                            color = InkSecondary,
                        )
                    }
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    IconButton(
                        onClick = {
                            importDocumentLauncher.launch(
                                arrayOf("text/markdown", "text/plain", "text/*", "*/*"),
                            )
                        },
                        enabled = !isLoading && !isSaving,
                        modifier = Modifier.testTag("memory_import_file_button"),
                    ) {
                        Icon(
                            imageVector = Icons.Filled.UploadFile,
                            contentDescription = "Import custom instructions file",
                            tint = EmeraldBright,
                        )
                    }
                    IconButton(
                        onClick = onRefresh,
                        enabled = !isLoading && !isSaving,
                    ) {
                        Icon(
                            imageVector = Icons.Filled.Refresh,
                            contentDescription = "Reload project instructions",
                            tint = InkSecondary,
                        )
                    }
                }
            }

            // Quick-add persona & rule pills
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Surface(
                    shape = CircleShape,
                    color = EmeraldContainer.copy(alpha = 0.72f),
                    border = BorderStroke(1.dp, EmeraldPrimary.copy(alpha = 0.45f)),
                    modifier = Modifier
                        .clip(CircleShape)
                        .clickable(enabled = !isLoading && !isSaving) {
                            importDocumentLauncher.launch(
                                arrayOf("text/markdown", "text/plain", "text/*", "*/*"),
                            )
                        }
                        .testTag("memory_import_pill"),
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 11.dp, vertical = 7.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(5.dp),
                    ) {
                        Icon(
                            imageVector = Icons.Filled.UploadFile,
                            contentDescription = null,
                            tint = EmeraldBright,
                            modifier = Modifier.size(14.dp),
                        )
                        Text(
                            text = "Upload .md / .txt",
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.SemiBold,
                            color = EmeraldBright,
                        )
                    }
                }
                QUICK_MEMORY_RULES.forEach { (label, ruleLine) ->
                    Surface(
                        shape = CircleShape,
                        color = ObsidianSurfaceElevated,
                        border = BorderStroke(1.dp, ObsidianBorder),
                        modifier = Modifier
                            .clip(CircleShape)
                            .clickable {
                                val trimmed = draft.trimEnd()
                                draft = if (trimmed.isEmpty()) {
                                    "# ENVO.md — Project Instructions & Memory\n\n$ruleLine\n"
                                } else {
                                    "$trimmed\n\n$ruleLine\n"
                                }
                            },
                    ) {
                        Text(
                            text = "+ $label",
                            style = MaterialTheme.typography.labelSmall,
                            color = AmberBright,
                            modifier = Modifier.padding(horizontal = 11.dp, vertical = 7.dp),
                        )
                    }
                }
            }

            if (importNotice != null) {
                Surface(
                    shape = RoundedCornerShape(10.dp),
                    color = EmeraldContainer.copy(alpha = 0.55f),
                    border = BorderStroke(1.dp, EmeraldPrimary.copy(alpha = 0.4f)),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text(
                        text = importNotice.orEmpty(),
                        style = MaterialTheme.typography.labelSmall,
                        color = EmeraldBright,
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                    )
                }
            }

            if (importError != null) {
                Surface(
                    shape = RoundedCornerShape(10.dp),
                    color = CrimsonError.copy(alpha = 0.14f),
                    border = BorderStroke(1.dp, CrimsonError.copy(alpha = 0.4f)),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text(
                        text = importError.orEmpty(),
                        style = MaterialTheme.typography.labelSmall,
                        color = CrimsonError,
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                    )
                }
            }

            if (isLoading) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(180.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    CircularProgressIndicator(color = AmberBright, strokeWidth = 2.dp)
                }
            } else {
                OutlinedTextField(
                    value = draft,
                    onValueChange = {
                        draft = it
                        if (importNotice != null) importNotice = null
                    },
                    placeholder = {
                        Text(
                            text = "# ENVO.md\nDefine custom AI character/persona, tone, coding style, or upload a .md / .txt file for this project…",
                            fontFamily = JetBrainsMonoFontFamily,
                            fontSize = 12.sp,
                            color = InkMuted,
                        )
                    },
                    textStyle = MaterialTheme.typography.bodySmall.copy(
                        fontFamily = JetBrainsMonoFontFamily,
                        lineHeight = 18.sp,
                        color = InkPrimary,
                    ),
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedContainerColor = ObsidianCanvas,
                        unfocusedContainerColor = ObsidianCanvas,
                        focusedBorderColor = AmberBright.copy(alpha = 0.7f),
                        unfocusedBorderColor = ObsidianBorder,
                        cursorColor = AmberBright,
                    ),
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 210.dp, max = 340.dp)
                        .testTag("project_memory_editor"),
                )
            }

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(bottom = 16.dp),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                OutlinedButton(
                    onClick = onAutoGenerate,
                    enabled = !isLoading && !isSaving,
                    border = BorderStroke(1.dp, CyanTertiary.copy(alpha = 0.55f)),
                    colors = ButtonDefaults.outlinedButtonColors(contentColor = CyanTertiary),
                    modifier = Modifier
                        .weight(1f)
                        .height(48.dp)
                        .testTag("memory_init_button"),
                ) {
                    Icon(
                        imageVector = Icons.Filled.AutoAwesome,
                        contentDescription = null,
                        modifier = Modifier.size(16.dp),
                    )
                    Spacer(Modifier.width(6.dp))
                    Text("Auto /init", fontWeight = FontWeight.SemiBold)
                }

                Button(
                    onClick = {
                        importNotice = null
                        importError = null
                        onSave(draft)
                    },
                    enabled = !isLoading && !isSaving,
                    colors = ButtonDefaults.buttonColors(
                        containerColor = ChatGptPrimary,
                        contentColor = ChatGptOnPrimary,
                    ),
                    modifier = Modifier
                        .weight(1f)
                        .height(48.dp)
                        .testTag("memory_save_button"),
                ) {
                    if (isSaving) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(16.dp),
                            strokeWidth = 2.dp,
                            color = ChatGptOnPrimary,
                        )
                    } else {
                        Icon(
                            imageVector = Icons.Filled.Save,
                            contentDescription = null,
                            modifier = Modifier.size(16.dp),
                        )
                    }
                    Spacer(Modifier.width(6.dp))
                    Text(if (isSaving) "Saving…" else "Save Instructions", fontWeight = FontWeight.Bold)
                }
            }
        }
    }
}

/**
 * Claude Code-style Context Window & Cost Inspector Sheet.
 * Visualizes token usage across System, ENVO.md Memory, Conversation, and Tool Outputs,
 * with a one-tap `/compact` action to reclaim context budget.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ContextInspectorSheet(
    breakdown: ContextBreakdownResponse?,
    telemetry: TelemetryUi,
    dynamicContextEnabled: Boolean,
    effectiveContextTokens: Int,
    configuredMaxContextTokens: Int,
    contextTier: String,
    isLoading: Boolean,
    isTurnRunning: Boolean,
    onToggleDynamicContext: (Boolean) -> Unit,
    onRefresh: () -> Unit,
    onCompactContext: () -> Unit,
    onRunDoctor: () -> Unit,
    onDismiss: () -> Unit,
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = ObsidianSurface,
        contentColor = InkPrimary,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp, vertical = 8.dp)
                .testTag("context_inspector_sheet"),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Box(
                        modifier = Modifier
                            .size(36.dp)
                            .background(CyanContainer, RoundedCornerShape(10.dp)),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            imageVector = Icons.Filled.DataUsage,
                            contentDescription = null,
                            tint = CyanTertiary,
                            modifier = Modifier.size(20.dp),
                        )
                    }
                    Column {
                        Text(
                            text = "Context & Telemetry",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.SemiBold,
                            color = InkPrimary,
                        )
                        val activeModel = breakdown?.model?.ifBlank { telemetry.model }.orEmpty()
                        Text(
                            text = EnvoBranding.displayModelName(activeModel),
                            style = MaterialTheme.typography.labelSmall,
                            color = InkSecondary,
                        )
                    }
                }
                IconButton(onClick = onRefresh, enabled = !isLoading) {
                    Icon(
                        imageVector = Icons.Filled.Refresh,
                        contentDescription = "Refresh context breakdown",
                        tint = InkSecondary,
                    )
                }
            }

            // Dynamic ENVO_MAX_CONTEXT_TOKENS Auto-Adjust Setting Card
            val isDynamic = breakdown?.dynamicEnabled ?: dynamicContextEnabled
            val ceilingTok = (breakdown?.configuredMaxTokens ?: configuredMaxContextTokens).coerceAtLeast(4000)
            val effectiveTok = (
                if (isDynamic) (breakdown?.effectiveMaxTokens ?: effectiveContextTokens) else ceilingTok
            ).coerceIn(4000, ceilingTok)
            val minTok = (breakdown?.minTokens ?: 12000).coerceIn(4000, ceilingTok)
            val activeTier = (breakdown?.activeTier?.ifBlank { contextTier } ?: contextTier).lowercase()

            Surface(
                shape = RoundedCornerShape(14.dp),
                color = ObsidianCanvas,
                border = BorderStroke(
                    width = 1.dp,
                    color = if (isDynamic) CyanTertiary.copy(alpha = 0.45f) else ObsidianBorder,
                ),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(
                    modifier = Modifier.padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                            modifier = Modifier.weight(1f),
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(32.dp)
                                    .background(
                                        if (isDynamic) EmeraldContainer else ObsidianSurfaceElevated,
                                        RoundedCornerShape(9.dp),
                                    ),
                                contentAlignment = Alignment.Center,
                            ) {
                                Icon(
                                    imageVector = Icons.Filled.AutoAwesome,
                                    contentDescription = null,
                                    tint = if (isDynamic) EmeraldBright else InkSecondary,
                                    modifier = Modifier.size(17.dp),
                                )
                            }
                            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                Text(
                                    text = "Auto-Adjust Context Budget",
                                    style = MaterialTheme.typography.titleSmall,
                                    fontWeight = FontWeight.SemiBold,
                                    color = InkPrimary,
                                )
                                Text(
                                    text = "Dynamically scales max context tokens by task complexity to save bandwidth and cut latency.",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = InkSecondary,
                                )
                            }
                        }
                        Spacer(Modifier.width(8.dp))
                        Switch(
                            checked = isDynamic,
                            onCheckedChange = onToggleDynamicContext,
                            colors = SwitchDefaults.colors(
                                checkedThumbColor = ChatGptOnPrimary,
                                checkedTrackColor = EmeraldPrimary,
                                uncheckedThumbColor = InkSecondary,
                                uncheckedTrackColor = ObsidianSurfaceElevated,
                                uncheckedBorderColor = ObsidianBorder,
                            ),
                            modifier = Modifier.testTag("dynamic_context_switch"),
                        )
                    }

                    // Tier readout pills showing exact token windows derived from ENVO_MAX_CONTEXT_TOKENS
                    val lightCap = maxOf(minTok, (ceilingTok * 0.25f).toInt()).coerceAtMost(ceilingTok)
                    val balancedCap = maxOf(minTok, (ceilingTok * 0.55f).toInt()).coerceAtMost(ceilingTok)
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        ContextTierChip(
                            label = "Light",
                            tokens = formatCompactNumber(lightCap),
                            isActive = isDynamic && activeTier == "light",
                            accent = EmeraldBright,
                            modifier = Modifier.weight(1f),
                        )
                        ContextTierChip(
                            label = "Balanced",
                            tokens = formatCompactNumber(balancedCap),
                            isActive = isDynamic && activeTier == "balanced",
                            accent = CyanTertiary,
                            modifier = Modifier.weight(1f),
                        )
                        ContextTierChip(
                            label = if (isDynamic) "Full" else "Fixed",
                            tokens = formatCompactNumber(ceilingTok),
                            isActive = !isDynamic || activeTier == "full" || activeTier == "fixed",
                            accent = AmberBright,
                            modifier = Modifier.weight(1f),
                        )
                    }

                    Text(
                        text = if (isDynamic) {
                            "Active tier: ${activeTier.replaceFirstChar { it.uppercase() }} (${formatCompactNumber(effectiveTok)} / ${formatCompactNumber(ceilingTok)} ceiling) · History stays safely preserved on RDP."
                        } else {
                            "Locked to fixed ${formatCompactNumber(ceilingTok)} token ceiling on every turn."
                        },
                        style = MaterialTheme.typography.labelSmall,
                        color = InkMuted,
                    )
                }
            }

            if (isLoading && breakdown == null) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(140.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    CircularProgressIndicator(color = CyanTertiary, strokeWidth = 2.dp)
                }
            } else {
                val maxTok = effectiveTok.coerceAtLeast(1)
                val usedTok = breakdown?.usedTokens ?: (telemetry.promptTokens + telemetry.completionTokens)
                val pct = breakdown?.percent ?: telemetry.contextPercent
                val sysTok = breakdown?.systemTokens ?: 0
                val memTok = breakdown?.memoryTokens ?: 0
                val msgTok = breakdown?.messagesTokens ?: 0
                val toolTok = breakdown?.toolsTokens ?: 0
                val estCost = breakdown?.estCost ?: telemetry.estCost

                // Stacked Context Bar Card
                Surface(
                    shape = RoundedCornerShape(14.dp),
                    color = ObsidianCanvas,
                    border = BorderStroke(1.dp, ObsidianBorder),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Column(
                        modifier = Modifier.padding(14.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                text = "${"%.1f".format(pct)}% Context Used",
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.Bold,
                                color = when {
                                    pct >= 75f -> CrimsonError
                                    pct >= 55f -> AmberBright
                                    else -> EmeraldBright
                                },
                            )
                            Text(
                                text = "${formatCompactNumber(usedTok)} / ${formatCompactNumber(maxTok)} tok",
                                fontFamily = JetBrainsMonoFontFamily,
                                fontSize = 11.sp,
                                color = InkSecondary,
                            )
                        }

                        // Multi-segment stacked bar
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(10.dp)
                                .clip(CircleShape)
                                .background(ObsidianSurfaceElevated),
                        ) {
                            val totalFloat = maxTok.toFloat()
                            val sysFrac = (sysTok / totalFloat).coerceIn(0f, 1f)
                            val memFrac = (memTok / totalFloat).coerceIn(0f, 1f)
                            val msgFrac = (msgTok / totalFloat).coerceIn(0f, 1f)
                            val toolFrac = (toolTok / totalFloat).coerceIn(0f, 1f)
                            val freeFrac = (1f - sysFrac - memFrac - msgFrac - toolFrac).coerceAtLeast(0f)

                            if (sysFrac > 0.005f) Box(Modifier.weight(sysFrac).fillMaxHeight().background(CyanTertiary))
                            if (memFrac > 0.005f) Box(Modifier.weight(memFrac).fillMaxHeight().background(AmberBright))
                            if (msgFrac > 0.005f) Box(Modifier.weight(msgFrac).fillMaxHeight().background(EmeraldBright))
                            if (toolFrac > 0.005f) Box(Modifier.weight(toolFrac).fillMaxHeight().background(AmberSecondary))
                            if (freeFrac > 0.005f) Box(Modifier.weight(freeFrac).fillMaxHeight().background(Color.Transparent))
                        }

                        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            ContextLegendRow("System Prompt", sysTok, CyanTertiary)
                            ContextLegendRow("Project Memory (ENVO.md)", memTok, AmberBright)
                            ContextLegendRow("Conversation (${breakdown?.messageCount ?: 0} msgs)", msgTok, EmeraldBright)
                            ContextLegendRow("Tool Calls & Outputs", toolTok, AmberSecondary)
                        }
                    }
                }

                // Cost & Speed Stats Row
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    TelemetryStatTile(
                        label = "Session Cost",
                        value = "$${"%.4f".format(estCost)}",
                        accent = EmeraldBright,
                        modifier = Modifier.weight(1f),
                    )
                    TelemetryStatTile(
                        label = "Speed",
                        value = if (telemetry.tokensPerSec > 0) "${"%.0f".format(telemetry.tokensPerSec)} tok/s" else "—",
                        accent = CyanTertiary,
                        modifier = Modifier.weight(1f),
                    )
                    TelemetryStatTile(
                        label = "Remaining",
                        value = formatCompactNumber(breakdown?.remainingTokens ?: (maxTok - usedTok).coerceAtLeast(0)),
                        accent = AmberBright,
                        modifier = Modifier.weight(1f),
                    )
                }
            }

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(bottom = 16.dp),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                OutlinedButton(
                    onClick = {
                        onDismiss()
                        onRunDoctor()
                    },
                    enabled = !isTurnRunning,
                    border = BorderStroke(1.dp, ObsidianBorder),
                    colors = ButtonDefaults.outlinedButtonColors(contentColor = InkPrimary),
                    modifier = Modifier
                        .weight(1f)
                        .height(48.dp)
                        .testTag("context_doctor_button"),
                ) {
                    Text("/doctor", fontFamily = JetBrainsMonoFontFamily, fontWeight = FontWeight.SemiBold)
                }

                Button(
                    onClick = {
                        onDismiss()
                        onCompactContext()
                    },
                    enabled = !isTurnRunning,
                    colors = ButtonDefaults.buttonColors(
                        containerColor = EmeraldPrimary,
                        contentColor = ObsidianCanvas,
                    ),
                    modifier = Modifier
                        .weight(1.3f)
                        .height(48.dp)
                        .testTag("context_compact_button"),
                ) {
                    Icon(
                        imageVector = Icons.Filled.Compress,
                        contentDescription = null,
                        modifier = Modifier.size(17.dp),
                    )
                    Spacer(Modifier.width(6.dp))
                    Text("Compact Context", fontWeight = FontWeight.Bold)
                }
            }
        }
    }
}

@Composable
private fun ContextLegendRow(
    label: String,
    tokens: Int,
    color: Color,
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Box(
                modifier = Modifier
                    .size(8.dp)
                    .clip(CircleShape)
                    .background(color),
            )
            Text(
                text = label,
                style = MaterialTheme.typography.bodySmall,
                color = InkSecondary,
            )
        }
        Text(
            text = "${formatCompactNumber(tokens)} tok",
            fontFamily = JetBrainsMonoFontFamily,
            fontSize = 11.sp,
            color = InkPrimary,
        )
    }
}

@Composable
private fun TelemetryStatTile(
    label: String,
    value: String,
    accent: Color,
    modifier: Modifier = Modifier,
) {
    Surface(
        modifier = modifier,
        shape = RoundedCornerShape(12.dp),
        color = ObsidianCanvas,
        border = BorderStroke(1.dp, ObsidianBorder),
    ) {
        Column(
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            Text(
                text = label,
                style = MaterialTheme.typography.labelSmall,
                color = InkMuted,
            )
            Text(
                text = value,
                fontFamily = JetBrainsMonoFontFamily,
                fontSize = 13.sp,
                fontWeight = FontWeight.Bold,
                color = accent,
            )
        }
    }
}

@Composable
private fun ContextTierChip(
    label: String,
    tokens: String,
    isActive: Boolean,
    accent: Color,
    modifier: Modifier = Modifier,
) {
    Surface(
        modifier = modifier,
        shape = RoundedCornerShape(10.dp),
        color = if (isActive) accent.copy(alpha = 0.14f) else ObsidianSurfaceElevated,
        border = BorderStroke(
            width = 1.dp,
            color = if (isActive) accent.copy(alpha = 0.65f) else ObsidianBorder,
        ),
    ) {
        Column(
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 7.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            Text(
                text = label,
                style = MaterialTheme.typography.labelSmall,
                fontWeight = if (isActive) FontWeight.Bold else FontWeight.Medium,
                color = if (isActive) accent else InkSecondary,
            )
            Text(
                text = tokens,
                fontFamily = JetBrainsMonoFontFamily,
                fontSize = 11.sp,
                fontWeight = if (isActive) FontWeight.SemiBold else FontWeight.Normal,
                color = if (isActive) InkPrimary else InkMuted,
            )
        }
    }
}

private fun formatCompactNumber(value: Int): String {
    return when {
        value >= 1_000_000 -> "${"%.1f".format(value / 1_000_000f)}M"
        value >= 1_000 -> "${"%.1f".format(value / 1_000f)}k"
        else -> value.toString()
    }
}
