# -*- coding: utf-8 -*-
"""AST/regex outline-first code reader and zero-LLM deterministic workspace environment probe."""

from __future__ import annotations

import ast
import json
import os
import re
import shutil
import subprocess
from pathlib import Path
from typing import Any

_IGNORED_PROBE_DIRS = {
    ".git", ".envo", ".venv", "venv", "node_modules", "__pycache__",
    "build", "dist", ".gradle", ".idea", ".vscode", "target", ".next",
    "out", ".pytest_cache", ".mypy_cache", ".ruff_cache", "coverage",
}


def _outline_python(text: str, total_lines: int) -> list[str]:
    try:
        tree = ast.parse(text)
    except SyntaxError:
        return []

    imports: list[str] = []
    entries: list[str] = []

    for node in tree.body:
        if isinstance(node, ast.Import):
            for alias in node.names:
                imports.append(alias.name.split(".")[0])
        elif isinstance(node, ast.ImportFrom):
            mod = node.module or ""
            if mod:
                imports.append(mod.split(".")[0])
        elif isinstance(node, (ast.FunctionDef, ast.AsyncFunctionDef)):
            prefix = "async def" if isinstance(node, ast.AsyncFunctionDef) else "def"
            args = [a.arg for a in node.args.args[:6]]
            arg_s = ", ".join(args) + (", ..." if len(node.args.args) > 6 else "")
            end_ln = getattr(node, "end_lineno", node.lineno) or node.lineno
            entries.append(f"  {prefix} {node.name}({arg_s}) [L{node.lineno}-L{end_ln}]")
        elif isinstance(node, ast.ClassDef):
            end_ln = getattr(node, "end_lineno", node.lineno) or node.lineno
            entries.append(f"  class {node.name} [L{node.lineno}-L{end_ln}]")
            for child in node.body:
                if isinstance(child, (ast.FunctionDef, ast.AsyncFunctionDef)):
                    cpfx = "async def" if isinstance(child, ast.AsyncFunctionDef) else "def"
                    cargs = [a.arg for a in child.args.args if a.arg != "self"][:5]
                    carg_s = ", ".join(cargs) + (", ..." if len(child.args.args) > 6 else "")
                    c_end = getattr(child, "end_lineno", child.lineno) or child.lineno
                    entries.append(f"    .{cpfx} {child.name}({carg_s}) [L{child.lineno}-L{c_end}]")

    out: list[str] = []
    if imports:
        uniq = list(dict.fromkeys(imports))[:14]
        out.append(f"Imports: {', '.join(uniq)}")
    if entries:
        out.append("Symbols:")
        out.extend(entries[:90])
        if len(entries) > 90:
            out.append(f"  ... (+{len(entries) - 90} more symbols)")
    return out


