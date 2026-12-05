"""Incrementally mtime-cached, import-graph & relevance-ranked repository symbol map."""

from __future__ import annotations

import os
import re
import subprocess
from pathlib import Path

IGNORED_DIRS = {
    ".git", ".envo", ".venv", "venv", "node_modules", "__pycache__",
    "build", "dist", ".gradle", ".idea", ".vscode", "target", ".next",
    "out", ".pytest_cache", ".mypy_cache", ".ruff_cache", "coverage",
}

SYMBOL_PATTERNS: dict[str, re.Pattern[str]] = {
    ".py": re.compile(r"^(?:async\s+)?(?:def|class)\s+([A-Za-z_][A-Za-z0-9_]*)", re.M),
    ".kt": re.compile(r"^(?:(?:public|private|internal|sealed|data|abstract|suspend|inline)\s+)*(?:class|interface|object|fun)\s+([A-Za-z_][A-Za-z0-9_]*)", re.M),
    ".java": re.compile(r"^\s*(?:public|private|protected)?\s*(?:static\s+)?(?:class|interface|enum|record)\s+([A-Za-z_][A-Za-z0-9_]*)", re.M),
    ".ts": re.compile(r"^(?:export\s+)?(?:async\s+)?(?:function|class|interface|type|const)\s+([A-Za-z_][A-Za-z0-9_]*)", re.M),
    ".tsx": re.compile(r"^(?:export\s+)?(?:async\s+)?(?:function|class|interface|type|const)\s+([A-Za-z_][A-Za-z0-9_]*)", re.M),
    ".js": re.compile(r"^(?:export\s+)?(?:async\s+)?(?:function|class|const)\s+([A-Za-z_][A-Za-z0-9_]*)", re.M),
    ".jsx": re.compile(r"^(?:export\s+)?(?:async\s+)?(?:function|class|const)\s+([A-Za-z_][A-Za-z0-9_]*)", re.M),
    ".go": re.compile(r"^(?:func(?:\s*\([^)]*\))?\s+|type\s+)([A-Za-z_][A-Za-z0-9_]*)", re.M),
    ".rs": re.compile(r"^(?:pub\s+)?(?:async\s+)?(?:fn|struct|enum|trait|impl)\s+([A-Za-z_][A-Za-z0-9_]*)", re.M),
    ".cs": re.compile(r"^\s*(?:public|internal|private)?\s*(?:class|interface|struct|record)\s+([A-Za-z_][A-Za-z0-9_]*)", re.M),
    ".ps1": re.compile(r"^(?:function|filter)\s+([A-Za-z_-][A-Za-z0-9_-]*)", re.M | re.I),
    ".sh": re.compile(r"^(?:function\s+)?([A-Za-z_][A-Za-z0-9_]*)\s*\(\)", re.M),
}

IMPORT_PATTERNS: dict[str, re.Pattern[str]] = {
    ".py": re.compile(r"^(?:from\s+([A-Za-z0-9_.]+)\s+import|import\s+([A-Za-z0-9_.]+))", re.M),
    ".ts": re.compile(r"""(?:from|import)\s+['"]([^'"]+)['"]|require\(\s*['"]([^'"]+)['"]\s*\)"""),
    ".tsx": re.compile(r"""(?:from|import)\s+['"]([^'"]+)['"]|require\(\s*['"]([^'"]+)['"]\s*\)"""),
    ".js": re.compile(r"""(?:from|import)\s+['"]([^'"]+)['"]|require\(\s*['"]([^'"]+)['"]\s*\)"""),
    ".jsx": re.compile(r"""(?:from|import)\s+['"]([^'"]+)['"]|require\(\s*['"]([^'"]+)['"]\s*\)"""),
    ".kt": re.compile(r"^import\s+([A-Za-z0-9_.]+)", re.M),
    ".java": re.compile(r"^import\s+([A-Za-z0-9_.]+)", re.M),
}

_ENTRYPOINT_NAMES = {
    "main.py", "app.py", "server.py", "index.ts", "index.tsx", "index.js", "app.tsx",
    "package.json", "pyproject.toml", "cargo.toml", "go.mod", "build.gradle.kts",
    "mainactivity.kt", "dockerfile", "envo.md", "claude.md",
}
_QUERY_TOKEN_RE = re.compile(r"[A-Za-z0-9_./-]{2,}")
_STOPWORDS = {
    "the", "and", "for", "with", "that", "this", "from", "into", "your", "have",
    "will", "what", "when", "where", "how", "can", "please", "make", "code", "file",
    "files", "add", "fix", "update", "change", "run", "test", "check", "use",
}


