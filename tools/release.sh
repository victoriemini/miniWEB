#!/bin/bash
# Publishes the current version as a GitHub release with the APK and its CHANGELOG.md section.
# Usage: tools/release.sh [--stable]       (default: pre-release, the "Nightly" channel of the in-app updater)
#
# Flow: the commit must already be on miniGIT (origin); the tag goes to miniGIT, which mirrors it to GitHub;
# the release (notes + APK) is created on GitHub with gh.
# GitHub token: $GH_TOKEN, or the Keychain item "miniweb-github-release" (fine-grained token, Contents read/write
# on victoriemini/miniWEB only), or gh's own login. Never in the repository.
set -euo pipefail
ROOT="$(cd "$(dirname "$0")/.." && pwd)"
cd "$ROOT"
REPO=victoriemini/miniWEB
export JAVA_HOME="${JAVA_HOME:-/opt/homebrew/opt/openjdk@17/libexec/openjdk.jdk/Contents/Home}"
PRE=--prerelease
[ "${1:-}" = "--stable" ] && PRE=""

VER=$(sed -n 's/.*android:versionName="\([^"]*\)".*/\1/p' AndroidManifest.xml)
CODE=$(sed -n 's/.*android:versionCode="\([^"]*\)".*/\1/p' AndroidManifest.xml)
TAG="v$VER"
[ -z "$(git status --porcelain)" ] || { echo "Uncommitted changes: commit first." >&2; exit 1; }
git fetch -q origin
[ "$(git rev-parse HEAD)" = "$(git rev-parse origin/main)" ] || { echo "HEAD is not origin/main: push to miniGIT first." >&2; exit 1; }

# release notes: the "## <version>" section of CHANGELOG.md
NOTES=$(awk -v v="$VER" '$0=="## "v{on=1;next} /^## /{if(on)exit} on' CHANGELOG.md | sed -e '/./,$!d')
[ -n "$NOTES" ] || { echo "CHANGELOG.md has no '## $VER' section." >&2; exit 1; }

# on-screen gamepad icons: Tabler Icons pinned in tools/pad-icons.sh. Only a warning: a new version can redraw or
# rename icons, so updating is a choice (run pad-icons.sh with TABLER_REF and look at the pad on a device).
TABLER=$(sed -n 's/.*TABLER_REF:-\(v[0-9.]*\)}.*/\1/p' tools/pad-icons.sh)
TABLER_NEW=$(curl -fsS -m 5 https://api.github.com/repos/tabler/tabler-icons/releases/latest 2>/dev/null \
  | sed -n 's/.*"tag_name": *"\([^"]*\)".*/\1/p' || true)
[ -n "$TABLER_NEW" ] && [ "$TABLER_NEW" != "$TABLER" ] && echo "NOTE: Tabler Icons $TABLER_NEW is out (pad icons use $TABLER)." >&2

if [ -z "${GH_TOKEN:-}" ] && command -v security >/dev/null; then
  GH_TOKEN=$(security find-generic-password -s miniweb-github-release -w 2>/dev/null || true)
fi
[ -n "${GH_TOKEN:-}" ] && export GH_TOKEN || unset GH_TOKEN

OUT="${TMPDIR:-/tmp}/miniweb-release-$VER"
./build.sh "$OUT" | tail -3
"${ANDROID_SDK_ROOT:-/opt/homebrew/share/android-commandlinetools}/build-tools/35.0.0/apksigner" verify --print-certs "$OUT/miniWEB.apk" \
  | grep -q "CN=miniWEB\|O=miniLAB" || echo "WARNING: check the signing certificate (release key?)" >&2
APK="$OUT/miniWEB-$VER.apk"
cp "$OUT/miniWEB.apk" "$APK"
SHA=$(shasum -a 256 "$APK" | cut -d' ' -f1)

if ! git rev-parse -q --verify "refs/tags/$TAG" >/dev/null; then
  git tag -a "$TAG" -m "miniWEB $VER"
fi
git push -q origin "refs/tags/$TAG"
echo "Waiting for the miniGIT mirror to bring $TAG to GitHub..."
for i in $(seq 1 60); do
  git ls-remote --tags "https://github.com/$REPO.git" "refs/tags/$TAG" | grep -q . && break
  sleep 5
done
git ls-remote --tags "https://github.com/$REPO.git" "refs/tags/$TAG" | grep -q . || { echo "Tag not on GitHub yet (mirror)." >&2; exit 1; }

BODY="$NOTES

---
Build $CODE · APK SHA-256: \`$SHA\`"
gh release create "$TAG" "$APK" --repo "$REPO" --verify-tag $PRE --title "miniWEB $VER" --notes "$BODY"
echo "Release: https://github.com/$REPO/releases/tag/$TAG"
