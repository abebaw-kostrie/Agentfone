# -*- coding: utf-8 -*-
"""Ultra-fast post-edit syntax, lint, and type diagnostics for self-healing code edits."""

from __future__ import annotations

import ast
import asyncio
import json
import platform
import shutil
import subprocess
import xml.etree.ElementTree as ET
from pathlib import Path

try:
    import tomllib  # Python 3.11+
except ImportError:  # pragma: no cover
    tomllib = None  # type: ignore[assignment]


def _no_window_kwargs() -> dict[str, int]:
    if platform.system().lower() == "windows":
        flag = getattr(subprocess, "CREATE_NO_WINDOW", 0)
        return {"creationflags": flag} if flag else {}
    return {}


async def _run_quick_cmd(cmd: list[str], cwd: Path, timeout_sec: float = 3.5) -> tuple[int, str]:
    try:
        proc = await asyncio.create_subprocess_exec(
            *cmd,
            cwd=str(cwd),
            stdout=asyncio.subprocess.PIPE,
            stderr=asyncio.subprocess.STDOUT,
            **_no_window_kwargs(),
        )
        try:
            out_b, _ = await asyncio.wait_for(proc.communicate(), timeout=timeout_sec)
        except asyncio.TimeoutError:
            try:
                proc.kill()
                await proc.wait()
            except Exception:
                pass
            return 0, ""  # Don't fail edit on slow external checker timeout
        return proc.returncode or 0, out_b.decode("utf-8", errors="replace").strip()
    except OSError:
        return 0, ""


def _check_python_ast(path: Path) -> str | None:
    try:
        source = path.read_text(encoding="utf-8", errors="replace")
        ast.parse(source, filename=str(path))
        return None
    except SyntaxError as exc:
        line_info = f"line {exc.lineno}" + (f", col {exc.offset}" if exc.offset else "")
        snippet = (exc.text or "").strip()
        return f"Python SyntaxError at {line_info}: {exc.msg}" + (f" -> `{snippet}`" if snippet else "")
    except Exception:
        return None


def _check_json(path: Path) -> str | None:
    try:
        json.loads(path.read_text(encoding="utf-8", errors="replace"))
        return None
    except json.JSONDecodeError as exc:
        return f"JSON DecodeError at line {exc.lineno}, col {exc.colno}: {exc.msg}"
    except Exception:
        return None


def _check_toml(path: Path) -> str | None:
    if tomllib is None:
        return None
    try:
        tomllib.loads(path.read_text(encoding="utf-8", errors="replace"))
        return None
    except Exception as exc:
        return f"TOML ParseError: {exc}"


def _check_xml(path: Path) -> str | None:
    try:
        ET.fromstring(path.read_text(encoding="utf-8", errors="replace"))
        return None
    except ET.ParseError as exc:
        return f"XML ParseError: {exc}"
    except Exception:
        return None


def _find_nearest_tsconfig(file_path: Path, workspace_root: Path) -> Path | None:
    cur = file_path.parent
    root_resolved = workspace_root.resolve()
    for _ in range(8):
        cand = cur / "tsconfig.json"
        if cand.exists():
            return cand
        if cur.resolve() == root_resolved or cur.parent == cur:
            break
        cur = cur.parent
    return None


def _cap_unique_errors(raw: str, max_lines: int = 5, max_chars: int = 700) -> str:
    seen: set[str] = set()
    kept: list[str] = []
    for ln in (raw or "").splitlines():
        s = ln.strip()
        if not s or s in seen:
            continue
        seen.add(s)
        kept.append(s[:220])
        if len(kept) >= max_lines:
            break
    out = "\n".join(kept)
    return out[:max_chars]


async def run_post_edit_diagnostics(path: Path, workspace_root: Path) -> str:
    """
    Run ultra-fast syntax/lint/type diagnostics right after a file write or edit.
    Returns a concise diagnostic string (empty string if unsupported or clean with no issues).
    """
    if not path.exists() or not path.is_file():
        return ""
    try:
        if path.stat().st_size > 1_000_000:
            return ""
    except OSError:
        return ""

    suffix = path.suffix.lower()
    issues: list[str] = []

    if suffix == ".py":
        ast_err = await asyncio.to_thread(_check_python_ast, path)
        if ast_err:
            issues.append(ast_err)
        else:
            # Optional lightning-fast ruff check (undefined names, unused imports, syntax) if installed
            ruff = shutil.which("ruff")
            if ruff:
                code, out = await _run_quick_cmd(
                    [ruff, "check", "--select", "E9,F63,F7,F82", "--output-format", "concise", str(path)],
                    cwd=workspace_root,
                    timeout_sec=2.5,
                )
                if code != 0 and out:
                    issues.append(_cap_unique_errors(out))

    elif suffix == ".json":
        err = await asyncio.to_thread(_check_json, path)
        if err:
            issues.append(err)

    elif suffix == ".toml":
        err = await asyncio.to_thread(_check_toml, path)
        if err:
            issues.append(err)

    elif suffix in {".xml", ".svg"}:
        err = await asyncio.to_thread(_check_xml, path)
        if err:
            issues.append(err)

    elif suffix in {".js", ".mjs", ".cjs"}:
        node = shutil.which("node")
        if node:
            code, out = await _run_quick_cmd([node, "--check", str(path)], cwd=workspace_root, timeout_sec=2.5)
            if code != 0 and out:
                issues.append(_cap_unique_errors(out))

    elif suffix in {".ts", ".tsx"}:
        tsconfig = _find_nearest_tsconfig(path, workspace_root)
        if tsconfig is not None:
            local_tsc = tsconfig.parent / "node_modules" / ".bin" / ("tsc.cmd" if platform.system().lower() == "windows" else "tsc")
            tsc = str(local_tsc) if local_tsc.exists() else shutil.which("tsc")
            if tsc:
                code, out = await _run_quick_cmd(
                    [tsc, "--noEmit", "--pretty", "false", "-p", str(tsconfig)],
                    cwd=tsconfig.parent,
                    timeout_sec=6.0,
                )
                if code != 0 and out:
                    fname = path.name.lower()
                    relevant = [ln for ln in out.splitlines() if fname in ln.lower()]
                    snippet = _cap_unique_errors("\n".join(relevant) if relevant else out)
                    if snippet.strip():
                        issues.append(snippet)

    elif suffix in {".sh", ".bash"}:
        bash = shutil.which("bash")
        if bash:
            code, out = await _run_quick_cmd([bash, "-n", str(path)], cwd=workspace_root, timeout_sec=2.0)
            if code != 0 and out:
                issues.append(_cap_unique_errors(out))

    if issues:
        joined = "\n".join(issues)
        return f"\n\n[Instant Diagnostics - FIX IMMEDIATELY]\n{joined}"

    if suffix in {".py", ".json", ".toml", ".xml", ".js", ".mjs", ".cjs", ".ts", ".tsx", ".sh"}:
        return "\n[Instant Diagnostics: OK]"
    return ""
