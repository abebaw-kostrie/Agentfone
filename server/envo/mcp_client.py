"""Async MCP client supporting stdio and HTTP/SSE servers, namespacing tools as mcp__<server>__<tool>."""

from __future__ import annotations

import asyncio
import json
import os
import time
from dataclasses import dataclass, field
from pathlib import Path
from typing import Any

import httpx

from envo.config import McpServerConfig, load_project_settings, save_project_settings


@dataclass
class McpToolSpec:
    server_name: str
    tool_name: str
    namespaced_name: str
    description: str
    input_schema: dict[str, Any]


@dataclass
class McpServerStatus:
    name: str
    transport: str
    enabled: bool
    status: str  # "connected" | "error" | "disabled" | "idle"
    tool_count: int = 0
    latency_ms: int = 0
    error: str = ""
    tools: list[dict[str, Any]] = field(default_factory=list)


MCP_STARTER_TEMPLATES: list[dict[str, Any]] = [
    {
        "id": "github",
        "name": "github",
        "title": "GitHub",
        "category": "Code & PRs",
        "description": "Search repos, inspect issues/PRs, read diffs, and manage branches.",
        "transport": "stdio",
        "command": ["npx", "-y", "@modelcontextprotocol/server-github"],
        "url": "",
        "env_hints": ["GITHUB_PERSONAL_ACCESS_TOKEN"],
    },
    {
        "id": "playwright",
        "name": "playwright",
        "title": "Playwright Browser",
        "category": "Browser",
        "description": "Automate browser navigation, DOM inspection, clicks, and visual testing.",
        "transport": "stdio",
        "command": ["npx", "-y", "@playwright/mcp@latest"],
        "url": "",
        "env_hints": [],
    },
    {
        "id": "sqlite",
        "name": "sqlite",
        "title": "SQLite Database",
        "category": "Database",
        "description": "Run read/write SQL queries and inspect local SQLite database schemas.",
        "transport": "stdio",
        "command": ["uvx", "mcp-server-sqlite", "--db-path", "./data.db"],
        "url": "",
        "env_hints": [],
    },
    {
        "id": "postgres",
        "name": "postgres",
        "title": "PostgreSQL",
        "category": "Database",
        "description": "Query schemas, tables, and records in a PostgreSQL database.",
        "transport": "stdio",
        "command": ["npx", "-y", "@modelcontextprotocol/server-postgres", "postgresql://localhost/mydb"],
        "url": "",
        "env_hints": [],
    },
    {
        "id": "context7",
        "name": "context7",
        "title": "Context7 Docs",
        "category": "Docs",
        "description": "Fetch live, up-to-date library and framework API documentation.",
        "transport": "stdio",
        "command": ["npx", "-y", "@upstash/context7-mcp@latest"],
        "url": "",
        "env_hints": [],
    },
    {
        "id": "custom_http",
        "name": "custom-http",
        "title": "Remote HTTP / SSE Server",
        "category": "Remote",
        "description": "Connect to any remote MCP endpoint over HTTP JSON-RPC or SSE.",
        "transport": "http",
        "command": [],
        "url": "https://your-mcp-server.example.com/mcp",
        "env_hints": [],
    },
]


