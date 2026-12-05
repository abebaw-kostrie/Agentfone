# -*- coding: utf-8 -*-
"""Zero-dependency SQLite token & tool-call cost auditor for Envo Code (CLI, REST, and /tokens command)."""

from __future__ import annotations

import argparse
import glob
import json
import sqlite3
import sys
from pathlib import Path
from typing import Any


def _est_tok(chars: int) -> int:
    return max(0, int(chars) // 4)


def find_envo_db(explicit_path: str | None = None) -> Path | None:
    if explicit_path:
        p = Path(explicit_path).expanduser()
        if p.is_file():
            return p
    candidates = [
        Path(".envo/envo.db"),
        Path("../.envo/envo.db"),
        Path("../projects/.envo/envo.db"),
    ]
    for c in candidates:
        if c.is_file():
            return c.resolve()
    for pattern in ("**/.envo/envo.db", "../**/.envo/envo.db"):
        hits = glob.glob(pattern, recursive=True)
        if hits:
            return Path(hits[0]).resolve()
    return None


def compute_token_audit(
    db_path: Path,
    *,
    session_id: str | None = None,
    all_sessions: bool = False,
    recent_usage_limit: int = 400,
) -> dict[str, Any]:
    """Inspects envo.db and returns a complete breakdown of token spend, cache hits, turns, tools, and history bloat."""
    conn = sqlite3.connect(str(db_path))
    conn.row_factory = sqlite3.Row
    try:
        # 1. Sessions overview
        sess_rows = conn.execute(
            "SELECT id, title, model, total_prompt_tokens, total_completion_tokens, est_cost, updated_at "
            "FROM sessions ORDER BY updated_at DESC LIMIT 12"
        ).fetchall()
        sessions = [dict(r) for r in sess_rows]

        target_sid = None if all_sessions else session_id
        if not all_sessions and not target_sid and sessions:
            target_sid = str(sessions[0]["id"])

        # 2. Usage events (contains cached_tokens, latency_ms, ttft_ms, context_tier, effective_max_tokens)
        if target_sid:
            ev_rows = conn.execute(
                "SELECT id, session_id, payload_json, created_at FROM events "
                "WHERE event_type = 'usage' AND session_id = ? ORDER BY id DESC LIMIT ?",
                (target_sid, recent_usage_limit),
            ).fetchall()
        else:
            ev_rows = conn.execute(
                "SELECT id, session_id, payload_json, created_at FROM events "
                "WHERE event_type = 'usage' ORDER BY id DESC LIMIT ?",
                (recent_usage_limit,),
            ).fetchall()

        # Also map usage table rows so we have turn_index for each call
        if target_sid:
            u_rows = conn.execute(
                "SELECT id, session_id, turn_index, model, prompt_tokens, completion_tokens, est_cost, latency_ms, ttft_ms "
                "FROM usage WHERE session_id = ? ORDER BY id ASC",
                (target_sid,),
            ).fetchall()
        else:
            u_rows = conn.execute(
                "SELECT id, session_id, turn_index, model, prompt_tokens, completion_tokens, est_cost, latency_ms, ttft_ms "
                "FROM usage ORDER BY id DESC LIMIT ?",
                (recent_usage_limit,),
            ).fetchall()

        parsed_events: list[dict[str, Any]] = []
        for r in reversed(ev_rows):
            try:
                p = json.loads(r["payload_json"] or "{}")
            except Exception:
                continue
            p["_event_id"] = int(r["id"])
            p["_session_id"] = str(r["session_id"])
            parsed_events.append(p)

        total_calls = len(parsed_events)
        sum_prompt = sum(int(e.get("prompt_tokens") or 0) for e in parsed_events)
        sum_cached = sum(int(e.get("cached_tokens") or 0) for e in parsed_events)
        sum_uncached = max(0, sum_prompt - sum_cached)
        sum_completion = sum(int(e.get("completion_tokens") or 0) for e in parsed_events)
        sum_reasoning = sum(int(e.get("reasoning_tokens") or 0) for e in parsed_events)
        sum_cost = sum(float(e.get("est_cost") or 0.0) for e in parsed_events)
        cache_hit_pct = round((sum_cached / sum_prompt) * 100.0, 1) if sum_prompt > 0 else 0.0
        reasoning_share_pct = round((sum_reasoning / sum_completion) * 100.0, 1) if sum_completion > 0 else 0.0

        models_used: dict[str, int] = {}
        savings_totals: dict[str, int] = {}
        for e in parsed_events:
            m = str(e.get("model") or "unknown")
            models_used[m] = models_used.get(m, 0) + 1
            saved_map = e.get("tokens_saved")
            if isinstance(saved_map, dict):
                for sk, sv in saved_map.items():
                    if isinstance(sv, (int, float)) and sv > 0:
                        savings_totals[str(sk)] = savings_totals.get(str(sk), 0) + int(sv)

        def _fmt_call(e: dict[str, Any]) -> dict[str, Any]:
            pt = int(e.get("prompt_tokens") or 0)
            ct = int(e.get("completion_tokens") or 0)
            ca = int(e.get("cached_tokens") or 0)
            rt = int(e.get("reasoning_tokens") or 0)
            inc_r = str(e.get("incomplete_reason") or "")
            c_pct = round((ca / pt) * 100.0, 1) if pt > 0 else 0.0
            flags: list[str] = []
            if pt >= 8000 and c_pct < 50.0:
                flags.append("CACHE_MISS")
            if ct >= 2500 or int(e.get("ttft_ms") or 0) >= 25000:
                flags.append("REASONING_SPIKE")
            if float(e.get("context_percent") or 0.0) >= 92.0:
                flags.append("CONTEXT_WALL")
            if inc_r:
                flags.append(f"TRUNCATED:{inc_r}")
            return {
                "event_id": e["_event_id"],
                "model": str(e.get("model") or ""),
                "prompt_tokens": pt,
                "cached_tokens": ca,
                "cache_hit_pct": c_pct,
                "completion_tokens": ct,
                "reasoning_tokens": rt,
                "incomplete_reason": inc_r,
                "est_cost": round(float(e.get("est_cost") or 0.0), 6),
                "ttft_ms": int(e.get("ttft_ms") or 0),
                "latency_ms": int(e.get("latency_ms") or 0),
                "tier": str(e.get("context_tier") or ""),
                "effective_max": int(e.get("effective_max_tokens") or 0),
                "flags": flags,
            }

        top_calls = [_fmt_call(e) for e in sorted(parsed_events, key=lambda x: float(x.get("est_cost") or 0.0), reverse=True)[:8]]
        recent_calls = [_fmt_call(e) for e in parsed_events[-8:]]

        # 3. Per-turn breakdown (from usage table)
        by_turn_map: dict[int, dict[str, Any]] = {}
        for r in u_rows:
            t_idx = int(r["turn_index"] or 0)
            slot = by_turn_map.setdefault(
                t_idx,
                {
                    "turn_index": t_idx,
                    "calls": 0,
                    "prompt_tokens": 0,
                    "completion_tokens": 0,
                    "est_cost": 0.0,
                    "max_ttft_ms": 0,
                },
            )
            slot["calls"] += 1
            slot["prompt_tokens"] += int(r["prompt_tokens"] or 0)
            slot["completion_tokens"] += int(r["completion_tokens"] or 0)
            slot["est_cost"] += float(r["est_cost"] or 0.0)
            slot["max_ttft_ms"] = max(slot["max_ttft_ms"], int(r["ttft_ms"] or 0))
        by_turn = [
            {**v, "est_cost": round(v["est_cost"], 6)}
            for _, v in sorted(by_turn_map.items(), key=lambda kv: kv[0])
        ]

        # 4. Tool-call token audit (BOTH args written by LLM AND output returned to LLM!)
        if target_sid:
            tc_rows = conn.execute(
                "SELECT turn_index, name, status, length(args_json) AS a_len, length(output) AS o_len, duration_ms "
                "FROM tool_calls WHERE session_id = ?",
                (target_sid,),
            ).fetchall()
        else:
            tc_rows = conn.execute(
                "SELECT turn_index, name, status, length(args_json) AS a_len, length(output) AS o_len, duration_ms "
                "FROM tool_calls"
            ).fetchall()

        tool_agg: dict[str, dict[str, Any]] = {}
        for r in tc_rows:
            name = str(r["name"] or "unknown")
            a_len = int(r["a_len"] or 0)
            o_len = int(r["o_len"] or 0)
            slot = tool_agg.setdefault(
                name,
                {
                    "name": name,
                    "calls": 0,
                    "errors": 0,
                    "args_chars": 0,
                    "output_chars": 0,
                    "total_duration_ms": 0,
                },
            )
            slot["calls"] += 1
            if str(r["status"] or "") != "ok":
                slot["errors"] += 1
            slot["args_chars"] += a_len
            slot["output_chars"] += o_len
            slot["total_duration_ms"] += int(r["duration_ms"] or 0)

        by_tool: list[dict[str, Any]] = []
        for slot in tool_agg.values():
            a_tok = _est_tok(slot["args_chars"])
            o_tok = _est_tok(slot["output_chars"])
            by_tool.append(
                {
                    **slot,
                    "args_est_tokens": a_tok,
                    "output_est_tokens": o_tok,
                    "total_est_tokens": a_tok + o_tok,
                    "avg_output_chars": int(slot["output_chars"] / max(1, slot["calls"])),
                }
            )
        by_tool.sort(key=lambda x: x["total_est_tokens"], reverse=True)

        # 5. Stored message history composition (reveals hidden bloat in assistant tool_call args vs tool outputs!)
        hist_chars = {
            "user_text": 0,
            "assistant_text": 0,
            "assistant_tool_call_args": 0,
            "tool_outputs": 0,
        }
        if target_sid:
            msg_rows = conn.execute(
                "SELECT role, length(content) AS c_len, length(COALESCE(tool_calls_json, '')) AS tc_len "
                "FROM messages WHERE session_id = ?",
                (target_sid,),
            ).fetchall()
        else:
            msg_rows = conn.execute(
                "SELECT role, length(content) AS c_len, length(COALESCE(tool_calls_json, '')) AS tc_len "
                "FROM messages"
            ).fetchall()
        for r in msg_rows:
            role = str(r["role"] or "")
            c_len = int(r["c_len"] or 0)
            tc_len = int(r["tc_len"] or 0)
            if role == "user":
                hist_chars["user_text"] += c_len
            elif role == "assistant":
                hist_chars["assistant_text"] += c_len
                hist_chars["assistant_tool_call_args"] += tc_len
            elif role == "tool":
                hist_chars["tool_outputs"] += c_len

        total_hist_chars = max(1, sum(hist_chars.values()))
        history_composition = {
            k: {
                "chars": v,
                "est_tokens": _est_tok(v),
                "pct": round((v / total_hist_chars) * 100.0, 1),
            }
            for k, v in hist_chars.items()
        }

        # 6. Context-mode SQLite FTS5 output store stats (if initialized)
        context_mode_stats = {"stored_outputs": 0, "stored_chars": 0, "est_tokens_offloaded": 0}
        try:
            if target_sid:
                cm_row = conn.execute(
                    "SELECT COUNT(*) AS cnt, COALESCE(SUM(char_count), 0) AS chars FROM context_outputs WHERE session_id = ?",
                    (target_sid,),
                ).fetchone()
            else:
                cm_row = conn.execute(
                    "SELECT COUNT(*) AS cnt, COALESCE(SUM(char_count), 0) AS chars FROM context_outputs"
                ).fetchone()
            if cm_row is not None:
                c_chars = int(cm_row["chars"] or 0)
                context_mode_stats = {
                    "stored_outputs": int(cm_row["cnt"] or 0),
                    "stored_chars": c_chars,
                    "est_tokens_offloaded": _est_tok(c_chars),
                }
        except sqlite3.OperationalError:
            pass

        return {
            "db_path": str(db_path),
            "session_id": target_sid or "",
            "summary": {
                "calls": total_calls,
                "prompt_tokens": sum_prompt,
                "cached_tokens": sum_cached,
                "uncached_prompt_tokens": sum_uncached,
                "cache_hit_pct": cache_hit_pct,
                "completion_tokens": sum_completion,
                "reasoning_tokens": sum_reasoning,
                "reasoning_share_pct": reasoning_share_pct,
                "est_cost": round(sum_cost, 6),
                "models": models_used,
                "tokens_saved": savings_totals,
                "context_mode": context_mode_stats,
            },
            "sessions": sessions,
            "by_turn": by_turn,
            "by_tool": by_tool,
            "history_composition": history_composition,
            "top_expensive_calls": top_calls,
            "recent_calls": recent_calls,
        }
    finally:
        conn.close()


def format_token_audit_markdown(
    report: dict[str, Any],
    *,
    active_schema_info: dict[str, Any] | None = None,
) -> str:
    s = report["summary"]
    r_toks = int(s.get("reasoning_tokens") or 0)
    r_pct = float(s.get("reasoning_share_pct") or 0.0)
    reasoning_note = f" (Reasoning: `{r_toks:,}` = **{r_pct}%**)" if r_toks > 0 else ""
    lines = [
        "### Token & Tool-Call Audit",
        f"- **API Calls**: `{s['calls']}` | **Est Cost**: `${s['est_cost']:.4f}`",
        (
            f"- **Prompt Tokens**: `{s['prompt_tokens']:,}` "
            f"(Cached: `{s['cached_tokens']:,}` = **{s['cache_hit_pct']}%** | Uncached: `{s['uncached_prompt_tokens']:,}`)"
        ),
        f"- **Completion Tokens**: `{s['completion_tokens']:,}`{reasoning_note}",
    ]
    if active_schema_info:
        mode_tag = " [deferred gateway]" if active_schema_info.get("deferred_mode") else ""
        lines.append(
            f"- **Active Tool Schemas**: `{active_schema_info.get('tool_count', 0)}` tools{mode_tag} "
            f"(`~{active_schema_info.get('schema_tokens', 0):,}` tok/call) | "
            f"System Prompt: `~{active_schema_info.get('system_tokens', 0):,}` tok"
        )
    cm = s.get("context_mode") or {}
    if int(cm.get("stored_outputs") or 0) > 0:
        lines.append(
            f"- **Context-Mode FTS5 Store**: `{cm['stored_outputs']}` offloaded output(s) "
            f"(`{cm['stored_chars']:,}` chars / `~{cm['est_tokens_offloaded']:,}` tok kept out of prompt)"
        )
    saved_map = s.get("tokens_saved") or {}
    if saved_map:
        total_saved = sum(int(v) for v in saved_map.values())
        parts_s = ", ".join(f"{k}: `{v:,}`" for k, v in sorted(saved_map.items(), key=lambda kv: -kv[1]))
        lines.append(f"- **Optimizer Savings**: `~{total_saved:,}` tokens saved ({parts_s})")

    hc = report.get("history_composition") or {}
    if hc:
        lines.append("\n**Where Context Tokens Live (Stored History):**")
        for label, key in (
            ("Assistant `tool_calls` args (write/edit payloads)", "assistant_tool_call_args"),
            ("Tool outputs returned to model", "tool_outputs"),
            ("Assistant text replies", "assistant_text"),
            ("User prompts", "user_text"),
        ):
            item = hc.get(key) or {}
            lines.append(f"- {label}: `~{item.get('est_tokens', 0):,}` tok (**{item.get('pct', 0.0)}%**)")

    by_tool = report.get("by_tool") or []
    if by_tool:
        lines.append("\n**Top Tools by Token Impact (`args` + `output`):**")
        for row in by_tool[:10]:
            err_s = f", {row['errors']} err" if row["errors"] else ""
            lines.append(
                f"- `{row['name']}` ({row['calls']}x{err_s}): "
                f"args `~{row['args_est_tokens']:,}` tok + out `~{row['output_est_tokens']:,}` tok "
                f"= **`~{row['total_est_tokens']:,}` tok**"
            )

    by_turn = report.get("by_turn") or []
    if by_turn:
        lines.append("\n**Per-Turn Breakdown:**")
        for t in by_turn[-10:]:
            lines.append(
                f"- Turn {t['turn_index']}: `{t['calls']}` calls | "
                f"in `{t['prompt_tokens']:,}` / out `{t['completion_tokens']:,}` | "
                f"max TTFT `{t['max_ttft_ms']}ms` | `${t['est_cost']:.4f}`"
            )

    top_calls = report.get("top_expensive_calls") or []
    if top_calls:
        lines.append("\n**Most Expensive Calls:**")
        for c in top_calls[:5]:
            flag_s = f" `{' '.join(c['flags'])}`" if c["flags"] else ""
            lines.append(
                f"- #{c['event_id']} (`{c['model']}`): `${c['est_cost']:.4f}` | "
                f"in `{c['prompt_tokens']:,}` ({c['cache_hit_pct']}% cached) | "
                f"out `{c['completion_tokens']:,}` | TTFT `{c['ttft_ms']}ms`{flag_s}"
            )
    return "\n".join(lines)


def format_token_audit_cli(report: dict[str, Any]) -> str:
    s = report["summary"]
    r_toks = int(s.get("reasoning_tokens") or 0)
    r_pct = float(s.get("reasoning_share_pct") or 0.0)
    r_suffix = f"  (Reasoning: {r_toks:,} = {r_pct}%)" if r_toks > 0 else ""
    out = [
        f"DB: {report['db_path']}",
        f"Session: {report['session_id'] or '(all)'}",
        "-" * 72,
        f"Calls: {s['calls']}  |  Est Cost: ${s['est_cost']:.4f}  |  Models: {s['models']}",
        f"Prompt: {s['prompt_tokens']:,}  (Cached: {s['cached_tokens']:,} = {s['cache_hit_pct']}% | Uncached: {s['uncached_prompt_tokens']:,})",
        f"Completion: {s['completion_tokens']:,}{r_suffix}",
    ]
    cm = s.get("context_mode") or {}
    if int(cm.get("stored_outputs") or 0) > 0:
        out.append(
            f"Context-Mode FTS5: {cm['stored_outputs']} stored outputs ({cm['stored_chars']:,} chars / ~{cm['est_tokens_offloaded']:,} tok offloaded)"
        )
    saved_map = s.get("tokens_saved") or {}
    if saved_map:
        total_saved = sum(int(v) for v in saved_map.values())
        parts_s = " | ".join(f"{k}={v:,}" for k, v in sorted(saved_map.items(), key=lambda kv: -kv[1]))
        out.append(f"Optimizer Savings: ~{total_saved:,} tok ({parts_s})")
    out.extend([
        "",
        "=== WHERE CONTEXT TOKENS LIVE (STORED MESSAGES) ===",
    ])
    hc = report.get("history_composition") or {}
    for key in ("assistant_tool_call_args", "tool_outputs", "assistant_text", "user_text"):
        item = hc.get(key) or {}
        out.append(f"  {key:28s}: {item.get('est_tokens', 0):8,} tok ({item.get('pct', 0.0):5.1f}%)")

    out.append("\n=== TOOL CALL TOKEN AUDIT (ARGS + OUTPUT) ===")
    out.append(f"  {'TOOL':22s} {'CALLS':>5s} {'ERR':>4s} {'ARGS_TOK':>10s} {'OUT_TOK':>10s} {'TOTAL_TOK':>10s}")
    for row in (report.get("by_tool") or [])[:15]:
        out.append(
            f"  {row['name']:22s} {row['calls']:5d} {row['errors']:4d} "
            f"{row['args_est_tokens']:10,d} {row['output_est_tokens']:10,d} {row['total_est_tokens']:10,d}"
        )

    out.append("\n=== PER-TURN BREAKDOWN ===")
    out.append(f"  {'TURN':>4s} {'CALLS':>5s} {'PROMPT_TOK':>12s} {'COMP_TOK':>10s} {'MAX_TTFT':>10s} {'EST_COST':>10s}")
    for t in report.get("by_turn") or []:
        out.append(
            f"  {t['turn_index']:4d} {t['calls']:5d} {t['prompt_tokens']:12,d} "
            f"{t['completion_tokens']:10,d} {t['max_ttft_ms']:8d}ms ${t['est_cost']:9.4f}"
        )

    out.append("\n=== LAST 8 CALLS (MOST RECENT) ===")
    for c in report.get("recent_calls") or []:
        flags = " [" + ",".join(c["flags"]) + "]" if c["flags"] else ""
        r_note = f" (reason={c['reasoning_tokens']:,})" if c.get("reasoning_tokens") else ""
        out.append(
            f"  #{c['event_id']:<5d} ${c['est_cost']:.4f} | in={c['prompt_tokens']:6,d} ({c['cache_hit_pct']:4.1f}% cache) "
            f"| out={c['completion_tokens']:5,d}{r_note} | ttft={c['ttft_ms']:6d}ms | tier={c['tier']}{flags}"
        )

    out.append("\n=== TOP 8 MOST EXPENSIVE CALLS ===")
    for c in report.get("top_expensive_calls") or []:
        flags = " [" + ",".join(c["flags"]) + "]" if c["flags"] else ""
        out.append(
            f"  #{c['event_id']:<5d} ${c['est_cost']:.4f} | in={c['prompt_tokens']:6,d} ({c['cache_hit_pct']:4.1f}% cache) "
            f"| out={c['completion_tokens']:5,d} | ttft={c['ttft_ms']:6d}ms | tier={c['tier']}{flags}"
        )

    if report.get("sessions"):
        out.append("\n=== RECENT SESSIONS ===")
        for sess in report["sessions"][:8]:
            title = str(sess.get("title") or "")[:36]
            out.append(
                f"  {str(sess['id'])[:10]}  ${float(sess.get('est_cost') or 0.0):7.4f}  "
                f"in={int(sess.get('total_prompt_tokens') or 0):8,d}  "
                f"out={int(sess.get('total_completion_tokens') or 0):7,d}  {title}"
            )
    return "\n".join(out)


def main() -> int:
    parser = argparse.ArgumentParser(description="Inspect Envo Code token & tool-call usage from envo.db")
    parser.add_argument("--db", default=None, help="Path to envo.db (auto-detected if omitted)")
    parser.add_argument("--session", default=None, help="Specific session ID (defaults to most recent)")
    parser.add_argument("--all", action="store_true", help="Aggregate across ALL sessions instead of just latest")
    parser.add_argument("--json", action="store_true", help="Print raw JSON report")
    args = parser.parse_args()

    db = find_envo_db(args.db)
    if db is None:
        print("Error: could not find .envo/envo.db. Pass --db <path-to-envo.db>.", file=sys.stderr)
        return 1
    report = compute_token_audit(db, session_id=args.session, all_sessions=args.all)
    if args.json:
        print(json.dumps(report, indent=2))
    else:
        print(format_token_audit_cli(report))
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
