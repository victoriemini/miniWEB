#!/bin/bash
# Compila o miniWEB sem Gradle (aapt2 + javac + d8 + apksigner).
# Uso: ./build.sh [pasta-de-saida]     (padrão: $TMPDIR/miniweb-build)
# Requisitos (Homebrew): openjdk@17, android-commandlinetools com "build-tools;35.0.0" e "platforms;android-35".
# Assinatura: chave de DEBUG padrão do Android (~/.android/debug.keystore, senha pública "android"
# documentada pelo Google). Fica fora do vault. Para versão de distribuição, trocar por chave própria.
set -euo pipefail

AQUI="$(cd "$(dirname "$0")" && pwd)"
SAIDA="${1:-${TMPDIR:-/tmp}/miniweb-build}"
export JAVA_HOME="${JAVA_HOME:-/opt/homebrew/opt/openjdk@17/libexec/openjdk.jdk/Contents/Home}"
SDK="${ANDROID_SDK_ROOT:-/opt/homebrew/share/android-commandlinetools}"
BT="$SDK/build-tools/35.0.0"
JAR="$SDK/platforms/android-35/android.jar"
KS="$HOME/.android/debug.keystore"

rm -rf "$SAIDA"; mkdir -p "$SAIDA"/{res,gen,classes,dex}
SAIDA="$(cd "$SAIDA" && pwd)"   # caminho absoluto (o zip roda dentro de dex/)

if [ ! -f "$KS" ]; then
  mkdir -p "$HOME/.android"
  "$JAVA_HOME/bin/keytool" -genkeypair -keystore "$KS" -storepass android -keypass android \
    -alias androiddebugkey -keyalg RSA -keysize 2048 -validity 10000 \
    -dname "CN=Android Debug,O=Android,C=US" >/dev/null
fi

"$BT/aapt2" compile --dir "$AQUI/res" -o "$SAIDA/res/res.zip"
"$BT/aapt2" link -I "$JAR" --manifest "$AQUI/AndroidManifest.xml" \
  --java "$SAIDA/gen" -o "$SAIDA/base.apk" "$SAIDA/res/res.zip"

find "$AQUI/src" "$SAIDA/gen" -name '*.java' > "$SAIDA/fontes.txt"
"$JAVA_HOME/bin/javac" -nowarn -Xlint:-options --release 8 -encoding UTF-8 \
  -classpath "$JAR" -d "$SAIDA/classes" @"$SAIDA/fontes.txt"

"$BT/d8" --release --min-api 24 --lib "$JAR" --output "$SAIDA/dex" \
  $(find "$SAIDA/classes" -name '*.class')

cp "$SAIDA/base.apk" "$SAIDA/sem-assinatura.apk"
(cd "$SAIDA/dex" && zip -q -j "$SAIDA/sem-assinatura.apk" classes.dex)
"$BT/zipalign" -f -p 4 "$SAIDA/sem-assinatura.apk" "$SAIDA/alinhado.apk"
"$BT/apksigner" sign --ks "$KS" --ks-pass pass:android --key-pass pass:android \
  --out "$SAIDA/miniWEB.apk" "$SAIDA/alinhado.apk"
"$BT/apksigner" verify "$SAIDA/miniWEB.apk"
echo "APK: $SAIDA/miniWEB.apk"
shasum -a 256 "$SAIDA/miniWEB.apk"
