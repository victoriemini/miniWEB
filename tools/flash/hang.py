#!/usr/bin/env python3
"""Display-list edits for responsive screens, driven by a JSON spec (see fight-o-sphere.hang.json):

- "cover": characters (e.g. the translucent black 600x400 rectangle behind a menu) that get scaled up wherever they are
  placed, so they cover any stage size;
- "hang": characters (chains and the title plate) that get the instance name "mwHang_<original y>_<drop>" wherever they are
  placed, except inside the sprites listed in "hangSkip";
- "fill": sprite ids (comma-separated) -> {top, bottom, left, right} colours: a shape at depth 1 (behind the screen's
  background; the sprite's layers move one depth up if needed) fills everything outside the 600x400 frame with the
  colour of that edge;
- "hangLayers": sprite id -> original depths: those layers (e.g. a banner hanging under the plate) are named like
  the plates, so they keep their distance to the plate;
- "patch": sprite id -> [[depth, x0, y0, x1, y1, "rrggbb"]]: flat rectangles at free original depths, scaled like
  the "fit" layers, to plug holes in the art that a moved button used to cover;
- "fit": sprite id -> original depths: those layers (a screen's scenery, scale 1) are named mwFit_<x>_<y>; the hook
  scales them to cover the stage (characters and logos on other layers keep their size);
- "blur": sprite id -> {scale, blur, passes, layers, cache}: below the art (above the fill), a copy of the sprite's art
  (only the placements at the original depths in "layers", if given)
  scaled up around the frame centre and blurred, so the bands continue the picture;
- "shift": sprite id -> {chars, dy}: those placements are named mwHang_<y + dy>_<drop, default 0> (a board that hangs on its own chains);
- "drop": how far (px) the plates come down at 1:1 (none at 3:2 and wider, gradual in between);
- "titles": sprites holding a title text that sits on the plate; the text inside gets the name "mwHang_<y>_<drop>", unless it
  already has a name the game looks up ("txtTitle"), which the hook handles by name.

At runtime a hook (GUIContainer.added in the hooks file) moves every object named mwHang_<y>_<drop> to y + the extra
height above the 600x400 frame + drop * clamp((stageHeight - 400) / 200, 0, 1): on taller screens the plate hangs from
the top edge, coming down as the screen nears 1:1.

usage: hang.py in.swf out.swf spec.json
"""
import json, struct, sys, zlib

sys.path.insert(0, __file__.rsplit('/', 1)[0])
import swf


class BitReader:
    def __init__(s, b, o): s.b = b; s.p = o * 8
    def u(s, n):
        v = 0
        for _ in range(n):
            v = (v << 1) | ((s.b[s.p >> 3] >> (7 - (s.p & 7))) & 1); s.p += 1
        return v
    def s(s_, n):
        v = s_.u(n)
        return v - (1 << n) if n and v >> (n - 1) else v
    def byte(s): return (s.p + 7) >> 3


class BitWriter:
    def __init__(s): s.bits = []
    def u(s, v, n): s.bits += [(v >> (n - 1 - i)) & 1 for i in range(n)]
    def bytes(s):
        b = s.bits + [0] * (-len(s.bits) % 8)
        return bytes(int(''.join(map(str, b[i:i + 8])), 2) for i in range(0, len(b), 8))


def sbits(*vals):
    n = 1
    for v in vals:
        while not (-(1 << (n - 1)) <= v < (1 << (n - 1))): n += 1
    return n


def read_matrix(b, o):
    r = BitReader(b, o); m = {'sx': 1.0, 'sy': 1.0, 'r0': 0.0, 'r1': 0.0}
    if r.u(1): n = r.u(5); m['sx'] = r.s(n) / 65536; m['sy'] = r.s(n) / 65536
    if r.u(1): n = r.u(5); m['r0'] = r.s(n) / 65536; m['r1'] = r.s(n) / 65536
    n = r.u(5); m['tx'] = r.s(n); m['ty'] = r.s(n)
    return m, r.byte()


def write_matrix(m):
    w = BitWriter()
    if (m['sx'], m['sy']) != (1.0, 1.0):
        a, d = round(m['sx'] * 65536), round(m['sy'] * 65536); n = sbits(a, d)
        w.u(1, 1); w.u(n, 5); w.u(a & ((1 << n) - 1), n); w.u(d & ((1 << n) - 1), n)
    else:
        w.u(0, 1)
    if (m['r0'], m['r1']) != (0.0, 0.0):
        a, d = round(m['r0'] * 65536), round(m['r1'] * 65536); n = sbits(a, d)
        w.u(1, 1); w.u(n, 5); w.u(a & ((1 << n) - 1), n); w.u(d & ((1 << n) - 1), n)
    else:
        w.u(0, 1)
    tx, ty = m['tx'], m['ty']; n = sbits(tx, ty) if (tx or ty) else 0
    w.u(n, 5)
    if n: w.u(tx & ((1 << n) - 1), n); w.u(ty & ((1 << n) - 1), n)
    return w.bytes()


