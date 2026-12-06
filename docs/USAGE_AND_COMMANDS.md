# Agentfone Usage, Commands & Troubleshooting

Complete reference for operating Agentfone from your Android phone—including slash commands, tool capabilities, live web previews, hands-free voice coding, and solutions to common setup issues.

---

## 1. Modes & Controls

### Model Tiers (Top-Left Selector)
- **Agentfone Flash** → Maps to `LLM_MODEL` in `server/.env` (fast daily coding, edits, searches, quick fixes).
- **Agentfone Pro** → Maps to `LLM_PLANNER_MODEL` in `server/.env` (heavy architecture, deep debugging, multi-part plans).
- Any additional models discovered from your provider's `/v1/models` endpoint are also selectable on demand. Whenever you change `LLM_MODEL` or `LLM_PLANNER_MODEL` in `server/.env` and restart the server, the Android app automatically reflects the updated names.

### Fast vs. Think Toggle (Top Bar)
- **Fast (`thinking_enabled = false`)**: Disables reasoning tokens (`thinking: {"type": "disabled"}` + `enable_thinking: false` / low effort) for fast, low-cost responses.
- **Think (`thinking_enabled = true`)**: Enables step-by-step reasoning streamed into collapsible **Thought** cards. Supports auto-adaptive routing (`/think auto`) or full reasoning on every step (`/think always`).

### Permission Modes
| Mode | Behavior |
| --- | --- |
| `ask` | Prompts your phone with a risk badge & diff preview before file edits or shell commands. |
| `accept-edits` | Automatically applies file edits; asks approval before running shell commands. |
| `plan` | Read-only exploration mode; presents a structured plan card (**Approve / Edit / Reject**) before changing code. |
| `auto` | Hands-free autonomous execution (still protected by the hard safety deny-list and `.envo/settings.json` deny rules). |

---

## 2. Slash Commands & Chat Shortcuts

### Special Prefixes
- `/command` — Run a built-in slash command (autocomplete pops up as you type `/`).
- `!command` — Execute a quick shell command directly on your host machine (e.g., `!git status`).
- `#rule` — Append a permanent rule straight into the project's `ENVO.md`.

### Built-In Slash Commands

| Command | Description |
| --- | --- |
| `/review` | Run a senior code review of your current `git diff` (bugs, security, fixes). |
| `/commit` | Draft a Conventional Commit message, stage, and commit changes. |
| `/test` | Auto-detect and run project tests, then diagnose any failures. |
| `/fix` | Trace root causes of recent errors or test failures and fix cleanly. |
| `/preview` | Launch a live web preview (pass a port number or static folder path). |
| `/plan` | Enter read-only exploration mode and produce an approvable plan. |
| `/mode ask` | Require approval for edits and commands. |
| `/mode accept-edits` | Auto-approve file edits; ask before running shell commands. |
| `/mode auto` | Autonomous execution without approval popups. |
| `/think <prompt>` | One-shot deep reasoning for a single prompt. |
| `/think on` / `off` | Toggle persistent Think / Fast mode. |
| `/think auto` / `always` | Choose adaptive reasoning vs. deep reasoning on every iteration. |
| `/fast` | Shortcut to switch immediately to Fast mode. |
| `/model fast` / `planner` | Switch between **Agentfone Flash** and **Agentfone Pro**. |
| `/memory` | View or append permanent rules in `ENVO.md`. |
| `/init` | Analyze the repository and auto-generate `ENVO.md`. |
| `/context` | Inspect token breakdown & context budget (`auto` or `fixed`). |
| `/compact` | Summarize older turns into the Memory Bank to free context tokens. |
| `/undo` | Rewind workspace files and chat history to a previous checkpoint. |
| `/diff` | Print current workspace `git diff`. |
| `/todos` | View live task checklist for multi-step builds. |
| `/tasks` | Inspect or kill running background servers/tasks. |
| `/budget <usd\|off>` | View or set a per-turn USD spend guardrail. |
| `/cost` / `/audit` | View session token usage, cache hit rate, and estimated cost. |
| `/doctor` | Run instant host environment diagnostics (OS, Python, Git, Node, shell). |
| `/mcp` | Reload `.envo/settings.json` and list connected MCP tools. |
| `/clear` | Clear conversation history for the current session. |
| `/help` | Show all slash commands. |

---

## 3. Built-In Agent Tool Suite

### Core Tools (Always Loaded)
- `read_file` — Single or batched (up to 6 files) reader with automatic outline mode for large files.
- `read_symbol` — Jump straight to exact class/method/function definitions without reading whole files.
- `apply_patch` — Atomic multi-file create/update/delete patcher (zero extra LLM cost, minimal token overhead).
- `edit_file` / `multi_edit` / `write_file` — Targeted single-file edits and new file creation.
- `list_dir` / `glob` / `search` — Fast directory tree, file pattern matching, and ripgrep/regex code search.
- `run_command` — Persistent PowerShell or Bash session with streaming output and clean cancellation.
- `search_output` — Query offloaded large command/tool logs (`out_xxxxxx`) on demand.
- `tool_search` / `call_tool` — On-demand discovery & invocation gateway for specialized and MCP tools.

