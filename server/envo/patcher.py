# -*- coding: utf-8 -*-
"""Codex-style multi-file apply_patch DSL parser and atomic fuzzy hunk applicator."""

from __future__ import annotations

import difflib
from dataclasses import dataclass, field
from pathlib import Path
from typing import Callable


class PatchError(ValueError):
    """Raised when a patch document is malformed or a hunk fails to match."""


@dataclass
class PatchHunk:
    header: str = ""
    lines: list[str] = field(default_factory=list)  # prefixed with ' ', '-', or '+'
    is_eof: bool = False


@dataclass
class PatchOp:
    kind: str  # "add" | "update" | "delete"
    path: str
    move_to: str | None = None
    add_content: str = ""
    hunks: list[PatchHunk] = field(default_factory=list)


@dataclass
class PlannedFileChange:
    kind: str  # "add" | "update" | "delete"
    rel_path: str
    target_path: Path
    before: str
    after: str | None  # None means delete
    move_to_path: Path | None = None
    move_to_rel: str | None = None
    match_notes: list[str] = field(default_factory=list)


_BEGIN_MARKERS = ("*** Begin Patch", "*** Begin Patch ***")
_END_MARKERS = ("*** End Patch", "*** End Patch ***")


def extract_patch_targets(patch_text: str) -> list[str]:
    """Fast scan of target file paths referenced in a patch (for approval/UI/checkpoints)."""
    targets: list[str] = []
    seen: set[str] = set()
    for raw_ln in (patch_text or "").splitlines():
        ln = raw_ln.strip()
        for prefix in ("*** Add File:", "*** Update File:", "*** Delete File:", "*** Move to:"):
            if ln.startswith(prefix):
                p = ln[len(prefix) :].strip()
                if p and p not in seen:
                    seen.add(p)
                    targets.append(p)
    return targets


