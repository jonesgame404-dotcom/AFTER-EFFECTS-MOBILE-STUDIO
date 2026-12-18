# 🧠 Personal AI

**A local-first personal AI app built on [OpenJarvis](https://github.com/open-jarvis/OpenJarvis).**

Personal AI runs entirely on your device: conversations, long-term memory, and
skills all live in local files. It starts working immediately with a built-in
offline engine, and connects to a real model (Ollama or any OpenAI-compatible
endpoint) whenever you want open-ended intelligence — no cloud dependency by
default.

![stack](https://img.shields.io/badge/built%20on-OpenJarvis-7c5cff) ![license](https://img.shields.io/badge/license-Apache%202.0-green)

---

## Features

| Feature | What it does |
| --- | --- |
| 💬 **Streaming chat** | SSE-streamed responses, markdown rendering, conversation history |
| 🎙 **Voice mode** | Call-style speech screen at `/voice` — speak (Web Speech API in browsers, native SpeechRecognizer in the Android app), hear answers (TTS), live timer & transcript, optional “jarvis” wake word |
| 📱 **Android app** | Native Kotlin APK: opens installed apps, photo picker/camera/MediaStore, device status, alarms, dialer (confirmed), per-action runtime permissions — see [`android/README.md`](android/README.md) |
| 🖼 **Image attachments** | Attach photos from the composer (Android picker/camera); sent to vision-capable engines (Ollama `images` / OpenAI content parts), offline mode answers honestly |
| 🧠 **Long-term memory** | Say *“remember that …”* — facts persist in OpenJarvis' `FactStore` and are injected into every system prompt |
| ⚡ **Skills** | 20 bundled OpenJarvis skills discovered at runtime, listed and surfaced to the model via the XML skill catalog |
| 🗂 **Conversations** | SQLite-backed sessions (OpenJarvis `SessionStore`) with rename/delete |
| ⚙️ **Pluggable engines** | Offline rule-based engine (zero setup) · Ollama · any OpenAI-compatible API |
| 🔒 **Local-first** | Everything stored in `data/` — `sessions.db`, `facts.jsonl`, `SOUL.md`, `settings.json` |

## Architecture

```
app/                       FastAPI backend
  main.py                  JSON + SSE API, static hosting
  state.py                 OpenJarvis wiring: SessionStore, FactStore,
                           SkillManager, SystemPromptBuilder, engine factory
  offline_engine.py        built-in engine (same interface as Ollama/OpenAI)
web/                       zero-build vanilla JS frontend
  index.html / styles.css / app.js
vendor/openjarvis/         vendored OpenJarvis source (Apache-2.0)
data/                      all runtime state (git-ignored)
```

**OpenJarvis primitives reused directly:**

- `openjarvis.sessions.SessionStore` — SQLite conversation persistence with consolidation
- `openjarvis.memory.create_fact_store` — JSONL long-term memory with trust tiers
- `openjarvis.skills.SkillManager` — skill discovery + `<available_skills>` XML catalog
- `openjarvis.prompt.SystemPromptBuilder` — frozen-prefix system prompts with time-zone grounding
- `openjarvis.engine.ollama.OllamaEngine` / `openai_compat_engines.OpenAICompatEngine` — streaming inference

## Quick start

```bash
# 1. Python 3.11+ and Node not required (frontend has no build step)
python3 -m venv .venv
.venv/bin/pip install -r requirements.txt

# 2. Run
PYTHONPATH=vendor .venv/bin/python -m uvicorn app.main:app \
    --host 0.0.0.0 --port 8000

# 3. Open http://localhost:8000
```

Or simply: `./run.sh`

### 📱 Android APK (v1.2.0 — fully native UI)

A signed APK is built automatically by GitHub Actions (unit tests + build)
and published on the
**[Releases](https://github.com/jonesgame404-dotcom/AFTER-EFFECTS-MOBILE-STUDIO/releases/latest)**
page (tag `android-v1.2.0`). The UI is **100% native Kotlin** — no
WebView, no webpage-in-a-wrapper — with Material screens for Chat
(streaming Markdown answers + image attach), Voice (continuous STT/TTS),
Memory, Skills and Settings:

- 📲 **Open installed apps** by voice/text — *"Open WhatsApp / YouTube /
  camera / phone settings"* via PackageManager + Intents, with clear
  "not installed" messages
- 🖼 **Photos & gallery** — Android Photo Picker, MediaStore search by
  name/date, images displayed in chat, multi-select, share intents
- 📷 **Camera** — real photo/video capture (front/rear), saved to the
  gallery and attached to the AI
- 🎙 **Voice** — Android SpeechRecognizer + TextToSpeech (English, Hindi,
  Tamil, Kannada…), continuous conversation, optional "jarvis" wake word
- 🔋 **Device status** — battery, Wi-Fi/Bluetooth, contacts & dialer
  (confirmed), alarms, maps, opt-in notification reading, SAF file browsing

> **Install note:** if you already have v1.1.0 installed and the maintainer
> has not set the `RELEASE_KEYSTORE_B64` secret, uninstall the old app first —
> CI signs each release with a throwaway key.

Permissions are requested **per action** at the moment they are needed —
never all at startup. On first launch, enter your server URL (emulator
`http://10.0.2.2:8000`, LAN `http://YOUR-PC-IP:8000`, or your deployment).
Source: [`android/`](android/) · workflow:
[`.github/workflows/apk.yml`](.github/workflows/apk.yml) ·
capability matrix + device test checklist: [`android/README.md`](android/README.md).

### Connecting a real model

The app works out of the box on the **offline engine** (rule-based: time, math,
memory, skills, setup guidance). For open-ended conversation:

- **Ollama** — install [Ollama](https://ollama.com), pull a model
  (`ollama pull llama3.2`), then in the app: *Settings → Ollama → Save → Test*.
- **OpenAI-compatible** — point *Base URL* at vLLM, LM Studio, llama.cpp server,
  or `https://api.openai.com/v1` with an API key. The key stays in
  `data/settings.json` on your device.

## API

| Method | Path | Purpose |
| --- | --- | --- |
| GET | `/api/state` | engine health, counts, settings |
| GET/POST | `/api/sessions` | list / create conversations |
| GET | `/api/sessions/{id}/messages` | conversation history |
| PATCH/DELETE | `/api/sessions/{id}` | rename / delete |
| POST | `/api/chat` | SSE chat stream (`meta`, `token`, `done`, `error`) |
| GET/POST | `/api/memories` | list / add facts |
| POST | `/api/memories/delete` · DELETE `/api/memories` | forget one / all |
| GET | `/api/skills` | discovered OpenJarvis skills |
| GET/PUT | `/api/settings` · POST `/api/settings/test` | engine config |

## Development

```bash
# backend with auto-reload
PYTHONPATH=vendor .venv/bin/python -m uvicorn app.main:app --reload

# frontend: edit web/*.js — no build step; just refresh the browser

# tests (offline engine, isolated temp state dir — 14 end-to-end checks)
.venv/bin/pip install -r requirements-dev.txt
.venv/bin/pytest
```

## Credits

Built on [OpenJarvis](https://github.com/open-jarvis/OpenJarvis) © the
OpenJarvis contributors (Apache-2.0), from Stanford Hazy Research /
Scaling Intelligence Lab. Vendored source lives in `vendor/` with its license
at `vendor/OpenJarvis-LICENSE`.
