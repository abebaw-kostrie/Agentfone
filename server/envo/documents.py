"""Universal document parsing, image vision/OCR preparation, and publication-grade PDF/DOCX/XLSX/PPTX/CSV/HTML/ZIP generation for Envo."""

from __future__ import annotations

import base64
import csv
import datetime as dt
import html as html_lib
import io
import mimetypes
import os
import platform
import re
import shutil
import subprocess
import zipfile
from pathlib import Path
from typing import Any

IMAGE_EXTENSIONS = {".png", ".jpg", ".jpeg", ".webp", ".gif", ".bmp", ".tif", ".tiff"}
CODE_EXTENSIONS = {
    ".py", ".kt", ".kts", ".java", ".js", ".jsx", ".ts", ".tsx", ".go", ".rs", ".c", ".cc", ".cpp",
    ".h", ".hpp", ".cs", ".rb", ".php", ".swift", ".dart", ".sh", ".ps1", ".bat", ".cmd", ".sql",
    ".css", ".scss", ".xml", ".json", ".yaml", ".yml", ".toml", ".ini", ".cfg",
    ".gradle", ".properties", ".dockerfile", ".makefile", ".env",
}
TEXT_EXTENSIONS = {".txt", ".md", ".markdown", ".log", ".rst", ".tex"}

# Shared palette themes for PDF, DOCX, XLSX, PPTX, and HTML reports
DOCUMENT_THEMES: dict[str, dict[str, Any]] = {
    "slate": {
        "banner_rgb": (23, 23, 26),
        "accent_rgb": (16, 163, 127),
        "header_rgb": (32, 34, 40),
        "tint_rgb": (244, 246, 248),
        "zebra_rgb": (247, 248, 250),
        "border_rgb": (215, 218, 224),
        "banner_hex": "17171A",
        "accent_hex": "10A37F",
        "header_hex": "202228",
        "tint_hex": "F4F6F8",
        "zebra_hex": "F7F8FA",
        "border_hex": "D7DAE0",
    },
    "navy": {
        "banner_rgb": (15, 28, 56),
        "accent_rgb": (37, 99, 235),
        "header_rgb": (24, 45, 84),
        "tint_rgb": (239, 246, 255),
        "zebra_rgb": (245, 248, 253),
        "border_rgb": (203, 213, 225),
        "banner_hex": "0F1C38",
        "accent_hex": "2563EB",
        "header_hex": "182D54",
        "tint_hex": "EFF6FF",
        "zebra_hex": "F5F8FD",
        "border_hex": "CBD5E1",
    },
    "emerald": {
        "banner_rgb": (11, 46, 38),
        "accent_rgb": (16, 163, 127),
        "header_rgb": (19, 78, 64),
        "tint_rgb": (236, 253, 245),
        "zebra_rgb": (243, 250, 247),
        "border_rgb": (199, 226, 216),
        "banner_hex": "0B2E26",
        "accent_hex": "10A37F",
        "header_hex": "134E40",
        "tint_hex": "ECFDF5",
        "zebra_hex": "F3FAF7",
        "border_hex": "C7E2D8",
    },
    "crimson": {
        "banner_rgb": (58, 17, 24),
        "accent_rgb": (220, 38, 38),
        "header_rgb": (92, 24, 34),
        "tint_rgb": (254, 242, 242),
        "zebra_rgb": (253, 247, 247),
        "border_rgb": (232, 206, 209),
        "banner_hex": "3A1118",
        "accent_hex": "DC2626",
        "header_hex": "5C1822",
        "tint_hex": "FEF2F2",
        "zebra_hex": "FDF7F7",
        "border_hex": "E8CED1",
    },
    "minimal": {
        "banner_rgb": (38, 38, 42),
        "accent_rgb": (82, 82, 91),
        "header_rgb": (63, 63, 70),
        "tint_rgb": (244, 244, 245),
        "zebra_rgb": (250, 250, 250),
        "border_rgb": (212, 212, 216),
        "banner_hex": "26262A",
        "accent_hex": "52525B",
        "header_hex": "3F3F46",
        "tint_hex": "F4F4F5",
        "zebra_hex": "FAFAFA",
        "border_hex": "D4D4D8",
    },
}

_CALLOUT_STYLES: dict[str, dict[str, Any]] = {
    "NOTE": {"label": "NOTE", "bar_rgb": (37, 99, 235), "bg_rgb": (239, 246, 255), "bar_hex": "2563EB", "bg_hex": "EFF6FF"},
    "TIP": {"label": "TIP", "bar_rgb": (16, 163, 127), "bg_rgb": (236, 253, 245), "bar_hex": "10A37F", "bg_hex": "ECFDF5"},
    "IMPORTANT": {"label": "IMPORTANT", "bar_rgb": (124, 58, 237), "bg_rgb": (245, 243, 255), "bar_hex": "7C3AED", "bg_hex": "F5F3FF"},
    "WARNING": {"label": "WARNING", "bar_rgb": (217, 119, 6), "bg_rgb": (255, 251, 235), "bar_hex": "D97706", "bg_hex": "FFFBEB"},
    "CAUTION": {"label": "CAUTION", "bar_rgb": (220, 38, 38), "bg_rgb": (254, 242, 242), "bar_hex": "DC2626", "bg_hex": "FEF2F2"},
}


def _get_theme(theme: str) -> dict[str, Any]:
    return DOCUMENT_THEMES.get((theme or "slate").strip().lower(), DOCUMENT_THEMES["slate"])


def classify_file_kind(path: Path | str, mime_type: str = "") -> str:
    p = Path(path)
    ext = p.suffix.lower()
    mime = (mime_type or mimetypes.guess_type(str(p))[0] or "").lower()
    if ext in IMAGE_EXTENSIONS or mime.startswith("image/"):
        return "image"
    if ext == ".pdf" or mime == "application/pdf":
        return "pdf"
    if ext == ".docx" or "wordprocessingml" in mime:
        return "docx"
    if ext in {".xlsx", ".xlsm"} or "spreadsheetml" in mime:
        return "xlsx"
    if ext == ".pptx" or "presentationml" in mime:
        return "pptx"
    if ext in {".csv", ".tsv"} or mime in {"text/csv", "text/tab-separated-values"}:
        return "csv"
    if ext in {".html", ".htm"} or mime == "text/html":
        return "html"
    if ext == ".zip" or mime in {"application/zip", "application/x-zip-compressed"}:
        return "zip"
    if ext in CODE_EXTENSIONS:
        return "code"
    if ext in TEXT_EXTENSIONS or mime.startswith("text/"):
        return "text"
    return "file"


def extract_document_text(path: Path, max_chars: int = 24000) -> str:
    """Extracts structured readable text from PDF, DOCX, XLSX, PPTX, ZIP, CSV, HTML, code, or plain text files."""
    if not path.exists():
        raise FileNotFoundError(f"File not found: {path.name}")
    if path.is_dir():
        raise IsADirectoryError(f"Path is a directory: {path.name}")

    kind = classify_file_kind(path)
    if kind == "pdf":
        return _extract_pdf_text(path, max_chars=max_chars)
    if kind == "docx":
        return _extract_docx_text(path, max_chars=max_chars)
    if kind == "xlsx":
        return _extract_xlsx_text(path, max_chars=max_chars)
    if kind == "pptx":
        return _extract_pptx_text(path, max_chars=max_chars)
    if kind == "zip":
        return _extract_zip_listing(path, max_chars=max_chars)
    if kind == "image":
        return extract_image_fallback_text(path)

    # Text / code / csv / html / unknown readable files
    raw_bytes = path.read_bytes()
    if b"\x00" in raw_bytes[:4096]:
        return (
            f"Binary file: {path.name} ({len(raw_bytes):,} bytes, "
            f"mime={mimetypes.guess_type(str(path))[0] or 'application/octet-stream'}). "
            "No plain-text preview available."
        )
    text = raw_bytes.decode("utf-8", errors="replace")
    if len(text) > max_chars:
        return text[:max_chars] + f"\n\n... [truncated at {max_chars:,} chars of {len(text):,} total]"
    return text


def _extract_pdf_text(path: Path, max_chars: int = 24000) -> str:
    try:
        from pypdf import PdfReader
    except ImportError:
        return (
            f"PDF file '{path.name}' ({path.stat().st_size:,} bytes), but 'pypdf' is not installed on the server. "
            "Run pip install pypdf or re-run install_24_7_windows.ps1."
        )

    reader = PdfReader(str(path))
    total_pages = len(reader.pages)
    chunks: list[str] = [f"PDF Document: {path.name} ({total_pages} page(s))"]
    used = len(chunks[0])
    for idx, page in enumerate(reader.pages, start=1):
        try:
            page_text = (page.extract_text() or "").strip()
        except Exception as exc:
            page_text = f"(Error extracting page {idx}: {exc})"
        section = f"\n--- Page {idx}/{total_pages} ---\n{page_text or '(no selectable text on this page)'}"
        if used + len(section) > max_chars:
            remaining = max(0, max_chars - used)
            if remaining > 120:
                chunks.append(section[:remaining])
            chunks.append(f"\n... [truncated at page {idx}/{total_pages}]")
            break
        chunks.append(section)
        used += len(section)
    return "\n".join(chunks)


def _extract_docx_text(path: Path, max_chars: int = 24000) -> str:
    try:
        from docx import Document
    except ImportError:
        return (
            f"DOCX file '{path.name}' ({path.stat().st_size:,} bytes), but 'python-docx' is not installed on the server. "
            "Run pip install python-docx or re-run install_24_7_windows.ps1."
        )

    doc = Document(str(path))
    parts: list[str] = [f"Word Document: {path.name}"]
    for para in doc.paragraphs:
        txt = para.text.strip()
        if not txt:
            continue
        style_name = (para.style.name or "").lower() if para.style else ""
        if "heading 1" in style_name:
            parts.append(f"# {txt}")
        elif "heading 2" in style_name:
            parts.append(f"## {txt}")
        elif "heading 3" in style_name:
            parts.append(f"### {txt}")
        else:
            parts.append(txt)

    for t_idx, table in enumerate(doc.tables, start=1):
        rows_md: list[str] = []
        for r_idx, row in enumerate(table.rows):
            cells = [c.text.replace("\n", " ").strip() for c in row.cells]
            rows_md.append("| " + " | ".join(cells) + " |")
            if r_idx == 0:
                rows_md.append("| " + " | ".join(["---"] * len(cells)) + " |")
        if rows_md:
            parts.append(f"\n[Table {t_idx}]\n" + "\n".join(rows_md))

    joined = "\n\n".join(parts)
    if len(joined) > max_chars:
        return joined[:max_chars] + f"\n\n... [truncated at {max_chars:,} chars]"
    return joined


