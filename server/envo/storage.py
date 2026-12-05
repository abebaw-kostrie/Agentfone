"""Async SQLite persistence via aiosqlite for sessions, messages, tool calls, checkpoints, usage, sequenced events, and audit logs."""

from __future__ import annotations

import asyncio
import json
import time
import uuid
from pathlib import Path
from typing import Any

import aiosqlite


SCHEMA_SQL = """
PRAGMA journal_mode=WAL;
PRAGMA synchronous=NORMAL;
PRAGMA temp_store=MEMORY;
PRAGMA cache_size=-32000;
PRAGMA mmap_size=67108864;
PRAGMA wal_autocheckpoint=1000;
PRAGMA busy_timeout=8000;
PRAGMA foreign_keys=ON;

CREATE TABLE IF NOT EXISTS sessions (
    id TEXT PRIMARY KEY,
    title TEXT NOT NULL,
    workspace_subdir TEXT NOT NULL DEFAULT '.',
    model TEXT NOT NULL DEFAULT '',
    permission_mode TEXT NOT NULL DEFAULT 'ask',
    status TEXT NOT NULL DEFAULT 'idle',
    total_prompt_tokens INTEGER NOT NULL DEFAULT 0,
    total_completion_tokens INTEGER NOT NULL DEFAULT 0,
    est_cost REAL NOT NULL DEFAULT 0.0,
    created_at REAL NOT NULL,
    updated_at REAL NOT NULL
);

CREATE TABLE IF NOT EXISTS messages (
    id INTEGER PRIMARY KEY AUTOINCREMENT,
    session_id TEXT NOT NULL REFERENCES sessions(id) ON DELETE CASCADE,
    turn_index INTEGER NOT NULL DEFAULT 0,
    role TEXT NOT NULL,
    content TEXT NOT NULL DEFAULT '',
    thinking TEXT NOT NULL DEFAULT '',
    tool_calls_json TEXT,
    tool_call_id TEXT,
    name TEXT,
    created_at REAL NOT NULL
);

CREATE TABLE IF NOT EXISTS tool_calls (
    id TEXT PRIMARY KEY,
    session_id TEXT NOT NULL REFERENCES sessions(id) ON DELETE CASCADE,
    turn_index INTEGER NOT NULL DEFAULT 0,
    name TEXT NOT NULL,
    args_json TEXT NOT NULL,
    status TEXT NOT NULL,
    output TEXT NOT NULL DEFAULT '',
    duration_ms INTEGER NOT NULL DEFAULT 0,
    approved_by TEXT NOT NULL DEFAULT 'auto',
    created_at REAL NOT NULL
);

CREATE TABLE IF NOT EXISTS checkpoints (
    id TEXT PRIMARY KEY,
    session_id TEXT NOT NULL REFERENCES sessions(id) ON DELETE CASCADE,
    turn_index INTEGER NOT NULL,
    label TEXT NOT NULL,
    strategy TEXT NOT NULL,
    ref TEXT NOT NULL,
    diff_summary TEXT NOT NULL DEFAULT '',
    created_at REAL NOT NULL
);

CREATE TABLE IF NOT EXISTS usage (
    id INTEGER PRIMARY KEY AUTOINCREMENT,
    session_id TEXT NOT NULL REFERENCES sessions(id) ON DELETE CASCADE,
    turn_index INTEGER NOT NULL DEFAULT 0,
    model TEXT NOT NULL,
    prompt_tokens INTEGER NOT NULL DEFAULT 0,
    completion_tokens INTEGER NOT NULL DEFAULT 0,
    est_cost REAL NOT NULL DEFAULT 0.0,
    latency_ms INTEGER NOT NULL DEFAULT 0,
    ttft_ms INTEGER NOT NULL DEFAULT 0,
    created_at REAL NOT NULL
);

CREATE TABLE IF NOT EXISTS events (
    id INTEGER PRIMARY KEY AUTOINCREMENT,
    session_id TEXT NOT NULL REFERENCES sessions(id) ON DELETE CASCADE,
    seq INTEGER NOT NULL,
    event_type TEXT NOT NULL,
    payload_json TEXT NOT NULL,
    created_at REAL NOT NULL,
    UNIQUE(session_id, seq)
);

CREATE TABLE IF NOT EXISTS audit_log (
    id INTEGER PRIMARY KEY AUTOINCREMENT,
    session_id TEXT,
    actor TEXT NOT NULL,
    action TEXT NOT NULL,
    target TEXT NOT NULL,
    decision TEXT NOT NULL,
    detail TEXT NOT NULL DEFAULT '',
    created_at REAL NOT NULL
);

CREATE TABLE IF NOT EXISTS artifacts (
    id TEXT PRIMARY KEY,
    session_id TEXT NOT NULL REFERENCES sessions(id) ON DELETE CASCADE,
    turn_index INTEGER NOT NULL DEFAULT 0,
    path TEXT NOT NULL,
    filename TEXT NOT NULL,
    mime_type TEXT NOT NULL,
    size_bytes INTEGER NOT NULL DEFAULT 0,
    title TEXT NOT NULL DEFAULT '',
    created_at REAL NOT NULL
);

CREATE TABLE IF NOT EXISTS session_memory_bank (
    session_id TEXT PRIMARY KEY REFERENCES sessions(id) ON DELETE CASCADE,
    summary TEXT NOT NULL DEFAULT '',
    last_pruned_msg_id INTEGER NOT NULL DEFAULT 0,
    pruned_messages INTEGER NOT NULL DEFAULT 0,
    pruned_turns INTEGER NOT NULL DEFAULT 0,
    tokens_saved INTEGER NOT NULL DEFAULT 0,
    updated_at REAL NOT NULL
);

CREATE INDEX IF NOT EXISTS idx_messages_session ON messages(session_id, id);
CREATE INDEX IF NOT EXISTS idx_events_session_seq ON events(session_id, seq);
CREATE INDEX IF NOT EXISTS idx_checkpoints_session ON checkpoints(session_id, turn_index);
CREATE INDEX IF NOT EXISTS idx_artifacts_session ON artifacts(session_id, created_at);
"""