class McpClientManager:
    """Connects to configured MCP servers, lists tools, manages CRUD persistence, and executes tool calls."""

    def __init__(self, workspace_root: Path) -> None:
        self.workspace_root = workspace_root
        self._servers: dict[str, McpServerConfig] = {}
        self._all_configs: list[McpServerConfig] = []
        self._statuses: dict[str, McpServerStatus] = {}
        self._tools: dict[str, McpToolSpec] = {}
        self._http = httpx.AsyncClient(timeout=30.0)
        self._rpc_id = 0

    def _next_id(self) -> int:
        self._rpc_id += 1
        return self._rpc_id

    async def reload_and_discover(self) -> list[McpToolSpec]:
        settings = load_project_settings(self.workspace_root)
        self._all_configs = list(settings.mcp_servers)
        self._servers = {s.name: s for s in self._all_configs if s.enabled}
        self._tools.clear()
        self._statuses.clear()

        for cfg in self._all_configs:
            if not cfg.enabled:
                self._statuses[cfg.name] = McpServerStatus(
                    name=cfg.name,
                    transport=cfg.transport,
                    enabled=False,
                    status="disabled",
                )
                continue
            t0 = time.monotonic()
            try:
                discovered = await self._discover_server(cfg)
                elapsed_ms = int((time.monotonic() - t0) * 1000)
                for spec in discovered:
                    self._tools[spec.namespaced_name] = spec
                self._statuses[cfg.name] = McpServerStatus(
                    name=cfg.name,
                    transport=cfg.transport,
                    enabled=True,
                    status="connected",
                    tool_count=len(discovered),
                    latency_ms=elapsed_ms,
                    tools=[
                        {
                            "name": s.tool_name,
                            "namespaced_name": s.namespaced_name,
                            "description": s.description,
                        }
                        for s in discovered
                    ],
                )
            except Exception as exc:
                elapsed_ms = int((time.monotonic() - t0) * 1000)
                self._statuses[cfg.name] = McpServerStatus(
                    name=cfg.name,
                    transport=cfg.transport,
                    enabled=True,
                    status="error",
                    latency_ms=elapsed_ms,
                    error=str(exc)[:240],
                )
        return list(self._tools.values())

    async def upsert_server(self, cfg: McpServerConfig) -> list[dict[str, Any]]:
        settings = load_project_settings(self.workspace_root)
        remaining = [s for s in settings.mcp_servers if s.name != cfg.name]
        remaining.append(cfg)
        settings.mcp_servers = remaining
        save_project_settings(self.workspace_root, settings)
        await self.reload_and_discover()
        return self.list_servers_with_status()

    async def delete_server(self, name: str) -> list[dict[str, Any]]:
        settings = load_project_settings(self.workspace_root)
        settings.mcp_servers = [s for s in settings.mcp_servers if s.name != name]
        save_project_settings(self.workspace_root, settings)
        await self.reload_and_discover()
        return self.list_servers_with_status()

    async def toggle_server(self, name: str, enabled: bool) -> list[dict[str, Any]]:
        settings = load_project_settings(self.workspace_root)
        for s in settings.mcp_servers:
            if s.name == name:
                s.enabled = bool(enabled)
        save_project_settings(self.workspace_root, settings)
        await self.reload_and_discover()
        return self.list_servers_with_status()

    def list_servers_with_status(self) -> list[dict[str, Any]]:
        if not self._all_configs:
            self._all_configs = list(load_project_settings(self.workspace_root).mcp_servers)
        out: list[dict[str, Any]] = []
        for cfg in self._all_configs:
            st = self._statuses.get(cfg.name)
            out.append(
                {
                    "name": cfg.name,
                    "transport": cfg.transport,
                    "command": cfg.command,
                    "url": cfg.url or "",
                    "headers": cfg.headers,
                    "env_keys": sorted(cfg.env.keys()),
                    "enabled": cfg.enabled,
                    "status": st.status if st else ("disabled" if not cfg.enabled else "idle"),
                    "tool_count": st.tool_count if st else 0,
                    "latency_ms": st.latency_ms if st else 0,
                    "error": st.error if st else "",
                    "tools": st.tools if st else [],
                }
            )
        return out

    async def _discover_server(self, cfg: McpServerConfig) -> list[McpToolSpec]:
        if cfg.transport == "stdio" and cfg.command:
            resp = await self._stdio_rpc(cfg, "tools/list", {})
        elif cfg.transport in {"http", "sse"} and cfg.url:
            resp = await self._http_rpc(cfg, "tools/list", {})
        else:
            raise ValueError(f"MCP server '{cfg.name}' is missing command or url for transport '{cfg.transport}'")

        if isinstance(resp, dict) and "error" in resp:
            raise RuntimeError(str(resp["error"]))
        raw_tools = resp.get("result", {}).get("tools", []) if isinstance(resp, dict) else []
        specs: list[McpToolSpec] = []
        for item in raw_tools:
            name = item.get("name", "")
            if not name:
                continue
            ns = f"mcp__{cfg.name}__{name}"
            specs.append(
                McpToolSpec(
                    server_name=cfg.name,
                    tool_name=name,
                    namespaced_name=ns,
                    description=item.get("description", f"MCP tool {name} from {cfg.name}"),
                    input_schema=item.get("inputSchema", {"type": "object", "properties": {}}),
                )
            )
        return specs

    async def call_tool(self, namespaced_name: str, arguments: dict[str, Any]) -> str:
        spec = self._tools.get(namespaced_name)
        if not spec:
            raise KeyError(f"Unknown MCP tool: {namespaced_name}")
        cfg = self._servers[spec.server_name]
        params = {"name": spec.tool_name, "arguments": arguments}
        if cfg.transport == "stdio":
            resp = await self._stdio_rpc(cfg, "tools/call", params)
        else:
            resp = await self._http_rpc(cfg, "tools/call", params)
        if "error" in resp:
            return f"MCP error: {json.dumps(resp['error'])}"
        result = resp.get("result", resp)
        if isinstance(result, dict) and "content" in result:
            parts = []
            for block in result["content"]:
                if isinstance(block, dict) and block.get("type") == "text":
                    parts.append(str(block.get("text", "")))
                else:
                    parts.append(json.dumps(block))
            return "\n".join(parts)
        return json.dumps(result, indent=2)

    async def _stdio_rpc(self, cfg: McpServerConfig, method: str, params: dict[str, Any]) -> dict[str, Any]:
        env = {**os.environ, **cfg.env}
        proc = await asyncio.create_subprocess_exec(
            *cfg.command,
            cwd=str(self.workspace_root),
            stdin=asyncio.subprocess.PIPE,
            stdout=asyncio.subprocess.PIPE,
            stderr=asyncio.subprocess.PIPE,
            env=env,
        )
        assert proc.stdin is not None and proc.stdout is not None
        init_req = {
            "jsonrpc": "2.0",
            "id": self._next_id(),
            "method": "initialize",
            "params": {"protocolVersion": "2024-11-05", "capabilities": {}, "clientInfo": {"name": "envo-agent", "version": "1.0"}},
        }
        initialized_notif = {"jsonrpc": "2.0", "method": "notifications/initialized", "params": {}}
        req_id = self._next_id()
        call_req = {"jsonrpc": "2.0", "id": req_id, "method": method, "params": params}
        payload = (
            json.dumps(init_req) + "\n" + json.dumps(initialized_notif) + "\n" + json.dumps(call_req) + "\n"
        ).encode("utf-8")
        try:
            stdout_b, stderr_b = await asyncio.wait_for(proc.communicate(payload), timeout=25.0)
        finally:
            if proc.returncode is None:
                proc.kill()
        for line in stdout_b.decode("utf-8", errors="replace").splitlines():
            line = line.strip()
            if not line:
                continue
            try:
                parsed = json.loads(line)
                if parsed.get("id") == req_id:
                    return parsed
            except json.JSONDecodeError:
                continue
        err_tail = stderr_b.decode("utf-8", errors="replace").strip()[-240:]
        return {"error": err_tail or "No valid JSON-RPC response from stdio MCP server"}

    async def _http_rpc(self, cfg: McpServerConfig, method: str, params: dict[str, Any]) -> dict[str, Any]:
        assert cfg.url is not None
        req = {"jsonrpc": "2.0", "id": self._next_id(), "method": method, "params": params}
        headers = {"Accept": "application/json, text/event-stream", **cfg.headers}
        resp = await self._http.post(cfg.url, json=req, headers=headers)
        resp.raise_for_status()
        text = resp.text.strip()
        if text.startswith("data:") or "\ndata:" in text:
            for line in text.splitlines():
                if line.startswith("data:"):
                    body = line[5:].strip()
                    if body and body != "[DONE]":
                        try:
                            return json.loads(body)
                        except json.JSONDecodeError:
                            continue
        return resp.json()

    def openai_tool_schemas(self) -> list[dict[str, Any]]:
        schemas: list[dict[str, Any]] = []
        for spec in self._tools.values():
            schemas.append(
                {
                    "type": "function",
                    "function": {
                        "name": spec.namespaced_name,
                        "description": spec.description,
                        "parameters": spec.input_schema,
                    },
                }
            )
        return schemas

    def summary(self) -> list[dict[str, Any]]:
        return [
            {
                "server": s.server_name,
                "tool": s.tool_name,
                "namespaced_name": s.namespaced_name,
                "description": s.description,
            }
            for s in self._tools.values()
        ]

    async def close(self) -> None:
        await self._http.aclose()