def _extract_xlsx_text(path: Path, max_chars: int = 24000) -> str:
    try:
        from openpyxl import load_workbook
    except ImportError:
        return (
            f"Excel file '{path.name}' ({path.stat().st_size:,} bytes), but 'openpyxl' is not installed on the server. "
            "Run pip install openpyxl or re-run install_24_7_windows.ps1."
        )

    wb = load_workbook(filename=str(path), read_only=True, data_only=True)
    parts: list[str] = [f"Excel Workbook: {path.name} ({len(wb.sheetnames)} sheet(s): {', '.join(wb.sheetnames)})"]
    used = len(parts[0])
    try:
        for name in wb.sheetnames:
            ws = wb[name]
            sheet_lines: list[str] = [f"\n## Sheet: {name}"]
            row_count = 0
            for row in ws.iter_rows(values_only=True):
                if all(v is None or str(v).strip() == "" for v in row):
                    continue
                vals = ["" if v is None else str(v).replace("\n", " ").strip() for v in row]
                sheet_lines.append("| " + " | ".join(vals) + " |")
                if row_count == 0:
                    sheet_lines.append("| " + " | ".join(["---"] * len(vals)) + " |")
                row_count += 1
                if row_count >= 200:
                    sheet_lines.append("... [sheet truncated at 200 rows]")
                    break
            section = "\n".join(sheet_lines)
            if used + len(section) > max_chars:
                remaining = max(0, max_chars - used)
                if remaining > 120:
                    parts.append(section[:remaining])
                parts.append(f"\n... [truncated at sheet '{name}']")
                break
            parts.append(section)
            used += len(section)
    finally:
        wb.close()
    return "\n".join(parts)


def _extract_pptx_text(path: Path, max_chars: int = 24000) -> str:
    try:
        from pptx import Presentation
    except ImportError:
        return (
            f"PowerPoint file '{path.name}' ({path.stat().st_size:,} bytes), but 'python-pptx' is not installed on the server. "
            "Run pip install python-pptx or re-run install_24_7_windows.ps1."
        )

    prs = Presentation(str(path))
    parts: list[str] = [f"PowerPoint Presentation: {path.name} ({len(prs.slides)} slide(s))"]
    used = len(parts[0])
    for idx, slide in enumerate(prs.slides, start=1):
        lines: list[str] = [f"\n--- Slide {idx}/{len(prs.slides)} ---"]
        for shape in slide.shapes:
            if getattr(shape, "has_text_frame", False) and shape.text_frame:
                txt = shape.text_frame.text.strip()
                if txt:
                    lines.append(txt)
            if getattr(shape, "has_table", False) and shape.table:
                for r_idx, row in enumerate(shape.table.rows):
                    cells = [c.text.replace("\n", " ").strip() for c in row.cells]
                    lines.append("| " + " | ".join(cells) + " |")
                    if r_idx == 0:
                        lines.append("| " + " | ".join(["---"] * len(cells)) + " |")
        if slide.has_notes_slide and slide.notes_slide and slide.notes_slide.notes_text_frame:
            notes = slide.notes_slide.notes_text_frame.text.strip()
            if notes:
                lines.append(f"[Speaker Notes]: {notes}")
        section = "\n".join(lines)
        if used + len(section) > max_chars:
            remaining = max(0, max_chars - used)
            if remaining > 120:
                parts.append(section[:remaining])
            parts.append(f"\n... [truncated at slide {idx}]")
            break
        parts.append(section)
        used += len(section)
    return "\n".join(parts)


def _extract_zip_listing(path: Path, max_chars: int = 24000) -> str:
    try:
        with zipfile.ZipFile(path, "r") as zf:
            infos = zf.infolist()
            lines = [f"ZIP Archive: {path.name} ({len(infos)} entries, {path.stat().st_size:,} bytes)"]
            for info in infos[:300]:
                lines.append(f"- {info.filename} ({info.file_size:,} bytes)")
            if len(infos) > 300:
                lines.append(f"... and {len(infos) - 300} more entries")
            out = "\n".join(lines)
            return out[:max_chars]
    except Exception as exc:
        return f"ZIP Archive '{path.name}' could not be read: {exc}"


def prepare_image_for_vision(path: Path, max_dim: int = 1600) -> tuple[str, str, dict[str, Any]]:
    """Resizes and base64-encodes an image for OpenAI-compatible vision APIs. Returns (data_url, mime, meta)."""
    size_bytes = path.stat().st_size
    meta: dict[str, Any] = {"filename": path.name, "size_bytes": size_bytes}

    try:
        from PIL import Image, ImageOps

        with Image.open(path) as img:
            img = ImageOps.exif_transpose(img)
            orig_w, orig_h = img.size
            meta["width"] = orig_w
            meta["height"] = orig_h
            meta["format"] = img.format or path.suffix.lstrip(".").upper()
            meta["mode"] = img.mode

            if max(orig_w, orig_h) > max_dim:
                img.thumbnail((max_dim, max_dim), Image.Resampling.LANCZOS)
                meta["resized_to"] = f"{img.size[0]}x{img.size[1]}"

            buf = io.BytesIO()
            if img.mode in ("RGBA", "LA", "P"):
                bg = Image.new("RGB", img.size, (255, 255, 255))
                rgba = img.convert("RGBA")
                bg.paste(rgba, mask=rgba.split()[-1])
                bg.save(buf, format="JPEG", quality=84, optimize=True)
            else:
                img.convert("RGB").save(buf, format="JPEG", quality=84, optimize=True)
            encoded = base64.b64encode(buf.getvalue()).decode("ascii")
            return f"data:image/jpeg;base64,{encoded}", "image/jpeg", meta
    except Exception:
        mime = mimetypes.guess_type(str(path))[0] or "image/jpeg"
        encoded = base64.b64encode(path.read_bytes()).decode("ascii")
        return f"data:{mime};base64,{encoded}", mime, meta


def _try_windows_ocr(path: Path) -> str:
    """Best-effort native Windows 10/11/Server WinRT OCR fallback with zero extra installers."""
    if platform.system() != "Windows":
        return ""
    ps_exe = shutil.which("powershell.exe") or shutil.which("powershell")
    if not ps_exe:
        return ""
    resolved = str(path.resolve()).replace("'", "''")
    script = (
        "$ErrorActionPreference='Stop';"
        "Add-Type -AssemblyName System.Runtime.WindowsRuntime;"
        "$asTaskGeneric = ([System.WindowsRuntimeSystemExtensions].GetMethods() | "
        "Where-Object { $_.Name -eq 'AsTask' -and $_.GetParameters().Count -eq 1 -and "
        "$_.GetParameters()[0].ParameterType.Name -eq 'IAsyncOperation`1' })[0];"
        "function Await($op, $resType) { "
        "$t = $asTaskGeneric.MakeGenericMethod($resType).Invoke($null, @($op)); "
        "$t.Wait(8000) | Out-Null; return $t.Result };"
        "[Windows.Storage.StorageFile,Windows.Storage,ContentType=WindowsRuntime] | Out-Null;"
        "[Windows.Graphics.Imaging.BitmapDecoder,Windows.Graphics.Imaging,ContentType=WindowsRuntime] | Out-Null;"
        "[Windows.Media.Ocr.OcrEngine,Windows.Media.Ocr,ContentType=WindowsRuntime] | Out-Null;"
        f"$file = Await ([Windows.Storage.StorageFile]::GetFileFromPathAsync('{resolved}')) ([Windows.Storage.StorageFile]);"
        "$stream = Await ($file.OpenAsync([Windows.Storage.FileAccessMode]::Read)) ([Windows.Storage.Streams.IRandomAccessStream]);"
        "$decoder = Await ([Windows.Graphics.Imaging.BitmapDecoder]::CreateAsync($stream)) ([Windows.Graphics.Imaging.BitmapDecoder]);"
        "$bitmap = Await ($decoder.GetSoftwareBitmapAsync()) ([Windows.Graphics.Imaging.SoftwareBitmap]);"
        "$ocr = [Windows.Media.Ocr.OcrEngine]::TryCreateFromUserProfileLanguages();"
        "if ($ocr) { $res = Await ($ocr.RecognizeAsync($bitmap)) ([Windows.Media.Ocr.OcrResult]); Write-Output $res.Text }"
    )
    try:
        proc = subprocess.run(
            [ps_exe, "-NoProfile", "-NonInteractive", "-Command", script],
            capture_output=True,
            text=True,
            timeout=10,
            check=False,
        )
        if proc.returncode == 0:
            return proc.stdout.strip()
    except Exception:
        return ""
    return ""


def _try_pytesseract_ocr(path: Path) -> str:
    try:
        import pytesseract
        from PIL import Image

        with Image.open(path) as img:
            return (pytesseract.image_to_string(img) or "").strip()
    except Exception:
        return ""


def extract_image_fallback_text(path: Path) -> str:
    """Produces rich image metadata + OCR text fallback when a model does not accept native vision blocks."""
    lines: list[str] = [f"Image File: {path.name} ({path.stat().st_size:,} bytes)"]
    try:
        from PIL import Image, ImageOps

        with Image.open(path) as img:
            img = ImageOps.exif_transpose(img)
            lines.append(f"Dimensions: {img.size[0]}x{img.size[1]} px | Format: {img.format or path.suffix} | Mode: {img.mode}")
    except Exception:
        lines.append(f"MIME: {mimetypes.guess_type(str(path))[0] or 'image/*'}")

    ocr_text = _try_pytesseract_ocr(path)
    if not ocr_text:
        ocr_text = _try_windows_ocr(path)

    if ocr_text:
        trimmed = ocr_text[:8000]
        lines.append(f"Extracted OCR Text:\n{trimmed}")
    else:
        lines.append("OCR Text: (none detected or OCR engine unavailable on host)")
    return "\n".join(lines)


# ---------------------------------------------------------------------------
# Shared Markdown Block Parser & Helpers
# ---------------------------------------------------------------------------