_BRACE_PATTERNS: dict[str, re.Pattern[str]] = {
    ".js": re.compile(
        r"^\s*(?:export\s+(?:default\s+)?)?(?:(?:async\s+)?function\s+([A-Za-z_$][\w$]*)|class\s+([A-Za-z_$][\w$]*)|(?:const|let|var)\s+([A-Za-z_$][\w$]*)\s*=\s*(?:async\s*)?(?:\([^)]*\)|[A-Za-z_$][\w$]*)\s*=>)"
    ),
    ".jsx": re.compile(
        r"^\s*(?:export\s+(?:default\s+)?)?(?:(?:async\s+)?function\s+([A-Za-z_$][\w$]*)|class\s+([A-Za-z_$][\w$]*)|(?:const|let|var)\s+([A-Za-z_$][\w$]*)\s*=\s*(?:async\s*)?(?:\([^)]*\)|[A-Za-z_$][\w$]*)\s*=>)"
    ),
    ".ts": re.compile(
        r"^\s*(?:export\s+(?:default\s+)?)?(?:(?:async\s+)?function\s+([A-Za-z_$][\w$]*)|(?:class|interface|type|enum)\s+([A-Za-z_$][\w$]*)|(?:const|let)\s+([A-Za-z_$][\w$]*)\s*(?::[^=]+)?=\s*(?:async\s*)?(?:\([^)]*\)|[A-Za-z_$][\w$]*)\s*=>)"
    ),
    ".tsx": re.compile(
        r"^\s*(?:export\s+(?:default\s+)?)?(?:(?:async\s+)?function\s+([A-Za-z_$][\w$]*)|(?:class|interface|type|enum)\s+([A-Za-z_$][\w$]*)|(?:const|let)\s+([A-Za-z_$][\w$]*)\s*(?::[^=]+)?=\s*(?:async\s*)?(?:\([^)]*\)|[A-Za-z_$][\w$]*)\s*=>)"
    ),
    ".kt": re.compile(
        r"^\s*(?:(?:public|private|internal|protected|sealed|data|abstract|suspend|inline|override|open)\s+)*(?:class|interface|object|fun)\s+([A-Za-z_][\w]*)"
    ),
    ".java": re.compile(
        r"^\s*(?:(?:public|private|protected|static|final|abstract)\s+)*(?:class|interface|enum|record)\s+([A-Za-z_][\w]*)"
    ),
    ".go": re.compile(r"^(?:func(?:\s*\([^)]*\))?\s+([A-Za-z_][\w]*)|type\s+([A-Za-z_][\w]*))"),
    ".rs": re.compile(r"^\s*(?:pub(?:\([^)]*\))?\s+)?(?:async\s+)?(?:fn|struct|enum|trait|impl)\s+([A-Za-z_][\w:]*)"),
    ".cs": re.compile(
        r"^\s*(?:(?:public|private|internal|protected|static|async|sealed|partial)\s+)*(?:class|interface|struct|record)\s+([A-Za-z_][\w]*)"
    ),
}

_HTML_SECTION_RE = re.compile(r"""<(section|header|main|footer|nav|form|script|style|div\s+[^>]*id=["'][^"']+["'])""", re.I)
_CSS_RULE_RE = re.compile(r"^([.#@][A-Za-z0-9_:*.,\s()>-]{1,64})\s*\{")


def _estimate_block_end(lines: list[str], start_idx: int) -> int:
    """Estimate closing brace line for brace-delimited languages (1-based)."""
    depth = 0
    saw_brace = False
    limit = min(len(lines), start_idx + 400)
    for i in range(start_idx, limit):
        ln = lines[i]
        opens = ln.count("{")
        closes = ln.count("}")
        if opens:
            saw_brace = True
        depth += opens - closes
        if saw_brace and depth <= 0:
            return i + 1
    return min(len(lines), start_idx + 1)


def extract_code_outline(path: Path | str, text: str) -> str:
    """
    Build a compact structural outline with exact [Lstart-Lend] ranges so the LLM can
    inspect large files in ~100-200 tokens and then read only the needed line slice.
    """
    p = path if isinstance(path, Path) else Path(path)
    lines = text.splitlines()
    total = len(lines)
    suffix = p.suffix.lower()
    out: list[str] = []

    if suffix == ".py":
        out = _outline_python(text, total)
    elif suffix in _BRACE_PATTERNS:
        pat = _BRACE_PATTERNS[suffix]
        imports: list[str] = []
        symbols: list[str] = []
        for idx, ln in enumerate(lines):
            s = ln.strip()
            if s.startswith("import ") or s.startswith("from "):
                if len(imports) < 12:
                    imports.append(s[:80])
                continue
            m = pat.match(ln)
            if m:
                name = next((g for g in m.groups() if g), "")
                if name:
                    end_ln = _estimate_block_end(lines, idx)
                    sig = s[:88]
                    symbols.append(f"  {sig} [L{idx + 1}-L{end_ln}]")
                    if len(symbols) >= 80:
                        break
        if imports:
            out.append(f"Imports ({len(imports)}+):")
            out.extend(f"  {imp}" for imp in imports[:8])
        if symbols:
            out.append("Symbols:")
            out.extend(symbols)
    elif suffix in {".html", ".htm"}:
        sections: list[str] = []
        for idx, ln in enumerate(lines):
            m = _HTML_SECTION_RE.search(ln)
            if m:
                sections.append(f"  L{idx + 1}: {ln.strip()[:90]}")
                if len(sections) >= 60:
                    break
        if sections:
            out.append("HTML Structure:")
            out.extend(sections)
    elif suffix in {".css", ".scss"}:
        rules: list[str] = []
        for idx, ln in enumerate(lines):
            m = _CSS_RULE_RE.match(ln)
            if m:
                end_ln = _estimate_block_end(lines, idx)
                rules.append(f"  {m.group(1).strip()} [L{idx + 1}-L{end_ln}]")
                if len(rules) >= 60:
                    break
        if rules:
            out.append("CSS Sections:")
            out.extend(rules)
    elif suffix == ".json":
        try:
            parsed = json.loads(text)
            if isinstance(parsed, dict):
                out.append("Top-level JSON keys: " + ", ".join(list(parsed.keys())[:30]))
            elif isinstance(parsed, list):
                out.append(f"JSON array with {len(parsed)} items")
        except Exception:
            pass
    elif suffix == ".md":
        headings = [f"  L{idx + 1}: {ln.strip()[:90]}" for idx, ln in enumerate(lines) if ln.lstrip().startswith("#")]
        if headings:
            out.append("Headings:")
            out.extend(headings[:50])

    if not out:
        # Fallback preview: first 20 lines
        head = "\n".join(f"{i + 1}: {lines[i]}" for i in range(min(20, total)))
        out = [f"Head preview (first {min(20, total)} of {total} lines):", head]

    return "\n".join(out)


