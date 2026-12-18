/* Personal AI — Voice mode.
   Speech recognition → /api/chat (SSE) → spoken answer (speechSynthesis). */

"use strict";

const $ = (s) => document.querySelector(s);

const els = {
  status: $("#status"),
  timer: $("#timer"),
  cardLine: $("#card-line"),
  logoWrap: $("#logo-wrap"),
  mic: $("#btn-mic"),
  speaker: $("#btn-speaker"),
  end: $("#btn-end"),
  menu: $("#menu"),
  sheet: $("#sheet"),
  sheetBody: $("#sheet-body"),
  sheetEmpty: $("#sheet-empty"),
  fallback: $("#fallback"),
  fallbackInput: $("#fallback-input"),
};

const T = {
  idle: "Нажмите микрофон",
  listening: "Распознаю...",
  thinking: "Думаю...",
  speaking: "Говорю...",
  paused: "Пауза",
  ended: "Завершено",
  micDenied: "Нет доступа к микрофону",
  noSpeech: "Голос не поддерживается — введите текст",
  error: "Что-то пошло не так — попробуйте ещё раз",
};

const SR = window.SpeechRecognition || window.webkitSpeechRecognition;
const recLang = navigator.language || "ru-RU";
const NATIVE = !!(window.Native && window.Native.available);

const state = {
  rec: null,
  recActive: false,
  wantListen: false,
  busy: false,
  tts: true,
  sessionId: null,
  startedAt: null,
  timerId: null,
  turns: [], // {role, text}
  nativeReady: null, // null = probing, true/false once voiceSupport answers
  wake: localStorage.getItem("voice-wake") === "1",
  pendingImages: [],
};

/* ---------------- helpers ---------------- */

function setStatus(key) {
  els.status.textContent = T[key] || key;
}

function setLogoMode(mode) {
  els.logoWrap.classList.remove("listening", "speaking", "thinking");
  if (mode) els.logoWrap.classList.add(mode);
}

function fmtTime(ms) {
  const s = Math.floor(ms / 1000);
  return `${String(Math.floor(s / 60)).padStart(2, "0")}:${String(s % 60).padStart(2, "0")}`;
}

function startTimer() {
  if (state.startedAt != null) return;
  state.startedAt = Date.now();
  state.timerId = setInterval(() => {
    els.timer.textContent = fmtTime(Date.now() - state.startedAt);
  }, 1000);
}

function stopTimer() {
  if (state.timerId) clearInterval(state.timerId);
  state.timerId = null;
}

function renderCardLine() {
  const last = state.turns[state.turns.length - 1];
  if (!last) {
    els.cardLine.hidden = true;
    els.cardLine.textContent = "";
    return;
  }
  const prev = state.turns[state.turns.length - 2];
  els.cardLine.hidden = false;
  els.cardLine.innerHTML = "";
  if (prev && prev.role === "user") {
    const who = document.createElement("span");
    who.className = "who";
    who.textContent = `«${prev.text}» → `;
    els.cardLine.appendChild(who);
  }
  els.cardLine.appendChild(document.createTextNode(last.text));
}

function pushTurn(role, text) {
  state.turns.push({ role, text });
  if (state.turns.length > 60) state.turns.shift();
  renderCardLine();
  renderSheet();
}

function renderSheet() {
  els.sheetBody.querySelectorAll(".msg").forEach((n) => n.remove());
  els.sheetEmpty.hidden = state.turns.length > 0;
  for (const t of state.turns) {
    const div = document.createElement("div");
    div.className = `msg ${t.role}`;
    div.textContent = t.text;
    els.sheetBody.appendChild(div);
  }
  els.sheetBody.scrollTop = els.sheetBody.scrollHeight;
}

