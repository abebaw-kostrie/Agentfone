# -*- coding: utf-8 -*-
"""Context-mode SQLite FTS5 local output store for large shell/tool logs with on-demand search."""

from __future__ import annotations

import re
import sqlite3
import threading
import time
import uuid
from dataclasses import dataclass
from pathlib import Path
from typing import Any


_ERROR_LINE_RE = re.compile(
    r"(?i)(?:\b(?:error|exception|traceback|failed|failure|fatal|panic|assertionerror|syntaxerror|typeerror|valueerror|errno)\b|\[exit_code=(?!0\b))"
)
_FTS_TOKEN_RE = re.compile(r"[A-Za-z0-9_]+")


@dataclass(frozen=True)
class StoredOutputRef:
    handle: str
    line_count: int
    char_count: int
    preview: str


class ContextOutputStore:
    """
    Stores verbose tool/shell outputs in a local SQLite + FTS5 table indexed per session,
    returning compact previews + opaque handles to keep active LLM context lean while
    preserving 100% lossless on-demand querying via `search_output`.
    """

    def __init__(self, db_path: Path) -> None:
        self.db_path = db_path
        self._lock = threading.Lock()
        self._fts5_available: bool = True
        self._init_schema()

    def _connect(self) -> sqlite3.Connection:
        self.db_path.parent.mkdir(parents=True, exist_ok=True)
        conn = sqlite3.connect(str(self.db_path), timeout=8.0)
        conn.row_factory = sqlite3.Row
        conn.execute("PRAGMA journal_mode=WAL;")
        conn.execute("PRAGMA synchronous=NORMAL;")
        conn.execute("PRAGMA busy_timeout=8000;")
        return conn

    def _init_schema(self) -> None:
        with self._lock:
            conn = self._connect()
            try:
                conn.execute(
                    """
                    CREATE TABLE IF NOT EXISTS context_outputs (
                        handle TEXT PRIMARY KEY,
                        session_id TEXT NOT NULL,
                        turn_index INTEGER NOT NULL DEFAULT 0,
                        tool_name TEXT NOT NULL,
                        target_hint TEXT NOT NULL DEFAULT '',
                        raw_text TEXT NOT NULL,
                        line_count INTEGER NOT NULL DEFAULT 0,
                        char_count INTEGER NOT NULL DEFAULT 0,
                        created_at REAL NOT NULL
                    )
                    """
                )
                conn.execute(
                    "CREATE INDEX IF NOT EXISTS idx_context_outputs_session ON context_outputs(session_id, created_at)"
                )
                try:
                    conn.execute(
                        """
                        CREATE VIRTUAL TABLE IF NOT EXISTS context_outputs_fts
                        USING fts5(handle UNINDEXED, session_id UNINDEXED, tool_name, target_hint, raw_text)
                        """
                    )
                    self._fts5_available = True
                except sqlite3.OperationalError:
                    self._fts5_available = False
                conn.commit()
            finally:
                conn.close()

    @staticmethod
    def _build_compact_preview(
        handle: str,
        tool_name: str,
        target_hint: str,
        raw_text: str,
        *,
        preview_budget: int = 420,
    ) -> str:
        lines = raw_text.splitlines()
        line_count = len(lines)
        char_count = len(raw_text)
        target_part = f" ({target_hint[:60]})" if target_hint else ""
        header = f"[Stored {tool_name}{target_part} -> {handle} | {line_count} lines, {char_count:,} chars]"

        head_lines: list[str] = []
        for idx, ln in enumerate(lines[:3], start=1):
            s = ln.strip()
            if s:
                head_lines.append(f"L{idx}: {s[:110]}")

        err_lines: list[str] = []
        seen_idx: set[int] = set(range(1, min(4, line_count + 1)))
        for idx, ln in enumerate(lines, start=1):
            if idx in seen_idx:
                continue
            if _ERROR_LINE_RE.search(ln):
                s = ln.strip()
                if s:
                    err_lines.append(f"L{idx}: {s[:120]}")
                    seen_idx.add(idx)
                    if len(err_lines) >= 3:
                        break

        tail_lines: list[str] = []
        for idx in range(max(1, line_count - 1), line_count + 1):
            if idx in seen_idx:
                continue
            s = lines[idx - 1].strip()
            if s:
                tail_lines.append(f"L{idx}: {s[:110]}")

        body_parts: list[str] = []
        if head_lines:
            body_parts.append("\n".join(head_lines))
        if err_lines:
            body_parts.append("Key lines:\n" + "\n".join(err_lines))
        if tail_lines:
            body_parts.append("Tail:\n" + "\n".join(tail_lines))

        body = "\n".join(body_parts)
        if len(body) > preview_budget:
            body = body[:preview_budget].rstrip() + "..."

        footer = f"[Use search_output(handle='{handle}', query='...') or line_start/line_end to inspect details.]"
        if body:
            return f"{header}\n{body}\n{footer}"
        return f"{header}\n{footer}"

    def store(
        self,
        *,
        session_id: str,
        turn_index: int,
        tool_name: str,
        raw_text: str,
        target_hint: str = "",
        preview_budget: int = 420,
    ) -> StoredOutputRef:
        handle = f"out_{uuid.uuid4().hex[:6]}"
        lines = raw_text.splitlines()
        line_count = len(lines)
        char_count = len(raw_text)
        now = time.time()
        clean_target = (target_hint or "").strip()[:160]

        with self._lock:
            conn = self._connect()
            try:
                conn.execute(
                    """
                    INSERT INTO context_outputs
                    (handle, session_id, turn_index, tool_name, target_hint, raw_text, line_count, char_count, created_at)
                    VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?)
                    """,
                    (handle, session_id, int(turn_index), tool_name, clean_target, raw_text, line_count, char_count, now),
                )
                if self._fts5_available:
                    try:
                        conn.execute(
                            """
                            INSERT INTO context_outputs_fts (handle, session_id, tool_name, target_hint, raw_text)
                            VALUES (?, ?, ?, ?, ?)
                            """,
                            (handle, session_id, tool_name, clean_target, raw_text),
                        )
                    except sqlite3.OperationalError:
                        self._fts5_available = False
                conn.commit()
            finally:
                conn.close()

        preview = self._build_compact_preview(
            handle,
            tool_name,
            clean_target,
            raw_text,
            preview_budget=preview_budget,
        )
        return StoredOutputRef(
            handle=handle,
            line_count=line_count,
            char_count=char_count,
            preview=preview,
        )

    @staticmethod
    def _format_line_slice(raw_text: str, start_line: int, end_line: int, max_chars: int) -> str:
        lines = raw_text.splitlines()
        total = len(lines)
        if total == 0:
            return "(empty output)"
        s = max(1, int(start_line))
        e = min(total, int(end_line))
        if s > total:
            return f"(line_start={s} exceeds total lines={total})"
        out_lines: list[str] = []
        used = 0
        for i in range(s, e + 1):
            row = f"{i}: {lines[i - 1]}"
            if used + len(row) + 1 > max_chars and out_lines:
                out_lines.append(f"... [capped at {max_chars:,} chars; request narrower line_start/line_end]")
                break
            out_lines.append(row)
            used += len(row) + 1
        return "\n".join(out_lines)

    @staticmethod
    def _extract_matching_lines(
        raw_text: str,
        query: str,
        *,
        use_regex: bool = False,
        context_lines: int = 2,
        max_matches: int = 16,
        max_chars: int = 2400,
    ) -> tuple[str, int]:
        lines = raw_text.splitlines()
        total = len(lines)
        if not lines:
            return "(empty output)", 0

        matcher: re.Pattern[str] | None = None
        if use_regex:
            try:
                matcher = re.compile(query, re.I)
            except re.error:
                matcher = None
        q_low = query.lower()
        q_tokens = [tok.lower() for tok in _FTS_TOKEN_RE.findall(query) if len(tok) >= 2]

        hit_indices: list[int] = []
        for idx, ln in enumerate(lines):
            matched = False
            if matcher is not None:
                matched = bool(matcher.search(ln))
            else:
                low = ln.lower()
                if q_low in low:
                    matched = True
                elif len(q_tokens) >= 2 and all(t in low for t in q_tokens):
                    matched = True
            if matched:
                hit_indices.append(idx)
                if len(hit_indices) >= max_matches:
                    break

        if not hit_indices:
            return "", 0

        # Merge overlapping line windows around hits
        windows: list[tuple[int, int]] = []
        ctx = max(0, min(int(context_lines), 6))
        for idx in hit_indices:
            w_start = max(0, idx - ctx)
            w_end = min(total - 1, idx + ctx)
            if windows and w_start <= windows[-1][1] + 1:
                windows[-1] = (windows[-1][0], max(windows[-1][1], w_end))
            else:
                windows.append((w_start, w_end))

        hit_set = set(hit_indices)
        rendered: list[str] = []
        used = 0
        for w_i, (ws, we) in enumerate(windows):
            if w_i > 0:
                rendered.append("---")
            for i in range(ws, we + 1):
                mark = ">" if i in hit_set else " "
                row = f"{mark}{i + 1}: {lines[i]}"
                if used + len(row) + 1 > max_chars and rendered:
                    rendered.append(f"... [capped at {max_chars:,} chars; narrow query or use line_start/line_end]")
                    return "\n".join(rendered), len(hit_indices)
                rendered.append(row)
                used += len(row) + 1
        return "\n".join(rendered), len(hit_indices)

    def search(
        self,
        *,
        session_id: str,
        handle: str | None = None,
        query: str | None = None,
        use_regex: bool = False,
        line_start: int | None = None,
        line_end: int | None = None,
        context_lines: int = 2,
        max_matches: int = 16,
        max_chars: int = 2400,
    ) -> str:
        clean_handle = (handle or "").strip()
        clean_query = (query or "").strip()

        with self._lock:
            conn = self._connect()
            try:
                if clean_handle:
                    row = conn.execute(
                        """
                        SELECT handle, tool_name, target_hint, raw_text, line_count, char_count
                        FROM context_outputs
                        WHERE session_id = ? AND handle = ?
                        """,
                        (session_id, clean_handle),
                    ).fetchone()
                    if not row:
                        return f"Error: stored output handle '{clean_handle}' not found in this session."
                    raw_text = str(row["raw_text"])
                    header = f"{row['handle']} ({row['tool_name']} | {row['line_count']} lines, {row['char_count']:,} chars)"
                    if line_start is not None or line_end is not None:
                        s = int(line_start or 1)
                        e = int(line_end or (s + 79))
                        body = self._format_line_slice(raw_text, s, e, max_chars=max_chars)
                        return f"{header} [lines {s}-{min(int(row['line_count']), e)}]\n{body}"
                    if clean_query:
                        body, hits = self._extract_matching_lines(
                            raw_text,
                            clean_query,
                            use_regex=use_regex,
                            context_lines=context_lines,
                            max_matches=max_matches,
                            max_chars=max_chars,
                        )
                        if hits == 0:
                            return f"{header}: no lines matched query '{clean_query}'."
                        return f"{header} ({hits} match(es) for '{clean_query}'):\n{body}"
                    # Default slice when only handle is given
                    body = self._format_line_slice(raw_text, 1, 60, max_chars=max_chars)
                    return f"{header} [lines 1-{min(int(row['line_count']), 60)}]\n{body}"

                # No handle specified: either list stored handles or FTS5 search across session
                if not clean_query:
                    rows = conn.execute(
                        """
                        SELECT handle, turn_index, tool_name, target_hint, line_count, char_count
                        FROM context_outputs
                        WHERE session_id = ?
                        ORDER BY created_at DESC
                        LIMIT 15
                        """,
                        (session_id,),
                    ).fetchall()
                    if not rows:
                        return "No stored outputs in this session yet."
                    lines = ["Stored session outputs (newest first):"]
                    for r in rows:
                        tgt = f" | {r['target_hint'][:50]}" if r["target_hint"] else ""
                        lines.append(
                            f"- {r['handle']} (turn {r['turn_index']}, {r['tool_name']}{tgt}): "
                            f"{r['line_count']} lines, {r['char_count']:,} chars"
                        )
                    return "\n".join(lines)

                candidate_rows: list[sqlite3.Row] = []
                if self._fts5_available and not use_regex:
                    tokens = _FTS_TOKEN_RE.findall(clean_query)
                    if tokens:
                        fts_expr = " AND ".join(f'"{t}"' for t in tokens[:8])
                        try:
                            fts_hits = conn.execute(
                                """
                                SELECT c.handle, c.tool_name, c.target_hint, c.raw_text, c.line_count, c.char_count
                                FROM context_outputs_fts f
                                JOIN context_outputs c ON c.handle = f.handle
                                WHERE f.session_id = ? AND context_outputs_fts MATCH ?
                                ORDER BY c.created_at DESC
                                LIMIT 8
                                """,
                                (session_id, fts_expr),
                            ).fetchall()
                            candidate_rows = list(fts_hits)
                        except sqlite3.OperationalError:
                            candidate_rows = []

                if not candidate_rows:
                    candidate_rows = list(
                        conn.execute(
                            """
                            SELECT handle, tool_name, target_hint, raw_text, line_count, char_count
                            FROM context_outputs
                            WHERE session_id = ?
                            ORDER BY created_at DESC
                            LIMIT 12
                            """,
                            (session_id,),
                        ).fetchall()
                    )

                sections: list[str] = []
                remaining_budget = max_chars
                for r in candidate_rows:
                    if remaining_budget < 220:
                        break
                    body, hits = self._extract_matching_lines(
                        str(r["raw_text"]),
                        clean_query,
                        use_regex=use_regex,
                        context_lines=context_lines,
                        max_matches=min(max_matches, 6),
                        max_chars=min(remaining_budget, 900),
                    )
                    if hits > 0:
                        sec = f"=== {r['handle']} ({r['tool_name']} | {hits} hit(s)) ===\n{body}"
                        sections.append(sec)
                        remaining_budget -= len(sec) + 2
                if not sections:
                    return f"No stored outputs matched query '{clean_query}'."
                return "\n\n".join(sections)
            finally:
                conn.close()

    def clear_session(self, session_id: str) -> None:
        with self._lock:
            conn = self._connect()
            try:
                conn.execute("DELETE FROM context_outputs WHERE session_id = ?", (session_id,))
                if self._fts5_available:
                    try:
                        conn.execute("DELETE FROM context_outputs_fts WHERE session_id = ?", (session_id,))
                    except sqlite3.OperationalError:
                        pass
                conn.commit()
            finally:
                conn.close()

    def stats(self, session_id: str | None = None) -> dict[str, int]:
        with self._lock:
            conn = self._connect()
            try:
                if session_id:
                    row = conn.execute(
                        "SELECT COUNT(*) AS cnt, COALESCE(SUM(char_count), 0) AS chars FROM context_outputs WHERE session_id = ?",
                        (session_id,),
                    ).fetchone()
                else:
                    row = conn.execute(
                        "SELECT COUNT(*) AS cnt, COALESCE(SUM(char_count), 0) AS chars FROM context_outputs"
                    ).fetchone()
                return {
                    "stored_outputs": int(row["cnt"]) if row else 0,
                    "stored_chars": int(row["chars"]) if row else 0,
                }
            except sqlite3.OperationalError:
                return {"stored_outputs": 0, "stored_chars": 0}
            finally:
                conn.close()
