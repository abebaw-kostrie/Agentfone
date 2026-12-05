package com.example.data.local

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Upsert
import kotlinx.coroutines.flow.Flow

@Dao
interface EnvoDao {
    @Query("SELECT * FROM cached_sessions ORDER BY updatedAt DESC")
    fun observeSessions(): Flow<List<SessionEntity>>

    @Query("SELECT * FROM cached_sessions WHERE id = :sessionId LIMIT 1")
    fun observeSession(sessionId: String): Flow<SessionEntity?>

    @Query("SELECT id FROM cached_sessions")
    suspend fun getAllSessionIds(): List<String>

    @Query("SELECT * FROM cached_sessions WHERE id = :sessionId LIMIT 1")
    suspend fun getSession(sessionId: String): SessionEntity?

    @Query("SELECT * FROM cached_sessions WHERE sessionUid = :sessionUid LIMIT 1")
    suspend fun getSessionByUid(sessionUid: String): SessionEntity?

    @Query("SELECT sessionUid FROM cached_sessions WHERE id = :sessionId LIMIT 1")
    suspend fun getSessionUid(sessionId: String): String?

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertSessionIgnore(session: SessionEntity): Long

    // Use @Upsert (SQLite ON CONFLICT DO UPDATE) instead of REPLACE so parent updates
    // NEVER trigger ON DELETE CASCADE on child messages/tool_calls/artifacts.
    @Upsert
    suspend fun upsertSessions(sessions: List<SessionEntity>)

    @Upsert
    suspend fun upsertSession(session: SessionEntity)

    @Query("UPDATE cached_sessions SET lastSeq = :seq WHERE id = :sessionId AND :seq > lastSeq")
    suspend fun updateLastSeq(sessionId: String, seq: Long)

    @Query("UPDATE cached_sessions SET model = :model WHERE id = :sessionId")
    suspend fun updateSessionModel(sessionId: String, model: String)

    @Query("DELETE FROM cached_sessions WHERE id = :sessionId")
    suspend fun deleteSession(sessionId: String)

    @Query("SELECT * FROM cached_messages WHERE sessionId = :sessionId ORDER BY createdAt ASC")
    fun observeMessages(sessionId: String): Flow<List<ChatMessageEntity>>

    @Query("SELECT * FROM cached_messages WHERE sessionId = :sessionId ORDER BY createdAt ASC")
    suspend fun getMessagesForSession(sessionId: String): List<ChatMessageEntity>

    @Query("SELECT COUNT(*) FROM cached_messages WHERE sessionId = :sessionId")
    suspend fun getMessageCount(sessionId: String): Int

    @Upsert
    suspend fun upsertMessage(message: ChatMessageEntity)

    @Upsert
    suspend fun upsertMessages(messages: List<ChatMessageEntity>)

    @Query("DELETE FROM cached_messages WHERE sessionId = :sessionId")
    suspend fun clearMessages(sessionId: String)

    @Query("SELECT * FROM cached_tool_calls WHERE sessionId = :sessionId ORDER BY createdAt ASC")
    fun observeToolCalls(sessionId: String): Flow<List<ToolCallEntity>>

    @Query("SELECT * FROM cached_tool_calls WHERE sessionId = :sessionId AND id = :id LIMIT 1")
    suspend fun getToolCallById(sessionId: String, id: String): ToolCallEntity?

    @Upsert
    suspend fun upsertToolCall(toolCall: ToolCallEntity)

    @Query(
        "UPDATE cached_tool_calls SET status = :newStatus, " +
            "output = CASE WHEN output = '' THEN :note ELSE output END " +
            "WHERE sessionId = :sessionId AND status = 'running'",
    )
    suspend fun markRunningToolCallsStopped(
        sessionId: String,
        newStatus: String = "stopped",
        note: String = "Stopped.",
    )

    @Query(
        "UPDATE cached_tool_calls SET status = :newStatus, " +
            "output = CASE WHEN output = '' THEN :note ELSE output END " +
            "WHERE sessionId = :sessionId AND id = :id",
    )
    suspend fun markToolCallStopped(
        sessionId: String,
        id: String,
        newStatus: String = "stopped",
        note: String = "Stopped manually by user.",
    )

    @Query("DELETE FROM cached_tool_calls WHERE sessionId = :sessionId")
    suspend fun clearToolCalls(sessionId: String)

    @Query("SELECT * FROM cached_artifacts WHERE sessionId = :sessionId ORDER BY createdAt ASC")
    fun observeArtifacts(sessionId: String): Flow<List<ArtifactEntity>>

    @Query("SELECT * FROM cached_artifacts WHERE sessionId = :sessionId AND id = :id LIMIT 1")
    suspend fun getArtifactById(sessionId: String, id: String): ArtifactEntity?

    @Upsert
    suspend fun upsertArtifact(artifact: ArtifactEntity)

    @Upsert
    suspend fun upsertArtifacts(artifacts: List<ArtifactEntity>)

    @Query("UPDATE cached_artifacts SET localUri = :localUri WHERE sessionId = :sessionId AND id = :id")
    suspend fun updateArtifactLocalUri(sessionId: String, id: String, localUri: String)

    @Query("DELETE FROM cached_artifacts WHERE sessionId = :sessionId")
    suspend fun clearArtifacts(sessionId: String)

    @Query("SELECT * FROM prompt_presets ORDER BY sortOrder ASC, createdAt DESC")
    fun observePromptPresets(): Flow<List<PromptPresetEntity>>

    @Upsert
    suspend fun upsertPromptPreset(preset: PromptPresetEntity)

    @Query("DELETE FROM prompt_presets WHERE id = :id")
    suspend fun deletePromptPreset(id: String)
}
