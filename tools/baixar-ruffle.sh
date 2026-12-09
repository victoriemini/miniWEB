#!/bin/bash
# Baixa o Ruffle (emulador de Flash, licença MIT/Apache-2.0) para assets/ruffle, numa versão fixa e conferida.
# O build.sh chama este script quando a pasta não existe. Para atualizar: troque VERSAO, ARQUIVO e SHA256.
set -euo pipefail
VERSAO="nightly-2026-12-09"
ARQUIVO="ruffle-nightly-2026_12_09-web-selfhosted.zip"
SHA256="577d87578fd6a5f2546677c30172b6fc947ee50d8b69ea1141100fdc5c3c3352"

AQUI="$(cd "$(dirname "$0")/.." && pwd)"
DESTINO="$AQUI/assets/ruffle"
TMP="$(mktemp -d)"
trap 'rm -rf "$TMP"' EXIT

echo "Baixando Ruffle $VERSAO..."
curl -fsSL -o "$TMP/ruffle.zip" "https://github.com/ruffle-rs/ruffle/releases/download/$VERSAO/$ARQUIVO"
echo "$SHA256  $TMP/ruffle.zip" | shasum -a 256 -c -
rm -rf "$DESTINO"; mkdir -p "$DESTINO"
# o .map (só para depuração) fica de fora
unzip -q "$TMP/ruffle.zip" -x '*.map' -d "$DESTINO"
echo "$VERSAO" > "$DESTINO/VERSAO.txt"
ls -l "$DESTINO"
