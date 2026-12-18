#!/usr/bin/env bash
# Personal AI — one-command launcher.
set -euo pipefail
cd "$(dirname "$0")"

PY=.venv/bin/python
if [ ! -x "$PY" ]; then
  echo "Creating virtualenv + installing dependencies…"
  python3 -m venv .venv
  .venv/bin/pip install --quiet -r requirements.txt
fi

export PYTHONPATH=vendor
exec "$PY" -m uvicorn app.main:app --host 0.0.0.0 --port "${PORT:-8000}" "$@"
