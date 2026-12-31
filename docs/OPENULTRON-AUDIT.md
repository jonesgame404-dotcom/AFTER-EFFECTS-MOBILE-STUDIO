# OpenUltron → My Personal AI Assistant: Android integration audit (v2.2.0)

Generated from the OpenUltron source tree in this repository (upstream `codeWithNitish01/OpenUltron`, Apache-2.0).
Every module, tool, skill pipeline, connector, channel, engine and speech service found in the upstream tree is listed below with:
what it is, the upstream source module(s), whether a genuine Android implementation exists, what it needs, and its integration state.

**States**

- **Integrated** — the same capability runs in the Android app on this phone (implemented with official Android APIs; see the *Android implementation* column).
- **Needs porting** — Android-compatible in principle, but not yet implemented on the phone (honest gap; nothing is faked).
- **Unsupported** — desktop/server-only; cannot exist on Android as-is (reason given). Never shown as a working feature in the app UI.

## 1. Upstream tools (`src/ultron/tools/*.py`, 56 tools registered by `@ToolRegistry`)

| Tool | Source module | Category | Android | Integration state | Android implementation / reason | Notes |
|---|---|---|---|---|---|---|
| `agent_spawn` | `tools/agent_tools.py` | agents | No | Unsupported | Multi-agent spawning is server side |  |
| `agent_send` | `tools/agent_tools.py` | agents | No | Unsupported | Multi-agent spawning is server side |  |
| `agent_list` | `tools/agent_tools.py` | agents | No | Unsupported | Multi-agent spawning is server side |  |
| `agent_kill` | `tools/agent_tools.py` | agents | No | Unsupported | Multi-agent spawning is server side |  |
| `apply_patch` | `tools/apply_patch.py` | filesystem | No | Unsupported | Desktop code editing tool |  |
| `audio_transcribe` | `tools/audio_tool.py` | media | Partial | Needs porting | No audio-file transcriber bundled; live speech uses Android speech recognition (VoicePlugin) |  |
| `browser_navigate` | `tools/browser.py` | browser | Yes | Integrated | airbrowser browserOpen(url) in the app browser; Chrome job opens real Chrome (v2.2.0) |  |
| `browser_click` | `tools/browser.py` | browser | Yes | Integrated | airbrowser browserClick(id) + Chrome accessibility taps (PilotService.chrome clickItem) |  |
| `browser_type` | `tools/browser.py` | browser | Yes | Integrated | airbrowser browserType(id, text) + Chrome accessibility set-text (writeRaw) |  |
| `browser_screenshot` | `tools/browser.py` | browser | Yes | Integrated | airbrowser browserScreenshot() (PNG of the visible page) |  |
| `browser_extract` | `tools/browser.py` | browser | Yes | Integrated | airbrowser browserText/browserScan/browserFind links & text; WebView page text |  |
| `browser_axtree` | `tools/browser_axtree.py` | browser | Yes | Integrated | airbrowser scan() element list; Chrome accessibility automation (v2.2.0) |  |
| `calculator` | `tools/calculator.py` | math | Yes | Integrated | Calculator skill in chat (offline maths in commands.ts / skills.ts) |  |
| `channel_send` | `tools/channel_tools.py` | channel | No | Unsupported | Messaging channels are PC/server side |  |
| `channel_list` | `tools/channel_tools.py` | channel | No | Unsupported | Messaging channels are PC/server side |  |
| `channel_status` | `tools/channel_tools.py` | channel | No | Unsupported | Messaging channels are PC/server side |  |
| `code_interpreter` | `tools/code_interpreter.py` | code | No | Unsupported | No local Python runtime in the Android app |  |
| `code_interpreter_docker` | `tools/code_interpreter_docker.py` | code | No | Unsupported | Docker is not available on Android |  |
| `db_query` | `tools/db_query.py` | database | No | Unsupported | SQLite/PostgreSQL client is desktop/server only |  |
| `digest_collect` | `tools/digest_collect.py` | data | No | Unsupported | Depends on desktop connectors (Gmail/Calendar/Health) |  |
| `docker_shell_exec` | `tools/docker_shell_exec.py` | system | No | Unsupported | Docker is not available on Android |  |
| `file_read` | `tools/file_read.py` | filesystem | Partial | Needs porting | Android scoped storage: only app files / SAF-picked URIs readable | SAF picker not wired to file_read |
| `file_write` | `tools/file_write.py` | filesystem | Partial | Needs porting | Writes limited to app storage / browser downloads folder |  |
| `git_status` | `tools/git_tool.py` | vcs | No | Unsupported | No git runtime in the Android app |  |
| `git_diff` | `tools/git_tool.py` | vcs | No | Unsupported | No git runtime in the Android app |  |
| `git_commit` | `tools/git_tool.py` | vcs | No | Unsupported | No git runtime in the Android app |  |
| `git_log` | `tools/git_tool.py` | vcs | No | Unsupported | No git runtime in the Android app |  |
| `http_request` | `tools/http_request.py` | network | Partial | Needs porting | CommandPlugin.lookup only allows two fixed hosts by design |  |
| `image_generate` | `tools/image_tool.py` | media | Partial | Needs porting | Image generation needs a provider image API not shipped on Android |  |
| `knowledge_search` | `tools/knowledge_search.py` | knowledge | Partial | Needs porting | BM25 personal knowledge store is server side; local file search exists |  |
| `knowledge_sql` | `tools/knowledge_sql.py` | knowledge | No | Unsupported | Python knowledge store SQL |  |
| `kg_add_entity` | `tools/knowledge_tools.py` | knowledge_graph | Partial | Needs porting | Knowledge graph store is a Python server component; phone keeps profile memory instead |  |
| `kg_add_relation` | `tools/knowledge_tools.py` | knowledge_graph | Partial | Needs porting | Knowledge graph store is a Python server component |  |
| `kg_query` | `tools/knowledge_tools.py` | knowledge_graph | Partial | Needs porting | Knowledge graph store is a Python server component |  |
| `kg_neighbors` | `tools/knowledge_tools.py` | knowledge_graph | Partial | Needs porting | Knowledge graph store is a Python server component |  |
| `llm` | `tools/llm_tool.py` | inference | Yes | Integrated | BrainPlugin cloud routing (OpenRouter/NVIDIA/Google/Claude/OpenAI) + on-phone Gemma (LiteRT-LM) |  |
| `memory_manage` | `tools/memory_manage.py` | memory | Yes | Integrated | MemoryPlugin + skills.ts "remember/forget" |  |
| `pdf_extract` | `tools/pdf_tool.py` | media | Partial | Needs porting | No PDF text extractor bundled; paste text or share to the browser instead |  |
| `check_permission` | `tools/proactive_tools.py` | proactive | Yes | Integrated | Pilot confirms risky steps (PilotRules.risky) and remembers none automatically; STOP always works |  |
| `queue_action` | `tools/proactive_tools.py` | proactive | Yes | Integrated | Browser confirm steps (webagent approvePlan) queue an action until you say yes |  |
| `get_pending_actions` | `tools/proactive_tools.py` | proactive | Yes | Integrated | PhoneBrowser shows the running task's pending question/plan to approve |  |
| `record_decision` | `tools/proactive_tools.py` | proactive | Yes | Integrated | Your yes/no on a browser plan or Pilot confirmation is what decides each step; nothing is remembered silently |  |
| `execute_pending_actions` | `tools/proactive_tools.py` | proactive | Yes | Integrated | After your yes the browser agent runs the approved plan step by step |  |
| `repl` | `tools/repl.py` | code | No | Unsupported | No persistent Python REPL on Android |  |
| `retrieval` | `tools/retrieval.py` | memory | Yes | Integrated | Chat memory + file/photo search (MemoryPlugin, FilesPlugin) |  |
| `scan_chunks` | `tools/scan_chunks.py` | knowledge | Partial | Needs porting | Semantic chunk scan needs the Python knowledge store |  |
| `shell_exec` | `tools/shell_exec.py` | system | No | Unsupported | No POSIX shell sandbox on Android |  |
| `skill_manage` | `tools/skill_manage.py` | skill | Yes | Integrated | Skill Manager (PhoneSkills.tsx): lists every skill/tool with its real status on the phone |  |
| `memory_store` | `tools/storage_tools.py` | storage | Yes | Integrated | MemoryPlugin remembers facts (remember X) in Keystore-encrypted storage |  |
| `memory_retrieve` | `tools/storage_tools.py` | storage | Yes | Integrated | skills.ts memoryNote()/facts() recall what was remembered |  |
| `memory_search` | `tools/storage_tools.py` | storage | Yes | Integrated | skills.ts searches remembered facts + saved chats and file/photo search (FilesPlugin) |  |
| `memory_index` | `tools/storage_tools.py` | storage | Partial | Needs porting | Indexing a file/dir into a vector store is server side; local file search exists (airfiles searchFiles) |  |
| `text_to_speech` | `tools/text_to_speech.py` | audio | Yes | Integrated | VoicePlugin TTS with pitch/volume/voice tuning |  |
| `think` | `tools/think.py` | reasoning | Yes | Integrated | Chat reasoning; Pilot/AI planning already reasons step by step |  |
| `user_profile_manage` | `tools/user_profile_manage.py` | memory | Yes | Integrated | MemoryPlugin encrypted profile (PhoneMemory) |  |
| `web_search` | `tools/web_search.py` | search | Yes | Integrated | CommandPlugin.lookup + skills.ts facts() (DuckDuckGo/Wikipedia) |  |

