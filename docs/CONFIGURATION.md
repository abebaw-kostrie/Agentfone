# Agentfone Configuration Reference

This document covers every environment variable in `server/.env`, LLM provider setups, `.envo/settings.json` security/hooks/MCP configuration, and `ENVO.md` custom instructions.

---

## 1. Environment Variables (`server/.env`)

All server configuration lives in `server/.env` (copied from `server/.env.example`). Restart the server after editing `.env`—the Android app automatically fetches updated model names on reconnect.

### LLM Provider & Failover

| Variable | Default | Description |
| --- | --- | --- |
| `LLM_BASE_URL` | `https://api.openai.com/v1` | Any OpenAI-compatible API base URL (`/chat/completions` or `/responses`). |
| `LLM_API_KEY` | *(empty)* | Your provider API key. Stays strictly on the host machine. |
| `LLM_MODEL` | *(empty)* | Primary daily coding model — shown in the app as **Agentfone Flash**. |
| `LLM_PLANNER_MODEL` | *(empty)* | Optional heavier reasoning/planning model — shown as **Agentfone Pro**. |
| `LLM_FALLBACK_BASE_URL` | *(empty)* | Optional backup relay URL for automatic failover on 429/5xx/stalled streams. |
| `LLM_FALLBACK_API_KEY` | *(empty)* | API key for the backup relay (defaults to `LLM_API_KEY` if blank). |
| `LLM_FALLBACK_MODEL` | *(empty)* | Optional backup model ID on the fallback relay. |

### Provider Examples

**OpenAI**
```env
LLM_BASE_URL=https://api.openai.com/v1
LLM_API_KEY=sk-...
LLM_MODEL=gpt-4.1-mini
LLM_PLANNER_MODEL=gpt-4.1
```

**DeepSeek**
```env
LLM_BASE_URL=https://api.deepseek.com/v1
LLM_API_KEY=sk-...
LLM_MODEL=deepseek-chat
LLM_PLANNER_MODEL=deepseek-reasoner
```

**OpenRouter**
```env
LLM_BASE_URL=https://openrouter.ai/api/v1
LLM_API_KEY=sk-or-...
LLM_MODEL=anthropic/claude-sonnet-4
LLM_PLANNER_MODEL=openai/o3
```

**Local Ollama**
```env
LLM_BASE_URL=http://127.0.0.1:11434/v1
LLM_API_KEY=ollama
LLM_MODEL=qwen2.5-coder:32b
LLM_PLANNER_MODEL=deepseek-r1:32b
```

---

### Server, Auth & Sandbox

| Variable | Default | Description |
| --- | --- | --- |
| `ENVO_AUTH_TOKEN` | *(empty)* | Bearer token required on all API & WebSocket calls. Generate with `openssl rand -hex 32`. |
| `ENVO_WORKSPACE_ROOT` | `.` | Root directory the agent is sandboxed inside by default. |
| `ENVO_FULL_RDP_ACCESS` | `false` | Set `true` **only** on a private personal machine if you want file tools to browse outside `ENVO_WORKSPACE_ROOT`. |
| `ENVO_PERMISSION_MODE` | `ask` | Default approval policy: `ask`, `accept-edits`, `plan`, or `auto`. |
| `ENVO_SHELL` | `auto` | Shell backend for `run_command`: `auto`, `powershell`, `bash`, or `wsl`. |
| `ENVO_HOST` | `127.0.0.1` | Bind address. Keep `127.0.0.1` when using Tailscale Serve or Caddy. |
| `ENVO_PORT` | `8765` | Local TCP port the FastAPI server listens on. |
| `ENVO_DB_PATH` | `./.envo/envo.db` | SQLite database file storing sessions, messages, checkpoints, and audit logs. |

---

### Reasoning, Context & Performance Tuning

