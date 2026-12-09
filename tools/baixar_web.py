"""Baixa um jogo HTML5 publicado no navegador (ex.: itch.io) e gera um arquivo .web para o miniWEB.

Uso:
  python3 -I baixar_web.py <endereço do index.html ou da pasta> <pasta de destino> [--web ARQUIVO.web] [--referer URL]

- O endereço é o do iframe do jogo (no itch.io: https://html-classic.itch.zone/html/<número>/index.html,
  visto no código da página do jogo). Use para jogos que você tem o direito de jogar; não redistribua.
- Baixa o index.html, o que ele cita (src/href), os ícones do manifest e, se existir, os recursos
  listados no data.js (exports do GDevelop). Outros motores (Construct, Phaser, RPG Maker, Unity...)
  podem buscar arquivos que o script não enxerga: confira o jogo no miniWEB e baixe o que faltar.
- Prefira sempre o zip HTML5 oficial quando o autor oferece download: aí basta renomear .zip para .web.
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
ap.add_argument("destino")
ap.add_argument("--web", help="gera também este arquivo .web (zip com a pasta baixada)")
ap.add_argument("--referer", default="https://itch.io/")
a = ap.parse_args()

BASE = a.url if a.url.endswith("/") else a.url.rsplit("/", 1)[0] + "/"
DEST = os.path.abspath(a.destino)
ctx = ssl.create_default_context()
if not ctx.get_ca_certs() and os.path.exists("/etc/ssl/cert.pem"):
    ctx = ssl.create_default_context(cafile="/etc/ssl/cert.pem")


def get(rel):
    rel = urllib.parse.unquote(rel.split("?")[0].split("#")[0])
    p = os.path.normpath(os.path.join(DEST, rel))
    if not p.startswith(DEST + os.sep):
        raise ValueError("caminho fora da pasta: " + rel)
    if os.path.exists(p):
        return False
    req = urllib.request.Request(BASE + urllib.parse.quote(rel),
                                 headers={"User-Agent": "Mozilla/5.0", "Referer": a.referer})
    with urllib.request.urlopen(req, context=ctx, timeout=60) as r:
        data = r.read()
    os.makedirs(os.path.dirname(p), exist_ok=True)
    with open(p, "wb") as f:
        f.write(data)
    time.sleep(0.2)   # educado com o servidor
    return True


os.makedirs(DEST, exist_ok=True)
falhas, novos = [], 0
get("index.html")
html = open(os.path.join(DEST, "index.html"), encoding="utf-8", errors="replace").read()
refs = set(re.findall(r'(?:src|href)="([^":#]+)"', html))
manifesto = os.path.join(DEST, "manifest.webmanifest")
dados = os.path.join(DEST, "data.js")
for r in sorted(refs):
    try:
        novos += get(r)
    except Exception as e:
        falhas.append((r, str(e)))
if os.path.exists(manifesto):
    try:
        for ic in json.load(open(manifesto)).get("icons", []):
            try:
                novos += get(ic["src"])
            except Exception as e:
                falhas.append((ic["src"], str(e)))
    except ValueError:
        pass
recursos = set()
if os.path.exists(dados):
    texto = open(dados, encoding="utf-8", errors="replace").read()
    recursos = {r for r in re.findall(r'"file"\s*:\s*"([^"]+)"', texto)
                if r and not r.startswith(("http://", "https://", "data:"))}
    for r in sorted(recursos):
        try:
            novos += get(r)
        except Exception as e:
            falhas.append((r, str(e)))

if a.web:
    with zipfile.ZipFile(a.web, "w", zipfile.ZIP_DEFLATED) as z:
        for raiz, _, arquivos in os.walk(DEST):
            for n in arquivos:
                if n.startswith(".") or n == "LEIA-ME.txt":
                    continue
                p = os.path.join(raiz, n)
                z.write(p, os.path.relpath(p, DEST))

print(json.dumps({"novos": novos, "refs_html": len(refs), "recursos_data_js": len(recursos),
                  "falhas": falhas[:30], "n_falhas": len(falhas), "web": a.web}, ensure_ascii=False, indent=1))