## 2. Upstream skill pipelines (`src/ultron/skills/data/*.toml`, 20 skills)

These are Python multi-step pipelines that chain the tools above. A pipeline is portable only when each tool it calls exists on the phone.

| Skill | Description | Tools used | Android | Integration state | Android implementation / reason | Notes |
|---|---|---|---|---|---|---|
| `backup-files` | Create a timestamped backup archive of specified files or directory | shell_exec,shell_exec,think | No | Unsupported | shell_exec steps: needs a POSIX shell |  |
| `calendar-prep` | Prepare briefing materials for upcoming calendar events | think,memory_search,think | Partial | Needs porting | Needs calendar connector (PC side) |  |
| `code-lint` | Read a source file, analyze it for code quality issues, and report findings | file_read,think,think | Partial | Needs porting | file_read step; works on pasted text through chat |  |
| `code-test-gen` | Read a source file and generate unit tests for its functions and classes | file_read,think,code_interpreter,think | No | Unsupported | code_interpreter step (no Python on Android) |  |
| `compare-docs` | Compare two documents and summarize their differences | file_read,file_read,think,think | Partial | Needs porting | file_read step; paste both texts in chat instead |  |
| `daily-digest` | Create a daily digest summarizing stored information and recent activity | memory_search,think,think | Yes | Integrated | Morning brief command (weather + headlines + battery) |  |
| `data-analyze` | Analyze a data file and generate statistical insights and visualizations | file_read,think,think,think | No | Unsupported | Needs Python analysis runtime |  |
| `dependency-audit` | Check project dependencies for known vulnerabilities and outdated packages | file_read,think,web_search,think | Partial | Needs porting | Needs file_read + web_search; chat can do it on pasted manifests |  |
| `email-draft` | Draft a professional email response based on context and intent | think,think,think | Yes | Integrated | Chat composes email drafts |  |
| `file-deduplicator` | Find and report duplicate files in a directory by comparing checksums | shell_exec,think,think | No | Unsupported | shell_exec checksums |  |
| `file-organizer` | Organize files in a directory by type (images, documents, code, etc.) | shell_exec,think,shell_exec,think | No | Unsupported | shell_exec file moves (Android scoped storage) |  |
| `knowledge-extract` | Extract structured knowledge from a document and store in memory | file_read,think,memory_store | Partial | Needs porting | Needs file_read + Python memory store |  |
| `meeting-notes` | Generate structured meeting notes from a transcript or raw notes | file_read,think,think | Yes | Integrated | Chat structurises notes; notifications/voice notes can be pasted |  |
| `pdf-summarize` | Extract text from a PDF document and generate a structured summary | pdf_extract,think,think | Partial | Needs porting | No PDF text extraction library on Android yet |  |
| `search-and-index` | Search for documents matching a query and index them into memory for future retrieval | shell_exec,think,memory_index,memory_search | No | Unsupported | shell_exec + knowledge index (server side) |  |
| `security-scan` | Scan source code for common security vulnerabilities and report findings | file_read,think,think | Partial | Needs porting | file_read step; chat can review pasted code |  |
| `todo-from-notes` | Extract actionable todo items from unstructured notes | file_read,think,think | Yes | Integrated | Chat extracts to-do items; reminders can be created from them |  |
| `topic-research` | Research a topic using web search, check memory for prior knowledge, and synthesize findings | memory_search,web_search,think,memory_store | Yes | Integrated | skills.ts web lookup + news + memory synthesis in chat |  |
| `translate-doc` | Translate a document from one language to another while preserving formatting | file_read,think,llm_call,think | Yes | Integrated | Chat translation (and Camera vision translation) |  |
| `web-summarize` | Fetch a web page and summarize its content into key points | http_request,think,think | Yes | Integrated | airbrowser reads page text (browserText) for summarising |  |

