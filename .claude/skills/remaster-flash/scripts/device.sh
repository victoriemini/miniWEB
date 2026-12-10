#!/bin/bash
# Funções para testar no aparelho por ADB. Use com: source device.sh
# Variáveis (antes do source): SERIAL (obrigatório: serial ADB do Retroid Pocket Classic, liberado para testes; está no vault),
# GAME (id do Flashpoint), OUT (pasta das capturas).
# Outros aparelhos (Xiaomi Pad 5, RedMagic, AYN Thor) só com o "sim" do Victor. Nunca desinstale o miniWEB: use install -r.
A=${ADB:-/opt/homebrew/share/android-commandlinetools/platform-tools/adb}
: "${SERIAL:?exporte SERIAL com o serial ADB do aparelho de teste}"
OUT=${OUT:-$PWD}
PKG=br.minilab.miniweb
ad() { $A -s $SERIAL "$@"; }
key() { ad shell input gamepad keyevent "$@"; }            # ex.: key BUTTON_A, key DPAD_DOWN
K() { ad shell input keyevent $1; sleep ${2:-0.8}; }
raw() { ad exec-out screencap -p > $OUT/c_$1.png; }       # captura cheia
shot() { raw $1; sips -Z 540 $OUT/c_$1.png --out $OUT/c_$1s.png >/dev/null; }
start() {                                                  # abre o jogo direto no player
    ad shell am force-stop $PKG; ad logcat -c
    ad shell am start -n $PKG/.PlayerActivity --es ROM /storage/emulated/0/Games/emulators/miniWEB/flashpoint/$GAME.zip >/dev/null
}
# cena atual (eventos do patch.js; o Retroid só grava logs de erro, então lá isto pode vir vazio: use capturas)
scene() { ad logcat -d -s miniWEB | grep "patch: scene" | tail -1 | sed 's/.*scene //'; }
errs() { ad logcat -d -s miniWEB | grep -c "unreachable\|Script error\|RuntimeError"; }
# grade de capturas: grid saida.png a.png b.png ... (4 por linha, 300 px de largura cada)
grid() {
    local out=$1; shift; local t=$(mktemp -d) k=0 f
    for f in "$@"; do k=$((k+1)); sips -s format png -Z 300 "$f" --out "$t/$(printf %03d $k).png" >/dev/null; done
    local rows=$(( (k + 3) / 4 ))
    ffmpeg -loglevel error -y -framerate 1 -i "$t/%03d.png" -vf "scale=300:-2,tile=4x$rows" -frames:v 1 "$out"; rm -rf "$t"
}
