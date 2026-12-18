/* Personal AI — frontend logic (vanilla JS, no build step). */

"use strict";

const $ = (sel) => document.querySelector(sel);
const $$ = (sel) => Array.from(document.querySelectorAll(sel));

const state = {
  sessionId: null,
  sessions: [],
  streaming: false,
  engine: null,
  pendingImages: [], // data-URLs waiting to be sent with the next message
};

const NATIVE = !!(window.Native && window.Native.available);

const browserTz = Intl.DateTimeFormat().resolvedOptions().timeZone || "";

/* ------------------------------------------------------------------ */
/* API helpers                                                        */
/* ------------------------------------------------------------------ */

async function api(path, opts = {}) {
  const res = await fetch(path, {
    headers: { "Content-Type": "application/json" },
    ...opts,
  });
  if (!res.ok) {
    let detail = res.statusText;
    try {
      const body = await res.json();
      detail = body.detail || detail;
    } catch (_) { /* keep statusText */ }
    throw new Error(detail);
  }
  return res.json();
}

/* ------------------------------------------------------------------ */
/* Tiny markdown renderer (safe: escapes HTML first)                  */
/* ------------------------------------------------------------------ */

function escapeHtml(s) {
  return s.replace(/&/g, "&amp;").replace(/</g, "&lt;").replace(/>/g, "&gt;")
          .replace(/"/g, "&quot;");
}

function renderMarkdown(src) {
  const codeBlocks = [];
  // Pull out fenced code blocks first so inline rules don't touch them.
  let text = src.replace(/```([\w+-]*)\n?([\s\S]*?)```/g, (_, lang, code) => {
    codeBlocks.push(`<pre><code>${escapeHtml(code.replace(/\n$/, ""))}</code></pre>`);
    return `\u0000CB${codeBlocks.length - 1}\u0000`;
  });

  text = escapeHtml(text);

  // Inline code
  text = text.replace(/`([^`\n]+)`/g, "<code>$1</code>");
  // Bold / italic
  text = text.replace(/\*\*\*([^*]+)\*\*\*/g, "<strong><em>$1</em></strong>");
  text = text.replace(/\*\*([^*]+)\*\*/g, "<strong>$1</strong>");
  text = text.replace(/(^|[\s(])\*([^*\n]+)\*/g, "$1<em>$2</em>");
  text = text.replace(/(^|[\s(])_([^_\n]+)_/g, "$1<em>$2</em>");
  // Links
  text = text.replace(/\[([^\]]+)\]\((https?:\/\/[^)\s]+)\)/g,
    '<a href="$2" target="_blank" rel="noopener">$1</a>');
  // Headings
  text = text.replace(/^### (.+)$/gm, "<h3>$1</h3>");
  text = text.replace(/^## (.+)$/gm, "<h2>$1</h2>");
  text = text.replace(/^# (.+)$/gm, "<h1>$1</h1>");
  // HR
  text = text.replace(/^---$/gm, "<hr>");
  // Blockquotes
  text = text.replace(/^&gt; ?(.*)$/gm, "<blockquote>$1</blockquote>");
  text = text.replace(/(<blockquote>[\s\S]*?<\/blockquote>)(?!\s*<blockquote>)/g,
    (m) => m.replace(/\n/g, "<br>"));

  // Lists
  text = text.replace(/^([ \t]*[-*+] )(.+)$/gm, "<li>$2</li>");
  text = text.replace(/(<li>[\s\S]*?<\/li>)(?!\s*<li>)/g, "<ul>$1</ul>");
  text = text.replace(/^([ \t]*)\d+\. (.+)$/gm, "<li>$2</li>");

  // Paragraphs: blank-line separated chunks that aren't block-level
  text = text.split(/\n{2,}/).map((chunk) => {
    const t = chunk.trim();
    if (!t) return "";
    if (/^<(h\d|ul|ol|pre|blockquote|hr|table)/.test(t)) return t;
    return `<p>${t.replace(/\n/g, "<br>")}</p>`;
  }).join("\n");

  // Restore code blocks
  text = text.replace(/\u0000CB(\d+)\u0000/g, (_, i) => codeBlocks[+i]);
  return text;
}

/* ------------------------------------------------------------------ */
/* Views & navigation                                                 */
/* ------------------------------------------------------------------ */

function showView(name) {
  $$(".view").forEach((v) => v.classList.remove("active"));
  $(`#view-${name}`).classList.add("active");
  $$(".nav-tab").forEach((t) =>
    t.classList.toggle("active", t.dataset.view === name));
  if (name === "memory") loadMemories();
  if (name === "skills") loadSkills();
  if (name === "settings") loadSettingsForm();
}