## 3. Upstream connectors (`src/ultron/connectors/*.py`, 39 modules)

| Connector | Android | Integration state | Android implementation / reason |
|---|---|---|---|
| `apple_calendar` | No | Unsupported | Apple Calendar (macOS only) |
| `apple_contacts` | No | Unsupported | Apple Contacts (macOS only) |
| `apple_health` | No | Unsupported | Apple Health (iOS only) |
| `apple_music` | No | Unsupported | Apple Music (macOS only) |
| `apple_notes` | No | Unsupported | Apple Notes (macOS only) |
| `attachment_store` | No | Unsupported | Not applicable on Android (server/desktop runtime component) |
| `chunker` | No | Unsupported | Not applicable on Android (server/desktop runtime component) |
| `dropbox` | No | Unsupported | Dropbox OAuth connector is PC/server side |
| `embedding_store` | No | Unsupported | Not applicable on Android (server/desktop runtime component) |
| `embeddings` | No | Unsupported | Not applicable on Android (server/desktop runtime component) |
| `gcalendar` | No | Unsupported | Google OAuth connector is PC/server side |
| `gcontacts` | No | Unsupported | Google OAuth connector is PC/server side |
| `gdrive` | No | Unsupported | Google OAuth connector is PC/server side |
| `github_notifications` | No | Unsupported | GitHub OAuth connector is PC side |
| `gmail` | No | Unsupported | OAuth connector is PC/server side |
| `gmail_imap` | No | Unsupported | IMAP connector is PC/server side |
| `google_auth` | No | Unsupported | Not applicable on Android (server/desktop runtime component) |
| `google_tasks` | No | Unsupported | Google OAuth connector is PC/server side |
| `granola` | No | Unsupported | Desktop meeting notes connector |
| `hackernews` | Partial | Needs porting | RSS readable through lookup news; dedicated connector not ported |
| `hybrid_search` | No | Unsupported | Not applicable on Android (server/desktop runtime component) |
| `imap` | No | Unsupported | Not applicable on Android (server/desktop runtime component) |
| `imessage` | No | Unsupported | Apple Messages (macOS only) |
| `news_rss` | Yes | Integrated | CommandPlugin.lookup news (Google News RSS) |
| `notion` | No | Unsupported | Notion connector is PC/server side |
| `oauth` | No | Unsupported | Not applicable on Android (server/desktop runtime component) |
| `obsidian` | No | Unsupported | Local vault connector is desktop side |
| `oura` | No | Unsupported | Cloud health connector |
| `outlook` | No | Unsupported | Microsoft OAuth connector is PC/server side |
| `pipeline` | No | Unsupported | Not applicable on Android (server/desktop runtime component) |
| `retriever` | No | Unsupported | Not applicable on Android (server/desktop runtime component) |
| `scheduler` | No | Unsupported | Not applicable on Android (server/desktop runtime component) |
| `slack_connector` | No | Unsupported | Slack connector is PC/server side |
| `spotify` | Partial | Needs porting | Media keys already control playback (CommandPlugin) |
| `store` | No | Unsupported | Not applicable on Android (server/desktop runtime component) |
| `strava` | No | Unsupported | Cloud fitness connector |
| `sync_engine` | No | Unsupported | Not applicable on Android (server/desktop runtime component) |
| `weather` | Yes | Integrated | open-meteo forecast in skills.ts |
| `whatsapp` | No | Unsupported | WhatsApp connector is PC side |

