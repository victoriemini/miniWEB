#!/usr/bin/env python3
"""Glyph outlines of an embedded font (DefineFont2/3) as flat drawing commands, to draw a label at run time in the
game's own font (e.g. the gamepad button on the key art of the instructions).

glyphs.py file.swf font_id chars [cap_char=X]  -> JSON on stdout: {"cap": cap height in font units,
  "glyphs": {char: {"adv": advance / cap, "d": [op, x, y, ...]}}}

Coordinates are divided by the cap height (the height of cap_char), with the baseline at y = 0 and y going down
(Flash), so a label drawn with unit u = the cap height of the text it replaces has the same letter size. Ops: 0 moveTo,
1 lineTo; curves are flattened into lines (3 steps). A glyph is one even-odd filled path (as the font draws it).
"""
import json
import struct
import sys

sys.path.insert(0, __file__.rsplit('/', 1)[0])
import swf  # noqa: E402

STEPS = 3   # lines per curve


class Bits:
    def __init__(s, b, o): s.b = b; s.p = o * 8
    def u(s, n):
        v = 0
        for _ in range(n): v = (v << 1) | ((s.b[s.p >> 3] >> (7 - (s.p & 7))) & 1); s.p += 1
        return v
    def s(s_, n):
        v = s_.u(n); return v - (1 << n) if n and v >> (n - 1) else v


def shape_paths(b, o):
    """Glyph SHAPE (no styles) -> list of subpaths [(x, y), ...] in font units (curves flattened)."""
    r = Bits(b, o); nf = r.u(4); nl = r.u(4)
    x = y = 0; paths = []; cur = None
    while True:
        if r.u(1) == 0:
            flags = r.u(5)
            if flags == 0: break
            if flags & 1:
                n = r.u(5); x = r.s(n); y = r.s(n); cur = [(x, y)]; paths.append(cur)
            if flags & 2: r.u(nf)
            if flags & 4: r.u(nf)
            if flags & 8: r.u(nl)
        else:
            if cur is None: cur = [(x, y)]; paths.append(cur)
            if r.u(1):   # straight
                n = r.u(4) + 2
                if r.u(1): x += r.s(n); y += r.s(n)
                elif r.u(1): y += r.s(n)
                else: x += r.s(n)
                cur.append((x, y))
            else:
                n = r.u(4) + 2
                cx = x + r.s(n); cy = y + r.s(n); ax = cx + r.s(n); ay = cy + r.s(n)
                for i in range(1, STEPS + 1):
                    t = i / STEPS
                    cur.append(((1 - t) ** 2 * x + 2 * (1 - t) * t * cx + t * t * ax,
                                (1 - t) ** 2 * y + 2 * (1 - t) * t * cy + t * t * ay))
                x, y = ax, ay
    return paths


def font(body):
    fid, fl = struct.unpack_from('<HB', body); nl = body[4]; o = 5 + nl
    ng = struct.unpack_from('<H', body, o)[0]; o += 2
    wo = fl & 0x08; wc = fl & 0x04
    offs = [struct.unpack_from('<I' if wo else '<H', body, o + i * (4 if wo else 2))[0] for i in range(ng + 1)]
    code_at = o + offs[ng]
    codes = [struct.unpack_from('<H' if wc else '<B', body, code_at + i * (2 if wc else 1))[0] for i in range(ng)]
    a = code_at + ng * (2 if wc else 1) + 6
    adv = [struct.unpack_from('<h', body, a + 2 * i)[0] for i in range(ng)] if fl & 0x80 else [0] * ng
    return {chr(c): (shape_paths(body, o + offs[i]), adv[i]) for i, c in enumerate(codes)}


def main():
    path, fid, chars = sys.argv[1], int(sys.argv[2]), sys.argv[3]
    capc = sys.argv[4] if len(sys.argv) > 4 else 'X'
    d = swf.load(path); hd, o = swf.header(d)
    f = None
    for code, body in swf.tags(d, o):
        if code in (48, 75) and struct.unpack_from('<H', body)[0] == fid: f = font(body)
    if f is None: raise SystemExit('font %d not found' % fid)
    ys = [p[1] for sp in f[capc][0] for p in sp]
    cap = max(ys) - min(ys)
    out = {}
    for ch in chars:
        if ch not in f: print('missing glyph %r' % ch, file=sys.stderr); continue
        paths, adv = f[ch]
        dd = []
        for sp in paths:
            for i, (x, y) in enumerate(sp):
                dd += [0 if i == 0 else 1, round(x / cap, 2), round(y / cap, 2)]
        out[ch] = {'adv': round(adv / cap, 2), 'd': dd}
    json.dump({'cap': cap, 'glyphs': out}, sys.stdout, separators=(',', ':'))


if __name__ == '__main__':
    main()