def parse_codex_patch(patch_text: str) -> list[PatchOp]:
    """Parse OpenAI Codex apply_patch DSL into structured PatchOp entries."""
    raw = (patch_text or "").replace("\r\n", "\n")
    lines = raw.split("\n")

    # Strip optional markdown code fences if a model wrapped the patch
    if lines and lines[0].strip().startswith("```"):
        lines = lines[1:]
        if lines and lines[-1].strip().startswith("```"):
            lines = lines[:-1]

    start_idx = 0
    for idx, ln in enumerate(lines):
        if ln.strip() in _BEGIN_MARKERS:
            start_idx = idx + 1
            break

    end_idx = len(lines)
    for idx in range(start_idx, len(lines)):
        if lines[idx].strip() in _END_MARKERS:
            end_idx = idx
            break

    body = lines[start_idx:end_idx]
    ops: list[PatchOp] = []
    i = 0
    n = len(body)

    def _is_file_header(line: str) -> bool:
        s = line.strip()
        return (
            s.startswith("*** Add File:")
            or s.startswith("*** Update File:")
            or s.startswith("*** Delete File:")
            or s in _END_MARKERS
        )

    while i < n:
        ln = body[i]
        stripped = ln.strip()
        if not stripped:
            i += 1
            continue

        if stripped.startswith("*** Add File:"):
            path = stripped[len("*** Add File:") :].strip()
            if not path:
                raise PatchError("Empty path in '*** Add File:' header.")
            i += 1
            add_lines: list[str] = []
            while i < n and not _is_file_header(body[i]):
                cur = body[i]
                if cur.startswith("+"):
                    add_lines.append(cur[1:])
                elif cur.strip() == "*** End of File":
                    i += 1
                    continue
                else:
                    # Tolerate models omitting leading '+' on empty/raw lines inside Add File
                    add_lines.append(cur)
                i += 1
            # Remove single trailing blank line left before next header/End Patch
            content = "\n".join(add_lines)
            if add_lines and not content.endswith("\n"):
                content += "\n"
            ops.append(PatchOp(kind="add", path=path, add_content=content))
            continue

        if stripped.startswith("*** Delete File:"):
            path = stripped[len("*** Delete File:") :].strip()
            if not path:
                raise PatchError("Empty path in '*** Delete File:' header.")
            ops.append(PatchOp(kind="delete", path=path))
            i += 1
            continue

        if stripped.startswith("*** Update File:"):
            path = stripped[len("*** Update File:") :].strip()
            if not path:
                raise PatchError("Empty path in '*** Update File:' header.")
            i += 1
            move_to: str | None = None
            if i < n and body[i].strip().startswith("*** Move to:"):
                move_to = body[i].strip()[len("*** Move to:") :].strip() or None
                i += 1

            hunks: list[PatchHunk] = []
            cur_hunk: PatchHunk | None = None
            while i < n and not _is_file_header(body[i]):
                cur = body[i]
                cur_s = cur.strip()
                if cur_s == "*** End of File":
                    if cur_hunk is not None:
                        cur_hunk.is_eof = True
                    i += 1
                    continue
                if cur.startswith("@@"):
                    if cur_hunk is not None and cur_hunk.lines:
                        hunks.append(cur_hunk)
                    cur_hunk = PatchHunk(header=cur[2:].strip())
                    i += 1
                    continue
                if cur.startswith((" ", "-", "+")):
                    if cur_hunk is None:
                        cur_hunk = PatchHunk(header="")
                    cur_hunk.lines.append(cur)
                    i += 1
                    continue
                if cur == "":
                    # Bare empty line inside a hunk counts as empty context line
                    if cur_hunk is not None:
                        cur_hunk.lines.append(" ")
                    i += 1
                    continue
                # Fallback: treat unprefixed line inside an active hunk as context
                if cur_hunk is not None:
                    cur_hunk.lines.append(" " + cur)
                i += 1

            if cur_hunk is not None and cur_hunk.lines:
                hunks.append(cur_hunk)

            if not hunks and not move_to:
                raise PatchError(f"Update File '{path}' has no hunks and no Move target.")
            ops.append(PatchOp(kind="update", path=path, move_to=move_to, hunks=hunks))
            continue

        raise PatchError(f"Unexpected line in patch: {ln[:100]!r}")

    if not ops:
        raise PatchError("Patch contained no file operations. Wrap ops in '*** Begin Patch' ... '*** End Patch'.")
    return ops


def _reindent_lines(lines: list[str], delta: int) -> list[str]:
    if delta == 0:
        return list(lines)
    out: list[str] = []
    for ln in lines:
        if not ln.strip():
            out.append(ln)
        elif delta > 0:
            out.append((" " * delta) + ln)
        else:
            strip_n = min(-delta, len(ln) - len(ln.lstrip(" \t")))
            out.append(ln[strip_n:])
    return out