_UNICODE_REPLACEMENTS = {
    "\u2014": "--",
    "\u2013": "-",
    "\u2018": "'",
    "\u2019": "'",
    "\u201c": '"',
    "\u201d": '"',
    "\u2022": "*",
    "\u2026": "...",
    "\u00a0": " ",
    "\u2192": "->",
    "\u2190": "<-",
    "\u2194": "<->",
    "\u2713": "[ok]",
    "\u2714": "[ok]",
    "\u2717": "[x]",
    "\u2718": "[x]",
    "\u2264": "<=",
    "\u2265": ">=",
    "\u2260": "!=",
    "\u00d7": "x",
    "\u25cf": "*",
    "\u25aa": "-",
}


def _sanitize_pdf_text(text: str) -> str:
    out = text
    for src, dst in _UNICODE_REPLACEMENTS.items():
        out = out.replace(src, dst)
    return out.encode("latin-1", errors="replace").decode("latin-1")


def _strip_inline_md(text: str) -> str:
    out = re.sub(r"\*\*(.+?)\*\*", r"\1", text)
    out = re.sub(r"__(.+?)__", r"\1", out)
    out = re.sub(r"`([^`]+)`", r"\1", out)
    out = re.sub(r"\[([^\]]+)\]\(([^)]+)\)", r"\1 (\2)", out)
    return out


def _resolve_local_image(src: str, base_dir: Path | None) -> Path | None:
    if not src or src.startswith(("http://", "https://", "data:")):
        return None
    raw = Path(src)
    candidate = raw if raw.is_absolute() else ((base_dir / raw) if base_dir else raw)
    try:
        resolved = candidate.resolve()
        if base_dir is not None:
            resolved.relative_to(base_dir.resolve())
        if resolved.is_file() and resolved.suffix.lower() in IMAGE_EXTENSIONS:
            return resolved
    except Exception:
        return None
    return None


def _parse_markdown_blocks(markdown_body: str) -> list[dict[str, Any]]:
    """Deterministic Markdown block parser supporting headings, callouts, images, tables, lists, quotes, and code."""
    blocks: list[dict[str, Any]] = []
    lines = markdown_body.replace("\r\n", "\n").split("\n")
    i = 0
    n = len(lines)

    while i < n:
        line = lines[i]
        stripped = line.strip()

        if not stripped:
            i += 1
            continue

        # Fenced code block
        if stripped.startswith("```"):
            lang = stripped[3:].strip()
            code_lines: list[str] = []
            i += 1
            while i < n and not lines[i].strip().startswith("```"):
                code_lines.append(lines[i])
                i += 1
            if i < n:
                i += 1
            blocks.append({"type": "code", "lang": lang, "content": "\n".join(code_lines)})
            continue

        # Horizontal rule
        if re.match(r"^(?:---+|\*\*\*+|___+)$", stripped):
            blocks.append({"type": "hr"})
            i += 1
            continue

        # Standalone image ![alt](src)
        img_m = re.match(r"^!\[([^\]]*)\]\(([^)]+)\)$", stripped)
        if img_m:
            blocks.append({"type": "image", "alt": img_m.group(1).strip(), "src": img_m.group(2).strip()})
            i += 1
            continue

        # Headings
        hm = re.match(r"^(#{1,4})\s+(.+)$", stripped)
        if hm:
            blocks.append({"type": "heading", "level": len(hm.group(1)), "text": hm.group(2).strip()})
            i += 1
            continue

        # Markdown table
        if stripped.startswith("|") and i + 1 < n and re.match(r"^\|[\s:\-|]+\|$", lines[i + 1].strip()):
            table_rows: list[list[str]] = []
            header = [c.strip() for c in stripped.strip("|").split("|")]
            table_rows.append(header)
            i += 2  # skip separator row
            while i < n and lines[i].strip().startswith("|"):
                row = [c.strip() for c in lines[i].strip().strip("|").split("|")]
                table_rows.append(row)
                i += 1
            blocks.append({"type": "table", "rows": table_rows})
            continue

        # Bullet list
        if re.match(r"^[-*+]\s+", stripped):
            items: list[str] = []
            while i < n and re.match(r"^\s*[-*+]\s+", lines[i]):
                items.append(re.sub(r"^\s*[-*+]\s+", "", lines[i]).strip())
                i += 1
            blocks.append({"type": "bullet_list", "items": items})
            continue

        # Numbered list
        if re.match(r"^\d+[.)]\s+", stripped):
            items = []
            while i < n and re.match(r"^\s*\d+[.)]\s+", lines[i]):
                items.append(re.sub(r"^\s*\d+[.)]\s+", "", lines[i]).strip())
                i += 1
            blocks.append({"type": "numbered_list", "items": items})
            continue

        # Blockquote / Callout (> [!NOTE] / > [!TIP] / > [!WARNING] / > [!IMPORTANT] / > [!CAUTION])
        if stripped.startswith(">"):
            quote_lines: list[str] = []
            while i < n and lines[i].strip().startswith(">"):
                quote_lines.append(lines[i].strip().lstrip(">").strip())
                i += 1
            callout_kind: str | None = None
            if quote_lines:
                cm = re.match(r"^\[!(NOTE|TIP|WARNING|IMPORTANT|CAUTION)\]\s*(.*)$", quote_lines[0], re.I)
                if cm:
                    callout_kind = cm.group(1).upper()
                    remainder = cm.group(2).strip()
                    quote_lines = ([remainder] if remainder else []) + quote_lines[1:]
            if callout_kind:
                blocks.append({"type": "callout", "kind": callout_kind, "text": " ".join(q for q in quote_lines if q)})
            else:
                blocks.append({"type": "quote", "text": " ".join(q for q in quote_lines if q)})
            continue

        # Paragraph
        para_lines: list[str] = [stripped]
        i += 1
        while i < n:
            nxt = lines[i].strip()
            if (
                not nxt
                or nxt.startswith("#")
                or nxt.startswith("```")
                or nxt.startswith(">")
                or nxt.startswith("|")
                or re.match(r"^!\[[^\]]*\]\([^)]+\)$", nxt)
                or re.match(r"^[-*+]\s+", nxt)
                or re.match(r"^\d+[.)]\s+", nxt)
                or re.match(r"^(?:---+|\*\*\*+|___+)$", nxt)
            ):
                break
            para_lines.append(nxt)
            i += 1
        blocks.append({"type": "paragraph", "text": " ".join(para_lines)})

    return blocks


# ---------------------------------------------------------------------------
# Advanced Styled PDF Generation (fpdf2)
# ---------------------------------------------------------------------------

def _wrap_pdf_lines(pdf: Any, text: str, max_width: float) -> list[str]:
    """Word-wraps sanitized text accurately to fit inside a PDF cell width."""
    safe = _sanitize_pdf_text(text)
    if not safe:
        return [""]
    lines: list[str] = []
    for raw_para in safe.split("\n"):
        words = raw_para.split(" ")
        current = ""
        for word in words:
            if not current:
                candidate = word
            else:
                candidate = f"{current} {word}"
            if pdf.get_string_width(candidate) <= max_width:
                current = candidate
            else:
                if current:
                    lines.append(current)
                # Break oversized single token if wider than cell
                if pdf.get_string_width(word) > max_width:
                    chunk = ""
                    for ch in word:
                        if pdf.get_string_width(chunk + ch) <= max_width:
                            chunk += ch
                        else:
                            if chunk:
                                lines.append(chunk)
                            chunk = ch
                    current = chunk
                else:
                    current = word
        lines.append(current)
    return lines or [""]


