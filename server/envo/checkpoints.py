"""Checkpoints, git diff inspection, and /undo file + conversation rewind."""

from __future__ import annotations

import asyncio
import shutil
import time
from pathlib import Path
from typing import Any

from envo.storage import Storage


async def _run_git(cwd: Path, *args: str) -> tuple[int, str]:
    git_exe = shutil.which("git")
    if not git_exe:
        return 127, "git executable not found on PATH."
    try:
        proc = await asyncio.create_subprocess_exec(
            git_exe,
            *args,
            cwd=str(cwd),
            stdout=asyncio.subprocess.PIPE,
            stderr=asyncio.subprocess.STDOUT,
        )
    except (FileNotFoundError, OSError) as exc:
        return 127, f"git unavailable: {exc}"
    out, _ = await proc.communicate()
    return int(proc.returncode or 0), out.decode("utf-8", errors="replace").strip()


class CheckpointManager:
    """Snapshots workspace state via git stash/tree ref or shadow copy so /undo can restore cleanly."""

    _GIT_CACHE_TTL_SEC = 8.0

    def __init__(self, workspace_root: Path, storage: Storage) -> None:
        self.root = workspace_root
        self.storage = storage
        self.shadow_dir = workspace_root / ".envo" / "checkpoints"
        self._is_git_cache: bool | None = None
        self._is_git_ts: float = 0.0
        self._git_status_cache: str | None = None
        self._git_status_ts: float = 0.0

    def invalidate_git_cache(self) -> None:
        self._git_status_cache = None
        self._git_status_ts = 0.0

    async def is_git_repo(self) -> bool:
        now = time.monotonic()
        if self._is_git_cache is not None and (now - self._is_git_ts) < 30.0:
            return self._is_git_cache
        code, _ = await _run_git(self.root, "rev-parse", "--is-inside-work-tree")
        self._is_git_cache = (code == 0)
        self._is_git_ts = now
        return self._is_git_cache

    async def git_status_short(self, *, force: bool = False) -> str:
        now = time.monotonic()
        if not force and self._git_status_cache is not None and (now - self._git_status_ts) < self._GIT_CACHE_TTL_SEC:
            return self._git_status_cache
        if not shutil.which("git"):
            res = "Git not installed on server (using shadow checkpoints)."
        elif not await self.is_git_repo():
            res = "Not a git repository."
        else:
            _, out = await _run_git(self.root, "status", "--short", "--branch")
            res = out or "Clean working tree."
        self._git_status_cache = res
        self._git_status_ts = now
        return res

    async def git_diff(self) -> str:
        if not shutil.which("git"):
            return "Git is not installed on this server (no git diff available)."
        if not await self.is_git_repo():
            return "Not a git repository (no git diff available)."
        _, unstaged = await _run_git(self.root, "diff")
        _, staged = await _run_git(self.root, "diff", "--cached")
        parts = []
        if staged:
            parts.append("# Staged Changes\n" + staged)
        if unstaged:
            parts.append("# Unstaged Changes\n" + unstaged)
        return "\n\n".join(parts) if parts else "Working tree clean - no diffs."

    def _copy_shadow_files_sync(self, snap_path: Path, files_hint: list[Path] | None) -> int:
        snap_path.mkdir(parents=True, exist_ok=True)
        copied = 0
        targets = list(files_hint or [])
        if not targets:
            try:
                for item in self.root.iterdir():
                    if item.name in {".git", ".envo", "node_modules", ".venv", "venv", "build", "dist"}:
                        continue
                    try:
                        if item.is_file() and item.stat().st_size < 1_000_000:
                            targets.append(item)
                    except OSError:
                        continue
            except OSError:
                return 0
        for src in targets[:100]:
            if src.exists() and src.is_file():
                try:
                    rel = src.relative_to(self.root)
                except ValueError:
                    continue
                dst = snap_path / rel
                dst.parent.mkdir(parents=True, exist_ok=True)
                try:
                    shutil.copy2(src, dst)
                    copied += 1
                except OSError:
                    continue
        return copied

    def _restore_shadow_files_sync(self, snap_path: Path) -> int:
        restored = 0
        if snap_path.exists():
            for file_path in snap_path.rglob("*"):
                if file_path.is_file():
                    rel = file_path.relative_to(snap_path)
                    dst = self.root / rel
                    dst.parent.mkdir(parents=True, exist_ok=True)
                    shutil.copy2(file_path, dst)
                    restored += 1
        return restored

    async def create_checkpoint(
        self,
        session_id: str,
        turn_index: int,
        label: str,
        files_hint: list[Path] | None = None,
    ) -> dict[str, Any]:
        if await self.is_git_repo():
            code, stash_sha = await _run_git(self.root, "stash", "create", f"envo-{session_id}-t{turn_index}")
            if code == 0 and stash_sha:
                _, stat = await _run_git(self.root, "diff", "--stat")
                return await self.storage.add_checkpoint(
                    session_id=session_id,
                    turn_index=turn_index,
                    label=label,
                    strategy="git_stash_create",
                    ref=stash_sha,
                    diff_summary=stat[:500],
                )
            code, head_sha = await _run_git(self.root, "rev-parse", "HEAD")
            if code == 0 and head_sha:
                return await self.storage.add_checkpoint(
                    session_id=session_id,
                    turn_index=turn_index,
                    label=label,
                    strategy="git_head",
                    ref=head_sha,
                    diff_summary="Clean HEAD snapshot",
                )

        # Fallback shadow copy for non-git workspaces (offloaded off the event loop)
        snap_name = f"{session_id}_t{turn_index}_{int(time.time() * 1000)}"
        snap_path = self.shadow_dir / snap_name
        copied = await asyncio.to_thread(self._copy_shadow_files_sync, snap_path, files_hint)

        return await self.storage.add_checkpoint(
            session_id=session_id,
            turn_index=turn_index,
            label=label,
            strategy="shadow",
            ref=str(snap_path),
            diff_summary=f"Shadow snapshot ({copied} files)",
        )

    async def restore_checkpoint(self, session_id: str, checkpoint_id: str) -> dict[str, Any]:
        cp = await self.storage.get_checkpoint(session_id, checkpoint_id)
        if not cp:
            raise KeyError(f"Checkpoint not found: {checkpoint_id}")

        strategy = cp["strategy"]
        ref = cp["ref"]
        message = ""
        if strategy == "git_stash_create":
            await _run_git(self.root, "checkout", "--", ".")
            code, out = await _run_git(self.root, "stash", "apply", ref)
            message = f"Restored git snapshot {ref[:8]} (exit={code}): {out}"
        elif strategy == "git_head":
            code, out = await _run_git(self.root, "checkout", "--", ".")
            message = f"Reset working tree to HEAD {ref[:8]} (exit={code}): {out}"
        elif strategy == "shadow":
            snap_path = Path(ref)
            restored = await asyncio.to_thread(self._restore_shadow_files_sync, snap_path)
            message = f"Restored {restored} files from shadow snapshot."

        self.invalidate_git_cache()
        # Rewind conversation messages back to the checkpoint turn
        await self.storage.truncate_messages_after_turn(session_id, cp["turn_index"])
        return {"checkpoint": cp, "message": message}

    def compute_turn_diff(
        self,
        edited_paths: list[str],
        baseline_contents: dict[str, str],
        *,
        max_files: int = 20,
        max_diff_chars_per_file: int = 5000,
    ) -> dict[str, Any]:
        """Compute per-file additions, deletions, and unified diffs for files modified in a turn."""
        import difflib

        unique_paths: list[str] = []
        seen: set[str] = set()
        for p in edited_paths:
            norm = p.replace("\\", "/").strip()
            if norm and norm not in seen:
                seen.add(norm)
                unique_paths.append(norm)

        files_out: list[dict[str, Any]] = []
        total_add = 0
        total_del = 0

        for rel in unique_paths[:max_files]:
            before = baseline_contents.get(rel, "")
            target = (self.root / rel) if not Path(rel).is_absolute() else Path(rel)
            after = ""
            existed_after = target.exists() and target.is_file()
            if existed_after:
                try:
                    after = target.read_text(encoding="utf-8", errors="replace")
                except OSError:
                    after = ""
            if before == after:
                continue
            before_lines = before.splitlines(keepends=True)
            after_lines = after.splitlines(keepends=True)
            diff_lines = list(
                difflib.unified_diff(
                    before_lines,
                    after_lines,
                    fromfile=f"a/{rel}",
                    tofile=f"b/{rel}",
                    n=2,
                )
            )
            add_count = sum(1 for ln in diff_lines if ln.startswith("+") and not ln.startswith("+++"))
            del_count = sum(1 for ln in diff_lines if ln.startswith("-") and not ln.startswith("---"))
            total_add += add_count
            total_del += del_count
            diff_text = "".join(diff_lines)
            if len(diff_text) > max_diff_chars_per_file:
                diff_text = diff_text[:max_diff_chars_per_file] + "\n... (diff truncated)"
            files_out.append(
                {
                    "path": rel,
                    "additions": add_count,
                    "deletions": del_count,
                    "diff": diff_text,
                }
            )

        return {
            "files_changed": len(files_out),
            "additions": total_add,
            "deletions": total_del,
            "files": files_out,
        }
