# -*- coding: utf-8 -*-
"""RTK-style pure-Python shell output compressor for slashing noisy CLI/test/build/git tokens."""

from __future__ import annotations

import re

_ANSI_ESCAPE_RE = re.compile(r"\x1b(?:\[[0-9;?]*[ -/]*[@-~]|\][^\x07]*(?:\x07|\x1b\\))")
_HEADER_LINE_RE = re.compile(r"^\[exit_code=(\d+)\s*\|\s*cwd=.*\]$")

_TEST_CMD_RE = re.compile(
    r"(?i)\b(?:pytest|py\.test|unittest|jest|vitest|mocha|ava|go\s+test|cargo\s+test|npm\s+(?:run\s+)?test|pnpm\s+test|yarn\s+test|gradle\s+.*test)\b"
)
_PKG_CMD_RE = re.compile(
    r"(?i)\b(?:pip3?|uv\s+pip|poetry\s+install|npm\s+(?:install|ci|i|update|audit)|pnpm\s+(?:install|i|add)|yarn(?:\s+(?:install|add))?|cargo\s+(?:build|fetch|check))\b"
)
_LINT_CMD_RE = re.compile(
    r"(?i)\b(?:tsc|eslint|ruff|mypy|flake8|pylint|pyright|biome|clippy|gradle\s+(?:assemble|compile|lint|check))\b"
)
_GIT_CMD_RE = re.compile(r"(?i)\bgit\s+(?:status|diff|log|show)\b")

_PKG_NOISE_PATTERNS = (
    "requirement already satisfied:",
    "collecting ",
    "downloading ",
    "using cached ",
    "installing collected packages:",
    "getting requirements to build",
    "preparing metadata",
    "added ",
    "up to date",
    "audited ",
    "packages are looking for funding",
    "run `npm fund`",
    "npm notice",
    "npm warn deprecated",
    "resolving packages",
    "fetching packages",
    "linking dependencies",
    "building fresh packages",
    "compiling ",
    "downloading crates",
)

_LOCKFILE_DIFF_NAMES = (
    "package-lock.json",
    "yarn.lock",
    "pnpm-lock.yaml",
    "cargo.lock",
    "poetry.lock",
    "uv.lock",
    "composer.lock",
)


def _strip_ansi_and_cr(text: str) -> list[str]:
    cleaned = _ANSI_ESCAPE_RE.sub("", text or "")
    out: list[str] = []
    for raw_ln in cleaned.replace("\r\n", "\n").split("\n"):
        if "\r" in raw_ln:
            parts = [p for p in raw_ln.split("\r") if p.strip()]
            ln = parts[-1] if parts else ""
        else:
            ln = raw_ln
        out.append(ln.rstrip())
    return out


def _dedup_consecutive(lines: list[str]) -> list[str]:
    out: list[str] = []
    blank_streak = 0
    prev: str | None = None
    repeat_count = 0

    def _flush() -> None:
        nonlocal repeat_count
        if repeat_count > 1 and out:
            out[-1] = f"{out[-1]}  [x{repeat_count}]"
        repeat_count = 0

    for ln in lines:
        s = ln.strip()
        if not s:
            _flush()
            prev = None
            blank_streak += 1
            if blank_streak <= 1:
                out.append("")
            continue
        blank_streak = 0
        if s == prev:
            repeat_count += 1
            continue
        _flush()
        prev = s
        repeat_count = 1
        out.append(ln)
    _flush()
    return out


def _compress_pkg_output(lines: list[str], exit_code: int | None) -> list[str]:
    kept: list[str] = []
    suppressed = 0
    summary_lines: list[str] = []
    for ln in lines:
        low = ln.strip().lower()
        if not low:
            continue
        is_err = any(k in low for k in ("error", "err!", "failed", "traceback", "conflict", "exception", "missing"))
        if is_err or low.startswith("[exit_code="):
            kept.append(ln)
            continue
        if any(k in low for k in ("successfully installed", "added ", "changed ", "removed ", "finished ", "built ")):
            summary_lines.append(ln)
            continue
        if (
            any(low.startswith(p) or p in low for p in _PKG_NOISE_PATTERNS)
            or re.search(r"(?:\d+(?:\.\d+)?\s*[kmg]?b/s|eta\s+\d+:\d+|^\s*[-=#*]{6,})", low)
        ):
            suppressed += 1
            continue
        if len(kept) < 18 or (exit_code is not None and exit_code != 0):
            kept.append(ln)
        else:
            suppressed += 1

    out: list[str] = []
    if summary_lines:
        out.extend(summary_lines[-3:])
    out.extend(kept[:35])
    if suppressed > 0:
        out.append(f"... [{suppressed} package-manager progress/boilerplate lines compressed]")
    return out or lines[:12]


