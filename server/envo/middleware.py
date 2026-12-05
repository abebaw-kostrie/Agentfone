"""ASGI authentication middleware validating ENVO_AUTH_TOKEN across all HTTP and WebSocket routes."""

from __future__ import annotations

import json
from collections.abc import Awaitable, Callable, Iterable, MutableMapping
from typing import TYPE_CHECKING, Any

from envo.preview import PREVIEW_COOKIE_NAME, PreviewManager, is_envo_reserved_path
from envo.security import AuthManager

if TYPE_CHECKING:
    from fastapi import Request

ASGIApp = Callable[
    [MutableMapping[str, Any], Callable[[], Awaitable[MutableMapping[str, Any]]], Callable[[MutableMapping[str, Any]], Awaitable[None]]],
    Awaitable[None],
]

WS_AUTH_CLOSE_CODE = 4401
MAX_AUTH_HEADER_BYTES = 4096


def extract_bearer_token(authorization: str | None) -> str | None:
    """Parse a strict 'Authorization: Bearer <token>' value.

    Rejects missing headers, non-Bearer schemes, oversized headers, empty tokens,
    and tokens containing whitespace or ASCII control characters.
    """
    if not authorization or len(authorization) > MAX_AUTH_HEADER_BYTES:
        return None
    stripped = authorization.strip()
    parts = stripped.split(None, 1)
    if len(parts) != 2 or parts[0].lower() != "bearer":
        return None
    token = parts[1].strip()
    if not token:
        return None
    if any(ch.isspace() or ord(ch) < 32 or ord(ch) == 127 for ch in token):
        return None
    return token


def _extract_authorization_header(headers: Iterable[tuple[bytes, bytes]]) -> tuple[str | None, bool]:
    """Return (header_value, is_invalid) from raw ASGI headers.

    Flags duplicate Authorization headers or oversized/undecodable values as invalid
    to avoid ambiguous header handling.
    """
    matched: list[bytes] = []
    for raw_name, raw_value in headers:
        if raw_name.lower() == b"authorization":
            matched.append(raw_value)

    if not matched:
        return None, False
    if len(matched) > 1:
        return None, True

    raw_val = matched[0]
    if len(raw_val) > MAX_AUTH_HEADER_BYTES:
        return None, True

    try:
        return raw_val.decode("latin-1"), False
    except UnicodeDecodeError:
        return None, True


def _extract_cookie_value(headers: Iterable[tuple[bytes, bytes]], cookie_name: str) -> str | None:
    for raw_name, raw_value in headers:
        if raw_name.lower() == b"cookie":
            try:
                cookie_str = raw_value.decode("latin-1")
            except UnicodeDecodeError:
                continue
            for part in cookie_str.split(";"):
                k, sep, v = part.strip().partition("=")
                if sep and k.strip() == cookie_name and v.strip():
                    return v.strip()
    return None


def _extract_client_ip(scope: MutableMapping[str, Any]) -> str:
    """Extract the direct peer IP from the ASGI scope without trusting spoofable forwarding headers."""
    client = scope.get("client")
    if isinstance(client, (tuple, list)) and client and client[0]:
        return str(client[0])
    return "unknown"


def _normalize_path(path: str) -> str:
    stripped = path.rstrip("/")
    return stripped or "/"


def get_authenticated_client_ip(request: Request) -> str:
    """FastAPI helper returning the client IP verified by EnvoAuthMiddleware."""
    ip = getattr(request.state, "authenticated_client_ip", None)
    if isinstance(ip, str) and ip:
        return ip
    return request.client.host if request.client else "unknown"


