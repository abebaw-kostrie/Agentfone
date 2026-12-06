# Agentfone Server

Fast, sandboxed **Python 3.11+ FastAPI** autonomous coding agent server for Windows (PowerShell), Windows RDP, WSL2 Ubuntu Linux, native Linux/macOS, and Docker.

> For the complete step-by-step installation, **Tailscale Serve HTTPS** walkthrough, full `.env` reference, MCP setup, and troubleshooting guide, see:
> - [`../docs/INSTALLATION.md`](../docs/INSTALLATION.md)
> - [`../docs/CONFIGURATION.md`](../docs/CONFIGURATION.md)
> - [`../docs/USAGE_AND_COMMANDS.md`](../docs/USAGE_AND_COMMANDS.md)

---

## Quick Start

### Windows / Windows RDP (PowerShell)
```powershell
cd server
Copy-Item .env.example .env
# Edit .env with LLM_BASE_URL, LLM_API_KEY, LLM_MODEL, ENVO_AUTH_TOKEN, and ENVO_WORKSPACE_ROOT

Set-ExecutionPolicy -Scope Process -ExecutionPolicy Bypass
.\start_windows.ps1
```

For an always-on 24/7 Windows background service (survives RDP disconnects & reboots), run in **Administrator PowerShell**:
```powershell
.\install_24_7_windows.ps1   # Install & start 24/7 Scheduled Task
.\logs_windows.ps1           # Inspect live status & logs
.\uninstall_24_7_windows.ps1 # Remove Scheduled Task
```

### Linux / macOS / WSL2
```bash
cd server
cp .env.example .env
# Edit .env
chmod +x start_linux.sh
./start_linux.sh
```

For a 24/7 Linux `systemd` service, customize `envo-agent.service` and install it:
```bash
sudo cp envo-agent.service /etc/systemd/system/agentfone.service
sudo systemctl daemon-reload
sudo systemctl enable --now agentfone
```

### Expose Privately Over HTTPS with Tailscale Serve
```bash
tailscale serve --bg http://127.0.0.1:8765
tailscale serve status
```
Enable **MagicDNS** and **HTTPS Certificates** at [login.tailscale.com/admin/dns](https://login.tailscale.com/admin/dns), install Tailscale on your Android phone with the same account, and paste the printed `https://<host>.ts.net` URL + `ENVO_AUTH_TOKEN` into the Agentfone Android Setup screen.

---

## Local Verification Tools

```bash
# Activate virtual environment first:
#   Windows: .\.venv\Scripts\Activate.ps1
#   Linux:   source .venv/bin/activate

pytest -v             # Run automated security, schema, and API tests
python cli.py         # Interactive terminal client directly on the host
python benchmark.py   # Benchmark LLM TTFT and token throughput
```
