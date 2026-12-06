"""Async tests for SQLite sequenced event replay, persistent shell cwd state, FastAPI REST + WebSocket replay, and baseline async agent loop."""

from __future__ import annotations

import asyncio
from pathlib import Path
from typing import Any

import pytest
from fastapi.testclient import TestClient

from envo.agent import AgentSessionRuntime
from envo.config import Settings
from envo.llm_client import AssembledToolCall, StreamResult
from envo.server import create_app
from envo.shell import PersistentShell
from envo.storage import Storage


class FakeLLMClient:
    """Deterministic fake LLM client for verifying the async agent loop without hitting external relays."""

    def __init__(self, responses: list[StreamResult]) -> None:
        self._responses = list(responses)
        self.calls: int = 0

    def fast_model(self) -> str:
        return "fake-deepseek-flash"

    def planner_model(self) -> str:
        return "fake-deepseek-planner"

    async def stream_chat(
        self,
        *,
        messages: list[dict[str, Any]],
        tools: list[dict[str, Any]] | None = None,
        model: str | None = None,
        enable_reasoning: bool = False,
        on_token=None,
        on_thinking=None,
        max_retries: int = 3,
        **kwargs: Any,
    ) -> StreamResult:
        res = self._responses[min(self.calls, len(self._responses) - 1)]
        self.calls += 1
        if res.content and on_token:
            await on_token(res.content)
        return res


@pytest.mark.asyncio
async def test_sqlite_concurrent_event_sequence_replay(tmp_path: Path) -> None:
    storage = Storage(tmp_path / "envo.db")
    await storage.init()
    try:
        sess = await storage.create_session(title="Replay Test")
        seqs = await asyncio.gather(
            storage.append_event(sess["id"], "token", {"text": "A"}),
            storage.append_event(sess["id"], "token", {"text": "B"}),
            storage.append_event(sess["id"], "token", {"text": "C"}),
        )
        assert sorted(seqs) == [1, 2, 3]

        missed = await storage.get_events_after(sess["id"], after_seq=1)
        assert [e["seq"] for e in missed] == [2, 3]
    finally:
        await storage.close()


@pytest.mark.asyncio
async def test_agent_loop_parallel_read_tools_and_completion(tmp_path: Path) -> None:
    (tmp_path / "a.txt").write_text("alpha line\n", encoding="utf-8")
    (tmp_path / "b.txt").write_text("beta line\n", encoding="utf-8")

    cfg = Settings(
        ENVO_AUTH_TOKEN="test_token_agent_loop_12345",
        ENVO_WORKSPACE_ROOT=str(tmp_path),
        ENVO_DB_PATH=str(tmp_path / ".envo" / "loop.db"),
        ENVO_PERMISSION_MODE="ask",
        ENVO_TOOL_MODE="native",
    )
    storage = Storage(cfg.db_path)
    await storage.init()
    sess = await storage.create_session(title="Loop Test")
    events: list[tuple[str, dict[str, Any]]] = []

    async def _emit(ev_type: str, payload: dict[str, Any]) -> None:
        events.append((ev_type, payload))

    fake_llm = FakeLLMClient(
        [
            StreamResult(
                tool_calls=[
                    AssembledToolCall(id="c1", name="read_file", arguments_raw='{"path": "a.txt"}'),
                    AssembledToolCall(id="c2", name="read_file", arguments_raw='{"path": "b.txt"}'),
                ],
                prompt_tokens=100,
                completion_tokens=20,
                model="fake-deepseek-flash",
            ),
            StreamResult(
                content="Both files read successfully: alpha and beta.",
                prompt_tokens=150,
                completion_tokens=15,
                model="fake-deepseek-flash",
            ),
        ]
    )

    rt = AgentSessionRuntime(
        session_id=sess["id"],
        workspace_root=tmp_path,
        settings=cfg,
        storage=storage,
        llm=fake_llm,  # type: ignore[arg-type]
        emit_event=_emit,
    )
    try:
        await rt.run_turn("Read a.txt and b.txt")
        event_types = [t for t, _ in events]
        # Lazy checkpoints: pure read-only turns skip redundant checkpoint creation
        assert "checkpoint_created" not in event_types
        assert event_types.count("tool_result") == 2
        assert "done" in event_types
        done_payload = [p for t, p in events if t == "done"][-1]
        assert "alpha and beta" in done_payload["content"]
    finally:
        await rt.close()
        await storage.close()


@pytest.mark.asyncio
async def test_persistent_shell_preserves_cwd_and_env(tmp_path: Path) -> None:
    sub = tmp_path / "subproj"
    sub.mkdir()
    shell = PersistentShell(tmp_path, shell_preference="bash")
    try:
        r1 = await shell.run("export ENVO_TEST_VAR=42 && cd subproj")
        assert r1["exit_code"] == 0
        r2 = await shell.run('echo "$ENVO_TEST_VAR|$(basename "$PWD")"')
        assert r2["exit_code"] == 0
        assert "42|subproj" in r2["stdout"]
    finally:
        await shell.kill()


def test_fastapi_rest_auth_sessions_and_ws_replay(tmp_path: Path) -> None:
    (tmp_path / "alpha").mkdir()
    (tmp_path / "alpha" / "app.py").write_text("x = 1\n", encoding="utf-8")

    cfg = Settings(
        ENVO_AUTH_TOKEN="test_bearer_token_1234567890",
        ENVO_WORKSPACE_ROOT=str(tmp_path),
        ENVO_DB_PATH=str(tmp_path / ".envo" / "test.db"),
        LLM_API_KEY="",
    )
    app = create_app(cfg)
    headers = {"Authorization": "Bearer test_bearer_token_1234567890"}

    with TestClient(app) as client:
        # Unauthenticated rejected
        assert client.get("/health").status_code == 401

        # Authenticated health ok
        h = client.get("/health", headers=headers)
        assert h.status_code == 200
        assert h.json()["status"] == "ok"

        # Remote folder browser
        b = client.get("/workspace/browse", headers=headers)
        assert b.status_code == 200
        assert any(f["name"] == "alpha" for f in b.json()["folders"])

        # Create session
        created = client.post(
            "/sessions",
            json={"title": "Alpha Session", "workspace_subdir": "alpha"},
            headers=headers,
        )
        assert created.status_code == 200
        sid = created.json()["session"]["id"]

        # Seed two sequenced events and verify WebSocket replays only seq > 1
        loop = asyncio.new_event_loop()
        try:
            loop.run_until_complete(app.state.storage.append_event(sid, "token", {"text": "old"}))
            loop.run_until_complete(app.state.storage.append_event(sid, "token", {"text": "replayed"}))
        finally:
            loop.close()

        with client.websocket_connect(f"/ws/{sid}?after_seq=1", headers=headers) as ws:
            ev1 = ws.receive_json()
            assert ev1["seq"] == 2
            assert ev1["type"] == "token"
            assert ev1["text"] == "replayed"
            snapshot = ws.receive_json()
            assert snapshot["type"] == "session_state"
            assert snapshot["session_id"] == sid

        # Browse files & delete session
        files = client.get(f"/sessions/{sid}/files", headers=headers)
        assert files.status_code == 200
        assert any(e["name"] == "app.py" for e in files.json()["entries"])

        file_body = client.get(f"/sessions/{sid}/file", params={"path": "app.py"}, headers=headers)
        assert file_body.status_code == 200
        assert "x = 1" in file_body.json()["content"]

        deleted = client.delete(f"/sessions/{sid}", headers=headers)
        assert deleted.status_code == 200
