# Security Policy

## Scope & Threat Model

Agentfone includes an autonomous agent server (`server/`) capable of reading/writing files and executing shell commands on the host machine where it is deployed. Safe deployment depends on keeping the server behind encrypted transport and strong authentication.

### Deployment Hardening Checklist
- **Never expose plain HTTP on the public internet**: Keep `ENVO_HOST=127.0.0.1` and tunnel traffic through **Tailscale Serve** or a **TLS reverse proxy (Caddy/nginx)**.
- **Use a strong `ENVO_AUTH_TOKEN`**: Generate at least 32 random bytes (`openssl rand -hex 32`) and never commit `.env`.
- **Keep `LLM_API_KEY` server-side**: The Android app never receives or stores your LLM provider key.
- **Keep sandboxing enabled**: Leave `ENVO_FULL_RDP_ACCESS=false` and `ENVO_PERMISSION_MODE=ask` (or `accept-edits`) unless you explicitly trust the environment and want hands-free execution.
- **Review `.envo/settings.json`**: Use explicit `deny` rules (deny always overrides allow) for sensitive commands or file patterns.

## Reporting a Vulnerability

If you discover a security vulnerability (such as sandbox escape, command-filter bypass, auth bypass, or secret leakage):

1. **Do not** open a public GitHub issue with exploit details.
2. Report it privately via **GitHub Security Advisories** ("Report a vulnerability" under the repository's **Security** tab).
3. Include a clear description, affected file(s), reproduction steps, and potential impact.

We will acknowledge reports promptly and coordinate a fix before public disclosure.
