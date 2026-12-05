# -*- coding: utf-8 -*-
"""FastAPI REST + WebSocket server for Envo AgentGpt with Bearer auth, rate limits, event sequence numbers, and disconnect replay."""

from __future__ import annotations

import asyncio
import json
import mimetypes
import os
import time
from contextlib import asynccontextmanager
from pathlib import Path
from typing import Any

from fastapi import FastAPI, File, HTTPException, Query, Request, Response, UploadFile, WebSocket, WebSocketDisconnect
from fastapi.middleware.gzip import GZipMiddleware
from fastapi.responses import FileResponse
from pydantic import BaseModel, Field

from envo.agent import AgentSessionRuntime
from envo.commands import generate_envo_md, list_custom_commands_meta, read_envo_md_raw, save_envo_md
from envo.config import McpServerConfig, Settings
from envo.documents import classify_file_kind
from envo.llm_client import LLMClient
from envo.mcp_client import MCP_STARTER_TEMPLATES
from envo.middleware import EnvoAuthMiddleware
from envo.preview import PreviewManager, extract_local_ports_from_text, is_envo_reserved_path
from envo.security import AuthManager, PathSandbox, SecurityError
from envo.shell import _isolated_subprocess_kwargs, _kill_process_tree, build_shell_env, detect_shell_kind
from envo.storage import Storage
from envo.token_audit import compute_token_audit, format_token_audit_markdown


class CreateSessionRequest(BaseModel):
    title: str = Field(default="New Session", max_length=120)
    workspace_subdir: str = Field(default=".", max_length=260)
    permission_mode: str | None = None
    model: str | None = None


class UndoRequest(BaseModel):
    checkpoint_id: str


class CreateFolderRequest(BaseModel):
    parent_path: str = Field(default=".", max_length=260)
    folder_name: str = Field(..., min_length=1, max_length=120)


class OpenPreviewRequest(BaseModel):
    port: int | None = Field(default=None, ge=1, le=65535)
    path: str | None = Field(default=None, max_length=260)
    title: str | None = Field(default=None, max_length=120)


class UpdateMemoryRequest(BaseModel):
    content: str = Field(default="", max_length=100_000)


class UpsertMcpServerRequest(BaseModel):
    name: str = Field(..., min_length=1, max_length=64)
    transport: str = Field(default="stdio")
    command: list[str] = Field(default_factory=list)
    url: str | None = None
    headers: dict[str, str] = Field(default_factory=dict)
    env: dict[str, str] = Field(default_factory=dict)
    enabled: bool = True


class ToggleMcpServerRequest(BaseModel):
    enabled: bool = True


_WINDOWS_RESERVED_NAMES = {
    "CON", "PRN", "AUX", "NUL",
    "COM1", "COM2", "COM3", "COM4", "COM5", "COM6", "COM7", "COM8", "COM9",
    "LPT1", "LPT2", "LPT3", "LPT4", "LPT5", "LPT6", "LPT7", "LPT8", "LPT9",
}
_ILLEGAL_FOLDER_CHARS = set('<>:"|?*\x00')


def _create_safe_folder(sandbox: PathSandbox, parent_path: str, folder_name: str) -> dict[str, Any]:
    raw_name = folder_name.strip().replace("\\", "/")
    if not raw_name or raw_name.startswith("/"):
        raise HTTPException(status_code=400, detail="Folder name must be a non-empty relative name.")
    segments = [seg.strip() for seg in raw_name.split("/") if seg.strip()]
    if not segments:
        raise HTTPException(status_code=400, detail="Folder name cannot be empty.")
    for seg in segments:
        if seg in {".", ".."} or seg.endswith(".") or any(ch in _ILLEGAL_FOLDER_CHARS for ch in seg):
            raise HTTPException(status_code=400, detail=f"Invalid folder name segment: '{seg}'")
        if seg.upper().split(".")[0] in _WINDOWS_RESERVED_NAMES:
            raise HTTPException(status_code=400, detail=f"Reserved Windows folder name: '{seg}'")

    try:
        parent_dir = sandbox.resolve(parent_path or ".", allow_sensitive=True, must_exist=True)
    except (SecurityError, FileNotFoundError) as exc:
        raise HTTPException(status_code=400, detail=str(exc)) from exc
    if not parent_dir.is_dir():
        raise HTTPException(status_code=400, detail="Parent path is not a directory.")

    joined_rel = "/".join(segments)
    try:
        target = sandbox.resolve(str(parent_dir / joined_rel), allow_sensitive=True, must_exist=False)
    except SecurityError as exc:
        raise HTTPException(status_code=403, detail=str(exc)) from exc

    if target.exists() and not target.is_dir():
        raise HTTPException(status_code=409, detail="A file with that name already exists.")

    existed = target.exists()
    target.mkdir(parents=True, exist_ok=True)
    rel_path = sandbox.relative(target) if target != sandbox.root else "."
    return {
        "path": rel_path,
        "name": target.name,
        "created": not existed,
    }


