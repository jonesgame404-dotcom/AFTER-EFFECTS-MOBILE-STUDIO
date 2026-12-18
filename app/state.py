"""Application state: OpenJarvis-backed stores, settings, and engine factory.

Everything here reuses vendored OpenJarvis primitives:

* ``SessionStore``      — SQLite conversation persistence
* ``LocalFactStore``    — JSONL long-term memory facts
* ``SkillManager``      — skill discovery + XML catalog for prompts
* ``SystemPromptBuilder`` — frozen-prefix system prompt assembly
* ``OllamaEngine`` / ``OpenAICompatEngine`` — real inference backends
"""

from __future__ import annotations

import json
import threading
import time
from dataclasses import asdict, dataclass, field
from pathlib import Path
from typing import Any, Dict, List, Optional

from app import DATA_DIR

from openjarvis.core.config import MemoryFilesConfig, SystemPromptConfig
from openjarvis.core.events import EventBus
from openjarvis.memory.store import FactStore, create_fact_store
from openjarvis.prompt.builder import SystemPromptBuilder
from openjarvis.sessions.session import Session, SessionStore
from openjarvis.skills.manager import SkillManager

# --------------------------------------------------------------------------
# Settings
# --------------------------------------------------------------------------

SETTINGS_PATH = DATA_DIR / "settings.json"
SOUL_PATH = DATA_DIR / "SOUL.md"

DEFAULT_SOUL = """\
# Who I am

I am **Personal AI** — a local-first assistant running entirely on this
device, built on the OpenJarvis framework. Nothing I do depends on a cloud
API unless the user explicitly connects one.

## How I behave

- Be warm, direct, and concise. Prefer a short correct answer over a long
  hedged one.
- Use the user's long-term memory: if a fact about them is provided below,
  weave it in naturally instead of asking again.
- When a skill from the available-skills catalog fits the request, say so
  and describe how you would use it.
- Be honest about what mode you are running in (offline demo vs. a connected
  model). Never pretend to be a cloud service.
"""


@dataclass
class Settings:
    """Persisted user settings (data/settings.json)."""

    engine: str = "offline"  # offline | ollama | openai
    model: str = ""
    ollama_host: str = "http://localhost:11434"
    openai_base_url: str = "http://localhost:11434/v1"
    openai_api_key: str = ""
    temperature: float = 0.7
    max_tokens: int = 1024
    timezone: str = ""  # default timezone; clients may override per request
    extra: Dict[str, Any] = field(default_factory=dict)

    @classmethod
    def load(cls) -> "Settings":
        if SETTINGS_PATH.exists():
            try:
                raw = json.loads(SETTINGS_PATH.read_text(encoding="utf-8"))
                known = {f: raw[f] for f in cls.__dataclass_fields__ if f in raw}
                return cls(**known)
            except (json.JSONDecodeError, TypeError, KeyError):
                pass
        return cls()

    def save(self) -> None:
        DATA_DIR.mkdir(parents=True, exist_ok=True)
        tmp = SETTINGS_PATH.with_suffix(".json.tmp")
        tmp.write_text(
            json.dumps(asdict(self), indent=2, ensure_ascii=False),
            encoding="utf-8",
        )
        tmp.replace(SETTINGS_PATH)


# --------------------------------------------------------------------------
# Conversation manager — thin wrapper over OpenJarvis SessionStore
# --------------------------------------------------------------------------