def skip_cxform(b, o):
    r = BitReader(b, o); add, mult, n = r.u(1), r.u(1), r.u(4)
    r.p += n * 4 * (add + mult)
    return r.byte()


def tag(code, body):
    return struct.pack('<H', (code << 6) | 0x3f) + struct.pack('<I', len(body)) + body if len(body) >= 0x3f or code in (39,) \
        else struct.pack('<H', (code << 6) | len(body)) + body


class Place:
    """PlaceObject2/3 with the fields we touch; everything after the name is kept as raw bytes."""
    def __init__(s, code, body):
        s.code = code; p = 0
        s.flags = body[0]; p = 1
        if code == 70: s.flags2 = body[1]; p = 2
        s.depth = struct.unpack_from('<H', body, p)[0]; p += 2
        s.cls = None
        if code == 70 and (s.flags2 & 8 or (s.flags2 & 16 and s.flags & 2)):
            e = body.index(b'\0', p); s.cls = body[p:e + 1]; p = e + 1
        s.char = None
        if s.flags & 2: s.char = struct.unpack_from('<H', body, p)[0]; p += 2
        s.matrix = None
        if s.flags & 4: s.matrix, p = read_matrix(body, p)
        s.cx = b''
        if s.flags & 8: e = skip_cxform(body, p); s.cx = body[p:e]; p = e
        s.ratio = b''
        if s.flags & 16: s.ratio = body[p:p + 2]; p += 2
        s.name = None
        if s.flags & 32: e = body.index(b'\0', p); s.name = body[p:e].decode('latin1'); p = e + 1
        s.rest = body[p:]

    def encode(s):
        fl = s.flags & ~(4 | 32)
        if s.matrix is not None: fl |= 4
        if s.name is not None: fl |= 32
        out = bytes([fl]) + (bytes([s.flags2]) if s.code == 70 else b'') + struct.pack('<H', s.depth)
        if s.cls: out += s.cls
        if s.char is not None: out += struct.pack('<H', s.char)
        if s.matrix is not None: out += write_matrix(s.matrix)
        out += s.cx + s.ratio
        if s.name is not None: out += s.name.encode('latin1') + b'\0'
        return s.code, out + s.rest


def inner_tags(body):
    p = 4; out = []
    while p < len(body):
        cl = struct.unpack_from('<H', body, p)[0]; c, l = cl >> 6, cl & 0x3f; p += 2
        if l == 0x3f: l = struct.unpack_from('<I', body, p)[0]; p += 4
        out.append((c, body[p:p + l])); p += l
    return out


def rect_shape(cid, rects):
    """DefineShape with one solid fill per rectangle: rects = [(x0, y0, x1, y1, 'rrggbb')] in pixels."""
    tw = lambda v: int(round(v * 20))
    xs = [tw(v) for r in rects for v in (r[0], r[2])]; ys = [tw(v) for r in rects for v in (r[1], r[3])]
    w = BitWriter(); n = sbits(min(xs), max(xs), min(ys), max(ys)); w.u(n, 5)
    for v in (min(xs), max(xs), min(ys), max(ys)): w.u(v & ((1 << n) - 1), n)
    out = struct.pack('<H', cid) + w.bytes()
    out += bytes([len(rects)]) + b''.join(b'\0' + bytes.fromhex(r[4]) for r in rects) + b'\0'
    fb = max(1, len(rects).bit_length())
    w = BitWriter(); w.u(fb, 4); w.u(0, 4)
    for i, r in enumerate(rects):
        x0, y0, x1, y1 = tw(r[0]), tw(r[1]), tw(r[2]), tw(r[3])
        mb = sbits(x0, y0)
        w.u(0, 1); w.u(0b00101, 5)            # style change: moveTo + fillStyle1
        w.u(mb, 5); w.u(x0 & ((1 << mb) - 1), mb); w.u(y0 & ((1 << mb) - 1), mb)
        w.u(i + 1, fb)
        for dx, dy in ((x1 - x0, 0), (0, y1 - y0), (x0 - x1, 0), (0, y0 - y1)):   # clockwise on screen
            total = dx or dy
            while total:   # an edge's delta has at most 17 bits (NumBits is 4 bits + 2): split long edges
                v = max(-30000, min(30000, total)); total -= v; nb = max(2, sbits(v))
                w.u(1, 1); w.u(1, 1); w.u(nb - 2, 4); w.u(0, 1); w.u(1 if dy else 0, 1); w.u(v & ((1 << nb) - 1), nb)
    w.u(0, 6)                                 # end of shape
    return tag(2, out + w.bytes())


