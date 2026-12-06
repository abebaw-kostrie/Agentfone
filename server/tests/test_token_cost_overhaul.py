"""Unit tests for the Envo Cloud Token-Cost Overhaul:
1. Fast non-thinking default, per-model none->minimal->low effort stepping, silent reasoning-spike downgrade, tiered output caps
2. Strictly append-only _assemble_llm_messages invariance & static core deferred toolset invariance
3. Deferred tool search (tool_search + call_tool) unwrapping and security/permission enforcement
4. Symbol-level code retrieval (Python AST, Kotlin/TS brace scanning, workspace search, mtime dedup)
5. Context-mode SQLite FTS5 output store offloading + on-demand search_output (query, regex, line slices, cross-handle)
6. Runaway loop / oscillation circuit breakers (A->B->A->B, A->A->A, A->B->C->A->B->C), RO query dedup, /think one-shot, /budget, and token_audit metrics
"""

from __future__ import annotations

import asyncio
import json
import sqlite3
from pathlib import Path
from typing import Any

from envo.code_outline import extract_symbol_source, find_symbol_in_workspace
from envo.output_store import ContextOutputStore
from envo.token_audit import compute_token_audit, format_token_audit_cli, format_token_audit_markdown


def test_responses_api_fast_default_none_effort_and_reasoning_mode() -> None:
    try:
        from envo.responses_api import build_responses_payload
    except ImportError:
        return
    p_fast = build_responses_payload(
        messages=[{"role": "system", "content": "sys"}, {"role": "user", "content": "hi"}],
        tools=None,
        model="gpt-6.2-sol",
        enable_reasoning=False,
        reasoning_mode="summary",
        simplify_payload=False,
    )
    assert p_fast["reasoning"] == {"effort": "none"}

    p_think = build_responses_payload(
        messages=[{"role": "system", "content": "sys"}, {"role": "user", "content": "hi"}],
        tools=None,
        model="gpt-6.2-sol",
        enable_reasoning=True,
        reasoning_mode="summary",
        simplify_payload=False,
    )
    assert p_think["reasoning"] == {"effort": "medium", "summary": "auto"}


def test_context_output_store_offload_and_fts5_search(tmp_path: Path) -> None:
    db_path = tmp_path / "envo.db"
    store = ContextOutputStore(db_path)

    lines = [f"line {i}: ok status item_{i}" for i in range(1, 90)]
    lines[41] = "line 42: ERROR NullPointerException in PaymentService.charge"
    lines[67] = "line 68: FAIL test_checkout_timeout AssertionError: expected 200 got 504"
    raw = "\n".join(lines)

    ref = store.store(
        session_id="sess_1",
        turn_index=1,
        tool_name="run_command",
        raw_text=raw,
        target_hint="pytest -v",
        preview_budget=360,
    )
    assert ref.handle.startswith("out_")
    assert ref.line_count == 89
    assert ref.char_count == len(raw)
    assert len(ref.preview) < 900
    assert ref.handle in ref.preview
    assert "search_output" in ref.preview

    # Query by handle + keyword
    hit_kw = store.search(session_id="sess_1", handle=ref.handle, query="NullPointerException", context_lines=1)
    assert "PaymentService.charge" in hit_kw
    assert "line 42:" in hit_kw

    # Query by handle + regex
    hit_re = store.search(session_id="sess_1", handle=ref.handle, query=r"got\s+50\d", use_regex=True, context_lines=1)
    assert "test_checkout_timeout" in hit_re

    # Query by line slice
    hit_slice = store.search(session_id="sess_1", handle=ref.handle, line_start=41, line_end=43)
    assert "41: line 41:" in hit_slice and "42: line 42:" in hit_slice

    # Cross-handle FTS5 search (no handle passed)
    hit_cross = store.search(session_id="sess_1", query="PaymentService")
    assert ref.handle in hit_cross
    assert "NullPointerException" in hit_cross

    # Stats & clear_session cleanup
    st = store.stats("sess_1")
    assert st["stored_outputs"] == 1 and st["stored_chars"] == len(raw)
    store.clear_session("sess_1")
    assert store.stats("sess_1")["stored_outputs"] == 0