$$(".nav-tab").forEach((t) =>
  t.addEventListener("click", () => showView(t.dataset.view)));

function toggleSidebar() {
  $("#sidebar").classList.toggle("collapsed");
}
["#btn-toggle-sidebar", "#btn-toggle-sidebar2",
 "#btn-toggle-sidebar3", "#btn-toggle-sidebar4"].forEach((sel) =>
  $(sel).addEventListener("click", toggleSidebar));

/* ------------------------------------------------------------------ */
/* Sessions                                                           */
/* ------------------------------------------------------------------ */

async function loadSessions() {
  try {
    state.sessions = await api("/api/sessions");
  } catch (e) {
    state.sessions = [];
  }
  const list = $("#session-list");
  list.innerHTML = "";
  if (!state.sessions.length) {
    list.innerHTML = '<div class="empty-state" style="padding:14px 6px;font-size:13px">No conversations yet</div>';
    return;
  }
  for (const s of state.sessions) {
    const el = document.createElement("div");
    el.className = "session-item" + (s.id === state.sessionId ? " active" : "");
    el.innerHTML = `<span class="s-title"></span><button class="s-del" title="Delete">🗑</button>`;
    el.querySelector(".s-title").textContent = s.title || "New chat";
    el.addEventListener("click", (ev) => {
      if (ev.target.classList.contains("s-del")) return;
      openSession(s.id, s.title);
    });
    el.querySelector(".s-del").addEventListener("click", async (ev) => {
      ev.stopPropagation();
      if (!confirm(`Delete “${s.title || "New chat"}”?`)) return;
      try {
        await api(`/api/sessions/${s.id}`, { method: "DELETE" });
        if (state.sessionId === s.id) newChat();
        await loadSessions();
      } catch (e) { alert(e.message); }
    });
    list.appendChild(el);
  }
}

async function openSession(id, title) {
  state.sessionId = id;
  $("#chat-title").textContent = title || "New chat";
  $("#welcome").classList.add("hidden");
  const msgs = $("#messages");
  msgs.innerHTML = '<div id="welcome" class="welcome hidden"></div>';
  try {
    const history = await api(`/api/sessions/${id}/messages`);
    if (history.length) {
      $("#welcome")?.remove();
      for (const m of history) {
        if (m.content) appendMessage(m.role, m.content, { silent: true });
      }
      scrollBottom();
    } else {
      showWelcome();
    }
  } catch (e) {
    showWelcome();
  }
  await loadSessions();
  closeSidebarOnMobile();
}

function newChat() {
  state.sessionId = null;
  $("#chat-title").textContent = "New chat";
  showWelcome();
  loadSessions();
  closeSidebarOnMobile();
  $("#chat-input").focus();
}

function showWelcome() {
  const msgs = $("#messages");
  msgs.innerHTML = `
    <div id="welcome" class="welcome">
      <div class="welcome-logo">🧠</div>
      <h2>Your own AI, on your own device</h2>
      <p>Built on <a href="https://github.com/open-jarvis/OpenJarvis" target="_blank" rel="noopener">OpenJarvis</a> —
         conversations, memory, and skills all stay local.</p>
      <div class="suggests">
        <button class="suggest">What can you do?</button>
        <button class="suggest">Remember that I prefer concise answers</button>
        <button class="suggest">What do you remember about me?</button>
        <button class="suggest">What skills do you have?</button>
      </div>
    </div>`;
  bindSuggests();
}

function closeSidebarOnMobile() {
  if (window.innerWidth <= 900) $("#sidebar").classList.add("collapsed");
}

/* ------------------------------------------------------------------ */
/* Chat                                                               */
/* ------------------------------------------------------------------ */

