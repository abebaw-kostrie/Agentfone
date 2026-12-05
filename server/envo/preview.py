"""Universal reverse-proxy and on-demand static site preview engine for Envo Code.

Allows previewing any local RDP web server (Node.js, Express, Vite, React, Next.js,
Flask, FastAPI, Django, Streamlit, PHP, Go) or static HTML/CSS/JS workspace over
the existing authenticated Tailscale HTTPS tunnel using short-lived random tickets.
"""

from __future__ import annotations

import asyncio
import functools
import http.server
import re
import secrets
import threading
import time
from dataclasses import dataclass, field
from pathlib import Path
from typing import Any
from urllib.parse import urlsplit

import httpx
import websockets
from fastapi import Request, Response, WebSocket, WebSocketDisconnect
from fastapi.responses import HTMLResponse, RedirectResponse

PREVIEW_COOKIE_NAME = "envo_preview_ticket"
DEFAULT_PREVIEW_TTL_SEC = 7200  # 2 hours

COMMON_DEV_PORTS: list[tuple[int, str]] = [
    (3000, "Node / Next.js / React"),
    (3001, "Node / Dev Server"),
    (5173, "Vite Dev Server"),
    (5174, "Vite Dev Server"),
    (4173, "Vite Preview"),
    (4200, "Angular Dev Server"),
    (4321, "Astro Dev Server"),
    (5000, "Flask / Python / Web"),
    (5001, "Local Web Server"),
    (5500, "Live Server"),
    (8000, "FastAPI / Django / Python"),
    (8001, "Local API / Web"),
    (8080, "HTTP Dev Server"),
    (8081, "Expo / Metro / Web"),
    (8501, "Streamlit App"),
    (8888, "Jupyter / Web"),
    (9000, "Local Web App"),
]

_LOCAL_URL_PORT_RE = re.compile(
    r"(?:https?://)?(?:localhost|127\.0\.0\.1|0\.0\.0\.0|\[::1\]|\[::\]):(\d{2,5})\b",
    re.IGNORECASE,
)

_HOP_BY_HOP_HEADERS = {
    "connection",
    "keep-alive",
    "proxy-authenticate",
    "proxy-authorization",
    "te",
    "trailers",
    "transfer-encoding",
    "upgrade",
    "host",
    "content-length",
    "accept-encoding",
    "content-encoding",
}

# Routes owned strictly by Envo Code API/control plane (NEVER fall through to preview proxy)
ENVO_RESERVED_PREFIXES = (
    "/health",
    "/workspace",
    "/sessions",
    "/ws",
    "/p/",
    "/docs",
    "/openapi.json",
    "/redoc",
)


def is_envo_reserved_path(path: str) -> bool:
    norm = path if path.startswith("/") else f"/{path}"
    for prefix in ENVO_RESERVED_PREFIXES:
        if prefix.endswith("/"):
            if norm.startswith(prefix) or norm == prefix[:-1]:
                return True
        else:
            if norm == prefix or norm.startswith(prefix + "/"):
                return True
    return False


def extract_local_ports_from_text(text: str, *, exclude_port: int = 8765) -> list[int]:
    """Extract distinct local dev-server port numbers from command/task stdout."""
    found: list[int] = []
    for match in _LOCAL_URL_PORT_RE.finditer(text or ""):
        try:
            p = int(match.group(1))
        except ValueError:
            continue
        if 1024 <= p <= 65535 and p != exclude_port and p not in found:
            found.append(p)
    return found


class _QuietStaticHandler(http.server.SimpleHTTPRequestHandler):
    """Silent static file handler with no-cache headers for instant live preview reloads."""

    def log_message(self, format: str, *args: Any) -> None:  # noqa: A002
        return

    def end_headers(self) -> None:
        self.send_header("Cache-Control", "no-store, must-revalidate")
        self.send_header("Pragma", "no-cache")
        super().end_headers()


class _ManagedStaticServer:
    def __init__(self, root_dir: Path) -> None:
        self.root_dir = root_dir.resolve()
        handler = functools.partial(_QuietStaticHandler, directory=str(self.root_dir))
        self.httpd = http.server.ThreadingHTTPServer(("127.0.0.1", 0), handler)
        self.httpd.daemon_threads = True
        self.port: int = int(self.httpd.server_address[1])
        self._thread = threading.Thread(
            target=self.httpd.serve_forever,
            name=f"envo-static-{self.port}",
            daemon=True,
        )
        self._thread.start()

    def stop(self) -> None:
        try:
            self.httpd.shutdown()
            self.httpd.server_close()
        except Exception:
            pass