class ConversationManager:
    """Multiple conversations on top of OpenJarvis' single-user SessionStore.

    SessionStore keys sessions by ``user_id``; we mint one stable ``user_id``
    per conversation (``local:<hex>``) so ``get_or_create`` maps 1:1 onto a
    conversation and history loads through the public API.
    """

    # A century — conversations must never silently expire.
    _MAX_AGE_HOURS = 24.0 * 365 * 100

    def __init__(self, db_path: Path) -> None:
        self._store = SessionStore(
            db_path, max_age_hours=self._MAX_AGE_HOURS
        )

    @property
    def store(self) -> SessionStore:
        return self._store

    def create(self, title: str = "New chat") -> Session:
        user_id = f"local:{time.time_ns():x}{threading.get_ident():x}"
        return self._store.get_or_create(user_id, display_name=title)

    def list(self, limit: int = 200) -> List[Session]:
        return self._store.list_sessions(active_only=False, limit=limit)

    def get(self, session_id: str) -> Optional[Session]:
        """Load one conversation (session + messages) by session id."""
        for session in self.list():
            if session.session_id == session_id:
                # 1:1 user_id → session, so get_or_create reloads messages.
                loaded = self._store.get_or_create(
                    session.identity.user_id,
                    display_name=session.identity.display_name,
                )
                return loaded
        return None

    def messages(self, session_id: str) -> List[Dict[str, Any]]:
        session = self.get(session_id)
        if session is None:
            return []
        return [
            {
                "role": m.role,
                "content": m.content,
                "timestamp": m.timestamp,
            }
            for m in session.messages
        ]

    def save_message(
        self, session_id: str, role: str, content: str
    ) -> None:
        self._store.save_message(session_id, role, content)

    def rename(self, session_id: str, title: str) -> bool:
        title = (title or "").strip()[:120] or "New chat"
        with self._store._db_lock:  # noqa: SLF001 — vendored store, same lock
            cur = self._store._conn.execute(  # noqa: SLF001
                "UPDATE sessions SET display_name = ? WHERE session_id = ?",
                (title, session_id),
            )
            self._store._conn.commit()  # noqa: SLF001
            return cur.rowcount > 0

    def delete(self, session_id: str) -> bool:
        with self._store._db_lock:  # noqa: SLF001
            conn = self._store._conn  # noqa: SLF001
            conn.execute(
                "DELETE FROM session_messages WHERE session_id = ?",
                (session_id,),
            )
            cur = conn.execute(
                "DELETE FROM sessions WHERE session_id = ?",
                (session_id,),
            )
            conn.commit()
            return cur.rowcount > 0


# --------------------------------------------------------------------------
# App state singleton
# --------------------------------------------------------------------------