function stripForSpeech(md) {
  return md
    .replace(/```[\s\S]*?```/g, " ")
    .replace(/`([^`]+)`/g, "$1")
    .replace(/\*\*|__|__|\*|_/g, "")
    .replace(/\[([^\]]+)\]\([^)]+\)/g, "$1")
    .replace(/^#{1,6}\s+/gm, "")
    .replace(/^>\s?/gm, "")
    .replace(/^\s*[-*+]\s+/gm, "")
    .replace(/\s+/g, " ")
    .trim();
}

/* ---------------- chat backend ---------------- */

async function askAI(message) {
  const res = await fetch("/api/chat", {
    method: "POST",
    headers: { "Content-Type": "application/json" },
    body: JSON.stringify({
      message,
      session_id: state.sessionId,
      timezone: Intl.DateTimeFormat().resolvedOptions().timeZone || "",
      images: state.pendingImages.slice(0, 4),
    }),
  });
  if (!res.ok || !res.body) throw new Error(`HTTP ${res.status}`);
  state.pendingImages = [];

  const reader = res.body.getReader();
  const decoder = new TextDecoder();
  let buf = "";
  let reply = "";
  let failed = null;

  const handleFrame = (frame) => {
    let event = "message";
    let data = "";
    for (const line of frame.split("\n")) {
      if (line.startsWith("event: ")) event = line.slice(7);
      else if (line.startsWith("data: ")) data += line.slice(6);
    }
    if (!data) return;
    const p = JSON.parse(data);
    if (event === "meta") state.sessionId = p.session_id;
    else if (event === "token") {
      reply += p.t;
      updateLiveReply(reply);
    } else if (event === "error") failed = new Error(p.message || "stream error");
  };

  while (true) {
    const { done, value } = await reader.read();
    if (done) break;
    buf += decoder.decode(value, { stream: true });
    let idx;
    while ((idx = buf.indexOf("\n\n")) !== -1) {
      handleFrame(buf.slice(0, idx));
      buf = buf.slice(idx + 2);
    }
  }
  if (failed) throw failed;
  return reply;
}

let liveBase = ""; // user line prefix while streaming
function updateLiveReply(partial) {
  els.cardLine.hidden = false;
  els.cardLine.textContent = partial;
}

/* ---------------- speech out ---------------- */

function speak(text) {
  return new Promise((resolve) => {
    if (!state.tts) {
      resolve();
      return;
    }
    // Android: native TextToSpeech (speechSynthesis is unreliable in WebView).
    if (NATIVE && state.nativeReady !== false) {
      state.busy = true;
      setStatus("speaking");
      setLogoMode("speaking");
      Native.call("speak", { text: stripForSpeech(text), lang: recLang })
        .then(() => resolve())
        .catch(() => resolve());
      return;
    }
    if (!("speechSynthesis" in window)) {
      resolve();
      return;
    }
    try {
      window.speechSynthesis.cancel();
      const utter = new SpeechSynthesisUtterance(stripForSpeech(text));
      utter.lang = recLang;
      utter.rate = 1.02;
      const voices = window.speechSynthesis.getVoices();
      const v =
        voices.find((x) => x.lang === recLang) ||
        voices.find((x) => x.lang && x.lang.startsWith(recLang.split("-")[0]));
      if (v) utter.voice = v;
      utter.onstart = () => {
        state.busy = true;
        setStatus("speaking");
        setLogoMode("speaking");
      };
      utter.onend = () => resolve();
      utter.onerror = () => resolve();
      window.speechSynthesis.speak(utter);
      // Safety: some engines never fire events after cancel().
      setTimeout(resolve, Math.min(30000, 4000 + text.length * 70));
    } catch (_) {
      resolve();
    }
  });
}

/* ---------------- conversation flow ---------------- */

/** Tail of every turn: resume listening or pause. */
function finishTurn() {
  state.busy = false;
  if (state.wantListen) {
    setStatus("listening");
    setLogoMode("listening");
    startRec();
  } else {
    setStatus("paused");
    setLogoMode(null);
  }
}

async function handleUtterance(text) {
  text = (text || "").trim();
  if (!text || state.busy) return;
  state.busy = true;
  stopRec();
  setStatus("thinking");
  setLogoMode("thinking");
  els.cardLine.hidden = false;
  els.cardLine.textContent = text;
  pushTurn("user", text);

  // 1) Native Android action engine first — "open WhatsApp", "take a photo",
  //    "battery", "set alarm 7:30" execute on-device, no server needed.
  if (NATIVE) {
    try {
      const r = await Native.call("handleCommand", { text });
      if (r && r.handled) {
        const msg = r.message || (r.ok ? "Done." : "Failed.");
        pushTurn("assistant", msg);
        if (r.images && r.images.length) {
          state.pendingImages.push(...r.images);
          state.pendingImages = state.pendingImages.slice(-4);
        }
        if (r.needsSettings) Native.offerSettings(r.needsSettings);
        await speak(msg);
        finishTurn();
        return;
      }
    } catch (e) {
      console.warn("native handleCommand failed:", e);
      // fall through to the server
    }
  }

  // 2) Server chat (SSE) as before.
  try {
    const reply = await askAI(text);
    if (reply) pushTurn("assistant", reply);
    await speak(reply || "");
  } catch (err) {
    console.error(err);
    setStatus("error");
    setLogoMode(null);
    state.busy = false;
    state.wantListen = false;
    els.mic.classList.remove("live");
    return;
  }

  finishTurn();
}

/* ---------------- recognition ---------------- */

function startRec() {
  if (!state.wantListen || state.busy || state.recActive) return;

  // Android: native SpeechRecognizer (webkitSpeechRecognition is absent
  // inside WebView — this is the fix for voice on the APK).
  if (NATIVE) {
    if (state.nativeReady === false) {
      if (!SR) {
        els.fallback.hidden = false;
        setStatus("noSpeech");
      }
      return;
    }
    if (state.nativeReady === null) {
      // voiceSupport probe still in flight — retry shortly.
      setTimeout(startRec, 300);
      return;
    }
    state.recActive = true;
    Native.call("startVoice", { lang: recLang, wake: state.wake })
      .catch((e) => {
        console.warn("startVoice failed:", e);
        state.recActive = false;
      });
    return;
  }

  if (!SR) return;
  try {
    state.rec.start();
  } catch (_) {
    /* already starting */
  }
}

function stopRec() {
  if (NATIVE) {
    if (state.recActive) {
      state.recActive = false;
      Native.call("stopVoice", {}).catch(() => {});
    }
    return;
  }
  if (state.rec && state.recActive) {
    try {
      state.rec.stop();
    } catch (_) { /* noop */ }
  }
}

function initRec() {
  if (NATIVE) {
    Native.call("voiceSupport", {})
      .then((s) => {
        state.nativeReady = !!(s && s.stt);
        if (!state.nativeReady && !SR) {
          els.mic.disabled = true;
          els.mic.style.opacity = 0.45;
          els.fallback.hidden = false;
          setStatus("noSpeech");
        }
      })
      .catch(() => {
        state.nativeReady = false;
        if (!SR) {
          els.mic.disabled = true;
          els.mic.style.opacity = 0.45;
          els.fallback.hidden = false;
          setStatus("noSpeech");
        }
      });
    wireNativeVoiceEvents();
    return;
  }
  if (!SR) {
    els.mic.disabled = true;
    els.mic.style.opacity = 0.45;
    els.fallback.hidden = false;
    setStatus("noSpeech");
    return;
  }
  const rec = new SR();
  rec.lang = recLang;
  rec.continuous = false;
  rec.interimResults = true;
  rec.maxAlternatives = 1;

  rec.onstart = () => {
    state.recActive = true;
  };
  rec.onend = () => {
    state.recActive = false;
    // Auto-restart while the user wants to listen and we're idle.
    if (state.wantListen && !state.busy) {
      setTimeout(startRec, 250);
    }
  };
  rec.onerror = (e) => {
    if (e.error === "not-allowed" || e.error === "service-not-allowed") {
      state.wantListen = false;
      els.mic.classList.remove("live");
      els.fallback.hidden = false;
      setStatus("micDenied");
      setLogoMode(null);
    }
    // "no-speech" / "aborted" → onend handles the restart.
  };
  rec.onresult = (e) => {
    let interim = "";
    let final = "";
    for (let i = e.resultIndex; i < e.results.length; i++) {
      const r = e.results[i];
      if (r.isFinal) final += r[0].transcript;
      else interim += r[0].transcript;
    }
    if (interim) {
      els.cardLine.hidden = false;
      els.cardLine.textContent = interim;
    }
    if (final && final.trim()) handleUtterance(final.trim());
  };
  state.rec = rec;
}

/* ---------------- native voice events (Android) ---------------- */

function wireNativeVoiceEvents() {
  Native.on("partial", (ev) => {
    if (state.busy) return;
    if (ev.text && (state.wantListen || !NATIVE)) {
      els.cardLine.hidden = false;
      els.cardLine.textContent = ev.text;
    }
  });
  Native.on("final", (ev) => {
    if (ev.text) handleUtterance(ev.text);
  });
  Native.on("wake", () => {
    setStatus("listening");
    setLogoMode("listening");
  });
  Native.on("started", () => {
    state.recActive = true;
  });
  Native.on("stopped", () => {
    state.recActive = false;
    if (state.wantListen && !state.busy) setTimeout(startRec, 250);
  });
  Native.on("error", (ev) => {
    if (ev.code === "denied") {
      state.wantListen = false;
      state.recActive = false;
      els.mic.classList.remove("live");
      els.fallback.hidden = false;
      setStatus("micDenied");
      setLogoMode(null);
    } else if (ev.code === "unavailable") {
      state.nativeReady = false;
      if (!SR) {
        els.mic.disabled = true;
        els.mic.style.opacity = 0.45;
        els.fallback.hidden = false;
        setStatus("noSpeech");
      }
    } else if (ev.code === "no-speech") {
      // Silent miss: keep the loop alive while the user wants to listen.
      state.recActive = false;
      if (state.wantListen && !state.busy) setTimeout(startRec, 300);
    } else {
      state.recActive = false;
      if (state.wantListen && !state.busy) setTimeout(startRec, 800);
    }
  });
}

/* ---------------- controls ---------------- */

els.mic.addEventListener("click", () => {
  if (NATIVE) {
    if (state.nativeReady === false && !SR) {
      els.fallback.hidden = false;
      els.fallbackInput.focus();
      return;
    }
  } else if (!SR) {
    els.fallback.hidden = false;
    els.fallbackInput.focus();
    return;
  }
  state.wantListen = !state.wantListen;
  els.mic.classList.toggle("live", state.wantListen);
  if (state.wantListen) {
    startTimer();
    if (state.busy) return; // mid-answer: flow will resume listening
    setStatus("listening");
    setLogoMode("listening");
    startRec();
  } else {
    stopRec();
    if (!state.busy) {
      setStatus("paused");
      setLogoMode(null);
    }
  }
});

els.speaker.addEventListener("click", () => {
  state.tts = !state.tts;
  els.speaker.classList.toggle("on", state.tts);
  if (!state.tts) {
    if (NATIVE) Native.call("stopSpeak", {}).catch(() => {});
    if ("speechSynthesis" in window) {
      try {
        window.speechSynthesis.cancel();
      } catch (_) { /* noop */ }
    }
  }
});

els.end.addEventListener("click", () => {
  state.wantListen = false;
  state.busy = false;
  els.mic.classList.remove("live");
  stopRec();
  if (NATIVE) Native.call("stopSpeak", {}).catch(() => {});
  if ("speechSynthesis" in window) {
    try {
      window.speechSynthesis.cancel();
    } catch (_) { /* noop */ }
  }
  stopTimer();
  setStatus("ended");
  setLogoMode(null);
});

function newSession() {
  els.end.click();
  state.sessionId = null;
  state.turns = [];
  state.startedAt = null;
  els.timer.textContent = "00:00";
  renderCardLine();
  renderSheet();
  setStatus("idle" in T ? "idle" : "Нажмите микрофон");
  els.status.textContent = T.idle;
}

$("#btn-new").addEventListener("click", newSession);

$("#btn-close").addEventListener("click", () => {
  window.location.href = "/";
});

/* menu */
$("#btn-menu").addEventListener("click", (e) => {
  e.stopPropagation();
  els.menu.hidden = !els.menu.hidden;
});
document.addEventListener("click", (e) => {
  if (!els.menu.hidden && !els.menu.contains(e.target)) els.menu.hidden = true;
});
els.menu.addEventListener("click", (e) => {
  const action = e.target.closest("button")?.dataset.action;
  if (action === "chat") window.location.href = "/";
  else if (action === "new") newSession();
  else if (action === "clear") {
    state.turns = [];
    renderCardLine();
    renderSheet();
  } else if (action === "wake") {
    state.wake = !state.wake;
    localStorage.setItem("voice-wake", state.wake ? "1" : "0");
    const btn = $("#btn-wake");
    if (btn) {
      btn.textContent = state.wake
        ? "🔔 Слово-активация: вкл («jarvis»)"
        : "🔔 Слово-активация: выкл";
    }
    showNativeToastVoice(
      state.wake
        ? "Say «jarvis» to start a command"
        : "Wake word off",
    );
  }
  els.menu.hidden = true;
});

function showNativeToastVoice(msg) {
  if (!NATIVE) return;
  try {
    Native.call("toast", { text: msg }).catch(() => {});
  } catch (_) { /* noop */ }
}

/* sheet + pill */
function openSheet() {
  els.sheet.classList.add("open");
  els.sheet.setAttribute("aria-hidden", "false");
  $("#pill-list").classList.add("active");
  $("#pill-logo").classList.remove("active");
}
function closeSheet() {
  els.sheet.classList.remove("open");
  els.sheet.setAttribute("aria-hidden", "true");
  $("#pill-list").classList.remove("active");
  $("#pill-logo").classList.add("active");
}
$("#btn-history").addEventListener("click", openSheet);
$("#pill-list").addEventListener("click", openSheet);
$("#pill-logo").addEventListener("click", closeSheet);
$("#sheet-close").addEventListener("click", closeSheet);

/* fallback text input */
els.fallback.addEventListener("submit", (e) => {
  e.preventDefault();
  const text = els.fallbackInput.value;
  els.fallbackInput.value = "";
  handleUtterance(text);
});

/* preload voices (Chrome loads async) */
if ("speechSynthesis" in window) {
  window.speechSynthesis.getVoices();
  window.speechSynthesis.onvoiceschanged = () =>
    window.speechSynthesis.getVoices();
}

window.addEventListener("beforeunload", () => {
  try {
    state.rec && state.rec.abort();
    window.speechSynthesis && window.speechSynthesis.cancel();
    if (NATIVE) {
      Native.call("stopVoice", {}).catch(() => {});
      Native.call("stopSpeak", {}).catch(() => {});
    }
  } catch (_) { /* noop */ }
});

/* boot */
initRec();
renderSheet();
if (NATIVE && state.wake) {
  const btn = $("#btn-wake");
  if (btn) btn.textContent = "🔔 Слово-активация: вкл («jarvis»)";
}