@dataclass
class PreviewEntry:
    preview_id: str
    ticket: str
    session_id: str
    kind: str  # "port" | "static"
    port: int
    title: str
    entry_path: str = ""
    root_dir: str = ""
    created_at: float = field(default_factory=time.time)
    expires_at: float = field(default_factory=lambda: time.time() + DEFAULT_PREVIEW_TTL_SEC)

    def url_path(self) -> str:
        base = f"/p/{self.ticket}/"
        if self.entry_path:
            clean = self.entry_path.lstrip("/")
            if clean and clean.lower() != "index.html":
                return f"{base}{clean}"
        return base

    def to_dict(self) -> dict[str, Any]:
        return {
            "preview_id": self.preview_id,
            "ticket": self.ticket,
            "session_id": self.session_id,
            "kind": self.kind,
            "port": self.port,
            "title": self.title,
            "url_path": self.url_path(),
            "created_at": int(self.created_at * 1000),
            "expires_at": int(self.expires_at * 1000),
        }


class PreviewManager:
    """Manages ticket-authenticated localhost reverse proxies and managed static workspace servers."""

    def __init__(self, *, envo_port: int = 8765) -> None:
        self.envo_port = envo_port
        self._by_ticket: dict[str, PreviewEntry] = {}
        self._by_id: dict[str, PreviewEntry] = {}
        self._static_servers: dict[str, _ManagedStaticServer] = {}
        self._http_client = httpx.AsyncClient(
            follow_redirects=False,
            timeout=httpx.Timeout(connect=5.0, read=45.0, write=30.0, pool=10.0),
            limits=httpx.Limits(max_connections=40, max_keepalive_connections=20),
        )

    async def close(self) -> None:
        await self._http_client.aclose()
        for srv in list(self._static_servers.values()):
            srv.stop()
        self._static_servers.clear()
        self._by_ticket.clear()
        self._by_id.clear()

    def _prune_expired(self) -> None:
        now = time.time()
        expired = [t for t, entry in self._by_ticket.items() if entry.expires_at <= now]
        for t in expired:
            entry = self._by_ticket.pop(t, None)
            if entry:
                self._by_id.pop(entry.preview_id, None)

    def resolve_ticket(self, ticket: str | None) -> PreviewEntry | None:
        if not ticket:
            return None
        self._prune_expired()
        entry = self._by_ticket.get(ticket.strip())
        if entry:
            # Sliding expiration while actively previewing
            entry.expires_at = time.time() + DEFAULT_PREVIEW_TTL_SEC
        return entry

    def open_port_preview(
        self,
        *,
        session_id: str,
        port: int,
        title: str | None = None,
        entry_path: str = "",
    ) -> PreviewEntry:
        self._prune_expired()
        if port < 1 or port > 65535:
            raise ValueError("Port must be between 1 and 65535.")
        if port == self.envo_port:
            raise ValueError(f"Cannot preview Envo's own control port ({self.envo_port}).")

        # Reuse active ticket for same session + port if present
        for existing in self._by_id.values():
            if existing.session_id == session_id and existing.kind == "port" and existing.port == port:
                existing.expires_at = time.time() + DEFAULT_PREVIEW_TTL_SEC
                if title:
                    existing.title = title
                if entry_path:
                    existing.entry_path = entry_path.lstrip("/")
                return existing

        ticket = secrets.token_urlsafe(24)
        preview_id = f"prv_{secrets.token_hex(6)}"
        label = title.strip() if title and title.strip() else f"Local Server :{port}"
        entry = PreviewEntry(
            preview_id=preview_id,
            ticket=ticket,
            session_id=session_id,
            kind="port",
            port=port,
            title=label,
            entry_path=entry_path.lstrip("/"),
        )
        self._by_ticket[ticket] = entry
        self._by_id[preview_id] = entry
        return entry

    def open_static_preview(
        self,
        *,
        session_id: str,
        target_path: Path,
        title: str | None = None,
    ) -> PreviewEntry:
        self._prune_expired()
        resolved = target_path.resolve()
        if not resolved.exists():
            raise FileNotFoundError(f"Preview target does not exist: {target_path}")

        if resolved.is_file():
            root_dir = resolved.parent
            entry_file = resolved.name
            default_title = f"Preview - {resolved.name}"
        else:
            root_dir = resolved
            entry_file = ""
            # Auto-prefer dist/ or build/ or public/ if root has no index.html
            if not (root_dir / "index.html").is_file():
                for candidate in ("dist", "build", "public", "out"):
                    sub = root_dir / candidate
                    if (sub / "index.html").is_file():
                        root_dir = sub
                        break
            default_title = f"Static - {root_dir.name}"

        key = str(root_dir)
        srv = self._static_servers.get(key)
        if srv is None:
            srv = _ManagedStaticServer(root_dir)
            self._static_servers[key] = srv

        # Reuse active ticket for same session + static dir + entry
        for existing in self._by_id.values():
            if (
                existing.session_id == session_id
                and existing.kind == "static"
                and existing.root_dir == key
                and existing.entry_path == entry_file
            ):
                existing.expires_at = time.time() + DEFAULT_PREVIEW_TTL_SEC
                if title:
                    existing.title = title
                return existing

        ticket = secrets.token_urlsafe(24)
        preview_id = f"prv_{secrets.token_hex(6)}"
        entry = PreviewEntry(
            preview_id=preview_id,
            ticket=ticket,
            session_id=session_id,
            kind="static",
            port=srv.port,
            title=title.strip() if title and title.strip() else default_title,
            entry_path=entry_file,
            root_dir=key,
        )
        self._by_ticket[ticket] = entry
        self._by_id[preview_id] = entry
        return entry

    def list_session_previews(self, session_id: str) -> list[dict[str, Any]]:
        self._prune_expired()
        items = [e for e in self._by_id.values() if e.session_id == session_id]
        items.sort(key=lambda e: e.created_at, reverse=True)
        return [e.to_dict() for e in items]

    def close_preview(self, session_id: str, preview_id: str) -> bool:
        entry = self._by_id.get(preview_id)
        if not entry or entry.session_id != session_id:
            return False
        self._by_id.pop(preview_id, None)
        self._by_ticket.pop(entry.ticket, None)
        return True

    def detect_static_entry(self, workspace_root: Path) -> str | None:
        for rel in ("index.html", "dist/index.html", "build/index.html", "public/index.html"):
            if (workspace_root / rel).is_file():
                return rel
        # Look for any top-level .html file
        try:
            for child in sorted(workspace_root.iterdir(), key=lambda p: p.name.lower()):
                if child.is_file() and child.suffix.lower() in {".html", ".htm"}:
                    return child.name
        except OSError:
            pass
        return None

    async def scan_local_dev_ports(self, extra_ports: list[int] | None = None) -> list[dict[str, Any]]:
        """Concurrently probe common localhost web dev ports on the RDP machine."""
        managed_static_ports = {s.port for s in self._static_servers.values()}
        candidates: list[tuple[int, str]] = list(COMMON_DEV_PORTS)
        known = {p for p, _ in candidates}
        for p in extra_ports or []:
            if 1024 <= p <= 65535 and p != self.envo_port and p not in known and p not in managed_static_ports:
                candidates.append((p, f"Detected Server :{p}"))
                known.add(p)

        async def _probe(port: int, label: str) -> dict[str, Any] | None:
            if port == self.envo_port or port in managed_static_ports:
                return None
            try:
                reader, writer = await asyncio.wait_for(
                    asyncio.open_connection("127.0.0.1", port),
                    timeout=0.18,
                )
                writer.close()
                try:
                    await writer.wait_closed()
                except Exception:
                    pass
                return {"port": port, "label": label}
            except Exception:
                return None

        results = await asyncio.gather(*(_probe(p, lbl) for p, lbl in candidates))
        return [r for r in results if r is not None]

    async def proxy_http(
        self,
        request: Request,
        entry: PreviewEntry,
        subpath: str,
        *,
        set_cookie: bool,
    ) -> Response:
        # Ensure /p/<ticket> redirects to /p/<ticket>/ so relative assets resolve properly
        if set_cookie and subpath == "" and not request.url.path.endswith("/"):
            qs = f"?{request.url.query}" if request.url.query else ""
            resp = RedirectResponse(url=f"/p/{entry.ticket}/{qs}", status_code=307)
            resp.set_cookie(
                key=PREVIEW_COOKIE_NAME,
                value=entry.ticket,
                path="/",
                httponly=True,
                samesite="lax",
            )
            return resp

        clean_sub = subpath.lstrip("/")
        target_url = f"http://127.0.0.1:{entry.port}/{clean_sub}"
        if request.url.query:
            target_url = f"{target_url}?{request.url.query}"

        fwd_headers: dict[str, str] = {}
        for k, v in request.headers.items():
            kl = k.lower()
            if kl in _HOP_BY_HOP_HEADERS or kl == "authorization":
                continue
            fwd_headers[k] = v
        fwd_headers["Host"] = f"127.0.0.1:{entry.port}"
        fwd_headers["X-Forwarded-Proto"] = request.url.scheme or "https"
        if request.headers.get("host"):
            fwd_headers["X-Forwarded-Host"] = request.headers["host"]

        body = await request.body()
        try:
            upstream = await self._http_client.request(
                method=request.method,
                url=target_url,
                headers=fwd_headers,
                content=body if body else None,
            )
        except httpx.ConnectError:
            html_err = (
                "<!doctype html><html><head><meta charset='utf-8'>"
                "<meta name='viewport' content='width=device-width,initial-scale=1'>"
                "<title>Preview Unavailable</title>"
                "<style>body{font-family:system-ui,-apple-system,sans-serif;background:#0D1015;color:#F3F5F8;"
                "display:flex;align-items:center;justify-content:center;min-height:100vh;margin:0;padding:24px;}"
                ".card{max-width:420px;background:#151A22;border:1px solid #262E3B;border-radius:16px;padding:24px;}"
                "h2{margin:0 0 8px;font-size:18px;color:#34D399;}p{margin:0;color:#9AA4B2;line-height:1.5;font-size:14px;}"
                "code{background:#0D1015;padding:2px 6px;border-radius:6px;color:#38BDF8;}</style></head>"
                f"<body><div class='card'><h2>Waiting for server on port {entry.port}</h2>"
                f"<p>Could not connect to <code>127.0.0.1:{entry.port}</code> on your RDP. "
                "If your Node.js/Vite/Python server is still booting, tap Reload in a second.</p></div></body></html>"
            )
            return HTMLResponse(content=html_err, status_code=502)
        except Exception as exc:
            return HTMLResponse(content=f"Preview proxy error: {exc}", status_code=502)

        resp_headers: dict[str, str] = {}
        for k, v in upstream.headers.items():
            kl = k.lower()
            if kl in _HOP_BY_HOP_HEADERS or kl in {"set-cookie", "x-frame-options"}:
                continue
            if kl == "location":
                resp_headers["Location"] = self._rewrite_location(v, entry)
                continue
            resp_headers[k] = v

        response = Response(
            content=upstream.content,
            status_code=upstream.status_code,
            headers=resp_headers,
            media_type=upstream.headers.get("content-type"),
        )

        # Forward upstream Set-Cookie headers if any
        for raw_cookie in upstream.headers.get_list("set-cookie"):
            response.headers.append("set-cookie", raw_cookie)

        if set_cookie:
            response.set_cookie(
                key=PREVIEW_COOKIE_NAME,
                value=entry.ticket,
                path="/",
                httponly=True,
                samesite="lax",
            )
        return response

    @staticmethod
    def _rewrite_location(location: str, entry: PreviewEntry) -> str:
        parsed = urlsplit(location)
        if parsed.scheme in {"http", "https"} and parsed.hostname in {"127.0.0.1", "localhost", "0.0.0.0"}:
            if parsed.port == entry.port:
                tail = parsed.path.lstrip("/")
                qs = f"?{parsed.query}" if parsed.query else ""
                frag = f"#{parsed.fragment}" if parsed.fragment else ""
                return f"/p/{entry.ticket}/{tail}{qs}{frag}"
        return location

    async def proxy_websocket(self, websocket: WebSocket, entry: PreviewEntry, subpath: str) -> None:
        await websocket.accept()
        clean_sub = subpath.lstrip("/")
        qs = f"?{websocket.url.query}" if websocket.url.query else ""
        ws_url = f"ws://127.0.0.1:{entry.port}/{clean_sub}{qs}"
        try:
            async with websockets.connect(ws_url, open_timeout=8) as upstream:
                async def _client_to_upstream() -> None:
                    while True:
                        msg = await websocket.receive()
                        if msg.get("type") == "websocket.disconnect":
                            break
                        if msg.get("text") is not None:
                            await upstream.send(msg["text"])
                        elif msg.get("bytes") is not None:
                            await upstream.send(msg["bytes"])

                async def _upstream_to_client() -> None:
                    async for data in upstream:
                        if isinstance(data, bytes):
                            await websocket.send_bytes(data)
                        else:
                            await websocket.send_text(data)

                t1 = asyncio.create_task(_client_to_upstream())
                t2 = asyncio.create_task(_upstream_to_client())
                done, pending = await asyncio.wait({t1, t2}, return_when=asyncio.FIRST_COMPLETED)
                for p in pending:
                    p.cancel()
                for d in done:
                    try:
                        d.result()
                    except Exception:
                        pass
        except (WebSocketDisconnect, Exception):
            try:
                await websocket.close()
            except Exception:
                pass
