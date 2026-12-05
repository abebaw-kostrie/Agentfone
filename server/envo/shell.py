"""Persistent shell session (PowerShell on Windows, Bash on Linux/WSL) and background task manager."""

from __future__ import annotations

import asyncio
import os
import platform
import shutil
import signal
import subprocess
import sys
import time
import uuid
from collections import deque
from dataclasses import dataclass, field
from pathlib import Path
from typing import Any

_STREAM_LIMIT_BYTES = 4 * 1024 * 1024  # 4 MB per line to prevent LimitOverrunError on verbose commands


def detect_shell_kind(preference: str = "auto") -> str:
    if preference in {"powershell", "bash", "wsl"}:
        return preference
    if platform.system().lower() == "windows":
        return "powershell"
    return "bash"


def _isolated_subprocess_kwargs() -> dict[str, Any]:
    """Isolate child shells from the uvicorn server's console/process group so terminal commands cannot kill the server."""
    if platform.system().lower() == "windows":
        flags = getattr(subprocess, "CREATE_NEW_PROCESS_GROUP", 0) | getattr(subprocess, "CREATE_NO_WINDOW", 0)
        return {"creationflags": flags} if flags else {}
    return {"start_new_session": True}


async def _kill_process_tree(proc: asyncio.subprocess.Process | None) -> None:
    """Terminate a child shell and all its descendant processes cleanly without affecting the Envo server."""
    if proc is None or proc.returncode is not None:
        return
    pid = proc.pid
    if platform.system().lower() == "windows" and pid:
        try:
            killer = await asyncio.create_subprocess_exec(
                "taskkill",
                "/F",
                "/T",
                "/PID",
                str(pid),
                stdout=asyncio.subprocess.DEVNULL,
                stderr=asyncio.subprocess.DEVNULL,
                creationflags=getattr(subprocess, "CREATE_NO_WINDOW", 0),
            )
            await asyncio.wait_for(killer.wait(), timeout=4.0)
        except Exception:
            pass
    elif pid:
        try:
            os.killpg(pid, signal.SIGTERM)
        except Exception:
            pass
    if proc.returncode is None:
        try:
            proc.terminate()
            await asyncio.wait_for(proc.wait(), timeout=2.0)
        except Exception:
            try:
                if platform.system().lower() != "windows" and pid:
                    os.killpg(pid, signal.SIGKILL)
            except Exception:
                pass
            try:
                proc.kill()
                await asyncio.wait_for(proc.wait(), timeout=2.0)
            except Exception:
                pass


def resolve_base_python() -> str:
    """Return the verified base Python interpreter that backs the Envo server runtime."""
    base_prefix = Path(getattr(sys, "base_prefix", sys.prefix))
    is_win = platform.system().lower() == "windows"
    candidates = (
        [base_prefix / "python.exe", Path(sys.executable)]
        if is_win
        else [base_prefix / "bin" / "python3", base_prefix / "bin" / "python", Path(sys.executable)]
    )
    for cand in candidates:
        if cand.exists() and cand.is_file():
            return str(cand)
    return sys.executable


