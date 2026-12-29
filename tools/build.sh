#!/usr/bin/env bash
# Сборка APK без Gradle: aapt2 -> javac -> d8 -> zipalign -> apksigner.
# Работает на GitHub Actions (x86_64) и локально (в т.ч. aarch64 через qemu-обёртки,
# если передать AAPT2/ZIPALIGN/D8_JAR/APKSIGNER_JAR/ANDROID_JAR в окружении).
set -euo pipefail

ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
cd "$ROOT"

APP_NAME="BrilliantChess"
BUILD="$ROOT/build"
DIST="$ROOT/dist"
ASSETS="$ROOT/app/assets"

# ---------------------------------------------------------------- утилиты
JAVA="${JAVA:-java}"
JAVAC="${JAVAC:-javac}"
KEYTOOL="${KEYTOOL:-keytool}"
AAPT2="${AAPT2:-aapt2}"
ZIPALIGN="${ZIPALIGN:-zipalign}"

# Если тулзы не заданы явно — ищем Android SDK (ANDROID_HOME / ANDROID_SDK_ROOT),
# иначе скачиваем минимальный SDK в .sdk.
if [ -z "${ANDROID_JAR:-}" ] || [ -z "${D8_JAR:-}" ] || [ -z "${APKSIGNER_JAR:-}" ]; then
  SDK="$ROOT/.sdk"
  mkdir -p "$SDK"
  if [ ! -f "$SDK/platforms/android-36/android.jar" ] && [ -z "${ANDROID_JAR:-}" ]; then
    echo "== download platform android-36"
    mkdir -p "$SDK/platforms"
    curl -fL --retry 3 -o "$SDK/platform-36.zip" "https://dl.google.com/android/repository/platform-36_r02.zip"
    rm -rf "$SDK/platforms/android-16" "$SDK/platforms/android-36"
    unzip -q -o "$SDK/platform-36.zip" -d "$SDK/platforms"
    [ -d "$SDK/platforms/android-16" ] && mv "$SDK/platforms/android-16" "$SDK/platforms/android-36"
    rm -f "$SDK/platform-36.zip"
  fi
  if [ ! -d "$SDK/build-tools/36.0.0" ]; then
    echo "== download build-tools 36.0.0"
    mkdir -p "$SDK/build-tools/36.0.0"
    curl -fL --retry 3 -o "$SDK/build-tools36.zip" "https://dl.google.com/android/repository/build-tools_r36_linux.zip"
    unzip -q -o "$SDK/build-tools36.zip" -d "$SDK/build-tools"
    rm -rf "$SDK/build-tools/36.0.0"
    mv "$SDK/build-tools/android-16" "$SDK/build-tools/36.0.0"
    rm -f "$SDK/build-tools36.zip"
  fi
  : "${ANDROID_JAR:=$SDK/platforms/android-36/android.jar}"
  : "${D8_JAR:=$SDK/build-tools/36.0.0/lib/d8.jar}"
  : "${APKSIGNER_JAR:=$SDK/build-tools/36.0.0/lib/apksigner.jar}"
  if [ "$AAPT2" = "aapt2" ] && [ -x "$SDK/build-tools/36.0.0/aapt2" ]; then AAPT2="$SDK/build-tools/36.0.0/aapt2"; fi
  if [ "$ZIPALIGN" = "zipalign" ] && [ -x "$SDK/build-tools/36.0.0/zipalign" ]; then ZIPALIGN="$SDK/build-tools/36.0.0/zipalign"; fi
fi
export ANDROID_JAR D8_JAR APKSIGNER_JAR AAPT2 ZIPALIGN

# ---------------------------------------------------------------- bootanimation.zip
if [ ! -f "$ASSETS/bootanimation.zip" ]; then
  echo "== build bootanimation.zip from video"
  python3 tools/make_bootanim.py "$ASSETS/video.mp4" "$ASSETS/bootanimation.zip" \
    --width 1080 --height 2400 --fps 24 --quality 6
fi
ls -la "$ASSETS/bootanimation.zip" "$ASSETS/video.mp4"

# ---------------------------------------------------------------- keystore
KS="$ROOT/keystore/debug.keystore"
if [ ! -f "$KS" ]; then
  echo "== generate debug keystore"
  mkdir -p "$ROOT/keystore"
  "$KEYTOOL" -genkeypair -v -keystore "$KS" -storepass android -keypass android \
    -alias androiddebugkey -keyalg RSA -keysize 2048 -validity 10000 \
    -dname "CN=Brilliant Chess, OU=BrilliantChess, O=BrilliantChess, C=RU" >/dev/null 2>&1
fi

# ---------------------------------------------------------------- сборка
rm -rf "$BUILD" "$DIST"
mkdir -p "$BUILD/classes" "$BUILD/dex" "$BUILD/gen" "$DIST"

echo "== aapt2 compile"
"$AAPT2" compile --dir app/res -o "$BUILD/res.zip"

echo "== aapt2 link"
"$AAPT2" link -o "$BUILD/unsigned.apk" \
  -I "$ANDROID_JAR" \
  --manifest app/AndroidManifest.xml \
  -A app/assets \
  --min-sdk-version 24 --target-sdk-version 34 \
  --version-code 1 --version-name 1.0 \
  -0 ogg -0 mp4 \
  "$BUILD/res.zip"

echo "== javac"
find app/src -name '*.java' > "$BUILD/sources.txt"
"$JAVAC" -source 8 -target 8 -encoding UTF-8 -Xlint:-options \
  -classpath "$ANDROID_JAR" -d "$BUILD/classes" @"$BUILD/sources.txt"

echo "== d8"
find "$BUILD/classes" -name '*.class' > "$BUILD/classes.txt"
"$JAVA" -Xmx1g -cp "$D8_JAR" com.android.tools.r8.D8 --release --min-api 24 \
  --lib "$ANDROID_JAR" --output "$BUILD/dex" @"$BUILD/classes.txt"

echo "== package classes.dex"
python3 - "$BUILD/unsigned.apk" "$BUILD/dex/classes.dex" <<'PY'
import sys, zipfile
apk, dex = sys.argv[1], sys.argv[2]
with zipfile.ZipFile(apk, 'a', zipfile.ZIP_DEFLATED) as z:
    z.write(dex, 'classes.dex')
PY

echo "== zipalign"
"$ZIPALIGN" -f -p 4 "$BUILD/unsigned.apk" "$BUILD/aligned.apk"

echo "== apksigner sign"
"$JAVA" -Xmx512m -jar "$APKSIGNER_JAR" sign \
  --ks "$KS" --ks-pass pass:android --key-pass pass:android --ks-key-alias androiddebugkey \
  --min-sdk-version 24 --v1-signing-enabled true --v2-signing-enabled true \
  --out "$DIST/$APP_NAME.apk" "$BUILD/aligned.apk"

echo "== verify"
"$JAVA" -Xmx512m -jar "$APKSIGNER_JAR" verify --verbose --print-certs "$DIST/$APP_NAME.apk" | head -12
ls -la "$DIST/$APP_NAME.apk"
echo "OK: $DIST/$APP_NAME.apk"
