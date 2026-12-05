package com.example.data.remote

import com.example.security.SecureCredentialStore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.launch
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.atomic.AtomicLong
import kotlin.math.min
import kotlin.random.Random

data class SessionScopedEvent(
    val sessionId: String,
    val connectionId: Long,
    val event: ServerEvent,
)

enum class WsConnectionState {
    DISCONNECTED,
    CONNECTING,
    CONNECTED,
    RECONNECTING,
}

sealed interface ServerEvent {
    val seq: Long

    data class Token(override val seq: Long, val text: String) : ServerEvent
    data class Thinking(override val seq: Long, val text: String) : ServerEvent
    data class Activity(
        override val seq: Long,
        val phase: String,
        val label: String,
        val toolName: String = "",
        val target: String = "",
        val ts: Long = System.currentTimeMillis(),
        val lifecycleStage: String = "",
        val visitedStages: List<String> = emptyList(),
    ) : ServerEvent

    data class ToolDraft(
        override val seq: Long,
        val toolId: String,
        val name: String,
        val target: String,
        val previewCode: String,
        val lineCount: Int,
    ) : ServerEvent

    data class PreviewReady(
        override val seq: Long,
        val preview: PreviewItemDto,
    ) : ServerEvent

    data class ToolCall(
        override val seq: Long,
        val id: String,
        val name: String,
        val argsSummary: String,
        val status: String,
    ) : ServerEvent

    data class ToolResult(
        override val seq: Long,
        val id: String,
        val name: String,
        val status: String,
        val output: String,
        val durationMs: Int,
        val warnings: List<String>,
    ) : ServerEvent

    data class ApprovalRequest(
        override val seq: Long,
        val approvalId: String,
        val toolCallId: String,
        val tool: String,
        val argsSummary: String,
        val risk: String,
        val reason: String,
        val diffPreview: String?,
        val suggestedPattern: String,
    ) : ServerEvent

    data class TodoUpdate(override val seq: Long, val items: List<TodoItemPayload>) : ServerEvent
    data class PlanProposed(
        override val seq: Long,
        val title: String,
        val summary: String,
        val steps: List<String>,
        val filesToTouch: List<String>,
    ) : ServerEvent

    data class SubagentStart(override val seq: Long, val id: String, val task: String) : ServerEvent
    data class SubagentDone(override val seq: Long, val id: String, val summary: String) : ServerEvent
    data class TaskUpdate(override val seq: Long, val task: BackgroundTaskPayload) : ServerEvent
    data class CheckpointCreated(override val seq: Long, val checkpoint: CheckpointDto) : ServerEvent
    data class ArtifactCreated(override val seq: Long, val artifact: ArtifactDto) : ServerEvent
    data class Usage(
        override val seq: Long,
        val model: String,
        val promptTokens: Int,
        val completionTokens: Int,
        val cachedTokens: Int = 0,
        val estCost: Double,
        val latencyMs: Int,
        val ttftMs: Int,
        val contextPercent: Float,
        val effectiveMaxTokens: Int = 0,
        val configuredMaxTokens: Int = 0,
        val contextTier: String = "",
        val dynamicContextEnabled: Boolean? = null,
    ) : ServerEvent

    data class ModeChanged(override val seq: Long, val mode: String) : ServerEvent
    data class ModelChanged(override val seq: Long, val model: String) : ServerEvent
    data class ThinkingChanged(override val seq: Long, val enabled: Boolean) : ServerEvent
    data class DynamicContextChanged(
        override val seq: Long,
        val enabled: Boolean,
        val effectiveMaxTokens: Int,
        val configuredMaxTokens: Int,
        val tier: String,
    ) : ServerEvent

    data class SessionStateSnapshot(
        override val seq: Long,
        val mode: String,
        val model: String,
        val fastModel: String = "",
        val plannerModel: String = "",
        val availableModels: List<String> = emptyList(),
        val thinkingEnabled: Boolean = false,
        val dynamicContextEnabled: Boolean = true,
        val effectiveContextTokens: Int = 64000,
        val configuredMaxContextTokens: Int = 64000,
        val contextTier: String = "balanced",
        val fullRdpAccess: Boolean = false,
        val running: Boolean,
        val todos: List<TodoItemPayload>,
        val tasks: List<BackgroundTaskPayload>,
        val artifacts: List<ArtifactDto> = emptyList(),
        val previews: List<PreviewItemDto> = emptyList(),
    ) : ServerEvent

