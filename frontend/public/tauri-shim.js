/*
 * Tauri-compatible IPC shim for the standalone Android app.
 *
 * The OpenUltron HUD (this web app) talks to its native plugins through Tauri's
 * `window.__TAURI_INTERNALS__` API. In the Android build there is no Tauri runtime:
 * the Activity hosts this page in a WebView and exposes `window.AndroidBridge`
 * (com.personalai.assistant.bridge.PluginBridge), which dispatches the very same
 * `plugin:<name>|<command>` calls to the ORIGINAL OpenUltron Kotlin plugins
 * (VoicePlugin, BrainPlugin, CommandPlugin, PilotPlugin, NoticePlugin, UpdatePlugin).
 *
 * Loaded before the app bundle. Does nothing when AndroidBridge is absent, so the
 * desktop app, the browser HUD and the tests are untouched.
 */
(function () {
  if (typeof window === 'undefined') return;
  var bridge = window.AndroidBridge;
  if (!bridge || !bridge.invoke) return; // not the Android app

  var callbacks = new Map();
  var nextCallback = 900000;
  var nextRequest = 1;
  var pending = new Map();

  function transformCallback(callback, once) {
    var id = ++nextCallback;
    callbacks.set(id, function (data) {
      if (once) callbacks.delete(id);
      if (typeof callback === 'function') {
        try { callback(data); } catch (e) { console.error('[tauri-shim] callback threw', e); }
      }
    });
    return id;
  }

  function unregisterCallback(id) {
    callbacks.delete(id);
  }

  function runCallback(id, data) {
    var fn = callbacks.get(id);
    if (fn) fn(data);
  }

  /* Native -> JS: resolve/reject one request. */
  window.__airResolve = function (requestId, json) {
    var p = pending.get(requestId);
    if (!p) return;
    pending.delete(requestId);
    var value = null;
    if (typeof json === 'string' && json.length) {
      try { value = JSON.parse(json); } catch (e) { value = null; }
    }
    p.resolve(value);
  };
  window.__airReject = function (requestId, message) {
    var p = pending.get(requestId);
    if (!p) return;
    pending.delete(requestId);
    p.reject(message || 'failed');
  };
  /* Native -> JS: channel message (index keeps order, as Tauri's Channel does). */
  window.__airRunCallback = function (callbackId, rawMessage) {
    runCallback(callbackId, rawMessage);
  };

  function invoke(cmd, args, _options) {
    return new Promise(function (resolve, reject) {
      var id = nextRequest++;
      pending.set(id, { resolve: resolve, reject: reject });
      var payload;
      try {
        payload = JSON.stringify(args === undefined ? {} : args);
      } catch (e) {
        pending.delete(id);
        reject('bad arguments: ' + e);
        return;
      }
      try {
        bridge.invoke(id, String(cmd), payload);
      } catch (e) {
        pending.delete(id);
        reject(String(e));
      }
    });
  }

  function convertFileSrc(filePath, protocol) {
    return (protocol || 'asset') + '://localhost/' + encodeURIComponent(filePath);
  }

  window.__TAURI_INTERNALS__ = {
    invoke: invoke,
    transformCallback: transformCallback,
    unregisterCallback: unregisterCallback,
    runCallback: runCallback,
    callbacks: callbacks,
    convertFileSrc: convertFileSrc,
    metadata: { currentWebview: { label: 'main' }, currentWindow: { label: 'main' } },
  };
  /* Also set by Tauri; some libraries check for it. */
  window.__TAURI__ = window.__TAURI__ || {};
})();
