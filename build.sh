#!/bin/bash
# Builds miniWEB without Gradle (aapt2 + javac + d8 + apksigner).
# Usage: ./build.sh [output-dir]     (default: $TMPDIR/miniweb-build)
# Requirements (Homebrew): openjdk@17, android-commandlinetools with "build-tools;35.0.0" and "platforms;android-35".
#
# Signing:
#   - Release: if the key exists at $MINIWEB_KEYSTORE (default ~/.android/miniweb-release.jks), signs with it.
#     The password comes from $MINIWEB_KS_PASS or, on macOS, from the Keychain (service "miniweb-release-keystore").
#     The key and the password NEVER go into the repository.
#   - Debug: without the release key (e.g. someone who cloned the project), uses the standard Android debug key
#     (~/.android/debug.keystore, public password "android"). A debug APK does not update a release one.
#   - MINIWEB_DEBUG=1 forces the debug key.
set -euo pipefail

ROOT="$(cd "$(dirname "$0")" && pwd)"
OUT="${1:-${TMPDIR:-/tmp}/miniweb-build}"
export JAVA_HOME="${JAVA_HOME:-/opt/homebrew/opt/openjdk@17/libexec/openjdk.jdk/Contents/Home}"
SDK="${ANDROID_SDK_ROOT:-/opt/homebrew/share/android-commandlinetools}"
BT="$SDK/build-tools/35.0.0"
JAR="$SDK/platforms/android-35/android.jar"
KS="$HOME/.android/debug.keystore"
RKS="${MINIWEB_KEYSTORE:-$HOME/.android/miniweb-release.jks}"

rm -rf "$OUT"; mkdir -p "$OUT"/{res,gen,classes,dex}
OUT="$(cd "$OUT" && pwd)"   # absolute path (zip runs inside dex/)

if [ ! -f "$KS" ]; then
  mkdir -p "$HOME/.android"
  "$JAVA_HOME/bin/keytool" -genkeypair -keystore "$KS" -storepass android -keypass android \
    -alias androiddebugkey -keyalg RSA -keysize 2048 -validity 10000 \
    -dname "CN=Android Debug,O=Android,C=US" >/dev/null
fi

# Ruffle (Flash): downloaded at a pinned version, checked by SHA-256, kept out of git
[ -f "$ROOT/assets/ruffle/ruffle.js" ] || "$ROOT/tools/fetch-ruffle.sh"
# a declared memory maximum lets 32-bit WebView renderers reserve it up front (see the tool)
python3 "$ROOT/tools/ruffle-memory-max.py" 2048 "$ROOT"/assets/ruffle/*.wasm >/dev/null
# DirPlayer (Shockwave/Director): same, in assets/dirplayer
[ -f "$ROOT/assets/dirplayer/dirplayer-polyfill.js" ] || "$ROOT/tools/fetch-dirplayer.sh"

"$BT/aapt2" compile --dir "$ROOT/res" -o "$OUT/res/res.zip"
"$BT/aapt2" link -I "$JAR" --manifest "$ROOT/AndroidManifest.xml" \
  -A "$ROOT/assets" --java "$OUT/gen" -o "$OUT/base.apk" "$OUT/res/res.zip"

find "$ROOT/src" "$OUT/gen" -name '*.java' > "$OUT/sources.txt"
"$JAVA_HOME/bin/javac" -nowarn -Xlint:-options --release 8 -encoding UTF-8 \
  -classpath "$JAR" -d "$OUT/classes" @"$OUT/sources.txt"

"$BT/d8" --release --min-api 24 --lib "$JAR" --output "$OUT/dex" \
  $(find "$OUT/classes" -name '*.class')

cp "$OUT/base.apk" "$OUT/unsigned.apk"
(cd "$OUT/dex" && zip -q -j "$OUT/unsigned.apk" classes.dex)
"$BT/zipalign" -f -p 4 "$OUT/unsigned.apk" "$OUT/aligned.apk"
if [ -f "$RKS" ] && [ -z "${MINIWEB_DEBUG:-}" ]; then
  if [ -z "${MINIWEB_KS_PASS:-}" ] && command -v security >/dev/null; then
    MINIWEB_KS_PASS="$(security find-generic-password -s miniweb-release-keystore -w)"
  fi
  export MINIWEB_KS_PASS
  echo "Signing with the RELEASE key ($RKS)"
  "$BT/apksigner" sign --ks "$RKS" --ks-pass env:MINIWEB_KS_PASS \
    --out "$OUT/miniWEB.apk" "$OUT/aligned.apk"
else
  echo "Signing with the DEBUG key"
  "$BT/apksigner" sign --ks "$KS" --ks-pass pass:android --key-pass pass:android \
    --out "$OUT/miniWEB.apk" "$OUT/aligned.apk"
fi
"$BT/apksigner" verify --print-certs "$OUT/miniWEB.apk" | grep -m1 "SHA-256"
echo "APK: $OUT/miniWEB.apk"
shasum -a 256 "$OUT/miniWEB.apk"
