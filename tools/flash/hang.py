#!/usr/bin/env python3
"""Display-list edits for responsive screens, driven by a JSON spec (see fight-o-sphere.hang.json):

- "cover": characters (e.g. the translucent black 600x400 rectangle behind a menu) that get scaled up wherever they are
  placed, so they cover any stage size;
- "hang": characters (chains and the title plate) that get the instance name "mwHang_<original y>" wherever they are
  placed, except inside the sprites listed in "hangSkip";
- "titles": sprites holding a title text that sits on the plate; the text inside gets the name "mwHang_<y>", unless it
  already has a name the game looks up ("txtTitle"), which the hook handles by name.

At runtime a hook (GUIContainer.added in the hooks file) moves every object named mwHang_<y> to y + the extra height
above the 600x400 frame, so the plate hangs from the top edge on taller screens.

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


def raw_tags(d, o):
    while o < len(d):
        cl = struct.unpack_from('<H', d, o)[0]; c, l, h = cl >> 6, cl & 0x3f, 2
        if l == 0x3f: l = struct.unpack_from('<I', d, o + 2)[0]; h = 6
        yield c, d[o + h:o + h + l], d[o:o + h + l]
        o += h + l
        if c == 0: break


def hang_name(y_twips):
    v = y_twips / 20
    return 'mwHang_' + (('%d' % v) if v == int(v) else ('%g' % v))


def main(src, dst, spec_path):
    spec = json.load(open(spec_path))
    cover = {int(k): v for k, v in spec.get('cover', {}).items()}
    hang = set(spec.get('hang', [])); skip = set(spec.get('hangSkip', [])); titles = set(spec.get('titles', []))
    d = swf.load(src); hd, o = swf.header(d)
    tags = list(raw_tags(d, o))
    out = bytearray(d[:o]); log = []
    for code, body, rawtag in tags:
        if code != 39:
            out += rawtag; continue
        cid, fc = struct.unpack_from('<HH', body)
        new_inner = []; changed = False
        for c, b in inner_tags(body):
            if c in (26, 70):
                pl = Place(c, b)
                if pl.char in cover and pl.matrix is not None:
                    k, tx, ty = cover[pl.char]
                    pl.matrix = dict(pl.matrix, sx=pl.matrix['sx'] * k, sy=pl.matrix['sy'] * k,
                                     tx=pl.matrix['tx'] + tx * 20, ty=pl.matrix['ty'] + ty * 20)
                    log.append('#%d: cover #%d x%g' % (cid, pl.char, k)); c, b = pl.encode()
                elif pl.char in hang and cid not in skip and pl.name is None and pl.matrix is not None:
                    pl.name = hang_name(pl.matrix['ty']); log.append('#%d: #%d -> %s' % (cid, pl.char, pl.name)); c, b = pl.encode()
                elif cid in titles and pl.char is not None:
                    # the title text keeps its own name when it has one (the game looks it up, e.g. "txtTitle";
                    # the hook knows those names); otherwise it is named mwHang_<y>
                    if pl.name is None and pl.matrix is not None:
                        pl.name = hang_name(pl.matrix['ty']); log.append('#%d: title #%d -> %s' % (cid, pl.char, pl.name)); c, b = pl.encode()
                    else:
                        log.append('#%d: title #%d keeps its name %s' % (cid, pl.char, pl.name))
            if (c, b) not in inner_tags(body): changed = True
            new_inner.append((c, b))
        if not changed:
            out += rawtag; continue
        nb = struct.pack('<HH', cid, fc) + b''.join(tag(c, b) for c, b in new_inner)
        out += tag(39, nb)
    out[4:8] = struct.pack('<I', len(out))
    open(dst, 'wb').write(b'CWS' + bytes(out[3:8]) + zlib.compress(bytes(out[8:]), 9))
    print('\n'.join(log)); print('%d edits' % len(log))


if __name__ == '__main__':
    main(*sys.argv[1:4])
