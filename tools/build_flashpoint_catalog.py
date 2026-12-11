"""Builds the Flashpoint catalog bundled in the APK (assets/flashpoint/catalog.json) from flashpoint.sqlite.

Usage:
  python3 -I tools/build_flashpoint_catalog.py <flashpoint.sqlite> [--updates <dir>] [--skip <file>] [assets/flashpoint/catalog.json]

The database comes from https://download.flashpointarchive.org/flashpoint.sqlite (~400 MB, download it once;
it is not kept in the repository). It keeps the Cartoon Network Flash and Shockwave games that have a game zip
(GameZIP), are not broken and are not marked extreme. Each entry carries what the app needs to show the game
page, download the zip (gib-roms/Games/<id>-<dateAdded in ms>.zip), check it (sha256) and launch it
(launchCommand: the original URL of the .swf, served from content/<host>/<path> inside the zip).

The sqlite file is not updated often (the one from 2024 points to zips that were rebuilt since, which gives 404).
--updates applies the changes made after it, saved by tools/fetch_fpfss_updates.py (the FPFSS API the Flashpoint
launcher syncs from): new data packs, edited, new and deleted games.
--skip leaves out the games whose zip is missing from the download server: the "unavailable" table of the miniWEB-db
SQLite (assets/db/miniweb-db.sqlite, see tools/fetch-db.sh), or a text file with one id per line ("#" comments).
Each game gets "franchises": its tags in the "copyright" category (Adventure Time, Ben 10...), and "franchiseAliases":
the other names of those tags (Billy & Mandy for Grim & Evil, Pokemon...), from tags.json in the updates folder (current
FPFSS tags) or else from the sqlite. Flashpoint moved the franchise out of many titles
("Adventure Time: Fight-O-Sphere" became "Fight-O-Sphere"); the app's search matches it here.
"""
import json
import os
import sqlite3
import sys
from datetime import datetime, timezone

COLLECTIONS = {
    "cartoon-network": "(g.publisher LIKE '%Cartoon Network%' OR g.developer LIKE '%Cartoon Network%')",
}
# the same filters, for games from the API
API_COLLECTIONS = {
    "cartoon-network": lambda g: "cartoon network" in ((g.get("publisher") or "") + " " + (g.get("developer") or "")).lower(),
}
# Flash runs in Ruffle, Shockwave (Director .dcr) in DirPlayer; entries without "platform" are Flash
PLATFORMS = ("Flash", "Shockwave")
TEXT_FIELDS = (("developer", "developer"), ("publisher", "publisher"), ("series", "series"), ("date", "release_date"),
               ("language", "language"), ("description", "original_description"), ("status", "status"),
               ("tags", "tags_str"), ("notes", "notes"), ("alternateTitles", "alternate_titles"), ("playMode", "play_mode"))


def apply_updates(games, folder, excluded):
    """Applies the FPFSS pages in folder to games (dict id -> entry). excluded: ids the sqlite marks broken/extreme."""
    stats = {"updated": 0, "zip_changed": 0, "added": 0, "removed": 0}
    for name in sorted(os.listdir(folder)):
        if not (name.startswith("page-") and name.endswith(".json")):
            continue
        with open(os.path.join(folder, name), encoding="utf-8") as f:
            page = json.load(f)
        data = {}
        for d in page.get("game_data") or []:
            cur = data.get(d["game_id"])
            if cur is None or d["date_added"] > cur["date_added"]:
                data[d["game_id"]] = d   # the newest data pack is the active one
        for g in page["games"]:
            gid = g["id"]
            collection = next((c for c, test in API_COLLECTIONS.items() if test(g)), None)
            d = data.get(gid)
            launch = ((d or {}).get("launch_command") or "").strip()
            keep = (collection and not g.get("Deleted") and g.get("library") == "arcade" and g.get("platform_name") in PLATFORMS
                    and gid not in excluded and "Extreme" not in (g.get("tags_str") or "").split("; ")
                    and "Not Working" not in (g.get("status") or ""))
            old = games.get(gid)
            if keep and d is None and old is not None:
                d_keep = old   # game edited, data pack unchanged: keep the zip fields
            elif keep and d is not None and launch.lstrip('"').startswith("http"):
                d_keep = None
            else:
                if old is not None:
                    del games[gid]
                    stats["removed"] += 1
                continue
            e = {"id": gid, "title": g["title"].strip(), "collection": collection}
            if g.get("platform_name") != "Flash":
                e["platform"] = g["platform_name"]
            if d_keep is not None:
                e.update({k: d_keep[k] for k in ("url", "zip", "size", "sha256", "platform") if k in d_keep})
            else:
                e.update({"url": launch, "zip": epoch_ms(d["date_added"]), "size": d["size"], "sha256": d["sha_256"].lower()})
            for k, src in TEXT_FIELDS:
                v = (g.get(src) or "").strip()
                if v:
                    e[k] = v
            if old is None:
                stats["added"] += 1
            else:
                stats["updated"] += 1
                if old["zip"] != e["zip"]:
                    stats["zip_changed"] += 1
            games[gid] = e
    return stats


def franchise_names(con, updates):
    """Copyright-category tags: lower-cased name or alias -> (tag name, all its names). FPFSS tags.json if present
    (current tags), else the sqlite."""
    path = os.path.join(updates, "tags.json") if updates else None
    groups = []
    if path and os.path.exists(path):
        with open(path, encoding="utf-8") as f:
            tags = json.load(f)["tags"]
        for t in tags:
            if t.get("category") == "copyright" and not t.get("Deleted"):
                names = [t["name"].strip()] + [a.strip() for a in (t.get("aliases") or "").split(";") if a.strip()]
                groups.append((t["name"].strip(), names))
    else:
        by_tag = {}
        for tid, name, primary in con.execute(
                "SELECT t.id, a.name, a.id = t.primaryAliasId FROM tag_alias a JOIN tag t ON t.id = a.tagId"
                " JOIN tag_category c ON c.id = t.categoryId WHERE c.name = 'copyright'"):
            g = by_tag.setdefault(tid, [None, []])
            g[1].append(name.strip())
            if primary:
                g[0] = name.strip()
        groups = [(g[0] or g[1][0], g[1]) for g in by_tag.values()]
    out = {}
    for name, names in groups:
        uniq = list(dict.fromkeys(names))
        for n in uniq:
            out[n.lower()] = (name, uniq)
    return out