def _find_hunk_position(
    file_lines: list[str],
    old_chunk: list[str],
    *,
    search_from: int = 0,
    is_eof: bool = False,
) -> tuple[int, int, str]:
    """
    Locate old_chunk in file_lines using 4-tier matching:
      1. Exact match
      2. Trailing-whitespace normalized match
      3. Indentation-flexible unique match (returns indent delta)
      4. High-confidence (>=92%) unique fuzzy match
    Returns (start_index, indent_delta, match_mode). Raises PatchError on failure.
    """
    n_old = len(old_chunk)
    n_file = len(file_lines)
    if n_old == 0:
        return (n_file if is_eof else min(search_from, n_file)), 0, "append"
    if n_old > n_file:
        raise PatchError(f"Hunk has {n_old} lines but file only has {n_file} lines.")

    lo = max(0, min(search_from, n_file - n_old))
    candidates_range = range(lo, n_file - n_old + 1)

    def _scan(eq_fn: Callable[[str, str], bool], r: range) -> list[int]:
        hits: list[int] = []
        for idx in r:
            if all(eq_fn(file_lines[idx + k], old_chunk[k]) for k in range(n_old)):
                hits.append(idx)
        return hits

    # Tier 1: Exact match (search from cursor first, then full file if missed)
    for r in (candidates_range, range(0, n_file - n_old + 1)):
        hits = _scan(lambda a, b: a == b, r)
        if hits:
            if is_eof:
                return hits[-1], 0, "exact"
            if len(hits) == 1 or r is candidates_range:
                return hits[0], 0, "exact"
            raise PatchError(f"Ambiguous hunk: matched {len(hits)} locations in file. Include more context lines.")

    # Tier 2: Trailing-whitespace tolerant
    for r in (candidates_range, range(0, n_file - n_old + 1)):
        hits = _scan(lambda a, b: a.rstrip() == b.rstrip(), r)
        if hits:
            if is_eof:
                return hits[-1], 0, "rstrip"
            if len(hits) == 1 or r is candidates_range:
                return hits[0], 0, "rstrip"
            raise PatchError(f"Ambiguous hunk (whitespace-trimmed): matched {len(hits)} locations.")

    # Tier 3: Indentation-flexible match (only when non-blank lines exist)
    if any(ln.strip() for ln in old_chunk):
        hits = _scan(lambda a, b: a.strip() == b.strip(), range(0, n_file - n_old + 1))
        if len(hits) == 1:
            pos = hits[0]
            delta = 0
            for k in range(n_old):
                if old_chunk[k].strip():
                    f_ind = len(file_lines[pos + k]) - len(file_lines[pos + k].lstrip(" \t"))
                    o_ind = len(old_chunk[k]) - len(old_chunk[k].lstrip(" \t"))
                    delta = f_ind - o_ind
                    break
            return pos, delta, "indent_tolerant"

    # Tier 4: Unique high-confidence (>=92%) fuzzy block match for multi-line hunks
    if n_old >= 3:
        old_joined = "\n".join(old_chunk)
        best_ratio = 0.0
        second_ratio = 0.0
        best_pos = -1
        for idx in range(0, n_file - n_old + 1):
            cand = "\n".join(file_lines[idx : idx + n_old])
            ratio = difflib.SequenceMatcher(None, cand, old_joined).ratio()
            if ratio > best_ratio:
                second_ratio = best_ratio
                best_ratio = ratio
                best_pos = idx
            elif ratio > second_ratio:
                second_ratio = ratio
        if best_pos >= 0 and best_ratio >= 0.92 and (best_ratio - second_ratio) >= 0.04:
            return best_pos, 0, f"fuzzy_{int(best_ratio * 100)}pct"

    # Provide a compact nearest-line hint to avoid repeated failed patches
    first_nonempty = next((ln.strip() for ln in old_chunk if ln.strip()), "")
    hint = ""
    if first_nonempty:
        best_r = 0.0
        best_i = -1
        for idx, fln in enumerate(file_lines):
            r_val = difflib.SequenceMatcher(None, first_nonempty, fln.strip()).ratio()
            if r_val > best_r:
                best_r = r_val
                best_i = idx
        if best_i >= 0 and best_r >= 0.45:
            s_i = max(0, best_i - 2)
            e_i = min(n_file, best_i + min(n_old, 6) + 2)
            snippet = "\n".join(f"{k + 1}: {file_lines[k]}" for k in range(s_i, e_i))
            hint = f"\nNearest match around line {best_i + 1} ({best_r:.0%}):\n{snippet}"
    raise PatchError(f"Hunk context not found in file.{hint}")