class RepoMap:
    """
    Maintains an mtime-cached map of relative file paths -> (top-level symbols, import hints)
    and ranks files by import-graph centrality, recent git activity, and query relevance.
    """

    def __init__(self, root: Path, max_files: int = 1200) -> None:
        self.root = root
        self.max_files = max_files
        self._index: dict[str, list[str]] = {}
        self._imports: dict[str, list[str]] = {}
        self._file_meta: dict[str, tuple[float, int]] = {}
        self._in_degree: dict[str, int] = {}
        self._recent_git_files: set[str] = set()
        self._recent_git_ts: float = 0.0
        self._graph_dirty: bool = True
        self._built = False

    @property
    def entries(self) -> dict[str, list[str]]:
        """Backward-compatible alias to the underlying index."""
        return self._index

    def _extract_file_info(self, path: Path) -> tuple[list[str], list[str]]:
        suffix = path.suffix.lower()
        sym_pat = SYMBOL_PATTERNS.get(suffix)
        imp_pat = IMPORT_PATTERNS.get(suffix)
        if not sym_pat and not imp_pat:
            return [], []
        try:
            if path.stat().st_size > 256_000:
                return [], []
            text = path.read_text(encoding="utf-8", errors="ignore")
        except OSError:
            return [], []

        symbols: list[str] = []
        if sym_pat:
            seen: set[str] = set()
            for sym in sym_pat.findall(text):
                if sym not in seen:
                    seen.add(sym)
                    symbols.append(sym)
                if len(symbols) >= 20:
                    break

        imports: list[str] = []
        if imp_pat:
            seen_imp: set[str] = set()
            for m in imp_pat.findall(text):
                raw = next((g for g in (m if isinstance(m, tuple) else (m,)) if g), "")
                if not raw:
                    continue
                # Normalize import tail token (module stem or class name)
                tail = raw.replace("\\", "/").strip("./").split("/")[-1].split(".")[-1].lower()
                if tail and len(tail) >= 2 and tail not in seen_imp:
                    seen_imp.add(tail)
                    imports.append(tail)
                if len(imports) >= 30:
                    break

        return symbols, imports

    def _refresh_recent_git_files(self) -> None:
        import time

        now = time.monotonic()
        if (now - self._recent_git_ts) < 25.0:
            return
        self._recent_git_ts = now
        recent: set[str] = set()
        try:
            if not (self.root / ".git").exists():
                self._recent_git_files = recent
                return
            proc = subprocess.run(
                ["git", "status", "--porcelain"],
                cwd=str(self.root),
                capture_output=True,
                text=True,
                timeout=2.0,
            )
            if proc.returncode == 0:
                for ln in proc.stdout.splitlines():
                    if len(ln) > 3:
                        recent.add(ln[3:].strip().replace("\\", "/"))
            proc2 = subprocess.run(
                ["git", "log", "-n", "5", "--name-only", "--pretty=format:"],
                cwd=str(self.root),
                capture_output=True,
                text=True,
                timeout=2.0,
            )
            if proc2.returncode == 0:
                for ln in proc2.stdout.splitlines():
                    cleaned = ln.strip().replace("\\", "/")
                    if cleaned:
                        recent.add(cleaned)
        except Exception:
            pass
        self._recent_git_files = recent

    def _recompute_in_degree(self) -> None:
        if not self._graph_dirty:
            return
        self._graph_dirty = False
        stem_to_files: dict[str, list[str]] = {}
        symbol_to_files: dict[str, list[str]] = {}
        for rel, symbols in self._index.items():
            stem = Path(rel).stem.lower()
            if len(stem) >= 2:
                stem_to_files.setdefault(stem, []).append(rel)
            for s in symbols[:10]:
                sl = s.lower()
                if len(sl) >= 3:
                    symbol_to_files.setdefault(sl, []).append(rel)

        scores: dict[str, int] = {rel: 0 for rel in self._index}
        for src_rel, imp_tokens in self._imports.items():
            for tok in imp_tokens:
                for dst in stem_to_files.get(tok, ()):
                    if dst != src_rel:
                        scores[dst] = scores.get(dst, 0) + 2
                for dst in symbol_to_files.get(tok, ()):
                    if dst != src_rel:
                        scores[dst] = scores.get(dst, 0) + 1
        self._in_degree = scores

    def build(self) -> None:
        seen_rels: set[str] = set()
        count = 0
        changed = False
        for dirpath, dirnames, filenames in os.walk(self.root):
            dirnames[:] = sorted(d for d in dirnames if d not in IGNORED_DIRS and not d.startswith("."))
            for fname in sorted(filenames):
                if fname.startswith(".") and fname not in {".env.example", ".gitignore"}:
                    continue
                full = Path(dirpath) / fname
                try:
                    rel = full.relative_to(self.root).as_posix()
                    st = full.stat()
                except (ValueError, OSError):
                    continue
                seen_rels.add(rel)
                meta = (st.st_mtime, st.st_size)
                if self._file_meta.get(rel) != meta:
                    syms, imps = self._extract_file_info(full)
                    self._index[rel] = syms
                    self._imports[rel] = imps
                    self._file_meta[rel] = meta
                    changed = True
                count += 1
                if count >= self.max_files:
                    break
            if count >= self.max_files:
                break

        # Prune deleted files
        for stale in list(self._index.keys()):
            if stale not in seen_rels:
                self._index.pop(stale, None)
                self._imports.pop(stale, None)
                self._file_meta.pop(stale, None)
                changed = True

        if changed or not self._built:
            self._graph_dirty = True
        self._built = True

    def update_file(self, path: Path) -> None:
        if not self._built:
            self.build()
            return
        try:
            rel = path.relative_to(self.root).as_posix()
        except ValueError:
            return
        if path.exists() and path.is_file():
            try:
                st = path.stat()
                self._file_meta[rel] = (st.st_mtime, st.st_size)
            except OSError:
                pass
            syms, imps = self._extract_file_info(path)
            self._index[rel] = syms
            self._imports[rel] = imps
        else:
            self.remove_file(rel)
            return
        self._graph_dirty = True

    def remove_file(self, rel_path: str) -> None:
        norm = rel_path.replace("\\", "/").lstrip("./")
        self._index.pop(norm, None)
        self._imports.pop(norm, None)
        self._file_meta.pop(norm, None)
        self._in_degree.pop(norm, None)
        self._graph_dirty = True

    def _score_file(self, rel: str, symbols: list[str], query_terms: list[str]) -> float:
        rel_l = rel.lower()
        fname_l = Path(rel_l).name
        score = 0.0

        # 1. Import-graph centrality (heavily imported core modules rise to the top)
        score += min(self._in_degree.get(rel, 0) * 1.6, 20.0)

        # 2. Recent git activity boost
        if rel in self._recent_git_files:
            score += 9.0

        # 3. Entrypoint & manifest boost
        if fname_l in _ENTRYPOINT_NAMES:
            score += 5.5

        # 4. Rich source files slightly preferred over empty/asset files
        if symbols:
            score += min(len(symbols) * 0.25, 3.0)

        # 5. Query / prompt keyword relevance boost
        if query_terms:
            syms_l = [s.lower() for s in symbols]
            for term in query_terms:
                if term == fname_l or term == Path(rel_l).stem:
                    score += 24.0
                elif term in rel_l:
                    score += 12.0
                elif any(term == s for s in syms_l):
                    score += 16.0
                elif any(term in s for s in syms_l):
                    score += 8.0

        # Subtle preference for shallower paths when scores tie
        depth = rel.count("/")
        score -= depth * 0.15
        return score

    def render(
        self,
        query: str | None = None,
        max_chars: int = 4500,
        focus_hint: str | None = None,
    ) -> str:
        if not self._built:
            self.build()
        self._recompute_in_degree()
        self._refresh_recent_git_files()

        strict_filter = (query or "").strip().lower()
        hint_raw = (focus_hint or query or "").strip().lower()
        query_terms = [
            tok
            for tok in _QUERY_TOKEN_RE.findall(hint_raw)
            if tok not in _STOPWORDS and len(tok) >= 2
        ][:12]

        candidates: list[tuple[float, str, list[str]]] = []
        for rel, symbols in self._index.items():
            if strict_filter:
                # Strict filter when repo_map(query=...) is explicitly invoked
                if strict_filter not in rel.lower() and not any(strict_filter in s.lower() for s in symbols):
                    # Also allow multi-word token match if exact substring misses
                    if not (query_terms and any(t in rel.lower() or any(t in s.lower() for s in symbols) for t in query_terms)):
                        continue
            score = self._score_file(rel, symbols, query_terms)
            candidates.append((score, rel, symbols))

        if not candidates:
            return "(No matching files in repository map)"

        # Rank highest-relevance / most-central files first
        candidates.sort(key=lambda item: (-item[0], item[1]))

        lines: list[str] = []
        total = 0
        for _score, rel, symbols in candidates:
            sym_str = f"  [{', '.join(symbols[:12])}]" if symbols else ""
            line = f"{rel}{sym_str}"
            if total + len(line) + 1 > max_chars:
                remaining = len(candidates) - len(lines)
                lines.append(f"... ({remaining} more files; use repo_map(query=...) to narrow)")
                break
            lines.append(line)
            total += len(line) + 1
        return "\n".join(lines)
