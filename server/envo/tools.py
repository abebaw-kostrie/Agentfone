# -*- coding: utf-8 -*-
"""Strict JSON-schema async tool implementations for Envo AgentGpt."""

from __future__ import annotations

import asyncio
import difflib
import fnmatch
import html
import json
import os
import re
import shutil
import tempfile
from pathlib import Path
from typing import Any
from urllib.parse import quote_plus

import httpx

from envo.code_outline import extract_code_outline, extract_symbol_source, find_symbol_in_workspace
from envo.diagnostics import run_post_edit_diagnostics
from envo.documents import (
    create_csv_file,
    create_html_report,
    create_styled_docx,
    create_styled_pdf,
    create_styled_pptx,
    create_styled_xlsx,
    create_zip_bundle,
    extract_document_text,
    extract_image_fallback_text,
)
from envo.mcp_client import McpClientManager
from envo.output_store import ContextOutputStore
from envo.patcher import PatchError, extract_patch_targets, plan_codex_patch
from envo.repomap import RepoMap
from envo.security import (
    EDIT_TOOLS,
    PathSandbox,
    SecretRedactor,
    SecurityError,
    inspect_and_wrap_untrusted,
    validate_public_url,
)
from envo.shell import BackgroundTaskManager, PersistentShell
from envo.shell_compressor import compress_command_output


_ANSI_ESCAPE_RE = re.compile(r"\x1b(?:\[[0-9;?]*[ -/]*[@-~]|\][^\x07]*(?:\x07|\x1b\\))")


def _clean_shell_output(text: str) -> str:
    """Strip ANSI escape codes, resolve carriage-return progress spinners, and collapse noisy pip/npm runs."""
    if not text:
        return text
    cleaned = _ANSI_ESCAPE_RE.sub("", text)
    raw_lines = cleaned.replace("\r\n", "\n").split("\n")
    out_lines: list[str] = []
    req_sat_count = 0
    blank_streak = 0

    def _flush_req_sat() -> None:
        nonlocal req_sat_count
        if req_sat_count > 1:
            out_lines.append(f"... [{req_sat_count} 'Requirement already satisfied' lines omitted] ...")
        req_sat_count = 0

    for raw_ln in raw_lines:
        # Collapse carriage-return progress bar updates to their final visible text
        if "\r" in raw_ln:
            parts = [p for p in raw_ln.split("\r") if p.strip()]
            ln = parts[-1] if parts else ""
        else:
            ln = raw_ln
        stripped = ln.strip()
        if stripped.startswith("Requirement already satisfied:"):
            req_sat_count += 1
            if req_sat_count == 1:
                out_lines.append(ln)
            continue
        _flush_req_sat()
        if not stripped:
            blank_streak += 1
            if blank_streak <= 1:
                out_lines.append("")
            continue
        blank_streak = 0
        out_lines.append(ln.rstrip())
    _flush_req_sat()
    return "\n".join(out_lines).strip()


def cap_tool_output(
    text: str,
    max_chars: int = 6000,
    hint: str = "Use start_line/end_line or narrower filters to read more.",
    *,
    prefer_tail: bool = False,
) -> str:
    if len(text) <= max_chars:
        return text
    head_ratio = 0.25 if prefer_tail else 0.60
    head_len = max(250, int(max_chars * head_ratio))
    tail_len = max(250, max_chars - head_len - 160)
    cut = len(text) - head_len - tail_len
    return (
        f"{text[:head_len]}\n\n"
        f"... [TRUNCATED {cut:,} chars. {hint}] ...\n\n"
        f"{text[-tail_len:]}"
    )


def make_unified_diff(path_label: str, before: str, after: str) -> str:
    diff_lines = list(
        difflib.unified_diff(
            before.splitlines(keepends=True),
            after.splitlines(keepends=True),
            fromfile=f"a/{path_label}",
            tofile=f"b/{path_label}",
            n=3,
        )
    )
    return "".join(diff_lines) if diff_lines else "(no textual changes)"


def _nearest_match_hint(content: str, needle: str) -> str:
    needle_lines = needle.splitlines()
    if not needle_lines:
        return ""
    first = needle_lines[0].strip()
    lines = content.splitlines()
    best_ratio = 0.0
    best_idx = -1
    for i, line in enumerate(lines):
        ratio = difflib.SequenceMatcher(None, first, line.strip()).ratio()
        if ratio > best_ratio:
            best_ratio = ratio
            best_idx = i
    if best_idx >= 0 and best_ratio >= 0.45:
        start = max(0, best_idx - 2)
        end = min(len(lines), best_idx + len(needle_lines) + 2)
        snippet = "\n".join(f"{n + 1}: {lines[n]}" for n in range(start, end))
        return f"\nNearest match around line {best_idx + 1} (similarity {best_ratio:.0%}):\n{snippet}"
    return ""


DOC_GENERATOR_TOOLS = {
    "generate_pdf",
    "generate_docx",
    "generate_xlsx",
    "generate_pptx",
    "generate_csv",
    "generate_html_report",
    "create_zip_archive",
    "export_artifact",
}

PREVIEW_TOOLS = {"open_preview", "inspect_preview_ui"}
MEDIA_DOC_TOOLS = {"read_document", "inspect_image"}
PLAN_TOOLS = {"propose_plan"}
WEB_TOOLS = {"web_fetch", "web_search"}
GIT_TOOLS = {"git_helper"}
TASK_TOOLS = {"task_start", "task_list", "task_output", "task_kill"}
FILE_MGMT_TOOLS = {"delete_file", "move_file"}
ADVANCED_TOOLS = {"todo_write", "spawn_subagent", "repo_map"}

# Static, cache-invariant core toolset sent upfront in deferred_mode=True (~650 tokens total).
# All specialized tools (docs, preview, media, web, git, tasks, file mgmt, MCP, etc.) stay in the
# deferred catalog and are discovered via tool_search + invoked via call_tool without mutating tools[].
STATIC_CORE_TOOLS = {
    "read_file",
    "read_symbol",
    "list_dir",
    "glob",
    "apply_patch",
    "edit_file",
    "write_file",
    "search",
    "run_command",
    "search_output",
    "tool_search",
    "call_tool",
}

PLAN_STATIC_CORE_TOOLS = {
    "read_file",
    "read_symbol",
    "list_dir",
    "glob",
    "search",
    "search_output",
    "tool_search",
    "call_tool",
    "propose_plan",
}

CONTEXT_MODE_OFFLOAD_TOOLS = {
    "run_command",
    "task_output",
    "git_helper",
    "search",
    "glob",
    "list_dir",
    "web_fetch",
    "web_search",
    "read_document",
}

_RO_DEDUP_QUERY_TOOLS = {"search", "glob", "list_dir"}

_DEFERRED_TOOL_TAGS: dict[str, str] = {
    "list_dir": "filesystem tree directory ls folder browse",
    "glob": "filesystem find files pattern wildcard path",
    "delete_file": "filesystem rm remove unlink delete",
    "move_file": "filesystem mv rename move relocate",
    "multi_edit": "edit patch batch multiple replacements",
    "git_helper": "git status diff log commit branch vcs",
    "task_start": "background server process daemon run start",
    "task_list": "background server process status list",
    "task_output": "background server logs output tail",
    "task_kill": "background server stop kill terminate",
    "web_search": "web internet search online google docs lookup",
    "web_fetch": "web http url fetch download page scrape",
    "open_preview": "web ui preview localhost port html live",
    "inspect_preview_ui": "web ui screenshot browser visual test console",
    "read_document": "pdf docx xlsx pptx zip csv json extract",
    "inspect_image": "image photo png jpg ocr dimensions metadata",
    "generate_pdf": "pdf document export report deliverable download",
    "generate_docx": "docx word document export report download",
    "generate_xlsx": "xlsx excel spreadsheet workbook export download",
    "generate_pptx": "pptx powerpoint slides deck presentation download",
    "generate_csv": "csv table export spreadsheet download",
    "generate_html_report": "html web report standalone page download",
    "create_zip_archive": "zip bundle package archive folder download",
    "export_artifact": "download export file card chat deliver",
    "repo_map": "workspace symbols repository map overview",
    "todo_write": "todo checklist tasks progress tracker",
    "propose_plan": "plan architecture approval steps proposal",
    "spawn_subagent": "subagent research parallel read-only summary",
}


def _atomic_write_text(target: Path, content: str) -> None:
    """Crash-safe atomic file write via same-directory temp file + os.replace."""
    target.parent.mkdir(parents=True, exist_ok=True)
    fd, tmp_name = tempfile.mkstemp(prefix=f".{target.name}.", suffix=".tmp", dir=str(target.parent))
    tmp_path = Path(tmp_name)
    try:
        with os.fdopen(fd, "w", encoding="utf-8", newline="") as fh:
            fh.write(content)
            fh.flush()
            try:
                os.fsync(fh.fileno())
            except OSError:
                pass
        os.replace(str(tmp_path), str(target))
    except Exception:
        try:
            tmp_path.unlink(missing_ok=True)
        except OSError:
            pass
        raise


def _reindent_block(new_str: str, indent_delta: int, indent_unit: str = " ") -> str:
    """Shifts indentation of replacement lines to match the actual file's indentation."""
    if indent_delta == 0:
        return new_str
    adjusted: list[str] = []
    for line in new_str.splitlines(keepends=True):
        if not line.strip():
            adjusted.append(line)
        elif indent_delta > 0:
            adjusted.append((indent_unit * indent_delta) + line)
        else:
            strip_n = min(-indent_delta, len(line) - len(line.lstrip(" \t")))
            adjusted.append(line[strip_n:])
    return "".join(adjusted)


