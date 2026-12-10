#!/bin/sh
# Copies outline icons of Tabler Icons (MIT, https://github.com/tabler/tabler-icons) into assets/pad/icons, for the
# on-screen gamepad (VirtualPad draws them at run time).
#   tools/pad-icons.sh sword run shield      # these icons
#   tools/pad-icons.sh                       # the app's base set
# TABLER_DIR=<folder of the @tabler/icons npm package> copies from a local copy instead of GitHub.
# Names are the ones of https://tabler.io/icons (outline style). A game pack can bring its own SVGs in
# assets/patches/<id>/icons/<name>.svg instead.
set -eu
cd "$(dirname "$0")/.."
REF="${TABLER_REF:-v3.57.0}"
BASE="https://raw.githubusercontent.com/tabler/tabler-icons/$REF"
OUT=assets/pad/icons
mkdir -p "$OUT"
if [ $# -eq 0 ]; then
  set -- check x arrow-back-up player-pause menu-2 \
         arrow-big-up arrow-big-down \
         sword swords shield run jump-rope bolt flame bomb target-arrow hand-grab hand-stop bow axe hammer
fi
if [ -n "${TABLER_DIR:-}" ]; then
  cp "$TABLER_DIR/LICENSE" "$OUT/LICENSE"
  for n in "$@"; do
    case "$n" in *[!a-z0-9-]*) echo "invalid name: $n" >&2; exit 1 ;; esac
    if [ -f "$TABLER_DIR/icons/outline/$n.svg" ]; then cp "$TABLER_DIR/icons/outline/$n.svg" "$OUT/$n.svg"; echo "ok  $n"; else echo "not found: $n" >&2; fi
  done
  exit 0
fi
[ -f "$OUT/LICENSE" ] || curl -fsSL "$BASE/LICENSE" -o "$OUT/LICENSE"
for n in "$@"; do
  case "$n" in *[!a-z0-9-]*) echo "invalid name: $n" >&2; exit 1 ;; esac
  tmp="$OUT/.$n.svg"
  if curl -fsSL "$BASE/icons/outline/$n.svg" -o "$tmp"; then
    # keep it only if it is an SVG (not an error page)
    if head -c 200 "$tmp" | grep -q "<svg"; then mv "$tmp" "$OUT/$n.svg"; echo "ok  $n"; else rm -f "$tmp"; echo "bad $n" >&2; fi
  else
    rm -f "$tmp"; echo "not found: $n" >&2
  fi
done
