"""Unit and integration tests for EnvoAuthMiddleware validating ENVO_AUTH_TOKEN."""

from __future__ import annotations

import asyncio
import json
from pathlib import Path
from typing import Any

import pytest

from envo.middleware import WS_AUTH_CLOSE_CODE, EnvoAuthMiddleware, extract_bearer_token
from envo.security import AuthManager


async def _invoke_asgi(
    middleware: EnvoAuthMiddleware,
    *,
    scope_type: str = "http",
    path: str = "/health",
    method: str = "GET",
    headers: list[tuple[bytes, bytes]] | None = None,
    client_ip: str = "10.0.0.10",
) -> tuple[list[dict[str, Any]], dict[str, Any]]:
    sent: list[dict[str, Any]] = []
    scope: dict[str, Any] = {
        "type": scope_type,
        "path": path,
        "method": method,
        "headers": headers or [],
        "client": (client_ip, 54321),
    }

    async def receive() -> dict[str, Any]:
        return {"type": "http.request", "body": b"", "more_body": False}

    async def send(message: dict[str, Any]) -> None:
        sent.append(message)

    await middleware(scope, receive, send)
    return sent, scope


def _make_downstream_app() -> tuple[Any, list[dict[str, Any]]]:
    calls: list[dict[str, Any]] = []

    async def app(scope: dict[str, Any], receive: Any, send: Any) -> None:
        calls.append(dict(scope))
        if scope["type"] == "http":
            body = json.dumps({"ok": True}).encode("utf-8")
            await send(
                {
                    "type": "http.response.start",
                    "status": 200,
                    "headers": [(b"content-type", b"application/json")],
                }
            )
            await send({"type": "http.response.body", "body": body, "more_body": False})
        elif scope["type"] == "websocket":
            await send({"type": "websocket.accept"})

    return app, calls


def test_extract_bearer_token_parsing() -> None:
    assert extract_bearer_token("Bearer abc123_XYZ-99") == "abc123_XYZ-99"
    assert extract_bearer_token("bearer mytoken") == "mytoken"
    assert extract_bearer_token("  BEARER   padded_token  ") == "padded_token"
    assert extract_bearer_token(None) is None
    assert extract_bearer_token("") is None
    assert extract_bearer_token("Bearer ") is None
    assert extract_bearer_token("Basic dXNlcjpwYXNz") is None
    assert extract_bearer_token("Bearer token with spaces") is None
    assert extract_bearer_token("Bearer bad\ntoken") is None
    assert extract_bearer_token("Bearer " + ("a" * 5000)) is None


def test_asgi_middleware_http_auth_flow() -> None:
    downstream, calls = _make_downstream_app()
    auth = AuthManager("envo_secret_token_9876543210", max_failures=3, lockout_seconds=120)
    mw = EnvoAuthMiddleware(downstream, auth_manager=auth)

    async def run() -> None:
        # 1. Missing header -> 401 with WWW-Authenticate: Bearer and no-store
        sent, _ = await _invoke_asgi(mw, path="/health", client_ip="10.0.0.1")
        assert sent[0]["status"] == 401
        hdrs = dict(sent[0]["headers"])
        assert hdrs[b"www-authenticate"] == b'Bearer realm="envo"'
        assert hdrs[b"cache-control"] == b"no-store"
        assert json.loads(sent[1]["body"])["detail"] == "Invalid Bearer token."
        assert len(calls) == 0

        # 2. Wrong scheme -> 401
        sent, _ = await _invoke_asgi(
            mw,
            path="/sessions",
            headers=[(b"authorization", b"Basic Zm9vOmJhcg==")],
            client_ip="10.0.0.2",
        )
        assert sent[0]["status"] == 401
        assert len(calls) == 0

        # 3. Duplicate Authorization headers rejected even if one is valid
        sent, _ = await _invoke_asgi(
            mw,
            path="/sessions",
            headers=[
                (b"authorization", b"Bearer envo_secret_token_9876543210"),
                (b"authorization", b"Bearer envo_secret_token_9876543210"),
            ],
            client_ip="10.0.0.3",
        )
        assert sent[0]["status"] == 401
        assert len(calls) == 0

        # 4. Valid Bearer token passes through and annotates scope state
        sent, scope = await _invoke_asgi(
            mw,
            path="/health",
            headers=[(b"authorization", b"Bearer envo_secret_token_9876543210")],
            client_ip="10.0.0.4",
        )
        assert sent[0]["status"] == 200
        assert scope["state"]["authenticated"] is True
        assert scope["state"]["authenticated_client_ip"] == "10.0.0.4"
        assert len(calls) == 1

        # 5. Repeated failures trigger 429 lockout with Retry-After header
        for attempt in range(2):
            sent, _ = await _invoke_asgi(
                mw,
                path="/health",
                headers=[(b"authorization", b"Bearer wrong_token")],
                client_ip="10.0.0.5",
            )
            assert sent[0]["status"] == 401, f"attempt {attempt} should be 401"

        # 3rd failure locks out client
        sent, _ = await _invoke_asgi(
            mw,
            path="/health",
            headers=[(b"authorization", b"Bearer wrong_token")],
            client_ip="10.0.0.5",
        )
        assert sent[0]["status"] == 429
        hdrs = dict(sent[0]["headers"])
        assert int(hdrs[b"retry-after"]) >= 1

        # Subsequent request from locked IP with valid token still gets 429
        sent, _ = await _invoke_asgi(
            mw,
            path="/health",
            headers=[(b"authorization", b"Bearer envo_secret_token_9876543210")],
            client_ip="10.0.0.5",
        )
        assert sent[0]["status"] == 429

    asyncio.run(run())


