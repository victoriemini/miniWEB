#!/bin/sh
# Updates assets/db/miniweb-db.sqlite from the miniWEB-db repository, cloned next to this one (../miniWEB-db).
# Usage: tools/fetch-db.sh [path to miniWEB-db]
set -e
ROOT=$(cd "$(dirname "$0")/.." && pwd)
DB=${1:-"$ROOT/../miniWEB-db"}
[ -f "$DB/tools/build.py" ] || { echo "miniWEB-db not found at $DB (git clone it there)" >&2; exit 1; }
git -C "$DB" pull --ff-only -q || echo "warning: could not update $DB, using it as it is" >&2
# controllers: the current RetroArch autoconfig and SDL_GameControllerDB; a change is committed to miniWEB-db
if python3 -I "$DB/tools/update_controllers.py"; then
  if [ -n "$(git -C "$DB" status --porcelain controllers)" ]; then
    git -C "$DB" add controllers
    git -C "$DB" commit -q -m "Controllers: update from RetroArch autoconfig and SDL_GameControllerDB"
    git -C "$DB" push -q origin HEAD || echo "warning: could not push miniWEB-db" >&2
  fi
else
  echo "warning: could not update the controllers, using the ones in $DB" >&2
fi
python3 -I "$DB/tools/build.py"
mkdir -p "$ROOT/assets/db"
cp "$DB/dist/miniweb-db.sqlite" "$ROOT/assets/db/miniweb-db.sqlite"
echo "assets/db/miniweb-db.sqlite: miniWEB-db $(git -C "$DB" rev-parse --short HEAD)"
