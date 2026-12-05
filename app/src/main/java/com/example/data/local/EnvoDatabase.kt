package com.example.data.local

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

@Database(
    entities = [
        SessionEntity::class,
        ChatMessageEntity::class,
        ToolCallEntity::class,
        ArtifactEntity::class,
        PromptPresetEntity::class,
    ],
    version = 4,
    exportSchema = false,
)
abstract class EnvoDatabase : RoomDatabase() {
    abstract fun envoDao(): EnvoDao

    companion object {
        val MIGRATION_2_3 = object : Migration(2, 3) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("PRAGMA foreign_keys=OFF")

                // 1. Rebuild cached_sessions with a locally unique sessionUid column + UNIQUE index
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS cached_sessions_new (
                        id TEXT NOT NULL PRIMARY KEY,
                        sessionUid TEXT NOT NULL,
                        title TEXT NOT NULL,
                        workspaceSubdir TEXT NOT NULL,
                        model TEXT NOT NULL,
                        permissionMode TEXT NOT NULL,
                        status TEXT NOT NULL,
                        totalPromptTokens INTEGER NOT NULL,
                        totalCompletionTokens INTEGER NOT NULL,
                        estCost REAL NOT NULL,
                        createdAt REAL NOT NULL,
                        updatedAt REAL NOT NULL,
                        lastSeq INTEGER NOT NULL
                    )
                    """.trimIndent(),
                )
                db.execSQL(
                    """
                    INSERT INTO cached_sessions_new (
                        id, sessionUid, title, workspaceSubdir, model, permissionMode, status,
                        totalPromptTokens, totalCompletionTokens, estCost, createdAt, updatedAt, lastSeq
                    )
                    SELECT
                        id, lower(hex(randomblob(16))), title, workspaceSubdir, model, permissionMode, status,
                        totalPromptTokens, totalCompletionTokens, estCost, createdAt, updatedAt, lastSeq
                    FROM cached_sessions
                    """.trimIndent(),
                )
                db.execSQL("DROP TABLE cached_sessions")
                db.execSQL("ALTER TABLE cached_sessions_new RENAME TO cached_sessions")
                db.execSQL(
                    "CREATE UNIQUE INDEX IF NOT EXISTS idx_cached_sessions_session_uid ON cached_sessions (sessionUid)",
                )

                // 2. Rebuild cached_messages with composite PK (sessionId, id) + FK CASCADE + sessionUid
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS cached_messages_new (
                        id TEXT NOT NULL,
                        sessionId TEXT NOT NULL,
                        sessionUid TEXT NOT NULL,
                        role TEXT NOT NULL,
                        content TEXT NOT NULL,
                        thinking TEXT NOT NULL,
                        turnIndex INTEGER NOT NULL,
                        createdAt INTEGER NOT NULL,
                        attachmentsSummary TEXT NOT NULL,
                        PRIMARY KEY(sessionId, id),
                        FOREIGN KEY(sessionId) REFERENCES cached_sessions(id) ON UPDATE NO ACTION ON DELETE CASCADE
                    )
                    """.trimIndent(),
                )
                db.execSQL(
                    """
                    INSERT OR IGNORE INTO cached_messages_new (
                        id, sessionId, sessionUid, role, content, thinking, turnIndex, createdAt, attachmentsSummary
                    )
                    SELECT
                        m.id, m.sessionId, s.sessionUid, m.role, m.content, m.thinking, m.turnIndex, m.createdAt, m.attachmentsSummary
                    FROM cached_messages m
                    INNER JOIN cached_sessions s ON s.id = m.sessionId
                    """.trimIndent(),
                )
                db.execSQL("DROP TABLE cached_messages")
                db.execSQL("ALTER TABLE cached_messages_new RENAME TO cached_messages")
                db.execSQL(
                    "CREATE INDEX IF NOT EXISTS idx_cached_messages_session_created ON cached_messages (sessionId, createdAt)",
                )
                db.execSQL(
                    "CREATE INDEX IF NOT EXISTS idx_cached_messages_session_uid ON cached_messages (sessionUid)",
                )

