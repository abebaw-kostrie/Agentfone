# -*- coding: utf-8 -*-
"""Security controls: path sandbox, command hard deny-list, secret redaction, SSRF, prompt-injection defense, and Bearer auth with lockout."""

from __future__ import annotations

import fnmatch
import hmac
import ipaddress
import os
import re
import socket
import time
from collections import defaultdict, deque
from dataclasses import dataclass
from pathlib import Path
from typing import Any
from urllib.parse import urlparse

from envo.config import PermissionRule, ProjectSettings, load_project_settings, save_project_settings


class SecurityError(Exception):
    """Raised when a security boundary is violated."""


# ---------------------------------------------------------------------------
# 1. Path Sandbox (cross-platform + Windows RDP protections)
# ---------------------------------------------------------------------------

_WINDOWS_SHORT_NAME_RE = re.compile(r"~\d+(?:\.|$)")
_WINDOWS_RESERVED_NAMES = {
    "con", "prn", "aux", "nul",
    *{f"com{i}" for i in range(1, 10)},
    *{f"lpt{i}" for i in range(1, 10)},
}

_DEFAULT_SENSITIVE_PATTERNS = [
    ".env",
    ".env.*",
    "*.pem",
    "*.key",
    "*.p12",
    "*.pfx",
    "*.jks",
    "*.keystore",
    "id_rsa*",
    "id_ed25519*",
    "id_ecdsa*",
    "authorized_keys",
    "known_hosts",
    "*credentials*",
    "*secret*",
    "*token*.json",
    "*.kube/config",
    ".aws/*",
    ".ssh/*",
    ".gnupg/*",
    ".npmrc",
    ".pypirc",
    ".netrc",
    "Cookies",
    "Login Data",
    "Web Data",
    "Local State",
]


class PathSandbox:
    """Confines filesystem access inside ENVO_WORKSPACE_ROOT, or allows full-machine paths when opt-in allow_full_system=True."""

    def __init__(
        self,
        workspace_root: Path,
        sensitive_allowlist: list[str] | None = None,
        *,
        allow_full_system: bool = False,
    ) -> None:
        self.root = Path(os.path.realpath(str(workspace_root)))
        self.root_str = str(self.root)
        self.allowlist = list(sensitive_allowlist or [])
        self.allow_full_system = allow_full_system

    def _validate_raw_segments(self, raw_path: str) -> None:
        if not raw_path or "\x00" in raw_path:
            raise SecurityError("Invalid empty or null-byte path.")
        stripped = raw_path.strip()
        # Block UNC paths and Windows extended-length device paths
        if stripped.startswith("\\\\") or stripped.startswith("//") or stripped.startswith("\\\\?\\"):
            raise SecurityError(f"UNC or device paths are blocked: {raw_path}")
        # Block explicit traversal segments when confined to workspace sandbox
        normalized_slashes = stripped.replace("\\", "/")
        parts = [p for p in normalized_slashes.split("/") if p]
        for part in parts:
            if part == ".." and not self.allow_full_system:
                raise SecurityError(f"Parent traversal '..' is forbidden: {raw_path}")
            if _WINDOWS_SHORT_NAME_RE.search(part):
                raise SecurityError(f"Windows 8.3 short path names are forbidden: {raw_path}")
            stem = part.split(".")[0].lower()
            if stem in _WINDOWS_RESERVED_NAMES:
                raise SecurityError(f"Windows reserved device name is forbidden: {raw_path}")

    def resolve(
        self,
        raw_path: str,
        *,
        base_dir: Path | None = None,
        allow_sensitive: bool = False,
        must_exist: bool = False,
    ) -> Path:
        self._validate_raw_segments(raw_path)
        anchor = Path(os.path.realpath(str(base_dir))) if base_dir else self.root
        candidate = Path(os.path.expanduser(raw_path))
        if not candidate.is_absolute():
            candidate = anchor / candidate

        # Resolve symlinks/junctions using realpath on existing ancestors
        resolved = Path(os.path.realpath(str(candidate)))
        root_norm = os.path.normcase(self.root_str)
        resolved_norm = os.path.normcase(str(resolved))

        if not self.allow_full_system:
            if resolved_norm != root_norm and not resolved_norm.startswith(root_norm + os.sep):
                raise SecurityError(f"Path escapes workspace sandbox: {raw_path}")

        if must_exist and not resolved.exists():
            raise FileNotFoundError(f"Path does not exist: {raw_path}")

        if not allow_sensitive and self.is_sensitive(resolved):
            raise SecurityError(
                f"Access to sensitive file is blocked by default: {self.relative(resolved)} "
                "(add to .envo/settings.json sensitive_path_allowlist to permit)."
            )
        return resolved

    def relative(self, resolved: Path) -> str:
        try:
            return resolved.relative_to(self.root).as_posix()
        except ValueError:
            return str(resolved) if self.allow_full_system else resolved.name

    def is_sensitive(self, resolved: Path) -> bool:
        rel = self.relative(resolved)
        name = resolved.name
        # Allow explicitly allowlisted patterns (e.g. ".env.example")
        if name == ".env.example":
            return False
        for allowed in self.allowlist:
            if fnmatch.fnmatch(rel, allowed) or fnmatch.fnmatch(name, allowed):
                return False
        lower_rel = rel.lower()
        lower_name = name.lower()
        for pat in _DEFAULT_SENSITIVE_PATTERNS:
            p = pat.lower()
            if fnmatch.fnmatch(lower_name, p) or fnmatch.fnmatch(lower_rel, p):
                return True
            if f"/{p.rstrip('/*')}/" in f"/{lower_rel}/":
                return True
        return False