class Storage:
    def __init__(self, db_path: Path) -> None:
        self.db_path = db_path
        self._conn: aiosqlite.Connection | None = None
        self._seq_lock = asyncio.Lock()
        self._seq_counters: dict[str, int] = {}

    async def init(self) -> None:
        self.db_path.parent.mkdir(parents=True, exist_ok=True)
        self._conn = await aiosqlite.connect(str(self.db_path))
        self._conn.row_factory = aiosqlite.Row
        await self._conn.executescript(SCHEMA_SQL)
        await self._conn.commit()

    async def close(self) -> None:
        if self._conn:
            await self._conn.close()
            self._conn = None

    @property
    def conn(self) -> aiosqlite.Connection:
        if not self._conn:
            raise RuntimeError("Storage not initialized. Call await storage.init() first.")
        return self._conn

    # --- Sessions ---

    async def create_session(
        self,
        title: str = "New Session",
        workspace_subdir: str = ".",
        model: str = "",
        permission_mode: str = "ask",
    ) -> dict[str, Any]:
        now = time.time()
        session_id = uuid.uuid4().hex[:12]
        await self.conn.execute(
            """
            INSERT INTO sessions (id, title, workspace_subdir, model, permission_mode, status, created_at, updated_at)
            VALUES (?, ?, ?, ?, ?, 'idle', ?, ?)
            """,
            (session_id, title, workspace_subdir, model, permission_mode, now, now),
        )
        await self.conn.commit()
        return await self.get_session(session_id)  # type: ignore[return-value]

    async def list_sessions(self) -> list[dict[str, Any]]:
        cur = await self.conn.execute("SELECT * FROM sessions ORDER BY updated_at DESC")
        rows = await cur.fetchall()
        return [dict(r) for r in rows]

    async def get_session(self, session_id: str) -> dict[str, Any] | None:
        cur = await self.conn.execute("SELECT * FROM sessions WHERE id = ?", (session_id,))
        row = await cur.fetchone()
        return dict(row) if row else None

    async def update_session(self, session_id: str, **fields: Any) -> None:
        if not fields:
            return
        allowed = {"title", "model", "permission_mode", "status", "workspace_subdir"}
        updates = {k: v for k, v in fields.items() if k in allowed}
        if not updates:
            return
        updates["updated_at"] = time.time()
        cols = ", ".join(f"{k} = ?" for k in updates)
        await self.conn.execute(
            f"UPDATE sessions SET {cols} WHERE id = ?",
            (*updates.values(), session_id),
        )
        await self.conn.commit()

    async def delete_session(self, session_id: str) -> bool:
        for tbl in ("context_outputs", "context_outputs_fts"):
            try:
                await self.conn.execute(f"DELETE FROM {tbl} WHERE session_id = ?", (session_id,))
            except Exception:
                pass
        cur = await self.conn.execute("DELETE FROM sessions WHERE id = ?", (session_id,))
        await self.conn.commit()
        self._seq_counters.pop(session_id, None)
        return cur.rowcount > 0

    # --- Messages ---

    async def add_message(
        self,
        session_id: str,
        role: str,
        content: str = "",
        *,
        turn_index: int = 0,
        thinking: str = "",
        tool_calls: list[dict[str, Any]] | None = None,
        tool_call_id: str | None = None,
        name: str | None = None,
    ) -> int:
        now = time.time()
        cur = await self.conn.execute(
            """
            INSERT INTO messages (session_id, turn_index, role, content, thinking, tool_calls_json, tool_call_id, name, created_at)
            VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?)
            """,
            (
                session_id,
                turn_index,
                role,
                content,
                thinking,
                json.dumps(tool_calls) if tool_calls is not None else None,
                tool_call_id,
                name,
                now,
            ),
        )
        await self.conn.execute("UPDATE sessions SET updated_at = ? WHERE id = ?", (now, session_id))
        await self.conn.commit()
        return int(cur.lastrowid or 0)

    async def get_messages(self, session_id: str) -> list[dict[str, Any]]:
        cur = await self.conn.execute(
            "SELECT * FROM messages WHERE session_id = ? ORDER BY id ASC",
            (session_id,),
        )
        rows = await cur.fetchall()
        result: list[dict[str, Any]] = []
        for r in rows:
            d = dict(r)
            d["tool_calls"] = json.loads(d["tool_calls_json"]) if d["tool_calls_json"] else None
            result.append(d)
        return result

    async def get_messages_after_id(self, session_id: str, after_id: int) -> list[dict[str, Any]]:
        cur = await self.conn.execute(
            "SELECT * FROM messages WHERE session_id = ? AND id > ? ORDER BY id ASC",
            (session_id, int(after_id)),
        )
        rows = await cur.fetchall()
        result: list[dict[str, Any]] = []
        for r in rows:
            d = dict(r)
            d["tool_calls"] = json.loads(d["tool_calls_json"]) if d["tool_calls_json"] else None
            result.append(d)
        return result

    async def replace_messages(self, session_id: str, messages: list[dict[str, Any]]) -> None:
        await self.conn.execute("DELETE FROM messages WHERE session_id = ?", (session_id,))
        now = time.time()
        for m in messages:
            await self.conn.execute(
                """
                INSERT INTO messages (session_id, turn_index, role, content, thinking, tool_calls_json, tool_call_id, name, created_at)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?)
                """,
                (
                    session_id,
                    m.get("turn_index", 0),
                    m["role"],
                    m.get("content", ""),
                    m.get("thinking", ""),
                    json.dumps(m["tool_calls"]) if m.get("tool_calls") is not None else None,
                    m.get("tool_call_id"),
                    m.get("name"),
                    m.get("created_at", now),
                ),
            )
        await self.conn.commit()

    async def clear_messages(self, session_id: str) -> None:
        await self.conn.execute("DELETE FROM messages WHERE session_id = ?", (session_id,))
        await self.conn.execute("DELETE FROM session_memory_bank WHERE session_id = ?", (session_id,))
        for tbl in ("context_outputs", "context_outputs_fts"):
            try:
                await self.conn.execute(f"DELETE FROM {tbl} WHERE session_id = ?", (session_id,))
            except Exception:
                pass
        await self.conn.commit()

    async def truncate_messages_after_turn(self, session_id: str, turn_index: int) -> None:
        await self.conn.execute(
            "DELETE FROM messages WHERE session_id = ? AND turn_index >= ?",
            (session_id, turn_index),
        )
        # If the rewind cut before the Memory Bank watermark, clear the stale summary cleanly
        cur = await self.conn.execute(
            "SELECT COALESCE(MAX(id), 0) AS max_id FROM messages WHERE session_id = ?",
            (session_id,),
        )
        row = await cur.fetchone()
        max_remaining_id = int(row["max_id"]) if row else 0
        await self.conn.execute(
            "DELETE FROM session_memory_bank WHERE session_id = ? AND last_pruned_msg_id > ?",
            (session_id, max_remaining_id),
        )
        await self.conn.commit()

    # --- Session Memory Bank ---

    async def get_memory_bank(self, session_id: str) -> dict[str, Any] | None:
        cur = await self.conn.execute(
            "SELECT * FROM session_memory_bank WHERE session_id = ?",
            (session_id,),
        )
        row = await cur.fetchone()
        return dict(row) if row else None

    async def upsert_memory_bank(
        self,
        session_id: str,
        *,
        summary: str,
        last_pruned_msg_id: int,
        pruned_messages: int,
        pruned_turns: int,
        tokens_saved: int,
    ) -> dict[str, Any]:
        now = time.time()
        await self.conn.execute(
            """
            INSERT INTO session_memory_bank (
                session_id, summary, last_pruned_msg_id, pruned_messages, pruned_turns, tokens_saved, updated_at
            )
            VALUES (?, ?, ?, ?, ?, ?, ?)
            ON CONFLICT(session_id) DO UPDATE SET
                summary = excluded.summary,
                last_pruned_msg_id = excluded.last_pruned_msg_id,
                pruned_messages = excluded.pruned_messages,
                pruned_turns = excluded.pruned_turns,
                tokens_saved = excluded.tokens_saved,
                updated_at = excluded.updated_at
            """,
            (
                session_id,
                summary,
                int(last_pruned_msg_id),
                int(pruned_messages),
                int(pruned_turns),
                int(tokens_saved),
                now,
            ),
        )
        await self.conn.commit()
        return {
            "session_id": session_id,
            "summary": summary,
            "last_pruned_msg_id": int(last_pruned_msg_id),
            "pruned_messages": int(pruned_messages),
            "pruned_turns": int(pruned_turns),
            "tokens_saved": int(tokens_saved),
            "updated_at": now,
        }

    async def clear_memory_bank(self, session_id: str) -> None:
        await self.conn.execute("DELETE FROM session_memory_bank WHERE session_id = ?", (session_id,))
        await self.conn.commit()

    async def next_turn_index(self, session_id: str) -> int:
        cur = await self.conn.execute(
            "SELECT COALESCE(MAX(turn_index), 0) + 1 AS nxt FROM messages WHERE session_id = ?",
            (session_id,),
        )
        row = await cur.fetchone()
        return int(row["nxt"]) if row else 1

    # --- Tool Calls ---

    async def record_tool_call(
        self,
        tool_call_id: str,
        session_id: str,
        turn_index: int,
        name: str,
        args: dict[str, Any],
        status: str,
        output: str,
        duration_ms: int,
        approved_by: str = "auto",
    ) -> None:
        await self.conn.execute(
            """
            INSERT OR REPLACE INTO tool_calls
            (id, session_id, turn_index, name, args_json, status, output, duration_ms, approved_by, created_at)
            VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
            """,
            (
                tool_call_id,
                session_id,
                turn_index,
                name,
                json.dumps(args),
                status,
                output,
                duration_ms,
                approved_by,
                time.time(),
            ),
        )
        await self.conn.commit()

    # --- Checkpoints ---

    async def add_checkpoint(
        self,
        session_id: str,
        turn_index: int,
        label: str,
        strategy: str,
        ref: str,
        diff_summary: str = "",
    ) -> dict[str, Any]:
        cp_id = uuid.uuid4().hex[:10]
        now = time.time()
        await self.conn.execute(
            """
            INSERT INTO checkpoints (id, session_id, turn_index, label, strategy, ref, diff_summary, created_at)
            VALUES (?, ?, ?, ?, ?, ?, ?, ?)
            """,
            (cp_id, session_id, turn_index, label, strategy, ref, diff_summary, now),
        )
        await self.conn.commit()
        return {
            "id": cp_id,
            "session_id": session_id,
            "turn_index": turn_index,
            "label": label,
            "strategy": strategy,
            "ref": ref,
            "diff_summary": diff_summary,
            "created_at": now,
        }

    async def list_checkpoints(self, session_id: str) -> list[dict[str, Any]]:
        cur = await self.conn.execute(
            "SELECT * FROM checkpoints WHERE session_id = ? ORDER BY created_at DESC",
            (session_id,),
        )
        return [dict(r) for r in await cur.fetchall()]

    async def get_checkpoint(self, session_id: str, checkpoint_id: str) -> dict[str, Any] | None:
        cur = await self.conn.execute(
            "SELECT * FROM checkpoints WHERE session_id = ? AND id = ?",
            (session_id, checkpoint_id),
        )
        row = await cur.fetchone()
        return dict(row) if row else None

    # --- Artifacts (Generated PDF / DOCX / Deliverables) ---

    async def add_artifact(
        self,
        session_id: str,
        *,
        turn_index: int = 0,
        path: str,
        filename: str,
        mime_type: str,
        size_bytes: int,
        title: str = "",
        artifact_id: str | None = None,
    ) -> dict[str, Any]:
        aid = artifact_id or uuid.uuid4().hex[:12]
        now = time.time()
        await self.conn.execute(
            """
            INSERT OR REPLACE INTO artifacts
            (id, session_id, turn_index, path, filename, mime_type, size_bytes, title, created_at)
            VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?)
            """,
            (aid, session_id, turn_index, path, filename, mime_type, size_bytes, title or filename, now),
        )
        await self.conn.commit()
        return {
            "id": aid,
            "session_id": session_id,
            "turn_index": turn_index,
            "path": path,
            "filename": filename,
            "mime_type": mime_type,
            "size_bytes": size_bytes,
            "title": title or filename,
            "created_at": now,
        }

    async def list_artifacts(self, session_id: str) -> list[dict[str, Any]]:
        cur = await self.conn.execute(
            "SELECT * FROM artifacts WHERE session_id = ? ORDER BY created_at ASC",
            (session_id,),
        )
        return [dict(r) for r in await cur.fetchall()]

    # --- Usage ---

    async def record_usage(
        self,
        session_id: str,
        turn_index: int,
        model: str,
        prompt_tokens: int,
        completion_tokens: int,
        est_cost: float,
        latency_ms: int,
        ttft_ms: int,
    ) -> None:
        now = time.time()
        await self.conn.execute(
            """
            INSERT INTO usage (session_id, turn_index, model, prompt_tokens, completion_tokens, est_cost, latency_ms, ttft_ms, created_at)
            VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?)
            """,
            (session_id, turn_index, model, prompt_tokens, completion_tokens, est_cost, latency_ms, ttft_ms, now),
        )
        await self.conn.execute(
            """
            UPDATE sessions
            SET total_prompt_tokens = total_prompt_tokens + ?,
                total_completion_tokens = total_completion_tokens + ?,
                est_cost = est_cost + ?,
                updated_at = ?
            WHERE id = ?
            """,
            (prompt_tokens, completion_tokens, est_cost, now, session_id),
        )
        await self.conn.commit()

    # --- Sequenced Events (for WebSocket Replay) ---

    async def _next_seq_unlocked(self, session_id: str) -> int:
        if session_id not in self._seq_counters:
            cur = await self.conn.execute(
                "SELECT COALESCE(MAX(seq), 0) AS max_seq FROM events WHERE session_id = ?",
                (session_id,),
            )
            row = await cur.fetchone()
            self._seq_counters[session_id] = int(row["max_seq"]) if row else 0
        self._seq_counters[session_id] += 1
        return self._seq_counters[session_id]

    async def next_ephemeral_seq(self, session_id: str) -> int:
        """Allocates the next sequence number in memory without touching SQLite (zero fsync for live tokens)."""
        async with self._seq_lock:
            return await self._next_seq_unlocked(session_id)

    async def append_event(self, session_id: str, event_type: str, payload: dict[str, Any]) -> int:
        async with self._seq_lock:
            seq = await self._next_seq_unlocked(session_id)
            await self.conn.execute(
                "INSERT INTO events (session_id, seq, event_type, payload_json, created_at) VALUES (?, ?, ?, ?, ?)",
                (session_id, seq, event_type, json.dumps(payload), time.time()),
            )
            await self.conn.commit()
            return seq

    async def get_latest_seq(self, session_id: str) -> int:
        async with self._seq_lock:
            mem_seq = self._seq_counters.get(session_id, 0)
            cur = await self.conn.execute(
                "SELECT COALESCE(MAX(seq), 0) AS max_seq FROM events WHERE session_id = ?",
                (session_id,),
            )
            row = await cur.fetchone()
            db_seq = int(row["max_seq"]) if row else 0
            latest = max(mem_seq, db_seq)
            if latest > 0:
                self._seq_counters[session_id] = latest
            return latest

    async def get_events_after(self, session_id: str, after_seq: int) -> list[dict[str, Any]]:
        cur = await self.conn.execute(
            "SELECT seq, event_type, payload_json, created_at FROM events WHERE session_id = ? AND seq > ? ORDER BY seq ASC",
            (session_id, after_seq),
        )
        rows = await cur.fetchall()
        out = []
        for r in rows:
            payload = json.loads(r["payload_json"])
            out.append({"seq": r["seq"], "session_id": session_id, "type": r["event_type"], **payload})
        return out

    # --- Audit Log ---

    async def audit(
        self,
        actor: str,
        action: str,
        target: str,
        decision: str,
        detail: str = "",
        session_id: str | None = None,
    ) -> None:
        await self.conn.execute(
            """
            INSERT INTO audit_log (session_id, actor, action, target, decision, detail, created_at)
            VALUES (?, ?, ?, ?, ?, ?, ?)
            """,
            (session_id, actor, action, target, decision, detail[:2000], time.time()),
        )
        await self.conn.commit()
