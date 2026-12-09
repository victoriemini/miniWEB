#!/bin/bash
# Downloads Ruffle (Flash emulator, MIT/Apache-2.0 license) into assets/ruffle, at a pinned and verified version.
# build.sh calls this script when the folder is missing. To update: change VERSION, FILE and SHA256.
set -euo pipefail
VERSION="nightly-2026-12-09"
FILE="ruffle-nightly-2026_12_09-web-selfhosted.zip"
SHA256="577d87578fd6a5f2546677c30172b6fc947ee50d8b69ea1141100fdc5c3c3352"

ROOT="$(cd "$(dirname "$0")/.." && pwd)"
DEST="$ROOT/assets/ruffle"
TMP="$(mktemp -d)"
trap 'rm -rf "$TMP"' EXIT

echo "Downloading Ruffle $VERSION..."
curl -fsSL -o "$TMP/ruffle.zip" "https://github.com/ruffle-rs/ruffle/releases/download/$VERSION/$FILE"
echo "$SHA256  $TMP/ruffle.zip" | shasum -a 256 -c -
rm -rf "$DEST"; mkdir -p "$DEST"
# the .map (debugging only) is left out
unzip -q "$TMP/ruffle.zip" -x '*.map' -d "$DEST"
echo "$VERSION" > "$DEST/VERSION.txt"
ls -l "$DEST"
