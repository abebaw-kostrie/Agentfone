#!/usr/bin/env bash
set -euo pipefail

cd "$(dirname "$0")"

if [ ! -d ".venv" ]; then
  python3 -m venv .venv
fi

# shellcheck disable=SC1091
source .venv/bin/activate
pip install --upgrade pip
pip install -r requirements.txt

if [ ! -f ".env" ]; then
  cp .env.example .env
  echo "Created .env from .env.example — edit .env with your LLM_API_KEY and ENVO_AUTH_TOKEN, then re-run."
  exit 1
fi

set -a
# shellcheck disable=SC1091
source .env
set +a

HOST="${ENVO_HOST:-127.0.0.1}"
PORT="${ENVO_PORT:-8765}"

echo "Starting Agentfone Server on ${HOST}:${PORT} (expose via Tailscale Serve or Caddy HTTPS)..."
exec uvicorn envo.server:app --host "$HOST" --port "$PORT" --ws-ping-interval 20 --ws-ping-timeout 20