def _apply_smart_edit(
    before: str,
    old_str: str,
    new_str: str,
    *,
    replace_all: bool = False,
) -> tuple[str | None, int, str]:
    """
    5-tier smart block patcher:
      1. Exact match
      2. CRLF/LF normalized exact match
      3. Trailing-whitespace-tolerant line match
      4. Indentation-flexible unique block match (auto-adjusts new_str indent!)
      5. High-confidence (>=92%) unique sliding-window fuzzy match
    Returns (updated_text_or_None, replacement_count, match_mode_note).
    """
    if not old_str:
        return None, 0, "empty"

    # Tier 1: Exact match
    exact_count = before.count(old_str)
    if exact_count > 0:
        if exact_count > 1 and not replace_all:
            return None, exact_count, "ambiguous"
        after = before.replace(old_str, new_str) if replace_all else before.replace(old_str, new_str, 1)
        return after, exact_count if replace_all else 1, "exact"

    # Tier 2: Line-ending normalized (\r\n -> \n) match
    eol = "\r\n" if "\r\n" in before else "\n"
    norm_before = before.replace("\r\n", "\n")
    norm_old = old_str.replace("\r\n", "\n")
    norm_new = new_str.replace("\r\n", "\n")
    norm_count = norm_before.count(norm_old)
    if norm_count > 0:
        if norm_count > 1 and not replace_all:
            return None, norm_count, "ambiguous"
        replaced = norm_before.replace(norm_old, norm_new) if replace_all else norm_before.replace(norm_old, norm_new, 1)
        return (replaced.replace("\n", "\r\n") if eol == "\r\n" else replaced), (norm_count if replace_all else 1), "eol_normalized"

    before_lines = norm_before.splitlines(keepends=True)
    old_lines = norm_old.splitlines()
    n_old = len(old_lines)
    if n_old == 0 or n_old > len(before_lines):
        return None, 0, "not_found"

    # Helper to reconstruct replacement preserving trailing newline semantics
    def _splice_range(start_i: int, end_i: int, replacement_text: str) -> str:
        had_nl = before_lines[end_i - 1].endswith("\n")
        rep = replacement_text
        if had_nl and rep and not rep.endswith("\n"):
            rep += "\n"
        elif not had_nl and rep.endswith("\n"):
            rep = rep[:-1]
        out_str = "".join(before_lines[:start_i]) + rep + "".join(before_lines[end_i:])
        return out_str.replace("\n", "\r\n") if eol == "\r\n" else out_str

    # Tier 3: Trailing-whitespace trimmed line match
    old_rstrip = [ln.rstrip() for ln in old_lines]
    t3_matches: list[int] = []
    for i in range(len(before_lines) - n_old + 1):
        if all(before_lines[i + k].rstrip("\r\n").rstrip() == old_rstrip[k] for k in range(n_old)):
            t3_matches.append(i)
    if len(t3_matches) == 1:
        return _splice_range(t3_matches[0], t3_matches[0] + n_old, norm_new), 1, "trailing_ws_tolerant"
    if len(t3_matches) > 1:
        if replace_all:
            cur = norm_before
            for start_i in reversed(t3_matches):
                b_lines = cur.splitlines(keepends=True)
                had_nl = b_lines[start_i + n_old - 1].endswith("\n")
                rep = norm_new + ("\n" if had_nl and norm_new and not norm_new.endswith("\n") else "")
                cur = "".join(b_lines[:start_i]) + rep + "".join(b_lines[start_i + n_old:])
            return (cur.replace("\n", "\r\n") if eol == "\r\n" else cur), len(t3_matches), "trailing_ws_tolerant"
        return None, len(t3_matches), "ambiguous"

    # Tier 4: Indentation-flexible unique block match (re-indents new_str automatically!)
    old_stripped = [ln.strip() for ln in old_lines]
    if any(old_stripped):
        t4_matches: list[int] = []
        for i in range(len(before_lines) - n_old + 1):
            if all(before_lines[i + k].strip() == old_stripped[k] for k in range(n_old)):
                t4_matches.append(i)
        if len(t4_matches) == 1:
            idx0 = t4_matches[0]
            # Compute indent delta from first non-empty line
            delta = 0
            for k in range(n_old):
                if old_stripped[k]:
                    file_indent = len(before_lines[idx0 + k]) - len(before_lines[idx0 + k].lstrip(" \t"))
                    old_indent = len(old_lines[k]) - len(old_lines[k].lstrip(" \t"))
                    delta = file_indent - old_indent
                    break
            adjusted_new = _reindent_block(norm_new, delta)
            return _splice_range(idx0, idx0 + n_old, adjusted_new), 1, "indent_tolerant"
        if len(t4_matches) > 1 and not replace_all:
            return None, len(t4_matches), "ambiguous"

    # Tier 5: Unique high-confidence (>=92%) fuzzy block match for multi-line patches
    if n_old >= 3 and not replace_all:
        old_joined = "\n".join(old_lines)
        best_ratio = 0.0
        second_ratio = 0.0
        best_start = -1
        for i in range(len(before_lines) - n_old + 1):
            cand = "".join(before_lines[i : i + n_old]).rstrip("\n")
            ratio = difflib.SequenceMatcher(None, cand, old_joined).ratio()
            if ratio > best_ratio:
                second_ratio = best_ratio
                best_ratio = ratio
                best_start = i
            elif ratio > second_ratio:
                second_ratio = ratio
        if best_start >= 0 and best_ratio >= 0.92 and (best_ratio - second_ratio) >= 0.04:
            return _splice_range(best_start, best_start + n_old, norm_new), 1, f"fuzzy_{int(best_ratio * 100)}pct"

    return None, 0, "not_found"


