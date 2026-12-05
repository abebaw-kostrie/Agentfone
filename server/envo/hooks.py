"""PreToolUse / PostToolUse / Stop lifecycle hooks loaded from .envo/settings.json."""

from __future__ import annotations

import asyncio
import fnmatch
import json
import os
from dataclasses import dataclass
from pathlib import Path
from typing import Any

from envo.config import HookDefinition, load_project_settings


@dataclass
class HookResult:
    blocked: bool = False
    annotation: str = ""


class HookRunner:
    def __init__(self, workspace_root: Path) -> None:
        self.workspace_root = workspace_root

    async def run(self, event: str, payload: dict[str, Any], tool_name: str = "*") -> HookResult:
        project_settings = load_project_settings(self.workspace_root)
        hooks: list[HookDefinition] = project_settings.hooks.get(event, [])
        annotations: list[str] = []

        for hook in hooks:
            if not any(t == "*" or fnmatch.fnmatch(tool_name, t) for t in hook.tools):
                continue
            try:
                proc = await asyncio.create_subprocess_shell(
                    hook.command,
                    cwd=str(self.workspace_root),
                    stdin=asyncio.subprocess.PIPE,
                    stdout=asyncio.subprocess.PIPE,
                    stderr=asyncio.subprocess.PIPE,
                    env={**os.environ, "ENVO_HOOK_EVENT": event, "ENVO_TOOL_NAME": tool_name},
                )
                stdout_b, stderr_b = await asyncio.wait_for(
                    proc.communicate(json.dumps(payload).encode("utf-8")),
                    timeout=hook.timeout_sec,
                )
                stdout = stdout_b.decode("utf-8", errors="replace").strip()
                stderr = stderr_b.decode("utf-8", errors="replace").strip()
                if proc.returncode != 0:
                    return HookResult(
                        blocked=True,
                        annotation=stderr or stdout or f"Blocked by {event} hook (exit {proc.returncode})",
                    )
                if stdout:
                    annotations.append(stdout)
            except asyncio.TimeoutError:
                annotations.append(f"[Hook '{hook.command}' timed out after {hook.timeout_sec}s]")
            except Exception as exc:
                annotations.append(f"[Hook error: {exc}]")

        return HookResult(blocked=False, annotation="\n".join(annotations))
