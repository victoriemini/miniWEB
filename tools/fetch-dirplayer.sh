#!/bin/bash
# Downloads DirPlayer (Shockwave/Director emulator in WebAssembly, GPL-3.0, github.com/igorlira/dirplayer-rs) into
# assets/dirplayer, at a pinned and verified version. build.sh calls this script when the folder is missing.
# To update: change VERSION and SHA256. The Ruffle fork DirPlayer uses for Flash members inside Director movies
# (ruffle/, ~13 MB) is left out: those Lingo calls become no-ops (data-disable-flash on the page).
set -euo pipefail
VERSION="0.8.1"
SHA256="6f5000412c50833345a630ade25fb70359dc4e1aae66352c80de7da77542162c"

ROOT="$(cd "$(dirname "$0")/.." && pwd)"
DEST="$ROOT/assets/dirplayer"
TMP="$(mktemp -d)"
trap 'rm -rf "$TMP"' EXIT

echo "Downloading DirPlayer $VERSION..."
curl -fsSL -o "$TMP/dp.zip" "https://github.com/igorlira/dirplayer-rs/releases/download/v$VERSION/dirplayer-polyfill-$VERSION.zip"
echo "$SHA256  $TMP/dp.zip" | shasum -a 256 -c -
rm -rf "$DEST"; mkdir -p "$DEST"
unzip -q "$TMP/dp.zip" -x 'ruffle/*' 'example_xtra.wasm' -d "$DEST"
curl -fsSL -o "$DEST/LICENSE" "https://raw.githubusercontent.com/igorlira/dirplayer-rs/v$VERSION/LICENSE"
echo "$VERSION" > "$DEST/VERSION.txt"
ls -l "$DEST"