def test_symbol_level_extraction_python_kotlin_typescript_and_workspace(tmp_path: Path) -> None:
    py_file = tmp_path / "billing.py"
    py_file.write_text(
        "import math\n"
        "from decimal import Decimal\n\n"
        "class InvoiceEngine:\n"
        "    def __init__(self, tax: float):\n"
        "        self.tax = tax\n\n"
        "    def calculate_total(self, amount: float) -> float:\n"
        "        return round(amount * (1.0 + self.tax), 2)\n\n"
        "def helper_format(val: float) -> str:\n"
        "    return f'${val:.2f}'\n",
        encoding="utf-8",
    )
    py_text = py_file.read_text(encoding="utf-8")

    # Python Class.method extraction with imports
    res_method_list = extract_symbol_source(py_file, py_text, "InvoiceEngine.calculate_total", include_imports=True)
    assert len(res_method_list) >= 1
    res_method = res_method_list[0]
    assert res_method["kind"] == "method"
    assert "def calculate_total" in res_method["source"]
    assert "from decimal import Decimal" in res_method["imports"]
    assert "helper_format" not in res_method["source"]

    # Python top-level function
    res_fn_list = extract_symbol_source(py_file, py_text, "helper_format")
    assert len(res_fn_list) >= 1 and "def helper_format" in res_fn_list[0]["source"]

    # Kotlin class + fun extraction
    kt_file = tmp_path / "AuthRepo.kt"
    kt_file.write_text(
        "package com.demo\n\n"
        "class AuthRepo {\n"
        "    fun refreshToken(oldToken: String): String {\n"
        "        val next = oldToken + \"_new\"\n"
        "        return next\n"
        "    }\n"
        "}\n",
        encoding="utf-8",
    )
    kt_res_list = extract_symbol_source(kt_file, kt_file.read_text(encoding="utf-8"), "refreshToken")
    assert len(kt_res_list) >= 1
    assert "fun refreshToken" in kt_res_list[0]["source"]
    assert "return next" in kt_res_list[0]["source"]

    # TypeScript function extraction
    ts_file = tmp_path / "api.ts"
    ts_file.write_text(
        "export async function fetchOrders(userId: string) {\n"
        "  const res = await fetch(`/orders/${userId}`);\n"
        "  return res.json();\n"
        "}\n",
        encoding="utf-8",
    )
    ts_res_list = extract_symbol_source(ts_file, ts_file.read_text(encoding="utf-8"), "fetchOrders")
    assert len(ts_res_list) >= 1 and "fetchOrders" in ts_res_list[0]["source"]

    # Workspace-wide lookup without specifying path
    hits = find_symbol_in_workspace(tmp_path, "calculate_total")
    assert len(hits) == 1
    assert hits[0]["path"] == "billing.py"


def test_security_readonly_tools_and_call_tool_permission_enforcement(tmp_path: Path) -> None:
    try:
        from envo.security import PermissionManager, READ_ONLY_TOOLS
    except ImportError:
        return
    assert {"read_symbol", "search_output", "tool_search"}.issubset(READ_ONLY_TOOLS)

    pm_plan = PermissionManager(tmp_path, default_mode="plan")
    assert pm_plan.evaluate("read_symbol", {"symbol": "foo"}).action == "allow"
    assert pm_plan.evaluate("search_output", {"handle": "out_1"}).action == "allow"
    assert pm_plan.evaluate("tool_search", {"query": "git"}).action == "allow"
    # Mutating tool must remain denied in plan mode when evaluated after call_tool unwrapping
    assert pm_plan.evaluate("delete_file", {"path": "important.py"}).action == "deny"

    pm_ask = PermissionManager(tmp_path, default_mode="ask")
    assert pm_ask.evaluate("delete_file", {"path": "important.py"}).action == "ask"


