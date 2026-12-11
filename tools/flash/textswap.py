#!/usr/bin/env python3
"""Replaces the string of static texts (DefineText / DefineText2) with another one drawn with the same embedded font,
centred on the original: e.g. the "SPACE" and "Z" drawn on keyboard keys become the gamepad's "A" and "X".

textswap.py in.swf out.swf <text id>=<new string> [<text id>=<new string> ...]

Only single-line texts with one style record (the usual key label). The font must be a DefineFont2/3 with a layout
(advances) and a glyph for every new character; the script stops if one is missing. Other tags are copied unchanged.
"""
import struct
import sys
import zlib

sys.path.insert(0, __file__.rsplit('/', 1)[0])
import swf  # noqa: E402
from hang import BitWriter, raw_tags, tag  # noqa: E402


class Bits:
    def __init__(s, b, o): s.b = b; s.p = o * 8
    def u(s, n):
        v = 0
        for _ in range(n): v = (v << 1) | ((s.b[s.p >> 3] >> (7 - (s.p & 7))) & 1); s.p += 1
        return v
    def s(s_, n):
        v = s_.u(n); return v - (1 << n) if n and v >> (n - 1) else v
    def align(s): s.p = (s.p + 7) & ~7; return s.p >> 3


def font_tables(body):
    """code -> (glyph index, advance) of a DefineFont2/3 body; and the font's EM size in its units."""
    fid, fl = struct.unpack_from('<HB', body); nl = body[4]; o = 5 + nl
    ng = struct.unpack_from('<H', body, o)[0]; o += 2
    wide_off = fl & 0x08; wide_code = fl & 0x04; layout = fl & 0x80
    offs = [struct.unpack_from('<I' if wide_off else '<H', body, o + i * (4 if wide_off else 2))[0] for i in range(ng + 1)]
    base = o
    code_at = base + offs[ng]
    codes = [struct.unpack_from('<H' if wide_code else '<B', body, code_at + i * (2 if wide_code else 1))[0] for i in range(ng)]
    if not layout: raise SystemExit('font %d has no layout (advances)' % fid)
    a = code_at + ng * (2 if wide_code else 1) + 6
    adv = [struct.unpack_from('<h', body, a + 2 * i)[0] for i in range(ng)]
    return {c: (i, adv[i]) for i, c in enumerate(codes)}


def swap_text(code, body, new, fonts):
    cid = struct.unpack_from('<H', body)[0]
    r = Bits(body, 2); nb = r.u(5); [r.s(nb) for _ in range(4)]; o = r.align()
    rect = body[2:o]
    r = Bits(body, o)   # matrix
    if r.u(1): n = r.u(5); r.s(n); r.s(n)
    if r.u(1): n = r.u(5); r.s(n); r.s(n)
    n = r.u(5); r.s(n); r.s(n); o2 = r.align()
    matrix = body[o:o2]
    gb, ab = body[o2], body[o2 + 1]; o = o2 + 2
    fl = body[o]; o += 1
    assert fl & 0x80, 'text %d: no style record' % cid
    fid = color = xo = yo = h = None
    if fl & 0x08: fid = struct.unpack_from('<H', body, o)[0]; o += 2
    if fl & 0x04: color = body[o:o + (4 if code == 33 else 3)]; o += 4 if code == 33 else 3
    if fl & 0x01: xo = struct.unpack_from('<h', body, o)[0]; o += 2
    if fl & 0x02: yo = struct.unpack_from('<h', body, o)[0]; o += 2
    if fl & 0x08: h = struct.unpack_from('<H', body, o)[0]; o += 2
    cnt = body[o]; o += 1
    r = Bits(body, o); old = [(r.u(gb), r.s(ab)) for _ in range(cnt)]; o = r.align()
    if body[o] != 0: raise SystemExit('text %d has more than one record' % cid)
    if fid not in fonts: raise SystemExit('text %d: font %d has no layout (advances)' % (cid, fid))
    table = fonts[fid]
    width = sum(a for _, a in old)
    glyphs = []
    for ch in new:
        if ord(ch) not in table: raise SystemExit('font %d has no glyph for %r' % (fid, ch))
        gi, adv = table[ord(ch)]
        glyphs.append((gi, round(adv * h / 1024 / 20)))   # DefineFont3 units: 20 x 1024 per em
    nw = sum(a for _, a in glyphs)
    xo = (xo or 0) + (width - nw) // 2
    gbits = max(gb, max(g.bit_length() for g, _ in glyphs))
    abits = max(ab, max((abs(a).bit_length() + 1) for _, a in glyphs))
    out = bytearray(struct.pack('<H', cid)) + rect + matrix + bytes([gbits, abits])
    out += bytes([0x80 | 0x08 | (0x04 if color else 0) | 0x01 | (0x02 if yo is not None else 0)])
    out += struct.pack('<H', fid)
    if color: out += color
    out += struct.pack('<h', xo)
    if yo is not None: out += struct.pack('<h', yo)
    out += struct.pack('<H', h) + bytes([len(glyphs)])
    w = BitWriter()
    for g, a in glyphs: w.u(g, gbits); w.u(a & ((1 << abits) - 1), abits)
    out += w.bytes() + b'\0'
    return bytes(out)


def main():
    src, dst = sys.argv[1:3]
    want = {int(k): v for k, v in (a.split('=', 1) for a in sys.argv[3:])}
    d = swf.load(src); hd, o = swf.header(d)
    fonts = {}
    for code, body in swf.tags(d, o):
        if code in (48, 75):
            try: fonts[struct.unpack_from('<H', body)[0]] = font_tables(body)
            except SystemExit: pass   # no layout: only a problem if a swapped text uses it (KeyError below)
    out = bytearray(d[:o]); done = []
    for code, body, rawtag in raw_tags(d, o):
        if code in (11, 33) and len(body) >= 2 and struct.unpack_from('<H', body)[0] in want:
            cid = struct.unpack_from('<H', body)[0]
            out += tag(code, swap_text(code, body, want[cid], fonts)); done.append(cid)
        else:
            out += rawtag   # byte for byte, so the .swfpatch holds only the changed texts
    missing = set(want) - set(done)
    if missing: raise SystemExit('texts not found: %s' % sorted(missing))
    out[4:8] = struct.pack('<I', len(out))
    open(dst, 'wb').write(b'CWS' + bytes(out[3:8]) + zlib.compress(bytes(out[8:]), 9))
    print('ok', dst, 'texts', done)


if __name__ == '__main__':
    main()
