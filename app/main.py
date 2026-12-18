"""Personal AI — FastAPI server.

Reuses vendored OpenJarvis primitives (sessions, memory, skills, prompt
builder, inference engines) behind a small JSON/SSE API and serves the
single-page frontend.
"""

from __future__ import annotations

import asyncio
import json
import logging
import time
from pathlib import Path
from typing import Any, AsyncIterator, Dict, List, Optional

from fastapi import FastAPI, HTTPException, Request
from fastapi.responses import FileResponse, StreamingResponse
from fastapi.staticfiles import StaticFiles
from pydantic import BaseModel, Field, field_validator

from app import ROOT
from app.state import get_state

logging.basicConfig(level=logging.INFO)
logger = logging.getLogger("personal-ai")

app = FastAPI(title="Personal AI", version="1.0.0")

WEB_DIR = ROOT / "web"

# --------------------------------------------------------------------------
# Models
# --------------------------------------------------------------------------


class ChatIn(BaseModel):
    message: str = Field(min_length=1, max_length=32000)
    session_id: Optional[str] = None
    timezone: str = ""
    # Inline images for vision engines: data URLs ("data:image/jpeg;base64,…").
    # Kept out of persisted history — only the current turn sees them.
    images: List[str] = Field(default_factory=list)

    @field_validator("images")
    @classmethod
    def _check_images(cls, v: List[str]) -> List[str]:
        if len(v) > 4:
            raise ValueError("at most 4 images per message")
        for u in v:
            if not u.startswith("data:image/") or ";base64," not in u:
                raise ValueError("images must be data:image/...;base64 URLs")
            if len(u) > 8_000_000:
                raise ValueError("image too large (max ~6 MB each)")
        return v


class SessionCreateIn(BaseModel):
    title: str = "New chat"


class RenameIn(BaseModel):
    title: str = Field(min_length=1, max_length=120)


class MemoryIn(BaseModel):
    text: str = Field(min_length=1, max_length=500)


class SettingsIn(BaseModel):
    engine: Optional[str] = None
    model: Optional[str] = None
    ollama_host: Optional[str] = None
    openai_base_url: Optional[str] = None
    openai_api_key: Optional[str] = None
    temperature: Optional[float] = Field(None, ge=0, le=2)
    max_tokens: Optional[int] = Field(None, ge=1, le=32768)
    timezone: Optional[str] = None


# --------------------------------------------------------------------------
# Helpers
# --------------------------------------------------------------------------


def _session_dict(s: Any) -> Dict[str, Any]:
    return {
        "id": s.session_id,
        "title": s.identity.display_name if s.identity else "New chat",
        "created_at": s.created_at,
        "last_activity": s.last_activity,
        "user_id": s.identity.user_id if s.identity else "",
    }


def _sse(event: str, data: Any) -> str:
    return f"event: {event}\ndata: {json.dumps(data, ensure_ascii=False)}\n\n"


# --------------------------------------------------------------------------
# State / status
# --------------------------------------------------------------------------


@app.get("/api/state")
def api_state() -> Dict[str, Any]:
    state = get_state()
    return {
        "engine": state.engine_status(),
        "counts": {
            "conversations": len(state.conversations.list()),
            "memories": state.facts.count(),
            "skills": len(state.skills.skill_names()),
        },
        "settings": {
            "engine": state.settings.engine,
            "model": state.settings.model,
            "ollama_host": state.settings.ollama_host,
            "openai_base_url": state.settings.openai_base_url,
            "openai_api_key_set": bool(state.settings.openai_api_key),
            "temperature": state.settings.temperature,
            "max_tokens": state.settings.max_tokens,
            "timezone": state.settings.timezone,
        },
        "version": "1.0.0",
        "framework": "OpenJarvis",
    }


# --------------------------------------------------------------------------
# Conversations
# --------------------------------------------------------------------------


@app.get("/api/sessions")
def api_sessions() -> List[Dict[str, Any]]:
    state = get_state()
    sessions = state.conversations.list()
    out = []
    for s in sessions:
        d = _session_dict(s)
        d["preview"] = ""
        out.append(d)
    return out


@app.post("/api/sessions")
def api_create_session(body: SessionCreateIn) -> Dict[str, Any]:
    state = get_state()
    s = state.conversations.create(title=body.title)
    return _session_dict(s)


@app.get("/api/sessions/{session_id}/messages")
def api_session_messages(session_id: str) -> List[Dict[str, Any]]:
    state = get_state()
    return state.conversations.messages(session_id)


