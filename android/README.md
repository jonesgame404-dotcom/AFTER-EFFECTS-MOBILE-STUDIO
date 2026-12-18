# Personal AI — Android app

A native Android shell (Java, no dependencies) that runs the Personal AI
web app in a WebView, with:

- First-run dialog to set the **server URL** (⚙ button to change later)
- `RECORD_AUDIO` runtime permission so the **Voice mode** screen works
- Cleartext HTTP allowed for LAN servers (`http://…:8000`)
- WebView state saved across rotation / app switches

## Build an APK yourself

```bash
cd android
gradle assembleRelease          # or open in Android Studio
# then sign:
apksigner sign --ks release.jks app/build/outputs/apk/release/app-release-unsigned.apk
```

## Build via CI (no Android SDK needed locally)

Push to this branch touching `android/**` (or run the **Build Android APK**
workflow manually from the Actions tab). The workflow builds, signs, and
publishes the APK to the **Releases** page.