def create_styled_pdf(
    output_path: Path,
    *,
    title: str,
    markdown_body: str,
    subtitle: str = "",
    author: str = "",
    theme: str = "slate",
    base_dir: Path | None = None,
) -> dict[str, Any]:
    """Renders structured Markdown into a publication-grade PDF with themes, callouts, images, and multi-line wrapped tables."""
    try:
        from fpdf import FPDF
    except ImportError as exc:
        raise RuntimeError(
            "fpdf2 is not installed on the server. Install it with 'pip install fpdf2' or re-run install_24_7_windows.ps1."
        ) from exc

    if output_path.suffix.lower() != ".pdf":
        output_path = output_path.with_suffix(".pdf")
    output_path.parent.mkdir(parents=True, exist_ok=True)

    palette = _get_theme(theme)
    safe_title = _sanitize_pdf_text(title.strip() or "Envo Report")
    safe_subtitle = _sanitize_pdf_text(subtitle.strip())
    safe_author = _sanitize_pdf_text(author.strip())
    stamp = dt.datetime.now().strftime("%Y-%m-%d %H:%M")

    class EnvoPDF(FPDF):
        def header(self) -> None:
            if self.page_no() > 1:
                self.set_font("Helvetica", "B", 8.5)
                self.set_text_color(115, 118, 128)
                self.cell(0, 6, safe_title[:90], align="L")
                self.set_font("Helvetica", "", 8.5)
                self.cell(0, 6, "Envo", align="R", new_x="LMARGIN", new_y="NEXT")
                self.set_draw_color(*palette["border_rgb"])
                self.line(self.l_margin, self.get_y() + 1, self.w - self.r_margin, self.get_y() + 1)
                self.ln(4)

        def footer(self) -> None:
            self.set_y(-14)
            self.set_draw_color(*palette["border_rgb"])
            self.line(self.l_margin, self.get_y(), self.w - self.r_margin, self.get_y())
            self.ln(2)
            self.set_font("Helvetica", "", 8)
            self.set_text_color(120, 124, 134)
            meta_left = f"{safe_author}  |  {stamp}" if safe_author else f"Generated by Envo  |  {stamp}"
            self.cell(0, 6, meta_left, align="L")
            self.cell(0, 6, f"Page {self.page_no()} of {{nb}}", align="R")

    pdf = EnvoPDF(orientation="P", unit="mm", format="A4")
    pdf.alias_nb_pages()
    pdf.set_auto_page_break(auto=True, margin=18)
    pdf.set_margins(16, 16, 16)
    pdf.add_page()

    usable_w = pdf.w - pdf.l_margin - pdf.r_margin

    # Executive Cover Header Banner
    pdf.set_font("Helvetica", "B", 17)
    title_lines = _wrap_pdf_lines(pdf, safe_title, usable_w - 14)
    pdf.set_font("Helvetica", "", 9.5)
    sub_lines = _wrap_pdf_lines(pdf, safe_subtitle, usable_w - 14) if safe_subtitle else []
    banner_h = 10 + len(title_lines) * 7.2 + (len(sub_lines) * 4.8 + 2 if sub_lines else 0) + (5 if safe_author else 0)
    start_y = pdf.get_y()

    pdf.set_fill_color(*palette["banner_rgb"])
    pdf.rect(pdf.l_margin, start_y, usable_w, banner_h, style="F")
    # Accent left strip
    pdf.set_fill_color(*palette["accent_rgb"])
    pdf.rect(pdf.l_margin, start_y, 2.2, banner_h, style="F")

    pdf.set_xy(pdf.l_margin + 7, start_y + 4.5)
    pdf.set_text_color(248, 250, 252)
    pdf.set_font("Helvetica", "B", 17)
    for tl in title_lines:
        pdf.set_x(pdf.l_margin + 7)
        pdf.cell(usable_w - 14, 7.2, tl, new_x="LMARGIN", new_y="NEXT")

    if sub_lines:
        pdf.ln(1)
        pdf.set_font("Helvetica", "", 9.5)
        pdf.set_text_color(205, 212, 224)
        for sl in sub_lines:
            pdf.set_x(pdf.l_margin + 7)
            pdf.cell(usable_w - 14, 4.8, sl, new_x="LMARGIN", new_y="NEXT")

    if safe_author:
        pdf.ln(1.2)
        pdf.set_x(pdf.l_margin + 7)
        pdf.set_font("Helvetica", "B", 8.2)
        pdf.set_text_color(170, 180, 195)
        pdf.cell(usable_w - 14, 4.2, f"{safe_author}  |  {stamp}", new_x="LMARGIN", new_y="NEXT")

    pdf.set_y(start_y + banner_h + 6)

    def _draw_table_row(cells: list[str], col_widths: list[float], is_header: bool, row_idx: int) -> None:
        line_h = 4.6
        pad_x = 2.0
        pad_y = 1.8
        if is_header:
            pdf.set_font("Helvetica", "B", 8.8)
            pdf.set_fill_color(*palette["header_rgb"])
            pdf.set_text_color(248, 250, 252)
        else:
            pdf.set_font("Helvetica", "", 8.6)
            if row_idx % 2 == 0:
                pdf.set_fill_color(*palette["zebra_rgb"])
            else:
                pdf.set_fill_color(255, 255, 255)
            pdf.set_text_color(38, 41, 48)

        wrapped_cols: list[list[str]] = []
        max_lines = 1
        for c_idx, cell_text in enumerate(cells):
            clean = _strip_inline_md(cell_text)
            w_lines = _wrap_pdf_lines(pdf, clean, max(8.0, col_widths[c_idx] - pad_x * 2))
            wrapped_cols.append(w_lines)
            if len(w_lines) > max_lines:
                max_lines = len(w_lines)

        row_h = max(6.8, max_lines * line_h + pad_y * 2)
        if pdf.get_y() + row_h > pdf.h - pdf.b_margin:
            pdf.add_page()
            # Re-apply styling after page header
            if is_header:
                pdf.set_font("Helvetica", "B", 8.8)
                pdf.set_fill_color(*palette["header_rgb"])
                pdf.set_text_color(248, 250, 252)
            else:
                pdf.set_font("Helvetica", "", 8.6)
                if row_idx % 2 == 0:
                    pdf.set_fill_color(*palette["zebra_rgb"])
                else:
                    pdf.set_fill_color(255, 255, 255)
                pdf.set_text_color(38, 41, 48)

        x_cur = pdf.l_margin
        y_top = pdf.get_y()
        pdf.set_draw_color(*palette["border_rgb"])
        for c_idx, w_lines in enumerate(wrapped_cols):
            cw = col_widths[c_idx]
            pdf.rect(x_cur, y_top, cw, row_h, style="DF")
            for l_idx, txt_line in enumerate(w_lines):
                pdf.set_xy(x_cur + pad_x, y_top + pad_y + l_idx * line_h)
                pdf.cell(cw - pad_x * 2, line_h, txt_line)
            x_cur += cw
        pdf.set_xy(pdf.l_margin, y_top + row_h)

    blocks = _parse_markdown_blocks(markdown_body)
    for blk in blocks:
        btype = blk["type"]
        if btype == "heading":
            lvl = blk["level"]
            sizes = {1: 14, 2: 12, 3: 10.5, 4: 9.8}
            if pdf.get_y() > pdf.h - pdf.b_margin - 18:
                pdf.add_page()
            pdf.ln(3.5 if lvl <= 2 else 2)
            pdf.set_text_color(*(palette["banner_rgb"] if lvl <= 2 else (36, 40, 48)))
            pdf.set_font("Helvetica", "B", sizes.get(lvl, 10))
            pdf.multi_cell(usable_w, 6.2, _sanitize_pdf_text(_strip_inline_md(blk["text"])))
            if lvl == 1:
                pdf.set_draw_color(*palette["accent_rgb"])
                pdf.set_line_width(0.55)
                pdf.line(pdf.l_margin, pdf.get_y() + 1, pdf.l_margin + 36, pdf.get_y() + 1)
                pdf.set_draw_color(*palette["border_rgb"])
                pdf.set_line_width(0.2)
                pdf.line(pdf.l_margin + 36, pdf.get_y() + 1, pdf.w - pdf.r_margin, pdf.get_y() + 1)
                pdf.ln(3)
            else:
                pdf.ln(1.2)

        elif btype == "hr":
            pdf.ln(2)
            pdf.set_draw_color(*palette["border_rgb"])
            pdf.line(pdf.l_margin, pdf.get_y(), pdf.w - pdf.r_margin, pdf.get_y())
            pdf.ln(4)

        elif btype == "paragraph":
            pdf.set_text_color(40, 43, 50)
            pdf.set_font("Helvetica", "", 10)
            pdf.multi_cell(usable_w, 5.4, _sanitize_pdf_text(_strip_inline_md(blk["text"])))
            pdf.ln(2.2)

        elif btype == "callout":
            style = _CALLOUT_STYLES.get(blk.get("kind", "NOTE"), _CALLOUT_STYLES["NOTE"])
            body_text = _strip_inline_md(blk.get("text", ""))
            pdf.set_font("Helvetica", "", 9.5)
            wrapped = _wrap_pdf_lines(pdf, body_text, usable_w - 10)
            box_h = 8.5 + len(wrapped) * 5.0 + 2.5
            if pdf.get_y() + box_h > pdf.h - pdf.b_margin:
                pdf.add_page()
            y0 = pdf.get_y()
            pdf.set_fill_color(*style["bg_rgb"])
            pdf.rect(pdf.l_margin, y0, usable_w, box_h, style="F")
            pdf.set_fill_color(*style["bar_rgb"])
            pdf.rect(pdf.l_margin, y0, 1.8, box_h, style="F")
            pdf.set_xy(pdf.l_margin + 5, y0 + 2.2)
            pdf.set_font("Helvetica", "B", 8.5)
            pdf.set_text_color(*style["bar_rgb"])
            pdf.cell(usable_w - 8, 4.8, style["label"], new_x="LMARGIN", new_y="NEXT")
            pdf.set_font("Helvetica", "", 9.4)
            pdf.set_text_color(45, 50, 60)
            for wl in wrapped:
                pdf.set_x(pdf.l_margin + 5)
                pdf.cell(usable_w - 8, 5.0, wl, new_x="LMARGIN", new_y="NEXT")
            pdf.set_y(y0 + box_h + 3)

        elif btype == "quote":
            pdf.set_fill_color(*palette["tint_rgb"])
            pdf.set_text_color(55, 58, 66)
            pdf.set_font("Helvetica", "I", 9.6)
            y0 = pdf.get_y()
            pdf.set_x(pdf.l_margin + 3.5)
            pdf.multi_cell(usable_w - 3.5, 5.3, _sanitize_pdf_text(_strip_inline_md(blk["text"])), fill=True)
            y1 = pdf.get_y()
            pdf.set_fill_color(*palette["accent_rgb"])
            pdf.rect(pdf.l_margin, y0, 1.4, max(5.0, y1 - y0), style="F")
            pdf.ln(2.6)

        elif btype == "bullet_list":
            pdf.set_text_color(40, 43, 50)
            pdf.set_font("Helvetica", "", 9.8)
            for item in blk["items"]:
                pdf.set_x(pdf.l_margin + 3.5)
                pdf.multi_cell(usable_w - 3.5, 5.2, _sanitize_pdf_text(f"*  {_strip_inline_md(item)}"))
                pdf.ln(0.8)
            pdf.ln(1.8)

        elif btype == "numbered_list":
            pdf.set_text_color(40, 43, 50)
            pdf.set_font("Helvetica", "", 9.8)
            for idx, item in enumerate(blk["items"], start=1):
                pdf.set_x(pdf.l_margin + 3.5)
                pdf.multi_cell(usable_w - 3.5, 5.2, _sanitize_pdf_text(f"{idx}.  {_strip_inline_md(item)}"))
                pdf.ln(0.8)
            pdf.ln(1.8)

        elif btype == "code":
            lang = _sanitize_pdf_text(str(blk.get("lang") or "code").upper())
            pdf.set_fill_color(*palette["header_rgb"])
            pdf.set_text_color(230, 234, 240)
            pdf.set_font("Courier", "B", 7.8)
            pdf.cell(usable_w, 5.2, f"  {lang}", fill=True, new_x="LMARGIN", new_y="NEXT")
            pdf.set_fill_color(246, 247, 250)
            pdf.set_draw_color(*palette["border_rgb"])
            pdf.set_text_color(28, 32, 38)
            pdf.set_font("Courier", "", 8.3)
            code_txt = _sanitize_pdf_text(blk["content"] or " ")
            pdf.multi_cell(usable_w, 4.3, code_txt, border=1, fill=True)
            pdf.ln(3)

        elif btype == "image":
            img_path = _resolve_local_image(blk.get("src", ""), base_dir)
            if img_path is not None:
                try:
                    img_w = min(usable_w * 0.88, 155.0)
                    if pdf.get_y() > pdf.h - pdf.b_margin - 65:
                        pdf.add_page()
                    x_pos = pdf.l_margin + (usable_w - img_w) / 2
                    pdf.image(str(img_path), x=x_pos, w=img_w)
                    if blk.get("alt"):
                        pdf.ln(1.5)
                        pdf.set_font("Helvetica", "I", 8.5)
                        pdf.set_text_color(100, 106, 118)
                        pdf.multi_cell(usable_w, 4.5, _sanitize_pdf_text(blk["alt"]), align="C")
                    pdf.ln(3)
                except Exception:
                    pass

        elif btype == "table":
            rows = blk["rows"]
            if not rows:
                continue
            col_count = max(1, max(len(r) for r in rows))
            # Smart column widths proportional to average content length (bounded)
            col_scores = [8.0] * col_count
            for row in rows[:25]:
                for c_idx in range(min(col_count, len(row))):
                    col_scores[c_idx] = max(col_scores[c_idx], min(42.0, float(len(_strip_inline_md(row[c_idx])))))
            total_score = sum(col_scores) or float(col_count)
            col_widths = [max(18.0, usable_w * (s / total_score)) for s in col_scores]
            scale = usable_w / sum(col_widths)
            col_widths = [w * scale for w in col_widths]

            header_row = rows[0] + [""] * (col_count - len(rows[0]))
            _draw_table_row(header_row[:col_count], col_widths, is_header=True, row_idx=0)
            for r_idx, row in enumerate(rows[1:], start=1):
                padded = row + [""] * (col_count - len(row))
                prev_page = pdf.page_no()
                _draw_table_row(padded[:col_count], col_widths, is_header=False, row_idx=r_idx)
                if pdf.page_no() > prev_page and r_idx < len(rows) - 1:
                    # Page broke during this row; subsequent rows are cleanly on new page
                    pass
            pdf.ln(3.5)

    pdf.output(str(output_path))
    return {
        "filename": output_path.name,
        "mime_type": "application/pdf",
        "size_bytes": output_path.stat().st_size,
        "title": title.strip() or output_path.stem,
        "pages": pdf.page_no(),
    }