function appendMessage(role, content, opts = {}) {
  const welcome = $("#welcome");
  if (welcome) welcome.remove();

  const wrap = document.createElement("div");
  wrap.className = `msg ${role}`;
  const avatar = role === "user" ? "🧑" : "🧠";
  wrap.innerHTML = `<div class="avatar">${avatar}</div><div class="bubble"></div>`;
  const bubble = wrap.querySelector(".bubble");
  if (role === "user") {
    bubble.textContent = content;
  } else {
    bubble.innerHTML = renderMarkdown(content);
  }
  if (opts.images && opts.images.length) {
    const gal = document.createElement("div");
    gal.className = "msg-images";
    for (const src of opts.images) {
      const cell = document.createElement("span");
      cell.className = "img-cell";
      const img = document.createElement("img");
      img.src = src;
      img.alt = "attached photo";
      img.loading = "lazy";
      cell.appendChild(img);
      if (NATIVE) {
        const share = document.createElement("button");
        share.className = "img-share";
        share.type = "button";
        share.title = "Share";
        share.textContent = "↗";
        share.addEventListener("click", () => {
          Native.call("shareDataUrl", { dataUrl: src }).catch(() => {});
        });
        cell.appendChild(share);
      }
      gal.appendChild(cell);
    }
    bubble.appendChild(gal);
  }
  $("#messages").appendChild(wrap);
  if (!opts.silent) scrollBottom();
  return bubble;
}

function scrollBottom() {
  const m = $("#messages");
  m.scrollTop = m.scrollHeight;
}

function setStreaming(on) {
  state.streaming = on;
  $("#btn-send").disabled = on;
  $("#chat-input").disabled = on;
}

async function sendMessage(text) {
  if (state.streaming) return;
  text = text.trim();
  if (!text) return;

  const isNewConversation = !state.sessionId;
  const images = state.pendingImages.slice(0, 4);
  state.pendingImages = [];
  renderAttachStrip();

  $("#chat-input").value = "";
  autoGrow();
  appendMessage("user", text, { images });
  setStreaming(true);

  // 1) On Android, run the native action engine first: "open WhatsApp",
  //    "take a photo", "battery" … execute on-device and report back.
  if (NATIVE) {
    try {
      const r = await Native.call("handleCommand", { text });
      if (r && r.handled) {
        renderNativeAction(r);
        setStreaming(false);
        $("#chat-input").focus();
        return;
      }
    } catch (e) {
      console.warn("native handleCommand failed:", e);
      // fall through to the server
    }
  }

  // Placeholder assistant bubble we stream into.
  const bubble = appendMessage("assistant", "", { silent: true });
  bubble.classList.add("cursor-blink");
  scrollBottom();

  let acc = "";
  let meta = null;
  let errored = false;

  try {
    const res = await fetch("/api/chat", {
      method: "POST",
      headers: { "Content-Type": "application/json" },
      body: JSON.stringify({
        message: text,
        session_id: state.sessionId,
        timezone: browserTz,
        images,
      }),
    });
    if (!res.ok || !res.body) throw new Error(`Request failed (${res.status})`);

    const reader = res.body.getReader();
    const decoder = new TextDecoder();
    let buf = "";

    while (true) {
      const { done, value } = await reader.read();
      if (done) break;
      buf += decoder.decode(value, { stream: true });

      // SSE frames separated by blank line.
      let idx;
      while ((idx = buf.indexOf("\n\n")) !== -1) {
        const frame = buf.slice(0, idx);
        buf = buf.slice(idx + 2);
        let event = "message", data = "";
        for (const line of frame.split("\n")) {
          if (line.startsWith("event: ")) event = line.slice(7);
          else if (line.startsWith("data: ")) data += line.slice(6);
        }
        if (!data) continue;
        const payload = JSON.parse(data);

        if (event === "meta") {
          meta = payload;
          state.sessionId = payload.session_id;
          $("#chat-badge").textContent =
            `${payload.engine} · ${payload.model}`;
          if (isNewConversation) {
            const t = text.length > 48 ? text.slice(0, 47) + "…" : text;
            $("#chat-title").textContent = t;
          }
          await loadSessions();
        } else if (event === "token") {
          acc += payload.t;
          bubble.innerHTML = renderMarkdown(acc);
          scrollBottom();
        } else if (event === "error") {
          errored = true;
          bubble.classList.remove("cursor-blink");
          bubble.innerHTML =
            `<p>⚠️ <strong>Engine error</strong></p><p>${escapeHtml(payload.message)}</p>` +
            (payload.hint ? `<p class="muted">${escapeHtml(payload.hint)}</p>` : "");
        } else if (event === "done") {
          meta = { ...meta, ...payload };
        }
      }
    }
  } catch (e) {
    errored = true;
    bubble.classList.remove("cursor-blink");
    bubble.innerHTML = `<p>⚠️ ${escapeHtml(e.message)}</p>`;
  }

  bubble.classList.remove("cursor-blink");
  if (!errored && acc) {
    const metaDiv = document.createElement("div");
    metaDiv.className = "meta";
    const eng = state.engine ? `${state.engine.engine}` : "engine";
    metaDiv.textContent = meta && meta.elapsed_ms != null
      ? `${eng} · ${meta.elapsed_ms} ms · ${meta.chars} chars`
      : eng;
    bubble.parentElement.appendChild(metaDiv);
    scrollBottom();
  }
  if (!acc && !errored) {
    bubble.innerHTML = '<p class="muted">(no response)</p>';
  }

  setStreaming(false);
  $("#chat-input").focus();
  await loadSessions();
}

