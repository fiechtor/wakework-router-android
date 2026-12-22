# Wake Router 0.3.0

Android arm64 prototype. Type an English wake name or phrase, then select an installed app, exported activity, or assistant preset. Configuration is stored privately on the device. No account, internet permission, cloud speech, or audio logging.

## Usage

- **Routes**: configure a name, natural prefixes (hey, okay, ok, including uh/um variations), extra aliases, and a launch target. Save changes. Test launch opens the destination without listening. Home Assistant now uses the exported `VoiceCommandIntentActivity` with `android.intent.action.VOICE_COMMAND` and `start_listening=true`. This is experimental and needs testing on the actual Companion app. ChatGPT's voice activity and Claude's text overlay are also version-dependent. Use the activity picker for other installed apps.
- **Settings**: select sensitivity and optional listening conditions: a paired Bluetooth device, Wi-Fi SSID, charging, and ALL/ANY combination. No enabled conditions means always allowed. Conditions are evaluated while armed using Android callbacks/broadcasts; an unmet condition releases the microphone and the partial wake lock, and the router resumes when conditions match again. Manual Stop disarms it. Bluetooth uses headset/A2DP profile state plus ACL connection events (already-connected devices using other profiles may not be detected until reconnect). Wi-Fi requires precise location permission and enabled system location services because Android treats SSIDs as location information. No scans or location coordinates are collected. A location foreground service type is used only when Wi-Fi filtering is configured.
- **Diagnostics**: enable test mode and save, then start. Matches are logged without launching, and the detector continues listening. The last 100 events are stored locally; clear or export JSON via Android's document picker. Detected configured alias, route, final decode-step timing, context transitions and launch requests are logged; a requested launch is not proof Android opened the activity. No audio, transcripts, device identifiers or SSIDs are written to the event log. Phonetically identical aliases share the first configured label, so that label is not an exact transcription.
- **Permissions**: microphone and optional notification permission when starting; nearby devices and location only for the corresponding context filters. Display-over-other-apps helps with background activity launches. If restricted, open Android Settings → Apps → Wake Router → ⋮ → Allow restricted settings (if present), then enable Display over other apps under Special app access. Android can still prevent background/lock-screen launches; tap Open target in the detection notification.
- Normal detection stops listening to release the microphone for the destination. Return to the app and re-arm manually (automatic re-arming after voice sessions is not included). Continuous CPU wake-word inference consumes battery. Unknown words are rejected; use common English words or phonetic spelling.

## Build

JDK 17+ (or Java runtime 17+ with bundled ECJ download), Node 22+ and npm, Android SDK platform 35 and build-tools 35.0.0. Set `ANDROID_SDK_ROOT` and run `bash build.sh`. The build installs pinned frontend dependencies with npm ci, bundles React/Base UI and Lucide locally with Vite, and downloads the pinned Android runtime/build dependencies. No Material UI components or external web content are used. A narrow JavaScript bridge serves the UI through a synthetic local HTTPS origin; navigation, file access and network access are blocked.

The APK is signed with a local development key; keep that key if installing upgrades from your own builds. Rebuilding with a new key requires uninstalling an existing differently signed version. The delivered APK uses the same prototype signing key as v0.2.0 and should preserve settings. No private signing key is included here.

## Model and dependency sources

- sherpa-onnx `v2.0.4` Android AAR: https://github.com/k2-fsa/sherpa-onnx/releases/tag/v2.0.4
- sherpa-onnx keyword model: https://github.com/k2-fsa/sherpa-onnx/releases/tag/kws-models — `sherpa-onnx-kws-zipformer-zh-en-3M-2025-12-20`, INT8 encoder/joiner, FP32 decoder, chunk 16, left 64.
- ONNX Runtime is distributed within the AAR. Kotlin standard library 2.1.20.
- Third-party notices are included in assets/licenses.

## Verification

Pure Java tests cover phrase expansion, grouped aliases, phonetic deduplication, conflict detection and all 128 combinations of context-rule inputs. Build output is statically checked and signer verified. The frontend is browser-testable with a mock native bridge, but actual Android WebView behavior, microphone handoff, Bluetooth/Wi-Fi events, background launches and Home Assistant direct voice mode still need physical-device verification.