## 4. Upstream messaging channels (`src/ultron/channels/*.py`, 32 channels)

On Android, incoming notification reading/replying is implemented instead (NoticePlugin, with codes kept quiet and replies only after your yes).
Cloud chat channels need server credentials and a always-on host: they are **Unsupported** on the phone.

| Channel | Android | Integration state | Reason |
|---|---|---|---|
| `bluebubbles` | No | Unsupported | Cloud messaging channel — runs on the PC/server |
| `discord_channel` | No | Unsupported | Cloud messaging channel — runs on the PC/server |
| `email_channel` | No | Unsupported | Cloud messaging channel — runs on the PC/server |
| `feishu` | No | Unsupported | Cloud messaging channel — runs on the PC/server |
| `gmail` | No | Unsupported | Cloud messaging channel — runs on the PC/server |
| `google_chat` | No | Unsupported | Cloud messaging channel — runs on the PC/server |
| `imessage_daemon` | No | Unsupported | Cloud messaging channel — runs on the PC/server |
| `irc_channel` | No | Unsupported | Cloud messaging channel — runs on the PC/server |
| `line_channel` | No | Unsupported | Cloud messaging channel — runs on the PC/server |
| `mastodon_channel` | No | Unsupported | Cloud messaging channel — runs on the PC/server |
| `matrix_channel` | No | Unsupported | Cloud messaging channel — runs on the PC/server |
| `mattermost` | No | Unsupported | Cloud messaging channel — runs on the PC/server |
| `messenger_channel` | No | Unsupported | Cloud messaging channel — runs on the PC/server |
| `nostr_channel` | No | Unsupported | Cloud messaging channel — runs on the PC/server |
| `reddit_channel` | No | Unsupported | Cloud messaging channel — runs on the PC/server |
| `rocketchat_channel` | No | Unsupported | Cloud messaging channel — runs on the PC/server |
| `sendblue` | No | Unsupported | Cloud messaging channel — runs on the PC/server |
| `signal_channel` | No | Unsupported | Cloud messaging channel — runs on the PC/server |
| `slack` | No | Unsupported | Cloud messaging channel — runs on the PC/server |
| `slack_daemon` | No | Unsupported | Cloud messaging channel — runs on the PC/server |
| `teams` | No | Unsupported | Cloud messaging channel — runs on the PC/server |
| `telegram` | No | Unsupported | Cloud messaging channel — runs on the PC/server |
| `twilio_sms` | No | Unsupported | Cloud messaging channel — runs on the PC/server |
| `twitch_channel` | No | Unsupported | Cloud messaging channel — runs on the PC/server |
| `twitter_channel` | No | Unsupported | Cloud messaging channel — runs on the PC/server |
| `viber_channel` | No | Unsupported | Cloud messaging channel — runs on the PC/server |
| `webchat` | No | Needs porting | The phone app itself is the chat surface |
| `webhook` | No | Unsupported | Cloud messaging channel — runs on the PC/server |
| `whatsapp` | No | Unsupported | Cloud messaging channel — runs on the PC/server |
| `whatsapp_baileys` | No | Unsupported | Cloud messaging channel — runs on the PC/server |
| `xmpp_channel` | No | Unsupported | Cloud messaging channel — runs on the PC/server |
| `zulip_channel` | No | Unsupported | Cloud messaging channel — runs on the PC/server |
| *(phone notifications)* | Yes | Integrated | `NoticePlugin` reads/replies notifications you allow |

