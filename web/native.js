/* Native bridge — Android ⇄ web.
   Loaded on every page before app.js / voice.js. On desktop browsers
   `Native.available` is false and all features degrade gracefully. */

"use strict";

window.Native = {
  available: !!(window.NativeBridge && window.NativeBridge.call),
  _cb: Object.create(null),
  _ev: Object.create(null),
  _id: 0,

  /** Call a native method; resolves with the result object. */
  call(method, args = {}) {
    return new Promise((resolve, reject) => {
      if (!this.available) {
        reject(new Error("native bridge unavailable"));
        return;
      }
      const id = "n" + this._id++;
      // Pickers, camera and confirm dialogs can legitimately take a while.
      const timer = setTimeout(() => {
        delete this._cb[id];
        reject(new Error("native timeout: " + method));
      }, 180000);
      this._cb[id] = (res) => {
        clearTimeout(timer);
        if (res && res.error) reject(new Error(res.error));
        else resolve(res);
      };
      try {
        window.NativeBridge.call(method, JSON.stringify(args || {}), id);
      } catch (e) {
        clearTimeout(timer);
        reject(e);
      }
    });
  },

  /** Subscribe to a native event type ("partial", "final", "error", …). */
  on(type, fn) {
    (this._ev[type] = this._ev[type] || []).push(fn);
    return () => this.off(type, fn);
  },

  off(type, fn) {
    const list = this._ev[type];
    if (!list) return;
    const i = list.indexOf(fn);
    if (i >= 0) list.splice(i, 1);
  },

  /** Prompt the user before sending them to a system settings page. */
  offerSettings(kind) {
    if (!this.available) return Promise.resolve(false);
    const prompts = {
      app: ["Open this app's settings to grant the permission?", "openAppSettings"],
      notifications: [
        "Allow Personal AI to read your notifications?",
        "openNotificationAccess",
      ],
      accessibility: [
        "Open Accessibility settings to enable screen control?",
        "openAccessibility",
      ],
      location: ["Open location settings?", "__location__"],
    };
    const entry = prompts[kind];
    if (!entry) return Promise.resolve(false);
    if (!window.confirm(entry[0])) return Promise.resolve(false);
    if (entry[1] === "__location__") {
      return this.call("handleCommand", { text: "open location settings" })
        .then(() => true)
        .catch(() => false);
    }
    return this.call(entry[1], {})
      .then(() => true)
      .catch(() => false);
  },
};

window.__nativeResult = function (id, json) {
  let res;
  try {
    res = typeof json === "string" ? JSON.parse(json) : json;
  } catch (e) {
    res = { error: "bad native payload" };
  }
  const cb = window.Native._cb[id];
  if (cb) {
    delete window.Native._cb[id];
    cb(res);
  }
};

window.__nativeEvent = function (json) {
  let ev;
  try {
    ev = typeof json === "string" ? JSON.parse(json) : json;
  } catch (e) {
    return;
  }
  if (!ev || !ev.type) return;
  const list = window.Native._ev[ev.type];
  if (list) list.slice().forEach((fn) => { try { fn(ev); } catch (_) { /* keep bus alive */ } });
  const any = window.Native._ev["*"];
  if (any) any.slice().forEach((fn) => { try { fn(ev); } catch (_) { /* noop */ } });
};
