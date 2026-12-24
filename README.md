# Wake Router

Android arm64 prototype. Type an English wake name or phrase, then select an installed app, exported activity, or assistant preset. Configuration is stored privately on the device. No account, internet permission, cloud speech, or audio logging.

## Usage

- **Routes**: configure a name, natural prefixes (hey, okay, ok, including uh/um variations), extra aliases, and a launch target. Save changes. Test launch opens the destination without listening. Home Assistant now uses the exported `VoiceCommandIntentActivity` with `android.intent.action.VOICE_COMMAND` and `start_listening=true`. This is experimental and needs testing on the actual Companion app. ChatGPT's voice activity and Claude's text overlay are also version-dependent. Use the activity picker for other installed apps.
- **Agent Lab preset**: pick a profile from the list Agent Lab provides through its public read-only provider (`content://nl.fiechtor.agent.profiles`), choose voice or text, and optionally add a prompt. Agent Lab receives the launch through its signed `nl.fiechtor.agent.action.WAKE_LAUNCH` entry, which requires the `nl.fiechtor.agent.permission.WAKE_ROUTER` permission; builds signed with a different key show the target as unavailable. Any app can query the provider, so profile names are not private; it exposes names only. The prompt is sent as soon as Agent Lab is ready, and starts a new session when the profile's last session is replying or waiting.
- **Settings**: select sensitivity and optional listening conditions: a paired Bluetooth device, Wi-Fi SSID, charging, and ALL/ANY combination. No enabled conditions means always allowed. Conditions are evaluated while armed using Android callbacks/broadcasts; an unmet condition releases the microphone and the partial wake lock, and the router resumes when conditions match again. Manual Stop disarms it. Bluetooth uses headset/A2DP profile state plus ACL connection events (already-connected devices using other profiles may not be detected until reconnect). Wi-Fi requires precise location permission and enabled system location services because Android treats SSIDs as location information. No scans or location coordinates are collected. A location foreground service type is used only when Wi-Fi filtering is configured.
- **Diagnostics**: enable test mode and save, then start. Matches are logged without launching, and the detector continues listening. The last 100 events are stored locally; clear or export JSON via Android's document picker. Detected configured alias, route, final decode-step timing, context transitions and launch requests are logged; a requested launch is not proof Android opened the activity. No audio, transcripts, device identifiers or SSIDs are written to the event log. Phonetically identical aliases share the first configured label, so that label is not an exact transcription.
- **Permissions**: microphone and optional notification permission when starting; nearby devices and location only for the corresponding context filters. Display-over-other-apps helps with background activity launches. If restricted, open Android Settings → Apps → Wake Router → ⋮ → Allow restricted settings (if present), then enable Display over other apps under Special app access. Android can still prevent background/lock-screen launches; tap Open target in the detection notification.
- Normal detection releases the microphone before launch. Automatic re-arming is enabled by default; disable it for the old one-shot behavior. The foreground service remains armed and checks Android recording configuration callbacks plus a one-second fallback check during handoff. It resumes after the microphone is idle for the configurable grace period (default 10 seconds) and context conditions match. The operating system exposes recording activity, not the target app’s conversation lifetime or playback; long pauses between turns may require a longer grace period. A missing recording-state signal never counts as idle. Android may still prohibit microphone access or background launches; manual Stop disarms the service.
- **Voice activity detection** (experimental, off by default): local Silero VAD (512 samples at 16 kHz, 0.5 threshold), with 960 ms pre-roll, 1280 ms hangover, and keyword stream reset at silence. The microphone stays active while armed; the goal is to skip keyword-model computation, not eliminate microphone power usage. VAD errors fall back to continuous recognition. Unknown words are rejected; use common English words or phonetic spelling.
- **Travel testing**: diagnostics report five-minute checkpoints and capture-end totals: audio frames, frames passed to KWS, monotonic capture duration, recognition-thread and whole-process CPU time, VAD requested/active flags, test mode and whole-device battery level. Checkpoints are cumulative per ephemeral capture ID; use the last checkpoint or final record per ID rather than summing snapshots. CPU and battery values are proxies, not direct app energy measurements. For a useful comparison, use comparable routes, screen state, charging status and sensitivity with VAD off versus on. Test mode logs detections but never launches apps. Start and export logs when stationary. No audio, transcripts or location data are collected.

## Build

JDK 17+ (or Java runtime 17+ with bundled ECJ download), Node 22+ and npm, Android SDK platform 35 and build-tools 35.0.0. Set `ANDROID_SDK_ROOT` and run `bash build.sh`. The build installs pinned frontend dependencies with npm ci, bundles React/Base UI and Lucide locally with Vite, and downloads the pinned Android runtime/build dependencies. No Material UI components or external web content are used. A narrow JavaScript bridge serves the UI through a synthetic local HTTPS origin; navigation, file access and network access are blocked.

The APK is signed with a local development key; keep that key if installing upgrades from your own builds. Rebuilding with a new key requires uninstalling an existing differently signed version. The delivered APK uses the same prototype signing key as v0.2.0 and should preserve settings. No private signing key is included here. Agent Lab grants `nl.fiechtor.agent.permission.WAKE_ROUTER` only to a Wake Router signed with the certificate Agent Lab trusts, so an APK built with a different local key shows Agent Lab targets as unavailable.

## Releases and Obtainium

CI builds every pull request and push to `main`. Releases are manual:

```sh
gh workflow run release.yml      # opens or updates the release PR
# merge the release PR, then run it again to tag, build and attach the APK
gh workflow run release.yml
gh workflow run release.yml -f tag=v1.2.3   # rebuild the assets of an existing release
```

The release is signed with the key in the `KEYSTORE_BASE64` and `KEYSTORE_PASS` repository secrets, and fails unless its certificate is the one Agent Lab trusts. `version.txt` sets the app version.

In Obtainium, add `https://github.com/fiechtor/wakework-router-android`.

## Model and dependency sources

- sherpa-onnx `v2.0.4` Android AAR: https://github.com/k2-fsa/sherpa-onnx/releases/tag/v2.0.4
- sherpa-onnx keyword model: https://github.com/k2-fsa/sherpa-onnx/releases/tag/kws-models — `sherpa-onnx-kws-zipformer-zh-en-3M-2025-12-20`, INT8 encoder/joiner, FP32 decoder, chunk 16, left 64.
- ONNX Runtime is distributed within the AAR. Kotlin standard library 2.1.20.
- Silero VAD: https://github.com/k2-fsa/sherpa-onnx/releases/download/asr-models/silero_vad.onnx (MIT; SHA-256 `9e2449e1087496d8d4caba907f23e0bd3f78d91fa552479bb9c23ac09cbb1fd6`). Third-party notices are included in assets/licenses.

## Verification

Pure Java tests cover phrase expansion, grouped aliases, phonetic deduplication, conflict detection, Agent Lab launch extras and validation, and all 128 combinations of context-rule inputs, microphone idle grace policy, VAD pre-roll, hangover and state transitions. Build output is statically checked and signer verified. The frontend is browser-testable with a mock native bridge, but actual Android WebView behavior, microphone handoff, Bluetooth/Wi-Fi events, background launches, Agent Lab profile listing and signed launch (including prompt delivery) and Home Assistant direct voice mode still need physical-device verification. VAD accuracy in quiet and road noise, actual microphone handoff and power savings are not established by unit tests.
