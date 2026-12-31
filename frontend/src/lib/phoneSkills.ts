/**
 * The audited OpenUltron inventory (v2.2.0): every upstream tool, skill pipeline, connector,
 * channel, engine, speech module, security module, package and example, with what exists on
 * this phone. Generated from docs/OPENULTRON-AUDIT.md so the Skill Manager and the audit
 * document always say the same thing. Nothing here claims a feature the phone does not have:
 *   integrated  — runs on this phone now
 *   port        — compatible, not built on the phone yet
 *   unsupported — cannot exist on Android as it is (reason given)
 *   partial     — partly on the phone, see the reason
 */
export type SkillState = 'integrated' | 'port' | 'unsupported' | 'partial';
export type SkillGroup = 'tools' | 'skills' | 'connectors' | 'channels' | 'engines' | 'speech' | 'security' | 'packages' | 'examples';
export type CatalogItem = {
  name: string;
  group: SkillGroup;
  category: string;
  state: SkillState;
  /** What exists on the phone, or why it cannot. */
  impl: string;
  /** Extra detail (skill description, notes). */
  notes: string;
};

export const SKILL_GROUPS: { id: SkillGroup; label: string; hint: string }[] = [
  { id: 'tools', label: 'Upstream tools', hint: 'The actions the AI can call (src/ultron/tools).' },
  { id: 'skills', label: 'Skill pipelines', hint: 'Multi-step pipelines (TOML) that chain tools.' },
  { id: 'connectors', label: 'Connectors', hint: 'Accounts and data sources from the PC/server build.' },
  { id: 'channels', label: 'Messaging channels', hint: 'Chat channels; the phone reads its own notifications instead.' },
  { id: 'engines', label: 'AI engines', hint: 'Cloud keys, on-phone Gemma, OpenAI-compatible endpoints.' },
  { id: 'speech', label: 'Speech', hint: 'Text-to-speech and speech recognition.' },
  { id: 'security', label: 'Security', hint: 'Guardrails, redaction and injection protection.' },
  { id: 'packages', label: 'Other packages', hint: 'Everything else in the upstream Python tree.' },
  { id: 'examples', label: 'Examples, recipes & templates', hint: 'Reference projects, agent recipes and persona templates.' },
];