## 5. Upstream engines (`src/ultron/engine/*.py`, 10 engines)

| Engine | Android | Integration state | Android implementation / reason |
|---|---|---|---|
| `apple_fm` | No | Unsupported | Apple Foundation Models (macOS/iOS only) |
| `apple_fm_shim` | No | Unsupported | Apple Foundation Models shim (macOS/iOS only) |
| `cloud` | Yes | Integrated | BrainPlugin cloud routing (OpenRouter/NVIDIA/Google/Claude/OpenAI) |
| `gemma_cpp` | Yes | Integrated | Gemma on this phone via LiteRT-LM (BrainPlugin.gemma) |
| `litellm` | No | Unsupported | LiteLLM proxy is server side |
| `multi` | Yes | Integrated | Brain routes across providers in your order |
| `nexa_shim` | No | Unsupported | Nexa SDK is desktop only |
| `nim` | Yes | Integrated | NVIDIA NIM key in BrainPlugin cloud routing |
| `ollama` | No | Unsupported | Ollama runs on a PC; link the phone to the PC instead |
| `openai_compat_engines` | Yes | Integrated | "Another AI": any OpenAI-compatible endpoint |

## 6. Upstream speech (`src/ultron/speech/*.py`, 9 modules)

| Module | Android | Integration state | Android implementation / reason |
|---|---|---|---|
| `cartesia_tts` | No | Unsupported | Cloud TTS is a server component |
| `deepgram` | No | Unsupported | Cloud STT/TTS is a server component |
| `elevenlabs_tts` | No | Unsupported | Cloud TTS is a server component |
| `faster_whisper` | Partial | Needs porting | Local Whisper runs in the desktop/server runtime |
| `kokoro_tts` | No | Unsupported | Kokoro runs on the linked PC only |
| `openai_tts` | No | Unsupported | Cloud TTS is a server component |
| `openai_whisper` | No | Unsupported | Cloud transcription is a server component |
| `tts` | Yes | Integrated | VoicePlugin TextToSpeech (rate, pitch, volume, voices) |
| `voice_io` | Yes | Integrated | VoicePlugin speech recognition + synthesis |