### Specialized & Deferred Tools
- **Live Preview & UI Inspection:** `open_preview` (proxies localhost dev servers or serves static folders to your phone), `inspect_preview_ui` (headless Chromium/Edge screenshots + console error capture).
- **Background Tasks:** `task_start`, `task_list`, `task_output`, `task_kill` (for dev servers, watchers, bots).
- **Git & Files:** `git_helper`, `delete_file`, `move_file`, `repo_map`.
- **Web & Research:** SSRF-protected `web_fetch`, `web_search`, and read-only `spawn_subagent`.
- **Documents & Exports:** `read_document`, `generate_pdf`, `generate_docx`, `generate_xlsx`, `generate_pptx`, `generate_csv`, `generate_html_report`, `create_zip`, `deliver_file` (delivers downloadable artifact cards directly to `Downloads/Agentfone` on your phone).
- **Planning & Tracking:** `propose_plan`, `todo_write`.
- **External MCP Tools:** Any `mcp__<server>__<tool>` configured in `.envo/settings.json`.

---

## 4. Live Preview & Hands-Free Voice

- **Live Preview Overlay:** Tap the globe icon in the top bar (or ask Agentfone to build & preview a web app). Agentfone automatically proxies localhost dev ports (e.g., `3000`, `5173`, `8000`, `8080`) or static HTML folders securely over your existing Tailscale HTTPS connection—no extra ports to open.
- **Agentfone Voice:** Tap the waveform icon in the composer for hands-free voice coding. Speak naturally, say `"stop"` to cancel, or `"exit voice"` to close.
- **Home Screen Widget:** Add the **Agentfone** Android widget for live agent status, active preview shortcut, and one-tap prompt launch.

---

## 5. Troubleshooting

### Tailscale & Connectivity

| Symptom | Cause & Fix |
| --- | --- |
| `tailscale serve` asks to enable Serve or HTTPS | Open [login.tailscale.com/admin/dns](https://login.tailscale.com/admin/dns), enable **MagicDNS** and **HTTPS Certificates**, and approve the one-time Serve link printed in your terminal. |
| Android Setup says **Connection failed / Timeout** | 1) Confirm **Tailscale VPN is ON** on your phone. 2) Confirm `tailscale serve status` shows `proxy http://127.0.0.1:8765`. 3) Confirm the server is running (`curl http://127.0.0.1:8765/health` on the host). |
| Android blocks `http://` URL | HTTPS is enforced by default. Use your `https://<host>.ts.net` Tailscale Serve URL. (Only enable **Allow Debug HTTP** in Setup for local LAN testing on debug builds.) |
| `401 Unauthorized` | The token in the Android Setup screen does not exactly match `ENVO_AUTH_TOKEN` in `server/.env`. Check for stray spaces/newlines and restart the server after changing `.env`. |

### Windows & Server Runtime

| Symptom | Cause & Fix |
| --- | --- |
| PowerShell says `running scripts is disabled on this system` | Run `Set-ExecutionPolicy -Scope Process -ExecutionPolicy Bypass` in that PowerShell window before `.\start_windows.ps1` or `.\install_24_7_windows.ps1`. |
| Server stops when closing Remote Desktop (RDP) | Install the always-on background task using **Administrator PowerShell**: `.\install_24_7_windows.ps1`, and check status with `.\logs_windows.ps1`. |
| Updated `LLM_MODEL` in `.env` still shows old name in app | Restart the Agentfone server so it reloads `.env`, then tap **Test Connection** or reconnect in the app. |
| `SyntaxError` on Windows after copying files | Ensure files are saved as UTF-8 / pure ASCII (all `server/envo/*.py` files in this repo are strictly 7-bit ASCII). |

### LLM Provider & Relay Issues

| Symptom | Cause & Fix |
| --- | --- |
| Thinking appears even in **Fast** mode | Agentfone sends both `thinking: {"type": "disabled"}` and `enable_thinking: false` and auto-probes alternate dialects. If thinking still streams, that specific model alias on your relay forces thinking server-side—switch `LLM_MODEL` to a non-reasoning model. |
| `Relay HTTP 400` on `tool_use_id` or `reasoning_content` | Make sure you are running the latest `server/envo/llm_client.py` and `server/envo/tools.py`, which normalize tool JSON schemas (`required: []`), fill non-empty `reasoning_content` when switching Fast/Think mid-chat, and auto-recover mismatched tool IDs. |
| Model does not support native tool calling | Set `ENVO_TOOL_MODE=prompt` in `server/.env` and restart the server. |