/** Every audited item, in audit order. */
export const SKILL_CATALOG: CatalogItem[] = [
  { name: 'agent_spawn', group: 'tools', category: 'agents', state: 'unsupported', impl: 'Multi-agent spawning is server side', notes: '' },
  { name: 'agent_send', group: 'tools', category: 'agents', state: 'unsupported', impl: 'Multi-agent spawning is server side', notes: '' },
  { name: 'agent_list', group: 'tools', category: 'agents', state: 'unsupported', impl: 'Multi-agent spawning is server side', notes: '' },
  { name: 'agent_kill', group: 'tools', category: 'agents', state: 'unsupported', impl: 'Multi-agent spawning is server side', notes: '' },
  { name: 'apply_patch', group: 'tools', category: 'filesystem', state: 'unsupported', impl: 'Desktop code editing tool', notes: '' },
  { name: 'audio_transcribe', group: 'tools', category: 'media', state: 'port', impl: 'No audio-file transcriber bundled; live speech uses Android speech recognition (VoicePlugin)', notes: '' },
  { name: 'browser_navigate', group: 'tools', category: 'browser', state: 'integrated', impl: 'airbrowser browserOpen(url) in the app browser; Chrome job opens real Chrome (v2.2.0)', notes: '' },
  { name: 'browser_click', group: 'tools', category: 'browser', state: 'integrated', impl: 'airbrowser browserClick(id) + Chrome accessibility taps (PilotService.chrome clickItem)', notes: '' },
  { name: 'browser_type', group: 'tools', category: 'browser', state: 'integrated', impl: 'airbrowser browserType(id, text) + Chrome accessibility set-text (writeRaw)', notes: '' },
  { name: 'browser_screenshot', group: 'tools', category: 'browser', state: 'integrated', impl: 'airbrowser browserScreenshot() (PNG of the visible page)', notes: '' },
  { name: 'browser_extract', group: 'tools', category: 'browser', state: 'integrated', impl: 'airbrowser browserText/browserScan/browserFind links & text; WebView page text', notes: '' },
  { name: 'browser_axtree', group: 'tools', category: 'browser', state: 'integrated', impl: 'airbrowser scan() element list; Chrome accessibility automation (v2.2.0)', notes: '' },
  { name: 'calculator', group: 'tools', category: 'math', state: 'integrated', impl: 'Calculator skill in chat (offline maths in commands.ts / skills.ts)', notes: '' },
  { name: 'channel_send', group: 'tools', category: 'channel', state: 'unsupported', impl: 'Messaging channels are PC/server side', notes: '' },
  { name: 'channel_list', group: 'tools', category: 'channel', state: 'unsupported', impl: 'Messaging channels are PC/server side', notes: '' },
  { name: 'channel_status', group: 'tools', category: 'channel', state: 'unsupported', impl: 'Messaging channels are PC/server side', notes: '' },
  { name: 'code_interpreter', group: 'tools', category: 'code', state: 'unsupported', impl: 'No local Python runtime in the Android app', notes: '' },
  { name: 'code_interpreter_docker', group: 'tools', category: 'code', state: 'unsupported', impl: 'Docker is not available on Android', notes: '' },
  { name: 'db_query', group: 'tools', category: 'database', state: 'unsupported', impl: 'SQLite/PostgreSQL client is desktop/server only', notes: '' },
  { name: 'digest_collect', group: 'tools', category: 'data', state: 'unsupported', impl: 'Depends on desktop connectors (Gmail/Calendar/Health)', notes: '' },
  { name: 'docker_shell_exec', group: 'tools', category: 'system', state: 'unsupported', impl: 'Docker is not available on Android', notes: '' },
  { name: 'file_read', group: 'tools', category: 'filesystem', state: 'port', impl: 'Android scoped storage: only app files / SAF-picked URIs readable', notes: 'SAF picker not wired to file_read' },
  { name: 'file_write', group: 'tools', category: 'filesystem', state: 'port', impl: 'Writes limited to app storage / browser downloads folder', notes: '' },
  { name: 'git_status', group: 'tools', category: 'vcs', state: 'unsupported', impl: 'No git runtime in the Android app', notes: '' },
  { name: 'git_diff', group: 'tools', category: 'vcs', state: 'unsupported', impl: 'No git runtime in the Android app', notes: '' },
  { name: 'git_commit', group: 'tools', category: 'vcs', state: 'unsupported', impl: 'No git runtime in the Android app', notes: '' },
  { name: 'git_log', group: 'tools', category: 'vcs', state: 'unsupported', impl: 'No git runtime in the Android app', notes: '' },
  { name: 'http_request', group: 'tools', category: 'network', state: 'port', impl: 'CommandPlugin.lookup only allows two fixed hosts by design', notes: '' },
  { name: 'image_generate', group: 'tools', category: 'media', state: 'port', impl: 'Image generation needs a provider image API not shipped on Android', notes: '' },
  { name: 'knowledge_search', group: 'tools', category: 'knowledge', state: 'port', impl: 'BM25 personal knowledge store is server side; local file search exists', notes: '' },
  { name: 'knowledge_sql', group: 'tools', category: 'knowledge', state: 'unsupported', impl: 'Python knowledge store SQL', notes: '' },
  { name: 'kg_add_entity', group: 'tools', category: 'knowledge_graph', state: 'port', impl: 'Knowledge graph store is a Python server component; phone keeps profile memory instead', notes: '' },
  { name: 'kg_add_relation', group: 'tools', category: 'knowledge_graph', state: 'port', impl: 'Knowledge graph store is a Python server component', notes: '' },
  { name: 'kg_query', group: 'tools', category: 'knowledge_graph', state: 'port', impl: 'Knowledge graph store is a Python server component', notes: '' },
  { name: 'kg_neighbors', group: 'tools', category: 'knowledge_graph', state: 'port', impl: 'Knowledge graph store is a Python server component', notes: '' },
  { name: 'llm', group: 'tools', category: 'inference', state: 'integrated', impl: 'BrainPlugin cloud routing (OpenRouter/NVIDIA/Google/Claude/OpenAI) + on-phone Gemma (LiteRT-LM)', notes: '' },
  { name: 'memory_manage', group: 'tools', category: 'memory', state: 'integrated', impl: 'MemoryPlugin + skills.ts "remember/forget"', notes: '' },
  { name: 'pdf_extract', group: 'tools', category: 'media', state: 'port', impl: 'No PDF text extractor bundled; paste text or share to the browser instead', notes: '' },
  { name: 'check_permission', group: 'tools', category: 'proactive', state: 'integrated', impl: 'Pilot confirms risky steps (PilotRules.risky) and remembers none automatically; STOP always works', notes: '' },
  { name: 'queue_action', group: 'tools', category: 'proactive', state: 'integrated', impl: 'Browser confirm steps (webagent approvePlan) queue an action until you say yes', notes: '' },
  { name: 'get_pending_actions', group: 'tools', category: 'proactive', state: 'integrated', impl: 'PhoneBrowser shows the running task\'s pending question/plan to approve', notes: '' },
  { name: 'record_decision', group: 'tools', category: 'proactive', state: 'integrated', impl: 'Your yes/no on a browser plan or Pilot confirmation is what decides each step; nothing is remembered silently', notes: '' },
  { name: 'execute_pending_actions', group: 'tools', category: 'proactive', state: 'integrated', impl: 'After your yes the browser agent runs the approved plan step by step', notes: '' },
  { name: 'repl', group: 'tools', category: 'code', state: 'unsupported', impl: 'No persistent Python REPL on Android', notes: '' },
  { name: 'retrieval', group: 'tools', category: 'memory', state: 'integrated', impl: 'Chat memory + file/photo search (MemoryPlugin, FilesPlugin)', notes: '' },
  { name: 'scan_chunks', group: 'tools', category: 'knowledge', state: 'port', impl: 'Semantic chunk scan needs the Python knowledge store', notes: '' },
  { name: 'shell_exec', group: 'tools', category: 'system', state: 'unsupported', impl: 'No POSIX shell sandbox on Android', notes: '' },
  { name: 'skill_manage', group: 'tools', category: 'skill', state: 'integrated', impl: 'Skill Manager (PhoneSkills.tsx): lists every skill/tool with its real status on the phone', notes: '' },
  { name: 'memory_store', group: 'tools', category: 'storage', state: 'integrated', impl: 'MemoryPlugin remembers facts (remember X) in Keystore-encrypted storage', notes: '' },
  { name: 'memory_retrieve', group: 'tools', category: 'storage', state: 'integrated', impl: 'skills.ts memoryNote()/facts() recall what was remembered', notes: '' },
  { name: 'memory_search', group: 'tools', category: 'storage', state: 'integrated', impl: 'skills.ts searches remembered facts + saved chats and file/photo search (FilesPlugin)', notes: '' },
  { name: 'memory_index', group: 'tools', category: 'storage', state: 'port', impl: 'Indexing a file/dir into a vector store is server side; local file search exists (airfiles searchFiles)', notes: '' },
  { name: 'text_to_speech', group: 'tools', category: 'audio', state: 'integrated', impl: 'VoicePlugin TTS with pitch/volume/voice tuning', notes: '' },
  { name: 'think', group: 'tools', category: 'reasoning', state: 'integrated', impl: 'Chat reasoning; Pilot/AI planning already reasons step by step', notes: '' },
  { name: 'user_profile_manage', group: 'tools', category: 'memory', state: 'integrated', impl: 'MemoryPlugin encrypted profile (PhoneMemory)', notes: '' },
  { name: 'web_search', group: 'tools', category: 'search', state: 'integrated', impl: 'CommandPlugin.lookup + skills.ts facts() (DuckDuckGo/Wikipedia)', notes: '' },
  { name: 'backup-files', group: 'skills', category: 'skill', state: 'unsupported', impl: 'shell_exec steps: needs a POSIX shell', notes: 'Create a timestamped backup archive of specified files or directory' },
  { name: 'calendar-prep', group: 'skills', category: 'skill', state: 'port', impl: 'Needs calendar connector (PC side)', notes: 'Prepare briefing materials for upcoming calendar events' },
  { name: 'code-lint', group: 'skills', category: 'skill', state: 'port', impl: 'file_read step; works on pasted text through chat', notes: 'Read a source file, analyze it for code quality issues, and report findings' },
  { name: 'code-test-gen', group: 'skills', category: 'skill', state: 'unsupported', impl: 'code_interpreter step (no Python on Android)', notes: 'Read a source file and generate unit tests for its functions and classes' },
  { name: 'compare-docs', group: 'skills', category: 'skill', state: 'port', impl: 'file_read step; paste both texts in chat instead', notes: 'Compare two documents and summarize their differences' },
  { name: 'daily-digest', group: 'skills', category: 'skill', state: 'integrated', impl: 'Morning brief command (weather + headlines + battery)', notes: 'Create a daily digest summarizing stored information and recent activity' },
  { name: 'data-analyze', group: 'skills', category: 'skill', state: 'unsupported', impl: 'Needs Python analysis runtime', notes: 'Analyze a data file and generate statistical insights and visualizations' },
  { name: 'dependency-audit', group: 'skills', category: 'skill', state: 'port', impl: 'Needs file_read + web_search; chat can do it on pasted manifests', notes: 'Check project dependencies for known vulnerabilities and outdated packages' },
  { name: 'email-draft', group: 'skills', category: 'skill', state: 'integrated', impl: 'Chat composes email drafts', notes: 'Draft a professional email response based on context and intent' },
  { name: 'file-deduplicator', group: 'skills', category: 'skill', state: 'unsupported', impl: 'shell_exec checksums', notes: 'Find and report duplicate files in a directory by comparing checksums' },
  { name: 'file-organizer', group: 'skills', category: 'skill', state: 'unsupported', impl: 'shell_exec file moves (Android scoped storage)', notes: 'Organize files in a directory by type (images, documents, code, etc.)' },
  { name: 'knowledge-extract', group: 'skills', category: 'skill', state: 'port', impl: 'Needs file_read + Python memory store', notes: 'Extract structured knowledge from a document and store in memory' },
  { name: 'meeting-notes', group: 'skills', category: 'skill', state: 'integrated', impl: 'Chat structurises notes; notifications/voice notes can be pasted', notes: 'Generate structured meeting notes from a transcript or raw notes' },
  { name: 'pdf-summarize', group: 'skills', category: 'skill', state: 'port', impl: 'No PDF text extraction library on Android yet', notes: 'Extract text from a PDF document and generate a structured summary' },
  { name: 'search-and-index', group: 'skills', category: 'skill', state: 'unsupported', impl: 'shell_exec + knowledge index (server side)', notes: 'Search for documents matching a query and index them into memory for future retrieval' },
  { name: 'security-scan', group: 'skills', category: 'skill', state: 'port', impl: 'file_read step; chat can review pasted code', notes: 'Scan source code for common security vulnerabilities and report findings' },
  { name: 'todo-from-notes', group: 'skills', category: 'skill', state: 'integrated', impl: 'Chat extracts to-do items; reminders can be created from them', notes: 'Extract actionable todo items from unstructured notes' },
  { name: 'topic-research', group: 'skills', category: 'skill', state: 'integrated', impl: 'skills.ts web lookup + news + memory synthesis in chat', notes: 'Research a topic using web search, check memory for prior knowledge, and synthesize findings' },
  { name: 'translate-doc', group: 'skills', category: 'skill', state: 'integrated', impl: 'Chat translation (and Camera vision translation)', notes: 'Translate a document from one language to another while preserving formatting' },
  { name: 'web-summarize', group: 'skills', category: 'skill', state: 'integrated', impl: 'airbrowser reads page text (browserText) for summarising', notes: 'Fetch a web page and summarize its content into key points' },
  { name: 'apple_calendar', group: 'connectors', category: 'connector', state: 'unsupported', impl: 'Apple Calendar (macOS only)', notes: '' },
  { name: 'apple_contacts', group: 'connectors', category: 'connector', state: 'unsupported', impl: 'Apple Contacts (macOS only)', notes: '' },
  { name: 'apple_health', group: 'connectors', category: 'connector', state: 'unsupported', impl: 'Apple Health (iOS only)', notes: '' },
  { name: 'apple_music', group: 'connectors', category: 'connector', state: 'unsupported', impl: 'Apple Music (macOS only)', notes: '' },
  { name: 'apple_notes', group: 'connectors', category: 'connector', state: 'unsupported', impl: 'Apple Notes (macOS only)', notes: '' },
  { name: 'attachment_store', group: 'connectors', category: 'connector', state: 'unsupported', impl: 'Not applicable on Android (server/desktop runtime component)', notes: '' },
  { name: 'chunker', group: 'connectors', category: 'connector', state: 'unsupported', impl: 'Not applicable on Android (server/desktop runtime component)', notes: '' },
  { name: 'dropbox', group: 'connectors', category: 'connector', state: 'unsupported', impl: 'Dropbox OAuth connector is PC/server side', notes: '' },
  { name: 'embedding_store', group: 'connectors', category: 'connector', state: 'unsupported', impl: 'Not applicable on Android (server/desktop runtime component)', notes: '' },
  { name: 'embeddings', group: 'connectors', category: 'connector', state: 'unsupported', impl: 'Not applicable on Android (server/desktop runtime component)', notes: '' },
  { name: 'gcalendar', group: 'connectors', category: 'connector', state: 'unsupported', impl: 'Google OAuth connector is PC/server side', notes: '' },
  { name: 'gcontacts', group: 'connectors', category: 'connector', state: 'unsupported', impl: 'Google OAuth connector is PC/server side', notes: '' },
  { name: 'gdrive', group: 'connectors', category: 'connector', state: 'unsupported', impl: 'Google OAuth connector is PC/server side', notes: '' },
  { name: 'github_notifications', group: 'connectors', category: 'connector', state: 'unsupported', impl: 'GitHub OAuth connector is PC side', notes: '' },
  { name: 'gmail', group: 'connectors', category: 'connector', state: 'unsupported', impl: 'OAuth connector is PC/server side', notes: '' },
  { name: 'gmail_imap', group: 'connectors', category: 'connector', state: 'unsupported', impl: 'IMAP connector is PC/server side', notes: '' },
  { name: 'google_auth', group: 'connectors', category: 'connector', state: 'unsupported', impl: 'Not applicable on Android (server/desktop runtime component)', notes: '' },
  { name: 'google_tasks', group: 'connectors', category: 'connector', state: 'unsupported', impl: 'Google OAuth connector is PC/server side', notes: '' },
  { name: 'granola', group: 'connectors', category: 'connector', state: 'unsupported', impl: 'Desktop meeting notes connector', notes: '' },
  { name: 'hackernews', group: 'connectors', category: 'connector', state: 'port', impl: 'RSS readable through lookup news; dedicated connector not ported', notes: '' },
  { name: 'hybrid_search', group: 'connectors', category: 'connector', state: 'unsupported', impl: 'Not applicable on Android (server/desktop runtime component)', notes: '' },
  { name: 'imap', group: 'connectors', category: 'connector', state: 'unsupported', impl: 'Not applicable on Android (server/desktop runtime component)', notes: '' },
  { name: 'imessage', group: 'connectors', category: 'connector', state: 'unsupported', impl: 'Apple Messages (macOS only)', notes: '' },
  { name: 'news_rss', group: 'connectors', category: 'connector', state: 'integrated', impl: 'CommandPlugin.lookup news (Google News RSS)', notes: '' },
  { name: 'notion', group: 'connectors', category: 'connector', state: 'unsupported', impl: 'Notion connector is PC/server side', notes: '' },
  { name: 'oauth', group: 'connectors', category: 'connector', state: 'unsupported', impl: 'Not applicable on Android (server/desktop runtime component)', notes: '' },
  { name: 'obsidian', group: 'connectors', category: 'connector', state: 'unsupported', impl: 'Local vault connector is desktop side', notes: '' },
  { name: 'oura', group: 'connectors', category: 'connector', state: 'unsupported', impl: 'Cloud health connector', notes: '' },
  { name: 'outlook', group: 'connectors', category: 'connector', state: 'unsupported', impl: 'Microsoft OAuth connector is PC/server side', notes: '' },
  { name: 'pipeline', group: 'connectors', category: 'connector', state: 'unsupported', impl: 'Not applicable on Android (server/desktop runtime component)', notes: '' },
  { name: 'retriever', group: 'connectors', category: 'connector', state: 'unsupported', impl: 'Not applicable on Android (server/desktop runtime component)', notes: '' },
  { name: 'scheduler', group: 'connectors', category: 'connector', state: 'unsupported', impl: 'Not applicable on Android (server/desktop runtime component)', notes: '' },
  { name: 'slack_connector', group: 'connectors', category: 'connector', state: 'unsupported', impl: 'Slack connector is PC/server side', notes: '' },
  { name: 'spotify', group: 'connectors', category: 'connector', state: 'port', impl: 'Media keys already control playback (CommandPlugin)', notes: '' },
  { name: 'store', group: 'connectors', category: 'connector', state: 'unsupported', impl: 'Not applicable on Android (server/desktop runtime component)', notes: '' },
  { name: 'strava', group: 'connectors', category: 'connector', state: 'unsupported', impl: 'Cloud fitness connector', notes: '' },
  { name: 'sync_engine', group: 'connectors', category: 'connector', state: 'unsupported', impl: 'Not applicable on Android (server/desktop runtime component)', notes: '' },
  { name: 'weather', group: 'connectors', category: 'connector', state: 'integrated', impl: 'open-meteo forecast in skills.ts', notes: '' },
  { name: 'whatsapp', group: 'connectors', category: 'connector', state: 'unsupported', impl: 'WhatsApp connector is PC side', notes: '' },
  { name: 'bluebubbles', group: 'channels', category: 'channel', state: 'unsupported', impl: 'Cloud messaging channel — runs on the PC/server', notes: '' },
  { name: 'discord_channel', group: 'channels', category: 'channel', state: 'unsupported', impl: 'Cloud messaging channel — runs on the PC/server', notes: '' },
  { name: 'email_channel', group: 'channels', category: 'channel', state: 'unsupported', impl: 'Cloud messaging channel — runs on the PC/server', notes: '' },
  { name: 'feishu', group: 'channels', category: 'channel', state: 'unsupported', impl: 'Cloud messaging channel — runs on the PC/server', notes: '' },
  { name: 'gmail', group: 'channels', category: 'channel', state: 'unsupported', impl: 'Cloud messaging channel — runs on the PC/server', notes: '' },
  { name: 'google_chat', group: 'channels', category: 'channel', state: 'unsupported', impl: 'Cloud messaging channel — runs on the PC/server', notes: '' },
  { name: 'imessage_daemon', group: 'channels', category: 'channel', state: 'unsupported', impl: 'Cloud messaging channel — runs on the PC/server', notes: '' },
  { name: 'irc_channel', group: 'channels', category: 'channel', state: 'unsupported', impl: 'Cloud messaging channel — runs on the PC/server', notes: '' },
  { name: 'line_channel', group: 'channels', category: 'channel', state: 'unsupported', impl: 'Cloud messaging channel — runs on the PC/server', notes: '' },
  { name: 'mastodon_channel', group: 'channels', category: 'channel', state: 'unsupported', impl: 'Cloud messaging channel — runs on the PC/server', notes: '' },
  { name: 'matrix_channel', group: 'channels', category: 'channel', state: 'unsupported', impl: 'Cloud messaging channel — runs on the PC/server', notes: '' },
  { name: 'mattermost', group: 'channels', category: 'channel', state: 'unsupported', impl: 'Cloud messaging channel — runs on the PC/server', notes: '' },
  { name: 'messenger_channel', group: 'channels', category: 'channel', state: 'unsupported', impl: 'Cloud messaging channel — runs on the PC/server', notes: '' },
  { name: 'nostr_channel', group: 'channels', category: 'channel', state: 'unsupported', impl: 'Cloud messaging channel — runs on the PC/server', notes: '' },
  { name: 'reddit_channel', group: 'channels', category: 'channel', state: 'unsupported', impl: 'Cloud messaging channel — runs on the PC/server', notes: '' },
  { name: 'rocketchat_channel', group: 'channels', category: 'channel', state: 'unsupported', impl: 'Cloud messaging channel — runs on the PC/server', notes: '' },
  { name: 'sendblue', group: 'channels', category: 'channel', state: 'unsupported', impl: 'Cloud messaging channel — runs on the PC/server', notes: '' },
  { name: 'signal_channel', group: 'channels', category: 'channel', state: 'unsupported', impl: 'Cloud messaging channel — runs on the PC/server', notes: '' },
  { name: 'slack', group: 'channels', category: 'channel', state: 'unsupported', impl: 'Cloud messaging channel — runs on the PC/server', notes: '' },
  { name: 'slack_daemon', group: 'channels', category: 'channel', state: 'unsupported', impl: 'Cloud messaging channel — runs on the PC/server', notes: '' },
  { name: 'teams', group: 'channels', category: 'channel', state: 'unsupported', impl: 'Cloud messaging channel — runs on the PC/server', notes: '' },
  { name: 'telegram', group: 'channels', category: 'channel', state: 'unsupported', impl: 'Cloud messaging channel — runs on the PC/server', notes: '' },
  { name: 'twilio_sms', group: 'channels', category: 'channel', state: 'unsupported', impl: 'Cloud messaging channel — runs on the PC/server', notes: '' },
  { name: 'twitch_channel', group: 'channels', category: 'channel', state: 'unsupported', impl: 'Cloud messaging channel — runs on the PC/server', notes: '' },
  { name: 'twitter_channel', group: 'channels', category: 'channel', state: 'unsupported', impl: 'Cloud messaging channel — runs on the PC/server', notes: '' },
  { name: 'viber_channel', group: 'channels', category: 'channel', state: 'unsupported', impl: 'Cloud messaging channel — runs on the PC/server', notes: '' },
  { name: 'webchat', group: 'channels', category: 'channel', state: 'port', impl: 'The phone app itself is the chat surface', notes: '' },
  { name: 'webhook', group: 'channels', category: 'channel', state: 'unsupported', impl: 'Cloud messaging channel — runs on the PC/server', notes: '' },
  { name: 'whatsapp', group: 'channels', category: 'channel', state: 'unsupported', impl: 'Cloud messaging channel — runs on the PC/server', notes: '' },
  { name: 'whatsapp_baileys', group: 'channels', category: 'channel', state: 'unsupported', impl: 'Cloud messaging channel — runs on the PC/server', notes: '' },
  { name: 'xmpp_channel', group: 'channels', category: 'channel', state: 'unsupported', impl: 'Cloud messaging channel — runs on the PC/server', notes: '' },
  { name: 'zulip_channel', group: 'channels', category: 'channel', state: 'unsupported', impl: 'Cloud messaging channel — runs on the PC/server', notes: '' },
  { name: '*(phone notifications)*', group: 'channels', category: 'channel', state: 'integrated', impl: 'NoticePlugin reads/replies notifications you allow', notes: '' },
  { name: 'apple_fm', group: 'engines', category: 'engine', state: 'unsupported', impl: 'Apple Foundation Models (macOS/iOS only)', notes: '' },
  { name: 'apple_fm_shim', group: 'engines', category: 'engine', state: 'unsupported', impl: 'Apple Foundation Models shim (macOS/iOS only)', notes: '' },
  { name: 'cloud', group: 'engines', category: 'engine', state: 'integrated', impl: 'BrainPlugin cloud routing (OpenRouter/NVIDIA/Google/Claude/OpenAI)', notes: '' },
  { name: 'gemma_cpp', group: 'engines', category: 'engine', state: 'integrated', impl: 'Gemma on this phone via LiteRT-LM (BrainPlugin.gemma)', notes: '' },
  { name: 'litellm', group: 'engines', category: 'engine', state: 'unsupported', impl: 'LiteLLM proxy is server side', notes: '' },
  { name: 'multi', group: 'engines', category: 'engine', state: 'integrated', impl: 'Brain routes across providers in your order', notes: '' },
  { name: 'nexa_shim', group: 'engines', category: 'engine', state: 'unsupported', impl: 'Nexa SDK is desktop only', notes: '' },
  { name: 'nim', group: 'engines', category: 'engine', state: 'integrated', impl: 'NVIDIA NIM key in BrainPlugin cloud routing', notes: '' },
  { name: 'ollama', group: 'engines', category: 'engine', state: 'unsupported', impl: 'Ollama runs on a PC; link the phone to the PC instead', notes: '' },
  { name: 'openai_compat_engines', group: 'engines', category: 'engine', state: 'integrated', impl: '"Another AI": any OpenAI-compatible endpoint', notes: '' },
  { name: 'cartesia_tts', group: 'speech', category: 'speech', state: 'unsupported', impl: 'Cloud TTS is a server component', notes: '' },
  { name: 'deepgram', group: 'speech', category: 'speech', state: 'unsupported', impl: 'Cloud STT/TTS is a server component', notes: '' },
  { name: 'elevenlabs_tts', group: 'speech', category: 'speech', state: 'unsupported', impl: 'Cloud TTS is a server component', notes: '' },
  { name: 'faster_whisper', group: 'speech', category: 'speech', state: 'port', impl: 'Local Whisper runs in the desktop/server runtime', notes: '' },
  { name: 'kokoro_tts', group: 'speech', category: 'speech', state: 'unsupported', impl: 'Kokoro runs on the linked PC only', notes: '' },
  { name: 'openai_tts', group: 'speech', category: 'speech', state: 'unsupported', impl: 'Cloud TTS is a server component', notes: '' },
  { name: 'openai_whisper', group: 'speech', category: 'speech', state: 'unsupported', impl: 'Cloud transcription is a server component', notes: '' },
  { name: 'tts', group: 'speech', category: 'speech', state: 'integrated', impl: 'VoicePlugin TextToSpeech (rate, pitch, volume, voices)', notes: '' },
  { name: 'voice_io', group: 'speech', category: 'speech', state: 'integrated', impl: 'VoicePlugin speech recognition + synthesis', notes: '' },
  { name: 'audit', group: 'security', category: 'security', state: 'unsupported', impl: 'Python runtime guard; not shipped on the phone', notes: '' },
  { name: 'boundary', group: 'security', category: 'security', state: 'unsupported', impl: 'Python runtime guard; not shipped on the phone', notes: '' },
  { name: 'capabilities', group: 'security', category: 'security', state: 'port', impl: 'Capability registry is a Python runtime component', notes: '' },
  { name: 'credential_stripper', group: 'security', category: 'security', state: 'integrated', impl: 'PilotRules.redact + skills.ts SECRET filter; passwords never leave Keystore', notes: '' },
  { name: 'data_boundary_audit', group: 'security', category: 'security', state: 'unsupported', impl: 'Python runtime guard; not shipped on the phone', notes: '' },
  { name: 'file_policy', group: 'security', category: 'security', state: 'unsupported', impl: 'Python runtime guard; not shipped on the phone', notes: '' },
  { name: 'file_utils', group: 'security', category: 'security', state: 'unsupported', impl: 'Python runtime guard; not shipped on the phone', notes: '' },
  { name: 'guardrails', group: 'security', category: 'security', state: 'integrated', impl: 'PilotRules.risky confirmations; browser SENSITIVE confirm', notes: '' },
  { name: 'injection_scanner', group: 'security', category: 'security', state: 'integrated', impl: 'Web text is marked untrusted in skills.ts facts()', notes: '' },
  { name: 'rate_limiter', group: 'security', category: 'security', state: 'unsupported', impl: 'Python runtime guard; not shipped on the phone', notes: '' },
  { name: 'runtime', group: 'security', category: 'security', state: 'unsupported', impl: 'Python runtime guard; not shipped on the phone', notes: '' },
  { name: 'scanner', group: 'security', category: 'security', state: 'unsupported', impl: 'Python runtime guard; not shipped on the phone', notes: '' },
  { name: 'severity_policy', group: 'security', category: 'security', state: 'unsupported', impl: 'Python runtime guard; not shipped on the phone', notes: '' },
  { name: 'signing', group: 'security', category: 'security', state: 'unsupported', impl: 'Python runtime guard; not shipped on the phone', notes: '' },
  { name: 'ssrf', group: 'security', category: 'security', state: 'integrated', impl: 'CommandPlugin.lookup fixed hosts; Windows-only tool lookups not exposed', notes: '' },
  { name: 'subprocess_sandbox', group: 'security', category: 'security', state: 'unsupported', impl: 'Python runtime guard; not shipped on the phone', notes: '' },
  { name: 'taint', group: 'security', category: 'security', state: 'unsupported', impl: 'Python runtime guard; not shipped on the phone', notes: '' },
  { name: 'types', group: 'security', category: 'security', state: 'unsupported', impl: 'Python runtime guard; not shipped on the phone', notes: '' },
  { name: 'a2a', group: 'packages', category: 'package', state: 'unsupported', impl: 'Agent-to-agent protocol (server)', notes: '' },
  { name: 'agents', group: 'packages', category: 'package', state: 'unsupported', impl: 'Server-side agent orchestration (deep research, native react, openhands…)', notes: '' },
  { name: 'analytics', group: 'packages', category: 'package', state: 'unsupported', impl: 'Telemetry (PC/browser HUD only)', notes: '' },
  { name: 'bench', group: 'packages', category: 'package', state: 'unsupported', impl: 'Benchmarking', notes: '' },
  { name: 'cli', group: 'packages', category: 'package', state: 'unsupported', impl: 'Desktop CLI', notes: '' },
  { name: 'connectors', group: 'packages', category: 'package', state: 'partial', impl: 'See section 3', notes: '' },
  { name: 'core', group: 'packages', category: 'package', state: 'unsupported', impl: 'Python runtime core', notes: '' },
  { name: 'daemon', group: 'packages', category: 'package', state: 'unsupported', impl: 'Background daemon', notes: '' },
  { name: 'engine', group: 'packages', category: 'package', state: 'partial', impl: 'See section 5', notes: '' },
  { name: 'evals', group: 'packages', category: 'package', state: 'unsupported', impl: 'Evaluation harness', notes: '' },
  { name: 'intelligence', group: 'packages', category: 'package', state: 'unsupported', impl: 'Model catalog (desktop)', notes: '' },
  { name: 'languages', group: 'packages', category: 'package', state: 'integrated', impl: 'Language packs (en/hi) — voice/language UI exists on Android', notes: '' },
  { name: 'learning', group: 'packages', category: 'package', state: 'unsupported', impl: 'Learning/routing optimisation (server)', notes: '' },
  { name: 'mcp', group: 'packages', category: 'package', state: 'port', impl: 'MCP client/server (stdio/HTTP)', notes: '' },
  { name: 'memory', group: 'packages', category: 'package', state: 'integrated', impl: 'Server memory service; Android has MemoryPlugin + skills memory', notes: '' },
  { name: 'mining', group: 'packages', category: 'package', state: 'unsupported', impl: 'GPU mining (desktop)', notes: '' },
  { name: 'operators', group: 'packages', category: 'package', state: 'unsupported', impl: 'Data operators (server)', notes: '' },
  { name: 'prompt', group: 'packages', category: 'package', state: 'unsupported', impl: 'Prompt builder (server)', notes: '' },
  { name: 'recipes', group: 'packages', category: 'package', state: 'unsupported', impl: 'Agent recipes (server)', notes: '' },
  { name: 'sandbox', group: 'packages', category: 'package', state: 'unsupported', impl: 'Sandboxed execution (WASM/subprocess) — desktop', notes: '' },
  { name: 'scheduler', group: 'packages', category: 'package', state: 'integrated', impl: 'Scheduled jobs; Android has AlarmManager reminders', notes: '' },
  { name: 'sdk.py', group: 'packages', category: 'package', state: 'unsupported', impl: 'Python SDK', notes: '' },
  { name: 'security', group: 'packages', category: 'package', state: 'partial', impl: 'See section 7', notes: '' },
  { name: 'server', group: 'packages', category: 'package', state: 'partial', impl: 'FastAPI server; PC control/browser_control/pilot_mode/vision_mode are PC side. Pilot mode + Vision mode exist natively on Android', notes: '' },
  { name: 'sessions', group: 'packages', category: 'package', state: 'unsupported', impl: 'Session store (server)', notes: '' },
  { name: 'skills', group: 'packages', category: 'package', state: 'integrated', impl: 'Skill runtime (Python) is server side; Android Skill Manager shows the audited status of every skill on this phone', notes: '' },
  { name: 'speech', group: 'packages', category: 'package', state: 'partial', impl: 'See section 6', notes: '' },
  { name: 'system', group: 'packages', category: 'package', state: 'unsupported', impl: 'System builder (server)', notes: '' },
  { name: 'telemetry', group: 'packages', category: 'package', state: 'unsupported', impl: 'Energy/latency telemetry (desktop)', notes: '' },
  { name: 'templates', group: 'packages', category: 'package', state: 'port', impl: 'Agent templates (16 TOML personas) — portable as prompt presets in chat', notes: '' },
  { name: 'tools', group: 'packages', category: 'package', state: 'partial', impl: 'See section 1', notes: '' },
  { name: 'traces', group: 'packages', category: 'package', state: 'unsupported', impl: 'Trace store (server)', notes: '' },
  { name: 'ultron_desktop.py / ultron_voice.py / voice_id.py', group: 'packages', category: 'package', state: 'unsupported', impl: 'Desktop entry points; voice id model is used by PC', notes: '' },
  { name: 'widget_orb', group: 'packages', category: 'package', state: 'integrated', impl: 'Orb widget images; Android draws its own orb + hologram', notes: '' },
  { name: 'workflow', group: 'packages', category: 'package', state: 'unsupported', impl: 'Workflow graph engine (server)', notes: '' },
  { name: 'examples/browser_assistant', group: 'examples', category: 'example', state: 'integrated', impl: 'airbrowser website tasks + Chrome automation (v2.2.0)', notes: '' },
  { name: 'examples/code_companion', group: 'examples', category: 'example', state: 'unsupported', impl: 'Desktop code environment', notes: '' },
  { name: 'examples/cross_device_travel', group: 'examples', category: 'example', state: 'unsupported', impl: 'Multi-host orchestration', notes: '' },
  { name: 'examples/daily_digest', group: 'examples', category: 'example', state: 'integrated', impl: 'Morning brief command', notes: '' },
  { name: 'examples/deep_research', group: 'examples', category: 'example', state: 'port', impl: 'Multi-step research loop; chat does topic research', notes: '' },
  { name: 'examples/doc_qa', group: 'examples', category: 'example', state: 'port', impl: 'Needs document ingestion on device', notes: '' },
  { name: 'examples/messaging_hub', group: 'examples', category: 'example', state: 'unsupported', impl: 'Cloud messaging channels', notes: '' },
  { name: 'examples/multi_model_router', group: 'examples', category: 'example', state: 'integrated', impl: 'BrainPlugin routes across providers', notes: '' },
  { name: 'examples/scheduled_ops', group: 'examples', category: 'example', state: 'integrated', impl: 'Reminders + routines', notes: '' },
  { name: 'examples/security_scanner', group: 'examples', category: 'example', state: 'unsupported', impl: 'Python scanner runtime', notes: '' },
  { name: 'examples/twitter_bot', group: 'examples', category: 'example', state: 'unsupported', impl: 'Social bot needs server', notes: '' },
  { name: 'examples/ultron', group: 'examples', category: 'example', state: 'integrated', impl: 'The assistant itself (this app)', notes: '' },
  { name: 'recipes/data/*.toml (9)', group: 'examples', category: 'example', state: 'unsupported', impl: 'Agent recipes for the desktop/server runner', notes: '' },
  { name: 'templates/data/*.toml (16 agent personas)', group: 'examples', category: 'example', state: 'port', impl: 'Chat personas can follow them; not yet selectable', notes: '' },
];