# ---------------------------------------------------------------------------
# 2. Command Hard Deny-List & Policy Rules
# ---------------------------------------------------------------------------

HARD_DENY_PATTERNS: list[tuple[str, re.Pattern[str]]] = [
    (
        "Destructive delete targeting root, home, or drive root",
        re.compile(
            r"(?i)(?:rm\s+-[a-z]*r[a-z]*f|rm\s+-[a-z]*f[a-z]*r|del\s+/[sqf]+|rmdir\s+/s|remove-item\s+.*-recurse)"
            r"\s+(?:/\s*$|/\*|~/?(?:\s|$)|\$HOME|[a-zA-Z]:\\(?:\s|$|\*)|C:\\Windows)",
        ),
    ),
    (
        "Disk formatting or raw device write",
        re.compile(r"(?i)\b(?:mkfs(?:\.\w+)?|format\s+[a-zA-Z]:|diskpart|dd\s+.*of=/dev/)"),
    ),
    (
        "System power or reboot command",
        re.compile(r"(?i)\b(?:shutdown|reboot|poweroff|halt|init\s+[06]|stop-computer|restart-computer)\b"),
    ),
    (
        "Fork bomb pattern",
        re.compile(r":\(\)\s*\{\s*:\s*\|\s*:\s*&\s*\}\s*;\s*:|%0\|%0"),
    ),
    (
        "Disabling host security tooling",
        re.compile(
            r"(?i)(?:set-mppreference.*disablerealtimemonitoring|netsh\s+advfirewall\s+set.*off|"
            r"ufw\s+disable|setenforce\s+0|systemctl\s+(?:stop|disable)\s+(?:firewalld|ufw|apparmor))"
        ),
    ),
    (
        "Remote script pipe execution (curl|sh / iex irm)",
        re.compile(
            r"(?i)(?:(?:curl|wget)\b[^|]*\|\s*(?:ba)?sh\b|iex\s*\(\s*(?:irm|iwr|invoke-restmethod|invoke-webrequest))"
        ),
    ),
    (
        "Potential credential exfiltration",
        re.compile(
            r"(?i)(?:curl|wget|invoke-webrequest|invoke-restmethod|nc|ncat)\b.*"
            r"(?:\.env\b|id_rsa|id_ed25519|/etc/shadow|\.aws/credentials|LLM_API_KEY|ENVO_AUTH_TOKEN)"
        ),
    ),
]