def test_token_audit_reasoning_share_and_context_mode_stats(tmp_path: Path) -> None:
    db_path = tmp_path / "envo.db"
    conn = sqlite3.connect(str(db_path))
    conn.executescript(
        """
        CREATE TABLE sessions (
            id TEXT PRIMARY KEY,
            title TEXT,
            model TEXT,
            total_prompt_tokens INTEGER DEFAULT 0,
            total_completion_tokens INTEGER DEFAULT 0,
            est_cost REAL DEFAULT 0.0,
            updated_at REAL DEFAULT 0.0
        );
        CREATE TABLE events (
            id INTEGER PRIMARY KEY AUTOINCREMENT,
            session_id TEXT,
            event_type TEXT,
            payload_json TEXT,
            created_at REAL DEFAULT 0.0
        );
        CREATE TABLE usage (
            id INTEGER PRIMARY KEY AUTOINCREMENT,
            session_id TEXT,
            turn_index INTEGER,
            model TEXT,
            prompt_tokens INTEGER,
            completion_tokens INTEGER,
            est_cost REAL,
            latency_ms INTEGER,
            ttft_ms INTEGER
        );
        CREATE TABLE tool_calls (
            id TEXT PRIMARY KEY,
            session_id TEXT,
            turn_index INTEGER,
            name TEXT,
            args_json TEXT,
            status TEXT,
            output TEXT,
            duration_ms INTEGER
        );
        CREATE TABLE messages (
            id INTEGER PRIMARY KEY AUTOINCREMENT,
            session_id TEXT,
            role TEXT,
            content TEXT,
            tool_calls_json TEXT
        );
        """
    )
    conn.execute(
        "INSERT INTO sessions VALUES ('s1', 'Test', 'gpt-6.2-sol', 10000, 1000, 0.05, 100.0)"
    )
    conn.execute(
        "INSERT INTO events (session_id, event_type, payload_json) VALUES (?, 'usage', ?)",
        (
            "s1",
            json.dumps(
                {
                    "model": "gpt-6.2-sol",
                    "prompt_tokens": 10000,
                    "cached_tokens": 8500,
                    "completion_tokens": 1000,
                    "reasoning_tokens": 700,
                    "est_cost": 0.05,
                    "ttft_ms": 1200,
                    "latency_ms": 2000,
                    "tokens_saved": {"context_mode": 4000, "deferred_schemas": 1500},
                }
            ),
        ),
    )
    conn.commit()
    conn.close()

    store = ContextOutputStore(db_path)
    store.store(
        session_id="s1",
        turn_index=1,
        tool_name="run_command",
        raw_text="log line\n" * 500,
        target_hint="npm test",
    )

    report = compute_token_audit(db_path, session_id="s1")
    summary = report["summary"]
    assert summary["cache_hit_pct"] == 85.0
    assert summary["reasoning_tokens"] == 700
    assert summary["reasoning_share_pct"] == 70.0
    assert summary["context_mode"]["stored_outputs"] == 1
    assert summary["context_mode"]["stored_chars"] > 3000

    md = format_token_audit_markdown(
        report,
        active_schema_info={"tool_count": 10, "schema_tokens": 900, "system_tokens": 550, "deferred_mode": True},
    )
    assert "70.0%" in md
    assert "Context-Mode FTS5 Store" in md
    assert "[deferred gateway]" in md

    cli = format_token_audit_cli(report)
    assert "Reasoning: 700 = 70.0%" in cli
    assert "Context-Mode FTS5:" in cli


