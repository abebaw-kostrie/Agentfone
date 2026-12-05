package com.example.ui.viewmodel

import android.content.Context
import android.net.Uri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.data.EnvoRepository
import com.example.data.local.ArtifactEntity
import com.example.data.local.ChatMessageEntity
import com.example.data.local.PromptPresetEntity
import com.example.data.local.ToolCallEntity
import com.example.data.remote.BackgroundTaskPayload
import com.example.data.remote.CheckpointDto
import com.example.data.remote.ContextBreakdownResponse
import com.example.data.remote.DetectedPortDto
import com.example.data.remote.FileEntryDto
import com.example.data.remote.McpServerStatusDto
import com.example.data.remote.McpTemplateDto
import com.example.data.remote.PreviewItemDto
import com.example.data.remote.ServerEvent
import com.example.data.remote.TodoItemPayload
import com.example.data.remote.TurnDiffPayload
import com.example.data.remote.UiScreenshotPayload
import com.example.data.remote.UploadedAttachmentPayload
import com.example.data.remote.UpsertMcpServerRequest
import com.example.data.remote.WsConnectionState
import com.example.security.SecureCredentialStore
import com.example.service.EnvoNotificationHelper
import com.example.service.EnvoSyncService
import com.example.ui.theme.EnvoBranding
import com.example.widget.EnvoWidgetProvider
import com.example.widget.WidgetSnapshot
import com.example.widget.WidgetStateStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.util.UUID

sealed interface VoiceAgentSignal {
    val sessionId: String

    data class TokenChunk(override val sessionId: String, val text: String) : VoiceAgentSignal
    data class ActivityMilestone(override val sessionId: String, val phase: String, val label: String) : VoiceAgentSignal
    data class TurnComplete(override val sessionId: String, val finalText: String, val reason: String) : VoiceAgentSignal
    data class TurnError(override val sessionId: String, val message: String) : VoiceAgentSignal
}

data class PendingAttachmentUi(
    val id: String,
    val uri: Uri,
    val displayName: String,
    val mimeType: String,
    val sizeBytes: Long,
    val kind: String,
)

data class SubagentUi(
    val id: String,
    val task: String,
    val status: String, // "running" | "done"
    val summary: String = "",
)

data class PendingApprovalUi(
    val approvalId: String,
    val toolCallId: String,
    val tool: String,
    val argsSummary: String,
    val risk: String,
    val reason: String,
    val diffPreview: String?,
    val suggestedPattern: String,
)

data class PendingPlanUi(
    val title: String,
    val summary: String,
    val steps: List<String>,
    val filesToTouch: List<String>,
)

data class TelemetryUi(
    val model: String = "",
    val promptTokens: Int = 0,
    val completionTokens: Int = 0,
    val estCost: Double = 0.0,
    val latencyMs: Int = 0,
    val ttftMs: Int = 0,
    val tokensPerSec: Double = 0.0,
    val contextPercent: Float = 0f,
)

data class SlashCommandSpec(val command: String, val description: String)

val BUILTIN_SLASH_COMMANDS = listOf(
    SlashCommandSpec("/review", "Senior code review of current git diff (bugs, security, fixes)"),
    SlashCommandSpec("/commit", "Draft Conventional Commit message, stage & commit changes"),
    SlashCommandSpec("/test", "Auto-detect & run project tests, diagnose any failures"),
    SlashCommandSpec("/fix", "Locate root cause of errors or test failures & fix cleanly"),
    SlashCommandSpec("/preview", "Launch live web preview (port number or static folder)"),
    SlashCommandSpec("/memory", "View or append permanent rules in ENVO.md"),
    SlashCommandSpec("/context", "Inspect context window token breakdown & budget"),
    SlashCommandSpec("/context auto", "Auto-scale max context tokens by task complexity"),
    SlashCommandSpec("/context fixed", "Lock context budget to full ENVO_MAX_CONTEXT_TOKENS"),
    SlashCommandSpec("/doctor", "Run instant RDP environment, git, node & server diagnostics"),
    SlashCommandSpec("/plan", "Read-only exploration & structured plan approval"),
    SlashCommandSpec("/mode ask", "Require approval for edits and commands"),
    SlashCommandSpec("/mode accept-edits", "Auto-allow file edits, ask for shell commands"),
    SlashCommandSpec("/mode auto", "Autonomous execution without approval popups"),
    SlashCommandSpec("/think", "One-shot deep reasoning for a single prompt (/think <prompt>)"),
    SlashCommandSpec("/think on", "Keep deep reasoning enabled for subsequent turns"),
    SlashCommandSpec("/think off", "Fast mode (default): zero hidden reasoning tokens"),
    SlashCommandSpec("/think auto", "Auto-adaptive: fast on routine steps, deep on complex tasks"),
    SlashCommandSpec("/think always", "Always deep: full reasoning on every iteration"),
    SlashCommandSpec("/fast", "Shortcut to switch to fast mode immediately"),
    SlashCommandSpec("/budget", "View or set session USD spend cap (/budget 1.50 | off)"),
    SlashCommandSpec("/audit", "Inspect token efficiency, cache hit rate & context savings"),
    SlashCommandSpec("/compact", "Summarize older turns to free context"),
    SlashCommandSpec("/undo", "Rewind workspace & history to a checkpoint"),
    SlashCommandSpec("/diff", "Print current git diff"),
    SlashCommandSpec("/todos", "List current task checklist"),
    SlashCommandSpec("/tasks", "Inspect running background tasks"),
    SlashCommandSpec("/model fast", "Switch to Agentfone Flash"),
    SlashCommandSpec("/model planner", "Switch to Agentfone Pro"),
    SlashCommandSpec("/init", "Analyze repository and generate ENVO.md"),
    SlashCommandSpec("/cost", "Show session token & cost breakdown"),
    SlashCommandSpec("/mcp", "Reload & list connected MCP tools"),
    SlashCommandSpec("/clear", "Clear session conversation history"),
    SlashCommandSpec("/help", "Show all slash commands"),
)

data class LiveActivityUi(
    val phase: String = "working",
    val label: String = "Working…",
    val toolName: String = "",
    val target: String = "",
    val startedAtMs: Long = System.currentTimeMillis(),
    val lifecycleStage: String = "planning", // "planning" | "searching" | "coding" | "testing"
    val visitedStages: List<String> = emptyList(),
)

data class LiveToolDraftUi(
    val toolId: String = "",
    val name: String = "",
    val target: String = "",
    val code: String = "",
    val lineCount: Int = 0,
)

data class PlanApprovalUi(
    val recommendedModel: String, // "fast" | "planner"
    val selectedModel: String,    // "fast" | "planner"
    val stepCount: Int,
    val reason: String,
)

data class TerminalEntryUi(
    val runId: String,
    val command: String,
    val output: String = "",
    val isRunning: Boolean = true,
    val exitCode: Int? = null,
    val durationMs: Int = 0,
    val startedAtMs: Long = System.currentTimeMillis(),
)

data class LiveStreamUiState(
    val streamSessionId: String? = null,
    val isTurnRunning: Boolean = false,
    val turnStartedAtMs: Long? = null,
    val thinkingStartedAtMs: Long? = null,
    val thinkingDurationSec: Int = 0,
    val streamingContent: String = "",
    val streamingThinking: String = "",
    val liveActivity: LiveActivityUi? = null,
    val liveToolDraft: LiveToolDraftUi? = null,
)

data class ConsoleUiState(
    val sessionId: String? = null,
    val sessionUid: String? = null,
    val streamSessionId: String? = null,
    val sessionTitle: String = "No Session Selected",
    val serverBaseUrl: String = "",
    val serverAuthToken: String = "",
    val connectionState: WsConnectionState = WsConnectionState.DISCONNECTED,
    val permissionMode: String = "ask",
    val activeModel: String = "",
    val fastBackendModel: String = "",
    val plannerBackendModel: String = "",
    val thinkingEnabled: Boolean = false,
    val dynamicContextEnabled: Boolean = true,
    val effectiveContextTokens: Int = 64000,
    val configuredMaxContextTokens: Int = 64000,
    val contextTier: String = "balanced",
    val fullRdpAccess: Boolean = false,
    val availableModels: List<String> = emptyList(),
    val isTurnRunning: Boolean = false,
    val turnStartedAtMs: Long? = null,
    val thinkingStartedAtMs: Long? = null,
    val thinkingDurationSec: Int = 0,
    val liveActivity: LiveActivityUi? = null,
    val liveToolDraft: LiveToolDraftUi? = null,
    val messages: List<ChatMessageEntity> = emptyList(),
    val toolCalls: List<ToolCallEntity> = emptyList(),
    val artifacts: List<ArtifactEntity> = emptyList(),
    val stagedAttachments: List<PendingAttachmentUi> = emptyList(),
    val isUploadingAttachments: Boolean = false,
    val downloadingArtifactIds: Set<String> = emptySet(),
    val streamingContent: String = "",
    val streamingThinking: String = "",
    val todos: List<TodoItemPayload> = emptyList(),
    val subagents: List<SubagentUi> = emptyList(),
    val backgroundTasks: List<BackgroundTaskPayload> = emptyList(),
    val checkpoints: List<CheckpointDto> = emptyList(),
    val telemetry: TelemetryUi = TelemetryUi(),
    val pendingApproval: PendingApprovalUi? = null,
    val pendingPlan: PendingPlanUi? = null,
    val statusNotice: String? = null,
    val errorMessage: String? = null,
    // Universal Live Website & Web App Previews
    val previews: List<PreviewItemDto> = emptyList(),
    val detectedPorts: List<DetectedPortDto> = emptyList(),
    val staticPreviewEntry: String = "",
    val showPreviewModal: Boolean = false,
    val activePreview: PreviewItemDto? = null,
    val activePreviewUrl: String? = null,
    val isLoadingPreviews: Boolean = false,
    val previewError: String? = null,
    // Workspace Files & Diff tabs
    val filesCurrentPath: String = ".",
    val filesEntries: List<FileEntryDto> = emptyList(),
    val isLoadingFiles: Boolean = false,
    val viewingFilePath: String? = null,
    val viewingFileContent: String? = null,
    val gitDiffText: String = "",
    val isLoadingDiff: Boolean = false,
    // Claude Code Power Features: Custom Commands, Project Memory (ENVO.md), Context Inspector
    val customCommands: List<SlashCommandSpec> = emptyList(),
    val memoryFilename: String = "ENVO.md",
    val memoryContent: String = "",
    val isLoadingMemory: Boolean = false,
    val isSavingMemory: Boolean = false,
    val contextBreakdown: ContextBreakdownResponse? = null,
    val isLoadingContext: Boolean = false,
    val lastUserPrompt: String = "",
    // Phase 2 Workflow Power Features
    val planApproval: PlanApprovalUi? = null,
    val turnDiffs: List<TurnDiffPayload> = emptyList(),
    val viewingTurnDiff: TurnDiffPayload? = null,
    val uiScreenshots: List<UiScreenshotPayload> = emptyList(),
    val terminalEntries: List<TerminalEntryUi> = emptyList(),
    val activeTerminalRunId: String? = null,
    val terminalHistory: List<String> = emptyList(),
    val mcpServers: List<McpServerStatusDto> = emptyList(),
    val mcpTemplates: List<McpTemplateDto> = emptyList(),
    val isLoadingMcp: Boolean = false,
    val mcpError: String? = null,
    val customPresets: List<PromptPresetEntity> = emptyList(),
    val pendingWidgetAction: String? = null,
) {
    val isStreamBoundToActiveSession: Boolean
        get() = sessionId != null && streamSessionId == sessionId
}

