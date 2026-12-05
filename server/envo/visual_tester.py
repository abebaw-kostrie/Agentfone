"""Headless browser visual UI self-testing & screenshot capture engine for Envo Code.

Uses Playwright async Chromium when available, and gracefully falls back to
system Edge/Chrome headless CLI on Windows/Linux so visual verification works
even without extra browser installs.
"""

from __future__ import annotations

import asyncio
import base64
import os
import platform
import shutil
import subprocess
import time
import uuid
from dataclasses import dataclass, field
from pathlib import Path
from typing import Any

VIEWPORT_PRESETS: dict[str, tuple[int, int]] = {
    "mobile": (390, 844),
    "tablet": (768, 1024),
    "desktop": (1280, 800),
}


@dataclass
class CapturedFrame:
    screenshot_id: str
    filename: str
    file_path: Path
    url: str
    viewport: str
    width: int
    height: int
    caption: str
    frame_index: int
    total_frames: int
    console_errors: list[str] = field(default_factory=list)
    page_title: str = ""
    engine: str = "playwright"
    created_at_ms: int = field(default_factory=lambda: int(time.time() * 1000))

    def to_event_dict(self, session_id: str) -> dict[str, Any]:
        return {
            "screenshot_id": self.screenshot_id,
            "filename": self.filename,
            "url": self.url,
            "image_url": f"/sessions/{session_id}/screenshots/{self.filename}",
            "viewport": self.viewport,
            "width": self.width,
            "height": self.height,
            "caption": self.caption,
            "frame_index": self.frame_index,
            "total_frames": self.total_frames,
            "console_errors": self.console_errors[:12],
            "page_title": self.page_title,
            "engine": self.engine,
            "created_at_ms": self.created_at_ms,
        }

    def as_data_url(self, max_bytes: int = 900_000) -> str | None:
        try:
            raw = self.file_path.read_bytes()
        except OSError:
            return None
        if len(raw) > max_bytes:
            # Avoid oversized base64 payloads if screenshot is huge; still return it if <= 2.5MB
            if len(raw) > 2_500_000:
                return None
        b64 = base64.b64encode(raw).decode("ascii")
        return f"data:image/png;base64,{b64}"


def _find_chromium_binary() -> str | None:
    candidates: list[str] = []
    if platform.system().lower() == "windows":
        pf = os.environ.get("ProgramFiles", r"C:\Program Files")
        pf86 = os.environ.get("ProgramFiles(x86)", r"C:\Program Files (x86)")
        local = os.environ.get("LOCALAPPDATA", "")
        candidates.extend(
            [
                rf"{pf86}\Microsoft\Edge\Application\msedge.exe",
                rf"{pf}\Microsoft\Edge\Application\msedge.exe",
                rf"{pf}\Google\Chrome\Application\chrome.exe",
                rf"{pf86}\Google\Chrome\Application\chrome.exe",
                rf"{local}\Google\Chrome\Application\chrome.exe",
                rf"{pf}\BraveSoftware\Brave-Browser\Application\brave.exe",
            ]
        )
    for name in ("msedge", "google-chrome", "chromium", "chromium-browser", "chrome"):
        found = shutil.which(name)
        if found:
            candidates.append(found)
    for cand in candidates:
        if cand and Path(cand).is_file():
            return cand
    return None


