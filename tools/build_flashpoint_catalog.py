"""Builds the Flashpoint catalog bundled in the APK (assets/flashpoint/catalog.json) from flashpoint.sqlite.

Usage:
  python3 -I tools/build_flashpoint_catalog.py <flashpoint.sqlite> [assets/flashpoint/catalog.json]

The database comes from https://download.flashpointarchive.org/flashpoint.sqlite (~400 MB, download it once;
it is not kept in the repository). Phase A keeps only the Cartoon Network Flash games that have a game zip
(GameZIP), are not broken and are not marked extreme. Each entry carries what the app needs to show the game
page, download the zip (gib-roms/Games/<id>-<dateAdded in ms>.zip), check it (sha256) and launch it
(launchCommand: the original URL of the .swf, served from content/<host>/<path> inside the zip).
"""
import json
import os
import sqlite3
import sys
from datetime import datetime, timezone

COLLECTIONS = {
    "cartoon-network": "(g.publisher LIKE '%Cartoon Network%' OR g.developer LIKE '%Cartoon Network%')",
}


def epoch_ms(iso):
    s = iso.replace("Z", "+00:00")
    if "." in s:   # Python < 3.11 only accepts 3 or 6 fraction digits
        head, rest = s.split(".", 1)
        frac, tz = rest[:rest.index("+")], rest[rest.index("+"):]
        s = head + "." + (frac + "000000")[:6] + tz
    d = datetime.fromisoformat(s)
    if d.tzinfo is None:
        d = d.replace(tzinfo=timezone.utc)
    return int(round(d.timestamp() * 1000))


def main():
    if len(sys.argv) < 2:
        sys.exit(__doc__)
    db = os.path.abspath(sys.argv[1])
    out = sys.argv[2] if len(sys.argv) > 2 else os.path.join(os.path.dirname(__file__), "..", "assets", "flashpoint", "catalog.json")
    con = sqlite3.connect("file:" + db + "?immutable=1", uri=True)
    games = []
    for collection, where in COLLECTIONS.items():
        rows = con.execute(
            "SELECT g.id, g.title, g.developer, g.publisher, g.series, g.releaseDate, g.language, g.originalDescription,"
            " g.status, g.tagsStr, g.notes, g.alternateTitles, g.playMode, d.launchCommand, d.dateAdded, d.size, d.sha256"
            " FROM game g JOIN game_data d ON d.id = g.activeDataId"
            " WHERE g.library = 'arcade' AND g.platformName = 'Flash' AND g.broken = 0 AND g.extreme = 0"
            " AND d.launchCommand LIKE 'http%' AND " + where + " ORDER BY g.orderTitle, g.title").fetchall()
        for (gid, title, dev, pub, series, date, lang, desc, status, tags, notes, alt, mode, launch, added, size, sha) in rows:
            e = {"id": gid, "title": title.strip(), "collection": collection, "url": launch.strip(),
                 "zip": epoch_ms(added), "size": size, "sha256": sha.lower()}
            for k, v in (("developer", dev), ("publisher", pub), ("series", series), ("date", date),
                         ("language", lang), ("description", desc), ("status", status), ("tags", tags),
                         ("notes", notes), ("alternateTitles", alt), ("playMode", mode)):
                v = (v or "").strip()
                if v:
                    e[k] = v
            games.append(e)
    db_date = datetime.fromtimestamp(os.path.getmtime(db), timezone.utc).strftime("%Y-%m-%d")
    data = {"source": "Flashpoint Archive (flashpointarchive.org)", "database": os.path.basename(db),
            "built": datetime.now(timezone.utc).strftime("%Y-%m-%d"), "databaseFileDate": db_date,
            "download": "https://download.flashpointarchive.org/gib-roms/Games/{id}-{zip}.zip", "games": games}
    os.makedirs(os.path.dirname(os.path.abspath(out)), exist_ok=True)
    with open(out, "w", encoding="utf-8") as f:
        json.dump(data, f, ensure_ascii=False, separators=(",", ":"))
    print(json.dumps({"games": len(games), "bytes": os.path.getsize(out), "out": os.path.abspath(out)}))


if __name__ == "__main__":
    main()
