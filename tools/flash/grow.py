#!/usr/bin/env python3
"""Grows a full-frame background shape so it covers a bigger stage, without scaling its fills.

grow.py in.swf out.swf shape_id:x0,y0,x1,y1 [shape_id:...]

The shape's fill styles (solid colours, gradients with pad spread, repeating bitmap patterns) are kept byte for byte;
only the geometry changes: every vertex on the shape's bounding box edge moves out to the new box (pixels), and a vertex
on an edge with an interior coordinate (e.g. where a diagonal band meets the side) slides along its other edge, so the
diagonal continues. A dotted pattern stays the same size and keeps repeating, a gradient band keeps its slope.
Only straight edges are supported (full-frame backgrounds are rectangles and polygons).
"""
import struct
import sys
import zlib

sys.path.insert(0, __file__.rsplit('/', 1)[0])
import swf  # noqa: E402
import svg  # noqa: E402
from hang import BitWriter, sbits, tag, raw_tags  # noqa: E402


def grow_shape(code, body, box):
    ver = {2: 1, 22: 2, 32: 3, 83: 4}[code]
    if ver == 4: raise ValueError('DefineShape4 not supported')
    cid = struct.unpack_from('<H', body)[0]
    r = svg.Bits(body, 2); r.rect()
    doc = object.__new__(svg.Doc)
    doc.fillstyles(r, ver); doc.linestyles(r, ver)
    styles_end = r.align()
    # where the styles start: right after the bounds RECT
    r2 = svg.Bits(body, 2); r2.rect(); styles_start = r2.align()
    styles = body[styles_start:styles_end]
    nf, nl = r.u(4), r.u(4); nf0, nl0 = nf, nl
    paths = []; x = y = 0; f0 = f1 = ln = 0; cur = None
    while True:
        if r.u(1) == 0:
            fl = r.u(5)
            if fl == 0: break
            bits = (nf, nl)
            if fl & 1:
                mb = r.u(5); x, y = r.s_(mb), r.s_(mb)
            if fl & 2: f0 = r.u(nf)
            if fl & 4: f1 = r.u(nf)
            if fl & 8: ln = r.u(nl)
            new = None
            if fl & 16:   # new style arrays (byte aligned), kept as they are, then the new index sizes
                a = r.align(); doc.fillstyles(r, ver); doc.linestyles(r, ver); e = r.align()
                nf, nl = r.u(4), r.u(4); new = (body[a:e], nf, nl)
            cur = {'fl': fl | 1, 'bits': bits, 'f0': f0, 'f1': f1, 'ln': ln, 'new': new, 'pts': [(x, y)]}
            paths.append(cur)
        else:
            if r.u(1) == 0: raise ValueError('curved edge: not supported')
            nb = r.u(4) + 2
            if r.u(1): dx, dy = r.s_(nb), r.s_(nb)
            elif r.u(1): dx, dy = 0, r.s_(nb)
            else: dx, dy = r.s_(nb), 0
            x += dx; y += dy; cur['pts'].append((x, y))
    pts = [p for pa in paths for p in pa['pts']]
    bx0, bx1 = min(p[0] for p in pts), max(p[0] for p in pts)
    by0, by1 = min(p[1] for p in pts), max(p[1] for p in pts)
    X0, Y0, X1, Y1 = (int(round(v * 20)) for v in box)

    def moved(ps):
        out = []
        n = len(ps) - (1 if ps[0] == ps[-1] else 0)
        for i, (px, py) in enumerate(ps):
            onx = px in (bx0, bx1); ony = py in (by0, by1)
            nx = X0 if px == bx0 else X1 if px == bx1 else px
            ny = Y0 if py == by0 else Y1 if py == by1 else py
            if onx != ony:   # on one side only: slide along the neighbouring edge that leaves that side
                j = i % n
                for k in ((j - 1) % n, (j + 1) % n):
                    qx, qy = ps[k]
                    if onx and qx != px:   # extend the line (px,py)-(qx,qy) to the new x
                        ny = py + (qy - py) * (nx - px) / (qx - px); break
                    if ony and qy != py:   # ... or to the new y
                        nx = px + (qx - px) * (ny - py) / (qy - py); break
            out.append((int(round(nx)), int(round(ny))))
        return out

    w = BitWriter(); nb = sbits(X0, X1, Y0, Y1); w.u(nb, 5)
    for v in (X0, X1, Y0, Y1): w.u(v & ((1 << nb) - 1), nb)
    head = struct.pack('<H', cid) + w.bytes() + styles
    w = BitWriter(); w.u(nf0, 4); w.u(nl0, 4)
    for pa in paths:
        q = moved(pa['pts']); fl = pa['fl']; bf, bl = pa['bits']
        mb = sbits(*q[0])
        w.u(0, 1); w.u(fl, 5)   # the record's own flags, always with a moveTo (to the moved point)
        w.u(mb, 5); w.u(q[0][0] & ((1 << mb) - 1), mb); w.u(q[0][1] & ((1 << mb) - 1), mb)
        if fl & 2: w.u(pa['f0'], bf)
        if fl & 4: w.u(pa['f1'], bf)
        if fl & 8: w.u(pa['ln'], bl)
        if pa['new']:
            raw, nf2, nl2 = pa['new']
            w.u(0, -len(w.bits) % 8)
            for byte in raw: w.u(byte, 8)
            w.u(nf2, 4); w.u(nl2, 4)
        for (ax, ay), (bx, by) in zip(q, q[1:]):
            dx, dy = bx - ax, by - ay
            if not dx and not dy: continue
            nbits = max(2, sbits(dx, dy))
            if nbits > 17: raise ValueError('edge too long')
            w.u(1, 1); w.u(1, 1); w.u(nbits - 2, 4)
            if dx and dy:
                w.u(1, 1); w.u(dx & ((1 << nbits) - 1), nbits); w.u(dy & ((1 << nbits) - 1), nbits)
            else:
                w.u(0, 1); w.u(1 if dy else 0, 1); v = dy or dx; w.u(v & ((1 << nbits) - 1), nbits)
    w.u(0, 6)
    return head + w.bytes(), [moved(pa['pts']) for pa in paths]


def main(src, dst, *specs):
    want = {}
    for s in specs:
        i, box = s.split(':'); want[int(i)] = [float(v) for v in box.split(',')]
    d = swf.load(src); hd, o = swf.header(d)
    out = bytearray(d[:o])
    for code, body, rawtag in raw_tags(d, o):
        if code in (2, 22, 32) and struct.unpack_from('<H', body)[0] in want:
            cid = struct.unpack_from('<H', body)[0]
            nb, paths = grow_shape(code, body, want[cid])
            print('#%d -> %s: %s' % (cid, want[cid], [[(x / 20, y / 20) for x, y in p] for p in paths]))
            out += tag(code, nb)
        else:
            out += rawtag
    out[4:8] = struct.pack('<I', len(out))
    open(dst, 'wb').write(b'CWS' + bytes(out[3:8]) + zlib.compress(bytes(out[8:]), 9))


if __name__ == '__main__':
    main(*sys.argv[1:])