CORE_TOOL_SCHEMAS: list[dict[str, Any]] = [
    {
        "type": "function",
        "function": {
            "name": "read_file",
            "description": "Read 1 file (path) OR batch up to 6 files in ONE call (paths=[...]) - prefer paths=[...] over multiple read_file calls. Auto-outlines files >220 lines unless start_line/end_line or outline=false is given.",
            "parameters": {
                "type": "object",
                "properties": {
                    "path": {"type": "string"},
                    "paths": {"type": "array", "items": {"type": "string"}},
                    "start_line": {"type": "integer"},
                    "end_line": {"type": "integer"},
                    "outline": {"type": "boolean"},
                },
                "required": [],
            },
        },
    },
    {
        "type": "function",
        "function": {
            "name": "read_symbol",
            "description": "Read exact class, method (Class.method), or function definition(s) directly without reading whole files; pass symbols=[...] to fetch multiple symbols in ONE call.",
            "parameters": {
                "type": "object",
                "properties": {
                    "symbol": {"type": "string"},
                    "symbols": {"type": "array", "items": {"type": "string"}},
                    "path": {"type": "string"},
                    "include_imports": {"type": "boolean"},
                },
                "required": [],
            },
        },
    },
    {
        "type": "function",
        "function": {
            "name": "search_output",
            "description": "Query stored large tool/command logs (out_xxxxxx) by keyword, regex, or line_start/line_end, or list handles.",
            "parameters": {
                "type": "object",
                "properties": {
                    "handle": {"type": "string"},
                    "query": {"type": "string"},
                    "regex": {"type": "boolean"},
                    "line_start": {"type": "integer"},
                    "line_end": {"type": "integer"},
                    "context_lines": {"type": "integer"},
                },
                "required": [],
            },
        },
    },
    {
        "type": "function",
        "function": {
            "name": "tool_search",
            "description": "Discover specialized deferred tools ONLY when needed (git, web, tasks, preview, docs/PDF/DOCX/XLSX/ZIP, delete/move, MCP, todo, subagent). Combine keywords in ONE query.",
            "parameters": {
                "type": "object",
                "properties": {
                    "query": {"type": "string"},
                },
                "required": ["query"],
            },
        },
    },
    {
        "type": "function",
        "function": {
            "name": "call_tool",
            "description": "Invoke a deferred or MCP tool discovered via tool_search by name and arguments object.",
            "parameters": {
                "type": "object",
                "properties": {
                    "name": {"type": "string"},
                    "arguments": {"type": "object", "properties": {}, "required": [], "additionalProperties": True},
                },
                "required": ["name"],
            },
        },
    },
    {
        "type": "function",
        "function": {
            "name": "read_document",
            "description": "Extract text/tables from PDF, DOCX, XLSX, PPTX, ZIP, CSV, or JSON.",
            "parameters": {
                "type": "object",
                "properties": {
                    "path": {"type": "string"},
                    "max_chars": {"type": "integer", "minimum": 1000, "maximum": 40000, "default": 18000},
                },
                "required": ["path"],
            },
        },
    },
    {
        "type": "function",
        "function": {
            "name": "inspect_image",
            "description": "Inspect image dimensions, metadata, and OCR text.",
            "parameters": {
                "type": "object",
                "properties": {"path": {"type": "string"}},
                "required": ["path"],
            },
        },
    },
    {
        "type": "function",
        "function": {
            "name": "generate_pdf",
            "description": "ONLY call when the user explicitly requests a PDF file. Renders rich Markdown (headings, callouts > [!NOTE]/[!TIP]/[!WARNING], wrapped tables, local images ![alt](path), bullet/numbered lists, code blocks) into a publication-grade themed PDF and delivers a Download card in chat.",
            "parameters": {
                "type": "object",
                "properties": {
                    "path": {"type": "string", "description": "Output .pdf file path (e.g. 'reports/audit.pdf')"},
                    "title": {"type": "string", "description": "Document cover title"},
                    "subtitle": {"type": "string", "description": "Optional subtitle or executive tagline"},
                    "author": {"type": "string", "description": "Optional author or organization name"},
                    "theme": {"type": "string", "enum": ["slate", "navy", "emerald", "crimson", "minimal"], "default": "slate"},
                    "markdown": {"type": "string", "description": "Rich Markdown body with headings, callouts, lists, tables, local images, and code blocks"},
                },
                "required": ["path", "title", "markdown"],
            },
        },
    },
    {
        "type": "function",
        "function": {
            "name": "generate_docx",
            "description": "ONLY call when the user explicitly requests a Word (.docx) document. Renders rich Markdown (headings, callouts, styled zebra tables, local images, inline bold/italic/code, page numbers) into a themed .docx and delivers a Download card in chat.",
            "parameters": {
                "type": "object",
                "properties": {
                    "path": {"type": "string", "description": "Output .docx file path (e.g. 'reports/spec.docx')"},
                    "title": {"type": "string", "description": "Document title"},
                    "subtitle": {"type": "string", "description": "Optional subtitle"},
                    "author": {"type": "string", "description": "Optional author or organization name"},
                    "theme": {"type": "string", "enum": ["slate", "navy", "emerald", "crimson", "minimal"], "default": "slate"},
                    "markdown": {"type": "string", "description": "Rich Markdown body with headings, callouts, lists, tables, images, and code blocks"},
                },
                "required": ["path", "title", "markdown"],
            },
        },
    },
    {
        "type": "function",
        "function": {
            "name": "generate_xlsx",
            "description": "ONLY call when the user explicitly requests an Excel (.xlsx) spreadsheet. Creates a styled multi-sheet workbook with frozen filtered headers, zebra rows, auto-fitted widths, optional summary row, and Excel formulas (e.g. '=SUM(B4:B10)') and delivers a Download card in chat.",
            "parameters": {
                "type": "object",
                "properties": {
                    "path": {"type": "string", "description": "Output .xlsx path (e.g. 'reports/budget.xlsx')"},
                    "title": {"type": "string", "description": "Workbook title"},
                    "theme": {"type": "string", "enum": ["slate", "navy", "emerald", "crimson", "minimal"], "default": "emerald"},
                    "sheets": {
                        "type": "array",
                        "description": "One or more worksheet definitions",
                        "items": {
                            "type": "object",
                            "properties": {
                                "name": {"type": "string"},
                                "title": {"type": "string"},
                                "headers": {"type": "array", "items": {"type": "string"}},
                                "rows": {"type": "array", "items": {"type": "array", "items": {}}},
                                "summary_row": {"type": "array", "items": {}},
                                "freeze_header": {"type": "boolean", "default": True},
                            },
                            "required": ["name", "headers", "rows"],
                        },
                    },
                },
                "required": ["path", "title", "sheets"],
            },
        },
    },
    {
        "type": "function",
        "function": {
            "name": "generate_pptx",
            "description": "ONLY call when the user explicitly requests a PowerPoint (.pptx) presentation. Generates a 16:9 widescreen themed slide deck with cover slide, bullets, two-column layouts, tables, local images, and speaker notes, delivering a Download card in chat.",
            "parameters": {
                "type": "object",
                "properties": {
                    "path": {"type": "string", "description": "Output .pptx path (e.g. 'decks/pitch.pptx')"},
                    "title": {"type": "string", "description": "Presentation cover title"},
                    "subtitle": {"type": "string", "description": "Optional cover subtitle"},
                    "author": {"type": "string", "description": "Optional author or presenter"},
                    "theme": {"type": "string", "enum": ["slate", "navy", "emerald", "crimson", "minimal"], "default": "navy"},
                    "slides": {
                        "type": "array",
                        "items": {
                            "type": "object",
                            "properties": {
                                "title": {"type": "string"},
                                "bullets": {"type": "array", "items": {"type": "string"}},
                                "left_title": {"type": "string"},
                                "left_bullets": {"type": "array", "items": {"type": "string"}},
                                "right_title": {"type": "string"},
                                "right_bullets": {"type": "array", "items": {"type": "string"}},
                                "table": {
                                    "type": "object",
                                    "properties": {
                                        "headers": {"type": "array", "items": {"type": "string"}},
                                        "rows": {"type": "array", "items": {"type": "array", "items": {"type": "string"}}},
                                    },
                                    "required": [],
                                },
                                "image_path": {"type": "string"},
                                "notes": {"type": "string"},
                            },
                            "required": ["title"],
                        },
                    },
                },
                "required": ["path", "title", "slides"],
            },
        },
    },
    {
        "type": "function",
        "function": {
            "name": "generate_csv",
            "description": "ONLY call when the user explicitly requests a CSV file export. Writes a UTF-8-BOM CSV file and delivers a Download card in chat.",
            "parameters": {
                "type": "object",
                "properties": {
                    "path": {"type": "string", "description": "Output .csv path (e.g. 'exports/data.csv')"},
                    "title": {"type": "string", "description": "Display title for the download card"},
                    "headers": {"type": "array", "items": {"type": "string"}},
                    "rows": {"type": "array", "items": {"type": "array", "items": {}}},
                },
                "required": ["path", "headers", "rows"],
            },
        },
    },
    {
        "type": "function",
        "function": {
            "name": "generate_html_report",
            "description": "ONLY call when the user explicitly requests an HTML report or standalone web page file. Generates a responsive self-contained HTML5 report from Markdown (or raw_html) and delivers a Download card in chat.",
            "parameters": {
                "type": "object",
                "properties": {
                    "path": {"type": "string", "description": "Output .html path (e.g. 'reports/dashboard.html')"},
                    "title": {"type": "string"},
                    "subtitle": {"type": "string"},
                    "author": {"type": "string"},
                    "theme": {"type": "string", "enum": ["slate", "navy", "emerald", "crimson", "minimal"], "default": "slate"},
                    "markdown": {"type": "string", "description": "Markdown body rendered into styled responsive HTML"},
                    "raw_html": {"type": "string", "description": "Optional complete custom HTML document instead of markdown"},
                },
                "required": ["path", "title"],
            },
        },
    },
    {
        "type": "function",
        "function": {
            "name": "create_zip_archive",
            "description": "ONLY call when the user explicitly asks to zip, bundle, or package files/folders for download. Creates a clean .zip archive (skipping .git, node_modules, .venv, .env) and delivers a Download card in chat.",
            "parameters": {
                "type": "object",
                "properties": {
                    "path": {"type": "string", "description": "Output .zip path (e.g. 'exports/project.zip')"},
                    "title": {"type": "string", "description": "Display title for the download card"},
                    "sources": {
                        "type": "array",
                        "items": {"type": "string"},
                        "description": "Workspace-relative file or folder paths to include (default: ['.'])",
                    },
                },
                "required": ["path"],
            },
        },
    },
    {
        "type": "function",
        "function": {
            "name": "export_artifact",
            "description": "ONLY call when the user explicitly asks to download or send an existing workspace file (e.g. .py, .json, .md, .png, .sql, .txt) into chat. Emits a one-tap Download card for that file.",
            "parameters": {
                "type": "object",
                "properties": {
                    "path": {"type": "string", "description": "Existing workspace-relative file path to deliver"},
                    "title": {"type": "string", "description": "Optional friendly card title"},
                },
                "required": ["path"],
            },
        },
    },
    {
        "type": "function",
        "function": {
            "name": "list_dir",
            "description": "List directory tree (use directly to inspect folder layout; skip if already shown in workspace_probe).",
            "parameters": {
                "type": "object",
                "properties": {
                    "path": {"type": "string"},
                    "depth": {"type": "integer"},
                },
                "required": [],
            },
        },
    },
    {
        "type": "function",
        "function": {
            "name": "write_file",
            "description": "Create a single new file (prefer apply_patch for edits or creating multiple files in ONE call).",
            "parameters": {
                "type": "object",
                "properties": {"path": {"type": "string"}, "content": {"type": "string"}},
                "required": ["path", "content"],
            },
        },
    },
    {
        "type": "function",
        "function": {
            "name": "edit_file",
            "description": "Single targeted replacement in one file (prefer apply_patch for multi-file edits in ONE call).",
            "parameters": {
                "type": "object",
                "properties": {
                    "path": {"type": "string"},
                    "old_str": {"type": "string"},
                    "new_str": {"type": "string"},
                    "replace_all": {"type": "boolean"},
                },
                "required": ["path", "old_str", "new_str"],
            },
        },
    },
    {
        "type": "function",
        "function": {
            "name": "multi_edit",
            "description": "Batch edits to one file.",
            "parameters": {
                "type": "object",
                "properties": {
                    "path": {"type": "string"},
                    "edits": {
                        "type": "array",
                        "items": {
                            "type": "object",
                            "properties": {
                                "old_str": {"type": "string"},
                                "new_str": {"type": "string"},
                                "replace_all": {"type": "boolean"},
                            },
                            "required": ["old_str", "new_str"],
                        },
                    },
                },
                "required": ["path", "edits"],
            },
        },
    },
    {
        "type": "function",
        "function": {
            "name": "apply_patch",
            "description": "Atomic multi-file patch (Codex DSL: '*** Begin Patch', '*** Add File:' / '*** Update File:' / '*** Delete File:', '@@' hunks with ' '/'-'/'+' lines, '*** End Patch'). Prefer for edits and multi-file creates.",
            "parameters": {
                "type": "object",
                "properties": {"patch": {"type": "string"}},
                "required": ["patch"],
            },
        },
    },
    {
        "type": "function",
        "function": {
            "name": "delete_file",
            "description": "Delete file or empty dir.",
            "parameters": {
                "type": "object",
                "properties": {"path": {"type": "string"}},
                "required": ["path"],
            },
        },
    },
    {
        "type": "function",
        "function": {
            "name": "move_file",
            "description": "Move/rename path.",
            "parameters": {
                "type": "object",
                "properties": {"source": {"type": "string"}, "destination": {"type": "string"}},
                "required": ["source", "destination"],
            },
        },
    },
    {
        "type": "function",
        "function": {
            "name": "glob",
            "description": "Find file paths matching a glob pattern (e.g. '**/*.py').",
            "parameters": {
                "type": "object",
                "properties": {"pattern": {"type": "string"}},
                "required": ["pattern"],
            },
        },
    },
    {
        "type": "function",
        "function": {
            "name": "search",
            "description": "Regex search across files (combine related terms as 'foo|bar' in ONE call instead of multiple searches).",
            "parameters": {
                "type": "object",
                "properties": {
                    "pattern": {"type": "string"},
                    "path": {"type": "string"},
                    "glob": {"type": "string"},
                    "context": {"type": "integer"},
                },
                "required": ["pattern"],
            },
        },
    },
    {
        "type": "function",
        "function": {
            "name": "run_command",
            "description": "Run one shell command (chain related checks with '&&'/';' in ONE call; never use for reading/listing files).",
            "parameters": {
                "type": "object",
                "properties": {
                    "command": {"type": "string"},
                    "timeout": {"type": "integer"},
                    "background": {"type": "boolean"},
                },
                "required": ["command"],
            },
        },
    },
    {
        "type": "function",
        "function": {
            "name": "task_start",
            "description": "Start a background server/process.",
            "parameters": {
                "type": "object",
                "properties": {"command": {"type": "string"}},
                "required": ["command"],
            },
        },
    },
    {
        "type": "function",
        "function": {
            "name": "task_list",
            "description": "List background tasks.",
            "parameters": {"type": "object", "properties": {}, "required": []},
        },
    },
    {
        "type": "function",
        "function": {
            "name": "task_output",
            "description": "Read tail output of a background task.",
            "parameters": {
                "type": "object",
                "properties": {"id": {"type": "string"}, "tail": {"type": "integer", "default": 60}},
                "required": ["id"],
            },
        },
    },
    {
        "type": "function",
        "function": {
            "name": "task_kill",
            "description": "Stop a background task.",
            "parameters": {
                "type": "object",
                "properties": {"id": {"type": "string"}},
                "required": ["id"],
            },
        },
    },
    {
        "type": "function",
        "function": {
            "name": "web_fetch",
            "description": "Fetch a public HTTP/HTTPS page.",
            "parameters": {
                "type": "object",
                "properties": {"url": {"type": "string"}},
                "required": ["url"],
            },
        },
    },
    {
        "type": "function",
        "function": {
            "name": "web_search",
            "description": "Search the public web.",
            "parameters": {
                "type": "object",
                "properties": {"query": {"type": "string"}},
                "required": ["query"],
            },
        },
    },
    {
        "type": "function",
        "function": {
            "name": "repo_map",
            "description": "Query workspace symbol map.",
            "parameters": {
                "type": "object",
                "properties": {"query": {"type": "string"}},
                "required": [],
            },
        },
    },
    {
        "type": "function",
        "function": {
            "name": "todo_write",
            "description": "Update live todo list (use only for 3+ step builds).",
            "parameters": {
                "type": "object",
                "properties": {
                    "items": {
                        "type": "array",
                        "items": {
                            "type": "object",
                            "properties": {
                                "id": {"type": "string"},
                                "content": {"type": "string"},
                                "status": {"type": "string", "enum": ["pending", "in_progress", "completed"]},
                            },
                            "required": ["id", "content", "status"],
                        },
                    }
                },
                "required": ["items"],
            },
        },
    },
    {
        "type": "function",
        "function": {
            "name": "propose_plan",
            "description": "Submit a structured plan for user approval.",
            "parameters": {
                "type": "object",
                "properties": {
                    "title": {"type": "string"},
                    "summary": {"type": "string"},
                    "steps": {"type": "array", "items": {"type": "string"}},
                    "files_to_touch": {"type": "array", "items": {"type": "string"}},
                },
                "required": ["title", "steps"],
            },
        },
    },
    {
        "type": "function",
        "function": {
            "name": "spawn_subagent",
            "description": "Run a fast read-only subagent to research files/web and return a concise summary.",
            "parameters": {
                "type": "object",
                "properties": {"task": {"type": "string"}},
                "required": ["task"],
            },
        },
    },
    {
        "type": "function",
        "function": {
            "name": "git_helper",
            "description": "Run git status/diff/add/commit/branch/log.",
            "parameters": {
                "type": "object",
                "properties": {
                    "action": {"type": "string", "enum": ["status", "diff", "add", "commit", "branch", "log"]},
                    "paths": {"type": "array", "items": {"type": "string"}},
                    "message": {"type": "string"},
                    "branch_name": {"type": "string"},
                    "limit": {"type": "integer", "minimum": 1, "maximum": 50, "default": 10},
                },
                "required": ["action"],
            },
        },
    },
    {
        "type": "function",
        "function": {
            "name": "open_preview",
            "description": "Publish a Live Preview card for a local dev server port or static HTML path.",
            "parameters": {
                "type": "object",
                "properties": {
                    "port": {"type": "integer", "minimum": 1, "maximum": 65535},
                    "path": {"type": "string"},
                    "title": {"type": "string"},
                },
                "required": [],
            },
        },
    },
    {
        "type": "function",
        "function": {
            "name": "inspect_preview_ui",
            "description": "Capture headless browser screenshot(s) and console errors of a running preview.",
            "parameters": {
                "type": "object",
                "properties": {
                    "url": {"type": "string"},
                    "port": {"type": "integer", "minimum": 1, "maximum": 65535},
                    "viewport": {"type": "string", "enum": ["mobile", "tablet", "desktop"], "default": "mobile"},
                    "wait_ms": {"type": "integer", "minimum": 200, "maximum": 10000, "default": 1200},
                    "full_page": {"type": "boolean", "default": False},
                    "caption": {"type": "string"},
                    "actions": {
                        "type": "array",
                        "items": {
                            "type": "object",
                            "properties": {
                                "type": {"type": "string", "enum": ["click", "fill", "scroll", "wait"]},
                                "selector": {"type": "string"},
                                "value": {"type": "string"},
                                "y": {"type": "integer"},
                                "ms": {"type": "integer"},
                                "label": {"type": "string"},
                            },
                            "required": ["type"],
                        },
                    },
                },
                "required": [],
            },
        },
    },
]