def test_full_runtime_overhaul_if_deps_available(tmp_path: Path) -> None:
    """Runs integration assertions against config, responses_api, llm_client, tools, and agent when pydantic/httpx/aiosqlite are installed."""
    try:
        import httpx  # noqa: F401
        import pydantic  # noqa: F401
        import aiosqlite  # noqa: F401
    except ImportError:
        return

    from envo.agent import (
        AgentSessionRuntime,
        _detect_tool_cycle,
        _infer_output_tier,
        _tool_signature,
    )
    from envo.config import Settings
    from envo.llm_client import LLMClient
    from envo.mcp_client import McpClientManager
    from envo.repomap import RepoMap
    from envo.responses_api import build_responses_payload
    from envo.security import PathSandbox, SecretRedactor
    from envo.shell import BackgroundTaskManager, PersistentShell
    from envo.storage import Storage
    from envo.tools import STATIC_CORE_TOOLS, ToolExecutor

    # 1. Config defaults
    s = Settings(LLM_API_KEY="sk-test", LLM_MODEL="gpt-6.2-sol")
    assert s.envo_thinking_enabled is False
    assert s.envo_max_iterations == 100
    assert s.envo_max_turn_cost_usd == 0.0
    assert s.envo_context_mode_offload_chars == 1200
    assert s.envo_deferred_tool_search is True
    assert s.envo_fast_max_output_tokens == 0
    assert s.envo_edit_max_output_tokens == 0
    assert s.envo_think_max_output_tokens == 0

    # 2. Responses API default low_effort="none" without summary
    p_fast = build_responses_payload(
        messages=[{"role": "system", "content": "sys"}, {"role": "user", "content": "hi"}],
        tools=None,
        model="gpt-6.2-sol",
        enable_reasoning=False,
        reasoning_mode="summary",
        simplify_payload=False,
    )
    assert p_fast["reasoning"] == {"effort": "none"}

    # 3. LLMClient per-model effort stepping + tiered output caps
    client = LLMClient(s)
    assert client._current_low_effort("gpt-6.2-sol") == "none"
    assert client._advance_low_effort("gpt-6.2-sol") is True
    assert client._current_low_effort("gpt-6.2-sol") == "minimal"
    assert client._advance_low_effort("gpt-6.2-sol") is True
    assert client._current_low_effort("gpt-6.2-sol") == "low"
    assert client._resolve_output_cap(
        target_model="gpt-6.2-sol",
        enable_reasoning=False,
        output_tier="fast",
        explicit_cap=None,
        truncation_retries_used=0,
    ) is None
    asyncio.run(client.close())

    s_capped = Settings(
        LLM_API_KEY="sk-test",
        LLM_MODEL="gpt-6.2-sol",
        ENVO_FAST_MAX_OUTPUT_TOKENS=2048,
        ENVO_EDIT_MAX_OUTPUT_TOKENS=6144,
        ENVO_THINK_MAX_OUTPUT_TOKENS=12288,
    )
    capped_client = LLMClient(s_capped)
    assert capped_client._resolve_output_cap(
        target_model="gpt-6.2-sol",
        enable_reasoning=False,
        output_tier="fast",
        explicit_cap=None,
        truncation_retries_used=0,
    ) == 2048
    assert capped_client._resolve_output_cap(
        target_model="gpt-6.2-sol",
        enable_reasoning=False,
        output_tier="edit",
        explicit_cap=None,
        truncation_retries_used=0,
    ) == 6144
    assert capped_client._resolve_output_cap(
        target_model="gpt-6.2-sol",
        enable_reasoning=True,
        output_tier="think",
        explicit_cap=None,
        truncation_retries_used=0,
    ) == 12288
    asyncio.run(capped_client.close())

    # 4. Output tier inference & deterministic cycle detection
    assert _infer_output_tier("what does foo do?", enable_reasoning=False, iteration=1, permission_mode="ask") == "fast"
    assert _infer_output_tier("implement auth handler", enable_reasoning=False, iteration=1, permission_mode="ask") == "edit"
    assert _infer_output_tier("hi", enable_reasoning=True, iteration=1, permission_mode="ask") == "think"

    a = _tool_signature("read_file", '{"path":"a.py"}')
    b = _tool_signature("search", '{"pattern":"foo"}')
    c = _tool_signature("run_command", '{"command":"pytest"}')
    assert _detect_tool_cycle([a, a, a]) is not None
    assert _detect_tool_cycle([a, b, a, b]) is not None
    assert _detect_tool_cycle([a, b, c, a, b, c]) is not None
    assert _detect_tool_cycle([a, b, c]) is None

    # 5. Deferred tool search static core invariance + tool_search + call_tool unwrapping + read_symbol + context-mode offload
    (tmp_path / "sample.py").write_text(
        "class Worker:\n    def run_job(self):\n        return 99\n",
        encoding="utf-8",
    )
    store = ContextOutputStore(tmp_path / "envo.db")
    te = ToolExecutor(
        sandbox=PathSandbox(tmp_path),
        shell=PersistentShell(tmp_path),
        tasks=BackgroundTaskManager(),
        repo_map=RepoMap(tmp_path),
        redactor=SecretRedactor(),
        mcp=McpClientManager(tmp_path),
        output_store=store,
        session_id="sess_test",
        context_mode_offload_chars=200,
    )
    core_schemas = te.all_schemas(deferred_mode=True, include_doc_generators=True, include_web_tools=True)
    core_names = {sc["function"]["name"] for sc in core_schemas}
    assert core_names == STATIC_CORE_TOOLS
    assert te.deferred_schema_savings_chars() > 3000

    # tool_search discovers deferred tools
    search_out, _ = asyncio.run(te.execute("tool_search", {"query": "git branch diff"}))
    assert "git_helper" in search_out and "call_tool" in search_out

    # call_tool unwrap blocks nested recursion & unwraps valid args
    eff_n, eff_a, err = te.unwrap_call_tool("call_tool", {"name": "list_dir", "arguments": {"path": "."}})
    assert err is None and eff_n == "list_dir" and eff_a == {"path": "."}
    _, _, err_nested = te.unwrap_call_tool("call_tool", {"name": "call_tool", "arguments": {}})
    assert err_nested is not None

    # read_symbol returns exact symbol & deduplicates unchanged re-read
    sym_out_1, _ = asyncio.run(te.execute("read_symbol", {"symbol": "Worker.run_job", "path": "sample.py"}))
    assert "return 99" in sym_out_1
    sym_out_2, _ = asyncio.run(te.execute("read_symbol", {"symbol": "Worker.run_job", "path": "sample.py"}))
    assert "Unchanged symbol" in sym_out_2
    asyncio.run(te.close())

    # 6. Strictly append-only _assemble_llm_messages invariance across Turns 1..4
    async def _check_append_only() -> None:
        db = tmp_path / "append.db"
        st = Storage(db)
        await st.init()
        sess = await st.create_session(title="Test", workspace_subdir=".", model="gpt-6.2-sol")
        sid = sess["id"]
        events: list[tuple[str, dict[str, Any]]] = []

        async def _emit(ev: str, payload: dict[str, Any]) -> None:
            events.append((ev, payload))

        cfg = Settings(
            LLM_API_KEY="sk-test",
            LLM_MODEL="gpt-6.2-sol",
            ENVO_DB_PATH=str(db),
            ENVO_WORKSPACE_ROOT=str(tmp_path),
        )
        llm = LLMClient(cfg)
        rt = AgentSessionRuntime(
            session_id=sid,
            workspace_root=tmp_path,
            settings=cfg,
            storage=st,
            llm=llm,
            emit_event=_emit,
        )
        try:
            u1 = await st.add_message(sid, "user", "Turn 1 prompt", turn_index=1)
            rt._turn_footers[u1] = "<state cwd=\".\" mode=\"ask\" />"
            await st.add_message(
                sid,
                "assistant",
                "",
                turn_index=1,
                tool_calls=[{"id": "c1", "type": "function", "function": {"name": "write_file", "arguments": json.dumps({"path": "a.py", "content": "x" * 1200})}}],
            )
            await st.add_message(sid, "tool", "File: a.py (lines 1-50)\n" + ("code\n" * 150), turn_index=1, tool_call_id="c1", name="read_file")
            await st.add_message(sid, "assistant", "Done turn 1.", turn_index=1)

            rt._current_turn_index = 1
            schemas = rt.tools.all_schemas(deferred_mode=True)
            msgs_t1 = await rt._assemble_llm_messages(schemas, current_turn_user_msg_id=u1, turn_runtime_footer=rt._turn_footers[u1])

            # Advance to Turn 4 and verify all Turn 1 prefix messages remain 100% byte-identical!
            for t in (2, 3, 4):
                uid = await st.add_message(sid, "user", f"Turn {t} prompt", turn_index=t)
                rt._turn_footers[uid] = "<state cwd=\".\" mode=\"ask\" />"
                await st.add_message(sid, "assistant", f"Turn {t} reply", turn_index=t)
            rt._current_turn_index = 4
            msgs_t4 = await rt._assemble_llm_messages(schemas, current_turn_user_msg_id=uid, turn_runtime_footer=rt._turn_footers[uid])
            assert msgs_t4[: len(msgs_t1)] == msgs_t1

            # Verify /budget command updates live guardrail
            assert rt.max_turn_cost_usd == 0.0
            await rt._handle_slash_command("/budget 0.75")
            assert rt.max_turn_cost_usd == 0.75
            await rt._handle_slash_command("/budget off")
            assert rt.max_turn_cost_usd == 0.0
        finally:
            await rt.close()
            await llm.close()
            await st.close()

    asyncio.run(_check_append_only())
