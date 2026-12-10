#!/bin/bash
# Grava o começo do jogo no EMULADOR em vários formatos de tela (wm size) e salva vídeo + quadros, para conferir
# faixas pretas e cortes como o app realmente faz (patch.js, limite de 16:9, quadrado 1:1 em retrato).
# uso: aspect-test.sh <pasta de saída> [segundos=25] [tamanhos...]
# Emulador: AVD miniweb-test (emulator -avd miniweb-test -no-snapshot-save -no-audio -no-boot-anim, em segundo plano).
# Ele é lento: o carregamento do Fight-O-Sphere aparece por volta dos 10 s. Capturas soltas erram a janela; o vídeo não.
# GAME = id do Flashpoint; o zip precisa estar em /storage/emulated/0/Games/emulators/miniWEB/flashpoint/ no emulador.
set -e
A=${ADB:-/opt/homebrew/share/android-commandlinetools/platform-tools/adb}
E=${EMU:-$($A devices | awk '/^emulator/{print $1; exit}')}
OUT=$1; T=${2:-25}; shift 2 || shift $#
SIZES=${*:-"2520x1080 1920x1080 1440x1080 1080x1080 1080x1440 1080x2400"}
[ -n "$GAME" ] && [ -n "$OUT" ] && [ -n "$E" ] || { echo "precisa de GAME=<id>, pasta de saída e emulador ligado"; exit 1; }
mkdir -p "$OUT"
for sz in $SIZES; do
    $A -s $E shell wm size $sz; sleep 2
    $A -s $E shell am force-stop br.minilab.miniweb
    ($A -s $E shell screenrecord --time-limit $T --bit-rate 4000000 /sdcard/mwrec.mp4 &); sleep 0.5
    $A -s $E shell am start -n br.minilab.miniweb/.PlayerActivity --es ROM /storage/emulated/0/Games/emulators/miniWEB/flashpoint/$GAME.zip >/dev/null
    sleep $((T + 1)); $A -s $E pull /sdcard/mwrec.mp4 "$OUT/rec_$sz.mp4" >/dev/null
    mkdir -p "$OUT/fr_$sz"; ffmpeg -loglevel error -y -i "$OUT/rec_$sz.mp4" -vf "fps=4,scale=-2:240" "$OUT/fr_$sz/%03d.png"
    # brilho médio por quadro (4 por segundo): ajuda a achar a janela de uma tela (ex.: o cinza do carregamento)
    ffmpeg -loglevel error -i "$OUT/rec_$sz.mp4" -vf "fps=4,signalstats,metadata=print:key=lavfi.signalstats.YAVG:file=-" -f null - \
        | grep YAVG | awk -F= '{printf "%d ", $2}' > "$OUT/yavg_$sz.txt"
    echo "$sz: $(cat "$OUT/yavg_$sz.txt")"
done
$A -s $E shell rm -f /sdcard/mwrec.mp4; $A -s $E shell wm size reset
