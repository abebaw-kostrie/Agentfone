"""Project memory (ENVO.md / CLAUDE.md), custom slash commands (.envo/commands/*.md & .claude/commands/*.md), and project test/lint auto-detection."""

from __future__ import annotations

import json
from pathlib import Path
from typing import Any

from envo.config import load_project_settings


def load_envo_md(workspace_root: Path) -> str:
    """Loads ENVO.md and, if present, CLAUDE.md so existing Claude Code repos work seamlessly."""
    parts: list[str] = []
    for filename in ("ENVO.md", "CLAUDE.md"):
        path = workspace_root / filename
        if path.exists() and path.is_file():
            try:
                text = path.read_text(encoding="utf-8", errors="replace").strip()
                if text:
                    parts.append(f"### {filename}\n{text[:16000]}")
            except OSError:
                continue
    return "\n\n".join(parts)[:20000]


def read_envo_md_raw(workspace_root: Path) -> tuple[str, bool, str]:
    """Returns (content, exists, filename) prioritizing ENVO.md, falling back to CLAUDE.md."""
    envo_path = workspace_root / "ENVO.md"
    if envo_path.exists() and envo_path.is_file():
        try:
            return envo_path.read_text(encoding="utf-8", errors="replace"), True, "ENVO.md"
        except OSError:
            return "", False, "ENVO.md"
    claude_path = workspace_root / "CLAUDE.md"
    if claude_path.exists() and claude_path.is_file():
        try:
            return claude_path.read_text(encoding="utf-8", errors="replace"), True, "CLAUDE.md"
        except OSError:
            return "", False, "ENVO.md"
    return "", False, "ENVO.md"


def save_envo_md(workspace_root: Path, content: str) -> str:
    """Writes ENVO.md in workspace_root and returns the saved content."""
    clean = content.replace("\r\n", "\n")
    (workspace_root / "ENVO.md").write_text(clean, encoding="utf-8")
    return clean


def append_memory_note(workspace_root: Path, note: str) -> str:
    """Appends a persistent rule/note into ENVO.md (Claude Code '#' shortcut)."""
    clean_note = note.strip()
    if not clean_note:
        return ""
    envo_path = workspace_root / "ENVO.md"
    if envo_path.exists() and envo_path.is_file():
        existing = envo_path.read_text(encoding="utf-8", errors="replace").rstrip()
    else:
        existing = f"# ENVO.md - Project Memory\n\nRoot: `{workspace_root.name}`"

    header = "## Saved Memory Rules"
    bullet = f"- {clean_note}"
    if header in existing:
        updated = f"{existing}\n{bullet}\n"
    else:
        updated = f"{existing}\n\n{header}\n{bullet}\n"
    envo_path.write_text(updated, encoding="utf-8")
    return updated


def append_learned_fact(workspace_root: Path, fact: str) -> bool:
    """
    Auto-records a verified workspace fact (e.g. working test/build command or quirk) into ENVO.md
    without duplicating existing entries. Returns True if newly added.
    """
    clean = " ".join(fact.strip().split())
    if not clean or len(clean) > 260:
        return False
    envo_path = workspace_root / "ENVO.md"
    if envo_path.exists() and envo_path.is_file():
        existing = envo_path.read_text(encoding="utf-8", errors="replace").rstrip()
    else:
        existing = f"# ENVO.md - Project Memory\n\nRoot: `{workspace_root.name}`"

    if clean.lower() in existing.lower():
        return False

    header = "## Auto-Learned Workspace Facts"
    bullet = f"- {clean}"
    if header in existing:
        # Cap auto-learned section growth at ~25 bullets
        section_tail = existing.split(header, 1)[1]
        if section_tail.count("\n- ") >= 25:
            return False
        updated = f"{existing}\n{bullet}\n"
    else:
        updated = f"{existing}\n\n{header}\n{bullet}\n"
    envo_path.write_text(updated, encoding="utf-8")
    return True


def generate_envo_md(workspace_root: Path, repo_map_text: str) -> str:
    verify_cmds = detect_verify_commands(workspace_root)
    cmds_md = "\n".join(f"- `{c}`" for c in verify_cmds) if verify_cmds else "- (Configure test/lint commands here)"
    content = f"""# ENVO.md - Project Memory & Engineering Conventions

## Workspace Overview
Root: `{workspace_root.name}`

## Detected Build / Test / Lint Commands
{cmds_md}

## Engineering Rules
- Read files before editing; make minimal, focused diffs matching existing style.
- Never fabricate test results or file contents.
- Run verification commands after code edits and report honestly.

## Repository Map Snapshot
```text
{repo_map_text[:3000]}
```
"""
    (workspace_root / "ENVO.md").write_text(content, encoding="utf-8")
    return content