def apply_hunks_to_text(before: str, hunks: list[PatchHunk]) -> tuple[str, list[str]]:
    """Apply parsed hunks sequentially to file text. Returns (new_text, match_notes)."""
    eol = "\r\n" if "\r\n" in before else "\n"
    had_trailing_nl = before.endswith("\n") or before.endswith("\r\n")
    norm = before.replace("\r\n", "\n")
    file_lines = norm.split("\n")
    if had_trailing_nl and file_lines and file_lines[-1] == "":
        file_lines = file_lines[:-1]

    cursor = 0
    notes: list[str] = []

    for h_idx, hunk in enumerate(hunks):
        # Optional @@ symbol anchor hint narrows starting cursor
        if hunk.header:
            anchor = hunk.header.strip()
            for scan_i in range(cursor, len(file_lines)):
                if anchor in file_lines[scan_i]:
                    cursor = scan_i
                    break

        old_chunk: list[str] = []
        new_chunk: list[str] = []
        for raw_ln in hunk.lines:
            prefix = raw_ln[0]
            body = raw_ln[1:]
            if prefix == " ":
                old_chunk.append(body)
                new_chunk.append(body)
            elif prefix == "-":
                old_chunk.append(body)
            elif prefix == "+":
                new_chunk.append(body)

        try:
            pos, delta, mode = _find_hunk_position(
                file_lines,
                old_chunk,
                search_from=cursor,
                is_eof=hunk.is_eof,
            )
        except PatchError as exc:
            raise PatchError(f"Hunk #{h_idx + 1}: {exc}") from exc

        if mode not in {"exact", "append"}:
            notes.append(f"hunk#{h_idx + 1}:{mode}")
        rep_lines = _reindent_lines(new_chunk, delta) if delta else new_chunk
        file_lines[pos : pos + len(old_chunk)] = rep_lines
        cursor = pos + len(rep_lines)

    out_norm = "\n".join(file_lines)
    if (had_trailing_nl or not before) and file_lines:
        out_norm += "\n"
    out_final = out_norm.replace("\n", "\r\n") if eol == "\r\n" else out_norm
    return out_final, notes


def plan_codex_patch(
    patch_text: str,
    *,
    resolve_writable: Callable[[str, bool], Path],
    relative_path: Callable[[Path], str],
) -> list[PlannedFileChange]:
    """Validate and compute all file changes in memory before touching disk."""
    ops = parse_codex_patch(patch_text)
    # Track in-memory virtual contents in case the same file is touched twice
    virtual_files: dict[str, str] = {}
    changes: list[PlannedFileChange] = []

    for op in ops:
        if op.kind == "add":
            target = resolve_writable(op.path, False)
            rel = relative_path(target)
            before = virtual_files.get(rel)
            if before is None:
                before = target.read_text(encoding="utf-8", errors="replace") if target.exists() else ""
            virtual_files[rel] = op.add_content
            changes.append(
                PlannedFileChange(
                    kind="add",
                    rel_path=rel,
                    target_path=target,
                    before=before,
                    after=op.add_content,
                )
            )
            continue

        if op.kind == "delete":
            target = resolve_writable(op.path, True)
            if target.is_dir():
                raise PatchError(f"Cannot delete directory '{op.path}' via apply_patch.")
            rel = relative_path(target)
            before = virtual_files.get(rel)
            if before is None:
                before = target.read_text(encoding="utf-8", errors="replace")
            virtual_files.pop(rel, None)
            changes.append(
                PlannedFileChange(
                    kind="delete",
                    rel_path=rel,
                    target_path=target,
                    before=before,
                    after=None,
                )
            )
            continue

        if op.kind == "update":
            target = resolve_writable(op.path, True)
            if target.is_dir():
                raise PatchError(f"Cannot update directory '{op.path}'.")
            rel = relative_path(target)
            before = virtual_files.get(rel)
            if before is None:
                before = target.read_text(encoding="utf-8", errors="replace")
            if op.hunks:
                try:
                    after, notes = apply_hunks_to_text(before, op.hunks)
                except PatchError as exc:
                    raise PatchError(f"{rel}: {exc}") from exc
            else:
                after, notes = before, []

            move_path: Path | None = None
            move_rel: str | None = None
            if op.move_to:
                move_path = resolve_writable(op.move_to, False)
                move_rel = relative_path(move_path)
                virtual_files.pop(rel, None)
                virtual_files[move_rel] = after
            else:
                virtual_files[rel] = after

            changes.append(
                PlannedFileChange(
                    kind="update",
                    rel_path=rel,
                    target_path=target,
                    before=before,
                    after=after,
                    move_to_path=move_path,
                    move_to_rel=move_rel,
                    match_notes=notes,
                )
            )
    return changes
