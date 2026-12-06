"""Unit tests covering Turbo Core upgrades: smart fuzzy patching, atomic writes, instant post-edit diagnostics,
ranked RepoMap, dynamic tool schema pruning, observation masking, adaptive thinking router,
auto-learned ENVO.md facts, stream idle watchdog, and failover."""

from __future__ import annotations

import asyncio
from pathlib import Path
from typing import Any

import httpx
import pytest

from envo.agent import (
    _compute_dynamic_context_budget,
    _mask_old_tool_observations,
    _prompt_requests_doc_tools,
    _should_use_deep_thinking,
    _trim_messages_to_budget,
)
from envo.commands import append_learned_fact
from envo.config import Settings
from envo.diagnostics import run_post_edit_diagnostics
from envo.llm_client import LLMClient, StreamStallError
from envo.mcp_client import McpClientManager
from envo.repomap import RepoMap
from envo.security import PathSandbox, SecretRedactor
from envo.shell import BackgroundTaskManager, PersistentShell
from envo.tools import DOC_GENERATOR_TOOLS, ToolExecutor, _apply_smart_edit, _atomic_write_text


def test_smart_edit_exact_crlf_trailing_ws_indent_and_fuzzy() -> None:
    # 1. Exact
    out, count, mode = _apply_smart_edit("a = 1\nb = 2\n", "b = 2", "b = 3")
    assert out == "a = 1\nb = 3\n" and count == 1 and mode == "exact"

    # 2. CRLF normalized
    out, count, mode = _apply_smart_edit("a = 1\r\nb = 2\r\n", "a = 1\nb = 2", "a = 10\nb = 20")
    assert out == "a = 10\r\nb = 20\r\n" and count == 1 and mode == "eol_normalized"

    # 3. Trailing whitespace tolerant
    out, count, mode = _apply_smart_edit("def f():   \n    return 1  \n", "def f():\n    return 1", "def f():\n    return 2")
    assert out is not None and "return 2" in out and mode == "trailing_ws_tolerant"

    # 4. Indentation-flexible with automatic re-indentation
    src = "class Svc:\n    def run(self):\n        x = 1\n        return x\n"
    out, count, mode = _apply_smart_edit(src, "def run(self):\n    x = 1\n    return x", "def run(self):\n    x = 42\n    return x")
    assert out is not None and mode == "indent_tolerant"
    assert "        x = 42\n" in out and "        return x\n" in out

    # 5. Unique high-confidence fuzzy match
    src_f = "def calc(items):\n    total = 0\n    for item in items:\n        total += item.price\n    return total\n"
    old_f = "def calc(items):\n    total = 0\n    for item in items:\n        total += item.pric\n    return total"
    out, count, mode = _apply_smart_edit(src_f, old_f, "def calc(items):\n    return sum(i.price for i in items)")
    assert out is not None and mode.startswith("fuzzy_")
    assert "sum(i.price for i in items)" in out


@pytest.mark.asyncio
async def test_atomic_write_and_instant_post_edit_diagnostics(tmp_path: Path) -> None:
    good_py = tmp_path / "good.py"
    _atomic_write_text(good_py, "def ok(x: int) -> int:\n    return x + 1\n")
    diag_ok = await run_post_edit_diagnostics(good_py, tmp_path)
    assert "OK" in diag_ok

    bad_py = tmp_path / "bad.py"
    _atomic_write_text(bad_py, "def broken(:\n    pass\n")
    diag_bad = await run_post_edit_diagnostics(bad_py, tmp_path)
    assert "FIX IMMEDIATELY" in diag_bad and "SyntaxError" in diag_bad

    bad_json = tmp_path / "broken.json"
    _atomic_write_text(bad_json, '{"a": 1, }')
    diag_json = await run_post_edit_diagnostics(bad_json, tmp_path)
    assert "JSON DecodeError" in diag_json