                // 3. Rebuild cached_tool_calls with composite PK (sessionId, id) + FK CASCADE + sessionUid
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS cached_tool_calls_new (
                        id TEXT NOT NULL,
                        sessionId TEXT NOT NULL,
                        sessionUid TEXT NOT NULL,
                        name TEXT NOT NULL,
                        argsSummary TEXT NOT NULL,
                        status TEXT NOT NULL,
                        output TEXT NOT NULL,
                        durationMs INTEGER NOT NULL,
                        warnings TEXT NOT NULL,
                        createdAt INTEGER NOT NULL,
                        PRIMARY KEY(sessionId, id),
                        FOREIGN KEY(sessionId) REFERENCES cached_sessions(id) ON UPDATE NO ACTION ON DELETE CASCADE
                    )
                    """.trimIndent(),
                )
                db.execSQL(
                    """
                    INSERT OR IGNORE INTO cached_tool_calls_new (
                        id, sessionId, sessionUid, name, argsSummary, status, output, durationMs, warnings, createdAt
                    )
                    SELECT
                        t.id, t.sessionId, s.sessionUid, t.name, t.argsSummary, t.status, t.output, t.durationMs, t.warnings, t.createdAt
                    FROM cached_tool_calls t
                    INNER JOIN cached_sessions s ON s.id = t.sessionId
                    """.trimIndent(),
                )
                db.execSQL("DROP TABLE cached_tool_calls")
                db.execSQL("ALTER TABLE cached_tool_calls_new RENAME TO cached_tool_calls")
                db.execSQL(
                    "CREATE INDEX IF NOT EXISTS idx_cached_tool_calls_session_created ON cached_tool_calls (sessionId, createdAt)",
                )
                db.execSQL(
                    "CREATE INDEX IF NOT EXISTS idx_cached_tool_calls_session_uid ON cached_tool_calls (sessionUid)",
                )

                // 4. Rebuild cached_artifacts with composite PK (sessionId, id) + FK CASCADE + sessionUid
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS cached_artifacts_new (
                        id TEXT NOT NULL,
                        sessionId TEXT NOT NULL,
                        sessionUid TEXT NOT NULL,
                        path TEXT NOT NULL,
                        filename TEXT NOT NULL,
                        mimeType TEXT NOT NULL,
                        sizeBytes INTEGER NOT NULL,
                        title TEXT NOT NULL,
                        localUri TEXT NOT NULL,
                        createdAt INTEGER NOT NULL,
                        PRIMARY KEY(sessionId, id),
                        FOREIGN KEY(sessionId) REFERENCES cached_sessions(id) ON UPDATE NO ACTION ON DELETE CASCADE
                    )
                    """.trimIndent(),
                )
                db.execSQL(
                    """
                    INSERT OR IGNORE INTO cached_artifacts_new (
                        id, sessionId, sessionUid, path, filename, mimeType, sizeBytes, title, localUri, createdAt
                    )
                    SELECT
                        a.id, a.sessionId, s.sessionUid, a.path, a.filename, a.mimeType, a.sizeBytes, a.title, a.localUri, a.createdAt
                    FROM cached_artifacts a
                    INNER JOIN cached_sessions s ON s.id = a.sessionId
                    """.trimIndent(),
                )
                db.execSQL("DROP TABLE cached_artifacts")
                db.execSQL("ALTER TABLE cached_artifacts_new RENAME TO cached_artifacts")
                db.execSQL(
                    "CREATE INDEX IF NOT EXISTS idx_cached_artifacts_session_created ON cached_artifacts (sessionId, createdAt)",
                )
                db.execSQL(
                    "CREATE INDEX IF NOT EXISTS idx_cached_artifacts_session_uid ON cached_artifacts (sessionUid)",
                )

                db.execSQL("PRAGMA foreign_keys=ON")
            }
        }

        val MIGRATION_3_4 = object : Migration(3, 4) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS prompt_presets (
                        id TEXT NOT NULL PRIMARY KEY,
                        title TEXT NOT NULL,
                        prompt TEXT NOT NULL,
                        preferredMode TEXT NOT NULL,
                        preferredModel TEXT NOT NULL,
                        iconKey TEXT NOT NULL,
                        sortOrder INTEGER NOT NULL,
                        createdAt INTEGER NOT NULL
                    )
                    """.trimIndent(),
                )
            }
        }

        fun build(context: Context): EnvoDatabase {
            return Room.databaseBuilder(
                context.applicationContext,
                EnvoDatabase::class.java,
                "envo_agentgpt_cache.db",
            )
                .addMigrations(MIGRATION_2_3, MIGRATION_3_4)
                .fallbackToDestructiveMigration()
                .build()
        }
    }
}