def detect_verify_commands(workspace_root: Path) -> list[str]:
    """Detects project test/lint/build commands from settings.json, ENVO.md, package.json, pyproject.toml, Makefile, or Gradle."""
    project_settings = load_project_settings(workspace_root)
    if project_settings.verify_commands:
        return project_settings.verify_commands

    cmds: list[str] = []
    pkg_json = workspace_root / "package.json"
    if pkg_json.exists():
        try:
            data: dict[str, Any] = json.loads(pkg_json.read_text(encoding="utf-8"))
            scripts = data.get("scripts") or {}
            if "test" in scripts:
                cmds.append("npm test")
            if "lint" in scripts:
                cmds.append("npm run lint")
            if "build" in scripts and "test" not in scripts:
                cmds.append("npm run build")
        except Exception:
            pass

    if (workspace_root / "pyproject.toml").exists() or (workspace_root / "pytest.ini").exists() or (workspace_root / "tests").exists():
        cmds.append("pytest -q")

    if (workspace_root / "Cargo.toml").exists():
        cmds.append("cargo test")

    if (workspace_root / "go.mod").exists():
        cmds.append("go test ./...")

    if (workspace_root / "build.gradle.kts").exists() and not cmds:
        cmds.append("gradle test")

    makefile = workspace_root / "Makefile"
    if makefile.exists() and not cmds:
        text = makefile.read_text(encoding="utf-8", errors="ignore")
        if "\ntest:" in text or text.startswith("test:"):
            cmds.append("make test")

    return cmds[:3]


def load_custom_commands(workspace_root: Path) -> dict[str, str]:
    """Loads custom slash commands from .claude/commands/*.md and .envo/commands/*.md (.envo takes precedence)."""
    out: dict[str, str] = {}
    for rel in (Path(".claude") / "commands", Path(".envo") / "commands"):
        cmd_dir = workspace_root / rel
        if not cmd_dir.exists():
            continue
        for md in sorted(cmd_dir.glob("*.md")):
            try:
                out[md.stem.lower()] = md.read_text(encoding="utf-8", errors="replace")
            except OSError:
                continue
    return out


def list_custom_commands_meta(workspace_root: Path) -> list[dict[str, str]]:
    """Returns metadata for custom slash commands so the Android UI can autocomplete them."""
    commands = load_custom_commands(workspace_root)
    result: list[dict[str, str]] = []
    for name, body in sorted(commands.items()):
        first_line = next(
            (ln.strip().lstrip("#").strip() for ln in body.splitlines() if ln.strip()),
            "Custom workspace command",
        )
        result.append({
            "command": f"/{name}",
            "description": first_line[:90],
        })
    return result


def expand_custom_command(workspace_root: Path, cmd_name: str, arguments: str) -> str | None:
    commands = load_custom_commands(workspace_root)
    template = commands.get(cmd_name.lower())
    if template is None:
        return None
    if "$ARGUMENTS" in template:
        return template.replace("$ARGUMENTS", arguments)
    return f"{template}\n\nArguments: {arguments}".strip()


BUILTIN_SLASH_HELP = """Available Slash Commands & Shortcuts:
- !<command>        - Instant shell passthrough on your RDP (no LLM wait, adds output to context)
- # <rule>          - Instantly save a permanent memory rule to ENVO.md
- /review [focus]   - Senior code review of current git diff (bugs, security, edge cases)
- /commit [hint]    - Inspect changes, draft a Conventional Commit, and commit cleanly
- /test [target]    - Auto-detect & run project tests, then diagnose any failures
- /fix [issue]      - Locate root cause of errors/failures, fix cleanly, and re-verify
- /preview [port]   - Launch a live web preview (port number or static site folder)
- /memory [add ...] - View or append permanent project memory in ENVO.md
- /context [auto|fixed] - Inspect context window breakdown or toggle dynamic context budget scaling
- /doctor           - Run instant environment, tool, git, and server diagnostics
- /plan [task]      - Switch to read-only plan mode (uses planner model if configured)
- /mode <mode>      - Switch permission mode: ask | accept-edits | plan | auto
- /think [on|off|<prompt>] - Toggle deep reasoning or run one-shot deep thinking on a single prompt
- /fast [prompt]    - Turn off thinking mode (or run one-shot fast prompt)
- /budget [usd|off] - View or set the per-turn spend guardrail (default $0.25)
- /model [name]     - Show or switch active model (fast | planner | model_id)
- /compact          - Summarize older turns to free context window
- /undo [id]        - List checkpoints or rewind files & messages to checkpoint id
- /diff             - Show current workspace git diff
- /todos            - Show current task checklist
- /tasks            - List background shell tasks
- /mcp              - Reload and list connected MCP server tools
- /cost             - Show session token usage and estimated cost
- /audit [all]      - Detailed token, cache hit, reasoning share, and tool-cost audit
- /init             - Analyze repository and generate ENVO.md
- /resume           - Print current session id and status
- /clear            - Clear conversation messages in current session
- /help             - Show this help list
Custom commands from ./.envo/commands/*.md and ./.claude/commands/*.md are also supported with $ARGUMENTS."""
