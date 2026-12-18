# Personal AI — Android app (native Kotlin)

A **real Android assistant**, not a website in a wrapper: the existing
OpenJarvis-based web UI is hosted in a WebView, while every device capability
runs through native Kotlin code (PackageManager, Intents, MediaStore,
SpeechRecognizer, TextToSpeech, Activity Result APIs).

```
app/
├── MainActivity.kt          WebView host, server-URL dialog, permission
│                            launchers, JS ⇄ native dispatch, offline banner
├── bridge/AppBridge.kt      @JavascriptInterface — window.NativeBridge.call()
├── engine/
│   ├── ActionEngine.kt      pure-Kotlin multilingual command parser (unit-tested)
│   ├── ActionModels.kt      sealed DeviceAction types
│   └── ActionExecutor.kt    executes actions with real APIs + verification
├── voice/
│   ├── NativeSpeech.kt      SpeechRecognizer (partial/final/wake events → JS)
│   └── NativeTts.kt         TextToSpeech (awaitable speak calls)
├── media/MediaOps.kt        Photo Picker, camera capture → gallery,
│                            MediaStore search, SAF folders, share
├── services/
│   ├── NotificationReader.kt   NotificationListenerService (opt-in only)
│   └── ScreenControlService.kt AccessibilityService (opt-in only)
└── util/                    pending-call bridge, image downscale → data URLs
```

## Capability matrix

| Area | Implementation | Permission model |
|---|---|---|
| Open apps | `PackageManager` label/package resolution + launcher Intents; canonical aliases (WhatsApp, Instagram, YouTube, Facebook, Chrome, Gmail, Maps, Messages, Telegram, GPay, PhonePe, Flipkart, …); multilingual names | none |
| Not installed | Clear message: *"I couldn't find an app called “X” on this phone"* | — |
| Photos | Android Photo Picker (API 33+) / `GET_CONTENT` multi-select below; results as downscaled data-URLs in chat | none (picker) |
| Gallery search | `MediaStore` query by filename + date, thumbnails, Open / Add / Share | `READ_MEDIA_IMAGES` (13+) / `READ_EXTERNAL_STORAGE` (≤12), requested at search time |
| Camera photo/video | System camera via `ACTION_IMAGE_CAPTURE` / `VIDEO_CAPTURE`, written to `Pictures/PersonalAI` / `Movies/PersonalAI` (visible in the gallery), attached to chat | `CAMERA`, requested at capture time |
| Voice input | `SpeechRecognizer` → events to the Voice screen (fixes Web Speech API absence in WebView); languages follow device locale (en/hi/ta/kn supported by the platform) | `RECORD_AUDIO` |
| Voice output | `TextToSpeech`, awaitable from JS | none |
| Wake word | Optional in-app gating: mic loop stays silent until “jarvis” is heard (Voice screen menu); deliberate scope = app open (no always-on background service → no battery drain) | `RECORD_AUDIO` |
| Battery / Wi-Fi / Bluetooth | `BatteryManager`, `WifiManager`, `BluetoothManager` real readings | `BLUETOOTH_CONNECT` only on API 31+, at status time |
| Contacts / dialer | `ContactsContract` lookup → `ACTION_DIAL` (never auto-calls); confirmation dialog before opening | `READ_CONTACTS` at dial-by-name time |
| Alarms / reminders | `AlarmClock.ACTION_SET_ALARM` with confirmation | none |
| Maps | `google.navigation:` → `geo:` → web fallback | none |
| Notifications | `NotificationListenerService`, reads only while the user enables access in system settings | explicit system opt-in |
| Screen control | `AccessibilityService`: home/back/recents + foreground package, only if the user enables it in Accessibility settings | explicit system opt-in |
| Files / folders | Storage Access Framework (`ACTION_OPEN_DOCUMENT_TREE` / `ACTION_OPEN_DOCUMENT`), persistable URI permissions | user picks the folder |
| Share | `ACTION_SEND` chooser for images/text/files, confirmation first | none |
| Settings pages | Wi-Fi, Bluetooth, sound, display, location, apps, main Settings | none |

## Action engine (workflow)

1. Voice/text command → `ActionEngine.parse()` (pure Kotlin, JVM-tested in CI)
2. Not an action → falls through to the OpenJarvis server chat (SSE)
3. Action → `ActionExecutor` checks `resolveActivity` (target exists?),
   requests only the permission that action needs, asks confirmation for
   sensitive steps (dial, share, alarm), executes, verifies, and reports:
   *"Opened WhatsApp."* / *"Battery: 76% · charging."* / *"…isn't installed."*

## Build & test

CI (`.github/workflows/apk.yml`) runs on every push touching `android/`:

1. `gradle testDebugUnitTest` — ActionEngine unit tests (EN/HI/TA/KN)
2. `gradle assembleRelease` → zipalign → apksigner
3. Publishes `PersonalAI-v1.1.0.apk` to the GitHub Release `android-v1.1.0`

Local build requires the Android SDK (not available in this sandbox):

```bash
cd android && gradle assembleRelease
```

## Device test checklist (manual, on a real phone)

1. "Open WhatsApp" → WhatsApp launches (or clear "not installed" message)
2. "Open Instagram" → Instagram launches
3. "Open YouTube" → YouTube launches
4. "Open my photos" → Android Photo Picker opens, multi-select works
5. Attach a photo → appears in chat → ask about it (needs a vision model
   configured in Settings; offline mode answers honestly)
6. Camera → capture → photo appears in chat **and** in the gallery
7. Voice screen → speak a command → correct action + spoken reply
8. Deny mic permission → "Нет доступа к микрофону" state, no crash
9. "Open phone settings" → Android Settings opens
10. Every result reflects reality — failures are reported, never faked

## Known, deliberate limitations

- **Wake word** is in-app (Voice screen active), not system-wide — a
  background microphone service would drain battery and Android 14+ restricts
  it; it is opt-in and documented rather than silently always-on.
- **Image analysis** requires a vision-capable model in Settings (Ollama
  `llava`/`qwen2.5-vl` or OpenAI-compatible). Offline mode says so plainly.
- The app needs a reachable Personal AI server (same Wi-Fi / LAN / public URL).