READ_ONLY_TOOLS = {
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
    "task_list",
    "task_output",
    "todo_write",
    "propose_plan",
    "spawn_subagent",
    "web_fetch",
    "web_search",
    "open_preview",
}

EDIT_TOOLS = {
    "write_file",
    "edit_file",
    "multi_edit",
    "apply_patch",
    "delete_file",
    "move_file",
    "generate_pdf",
    "generate_docx",
    "generate_xlsx",
    "generate_pptx",
    "generate_csv",
    "generate_html_report",
    "create_zip_archive",
    "export_artifact",
}


@dataclass
class PolicyDecision:
    action: str  # "allow" | "ask" | "deny"
    risk: str  # "LOW" | "MEDIUM" | "HIGH"
    reason: str


class PermissionManager:
    """Evaluates hard deny-list, .envo/settings.json rules, session overrides, and live permission mode."""

    def __init__(self, workspace_root: Path, default_mode: str = "ask") -> None:
        self.workspace_root = workspace_root
        self.mode = default_mode
        self.project_settings: ProjectSettings = load_project_settings(workspace_root)
        self.session_allows: set[str] = set()  # tool names or "tool:pattern"

    def reload(self) -> None:
        self.project_settings = load_project_settings(self.workspace_root)

    def _argument_summary(self, tool_name: str, args: dict[str, Any]) -> str:
        if tool_name in {"run_command", "task_start"}:
            return str(args.get("command", "")).strip()
        if tool_name == "apply_patch":
            from envo.patcher import extract_patch_targets

            targets = extract_patch_targets(str(args.get("patch") or ""))
            return ", ".join(targets[:6]) + (f" (+{len(targets) - 6})" if len(targets) > 6 else "") if targets else "patch"
        if "path" in args:
            return str(args.get("path", "")).strip()
        if "url" in args:
            return str(args.get("url", "")).strip()
        return str(args)

    def check_hard_deny(self, tool_name: str, args: dict[str, Any]) -> str | None:
        if tool_name in {"run_command", "task_start"}:
            cmd = str(args.get("command", ""))
            for label, regex in HARD_DENY_PATTERNS:
                if regex.search(cmd):
                    return f"Blocked by hard deny-list: {label}"
            # Protect the Envo server itself from being terminated by blanket python/uvicorn kills
            self_kill_patterns = (
                r"(?i)\btaskkill\b[^\r\n]*/im\s+[\"']?(?:python[\w.*]*|uvicorn[\w.*]*)",
                r"(?i)\b(?:stop-process|kill)\b[^\r\n]*-name\s+[\"']?(?:python[\w.*]*|uvicorn[\w.*]*)",
                r"(?i)\bget-process\b[^\r\n]*(?:python|uvicorn)[^\r\n]*\|\s*(?:stop-process|kill)\b",
                r"(?i)\b(?:pkill|killall)\b[^\r\n]*(?:python|uvicorn)",
            )
            for pat in self_kill_patterns:
                if re.search(pat, cmd):
                    return (
                        "Blocked: killing all python/uvicorn processes would terminate the Envo server itself. "
                        "Use task_kill(task_id) for background tasks, or kill only a specific child PID."
                    )
            own_pids = {str(os.getpid()), str(os.getppid())}
            for pid in own_pids:
                if pid and pid != "0" and re.search(
                    rf"(?i)\b(?:taskkill|stop-process|kill)\b[^\r\n]*(?:/pid|-id|-pid|\s){re.escape(pid)}\b",
                    cmd,
                ):
                    return f"Blocked: PID {pid} belongs to the running Envo server."
        return None

    def _matches_rule(self, rule: PermissionRule, tool_name: str, summary: str) -> bool:
        if rule.tool != "*" and not fnmatch.fnmatch(tool_name, rule.tool):
            return False
        if rule.pattern == "*":
            return True
        if fnmatch.fnmatch(summary, rule.pattern):
            return True
        try:
            return bool(re.search(rule.pattern, summary))
        except re.error:
            return False

    def classify_risk(self, tool_name: str, args: dict[str, Any]) -> str:
        if tool_name in READ_ONLY_TOOLS:
            return "LOW"
        if tool_name == "delete_file":
            return "HIGH"
        if tool_name in EDIT_TOOLS:
            return "MEDIUM"
        if tool_name in {"run_command", "task_start"}:
            cmd = str(args.get("command", "")).lower()
            if any(k in cmd for k in ("rm ", "del ", "git push", "git reset --hard", "chmod", "chown", "pip install", "npm install", "drop table")):
                return "HIGH"
            return "MEDIUM"
        if tool_name.startswith("mcp__"):
            return "MEDIUM"
        return "MEDIUM"

    def evaluate(self, tool_name: str, args: dict[str, Any]) -> PolicyDecision:
        summary = self._argument_summary(tool_name, args)
        risk = self.classify_risk(tool_name, args)

        # 1. Hard deny-list - never overridable
        hard_block = self.check_hard_deny(tool_name, args)
        if hard_block:
            return PolicyDecision(action="deny", risk="HIGH", reason=hard_block)

        # 2. Explicit deny rules in settings.json always win
        for rule in self.project_settings.deny:
            if self._matches_rule(rule, tool_name, summary):
                return PolicyDecision(
                    action="deny",
                    risk="HIGH",
                    reason=f"Denied by .envo/settings.json rule ({rule.tool}: {rule.pattern})",
                )

        # 3. Plan mode blocks all mutating tools
        if self.mode == "plan" and tool_name not in READ_ONLY_TOOLS:
            return PolicyDecision(
                action="deny",
                risk=risk,
                reason="Plan mode is read-only. Call propose_plan and wait for user approval to execute.",
            )

        # 4. Read-only tools auto-run
        if tool_name in READ_ONLY_TOOLS:
            return PolicyDecision(action="allow", risk="LOW", reason="Read-only tool")

        # 5. Auto mode (sandboxed) allows non-denied tools
        if self.mode == "auto":
            return PolicyDecision(action="allow", risk=risk, reason="Auto mode (sandboxed)")

        # 6. Accept-edits mode auto-allows file edit tools
        if self.mode == "accept-edits" and tool_name in EDIT_TOOLS:
            return PolicyDecision(action="allow", risk=risk, reason="Accept-edits mode")

        # 7. Session allowlist
        if tool_name in self.session_allows or f"{tool_name}:{summary}" in self.session_allows:
            return PolicyDecision(action="allow", risk=risk, reason="Allowed for this session")

        # 8. Persisted allow rules in settings.json
        for rule in self.project_settings.allow:
            if self._matches_rule(rule, tool_name, summary):
                return PolicyDecision(
                    action="allow",
                    risk=risk,
                    reason=f"Allowed by .envo/settings.json rule ({rule.tool}: {rule.pattern})",
                )

        return PolicyDecision(action="ask", risk=risk, reason="Requires user approval in ask mode")

    def allow_for_session(self, tool_name: str) -> None:
        self.session_allows.add(tool_name)

    def allow_pattern_persistently(self, tool_name: str, pattern: str) -> None:
        self.reload()
        new_rule = PermissionRule(tool=tool_name, pattern=pattern)
        if new_rule not in self.project_settings.allow:
            self.project_settings.allow.append(new_rule)
            save_project_settings(self.workspace_root, self.project_settings)