    data class TurnDiff(
        override val seq: Long,
        val diff: TurnDiffPayload,
    ) : ServerEvent

    data class UiScreenshot(
        override val seq: Long,
        val screenshot: UiScreenshotPayload,
    ) : ServerEvent

    data class TerminalChunk(
        override val seq: Long,
        val runId: String,
        val text: String,
    ) : ServerEvent

    data class TerminalDone(
        override val seq: Long,
        val runId: String,
        val exitCode: Int,
        val durationMs: Int,
    ) : ServerEvent

    data class Done(
        override val seq: Long,
        val content: String,
        val reason: String,
        val planReady: PlanReadyPayload? = null,
        val turnDiff: TurnDiffPayload? = null,
    ) : ServerEvent

    data class Error(override val seq: Long, val message: String) : ServerEvent
}

data class TodoItemPayload(val id: String, val content: String, val status: String)

data class UploadedAttachmentPayload(
    val path: String,
    val name: String,
    val mimeType: String,
    val size: Long,
    val kind: String,
)

data class BackgroundTaskPayload(
    val id: String,
    val command: String,
    val status: String,
    val exitCode: Int?,
    val tail: String,
)

/**
 * OkHttp WebSocket client with Bearer authentication, monotonic sequence-number replay,
 * and exponential backoff reconnection.
 */
class EnvoWebSocketClient(private val okHttpClient: OkHttpClient) {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private val _connectionState = MutableStateFlow(WsConnectionState.DISCONNECTED)
    val connectionState: StateFlow<WsConnectionState> = _connectionState.asStateFlow()

    // Unlimited channel guarantees Token, ToolResult, and Done frames are NEVER silently dropped
    private val _eventsChannel = Channel<SessionScopedEvent>(capacity = Channel.UNLIMITED)
    val events: Flow<SessionScopedEvent> = _eventsChannel.receiveAsFlow()

    private val connectionGen = AtomicLong(0L)

    @Volatile
    private var socket: WebSocket? = null
    private var reconnectJob: Job? = null
    private var heartbeatJob: Job? = null
    @Volatile
    private var activeBaseUrl: String = ""
    @Volatile
    private var activeToken: String = ""
    @Volatile
    private var activeSessionId: String = ""
    @Volatile
    private var lastSeq: Long = 0L
    private var attemptCount: Int = 0
    @Volatile
    private var manualDisconnect: Boolean = false
    @Volatile
    private var lastServerActivityAtMs: Long = 0L

    // Brief outgoing buffer so prompts sent mid-handover flush automatically on reconnect
    private val pendingOutgoingLock = Any()
    private val pendingOutgoing = ArrayDeque<Pair<Long, String>>()

    fun currentConnectionId(): Long = connectionGen.get()

    fun currentSessionId(): String = activeSessionId

    @Synchronized
    fun connect(baseUrl: String, token: String, sessionId: String, startAfterSeq: Long = 0L) {
        disconnect()
        manualDisconnect = false
        activeBaseUrl = baseUrl
        activeToken = token
        activeSessionId = sessionId
        lastSeq = startAfterSeq
        attemptCount = 0
        openSocket(isReconnect = false)
    }

    @Synchronized
    fun disconnect() {
        manualDisconnect = true
        connectionGen.incrementAndGet()
        activeSessionId = ""
        lastSeq = 0L
        reconnectJob?.cancel()
        reconnectJob = null
        heartbeatJob?.cancel()
        heartbeatJob = null
        synchronized(pendingOutgoingLock) {
            pendingOutgoing.clear()
        }
        val oldSocket = socket
        socket = null
        runCatching { oldSocket?.close(1000, "Client switched or closed") }
        runCatching { oldSocket?.cancel() }
        _connectionState.value = WsConnectionState.DISCONNECTED
    }

