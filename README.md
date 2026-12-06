# Agentfone

[![License](https://img.shields.io/badge/License-Apache_2.0-blue.svg)](LICENSE)
[![Android](https://img.shields.io/badge/Android-Jetpack_Compose-3DDC84?logo=android&logoColor=white)](app/)
[![Python](https://img.shields.io/badge/Python-3.11+-3776AB?logo=python&logoColor=white)](server/)

**Agentfone** is an open-source, self-hosted autonomous coding agent platform that pairs a dark-terminal **Android Jetpack Compose** remote-control app (`app/`) with a high-speed, sandboxed **Python 3.11+ FastAPI** agent server (`server/`) running on Windows, Windows RDP, Linux, WSL2, or Docker.

Control a real coding agent on your PC or remote server straight from your phone—with live streaming responses, interactive colored diffs, headless UI inspection, live web previews, checkpoints & `/undo`, custom project instructions (`ENVO.md`), hands-free voice coding, MCP tools, and any OpenAI-compatible LLM backend.

---

## Documentation Index

| Document | What It Covers |
| --- | --- |
| **[Installation & Tailscale Setup](docs/INSTALLATION.md)** | Complete step-by-step install for Windows/RDP (24/7 service), WSL2, Linux/systemd, Docker, **Tailscale Serve HTTPS**, Caddy TLS, and Android APK setup |
| **[Configuration Reference](docs/CONFIGURATION.md)** | Every `server/.env` variable, OpenAI/DeepSeek/OpenRouter/Ollama recipes, `.envo/settings.json` rules/hooks/MCP servers, and `ENVO.md` custom instructions |
| **[Usage, Commands & Troubleshooting](docs/USAGE_AND_COMMANDS.md)** | All 30+ slash commands, built-in tool suite, Live Preview, Agentfone Voice, Fast vs. Think modes, and troubleshooting FAQ |
| **[Server Reference](server/README.md)** | Server-side scripts, CLI mode, benchmark tool, and test suite |
| **[Security Policy](SECURITY.md)** | Hardening checklist, sandbox model, and vulnerability reporting |
| **[Contributing](CONTRIBUTING.md)** | Dev setup, coding conventions, and PR checklist |

---

## Architecture

```text
Agentfone Android App (Kotlin · Jetpack Compose · Material 3 · Room · OkHttp WSS)
        │  Encrypted WSS + HTTPS (Bearer Auth via Tailscale Serve / Caddy TLS)
        ▼
Agentfone Server (Python 3.11+ · FastAPI · uvicorn · aiosqlite · Persistent Shell)
        │  Pooled Async OpenAI-Compatible HTTPS (API keys stay on the host)
        ▼
Any OpenAI-Compatible LLM (OpenAI · DeepSeek · OpenRouter · Ollama · vLLM · Relays)
```

---

## Key Features

### Autonomous Agent Server (`server/`)
- **Dynamic Multi-Model & Dual-Mode Engine**: Switch live between **Fast** and **Think** modes, and between **Agentfone Flash** (`LLM_MODEL`) and **Agentfone Pro** (`LLM_PLANNER_MODEL`)—automatically synced from `server/.env`.
- **Complete Coding Tool Suite**: `read_file` (batched & outline-first), `read_symbol`, `apply_patch` (atomic multi-file edits), `edit_file`, `write_file`, `list_dir`, `glob`, `search` (ripgrep + Python fallback), persistent PowerShell/Bash `run_command`, background `task_start`/`task_output`/`task_kill`, `git_helper`, `web_fetch`/`web_search`, `propose_plan`, `todo_write`, `spawn_subagent`, PDF/DOCX/XLSX/PPTX/ZIP export tools, and **MCP** (`stdio` / `http` / `sse`) servers.
- **Live Web Previews & Visual UI Inspection**: Proxy local dev servers (`3000`, `5173`, `8000`, `8080`, etc.) or serve static HTML folders (`open_preview`) directly inside the Android app over your existing Tailscale tunnel, and inspect rendered layouts via headless browser screenshots (`inspect_preview_ui`).
- **Custom Project Instructions (`ENVO.md`)**: Edit or upload custom instructions/personas per workspace directly from the phone.
- **Defense-in-Depth Security**: `realpath` path sandboxing, non-overridable command hard deny-list, `.envo/settings.json` allow/deny rules (deny wins), secret redaction, constant-time Bearer auth with rate limiting and SQLite audit logs, and automatic checkpoints with `/undo`.

### Android Remote-Control App (`app/`)
- **Obsidian Terminal UI**: Jetpack Compose Material 3 interface with streaming Markdown, syntax-highlighted code blocks, collapsible tool cards, colored unified diffs, and live TTFT / tok/s / context usage telemetry.
- **Full Remote Workflow**: Approval bottom sheet with diff previews, Plan review (Approve / Edit / Reject), Todos, Background Tasks drawer with Kill buttons, Checkpoint `/undo` picker, Workspace File Explorer, Git Diff tab, Live Preview overlay, hands-free **Agentfone Voice**, home-screen widget, and zero-permission Photo Picker / SAF file & `ENVO.md` uploads.
- **Secure by Default**: Android Keystore AES-256-GCM encrypted token storage, optional Biometric lock, HTTPS-only enforcement, Room offline cache, and sequenced WebSocket replay on reconnect.

---

## Step-by-Step Installation (With Tailscale)

> Want the full deep-dive (WSL2, Linux `systemd`, Docker, Caddy, troubleshooting)? See [`docs/INSTALLATION.md`](docs/INSTALLATION.md).

### Step 1 — Clone & Configure `server/.env`

On your Windows PC / RDP or Linux machine (requires **Python 3.11+** and **Git**):

```bash
git clone https://github.com/<your-username>/agentfone.git
cd agentfone/server
```

Copy `.env.example` to `.env`:
- **Windows PowerShell:** `Copy-Item .env.example .env`
- **Linux / macOS / WSL2:** `cp .env.example .env`

Generate a strong random `ENVO_AUTH_TOKEN`:
- **Windows PowerShell:** `[Convert]::ToHexString((1..32 | ForEach-Object { Get-Random -Maximum 256 }))`
- **Linux / macOS / WSL2:** `openssl rand -hex 32`

Edit `server/.env`:
```env
LLM_BASE_URL=https://api.deepseek.com/v1     # Or OpenAI / OpenRouter / Ollama / custom relay
LLM_API_KEY=sk-your-api-key-here             # Stays ONLY on your host machine
LLM_MODEL=deepseek-chat                      # Shown as "Agentfone Flash"
LLM_PLANNER_MODEL=deepseek-reasoner          # Shown as "Agentfone Pro"

ENVO_AUTH_TOKEN=paste-your-64-char-random-token-here
ENVO_WORKSPACE_ROOT=C:\Users\YourName\Projects
ENVO_HOST=127.0.0.1
ENVO_PORT=8765
```

| Provider | `LLM_BASE_URL` | Example `LLM_MODEL` |
| --- | --- | --- |
| **OpenAI** | `https://api.openai.com/v1` | `gpt-4.1-mini` / `gpt-4.1` |
| **DeepSeek** | `https://api.deepseek.com/v1` | `deepseek-chat` / `deepseek-reasoner` |
| **OpenRouter** | `https://openrouter.ai/api/v1` | `anthropic/claude-sonnet-4` |
| **Ollama (Local)** | `http://127.0.0.1:11434/v1` | `qwen2.5-coder:32b` |

---

### Step 2 — Start the Agentfone Server

**Windows / Windows RDP (foreground test):**
```powershell
Set-ExecutionPolicy -Scope Process -ExecutionPolicy Bypass
.\start_windows.ps1
```

**Windows / Windows RDP (24/7 always-on background service, survives RDP disconnect):**
Run in **Administrator PowerShell** inside `server/`:
```powershell
Set-ExecutionPolicy -Scope Process -ExecutionPolicy Bypass
.\install_24_7_windows.ps1
```
*(Check logs anytime with `.\logs_windows.ps1`, remove with `.\uninstall_24_7_windows.ps1`.)*

**Linux / macOS / WSL2:**
```bash
chmod +x start_linux.sh
./start_linux.sh
```
*(For 24/7 Linux background operation, install `server/envo-agent.service` — see [`docs/INSTALLATION.md`](docs/INSTALLATION.md#option-c-native-linux--macos--systemd).)*

**Docker:**
```bash
docker build -t agentfone-server .
docker run -d --name agentfone --restart unless-stopped \
  -p 127.0.0.1:8765:8765 --env-file .env \
  -v /path/to/projects:/workspace -e ENVO_WORKSPACE_ROOT=/workspace \
  agentfone-server
```

---

### Step 3 — Expose Securely with Tailscale (Zero Open Ports)

**Tailscale Serve** gives your server a private, trusted `https://<machine>.<tailnet>.ts.net` URL reachable **only** by your own signed-in devices—with automatic TLS and WebSocket (`wss://`) support.

1. **Install Tailscale on your host machine** and sign in:
   - **Windows:** [tailscale.com/download/windows](https://tailscale.com/download/windows) or `winget install Tailscale.Tailscale`
   - **Linux / WSL2:** `curl -fsSL https://tailscale.com/install.sh | sh && sudo tailscale up`
2. **Enable MagicDNS & HTTPS Certificates** (one-time):
   - Open [login.tailscale.com/admin/dns](https://login.tailscale.com/admin/dns)
   - Turn on **MagicDNS** and click **Enable HTTPS** under **HTTPS Certificates**.
3. **Start Tailscale Serve** on your host machine (while Agentfone listens on `127.0.0.1:8765`):
   ```bash
   tailscale serve --bg http://127.0.0.1:8765
   ```
   *(If Tailscale prints a one-time approval URL for Serve, open it, click **Enable**, and run the command again.)*
4. **Copy the printed HTTPS URL** (e.g., `https://my-pc.tail12345.ts.net`) and verify:
   ```bash
   tailscale serve status
   curl https://my-pc.tail12345.ts.net/health
   ```
5. **Install Tailscale on your Android phone** (Google Play Store), sign in to the **same Tailscale account**, and turn the VPN toggle **ON**.

---

### Step 4 — Install & Connect the Android App

1. Download the APK from **GitHub Releases**, or build it from source (JDK 21 + Android SDK):
   ```bash
   ./gradlew :app:assembleDebug
   ```
2. Open **Agentfone** → **Setup** tab:
   - **Server URL:** `https://my-pc.tail12345.ts.net` *(your Tailscale Serve URL)*
   - **Bearer Auth Token:** your `ENVO_AUTH_TOKEN` from `server/.env`
3. Tap **Test Connection** → verify the green connected badge → tap **Save & Open Sessions**.

---

## Security Notice

Because Agentfone runs shell commands and modifies files on your host machine:
- **Never** expose port `8765` over plain HTTP to the public internet.
- Keep `ENVO_HOST=127.0.0.1` behind **Tailscale Serve** or a **Caddy/nginx HTTPS proxy**.
- Keep `LLM_API_KEY` strictly in `server/.env`—never copy it to your phone.

See [`SECURITY.md`](SECURITY.md) for the full security model and responsible disclosure instructions.

---

## Contributing & License

Contributions are welcome—see [`CONTRIBUTING.md`](CONTRIBUTING.md).

Licensed under the **Apache License 2.0**. See [`LICENSE`](LICENSE) for full terms.