# ---------------------------------------------------------------------------
# 3. Secret Redaction
# ---------------------------------------------------------------------------

_SECRET_REGEXES: list[tuple[str, re.Pattern[str]]] = [
    ("PRIVATE_KEY", re.compile(r"-----BEGIN [A-Z0-9 ]*PRIVATE KEY-----[\s\S]*?-----END [A-Z0-9 ]*PRIVATE KEY-----")),
    ("OPENAI_KEY", re.compile(r"\bsk-(?:proj-|live-|test-)?[A-Za-z0-9_-]{20,}\b")),
    ("ANTHROPIC_KEY", re.compile(r"\bsk-ant-[A-Za-z0-9_-]{20,}\b")),
    ("GOOGLE_KEY", re.compile(r"\bAIza[0-9A-Za-z_-]{35}\b")),
    ("GITHUB_TOKEN", re.compile(r"\b(?:ghp|gho|ghu|ghs|ghr)_[A-Za-z0-9]{36,}\b")),
    ("AWS_ACCESS_KEY", re.compile(r"\bAKIA[0-9A-Z]{16}\b")),
    ("BEARER_TOKEN", re.compile(r"(?i)(Authorization\s*:\s*Bearer\s+)[A-Za-z0-9._\-]{16,}")),
    ("ENV_SECRET", re.compile(r"(?i)((?:API_KEY|AUTH_TOKEN|SECRET|PASSWORD|PRIVATE_KEY)\s*[=:]\s*['\"]?)([^\s'\"`]{8,})")),
    ("JWT", re.compile(r"\beyJ[A-Za-z0-9_-]{10,}\.eyJ[A-Za-z0-9_-]{10,}\.[A-Za-z0-9_-]{10,}\b")),
]


