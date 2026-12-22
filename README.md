# Wake Router 0.2.0

Android arm64 prototype. Type an English wake name or phrase, then select an installed app, exported activity, or assistant preset. Configuration is stored privately on the device. No account, internet permission, cloud speech, or audio logging.

## Run

1. Install APK and open Wake Router.
2. The default name is `Computer` to Home Assistant Assist. Natural prefixes automatically expand to `hey`, `okay`, `ok` and variants with `uh` or `um`. Disable natural prefixes for an exact phrase. Extra phrases can be entered one per line. All aliases map to that route.
   Choose app / activity offers Home Assistant Assist (voice), a ChatGPT voice activity candidate, Claude assistant overlay (text), and a list of installed apps with their accessible exported activities. A general app launcher or exported activity is not guaranteed to open voice mode. Claude does not expose a verified direct voice launch. Use Test launch to verify each target.
3. Press Test launch to verify the destination before starting the microphone. Grant microphone and notification permissions. Optionally grant display-over-other-apps permission to permit activity launch when the router is in the background. If Android marks this as a restricted setting, open Settings → Apps → Wake Router → ⋮ → Allow restricted settings (if present), then enable Display over other apps under Special app access. Only enable the permission if you trust this app. Android may still block launch in some lock-screen contexts, in which case tap Open target in the detection notification.
4. Press Start listening. Say the configured phrase, then wait for the assistant to start. The router stops listening on detection so the destination can use the microphone. Return to the router and re-arm manually. Use Stop listening for an explicit stop. Continuous CPU wake-word detection uses battery.
5. Phrases use the bundled English phoneme dictionary. Unknown words are rejected with an actionable error; common aliases Nabu, Andro, ChatGPT have been added. Prefer longer phrases. A sensitivity setting changes the score and threshold on restart.

## Build

Use JDK 17+ (or Java runtime 17+ with bundled ECJ download), Android SDK platform 35 and build-tools 35.0.0. Set `ANDROID_SDK_ROOT` and run `bash build.sh`. It downloads the pinned build/runtime dependencies from Google Maven, Maven Central and the sherpa-onnx GitHub releases. The source includes the exact model files from the build. The generated APK is signed with a local development key; keep that key if installing upgrades from your own builds. Rebuilding with a new key requires uninstalling an existing differently signed version. The delivered APK was built with the same prototype signing key as v0.1.0, so upgrades should preserve local settings. No private signing key is included here.

## Model and dependency sources

- sherpa-onnx `v2.0.4` Android AAR: https://github.com/k2-fsa/sherpa-onnx/releases/tag/v2.0.4
- sherpa-onnx keyword model: https://github.com/k2-fsa/sherpa-onnx/releases/tag/kws-models — `sherpa-onnx-kws-zipformer-zh-en-3M-2025-12-20`, INT8 encoder/joiner, FP32 decoder, chunk 16, left 64; dictionary and tokens from the same package.
- ONNX Runtime is distributed within the AAR. Kotlin standard library 2.1.20.
- Third-party notices are included in assets/licenses.

## Verification

The APK is built, zip-aligned, signed and statically inspected. Pure Java tests cover natural prefix expansion, exact mode, extra phrases, phonetic deduplication and conflict detection across routes. The previous and current APK signer certificates match. In v0.1.0, matching host sherpa-onnx v2.0.4 and exact model artifacts decoded two upstream English audio test samples against configurable keywords `LIGHT_UP` and `LOVELY_CHILD`. A synthetic `Hey Computer` clip also matched at default settings. Several short synthetic assistant-name samples did not match; real speech and noisy-environment reliability remain unverified. No physical Android device/emulator test was performed, including background/lock screen launching and the target's microphone handoff.