/* ------------------------------------------------------------------ */
/* Native Android action results                                      */
/* ------------------------------------------------------------------ */

function renderNativeAction(r) {
  const bubble = appendMessage("assistant", "", { silent: true });
  bubble.innerHTML = renderMarkdown(r.message || (r.ok ? "Done." : "Failed."));
  const metaDiv = document.createElement("div");
  metaDiv.className = "meta";
  metaDiv.textContent = r.ok ? "android · device action" : "android · action failed";
  bubble.parentElement.appendChild(metaDiv);
  scrollBottom();
  if (r.images && r.images.length) addPendingImages(r.images);
  if (r.results && r.results.length) showMediaResults(r.results);
  if (r.needsSettings) Native.offerSettings(r.needsSettings);
}

/* composer */
const input = $("#chat-input");
function autoGrow() {
  input.style.height = "auto";
  input.style.height = Math.min(input.scrollHeight, 180) + "px";
}
input.addEventListener("input", autoGrow);
input.addEventListener("keydown", (e) => {
  if (e.key === "Enter" && !e.shiftKey) {
    e.preventDefault();
    $("#chat-form").requestSubmit();
  }
});
$("#chat-form").addEventListener("submit", (e) => {
  e.preventDefault();
  sendMessage(input.value);
});

function bindSuggests() {
  $$(".suggest").forEach((b) =>
    b.addEventListener("click", () => sendMessage(b.textContent)));
}
bindSuggests();

$("#btn-new-chat").addEventListener("click", newChat);

/* ------------------------------------------------------------------ */
/* Attachments (Android: photo picker, camera, gallery search, files)  */
/* ------------------------------------------------------------------ */

function renderAttachStrip() {
  const strip = $("#attach-strip");
  strip.innerHTML = "";
  strip.classList.toggle("hidden", state.pendingImages.length === 0);
  state.pendingImages.forEach((src, i) => {
    const cell = document.createElement("span");
    cell.className = "img-cell";
    const img = document.createElement("img");
    img.src = src;
    img.alt = "pending photo";
    cell.appendChild(img);
    const del = document.createElement("button");
    del.className = "img-del";
    del.type = "button";
    del.textContent = "✕";
    del.title = "Remove";
    del.addEventListener("click", () => {
      state.pendingImages.splice(i, 1);
      renderAttachStrip();
    });
    cell.appendChild(del);
    strip.appendChild(cell);
  });
}

function addPendingImages(urls) {
  for (const u of urls || []) {
    if (state.pendingImages.length >= 4) break;
    if (state.pendingImages.includes(u)) continue;
    state.pendingImages.push(u);
  }
  renderAttachStrip();
}

function showNativeToast(msg) {
  if (!msg) return;
  const el = document.createElement("div");
  el.className = "native-toast";
  el.textContent = msg;
  document.body.appendChild(el);
  setTimeout(() => el.remove(), 3200);
}

const attachWrap = $("#attach-wrap");
const attachMenu = $("#attach-menu");

$("#btn-attach").addEventListener("click", (e) => {
  e.stopPropagation();
  attachMenu.classList.toggle("hidden");
});
document.addEventListener("click", (e) => {
  if (!attachMenu.classList.contains("hidden") &&
      !attachMenu.contains(e.target) && e.target !== $("#btn-attach")) {
    attachMenu.classList.add("hidden");
  }
});