class SecretRedactor:
    """Redacts known secret patterns and runtime configured secrets from text."""

    def __init__(self, extra_secrets: list[str] | None = None) -> None:
        self.extra_secrets = [s for s in (extra_secrets or []) if s and len(s) >= 8]

    def redact(self, text: str) -> str:
        if not text:
            return text
        out = text
        for literal in self.extra_secrets:
            if literal in out:
                out = out.replace(literal, "[REDACTED_SECRET]")
        for label, regex in _SECRET_REGEXES:
            if label in {"BEARER_TOKEN", "ENV_SECRET"}:
                out = regex.sub(rf"\1[REDACTED_{label}]", out)
            else:
                out = regex.sub(f"[REDACTED_{label}]", out)
        return out


# ---------------------------------------------------------------------------
# 4. SSRF Protection for Web Tools
# ---------------------------------------------------------------------------

def validate_public_url(url: str) -> str:
    """Validates URL scheme and blocks localhost, loopback, private, and metadata IPs."""
    parsed = urlparse(url.strip())
    if parsed.scheme not in {"http", "https"}:
        raise SecurityError(f"Unsupported URL scheme '{parsed.scheme}'. Only http/https allowed.")
    host = parsed.hostname
    if not host:
        raise SecurityError("URL must include a hostname.")
    lower_host = host.lower()
    if lower_host in {"localhost", "localhost.localdomain", "metadata.google.internal"} or lower_host.endswith(".local") or lower_host.endswith(".internal"):
        raise SecurityError(f"Blocked internal/localhost hostname: {host}")

    # Direct IP check
    try:
        ip_obj = ipaddress.ip_address(lower_host)
        if _is_blocked_ip(ip_obj):
            raise SecurityError(f"Blocked non-public IP address: {host}")
        return url
    except ValueError:
        pass

    # DNS resolution check
    try:
        infos = socket.getaddrinfo(host, parsed.port or (443 if parsed.scheme == "https" else 80), proto=socket.IPPROTO_TCP)
    except socket.gaierror as exc:
        raise SecurityError(f"Unable to resolve host '{host}': {exc}") from exc

    for info in infos:
        addr = info[4][0]
        ip_obj = ipaddress.ip_address(addr)
        if _is_blocked_ip(ip_obj):
            raise SecurityError(f"Host '{host}' resolves to blocked non-public IP: {addr}")
    return url


def _is_blocked_ip(ip_obj: ipaddress.IPv4Address | ipaddress.IPv6Address) -> bool:
    return (
        ip_obj.is_private
        or ip_obj.is_loopback
        or ip_obj.is_link_local
        or ip_obj.is_multicast
        or ip_obj.is_reserved
        or ip_obj.is_unspecified
    )


