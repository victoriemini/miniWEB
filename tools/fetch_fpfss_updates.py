#!/usr/bin/env python3
"""Downloads the Flashpoint metadata changes made after a date, from the FPFSS API (what the Flashpoint launcher syncs).

Usage: fetch_fpfss_updates.py <after YYYY-MM-DD> <out dir>

Saves page-NNNN.json (2500 games each, ordered by id, with their game_data and add_apps) and tags.json (every tag
with its category and aliases; build_flashpoint_catalog.py reads the "copyright" ones as franchises). Resumable: pages
already saved are skipped. Waits between pages to go easy on the servers (kept up by donations).
"""
import json
import os
import ssl
import sys
import time
import urllib.request

API = "https://fpfss.flashpointarchive.org/api/games?broad=true&after={after}&afterId={after_id}"
TAGS = "https://fpfss.flashpointarchive.org/api/tags?after=1970-01-01"
UA = "miniWEB-catalog/1.0 (+https://github.com/victoriemini/miniWEB)"


def ssl_context():
    """Default CAs; python.org builds on macOS may have none, so fall back to certifi or the system bundle."""
    try:
        import certifi
        return ssl.create_default_context(cafile=certifi.where())
    except ImportError:
        pass
    if os.path.exists("/etc/ssl/cert.pem"):
        return ssl.create_default_context(cafile="/etc/ssl/cert.pem")
    return ssl.create_default_context()


def main():
    global CTX
    CTX = ssl_context()
    after, out = sys.argv[1], sys.argv[2]
    os.makedirs(out, exist_ok=True)
    after_id, page = "", 1
    while True:
        path = os.path.join(out, "page-%04d.json" % page)
        if not os.path.exists(path):
            req = urllib.request.Request(API.format(after=after, after_id=after_id), headers={"User-Agent": UA})
            with urllib.request.urlopen(req, timeout=180, context=CTX) as r:
                body = r.read()
            json.loads(body)
            with open(path + ".part", "wb") as f:
                f.write(body)
            os.replace(path + ".part", path)
            time.sleep(2)
        with open(path, encoding="utf-8") as f:
            games = json.load(f)["games"]
        print(json.dumps({"page": page, "games": len(games)}), flush=True)
        if len(games) < 2500:
            break
        after_id = games[-1]["id"]
        page += 1
    path = os.path.join(out, "tags.json")
    req = urllib.request.Request(TAGS, headers={"User-Agent": UA})
    with urllib.request.urlopen(req, timeout=180, context=CTX) as r:
        body = r.read()
    print(json.dumps({"tags": len(json.loads(body)["tags"])}), flush=True)
    with open(path + ".part", "wb") as f:
        f.write(body)
    os.replace(path + ".part", path)


if __name__ == "__main__":
    main()