def test_ranked_repomap_prioritizes_imported_core_and_query(tmp_path: Path) -> None:
    (tmp_path / "core_auth.py").write_text("class AuthService:\n    pass\ndef verify_token():\n    pass\n", encoding="utf-8")
    (tmp_path / "api_a.py").write_text("from core_auth import AuthService\ndef handle_a():\n    pass\n", encoding="utf-8")
    (tmp_path / "api_b.py").write_text("import core_auth\ndef handle_b():\n    pass\n", encoding="utf-8")
    (tmp_path / "zzz_unused.py").write_text("def unused_helper():\n    pass\n", encoding="utf-8")

    rm = RepoMap(tmp_path)
    rm.build()
    rendered = rm.render(max_chars=2000)
    lines = rendered.splitlines()
    # core_auth.py is imported by 2 files, so it should rank above zzz_unused.py
    assert lines.index(next(l for l in lines if l.startswith("core_auth.py"))) < lines.index(
        next(l for l in lines if l.startswith("zzz_unused.py"))
    )

    # Focus hint pushes matching file straight to #1
    focused = rm.render(max_chars=2000, focus_hint="fix bug in unused_helper")
    assert focused.splitlines()[0].startswith("zzz_unused.py")

    # remove_file works cleanly (regression check for delete_file/move_file)
    rm.remove_file("zzz_unused.py")
    assert "zzz_unused.py" not in rm.render(max_chars=2000)


def test_dynamic_tool_schema_pruning(tmp_path: Path) -> None:
    assert _prompt_requests_doc_tools("fix the websocket reconnect bug") is False
    assert _prompt_requests_doc_tools("generate a styled PDF summary report") is True

    sandbox = PathSandbox(tmp_path)
    te = ToolExecutor(
        sandbox=sandbox,
        shell=PersistentShell(tmp_path),
        tasks=BackgroundTaskManager(),
        repo_map=RepoMap(tmp_path),
        redactor=SecretRedactor(),
        mcp=McpClientManager(tmp_path),
    )
    slim_names = {s["function"]["name"] for s in te.all_schemas(include_doc_generators=False)}
    full_names = {s["function"]["name"] for s in te.all_schemas(include_doc_generators=True)}
    assert slim_names.isdisjoint(DOC_GENERATOR_TOOLS)
    assert DOC_GENERATOR_TOOLS.issubset(full_names)


def test_observation_masking_and_adaptive_thinking() -> None:
    # Adaptive thinking: simple prompt skips reasoning; complex or error step enables it
    assert not _should_use_deep_thinking(
        "git status",
        thinking_enabled=True,
        auto_adaptive=True,
        permission_mode="auto",
        iteration=1,
        had_error_last_step=False,
        consecutive_failures=0,
    )
    assert _should_use_deep_thinking(
        "debug the race condition in websocket reconnect and refactor the state machine",
        thinking_enabled=True,
        auto_adaptive=True,
        permission_mode="auto",
        iteration=1,
        had_error_last_step=False,
        consecutive_failures=0,
    )
    assert _should_use_deep_thinking(
        "git status",
        thinking_enabled=True,
        auto_adaptive=True,
        permission_mode="auto",
        iteration=2,
        had_error_last_step=True,
        consecutive_failures=0,
    )

    # Smart observation masking collapses old large tool outputs while keeping recent ones verbatim
    big_output = "line\n" * 400
    msgs: list[dict[str, Any]] = [{"role": "system", "content": "sys"}]
    msgs.append({"role": "tool", "name": "read_file", "content": big_output})
    for i in range(10):
        msgs.append({"role": "user" if i % 2 == 0 else "assistant", "content": f"msg {i}"})
    msgs.append({"role": "tool", "name": "read_file", "content": big_output})

    masked = _mask_old_tool_observations(msgs, keep_recent=6, min_chars_to_mask=500)
    assert "[Observation masked:" in masked[1]["content"]
    assert masked[-1]["content"] == big_output


def test_auto_learned_memory_deduplicates(tmp_path: Path) -> None:
    assert append_learned_fact(tmp_path, "Verified check command: `pytest -q`") is True
    assert append_learned_fact(tmp_path, "Verified check command: `pytest -q`") is False
    text = (tmp_path / "ENVO.md").read_text(encoding="utf-8")
    assert "## Auto-Learned Workspace Facts" in text
    assert text.count("pytest -q") == 1


