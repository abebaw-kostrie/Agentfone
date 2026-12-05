# Agentfone

[![License](https://img.shields.io/badge/License-Apache_2.0-blue.svg)](LICENSE)
[![Android](https://img.shields.io/badge/Android-Jetpack_Compose-3DDC84?logo=android&logoColor=white)](app/)
[![Python](https://img.shields.io/badge/Python-3.11+-3776AB?logo=python&logoColor=white)](server/)

**Agentfone** is an open-source, self-hosted autonomous coding agent platform that pairs a dark-terminal **Android Jetpack Compose** remote-control app (`app/`) with a high-speed, sandboxed **Python 3.11+ FastAPI** agent server (`server/`) running on Windows, Linux, WSL2, or Docker.

Control a real coding agent running on your workstation or RDP directly from your phone—with live streaming responses, interactive diffs, headless UI inspection, live web previews, checkpoints & undo, custom project instructions (`ENVO.md`), and any OpenAI-compatible LLM backend.

---

## Architecture

```text
Agentfone Android App (Kotlin · Jetpack Compose · Material 3 · Room · OkHttp WSS)
        │  Encrypted WSS + HTTPS (Bearer Auth via Tailscale Serve / Caddy TLS)
        ▼
Agentfone Server (Python 3.11+ · FastAPI · uvicorn · aiosqlite · Persistent Shell)
        │  Pooled Async OpenAI-Compatible HTTPS (API keys stay on the host)
        ▼
Any OpenAI-Compatible LLM (OpenAI · DeepSeek · OpenRouter · Ollama · vLLM · Custom Relays)
```

---

## Key Features

### Autonomous Agent Server (`server/`)
- **Multi-Model & Dual-Mode Engine**: Switch live between **Fast** and **Think** reasoning modes, and between your configured `.env` **Agentfone Flash** (`LLM_MODEL`) and **Agentfone Pro** (`LLM_PLANNER_MODEL`) models—dynamically reflected in the Android app.
- **Rich Coding Tool Suite**: `read_file` (batched & outline-first), `read_symbol`, `apply_patch` (atomic multi-file edits), `edit_file`, `write_file`, `list_dir`, `glob`, `search` (ripgrep + Python fallback), persistent PowerShell/Bash `run_command`, background `task_start`/`task_output`/`task_kill`, `git_helper`, `web_fetch`/`web_search`, `propose_plan`, `todo_write`, `spawn_subagent`, document/export tools, and **MCP** (`stdio` / `http` / `sse`) tool support.
- **Live Web Preview & Visual UI Inspection**: Serve static HTML or proxy local dev servers (`open_preview`) directly to the Android preview overlay, and inspect rendered pages via headless browser screenshots (`inspect_preview_ui`).
- **Custom Project Instructions (`ENVO.md`)**: Edit or upload custom instructions/personas per workspace directly from the phone.
- **Defense-in-Depth Security**: `realpath` path sandboxing, non-overridable command hard deny-list, `.envo/settings.json` allow/deny rules (deny wins), secret redaction, constant-time Bearer auth with rate limiting and SQLite audit logging, and automatic checkpoints with `/undo`.

### Android Remote-Control Client (`app/`)
- **Obsidian Terminal UI**: Jetpack Compose Material 3 interface with streaming Markdown, syntax-highlighted code blocks, collapsible tool cards, colored unified diffs, and live TTFT / tok/s / context usage telemetry.
- **Interactive Control**: Approval bottom sheet with diff previews, Plan review (Approve / Edit / Reject), Todos, Background Tasks drawer with Kill buttons, Checkpoint `/undo` picker, Workspace File Explorer, Git Diff tab, Live Preview overlay, hands-free **Agentfone Voice**, and zero-permission Photo Picker / SAF file & `ENVO.md` uploads.
- **Secure by Default**: Android Keystore AES-256-GCM encrypted token storage, optional Biometric lock, HTTPS-only enforcement (with debug-only cleartext toggle), Room offline cache, and sequenced WebSocket replay on reconnect.

---

## Quick Start

### 1. Start the Agentfone Server (`server/`)

#### Windows (PowerShell)
```powershell
cd server
Copy-Item .env.example .env
# Edit .env: set LLM_BASE_URL, LLM_API_KEY, LLM_MODEL, ENVO_AUTH_TOKEN, and ENVO_WORKSPACE_ROOT
.\start_windows.ps1
```

#### Linux / macOS / WSL2
```bash
cd server
cp .env.example .env
# Edit .env with your provider key, models, auth token, and workspace path
chmod +x start_linux.sh
./start_linux.sh
```

#### Docker
```bash
cd server
cp .env.example .env
docker build -t agentfone-server .
docker run --rm -p 127.0.0.1:8765:8765 --env-file .env -v /path/to/projects:/workspace agentfone-server
```

See [`server/README.md`](server/README.md) for 24/7 Windows service installation, WSL2 setup, systemd unit configuration, and Tailscale Serve / Caddy TLS instructions.

### 2. Configure Your LLM Provider (`server/.env`)

Agentfone works with any OpenAI-compatible `/v1/chat/completions` or `/v1/responses` provider:

| Provider | `LLM_BASE_URL` | Example `LLM_MODEL` |
| --- | --- | --- |
| **OpenAI** | `https://api.openai.com/v1` | `gpt-4.1-mini` / `gpt-4.1` |
| **DeepSeek** | `https://api.deepseek.com/v1` | `deepseek-chat` / `deepseek-reasoner` |
| **OpenRouter** | `https://openrouter.ai/api/v1` | `anthropic/claude-sonnet-4` |
| **Ollama (Local)** | `http://127.0.0.1:11434/v1` | `qwen2.5-coder:32b` |

### 3. Build or Install the Android App (`app/`)

Download the latest APK from **GitHub Releases**, or build from source with JDK 21 and Android SDK:

```bash
./gradlew :app:assembleDebug
```

Open **Setup** in Agentfone, enter your encrypted server URL (e.g., `https://your-machine.tailnet.ts.net`) and `ENVO_AUTH_TOKEN`, tap **Test Connection**, and start coding.

---

## Security Notice

Because the Agentfone server executes shell commands and edits files on your host machine:
- **Never** expose `ENVO_PORT` over plain HTTP to the public internet.
- Bind to `127.0.0.1` and access remotely over **Tailscale Serve** or a **TLS reverse proxy (Caddy/nginx)**.
- Keep `LLM_API_KEY` strictly in `server/.env`—never copy it to the phone.

Read [`SECURITY.md`](SECURITY.md) for full hardening guidance and vulnerability reporting.

---

## Contributing

Contributions, bug reports, and feature ideas are welcome! Please read [`CONTRIBUTING.md`](CONTRIBUTING.md) before opening a pull request.

---

## License

Licensed under the **Apache License 2.0**. See [`LICENSE`](LICENSE) for details.