_MEMBER_METHOD_PATTERNS: dict[str, re.Pattern[str]] = {
    ".kt": re.compile(
        r"^\s*(?:(?:public|private|internal|protected|override|suspend|inline|operator|infix|tailrec|open|final|abstract)\s+)*fun\s+(?:<[^>]+>\s+)?(?:[A-Za-z_][\w.<>]*\.)?([A-Za-z_][\w]*)\s*\("
    ),
    ".java": re.compile(
        r"^\s*(?:(?:public|private|protected|static|final|synchronized|abstract|native|default)\s+)+(?:<[^>]+>\s+)?[\w<>\[\], ?]+\s+([A-Za-z_][\w]*)\s*\("
    ),
    ".ts": re.compile(
        r"^\s*(?:(?:public|private|protected|static|readonly|async|override|get|set)\s+)*([A-Za-z_$][\w$]*)\s*(?:<[^>]+>)?\s*\([^)]*\)\s*(?::[^{=]+)?\{"
    ),
    ".tsx": re.compile(
        r"^\s*(?:(?:public|private|protected|static|readonly|async|override|get|set)\s+)*([A-Za-z_$][\w$]*)\s*(?:<[^>]+>)?\s*\([^)]*\)\s*(?::[^{=]+)?\{"
    ),
    ".js": re.compile(
        r"^\s*(?:(?:static|async|get|set)\s+)*([A-Za-z_$][\w$]*)\s*\([^)]*\)\s*\{"
    ),
    ".jsx": re.compile(
        r"^\s*(?:(?:static|async|get|set)\s+)*([A-Za-z_$][\w$]*)\s*\([^)]*\)\s*\{"
    ),
    ".cs": re.compile(
        r"^\s*(?:(?:public|private|internal|protected|static|async|virtual|override|sealed|abstract)\s+)+[\w<>\[\], ?]+\s+([A-Za-z_][\w]*)\s*\("
    ),
}

_SEARCHABLE_CODE_EXTS = {
    ".py", ".js", ".jsx", ".ts", ".tsx", ".kt", ".java", ".go", ".rs", ".cs", ".css", ".scss",
}


def _collect_imports_snippet(lines: list[str], suffix: str) -> str:
    imp_lines: list[str] = []
    for idx, ln in enumerate(lines[:60], start=1):
        s = ln.strip()
        if not s or s.startswith("#") or s.startswith("//"):
            continue
        if suffix == ".py" and (s.startswith("import ") or s.startswith("from ")):
            imp_lines.append(f"{idx}: {ln}")
        elif suffix != ".py" and (s.startswith("import ") or s.startswith("using ") or s.startswith("use ") or s.startswith("package ")):
            imp_lines.append(f"{idx}: {ln}")
        elif imp_lines and len(imp_lines) >= 2 and not s.startswith(("import ", "from ", "using ", "use ")):
            break
        if len(imp_lines) >= 24:
            break
    return "\n".join(imp_lines)


