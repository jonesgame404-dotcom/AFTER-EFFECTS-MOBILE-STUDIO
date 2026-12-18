"""End-to-end API tests for Personal AI (offline engine, isolated data dir).

Run with:  PYTHONPATH=vendor .venv/bin/pytest tests/ -q
"""

from __future__ import annotations

import json
import os
import tempfile
from pathlib import Path

import pytest

# Redirect all OpenJarvis/app state to a temp dir BEFORE importing the app.
_TMP = tempfile.mkdtemp(prefix="personal-ai-test-")
os.environ["OPENJARVIS_HOME"] = _TMP

from fastapi.testclient import TestClient  # noqa: E402

from app.main import app  # noqa: E402
from app.state import get_state  # noqa: E402


@pytest.fixture()
def client():
    with TestClient(app) as c:
        yield c


def _chat(client: TestClient, message: str, session_id: str | None = None):
    """POST /api/chat and reassemble the SSE stream into (meta, text, events)."""
    resp = client.post(
        "/api/chat",
        json={"message": message, "session_id": session_id, "timezone": "UTC"},
    )
    assert resp.status_code == 200
    meta, parts, events = None, [], []
    for block in resp.text.split("\n\n"):
        if not block.strip():
            continue
        event, data = "message", ""
        for line in block.split("\n"):
            if line.startswith("event: "):
                event = line[7:]
            elif line.startswith("data: "):
                data += line[6:]
        events.append(event)
        payload = json.loads(data)
        if event == "meta":
            meta = payload
        elif event == "token":
            parts.append(payload["t"])
        elif event == "error":
            raise AssertionError(f"stream error: {payload}")
    assert "done" in events, f"missing done event: {events}"
    return meta, "".join(parts), events


# --------------------------------------------------------------------------
# State & static
# --------------------------------------------------------------------------


def test_state_reports_healthy_offline_engine(client):
    body = client.get("/api/state").json()
    assert body["engine"]["engine"] == "offline"
    assert body["engine"]["healthy"] is True
    assert body["counts"]["skills"] == 20
    assert body["framework"] == "OpenJarvis"


def test_index_and_static_assets_served(client):
    assert client.get("/").status_code == 200
    assert "Personal AI" in client.get("/").text
    assert client.get("/static/app.js").status_code == 200
    assert client.get("/static/styles.css").status_code == 200


def test_voice_mode_page_served(client):
    r = client.get("/voice")
    assert r.status_code == 200
    assert "Нажмите микрофон" in r.text  # idle status in markup
    assert "/static/voice.js" in r.text
    assert "/static/voice.css" in r.text
    js = client.get("/static/voice.js").text
    assert "Распознаю" in js  # signature listening status
    assert "/api/chat" in js  # wired to the chat backend
    assert client.get("/static/voice.css").status_code == 200
    # main UI links to voice mode
    assert 'href="/voice"' in client.get("/").text


# --------------------------------------------------------------------------
# Chat + sessions
# --------------------------------------------------------------------------


def test_chat_creates_session_and_persists_turns(client):
    meta, text, _ = _chat(client, "What can you do?")
    assert meta["session_id"]
    assert text

    msgs = client.get(f"/api/sessions/{meta['session_id']}/messages").json()
    assert [m["role"] for m in msgs] == ["user", "assistant"]
    assert msgs[0]["content"] == "What can you do?"
    assert msgs[1]["content"] == text

    sessions = client.get("/api/sessions").json()
    assert any(s["id"] == meta["session_id"] for s in sessions)
    # Auto-titled from the first message
    assert sessions[0]["title"] == "What can you do?"


def test_multi_turn_history_feeds_next_reply(client):
    meta, _, _ = _chat(client, "Remember that my favorite color is teal")
    sid = meta["session_id"]
    _, text, _ = _chat(client, "What do you remember about me?", session_id=sid)
    assert "teal" in text.lower()

    # Title must NOT be overwritten by later messages
    sessions = client.get("/api/sessions").json()
    title = next(s["title"] for s in sessions if s["id"] == sid)
    assert title == "Remember that my favorite color is teal"


def test_rename_and_delete_session(client):
    meta, _, _ = _chat(client, "hello there")
    sid = meta["session_id"]

    r = client.patch(f"/api/sessions/{sid}", json={"title": "Renamed"})
    assert r.status_code == 200
    assert client.get("/api/sessions").json()[0]["title"] == "Renamed"

    assert client.delete(f"/api/sessions/{sid}").status_code == 200
    assert all(s["id"] != sid for s in client.get("/api/sessions").json())
    assert client.delete(f"/api/sessions/{sid}").status_code == 404


# --------------------------------------------------------------------------
# Offline engine intents
# --------------------------------------------------------------------------


def test_offline_math(client):
    _, text, _ = _chat(client, "compute 42 * 17 + 8")
    assert "722" in text


def test_offline_time_with_timezone(client):
    _, text, _ = _chat(client, "What time is it?")
    assert any(day in text for day in (
        "Monday", "Tuesday", "Wednesday", "Thursday",
        "Friday", "Saturday", "Sunday",
    ))