# ---------------------------------------------------------------------------
# Advanced Styled DOCX Generation (python-docx)
# ---------------------------------------------------------------------------

def _add_inline_runs_docx(paragraph: Any, text: str) -> None:
    """Adds runs supporting **bold**, *italic*, and `code` inline syntax to a python-docx paragraph."""
    from docx.shared import Pt, RGBColor

    token_re = re.compile(r"(\*\*[^*]+\*\*|`[^`]+`|\*[^*]+\*)")
    pos = 0
    for m in token_re.finditer(text):
        if m.start() > pos:
            paragraph.add_run(text[pos : m.start()])
        tok = m.group(0)
        if tok.startswith("**") and tok.endswith("**"):
            run = paragraph.add_run(tok[2:-2])
            run.bold = True
        elif tok.startswith("`") and tok.endswith("`"):
            run = paragraph.add_run(tok[1:-1])
            run.font.name = "Consolas"
            run.font.size = Pt(9.5)
            run.font.color.rgb = RGBColor(0x1F, 0x29, 0x37)
        elif tok.startswith("*") and tok.endswith("*"):
            run = paragraph.add_run(tok[1:-1])
            run.italic = True
        pos = m.end()
    if pos < len(text):
        paragraph.add_run(text[pos:])


def _set_cell_margins_docx(cell: Any, top: int = 90, bottom: int = 90, left: int = 130, right: int = 130) -> None:
    from docx.oxml import OxmlElement
    from docx.oxml.ns import qn

    tc_pr = cell._tc.get_or_add_tcPr()
    tc_mar = OxmlElement("w:tcMar")
    for side, val in (("top", top), ("bottom", bottom), ("left", left), ("right", right)):
        node = OxmlElement(f"w:{side}")
        node.set(qn("w:w"), str(val))
        node.set(qn("w:type"), "dxa")
        tc_mar.append(node)
    tc_pr.append(tc_mar)


def _append_docx_field(paragraph: Any, field_name: str) -> None:
    from docx.oxml import OxmlElement
    from docx.oxml.ns import qn

    run = paragraph.add_run()
    fld_begin = OxmlElement("w:fldChar")
    fld_begin.set(qn("w:fldCharType"), "begin")
    instr = OxmlElement("w:instrText")
    instr.set(qn("xml:space"), "preserve")
    instr.text = f" {field_name} "
    fld_end = OxmlElement("w:fldChar")
    fld_end.set(qn("w:fldCharType"), "end")
    run._r.append(fld_begin)
    run._r.append(instr)
    run._r.append(fld_end)


def create_styled_docx(
    output_path: Path,
    *,
    title: str,
    markdown_body: str,
    subtitle: str = "",
    author: str = "",
    theme: str = "slate",
    base_dir: Path | None = None,
) -> dict[str, Any]:
    """Renders structured Markdown into a publication-ready Word (.docx) document with theme banner, callouts, images, and page numbering."""
    try:
        from docx import Document
        from docx.enum.text import WD_ALIGN_PARAGRAPH
        from docx.oxml import OxmlElement, parse_xml
        from docx.oxml.ns import nsdecls, qn
        from docx.shared import Inches, Pt, RGBColor
    except ImportError as exc:
        raise RuntimeError(
            "python-docx is not installed on the server. Install it with 'pip install python-docx' or re-run install_24_7_windows.ps1."
        ) from exc

    if output_path.suffix.lower() != ".docx":
        output_path = output_path.with_suffix(".docx")
    output_path.parent.mkdir(parents=True, exist_ok=True)

    palette = _get_theme(theme)
    stamp = dt.datetime.now().strftime("%Y-%m-%d %H:%M")

    doc = Document()
    for sec in doc.sections:
        sec.top_margin = Inches(0.8)
        sec.bottom_margin = Inches(0.8)
        sec.left_margin = Inches(0.8)
        sec.right_margin = Inches(0.8)
        footer_p = sec.footer.paragraphs[0]
        footer_p.alignment = WD_ALIGN_PARAGRAPH.LEFT
        meta_left = f"{author.strip()}  |  {stamp}" if author.strip() else f"Generated by Envo  |  {stamp}"
        r1 = footer_p.add_run(f"{meta_left}    \u2022    Page ")
        r1.font.size = Pt(8.5)
        r1.font.color.rgb = RGBColor(0x71, 0x71, 0x7A)
        _append_docx_field(footer_p, "PAGE")
        r2 = footer_p.add_run(" of ")
        r2.font.size = Pt(8.5)
        r2.font.color.rgb = RGBColor(0x71, 0x71, 0x7A)
        _append_docx_field(footer_p, "NUMPAGES")

    normal_style = doc.styles["Normal"]
    normal_style.font.name = "Calibri"
    normal_style.font.size = Pt(10.5)
    normal_style.font.color.rgb = RGBColor(0x1F, 0x23, 0x28)

    # Shaded Executive Header Banner Card
    banner_tbl = doc.add_table(rows=1, cols=1)
    banner_tbl.autofit = True
    bcell = banner_tbl.cell(0, 0)
    bcell._tc.get_or_add_tcPr().append(parse_xml(f'<w:shd {nsdecls("w")} w:fill="{palette["banner_hex"]}"/>'))
    bcell._tc.get_or_add_tcPr().append(
        parse_xml(
            f'<w:tcBorders {nsdecls("w")}>'
            f'<w:left w:val="single" w:sz="24" w:space="0" w:color="{palette["accent_hex"]}"/>'
            '<w:top w:val="none"/><w:right w:val="none"/><w:bottom w:val="none"/>'
            "</w:tcBorders>"
        )
    )
    _set_cell_margins_docx(bcell, top=160, bottom=160, left=220, right=180)
    tp = bcell.paragraphs[0]
    tp.paragraph_format.space_after = Pt(3)
    tr = tp.add_run(title.strip() or "Envo Document")
    tr.bold = True
    tr.font.size = Pt(19)
    tr.font.color.rgb = RGBColor(0xF8, 0xFA, 0xFC)

    if subtitle.strip():
        sp = bcell.add_paragraph()
        sp.paragraph_format.space_after = Pt(2)
        sr = sp.add_run(subtitle.strip())
        sr.font.size = Pt(10.5)
        sr.font.color.rgb = RGBColor(0xCB, 0xD5, 0xE1)

    if author.strip():
        ap = bcell.add_paragraph()
        ap.paragraph_format.space_after = Pt(0)
        ar = ap.add_run(f"{author.strip()}  |  {stamp}")
        ar.font.size = Pt(9)
        ar.font.color.rgb = RGBColor(0x94, 0xA3, 0xB8)

    doc.add_paragraph().paragraph_format.space_after = Pt(4)

    br, bg, bb = palette["banner_rgb"]
    blocks = _parse_markdown_blocks(markdown_body)
    for blk in blocks:
        btype = blk["type"]
        if btype == "heading":
            lvl = min(3, max(1, int(blk["level"])))
            h = doc.add_heading(_strip_inline_md(blk["text"]), level=lvl)
            for r in h.runs:
                r.font.color.rgb = RGBColor(br, bg, bb)

        elif btype == "hr":
            p = doc.add_paragraph()
            p_pr = p._p.get_or_add_pPr()
            p_bdr = OxmlElement("w:pBdr")
            bottom = OxmlElement("w:bottom")
            bottom.set(qn("w:val"), "single")
            bottom.set(qn("w:sz"), "6")
            bottom.set(qn("w:space"), "1")
            bottom.set(qn("w:color"), palette["border_hex"])
            p_bdr.append(bottom)
            p_pr.append(p_bdr)

        elif btype == "paragraph":
            p = doc.add_paragraph()
            _add_inline_runs_docx(p, blk["text"])
            p.paragraph_format.space_after = Pt(6)

        elif btype == "callout":
            style = _CALLOUT_STYLES.get(blk.get("kind", "NOTE"), _CALLOUT_STYLES["NOTE"])
            ctbl = doc.add_table(rows=1, cols=1)
            ccell = ctbl.cell(0, 0)
            ccell._tc.get_or_add_tcPr().append(parse_xml(f'<w:shd {nsdecls("w")} w:fill="{style["bg_hex"]}"/>'))
            ccell._tc.get_or_add_tcPr().append(
                parse_xml(
                    f'<w:tcBorders {nsdecls("w")}>'
                    f'<w:left w:val="single" w:sz="20" w:space="0" w:color="{style["bar_hex"]}"/>'
                    '<w:top w:val="none"/><w:right w:val="none"/><w:bottom w:val="none"/>'
                    "</w:tcBorders>"
                )
            )
            _set_cell_margins_docx(ccell, top=110, bottom=110, left=160, right=140)
            cp = ccell.paragraphs[0]
            cp.paragraph_format.space_after = Pt(2)
            cr_lbl = cp.add_run(f"{style['label']}\n")
            cr_lbl.bold = True
            cr_lbl.font.size = Pt(9)
            r_c, g_c, b_c = style["bar_rgb"]
            cr_lbl.font.color.rgb = RGBColor(r_c, g_c, b_c)
            _add_inline_runs_docx(cp, blk.get("text", ""))
            doc.add_paragraph().paragraph_format.space_after = Pt(3)

        elif btype == "quote":
            p = doc.add_paragraph()
            p.paragraph_format.left_indent = Inches(0.32)
            run = p.add_run(_strip_inline_md(blk["text"]))
            run.italic = True
            run.font.color.rgb = RGBColor(0x3F, 0x3F, 0x46)

        elif btype == "bullet_list":
            for item in blk["items"]:
                p = doc.add_paragraph(style="List Bullet")
                _add_inline_runs_docx(p, item)

        elif btype == "numbered_list":
            for item in blk["items"]:
                p = doc.add_paragraph(style="List Number")
                _add_inline_runs_docx(p, item)

        elif btype == "code":
            tbl = doc.add_table(rows=1, cols=1)
            tbl.style = "Table Grid"
            cell = tbl.cell(0, 0)
            cell._tc.get_or_add_tcPr().append(parse_xml(f'<w:shd {nsdecls("w")} w:fill="F4F5F7"/>'))
            _set_cell_margins_docx(cell, top=100, bottom=100, left=140, right=140)
            cp = cell.paragraphs[0]
            cp.paragraph_format.space_before = Pt(2)
            cp.paragraph_format.space_after = Pt(2)
            cr = cp.add_run(blk["content"])
            cr.font.name = "Consolas"
            cr.font.size = Pt(9)
            cr.font.color.rgb = RGBColor(0x18, 0x18, 0x1B)
            doc.add_paragraph().paragraph_format.space_after = Pt(3)

        elif btype == "image":
            img_path = _resolve_local_image(blk.get("src", ""), base_dir)
            if img_path is not None:
                try:
                    ip = doc.add_paragraph()
                    ip.alignment = WD_ALIGN_PARAGRAPH.CENTER
                    ip.add_run().add_picture(str(img_path), width=Inches(5.8))
                    if blk.get("alt"):
                        cap = doc.add_paragraph()
                        cap.alignment = WD_ALIGN_PARAGRAPH.CENTER
                        crun = cap.add_run(blk["alt"])
                        crun.italic = True
                        crun.font.size = Pt(9)
                        crun.font.color.rgb = RGBColor(0x64, 0x74, 0x8B)
                except Exception:
                    pass

        elif btype == "table":
            rows = blk["rows"]
            if not rows:
                continue
            col_count = max(1, max(len(r) for r in rows))
            tbl = doc.add_table(rows=len(rows), cols=col_count)
            tbl.style = "Table Grid"
            for r_idx, row in enumerate(rows):
                for c_idx in range(col_count):
                    cell = tbl.cell(r_idx, c_idx)
                    _set_cell_margins_docx(cell, top=80, bottom=80, left=110, right=110)
                    val = _strip_inline_md(row[c_idx]) if c_idx < len(row) else ""
                    cp = cell.paragraphs[0]
                    run = cp.add_run(val)
                    run.font.size = Pt(9.5)
                    if r_idx == 0:
                        run.bold = True
                        run.font.color.rgb = RGBColor(0xFF, 0xFF, 0xFF)
                        cell._tc.get_or_add_tcPr().append(
                            parse_xml(f'<w:shd {nsdecls("w")} w:fill="{palette["header_hex"]}"/>')
                        )
                    elif r_idx % 2 == 0:
                        cell._tc.get_or_add_tcPr().append(
                            parse_xml(f'<w:shd {nsdecls("w")} w:fill="{palette["zebra_hex"]}"/>')
                        )
            doc.add_paragraph().paragraph_format.space_after = Pt(4)

    doc.save(str(output_path))
    return {
        "filename": output_path.name,
        "mime_type": "application/vnd.openxmlformats-officedocument.wordprocessingml.document",
        "size_bytes": output_path.stat().st_size,
        "title": title.strip() or output_path.stem,
    }