def _extract_python_symbols(text: str, symbol: str) -> list[dict[str, int | str]]:
    try:
        tree = ast.parse(text)
    except SyntaxError:
        return []

    target = symbol.strip()
    target_low = target.lower()
    want_parent, want_member = (target.split(".", 1) if "." in target else ("", target))
    want_parent_low = want_parent.lower()
    want_member_low = want_member.lower()

    exact: list[dict[str, int | str]] = []
    fuzzy: list[dict[str, int | str]] = []

    def _node_start(node: ast.AST) -> int:
        decs = getattr(node, "decorator_list", None) or []
        if decs:
            return min(int(getattr(d, "lineno", node.lineno)) for d in decs)
        return int(getattr(node, "lineno", 1))

    for node in tree.body:
        if isinstance(node, (ast.FunctionDef, ast.AsyncFunctionDef)):
            end_ln = int(getattr(node, "end_lineno", node.lineno) or node.lineno)
            item = {"name": node.name, "kind": "function", "start_line": _node_start(node), "end_line": end_ln}
            if not want_parent and node.name == want_member:
                exact.append(item)
            elif not want_parent and node.name.lower() == target_low:
                fuzzy.append(item)
        elif isinstance(node, ast.ClassDef):
            end_ln = int(getattr(node, "end_lineno", node.lineno) or node.lineno)
            cls_item = {"name": node.name, "kind": "class", "start_line": _node_start(node), "end_line": end_ln}
            if not want_parent and node.name == want_member:
                exact.append(cls_item)
            elif not want_parent and node.name.lower() == target_low:
                fuzzy.append(cls_item)

            for child in node.body:
                if isinstance(child, (ast.FunctionDef, ast.AsyncFunctionDef)):
                    c_end = int(getattr(child, "end_lineno", child.lineno) or child.lineno)
                    full_name = f"{node.name}.{child.name}"
                    m_item = {
                        "name": full_name,
                        "kind": "method",
                        "start_line": _node_start(child),
                        "end_line": c_end,
                    }
                    if want_parent:
                        if node.name == want_parent and child.name == want_member:
                            exact.append(m_item)
                        elif node.name.lower() == want_parent_low and child.name.lower() == want_member_low:
                            fuzzy.append(m_item)
                    else:
                        if child.name == want_member:
                            exact.append(m_item)
                        elif child.name.lower() == want_member_low:
                            fuzzy.append(m_item)

    return exact or fuzzy


def _extract_brace_symbols(lines: list[str], suffix: str, symbol: str) -> list[dict[str, int | str]]:
    pat = _BRACE_PATTERNS.get(suffix)
    if pat is None:
        return []
    member_pat = _MEMBER_METHOD_PATTERNS.get(suffix)

    target = symbol.strip()
    want_parent, want_member = (target.split(".", 1) if "." in target else ("", target))
    want_parent_low = want_parent.lower()
    want_member_low = want_member.lower()

    exact: list[dict[str, int | str]] = []
    fuzzy: list[dict[str, int | str]] = []

    for idx, ln in enumerate(lines):
        m = pat.match(ln)
        if m:
            name = next((g for g in m.groups() if g), "")
            if not name:
                continue
            end_ln = _estimate_block_end(lines, idx)
            if want_parent:
                if name == want_parent or name.lower() == want_parent_low:
                    # Scan inside the matched class/interface/object block for the requested member
                    for sub_i in range(idx + 1, min(len(lines), end_ln)):
                        sub_ln = lines[sub_i]
                        sub_m = (member_pat.match(sub_ln) if member_pat else None) or pat.match(sub_ln)
                        if not sub_m:
                            continue
                        sub_name = next((g for g in sub_m.groups() if g), "")
                        if not sub_name:
                            continue
                        sub_end = _estimate_block_end(lines, sub_i)
                        entry = {
                            "name": f"{name}.{sub_name}",
                            "kind": "method",
                            "start_line": sub_i + 1,
                            "end_line": sub_end,
                        }
                        if name == want_parent and sub_name == want_member:
                            exact.append(entry)
                        elif sub_name.lower() == want_member_low:
                            fuzzy.append(entry)
            else:
                entry = {"name": name, "kind": "symbol", "start_line": idx + 1, "end_line": end_ln}
                if name == want_member:
                    exact.append(entry)
                elif name.lower() == want_member_low:
                    fuzzy.append(entry)
            continue

        if not want_parent and member_pat:
            mm = member_pat.match(ln)
            if mm:
                m_name = next((g for g in mm.groups() if g), "")
                if m_name and m_name not in {"if", "for", "while", "switch", "catch", "when"}:
                    if m_name == want_member:
                        exact.append({
                            "name": m_name,
                            "kind": "method",
                            "start_line": idx + 1,
                            "end_line": _estimate_block_end(lines, idx),
                        })
                    elif m_name.lower() == want_member_low:
                        fuzzy.append({
                            "name": m_name,
                            "kind": "method",
                            "start_line": idx + 1,
                            "end_line": _estimate_block_end(lines, idx),
                        })

    return exact or fuzzy