def build_shell_env() -> dict[str, str]:
    """Build a child shell env with the verified base Python first on PATH (bypassing broken stubs/pre-releases)."""
    env = dict(os.environ)
    env["PYTHONUNBUFFERED"] = "1"
    env["PYTHONUTF8"] = "1"
    env["TERM"] = "dumb"

    # Prevent child project commands from polluting the Envo server's own .venv
    env.pop("VIRTUAL_ENV", None)
    env.pop("VIRTUAL_ENV_PROMPT", None)

    base_py = Path(resolve_base_python())
    env["ENVO_PYTHON_EXE"] = str(base_py)
    env["ENVO_SERVER_PID"] = str(os.getpid())

    prepend_dirs: list[str] = []
    py_dir = base_py.parent
    if py_dir.exists():
        prepend_dirs.append(str(py_dir))
    if platform.system().lower() == "windows":
        scripts_dir = py_dir / "Scripts"
        if scripts_dir.exists():
            prepend_dirs.append(str(scripts_dir))
        py_manager_dir = Path(r"C:\Program Files\PyManager")
        if py_manager_dir.exists():
            prepend_dirs.append(str(py_manager_dir))

    # Preserve Windows' case-insensitive Path key without duplicating PATH/Path
    path_key = next((k for k in env.keys() if k.lower() == "path"), "PATH")
    existing_path = env.get(path_key, "")

    # Strip Envo server's own .venv dir from inherited PATH if active
    server_venv_dir = str(Path(sys.executable).parent)
    filtered_existing = [
        entry
        for entry in existing_path.split(os.pathsep)
        if entry and os.path.normcase(os.path.normpath(entry)) != os.path.normcase(os.path.normpath(server_venv_dir))
    ]
    new_entries: list[str] = []
    seen: set[str] = set()
    for entry in [*prepend_dirs, *filtered_existing]:
        norm = os.path.normcase(os.path.normpath(entry))
        if norm not in seen:
            seen.add(norm)
            new_entries.append(entry)
    env[path_key] = os.pathsep.join(new_entries)
    return env


def _posix_resource_limits(cpu_seconds: int = 120, mem_bytes: int = 2 * 1024 * 1024 * 1024):
    """Returns a preexec_fn applying soft CPU/memory limits on POSIX systems (no-op on Windows)."""
    if platform.system().lower() == "windows":
        return None
    try:
        import resource

        def _apply() -> None:
            try:
                resource.setrlimit(resource.RLIMIT_CPU, (cpu_seconds, cpu_seconds + 15))
            except Exception:
                pass
            try:
                soft, hard = resource.getrlimit(resource.RLIMIT_AS)
                if hard == resource.RLIM_INFINITY or hard >= mem_bytes:
                    resource.setrlimit(resource.RLIMIT_AS, (mem_bytes, hard))
            except Exception:
                pass

        return _apply
    except ImportError:
        return None