# ---------------------------------------------------------------------------
# Styled Excel (.xlsx) Workbook Generation (openpyxl)
# ---------------------------------------------------------------------------

def _coerce_excel_value(val: Any) -> Any:
    if isinstance(val, (int, float, bool)) or val is None:
        return val
    s = str(val).strip()
    if s.startswith("="):
        return s  # Preserve Excel formulas verbatim
    # Convert clean numeric strings to numbers so Excel charts/formulas work
    if re.match(r"^-?\d+$", s):
        try:
            return int(s)
        except ValueError:
            return s
    if re.match(r"^-?\d+\.\d+$", s):
        try:
            return float(s)
        except ValueError:
            return s
    return s


def create_styled_xlsx(
    output_path: Path,
    *,
    title: str,
    sheets: list[dict[str, Any]],
    theme: str = "emerald",
) -> dict[str, Any]:
    """Generates a styled multi-sheet Excel (.xlsx) workbook with frozen headers, auto-filters, formulas, and auto-fitted columns."""
    try:
        from openpyxl import Workbook
        from openpyxl.styles import Alignment, Border, Font, PatternFill, Side
        from openpyxl.utils import get_column_letter
    except ImportError as exc:
        raise RuntimeError(
            "openpyxl is not installed on the server. Install it with 'pip install openpyxl' or re-run install_24_7_windows.ps1."
        ) from exc

    if output_path.suffix.lower() != ".xlsx":
        output_path = output_path.with_suffix(".xlsx")
    output_path.parent.mkdir(parents=True, exist_ok=True)

    palette = _get_theme(theme)
    wb = Workbook()
    # Remove default sheet once we populate real sheets
    if sheets:
        wb.remove(wb.active)

    thin = Side(style="thin", color=palette["border_hex"])
    grid_border = Border(left=thin, right=thin, top=thin, bottom=thin)
    banner_fill = PatternFill("solid", fgColor=palette["banner_hex"])
    header_fill = PatternFill("solid", fgColor=palette["header_hex"])
    zebra_fill = PatternFill("solid", fgColor=palette["zebra_hex"])
    summary_fill = PatternFill("solid", fgColor=palette["tint_hex"])

    used_names: set[str] = set()
    for idx, spec in enumerate(sheets or [{"name": "Sheet1", "headers": ["Item"], "rows": []}]):
        raw_name = re.sub(r"[\[\]:*?/\\]", "_", str(spec.get("name") or f"Sheet{idx + 1}")).strip()[:31] or f"Sheet{idx + 1}"
        sheet_name = raw_name
        suffix = 2
        while sheet_name in used_names:
            sheet_name = f"{raw_name[:27]}_{suffix}"
            suffix += 1
        used_names.add(sheet_name)

        ws = wb.create_sheet(title=sheet_name)
        headers = [str(h) for h in (spec.get("headers") or [])]
        rows = spec.get("rows") or []
        summary_row = spec.get("summary_row") or []
        col_count = max(
            1,
            len(headers),
            max((len(r) for r in rows if isinstance(r, list)), default=0),
            len(summary_row),
        )

        # Title Banner Row 1
        sheet_title = str(spec.get("title") or (title if idx == 0 else sheet_name)).strip()
        ws.merge_cells(start_row=1, start_column=1, end_row=1, end_column=col_count)
        tcell = ws.cell(row=1, column=1, value=sheet_title)
        tcell.font = Font(name="Calibri", size=13, bold=True, color="FFFFFF")
        tcell.fill = banner_fill
        tcell.alignment = Alignment(horizontal="left", vertical="center", indent=1)
        ws.row_dimensions[1].height = 28

        start_row = 3
        if headers:
            for c_idx, h in enumerate(headers, start=1):
                cell = ws.cell(row=start_row, column=c_idx, value=h)
                cell.font = Font(name="Calibri", size=10.5, bold=True, color="FFFFFF")
                cell.fill = header_fill
                cell.alignment = Alignment(horizontal="left", vertical="center", wrap_text=True)
                cell.border = grid_border
            ws.row_dimensions[start_row].height = 22
            data_start = start_row + 1
        else:
            data_start = start_row

        cur_row = data_start
        for r_i, row in enumerate(rows):
            if not isinstance(row, list):
                row = [row]
            for c_idx in range(1, col_count + 1):
                raw_v = row[c_idx - 1] if c_idx - 1 < len(row) else ""
                val = _coerce_excel_value(raw_v)
                cell = ws.cell(row=cur_row, column=c_idx, value=val)
                cell.font = Font(name="Calibri", size=10, color="1F2328")
                if r_i % 2 == 1:
                    cell.fill = zebra_fill
                cell.border = grid_border
                if isinstance(val, (int, float)):
                    cell.alignment = Alignment(horizontal="right", vertical="center")
                else:
                    cell.alignment = Alignment(horizontal="left", vertical="center", wrap_text=True)
            cur_row += 1

        if summary_row:
            for c_idx in range(1, col_count + 1):
                raw_v = summary_row[c_idx - 1] if c_idx - 1 < len(summary_row) else ""
                val = _coerce_excel_value(raw_v)
                cell = ws.cell(row=cur_row, column=c_idx, value=val)
                cell.font = Font(name="Calibri", size=10.5, bold=True, color=palette["banner_hex"])
                cell.fill = summary_fill
                cell.border = grid_border
                if isinstance(val, (int, float)):
                    cell.alignment = Alignment(horizontal="right", vertical="center")
            cur_row += 1

        if headers and spec.get("freeze_header", True):
            ws.freeze_panes = f"A{data_start}"
            last_col = get_column_letter(col_count)
            ws.auto_filter.ref = f"A{start_row}:{last_col}{max(start_row, cur_row - 1)}"

        # Auto-fit column widths gracefully
        for c_idx in range(1, col_count + 1):
            col_letter = get_column_letter(c_idx)
            max_len = 10
            for r_scan in range(start_row, cur_row):
                v = ws.cell(row=r_scan, column=c_idx).value
                if v is not None:
                    s_len = len(str(v))
                    if s_len > max_len:
                        max_len = s_len
            ws.column_dimensions[col_letter].width = min(48, max(12, max_len + 4))

    wb.save(str(output_path))
    return {
        "filename": output_path.name,
        "mime_type": "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet",
        "size_bytes": output_path.stat().st_size,
        "title": title.strip() or output_path.stem,
        "sheets": len(wb.sheetnames),
    }


