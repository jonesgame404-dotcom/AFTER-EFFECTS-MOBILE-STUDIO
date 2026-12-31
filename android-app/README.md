# My Personal AI Assistant — Android app

This is the standalone Android project for **My Personal AI Assistant**, a fork of
[Open Ultron](https://github.com/codeWithNitish01/OpenUltron) (Apache-2.0). It builds
the real Open Ultron web HUD (`frontend/`) into the APK and hosts it in a WebView,
wired to the original Open Ultron Kotlin plugins and a set of new phone-control plugins.

```
frontend/  (React + Vite HUD, unchanged in structure)
    │  ULTRON_ANDROID=1 npx vite build
    ▼
android-app/app/src/main/assets/www/   (built web assets, git-ignored)
    │  ./gradlew :app:assembleDebug
    ▼
release/MyPersonalAIAssistant-debug.apk
```

## What is in this project

| Path | Purpose |
|---|---|
| `app/src/main/java/com/ultron/phone/` | The **original Open Ultron Android plugins**, copied from `android/src-tauri/gen/android` and compiled unchanged (Brain, Command, Notice, Pilot, PilotService, Update, Voice + rules + tests). Only `VoicePlugin` gained optional pitch/volume/voice arguments. |
| `app/src/main/java/app/tauri/` | A small Tauri-compatible plugin runtime (`Plugin`, `Invoke`, `JSObject`, `Channel`, annotations, permission state) so the original plugins compile without Tauri. |
| `app/src/main/java/com/personalai/assistant/bridge/PluginBridge.kt` | The JavaScript bridge: routes `plugin:<name>|<command>` calls from the HUD to the plugin methods and resolves results back. |
| `app/src/main/java/com/personalai/assistant/MainActivity.kt` | The single screen: a WebView loading `assets/www/index.html` via `WebViewAssetLoader` from a secure origin, plus camera/mic/file-chooser permission handling. |
| `app/src/main/java/com/personalai/assistant/plugins/` | New plugins: `airdevice` (device info, apps, settings pages, flashlight, dialer, SMS composer), `airmedia` (volume/media keys), `airreminder` (AlarmManager reminders), `airfiles` (photos/videos), `airmemory` (Android Keystore AES-GCM store), `airdiag` (permission/diagnostics status), `airbrowser` (the AI web browser: a real visible Chromium WebView driven step by step, encrypted website logins, downloads, uploads and screenshots). |
| `app/src/main/java/com/personalai/assistant/reminders/` | Reminder storage (no-backup) and scheduling/receivers that survive reboot. |
| `app/src/main/java/com/ultron/phone/ChromePlugin.kt`, `ChromeRules.kt` | Chrome control (plugin `ultronchrome`): which browsers this phone has, and running a Chrome job (`status`, `job`, `view`, `allow`, `halt`). The job itself lives in `PilotService.chrome()`; the pure rules are unit-tested in `ChromeRulesTest.kt`. |
| `frontend/src/components/PhoneSkills.tsx`, `frontend/src/lib/phoneSkills.ts` | Settings → Skills & tools: every tool, skill pipeline, connector, channel, engine, speech and security module OpenUltron ships, with its real status on this phone (integrated / partly / needs porting / not on phone). Generated from `docs/OPENULTRON-AUDIT.md`. |
| `frontend/public/tauri-shim.js` | The Tauri IPC shim loaded by the HUD (no-op outside the Android app). |
| `frontend/public/holo/index.html` | The holographic female assistant (ARIA): a procedural WebGL bust with lip-sync, expressions and idle/listening/thinking/speaking states. No external assets or network. |

## Build

The APK is built by `.github/workflows/build-apk.yml` on every push to the working
branch:

1. `cd frontend && npm ci --engine-strict=false && npx tsc -b && ULTRON_ANDROID=1 npx vite build`
   → writes `android-app/app/src/main/assets/www/` (relative URLs, no service worker).
2. `cd android-app && ./gradlew :app:assembleDebug`
   → `release/MyPersonalAIAssistant-debug.apk`.
3. The workflow commits `build-logs/` and the APK back to the branch.

Toolchain: AGP 9.3.1, Kotlin 2.4.21, Gradle 9.6.1 (wrapper), compileSdk/targetSdk 37,
minSdk 26, Java 17. Dependencies: AndroidX appcompat/activity/webkit/lifecycle, ZXing,
coroutines, LiteRT-LM (Gemma on phone).

To build locally you need the Android SDK (platform 37, build-tools 37), JDK 17+, and
Node 22+.

## Permissions and privacy

- Official Android APIs and user-granted permissions only; nothing bypasses the
  Android security model.
- Pilot automation is the original Open Ultron accessibility service: it asks before
  sending, buying, posting or deleting, never types passwords, and stops with STOP.
- Microphone and camera are requested when first used; Pilot and notification access
  only when you enable them in Android Settings.
- No hidden monitoring, no background listeners beyond reminders, no analytics.
- The AI web browser (`airbrowser`, `browser/`): a real visible Chromium WebView on top of the
  HUD, with its own cookies and page scripts. Passwords live in Android Keystore AES‑256‑GCM
  storage (`WebVault`, no backup) and are typed into login forms by native code — they are
  never sent to JavaScript, the AI, the task history or logs. Every site must be approved by
  you before it is logged in to. Paying, buying, submitting an official application, deleting
  an account and publishing anything always stop for your explicit yes, and CAPTCHA, one-time
  codes and two-step checks are never bypassed.
- Chrome control (`ultronchrome`): Chrome is opened by its package through PackageManager and driven
  only through Chrome's own accessibility tree while the user has Pilot allowed. It never types
  passwords, never reads or types one-time codes, stops at CAPTCHA for the user, and STOP works at
  every step. Without Pilot it only opens a real Google results page with an ACTION_VIEW intent and
  says that is all it did.
- AI keys are stored via the original Open Ultron vault (`ultron_vault`); personal
  memory can be kept in Android Keystore AES-256-GCM storage (`airmemory`) and cleared
  by you.

## Credits and license

Apache License 2.0 — see the repository's `LICENSE` and `NOTICE`. This app is derived
from Open Ultron (Copyright 2026 Nitish), which is itself based on OpenJarvis (Stanford
Hazy Research). The original humanoid look uses the Lee Perry-Smith head scan
(CC-BY 3.0); three.js is MIT; WeSpeaker is CC-BY 4.0. Those notices are preserved in
`NOTICE` and `android/CREDITS.md`.
