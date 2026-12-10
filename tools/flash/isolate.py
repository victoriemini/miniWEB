"""Makes a standalone SWF that shows one symbol of a game SWF by itself (for exporting art: logos, backgrounds).

isolate.py in.swf out.swf sprite_id [scale] [drop_depths | keep:depths] [pad_px]
  - keeps every definition tag of in.swf (shapes, bitmaps, sprites, fonts), drops the code (DoABC, SymbolClass) and
    the root timeline, and adds one frame that places the sprite at its bounds' top-left corner, scaled;
  - drop_depths (comma-separated) leaves out those layers of the sprite (e.g. a logo on top of a background);
    keep:depths keeps only those layers (their placement filters, like a glow, come along);
  - pad_px adds room around the bounds (filters such as glows reach past the shapes);
  - the stage is the sprite's size x scale; no background colour, so a transparent renderer gives an alpha PNG.
Bounds come from the shapes the sprite places directly or through nested sprites (first frame, matrices applied).
"""
import sys, zlib, struct
sys.path.insert(0, __file__.rsplit('/', 1)[0])
import hang

SHAPES = (2, 22, 32, 83)
DEFS = SHAPES + (6, 21, 35, 90, 20, 36, 8, 39, 10, 48, 75, 91, 73, 88, 11, 33, 37, 13, 62, 46, 84, 7, 34, 14, 18, 19, 45, 60, 61, 15)


def rect_of(b, p):
    r = hang.BitReader(b, p); n = r.u(5); v = [r.s(n) for _ in range(4)]
    return v, r.byte()


def bounds(defs, cid, m=None):
    """[xmin, xmax, ymin, ymax] in twips of character cid under matrix m (first frame only)."""
    m = m or {'sx': 1.0, 'sy': 1.0, 'r0': 0.0, 'r1': 0.0, 'tx': 0, 'ty': 0}
    code, body = defs[cid]
    if code in SHAPES:
        (x0, x1, y0, y1), _ = rect_of(body, 2)
        pts = [(x, y) for x in (x0, x1) for y in (y0, y1)]
    elif code == 39:
        pts = []
        for c, b in hang.inner_tags(body):
            if c == 1: break
            if c in (26, 70):
                pl = hang.Place(c, b)
                if pl.char is None or pl.char not in defs: continue
                bb = bounds(defs, pl.char, pl.matrix)
                if bb: pts += [(bb[0], bb[2]), (bb[1], bb[3])]
        if not pts: return None
        xs, ys = [p[0] for p in pts], [p[1] for p in pts]
        pts = [(x, y) for x in (min(xs), max(xs)) for y in (min(ys), max(ys))]
    else:
        return None
    tp = [(m['sx'] * x + m['r1'] * y + m['tx'], m['r0'] * x + m['sy'] * y + m['ty']) for x, y in pts]
    xs, ys = [p[0] for p in tp], [p[1] for p in tp]
    return [min(xs), max(xs), min(ys), max(ys)]


def main(src, dst, sid, scale=1.0, drop='', pad=0):
    sid = int(sid); scale = float(scale); pad = float(pad) * 20
    keepset = None
    if drop.startswith('keep:'): keepset = {int(x) for x in drop[5:].split(',') if x}; drop = ''
    drop = {int(x) for x in drop.split(',') if x}
    d = open(src, 'rb').read()
    d = d[:8] + (zlib.decompress(d[8:]) if d[:1] == b'C' else d[8:])
    nb = d[8] >> 3; o = 8 + ((5 + 4 * nb + 7) // 8) + 4
    tags = list(hang.raw_tags(d, o)); defs = {}
    for c, b, r in tags:
        if c in DEFS and c not in (8,): defs[struct.unpack_from('<H', b)[0]] = (c, b)
    out = bytearray(); new_id = max(defs) + 1
    for c, b, r in tags:
        if c == 69: out += hang.tag(69, struct.pack('<I', struct.unpack_from('<I', b)[0] & ~0x08)); continue  # FileAttributes without AS3
        if c in DEFS: out += r
    target = sid
    if drop or keepset:
        c, body = defs[sid]
        keep = [(ic, ib) for ic, ib in hang.inner_tags(body) if ic not in (26, 70)
                or (hang.Place(ic, ib).depth in keepset if keepset else hang.Place(ic, ib).depth not in drop)]
        nbody = body[2:4] + b''.join(hang.tag(ic, ib) for ic, ib in keep)
        out += hang.tag(39, struct.pack('<H', new_id) + nbody); defs[new_id] = (39, struct.pack('<H', new_id) + nbody)
        target = new_id
    x0, x1, y0, y1 = bounds(defs, target); x0 -= pad; y0 -= pad; x1 += pad; y1 += pad
    mx = hang.write_matrix({'sx': scale, 'sy': scale, 'r0': 0.0, 'r1': 0.0, 'tx': round(-x0 * scale), 'ty': round(-y0 * scale)})
    out += hang.tag(26, bytes([0x06]) + struct.pack('<HH', 1, target) + mx) + hang.tag(1, b'') + hang.tag(0, b'')
    W, H = round((x1 - x0) * scale), round((y1 - y0) * scale)
    w = hang.BitWriter(); n = hang.sbits(0, W, 0, H); w.u(n, 5)
    for v in (0, W, 0, H): w.u(v & ((1 << n) - 1), n)
    body = w.bytes() + struct.pack('<HH', 24 << 8, 1) + bytes(out)
    data = b'FWS' + bytes([d[3]]) + struct.pack('<I', 8 + len(body)) + body
    open(dst, 'wb').write(data)
    print('%s: #%d %dx%d px' % (dst, target, W // 20, H // 20))


if __name__ == '__main__':
    main(*sys.argv[1:7])