async function attachAction(act) {
  attachMenu.classList.add("hidden");
  if (!NATIVE) return;
  try {
    if (act === "photos") {
      const r = await Native.call("pickPhotos", {
        max: 4 - state.pendingImages.length,
      });
      if (r.images && r.images.length) addPendingImages(r.images);
      else if (r.message) showNativeToast(r.message);
    } else if (act === "camera") {
      const r = await Native.call("takePhoto", { front: false });
      if (r.ok && r.images) addPendingImages(r.images);
      else showNativeToast(r.message || "Photo cancelled.");
      if (r.needsSettings) Native.offerSettings(r.needsSettings);
    } else if (act === "gallery") {
      $("#media-modal").classList.remove("hidden");
      $("#media-modal").setAttribute("aria-hidden", "false");
      $("#media-q").focus();
    } else if (act === "file") {
      const r = await Native.call("pickDocument", {});
      if (r && r.ok && r.text) {
        const input = $("#chat-input");
        const tag = `[file: ${r.name || "document"}]`;
        input.value = (input.value ? input.value + "\n" : "") + tag + "\n" + r.text.slice(0, 4000);
        autoGrow();
        showNativeToast(`Attached text from ${r.name}`);
      } else if (r && r.uri && r.dataUrl) {
        addPendingImages([r.dataUrl]);
      } else if (r && r.ok === false) {
        showNativeToast("Couldn't read that file.");
      } else {
        showNativeToast("File picked — only text and images can be sent to the AI.");
      }
    }
  } catch (e) {
    showNativeToast(e.message || "Action failed");
  }
}

$$("#attach-menu button").forEach((b) =>
  b.addEventListener("click", () => attachAction(b.dataset.act)));

/* gallery search modal */
function closeMediaModal() {
  $("#media-modal").classList.add("hidden");
  $("#media-modal").setAttribute("aria-hidden", "true");
}
$("#media-close").addEventListener("click", closeMediaModal);
$("#media-modal").addEventListener("click", (e) => {
  if (e.target === $("#media-modal")) closeMediaModal();
});

function showMediaResults(results) {
  $("#media-modal").classList.remove("hidden");
  $("#media-modal").setAttribute("aria-hidden", "false");
  const grid = $("#media-results");
  grid.innerHTML = "";
  $("#media-empty").classList.toggle("hidden", results.length > 0);
  for (const item of results) {
    const card = document.createElement("div");
    card.className = "media-card";
    const img = document.createElement("img");
    img.src = item.thumb || "";
    img.alt = item.name || "photo";
    img.loading = "lazy";
    card.appendChild(img);
    const info = document.createElement("div");
    info.className = "media-info";
    info.innerHTML = `<strong></strong><small></small>`;
    info.querySelector("strong").textContent = item.name || "photo";
    info.querySelector("small").textContent =
      `${item.date || ""} · ${Math.max(1, Math.round((item.size || 0) / 1024))} KB`;
    card.appendChild(info);
    const row = document.createElement("div");
    row.className = "media-actions";
    const add = document.createElement("button");
    add.className = "btn btn-primary";
    add.type = "button";
    add.textContent = "Add";
    add.addEventListener("click", async () => {
      try {
        const r = await Native.call("mediaToChat", { uri: item.uri });
        if (r.dataUrl) {
          addPendingImages([r.dataUrl]);
          showNativeToast("Added to your message");
          closeMediaModal();
        }
      } catch (e) { showNativeToast(e.message); }
    });
    const open = document.createElement("button");
    open.className = "btn btn-ghost";
    open.type = "button";
    open.textContent = "Open";
    open.addEventListener("click", () => {
      Native.call("openInGallery", { uri: item.uri }).catch(() => {});
    });
    const share = document.createElement("button");
    share.className = "btn btn-ghost";
    share.type = "button";
    share.textContent = "↗";
    share.title = "Share";
    share.addEventListener("click", () => {
      Native.call("shareUri", { uri: item.uri }).catch(() => {});
    });
    row.append(add, open, share);
    card.appendChild(row);
    grid.appendChild(card);
  }
}