@app.patch("/api/sessions/{session_id}")
def api_rename_session(session_id: str, body: RenameIn) -> Dict[str, Any]:
    state = get_state()
    if not state.conversations.rename(session_id, body.title):
        raise HTTPException(404, "Conversation not found")
    return {"ok": True, "title": body.title.strip()[:120]}


@app.delete("/api/sessions/{session_id}")
def api_delete_session(session_id: str) -> Dict[str, Any]:
    state = get_state()
    if not state.conversations.delete(session_id):
        raise HTTPException(404, "Conversation not found")
    return {"ok": True}


# --------------------------------------------------------------------------
# Chat (SSE stream)
# --------------------------------------------------------------------------


@app.post("/api/chat")
async def api_chat(body: ChatIn, request: Request) -> StreamingResponse:
    state = get_state()

    # Resolve / create conversation (auto-titled from the first message).
    session_id = body.session_id or ""
    session = None
    if session_id:
        session = state.conversations.get(session_id)
    if session is None:
        title = body.message.strip().replace("\n", " ")[:48]
        session = state.conversations.create(title=title or "New chat")
        session_id = session.session_id

    # Persist the user turn (images are turn-local; note their presence so
    # later context knows a photo was attached).
    saved_text = body.message
    if body.images:
        saved_text = f"{body.message} [{len(body.images)} image(s) attached]"
    state.conversations.save_message(session_id, "user", saved_text)

    # Build OpenJarvis Message history (system + recent turns).
    from openjarvis.core.types import Message, Role

    system_prompt = state.build_system_prompt(timezone=body.timezone)
    history = state.conversations.messages(session_id)

    messages: List[Message] = [Message(role=Role.SYSTEM, content=system_prompt)]
    for h in history[-40:]:
        if h["role"] in ("user", "assistant") and h["content"]:
            messages.append(
                Message(
                    role=Role.USER if h["role"] == "user" else Role.ASSISTANT,
                    content=h["content"],
                )
            )

    engine = state.get_engine()
    settings = state.settings
    if settings.engine == "offline":
        model = "personal-ai-offline"
    elif settings.engine == "ollama":
        model = settings.model or "llama3.2"
    else:
        model = settings.model or "gpt-4o-mini"
    tz = body.timezone or settings.timezone

    started = time.time()

    async def event_gen() -> AsyncIterator[str]:
        chunks: List[str] = []
        error: Optional[str] = None
        saved = False
        try:
            yield _sse(
                "meta",
                {
                    "session_id": session_id,
                    "engine": settings.engine,
                    "model": model,
                },
            )
            # Only the offline engine understands `timezone`; the real engines
            # spread **kwargs into their wire payloads (OpenAI-compatible
            # servers reject unknown fields). Timezone already reaches the
            # model via the system prompt built above.
            engine_kwargs: Dict[str, Any] = {}
            if settings.engine == "offline":
                engine_kwargs["timezone"] = tz

            # Attach the current turn's images in the shape each engine wants:
            #   openai → OpenAI vision content parts (image_url data URLs)
            #   ollama → Message.images (raw base64, Ollama /api/chat field)
            #   offline → text marker only (it answers honestly, no vision)
            if body.images:
                for i in range(len(messages) - 1, -1, -1):
                    if getattr(messages[i], "role", None) == Role.USER:
                        if settings.engine == "openai":
                            text = messages[i].content or ""
                            messages[i].content = [
                                {"type": "text", "text": text},
                                *[
                                    {
                                        "type": "image_url",
                                        "image_url": {"url": u},
                                    }
                                    for u in body.images
                                ],
                            ]
                        elif settings.engine == "ollama":
                            messages[i].images = [
                                u.split(";base64,", 1)[1]
                                for u in body.images
                            ]
                        break
            try:
                stream = engine.stream(
                    messages,
                    model=model,
                    temperature=settings.temperature,
                    max_tokens=settings.max_tokens,
                    **engine_kwargs,
                )
                async for token in stream:
                    if await request.is_disconnected():
                        break
                    chunks.append(token)
                    yield _sse("token", {"t": token})
            except Exception as exc:  # noqa: BLE001 — report to client, keep server up
                logger.exception("chat stream failed")
                error = str(exc)

            reply = "".join(chunks)
            elapsed = round((time.time() - started) * 1000)

            if error:
                yield _sse(
                    "error",
                    {
                        "message": error,
                        "hint": (
                            "Check the engine endpoint in Settings, or switch "
                            "back to the offline engine."
                        ),
                    },
                )
                return

            if reply:
                state.conversations.save_message(
                    session_id, "assistant", reply
                )
                saved = True
            yield _sse(
                "done",
                {
                    "session_id": session_id,
                    "elapsed_ms": elapsed,
                    "chars": len(reply),
                },
            )
        finally:
            # Client disconnected mid-stream: keep whatever was generated so
            # history never ends on a dangling user turn.
            if chunks and not saved and not error:
                try:
                    state.conversations.save_message(
                        session_id, "assistant", "".join(chunks)
                    )
                except Exception:  # noqa: BLE001 — best-effort on teardown
                    pass

    return StreamingResponse(
        event_gen(),
        media_type="text/event-stream",
        headers={
            "Cache-Control": "no-cache",
            "Connection": "keep-alive",
            "X-Accel-Buffering": "no",
        },
    )


