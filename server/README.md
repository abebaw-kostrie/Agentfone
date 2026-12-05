# Agentfone — Agent Server & Android Remote Control

Agentfone pairs a fast, sandboxed Python 3.11+ autonomous coding agent server on your **Windows RDP** (PowerShell or **WSL2 Ubuntu Linux Bash**) with a dark Obsidian Terminal **Android Jetpack Compose** remote-control app.

---

## 1. Quick Start on Windows RDP (Native PowerShell)

1. Install **Python 3.11+** (check *"Add python.exe to PATH"*), **Git for Windows**, and optionally **ripgrep** (`winget install BurntSushi.ripgrep.MSVC`).
2. Copy `.env.example` to `.env` inside `server/` and configure:
   - `LLM_BASE_URL=https://api.openai.com/v1` (or DeepSeek, OpenRouter, Ollama, or any OpenAI-compatible relay)
   - `LLM_API_KEY=<your provider API key>` (stays ONLY on your host machine — never enters the phone)
   - `ENVO_AUTH_TOKEN=<long random token>` (generate with PowerShell: `[Convert]::ToHexString((1..32 | ForEach-Object { Get-Random -Maximum 256 }))`)
   - `ENVO_WORKSPACE_ROOT=C:\path\to\your\projects`
   - `ENVO_SHELL=powershell` (or `auto`)
3. Launch the server:
   ```powershell
   cd server
   .\start_windows.ps1
   ```
4. Verify in terminal mode first (Phase 1 direct relay test):
   ```powershell
   .\.venv\Scripts\Activate.ps1
   python cli.py
   ```
5. Benchmark relay TTFT & throughput:
   ```powershell
   python benchmark.py
   ```

---

## 2. How to Install Linux Bash (WSL2 Ubuntu) on Your Windows RDP

Running Linux Bash inside Windows RDP gives you native `bash`, `ripgrep`, Unix tooling, and systemd services alongside your Windows projects.

1. Open **PowerShell as Administrator** on your Windows RDP and run:
   ```powershell
   wsl --install -d Ubuntu-24.04
   ```
   *(If your Windows RDP is an older Windows Server build where `wsl --install` is unavailable, run: `dism.exe /online /enable-feature /featurename:Microsoft-Windows-Subsystem-Linux /all /norestart` and `dism.exe /online /enable-feature /featurename:VirtualMachinePlatform /all /norestart`, then restart.)*
2. Reboot the RDP machine when prompted. Ubuntu will finish setup and ask you to create a Linux username and password.
3. Inside your new **Ubuntu (WSL2)** terminal, install Python, Git, and ripgrep:
   ```bash
   sudo apt update && sudo apt install -y python3 python3-venv python3-pip git ripgrep
   ```
4. Point `ENVO_WORKSPACE_ROOT` at a Linux path (fastest I/O, e.g. `/home/<user>/projects`) or a Windows drive mount (`/mnt/c/Users/<user>/projects`), set `ENVO_SHELL=bash`, and run:
   ```bash
   cd server
   chmod +x start_linux.sh
   ./start_linux.sh
   ```
   *Tip: You can also keep the server running natively on Windows Python and set `ENVO_SHELL=wsl` in `.env` to execute agent shell commands inside WSL2 Bash!*

---

## 3. Secure Remote Access (NEVER Expose Plain HTTP to the Internet)

Never port-forward plain HTTP (`8765`) directly on a public IP. Use one of these two encrypted setups:

### Option A — Tailscale + Tailscale Serve (Recommended, Zero Open Firewall Ports)
1. Install **Tailscale** on your Windows RDP and on your Android phone; sign in to the same tailnet.
2. Enable HTTPS Certificates in your Tailscale Admin Console -> DNS.
3. On your RDP machine (while Envo listens on `127.0.0.1:8765`), run:
   ```powershell
   tailscale serve --bg http://127.0.0.1:8765
   ```
4. Tailscale prints your private HTTPS URL (e.g., `https://my-rdp.tail1234.ts.net`). Paste that URL and your `ENVO_AUTH_TOKEN` into the Agentfone Android Setup screen!

### Option B — Caddy HTTPS Reverse Proxy (Public Domain with Automatic Let's Encrypt TLS)
```caddyfile
envo.yourdomain.com {
    reverse_proxy 127.0.0.1:8765
}
```

---

## 4. Running as a Background Service

- **Windows Service (via NSSM)**:
  ```powershell
  winget install NSSM.NSSM
  nssm install EnvoAgentGpt "C:\path\to\server\.venv\Scripts\uvicorn.exe" "envo.server:app --host 127.0.0.1 --port 8765"
  nssm set EnvoAgentGpt AppDirectory "C:\path\to\server"
  nssm start EnvoAgentGpt
  ```
- **Linux / WSL2 systemd**:
  ```bash
  sudo cp envo-agent.service /etc/systemd/system/envo-agent.service
  sudo systemctl daemon-reload
  sudo systemctl enable --now envo-agent
  ```

---

## 5. Running the Security & Server Test Suite

```bash
cd server
pytest -v
```

---

## 6. Android App Build & Screenshot Checklist

Build & run unit/Robolectric tests from the repository root:
```bash
gradle :app:assembleDebug
gradle :app:testDebugUnitTest
```

Release APK / AAB:
```bash
gradle :app:assembleRelease
```

### Android Screenshot Verification Checklist
- [ ] Setup Screen: Obsidian Terminal header, HTTPS URL input, Keystore-encrypted token field, Biometric lock switch, Test Connection badge, and Windows RDP + WSL2 Setup Guide sheet.
- [ ] Sessions Hub: Session cards with token/cost telemetry, search bar, New Session modal with remote RDP folder browser.
- [ ] Agent Console: Streaming markdown + syntax-highlighted code block with Copy button, collapsible tool call cards with duration & output, context meter, TTFT/tok/s/cost badges, slash-command autocomplete bar.
- [ ] Approval Bottom Sheet: Risk level badge (`LOW`/`MEDIUM`/`HIGH`), colored unified diff preview, Approve / Deny / Always Allow Session / Always Allow Pattern actions.
- [ ] Plan Mode & Live Todos: Plan review modal (Approve / Edit / Reject), live Todo drawer, Background Tasks & Subagents drawer with Kill buttons, Undo Checkpoint picker.
- [ ] Workspace Explorer & Git Diff: Remote directory browser, syntax-highlighted file viewer, and colored unified Git Diff screen.