def extract_symbol_source(
    path: Path | str,
    text: str,
    symbol: str,
    *,
    include_imports: bool = False,
    context_lines: int = 1,
    max_lines: int = 180,
) -> list[dict[str, Any]]:
    """
    Resolve a symbol (`ClassName`, `ClassName.method`, or `function_name`) directly to its exact
    numbered line slice inside `text` so the LLM can inspect a target definition in one call.
    """
    p = path if isinstance(path, Path) else Path(path)
    suffix = p.suffix.lower()
    lines = text.splitlines()
    total = len(lines)
    if not symbol.strip() or total == 0:
        return []

    if suffix == ".py":
        matches = _extract_python_symbols(text, symbol)
    elif suffix in _BRACE_PATTERNS:
        matches = _extract_brace_symbols(lines, suffix, symbol)
    else:
        # Generic fallback: look for a line defining the identifier
        esc = re.escape(symbol.strip().split(".")[-1])
        pat = re.compile(rf"\b(?:def|class|function|fun|func|fn|struct|interface|type)\s+{esc}\b")
        matches = []
        for idx, ln in enumerate(lines):
            if pat.search(ln):
                end_ln = min(total, idx + 40)
                matches.append({"name": symbol.strip(), "kind": "symbol", "start_line": idx + 1, "end_line": end_ln})
                if len(matches) >= 3:
                    break

    imports_block = _collect_imports_snippet(lines, suffix) if include_imports else ""
    ctx = max(0, min(int(context_lines), 5))
    results: list[dict[str, Any]] = []
    for m in matches[:4]:
        s = max(1, int(m["start_line"]) - ctx)
        raw_end = int(m["end_line"])
        truncated = False
        if (raw_end - s + 1) > max_lines:
            e = min(total, s + max_lines - 1)
            truncated = True
        else:
            e = min(total, raw_end + ctx)
        numbered = "\n".join(f"{i}: {lines[i - 1]}" for i in range(s, e + 1))
        if truncated:
            numbered += f"\n... [symbol continues to L{raw_end}; use read_file(start_line={e + 1}, end_line={raw_end}) for remainder]"
        results.append(
            {
                "name": str(m["name"]),
                "kind": str(m["kind"]),
                "start_line": int(m["start_line"]),
                "end_line": raw_end,
                "total_lines": total,
                "imports": imports_block,
                "source": numbered,
            }
        )
    return results


def find_symbol_in_workspace(
    workspace_root: Path,
    symbol: str,
    *,
    max_matches: int = 4,
    include_imports: bool = False,
) -> list[dict[str, Any]]:
    """Locate and extract matching symbol definitions across workspace source files."""
    clean = symbol.strip()
    if not clean:
        return []
    leaf = clean.split(".")[-1]
    leaf_low = leaf.lower()
    hits: list[dict[str, Any]] = []

    for dirpath, dirnames, filenames in os.walk(workspace_root):
        dirnames[:] = [d for d in dirnames if d not in _IGNORED_PROBE_DIRS]
        for fname in filenames:
            p = Path(dirpath) / fname
            if p.suffix.lower() not in _SEARCHABLE_CODE_EXTS:
                continue
            try:
                if p.stat().st_size > 400_000:
                    continue
                raw = p.read_text(encoding="utf-8", errors="ignore")
            except OSError:
                continue
            if leaf_low not in raw.lower():
                continue
            found = extract_symbol_source(p, raw, clean, include_imports=include_imports)
            for item in found:
                try:
                    rel = p.relative_to(workspace_root).as_posix()
                except ValueError:
                    rel = str(p)
                hits.append({**item, "path": rel})
                if len(hits) >= max_matches:
                    return hits
    return hits