class PersistentShell:
    """Long-lived isolated shell process preserving cwd and environment variables between run_command calls."""

    def __init__(self, cwd: Path, shell_preference: str = "auto") -> None:
        self.initial_cwd = cwd
        self.current_cwd = str(cwd)
        self.shell_kind = detect_shell_kind(shell_preference)
        self._proc: asyncio.subprocess.Process | None = None
        self._lock = asyncio.Lock()

    def _spawn_cmd(self) -> list[str]:
        if self.shell_kind == "powershell":
            exe = shutil.which("pwsh") or shutil.which("powershell") or "powershell.exe"
            return [exe, "-NoLogo", "-NoProfile", "-Command", "-"]
        if self.shell_kind == "wsl":
            return ["wsl.exe", "-e", "bash", "--noprofile", "--norc"]
        bash = shutil.which("bash") or "/bin/bash"
        return [bash, "--noprofile", "--norc"]

    async def _ensure_started(self) -> asyncio.subprocess.Process:
        if self._proc is not None and self._proc.returncode is None:
            return self._proc
        cmd = self._spawn_cmd()
        self._proc = await asyncio.create_subprocess_exec(
            *cmd,
            cwd=str(self.initial_cwd),
            stdin=asyncio.subprocess.PIPE,
            stdout=asyncio.subprocess.PIPE,
            stderr=asyncio.subprocess.STDOUT,
            env=build_shell_env(),
            limit=_STREAM_LIMIT_BYTES,
            **_isolated_subprocess_kwargs(),
        )
        return self._proc

    async def run(self, command: str, timeout_sec: int = 90) -> dict[str, Any]:
        async with self._lock:
            started = time.monotonic()
            sentinel = f"__ENVO_DONE_{uuid.uuid4().hex}__"
            cwd_tag = f"__ENVO_CWD_{uuid.uuid4().hex}__"

            if self.shell_kind == "powershell":
                wrapped = (
                    f"$global:LASTEXITCODE = 0\n"
                    f"{command}\n"
                    f"$__ec = if ($LASTEXITCODE -ne $null) {{ $LASTEXITCODE }} elseif ($?) {{ 0 }} else {{ 1 }}\n"
                    f"Write-Output \"{cwd_tag}$((Get-Location).Path)\"\n"
                    f"Write-Output \"{sentinel}$__ec\"\n"
                )
            else:
                wrapped = (
                    f"{command}\n"
                    f"__ec=$?\n"
                    f"printf '\\n{cwd_tag}%s\\n{sentinel}%s\\n' \"$PWD\" \"$__ec\"\n"
                )

            payload = wrapped.encode("utf-8")
            proc = await self._ensure_started()
            assert proc.stdin is not None and proc.stdout is not None
            try:
                proc.stdin.write(payload)
                await proc.stdin.drain()
            except (BrokenPipeError, ConnectionResetError, OSError):
                # Previous command exited the shell; respawn cleanly once
                await self.kill()
                proc = await self._ensure_started()
                assert proc.stdin is not None and proc.stdout is not None
                proc.stdin.write(payload)
                await proc.stdin.drain()

            lines: list[str] = []
            exit_code = 0
            saw_sentinel = False

            async def _read_until_sentinel() -> None:
                nonlocal exit_code, saw_sentinel
                assert proc.stdout is not None
                while True:
                    try:
                        raw = await proc.stdout.readline()
                    except ValueError:
                        # Single line exceeded stream limit; drain a chunk and keep reading
                        chunk = await proc.stdout.read(65536)
                        if not chunk:
                            break
                        lines.append(chunk.decode("utf-8", errors="replace")[:4000] + " ... [long line truncated]")
                        continue
                    if not raw:
                        break
                    line = raw.decode("utf-8", errors="replace").rstrip("\r\n")
                    if line.startswith(cwd_tag):
                        self.current_cwd = line[len(cwd_tag):].strip()
                        continue
                    if line.startswith(sentinel):
                        saw_sentinel = True
                        code_str = line[len(sentinel):].strip()
                        try:
                            exit_code = int(code_str)
                        except ValueError:
                            exit_code = 0
                        break
                    lines.append(line)

            try:
                await asyncio.wait_for(_read_until_sentinel(), timeout=timeout_sec)
            except asyncio.TimeoutError:
                await self.kill()
                elapsed = int((time.monotonic() - started) * 1000)
                return {
                    "exit_code": -1,
                    "stdout": "\n".join(lines) + f"\n[Command timed out after {timeout_sec}s and shell process tree was stopped]",
                    "cwd": self.current_cwd,
                    "duration_ms": elapsed,
                    "timed_out": True,
                }
            except asyncio.CancelledError:
                await self.kill()
                raise

            if not saw_sentinel:
                # Shell process exited before printing sentinel (e.g., command ran `exit`)
                rc = proc.returncode
                if rc is None:
                    try:
                        rc = await asyncio.wait_for(proc.wait(), timeout=1.0)
                    except Exception:
                        rc = -1
                exit_code = int(rc) if rc is not None else -1
                self._proc = None

            elapsed = int((time.monotonic() - started) * 1000)
            return {
                "exit_code": exit_code,
                "stdout": "\n".join(lines),
                "cwd": self.current_cwd,
                "duration_ms": elapsed,
                "timed_out": False,
            }

    async def kill(self) -> None:
        proc = self._proc
        self._proc = None
        await _kill_process_tree(proc)