## 7. Security (`src/ultron/security/*.py`, 18 modules)

| Module | Android | Integration state | Android implementation / reason |
|---|---|---|---|
| `audit` | No | Unsupported | Python runtime guard; not shipped on the phone |
| `boundary` | No | Unsupported | Python runtime guard; not shipped on the phone |
| `capabilities` | Partial | Needs porting | Capability registry is a Python runtime component |
| `credential_stripper` | Yes | Integrated | PilotRules.redact + skills.ts SECRET filter; passwords never leave Keystore |
| `data_boundary_audit` | No | Unsupported | Python runtime guard; not shipped on the phone |
| `file_policy` | No | Unsupported | Python runtime guard; not shipped on the phone |
| `file_utils` | No | Unsupported | Python runtime guard; not shipped on the phone |
| `guardrails` | Yes | Integrated | PilotRules.risky confirmations; browser SENSITIVE confirm |
| `injection_scanner` | Yes | Integrated | Web text is marked untrusted in skills.ts facts() |
| `rate_limiter` | No | Unsupported | Python runtime guard; not shipped on the phone |
| `runtime` | No | Unsupported | Python runtime guard; not shipped on the phone |
| `scanner` | No | Unsupported | Python runtime guard; not shipped on the phone |
| `severity_policy` | No | Unsupported | Python runtime guard; not shipped on the phone |
| `signing` | No | Unsupported | Python runtime guard; not shipped on the phone |
| `ssrf` | Yes | Integrated | CommandPlugin.lookup fixed hosts; Windows-only tool lookups not exposed |
| `subprocess_sandbox` | No | Unsupported | Python runtime guard; not shipped on the phone |
| `taint` | No | Unsupported | Python runtime guard; not shipped on the phone |
| `types` | No | Unsupported | Python runtime guard; not shipped on the phone |

## 8. Other upstream packages

| Package | Android | Integration state | Notes |
|---|---|---|---|
| `a2a` | No | Unsupported | Agent-to-agent protocol (server) |
| `agents` | No | Unsupported | Server-side agent orchestration (deep research, native react, openhands…) |
| `analytics` | No | Unsupported | Telemetry (PC/browser HUD only) |
| `bench` | No | Unsupported | Benchmarking |
| `cli` | No | Unsupported | Desktop CLI |
| `connectors` | Partial | Partial | See section 3 |
| `core` | No | Unsupported | Python runtime core |
| `daemon` | No | Unsupported | Background daemon |
| `engine` | Partial | Partial | See section 5 |
| `evals` | No | Unsupported | Evaluation harness |
| `intelligence` | No | Unsupported | Model catalog (desktop) |
| `languages` | Yes | Integrated (UI) | Language packs (en/hi) — voice/language UI exists on Android |
| `learning` | No | Unsupported | Learning/routing optimisation (server) |
| `mcp` | Partial | Needs porting | MCP client/server (stdio/HTTP) |
| `memory` | Yes | Integrated | Server memory service; Android has MemoryPlugin + skills memory |
| `mining` | No | Unsupported | GPU mining (desktop) |
| `operators` | No | Unsupported | Data operators (server) |
| `prompt` | No | Unsupported | Prompt builder (server) |
| `recipes` | No | Unsupported | Agent recipes (server) |
| `sandbox` | No | Unsupported | Sandboxed execution (WASM/subprocess) — desktop |
| `scheduler` | Yes | Integrated | Scheduled jobs; Android has AlarmManager reminders |
| `sdk.py` | No | Unsupported | Python SDK |
| `security` | Partial | Partial | See section 7 |
| `server` | Partial | Partial | FastAPI server; PC control/browser_control/pilot_mode/vision_mode are PC side. Pilot mode + Vision mode exist natively on Android |
| `sessions` | No | Unsupported | Session store (server) |
| `skills` | Yes | Integrated (manager) | Skill runtime (Python) is server side; Android Skill Manager shows the audited status of every skill on this phone |
| `speech` | Partial | Partial | See section 6 |
| `system` | No | Unsupported | System builder (server) |
| `telemetry` | No | Unsupported | Energy/latency telemetry (desktop) |
| `templates` | Partial | Needs porting | Agent templates (16 TOML personas) — portable as prompt presets in chat |
| `tools` | Partial | Partial | See section 1 |
| `traces` | No | Unsupported | Trace store (server) |
| `ultron_desktop.py / ultron_voice.py / voice_id.py` | No | Unsupported | Desktop entry points; voice id model is used by PC |
| `widget_orb` | Yes | Integrated (look) | Orb widget images; Android draws its own orb + hologram |
| `workflow` | No | Unsupported | Workflow graph engine (server) |