export type CatalogCount = { total: number; integrated: number; port: number; unsupported: number; partial: number };
/** Totals per group, computed from the catalog itself. */
export function catalogCounts(): Record<SkillGroup, CatalogCount> {
  const out = {} as Record<SkillGroup, CatalogCount>;
  for (const g of SKILL_GROUPS) out[g.id] = { total: 0, integrated: 0, port: 0, unsupported: 0, partial: 0 };
  for (const it of SKILL_CATALOG) {
    const c = out[it.group];
    if (!c) continue;
    c.total++;
    c[it.state]++;
  }
  return out;
}

/** The whole inventory's totals across all groups. */
export function catalogTotals(): CatalogCount {
  const all: CatalogCount = { total: 0, integrated: 0, port: 0, unsupported: 0, partial: 0 };
  for (const c of Object.values(catalogCounts())) {
    all.total += c.total; all.integrated += c.integrated; all.port += c.port; all.unsupported += c.unsupported; all.partial += c.partial;
  }
  return all;
}

/** Items whose name, category, description or phone note matches the query. */
export function searchCatalog(query: string, group?: SkillGroup): CatalogItem[] {
  const q = query.trim().toLowerCase();
  return SKILL_CATALOG.filter((it) => {
    if (group && it.group !== group) return false;
    if (!q) return true;
    return `${it.name} ${it.category} ${it.impl} ${it.notes}`.toLowerCase().includes(q);
  });
}
/** The three answers the Skill Manager shows. */
export const STATE_LABEL: Record<SkillState, string> = {
  integrated: 'On this phone',
  port: 'Needs porting',
  unsupported: 'Not on phone',
  partial: 'Partly on phone',
};
export const STATE_MARK: Record<SkillState, string> = { integrated: '✓', port: '◇', unsupported: '—', partial: '◐' };