def raw_tags(d, o):
    while o < len(d):
        cl = struct.unpack_from('<H', d, o)[0]; c, l, h = cl >> 6, cl & 0x3f, 2
        if l == 0x3f: l = struct.unpack_from('<I', d, o + 2)[0]; h = 6
        yield c, d[o + h:o + h + l], d[o:o + h + l]
        o += h + l
        if c == 0: break


def num(v):
    return ('%d' % v) if v == int(v) else ('%g' % v)


def hang_name(y_twips, drop):
    """mwHang_<y>_<drop>: the hook puts the object at y + the space above the frame + drop * (how close the stage is to 1:1)"""
    return 'mwHang_%s_%s' % (num(round(y_twips / 20, 2)), num(drop))


def main(src, dst, spec_path):
    spec = json.load(open(spec_path))
    cover = {int(k): v for k, v in spec.get('cover', {}).items()}
    fills = {}
    for ids, f in spec.get('fill', {}).items():
        for i in ids.split(','): fills[int(i)] = f
    shifts = {int(k): v for k, v in spec.get('shift', {}).items()}
    blurs = {int(k): v for k, v in spec.get('blur', {}).items()}
    fits = {int(k): set(v) for k, v in spec.get('fit', {}).items()}
    patches = {int(k): v for k, v in spec.get('patch', {}).items()}
    hangl = {int(k): set(v) for k, v in spec.get('hangLayers', {}).items()}
    drop = spec.get('drop', 0)
    hang = set(spec.get('hang', [])); skip = set(spec.get('hangSkip', [])); titles = set(spec.get('titles', []))
    d = swf.load(src); hd, o = swf.header(d)
    tags = list(raw_tags(d, o))
    out = bytearray(d[:o]); log = []
    next_id = 1 + max(struct.unpack_from('<H', b)[0] for c, b, r in tags if c in (2, 22, 32, 83, 39, 37, 11, 33, 6, 21, 35, 20, 36, 90, 34, 7, 46, 84, 10, 48, 75, 14, 87, 60))
    for code, body, rawtag in tags:
        if code != 39:
            out += rawtag; continue
        cid, fc = struct.unpack_from('<HH', body)
        new_inner = []; changed = False
        for c, b in inner_tags(body):
            if c in (26, 70):
                pl = Place(c, b)
                if cid in hangl and pl.depth in hangl[cid] and pl.char is not None and pl.name is None and pl.matrix is not None:
                    pl.name = hang_name(pl.matrix['ty'], drop); log.append('#%d: layer %d #%d -> %s' % (cid, pl.depth, pl.char, pl.name)); c, b = pl.encode()
                elif cid in fits and pl.depth in fits[cid] and pl.char is not None and pl.name is None and pl.matrix is not None:
                    pl.name = 'mwFit_%s_%s' % (num(pl.matrix['tx'] / 20), num(pl.matrix['ty'] / 20))
                    log.append('#%d: fit #%d -> %s' % (cid, pl.char, pl.name)); c, b = pl.encode()
                elif pl.char in cover and pl.matrix is not None:
                    k, tx, ty = cover[pl.char]
                    pl.matrix = dict(pl.matrix, sx=pl.matrix['sx'] * k, sy=pl.matrix['sy'] * k,
                                     tx=pl.matrix['tx'] + tx * 20, ty=pl.matrix['ty'] + ty * 20)
                    log.append('#%d: cover #%d x%g' % (cid, pl.char, k)); c, b = pl.encode()
                elif cid in shifts and pl.char in shifts[cid]['chars'] and pl.name is None and pl.matrix is not None:
                    pl.name = hang_name(pl.matrix['ty'] + shifts[cid]['dy'] * 20, shifts[cid].get('drop', 0)); log.append('#%d: #%d -> %s' % (cid, pl.char, pl.name)); c, b = pl.encode()
                elif pl.char in hang and cid not in skip and pl.name is None and pl.matrix is not None:
                    pl.name = hang_name(pl.matrix['ty'], drop); log.append('#%d: #%d -> %s' % (cid, pl.char, pl.name)); c, b = pl.encode()
                elif cid in titles and pl.char is not None:
                    # the title text keeps its own name when it has one (the game looks it up, e.g. "txtTitle";
                    # the hook knows those names); otherwise it is named mwHang_<y>
                    if pl.name is None and pl.matrix is not None:
                        pl.name = hang_name(pl.matrix['ty'], drop); log.append('#%d: title #%d -> %s' % (cid, pl.char, pl.name)); c, b = pl.encode()
                    else:
                        log.append('#%d: title #%d keeps its name %s' % (cid, pl.char, pl.name))
            if (c, b) not in inner_tags(body): changed = True
            new_inner.append((c, b))
        pre = b''
        under = []   # layers below the screen's art, bottom first: depth -> (tag code, body)
        if cid in fills:
            # flat colours behind the screen's background, out to any stage size
            f = fills[cid]; m = spec.get('fillOverlap', 20); B = 2000
            rects = [(-B, -B, 600 + B, m, f['top']), (-B, 400 - m, 600 + B, 400 + B, f['bottom']),
                     (-B, m, m, 400 - m, f['left']), (600 - m, m, 600 + B, 400 - m, f['right'])]
            sid = next_id; next_id += 1; pre += rect_shape(sid, rects)
            under.append(lambda d, sid=sid: (26, bytes([0x02]) + struct.pack('<HH', d, sid)))
            log.append('#%d: fill #%d %s' % (cid, sid, ' '.join(f[k] for k in ('top', 'bottom', 'left', 'right'))))
        if cid in blurs:
            # a copy of the screen's original art, scaled up around the frame's centre and blurred
            bl = blurs[cid]; k = bl.get('scale', 1.5); r = bl.get('blur', 24); n = bl.get('passes', 2)
            keep = bl.get('layers')   # original depths to copy (default: all)
            copy = [(c, b) for c, b in inner_tags(body) if keep is None or c not in (26, 70) or Place(c, b).depth in keep]
            sid = next_id; next_id += 1; pre += tag(39, struct.pack('<HH', sid, fc) + b''.join(tag(c, b) for c, b in copy))
            mx = write_matrix({'sx': k, 'sy': k, 'r0': 0.0, 'r1': 0.0, 'tx': round((300 - 300 * k) * 20), 'ty': round((200 - 200 * k) * 20)})
            fl = bytes([1, 1]) + struct.pack('<ii', round(r * 65536), round(r * 65536)) + bytes([n << 3])
            # PlaceObject3 with character, matrix, a blur filter and cacheAsBitmap
            cache = bl.get('cache', True)
            under.append(lambda d, sid=sid, mx=mx, fl=fl, cache=cache: (70, bytes([0x06, 0x05 if cache else 0x01]) + struct.pack('<HH', d, sid) + mx + fl + (bytes([1]) if cache else b'')))
            log.append('#%d: blurred copy #%d x%g blur %g' % (cid, sid, k, r))
        if under:
            N = len(under)
            if any(Place(c, b).depth <= N for c, b in new_inner if c in (26, 70)):
                # the bottom depths are taken: move every layer of this one-frame sprite N depths up
                assert fc == 1, cid
                moved = []
                for c, b in new_inner:
                    if c in (26, 70):
                        pl = Place(c, b); pl.depth += N; c, b = pl.encode()
                    elif c == 28:
                        b = struct.pack('<H', struct.unpack_from('<H', b)[0] + N) + b[2:]
                    moved.append((c, b))
                new_inner = moved
            new_inner[0:0] = [mk(d + 1) for d, mk in enumerate(under)]
            changed = True
        for dep, x0, y0, x1, y1, col in patches.get(cid, []):
            # a flat rectangle at a free (original) depth, named to scale with the screen's art: it plugs a hole in the
            # art that the original layout covered with a button
            dep += len(under) if any(Place(c, b).depth <= len(under) for c, b in inner_tags(body) if c in (26, 70)) else 0
            sid = next_id; next_id += 1; pre += rect_shape(sid, [(x0, y0, x1, y1, col)])
            at = next(i for i, (c, b) in enumerate(new_inner) if c == 1)
            new_inner.insert(at, (26, bytes([0x22]) + struct.pack('<HH', dep, sid) + b'mwFit_0_0\0'))
            log.append('#%d: patch #%d at depth %d %s' % (cid, sid, dep, col)); changed = True
        if not changed:
            out += rawtag; continue
        nb = struct.pack('<HH', cid, fc) + b''.join(tag(c, b) for c, b in new_inner)
        out += pre + tag(39, nb)
    out[4:8] = struct.pack('<I', len(out))
    open(dst, 'wb').write(b'CWS' + bytes(out[3:8]) + zlib.compress(bytes(out[8:]), 9))
    print('\n'.join(log)); print('%d edits' % len(log))


if __name__ == '__main__':
    main(*sys.argv[1:4])