# ---------------------------------------------------------------------------
# Styled PowerPoint (.pptx) Presentation Generation (python-pptx)
# ---------------------------------------------------------------------------

def create_styled_pptx(
    output_path: Path,
    *,
    title: str,
    subtitle: str = "",
    slides: list[dict[str, Any]] | None = None,
    theme: str = "navy",
    author: str = "",
    base_dir: Path | None = None,
) -> dict[str, Any]:
    """Generates a sleek 16:9 widescreen PowerPoint (.pptx) deck with cover slide, bullets, two-column layouts, tables, images, and speaker notes."""
    try:
        from pptx import Presentation
        from pptx.dml.color import RGBColor
        from pptx.enum.shapes import MSO_SHAPE
        from pptx.enum.text import PP_ALIGN
        from pptx.util import Inches, Pt
    except ImportError as exc:
        raise RuntimeError(
            "python-pptx is not installed on the server. Install it with 'pip install python-pptx' or re-run install_24_7_windows.ps1."
        ) from exc

    if output_path.suffix.lower() != ".pptx":
        output_path = output_path.with_suffix(".pptx")
    output_path.parent.mkdir(parents=True, exist_ok=True)

    palette = _get_theme(theme)
    banner_color = RGBColor(*palette["banner_rgb"])
    accent_color = RGBColor(*palette["accent_rgb"])
    header_color = RGBColor(*palette["header_rgb"])
    tint_color = RGBColor(*palette["tint_rgb"])
    ink_dark = RGBColor(26, 30, 38)
    ink_muted = RGBColor(100, 110, 125)
    white = RGBColor(255, 255, 255)

    prs = Presentation()
    prs.slide_width = Inches(13.333)
    prs.slide_height = Inches(7.5)
    blank_layout = prs.slide_layouts[6]

    # 1. Cover Slide
    cover = prs.slides.add_slide(blank_layout)
    bg_rect = cover.shapes.add_shape(MSO_SHAPE.RECTANGLE, Inches(0), Inches(0), prs.slide_width, prs.slide_height)
    bg_rect.fill.solid()
    bg_rect.fill.fore_color.rgb = banner_color
    bg_rect.line.fill.background()

    accent_bar = cover.shapes.add_shape(MSO_SHAPE.RECTANGLE, Inches(0), Inches(0), Inches(0.28), prs.slide_height)
    accent_bar.fill.solid()
    accent_bar.fill.fore_color.rgb = accent_color
    accent_bar.line.fill.background()

    tbox = cover.shapes.add_textbox(Inches(1.0), Inches(2.1), Inches(11.2), Inches(2.2))
    tf = tbox.text_frame
    tf.word_wrap = True
    p_title = tf.paragraphs[0]
    p_title.text = title.strip() or "Envo Presentation"
    p_title.font.name = "Calibri"
    p_title.font.size = Pt(40)
    p_title.font.bold = True
    p_title.font.color.rgb = white

    if subtitle.strip():
        p_sub = tf.add_paragraph()
        p_sub.text = subtitle.strip()
        p_sub.space_before = Pt(14)
        p_sub.font.name = "Calibri"
        p_sub.font.size = Pt(20)
        p_sub.font.color.rgb = RGBColor(203, 213, 225)

    stamp = dt.datetime.now().strftime("%B %d, %Y")
    meta_box = cover.shapes.add_textbox(Inches(1.0), Inches(6.4), Inches(11.0), Inches(0.6))
    mp = meta_box.text_frame.paragraphs[0]
    mp.text = f"{author.strip()}  |  {stamp}" if author.strip() else f"Prepared by Envo  |  {stamp}"
    mp.font.name = "Calibri"
    mp.font.size = Pt(13)
    mp.font.color.rgb = RGBColor(160, 174, 192)

    # 2. Content Slides
    slide_specs = slides or []
    total_slides = 1 + len(slide_specs)
    for idx, spec in enumerate(slide_specs, start=2):
        slide = prs.slides.add_slide(blank_layout)
        # Subtle light background
        s_bg = slide.shapes.add_shape(MSO_SHAPE.RECTANGLE, Inches(0), Inches(0), prs.slide_width, prs.slide_height)
        s_bg.fill.solid()
        s_bg.fill.fore_color.rgb = RGBColor(250, 251, 253)
        s_bg.line.fill.background()

        # Top header bar
        hbar = slide.shapes.add_shape(MSO_SHAPE.RECTANGLE, Inches(0), Inches(0), prs.slide_width, Inches(1.1))
        hbar.fill.solid()
        hbar.fill.fore_color.rgb = banner_color
        hbar.line.fill.background()

        aline = slide.shapes.add_shape(MSO_SHAPE.RECTANGLE, Inches(0), Inches(1.1), prs.slide_width, Inches(0.06))
        aline.fill.solid()
        aline.fill.fore_color.rgb = accent_color
        aline.line.fill.background()

        htbox = slide.shapes.add_textbox(Inches(0.65), Inches(0.22), Inches(12.0), Inches(0.75))
        hp = htbox.text_frame.paragraphs[0]
        hp.text = str(spec.get("title") or f"Slide {idx - 1}")
        hp.font.name = "Calibri"
        hp.font.size = Pt(24)
        hp.font.bold = True
        hp.font.color.rgb = white

        bullets = [str(b) for b in (spec.get("bullets") or []) if str(b).strip()]
        left_bullets = [str(b) for b in (spec.get("left_bullets") or []) if str(b).strip()]
        right_bullets = [str(b) for b in (spec.get("right_bullets") or []) if str(b).strip()]
        table_spec = spec.get("table") if isinstance(spec.get("table"), dict) else None
        img_path = _resolve_local_image(str(spec.get("image_path") or ""), base_dir)

        def _populate_bullets(left_in: float, top_in: float, width_in: float, height_in: float, items: list[str], heading: str = "") -> None:
            box = slide.shapes.add_textbox(Inches(left_in), Inches(top_in), Inches(width_in), Inches(height_in))
            frame = box.text_frame
            frame.word_wrap = True
            first_para = True
            if heading:
                p = frame.paragraphs[0]
                p.text = heading
                p.font.name = "Calibri"
                p.font.size = Pt(18)
                p.font.bold = True
                p.font.color.rgb = banner_color
                p.space_after = Pt(8)
                first_para = False
            for item in items:
                p = frame.paragraphs[0] if first_para else frame.add_paragraph()
                first_para = False
                p.text = f"\u2022  {_strip_inline_md(item)}"
                p.font.name = "Calibri"
                p.font.size = Pt(17 if len(items) <= 6 else 14.5)
                p.font.color.rgb = ink_dark
                p.space_after = Pt(9)

        if left_bullets or right_bullets:
            _populate_bullets(0.7, 1.5, 5.7, 5.1, left_bullets, heading=str(spec.get("left_title") or ""))
            _populate_bullets(6.9, 1.5, 5.7, 5.1, right_bullets, heading=str(spec.get("right_title") or ""))
        elif table_spec and table_spec.get("headers"):
            headers = [str(h) for h in table_spec.get("headers", [])]
            trows = table_spec.get("rows") or []
            if bullets:
                _populate_bullets(0.7, 1.45, 11.9, 1.6, bullets[:3])
                tbl_top = 3.25
                tbl_h = 3.4
            else:
                tbl_top = 1.6
                tbl_h = 4.9
            r_count = 1 + len(trows)
            c_count = max(1, len(headers))
            tbl_shape = slide.shapes.add_table(r_count, c_count, Inches(0.7), Inches(tbl_top), Inches(11.9), Inches(tbl_h))
            tbl = tbl_shape.table
            for c_i, h_val in enumerate(headers):
                cell = tbl.cell(0, c_i)
                cell.fill.solid()
                cell.fill.fore_color.rgb = header_color
                p = cell.text_frame.paragraphs[0]
                p.text = h_val
                p.font.size = Pt(13)
                p.font.bold = True
                p.font.color.rgb = white
            for r_i, row in enumerate(trows, start=1):
                for c_i in range(c_count):
                    cell = tbl.cell(r_i, c_i)
                    if r_i % 2 == 0:
                        cell.fill.solid()
                        cell.fill.fore_color.rgb = tint_color
                    p = cell.text_frame.paragraphs[0]
                    p.text = str(row[c_i]) if isinstance(row, list) and c_i < len(row) else ""
                    p.font.size = Pt(12)
                    p.font.color.rgb = ink_dark
        elif img_path is not None:
            if bullets:
                _populate_bullets(0.7, 1.55, 6.2, 5.1, bullets)
                slide.shapes.add_picture(str(img_path), Inches(7.2), Inches(1.65), width=Inches(5.4))
            else:
                slide.shapes.add_picture(str(img_path), Inches(1.8), Inches(1.55), width=Inches(9.6))
        else:
            _populate_bullets(0.75, 1.55, 11.8, 5.1, bullets)

        # Speaker notes
        notes_text = str(spec.get("notes") or "").strip()
        if notes_text:
            slide.notes_slide.notes_text_frame.text = notes_text

        # Footer
        fbox = slide.shapes.add_textbox(Inches(0.65), Inches(7.02), Inches(12.0), Inches(0.35))
        fp = fbox.text_frame.paragraphs[0]
        fp.alignment = PP_ALIGN.RIGHT
        fp.text = f"{title.strip()}   |   {idx} / {total_slides}"
        fp.font.name = "Calibri"
        fp.font.size = Pt(10)
        fp.font.color.rgb = ink_muted

    prs.save(str(output_path))
    return {
        "filename": output_path.name,
        "mime_type": "application/vnd.openxmlformats-officedocument.presentationml.presentation",
        "size_bytes": output_path.stat().st_size,
        "title": title.strip() or output_path.stem,
        "slides": len(prs.slides),
    }


# ---------------------------------------------------------------------------
# CSV, Standalone HTML Report, and ZIP Archive Generation
# ---------------------------------------------------------------------------