@dataclass
class BackgroundTask:
    id: str
    command: str
    cwd: str
    status: str = "running"
    exit_code: int | None = None
    started_at: float = field(default_factory=time.time)
    ended_at: float | None = None
    output_lines: deque[str] = field(default_factory=lambda: deque(maxlen=500))
    process: asyncio.subprocess.Process | None = None
    reader_task: asyncio.Task[None] | None = None

    def to_dict(self) -> dict[str, Any]:
        return {
            "id": self.id,
            "command": self.command,
            "cwd": self.cwd,
            "status": self.status,
            "exit_code": self.exit_code,
            "started_at": self.started_at,
            "ended_at": self.ended_at,
            "tail": "\n".join(list(self.output_lines)[-20:]),
        }


class BackgroundTaskManager:
    """Manages long-running isolated background shell tasks with live output tails and full process-tree kill support."""

    def __init__(self, shell_preference: str = "auto") -> None:
        self.shell_kind = detect_shell_kind(shell_preference)
        self._tasks: dict[str, BackgroundTask] = {}

    async def start(self, command: str, cwd: Path, on_update=None) -> BackgroundTask:
        task_id = uuid.uuid4().hex[:8]
        if self.shell_kind == "powershell":
            exe = shutil.which("pwsh") or shutil.which("powershell") or "powershell.exe"
            argv = [exe, "-NoLogo", "-NoProfile", "-Command", command]
        elif self.shell_kind == "wsl":
            argv = ["wsl.exe", "-e", "bash", "-lc", command]
        else:
            bash = shutil.which("bash") or "/bin/bash"
            argv = [bash, "-lc", command]

        proc = await asyncio.create_subprocess_exec(
            *argv,
            cwd=str(cwd),
            stdout=asyncio.subprocess.PIPE,
            stderr=asyncio.subprocess.STDOUT,
            env=build_shell_env(),
            limit=_STREAM_LIMIT_BYTES,
            preexec_fn=_posix_resource_limits(cpu_seconds=300),
            **_isolated_subprocess_kwargs(),
        )
        task = BackgroundTask(id=task_id, command=command, cwd=str(cwd), process=proc)
        self._tasks[task_id] = task

        async def _pump() -> None:
            assert proc.stdout is not None
            try:
                while True:
                    try:
                        line = await proc.stdout.readline()
                    except ValueError:
                        chunk = await proc.stdout.read(65536)
                        if not chunk:
                            break
                        task.output_lines.append(chunk.decode("utf-8", errors="replace")[:4000])
                        continue
                    if not line:
                        break
                    task.output_lines.append(line.decode("utf-8", errors="replace").rstrip("\r\n"))
                code = await proc.wait()
                task.exit_code = code
                if task.status != "killed":
                    task.status = "completed" if code == 0 else "failed"
            except asyncio.CancelledError:
                task.status = "killed"
            finally:
                task.ended_at = time.time()
                if on_update:
                    await on_update(task.to_dict())

        task.reader_task = asyncio.create_task(_pump())
        if on_update:
            await on_update(task.to_dict())
        return task

    def list_tasks(self) -> list[dict[str, Any]]:
        return [t.to_dict() for t in self._tasks.values()]

    def get_output(self, task_id: str, tail: int = 80) -> dict[str, Any]:
        task = self._tasks.get(task_id)
        if not task:
            raise KeyError(f"Unknown background task id: {task_id}")
        lines = list(task.output_lines)[-max(1, min(tail, 500)):]
        return {
            "id": task.id,
            "status": task.status,
            "exit_code": task.exit_code,
            "output": "\n".join(lines),
        }

    async def kill(self, task_id: str) -> dict[str, Any]:
        task = self._tasks.get(task_id)
        if not task:
            raise KeyError(f"Unknown background task id: {task_id}")
        task.status = "killed"
        await _kill_process_tree(task.process)
        if task.reader_task and not task.reader_task.done():
            task.reader_task.cancel()
        task.ended_at = time.time()
        return task.to_dict()

    async def kill_all(self) -> list[dict[str, Any]]:
        killed: list[dict[str, Any]] = []
        for tid in list(self._tasks.keys()):
            task = self._tasks.get(tid)
            if task and task.status == "running":
                killed.append(await self.kill(tid))
        return killed
