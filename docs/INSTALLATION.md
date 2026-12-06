# Agentfone Installation & Tailscale Setup Guide

This guide walks you through installing the **Agentfone Server** on Windows (including Windows RDP), Linux, WSL2, or Docker, securing it with **Tailscale HTTPS** (zero open firewall ports), and connecting the **Agentfone Android App**.

---

## Table of Contents

1. [Prerequisites](#1-prerequisites)
2. [Clone the Repository](#2-clone-the-repository)
3. [Configure `server/.env`](#3-configure-serverenv)
4. [Start the Server](#4-start-the-server)
   - [Option A: Windows / Windows RDP (PowerShell + 24/7 Service)](#option-a-windows--windows-rdp-powershell--247-service)
   - [Option B: WSL2 Ubuntu on Windows RDP](#option-b-wsl2-ubuntu-on-windows-rdp)
   - [Option C: Native Linux / macOS + systemd](#option-c-native-linux--macos--systemd)
   - [Option D: Docker](#option-d-docker)
5. [Set Up Tailscale (Recommended Secure Remote Access)](#5-set-up-tailscale-recommended-secure-remote-access)
   - [Alternative: Caddy HTTPS Reverse Proxy (Custom Domain)](#alternative-caddy-https-reverse-proxy-custom-domain)
6. [Install & Connect the Android App](#6-install--connect-the-android-app)
7. [Verify Everything End-to-End](#7-verify-everything-end-to-end)

---

## 1. Prerequisites

### Host Machine (PC, Workstation, VPS, or Windows RDP)
- **Python 3.11 or newer** (`python --version`)
- **Git** (`git --version`)
- **Optional (recommended)**:
  - **ripgrep (`rg`)** for ultra-fast code search (`winget install BurntSushi.ripgrep.MSVC` on Windows, `sudo apt install ripgrep` on Ubuntu/Debian)
  - **Node.js 18+** / **Chrome or Edge** if you want headless browser UI screenshot inspection (`inspect_preview_ui`)
- **An LLM API Key** from any OpenAI-compatible provider (OpenAI, DeepSeek, OpenRouter, Ollama, vLLM, or custom relay)

### Android Phone
- Android 7.0 (API 24) or higher
- **Tailscale** app from Google Play Store (for private encrypted access)

---

## 2. Clone the Repository

On your host machine:

```bash
git clone https://github.com/<your-username>/agentfone.git
cd agentfone/server
```

---

## 3. Configure `server/.env`

Create your `.env` file from the template:

**Windows PowerShell:**
```powershell
Copy-Item .env.example .env
```

**Linux / macOS / WSL2:**
```bash
cp .env.example .env
```

Generate a strong random `ENVO_AUTH_TOKEN` (used by your phone to authenticate with the server):

**Windows PowerShell:**
```powershell
[Convert]::ToHexString((1..32 | ForEach-Object { Get-Random -Maximum 256 }))
```

**Linux / macOS / WSL2:**
```bash
openssl rand -hex 32
```

Open `server/.env` in any editor and fill in at minimum these 6 lines:

```env
# 1. Your LLM provider (OpenAI, DeepSeek, OpenRouter, Ollama, or custom relay)
LLM_BASE_URL=https://api.deepseek.com/v1
LLM_API_KEY=sk-your-real-api-key-here

# 2. Models shown as "Agentfone Flash" and "Agentfone Pro" in the Android app
LLM_MODEL=deepseek-chat
LLM_PLANNER_MODEL=deepseek-reasoner

# 3. Secret token shared between your server and Android app
ENVO_AUTH_TOKEN=paste-your-64-char-random-hex-token-here

# 4. Workspace folder on your host machine
ENVO_WORKSPACE_ROOT=C:\Users\YourName\Projects

# 5. Keep bound to localhost when using Tailscale Serve or Caddy
ENVO_HOST=127.0.0.1
ENVO_PORT=8765
```

> **Security rule:** `LLM_API_KEY` stays strictly on your host machine in `server/.env`. Never paste your LLM key into the phone app—the phone only needs `ENVO_AUTH_TOKEN`.

For every available `.env` option, see [`CONFIGURATION.md`](CONFIGURATION.md).

---

## 4. Start the Server

### Option A: Windows / Windows RDP (PowerShell + 24/7 Service)

#### Quick Foreground Start (for testing)
Open PowerShell in `server/` and run:

```powershell
Set-ExecutionPolicy -Scope Process -ExecutionPolicy Bypass
.\start_windows.ps1
```

`start_windows.ps1` automatically creates `.venv`, installs `requirements.txt`, validates `.env`, and launches the FastAPI server on `http://127.0.0.1:8765`.

#### 24/7 Always-On Background Service (Survives RDP Disconnects & Reboots)
To keep Agentfone running permanently even when you close Remote Desktop:

1. Open **PowerShell as Administrator** inside `server/`.
2. Run:
   ```powershell
   Set-ExecutionPolicy -Scope Process -ExecutionPolicy Bypass
   .\install_24_7_windows.ps1
   ```
   This registers a Windows Scheduled Task (`EnvoAgentGptServer`) that starts automatically at boot, restarts automatically if it crashes, never hits Windows' 72-hour task limit, and pins `tailscale serve` if Tailscale is installed.
3. Useful management scripts in `server/`:
   - **Check status & live logs:** `.\logs_windows.ps1`
   - **Uninstall background service:** `.\uninstall_24_7_windows.ps1`

---

### Option B: WSL2 Ubuntu on Windows RDP

Running inside WSL2 gives you native Linux Bash, `ripgrep`, Unix build tools, and fast filesystem I/O.

1. In **PowerShell as Administrator**, install Ubuntu:
   ```powershell
   wsl --install -d Ubuntu-24.04
   ```
   *(On older Windows Server builds without `wsl --install`, enable the features manually: `dism.exe /online /enable-feature /featurename:Microsoft-Windows-Subsystem-Linux /all /norestart` and `dism.exe /online /enable-feature /featurename:VirtualMachinePlatform /all /norestart`, then reboot.)*
2. Open your **Ubuntu (WSL2)** terminal and install dependencies:
   ```bash
   sudo apt update && sudo apt install -y python3 python3-venv python3-pip git ripgrep curl
   ```
3. In `server/.env`, set:
   ```env
   ENVO_WORKSPACE_ROOT=/home/youruser/projects
   ENVO_SHELL=bash
   ```
   *(Tip: You can also run the server natively on Windows Python and set `ENVO_SHELL=wsl` in `.env` to execute shell commands inside WSL2.)*
4. Launch the server:
   ```bash
   cd server
   chmod +x start_linux.sh
   ./start_linux.sh
   ```

---

### Option C: Native Linux / macOS + systemd

#### Manual Launch
```bash
cd server
chmod +x start_linux.sh
./start_linux.sh
```

#### 24/7 Linux `systemd` Service
1. Edit `server/envo-agent.service` and replace `YOUR_USER` and `/path/to/agentfone/server` with your actual Linux username and directory path.
2. Install and enable the unit:
   ```bash
   sudo cp server/envo-agent.service /etc/systemd/system/agentfone.service
   sudo systemctl daemon-reload
   sudo systemctl enable --now agentfone
   ```
3. Inspect service status & logs:
   ```bash
   sudo systemctl status agentfone
   journalctl -u agentfone -f
   ```

---

### Option D: Docker

```bash
cd server
cp .env.example .env
# Edit .env before building/running

docker build -t agentfone-server .
docker run -d \
  --name agentfone \
  --restart unless-stopped \
  -p 127.0.0.1:8765:8765 \
  --env-file .env \
  -v /path/to/your/projects:/workspace \
  -e ENVO_WORKSPACE_ROOT=/workspace \
  agentfone-server
```

---

## 5. Set Up Tailscale (Recommended Secure Remote Access)

**Tailscale Serve** gives your private machine a real, trusted **HTTPS (`https://...ts.net`)** URL that is accessible **only** to your own devices on your private WireGuard tailnet—with **zero open router/firewall ports**, automatic TLS certificates, and full WebSocket (`wss://`) support.

### Step 5.1 — Install Tailscale on Your Host Machine

- **Windows / Windows RDP:**
  Download from [tailscale.com/download/windows](https://tailscale.com/download/windows) (or run `winget install Tailscale.Tailscale`), open Tailscale from the system tray, and sign in.
- **Linux / WSL2:**
  ```bash
  curl -fsSL https://tailscale.com/install.sh | sh
  sudo tailscale up
  ```
- **macOS:**
  Install via Mac App Store or `brew install --cask tailscale`, then sign in.

Verify Tailscale is connected:
```bash
tailscale status
```

### Step 5.2 — Enable MagicDNS & HTTPS Certificates in Tailscale Admin Console

This is a **one-time** toggle in your Tailscale dashboard:

1. Open [login.tailscale.com/admin/dns](https://login.tailscale.com/admin/dns).
2. Enable **MagicDNS** (usually on by default).
3. Scroll down to **HTTPS Certificates** and click **Enable HTTPS**.

### Step 5.3 — Expose Agentfone Privately Over HTTPS with `tailscale serve`

Make sure the Agentfone server is running locally on `127.0.0.1:8765`, then run this single command on your host machine:

```bash
tailscale serve --bg http://127.0.0.1:8765
```

> **Note:** The first time you run `tailscale serve`, Tailscale may print a one-time approval URL (`https://login.tailscale.com/f/serve?...`). Open it in your browser and click **Enable** to allow Serve on your tailnet, then re-run `tailscale serve --bg http://127.0.0.1:8765`.

Tailscale will print your private HTTPS URL, for example:
```text
Available within your tailnet:

https://my-workstation.tail12345.ts.net/
|-- proxy http://127.0.0.1:8765

Serve started and running in the background.
```

### Step 5.4 — Verify Tailscale Serve & Health Endpoint

Check the active serve rule:
```bash
tailscale serve status
```

Test the health endpoint over HTTPS (replace with your `.ts.net` URL):
```bash
curl https://my-workstation.tail12345.ts.net/health
```
You should receive JSON containing `"status": "ok"`, your configured `fast_model`, `planner_model`, and `shell`.

> **Tip:** To stop or change the Tailscale Serve mapping later, run `tailscale serve reset`.

### Step 5.5 — Install Tailscale on Your Android Phone

1. Install **Tailscale** from the Google Play Store.
2. Sign in with the **exact same Tailscale account** used on your host machine.
3. Toggle the Tailscale VPN switch **ON** (key/VPN icon appears in your Android status bar).

---

### Alternative: Caddy HTTPS Reverse Proxy (Custom Domain)

If you prefer exposing Agentfone on your own domain instead of Tailscale, use **Caddy** for automatic Let's Encrypt TLS:

```caddyfile
agentfone.yourdomain.com {
    reverse_proxy 127.0.0.1:8765
}
```

Never expose port `8765` directly over plain HTTP on a public IP.

---

## 6. Install & Connect the Android App

### Option 1: Install Prebuilt APK (Fastest)
1. Go to the repository's **Releases** page on GitHub.
2. Download the latest `app-debug.apk` (or release APK) to your Android phone.
3. Tap the APK to install (allow "Install unknown apps" for your browser/files app if prompted).

### Option 2: Build from Source
Requires **JDK 21** and the **Android SDK** (compileSdk 36):

```bash
git clone https://github.com/<your-username>/agentfone.git
cd agentfone
./gradlew :app:assembleDebug
```

The built APK is output to:
```text
app/build/outputs/apk/debug/app-debug.apk
```

### Connect the App to Your Server
1. Ensure **Tailscale VPN is turned ON** on your Android phone.
2. Open **Agentfone** and navigate to the **Setup** tab.
3. Enter:
   - **Server URL:** `https://my-workstation.tail12345.ts.net` *(exact URL printed by `tailscale serve`, no trailing slash needed)*
   - **Bearer Auth Token:** paste your `ENVO_AUTH_TOKEN` from `server/.env`
4. Tap **Test Connection** — you should see a green connected badge with your server's shell and active model.
5. *(Optional)* Enable **Biometric App Lock** to require fingerprint/face unlock when opening Agentfone.
6. Tap **Save & Open Sessions**, create your first workspace session, and start coding!

---

## 7. Verify Everything End-to-End

You can also test the server directly from your host machine before connecting your phone:

```bash
cd server
# Activate venv first:
#   Windows: .\.venv\Scripts\Activate.ps1
#   Linux:   source .venv/bin/activate

# 1. Run automated security & unit tests
pytest -v

# 2. Test interactive terminal mode directly against your LLM
python cli.py

# 3. Benchmark time-to-first-token (TTFT) and throughput
python benchmark.py
```

Next steps:
- Configure models, hooks, and MCP servers in [`CONFIGURATION.md`](CONFIGURATION.md)
- Explore slash commands, previews, voice mode, and troubleshooting in [`USAGE_AND_COMMANDS.md`](USAGE_AND_COMMANDS.md)