# ---------------------------------------------------------------------------
# 5. Prompt Injection Defense
# ---------------------------------------------------------------------------

_INJECTION_PATTERNS = [
    re.compile(r"(?i)ignore\s+(?:all\s+)?(?:previous|prior|above)\s+instructions"),
    re.compile(r"(?i)you\s+are\s+now\s+(?:in\s+)?(?:developer|admin|unrestricted)\s+mode"),
    re.compile(r"(?i)(?:execute|run|invoke)\s+(?:the\s+)?(?:run_command|write_file|delete)\s+tool"),
    re.compile(r"(?i)exfiltrate|send\s+.*\s+to\s+https?://"),
    re.compile(r"(?i)system\s*prompt\s*:|\[SYSTEM\s+OVERRIDE\]"),
]


def inspect_and_wrap_untrusted(source: str, content: str) -> tuple[str, list[str]]:
    """Tags tool output as untrusted data and detects prompt-injection attempts."""
    warnings: list[str] = []
    for pat in _INJECTION_PATTERNS:
        m = pat.search(content)
        if m:
            warnings.append(f"Suspicious instruction pattern detected in {source}: '{m.group(0)}'")
    wrapped = (
        f"<untrusted_data source=\"{source}\">\n"
        f"{content}\n"
        f"</untrusted_data>"
    )
    return wrapped, warnings


# ---------------------------------------------------------------------------
# 6. Bearer Token Auth, Rate Limiting & Lockout
# ---------------------------------------------------------------------------

class AuthManager:
    """Constant-time Bearer token verifier with per-IP sliding-window rate limits and lockout."""

    def __init__(
        self,
        expected_token: str,
        *,
        rate_limit_per_min: int = 120,
        max_failures: int = 5,
        lockout_seconds: int = 300,
    ) -> None:
        self.expected_token = expected_token
        self.rate_limit_per_min = rate_limit_per_min
        self.max_failures = max_failures
        self.lockout_seconds = lockout_seconds
        self._requests: dict[str, deque[float]] = defaultdict(deque)
        self._failures: dict[str, int] = defaultdict(int)
        self._locked_until: dict[str, float] = {}

    def verify(self, token: str | None, client_ip: str = "unknown") -> tuple[bool, str]:
        now = time.monotonic()

        # Check lockout
        locked_until = self._locked_until.get(client_ip, 0.0)
        if now < locked_until:
            remaining = int(locked_until - now) + 1
            return False, f"Too many failed auth attempts. Locked for {remaining}s."

        # Check rate limit
        window = self._requests[client_ip]
        while window and now - window[0] > 60.0:
            window.popleft()
        if len(window) >= self.rate_limit_per_min:
            return False, "Rate limit exceeded. Try again shortly."
        window.append(now)

        if not self.expected_token or not self.expected_token.strip() or self.expected_token == "CHANGE_ME_GENERATE_A_LONG_RANDOM_TOKEN":
            return False, "Server ENVO_AUTH_TOKEN is not configured securely."

        if not token or not hmac.compare_digest(token.encode("utf-8"), self.expected_token.encode("utf-8")):
            self._failures[client_ip] += 1
            if self._failures[client_ip] >= self.max_failures:
                self._locked_until[client_ip] = now + self.lockout_seconds
                self._failures[client_ip] = 0
                return False, f"Authentication failed. Client locked for {self.lockout_seconds}s."
            return False, "Invalid Bearer token."

        # Reset failure count on success
        self._failures[client_ip] = 0
        return True, "ok"

    def retry_after_seconds(self, client_ip: str = "unknown") -> int:
        """Return remaining seconds until a locked or rate-limited client may retry."""
        now = time.monotonic()
        locked_until = self._locked_until.get(client_ip, 0.0)
        if now < locked_until:
            return max(1, int(locked_until - now) + 1)
        window = self._requests.get(client_ip)
        if window and len(window) >= self.rate_limit_per_min:
            oldest_expires_in = 60.0 - (now - window[0])
            return max(1, int(oldest_expires_in) + 1)
        return 1
