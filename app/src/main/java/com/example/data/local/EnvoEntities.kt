package com.example.data.local

import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey
import java.util.UUID

@Entity(
    tableName = "cached_sessions",
    indices = [
        Index(
            name = "idx_cached_sessions_session_uid",
            value = ["sessionUid"],
            unique = true,
        ),
    ],
)
data class SessionEntity(
    @PrimaryKey val id: String,
    val sessionUid: String = UUID.randomUUID().toString(),
    val title: String,
    val workspaceSubdir: String,
    val model: String,
    val permissionMode: String,
    val status: String,
    val totalPromptTokens: Int,
    val totalCompletionTokens: Int,
    val estCost: Double,
    val createdAt: Double,
    val updatedAt: Double,
    val lastSeq: Long = 0L,
)

@Entity(
    tableName = "cached_messages",
    primaryKeys = ["sessionId", "id"],
    foreignKeys = [
        ForeignKey(
            entity = SessionEntity::class,
            parentColumns = ["id"],
            childColumns = ["sessionId"],
            onDelete = ForeignKey.CASCADE,
        ),
    ],
    indices = [
        Index(
            name = "idx_cached_messages_session_created",
            value = ["sessionId", "createdAt"],
        ),
        Index(
            name = "idx_cached_messages_session_uid",
            value = ["sessionUid"],
        ),
    ],
)
data class ChatMessageEntity(
    val id: String,
    val sessionId: String,
    val sessionUid: String = "",
    val role: String, // "user" | "assistant" | "system"
    val content: String,
    val thinking: String = "",
    val turnIndex: Int = 0,
    val createdAt: Long = System.currentTimeMillis(),
    val attachmentsSummary: String = "",
)

@Entity(
    tableName = "cached_tool_calls",
    primaryKeys = ["sessionId", "id"],
    foreignKeys = [
        ForeignKey(
            entity = SessionEntity::class,
            parentColumns = ["id"],
            childColumns = ["sessionId"],
            onDelete = ForeignKey.CASCADE,
        ),
    ],
    indices = [
        Index(
            name = "idx_cached_tool_calls_session_created",
            value = ["sessionId", "createdAt"],
        ),
        Index(
            name = "idx_cached_tool_calls_session_uid",
            value = ["sessionUid"],
        ),
    ],
)
data class ToolCallEntity(
    val id: String,
    val sessionId: String,
    val sessionUid: String = "",
    val name: String,
    val argsSummary: String,
    val status: String, // "running" | "ok" | "error" | "denied"
    val output: String,
    val durationMs: Int,
    val warnings: String = "",
    val createdAt: Long = System.currentTimeMillis(),
)

@Entity(
    tableName = "cached_artifacts",
    primaryKeys = ["sessionId", "id"],
    foreignKeys = [
        ForeignKey(
            entity = SessionEntity::class,
            parentColumns = ["id"],
            childColumns = ["sessionId"],
            onDelete = ForeignKey.CASCADE,
        ),
    ],
    indices = [
        Index(
            name = "idx_cached_artifacts_session_created",
            value = ["sessionId", "createdAt"],
        ),
        Index(
            name = "idx_cached_artifacts_session_uid",
            value = ["sessionUid"],
        ),
    ],
)
data class ArtifactEntity(
    val id: String,
    val sessionId: String,
    val sessionUid: String = "",
    val path: String,
    val filename: String,
    val mimeType: String,
    val sizeBytes: Long,
    val title: String,
    val localUri: String = "",
    val createdAt: Long = System.currentTimeMillis(),
)

@Entity(tableName = "prompt_presets")
data class PromptPresetEntity(
    @PrimaryKey val id: String = UUID.randomUUID().toString(),
    val title: String,
    val prompt: String,
    val preferredMode: String = "", // "" | "plan" | "accept-edits" | "ask"
    val preferredModel: String = "", // "" | "fast" | "planner"
    val iconKey: String = "spark", // "spark" | "bug" | "ui" | "test" | "refactor" | "terminal"
    val sortOrder: Int = 0,
    val createdAt: Long = System.currentTimeMillis(),
)
