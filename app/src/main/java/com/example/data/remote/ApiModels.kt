package com.example.data.remote

import com.squareup.moshi.Json
import com.squareup.moshi.JsonClass

@JsonClass(generateAdapter = true)
data class HealthResponse(
    val status: String,
    val version: String = "1.0.0",
    @Json(name = "workspace_root") val workspaceRoot: String = "",
    val shell: String = "powershell",
    @Json(name = "tool_mode") val toolMode: String = "native",
    @Json(name = "fast_model") val fastModel: String = "",
    @Json(name = "planner_model") val plannerModel: String = "",
    @Json(name = "available_models") val availableModels: List<String> = emptyList(),
    @Json(name = "max_context_tokens") val maxContextTokens: Int = 64000,
)

@JsonClass(generateAdapter = true)
data class SessionDto(
    val id: String,
    val title: String,
    @Json(name = "workspace_subdir") val workspaceSubdir: String = ".",
    val model: String = "",
    @Json(name = "permission_mode") val permissionMode: String = "ask",
    val status: String = "idle",
    @Json(name = "total_prompt_tokens") val totalPromptTokens: Int = 0,
    @Json(name = "total_completion_tokens") val totalCompletionTokens: Int = 0,
    @Json(name = "est_cost") val estCost: Double = 0.0,
    @Json(name = "created_at") val createdAt: Double = 0.0,
    @Json(name = "updated_at") val updatedAt: Double = 0.0,
)

@JsonClass(generateAdapter = true)
data class SessionsListResponse(val sessions: List<SessionDto> = emptyList())

@JsonClass(generateAdapter = true)
data class CreateSessionRequest(
    val title: String,
    @Json(name = "workspace_subdir") val workspaceSubdir: String = ".",
    @Json(name = "permission_mode") val permissionMode: String = "ask",
)

@JsonClass(generateAdapter = true)
data class CreateSessionResponse(val session: SessionDto)

@JsonClass(generateAdapter = true)
data class StoredMessageDto(
    val id: Long = 0,
    val role: String,
    val content: String = "",
    val thinking: String = "",
    @Json(name = "turn_index") val turnIndex: Int = 0,
    @Json(name = "created_at") val createdAt: Double = 0.0,
)

@JsonClass(generateAdapter = true)
data class CheckpointDto(
    val id: String,
    @Json(name = "turn_index") val turnIndex: Int,
    val label: String,
    val strategy: String,
    @Json(name = "diff_summary") val diffSummary: String = "",
    @Json(name = "created_at") val createdAt: Double = 0.0,
)

@JsonClass(generateAdapter = true)
data class ArtifactDto(
    val id: String,
    @Json(name = "session_id") val sessionId: String = "",
    @Json(name = "turn_index") val turnIndex: Int = 0,
    val path: String = "",
    val filename: String = "",
    @Json(name = "mime_type") val mimeType: String = "application/octet-stream",
    @Json(name = "size_bytes") val sizeBytes: Long = 0L,
    val title: String = "",
    @Json(name = "created_at") val createdAt: Double = 0.0,
)

@JsonClass(generateAdapter = true)
data class SessionDetailResponse(
    val session: SessionDto,
    val messages: List<StoredMessageDto> = emptyList(),
    val checkpoints: List<CheckpointDto> = emptyList(),
    val artifacts: List<ArtifactDto> = emptyList(),
    @Json(name = "latest_seq") val latestSeq: Long = 0L,
)

@JsonClass(generateAdapter = true)
data class CheckpointsResponse(val checkpoints: List<CheckpointDto> = emptyList())

@JsonClass(generateAdapter = true)
data class UndoRequest(
    @Json(name = "checkpoint_id") val checkpointId: String,
)

@JsonClass(generateAdapter = true)
data class UndoResponse(val message: String = "")

@JsonClass(generateAdapter = true)
data class DiffResponse(
    @Json(name = "session_id") val sessionId: String = "",
    val diff: String = "",
)

@JsonClass(generateAdapter = true)
data class FolderDto(val name: String, val path: String)

@JsonClass(generateAdapter = true)
data class BrowseWorkspaceResponse(
    val current: String = ".",
    val folders: List<FolderDto> = emptyList(),
)

@JsonClass(generateAdapter = true)
data class CreateFolderRequest(
    @Json(name = "parent_path") val parentPath: String = ".",
    @Json(name = "folder_name") val folderName: String,
)

@JsonClass(generateAdapter = true)
data class CreateFolderResponse(
    val path: String = "",
    val name: String = "",
    val created: Boolean = true,
)

@JsonClass(generateAdapter = true)
data class FileEntryDto(
    val name: String,
    val path: String,
    @Json(name = "is_dir") val isDir: Boolean = false,
    val size: Long = 0,
)

@JsonClass(generateAdapter = true)
data class FilesListResponse(
    val path: String = ".",
    val entries: List<FileEntryDto> = emptyList(),
)

@JsonClass(generateAdapter = true)
data class FileContentResponse(
    val path: String = "",
    val content: String = "",
)

@JsonClass(generateAdapter = true)
data class UploadResponse(
    val path: String = "",
    val name: String = "",
    @Json(name = "mime_type") val mimeType: String = "application/octet-stream",
    val size: Long = 0,
    val kind: String = "file",
)

@JsonClass(generateAdapter = true)
data class PreviewItemDto(
    @Json(name = "preview_id") val previewId: String = "",
    val ticket: String = "",
    @Json(name = "session_id") val sessionId: String = "",
    val kind: String = "port", // "port" | "static"
    val port: Int = 0,
    val title: String = "",
    @Json(name = "url_path") val urlPath: String = "",
    @Json(name = "created_at") val createdAt: Long = 0L,
    @Json(name = "expires_at") val expiresAt: Long = 0L,
)