@pytest.mark.asyncio
async def test_llm_client_stream_idle_watchdog_and_failover() -> None:
    class HangingStream(httpx.AsyncByteStream):
        async def __aiter__(self):
            yield b'data: {"choices":[{"delta":{"content":"hel"}}]}\n\n'
            await asyncio.sleep(5.0)  # Stall past idle watchdog

    class HealthyStream(httpx.AsyncByteStream):
        async def __aiter__(self):
            yield b'data: {"choices":[{"delta":{"content":"recovered!"}}],"usage":{"prompt_tokens":100,"completion_tokens":10,"prompt_tokens_details":{"cached_tokens":80}}}\n\n'
            yield b"data: [DONE]\n\n"

    calls: list[str] = []

    def primary_handler(request: httpx.Request) -> httpx.Response:
        calls.append("primary")
        return httpx.Response(200, stream=HangingStream())

    def fallback_handler(request: httpx.Request) -> httpx.Response:
        calls.append("fallback")
        return httpx.Response(200, stream=HealthyStream())

    settings = Settings(
        LLM_BASE_URL="https://primary.test/v1",
        LLM_API_KEY="k1",
        LLM_MODEL="model-a",
        LLM_FALLBACK_BASE_URL="https://backup.test/v1",
        LLM_FALLBACK_API_KEY="k2",
        LLM_FALLBACK_MODEL="model-b",
        ENVO_STREAM_IDLE_TIMEOUT_SEC=0.15,
    )
    client = LLMClient(settings)
    await client.close()
    client._client = httpx.AsyncClient(base_url="https://primary.test/v1", transport=httpx.MockTransport(primary_handler))
    client._fallback_client = httpx.AsyncClient(base_url="https://backup.test/v1", transport=httpx.MockTransport(fallback_handler))

    try:
        res = await client.stream_chat(
            messages=[{"role": "user", "content": "hi"}],
            enable_reasoning=False,
            max_retries=1,
            idle_timeout_sec=0.15,
        )
        assert res.content == "recovered!"
        assert res.model == "model-b"
        assert res.cached_tokens == 80
        assert calls == ["primary", "fallback"]
    finally:
        await client.close()


def test_dynamic_context_budget_tiers_and_safe_trimming() -> None:
    # Fixed mode returns full configured ceiling
    eff, tier, repo_chars, _, _ = _compute_dynamic_context_budget(
        "hi",
        configured_max=64000,
        min_tokens=12000,
        dynamic_enabled=False,
    )
    assert eff == 64000 and tier == "fixed" and repo_chars == 2600

    # Light tier for simple prompt -> max(32K, 50% of 64K) = 32K
    eff, tier, repo_chars, _, _ = _compute_dynamic_context_budget(
        "git status",
        configured_max=64000,
        min_tokens=12000,
        dynamic_enabled=True,
    )
    assert eff == 32000 and tier == "light" and repo_chars == 1000

    # Balanced tier for medium routine prompt -> max(48K, 75% of 64K) = 48K
    eff, tier, _, _, _ = _compute_dynamic_context_budget(
        "update the button label in ConsoleScreen.kt to say Save Changes instead of Apply",
        configured_max=64000,
        min_tokens=12000,
        dynamic_enabled=True,
    )
    assert eff == 48000 and tier == "balanced"

    # Full tier for architecture/refactor/plan/error/attachment
    eff, tier, repo_chars, _, _ = _compute_dynamic_context_budget(
        "refactor the websocket state machine across all modules to eliminate the race condition",
        configured_max=64000,
        min_tokens=12000,
        dynamic_enabled=True,
    )
    assert eff == 64000 and tier == "full" and repo_chars == 3200

    # Atomic tool_call + tool pairing preserved during in-memory trimming (no orphaned tool messages)
    huge = "x" * 16000
    msgs: list[dict[str, Any]] = [
        {"role": "system", "content": "sys"},
        {"role": "user", "content": "old step 1 " + huge},
        {"role": "assistant", "content": "", "tool_calls": [{"id": "c1", "function": {"name": "read_file", "arguments": "{}"}}]},
        {"role": "tool", "tool_call_id": "c1", "name": "read_file", "content": huge},
        {"role": "user", "content": "old step 2 " + huge},
        {"role": "assistant", "content": "recent answer"},
        {"role": "user", "content": "latest question"},
    ]
    trimmed = _trim_messages_to_budget(msgs, budget_tokens=4000, tier="light")
    assert trimmed[0]["role"] == "system"
    assert trimmed[-1]["content"] == "latest question"
    assert len(trimmed) < len(msgs)
    # Verify no tool message appears without a preceding assistant tool_calls message
    for idx, m in enumerate(trimmed):
        if m.get("role") == "tool":
            assert idx > 0 and trimmed[idx - 1].get("role") in {"assistant", "tool"}