@OptIn(ExperimentalCoroutinesApi::class)
class ConsoleViewModel(
    private val appContext: Context,
    private val repository: EnvoRepository,
) : ViewModel() {

    private val activeSessionId = MutableStateFlow<String?>(null)

    private val _uiState = MutableStateFlow(ConsoleUiState())
    val uiState: StateFlow<ConsoleUiState> = _uiState.asStateFlow()

    // Isolated high-frequency live streaming state so token bursts NEVER recompose the whole screen
    private val _liveStreamState = MutableStateFlow(LiveStreamUiState())
    val liveStreamState: StateFlow<LiveStreamUiState> = _liveStreamState.asStateFlow()

    // Narrow connection state flow so the app shell/nav bar NEVER recomposes on chat updates
    val connectionState: StateFlow<WsConnectionState> = repository.wsConnectionState

    private val _voiceSignals = MutableSharedFlow<VoiceAgentSignal>(extraBufferCapacity = 96)
    val voiceSignals: SharedFlow<VoiceAgentSignal> = _voiceSignals.asSharedFlow()

    private var initSessionJob: Job? = null
    private var openSessionJob: Job? = null
    private var reconnectSyncJob: Job? = null
    private var filesJob: Job? = null
    private var diffJob: Job? = null
    private var previewsJob: Job? = null
    private var commandsJob: Job? = null
    private var memoryJob: Job? = null
    private var contextJob: Job? = null
    private var mcpJob: Job? = null

    // Buffered token/draft builders strictly bound to streamBufferSessionId and flushed at ~14fps (72ms) cadence
    private val streamContentBuffer = StringBuilder()
    private val streamThinkingBuffer = StringBuilder()
    @Volatile
    private var pendingToolDraft: LiveToolDraftUi? = null
    @Volatile
    private var toolDraftDirty: Boolean = false
    @Volatile
    private var streamBufferSessionId: String? = null
    private var flushJob: Job? = null
    private var seqPersistJob: Job? = null
    @Volatile
    private var pendingSeqSessionId: String? = null
    @Volatile
    private var pendingLastSeq: Long = 0L
    @Volatile
    private var lastWidgetSyncAtMs: Long = 0L
    private var lastTimelineTs: Long = 0L
    @Volatile
    private var hasReceivedSessionStateForActiveSession: Boolean = false
    @Volatile
    private var lastUserModelSwitchAtMs: Long = 0L

    private fun scheduleDebouncedSeqPersist(sessionId: String, seq: Long) {
        if (seq <= 0L) return
        if (pendingSeqSessionId == sessionId && seq <= pendingLastSeq) return
        pendingSeqSessionId = sessionId
        pendingLastSeq = seq
        if (seqPersistJob?.isActive == true) return
        seqPersistJob = viewModelScope.launch(Dispatchers.IO) {
            delay(500L)
            val sid = pendingSeqSessionId ?: return@launch
            val toWrite = pendingLastSeq
            if (toWrite > 0L) {
                repository.updateSessionLastSeq(sid, toWrite)
            }
        }
    }

    private suspend fun flushPendingSeqNow(sessionId: String, seq: Long = 0L) {
        seqPersistJob?.cancel()
        seqPersistJob = null
        val targetSeq = maxOf(if (pendingSeqSessionId == sessionId) pendingLastSeq else 0L, seq)
        if (targetSeq > 0L) {
            pendingSeqSessionId = sessionId
            pendingLastSeq = targetSeq
            repository.updateSessionLastSeq(sessionId, targetSeq)
        }
    }

    private fun cancelSessionScopedJobs() {
        openSessionJob?.cancel()
        openSessionJob = null
        reconnectSyncJob?.cancel()
        reconnectSyncJob = null
        flushJob?.cancel()
        flushJob = null
        filesJob?.cancel()
        filesJob = null
        diffJob?.cancel()
        diffJob = null
        previewsJob?.cancel()
        previewsJob = null
        commandsJob?.cancel()
        commandsJob = null
        memoryJob?.cancel()
        memoryJob = null
        contextJob?.cancel()
        contextJob = null
        mcpJob?.cancel()
        mcpJob = null
    }

    private fun nextTimelineTimestamp(): Long {
        val maxExisting = maxOf(
            _uiState.value.messages.maxOfOrNull { it.createdAt } ?: 0L,
            _uiState.value.toolCalls.maxOfOrNull { it.createdAt } ?: 0L,
            _uiState.value.artifacts.maxOfOrNull { it.createdAt } ?: 0L,
            lastTimelineTs,
        )
        val next = maxOf(System.currentTimeMillis(), maxExisting + 1L)
        lastTimelineTs = next
        return next
    }

    private suspend fun flushBufferedAssistantSegment(sessionId: String, seq: Long) {
        if (activeSessionId.value != sessionId || streamBufferSessionId != sessionId) return
        flushJob?.cancel()
        val text = streamContentBuffer.toString().trim()
        val thinking = streamThinkingBuffer.toString().trim()
        streamContentBuffer.clear()
        streamThinkingBuffer.clear()
        pendingToolDraft = null
        toolDraftDirty = false
        if (text.isNotBlank() || thinking.isNotBlank()) {
            val ts = nextTimelineTimestamp()
            repository.cacheMessage(
                ChatMessageEntity(
                    id = "${sessionId}_asst_${ts}_${seq}",
                    sessionId = sessionId,
                    sessionUid = _uiState.value.sessionUid.orEmpty(),
                    role = "assistant",
                    content = text,
                    thinking = thinking,
                    createdAt = ts,
                ),
            )
        }
        if (activeSessionId.value != sessionId) return
        _liveStreamState.update {
            it.copy(
                streamSessionId = sessionId,
                streamingContent = "",
                streamingThinking = "",
                liveToolDraft = null,
            )
        }
    }

    init {
        observeActiveSessionRecords()
        observeConnection()
        observeServerEvents()
        observeCustomPresets()
        initSessionJob = viewModelScope.launch {
            val lastSession = repository.loadConfigAsync().lastSessionId
            if (lastSession.isNotBlank() && activeSessionId.value == null) {
                openSession(lastSession)
            }
        }
    }

    private fun observeCustomPresets() {
        viewModelScope.launch {
            repository.observePromptPresets()
                .distinctUntilChanged()
                .collect { presets ->
                    _uiState.update { it.copy(customPresets = presets) }
                }
        }
    }

    private fun syncWidgetSnapshot(
        overrideStage: String? = null,
        overrideSubtitle: String? = null,
        throttle: Boolean = false,
    ) {
        val now = System.currentTimeMillis()
        if (throttle && (now - lastWidgetSyncAtMs) < 2_000L) return
        lastWidgetSyncAtMs = now
        val st = _uiState.value
        val live = _liveStreamState.value
        val activePreview = st.previews.firstOrNull()
        val previewUrl = activePreview?.let { resolveFullPreviewUrlSync(it.urlPath) }.orEmpty()
        val running = live.isTurnRunning || st.isTurnRunning
        val activity = live.liveActivity ?: st.liveActivity
        val stageLabel = overrideStage ?: when {
            running -> (activity?.lifecycleStage ?: "working")
                .replaceFirstChar { it.uppercase() }
            st.connectionState == WsConnectionState.CONNECTED -> "Online"
            else -> "Standby"
        }
        val subtitle = overrideSubtitle ?: when {
            running -> activity?.label?.ifBlank { "Working on ${st.sessionTitle}" }
                ?: "Working on ${st.sessionTitle}"
            st.sessionId != null -> "${st.sessionTitle} · ${st.permissionMode}"
            else -> "Tap to open Agentfone"
        }
        val snapshot = WidgetSnapshot(
            connected = st.connectionState == WsConnectionState.CONNECTED,
            isRunning = running,
            lifecycleStage = stageLabel,
            statusSubtitle = subtitle.take(100),
            modelLabel = EnvoBranding.displayModelName(
                rawModel = st.activeModel,
                fastBackend = st.fastBackendModel,
                plannerBackend = st.plannerBackendModel,
            ),
            activePreviewTitle = activePreview?.title.orEmpty(),
            activePreviewUrl = previewUrl,
            sessionId = st.sessionId.orEmpty(),
        )
        viewModelScope.launch(Dispatchers.IO) {
            runCatching { WidgetStateStore.saveAndRefresh(appContext, snapshot) }
        }
    }

    /**
     * Declaratively binds local SQLite Room streams to [activeSessionId] using flatMapLatest.
     * Switching sessions atomically cancels the previous session's DB cursor before opening the new one.
     * distinctUntilChanged() prevents high-frequency lastSeq writes from triggering full-screen recompositions.
     */
    private fun observeActiveSessionRecords() {
        viewModelScope.launch {
            activeSessionId
                .flatMapLatest { sid ->
                    if (sid == null) flowOf(Triple<String?, String?, String?>(null, null, null))
                    else repository.observeCachedSession(sid)
                        .map { Triple(sid, it?.sessionUid, it?.title) }
                        .distinctUntilChanged()
                }
                .collect { (sid, uid, title) ->
                    if (sid != null && activeSessionId.value == sid && uid != null) {
                        _uiState.update { st ->
                            val nextTitle = title?.ifBlank { st.sessionTitle } ?: st.sessionTitle
                            if (st.sessionUid == uid && st.sessionTitle == nextTitle) st
                            else st.copy(sessionUid = uid, sessionTitle = nextTitle)
                        }
                    }
                }
        }

        viewModelScope.launch {
            activeSessionId
                .flatMapLatest { sid ->
                    if (sid == null) flowOf(null to emptyList())
                    else repository.observeMessages(sid).distinctUntilChanged().map { sid to it }
                }
                .collect { (sid, list) ->
                    if (sid == activeSessionId.value) {
                        val isolated = if (sid == null) emptyList() else list.filter { it.sessionId == sid }
                        _uiState.update { st ->
                            if (st.messages == isolated) st else st.copy(messages = isolated)
                        }
                    }
                }
        }

        viewModelScope.launch {
            activeSessionId
                .flatMapLatest { sid ->
                    if (sid == null) flowOf(null to emptyList())
                    else repository.observeToolCalls(sid).distinctUntilChanged().map { sid to it }
                }
                .collect { (sid, list) ->
                    if (sid == activeSessionId.value) {
                        val isolated = if (sid == null) emptyList() else list.filter { it.sessionId == sid }
                        _uiState.update { st ->
                            if (st.toolCalls == isolated) st else st.copy(toolCalls = isolated)
                        }
                    }
                }
        }

        viewModelScope.launch {
            activeSessionId
                .flatMapLatest { sid ->
                    if (sid == null) flowOf(null to emptyList())
                    else repository.observeArtifacts(sid).distinctUntilChanged().map { sid to it }
                }
                .collect { (sid, list) ->
                    if (sid == activeSessionId.value) {
                        val isolated = if (sid == null) emptyList() else list.filter { it.sessionId == sid }
                        _uiState.update { st ->
                            if (st.artifacts == isolated) st else st.copy(artifacts = isolated)
                        }
                    }
                }
        }
    }

    private fun observeConnection() {
        viewModelScope.launch {
            var previousState: WsConnectionState? = null
            repository.wsConnectionState.collect { state ->
                val activeSid = _uiState.value.sessionId
                val wsSid = repository.webSocketClient.currentSessionId()
                // Ignore stale connection transitions from a previously disconnected session
                if (state != WsConnectionState.DISCONNECTED && activeSid != null && wsSid.isNotBlank() && wsSid != activeSid) {
                    return@collect
                }
                val wasOffline = previousState == WsConnectionState.RECONNECTING ||
                    previousState == WsConnectionState.DISCONNECTED
                previousState = state
                _uiState.update { it.copy(connectionState = state) }
                syncWidgetSnapshot()
                // Silently reconcile any replies/PDFs/DOCX finished on the 24/7 server while offline
                if (wasOffline && state == WsConnectionState.CONNECTED && activeSid != null && wsSid == activeSid) {
                    reconnectSyncJob?.cancel()
                    reconnectSyncJob = viewModelScope.launch {
                        repository.syncSessionDetail(activeSid)
                    }
                }
            }
        }
    }

    fun openSession(sessionId: String) {
        initSessionJob?.cancel()
        initSessionJob = null

        val currentSid = _uiState.value.sessionId
        val wsCurrentSid = repository.webSocketClient.currentSessionId()
        if (currentSid == sessionId &&
            wsCurrentSid == sessionId &&
            _uiState.value.connectionState == WsConnectionState.CONNECTED
        ) {
            return
        }

        val isSwitchingSession = currentSid != sessionId

        // 1. Immediately terminate any in-flight loaders & flushers from the previous session
        cancelSessionScopedJobs()
        streamContentBuffer.clear()
        streamThinkingBuffer.clear()
        pendingToolDraft = null
        toolDraftDirty = false
        streamBufferSessionId = sessionId
        lastTimelineTs = 0L
        hasReceivedSessionStateForActiveSession = false
        lastUserModelSwitchAtMs = 0L

        // 2. Immediately kill the old session's WebSocket BEFORE doing any HTTP sync so zero events bleed across!
        if (isSwitchingSession || wsCurrentSid != sessionId) {
            repository.disconnectSession()
        }

        // 3. Reset all session-scoped UI state immediately and switch the authoritative activeSessionId flow
        seqPersistJob?.cancel()
        seqPersistJob = null
        pendingSeqSessionId = null
        pendingLastSeq = 0L
        activeSessionId.value = sessionId
        _liveStreamState.value = LiveStreamUiState(streamSessionId = sessionId)
        _uiState.update { prev ->
            prev.copy(
                sessionId = sessionId,
                sessionUid = if (isSwitchingSession) null else prev.sessionUid,
                streamSessionId = sessionId,
                sessionTitle = if (isSwitchingSession) "Loading chat…" else prev.sessionTitle,
                connectionState = if (isSwitchingSession) WsConnectionState.CONNECTING else prev.connectionState,
                isTurnRunning = false,
                turnStartedAtMs = null,
                thinkingStartedAtMs = null,
                thinkingDurationSec = 0,
                liveActivity = null,
                liveToolDraft = null,
                messages = if (isSwitchingSession) emptyList() else prev.messages,
                toolCalls = if (isSwitchingSession) emptyList() else prev.toolCalls,
                artifacts = if (isSwitchingSession) emptyList() else prev.artifacts,
                stagedAttachments = if (isSwitchingSession) emptyList() else prev.stagedAttachments,
                isUploadingAttachments = false,
                streamingContent = "",
                streamingThinking = "",
                todos = emptyList(),
                subagents = emptyList(),
                backgroundTasks = emptyList(),
                checkpoints = emptyList(),
                telemetry = TelemetryUi(),
                pendingApproval = null,
                pendingPlan = null,
                statusNotice = null,
                errorMessage = null,
                previews = emptyList(),
                detectedPorts = emptyList(),
                staticPreviewEntry = "",
                activePreview = null,
                activePreviewUrl = null,
                showPreviewModal = false,
                previewError = null,
                filesCurrentPath = ".",
                filesEntries = emptyList(),
                isLoadingFiles = false,
                viewingFilePath = null,
                viewingFileContent = null,
                gitDiffText = "",
                isLoadingDiff = false,
                customCommands = emptyList(),
                memoryContent = "",
                isLoadingMemory = false,
                isSavingMemory = false,
                contextBreakdown = null,
                isLoadingContext = false,
                lastUserPrompt = "",
                planApproval = null,
                turnDiffs = if (isSwitchingSession) emptyList() else prev.turnDiffs,
                viewingTurnDiff = null,
                uiScreenshots = if (isSwitchingSession) emptyList() else prev.uiScreenshots,
                terminalEntries = if (isSwitchingSession) emptyList() else prev.terminalEntries,
                activeTerminalRunId = if (isSwitchingSession) null else prev.activeTerminalRunId,
                mcpError = null,
            )
        }

        // 4. Load cached metadata & config immediately, sync history + WS fast, lazy-load Files/Diff/MCP on tab open
        openSessionJob = viewModelScope.launch {
            val cachedDeferred = async(Dispatchers.IO) { repository.getCachedSession(sessionId) }
            val cfgDeferred = async(Dispatchers.IO) { repository.loadConfigAsync() }
            val cached = cachedDeferred.await()
            val cfg = cfgDeferred.await()
            if (activeSessionId.value != sessionId) return@launch

            val normalizedBase = SecureCredentialStore.normalizeUrl(cfg.serverUrl).trimEnd('/')
            _uiState.update {
                it.copy(
                    sessionUid = cached?.sessionUid ?: it.sessionUid,
                    sessionTitle = cached?.title?.ifBlank { it.sessionTitle } ?: it.sessionTitle,
                    permissionMode = cached?.permissionMode ?: it.permissionMode,
                    activeModel = cached?.model?.ifBlank { it.activeModel } ?: it.activeModel,
                    serverBaseUrl = normalizedBase,
                    serverAuthToken = cfg.authToken,
                )
            }

            // Launch cached/fast health lookup in parallel (hits 10m memory cache on session switches)
            val healthDeferred = async(Dispatchers.IO) {
                repository.getCachedOrFetchHealth(cfg.serverUrl, cfg.authToken, cfg.allowDebugCleartext)
            }

            // Sync authoritative server history + latestSeq before opening WS so replay starts cleanly
            val detailResult = repository.syncSessionDetail(sessionId)
            if (activeSessionId.value != sessionId) return@launch

            val missingOnServer = (detailResult.exceptionOrNull() as? retrofit2.HttpException)?.code() == 404
            if (missingOnServer) {
                repository.disconnectSession()
                activeSessionId.value = null
                streamBufferSessionId = null
                _liveStreamState.value = LiveStreamUiState()
                _uiState.update {
                    it.copy(
                        sessionId = null,
                        sessionUid = null,
                        streamSessionId = null,
                        sessionTitle = "No Session Selected",
                        messages = emptyList(),
                        toolCalls = emptyList(),
                        artifacts = emptyList(),
                        checkpoints = emptyList(),
                        statusNotice = "Previous session is no longer on this server workspace. Create or pick a session.",
                    )
                }
                return@launch
            }
            detailResult.onSuccess { cps ->
                val updated = repository.getCachedSession(sessionId)
                if (_uiState.value.sessionId != sessionId) return@launch
                val recentlySwitched = (System.currentTimeMillis() - lastUserModelSwitchAtMs) < 5_000L
                _uiState.update {
                    it.copy(
                        sessionTitle = updated?.title ?: it.sessionTitle,
                        permissionMode = updated?.permissionMode ?: it.permissionMode,
                        activeModel = if (recentlySwitched && it.activeModel.isNotBlank()) {
                            it.activeModel
                        } else {
                            updated?.model?.ifBlank { it.activeModel } ?: it.activeModel
                        },
                        checkpoints = cps,
                    )
                }
            }
            if (_uiState.value.sessionId != sessionId) return@launch
            repository.connectToSession(sessionId)

            // Only fetch lightweight slash commands & live previews eagerly; Files, Git Diff, and MCP lazy-load on demand!
            refreshCustomCommands()
            refreshPreviews()

            healthDeferred.await().onSuccess { health ->
                if (_uiState.value.sessionId != sessionId) return@onSuccess
                val resolvedFast = EnvoBranding.resolveConcreteModelId(
                    tierOrModel = "fast",
                    fastBackend = health.fastModel,
                    plannerBackend = health.plannerModel,
                    availableModels = health.availableModels,
                )
                val resolvedPlanner = EnvoBranding.resolveConcreteModelId(
                    tierOrModel = "planner",
                    fastBackend = health.fastModel,
                    plannerBackend = health.plannerModel,
                    availableModels = health.availableModels,
                )
                val recentlySwitched = (System.currentTimeMillis() - lastUserModelSwitchAtMs) < 5_000L
                _uiState.update {
                    it.copy(
                        availableModels = health.availableModels,
                        fastBackendModel = resolvedFast,
                        plannerBackendModel = resolvedPlanner,
                        activeModel = if (recentlySwitched && it.activeModel.isNotBlank()) {
                            it.activeModel
                        } else {
                            it.activeModel.ifBlank { resolvedFast }
                        },
                    )
                }
                syncWidgetSnapshot()
            }
        }
    }

    private fun observeServerEvents() {
        viewModelScope.launch {
            repository.wsEvents.collect { scoped ->
                val activeSid = _uiState.value.sessionId ?: return@collect
                // Strict two-factor session isolation: drop any late/buffered event from another session or dead socket
                if (scoped.sessionId != activeSid) return@collect
                if (scoped.connectionId != repository.webSocketClient.currentConnectionId()) return@collect

                val event = scoped.event
                if (event.seq > 0) {
                    scheduleDebouncedSeqPersist(activeSid, event.seq)
                }
                handleEvent(activeSid, event)
            }
        }
    }

    private suspend fun handleEvent(sessionId: String, event: ServerEvent) {
        if (activeSessionId.value != sessionId || streamBufferSessionId != sessionId) return
        when (event) {
            is ServerEvent.Token -> {
                val now = System.currentTimeMillis()
                streamContentBuffer.append(event.text)
                _voiceSignals.tryEmit(VoiceAgentSignal.TokenChunk(sessionId, event.text))
                if (!_uiState.value.isTurnRunning) {
                    _uiState.update { st ->
                        st.copy(
                            streamSessionId = sessionId,
                            isTurnRunning = true,
                            turnStartedAtMs = st.turnStartedAtMs ?: now,
                        )
                    }
                }
                scheduleStreamFlush(now)
            }
            is ServerEvent.Thinking -> {
                val now = System.currentTimeMillis()
                streamThinkingBuffer.append(event.text)
                if (!_uiState.value.isTurnRunning) {
                    _uiState.update { st ->
                        st.copy(
                            streamSessionId = sessionId,
                            isTurnRunning = true,
                            turnStartedAtMs = st.turnStartedAtMs ?: now,
                        )
                    }
                }
                scheduleStreamFlush(now, isThinking = true)
            }
            is ServerEvent.Activity -> {
                val now = System.currentTimeMillis()
                _voiceSignals.tryEmit(VoiceAgentSignal.ActivityMilestone(sessionId, event.phase, event.label))
                val resolvedStage = event.lifecycleStage.ifBlank {
                    inferLocalLifecycleStage(event.phase, event.toolName, _uiState.value.permissionMode)
                }
                val prevActivity = _liveStreamState.value.liveActivity
                val samePhase = prevActivity?.phase == event.phase && prevActivity.label == event.label
                val mergedVisited = if (event.visitedStages.isNotEmpty()) {
                    event.visitedStages
                } else {
                    val prev = prevActivity?.visitedStages.orEmpty()
                    if (resolvedStage in prev) prev else prev + resolvedStage
                }
                val nextActivity = LiveActivityUi(
                    phase = event.phase,
                    label = event.label,
                    toolName = event.toolName,
                    target = event.target,
                    startedAtMs = if (samePhase && prevActivity != null) prevActivity.startedAtMs else now,
                    lifecycleStage = resolvedStage,
                    visitedStages = mergedVisited,
                )
                if (event.phase != "drafting") {
                    pendingToolDraft = null
                    toolDraftDirty = false
                }
                _liveStreamState.update { live ->
                    live.copy(
                        streamSessionId = sessionId,
                        isTurnRunning = true,
                        turnStartedAtMs = live.turnStartedAtMs ?: now,
                        liveActivity = nextActivity,
                        liveToolDraft = if (event.phase == "drafting") live.liveToolDraft else null,
                    )
                }
                // Keep high-frequency activity labels strictly in _liveStreamState so ConsoleScreen never recomposes on every step!
                if (!_uiState.value.isTurnRunning) {
                    _uiState.update { st ->
                        st.copy(
                            streamSessionId = sessionId,
                            isTurnRunning = true,
                            turnStartedAtMs = st.turnStartedAtMs ?: now,
                        )
                    }
                }
                val prettyStage = resolvedStage.replaceFirstChar { it.uppercase() }
                if (EnvoNotificationHelper.isInBackground()) {
                    EnvoNotificationHelper.updateOngoingStage(
                        appContext,
                        stage = prettyStage,
                        detail = event.label,
                        sessionId = sessionId,
                    )
                }
                syncWidgetSnapshot(overrideStage = prettyStage, overrideSubtitle = event.label, throttle = true)
            }
            is ServerEvent.ToolDraft -> {
                val now = System.currentTimeMillis()
                pendingToolDraft = LiveToolDraftUi(
                    toolId = event.toolId,
                    name = event.name,
                    target = event.target,
                    code = if (event.previewCode.length > 2400) event.previewCode.takeLast(2400) else event.previewCode,
                    lineCount = event.lineCount,
                )
                toolDraftDirty = true
                if (!_uiState.value.isTurnRunning) {
                    _uiState.update { st ->
                        st.copy(
                            streamSessionId = sessionId,
                            isTurnRunning = true,
                            turnStartedAtMs = st.turnStartedAtMs ?: now,
                        )
                    }
                }
                scheduleStreamFlush(now)
            }
            is ServerEvent.PreviewReady -> {
                _voiceSignals.tryEmit(VoiceAgentSignal.ActivityMilestone(sessionId, "preview", event.preview.title))
                _uiState.update { st ->
                    val updated = listOf(event.preview) + st.previews.filterNot {
                        it.previewId == event.preview.previewId || (it.kind == event.preview.kind && it.port == event.preview.port)
                    }
                    st.copy(
                        previews = updated,
                        statusNotice = "Live preview ready: ${event.preview.title}",
                    )
                }
                syncWidgetSnapshot()
            }
            is ServerEvent.ToolCall -> {
                flushPendingSeqNow(sessionId, event.seq)
                // Flush any streamed assistant prose BEFORE this tool call so chat & tools stay in exact order
                flushBufferedAssistantSegment(sessionId, event.seq)
                pendingToolDraft = null
                toolDraftDirty = false
                val toolId = event.id.ifBlank { UUID.randomUUID().toString() }
                val existing = repository.getToolCall(sessionId, toolId)
                repository.cacheToolCall(
                    ToolCallEntity(
                        id = toolId,
                        sessionId = sessionId,
                        sessionUid = _uiState.value.sessionUid.orEmpty(),
                        name = event.name,
                        argsSummary = event.argsSummary,
                        status = event.status,
                        output = existing?.output ?: "",
                        durationMs = existing?.durationMs ?: 0,
                        warnings = existing?.warnings ?: "",
                        createdAt = existing?.createdAt ?: nextTimelineTimestamp(),
                    ),
                )
                if (activeSessionId.value != sessionId) return
                _liveStreamState.update {
                    it.copy(
                        streamSessionId = sessionId,
                        isTurnRunning = true,
                        liveToolDraft = null,
                        thinkingStartedAtMs = null,
                        thinkingDurationSec = 0,
                    )
                }
                if (!_uiState.value.isTurnRunning || _uiState.value.streamSessionId != sessionId) {
                    _uiState.update {
                        it.copy(
                            streamSessionId = sessionId,
                            isTurnRunning = true,
                        )
                    }
                }
            }
            is ServerEvent.ToolResult -> {
                val toolId = event.id.ifBlank { UUID.randomUUID().toString() }
                val existing = repository.getToolCall(sessionId, toolId)
                    ?: _uiState.value.toolCalls.firstOrNull { it.sessionId == sessionId && it.id == toolId }
                repository.cacheToolCall(
                    ToolCallEntity(
                        id = toolId,
                        sessionId = sessionId,
                        sessionUid = _uiState.value.sessionUid.orEmpty(),
                        name = event.name,
                        argsSummary = existing?.argsSummary ?: "{}",
                        status = event.status,
                        output = event.output,
                        durationMs = event.durationMs,
                        warnings = event.warnings.joinToString("\n"),
                        createdAt = existing?.createdAt ?: nextTimelineTimestamp(),
                    ),
                )
            }
            is ServerEvent.ApprovalRequest -> {
                val pending = PendingApprovalUi(
                    approvalId = event.approvalId,
                    toolCallId = event.toolCallId,
                    tool = event.tool,
                    argsSummary = event.argsSummary,
                    risk = event.risk,
                    reason = event.reason,
                    diffPreview = event.diffPreview,
                    suggestedPattern = event.suggestedPattern,
                )
                _uiState.update { it.copy(pendingApproval = pending) }
                EnvoNotificationHelper.notifyApprovalNeeded(
                    appContext,
                    event.tool,
                    event.risk,
                    event.suggestedPattern,
                    sessionId = sessionId,
                )
            }
            is ServerEvent.TodoUpdate -> {
                _uiState.update { it.copy(todos = event.items) }
            }
            is ServerEvent.PlanProposed -> {
                _uiState.update {
                    it.copy(
                        pendingPlan = PendingPlanUi(
                            title = event.title,
                            summary = event.summary,
                            steps = event.steps,
                            filesToTouch = event.filesToTouch,
                        ),
                    )
                }
                EnvoNotificationHelper.notifyApprovalNeeded(
                    appContext,
                    "Execution Plan Ready",
                    "PLAN",
                    event.title,
                    sessionId = sessionId,
                )
            }
            is ServerEvent.SubagentStart -> {
                _uiState.update { state ->
                    state.copy(
                        subagents = state.subagents + SubagentUi(event.id, event.task, "running"),
                    )
                }
            }
            is ServerEvent.SubagentDone -> {
                _uiState.update { state ->
                    state.copy(
                        subagents = state.subagents.map {
                            if (it.id == event.id) it.copy(status = "done", summary = event.summary) else it
                        },
                    )
                }
            }
            is ServerEvent.TaskUpdate -> {
                _uiState.update { state ->
                    val filtered = state.backgroundTasks.filterNot { it.id == event.task.id }
                    state.copy(backgroundTasks = listOf(event.task) + filtered)
                }
                if (event.task.status == "completed" || event.task.status == "failed") {
                    EnvoNotificationHelper.notifyTaskFinished(
                        appContext,
                        title = "Task ${event.task.status}: ${event.task.command.take(40)}",
                        detail = event.task.tail.takeLast(120),
                        sessionId = sessionId,
                        onlyWhenBackground = true,
                    )
                }
            }
            is ServerEvent.CheckpointCreated -> {
                _uiState.update { state ->
                    state.copy(checkpoints = listOf(event.checkpoint) + state.checkpoints.filterNot { it.id == event.checkpoint.id })
                }
            }
            is ServerEvent.Usage -> {
                val rawGenMs = event.latencyMs - event.ttftMs
                val effectiveMs = if (rawGenMs >= 250) rawGenMs else event.latencyMs
                val tps = if (event.completionTokens > 0 && effectiveMs >= 250) {
                    (event.completionTokens / (effectiveMs / 1000.0)).coerceIn(0.0, 2000.0)
                } else {
                    0.0
                }
                _uiState.update { state ->
                    state.copy(
                        activeModel = event.model.ifBlank { state.activeModel },
                        dynamicContextEnabled = event.dynamicContextEnabled ?: state.dynamicContextEnabled,
                        effectiveContextTokens = if (event.effectiveMaxTokens > 0) event.effectiveMaxTokens else state.effectiveContextTokens,
                        configuredMaxContextTokens = if (event.configuredMaxTokens > 0) event.configuredMaxTokens else state.configuredMaxContextTokens,
                        contextTier = event.contextTier.ifBlank { state.contextTier },
                        telemetry = TelemetryUi(
                            model = event.model,
                            promptTokens = event.promptTokens,
                            completionTokens = event.completionTokens,
                            estCost = state.telemetry.estCost + event.estCost,
                            latencyMs = event.latencyMs,
                            ttftMs = event.ttftMs,
                            tokensPerSec = tps,
                            contextPercent = event.contextPercent,
                        ),
                    )
                }
            }
            is ServerEvent.ModeChanged -> _uiState.update { it.copy(permissionMode = event.mode) }
            is ServerEvent.ModelChanged -> {
                val resolved = EnvoBranding.resolveConcreteModelId(
                    tierOrModel = event.model,
                    fastBackend = _uiState.value.fastBackendModel,
                    plannerBackend = _uiState.value.plannerBackendModel,
                    availableModels = _uiState.value.availableModels,
                )
                _uiState.update { it.copy(activeModel = resolved) }
                repository.updateSessionModel(sessionId, resolved)
                syncWidgetSnapshot()
            }
            is ServerEvent.ThinkingChanged -> _uiState.update { it.copy(thinkingEnabled = event.enabled) }
            is ServerEvent.DynamicContextChanged -> _uiState.update {
                it.copy(
                    dynamicContextEnabled = event.enabled,
                    effectiveContextTokens = event.effectiveMaxTokens,
                    configuredMaxContextTokens = event.configuredMaxTokens,
                    contextTier = event.tier,
                )
            }
            is ServerEvent.ArtifactCreated -> {
                repository.cacheArtifact(sessionId, event.artifact)
                _uiState.update {
                    it.copy(statusNotice = "Ready to download: ${event.artifact.filename}")
                }
            }
            is ServerEvent.TurnDiff -> {
                val ts = nextTimelineTimestamp()
                val stamped = event.diff.copy(createdAtMs = ts)
                _uiState.update { st ->
                    val existingIdx = st.turnDiffs.indexOfFirst {
                        it.turnIndex == stamped.turnIndex && it.checkpointId == stamped.checkpointId
                    }
                    val updated = if (existingIdx >= 0) {
                        st.turnDiffs.toMutableList().apply { set(existingIdx, stamped) }
                    } else {
                        st.turnDiffs + stamped
                    }
                    st.copy(turnDiffs = updated)
                }
            }
            is ServerEvent.UiScreenshot -> {
                val ts = nextTimelineTimestamp()
                val stamped = event.screenshot.copy(createdAtMs = ts)
                _uiState.update { st ->
                    val updated = st.uiScreenshots.filterNot { it.screenshotId == stamped.screenshotId } + stamped
                    st.copy(uiScreenshots = updated)
                }
            }
            is ServerEvent.TerminalChunk -> {
                _uiState.update { st ->
                    val idx = st.terminalEntries.indexOfFirst { it.runId == event.runId }
                    if (idx >= 0) {
                        val list = st.terminalEntries.toMutableList()
                        val cur = list[idx]
                        list[idx] = cur.copy(output = (cur.output + event.text).takeLast(32_000))
                        st.copy(terminalEntries = list)
                    } else {
                        st.copy(
                            terminalEntries = st.terminalEntries + TerminalEntryUi(
                                runId = event.runId,
                                command = "",
                                output = event.text,
                                isRunning = true,
                            ),
                        )
                    }
                }
            }
            is ServerEvent.TerminalDone -> {
                _uiState.update { st ->
                    val updated = st.terminalEntries.map { entry ->
                        if (entry.runId == event.runId) {
                            entry.copy(
                                isRunning = false,
                                exitCode = event.exitCode,
                                durationMs = event.durationMs,
                            )
                        } else {
                            entry
                        }
                    }
                    st.copy(
                        terminalEntries = updated,
                        activeTerminalRunId = if (st.activeTerminalRunId == event.runId) null else st.activeTerminalRunId,
                    )
                }
            }
            is ServerEvent.SessionStateSnapshot -> {
                hasReceivedSessionStateForActiveSession = true
                if (!event.running) {
                    repository.markRunningToolCallsStopped(
                        sessionId,
                        "Process stopped or server restarted.",
                    )
                }
                if (event.artifacts.isNotEmpty()) {
                    repository.cacheArtifacts(sessionId, event.artifacts)
                }
                if (activeSessionId.value != sessionId) return
                val recentlySwitched = (System.currentTimeMillis() - lastUserModelSwitchAtMs) < 5_000L
                _liveStreamState.update { live ->
                    live.copy(
                        streamSessionId = sessionId,
                        isTurnRunning = event.running,
                        liveActivity = if (event.running) {
                            live.liveActivity ?: LiveActivityUi(phase = "working", label = "Working on your RDP…")
                        } else {
                            null
                        },
                        liveToolDraft = if (event.running) live.liveToolDraft else null,
                    )
                }
                _uiState.update {
                    val liveAvail = if (event.availableModels.isNotEmpty()) event.availableModels else it.availableModels
                    val liveFast = event.fastModel.trim().ifBlank { it.fastBackendModel }
                    val livePlanner = event.plannerModel.trim().ifBlank { it.plannerBackendModel }
                    it.copy(
                        streamSessionId = sessionId,
                        permissionMode = event.mode,
                        availableModels = liveAvail,
                        fastBackendModel = liveFast,
                        plannerBackendModel = livePlanner,
                        activeModel = if (recentlySwitched && it.activeModel.isNotBlank()) {
                            it.activeModel
                        } else {
                            event.model.ifBlank { it.activeModel.ifBlank { liveFast } }
                        },
                        thinkingEnabled = event.thinkingEnabled,
                        dynamicContextEnabled = event.dynamicContextEnabled,
                        effectiveContextTokens = event.effectiveContextTokens,
                        configuredMaxContextTokens = event.configuredMaxContextTokens,
                        contextTier = event.contextTier,
                        fullRdpAccess = event.fullRdpAccess,
                        isTurnRunning = event.running,
                        liveActivity = if (event.running) {
                            it.liveActivity ?: LiveActivityUi(phase = "working", label = "Working on your RDP…")
                        } else {
                            null
                        },
                        liveToolDraft = if (event.running) it.liveToolDraft else null,
                        todos = event.todos,
                        backgroundTasks = event.tasks,
                        previews = if (event.previews.isNotEmpty()) event.previews else it.previews,
                    )
                }
                if (event.fastModel.isBlank() || event.plannerModel.isBlank()) {
                    refreshServerModels(force = true)
                }
                syncWidgetSnapshot()
            }
            is ServerEvent.Done -> {
                flushJob?.cancel()
                flushPendingSeqNow(sessionId, event.seq)
                val buffered = streamContentBuffer.toString().trim()
                val text = buffered.ifBlank { event.content.trim() }
                val thinking = streamThinkingBuffer.toString().trim()
                streamContentBuffer.clear()
                streamThinkingBuffer.clear()
                pendingToolDraft = null
                toolDraftDirty = false
                repository.markRunningToolCallsStopped(
                    sessionId,
                    if (event.reason == "cancelled") "Stopped manually by user." else "Process ended.",
                )
                // Deduplicate historical replays (e.g. older servers sending old `done` events before `session_state`)
                val isHistoricalReplay = !hasReceivedSessionStateForActiveSession && buffered.isBlank()
                val alreadyPersisted = buffered.isBlank() && text.isNotBlank() &&
                    _uiState.value.messages.takeLast(12).any { it.role == "assistant" && it.content.trim() == text }
                if (!isHistoricalReplay && !alreadyPersisted && (text.isNotBlank() || thinking.isNotBlank())) {
                    val ts = nextTimelineTimestamp()
                    repository.cacheMessage(
                        ChatMessageEntity(
                            id = "${sessionId}_asst_${ts}_${event.seq}",
                            sessionId = sessionId,
                            sessionUid = _uiState.value.sessionUid.orEmpty(),
                            role = "assistant",
                            content = text,
                            thinking = thinking,
                            createdAt = ts,
                        ),
                    )
                }
                if (activeSessionId.value != sessionId) return
                val planApprovalBar = if (!isHistoricalReplay && event.planReady != null) {
                    PlanApprovalUi(
                        recommendedModel = event.planReady.recommendedModel,
                        selectedModel = event.planReady.recommendedModel,
                        stepCount = event.planReady.stepCount,
                        reason = event.planReady.reason,
                    )
                } else {
                    null
                }
                val doneDiff = if (!isHistoricalReplay && event.turnDiff != null && event.turnDiff.filesChanged > 0) {
                    event.turnDiff.copy(createdAtMs = nextTimelineTimestamp())
                } else {
                    null
                }
                _liveStreamState.value = LiveStreamUiState(streamSessionId = sessionId)
                _uiState.update { st ->
                    val mergedDiffs = if (doneDiff != null && st.turnDiffs.none {
                            it.turnIndex == doneDiff.turnIndex && it.checkpointId == doneDiff.checkpointId
                        }
                    ) {
                        st.turnDiffs + doneDiff
                    } else {
                        st.turnDiffs
                    }
                    st.copy(
                        streamSessionId = sessionId,
                        isTurnRunning = false,
                        turnStartedAtMs = null,
                        thinkingStartedAtMs = null,
                        thinkingDurationSec = 0,
                        liveActivity = null,
                        liveToolDraft = null,
                        streamingContent = "",
                        streamingThinking = "",
                        planApproval = planApprovalBar ?: st.planApproval,
                        turnDiffs = mergedDiffs,
                    )
                }
                if (!isHistoricalReplay) {
                    _voiceSignals.tryEmit(VoiceAgentSignal.TurnComplete(sessionId = sessionId, finalText = text, reason = event.reason))
                    EnvoSyncService.stop(appContext)
                    if (event.reason != "slash_command" && event.reason != "cancelled") {
                        val notifTitle = when {
                            planApprovalBar != null -> "Plan ready for approval"
                            doneDiff != null -> "Edits complete (${doneDiff.filesChanged} file${if (doneDiff.filesChanged == 1) "" else "s"})"
                            else -> "Agentfone finished: ${_uiState.value.sessionTitle.take(28)}"
                        }
                        val notifBody = when {
                            planApprovalBar != null -> "Tap to approve & build with ${EnvoBranding.displayModelName(planApprovalBar.recommendedModel)}"
                            doneDiff != null -> "+${doneDiff.additions} -${doneDiff.deletions} · ${text.take(100)}"
                            else -> text.ifBlank { "Agent turn complete." }.take(140)
                        }
                        EnvoNotificationHelper.notifyTaskFinished(
                            appContext,
                            title = notifTitle,
                            detail = notifBody,
                            sessionId = sessionId,
                            onlyWhenBackground = true,
                        )
                    }
                    syncWidgetSnapshot(
                        overrideStage = "Online",
                        overrideSubtitle = if (planApprovalBar != null) {
                            "Plan ready · Tap to approve"
                        } else {
                            "${_uiState.value.sessionTitle} · Ready"
                        },
                    )
                }
            }
            is ServerEvent.Error -> {
                flushPendingSeqNow(sessionId, event.seq)
                flushBufferedAssistantSegment(sessionId, event.seq)
                repository.markRunningToolCallsStopped(sessionId, "Stopped after server error.")
                if (activeSessionId.value != sessionId) return
                _liveStreamState.value = LiveStreamUiState(streamSessionId = sessionId)
                _uiState.update {
                    it.copy(
                        streamSessionId = sessionId,
                        isTurnRunning = false,
                        turnStartedAtMs = null,
                        thinkingStartedAtMs = null,
                        thinkingDurationSec = 0,
                        liveActivity = null,
                        liveToolDraft = null,
                        errorMessage = event.message,
                    )
                }
                _voiceSignals.tryEmit(VoiceAgentSignal.TurnError(sessionId = sessionId, message = event.message))
                EnvoSyncService.stop(appContext)
                EnvoNotificationHelper.notifyTaskFinished(
                    appContext,
                    title = "Agentfone error",
                    detail = event.message.take(140),
                    sessionId = sessionId,
                    onlyWhenBackground = true,
                )
                syncWidgetSnapshot(overrideStage = "Error", overrideSubtitle = event.message.take(80))
            }
        }
    }

    private fun inferLocalLifecycleStage(phase: String, toolName: String, permissionMode: String): String {
        val tool = toolName.lowercase()
        return when {
            tool in setOf("inspect_preview_ui", "web_preview_open", "web_preview_status", "run_command", "task_start") -> "testing"
            tool in setOf("write_file", "edit_file", "multi_edit", "apply_patch", "delete_file", "create_pdf", "create_docx") -> "coding"
            tool in setOf("read_file", "read_symbol", "read_document", "list_dir", "glob", "search", "search_output", "tool_search", "repo_map", "code_outline", "web_search", "web_fetch") -> "searching"
            phase in setOf("verifying") -> "testing"
            phase in setOf("drafting") -> "coding"
            phase in setOf("planning") || permissionMode == "plan" -> "planning"
            else -> "coding"
        }
    }

    private fun scheduleStreamFlush(nowMs: Long = System.currentTimeMillis(), isThinking: Boolean = false) {
        val targetSid = activeSessionId.value ?: return
        if (streamBufferSessionId != targetSid) return
        if (flushJob?.isActive == true) return
        flushJob = viewModelScope.launch {
            delay(72L)
            if (activeSessionId.value != targetSid || streamBufferSessionId != targetSid) return@launch
            val contentSnapshot = streamContentBuffer.toString()
            val thinkingSnapshot = streamThinkingBuffer.toString()
            val draftSnapshot = if (toolDraftDirty) {
                toolDraftDirty = false
                pendingToolDraft
            } else {
                null
            }
            _liveStreamState.update { live ->
                val thinkStart = if (isThinking || thinkingSnapshot.isNotEmpty()) {
                    live.thinkingStartedAtMs ?: nowMs
                } else {
                    live.thinkingStartedAtMs
                }
                val thinkDur = if (contentSnapshot.isNotEmpty() && thinkStart != null && live.thinkingDurationSec == 0) {
                    ((System.currentTimeMillis() - thinkStart) / 1000L).toInt().coerceAtLeast(1)
                } else {
                    live.thinkingDurationSec
                }
                live.copy(
                    streamSessionId = targetSid,
                    isTurnRunning = true,
                    turnStartedAtMs = live.turnStartedAtMs ?: nowMs,
                    thinkingStartedAtMs = thinkStart,
                    thinkingDurationSec = thinkDur,
                    streamingContent = contentSnapshot,
                    streamingThinking = thinkingSnapshot,
                    liveToolDraft = draftSnapshot ?: live.liveToolDraft,
                )
            }
        }
    }

    fun stageAttachment(uri: Uri) {
        if (_uiState.value.stagedAttachments.size >= 6) {
            _uiState.update { it.copy(errorMessage = "You can attach up to 6 files per message.") }
            return
        }
        viewModelScope.launch {
            val meta = repository.inspectLocalUri(uri)
            val item = PendingAttachmentUi(
                id = UUID.randomUUID().toString(),
                uri = meta.uri,
                displayName = meta.displayName,
                mimeType = meta.mimeType,
                sizeBytes = meta.sizeBytes,
                kind = meta.kind,
            )
            _uiState.update { state ->
                state.copy(
                    stagedAttachments = state.stagedAttachments + item,
                    errorMessage = null,
                )
            }
        }
    }

    fun removeStagedAttachment(id: String) {
        _uiState.update { state ->
            state.copy(stagedAttachments = state.stagedAttachments.filterNot { it.id == id })
        }
    }

    fun sendPrompt(rawText: String) {
        val text = rawText.trim()
        val sid = _uiState.value.sessionId ?: return
        val staged = _uiState.value.stagedAttachments
        if (text.isBlank() && staged.isEmpty()) return

        if (text == "/clear") {
            viewModelScope.launch { repository.clearLocalSessionHistory(sid) }
        }

        var outboundText = text
        if (text.lowercase().startsWith("/model ")) {
            val requested = text.substringAfter(" ").trim()
            if (requested.isNotBlank()) {
                val st = _uiState.value
                val concreteModel = EnvoBranding.resolveConcreteModelId(
                    tierOrModel = requested,
                    fastBackend = st.fastBackendModel,
                    plannerBackend = st.plannerBackendModel,
                    availableModels = st.availableModels,
                )
                lastUserModelSwitchAtMs = System.currentTimeMillis()
                _uiState.update { it.copy(activeModel = concreteModel) }
                viewModelScope.launch { repository.updateSessionModel(sid, concreteModel) }
                syncWidgetSnapshot()
                outboundText = "/model $concreteModel"
            }
        }

        if (staged.isEmpty()) {
            val sent = repository.webSocketClient.sendUserMessage(outboundText)
            if (!sent) {
                _uiState.update { it.copy(errorMessage = "Not connected to server. Wait for reconnect or check Setup.") }
                return
            }

            val now = System.currentTimeMillis()
            streamContentBuffer.clear()
            streamThinkingBuffer.clear()
            streamBufferSessionId = sid
            val activityPhase = when {
                text.startsWith("!") -> "tool"
                text.startsWith("#") -> "working"
                else -> "connecting"
            }
            val activeModelName = EnvoBranding.displayModelName(
                rawModel = _uiState.value.activeModel,
                fastBackend = _uiState.value.fastBackendModel,
                plannerBackend = _uiState.value.plannerBackendModel,
            )
            val activityLabel = when {
                text.startsWith("!") -> "Direct shell: ${text.drop(1).trim().take(48)}"
                text.startsWith("#") -> "Saving rule to ENVO.md…"
                else -> "Sending to $activeModelName…"
            }
            val initialStage = if (_uiState.value.permissionMode == "plan") "planning" else "planning"
            val initialActivity = LiveActivityUi(
                phase = activityPhase,
                label = activityLabel,
                startedAtMs = now,
                lifecycleStage = initialStage,
                visitedStages = listOf(initialStage),
            )
            _liveStreamState.value = LiveStreamUiState(
                streamSessionId = sid,
                isTurnRunning = true,
                turnStartedAtMs = now,
                liveActivity = initialActivity,
            )
            _uiState.update {
                it.copy(
                    streamSessionId = sid,
                    isTurnRunning = true,
                    turnStartedAtMs = now,
                    thinkingStartedAtMs = null,
                    thinkingDurationSec = 0,
                    planApproval = null,
                    liveActivity = initialActivity,
                    liveToolDraft = null,
                    errorMessage = null,
                    statusNotice = null,
                    lastUserPrompt = if (!text.startsWith("/") && !text.startsWith("#")) text else it.lastUserPrompt,
                )
            }
            syncWidgetSnapshot(overrideStage = "Planning", overrideSubtitle = activityLabel)
            EnvoSyncService.start(appContext, _uiState.value.sessionTitle)

            val boundUid = _uiState.value.sessionUid.orEmpty()
            val userTs = nextTimelineTimestamp()
            viewModelScope.launch {
                repository.cacheMessage(
                    ChatMessageEntity(
                        id = "${sid}_usr_${userTs}",
                        sessionId = sid,
                        sessionUid = boundUid,
                        role = "user",
                        content = text,
                        createdAt = userTs,
                    ),
                )
            }
            return
        }

        // Upload staged phone files/images first, then dispatch user_message with structured attachments
        viewModelScope.launch {
            _uiState.update {
                it.copy(
                    isUploadingAttachments = true,
                    errorMessage = null,
                    statusNotice = "Uploading ${staged.size} attachment${if (staged.size > 1) "s" else ""}…",
                )
            }
            val uploaded = mutableListOf<UploadedAttachmentPayload>()
            for (item in staged) {
                val res = repository.uploadUri(sid, item.uri)
                if (_uiState.value.sessionId != sid) return@launch
                val up = res.getOrElse { err ->
                    _uiState.update {
                        it.copy(
                            isUploadingAttachments = false,
                            statusNotice = null,
                            errorMessage = "Failed to upload ${item.displayName}: ${err.message ?: "error"}",
                        )
                    }
                    return@launch
                }
                uploaded.add(
                    UploadedAttachmentPayload(
                        path = up.path,
                        name = up.name.ifBlank { item.displayName },
                        mimeType = up.mimeType.ifBlank { item.mimeType },
                        size = if (up.size > 0L) up.size else item.sizeBytes,
                        kind = up.kind.ifBlank { item.kind },
                    ),
                )
            }

            if (_uiState.value.sessionId != sid) return@launch
            val promptToSend = text.ifBlank {
                if (uploaded.all { it.kind == "image" }) {
                    "Analyze the attached image(s) and help me accordingly."
                } else {
                    "Analyze the attached file(s) and help me accordingly."
                }
            }

            val sent = repository.webSocketClient.sendUserMessage(promptToSend, uploaded)
            if (!sent) {
                _uiState.update {
                    it.copy(
                        isUploadingAttachments = false,
                        statusNotice = null,
                        errorMessage = "Not connected to server. Wait for reconnect or check Setup.",
                    )
                }
                return@launch
            }

            val now = System.currentTimeMillis()
            streamContentBuffer.clear()
            streamThinkingBuffer.clear()
            streamBufferSessionId = sid
            val activeModelName = EnvoBranding.displayModelName(
                rawModel = _uiState.value.activeModel,
                fastBackend = _uiState.value.fastBackendModel,
                plannerBackend = _uiState.value.plannerBackendModel,
            )
            val boundUid = _uiState.value.sessionUid.orEmpty()
            val uploadActivity = LiveActivityUi(
                phase = "connecting",
                label = "Sending files to $activeModelName…",
                startedAtMs = now,
                lifecycleStage = "planning",
                visitedStages = listOf("planning"),
            )
            _liveStreamState.value = LiveStreamUiState(
                streamSessionId = sid,
                isTurnRunning = true,
                turnStartedAtMs = now,
                liveActivity = uploadActivity,
            )
            _uiState.update {
                it.copy(
                    streamSessionId = sid,
                    stagedAttachments = emptyList(),
                    isUploadingAttachments = false,
                    isTurnRunning = true,
                    turnStartedAtMs = now,
                    thinkingStartedAtMs = null,
                    thinkingDurationSec = 0,
                    planApproval = null,
                    liveActivity = uploadActivity,
                    liveToolDraft = null,
                    errorMessage = null,
                    statusNotice = null,
                )
            }
            syncWidgetSnapshot(overrideStage = "Planning", overrideSubtitle = "Uploading files to $activeModelName")
            EnvoSyncService.start(appContext, _uiState.value.sessionTitle)

            val summary = uploaded.joinToString("||") { "${it.kind}|${it.name}|${it.size}" }
            val userTs = nextTimelineTimestamp()
            repository.cacheMessage(
                ChatMessageEntity(
                    id = "${sid}_usr_${userTs}",
                    sessionId = sid,
                    sessionUid = boundUid,
                    role = "user",
                    content = promptToSend,
                    attachmentsSummary = summary,
                    createdAt = userTs,
                ),
            )
        }
    }

    fun stopActiveTurn() {
        val sid = _uiState.value.sessionId
        repository.webSocketClient.sendCancel()
        if (sid != null) {
            viewModelScope.launch {
                repository.markRunningToolCallsStopped(sid, "Stopped manually by user.")
            }
        }
        _liveStreamState.value = LiveStreamUiState(streamSessionId = sid)
        _uiState.update {
            it.copy(
                isTurnRunning = false,
                turnStartedAtMs = null,
                thinkingStartedAtMs = null,
                thinkingDurationSec = 0,
                liveActivity = null,
                liveToolDraft = null,
                statusNotice = "Stopped running shell & turn on RDP.",
            )
        }
        EnvoSyncService.stop(appContext)
    }

    fun stopToolCall(toolId: String) {
        val sid = _uiState.value.sessionId
        repository.webSocketClient.sendStopShell()
        if (sid != null) {
            viewModelScope.launch {
                repository.markToolCallStopped(sid, toolId, "Stopped manually by user.")
                repository.markRunningToolCallsStopped(sid, "Stopped manually by user.")
            }
        }
        _liveStreamState.value = LiveStreamUiState(streamSessionId = sid)
        _uiState.update {
            it.copy(
                isTurnRunning = false,
                turnStartedAtMs = null,
                thinkingStartedAtMs = null,
                thinkingDurationSec = 0,
                liveActivity = null,
                liveToolDraft = null,
                statusNotice = "Stopped running task.",
            )
        }
        EnvoSyncService.stop(appContext)
    }

    fun respondApproval(decision: String, pattern: String? = null) {
        val pending = _uiState.value.pendingApproval ?: return
        repository.webSocketClient.sendApproval(pending.approvalId, decision, pattern)
        _uiState.update { it.copy(pendingApproval = null) }
    }

    fun respondPlan(decision: String, feedback: String = "") {
        repository.webSocketClient.sendPlanDecision(decision, feedback)
        _uiState.update { it.copy(pendingPlan = null) }
    }

    fun switchPermissionMode(mode: String) {
        repository.webSocketClient.sendSetMode(mode)
        _uiState.update { it.copy(permissionMode = mode) }
    }

    fun refreshServerModels(force: Boolean = true) {
        viewModelScope.launch(Dispatchers.IO) {
            val cfg = repository.loadConfigAsync()
            if (cfg.serverUrl.isBlank() || cfg.authToken.isBlank()) return@launch
            repository.getCachedOrFetchHealth(
                baseUrl = cfg.serverUrl,
                token = cfg.authToken,
                allowDebugCleartext = cfg.allowDebugCleartext,
                maxAgeMs = if (force) 0L else 30_000L,
            ).onSuccess { health ->
                val resolvedFast = EnvoBranding.resolveConcreteModelId(
                    tierOrModel = "fast",
                    fastBackend = health.fastModel,
                    plannerBackend = health.plannerModel,
                    availableModels = health.availableModels,
                )
                val resolvedPlanner = EnvoBranding.resolveConcreteModelId(
                    tierOrModel = "planner",
                    fastBackend = health.fastModel,
                    plannerBackend = health.plannerModel,
                    availableModels = health.availableModels,
                )
                _uiState.update {
                    it.copy(
                        availableModels = health.availableModels,
                        fastBackendModel = resolvedFast,
                        plannerBackendModel = resolvedPlanner,
                        activeModel = it.activeModel.ifBlank { resolvedFast },
                    )
                }
                syncWidgetSnapshot()
            }
        }
    }

    fun switchModel(model: String) {
        val st = _uiState.value
        val concreteModel = EnvoBranding.resolveConcreteModelId(
            tierOrModel = model,
            fastBackend = st.fastBackendModel,
            plannerBackend = st.plannerBackendModel,
            availableModels = st.availableModels,
        )
        lastUserModelSwitchAtMs = System.currentTimeMillis()
        repository.webSocketClient.sendSetModel(concreteModel)
        val displayLabel = EnvoBranding.displayModelName(
            rawModel = concreteModel,
            fastBackend = st.fastBackendModel,
            plannerBackend = st.plannerBackendModel,
        )
        _uiState.update {
            it.copy(
                activeModel = concreteModel,
                statusNotice = "Switched to $displayLabel ($concreteModel)",
            )
        }
        val sid = st.sessionId
        if (sid != null) {
            viewModelScope.launch {
                repository.updateSessionModel(sid, concreteModel)
            }
        }
        syncWidgetSnapshot()
    }

    fun toggleThinking(enabled: Boolean) {
        repository.webSocketClient.sendSetThinking(enabled)
        _uiState.update {
            it.copy(
                thinkingEnabled = enabled,
                statusNotice = if (enabled) "Deep thinking enabled" else "Fast mode enabled (thinking off)",
            )
        }
    }

    fun toggleDynamicContext(enabled: Boolean) {
        repository.webSocketClient.sendSetDynamicContext(enabled)
        _uiState.update { st ->
            val ceiling = st.configuredMaxContextTokens.coerceAtLeast(4000)
            st.copy(
                dynamicContextEnabled = enabled,
                contextTier = if (enabled) {
                    if (st.contextTier == "fixed") "balanced" else st.contextTier
                } else {
                    "fixed"
                },
                effectiveContextTokens = if (enabled) st.effectiveContextTokens else ceiling,
                statusNotice = if (enabled) {
                    "Auto context scaling enabled (Light · Balanced · Full)"
                } else {
                    "Context budget locked to fixed ${ceiling / 1000}K tokens"
                },
            )
        }
        viewModelScope.launch {
            delay(180L)
            loadContextBreakdown()
        }
    }

    fun killBackgroundTask(taskId: String) {
        repository.webSocketClient.sendKillTask(taskId)
        _uiState.update { state ->
            state.copy(
                backgroundTasks = state.backgroundTasks.map {
                    if (it.id == taskId) it.copy(status = "killed") else it
                },
                statusNotice = "Stop signal sent to task $taskId.",
            )
        }
    }

    fun killAllBackgroundTasks() {
        repository.webSocketClient.sendKillAllTasks()
        val sid = _uiState.value.sessionId
        if (_uiState.value.isTurnRunning) {
            repository.webSocketClient.sendCancel()
        }
        if (sid != null) {
            viewModelScope.launch {
                repository.markRunningToolCallsStopped(sid, "Stopped manually by user.")
            }
        }
        _liveStreamState.value = LiveStreamUiState(streamSessionId = sid)
        _uiState.update { state ->
            state.copy(
                isTurnRunning = false,
                backgroundTasks = state.backgroundTasks.map {
                    if (it.status == "running") it.copy(status = "killed") else it
                },
                statusNotice = "Stopped all running tasks.",
            )
        }
        EnvoSyncService.stop(appContext)
    }

    fun refreshCheckpoints() {
        val sid = _uiState.value.sessionId ?: return
        viewModelScope.launch {
            repository.fetchCheckpoints(sid).onSuccess { cps ->
                if (_uiState.value.sessionId != sid) return@onSuccess
                _uiState.update { it.copy(checkpoints = cps) }
            }
        }
    }

    fun undoToCheckpoint(checkpointId: String) {
        val sid = _uiState.value.sessionId ?: return
        viewModelScope.launch {
            repository.undoToCheckpoint(sid, checkpointId).fold(
                onSuccess = { msg ->
                    if (_uiState.value.sessionId != sid) return@fold
                    _uiState.update { it.copy(statusNotice = msg, errorMessage = null) }
                    loadGitDiff()
                },
                onFailure = { err ->
                    if (_uiState.value.sessionId != sid) return@fold
                    _uiState.update { it.copy(errorMessage = err.message ?: "Undo failed.") }
                },
            )
        }
    }

    fun uploadAttachment(uri: Uri) {
        stageAttachment(uri)
    }

    fun downloadArtifact(artifact: ArtifactEntity) {
        val sid = _uiState.value.sessionId ?: return
        if (artifact.id in _uiState.value.downloadingArtifactIds) return
        viewModelScope.launch {
            _uiState.update {
                it.copy(
                    downloadingArtifactIds = it.downloadingArtifactIds + artifact.id,
                    errorMessage = null,
                )
            }
            repository.downloadArtifactToDevice(sid, artifact).fold(
                onSuccess = {
                    _uiState.update {
                        it.copy(
                            downloadingArtifactIds = it.downloadingArtifactIds - artifact.id,
                            statusNotice = "Saved ${artifact.filename} to Downloads/Agentfone",
                        )
                    }
                },
                onFailure = { err ->
                    _uiState.update {
                        it.copy(
                            downloadingArtifactIds = it.downloadingArtifactIds - artifact.id,
                            errorMessage = err.message ?: "Download failed.",
                        )
                    }
                },
            )
        }
    }

    // --- Workspace Explorer & Diff ---

    fun loadFiles(path: String = ".") {
        val sid = _uiState.value.sessionId ?: return
        filesJob?.cancel()
        filesJob = viewModelScope.launch {
            _uiState.update { it.copy(isLoadingFiles = true, errorMessage = null) }
            repository.listFiles(sid, path).fold(
                onSuccess = { res ->
                    if (_uiState.value.sessionId != sid) return@fold
                    _uiState.update {
                        it.copy(
                            isLoadingFiles = false,
                            filesCurrentPath = res.path,
                            filesEntries = res.entries,
                            viewingFilePath = null,
                            viewingFileContent = null,
                        )
                    }
                },
                onFailure = { err ->
                    if (_uiState.value.sessionId != sid) return@fold
                    _uiState.update { it.copy(isLoadingFiles = false, errorMessage = err.message) }
                },
            )
        }
    }

    fun createFolderInWorkspace(folderName: String) {
        val sid = _uiState.value.sessionId ?: return
        val parent = _uiState.value.filesCurrentPath.ifBlank { "." }
        val cleaned = folderName.trim()
        if (cleaned.isEmpty()) return
        viewModelScope.launch {
            _uiState.update { it.copy(isLoadingFiles = true, errorMessage = null) }
            repository.createSessionFolder(sid, parent, cleaned).fold(
                onSuccess = { resp ->
                    if (_uiState.value.sessionId != sid) return@fold
                    _uiState.update {
                        it.copy(
                            statusNotice = if (resp.created) "Created folder '${resp.name}' on RDP" else "Folder '${resp.name}' already exists",
                        )
                    }
                    loadFiles(parent)
                },
                onFailure = { err ->
                    if (_uiState.value.sessionId != sid) return@fold
                    _uiState.update {
                        it.copy(
                            isLoadingFiles = false,
                            errorMessage = err.message ?: "Failed to create folder on RDP.",
                        )
                    }
                },
            )
        }
    }

    fun openFile(path: String) {
        val sid = _uiState.value.sessionId ?: return
        filesJob?.cancel()
        filesJob = viewModelScope.launch {
            _uiState.update { it.copy(isLoadingFiles = true) }
            repository.readFile(sid, path).fold(
                onSuccess = { res ->
                    if (_uiState.value.sessionId != sid) return@fold
                    _uiState.update {
                        it.copy(
                            isLoadingFiles = false,
                            viewingFilePath = res.path,
                            viewingFileContent = res.content,
                        )
                    }
                },
                onFailure = { err ->
                    if (_uiState.value.sessionId != sid) return@fold
                    _uiState.update { it.copy(isLoadingFiles = false, errorMessage = err.message) }
                },
            )
        }
    }

    fun closeFileViewer() {
        _uiState.update { it.copy(viewingFilePath = null, viewingFileContent = null) }
    }

    fun loadGitDiff() {
        val sid = _uiState.value.sessionId ?: return
        diffJob?.cancel()
        diffJob = viewModelScope.launch {
            _uiState.update { it.copy(isLoadingDiff = true) }
            repository.fetchDiff(sid).fold(
                onSuccess = { res ->
                    if (_uiState.value.sessionId != sid) return@fold
                    _uiState.update { it.copy(isLoadingDiff = false, gitDiffText = res.diff) }
                },
                onFailure = { err ->
                    if (_uiState.value.sessionId != sid) return@fold
                    _uiState.update { it.copy(isLoadingDiff = false, gitDiffText = "Unable to fetch diff: ${err.message}") }
                },
            )
        }
    }

    // --- Universal Live Website & Web App Previews ---

    fun openPreviewModal() {
        _uiState.update { it.copy(showPreviewModal = true, previewError = null) }
        refreshPreviews()
    }

    fun dismissPreviewModal() {
        _uiState.update { it.copy(showPreviewModal = false) }
    }

    fun refreshPreviews() {
        val sid = _uiState.value.sessionId ?: return
        previewsJob?.cancel()
        previewsJob = viewModelScope.launch {
            _uiState.update { it.copy(isLoadingPreviews = true, previewError = null) }
            repository.getPreviews(sid).fold(
                onSuccess = { resp ->
                    if (_uiState.value.sessionId != sid) return@fold
                    val currentActive = _uiState.value.activePreview
                    val updatedList = resp.previews
                    _uiState.update {
                        it.copy(
                            isLoadingPreviews = false,
                            previews = updatedList,
                            detectedPorts = resp.detectedPorts,
                            staticPreviewEntry = resp.staticEntry,
                            activePreview = currentActive ?: updatedList.firstOrNull(),
                        )
                    }
                    val target = _uiState.value.activePreview
                    if (target != null && _uiState.value.activePreviewUrl.isNullOrBlank()) {
                        val fullUrl = repository.buildFullPreviewUrl(target.urlPath)
                        if (_uiState.value.sessionId == sid) {
                            _uiState.update { it.copy(activePreviewUrl = fullUrl) }
                        }
                    }
                },
                onFailure = { err ->
                    if (_uiState.value.sessionId != sid) return@fold
                    _uiState.update {
                        it.copy(
                            isLoadingPreviews = false,
                            previewError = err.message ?: "Unable to query previews from server.",
                        )
                    }
                },
            )
        }
    }

    fun openExistingPreview(preview: PreviewItemDto) {
        viewModelScope.launch {
            val fullUrl = repository.buildFullPreviewUrl(preview.urlPath)
            _uiState.update {
                it.copy(
                    showPreviewModal = true,
                    activePreview = preview,
                    activePreviewUrl = fullUrl,
                    previewError = null,
                )
            }
            refreshPreviews()
        }
    }

    fun launchPortPreview(port: Int, title: String? = null) {
        val sid = _uiState.value.sessionId ?: return
        viewModelScope.launch {
            _uiState.update { it.copy(isLoadingPreviews = true, previewError = null, showPreviewModal = true) }
            repository.openPreview(sid, port = port, title = title).fold(
                onSuccess = { preview ->
                    if (_uiState.value.sessionId != sid) return@fold
                    val fullUrl = repository.buildFullPreviewUrl(preview.urlPath)
                    if (_uiState.value.sessionId != sid) return@fold
                    _uiState.update { st ->
                        val updated = listOf(preview) + st.previews.filterNot { it.previewId == preview.previewId }
                        st.copy(
                            isLoadingPreviews = false,
                            previews = updated,
                            activePreview = preview,
                            activePreviewUrl = fullUrl,
                            previewError = null,
                        )
                    }
                },
                onFailure = { err ->
                    if (_uiState.value.sessionId != sid) return@fold
                    _uiState.update {
                        it.copy(
                            isLoadingPreviews = false,
                            previewError = err.message ?: "Failed to open preview for port $port.",
                        )
                    }
                },
            )
        }
    }

    fun launchStaticPreview(path: String = ".", title: String? = null) {
        val sid = _uiState.value.sessionId ?: return
        viewModelScope.launch {
            _uiState.update { it.copy(isLoadingPreviews = true, previewError = null, showPreviewModal = true) }
            repository.openPreview(sid, port = null, path = path, title = title).fold(
                onSuccess = { preview ->
                    if (_uiState.value.sessionId != sid) return@fold
                    val fullUrl = repository.buildFullPreviewUrl(preview.urlPath)
                    if (_uiState.value.sessionId != sid) return@fold
                    _uiState.update { st ->
                        val updated = listOf(preview) + st.previews.filterNot { it.previewId == preview.previewId }
                        st.copy(
                            isLoadingPreviews = false,
                            previews = updated,
                            activePreview = preview,
                            activePreviewUrl = fullUrl,
                            previewError = null,
                        )
                    }
                },
                onFailure = { err ->
                    if (_uiState.value.sessionId != sid) return@fold
                    _uiState.update {
                        it.copy(
                            isLoadingPreviews = false,
                            previewError = err.message ?: "Failed to start static preview.",
                        )
                    }
                },
            )
        }
    }

    fun closePreview(previewId: String) {
        val sid = _uiState.value.sessionId ?: return
        viewModelScope.launch {
            repository.closePreview(sid, previewId)
            if (_uiState.value.sessionId != sid) return@launch
            _uiState.update { st ->
                val remaining = st.previews.filterNot { it.previewId == previewId }
                val nextActive = if (st.activePreview?.previewId == previewId) remaining.firstOrNull() else st.activePreview
                st.copy(
                    previews = remaining,
                    activePreview = nextActive,
                    activePreviewUrl = if (nextActive == null) null else st.activePreviewUrl,
                )
            }
        }
    }

    fun sendPreviewErrorToChat(errorText: String) {
        dismissPreviewModal()
        sendPrompt("Fix this runtime error captured in the Live Preview:\n```\n${errorText.take(1500)}\n```")
    }

    fun resolveFullPreviewUrlSync(urlPath: String): String {
        val base = _uiState.value.serverBaseUrl.trimEnd('/')
        if (base.isBlank()) return urlPath
        val clean = if (urlPath.startsWith("/")) urlPath else "/$urlPath"
        return "$base$clean"
    }

    // --- Claude Code Power Features: Project Memory, Custom Commands, Context Inspector ---

    fun refreshCustomCommands() {
        val sid = _uiState.value.sessionId ?: return
        commandsJob?.cancel()
        commandsJob = viewModelScope.launch {
            repository.getCustomCommands(sid).onSuccess { list ->
                if (_uiState.value.sessionId != sid) return@onSuccess
                _uiState.update {
                    it.copy(
                        customCommands = list.map { dto ->
                            SlashCommandSpec(
                                command = dto.command,
                                description = dto.description.ifBlank { "Custom workspace command" },
                            )
                        },
                    )
                }
            }
        }
    }

    fun loadMemory() {
        val sid = _uiState.value.sessionId ?: return
        memoryJob?.cancel()
        memoryJob = viewModelScope.launch {
            _uiState.update { it.copy(isLoadingMemory = true) }
            repository.getMemory(sid).fold(
                onSuccess = { resp ->
                    if (_uiState.value.sessionId != sid) return@fold
                    _uiState.update {
                        it.copy(
                            isLoadingMemory = false,
                            memoryFilename = resp.filename.ifBlank { "ENVO.md" },
                            memoryContent = resp.content,
                        )
                    }
                },
                onFailure = { err ->
                    if (_uiState.value.sessionId != sid) return@fold
                    _uiState.update {
                        it.copy(
                            isLoadingMemory = false,
                            errorMessage = "Unable to load project memory: ${err.message ?: "error"}",
                        )
                    }
                },
            )
        }
    }

    fun saveMemory(content: String) {
        val sid = _uiState.value.sessionId ?: return
        memoryJob?.cancel()
        memoryJob = viewModelScope.launch {
            _uiState.update { it.copy(isSavingMemory = true) }
            repository.saveMemory(sid, content).fold(
                onSuccess = { resp ->
                    if (_uiState.value.sessionId != sid) return@fold
                    _uiState.update {
                        it.copy(
                            isSavingMemory = false,
                            memoryFilename = resp.filename.ifBlank { "ENVO.md" },
                            memoryContent = resp.content,
                            statusNotice = "Saved project memory to ${resp.filename.ifBlank { "ENVO.md" }}",
                        )
                    }
                },
                onFailure = { err ->
                    if (_uiState.value.sessionId != sid) return@fold
                    _uiState.update {
                        it.copy(
                            isSavingMemory = false,
                            errorMessage = "Failed to save memory: ${err.message ?: "error"}",
                        )
                    }
                },
            )
        }
    }

    fun initMemory() {
        val sid = _uiState.value.sessionId ?: return
        memoryJob?.cancel()
        memoryJob = viewModelScope.launch {
            _uiState.update { it.copy(isSavingMemory = true) }
            repository.initMemory(sid).fold(
                onSuccess = { resp ->
                    if (_uiState.value.sessionId != sid) return@fold
                    _uiState.update {
                        it.copy(
                            isSavingMemory = false,
                            memoryFilename = resp.filename.ifBlank { "ENVO.md" },
                            memoryContent = resp.content,
                            statusNotice = "Generated ENVO.md from workspace repository map",
                        )
                    }
                },
                onFailure = { err ->
                    if (_uiState.value.sessionId != sid) return@fold
                    _uiState.update {
                        it.copy(
                            isSavingMemory = false,
                            errorMessage = "Failed to generate ENVO.md: ${err.message ?: "error"}",
                        )
                    }
                },
            )
        }
    }

    fun loadContextBreakdown() {
        val sid = _uiState.value.sessionId ?: return
        contextJob?.cancel()
        contextJob = viewModelScope.launch {
            _uiState.update { it.copy(isLoadingContext = true) }
            repository.getContextBreakdown(sid).fold(
                onSuccess = { resp ->
                    if (_uiState.value.sessionId != sid) return@fold
                    _uiState.update {
                        it.copy(
                            isLoadingContext = false,
                            contextBreakdown = resp,
                            dynamicContextEnabled = resp.dynamicEnabled,
                            effectiveContextTokens = resp.effectiveMaxTokens.coerceAtLeast(resp.maxTokens),
                            configuredMaxContextTokens = resp.configuredMaxTokens.coerceAtLeast(resp.maxTokens),
                            contextTier = resp.activeTier.ifBlank { it.contextTier },
                            telemetry = it.telemetry.copy(
                                contextPercent = resp.percent,
                                estCost = if (resp.estCost > 0.0) resp.estCost else it.telemetry.estCost,
                            ),
                        )
                    }
                },
                onFailure = {
                    if (_uiState.value.sessionId != sid) return@fold
                    _uiState.update { it.copy(isLoadingContext = false) }
                },
            )
        }
    }

    fun compactContextNow() {
        sendPrompt("/compact")
    }

    fun retryLastPrompt() {
        val prompt = _uiState.value.lastUserPrompt.trim()
        if (prompt.isNotBlank() && !_uiState.value.isTurnRunning) {
            sendPrompt(prompt)
        }
    }

    fun dismissBanner() {
        _uiState.update { it.copy(statusNotice = null, errorMessage = null) }
    }

    // --- One-Tap Plan Approval Bar ---

    fun togglePlanApprovalModel() {
        _uiState.update { st ->
            val current = st.planApproval ?: return@update st
            val toggled = if (current.selectedModel == "planner") "fast" else "planner"
            st.copy(planApproval = current.copy(selectedModel = toggled))
        }
    }

    fun approveAndBuildPlan() {
        val approval = _uiState.value.planApproval ?: return
        val targetTier = approval.selectedModel
        switchPermissionMode("accept-edits")
        switchModel(targetTier)
        _uiState.update {
            it.copy(
                planApproval = null,
                statusNotice = "Approved plan · building with ${EnvoBranding.displayModelName(targetTier)}",
            )
        }
        sendPrompt("Approved. Implement the plan step by step, verify changes, and summarize the results.")
    }

    fun dismissPlanApproval() {
        _uiState.update { it.copy(planApproval = null) }
    }

    // --- Per-Turn Diff & One-Tap Undo ---

    fun openTurnDiff(diff: TurnDiffPayload) {
        _uiState.update { it.copy(viewingTurnDiff = diff) }
    }

    fun closeTurnDiff() {
        _uiState.update { it.copy(viewingTurnDiff = null) }
    }

    fun undoTurnCheckpoint(checkpointId: String) {
        _uiState.update { it.copy(viewingTurnDiff = null) }
        undoToCheckpoint(checkpointId)
    }

    // --- Interactive Mobile Terminal Drawer ---

    fun runTerminalCommand(rawCommand: String) {
        val cmd = rawCommand.trim()
        if (cmd.isEmpty()) return
        val runId = "term_${UUID.randomUUID().toString().take(8)}"
        val sent = repository.webSocketClient.sendTerminalRun(runId, cmd)
        if (!sent) {
            _uiState.update { it.copy(errorMessage = "Terminal unavailable while disconnected.") }
            return
        }
        _uiState.update { st ->
            val nextHistory = (listOf(cmd) + st.terminalHistory.filterNot { it == cmd }).take(20)
            st.copy(
                activeTerminalRunId = runId,
                terminalHistory = nextHistory,
                terminalEntries = (st.terminalEntries + TerminalEntryUi(
                    runId = runId,
                    command = cmd,
                    output = "",
                    isRunning = true,
                )).takeLast(40),
            )
        }
    }

    fun cancelTerminalCommand() {
        val runId = _uiState.value.activeTerminalRunId ?: return
        repository.webSocketClient.sendTerminalCancel(runId)
    }

    fun clearTerminal() {
        _uiState.update { it.copy(terminalEntries = emptyList()) }
    }

    // --- MCP Tools Manager ---

    fun loadMcpServers() {
        val sid = _uiState.value.sessionId ?: return
        mcpJob?.cancel()
        mcpJob = viewModelScope.launch {
            _uiState.update { it.copy(isLoadingMcp = true, mcpError = null) }
            repository.getMcpServers(sid).fold(
                onSuccess = { resp ->
                    if (_uiState.value.sessionId != sid) return@fold
                    _uiState.update {
                        it.copy(
                            isLoadingMcp = false,
                            mcpServers = resp.servers,
                            mcpTemplates = resp.templates,
                            mcpError = null,
                        )
                    }
                },
                onFailure = { err ->
                    if (_uiState.value.sessionId != sid) return@fold
                    _uiState.update {
                        it.copy(
                            isLoadingMcp = false,
                            mcpError = err.message ?: "Unable to fetch MCP tools",
                        )
                    }
                },
            )
        }
    }

    fun saveMcpServer(request: UpsertMcpServerRequest) {
        val sid = _uiState.value.sessionId ?: return
        mcpJob?.cancel()
        mcpJob = viewModelScope.launch {
            _uiState.update { it.copy(isLoadingMcp = true, mcpError = null) }
            repository.upsertMcpServer(sid, request).fold(
                onSuccess = { resp ->
                    if (_uiState.value.sessionId != sid) return@fold
                    _uiState.update {
                        it.copy(
                            isLoadingMcp = false,
                            mcpServers = resp.servers,
                            mcpTemplates = resp.templates,
                            statusNotice = "Saved MCP server '${request.name}'",
                        )
                    }
                },
                onFailure = { err ->
                    if (_uiState.value.sessionId != sid) return@fold
                    _uiState.update {
                        it.copy(
                            isLoadingMcp = false,
                            mcpError = err.message ?: "Failed to save MCP server",
                        )
                    }
                },
            )
        }
    }

    fun deleteMcpServer(name: String) {
        val sid = _uiState.value.sessionId ?: return
        mcpJob?.cancel()
        mcpJob = viewModelScope.launch {
            _uiState.update { it.copy(isLoadingMcp = true, mcpError = null) }
            repository.deleteMcpServer(sid, name).fold(
                onSuccess = { resp ->
                    if (_uiState.value.sessionId != sid) return@fold
                    _uiState.update {
                        it.copy(
                            isLoadingMcp = false,
                            mcpServers = resp.servers,
                            mcpTemplates = resp.templates,
                            statusNotice = "Removed MCP server '$name'",
                        )
                    }
                },
                onFailure = { err ->
                    if (_uiState.value.sessionId != sid) return@fold
                    _uiState.update {
                        it.copy(
                            isLoadingMcp = false,
                            mcpError = err.message ?: "Failed to remove MCP server",
                        )
                    }
                },
            )
        }
    }

    fun toggleMcpServer(name: String, enabled: Boolean) {
        val sid = _uiState.value.sessionId ?: return
        mcpJob?.cancel()
        mcpJob = viewModelScope.launch {
            _uiState.update { it.copy(isLoadingMcp = true, mcpError = null) }
            repository.toggleMcpServer(sid, name, enabled).fold(
                onSuccess = { resp ->
                    if (_uiState.value.sessionId != sid) return@fold
                    _uiState.update {
                        it.copy(
                            isLoadingMcp = false,
                            mcpServers = resp.servers,
                            mcpTemplates = resp.templates,
                        )
                    }
                },
                onFailure = { err ->
                    if (_uiState.value.sessionId != sid) return@fold
                    _uiState.update {
                        it.copy(
                            isLoadingMcp = false,
                            mcpError = err.message ?: "Failed to toggle MCP server",
                        )
                    }
                },
            )
        }
    }

    fun reloadMcpServers() {
        val sid = _uiState.value.sessionId ?: return
        mcpJob?.cancel()
        mcpJob = viewModelScope.launch {
            _uiState.update { it.copy(isLoadingMcp = true, mcpError = null) }
            repository.reloadMcpServers(sid).fold(
                onSuccess = { resp ->
                    if (_uiState.value.sessionId != sid) return@fold
                    _uiState.update {
                        it.copy(
                            isLoadingMcp = false,
                            mcpServers = resp.servers,
                            mcpTemplates = resp.templates,
                            statusNotice = "MCP tools refreshed (${resp.servers.sumOf { s -> s.toolCount }} tools)",
                        )
                    }
                },
                onFailure = { err ->
                    if (_uiState.value.sessionId != sid) return@fold
                    _uiState.update {
                        it.copy(
                            isLoadingMcp = false,
                            mcpError = err.message ?: "Failed to reload MCP tools",
                        )
                    }
                },
            )
        }
    }

    // --- Project Presets & Quick Prompts ---

    fun savePromptPreset(
        title: String,
        prompt: String,
        preferredMode: String = "",
        preferredModel: String = "",
        iconKey: String = "spark",
    ) {
        val cleanTitle = title.trim()
        val cleanPrompt = prompt.trim()
        if (cleanTitle.isBlank() || cleanPrompt.isBlank()) return
        viewModelScope.launch {
            repository.savePromptPreset(
                PromptPresetEntity(
                    title = cleanTitle,
                    prompt = cleanPrompt,
                    preferredMode = preferredMode,
                    preferredModel = preferredModel,
                    iconKey = iconKey,
                ),
            )
            _uiState.update { it.copy(statusNotice = "Saved preset '$cleanTitle'") }
        }
    }

    fun deletePromptPreset(id: String) {
        viewModelScope.launch {
            repository.deletePromptPreset(id)
        }
    }

    fun runPromptPreset(
        title: String,
        prompt: String,
        preferredMode: String = "",
        preferredModel: String = "",
    ) {
        if (preferredMode.isNotBlank()) {
            switchPermissionMode(preferredMode)
        }
        if (preferredModel.isNotBlank()) {
            switchModel(preferredModel)
        }
        sendPrompt(prompt)
    }

    // --- Widget & Notification Deep-Link Handling ---

    fun triggerWidgetAction(action: String?, sessionId: String? = null) {
        if (!sessionId.isNullOrBlank() && _uiState.value.sessionId != sessionId) {
            openSession(sessionId)
        }
        if (!action.isNullOrBlank()) {
            if (action == EnvoWidgetProvider.ACTION_OPEN_PREVIEW) {
                openPreviewModal()
            } else {
                _uiState.update { it.copy(pendingWidgetAction = action) }
            }
        }
    }

    fun consumeWidgetAction() {
        _uiState.update { it.copy(pendingWidgetAction = null) }
    }
}