@JsonClass(generateAdapter = true)
data class DetectedPortDto(
    val port: Int,
    val label: String = "",
)

@JsonClass(generateAdapter = true)
data class PreviewListResponse(
    val previews: List<PreviewItemDto> = emptyList(),
    @Json(name = "detected_ports") val detectedPorts: List<DetectedPortDto> = emptyList(),
    @Json(name = "static_entry") val staticEntry: String = "",
)

@JsonClass(generateAdapter = true)
data class OpenPreviewRequest(
    val port: Int? = null,
    val path: String? = null,
    val title: String? = null,
)

@JsonClass(generateAdapter = true)
data class OpenPreviewResponse(
    val preview: PreviewItemDto,
)

@JsonClass(generateAdapter = true)
data class ClosePreviewResponse(
    val closed: Boolean = true,
    @Json(name = "preview_id") val previewId: String = "",
)

@JsonClass(generateAdapter = true)
data class MemoryResponse(
    val filename: String = "ENVO.md",
    val exists: Boolean = false,
    val content: String = "",
)

@JsonClass(generateAdapter = true)
data class UpdateMemoryRequest(
    val content: String = "",
)

@JsonClass(generateAdapter = true)
data class CustomCommandDto(
    val command: String = "",
    val description: String = "",
)

@JsonClass(generateAdapter = true)
data class CustomCommandsResponse(
    val commands: List<CustomCommandDto> = emptyList(),
)

@JsonClass(generateAdapter = true)
data class ContextBreakdownResponse(
    @Json(name = "used_tokens") val usedTokens: Int = 0,
    @Json(name = "max_tokens") val maxTokens: Int = 64000,
    @Json(name = "configured_max_tokens") val configuredMaxTokens: Int = 64000,
    @Json(name = "effective_max_tokens") val effectiveMaxTokens: Int = 64000,
    @Json(name = "min_tokens") val minTokens: Int = 12000,
    @Json(name = "dynamic_enabled") val dynamicEnabled: Boolean = true,
    @Json(name = "active_tier") val activeTier: String = "balanced",
    @Json(name = "remaining_tokens") val remainingTokens: Int = 64000,
    val percent: Float = 0f,
    @Json(name = "system_tokens") val systemTokens: Int = 0,
    @Json(name = "memory_tokens") val memoryTokens: Int = 0,
    @Json(name = "messages_tokens") val messagesTokens: Int = 0,
    @Json(name = "tools_tokens") val toolsTokens: Int = 0,
    @Json(name = "message_count") val messageCount: Int = 0,
    @Json(name = "est_cost") val estCost: Double = 0.0,
    @Json(name = "total_prompt_tokens") val totalPromptTokens: Int = 0,
    @Json(name = "total_completion_tokens") val totalCompletionTokens: Int = 0,
    val model: String = "",
    @Json(name = "thinking_enabled") val thinkingEnabled: Boolean = true,
)

@JsonClass(generateAdapter = true)
data class McpToolInfoDto(
    val name: String = "",
    @Json(name = "namespaced_name") val namespacedName: String = "",
    val description: String = "",
)

@JsonClass(generateAdapter = true)
data class McpServerStatusDto(
    val name: String = "",
    val transport: String = "stdio",
    val command: List<String> = emptyList(),
    val url: String = "",
    val headers: Map<String, String> = emptyMap(),
    @Json(name = "env_keys") val envKeys: List<String> = emptyList(),
    val enabled: Boolean = true,
    val status: String = "idle", // "connected" | "error" | "disabled" | "idle"
    @Json(name = "tool_count") val toolCount: Int = 0,
    @Json(name = "latency_ms") val latencyMs: Int = 0,
    val error: String = "",
    val tools: List<McpToolInfoDto> = emptyList(),
)

@JsonClass(generateAdapter = true)
data class McpTemplateDto(
    val id: String = "",
    val name: String = "",
    val title: String = "",
    val category: String = "",
    val description: String = "",
    val transport: String = "stdio",
    val command: List<String> = emptyList(),
    val url: String = "",
    @Json(name = "env_hints") val envHints: List<String> = emptyList(),
)

@JsonClass(generateAdapter = true)
data class McpServersResponse(
    val servers: List<McpServerStatusDto> = emptyList(),
    val templates: List<McpTemplateDto> = emptyList(),
)

@JsonClass(generateAdapter = true)
data class UpsertMcpServerRequest(
    val name: String,
    val transport: String = "stdio",
    val command: List<String> = emptyList(),
    val url: String? = null,
    val headers: Map<String, String> = emptyMap(),
    val env: Map<String, String> = emptyMap(),
    val enabled: Boolean = true,
)

@JsonClass(generateAdapter = true)
data class ToggleMcpServerRequest(
    val enabled: Boolean,
)

data class TurnDiffFileItem(
    val path: String,
    val additions: Int,
    val deletions: Int,
    val diff: String,
)

data class TurnDiffPayload(
    val turnIndex: Int,
    val checkpointId: String,
    val filesChanged: Int,
    val additions: Int,
    val deletions: Int,
    val files: List<TurnDiffFileItem>,
    val createdAtMs: Long = System.currentTimeMillis(),
)

data class PlanReadyPayload(
    val recommendedModel: String, // "fast" | "planner"
    val stepCount: Int,
    val reason: String,
)

data class UiScreenshotPayload(
    val screenshotId: String,
    val filename: String,
    val url: String,
    val imageUrl: String,
    val viewport: String,
    val width: Int,
    val height: Int,
    val caption: String,
    val frameIndex: Int,
    val totalFrames: Int,
    val consoleErrors: List<String>,
    val pageTitle: String,
    val engine: String,
    val createdAtMs: Long = System.currentTimeMillis(),
)