def _quick_version(cmd: list[str]) -> str:
    try:
        proc = subprocess.run(
            cmd,
            capture_output=True,
            text=True,
            timeout=1.2,
        )
        raw = (proc.stdout or proc.stderr or "").strip().splitlines()
        return raw[0].strip()[:48] if raw else ""
    except Exception:
        return ""


def probe_workspace_env(workspace_root: Path, *, base_python: str, shell_kind: str) -> str:
    """
    Deterministic zero-LLM workspace snapshot run ONCE per session (<150ms) and frozen
    into the Turn 1 prompt prefix to eliminate wasted list_dir / version-check round-trips.
    """
    lines: list[str] = ["<workspace_probe>"]

    # 1. Available toolchains (fast shutil.which + 1.2s cap)
    runtimes: list[str] = [f"shell={shell_kind}"]
    if base_python:
        runtimes.append(f"python={base_python}")
    for bin_name, flag in (("node", "-v"), ("npm", "-v"), ("git", "--version")):
        exe = shutil.which(bin_name)
        if exe:
            ver = _quick_version([exe, flag])
            if ver:
                ver_short = ver.replace("git version ", "").strip()
                runtimes.append(f"{bin_name}={ver_short}")
    lines.append("Runtimes: " + " | ".join(runtimes))

    # 2. Top-level directory entries (max 24)
    try:
        entries: list[str] = []
        for child in sorted(workspace_root.iterdir(), key=lambda p: (not p.is_dir(), p.name.lower())):
            if child.name in _IGNORED_PROBE_DIRS:
                continue
            if child.name.startswith(".") and child.name not in {".env.example", ".gitignore"}:
                continue
            entries.append(child.name + ("/" if child.is_dir() else ""))
            if len(entries) >= 24:
                entries.append("...")
                break
        lines.append("Top-level: " + (", ".join(entries) if entries else "(empty workspace)"))
    except OSError:
        pass

    # 3. Compact stack manifest hints (package.json, pyproject.toml, requirements.txt, Cargo.toml, go.mod)
    manifests: list[str] = []
    pkg_json = workspace_root / "package.json"
    if pkg_json.is_file():
        try:
            data = json.loads(pkg_json.read_text(encoding="utf-8", errors="ignore"))
            scripts = list((data.get("scripts") or {}).keys())[:6]
            deps = list((data.get("dependencies") or {}).keys())[:8]
            part = f"package.json(name={data.get('name', '?')}"
            if scripts:
                part += f", scripts={','.join(scripts)}"
            if deps:
                part += f", deps={','.join(deps)}"
            part += ")"
            manifests.append(part)
        except Exception:
            manifests.append("package.json")

    req_txt = workspace_root / "requirements.txt"
    if req_txt.is_file():
        try:
            reqs = [
                re.split(r"[=<>!~\[;\s]", ln.strip())[0]
                for ln in req_txt.read_text(encoding="utf-8", errors="ignore").splitlines()
                if ln.strip() and not ln.strip().startswith("#")
            ]
            if reqs:
                manifests.append(f"requirements.txt({','.join(reqs[:10])})")
        except Exception:
            manifests.append("requirements.txt")

    for fname in ("pyproject.toml", "Cargo.toml", "go.mod", "build.gradle.kts", "docker-compose.yml"):
        if (workspace_root / fname).is_file():
            manifests.append(fname)

    if manifests:
        lines.append("Manifests: " + " | ".join(manifests))

    if (workspace_root / ".venv").is_dir():
        lines.append("Venv: .venv present")

    lines.append("</workspace_probe>")
    return "\n".join(lines)
