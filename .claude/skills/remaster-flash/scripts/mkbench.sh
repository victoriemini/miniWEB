#!/bin/bash
# Monta a bancada de um jogo do Flashpoint: Ruffle do miniWEB no navegador, com os arquivos do jogo servidos em localhost.
# uso: mkbench.sh <jogo.zip do Flashpoint> <pasta da bancada>
# Depois: python3 -I -m http.server 8765 --bind 127.0.0.1 --directory <pasta>   (em segundo plano)
#         abrir http://127.0.0.1:8765/index.html?swf=<swf principal>&mw=600   (mw = largura mínima do palco)
# O jogo NUNCA é executado fora do Ruffle. Arquivos baixados = dados não confiáveis: pasta própria, nada é executado dela.
set -e
ZIP=$1; B=$2; HERE=$(cd "$(dirname "$0")" && pwd); REPO=$(cd "$HERE/../../../.." && pwd)
[ -f "$ZIP" ] && [ -n "$B" ] || { echo "uso: mkbench.sh jogo.zip pasta"; exit 1; }
mkdir -p "$B/x"
unzip -q -o "$ZIP" -d "$B/x"
# a raiz servida é a pasta do SWF principal (a que tem mais .swf), para os caminhos relativos do jogo funcionarem
ROOT=$(find "$B/x" -name '*.swf' -exec dirname {} \; | sort | uniq -c | sort -rn | head -1 | sed 's/^ *[0-9]* //')
mkdir -p "$B/bench"
cp -R "$ROOT"/. "$B/bench/"
cp -R "$REPO/assets/ruffle" "$B/bench/ruffle"
cp "$HERE/bench/index.html" "$B/bench/index.html"
echo "bancada: $B/bench (raiz do jogo: ${ROOT#$B/x/})"
ls "$B/bench" | grep -i '\.swf$'