## 9. Upstream examples (`examples/`, 12 projects) and recipes/templates

| Example | Android | Integration state | Notes |
|---|---|---|---|
| `examples/browser_assistant` | Yes | Integrated | airbrowser website tasks + Chrome automation (v2.2.0) |
| `examples/code_companion` | No | Unsupported | Desktop code environment |
| `examples/cross_device_travel` | No | Unsupported | Multi-host orchestration |
| `examples/daily_digest` | Yes | Integrated | Morning brief command |
| `examples/deep_research` | Partial | Needs porting | Multi-step research loop; chat does topic research |
| `examples/doc_qa` | Partial | Needs porting | Needs document ingestion on device |
| `examples/messaging_hub` | No | Unsupported | Cloud messaging channels |
| `examples/multi_model_router` | Yes | Integrated | BrainPlugin routes across providers |
| `examples/scheduled_ops` | Yes | Integrated | Reminders + routines |
| `examples/security_scanner` | No | Unsupported | Python scanner runtime |
| `examples/twitter_bot` | No | Unsupported | Social bot needs server |
| `examples/ultron` | Yes | Integrated | The assistant itself (this app) |
| `recipes/data/*.toml` (9) | No | Unsupported | Agent recipes for the desktop/server runner |
| `templates/data/*.toml` (16 agent personas) | Partial | Needs porting | Chat personas can follow them; not yet selectable |

## 10. Android-only (this fork, not upstream)

| Module | Location | Purpose |
|---|---|---|
| App shell + IPC bridge | `android-app/…/MainActivity.kt, bridge/PluginBridge.kt` | Tauri-compatible WebView host for the HUD and the original plugins |
| Phone control | `plugins/DevicePlugin.kt, MediaPlugin.kt` | Battery, apps, settings pages, torch, dialer, SMS composer, media/volume |
| Reminders | `plugins/ReminderPlugin.kt, reminders/*` | AlarmManager reminders with boot restore |
| Encrypted memory | `plugins/MemoryPlugin.kt` | Keystore AES-GCM profile/memory |
| Photos & files | `plugins/FilesPlugin.kt` | MediaStore photos/videos and file search |
| Diagnostics & privacy | `plugins/DiagnosticsPlugin.kt` | Permission/accessibility/TTS status |
| AI web browser | `browser/BrowserWindow.kt, WebVault.kt, plugins/BrowserPlugin.kt` | Real Chromium WebView website automation + encrypted login vault (v2.1.0) |
| Chrome controller | `com/ultron/phone/ChromeRules.kt, ChromePlugin.kt, PilotService Chrome job` | Launches Chrome by PackageManager, drives Google search → official site → login via Accessibility (v2.2.0) |
| Holographic assistant ARIA | `frontend/public/holo/index.html` | Procedural WebGL hologram with lip-sync and expressions |
| Skill Manager | `frontend/src/components/PhoneSkills.tsx, lib/phoneSkills.ts` | Audited catalogue of every upstream tool, skill, connector, channel, engine and speech module with its real status on this phone; searchable (v2.2.0) |

## 11. Totals

- Upstream items audited: 184 (56 tools, 20 skills, 39 connectors, 32 channels, 10 engines, 9 speech, 18 security modules) plus 12 examples, 9 recipes, 16 templates and 38 Python packages.
- Every item above is either integrated on the phone, marked as needing a port, or marked unsupported with its reason. Nothing is shown in the app as working unless it is implemented.