class SessionBroker:
    """Keeps active AgentSessionRuntimes alive across phone disconnects and broadcasts sequenced events."""

    def __init__(
        self,
        settings: Settings,
        storage: Storage,
        llm: LLMClient,
        previews: PreviewManager,
    ) -> None:
        self.settings = settings
        self.storage = storage
        self.llm = llm
        self.previews = previews
        self._runtimes: dict[str, AgentSessionRuntime] = {}
        self._sockets: dict[str, set[WebSocket]] = {}

    def _resolve_session_workspace(self, subdir: str) -> Path:
        root_sandbox = PathSandbox(
            self.settings.workspace_path,
            allow_full_system=self.settings.envo_full_rdp_access,
        )
        if not subdir or subdir == ".":
            return self.settings.workspace_path
        resolved = root_sandbox.resolve(subdir, allow_sensitive=True, must_exist=True)
        if not resolved.is_dir():
            raise SecurityError(f"Workspace path is not a directory: {subdir}")
        return resolved

    async def get_or_create_runtime(self, session_id: str) -> AgentSessionRuntime:
        if session_id in self._runtimes:
            return self._runtimes[session_id]
        sess = await self.storage.get_session(session_id)
        if not sess:
            raise HTTPException(status_code=404, detail="Session not found")
        ws_dir = self._resolve_session_workspace(sess["workspace_subdir"])

        ephemeral_events = {"token", "thinking", "activity", "tool_draft"}

        async def _emit(event_type: str, payload: dict[str, Any]) -> None:
            if event_type in ephemeral_events:
                seq = await self.storage.next_ephemeral_seq(session_id)
            else:
                seq = await self.storage.append_event(session_id, event_type, payload)
            envelope = {"seq": seq, "session_id": session_id, "type": event_type, **payload}
            sockets = list(self._sockets.get(session_id, set()))
            if not sockets:
                return
            dead: list[WebSocket] = []
            for ws in sockets:
                try:
                    await ws.send_json(envelope)
                except Exception:
                    dead.append(ws)
            for ws in dead:
                self._sockets.get(session_id, set()).discard(ws)

        rt = AgentSessionRuntime(
            session_id=session_id,
            workspace_root=ws_dir,
            settings=self.settings,
            storage=self.storage,
            llm=self.llm,
            emit_event=_emit,
            preview_manager=self.previews,
        )
        rt.permissions.mode = sess.get("permission_mode") or self.settings.envo_permission_mode
        if sess.get("model"):
            allowed_models = set(self.llm._available_models or []) | {
                self.llm.fast_model(),
                self.llm.planner_model(),
                "gpt-6.2-sol",
                "gpt-6.2-astra",
            }
            if self.llm._available_models and sess["model"] not in allowed_models:
                rt.active_model = self.llm.fast_model()
                await self.storage.update_session(session_id, model=rt.active_model)
            else:
                rt.active_model = sess["model"]
        self._runtimes[session_id] = rt
        return rt

    def attach_socket(self, session_id: str, ws: WebSocket) -> None:
        self._sockets.setdefault(session_id, set()).add(ws)

    def detach_socket(self, session_id: str, ws: WebSocket) -> None:
        self._sockets.get(session_id, set()).discard(ws)

    async def close_session(self, session_id: str) -> None:
        rt = self._runtimes.pop(session_id, None)
        if rt:
            await rt.close()

    async def close_all(self) -> None:
        for sid in list(self._runtimes.keys()):
            await self.close_session(sid)