class VisualUiTester:
    """Captures live preview screenshots & console diagnostics for closed-loop visual self-testing."""

    def __init__(self, workspace_root: Path) -> None:
        self.workspace_root = workspace_root
        self.screenshots_dir = workspace_root / ".envo" / "screenshots"
        self.screenshots_dir.mkdir(parents=True, exist_ok=True)

    def resolve_screenshot_path(self, filename: str) -> Path | None:
        safe = Path(filename).name
        if not safe or safe != filename or not safe.lower().endswith(".png"):
            return None
        candidate = (self.screenshots_dir / safe).resolve()
        try:
            candidate.relative_to(self.screenshots_dir.resolve())
        except ValueError:
            return None
        return candidate if candidate.is_file() else None

    async def capture(
        self,
        *,
        url: str,
        viewport: str = "mobile",
        wait_ms: int = 1200,
        full_page: bool = False,
        actions: list[dict[str, Any]] | None = None,
        caption: str = "",
    ) -> list[CapturedFrame]:
        vp_key = viewport.lower().strip() if viewport else "mobile"
        if vp_key not in VIEWPORT_PRESETS:
            vp_key = "mobile"
        width, height = VIEWPORT_PRESETS[vp_key]
        wait_ms = max(200, min(int(wait_ms or 1200), 10000))
        step_actions = [a for a in (actions or []) if isinstance(a, dict)][:5]

        try:
            return await self._capture_playwright(
                url=url,
                viewport=vp_key,
                width=width,
                height=height,
                wait_ms=wait_ms,
                full_page=full_page,
                actions=step_actions,
                caption=caption,
            )
        except ImportError:
            pass
        except Exception as pw_exc:
            # If playwright is installed but browsers aren't downloaded, fall back cleanly to Edge/Chrome CLI
            cli_bin = _find_chromium_binary()
            if not cli_bin:
                raise RuntimeError(
                    f"Headless browser capture failed ({pw_exc}). "
                    "Install Playwright Chromium (`pip install playwright && playwright install chromium`) or Microsoft Edge/Chrome."
                ) from pw_exc

        return await self._capture_browser_cli(
            url=url,
            viewport=vp_key,
            width=width,
            height=height,
            wait_ms=wait_ms,
            caption=caption,
        )

    async def _capture_playwright(
        self,
        *,
        url: str,
        viewport: str,
        width: int,
        height: int,
        wait_ms: int,
        full_page: bool,
        actions: list[dict[str, Any]],
        caption: str,
    ) -> list[CapturedFrame]:
        from playwright.async_api import async_playwright  # type: ignore

        console_errors: list[str] = []
        frames: list[CapturedFrame] = []
        total_frames = 1 + len(actions)
        self.screenshots_dir.mkdir(parents=True, exist_ok=True)

        async with async_playwright() as p:
            browser = await p.chromium.launch(headless=True)
            try:
                context = await browser.new_context(
                    viewport={"width": width, "height": height},
                    device_scale_factor=2 if viewport == "mobile" else 1,
                )
                page = await context.new_page()
                page.on(
                    "console",
                    lambda msg: console_errors.append(f"[console.{msg.type}] {msg.text}")
                    if msg.type in {"error", "warning"}
                    else None,
                )
                page.on("pageerror", lambda err: console_errors.append(f"[pageerror] {err}"))

                await page.goto(url, wait_until="networkidle", timeout=20000)
                if wait_ms > 0:
                    await page.wait_for_timeout(wait_ms)
                title = await page.title()

                async def _snap(idx: int, step_label: str) -> CapturedFrame:
                    sid = uuid.uuid4().hex[:10]
                    fname = f"ui_{int(time.time())}_{sid}.png"
                    fpath = self.screenshots_dir / fname
                    await page.screenshot(path=str(fpath), full_page=full_page, type="png")
                    return CapturedFrame(
                        screenshot_id=sid,
                        filename=fname,
                        file_path=fpath,
                        url=page.url or url,
                        viewport=viewport,
                        width=width,
                        height=height,
                        caption=step_label or caption or f"Initial render ({viewport})",
                        frame_index=idx,
                        total_frames=total_frames,
                        console_errors=list(console_errors),
                        page_title=title,
                        engine="playwright",
                    )

                frames.append(await _snap(0, caption or f"Initial view ({viewport})"))

                for step_i, act in enumerate(actions, start=1):
                    atype = str(act.get("type") or "").lower().strip()
                    selector = str(act.get("selector") or "").strip()
                    value = str(act.get("value") or "")
                    label = str(act.get("label") or f"{atype} {selector}".strip())
                    try:
                        if atype == "click" and selector:
                            await page.locator(selector).first.click(timeout=5000)
                        elif atype == "fill" and selector:
                            await page.locator(selector).first.fill(value, timeout=5000)
                        elif atype == "scroll":
                            delta_y = int(act.get("y") or 500)
                            await page.mouse.wheel(0, delta_y)
                        elif atype == "wait":
                            ms = max(100, min(int(act.get("ms") or 600), 5000))
                            await page.wait_for_timeout(ms)
                        await page.wait_for_timeout(450)
                    except Exception as step_err:
                        console_errors.append(f"[action:{label}] {step_err}")
                    frames.append(await _snap(step_i, label))
            finally:
                await browser.close()
        return frames

    async def _capture_browser_cli(
        self,
        *,
        url: str,
        viewport: str,
        width: int,
        height: int,
        wait_ms: int,
        caption: str,
    ) -> list[CapturedFrame]:
        binary = _find_chromium_binary()
        if not binary:
            raise RuntimeError(
                "No headless browser found on this RDP. Install Playwright (`pip install playwright && playwright install chromium`) or Microsoft Edge/Chrome."
            )
        self.screenshots_dir.mkdir(parents=True, exist_ok=True)
        sid = uuid.uuid4().hex[:10]
        fname = f"ui_{int(time.time())}_{sid}.png"
        fpath = self.screenshots_dir / fname

        args = [
            binary,
            "--headless=new",
            "--disable-gpu",
            "--no-sandbox",
            "--hide-scrollbars",
            f"--window-size={width},{height}",
            f"--virtual-time-budget={max(1000, wait_ms + 1500)}",
            f"--screenshot={fpath}",
            url,
        ]
        kwargs: dict[str, Any] = {}
        if platform.system().lower() == "windows":
            flags = getattr(subprocess, "CREATE_NO_WINDOW", 0)
            if flags:
                kwargs["creationflags"] = flags

        proc = await asyncio.create_subprocess_exec(
            *args,
            stdout=asyncio.subprocess.PIPE,
            stderr=asyncio.subprocess.PIPE,
            **kwargs,
        )
        try:
            _, stderr_b = await asyncio.wait_for(proc.communicate(), timeout=25.0)
        except asyncio.TimeoutError:
            proc.kill()
            raise RuntimeError("Headless browser screenshot timed out after 25s.")

        if not fpath.is_file() or fpath.stat().st_size == 0:
            err_tail = stderr_b.decode("utf-8", errors="replace").strip()[-300:]
            raise RuntimeError(f"Browser CLI screenshot failed: {err_tail or 'empty output'}")

        return [
            CapturedFrame(
                screenshot_id=sid,
                filename=fname,
                file_path=fpath,
                url=url,
                viewport=viewport,
                width=width,
                height=height,
                caption=caption or f"Rendered UI ({viewport})",
                frame_index=0,
                total_frames=1,
                console_errors=[],
                page_title="",
                engine=Path(binary).stem.lower(),
            )
        ]