def create_csv_file(
    output_path: Path,
    *,
    headers: list[str],
    rows: list[list[Any]],
    title: str = "",
) -> dict[str, Any]:
    """Generates a clean UTF-8-BOM CSV file (opens seamlessly in Excel and Google Sheets)."""
    if output_path.suffix.lower() != ".csv":
        output_path = output_path.with_suffix(".csv")
    output_path.parent.mkdir(parents=True, exist_ok=True)

    with output_path.open("w", encoding="utf-8-sig", newline="") as fh:
        writer = csv.writer(fh)
        if headers:
            writer.writerow([str(h) for h in headers])
        for row in rows:
            if isinstance(row, list):
                writer.writerow(["" if v is None else str(v) for v in row])
            else:
                writer.writerow([str(row)])

    return {
        "filename": output_path.name,
        "mime_type": "text/csv",
        "size_bytes": output_path.stat().st_size,
        "title": title.strip() or output_path.stem,
        "rows": len(rows),
    }


def _render_inline_html(text: str) -> str:
    esc = html_lib.escape(text)
    esc = re.sub(r"\*\*(.+?)\*\*", r"<strong>\1</strong>", esc)
    esc = re.sub(r"`([^`]+)`", r"<code>\1</code>", esc)
    esc = re.sub(r"\*([^*]+)\*", r"<em>\1</em>", esc)
    return esc


def create_html_report(
    output_path: Path,
    *,
    title: str,
    markdown_body: str = "",
    subtitle: str = "",
    author: str = "",
    theme: str = "slate",
    raw_html: str = "",
) -> dict[str, Any]:
    """Generates a self-contained, responsive, print-ready HTML5 report or saves custom raw HTML."""
    if output_path.suffix.lower() not in {".html", ".htm"}:
        output_path = output_path.with_suffix(".html")
    output_path.parent.mkdir(parents=True, exist_ok=True)

    if raw_html.strip():
        output_path.write_text(raw_html, encoding="utf-8")
    else:
        palette = _get_theme(theme)
        stamp = dt.datetime.now().strftime("%Y-%m-%d %H:%M")
        body_parts: list[str] = []
        for blk in _parse_markdown_blocks(markdown_body):
            bt = blk["type"]
            if bt == "heading":
                lvl = min(4, max(1, int(blk["level"])))
                body_parts.append(f"<h{lvl}>{_render_inline_html(blk['text'])}</h{lvl}>")
            elif bt == "hr":
                body_parts.append("<hr />")
            elif bt == "paragraph":
                body_parts.append(f"<p>{_render_inline_html(blk['text'])}</p>")
            elif bt == "callout":
                style = _CALLOUT_STYLES.get(blk.get("kind", "NOTE"), _CALLOUT_STYLES["NOTE"])
                body_parts.append(
                    f'<div class="callout" style="border-left-color:#{style["bar_hex"]};background:#{style["bg_hex"]}">'
                    f'<div class="callout-title" style="color:#{style["bar_hex"]}">{style["label"]}</div>'
                    f'<div>{_render_inline_html(blk.get("text", ""))}</div></div>'
                )
            elif bt == "quote":
                body_parts.append(f"<blockquote>{_render_inline_html(blk['text'])}</blockquote>")
            elif bt == "bullet_list":
                items_html = "".join(f"<li>{_render_inline_html(it)}</li>" for it in blk["items"])
                body_parts.append(f"<ul>{items_html}</ul>")
            elif bt == "numbered_list":
                items_html = "".join(f"<li>{_render_inline_html(it)}</li>" for it in blk["items"])
                body_parts.append(f"<ol>{items_html}</ol>")
            elif bt == "code":
                lang = html_lib.escape(blk.get("lang") or "code")
                body_parts.append(
                    f'<div class="code-wrap"><div class="code-lang">{lang}</div>'
                    f'<pre><code>{html_lib.escape(blk["content"])}</code></pre></div>'
                )
            elif bt == "table":
                rows = blk["rows"]
                if not rows:
                    continue
                head_html = "".join(f"<th>{_render_inline_html(c)}</th>" for c in rows[0])
                tr_html = []
                for r in rows[1:]:
                    tr_html.append("<tr>" + "".join(f"<td>{_render_inline_html(c)}</td>" for c in r) + "</tr>")
                body_parts.append(
                    f'<div class="table-wrap"><table><thead><tr>{head_html}</tr></thead>'
                    f'<tbody>{"".join(tr_html)}</tbody></table></div>'
                )

        meta_str = f"{html_lib.escape(author.strip())} &middot; {stamp}" if author.strip() else f"Generated by Envo &middot; {stamp}"
        doc_html = f"""<!doctype html>
<html lang="en">
<head>
<meta charset="utf-8" />
<meta name="viewport" content="width=device-width,initial-scale=1" />
<title>{html_lib.escape(title.strip() or 'Envo Report')}</title>
<style>
  :root {{ --banner:#{palette['banner_hex']}; --accent:#{palette['accent_hex']}; --header:#{palette['header_hex']}; --zebra:#{palette['zebra_hex']}; --border:#{palette['border_hex']}; }}
  * {{ box-sizing:border-box; }}
  body {{ margin:0; font-family:-apple-system,BlinkMacSystemFont,'Segoe UI',Roboto,sans-serif; color:#1f2328; background:#f8fafc; line-height:1.6; }}
  .page {{ max-width:900px; margin:24px auto; background:#fff; border-radius:14px; box-shadow:0 8px 30px rgba(15,23,42,.08); overflow:hidden; }}
  .hero {{ background:var(--banner); color:#f8fafc; padding:32px 36px; border-left:6px solid var(--accent); }}
  .hero h1 {{ margin:0 0 8px; font-size:28px; line-height:1.25; }}
  .hero .sub {{ color:#cbd5e1; font-size:15px; margin:0 0 10px; }}
  .hero .meta {{ color:#94a3b8; font-size:12.5px; }}
  main {{ padding:28px 36px 40px; }}
  h1,h2,h3 {{ color:var(--banner); margin-top:24px; }}
  h2 {{ border-bottom:1px solid var(--border); padding-bottom:6px; }}
  code {{ background:#f1f5f9; padding:2px 6px; border-radius:5px; font-family:ui-monospace,Consolas,monospace; font-size:0.9em; }}
  .code-wrap {{ border:1px solid var(--border); border-radius:10px; overflow:hidden; margin:16px 0; }}
  .code-lang {{ background:var(--header); color:#e2e8f0; font-size:11px; font-weight:700; text-transform:uppercase; padding:6px 12px; letter-spacing:.06em; }}
  pre {{ margin:0; padding:14px; background:#f8fafc; overflow-x:auto; }}
  pre code {{ background:none; padding:0; }}
  .callout {{ border-left:4px solid var(--accent); padding:12px 16px; border-radius:8px; margin:16px 0; }}
  .callout-title {{ font-size:12px; font-weight:700; letter-spacing:.06em; margin-bottom:4px; }}
  blockquote {{ margin:14px 0; padding:10px 16px; border-left:3px solid var(--accent); background:#f8fafc; color:#475569; }}
  .table-wrap {{ overflow-x:auto; margin:16px 0; }}
  table {{ width:100%; border-collapse:collapse; font-size:14px; }}
  th {{ background:var(--header); color:#fff; text-align:left; padding:10px 12px; }}
  td {{ padding:9px 12px; border-bottom:1px solid var(--border); }}
  tbody tr:nth-child(even) {{ background:var(--zebra); }}
  @media print {{ body {{ background:#fff; }} .page {{ margin:0; box-shadow:none; border-radius:0; }} }}
</style>
</head>
<body>
  <div class="page">
    <header class="hero">
      <h1>{html_lib.escape(title.strip() or 'Envo Report')}</h1>
      {f'<p class="sub">{html_lib.escape(subtitle.strip())}</p>' if subtitle.strip() else ''}
      <div class="meta">{meta_str}</div>
    </header>
    <main>{''.join(body_parts)}</main>
  </div>
</body>
</html>
"""
        output_path.write_text(doc_html, encoding="utf-8")

    return {
        "filename": output_path.name,
        "mime_type": "text/html",
        "size_bytes": output_path.stat().st_size,
        "title": title.strip() or output_path.stem,
    }


_ZIP_SKIP_DIRS = {".git", "node_modules", "__pycache__", ".venv", "venv", ".envo", "build", "dist", ".gradle"}


def create_zip_bundle(
    output_path: Path,
    *,
    source_paths: list[Path],
    base_dir: Path,
    title: str = "",
    max_files: int = 1500,
    max_total_bytes: int = 50 * 1024 * 1024,
) -> dict[str, Any]:
    """Creates a clean compressed ZIP archive from workspace files or folders while skipping build/env clutter."""
    if output_path.suffix.lower() != ".zip":
        output_path = output_path.with_suffix(".zip")
    output_path.parent.mkdir(parents=True, exist_ok=True)
    resolved_out = output_path.resolve()
    resolved_base = base_dir.resolve()

    added_files = 0
    total_raw_bytes = 0
    with zipfile.ZipFile(output_path, "w", compression=zipfile.ZIP_DEFLATED, compresslevel=6) as zf:
        for src in source_paths:
            resolved_src = src.resolve()
            if resolved_src == resolved_out or not resolved_src.exists():
                continue
            if resolved_src.is_file():
                fsize = resolved_src.stat().st_size
                if total_raw_bytes + fsize > max_total_bytes or added_files >= max_files:
                    break
                try:
                    arcname = resolved_src.relative_to(resolved_base).as_posix()
                except ValueError:
                    arcname = resolved_src.name
                zf.write(resolved_src, arcname=arcname)
                added_files += 1
                total_raw_bytes += fsize
            elif resolved_src.is_dir():
                for dirpath, dirnames, filenames in os.walk(resolved_src):
                    dirnames[:] = [d for d in dirnames if d not in _ZIP_SKIP_DIRS]
                    for fname in filenames:
                        if fname.lower() in {".env", ".env.local"}:
                            continue
                        fpath = Path(dirpath) / fname
                        if fpath.resolve() == resolved_out:
                            continue
                        try:
                            fsize = fpath.stat().st_size
                        except OSError:
                            continue
                        if total_raw_bytes + fsize > max_total_bytes or added_files >= max_files:
                            break
                        try:
                            arcname = fpath.resolve().relative_to(resolved_base).as_posix()
                        except ValueError:
                            arcname = fpath.name
                        zf.write(fpath, arcname=arcname)
                        added_files += 1
                        total_raw_bytes += fsize

    return {
        "filename": output_path.name,
        "mime_type": "application/zip",
        "size_bytes": output_path.stat().st_size,
        "title": title.strip() or output_path.stem,
        "files_count": added_files,
    }