    /**
     * Called by Android ConnectivityManager when Wi-Fi / 5G switches or returns.
     * Immediately resets exponential backoff and heals stale or reconnecting sockets in <200ms.
     */
    fun onNetworkAvailable() {
        if (manualDisconnect || activeBaseUrl.isBlank() || activeSessionId.isBlank()) return
        val cur = _connectionState.value
        val now = System.currentTimeMillis()
        if (cur == WsConnectionState.RECONNECTING || cur == WsConnectionState.DISCONNECTED) {
            attemptCount = 0
            reconnectJob?.cancel()
            reconnectJob = null
            openSocket(isReconnect = true)
        } else if (cur == WsConnectionState.CONNECTED) {
            // Probe current socket immediately; if silently dead after network handover, watchdog catches it fast
            val ok = socket?.send(JSONObject().put("type", "ping").toString()) == true
            if (!ok || (lastServerActivityAtMs > 0L && (now - lastServerActivityAtMs) > 28_000L)) {
                attemptCount = 0
                forceReconnectNow()
            }
        }
    }

    private fun forceReconnectNow() {
        if (manualDisconnect || activeSessionId.isBlank()) return
        heartbeatJob?.cancel()
        heartbeatJob = null
        val stale = socket
        socket = null
        runCatching { stale?.cancel() }
        openSocket(isReconnect = true)
    }

    private fun sendOrQueue(rawJson: String, queueIfReconnecting: Boolean = false): Boolean {
        val sent = socket?.send(rawJson) == true
        if (sent) return true
        if (queueIfReconnecting && !manualDisconnect && activeSessionId.isNotBlank()) {
            val now = System.currentTimeMillis()
            synchronized(pendingOutgoingLock) {
                while (pendingOutgoing.size >= 8) pendingOutgoing.removeFirst()
                pendingOutgoing.addLast(now to rawJson)
            }
            if (_connectionState.value != WsConnectionState.CONNECTING && _connectionState.value != WsConnectionState.RECONNECTING) {
                attemptCount = 0
                openSocket(isReconnect = true)
            }
            return true
        }
        return false
    }

    private fun flushPendingOutgoing(ws: WebSocket) {
        val now = System.currentTimeMillis()
        val toSend = mutableListOf<String>()
        synchronized(pendingOutgoingLock) {
            while (pendingOutgoing.isNotEmpty()) {
                val (ts, payload) = pendingOutgoing.removeFirst()
                if (now - ts <= 15_000L) {
                    toSend.add(payload)
                }
            }
        }
        for (msg in toSend) {
            ws.send(msg)
        }
    }

    fun sendUserMessage(
        text: String,
        attachments: List<UploadedAttachmentPayload> = emptyList(),
    ): Boolean {
        val obj = JSONObject()
            .put("type", if (attachments.isEmpty() && text.trimStart().startsWith("/")) "slash_command" else "user_message")
            .put("text", text)
        if (attachments.isNotEmpty()) {
            val arr = JSONArray()
            attachments.forEach { att ->
                arr.put(
                    JSONObject()
                        .put("path", att.path)
                        .put("name", att.name)
                        .put("mime_type", att.mimeType)
                        .put("size", att.size)
                        .put("kind", att.kind),
                )
            }
            obj.put("attachments", arr)
        }
        return sendOrQueue(obj.toString(), queueIfReconnecting = true)
    }

    fun sendCancel(): Boolean = sendOrQueue(JSONObject().put("type", "cancel").toString())

    fun sendApproval(approvalId: String, decision: String, pattern: String? = null): Boolean {
        val obj = JSONObject()
            .put("type", "approval_response")
            .put("approval_id", approvalId)
            .put("decision", decision)
        if (!pattern.isNullOrBlank()) obj.put("pattern", pattern)
        return sendOrQueue(obj.toString(), queueIfReconnecting = true)
    }

    fun sendPlanDecision(decision: String, feedback: String = ""): Boolean {
        val obj = JSONObject()
            .put("type", "plan_response")
            .put("decision", decision)
            .put("feedback", feedback)
        return sendOrQueue(obj.toString(), queueIfReconnecting = true)
    }

    fun sendSetMode(mode: String): Boolean =
        sendOrQueue(JSONObject().put("type", "set_mode").put("mode", mode).toString(), queueIfReconnecting = true)

    fun sendSetModel(model: String): Boolean =
        sendOrQueue(JSONObject().put("type", "set_model").put("model", model).toString(), queueIfReconnecting = true)

    fun sendSetThinking(enabled: Boolean): Boolean =
        sendOrQueue(JSONObject().put("type", "set_thinking").put("enabled", enabled).toString(), queueIfReconnecting = true)