$("#media-form").addEventListener("submit", async (e) => {
  e.preventDefault();
  const q = $("#media-q").value.trim();
  if (!q || !NATIVE) return;
  const btn = e.target.querySelector("button[type=submit]");
  btn.disabled = true;
  btn.textContent = "Searching…";
  try {
    const r = await Native.call("searchMedia", { query: q });
    showMediaResults(r.results || []);
    if (r.needsSettings) Native.offerSettings(r.needsSettings);
  } catch (err) {
    showNativeToast(err.message || "Search failed");
  } finally {
    btn.disabled = false;
    btn.textContent = "Search";
  }
});

/* Android section in Settings */
$("#btn-server-url").addEventListener("click", () => {
  Native.call("serverSettings", {}).catch(() => {});
});
$("#btn-app-info").addEventListener("click", async () => {
  try {
    const info = await Native.call("appInfo", {});
    $("#app-info-msg").textContent =
      `Personal AI ${info.version} · Android ${info.sdk} · ${info.package}`;
    $("#app-info-msg").className = "settings-msg ok";
  } catch (e) {
    $("#app-info-msg").textContent = "✗ " + e.message;
    $("#app-info-msg").className = "settings-msg err";
  }
});

/* ------------------------------------------------------------------ */
/* Memory                                                             */
/* ------------------------------------------------------------------ */

async function loadMemories() {
  let facts = [];
  try { facts = await api("/api/memories"); } catch (_) {}
  const list = $("#memory-list");
  list.innerHTML = "";
  $("#memory-empty").classList.toggle("hidden", facts.length > 0);
  for (const f of facts) {
    const li = document.createElement("li");
    const span = document.createElement("span");
    span.className = "m-text";
    span.textContent = f.text;
    const src = document.createElement("span");
    src.className = "m-src";
    src.textContent = f.source || "chat";
    const del = document.createElement("button");
    del.textContent = "✕";
    del.title = "Forget";
    del.addEventListener("click", async () => {
      try {
        await api("/api/memories/delete", {
          method: "POST",
          body: JSON.stringify({ text: f.text }),
        });
        loadMemories();
        refreshState();
      } catch (e) { alert(e.message); }
    });
    li.append(span, src, del);
    list.appendChild(li);
  }
}

$("#memory-form").addEventListener("submit", async (e) => {
  e.preventDefault();
  const input = $("#memory-input");
  const text = input.value.trim();
  if (!text) return;
  try {
    await api("/api/memories", {
      method: "POST",
      body: JSON.stringify({ text }),
    });
    input.value = "";
    loadMemories();
    refreshState();
  } catch (err) { alert(err.message); }
});

$("#btn-clear-memories").addEventListener("click", async () => {
  if (!confirm("Forget ALL memories? This cannot be undone.")) return;
  try {
    await api("/api/memories", { method: "DELETE" });
    loadMemories();
    refreshState();
  } catch (e) { alert(e.message); }
});

/* ------------------------------------------------------------------ */
/* Skills                                                             */
/* ------------------------------------------------------------------ */

async function loadSkills() {
  let skills = [];
  try { skills = await api("/api/skills"); } catch (e) {
    $("#skills-grid").innerHTML = `<div class="empty-state">${escapeHtml(e.message)}</div>`;
    return;
  }
  $("#skills-count").textContent = `${skills.length} skills`;
  const grid = $("#skills-grid");
  grid.innerHTML = "";
  for (const s of skills) {
    const card = document.createElement("div");
    card.className = "skill-card";
    const tags = (s.tags || []).map((t) => `<span class="tag">${escapeHtml(t)}</span>`).join("");
    card.innerHTML = `
      <h3><span>${escapeHtml(s.name)}</span><span class="ver">v${escapeHtml(s.version)}</span></h3>
      <p>${escapeHtml(s.description || "No description")}</p>
      <div class="tags">${tags}${s.steps ? `<span class="tag">${s.steps} steps</span>` : ""}</div>`;
    grid.appendChild(card);
  }
}

/* ------------------------------------------------------------------ */
/* Settings                                                           */
/* ------------------------------------------------------------------ */

