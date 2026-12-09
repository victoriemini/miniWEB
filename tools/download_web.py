"""Downloads an HTML5 game published for the browser (e.g. itch.io) and builds a .web file for miniWEB.

Usage:
  python3 -I download_web.py <url of index.html or its folder> <destination folder> [--web FILE.web] [--referer URL]

- The url is the game's iframe (on itch.io: https://html-classic.itch.zone/html/<number>/index.html,
  found in the game page source). Use it for games you have the right to play; do not redistribute.
- Downloads index.html, what it references (src/href), the manifest icons and, if present, the resources
  listed in data.js (GDevelop exports). Other engines (Construct, Phaser, RPG Maker, Unity...) may fetch
  files the script cannot see: check the game in miniWEB and download what is missing.
- Always prefer the official HTML5 zip when the author offers a download: then just rename .zip to .web.
"""
import argparse
import json
import os
import re
import ssl
import time
import urllib.parse
import urllib.request
import zipfile

ap = argparse.ArgumentParser(description=__doc__.split("\n")[0])
ap.add_argument("url")
ap.add_argument("dest")
ap.add_argument("--web", help="also build this .web file (zip of the downloaded folder)")
ap.add_argument("--referer", default="https://itch.io/")
a = ap.parse_args()

BASE = a.url if a.url.endswith("/") else a.url.rsplit("/", 1)[0] + "/"
DEST = os.path.abspath(a.dest)
ctx = ssl.create_default_context()
if not ctx.get_ca_certs() and os.path.exists("/etc/ssl/cert.pem"):
    ctx = ssl.create_default_context(cafile="/etc/ssl/cert.pem")


def get(rel):
    rel = urllib.parse.unquote(rel.split("?")[0].split("#")[0])
    p = os.path.normpath(os.path.join(DEST, rel))
    if not p.startswith(DEST + os.sep):
        raise ValueError("path outside the folder: " + rel)
    if os.path.exists(p):
        return False
    req = urllib.request.Request(BASE + urllib.parse.quote(rel),
                                 headers={"User-Agent": "Mozilla/5.0", "Referer": a.referer})
    with urllib.request.urlopen(req, context=ctx, timeout=60) as r:
        data = r.read()
    os.makedirs(os.path.dirname(p), exist_ok=True)
    with open(p, "wb") as f:
        f.write(data)
    time.sleep(0.2)   # be polite to the server
    return True


os.makedirs(DEST, exist_ok=True)
failures, new_files = [], 0
get("index.html")
html = open(os.path.join(DEST, "index.html"), encoding="utf-8", errors="replace").read()
refs = set(re.findall(r'(?:src|href)="([^":#]+)"', html))
manifest = os.path.join(DEST, "manifest.webmanifest")
data_js = os.path.join(DEST, "data.js")
for r in sorted(refs):
    try:
        new_files += get(r)
    except Exception as e:
        failures.append((r, str(e)))
if os.path.exists(manifest):
    try:
        for ic in json.load(open(manifest)).get("icons", []):
            try:
                new_files += get(ic["src"])
            except Exception as e:
                failures.append((ic["src"], str(e)))
    except ValueError:
        pass
resources = set()
if os.path.exists(data_js):
    text = open(data_js, encoding="utf-8", errors="replace").read()
    resources = {r for r in re.findall(r'"file"\s*:\s*"([^"]+)"', text)
                if r and not r.startswith(("http://", "https://", "data:"))}
    for r in sorted(resources):
        try:
            new_files += get(r)
        except Exception as e:
            failures.append((r, str(e)))

if a.web:
    with zipfile.ZipFile(a.web, "w", zipfile.ZIP_DEFLATED) as z:
        for root, _, files in os.walk(DEST):
            for n in files:
                if n.startswith(".") or n in ("LEIA-ME.txt", "README.txt"):
                    continue
                p = os.path.join(root, n)
                z.write(p, os.path.relpath(p, DEST))

print(json.dumps({"new_files": new_files, "refs_html": len(refs), "data_js_resources": len(resources),
                  "failures": failures[:30], "n_failures": len(failures), "web": a.web}, ensure_ascii=False, indent=1))