    fun sendSetDynamicContext(enabled: Boolean): Boolean =
        sendOrQueue(JSONObject().put("type", "set_dynamic_context").put("enabled", enabled).toString(), queueIfReconnecting = true)

    fun sendKillTask(taskId: String): Boolean =
        sendOrQueue(JSONObject().put("type", "kill_task").put("task_id", taskId).toString())

    fun sendKillAllTasks(): Boolean =
        sendOrQueue(JSONObject().put("type", "kill_all_tasks").toString())

    fun sendStopShell(): Boolean =
        sendOrQueue(JSONObject().put("type", "stop_shell").toString())

    fun sendTerminalRun(runId: String, command: String): Boolean =
        sendOrQueue(
            JSONObject()
                .put("type", "terminal_run")
                .put("run_id", runId)
                .put("command", command)
                .toString(),
            queueIfReconnecting = true,
        )

    fun sendTerminalCancel(runId: String = ""): Boolean =
        sendOrQueue(
            JSONObject()
                .put("type", "terminal_cancel")
                .put("run_id", runId)
                .toString(),
        )

    private fun startHeartbeatWatchdog(activeSocket: WebSocket, boundGen: Long) {
        heartbeatJob?.cancel()
        heartbeatJob = scope.launch {
            while (!manualDisconnect && socket === activeSocket && connectionGen.get() == boundGen) {
                delay(18_000L)
                if (manualDisconnect || socket !== activeSocket || connectionGen.get() != boundGen) break
                val sent = activeSocket.send(JSONObject().put("type", "ping").toString())
                if (!sent) {
                    if (connectionGen.get() == boundGen) forceReconnectNow()
                    break
                }
                val pingSentAt = System.currentTimeMillis()
                delay(10_000L)
                if (manualDisconnect || socket !== activeSocket || connectionGen.get() != boundGen) break
                if (lastServerActivityAtMs < pingSentAt) {
                    // Server failed to answer ping within 10s -> half-open/dead mobile socket; heal immediately
                    if (connectionGen.get() == boundGen) forceReconnectNow()
                    break
                }
            }
        }
    }