def epoch_ms(iso):
    s = iso.replace("Z", "+00:00")
    if "." in s:   # Python < 3.11 only accepts 3 or 6 fraction digits
        head, rest = s.split(".", 1)
        frac, tz = rest[:rest.index("+")], rest[rest.index("+"):]
        s = head + "." + (frac + "000000")[:6] + tz
    d = datetime.fromisoformat(s)
    if d.tzinfo is None:
        d = d.replace(tzinfo=timezone.utc)
    return (int(d.timestamp()) * 1000 + d.microsecond // 1000)   # truncated, as in the zip file names


def main():
    args = sys.argv[1:]
    updates = None
    if "--updates" in args:
        i = args.index("--updates")
        updates = args[i + 1]
        del args[i:i + 2]
    skip = set()
    if "--skip" in args:
        i = args.index("--skip")
        if args[i + 1].endswith(".sqlite"):
            db = sqlite3.connect("file:" + args[i + 1] + "?mode=ro", uri=True)
            skip = {r[0] for r in db.execute("SELECT id FROM unavailable")}
            db.close()
        else:
            with open(args[i + 1], encoding="utf-8") as f:
                skip = {l.split("#")[0].strip() for l in f} - {""}
        del args[i:i + 2]
    if not args:
        sys.exit(__doc__)
    db = os.path.abspath(args[0])
    out = args[1] if len(args) > 1 else os.path.join(os.path.dirname(__file__), "..", "assets", "flashpoint", "catalog.json")
    con = sqlite3.connect("file:" + db + "?immutable=1", uri=True)
    games = []
    for collection, where in COLLECTIONS.items():
        rows = con.execute(
            "SELECT g.id, g.title, g.developer, g.publisher, g.series, g.releaseDate, g.language, g.originalDescription,"
            " g.status, g.tagsStr, g.notes, g.alternateTitles, g.playMode, d.launchCommand, d.dateAdded, d.size, d.sha256,"
            " g.platformName"
            " FROM game g JOIN game_data d ON d.id = g.activeDataId"
            " WHERE g.library = 'arcade' AND g.platformName IN ('" + "','".join(PLATFORMS) + "') AND g.broken = 0 AND g.extreme = 0"
            " AND (d.launchCommand LIKE 'http%' OR d.launchCommand LIKE '\"http%') AND " + where + " ORDER BY g.orderTitle, g.title").fetchall()
        for (gid, title, dev, pub, series, date, lang, desc, status, tags, notes, alt, mode, launch, added, size, sha, plat) in rows:
            e = {"id": gid, "title": title.strip(), "collection": collection, "url": launch.strip(),
                 "zip": epoch_ms(added), "size": size, "sha256": sha.lower()}
            if plat != "Flash":
                e["platform"] = plat   # the app opens Shockwave (Director) movies in DirPlayer
            for k, v in (("developer", dev), ("publisher", pub), ("series", series), ("date", date),
                         ("language", lang), ("description", desc), ("status", status), ("tags", tags),
                         ("notes", notes), ("alternateTitles", alt), ("playMode", mode)):
                v = (v or "").strip()
                if v:
                    e[k] = v
            games.append(e)
    stats = None
    if updates:
        excluded = {r[0] for r in con.execute("SELECT id FROM game WHERE broken = 1 OR extreme = 1")}
        by_id = {e["id"]: e for e in games}
        stats = apply_updates(by_id, updates, excluded)
        games = sorted(by_id.values(), key=lambda e: (e["title"].lower(), e["id"]))
    games = [e for e in games if e["id"] not in skip]
    franchises = franchise_names(con, updates)
    for e in games:
        fr = [t for t in (e.get("tags") or "").split("; ") if t.strip().lower() in franchises]
        if fr:
            e["franchises"] = "; ".join(fr)   # shown as tags; the search also matches the other names below
            other = [n for t in fr for n in franchises[t.strip().lower()][1] if n.lower() not in {x.lower() for x in fr}]
            if other:
                e["franchiseAliases"] = "; ".join(dict.fromkeys(other))
    db_date = datetime.fromtimestamp(os.path.getmtime(db), timezone.utc).strftime("%Y-%m-%d")
    data = {"source": "Flashpoint Archive (flashpointarchive.org)", "database": os.path.basename(db),
            "built": datetime.now(timezone.utc).strftime("%Y-%m-%d"), "databaseFileDate": db_date,
            "download": "https://download.flashpointarchive.org/gib-roms/Games/{id}-{zip}.zip", "games": games}
    if updates:
        data["updates"] = "FPFSS API changes applied (" + datetime.now(timezone.utc).strftime("%Y-%m-%d") + ")"
    os.makedirs(os.path.dirname(os.path.abspath(out)), exist_ok=True)
    with open(out, "w", encoding="utf-8") as f:
        json.dump(data, f, ensure_ascii=False, separators=(",", ":"))
    print(json.dumps({"games": len(games), "withFranchise": sum(1 for e in games if "franchises" in e), "bytes": os.path.getsize(out), "out": os.path.abspath(out), "updates": stats}))


if __name__ == "__main__":
    main()