class ToolExecutor:
    """Executes core tools and MCP tools inside the sandbox with secret redaction and diff previews."""

    def __init__(
        self,
        *,
        sandbox: PathSandbox,
        shell: PersistentShell,
        tasks: BackgroundTaskManager,
        repo_map: RepoMap,
        redactor: SecretRedactor,
        mcp: McpClientManager,
        max_output_chars: int = 16000,
        default_timeout: int = 90,
        enable_post_edit_diagnostics: bool = True,
        output_store: ContextOutputStore | None = None,
        session_id: str = "",
        context_mode_offload_chars: int = 1200,
        on_task_update=None,
        on_artifact_created=None,
        on_preview_requested=None,
        on_visual_inspect=None,
    ) -> None:
        self.sandbox = sandbox
        self.shell = shell
        self.tasks = tasks
        self.repo_map = repo_map
        self.redactor = redactor
        self.mcp = mcp
        self.max_output_chars = max_output_chars
        self.default_timeout = default_timeout
        self.enable_post_edit_diagnostics = enable_post_edit_diagnostics
        self.output_store = output_store
        self.session_id = session_id
        self.context_mode_offload_chars = max(400, int(context_mode_offload_chars))
        self.on_task_update = on_task_update
        self.on_artifact_created = on_artifact_created
        self.on_preview_requested = on_preview_requested
        self.on_visual_inspect = on_visual_inspect
        self._web_client = httpx.AsyncClient(
            timeout=15.0,
            follow_redirects=False,
            headers={"User-Agent": "EnvoAgentGpt/1.0 (+https://envo.local)"},
        )
        # Tracks unchanged read_file ranges currently verbatim in active context:
        # (rel_path, start_line, end_line) -> (mtime_ns, file_size, turn_index)
        self._read_file_cache: dict[tuple[str, int, int], tuple[int, int, int]] = {}
        # Tracks unchanged read_symbol fetches: (rel_path, symbol_key) -> (mtime_ns, file_size, turn_index)
        self._read_symbol_cache: dict[tuple[str, str], tuple[int, int, int]] = {}
        # Per-turn cache for identical read-only queries (search, glob, list_dir); cleared on any edit
        self._ro_query_cache: dict[str, int] = {}
        self._current_turn_index: int = 1
        # Cumulative token-savings telemetry (characters saved per optimization category)
        self._savings_chars_total: dict[str, int] = {
            "shell_compressor": 0,
            "outline_reader": 0,
            "symbol_reader": 0,
            "read_dedup": 0,
            "apply_patch": 0,
            "context_mode": 0,
            "deferred_schemas": 0,
            "dcp_pruner": 0,
        }
        self._savings_chars_pending: dict[str, int] = {k: 0 for k in self._savings_chars_total}

    def record_savings(self, category: str, chars_saved: int) -> None:
        if chars_saved <= 0:
            return
        self._savings_chars_total[category] = self._savings_chars_total.get(category, 0) + int(chars_saved)
        self._savings_chars_pending[category] = self._savings_chars_pending.get(category, 0) + int(chars_saved)

    def consume_savings_tokens_delta(self) -> dict[str, int]:
        """Return estimated tokens saved since last usage event and reset pending counters."""
        out: dict[str, int] = {}
        for k, chars in list(self._savings_chars_pending.items()):
            if chars > 0:
                out[k] = max(1, chars // 4)
                self._savings_chars_pending[k] = 0
        return out

    def set_turn_index(self, turn_index: int) -> None:
        new_turn = max(1, int(turn_index))
        if new_turn != self._current_turn_index:
            self._ro_query_cache.clear()
        self._current_turn_index = new_turn

    def clear_read_cache(self, rel_path: str | None = None) -> None:
        self._ro_query_cache.clear()
        if rel_path is None:
            self._read_file_cache.clear()
            self._read_symbol_cache.clear()
        else:
            norm = rel_path.replace("\\", "/")
            for k in [key for key in self._read_file_cache if key[0] == norm]:
                self._read_file_cache.pop(k, None)
            for k in [key for key in self._read_symbol_cache if key[0] == norm]:
                self._read_symbol_cache.pop(k, None)

    async def close(self) -> None:
        await self._web_client.aclose()

    def _all_catalog_schemas(self) -> list[dict[str, Any]]:
        return [*CORE_TOOL_SCHEMAS, *self.mcp.openai_tool_schemas()]

    def all_schemas(
        self,
        read_only_only: bool = False,
        *,
        deferred_mode: bool = False,
        include_doc_generators: bool = True,
        include_preview_tools: bool = True,
        include_media_tools: bool = True,
        include_plan_tools: bool = True,
        include_web_tools: bool = True,
        include_git_tools: bool = True,
        include_task_tools: bool = True,
        include_file_mgmt_tools: bool = True,
        include_advanced_tools: bool = True,
    ) -> list[dict[str, Any]]:
        if deferred_mode:
            allowed = PLAN_STATIC_CORE_TOOLS if (read_only_only or include_plan_tools is True and read_only_only) else STATIC_CORE_TOOLS
            if read_only_only and not include_plan_tools:
                allowed = PLAN_STATIC_CORE_TOOLS - {"propose_plan"}
            return [s for s in CORE_TOOL_SCHEMAS if s["function"]["name"] in allowed]

        ro_names = {
            "read_file",
            "read_symbol",
            "search_output",
            "tool_search",
            "read_document",
            "inspect_image",
            "list_dir",
            "glob",
            "search",
            "repo_map",
            "web_fetch",
            "web_search",
        }
        base: list[dict[str, Any]] = []
        for s in CORE_TOOL_SCHEMAS:
            fname = s["function"]["name"]
            if fname in {"tool_search", "call_tool"}:
                continue
            if read_only_only and fname not in ro_names:
                continue
            if not include_doc_generators and fname in DOC_GENERATOR_TOOLS:
                continue
            if not include_preview_tools and fname in PREVIEW_TOOLS:
                continue
            if not include_media_tools and fname in MEDIA_DOC_TOOLS:
                continue
            if not include_plan_tools and fname in PLAN_TOOLS:
                continue
            if not include_web_tools and fname in WEB_TOOLS:
                continue
            if not include_git_tools and fname in GIT_TOOLS:
                continue
            if not include_task_tools and fname in TASK_TOOLS:
                continue
            if not include_file_mgmt_tools and fname in FILE_MGMT_TOOLS:
                continue
            if not include_advanced_tools and fname in ADVANCED_TOOLS:
                continue
            base.append(s)
        if not read_only_only:
            base = base + self.mcp.openai_tool_schemas()
        return base

    def deferred_schema_savings_chars(
        self,
        *,
        read_only_only: bool = False,
        include_plan_tools: bool = True,
    ) -> int:
        full_sz = len(json.dumps(self._all_catalog_schemas(), separators=(",", ":")))
        slim_sz = len(
            json.dumps(
                self.all_schemas(
                    read_only_only=read_only_only,
                    deferred_mode=True,
                    include_plan_tools=include_plan_tools,
                ),
                separators=(",", ":"),
            )
        )
        return max(0, full_sz - slim_sz)

    @staticmethod
    def unwrap_call_tool(name: str, args: dict[str, Any]) -> tuple[str, dict[str, Any], str | None]:
        """Unwraps `call_tool(name=..., arguments={...})` into (tool_name, args, error_or_none)."""
        if name != "call_tool":
            return name, args, None
        inner_name = str(args.get("name") or "").strip()
        if not inner_name or inner_name == "call_tool":
            return "", {}, "Error: call_tool requires a valid non-recursive target tool 'name'."
        raw_inner_args = args.get("arguments")
        if isinstance(raw_inner_args, str):
            try:
                parsed = json.loads(raw_inner_args)
                inner_args = parsed if isinstance(parsed, dict) else {}
            except Exception:
                inner_args = {}
        elif isinstance(raw_inner_args, dict):
            inner_args = raw_inner_args
        else:
            inner_args = {k: v for k, v in args.items() if k not in {"name", "arguments"}}
        return inner_name, inner_args, None

    def _resolve_writable_path(self, raw_path: str, *, must_exist: bool = False) -> Path:
        """Resolve a writable path inside the sandbox, allowing project .env/.env.local creation/updates."""
        name = Path(raw_path.replace("\\", "/")).name.lower()
        if name in {".env", ".env.local"}:
            target = self.sandbox.resolve(raw_path, allow_sensitive=True, must_exist=must_exist)
            if target.exists():
                existing = target.read_text(encoding="utf-8", errors="ignore")
                if "ENVO_AUTH_TOKEN=" in existing:
                    raise SecurityError("Refusing to modify the Envo server's own .env file.")
            return target
        return self.sandbox.resolve(raw_path, must_exist=must_exist)

    def preview_diff(self, name: str, args: dict[str, Any]) -> str | None:
        """Generates a unified diff preview BEFORE approval for file write/edit operations."""
        name, args, unwrap_err = self.unwrap_call_tool(name, args)
        if unwrap_err:
            return None
        try:
            if name == "write_file":
                target = self._resolve_writable_path(args["path"])
                before = target.read_text(encoding="utf-8", errors="replace") if target.exists() else ""
                return self.redactor.redact(make_unified_diff(self.sandbox.relative(target), before, args.get("content", "")))
            if name == "edit_file":
                target = self._resolve_writable_path(args["path"], must_exist=True)
                before = target.read_text(encoding="utf-8", errors="replace")
                after, _, _ = _apply_smart_edit(before, args["old_str"], args["new_str"], replace_all=bool(args.get("replace_all")))
                if after is None:
                    return "(Patch did not uniquely match; exact diff unavailable)"
                return self.redactor.redact(make_unified_diff(self.sandbox.relative(target), before, after))
            if name == "multi_edit":
                target = self._resolve_writable_path(args["path"], must_exist=True)
                before = target.read_text(encoding="utf-8", errors="replace")
                after = before
                for ed in args.get("edits", []):
                    patched, _, _ = _apply_smart_edit(after, ed["old_str"], ed["new_str"], replace_all=bool(ed.get("replace_all")))
                    if patched is None:
                        return "(One or more edits did not uniquely match)"
                    after = patched
                return self.redactor.redact(make_unified_diff(self.sandbox.relative(target), before, after))
            if name == "apply_patch":
                changes = plan_codex_patch(
                    str(args.get("patch") or ""),
                    resolve_writable=lambda p, must_exist: self._resolve_writable_path(p, must_exist=must_exist),
                    relative_path=self.sandbox.relative,
                )
                diffs: list[str] = []
                for ch in changes[:8]:
                    label = f"{ch.rel_path} -> {ch.move_to_rel}" if ch.move_to_rel else ch.rel_path
                    if ch.kind == "delete":
                        diffs.append(make_unified_diff(label, ch.before[:4000], ""))
                    else:
                        diffs.append(make_unified_diff(label, ch.before, ch.after or ""))
                return self.redactor.redact("\n".join(diffs))[:12000]
            if name == "delete_file":
                target = self._resolve_writable_path(args["path"], must_exist=True)
                if target.is_dir():
                    return f"Delete empty directory: {self.sandbox.relative(target)}"
                before = target.read_text(encoding="utf-8", errors="replace")[:8000]
                return self.redactor.redact(make_unified_diff(self.sandbox.relative(target), before, ""))
            if name == "move_file":
                src = self._resolve_writable_path(args["source"], must_exist=True)
                dst = self._resolve_writable_path(args["destination"])
                return f"Move {self.sandbox.relative(src)} -> {self.sandbox.relative(dst)}"
            if name in {
                "generate_pdf",
                "generate_docx",
                "generate_xlsx",
                "generate_pptx",
                "generate_csv",
                "generate_html_report",
                "create_zip_archive",
                "export_artifact",
            }:
                target = self._resolve_writable_path(args["path"], must_exist=(name == "export_artifact"))
                title = str(args.get("title", target.name))
                return f"{name}: {self.sandbox.relative(target)}\nTitle: {title}"
        except Exception as exc:
            return f"(Diff preview unavailable: {exc})"
        return None

    def _maybe_offload_to_context_store(
        self,
        name: str,
        args: dict[str, Any],
        text: str,
    ) -> str | None:
        if self.output_store is None or not self.session_id:
            return None
        if len(text) <= self.context_mode_offload_chars:
            return None
        if name not in CONTEXT_MODE_OFFLOAD_TOOLS and not name.startswith("mcp__"):
            return None
        target_hint = str(
            args.get("command")
            or args.get("pattern")
            or args.get("path")
            or args.get("url")
            or args.get("query")
            or args.get("action")
            or ""
        )[:120]
        ref = self.output_store.store(
            session_id=self.session_id,
            turn_index=self._current_turn_index,
            tool_name=name,
            raw_text=text,
            target_hint=target_hint,
        )
        saved = max(0, len(text) - len(ref.preview))
        self.record_savings("context_mode", saved)
        return ref.preview

    async def execute(self, name: str, args: dict[str, Any]) -> tuple[str, list[str]]:
        """Returns (redacted_output, security_warnings)."""
        warnings: list[str] = []
        if name == "call_tool":
            inner_name, inner_args, unwrap_err = self.unwrap_call_tool(name, args)
            if unwrap_err or not inner_name or inner_name == "call_tool":
                return unwrap_err or "Error: call_tool requires a valid target tool 'name'.", warnings
            return await self.execute(inner_name, inner_args)

        if name in _RO_DEDUP_QUERY_TOOLS:
            q_key = f"{name}:{json.dumps(args, sort_keys=True, separators=(',', ':'))}"
            prev_len = self._ro_query_cache.get(q_key)
            if prev_len is not None:
                self.record_savings("read_dedup", max(0, prev_len - 120))
                return (
                    f"[Duplicate `{name}` call skipped: identical query already returned earlier in this turn "
                    "with no file edits since. Refer to the earlier result.]"
                ), warnings

        if name in EDIT_TOOLS or name in {"run_command", "git_helper"}:
            self._ro_query_cache.clear()

        if name.startswith("mcp__"):
            raw = await self.mcp.call_tool(name, args)
            wrapped, w = inspect_and_wrap_untrusted(name, raw)
            warnings.extend(w)
            redacted_mcp = self.redactor.redact(wrapped)
            offloaded_mcp = self._maybe_offload_to_context_store(name, args, redacted_mcp)
            if offloaded_mcp is not None:
                return offloaded_mcp, warnings
            return cap_tool_output(redacted_mcp, self.max_output_chars), warnings

        handler = getattr(self, f"_tool_{name}", None)
        if not handler:
            return f"Error: unknown tool '{name}'. Use tool_search(query=...) to inspect available tools.", warnings

        raw_out, untrusted_source = await handler(args)
        redacted = self.redactor.redact(raw_out)
        is_shell_tool = name in {"run_command", "task_output", "git_helper"}
        if is_shell_tool:
            cmd_hint = (
                str(args.get("command") or "")
                if name == "run_command"
                else (f"git {args.get('action', '')}" if name == "git_helper" else "")
            )
            redacted, saved_chars = compress_command_output(cmd_hint, redacted)
            self.record_savings("shell_compressor", saved_chars)
        if untrusted_source:
            redacted, w = inspect_and_wrap_untrusted(untrusted_source, redacted)
            warnings.extend(w)

        offloaded = self._maybe_offload_to_context_store(name, args, redacted)
        if offloaded is not None:
            if name in _RO_DEDUP_QUERY_TOOLS:
                q_key = f"{name}:{json.dumps(args, sort_keys=True, separators=(',', ':'))}"
                self._ro_query_cache[q_key] = len(offloaded)
            return offloaded, warnings

        if name == "run_command" and "[exit_code=0 " in redacted:
            effective_cap = min(self.max_output_chars, 1600)
        elif is_shell_tool:
            effective_cap = min(self.max_output_chars, 3200)
        elif name in {"search", "glob", "list_dir"}:
            effective_cap = min(self.max_output_chars, 1800)
        else:
            effective_cap = self.max_output_chars
        final_out = cap_tool_output(redacted, effective_cap, prefer_tail=is_shell_tool)
        if name in _RO_DEDUP_QUERY_TOOLS:
            q_key = f"{name}:{json.dumps(args, sort_keys=True, separators=(',', ':'))}"
            self._ro_query_cache[q_key] = len(final_out)
        return final_out, warnings

    def _read_single_file(
        self,
        raw_path: str,
        *,
        start_line: int | None,
        end_line: int | None,
        outline_arg: bool | None,
    ) -> tuple[str, str | None]:
        target = self.sandbox.resolve(raw_path, must_exist=True)
        if target.is_dir():
            return f"Error: '{raw_path}' is a directory; use list_dir instead.", None
        rel = self.sandbox.relative(target)
        raw_text = target.read_text(encoding="utf-8", errors="replace")
        lines = raw_text.splitlines()
        total = len(lines)

        try:
            st = target.stat()
            sig = (int(st.st_mtime_ns), int(st.st_size))
        except OSError:
            sig = (0, 0)
        norm_rel = rel.replace("\\", "/")

        # Outline-first reading: explicit outline=true OR auto-outline for large (>220 line) files
        # when the model did not request a specific line slice and did not pass outline=false.
        use_outline = (outline_arg is True) or (
            outline_arg is None and start_line is None and end_line is None and total > 220
        )
        if use_outline:
            cache_key = (norm_rel, 0, 0)
            if sig != (0, 0):
                cached = self._read_file_cache.get(cache_key)
                if cached and (cached[0], cached[1]) == sig:
                    self.record_savings("read_dedup", min(len(raw_text), 2000))
                    return f"[Unchanged outline already in context for {rel} ({total} lines).]", None
                self._read_file_cache[cache_key] = (sig[0], sig[1], self._current_turn_index)
            outline_body = extract_code_outline(target, raw_text)
            header = f"File Outline: {rel} ({total} lines)\n"
            footer = "\n[Use read_symbol(symbol=..., path=...) or read_file(path=..., start_line=..., end_line=...) for specific ranges.]"
            result = header + outline_body + footer
            full_default_chars = sum(len(ln) + 6 for ln in lines[: min(total, 150)])
            self.record_savings("outline_reader", max(0, full_default_chars - len(result)))
            return result, f"file:{rel}"

        start = max(1, int(start_line or 1))
        end = min(total, int(end_line or min(total, start + 149)))
        if sig != (0, 0):
            stale_keys: list[tuple[str, int, int]] = []
            for key, c_val in self._read_file_cache.items():
                c_rel, c_start, c_end = key
                if c_rel != norm_rel or (c_start == 0 and c_end == 0):
                    continue
                c_sig = (c_val[0], c_val[1])
                if c_sig != sig:
                    stale_keys.append(key)
                elif c_start <= start and end <= c_end:
                    skipped_chars = sum(len(lines[i - 1]) + 6 for i in range(start, end + 1))
                    self.record_savings("read_dedup", max(0, skipped_chars - 120))
                    return (
                        f"[Unchanged since read earlier in this session: {rel} lines {start}-{end} of {total} "
                        f"(already covered by lines {c_start}-{c_end} in context). Refer to the earlier read_file output.]"
                    ), None
            for k in stale_keys:
                self._read_file_cache.pop(k, None)
            self._read_file_cache[(norm_rel, start, end)] = (sig[0], sig[1], self._current_turn_index)
        numbered = "\n".join(f"{i}: {lines[i - 1]}" for i in range(start, end + 1))
        header = f"File: {rel} (lines {start}-{end} of {total})\n"
        footer = f"\n[...lines {end + 1}-{total} remain]" if end < total else ""
        return header + numbered + footer, f"file:{rel}"

    async def _tool_read_file(self, args: dict[str, Any]) -> tuple[str, str | None]:
        raw_paths = args.get("paths")
        start_line = args.get("start_line")
        end_line = args.get("end_line")
        outline_arg = args.get("outline")
        if isinstance(raw_paths, list) and raw_paths:
            parts: list[str] = []
            for p in raw_paths[:6]:
                p_str = str(p or "").strip()
                if not p_str:
                    continue
                try:
                    chunk, _ = self._read_single_file(
                        p_str,
                        start_line=start_line,
                        end_line=end_line,
                        outline_arg=outline_arg,
                    )
                    parts.append(chunk)
                except Exception as exc:
                    parts.append(f"Error reading {p_str}: {exc}")
            if len(raw_paths) > 6:
                parts.append(f"... ({len(raw_paths) - 6} additional path(s) omitted; max 6 per batch)")
            return "\n\n---\n\n".join(parts) if parts else "Error: empty paths list.", "batch_files"
        raw_path = str(args.get("path") or "").strip()
        if not raw_path:
            return "Error: provide 'path' or 'paths'.", None
        return self._read_single_file(
            raw_path,
            start_line=start_line,
            end_line=end_line,
            outline_arg=outline_arg,
        )

    def _read_symbol_in_file(
        self,
        raw_path: str,
        symbol: str,
        *,
        include_imports: bool = False,
    ) -> tuple[str, str | None]:
        target = self.sandbox.resolve(raw_path, must_exist=True)
        if target.is_dir():
            return f"Error: '{raw_path}' is a directory; specify a source file or omit path to search workspace.", None
        rel = self.sandbox.relative(target)
        norm_rel = rel.replace("\\", "/")
        raw_text = target.read_text(encoding="utf-8", errors="replace")
        try:
            st = target.stat()
            sig = (int(st.st_mtime_ns), int(st.st_size))
        except OSError:
            sig = (0, 0)

        sym_key = f"{symbol.strip()}|imp={int(include_imports)}"
        if sig != (0, 0):
            cached = self._read_symbol_cache.get((norm_rel, sym_key))
            if cached and (cached[0], cached[1]) == sig:
                self.record_savings("read_dedup", min(len(raw_text), 1800))
                return (
                    f"[Unchanged symbol `{symbol}` in {rel} already in context. Refer to earlier read_symbol output.]"
                ), None

        matches = extract_symbol_source(target, raw_text, symbol, include_imports=include_imports)
        if not matches:
            outline = extract_code_outline(target, raw_text)
            return (
                f"Symbol `{symbol}` not found in {rel}.\nAvailable symbols in {rel}:\n{outline[:1200]}"
            ), f"file:{rel}"

        if sig != (0, 0):
            self._read_symbol_cache[(norm_rel, sym_key)] = (sig[0], sig[1], self._current_turn_index)

        blocks: list[str] = []
        for idx, m in enumerate(matches):
            hdr = f"Symbol: {m['name']} ({m['kind']}) in {rel} [L{m['start_line']}-L{m['end_line']} of {m['total_lines']}]"
            parts = [hdr]
            if idx == 0 and m.get("imports"):
                parts.append(f"Imports:\n{m['imports']}")
            parts.append(str(m["source"]))
            blocks.append("\n".join(parts))
        result = "\n\n".join(blocks)
        if len(raw_text) > len(result):
            self.record_savings("symbol_reader", len(raw_text) - len(result))
        return result, f"file:{rel}"

    async def _tool_read_symbol(self, args: dict[str, Any]) -> tuple[str, str | None]:
        raw_path = str(args.get("path") or "").strip()
        include_imports = bool(args.get("include_imports", False))
        raw_symbols = args.get("symbols")
        sym_list: list[str] = []
        if isinstance(raw_symbols, list):
            sym_list.extend(str(s).strip() for s in raw_symbols[:6] if str(s or "").strip())
        single_sym = str(args.get("symbol") or "").strip()
        if single_sym and single_sym not in sym_list:
            sym_list.insert(0, single_sym)
        if not sym_list:
            return "Error: provide 'symbol' or 'symbols' (e.g. 'AuthService.verify_token').", None

        if raw_path:
            chunks: list[str] = []
            for sym in sym_list[:6]:
                chunk, _ = self._read_symbol_in_file(raw_path, sym, include_imports=include_imports)
                chunks.append(chunk)
            return "\n\n---\n\n".join(chunks), f"symbol:{raw_path}"

        # Workspace-wide symbol resolution when path is omitted
        sections: list[str] = []
        for sym in sym_list[:4]:
            hits = await asyncio.to_thread(
                find_symbol_in_workspace,
                self.sandbox.root,
                sym,
                max_matches=3,
                include_imports=include_imports,
            )
            if not hits:
                sections.append(f"Symbol `{sym}` not found in workspace.")
                continue
            for h in hits:
                rel_p = str(h["path"])
                try:
                    resolved = self.sandbox.resolve(rel_p, must_exist=True)
                except SecurityError:
                    continue
                rel_safe = self.sandbox.relative(resolved)
                hdr = f"Symbol: {h['name']} ({h['kind']}) in {rel_safe} [L{h['start_line']}-L{h['end_line']} of {h['total_lines']}]"
                body_parts = [hdr]
                if h.get("imports"):
                    body_parts.append(f"Imports:\n{h['imports']}")
                body_parts.append(str(h["source"]))
                block = "\n".join(body_parts)
                sections.append(block)
                try:
                    full_sz = resolved.stat().st_size
                    if full_sz > len(block):
                        self.record_savings("symbol_reader", full_sz - len(block))
                except OSError:
                    pass
        return "\n\n---\n\n".join(sections), "symbol_workspace"

    async def _tool_search_output(self, args: dict[str, Any]) -> tuple[str, str | None]:
        if self.output_store is None or not self.session_id:
            return "Context output store is not active in this runtime.", None
        handle = str(args.get("handle") or "").strip() or None
        query = str(args.get("query") or "").strip() or None
        use_regex = bool(args.get("regex", False))
        line_start = int(args["line_start"]) if args.get("line_start") is not None else None
        line_end = int(args["line_end"]) if args.get("line_end") is not None else None
        context_lines = int(args.get("context_lines") if args.get("context_lines") is not None else 2)
        result = await asyncio.to_thread(
            self.output_store.search,
            session_id=self.session_id,
            handle=handle,
            query=query,
            use_regex=use_regex,
            line_start=line_start,
            line_end=line_end,
            context_lines=context_lines,
        )
        return result, None

    async def _tool_tool_search(self, args: dict[str, Any]) -> tuple[str, str | None]:
        raw_query = str(args.get("query") or "").strip().lower()
        tokens = [t for t in re.split(r"[^a-z0-9_]+", raw_query) if t]
        catalog = [
            s for s in self._all_catalog_schemas()
            if s.get("function", {}).get("name") not in STATIC_CORE_TOOLS
        ]
        scored: list[tuple[int, dict[str, Any]]] = []
        for s in catalog:
            fn = s.get("function") or {}
            tname = str(fn.get("name") or "")
            desc = str(fn.get("description") or "")
            tags = _DEFERRED_TOOL_TAGS.get(tname, "")
            haystack = f"{tname} {desc} {tags}".lower()
            if not tokens or raw_query in {"*", "all", "list"}:
                scored.append((1, s))
                continue
            score = 0
            for tok in tokens:
                if tok == tname.lower():
                    score += 10
                elif tok in tname.lower():
                    score += 5
                elif tok in tags.lower():
                    score += 3
                elif tok in haystack:
                    score += 2
            if score > 0:
                scored.append((score, s))

        scored.sort(key=lambda kv: (-kv[0], str(kv[1].get("function", {}).get("name") or "")))
        matches = [s for _, s in scored[:8]]
        if not matches:
            avail = ", ".join(sorted(str(s["function"]["name"]) for s in catalog))
            return f"No deferred tools matched '{raw_query}'. Available deferred tools: {avail}", None

        lines = [f"Matched {len(matches)} deferred tool(s) (invoke via call_tool(name=..., arguments={{...}})):"]
        for s in matches:
            fn = s["function"]
            params = json.dumps(fn.get("parameters") or {"type": "object", "properties": {}}, separators=(",", ":"))
            lines.append(f"- {fn['name']}: {fn.get('description', '')}\n  params={params}")
        return "\n".join(lines), None

    async def _tool_read_document(self, args: dict[str, Any]) -> tuple[str, str | None]:
        target = self.sandbox.resolve(args["path"], must_exist=True)
        max_chars = max(1000, min(int(args.get("max_chars") or 24000), 40000))
        extracted = await asyncio.to_thread(extract_document_text, target, max_chars)
        return extracted, f"document:{self.sandbox.relative(target)}"

    async def _tool_inspect_image(self, args: dict[str, Any]) -> tuple[str, str | None]:
        target = self.sandbox.resolve(args["path"], must_exist=True)
        report = await asyncio.to_thread(extract_image_fallback_text, target)
        return report, f"image:{self.sandbox.relative(target)}"

    async def _emit_artifact(self, target: Path, info: dict[str, Any]) -> str:
        rel = self.sandbox.relative(target)
        artifact_meta = {
            "path": rel,
            "filename": info["filename"],
            "mime_type": info["mime_type"],
            "size_bytes": info["size_bytes"],
            "title": info["title"],
        }
        if self.on_artifact_created:
            await self.on_artifact_created(artifact_meta)
        return rel

    async def _tool_generate_pdf(self, args: dict[str, Any]) -> tuple[str, str | None]:
        raw_path = str(args.get("path") or "output/report.pdf").strip()
        if not raw_path.lower().endswith(".pdf"):
            raw_path += ".pdf"
        target = self._resolve_writable_path(raw_path)
        title = str(args.get("title") or target.stem).strip()
        subtitle = str(args.get("subtitle") or "").strip()
        author = str(args.get("author") or "").strip()
        theme = str(args.get("theme") or "slate").strip()
        markdown_body = str(args.get("markdown") or "")
        info = await asyncio.to_thread(
            create_styled_pdf,
            target,
            title=title,
            markdown_body=markdown_body,
            subtitle=subtitle,
            author=author,
            theme=theme,
            base_dir=self.sandbox.root,
        )
        rel = await self._emit_artifact(target, info)
        return (
            f"Generated PDF '{info['filename']}' ({info['size_bytes']:,} bytes, {info.get('pages', 1)} page(s), theme={theme}) "
            f"at {rel}. A download card has been delivered in chat."
        ), None

    async def _tool_generate_docx(self, args: dict[str, Any]) -> tuple[str, str | None]:
        raw_path = str(args.get("path") or "output/document.docx").strip()
        if not raw_path.lower().endswith(".docx"):
            raw_path += ".docx"
        target = self._resolve_writable_path(raw_path)
        title = str(args.get("title") or target.stem).strip()
        subtitle = str(args.get("subtitle") or "").strip()
        author = str(args.get("author") or "").strip()
        theme = str(args.get("theme") or "slate").strip()
        markdown_body = str(args.get("markdown") or "")
        info = await asyncio.to_thread(
            create_styled_docx,
            target,
            title=title,
            markdown_body=markdown_body,
            subtitle=subtitle,
            author=author,
            theme=theme,
            base_dir=self.sandbox.root,
        )
        rel = await self._emit_artifact(target, info)
        return (
            f"Generated DOCX '{info['filename']}' ({info['size_bytes']:,} bytes, theme={theme}) "
            f"at {rel}. A download card has been delivered in chat."
        ), None

    async def _tool_generate_xlsx(self, args: dict[str, Any]) -> tuple[str, str | None]:
        raw_path = str(args.get("path") or "output/workbook.xlsx").strip()
        if not raw_path.lower().endswith(".xlsx"):
            raw_path += ".xlsx"
        target = self._resolve_writable_path(raw_path)
        title = str(args.get("title") or target.stem).strip()
        theme = str(args.get("theme") or "emerald").strip()
        sheets = args.get("sheets") if isinstance(args.get("sheets"), list) else []
        info = await asyncio.to_thread(
            create_styled_xlsx,
            target,
            title=title,
            sheets=sheets,
            theme=theme,
        )
        rel = await self._emit_artifact(target, info)
        return (
            f"Generated Excel workbook '{info['filename']}' ({info['size_bytes']:,} bytes, {info.get('sheets', 1)} sheet(s)) "
            f"at {rel}. A download card has been delivered in chat."
        ), None

    async def _tool_generate_pptx(self, args: dict[str, Any]) -> tuple[str, str | None]:
        raw_path = str(args.get("path") or "output/presentation.pptx").strip()
        if not raw_path.lower().endswith(".pptx"):
            raw_path += ".pptx"
        target = self._resolve_writable_path(raw_path)
        title = str(args.get("title") or target.stem).strip()
        subtitle = str(args.get("subtitle") or "").strip()
        author = str(args.get("author") or "").strip()
        theme = str(args.get("theme") or "navy").strip()
        slides = args.get("slides") if isinstance(args.get("slides"), list) else []
        info = await asyncio.to_thread(
            create_styled_pptx,
            target,
            title=title,
            subtitle=subtitle,
            slides=slides,
            theme=theme,
            author=author,
            base_dir=self.sandbox.root,
        )
        rel = await self._emit_artifact(target, info)
        return (
            f"Generated PowerPoint '{info['filename']}' ({info['size_bytes']:,} bytes, {info.get('slides', 1)} slide(s)) "
            f"at {rel}. A download card has been delivered in chat."
        ), None

    async def _tool_generate_csv(self, args: dict[str, Any]) -> tuple[str, str | None]:
        raw_path = str(args.get("path") or "output/export.csv").strip()
        if not raw_path.lower().endswith(".csv"):
            raw_path += ".csv"
        target = self._resolve_writable_path(raw_path)
        title = str(args.get("title") or target.stem).strip()
        headers = [str(h) for h in (args.get("headers") or [])]
        rows = args.get("rows") if isinstance(args.get("rows"), list) else []
        info = await asyncio.to_thread(
            create_csv_file,
            target,
            headers=headers,
            rows=rows,
            title=title,
        )
        rel = await self._emit_artifact(target, info)
        return (
            f"Generated CSV '{info['filename']}' ({info['size_bytes']:,} bytes, {info.get('rows', 0)} row(s)) "
            f"at {rel}. A download card has been delivered in chat."
        ), None

    async def _tool_generate_html_report(self, args: dict[str, Any]) -> tuple[str, str | None]:
        raw_path = str(args.get("path") or "output/report.html").strip()
        if not raw_path.lower().endswith((".html", ".htm")):
            raw_path += ".html"
        target = self._resolve_writable_path(raw_path)
        title = str(args.get("title") or target.stem).strip()
        subtitle = str(args.get("subtitle") or "").strip()
        author = str(args.get("author") or "").strip()
        theme = str(args.get("theme") or "slate").strip()
        markdown_body = str(args.get("markdown") or "")
        raw_html = str(args.get("raw_html") or "")
        info = await asyncio.to_thread(
            create_html_report,
            target,
            title=title,
            markdown_body=markdown_body,
            subtitle=subtitle,
            author=author,
            theme=theme,
            raw_html=raw_html,
        )
        rel = await self._emit_artifact(target, info)
        return (
            f"Generated HTML report '{info['filename']}' ({info['size_bytes']:,} bytes) "
            f"at {rel}. A download card has been delivered in chat."
        ), None

    async def _tool_create_zip_archive(self, args: dict[str, Any]) -> tuple[str, str | None]:
        raw_path = str(args.get("path") or "output/archive.zip").strip()
        if not raw_path.lower().endswith(".zip"):
            raw_path += ".zip"
        target = self._resolve_writable_path(raw_path)
        title = str(args.get("title") or target.stem).strip()
        raw_sources = args.get("sources") if isinstance(args.get("sources"), list) and args.get("sources") else ["."]
        resolved_sources = [self.sandbox.resolve(str(s), must_exist=True) for s in raw_sources]
        info = await asyncio.to_thread(
            create_zip_bundle,
            target,
            source_paths=resolved_sources,
            base_dir=self.sandbox.root,
            title=title,
        )
        rel = await self._emit_artifact(target, info)
        return (
            f"Created ZIP archive '{info['filename']}' ({info['size_bytes']:,} bytes, {info.get('files_count', 0)} file(s)) "
            f"at {rel}. A download card has been delivered in chat."
        ), None

    async def _tool_export_artifact(self, args: dict[str, Any]) -> tuple[str, str | None]:
        target = self.sandbox.resolve(args["path"], must_exist=True)
        if target.is_dir():
            return f"Error: '{args['path']}' is a directory. Use create_zip_archive to bundle a folder for download.", None
        import mimetypes as _mt

        mime = _mt.guess_type(str(target))[0] or "application/octet-stream"
        title = str(args.get("title") or target.name).strip()
        info = {
            "filename": target.name,
            "mime_type": mime,
            "size_bytes": target.stat().st_size,
            "title": title,
        }
        rel = await self._emit_artifact(target, info)
        return (
            f"Exported '{info['filename']}' ({info['size_bytes']:,} bytes) from {rel}. "
            "A download card has been delivered in chat."
        ), None

    async def _tool_list_dir(self, args: dict[str, Any]) -> tuple[str, str | None]:
        target = self.sandbox.resolve(args.get("path", "."), must_exist=True)
        depth = max(1, min(int(args.get("depth") or 2), 5))
        entries: list[str] = []

        def _walk(p: Path, cur_depth: int, prefix: str) -> None:
            if cur_depth > depth or len(entries) >= 120:
                return
            try:
                children = sorted(p.iterdir(), key=lambda x: (not x.is_dir(), x.name.lower()))
            except OSError:
                return
            for child in children:
                if len(entries) >= 120:
                    return
                if child.name in {".git", "node_modules", "__pycache__", ".venv", "build"}:
                    continue
                if self.sandbox.is_sensitive(child):
                    continue
                marker = "/" if child.is_dir() else ""
                entries.append(f"{prefix}{child.name}{marker}")
                if child.is_dir() and cur_depth < depth:
                    _walk(child, cur_depth + 1, prefix + "  ")

        _walk(target, 1, "")
        if len(entries) >= 120:
            entries.append("... (truncated at 120 entries)")
        return "\n".join(entries) if entries else "(empty directory)", None

    async def _maybe_diagnostics(self, target: Path) -> str:
        if not self.enable_post_edit_diagnostics:
            return ""
        try:
            return await run_post_edit_diagnostics(target, self.sandbox.root)
        except Exception:
            return ""

    async def _tool_write_file(self, args: dict[str, Any]) -> tuple[str, str | None]:
        target = self._resolve_writable_path(args["path"])
        content = args["content"]
        await asyncio.to_thread(_atomic_write_text, target, content)
        rel = self.sandbox.relative(target)
        self.clear_read_cache(rel)
        self.repo_map.update_file(target)
        diag = await self._maybe_diagnostics(target)
        line_count = content.count("\n") + (1 if content else 0)
        return f"Wrote {len(content):,} bytes ({line_count} lines) to {rel}.{diag}", None

    async def _tool_edit_file(self, args: dict[str, Any]) -> tuple[str, str | None]:
        target = self._resolve_writable_path(args["path"], must_exist=True)
        rel = self.sandbox.relative(target)
        before = target.read_text(encoding="utf-8", errors="replace")
        old_str = args["old_str"]
        new_str = args["new_str"]
        replace_all = bool(args.get("replace_all", False))
        after, count, mode = _apply_smart_edit(before, old_str, new_str, replace_all=replace_all)
        if after is None:
            if mode == "ambiguous":
                return (
                    f"Error: old_str matched {count} times in {rel}. "
                    "Provide more surrounding context for a unique match or pass replace_all=true."
                ), None
            hint = _nearest_match_hint(before, old_str)
            return f"Error: old_str not found in {rel}.{hint}", None
        await asyncio.to_thread(_atomic_write_text, target, after)
        self.clear_read_cache(rel)
        self.repo_map.update_file(target)
        diag = await self._maybe_diagnostics(target)
        line_count = after.count("\n") + (1 if after else 0)
        mode_note = "" if mode == "exact" else f" [matched via {mode}]"
        extra_diff = ""
        if mode != "exact":
            diff_preview = make_unified_diff(rel, before, after)
            extra_diff = f"\n{cap_tool_output(diff_preview, 800)}"
        return f"Edited {rel} ({count} replacement(s), {line_count} lines){mode_note}.{extra_diff}{diag}", None

    async def _tool_multi_edit(self, args: dict[str, Any]) -> tuple[str, str | None]:
        target = self._resolve_writable_path(args["path"], must_exist=True)
        rel = self.sandbox.relative(target)
        before = target.read_text(encoding="utf-8", errors="replace")
        current = before
        edits = args.get("edits", [])
        fuzzy_notes: list[str] = []
        for idx, ed in enumerate(edits):
            old_str = ed["old_str"]
            new_str = ed["new_str"]
            replace_all = bool(ed.get("replace_all", False))
            patched, count, mode = _apply_smart_edit(current, old_str, new_str, replace_all=replace_all)
            if patched is None:
                if mode == "ambiguous":
                    return f"Error in edit #{idx + 1}: old_str matched {count} times; aborted atomically.", None
                hint = _nearest_match_hint(current, old_str)
                return f"Error in edit #{idx + 1}: old_str not found; aborted atomically.{hint}", None
            if mode != "exact":
                fuzzy_notes.append(f"#{idx + 1}:{mode}")
            current = patched
        await asyncio.to_thread(_atomic_write_text, target, current)
        self.clear_read_cache(rel)
        self.repo_map.update_file(target)
        diag = await self._maybe_diagnostics(target)
        line_count = current.count("\n") + (1 if current else 0)
        note_str = f" [smart-matched: {', '.join(fuzzy_notes)}]" if fuzzy_notes else ""
        extra_diff = ""
        if fuzzy_notes:
            diff_preview = make_unified_diff(rel, before, current)
            extra_diff = f"\n{cap_tool_output(diff_preview, 800)}"
        return f"Applied {len(edits)} edit(s) atomically to {rel} ({line_count} lines){note_str}.{extra_diff}{diag}", None

    async def _tool_apply_patch(self, args: dict[str, Any]) -> tuple[str, str | None]:
        patch_text = str(args.get("patch") or "")
        if not patch_text.strip():
            return "Error: patch is empty.", None
        try:
            changes = plan_codex_patch(
                patch_text,
                resolve_writable=lambda p, must_exist: self._resolve_writable_path(p, must_exist=must_exist),
                relative_path=self.sandbox.relative,
            )
        except (PatchError, FileNotFoundError, SecurityError) as exc:
            return f"Error applying patch (aborted atomically): {exc}", None

        summaries: list[str] = []
        diags: list[str] = []
        full_rewrite_equiv_chars = 0
        for ch in changes:
            if ch.kind == "delete":
                if ch.target_path.exists():
                    ch.target_path.unlink()
                self.clear_read_cache(ch.rel_path)
                self.repo_map.remove_file(ch.rel_path)
                summaries.append(f"D {ch.rel_path}")
                continue

            dest_path = ch.move_to_path or ch.target_path
            dest_rel = ch.move_to_rel or ch.rel_path
            after_text = ch.after or ""
            await asyncio.to_thread(_atomic_write_text, dest_path, after_text)
            if ch.move_to_path and ch.target_path != ch.move_to_path and ch.target_path.exists():
                ch.target_path.unlink()
                self.repo_map.remove_file(ch.rel_path)
                self.clear_read_cache(ch.rel_path)
            self.clear_read_cache(dest_rel)
            self.repo_map.update_file(dest_path)
            line_count = after_text.count("\n") + (1 if after_text else 0)
            tag = "A" if ch.kind == "add" else ("R" if ch.move_to_rel else "M")
            note = f" [{','.join(ch.match_notes)}]" if ch.match_notes else ""
            summaries.append(f"{tag} {dest_rel} ({line_count} lines){note}")
            if ch.kind == "update":
                full_rewrite_equiv_chars += len(after_text)
            d = await self._maybe_diagnostics(dest_path)
            if d and "FIX IMMEDIATELY" in d:
                diags.append(f"{dest_rel}:{d}")

        if full_rewrite_equiv_chars > len(patch_text):
            self.record_savings("apply_patch", full_rewrite_equiv_chars - len(patch_text))

        header = f"Applied patch across {len(changes)} file(s):\n" + "\n".join(f"- {s}" for s in summaries)
        if diags:
            return header + "\n" + "\n".join(diags[:4]), None
        return header + "\n[Instant Diagnostics: OK]", None

    async def _tool_delete_file(self, args: dict[str, Any]) -> tuple[str, str | None]:
        target = self._resolve_writable_path(args["path"], must_exist=True)
        rel = self.sandbox.relative(target)
        if target.is_dir():
            try:
                target.rmdir()
                return f"Deleted empty directory {rel}.", None
            except OSError:
                return f"Error: '{rel}' is a non-empty directory. Delete individual files or use run_command.", None
        target.unlink()
        self.repo_map.remove_file(rel)
        return f"Deleted file {rel}.", None

    async def _tool_move_file(self, args: dict[str, Any]) -> tuple[str, str | None]:
        src = self._resolve_writable_path(args["source"], must_exist=True)
        dst = self._resolve_writable_path(args["destination"])
        src_rel = self.sandbox.relative(src)
        dst_rel = self.sandbox.relative(dst)
        dst.parent.mkdir(parents=True, exist_ok=True)
        shutil.move(str(src), str(dst))
        self.repo_map.remove_file(src_rel)
        if dst.is_file():
            self.repo_map.update_file(dst)
        return f"Moved {src_rel} -> {dst_rel}.", None

    async def _tool_glob(self, args: dict[str, Any]) -> tuple[str, str | None]:
        pattern = args["pattern"]
        matches: list[str] = []
        for p in sorted(self.sandbox.root.glob(pattern)):
            try:
                resolved = self.sandbox.resolve(str(p))
            except SecurityError:
                continue
            matches.append(self.sandbox.relative(resolved))
            if len(matches) >= 80:
                matches.append("... (truncated at 80 matches)")
                break
        return "\n".join(matches) if matches else "No files matched pattern.", None

    async def _tool_search(self, args: dict[str, Any]) -> tuple[str, str | None]:
        pattern = args["pattern"]
        target = self.sandbox.resolve(args.get("path", "."), must_exist=True)
        file_glob = args.get("glob")
        context = max(0, min(int(args["context"]) if args.get("context") is not None else 0, 3))

        rg_path = shutil.which("rg")
        if rg_path:
            cmd = [rg_path, "--line-number", "--no-heading", "--color", "never", "--max-count", "8"]
            if context > 0:
                cmd.extend(["-C", str(context)])
            if file_glob:
                cmd.extend(["--glob", file_glob])
            cmd.extend(["--glob", "!.git/**", "--glob", "!node_modules/**", "--glob", "!.env", pattern, str(target)])
            proc = await asyncio.create_subprocess_exec(
                *cmd,
                stdout=asyncio.subprocess.PIPE,
                stderr=asyncio.subprocess.PIPE,
            )
            out_b, err_b = await asyncio.wait_for(proc.communicate(), timeout=30.0)
            out = out_b.decode("utf-8", errors="replace").strip()
            if not out:
                return err_b.decode("utf-8", errors="replace").strip() or "No matches found.", None
            return out, "search"

        # Python regex fallback
        regex = re.compile(pattern)
        hits: list[str] = []
        for dirpath, dirnames, filenames in os.walk(target):
            dirnames[:] = [d for d in dirnames if d not in {".git", "node_modules", "__pycache__", ".venv", "build"}]
            for fname in filenames:
                if file_glob and not fnmatch.fnmatch(fname, file_glob):
                    continue
                fpath = Path(dirpath) / fname
                try:
                    resolved = self.sandbox.resolve(str(fpath))
                except SecurityError:
                    continue
                try:
                    lines = resolved.read_text(encoding="utf-8", errors="ignore").splitlines()
                except OSError:
                    continue
                rel = self.sandbox.relative(resolved)
                for idx, line in enumerate(lines):
                    if regex.search(line):
                        start = max(0, idx - context)
                        end = min(len(lines), idx + context + 1)
                        for j in range(start, end):
                            marker = ":" if j == idx else "-"
                            hits.append(f"{rel}{marker}{j + 1}{marker}{lines[j]}")
                        if len(hits) >= 40:
                            hits.append("... (truncated at 40 lines)")
                            return "\n".join(hits), "search"
        return "\n".join(hits) if hits else "No matches found.", "search"

    async def _tool_run_command(self, args: dict[str, Any]) -> tuple[str, str | None]:
        cmd = args["command"]
        if args.get("background"):
            task = await self.tasks.start(cmd, Path(self.shell.current_cwd), on_update=self.on_task_update)
            return json.dumps(task.to_dict(), separators=(",", ":")), None
        timeout = int(args.get("timeout") or self.default_timeout)
        res = await self.shell.run(cmd, timeout_sec=timeout)
        out = f"[exit_code={res['exit_code']} | cwd={res['cwd']} | {res['duration_ms']}ms]\n{res['stdout']}"
        return out, "command_output"

    async def _tool_task_start(self, args: dict[str, Any]) -> tuple[str, str | None]:
        task = await self.tasks.start(args["command"], Path(self.shell.current_cwd), on_update=self.on_task_update)
        return json.dumps(task.to_dict(), separators=(",", ":")), None

    async def _tool_task_list(self, _args: dict[str, Any]) -> tuple[str, str | None]:
        # Omit log tails from task_list (use task_output(id) when logs are actually needed)
        compact = [
            {
                "id": t.get("id"),
                "status": t.get("status"),
                "exit_code": t.get("exit_code"),
                "command": str(t.get("command") or "")[:100],
            }
            for t in self.tasks.list_tasks()
        ]
        return json.dumps(compact, separators=(",", ":")), None

    async def _tool_task_output(self, args: dict[str, Any]) -> tuple[str, str | None]:
        return json.dumps(self.tasks.get_output(args["id"], int(args.get("tail") or 40)), separators=(",", ":")), "task_output"

    async def _tool_task_kill(self, args: dict[str, Any]) -> tuple[str, str | None]:
        return json.dumps(await self.tasks.kill(args["id"]), separators=(",", ":")), None

    async def _tool_web_fetch(self, args: dict[str, Any]) -> tuple[str, str | None]:
        url = validate_public_url(args["url"])
        try:
            resp = await self._web_client.get(url)
            if resp.is_redirect and "location" in resp.headers:
                # Validate redirect target before following
                next_url = validate_public_url(str(resp.url.join(resp.headers["location"])))
                resp = await self._web_client.get(next_url)
        except Exception as exc:
            return f"URL: {url}\nStatus: unreachable ({exc}) - try a different URL or use web_search.", f"web:{url}"
        if resp.status_code >= 400:
            return (
                f"URL: {url}\nStatus: HTTP {resp.status_code} ({resp.reason_phrase}) - page unavailable or moved; try another URL or use web_search.",
                f"web:{url}",
            )
        body = resp.text[:25000]
        # Strip scripts/styles and HTML tags cleanly
        body = re.sub(r"(?is)<(script|style).*?>.*?</\1>", " ", body)
        body = re.sub(r"(?s)<[^>]+>", " ", body)
        body = re.sub(r"\s+", " ", html.unescape(body)).strip()
        return f"URL: {url}\nStatus: {resp.status_code}\n\n{body[:5500]}", f"web:{url}"

    async def _tool_web_search(self, args: dict[str, Any]) -> tuple[str, str | None]:
        q = quote_plus(args["query"])
        url = validate_public_url(f"https://html.duckduckgo.com/html/?q={q}")
        try:
            resp = await self._web_client.get(url)
        except Exception as exc:
            return f"Web search request failed ({exc}).", "web_search"
        if resp.status_code >= 400:
            return f"Web search returned HTTP {resp.status_code}.", "web_search"
        snippets = re.findall(r'class="result__a"[^>]*href="([^"]+)"[^>]*>(.*?)</a>', resp.text)
        lines = []
        for href, title in snippets[:8]:
            clean_title = html.unescape(re.sub(r"<[^>]+>", "", title)).strip()
            lines.append(f"- {clean_title} ({href})")
        return "\n".join(lines) if lines else "No search results parsed.", "web_search"

    async def _tool_repo_map(self, args: dict[str, Any]) -> tuple[str, str | None]:
        rendered = await asyncio.to_thread(self.repo_map.render, query=args.get("query"))
        return rendered, None

    async def _tool_git_helper(self, args: dict[str, Any]) -> tuple[str, str | None]:
        action = str(args.get("action", "")).lower()
        argv: list[str]
        if action == "status":
            argv = ["git", "status", "--short", "--branch"]
        elif action == "diff":
            argv = ["git", "diff"]
        elif action == "log":
            limit = max(1, min(int(args.get("limit") or 10), 50))
            argv = ["git", "log", f"-n{limit}", "--oneline", "--decorate"]
        elif action == "branch":
            branch_name = str(args.get("branch_name") or "").strip()
            if branch_name:
                if branch_name.startswith("-"):
                    return "Error: invalid branch name.", None
                argv = ["git", "checkout", "-b", branch_name]
            else:
                argv = ["git", "branch", "--list"]
        elif action == "add":
            raw_paths = args.get("paths") or ["."]
            safe_paths = [self.sandbox.relative(self.sandbox.resolve(str(p))) for p in raw_paths]
            argv = ["git", "add", "--", *safe_paths]
        elif action == "commit":
            msg = str(args.get("message") or "").strip()
            if not msg:
                return "Error: commit requires a non-empty message.", None
            argv = ["git", "commit", "-m", msg]
        else:
            return f"Error: unsupported git_helper action '{action}'", None

        git_exe = shutil.which("git")
        if not git_exe:
            return "Error: git is not installed or not on PATH on this server.", None
        argv[0] = git_exe
        try:
            proc = await asyncio.create_subprocess_exec(
                *argv,
                cwd=str(self.sandbox.root),
                stdout=asyncio.subprocess.PIPE,
                stderr=asyncio.subprocess.STDOUT,
            )
        except (FileNotFoundError, OSError) as exc:
            return f"Error: git unavailable ({exc})", None
        out_b, _ = await asyncio.wait_for(proc.communicate(), timeout=30.0)
        out = out_b.decode("utf-8", errors="replace").strip()
        return f"[git {action} | exit={proc.returncode}]\n{out or '(no output)'}", "git_output"

    async def _tool_open_preview(self, args: dict[str, Any]) -> tuple[str, str | None]:
        if not self.on_preview_requested:
            return "Preview manager is not enabled on this server runtime.", None
        port_raw = args.get("port")
        port: int | None = int(port_raw) if port_raw is not None and str(port_raw).strip() else None
        raw_path = str(args.get("path") or "").strip()
        title = str(args.get("title") or "").strip()
        resolved_path: Path | None = None
        if port is None:
            resolved_path = self.sandbox.resolve(raw_path or ".", must_exist=True)
        info = await self.on_preview_requested(port=port, target_path=resolved_path, title=title)
        return (
            f"Live Preview ready: '{info['title']}' (port {info['port']}, mode={info['kind']}). "
            f"An interactive Preview card has been delivered in the user's chat."
        ), None

    async def _tool_inspect_preview_ui(self, args: dict[str, Any]) -> tuple[str, str | None]:
        if not self.on_visual_inspect:
            return "Visual UI testing engine is not enabled on this server runtime.", None
        raw_url = str(args.get("url") or "").strip()
        port_raw = args.get("port")
        port: int | None = int(port_raw) if port_raw is not None and str(port_raw).strip() else None
        viewport = str(args.get("viewport") or "mobile").strip()
        wait_ms = int(args.get("wait_ms") or 1200)
        full_page = bool(args.get("full_page", False))
        caption = str(args.get("caption") or "").strip()
        actions = args.get("actions") if isinstance(args.get("actions"), list) else None
        report = await self.on_visual_inspect(
            url=raw_url or None,
            port=port,
            viewport=viewport,
            wait_ms=wait_ms,
            full_page=full_page,
            caption=caption,
            actions=actions,
        )
        return report, "visual_ui_test"