def create_app(settings: Settings | None = None) -> FastAPI:
    cfg = settings or Settings()
    storage = Storage(cfg.db_path)
    llm = LLMClient(cfg)
    auth = AuthManager(cfg.envo_auth_token)
    previews = PreviewManager(envo_port=cfg.envo_port)
    broker = SessionBroker(cfg, storage, llm, previews)

    @asynccontextmanager
    async def lifespan(_app: FastAPI):
        await storage.init()
        await llm.discover_models()
        try:
            yield
        finally:
            await broker.close_all()
            await previews.close()
            await llm.close()
            await storage.close()

    app = FastAPI(title="Agentfone Server", version="1.3.0", lifespan=lifespan)
    # GZip compresses JSON/code/diff payloads 7x-10x over slow Tailscale/mobile links
    app.add_middleware(GZipMiddleware, minimum_size=500, compresslevel=5)
    app.add_middleware(EnvoAuthMiddleware, auth_manager=auth, preview_manager=previews)
    app.state.settings = cfg
    app.state.storage = storage
    app.state.llm = llm
    app.state.auth = auth
    app.state.previews = previews
    app.state.broker = broker

    started_at = time.time()

    @app.get("/health")
    async def health() -> dict[str, Any]:
        # Never block /health on a live outbound relay HTTP call; use startup-warmed cache (<2ms response!)
        models = llm.get_cached_models()
        return {
            "status": "ok",
            "version": "1.1.0",
            "workspace_root": str(cfg.workspace_path),
            "shell": detect_shell_kind(cfg.envo_shell),
            "tool_mode": cfg.envo_tool_mode,
            "fast_model": llm.fast_model(),
            "planner_model": llm.planner_model(),
            "available_models": models[:25],
            "max_context_tokens": cfg.envo_max_context_tokens,
            "max_iterations": cfg.envo_max_iterations,
            "thinking_enabled": cfg.envo_thinking_enabled,
            "full_rdp_access": cfg.envo_full_rdp_access,
            "pid": os.getpid(),
            "uptime_sec": int(time.time() - started_at),
            "server_time": time.time(),
        }

    @app.get("/workspace/browse")
    async def browse_workspace(
        path: str = Query(default="."),
    ) -> dict[str, Any]:
        sandbox = PathSandbox(cfg.workspace_path, allow_full_system=cfg.envo_full_rdp_access)
        try:
            target = sandbox.resolve(path, allow_sensitive=True, must_exist=True)
        except (SecurityError, FileNotFoundError) as exc:
            raise HTTPException(status_code=400, detail=str(exc)) from exc
        if not target.is_dir():
            raise HTTPException(status_code=400, detail="Path is not a directory")
        folders: list[dict[str, Any]] = []
        for child in sorted(target.iterdir(), key=lambda p: p.name.lower()):
            if child.is_dir() and child.name not in {".git", "node_modules", "__pycache__", ".venv", ".envo"}:
                folders.append({"name": child.name, "path": sandbox.relative(child)})
        return {"current": sandbox.relative(target) if target != cfg.workspace_path else ".", "folders": folders}

    @app.post("/workspace/mkdir")
    async def create_workspace_folder(body: CreateFolderRequest) -> dict[str, Any]:
        sandbox = PathSandbox(cfg.workspace_path, allow_full_system=cfg.envo_full_rdp_access)
        return _create_safe_folder(sandbox, body.parent_path, body.folder_name)

    @app.get("/sessions")
    async def list_sessions() -> dict[str, Any]:
        return {"sessions": await storage.list_sessions()}

    @app.post("/sessions")
    async def create_session(body: CreateSessionRequest) -> dict[str, Any]:
        try:
            broker._resolve_session_workspace(body.workspace_subdir)
        except (SecurityError, FileNotFoundError) as exc:
            raise HTTPException(status_code=400, detail=str(exc)) from exc
        sess = await storage.create_session(
            title=body.title,
            workspace_subdir=body.workspace_subdir,
            model=body.model or llm.fast_model(),
            permission_mode=body.permission_mode or cfg.envo_permission_mode,
        )
        return {"session": sess}

    @app.get("/sessions/{session_id}")
    async def get_session(
        session_id: str,
        include_tools: bool = Query(default=False),
    ) -> dict[str, Any]:
        sess = await storage.get_session(session_id)
        if not sess:
            raise HTTPException(status_code=404, detail="Session not found")
        allowed_models = set(llm._available_models or []) | {
            llm.fast_model(),
            llm.planner_model(),
            "gpt-6.2-sol",
            "gpt-6.2-astra",
        }
        if sess.get("model") and llm._available_models and sess["model"] not in allowed_models:
            new_model = llm.fast_model()
            await storage.update_session(session_id, model=new_model)
            sess["model"] = new_model
        raw_messages = await storage.get_messages(session_id)
        if include_tools:
            messages = raw_messages
        else:
            # Mobile UI only renders visible user/assistant messages; strip heavy tool outputs & write_file args (100x smaller!)
            messages = []
            for m in raw_messages:
                if m.get("role") not in {"user", "assistant"}:
                    continue
                if not (str(m.get("content") or "").strip() or str(m.get("thinking") or "").strip()):
                    continue
                slim = dict(m)
                slim.pop("tool_calls", None)
                slim.pop("tool_calls_json", None)
                messages.append(slim)
        checkpoints = await storage.list_checkpoints(session_id)
        artifacts = await storage.list_artifacts(session_id)
        latest_seq = await storage.get_latest_seq(session_id)
        return {
            "session": sess,
            "messages": messages,
            "checkpoints": checkpoints,
            "artifacts": artifacts,
            "latest_seq": latest_seq,
        }

    @app.delete("/sessions/{session_id}")
    async def delete_session(session_id: str) -> dict[str, Any]:
        await broker.close_session(session_id)
        deleted = await storage.delete_session(session_id)
        if not deleted:
            raise HTTPException(status_code=404, detail="Session not found")
        return {"deleted": True, "id": session_id}

    @app.get("/sessions/{session_id}/diff")
    async def session_diff(session_id: str) -> dict[str, Any]:
        rt = await broker.get_or_create_runtime(session_id)
        diff = await rt.checkpoints.git_diff()
        return {"session_id": session_id, "diff": rt.redactor.redact(diff)}

    @app.get("/sessions/{session_id}/checkpoints")
    async def session_checkpoints(session_id: str) -> dict[str, Any]:
        return {"checkpoints": await storage.list_checkpoints(session_id)}

    @app.post("/sessions/{session_id}/undo")
    async def session_undo(session_id: str, body: UndoRequest) -> dict[str, Any]:
        rt = await broker.get_or_create_runtime(session_id)
        try:
            result = await rt.checkpoints.restore_checkpoint(session_id, body.checkpoint_id)
        except KeyError as exc:
            raise HTTPException(status_code=404, detail=str(exc)) from exc
        return result

    @app.get("/sessions/{session_id}/files")
    async def session_files(
        session_id: str,
        path: str = Query(default="."),
    ) -> dict[str, Any]:
        rt = await broker.get_or_create_runtime(session_id)
        try:
            target = rt.sandbox.resolve(path, allow_sensitive=True, must_exist=True)
        except (SecurityError, FileNotFoundError) as exc:
            raise HTTPException(status_code=400, detail=str(exc)) from exc
        if not target.is_dir():
            raise HTTPException(status_code=400, detail="Not a directory")
        entries: list[dict[str, Any]] = []
        for child in sorted(target.iterdir(), key=lambda p: (not p.is_dir(), p.name.lower())):
            if child.name in {".git", "node_modules", "__pycache__", ".venv"} or rt.sandbox.is_sensitive(child):
                continue
            entries.append(
                {
                    "name": child.name,
                    "path": rt.sandbox.relative(child),
                    "is_dir": child.is_dir(),
                    "size": 0 if child.is_dir() else child.stat().st_size,
                }
            )
        return {"path": rt.sandbox.relative(target) if target != rt.workspace_root else ".", "entries": entries}

    @app.post("/sessions/{session_id}/mkdir")
    async def create_session_folder(session_id: str, body: CreateFolderRequest) -> dict[str, Any]:
        rt = await broker.get_or_create_runtime(session_id)
        return _create_safe_folder(rt.sandbox, body.parent_path, body.folder_name)

    @app.get("/sessions/{session_id}/file")
    async def session_read_file(
        session_id: str,
        path: str = Query(...),
    ) -> dict[str, Any]:
        rt = await broker.get_or_create_runtime(session_id)
        try:
            target = rt.sandbox.resolve(path, must_exist=True)
        except (SecurityError, FileNotFoundError) as exc:
            raise HTTPException(status_code=403 if isinstance(exc, SecurityError) else 404, detail=str(exc)) from exc
        if target.is_dir():
            raise HTTPException(status_code=400, detail="Cannot read a directory")
        text = target.read_text(encoding="utf-8", errors="replace")[:150_000]
        return {"path": rt.sandbox.relative(target), "content": rt.redactor.redact(text)}

    @app.post("/sessions/{session_id}/upload")
    async def session_upload(
        session_id: str,
        file: UploadFile = File(...),
    ) -> dict[str, Any]:
        rt = await broker.get_or_create_runtime(session_id)
        safe_name = os.path.basename(file.filename or f"upload_{int(time.time())}.bin")
        dest_rel = f".envo_uploads/{safe_name}"
        try:
            dest = rt.sandbox.resolve(dest_rel)
        except SecurityError as exc:
            raise HTTPException(status_code=403, detail=str(exc)) from exc
        data = await file.read()
        if len(data) > 25 * 1024 * 1024:
            raise HTTPException(status_code=413, detail="Upload exceeds 25MB limit")
        dest.parent.mkdir(parents=True, exist_ok=True)
        dest.write_bytes(data)
        mime_type = (file.content_type or mimetypes.guess_type(str(dest))[0] or "application/octet-stream").strip()
        kind = classify_file_kind(dest, mime_type)
        return {
            "path": rt.sandbox.relative(dest),
            "name": dest.name,
            "mime_type": mime_type,
            "size": len(data),
            "kind": kind,
        }

    @app.get("/sessions/{session_id}/download")
    async def session_download(
        session_id: str,
        path: str = Query(...),
    ) -> FileResponse:
        rt = await broker.get_or_create_runtime(session_id)
        try:
            target = rt.sandbox.resolve(path, must_exist=True)
        except (SecurityError, FileNotFoundError) as exc:
            raise HTTPException(status_code=403 if isinstance(exc, SecurityError) else 404, detail=str(exc)) from exc
        if target.is_dir():
            raise HTTPException(status_code=400, detail="Cannot download a directory")
        mime_type = mimetypes.guess_type(str(target))[0] or "application/octet-stream"
        return FileResponse(
            path=str(target),
            media_type=mime_type,
            filename=target.name,
        )

    @app.get("/sessions/{session_id}/previews")
    async def list_session_previews(session_id: str) -> dict[str, Any]:
        rt = await broker.get_or_create_runtime(session_id)
        extra_ports: list[int] = []
        for t in rt.tasks.list_tasks():
            if t.get("status") == "running":
                tail_text = "\n".join(t.get("tail") or [])
                extra_ports.extend(extract_local_ports_from_text(tail_text, exclude_port=cfg.envo_port))
        detected = await previews.scan_local_dev_ports(extra_ports=extra_ports)
        static_entry = previews.detect_static_entry(rt.workspace_root)
        return {
            "previews": previews.list_session_previews(session_id),
            "detected_ports": detected,
            "static_entry": static_entry or "",
        }

    @app.post("/sessions/{session_id}/preview/open")
    async def open_session_preview(session_id: str, body: OpenPreviewRequest) -> dict[str, Any]:
        rt = await broker.get_or_create_runtime(session_id)
        try:
            if body.port is not None:
                entry = previews.open_port_preview(
                    session_id=session_id,
                    port=body.port,
                    title=body.title,
                )
            else:
                target = rt.sandbox.resolve(body.path or ".", allow_sensitive=True, must_exist=True)
                entry = previews.open_static_preview(
                    session_id=session_id,
                    target_path=target,
                    title=body.title,
                )
        except (ValueError, SecurityError, FileNotFoundError) as exc:
            raise HTTPException(status_code=400, detail=str(exc)) from exc
        return {"preview": entry.to_dict()}

    @app.delete("/sessions/{session_id}/previews/{preview_id}")
    async def delete_session_preview(session_id: str, preview_id: str) -> dict[str, Any]:
        closed = previews.close_preview(session_id, preview_id)
        return {"closed": closed, "preview_id": preview_id}

    @app.get("/token-audit")
    async def global_token_audit(
        all_sessions: bool = Query(default=False),
        format: str = Query(default="json"),
    ) -> Any:
        report = await asyncio.to_thread(
            compute_token_audit,
            cfg.db_path,
            all_sessions=all_sessions,
        )
        if format.lower() in {"md", "markdown", "text"}:
            return {"markdown": format_token_audit_markdown(report), "report": report}
        return report

    @app.get("/sessions/{session_id}/token-audit")
    async def session_token_audit(
        session_id: str,
        format: str = Query(default="json"),
    ) -> Any:
        report = await asyncio.to_thread(
            compute_token_audit,
            cfg.db_path,
            session_id=session_id,
        )
        if format.lower() in {"md", "markdown", "text"}:
            return {"markdown": format_token_audit_markdown(report), "report": report}
        return report

    @app.get("/sessions/{session_id}/memory")
    async def get_session_memory(session_id: str) -> dict[str, Any]:
        rt = await broker.get_or_create_runtime(session_id)
        content, exists, filename = read_envo_md_raw(rt.workspace_root)
        return {
            "filename": filename,
            "exists": exists,
            "content": content,
        }

    @app.put("/sessions/{session_id}/memory")
    async def update_session_memory(session_id: str, body: UpdateMemoryRequest) -> dict[str, Any]:
        rt = await broker.get_or_create_runtime(session_id)
        saved = save_envo_md(rt.workspace_root, body.content)
        rt.reload_memory()
        return {
            "filename": "ENVO.md",
            "exists": True,
            "content": saved,
        }

    @app.post("/sessions/{session_id}/memory/init")
    async def init_session_memory(session_id: str) -> dict[str, Any]:
        rt = await broker.get_or_create_runtime(session_id)
        await asyncio.to_thread(rt.repo_map.build)
        repo_text = await asyncio.to_thread(rt.repo_map.render, max_chars=3000)
        generated = generate_envo_md(rt.workspace_root, repo_text)
        rt.reload_memory()
        return {
            "filename": "ENVO.md",
            "exists": True,
            "content": generated,
        }

    @app.get("/sessions/{session_id}/commands")
    async def list_session_commands(session_id: str) -> dict[str, Any]:
        rt = await broker.get_or_create_runtime(session_id)
        return {
            "commands": list_custom_commands_meta(rt.workspace_root),
        }

    @app.get("/sessions/{session_id}/context")
    async def get_session_context(session_id: str) -> dict[str, Any]:
        rt = await broker.get_or_create_runtime(session_id)
        return await rt.get_context_breakdown()

    @app.get("/sessions/{session_id}/screenshots/{filename}")
    async def get_session_screenshot(session_id: str, filename: str) -> FileResponse:
        rt = await broker.get_or_create_runtime(session_id)
        fpath = rt.visual_tester.resolve_screenshot_path(filename)
        if not fpath:
            raise HTTPException(status_code=404, detail="Screenshot not found")
        return FileResponse(path=str(fpath), media_type="image/png", filename=fpath.name)

    @app.get("/sessions/{session_id}/mcp/servers")
    async def list_mcp_servers(session_id: str) -> dict[str, Any]:
        rt = await broker.get_or_create_runtime(session_id)
        if not rt._mcp_loaded:
            await rt.mcp.reload_and_discover()
            rt._mcp_loaded = True
        return {
            "servers": rt.mcp.list_servers_with_status(),
            "templates": MCP_STARTER_TEMPLATES,
        }

    @app.post("/sessions/{session_id}/mcp/servers")
    async def upsert_mcp_server(session_id: str, body: UpsertMcpServerRequest) -> dict[str, Any]:
        rt = await broker.get_or_create_runtime(session_id)
        clean_name = "".join(ch if (ch.isalnum() or ch in {"-", "_"}) else "-" for ch in body.name.strip().lower()).strip("-")
        if not clean_name:
            raise HTTPException(status_code=400, detail="Server name must contain letters or numbers.")
        transport = body.transport if body.transport in {"stdio", "http", "sse"} else "stdio"
        cfg_item = McpServerConfig(
            name=clean_name,
            transport=transport,  # type: ignore[arg-type]
            command=[c for c in body.command if c.strip()],
            url=(body.url or "").strip() or None,
            headers=dict(body.headers),
            env=dict(body.env),
            enabled=bool(body.enabled),
        )
        servers = await rt.mcp.upsert_server(cfg_item)
        rt._mcp_loaded = True
        return {"servers": servers, "templates": MCP_STARTER_TEMPLATES}

    @app.delete("/sessions/{session_id}/mcp/servers/{name}")
    async def delete_mcp_server(session_id: str, name: str) -> dict[str, Any]:
        rt = await broker.get_or_create_runtime(session_id)
        servers = await rt.mcp.delete_server(name)
        rt._mcp_loaded = True
        return {"servers": servers, "templates": MCP_STARTER_TEMPLATES}

    @app.post("/sessions/{session_id}/mcp/servers/{name}/toggle")
    async def toggle_mcp_server(session_id: str, name: str, body: ToggleMcpServerRequest) -> dict[str, Any]:
        rt = await broker.get_or_create_runtime(session_id)
        servers = await rt.mcp.toggle_server(name, body.enabled)
        rt._mcp_loaded = True
        return {"servers": servers, "templates": MCP_STARTER_TEMPLATES}

    @app.post("/sessions/{session_id}/mcp/reload")
    async def reload_mcp_servers(session_id: str) -> dict[str, Any]:
        rt = await broker.get_or_create_runtime(session_id)
        await rt.mcp.reload_and_discover()
        rt._mcp_loaded = True
        return {"servers": rt.mcp.list_servers_with_status(), "templates": MCP_STARTER_TEMPLATES}

    @app.websocket("/ws/{session_id}")
    async def websocket_session(
        websocket: WebSocket,
        session_id: str,
        after_seq: int = Query(default=0),
    ) -> None:
        # EnvoAuthMiddleware already authenticated the Bearer token prior to entering this handler.
        sess = await storage.get_session(session_id)
        if not sess:
            await websocket.close(code=4404, reason="Session not found")
            return

        await websocket.accept()
        rt = await broker.get_or_create_runtime(session_id)
        broker.attach_socket(session_id, websocket)
        terminal_procs: dict[str, asyncio.subprocess.Process] = {}

        try:
            # Only replay delta events on genuine mid-session reconnects (after_seq > 0).
            # Fresh opens (after_seq <= 0) already synced full history via GET /sessions/{id},
            # so replaying ancient events would re-stream old outputs and duplicate messages.
            missed: list[dict[str, Any]] = []
            if after_seq > 0:
                missed = await storage.get_events_after(session_id, after_seq)
                # Cap reconnect replay so slow mobile/Tailscale links never stall on hundreds of old events
                for ev in missed[-120:]:
                    await websocket.send_json(ev)
            latest_seq = await storage.get_latest_seq(session_id)
            snapshot_seq = max(latest_seq, missed[-1]["seq"] if missed else max(0, after_seq))

            # Send current state snapshot
            session_artifacts = await storage.list_artifacts(session_id)
            mb_row = await storage.get_memory_bank(session_id)
            mb_summary = str(mb_row.get("summary") or "") if mb_row else ""
            await websocket.send_json(
                {
                    "seq": snapshot_seq,
                    "type": "session_state",
                    "session_id": session_id,
                    "mode": rt.permissions.mode,
                    "model": rt.active_model,
                    "fast_model": llm.fast_model(),
                    "planner_model": llm.planner_model(),
                    "available_models": llm.get_cached_models(),
                    "thinking_enabled": rt.thinking_enabled,
                    "dynamic_context_enabled": rt.dynamic_context_enabled,
                    "effective_context_tokens": rt.effective_context_tokens,
                    "configured_max_context_tokens": int(cfg.envo_max_context_tokens),
                    "context_tier": rt.active_context_tier,
                    "auto_prune_enabled": rt.auto_prune_enabled,
                    "memory_bank_summary": mb_summary,
                    "memory_bank_tokens": max(1, len(mb_summary) // 4) if mb_summary.strip() else 0,
                    "pruned_messages": int(mb_row.get("pruned_messages") or 0) if mb_row else 0,
                    "pruned_turns": int(mb_row.get("pruned_turns") or 0) if mb_row else 0,
                    "tokens_saved": int(mb_row.get("tokens_saved") or 0) if mb_row else 0,
                    "full_rdp_access": cfg.envo_full_rdp_access,
                    "todos": rt.todos,
                    "tasks": [
                        {
                            "id": t.get("id"),
                            "command": str(t.get("command") or "")[:120],
                            "status": t.get("status"),
                            "exit_code": t.get("exit_code"),
                        }
                        for t in rt.tasks.list_tasks()
                    ],
                    "artifacts": session_artifacts,
                    "previews": previews.list_session_previews(session_id),
                    "running": rt.active_turn_task is not None and not rt.active_turn_task.done(),
                }
            )

            while True:
                raw = await websocket.receive_text()
                try:
                    msg = json.loads(raw)
                except json.JSONDecodeError:
                    await websocket.send_json({"type": "error", "message": "Invalid JSON payload"})
                    continue

                mtype = msg.get("type")
                if mtype == "ping":
                    await websocket.send_json({"type": "pong", "ts": time.time()})
                elif mtype in {"user_message", "slash_command"}:
                    text = str(msg.get("text", "")).strip()
                    attachments = msg.get("attachments") if isinstance(msg.get("attachments"), list) else []
                    if text or attachments:
                        if rt.active_turn_task and not rt.active_turn_task.done():
                            await websocket.send_json({"type": "error", "message": "Turn already in progress. Stop it first."})
                        else:
                            # Run detached so turn continues 24/7 even if the phone disconnects or app closes
                            rt.active_turn_task = asyncio.create_task(
                                rt.handle_user_input(text, attachments=attachments)
                            )
                elif mtype == "cancel":
                    await rt.cancel_turn()
                elif mtype == "approval_response":
                    rt.resolve_approval(
                        str(msg.get("approval_id", "")),
                        str(msg.get("decision", "deny")),
                        msg.get("pattern"),
                    )
                elif mtype == "plan_response":
                    rt.resolve_plan(
                        str(msg.get("decision", "reject")),
                        str(msg.get("feedback", "")),
                    )
                elif mtype == "set_mode":
                    await rt.set_permission_mode(str(msg.get("mode", "ask")))
                elif mtype == "set_model":
                    await rt.set_model(str(msg.get("model", "fast")))
                elif mtype == "set_thinking":
                    await rt.set_thinking(bool(msg.get("enabled", True)))
                elif mtype == "set_dynamic_context":
                    await rt.set_dynamic_context(bool(msg.get("enabled", True)))
                elif mtype == "set_auto_prune":
                    await rt.set_auto_prune(bool(msg.get("enabled", True)))
                elif mtype == "kill_task":
                    tid = str(msg.get("task_id", ""))
                    if tid:
                        try:
                            updated = await rt.tasks.kill(tid)
                            await rt.emit_event("task_update", {"task": updated})
                        except KeyError:
                            pass
                elif mtype == "kill_all_tasks":
                    killed_list = await rt.tasks.kill_all()
                    for updated in killed_list:
                        await rt.emit_event("task_update", {"task": updated})
                elif mtype == "stop_shell":
                    await rt.cancel_turn()
                elif mtype == "terminal_run":
                    run_id = str(msg.get("run_id") or f"term-{int(time.time() * 1000)}")
                    command = str(msg.get("command") or "").strip()
                    if command:
                        existing_proc = terminal_procs.get(run_id)
                        if existing_proc is not None:
                            await _kill_process_tree(existing_proc)

                        async def _run_interactive_cmd(rid: str, cmd_str: str) -> None:
                            t0 = time.monotonic()
                            shell_kind = detect_shell_kind(cfg.envo_shell)
                            if shell_kind == "powershell":
                                argv = ["powershell", "-NoProfile", "-NonInteractive", "-Command", cmd_str]
                            elif shell_kind == "wsl":
                                argv = ["wsl", "bash", "-lc", cmd_str]
                            else:
                                argv = ["bash", "-lc", cmd_str]
                            try:
                                proc = await asyncio.create_subprocess_exec(
                                    *argv,
                                    cwd=str(rt.workspace_root),
                                    stdout=asyncio.subprocess.PIPE,
                                    stderr=asyncio.subprocess.STDOUT,
                                    env=build_shell_env(),
                                    **_isolated_subprocess_kwargs(),
                                )
                                terminal_procs[rid] = proc
                                assert proc.stdout is not None
                                while True:
                                    chunk_b = await proc.stdout.read(2048)
                                    if not chunk_b:
                                        break
                                    text_chunk = rt.redactor.redact(chunk_b.decode("utf-8", errors="replace"))
                                    try:
                                        await websocket.send_json(
                                            {"type": "terminal_chunk", "run_id": rid, "text": text_chunk}
                                        )
                                    except Exception:
                                        break
                                code = await proc.wait()
                                duration_ms = int((time.monotonic() - t0) * 1000)
                                try:
                                    await websocket.send_json(
                                        {
                                            "type": "terminal_done",
                                            "run_id": rid,
                                            "exit_code": int(code or 0),
                                            "duration_ms": duration_ms,
                                        }
                                    )
                                except Exception:
                                    pass
                            except Exception as exc:
                                try:
                                    await websocket.send_json(
                                        {
                                            "type": "terminal_chunk",
                                            "run_id": rid,
                                            "text": f"\n[terminal error] {exc}\n",
                                        }
                                    )
                                    await websocket.send_json(
                                        {
                                            "type": "terminal_done",
                                            "run_id": rid,
                                            "exit_code": 1,
                                            "duration_ms": int((time.monotonic() - t0) * 1000),
                                        }
                                    )
                                except Exception:
                                    pass
                            finally:
                                terminal_procs.pop(rid, None)

                        asyncio.create_task(_run_interactive_cmd(run_id, command))
                elif mtype == "terminal_cancel":
                    rid = str(msg.get("run_id") or "")
                    if rid and rid in terminal_procs:
                        await _kill_process_tree(terminal_procs.pop(rid, None))
                    elif not rid:
                        for key in list(terminal_procs.keys()):
                            await _kill_process_tree(terminal_procs.pop(key, None))
        except WebSocketDisconnect:
            # Detach socket without cancelling the in-flight turn
            broker.detach_socket(session_id, websocket)
        finally:
            for key in list(terminal_procs.keys()):
                await _kill_process_tree(terminal_procs.pop(key, None))
            broker.detach_socket(session_id, websocket)

    # ------------------------------------------------------------------
    # Universal Ticket-Authorized Live Preview Reverse Proxy (HTTP + WS)
    # ------------------------------------------------------------------
    _PROXY_METHODS = ["GET", "POST", "PUT", "PATCH", "DELETE", "HEAD", "OPTIONS"]

    @app.api_route("/p/{ticket}", methods=_PROXY_METHODS)
    async def preview_proxy_root(request: Request, ticket: str) -> Response:
        entry = previews.resolve_ticket(ticket)
        if not entry:
            raise HTTPException(status_code=404, detail="Preview session expired or not found.")
        return await previews.proxy_http(request, entry, "", set_cookie=True)

    @app.api_route("/p/{ticket}/{subpath:path}", methods=_PROXY_METHODS)
    async def preview_proxy_subpath(request: Request, ticket: str, subpath: str) -> Response:
        entry = previews.resolve_ticket(ticket)
        if not entry:
            raise HTTPException(status_code=404, detail="Preview session expired or not found.")
        return await previews.proxy_http(request, entry, subpath, set_cookie=True)

    @app.websocket("/p/{ticket}")
    async def preview_ws_root(websocket: WebSocket, ticket: str) -> None:
        entry = previews.resolve_ticket(ticket)
        if not entry:
            await websocket.close(code=4404, reason="Preview expired")
            return
        await previews.proxy_websocket(websocket, entry, "")

    @app.websocket("/p/{ticket}/{subpath:path}")
    async def preview_ws_subpath(websocket: WebSocket, ticket: str, subpath: str) -> None:
        entry = previews.resolve_ticket(ticket)
        if not entry:
            await websocket.close(code=4404, reason="Preview expired")
            return
        await previews.proxy_websocket(websocket, entry, subpath)

    # Cookie-scoped root-relative asset proxy for Vite/React/Next.js/SPA sub-resources (/assets/*, /_next/*, /api/*)
    @app.websocket("/{subpath:path}")
    async def preview_ws_cookie_fallback(websocket: WebSocket, subpath: str) -> None:
        full_path = f"/{subpath}"
        if is_envo_reserved_path(full_path):
            await websocket.close(code=4403, reason="Forbidden")
            return
        ticket = getattr(websocket.state, "preview_ticket", None)
        entry = previews.resolve_ticket(ticket)
        if not entry:
            await websocket.close(code=4404, reason="Not found")
            return
        await previews.proxy_websocket(websocket, entry, subpath)

    @app.api_route("/{subpath:path}", methods=_PROXY_METHODS)
    async def preview_http_cookie_fallback(request: Request, subpath: str) -> Response:
        full_path = f"/{subpath}"
        if is_envo_reserved_path(full_path):
            raise HTTPException(status_code=404, detail="Not found")
        ticket = getattr(request.state, "preview_ticket", None)
        entry = previews.resolve_ticket(ticket)
        if not entry:
            raise HTTPException(status_code=404, detail="Not found")
        return await previews.proxy_http(request, entry, subpath, set_cookie=False)

    return app


app = create_app()