def test_asgi_middleware_fails_closed_when_server_token_unset_or_placeholder() -> None:
    for bad_server_token in ["", "   ", "CHANGE_ME_GENERATE_A_LONG_RANDOM_TOKEN"]:
        downstream, calls = _make_downstream_app()
        mw = EnvoAuthMiddleware(downstream, auth_manager=AuthManager(bad_server_token))

        async def run() -> None:
            sent, _ = await _invoke_asgi(
                mw,
                path="/health",
                headers=[(b"authorization", f"Bearer {bad_server_token}".encode("latin-1"))],
                client_ip="10.0.0.9",
            )
            assert sent[0]["status"] == 401
            assert "not configured securely" in json.loads(sent[1]["body"])["detail"]
            assert len(calls) == 0

        asyncio.run(run())


def test_asgi_middleware_websocket_auth_and_lifespan_passthrough() -> None:
    downstream, calls = _make_downstream_app()
    mw = EnvoAuthMiddleware(downstream, auth_manager=AuthManager("ws_secret_token_1234567890"))

    async def run() -> None:
        # Unauthenticated WS rejected with 4401 before hitting downstream app
        sent, _ = await _invoke_asgi(
            mw,
            scope_type="websocket",
            path="/ws/sess-1",
            headers=[],
            client_ip="10.0.0.20",
        )
        assert sent == [
            {
                "type": "websocket.close",
                "code": WS_AUTH_CLOSE_CODE,
                "reason": "Invalid Bearer token.",
            }
        ]
        assert len(calls) == 0

        # Valid Bearer token allows WS through
        sent, _ = await _invoke_asgi(
            mw,
            scope_type="websocket",
            path="/ws/sess-1",
            headers=[(b"authorization", b"Bearer ws_secret_token_1234567890")],
            client_ip="10.0.0.20",
        )
        assert sent == [{"type": "websocket.accept"}]
        assert len(calls) == 1

        # Lifespan passes straight through without auth
        sent, _ = await _invoke_asgi(mw, scope_type="lifespan", path="/", headers=[])
        assert len(calls) == 2

    asyncio.run(run())


def test_fastapi_endpoints_protected_by_middleware(tmp_path: Path) -> None:
    fastapi_testclient = pytest.importorskip("fastapi.testclient")
    TestClient = fastapi_testclient.TestClient
    from starlette.websockets import WebSocketDisconnect

    from envo.config import Settings
    from envo.server import create_app

    token = "middleware_integration_token_987654"
    cfg = Settings(
        ENVO_AUTH_TOKEN=token,
        ENVO_WORKSPACE_ROOT=str(tmp_path),
        ENVO_DB_PATH=str(tmp_path / ".envo" / "auth_test.db"),
        LLM_API_KEY="",
    )
    app = create_app(cfg)
    valid_headers = {"Authorization": f"Bearer {token}"}

    with TestClient(app) as client:
        # All REST and built-in docs endpoints require Bearer auth.
        # Reset the per-IP failure counter with a valid probe between checks so
        # AuthManager's 5-failure lockout does not trigger 429 on route #5.
        for route in ("/health", "/sessions", "/workspace/browse", "/openapi.json", "/docs"):
            r = client.get(route)
            assert r.status_code == 401, f"Expected 401 on {route}, got {r.status_code}"
            assert r.headers.get("www-authenticate") == 'Bearer realm="envo"'
            assert client.get("/health", headers=valid_headers).status_code == 200

        # Valid token succeeds across routes
        assert client.get("/health", headers=valid_headers).status_code == 200
        assert client.get("/sessions", headers=valid_headers).status_code == 200
        assert client.get("/openapi.json", headers=valid_headers).status_code == 200

        # Unauthenticated WebSocket rejected at middleware layer
        with pytest.raises(WebSocketDisconnect):
            with client.websocket_connect("/ws/nonexistent"):
                pass