class EnvoAuthMiddleware:
    """Pure ASGI middleware enforcing ENVO_AUTH_TOKEN Bearer auth on HTTP and WebSocket endpoints.

    Protects every route by default - including FastAPI built-in OpenAPI/docs routes - unless a path
    is explicitly listed in `exempt_paths` or carries a cryptographically valid short-lived
    preview ticket strictly targeting a proxied localhost dev server.
    """

    def __init__(
        self,
        app: ASGIApp,
        auth_manager: AuthManager,
        exempt_paths: Iterable[str] = (),
        preview_manager: PreviewManager | None = None,
    ) -> None:
        self.app = app
        self.auth_manager = auth_manager
        self.exempt_paths: frozenset[str] = frozenset(_normalize_path(p) for p in exempt_paths)
        self.preview_manager = preview_manager

    async def __call__(
        self,
        scope: MutableMapping[str, Any],
        receive: Callable[[], Awaitable[MutableMapping[str, Any]]],
        send: Callable[[MutableMapping[str, Any]], Awaitable[None]],
    ) -> None:
        scope_type = scope.get("type")
        if scope_type not in {"http", "websocket"}:
            await self.app(scope, receive, send)
            return

        raw_path = str(scope.get("path", "/"))
        path = _normalize_path(raw_path)
        if path in self.exempt_paths:
            await self.app(scope, receive, send)
            return

        headers = scope.get("headers") or ()

        # Ticket-authorized preview proxy routes: /p/<ticket> or /p/<ticket>/...
        if self.preview_manager is not None and (raw_path.startswith("/p/") or path == "/p"):
            parts = raw_path.split("/")
            ticket = parts[2] if len(parts) >= 3 else ""
            if self.preview_manager.resolve_ticket(ticket) is not None:
                state = scope.setdefault("state", {})
                if isinstance(state, MutableMapping):
                    state["preview_ticket"] = ticket
                await self.app(scope, receive, send)
                return

        # Cookie-authorized root-relative SPA/dev assets (never allowed on Envo reserved API routes)
        if self.preview_manager is not None and not is_envo_reserved_path(raw_path):
            cookie_ticket = _extract_cookie_value(headers, PREVIEW_COOKIE_NAME)
            if cookie_ticket and self.preview_manager.resolve_ticket(cookie_ticket) is not None:
                state = scope.setdefault("state", {})
                if isinstance(state, MutableMapping):
                    state["preview_ticket"] = cookie_ticket
                await self.app(scope, receive, send)
                return

        client_ip = _extract_client_ip(scope)
        auth_header, invalid_header = _extract_authorization_header(headers)
        token = None if invalid_header else extract_bearer_token(auth_header)

        ok, reason = self.auth_manager.verify(token, client_ip=client_ip)
        if ok:
            state = scope.setdefault("state", {})
            if isinstance(state, MutableMapping):
                state["authenticated"] = True
                state["authenticated_client_ip"] = client_ip
            await self.app(scope, receive, send)
            return

        if scope_type == "websocket":
            await send(
                {
                    "type": "websocket.close",
                    "code": WS_AUTH_CLOSE_CODE,
                    "reason": reason[:120],
                }
            )
            return

        lower_reason = reason.lower()
        is_throttled = "rate limit" in lower_reason or "locked" in lower_reason
        status_code = 429 if is_throttled else 401

        body = json.dumps({"detail": reason}).encode("utf-8")
        response_headers: list[tuple[bytes, bytes]] = [
            (b"content-type", b"application/json"),
            (b"content-length", str(len(body)).encode("ascii")),
            (b"cache-control", b"no-store"),
            (b"x-content-type-options", b"nosniff"),
        ]
        if status_code == 401:
            response_headers.append((b"www-authenticate", b'Bearer realm="envo"'))
        else:
            retry_after = self.auth_manager.retry_after_seconds(client_ip)
            response_headers.append((b"retry-after", str(retry_after).encode("ascii")))

        await send(
            {
                "type": "http.response.start",
                "status": status_code,
                "headers": response_headers,
            }
        )
        response_body = b"" if str(scope.get("method", "")).upper() == "HEAD" else body
        await send(
            {
                "type": "http.response.body",
                "body": response_body,
                "more_body": False,
            }
        )