    @Synchronized
    private fun openSocket(isReconnect: Boolean) {
        val boundBaseUrl = activeBaseUrl
        val boundToken = activeToken
        val boundSessionId = activeSessionId
        if (manualDisconnect || boundBaseUrl.isBlank() || boundSessionId.isBlank()) return

        val boundGen = connectionGen.incrementAndGet()
        heartbeatJob?.cancel()
        heartbeatJob = null
        val previous = socket
        if (previous != null) {
            socket = null
            runCatching { previous.cancel() }
        }
        _connectionState.value = if (isReconnect) WsConnectionState.RECONNECTING else WsConnectionState.CONNECTING
        val wsUrl = SecureCredentialStore.toWebSocketUrl(boundBaseUrl, boundSessionId, lastSeq)
        val request = Request.Builder()
            .url(wsUrl)
            .header("Authorization", "Bearer $boundToken")
            .build()

        val createdSocket = okHttpClient.newWebSocket(
            request,
            object : WebSocketListener() {
                private fun isCurrentSocket(webSocket: WebSocket): Boolean =
                    !manualDisconnect &&
                        socket === webSocket &&
                        connectionGen.get() == boundGen &&
                        activeSessionId == boundSessionId

                override fun onOpen(webSocket: WebSocket, response: Response) {
                    if (!isCurrentSocket(webSocket)) {
                        runCatching { webSocket.close(1000, "Superseded") }
                        runCatching { webSocket.cancel() }
                        return
                    }
                    attemptCount = 0
                    lastServerActivityAtMs = System.currentTimeMillis()
                    _connectionState.value = WsConnectionState.CONNECTED
                    startHeartbeatWatchdog(webSocket, boundGen)
                    flushPendingOutgoing(webSocket)
                }

                override fun onMessage(webSocket: WebSocket, text: String) {
                    if (!isCurrentSocket(webSocket)) return
                    lastServerActivityAtMs = System.currentTimeMillis()
                    // Fast-path pong acknowledgement without JSON allocation overhead
                    if (text.length < 96 && (text.contains("\"type\":\"pong\"") || text.contains("\"type\": \"pong\""))) {
                        return
                    }
                    // Single-pass JSON parsing: verify session_id and decode typed event from the same JSONObject
                    val obj = try {
                        JSONObject(text)
                    } catch (_: Throwable) {
                        return
                    }
                    val payloadSessionId = obj.optString("session_id", "")
                    if (payloadSessionId.isNotBlank() && payloadSessionId != boundSessionId) {
                        return
                    }
                    val event = parseServerEvent(obj) ?: return
                    if (!isCurrentSocket(webSocket)) return
                    if (event.seq > lastSeq) {
                        lastSeq = event.seq
                    }
                    _eventsChannel.trySend(
                        SessionScopedEvent(
                            sessionId = boundSessionId,
                            connectionId = boundGen,
                            event = event,
                        ),
                    )
                }

                override fun onClosing(webSocket: WebSocket, code: Int, reason: String) {
                    runCatching { webSocket.close(1000, null) }
                }

                override fun onClosed(webSocket: WebSocket, code: Int, reason: String) {
                    if (!isCurrentSocket(webSocket)) return
                    heartbeatJob?.cancel()
                    heartbeatJob = null
                    if (!manualDisconnect && code != 4401 && code != 4404) {
                        scheduleReconnect(boundGen, boundSessionId)
                    } else {
                        _connectionState.value = WsConnectionState.DISCONNECTED
                    }
                }

                override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                    if (!isCurrentSocket(webSocket)) return
                    heartbeatJob?.cancel()
                    heartbeatJob = null
                    if (response?.code == 401 || response?.code == 403) {
                        _connectionState.value = WsConnectionState.DISCONNECTED
                        val msg = if (response.code == 401) {
                            "Authentication rejected by server (401). Check Bearer token."
                        } else {
                            "Session rejected by server (403). Create a new session or verify your Bearer token."
                        }
                        _eventsChannel.trySend(
                            SessionScopedEvent(
                                sessionId = boundSessionId,
                                connectionId = boundGen,
                                event = ServerEvent.Error(lastSeq, msg),
                            ),
                        )
                        return
                    }
                    if (!manualDisconnect) {
                        scheduleReconnect(boundGen, boundSessionId)
                    }
                }
            },
        )
        socket = createdSocket
    }

    private fun scheduleReconnect(expectedGen: Long, expectedSessionId: String) {
        if (manualDisconnect || connectionGen.get() != expectedGen || activeSessionId != expectedSessionId) return
        _connectionState.value = WsConnectionState.RECONNECTING
        reconnectJob?.cancel()
        reconnectJob = scope.launch {
            val expMs = min(20_000L, (650L shl min(attemptCount, 5)))
            val jitter = Random.nextLong(0, 450L)
            attemptCount++
            delay(expMs + jitter)
            if (!manualDisconnect && connectionGen.get() == expectedGen && activeSessionId == expectedSessionId) {
                openSocket(isReconnect = true)
            }
        }
    }

    companion object {
        fun parseEventSessionId(rawJson: String): String {
            return try {
                JSONObject(rawJson).optString("session_id", "")
            } catch (_: Throwable) {
                ""
            }
        }
        fun parseServerEvent(rawJson: String): ServerEvent? {
            return try {
                parseServerEvent(JSONObject(rawJson))
            } catch (_: Throwable) {
                null
            }
        }

        fun parseServerEvent(obj: JSONObject): ServerEvent? {
            return try {
                val seq = obj.optLong("seq", 0L)
                when (obj.optString("type")) {
                    "token" -> ServerEvent.Token(seq, obj.optString("text", ""))
                    "thinking" -> ServerEvent.Thinking(seq, obj.optString("text", ""))
                    "activity" -> ServerEvent.Activity(
                        seq = seq,
                        phase = obj.optString("phase", "working"),
                        label = obj.optString("label", "Working…"),
                        toolName = obj.optString("tool_name", ""),
                        target = obj.optString("target", ""),
                        ts = obj.optLong("ts", System.currentTimeMillis()),
                        lifecycleStage = obj.optString("lifecycle_stage", ""),
                        visitedStages = parseStringList(obj.optJSONArray("visited_stages")),
                    )
                    "tool_draft" -> ServerEvent.ToolDraft(
                        seq = seq,
                        toolId = obj.optString("tool_id", ""),
                        name = obj.optString("name", ""),
                        target = obj.optString("target", ""),
                        previewCode = obj.optString("preview_code", ""),
                        lineCount = obj.optInt("line_count", 0),
                    )
                    "preview_ready" -> {
                        val p = obj.optJSONObject("preview") ?: return null
                        ServerEvent.PreviewReady(seq = seq, preview = parsePreview(p))
                    }
                    "tool_call" -> ServerEvent.ToolCall(
                        seq = seq,
                        id = obj.optString("id", ""),
                        name = obj.optString("name", ""),
                        argsSummary = obj.optJSONObject("args")?.toString() ?: "{}",
                        status = obj.optString("status", "running"),
                    )
                    "tool_result" -> {
                        val warnings = mutableListOf<String>()
                        val warnArr = obj.optJSONArray("warnings")
                        if (warnArr != null) {
                            for (i in 0 until warnArr.length()) warnings.add(warnArr.optString(i))
                        }
                        ServerEvent.ToolResult(
                            seq = seq,
                            id = obj.optString("id", ""),
                            name = obj.optString("name", ""),
                            status = obj.optString("status", "ok"),
                            output = obj.optString("output", ""),
                            durationMs = obj.optInt("duration_ms", 0),
                            warnings = warnings,
                        )
                    }
                    "approval_request" -> ServerEvent.ApprovalRequest(
                        seq = seq,
                        approvalId = obj.optString("approval_id", ""),
                        toolCallId = obj.optString("tool_call_id", ""),
                        tool = obj.optString("tool", ""),
                        argsSummary = obj.optJSONObject("args")?.toString(2) ?: "{}",
                        risk = obj.optString("risk", "MEDIUM"),
                        reason = obj.optString("reason", ""),
                        diffPreview = if (obj.isNull("diff_preview")) null else obj.optString("diff_preview"),
                        suggestedPattern = obj.optString("suggested_pattern", "*"),
                    )
                    "todo_update" -> ServerEvent.TodoUpdate(seq, parseTodos(obj.optJSONArray("items")))
                    "plan_proposed" -> ServerEvent.PlanProposed(
                        seq = seq,
                        title = obj.optString("title", "Execution Plan"),
                        summary = obj.optString("summary", ""),
                        steps = parseStringList(obj.optJSONArray("steps")),
                        filesToTouch = parseStringList(obj.optJSONArray("files_to_touch")),
                    )
                    "subagent_start" -> ServerEvent.SubagentStart(
                        seq = seq,
                        id = obj.optString("id", ""),
                        task = obj.optString("task", ""),
                    )
                    "subagent_done" -> ServerEvent.SubagentDone(
                        seq = seq,
                        id = obj.optString("id", ""),
                        summary = obj.optString("summary", ""),
                    )
                    "task_update" -> {
                        val t = obj.optJSONObject("task") ?: return null
                        ServerEvent.TaskUpdate(seq, parseTask(t))
                    }
                    "checkpoint_created" -> {
                        val cp = obj.optJSONObject("checkpoint") ?: return null
                        ServerEvent.CheckpointCreated(
                            seq = seq,
                            checkpoint = CheckpointDto(
                                id = cp.optString("id", ""),
                                turnIndex = cp.optInt("turn_index", 0),
                                label = cp.optString("label", ""),
                                strategy = cp.optString("strategy", ""),
                                diffSummary = cp.optString("diff_summary", ""),
                                createdAt = cp.optDouble("created_at", 0.0),
                            ),
                        )
                    }
                    "artifact_created" -> {
                        val art = obj.optJSONObject("artifact") ?: return null
                        ServerEvent.ArtifactCreated(
                            seq = seq,
                            artifact = parseArtifact(art),
                        )
                    }
                    "usage" -> ServerEvent.Usage(
                        seq = seq,
                        model = obj.optString("model", ""),
                        promptTokens = obj.optInt("prompt_tokens", 0),
                        completionTokens = obj.optInt("completion_tokens", 0),
                        cachedTokens = obj.optInt("cached_tokens", 0),
                        estCost = obj.optDouble("est_cost", 0.0),
                        latencyMs = obj.optInt("latency_ms", 0),
                        ttftMs = obj.optInt("ttft_ms", 0),
                        contextPercent = obj.optDouble("context_percent", 0.0).toFloat(),
                        effectiveMaxTokens = obj.optInt("effective_max_tokens", 0),
                        configuredMaxTokens = obj.optInt("configured_max_tokens", 0),
                        contextTier = obj.optString("context_tier", ""),
                        dynamicContextEnabled = if (obj.has("dynamic_context_enabled")) obj.optBoolean("dynamic_context_enabled") else null,
                    )
                    "mode_changed" -> ServerEvent.ModeChanged(seq, obj.optString("mode", "ask"))
                    "model_changed" -> ServerEvent.ModelChanged(seq, obj.optString("model", ""))
                    "thinking_changed" -> ServerEvent.ThinkingChanged(seq, obj.optBoolean("enabled", false))
                    "dynamic_context_changed" -> ServerEvent.DynamicContextChanged(
                        seq = seq,
                        enabled = obj.optBoolean("enabled", true),
                        effectiveMaxTokens = obj.optInt("effective_max_tokens", 64000),
                        configuredMaxTokens = obj.optInt("configured_max_tokens", 64000),
                        tier = obj.optString("tier", "balanced"),
                    )
                    "session_state" -> {
                        val availArr = obj.optJSONArray("available_models")
                        val availList = if (availArr != null) {
                            (0 until availArr.length()).mapNotNull { i ->
                                availArr.optString(i, "").trim().takeIf { it.isNotEmpty() }
                            }
                        } else {
                            emptyList()
                        }
                        ServerEvent.SessionStateSnapshot(
                            seq = seq,
                            mode = obj.optString("mode", "ask"),
                            model = obj.optString("model", ""),
                            fastModel = obj.optString("fast_model", ""),
                            plannerModel = obj.optString("planner_model", ""),
                            availableModels = availList,
                            thinkingEnabled = obj.optBoolean("thinking_enabled", false),
                            dynamicContextEnabled = obj.optBoolean("dynamic_context_enabled", true),
                            effectiveContextTokens = obj.optInt("effective_context_tokens", 64000),
                            configuredMaxContextTokens = obj.optInt("configured_max_context_tokens", 64000),
                            contextTier = obj.optString("context_tier", "balanced"),
                            fullRdpAccess = obj.optBoolean("full_rdp_access", false),
                            running = obj.optBoolean("running", false),
                            todos = parseTodos(obj.optJSONArray("todos")),
                            tasks = parseTasks(obj.optJSONArray("tasks")),
                            artifacts = parseArtifacts(obj.optJSONArray("artifacts")),
                            previews = parsePreviews(obj.optJSONArray("previews")),
                        )
                    }
                    "turn_diff" -> {
                        val d = obj.optJSONObject("diff") ?: obj
                        ServerEvent.TurnDiff(seq = seq, diff = parseTurnDiff(d))
                    }
                    "ui_screenshot" -> {
                        val s = obj.optJSONObject("screenshot") ?: obj
                        ServerEvent.UiScreenshot(seq = seq, screenshot = parseUiScreenshot(s))
                    }
                    "terminal_chunk" -> ServerEvent.TerminalChunk(
                        seq = seq,
                        runId = obj.optString("run_id", ""),
                        text = obj.optString("text", ""),
                    )
                    "terminal_done" -> ServerEvent.TerminalDone(
                        seq = seq,
                        runId = obj.optString("run_id", ""),
                        exitCode = obj.optInt("exit_code", 0),
                        durationMs = obj.optInt("duration_ms", 0),
                    )
                    "done" -> ServerEvent.Done(
                        seq = seq,
                        content = obj.optString("content", ""),
                        reason = obj.optString("reason", ""),
                        planReady = obj.optJSONObject("plan_ready")?.let { parsePlanReady(it) },
                        turnDiff = obj.optJSONObject("turn_diff")?.let { parseTurnDiff(it) },
                    )
                    "error" -> ServerEvent.Error(seq, obj.optString("message", "Unknown server error"))
                    else -> null
                }
            } catch (_: Throwable) {
                null
            }
        }

        private fun parseTurnDiff(o: JSONObject): TurnDiffPayload {
            val filesArr = o.optJSONArray("files")
            val files = buildList {
                if (filesArr != null) {
                    for (i in 0 until filesArr.length()) {
                        val f = filesArr.optJSONObject(i) ?: continue
                        add(
                            TurnDiffFileItem(
                                path = f.optString("path", ""),
                                additions = f.optInt("additions", 0),
                                deletions = f.optInt("deletions", 0),
                                diff = f.optString("diff", ""),
                            ),
                        )
                    }
                }
            }
            return TurnDiffPayload(
                turnIndex = o.optInt("turn_index", 0),
                checkpointId = o.optString("checkpoint_id", ""),
                filesChanged = o.optInt("files_changed", files.size),
                additions = o.optInt("additions", 0),
                deletions = o.optInt("deletions", 0),
                files = files,
            )
        }

        private fun parsePlanReady(o: JSONObject): PlanReadyPayload = PlanReadyPayload(
            recommendedModel = o.optString("recommended_model", "fast"),
            stepCount = o.optInt("step_count", 0),
            reason = o.optString("reason", ""),
        )

        private fun parseUiScreenshot(o: JSONObject): UiScreenshotPayload = UiScreenshotPayload(
            screenshotId = o.optString("screenshot_id", ""),
            filename = o.optString("filename", ""),
            url = o.optString("url", ""),
            imageUrl = o.optString("image_url", ""),
            viewport = o.optString("viewport", "mobile"),
            width = o.optInt("width", 390),
            height = o.optInt("height", 844),
            caption = o.optString("caption", "UI Verification"),
            frameIndex = o.optInt("frame_index", 0),
            totalFrames = o.optInt("total_frames", 1),
            consoleErrors = parseStringList(o.optJSONArray("console_errors")),
            pageTitle = o.optString("page_title", ""),
            engine = o.optString("engine", "playwright"),
            createdAtMs = o.optLong("created_at_ms", System.currentTimeMillis()),
        )

        private fun parsePreview(o: JSONObject): PreviewItemDto = PreviewItemDto(
            previewId = o.optString("preview_id", ""),
            ticket = o.optString("ticket", ""),
            sessionId = o.optString("session_id", ""),
            kind = o.optString("kind", "port"),
            port = o.optInt("port", 0),
            title = o.optString("title", ""),
            urlPath = o.optString("url_path", ""),
            createdAt = o.optLong("created_at", System.currentTimeMillis()),
            expiresAt = o.optLong("expires_at", 0L),
        )

        private fun parsePreviews(arr: JSONArray?): List<PreviewItemDto> {
            if (arr == null) return emptyList()
            return buildList {
                for (i in 0 until arr.length()) {
                    val o = arr.optJSONObject(i) ?: continue
                    add(parsePreview(o))
                }
            }
        }

        private fun parseArtifact(o: JSONObject): ArtifactDto = ArtifactDto(
            id = o.optString("id", ""),
            sessionId = o.optString("session_id", ""),
            turnIndex = o.optInt("turn_index", 0),
            path = o.optString("path", ""),
            filename = o.optString("filename", ""),
            mimeType = o.optString("mime_type", "application/octet-stream"),
            sizeBytes = o.optLong("size_bytes", 0L),
            title = o.optString("title", ""),
            createdAt = o.optDouble("created_at", 0.0),
        )

        private fun parseArtifacts(arr: JSONArray?): List<ArtifactDto> {
            if (arr == null) return emptyList()
            return buildList {
                for (i in 0 until arr.length()) {
                    val o = arr.optJSONObject(i) ?: continue
                    add(parseArtifact(o))
                }
            }
        }

        private fun parseTodos(arr: JSONArray?): List<TodoItemPayload> {
            if (arr == null) return emptyList()
            return buildList {
                for (i in 0 until arr.length()) {
                    val o = arr.optJSONObject(i) ?: continue
                    add(TodoItemPayload(o.optString("id"), o.optString("content"), o.optString("status", "pending")))
                }
            }
        }

        private fun parseTask(o: JSONObject): BackgroundTaskPayload {
            val code = if (o.isNull("exit_code")) null else o.optInt("exit_code")
            return BackgroundTaskPayload(
                id = o.optString("id"),
                command = o.optString("command"),
                status = o.optString("status", "running"),
                exitCode = code,
                tail = o.optString("tail", ""),
            )
        }

        private fun parseTasks(arr: JSONArray?): List<BackgroundTaskPayload> {
            if (arr == null) return emptyList()
            return buildList {
                for (i in 0 until arr.length()) {
                    val o = arr.optJSONObject(i) ?: continue
                    add(parseTask(o))
                }
            }
        }

        private fun parseStringList(arr: JSONArray?): List<String> {
            if (arr == null) return emptyList()
            return buildList {
                for (i in 0 until arr.length()) add(arr.optString(i))
            }
        }
    }
}