# --------------------------------------------------------------------------
# Memory (long-term facts)
# --------------------------------------------------------------------------


@app.get("/api/memories")
def api_memories() -> List[Dict[str, Any]]:
    state = get_state()
    return [
        {
            "text": f.text,
            "source": f.source,
            "created_at": f.created_at,
            "trust": f.trust,
        }
        for f in state.facts.list()
    ]


@app.post("/api/memories")
def api_add_memory(body: MemoryIn) -> Dict[str, Any]:
    state = get_state()
    ok = state.facts.add(body.text.strip(), source="manual", trust="trusted")
    return {"ok": ok, "count": state.facts.count()}


class MemoryDeleteIn(BaseModel):
    text: str


@app.post("/api/memories/delete")
def api_delete_memory(body: MemoryDeleteIn) -> Dict[str, Any]:
    """Delete one fact (FactStore has no single-delete; rewrite via clear+add)."""
    state = get_state()
    facts = state.facts.list()
    remaining = [f for f in facts if f.text != body.text]
    if len(remaining) == len(facts):
        raise HTTPException(404, "Memory not found")
    state.facts.clear()
    for f in remaining:
        state.facts.add_with_trust(f.text, f.source, f.trust or "trusted")
    return {"ok": True, "count": state.facts.count()}


@app.delete("/api/memories")
def api_clear_memories() -> Dict[str, Any]:
    state = get_state()
    removed = state.facts.clear()
    return {"ok": True, "removed": removed}


# --------------------------------------------------------------------------
# Skills
# --------------------------------------------------------------------------


@app.get("/api/skills")
def api_skills() -> List[Dict[str, Any]]:
    state = get_state()
    out = []
    try:
        for name in state.skills.skill_names():
            manifest = state.skills.resolve(name)
            out.append(
                {
                    "name": manifest.name,
                    "version": manifest.version,
                    "description": manifest.description,
                    "author": manifest.author,
                    "tags": manifest.tags,
                    "steps": len(manifest.steps),
                    "required_capabilities": manifest.required_capabilities,
                }
            )
    except Exception as exc:  # noqa: BLE001
        logger.exception("skill listing failed")
        raise HTTPException(500, f"Skill discovery failed: {exc}") from exc
    return out


# --------------------------------------------------------------------------
# Settings
# --------------------------------------------------------------------------


@app.get("/api/settings")
def api_get_settings() -> Dict[str, Any]:
    state = get_state()
    s = state.settings
    return {
        "engine": s.engine,
        "model": s.model,
        "ollama_host": s.ollama_host,
        "openai_base_url": s.openai_base_url,
        "openai_api_key_set": bool(s.openai_api_key),
        "temperature": s.temperature,
        "max_tokens": s.max_tokens,
        "timezone": s.timezone,
    }


@app.put("/api/settings")
def api_put_settings(body: SettingsIn) -> Dict[str, Any]:
    state = get_state()
    patch = {k: v for k, v in body.model_dump().items() if v is not None}
    if "engine" in patch and patch["engine"] not in ("offline", "ollama", "openai"):
        raise HTTPException(422, "engine must be offline|ollama|openai")
    state.update_settings(patch)
    return api_get_settings()


@app.post("/api/settings/test")
async def api_test_engine() -> Dict[str, Any]:
    state = get_state()
    # Probing a remote endpoint must not block the event loop.
    return await asyncio.to_thread(state.engine_status)


# --------------------------------------------------------------------------
# Static frontend
# --------------------------------------------------------------------------


@app.get("/")
def index() -> FileResponse:
    return FileResponse(WEB_DIR / "index.html")


@app.get("/voice")
def voice() -> FileResponse:
    """Voice mode — the call-style speech assistant screen."""
    return FileResponse(WEB_DIR / "voice.html")


app.mount("/static", StaticFiles(directory=str(WEB_DIR)), name="static")