def test_offline_identity_mentions_openjarvis(client):
    _, text, _ = _chat(client, "Who are you?")
    assert "OpenJarvis" in text
    assert "offline" in text.lower()


def test_offline_fallback_is_honest(client):
    _, text, _ = _chat(client, "Write me a novel about dragons")
    assert "offline" in text.lower()
    assert "Settings" in text


# --------------------------------------------------------------------------
# Memory
# --------------------------------------------------------------------------


def test_memory_lifecycle(client):
    # add via API
    r = client.post("/api/memories", json={"text": "User likes dark mode"})
    assert r.status_code == 200 and r.json()["ok"] is True

    facts = client.get("/api/memories").json()
    assert any(f["text"] == "User likes dark mode" for f in facts)

    # delete one (other tests may have added facts — scope to this one)
    r = client.post(
        "/api/memories/delete", json={"text": "User likes dark mode"}
    )
    assert r.status_code == 200
    remaining = [f["text"] for f in client.get("/api/memories").json()]
    assert "User likes dark mode" not in remaining

    # clear all
    client.post("/api/memories", json={"text": "a"})
    client.post("/api/memories", json={"text": "b"})
    r = client.delete("/api/memories")
    assert r.json()["removed"] >= 2
    assert client.get("/api/memories").json() == []


def test_memory_injected_into_prompt_and_chat(client):
    client.post("/api/memories", json={"text": "User is training for a marathon"})
    _, text, _ = _chat(client, "What do you remember about me?")
    assert "marathon" in text

    # And it must appear in the actual system prompt.
    state = get_state()
    prompt = state.build_system_prompt(timezone="UTC")
    assert "User is training for a marathon" in prompt
    assert "<available_skills>" in prompt  # skill catalog wired in


def test_remember_phrase_stores_fact(client):
    _, text, _ = _chat(client, "remember that I speak Hindi and Marathi")
    assert "hindi" in text.lower()
    facts = [f["text"] for f in client.get("/api/memories").json()]
    assert any("Hindi" in f for f in facts)


# --------------------------------------------------------------------------
# Skills
# --------------------------------------------------------------------------


def test_skills_listed(client):
    skills = client.get("/api/skills").json()
    assert len(skills) == 20
    names = {s["name"] for s in skills}
    assert "daily-digest" in names
    for s in skills:
        assert s["description"]


# --------------------------------------------------------------------------
# Settings
# --------------------------------------------------------------------------


def test_settings_roundtrip_and_validation(client):
    before = client.get("/api/settings").json()
    assert before["engine"] == "offline"

    r = client.put(
        "/api/settings",
        json={"engine": "bogus"},
    )
    assert r.status_code == 422

    r = client.put(
        "/api/settings",
        json={"engine": "ollama", "model": "llama3.2", "temperature": 0.3},
    )
    assert r.status_code == 200
    after = r.json()
    assert after["engine"] == "ollama"
    assert after["model"] == "llama3.2"
    assert after["temperature"] == 0.3

    # Test endpoint probes the (unreachable) Ollama host without hanging.
    st = client.post("/api/settings/test").json()
    assert st["engine"] == "ollama"
    assert st["healthy"] is False

    # Restore offline for other tests.
    client.put("/api/settings", json={"engine": "offline"})


# --------------------------------------------------------------------------
# Attached images (vision path)
# --------------------------------------------------------------------------

_FAKE_JPEG = "data:image/jpeg;base64," + ("/9j/4AAQSkZJRg==..." * 3)


def _chat_images(client: TestClient, images, message="what is in this photo?"):
    return client.post(
        "/api/chat",
        json={
            "message": message,
            "timezone": "UTC",
            "images": images,
        },
    )


def test_offline_engine_honestly_declines_images(client):
    """Offline mode must not pretend to see attached photos."""
    resp = _chat_images(client, [_FAKE_JPEG])
    assert resp.status_code == 200
    text = ""
    for block in resp.text.split("\n\n"):
        for line in block.split("\n"):
            if line.startswith("data: ") and '"t"' in line:
                text += json.loads(line[6:])["t"]
    assert "offline" in text.lower()
    assert "vision" in text.lower() or "vision-capable" in text
    # The attachment is recorded in history for later context.
    sessions = client.get("/api/sessions").json()
    msgs = client.get(f"/api/sessions/{sessions[0]['id']}/messages").json()
    assert any("image(s) attached" in m["content"] for m in msgs)


def test_images_reject_bad_payloads(client):
    assert _chat_images(client, ["not-an-image"]).status_code == 422
    assert _chat_images(client, ["data:image/png;base64,AAA"]).status_code == 200
    too_many = [_FAKE_JPEG] * 5
    assert _chat_images(client, too_many).status_code == 422
    huge = "data:image/jpeg;base64," + "A" * 8_000_001
    assert _chat_images(client, [huge]).status_code == 422