function syncEngineFields() {
  const engine = ($("input[name=engine]:checked") || {}).value || "offline";
  $$("#engine-fields .field").forEach((f) => {
    const allowed = (f.dataset.for || "").split(/\s+/).filter(Boolean);
    const show = !f.dataset.for || allowed.includes(engine);
    f.style.display = show ? "flex" : "none";
  });
}

async function loadSettingsForm() {
  let s;
  try { s = await api("/api/settings"); } catch (_) { return; }
  const radio = $(`input[name=engine][value="${s.engine}"]`);
  if (radio) radio.checked = true;
  $("#set-ollama-host").value = s.ollama_host || "";
  $("#set-openai-url").value = s.openai_base_url || "";
  $("#set-openai-key").value = "";
  $("#set-openai-key").placeholder =
    s.openai_api_key_set ? "•••••••• (saved — leave blank to keep)" : "sk-…";
  $("#set-model").value = s.model || "";
  $("#set-temp").value = s.temperature;
  $("#temp-val").textContent = s.temperature;
  $("#set-max-tokens").value = s.max_tokens;
  $("#set-tz").value = s.timezone || "";
  syncEngineFields();
}

$$("input[name=engine]").forEach((r) =>
  r.addEventListener("change", syncEngineFields));
$("#set-temp").addEventListener("input", (e) => {
  $("#temp-val").textContent = e.target.value;
});

function settingsMsg(text, ok = true) {
  const el = $("#settings-msg");
  el.textContent = text;
  el.className = "settings-msg " + (ok ? "ok" : "err");
}

$("#btn-save-settings").addEventListener("click", async () => {
  const engine = ($("input[name=engine]:checked") || {}).value || "offline";
  const patch = {
    engine,
    model: $("#set-model").value.trim(),
    ollama_host: $("#set-ollama-host").value.trim(),
    openai_base_url: $("#set-openai-url").value.trim(),
    temperature: parseFloat($("#set-temp").value),
    max_tokens: parseInt($("#set-max-tokens").value, 10),
    timezone: $("#set-tz").value.trim(),
  };
  const key = $("#set-openai-key").value.trim();
  if (key) patch.openai_api_key = key;
  try {
    await api("/api/settings", { method: "PUT", body: JSON.stringify(patch) });
    settingsMsg("✓ Saved. Testing connection…");
    await testEngine();
    await refreshState();
  } catch (e) {
    settingsMsg("✗ " + e.message, false);
  }
});

async function testEngine() {
  try {
    const st = await api("/api/settings/test", { method: "POST" });
    if (st.healthy) settingsMsg(`✓ ${st.engine} engine: ${st.detail} (${st.model})`);
    else settingsMsg(`✗ ${st.engine} engine: ${st.detail}`, false);
    applyEnginePill(st);
  } catch (e) {
    settingsMsg("✗ " + e.message, false);
  }
}
$("#btn-test-engine").addEventListener("click", testEngine);

/* ------------------------------------------------------------------ */
/* Global state                                                       */
/* ------------------------------------------------------------------ */

function applyEnginePill(st) {
  const pill = $("#engine-pill");
  pill.classList.toggle("ok", !!st.healthy);
  pill.classList.toggle("bad", !st.healthy);
  const label = {
    offline: "offline engine",
    ollama: "ollama",
    openai: "openai-compat",
  }[st.engine] || st.engine;
  $("#engine-label").textContent =
    `${label}${st.model ? " · " + st.model : ""}${st.healthy ? "" : " · down"}`;
  $("#hint-engine").textContent = `${label}${st.model ? ` (${st.model})` : ""}`;
}

async function refreshState() {
  try {
    const s = await api("/api/state");
    state.engine = s.engine;
    applyEnginePill(s.engine);
    $("#skills-count").textContent = `${s.counts.skills} skills`;
  } catch (_) { /* server not ready yet */ }
}

/* ------------------------------------------------------------------ */
/* Boot                                                               */
/* ------------------------------------------------------------------ */

async function boot() {
  await refreshState();
  await loadSessions();
  showWelcome();
  // On desktop keep sidebar open; mobile starts collapsed.
  if (window.innerWidth <= 900) $("#sidebar").classList.add("collapsed");
  // Native-only affordances (attach menu, app section).
  if (NATIVE) {
    attachWrap.hidden = false;
    $("#app-native-note").hidden = false;
    $("#app-native-row").hidden = false;
  }
  $("#chat-input").focus();
}

boot();