def _compress_test_output(lines: list[str], exit_code: int | None) -> list[str]:
    if exit_code == 0 and len(lines) > 12:
        # Passing test run: keep summary lines + any warnings only
        important = [
            ln
            for ln in lines
            if re.search(r"(?i)\b(?:passed|ok\b|ran \d+|test suites?:|tests?:|pass\b|warning|skipped|duration|time:)\b", ln)
        ]
        if important:
            omitted = max(0, len(lines) - len(important[-8:]))
            out = important[-8:]
            if omitted > 0:
                out.insert(0, f"... [{omitted} passing test output lines compressed]")
            return out

    kept: list[str] = []
    dropped_pass = 0
    dropped_vendor = 0
    for ln in lines:
        s = ln.strip()
        if not s:
            if kept and kept[-1] != "":
                kept.append("")
            continue
        # Drop noisy passing test lines
        if re.match(r"^(?:PASS\s+|ok\s+|\.+\s*$|.*\bPASSED\b\s*(?:\[\s*\d+%\])?$)", s):
            dropped_pass += 1
            continue
        # Drop external site-packages / node_modules frames in tracebacks
        if ("site-packages" in s or "node_modules" in s) and (
            s.startswith("at ") or s.startswith('File "')
        ):
            dropped_vendor += 1
            continue
        kept.append(ln)

    notes: list[str] = []
    if dropped_pass:
        notes.append(f"{dropped_pass} passing lines")
    if dropped_vendor:
        notes.append(f"{dropped_vendor} vendor frames")
    if notes:
        kept.insert(0, f"[Compressed {', '.join(notes)}]")
    return kept


def _compress_lint_output(lines: list[str]) -> list[str]:
    seen_rules: dict[str, int] = {}
    kept: list[str] = []
    dropped = 0
    rule_re = re.compile(r"\b(TS\d{3,5}|[EFW]\d{3,4}|[A-Z]{1,4}\d{3,4}|@?[a-z-]+/[a-z-]+)\b")

    for ln in lines:
        s = ln.strip()
        if not s:
            continue
        # Keep summary lines unconditionally
        if re.search(r"(?i)\b(?:found \d+ error|problems?|errors?,\s*\d+\s*warnings?|build failed|build successful)\b", s):
            kept.append(ln)
            continue
        m = rule_re.search(s)
        if m:
            code = m.group(1)
            seen_rules[code] = seen_rules.get(code, 0) + 1
            if seen_rules[code] <= 4:
                kept.append(ln)
            else:
                dropped += 1
        else:
            if len(kept) < 35:
                kept.append(ln)
            else:
                dropped += 1

    if dropped > 0:
        top_dup = ", ".join(f"{k}({v}x)" for k, v in sorted(seen_rules.items(), key=lambda kv: -kv[1])[:5] if v > 4)
        extra = f" ({top_dup})" if top_dup else ""
        kept.append(f"... [{dropped} duplicate/overflow diagnostic lines compressed{extra}]")
    return kept


def _compress_git_output(lines: list[str]) -> list[str]:
    out: list[str] = []
    skip_lockfile = False
    skipped_lock_lines = 0

    for ln in lines:
        s = ln.strip()
        # Strip git status verbose hints
        if s.startswith('(use "git ') and s.endswith(")"):
            continue
        if ln.startswith("diff --git "):
            if skip_lockfile and skipped_lock_lines:
                out.append(f"... [{skipped_lock_lines} lockfile diff lines omitted]")
                skipped_lock_lines = 0
            low = ln.lower()
            skip_lockfile = any(lf in low for lf in _LOCKFILE_DIFF_NAMES)
            out.append(ln)
            continue
        if skip_lockfile:
            skipped_lock_lines += 1
            continue
        out.append(ln)

    if skip_lockfile and skipped_lock_lines:
        out.append(f"... [{skipped_lock_lines} lockfile diff lines omitted]")
    return out


def compress_command_output(command: str, raw_output: str) -> tuple[str, int]:
    """
    Compress noisy shell/tool output before it enters LLM context.
    Returns (compressed_text, chars_saved).
    """
    if not raw_output:
        return raw_output, 0

    raw_len = len(raw_output)
    lines = _strip_ansi_and_cr(raw_output)
    if not lines:
        return "", raw_len

    # Preserve Envo's [exit_code=... | cwd=... | ...ms] header verbatim
    header: str | None = None
    exit_code: int | None = None
    body_lines = lines
    m = _HEADER_LINE_RE.match(lines[0].strip())
    if m:
        header = lines[0].strip()
        exit_code = int(m.group(1))
        body_lines = lines[1:]

    cmd = (command or "").strip()
    if len(body_lines) >= 6:
        if _GIT_CMD_RE.search(cmd):
            body_lines = _compress_git_output(body_lines)
        elif _TEST_CMD_RE.search(cmd):
            body_lines = _compress_test_output(body_lines, exit_code)
        elif _PKG_CMD_RE.search(cmd):
            body_lines = _compress_pkg_output(body_lines, exit_code)
        elif _LINT_CMD_RE.search(cmd):
            body_lines = _compress_lint_output(body_lines)

    body_lines = _dedup_consecutive(body_lines)
    # Trim absurdly long single lines (e.g. minified JS bundles or base64 blobs in logs)
    trimmed_body = [
        (ln[:320] + f"... [+{len(ln) - 320} chars]") if len(ln) > 360 else ln
        for ln in body_lines
    ]

    final_lines = ([header] if header else []) + trimmed_body
    result = "\n".join(final_lines).strip()
    saved = max(0, raw_len - len(result))
    return result, saved