| Variable | Default | Description |
| --- | --- | --- |
| `ENVO_TOOL_MODE` | `native` | `native` (OpenAI function calling) or `prompt` (JSON code-block fallback for models without tool calling). |
| `ENVO_THINKING_ENABLED` | `false` | Default reasoning mode (`false` = **Fast**, `true` = **Think**). Toggle live in the app header or via `/think` / `/fast`. |
| `ENVO_AUTO_ADAPTIVE_THINKING` | `true` | When Think mode is ON, uses deep reasoning on complex steps/errors and stays lean on clean routine tool follow-ups. |
| `ENVO_MAX_CONTEXT_TOKENS` | `32000` *(64000 in `.env.example`)* | Context ceiling before auto-compaction triggers. |
| `ENVO_MIN_CONTEXT_TOKENS` | `8000` *(12000 in `.env.example`)* | Minimum floor when dynamic context scaling selects Light tier. |
| `ENVO_DYNAMIC_CONTEXT_BUDGET` | `true` | Scales context budget by task complexity (`light` / `balanced` / `full`). |
| `ENVO_AUTO_CONTEXT_PRUNING` | `true` | Automatically compacts older turns into a Memory Bank summary near the prune ratio. |
| `ENVO_PRUNE_TRIGGER_RATIO` | `0.70` | Context usage ratio at which between-turn auto-compaction triggers. |
| `ENVO_PRUNE_KEEP_RECENT_BLOCKS` | `6` | Number of recent message blocks preserved verbatim during compaction. |
| `ENVO_DEFERRED_TOOL_SEARCH` | `true` | Keeps core tool schemas compact and loads specialized/MCP tools on demand via `tool_search` + `call_tool`. |
| `ENVO_MAX_ITERATIONS` | `100` | Maximum tool-loop iterations per user turn. |
| `ENVO_MAX_RUN_COMMANDS_PER_TURN` | `0` | Optional cap on shell commands per turn (`0` = unlimited). |
| `ENVO_MAX_TURN_COST_USD` | `0.0` | Optional per-turn USD spend guardrail (`0` = unlimited; adjust live with `/budget`). |
| `ENVO_FAST_MAX_OUTPUT_TOKENS` | `0` | Optional output token cap in Fast mode (`0` = unlimited). |
| `ENVO_EDIT_MAX_OUTPUT_TOKENS` | `0` | Optional output token cap during edits (`0` = unlimited). |
| `ENVO_THINK_MAX_OUTPUT_TOKENS` | `0` | Optional output token cap in Think mode (`0` = unlimited). |
| `ENVO_TOOL_OUTPUT_MAX_CHARS` | `4500` | Max inline characters returned from a single tool call before truncation/offloading. |
| `ENVO_CONTEXT_MODE_OFFLOAD_CHARS` | `1200` | Offloads larger shell/search logs into local SQLite FTS5 (`out_xxxxxx`) searchable via `search_output`. |
| `ENVO_COMMAND_TIMEOUT_SEC` | `90` | Timeout in seconds for foreground `run_command` executions. |
| `ENVO_STREAM_IDLE_TIMEOUT_SEC` | `90.0` | Watchdog timeout when an upstream LLM SSE stream stalls. |
| `ENVO_POST_EDIT_DIAGNOSTICS` | `true` | Automatically runs fast syntax/lint diagnostics after file edits. |
| `ENVO_AUTO_LEARN_MEMORY` | `true` | Automatically records verified build/test facts into `ENVO.md`. |

---

## 2. Project Security, Hooks & MCP (`<workspace>/.envo/settings.json`)

Each workspace can include a `.envo/settings.json` file to configure fine-grained allow/deny rules, lifecycle hooks, verification commands, and external **Model Context Protocol (MCP)** servers.

```json
{
  "allow": [
    { "tool": "run_command", "pattern": "git status*" },
    { "tool": "run_command", "pattern": "git diff*" },
    { "tool": "run_command", "pattern": "pytest*" },
    { "tool": "run_command", "pattern": "npm test*" }
  ],
  "deny": [
    { "tool": "run_command", "pattern": "*git push --force*" },
    { "tool": "write_file", "pattern": "*.pem" }
  ],
  "sensitive_path_allowlist": [
    ".env.example"
  ],
  "verify_commands": [
    "pytest -q"
  ],
  "hooks": {
    "PreToolUse": [],
    "PostToolUse": [
      {
        "command": "echo Tool finished",
        "timeout_sec": 10,
        "tools": ["write_file", "apply_patch"]
      }
    ],
    "Stop": []
  },
  "mcp_servers": [
    {
      "name": "filesystem-extra",
      "transport": "stdio",
      "command": ["npx", "-y", "@modelcontextprotocol/server-memory"],
      "env": {},
      "enabled": true
    },
    {
      "name": "remote-docs",
      "transport": "http",
      "url": "https://mcp.example.com/sse",
      "headers": {
        "Authorization": "Bearer YOUR_MCP_TOKEN"
      },
      "enabled": false
    }
  ]
}
```

### Rule Precedence
1. **Hard-coded safety deny-list** in `server/envo/security.py` (cannot be overridden).
2. **`deny` rules** in `.envo/settings.json` (always beat `allow`).
3. **`allow` rules** in `.envo/settings.json`.
4. Active session **permission mode** (`ask` / `accept-edits` / `plan` / `auto`).

After adding or modifying `mcp_servers`, type `/mcp` in chat to reload and list discovered MCP tools.

---

## 3. Custom Project Instructions (`ENVO.md`)

Place an `ENVO.md` file in the root of any project workspace to give Agentfone persistent project instructions, architecture notes, coding conventions, or a custom persona/tone.

You can manage `ENVO.md` in three ways:
1. **In-App Sheet:** Tap the `+` menu in the composer → **Project Instructions (ENVO.md)** to edit directly or **Upload `.md` / `.txt`** from your phone.
2. **Quick Rule Shortcut:** Type `# Always use TypeScript strict mode` in chat to append a permanent rule.
3. **Auto-Generate:** Type `/init` in chat to have Agentfone inspect your repo and generate a tailored `ENVO.md`.
