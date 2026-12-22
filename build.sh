#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")"
SDK=${ANDROID_SDK_ROOT:-${ANDROID_HOME:-}}
: "${SDK:?Set ANDROID_SDK_ROOT to Android SDK directory}"
BT=${BUILD_TOOLS_DIR:-$SDK/build-tools/35.0.0}; ANDROID=${ANDROID_JAR:-$SDK/platforms/android-35/android.jar}
for f in "$BT/aapt2" "$BT/zipalign" "$BT/apksigner" "$ANDROID"; do test -e "$f" || { echo "Missing $f"; exit 1; }; done
mkdir -p build/deps
(cd ui && npm ci --no-audit --no-fund && npm run build)
fetch(){ test -s "$2" || { curl -fL --retry 2 -o "$2.tmp" "$1" && mv "$2.tmp" "$2"; }; }
fetch https://github.com/k2-fsa/sherpa-onnx/releases/download/v2.0.4/sherpa-onnx-2.0.4.aar build/deps/sherpa.aar
fetch https://repo.maven.apache.org/maven2/org/jetbrains/kotlin/kotlin-stdlib/2.1.20/kotlin-stdlib-2.1.20.jar build/deps/kotlin.jar
fetch https://repo.maven.apache.org/maven2/org/eclipse/jdt/ecj/3.39.0/ecj-3.39.0.jar build/deps/ecj.jar
fetch https://dl.google.com/dl/android/maven2/com/android/tools/r8/9.6.3/r8-9.6.3.jar build/deps/r8.jar
unzip -qo build/deps/sherpa.aar -d build/deps/sherpa
rm -rf build/classes build/dex build/pack build/dev build/app.jar build/base.apk build/unsigned.apk build/aligned.apk
mkdir -p build/classes build/dex build/pack/lib/arm64-v8a
"$BT/aapt2" compile --dir res -o build/res.zip
"$BT/aapt2" link -I "$ANDROID" --manifest AndroidManifest.xml --java build -A assets -o build/base.apk build/res.zip
java -jar build/deps/ecj.jar -source 8 -target 8 -proc:none -classpath "$ANDROID:build/deps/sherpa/classes.jar:build/deps/kotlin.jar" -d build/classes $(find src build/dev -name '*.java')
(cd build/classes && zip -qr ../app.jar .)
java -cp build/deps/r8.jar com.android.tools.r8.D8 --min-api 26 --lib "$ANDROID" --output build/dex build/app.jar build/deps/sherpa/classes.jar build/deps/kotlin.jar
cp build/dex/classes*.dex build/pack/
cp build/deps/sherpa/jni/arm64-v8a/{libonnxruntime.so,libsherpa-onnx-jni.so} build/pack/lib/arm64-v8a/
cp build/base.apk build/unsigned.apk
(cd build/pack && zip -qr ../unsigned.apk .)
"$BT/zipalign" -f -P 16 4 build/unsigned.apk build/aligned.apk
if [ ! -f build/debug.keystore ]; then keytool -genkeypair -keystore build/debug.keystore -storepass android -keypass android -alias androiddebugkey -keyalg RSA -keysize 2048 -validity 10000 -dname 'CN=Wake Router Prototype,O=Local Development,C=NL'; fi
"$BT/apksigner" sign --ks build/debug.keystore --ks-pass pass:android --key-pass pass:android --v4-signing-enabled false --out build/WakeRouter.apk build/aligned.apk
"$BT/apksigner" verify --verbose build/WakeRouter.apk
