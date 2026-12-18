"""Personal AI — a local-first personal assistant built on OpenJarvis primitives.

This package wires together vendored OpenJarvis modules (sessions, memory,
prompt building, skills, inference engines) behind a small FastAPI service.
"""

from __future__ import annotations

import os
import sys
from pathlib import Path

# Repository root (…/AFTER-EFFECTS-MOBILE-STUDIO)
ROOT = Path(__file__).resolve().parent.parent

# All runtime state (sessions.db, facts.jsonl, SOUL.md, settings.json) lives
# here so the workspace stays the single source of truth. Honor an explicit
# OPENJARVIS_HOME override first (tests point it at a temp dir), otherwise
# default to <repo>/data.
_env_home = os.environ.get("OPENJARVIS_HOME")
DATA_DIR = Path(_env_home).expanduser() if _env_home else (ROOT / "data")
DATA_DIR.mkdir(parents=True, exist_ok=True)

# OPENJARVIS_HOME must be set BEFORE any openjarvis import resolves paths.
os.environ.setdefault("OPENJARVIS_HOME", str(DATA_DIR))

# The vendored OpenJarvis package lives in vendor/.
_vendor = str(ROOT / "vendor")
if _vendor not in sys.path:
    sys.path.insert(0, _vendor)

__all__ = ["ROOT", "DATA_DIR"]
