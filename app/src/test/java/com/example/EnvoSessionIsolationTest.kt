package com.example

import android.content.Context
import android.database.sqlite.SQLiteConstraintException
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.example.data.local.ArtifactEntity
import com.example.data.local.ChatMessageEntity
import com.example.data.local.EnvoDao
import com.example.data.local.EnvoDatabase
import com.example.data.local.SessionEntity
import com.example.data.local.ToolCallEntity
import com.example.ui.viewmodel.ConsoleUiState
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class EnvoSessionIsolationTest {

    private lateinit var db: EnvoDatabase
    private lateinit var dao: EnvoDao

    @Before
    fun setUp() {
        val ctx = ApplicationProvider.getApplicationContext<Context>()
        db = Room.inMemoryDatabaseBuilder(ctx, EnvoDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        dao = db.envoDao()
    }

    @After
    fun tearDown() {
        db.close()
    }

    private fun sampleSession(id: String, title: String, uid: String? = null): SessionEntity {
        val base = SessionEntity(
            id = id,
            title = title,
            workspaceSubdir = ".",
            model = "DeepSeek-V4.1-Flash",
            permissionMode = "ask",
            status = "idle",
            totalPromptTokens = 0,
            totalCompletionTokens = 0,
            estCost = 0.0,
            createdAt = 1000.0,
            updatedAt = 1000.0,
            lastSeq = 0L,
        )
        return if (uid != null) base.copy(sessionUid = uid) else base
    }

    @Test
    fun `sqlite enforces unique sessionUid identifiers across cached sessions`() = runBlocking {
        val s1 = sampleSession("sess_a", "Session A")
        val s2 = sampleSession("sess_b", "Session B")
        assertNotEquals(s1.sessionUid, s2.sessionUid)

        dao.upsertSessions(listOf(s1, s2))
        assertEquals("sess_a", dao.getSessionByUid(s1.sessionUid)?.id)
        assertEquals("sess_b", dao.getSessionByUid(s2.sessionUid)?.id)

        // Room @Upsert rejects duplicate sessionUid via SQLite UNIQUE index without overwriting sess_a
        val duplicateUidSession = sampleSession("sess_c", "Duplicate UID", uid = s1.sessionUid)
        dao.upsertSession(duplicateUidSession)
        assertNull(dao.getSession("sess_c"))
        assertEquals("sess_a", dao.getSessionByUid(s1.sessionUid)?.id)

        // Direct SQLite INSERT with an already-used sessionUid must throw SQLiteConstraintException
        var constraintFailed = false
        try {
            db.openHelper.writableDatabase.execSQL(
                """
                INSERT INTO cached_sessions (
                    id, sessionUid, title, workspaceSubdir, model, permissionMode, status,
                    totalPromptTokens, totalCompletionTokens, estCost, createdAt, updatedAt, lastSeq
                ) VALUES ('sess_c', ?, 'Duplicate UID', '.', '', 'ask', 'idle', 0, 0, 0.0, 1000.0, 1000.0, 0)
                """.trimIndent(),
                arrayOf(s1.sessionUid),
            )
        } catch (_: SQLiteConstraintException) {
            constraintFailed = true
        }
        assertTrue("Expected SQLite UNIQUE constraint violation on duplicate sessionUid", constraintFailed)
    }

    @Test
    fun `composite session primary keys isolate identical message tool and artifact ids across sessions`() = runBlocking {
        val sA = sampleSession("sess_alpha", "Alpha")
        val sB = sampleSession("sess_beta", "Beta")
        dao.upsertSessions(listOf(sA, sB))

        // Identical child IDs across two different sessions must coexist cleanly with zero leakage
        dao.upsertMessage(
            ChatMessageEntity(
                id = "msg_1",
                sessionId = sA.id,
                sessionUid = sA.sessionUid,
                role = "assistant",
                content = "Alpha reply",
                createdAt = 100L,
            ),
        )
        dao.upsertMessage(
            ChatMessageEntity(
                id = "msg_1",
                sessionId = sB.id,
                sessionUid = sB.sessionUid,
                role = "assistant",
                content = "Beta reply",
                createdAt = 101L,
            ),
        )

        dao.upsertToolCall(
            ToolCallEntity(
                id = "call_1",
                sessionId = sA.id,
                sessionUid = sA.sessionUid,
                name = "run_shell",
                argsSummary = "npm test",
                status = "running",
                output = "alpha output",
                durationMs = 120,
                createdAt = 200L,
            ),
        )
        dao.upsertToolCall(
            ToolCallEntity(
                id = "call_1",
                sessionId = sB.id,
                sessionUid = sB.sessionUid,
                name = "run_shell",
                argsSummary = "pytest",
                status = "ok",
                output = "beta output",
                durationMs = 80,
                createdAt = 201L,
            ),
        )

        dao.upsertArtifact(
            ArtifactEntity(
                id = "art_1",
                sessionId = sA.id,
                sessionUid = sA.sessionUid,
                path = "alpha.pdf",
                filename = "alpha.pdf",
                mimeType = "application/pdf",
                sizeBytes = 1024L,
                title = "Alpha PDF",
                createdAt = 300L,
            ),
        )
        dao.upsertArtifact(
            ArtifactEntity(
                id = "art_1",
                sessionId = sB.id,
                sessionUid = sB.sessionUid,
                path = "beta.pdf",
                filename = "beta.pdf",
                mimeType = "application/pdf",
                sizeBytes = 2048L,
                title = "Beta PDF",
                createdAt = 301L,
            ),
        )

        val alphaMessages = dao.observeMessages(sA.id).first()
        val betaMessages = dao.observeMessages(sB.id).first()
        assertEquals(listOf("Alpha reply"), alphaMessages.map { it.content })
        assertEquals(listOf("Beta reply"), betaMessages.map { it.content })

        // Scoped mutations in Session A must NEVER touch Session B's identically named tool call or artifact
        dao.markToolCallStopped(sA.id, "call_1", "stopped", "Stopped in alpha")
        assertEquals("stopped", dao.getToolCallById(sA.id, "call_1")?.status)
        assertEquals("ok", dao.getToolCallById(sB.id, "call_1")?.status)

        dao.updateArtifactLocalUri(sA.id, "art_1", "content://downloads/alpha.pdf")
        assertEquals("content://downloads/alpha.pdf", dao.getArtifactById(sA.id, "art_1")?.localUri)
        assertEquals("", dao.getArtifactById(sB.id, "art_1")?.localUri)
    }

    @Test
    fun `parent upsert preserves child messages while deleting a session cascades cleanly`() = runBlocking {
        val sA = sampleSession("sess_a", "Original Title")
        val sB = sampleSession("sess_b", "Keep Me")
        dao.upsertSessions(listOf(sA, sB))

        dao.upsertMessage(
            ChatMessageEntity(
                id = "m_a",
                sessionId = sA.id,
                sessionUid = sA.sessionUid,
                role = "user",
                content = "Hello A",
                createdAt = 10L,
            ),
        )
        dao.upsertMessage(
            ChatMessageEntity(
                id = "m_b",
                sessionId = sB.id,
                sessionUid = sB.sessionUid,
                role = "user",
                content = "Hello B",
                createdAt = 20L,
            ),
        )

        // Updating parent metadata via @Upsert must NOT trigger ON DELETE CASCADE
        dao.upsertSession(sA.copy(title = "Renamed Title", lastSeq = 42L))
        assertEquals("Renamed Title", dao.getSession(sA.id)?.title)
        assertEquals(1, dao.getMessageCount(sA.id))

        // Deleting Session A must cascade-delete Session A's messages while preserving Session B
        dao.deleteSession(sA.id)
        assertNull(dao.getSession(sA.id))
        assertEquals(0, dao.getMessageCount(sA.id))
        assertNotNull(dao.getSession(sB.id))
        assertEquals(1, dao.getMessageCount(sB.id))
    }

    @Test
    fun `console ui state strictly binds live stream rendering to the active session id`() {
        val mismatched = ConsoleUiState(
            sessionId = "sess_beta",
            streamSessionId = "sess_alpha",
            isTurnRunning = true,
            streamingContent = "Leaked alpha tokens",
        )
        assertFalse(mismatched.isStreamBoundToActiveSession)

        val unbound = ConsoleUiState(
            sessionId = null,
            streamSessionId = "sess_alpha",
            isTurnRunning = true,
            streamingContent = "Orphan stream",
        )
        assertFalse(unbound.isStreamBoundToActiveSession)

        val bound = ConsoleUiState(
            sessionId = "sess_beta",
            streamSessionId = "sess_beta",
            isTurnRunning = true,
            streamingContent = "Valid beta stream",
        )
        assertTrue(bound.isStreamBoundToActiveSession)
    }
}
