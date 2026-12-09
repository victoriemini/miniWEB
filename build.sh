#!/bin/bash
# Compila o miniWEB sem Gradle (aapt2 + javac + d8 + apksigner).
# Uso: ./build.sh [pasta-de-saida]     (padrão: $TMPDIR/miniweb-build)
# Requisitos (Homebrew): openjdk@17, android-commandlinetools com "build-tools;35.0.0" e "platforms;android-35".
#
# Assinatura:
#   - Release: se existir a chave em $MINIWEB_KEYSTORE (padrão ~/.android/miniweb-release.jks), assina com ela.
#     A senha vem de $MINIWEB_KS_PASS ou, no macOS, do Keychain (serviço "miniweb-release-keystore").
#     A chave e a senha NUNCA vão para o repositório.
#   - Debug: sem a chave de release (ex.: quem clonou o projeto), usa a chave de debug padrão do Android
#     (~/.android/debug.keystore, senha pública "android"). Um APK de debug não atualiza um de release.
#   - MINIWEB_DEBUG=1 força a chave de debug.
set -euo pipefail

AQUI="$(cd "$(dirname "$0")" && pwd)"
SAIDA="${1:-${TMPDIR:-/tmp}/miniweb-build}"
export JAVA_HOME="${JAVA_HOME:-/opt/homebrew/opt/openjdk@17/libexec/openjdk.jdk/Contents/Home}"
SDK="${ANDROID_SDK_ROOT:-/opt/homebrew/share/android-commandlinetools}"
BT="$SDK/build-tools/35.0.0"
JAR="$SDK/platforms/android-35/android.jar"
KS="$HOME/.android/debug.keystore"
RKS="${MINIWEB_KEYSTORE:-$HOME/.android/miniweb-release.jks}"

rm -rf "$SAIDA"; mkdir -p "$SAIDA"/{res,gen,classes,dex}
SAIDA="$(cd "$SAIDA" && pwd)"   # caminho absoluto (o zip roda dentro de dex/)

if [ ! -f "$KS" ]; then
  mkdir -p "$HOME/.android"
  "$JAVA_HOME/bin/keytool" -genkeypair -keystore "$KS" -storepass android -keypass android \
    -alias androiddebugkey -keyalg RSA -keysize 2048 -validity 10000 \
    -dname "CN=Android Debug,O=Android,C=US" >/dev/null
fi

# Ruffle (Flash): baixado numa versão fixa e conferida por SHA-256, fora do git
[ -f "$AQUI/assets/ruffle/ruffle.js" ] || "$AQUI/tools/baixar-ruffle.sh"

"$BT/aapt2" compile --dir "$AQUI/res" -o "$SAIDA/res/res.zip"
"$BT/aapt2" link -I "$JAR" --manifest "$AQUI/AndroidManifest.xml" \
  -A "$AQUI/assets" --java "$SAIDA/gen" -o "$SAIDA/base.apk" "$SAIDA/res/res.zip"

find "$AQUI/src" "$SAIDA/gen" -name '*.java' > "$SAIDA/fontes.txt"
"$JAVA_HOME/bin/javac" -nowarn -Xlint:-options --release 8 -encoding UTF-8 \
  -classpath "$JAR" -d "$SAIDA/classes" @"$SAIDA/fontes.txt"

"$BT/d8" --release --min-api 24 --lib "$JAR" --output "$SAIDA/dex" \
  $(find "$SAIDA/classes" -name '*.class')

cp "$SAIDA/base.apk" "$SAIDA/sem-assinatura.apk"
(cd "$SAIDA/dex" && zip -q -j "$SAIDA/sem-assinatura.apk" classes.dex)
"$BT/zipalign" -f -p 4 "$SAIDA/sem-assinatura.apk" "$SAIDA/alinhado.apk"
if [ -f "$RKS" ] && [ -z "${MINIWEB_DEBUG:-}" ]; then
  if [ -z "${MINIWEB_KS_PASS:-}" ] && command -v security >/dev/null; then
    MINIWEB_KS_PASS="$(security find-generic-password -s miniweb-release-keystore -w)"
  fi
  export MINIWEB_KS_PASS
  echo "Assinando com a chave de RELEASE ($RKS)"
  "$BT/apksigner" sign --ks "$RKS" --ks-pass env:MINIWEB_KS_PASS \
    --out "$SAIDA/miniWEB.apk" "$SAIDA/alinhado.apk"
else
  echo "Assinando com a chave de DEBUG"
  "$BT/apksigner" sign --ks "$KS" --ks-pass pass:android --key-pass pass:android \
    --out "$SAIDA/miniWEB.apk" "$SAIDA/alinhado.apk"
fi
"$BT/apksigner" verify --print-certs "$SAIDA/miniWEB.apk" | grep -m1 "SHA-256"
echo "APK: $SAIDA/miniWEB.apk"
shasum -a 256 "$SAIDA/miniWEB.apk"