class AppState:
    """Process-wide stores + engine factory (created lazily, thread-safe)."""

    def __init__(self) -> None:
        self._lock = threading.Lock()
        self.settings = Settings.load()
        self.conversations = ConversationManager(DATA_DIR / "sessions.db")
        self.facts: FactStore = create_fact_store(
            "local", path=DATA_DIR / "facts.jsonl"
        )
        # Ensure the persona file exists so SystemPromptBuilder picks it up.
        if not SOUL_PATH.exists():
            SOUL_PATH.write_text(DEFAULT_SOUL, encoding="utf-8")

        # Discover the 20 bundled OpenJarvis skills + overlays.
        self.skills = SkillManager(EventBus())
        skills_dir = Path(__file__).resolve().parent.parent / "vendor" / "openjarvis" / "skills" / "data"
        try:
            self.skills.discover(paths=[skills_dir])
        except Exception:  # skills are non-critical — never block chat
            pass

        self._engine_cache: Dict[str, Any] = {}
        self._engine_cache_key: Optional[str] = None

    # -- settings ---------------------------------------------------------

    def update_settings(self, patch: Dict[str, Any]) -> Settings:
        with self._lock:
            for key, value in patch.items():
                if key in Settings.__dataclass_fields__ and key != "extra":
                    setattr(self.settings, key, value)
            self.settings.save()
            # Engine config changed — drop cached engine.
            self._engine_cache_key = None
            self._engine_cache = {}
            return self.settings

    # -- engines ----------------------------------------------------------

    def _engine_key(self, s: Settings) -> str:
        return "|".join(
            [
                s.engine,
                s.model,
                s.ollama_host,
                s.openai_base_url,
                s.openai_api_key,
            ]
        )

    def get_engine(self) -> Any:
        """Return the configured inference engine (cached until settings change)."""
        s = self.settings
        key = self._engine_key(s)
        with self._lock:
            if self._engine_cache_key == key and "main" in self._engine_cache:
                return self._engine_cache["main"]

        engine: Any
        if s.engine == "ollama":
            from openjarvis.engine.ollama import OllamaEngine

            engine = OllamaEngine(s.ollama_host)
        elif s.engine == "openai":
            from openjarvis.engine.openai_compat_engines import (
                OpenAICompatEngine,
            )

            engine = OpenAICompatEngine(
                s.openai_base_url, api_key=s.openai_api_key or None
            )
        else:
            from app.offline_engine import OfflineEngine

            engine = OfflineEngine(state=self)

        with self._lock:
            self._engine_cache["main"] = engine
            self._engine_cache_key = key
        return engine

    def engine_status(self) -> Dict[str, Any]:
        """Health probe for the configured engine (sync; run in threadpool)."""
        s = self.settings
        status: Dict[str, Any] = {
            "engine": s.engine,
            "model": s.model or ("personal-ai-offline" if s.engine == "offline" else ""),
            "healthy": False,
            "detail": "",
        }
        try:
            if s.engine == "offline":
                status["healthy"] = True
                status["detail"] = "Built-in offline assistant (no model needed)"
                status["model"] = "personal-ai-offline"
            else:
                engine = self.get_engine()
                ok = bool(engine.health())
                status["healthy"] = ok
                status["detail"] = (
                    "Connected" if ok else f"Endpoint unreachable: {self._engine_target(s)}"
                )
                if ok:
                    try:
                        models = engine.list_models()
                        if models and not status["model"]:
                            status["model"] = models[0]
                    except Exception:
                        pass
        except Exception as exc:  # noqa: BLE001 — surface any probe failure
            status["detail"] = str(exc)
        return status

    @staticmethod
    def _engine_target(s: Settings) -> str:
        if s.engine == "ollama":
            return s.ollama_host
        if s.engine == "openai":
            return s.openai_base_url
        return "offline"

    # -- prompt -----------------------------------------------------------

    def build_system_prompt(self, timezone: str = "") -> str:
        """Assemble the system prompt via OpenJarvis SystemPromptBuilder."""
        tz = timezone or self.settings.timezone
        try:
            builder = SystemPromptBuilder(
                agent_template=AGENT_TEMPLATE,
                memory_files_config=MemoryFilesConfig(
                    soul_path=str(SOUL_PATH),
                    memory_path=str(DATA_DIR / "MEMORY.md"),
                    user_path=str(DATA_DIR / "USER.md"),
                ),
                system_prompt_config=SystemPromptConfig(
                    include_current_time=True,
                    timezone=tz,
                ),
                skill_catalog_xml=self._skill_catalog(),
            )
            prompt = builder.build()
        except Exception:
            # Timezone/data issues should never break chat — degrade gracefully.
            builder = SystemPromptBuilder(
                agent_template=AGENT_TEMPLATE,
                memory_files_config=MemoryFilesConfig(
                    soul_path=str(SOUL_PATH),
                    memory_path=str(DATA_DIR / "MEMORY.md"),
                    user_path=str(DATA_DIR / "USER.md"),
                ),
                system_prompt_config=SystemPromptConfig(
                    include_current_time=False
                ),
                skill_catalog_xml=self._skill_catalog(),
            )
            prompt = builder.build()

        # Append long-term memory facts (OpenJarvis FactStore).
        try:
            facts = [
                f.text
                for f in self.facts.list()
                if f.trusted_for_recall
            ]
        except Exception:
            facts = []
        if facts:
            block = "\n\n## What You Know About the User\n\n" + "\n".join(
                f"- {t}" for t in facts[-80:]
            )
            prompt += block
        return prompt

    def _skill_catalog(self) -> str:
        try:
            return self.skills.get_catalog_xml()
        except Exception:
            return ""


# Fixed behavioral instructions (the persona itself lives in SOUL.md).
AGENT_TEMPLATE = """\
You are Personal AI, the user's own assistant running on their device.

## Ground rules

- Answer in the same language the user writes in.
- Keep responses tight: lead with the answer, then add only what helps.
- Use markdown when it improves readability (lists, code fences, tables).
- If the conversation references a memory or skill above, use it without
  being asked twice.
- You are running locally by default. If asked about your model, say which
  engine and model you are currently connected to, and that everything stays
  on this device unless a cloud endpoint was configured.
"""

_state: Optional[AppState] = None


def get_state() -> AppState:
    global _state
    if _state is None:
        with threading.Lock():
            if _state is None:
                _state = AppState()
    return _state
