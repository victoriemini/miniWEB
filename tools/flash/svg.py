"""Exports a symbol of a SWF as SVG (vector shapes, gradients, embedded bitmaps, approximate filters).

svg.py in.swf out.svg sprite_id [drop_depths | keep:depths] [pad_px]
  - draws the first frame of the sprite (or a shape); layers can be left out or kept as in isolate.py;
  - shapes: solid, linear/radial/focal gradients, bitmap fills (PNG/JPEG embedded), strokes;
  - placements: matrices, colour transforms; clip layers (masks) become SVG clip paths;
  - filters (glow, drop shadow, blur, colour matrix) are approximated with SVG filters; bevels are skipped.
The PNG from isolate.py + Ruffle is the faithful render; this file is for editing and scaling.
"""
import sys, zlib, struct, base64, math
sys.path.insert(0, __file__.rsplit('/', 1)[0])
import hang

SHAPES = (2, 22, 32, 83)
BITMAPS = (6, 21, 35, 90, 20, 36)


class Bits:
    def __init__(s, b, p=0): s.b = b; s.p = p * 8
    def u(s, n):
        v = 0
        for _ in range(n):
            v = (v << 1) | ((s.b[s.p >> 3] >> (7 - (s.p & 7))) & 1); s.p += 1
        return v
    def s_(s, n):
        if n == 0: return 0
        v = s.u(n)
        return v - (1 << n) if v & (1 << (n - 1)) else v
    def align(s): s.p = (s.p + 7) & ~7; return s.p >> 3
    def ui8(s): s.align(); v = s.b[s.p >> 3]; s.p += 8; return v
    def ui16(s): s.align(); v = struct.unpack_from('<H', s.b, s.p >> 3)[0]; s.p += 16; return v
    def si16(s): s.align(); v = struct.unpack_from('<h', s.b, s.p >> 3)[0]; s.p += 16; return v
    def fixed(s): s.align(); v = struct.unpack_from('<i', s.b, s.p >> 3)[0] / 65536; s.p += 32; return v
    def f32(s): s.align(); v = struct.unpack_from('<f', s.b, s.p >> 3)[0]; s.p += 32; return v
    def rgb(s): return (s.ui8(), s.ui8(), s.ui8(), 255)
    def rgba(s): return (s.ui8(), s.ui8(), s.ui8(), s.ui8())
    def rect(s):
        s.align(); n = s.u(5); return [s.s_(n) for _ in range(4)]
    def matrix(s):
        s.align(); m = [1.0, 0.0, 0.0, 1.0, 0, 0]
        if s.u(1): n = s.u(5); m[0] = s.s_(n) / 65536; m[3] = s.s_(n) / 65536
        if s.u(1): n = s.u(5); m[1] = s.s_(n) / 65536; m[2] = s.s_(n) / 65536
        n = s.u(5); m[4] = s.s_(n); m[5] = s.s_(n)
        return m
    def cxform(s, alpha):
        s.align(); add, mult, n = s.u(1), s.u(1), s.u(4); k = 4 if alpha else 3
        mm = [s.s_(n) / 256 for _ in range(k)] if mult else [1.0] * k
        aa = [s.s_(n) for _ in range(k)] if add else [0] * k
        if not alpha: mm.append(1.0); aa.append(0)
        return mm, aa


def col(c):
    return '#%02x%02x%02x' % c[:3]


def mat(m):
    return 'matrix(%g %g %g %g %g %g)' % tuple(m)


def png_bytes(w, h, rows, alpha=True):
    def ch(t, d): return struct.pack('>I', len(d)) + t + d + struct.pack('>I', zlib.crc32(t + d) & 0xffffffff)
    raw = b''.join(b'\0' + r for r in rows)
    return (b'\x89PNG\r\n\x1a\n' + ch(b'IHDR', struct.pack('>IIBBBBB', w, h, 8, 6 if alpha else 0, 0, 0, 0))
            + ch(b'IDAT', zlib.compress(raw)) + ch(b'IEND', b''))


class Doc:
    def __init__(s, d, o):
        s.defs = {}; s.jpegtables = b''
        for c, b, r in hang.raw_tags(d, o):
            if c == 8: s.jpegtables = b
            elif c in SHAPES + BITMAPS + (39,): s.defs[struct.unpack_from('<H', b)[0]] = (c, b)
        s.out = []; s.defsvg = []; s.done = set(); s.uid = 0

    def nid(s, p):
        s.uid += 1; return '%s%d' % (p, s.uid)

    # ---------------------------------------------------------------- bitmaps
    def bitmap(s, bid):
        """id of an <image> definition (bitmap pixels, 1 bitmap pixel = 20 twips), or None."""
        key = 'bm%d' % bid
        if key in s.done: return key
        if bid not in s.defs: return None
        c, b = s.defs[bid]; href = None; w = h = None
        if c in (20, 36):
            fmt, w, h = struct.unpack_from('<BHH', b, 2)
            if fmt == 3:
                n = b[7] + 1; data = zlib.decompress(b[8:]); pal = 3 + (c == 36); stride = (w + 3) & ~3
                palette = [data[i * pal:(i + 1) * pal] for i in range(n)]; px = data[n * pal:]
                rows = []
                for y in range(h):
                    row = bytearray()
                    for x in range(w):
                        e = palette[px[y * stride + x]]
                        row += (e + b'\xff') if pal == 3 else (bytes(e[:3]) + bytes([e[3]]))
                    rows.append(bytes(row))
            elif fmt == 5:
                data = zlib.decompress(b[7:]); rows = []
                for y in range(h):
                    row = bytearray()
                    for x in range(w):
                        a, r, g, bb = data[(y * w + x) * 4:(y * w + x) * 4 + 4]
                        if c == 20: a = 255
                        if 0 < a < 255: r, g, bb = (min(255, v * 255 // a) for v in (r, g, bb))   # un-premultiply
                        row += bytes([r, g, bb, a])
                    rows.append(bytes(row))
            else:
                return None
            href = 'data:image/png;base64,' + base64.b64encode(png_bytes(w, h, rows)).decode()
        elif c in (6, 21, 35):
            if c == 35:
                n = struct.unpack_from('<I', b, 2)[0]; jpg = b[6:6 + n]; alpha = zlib.decompress(b[6 + n:])
            else:
                jpg = b[2:]; alpha = None
            if c == 6: jpg = s.jpegtables[:-2] + jpg[2:] if s.jpegtables else jpg
            if jpg[:4] == b'\xff\xd9\xff\xd8': jpg = jpg[4:]
            w, h = jpeg_size(jpg)
            href = 'data:image/jpeg;base64,' + base64.b64encode(jpg).decode()
            if alpha:
                mid = 'm' + key
                rows = [bytes(v for a in alpha[y * w:(y + 1) * w] for v in (a, a, a, 255)) for y in range(h)]
                mh = 'data:image/png;base64,' + base64.b64encode(png_bytes(w, h, rows)).decode()
                s.defsvg.append('<mask id="%s" maskUnits="userSpaceOnUse" x="0" y="0" width="%d" height="%d"><image width="%d" height="%d" href="%s"/></mask>' % (mid, w, h, w, h, mh))
                s.defsvg.append('<image id="%s" width="%d" height="%d" mask="url(#%s)" href="%s"/>' % (key, w, h, mid, href))
                s.done.add(key); return key
        else:
            return None
        s.defsvg.append('<image id="%s" width="%d" height="%d" href="%s"/>' % (key, w, h, href))
        s.done.add(key); return key

    # ---------------------------------------------------------------- shapes
    def fillstyles(s, r, ver):
        n = r.ui8()
        if n == 0xff and ver >= 2: n = r.ui16()
        return [s.fillstyle(r, ver) for _ in range(n)]

    def fillstyle(s, r, ver):
        t = r.ui8()
        if t == 0: return ('solid', r.rgba() if ver >= 3 else r.rgb())
        if t in (0x10, 0x12, 0x13):
            m = r.matrix(); r.align(); spread, interp, n = r.u(2), r.u(2), r.u(4)
            stops = [(r.ui8(), r.rgba() if ver >= 3 else r.rgb()) for _ in range(n)]
            focal = r.si16() / 256 if t == 0x13 else 0
            return ('linear' if t == 0x10 else 'radial', m, stops, spread, focal)
        if 0x40 <= t <= 0x43:
            bid = r.ui16(); m = r.matrix(); return ('bitmap', bid, m, t in (0x40, 0x42))
        raise ValueError('fill type %x' % t)

    def linestyles(s, r, ver):
        n = r.ui8()
        if n == 0xff and ver >= 2: n = r.ui16()
        out = []
        for _ in range(n):
            w = r.ui16()
            if ver == 4:
                r.align(); sc, jn, hf = r.u(2), r.u(2), r.u(1); r.u(3); r.u(5); r.u(1); ec = r.u(2)
                if jn == 2: r.ui16()
                fill = s.fillstyle(r, ver) if hf else ('solid', r.rgba())
                out.append((w, fill, ['round', 'bevel', 'miter'][jn], ['round', 'butt', 'square'][sc]))
            else:
                out.append((w, ('solid', r.rgba() if ver >= 3 else r.rgb()), 'round', 'round'))
        return out

    def paint(s, f, attr):
        """SVG paint for a fill style (adds gradient/pattern definitions)."""
        if f[0] == 'solid':
            c = f[1]; return '%s="%s"%s' % (attr, col(c), (' %s-opacity="%g"' % (attr, c[3] / 255)) if c[3] < 255 else '')
        if f[0] in ('linear', 'radial'):
            _, m, stops, spread, focal = f; gid = s.nid('g')
            st = ''.join('<stop offset="%g" stop-color="%s"%s/>' % (o / 255, col(c), (' stop-opacity="%g"' % (c[3] / 255)) if c[3] < 255 else '') for o, c in stops)
            sp = ['pad', 'reflect', 'repeat'][spread] if spread < 3 else 'pad'
            if f[0] == 'linear':
                s.defsvg.append('<linearGradient id="%s" gradientUnits="userSpaceOnUse" x1="-16384" y1="0" x2="16384" y2="0" spreadMethod="%s" gradientTransform="%s">%s</linearGradient>' % (gid, sp, mat(m), st))
            else:
                s.defsvg.append('<radialGradient id="%s" gradientUnits="userSpaceOnUse" cx="0" cy="0" r="16384" fx="%g" fy="0" spreadMethod="%s" gradientTransform="%s">%s</radialGradient>' % (gid, focal * 16384, sp, mat(m), st))
            return '%s="url(#%s)"' % (attr, gid)
        if f[0] == 'bitmap':
            _, bid, m, rep = f; img = s.bitmap(bid)
            if not img: return '%s="none"' % attr
            pid = s.nid('p')
            # the bitmap matrix maps bitmap pixels to twips
            s.defsvg.append('<pattern id="%s" patternUnits="userSpaceOnUse" width="%s" height="%s" patternTransform="%s"><use href="#%s"/></pattern>'
                            % (pid, _img_w(s, img), _img_h(s, img), mat(m), img))
            return '%s="url(#%s)"' % (attr, pid)
        return '%s="none"' % attr

    def shape(s, cid):
        key = 'sh%d' % cid
        if key in s.done: return key
        c, b = s.defs[cid]; ver = {2: 1, 22: 2, 32: 3, 83: 4}[c]
        r = Bits(b, 2); r.rect()
        if ver == 4: r.rect(); r.ui8()
        fills = s.fillstyles(r, ver); lines = s.linestyles(r, ver)
        r.align(); nf, nl = r.u(4), r.u(4)
        groups = []; edges = []; x = y = 0; f0 = f1 = ln = 0
        while True:
            if r.u(1) == 0:
                fl = r.u(5)
                if fl == 0: break
                if fl & 1: n = r.u(5); x, y = r.s_(n), r.s_(n)
                if fl & 2: f0 = r.u(nf)
                if fl & 4: f1 = r.u(nf)
                if fl & 8: ln = r.u(nl)
                if fl & 16:
                    groups.append((fills, lines, edges)); edges = []
                    fills = s.fillstyles(r, ver); lines = s.linestyles(r, ver); r.align(); nf, nl = r.u(4), r.u(4)
                    f0 = f1 = ln = 0
            else:
                if r.u(1):
                    n = r.u(4) + 2
                    if r.u(1): dx, dy = r.s_(n), r.s_(n)
                    elif r.u(1): dx, dy = 0, r.s_(n)
                    else: dx, dy = r.s_(n), 0
                    e = (x, y, None, x + dx, y + dy)
                else:
                    n = r.u(4) + 2; cx, cy, ax, ay = r.s_(n), r.s_(n), r.s_(n), r.s_(n)
                    e = (x, y, (x + cx, y + cy), x + cx + ax, y + cy + ay)
                edges.append((f0, f1, ln, e)); x, y = e[3], e[4]
        groups.append((fills, lines, edges))
        parts = []
        for fills, lines, edges in groups:
            for i, f in enumerate(fills, 1):
                de = []
                for a, bb, l, e in edges:
                    if bb == i: de.append(e)
                    if a == i: de.append((e[3], e[4], e[2], e[0], e[1]))
                if de: parts.append('<path %s fill-rule="evenodd" d="%s"/>' % (s.paint(f, 'fill'), chain(de)))
            for i, l in enumerate(lines, 1):
                le = [e for a, bb, ll, e in edges if ll == i]
                if not le: continue
                w, f, join, cap = l
                d = ''; px = py = None
                for e in le:
                    if (e[0], e[1]) != (px, py): d += 'M%d %d' % (e[0], e[1])
                    d += ('Q%d %d %d %d' % (e[2][0], e[2][1], e[3], e[4])) if e[2] else ('L%d %d' % (e[3], e[4]))
                    px, py = e[3], e[4]
                parts.append('<path fill="none" %s stroke-width="%d" stroke-linejoin="%s" stroke-linecap="%s" d="%s"/>' % (s.paint(f, 'stroke'), max(w, 20), join, cap, d))
        s.defsvg.append('<g id="%s">%s</g>' % (key, ''.join(parts))); s.done.add(key)
        return key

    # ---------------------------------------------------------------- sprites
    def place(s, code, b):
        r = Bits(b); f1 = r.ui8(); f2 = r.ui8() if code == 70 else 0
        p = {'depth': r.ui16()}
        if code == 70 and (f2 & 0x08 or (f2 & 0x10 and f1 & 0x02)):
            nm = b''
            while True:
                ch = r.ui8()
                if ch == 0: break
                nm += bytes([ch])
        if f1 & 0x02: p['char'] = r.ui16()
        if f1 & 0x04: p['m'] = r.matrix()
        if f1 & 0x08: p['cx'] = r.cxform(True)
        if f1 & 0x10: r.ui16()
        if f1 & 0x20:
            while r.ui8(): pass
        if f1 & 0x40: p['clip'] = r.ui16()
        if f2 & 0x01: p['filters'] = s.filters(r)
        if f2 & 0x02: p['blend'] = r.ui8()
        return p

    def filters(s, r):
        out = []
        for _ in range(r.ui8()):
            t = r.ui8()
            if t == 0:
                c = r.rgba(); bx, by = r.fixed(), r.fixed(); ang, dist = r.fixed(), r.fixed(); st = r.si16() / 256
                fl = r.ui8(); out.append(('shadow', c, bx, by, ang, dist, st, bool(fl & 0x80), bool(fl & 0x40)))
            elif t == 1:
                bx, by = r.fixed(), r.fixed(); r.ui8(); out.append(('blur', bx, by))
            elif t == 2:
                c = r.rgba(); bx, by = r.fixed(), r.fixed(); st = r.si16() / 256
                fl = r.ui8(); out.append(('glow', c, bx, by, st, bool(fl & 0x80), bool(fl & 0x40)))
            elif t == 3:
                r.rgba(); r.rgba(); [r.fixed() for _ in range(4)]; r.si16(); r.ui8()
            elif t in (4, 7):
                n = r.ui8(); [r.rgba() for _ in range(n)]; [r.ui8() for _ in range(n)]
                [r.fixed() for _ in range(4)]; r.si16(); r.ui8()
            elif t == 5:
                cx, cy = r.ui8(), r.ui8(); r.f32(); r.f32(); [r.f32() for _ in range(cx * cy)]; r.rgba(); r.ui8()
            elif t == 6:
                out.append(('matrix', [r.f32() for _ in range(20)]))
            else:
                break
        return out

    def filter_svg(s, fl, extra_cx=None):
        fid = s.nid('f'); prev = 'SourceGraphic'; body = []
        def sd(v): return max(0.1, v * 20 / 2.5)     # Flash box blur radius (px) -> gaussian deviation (twips)
        for i, f in enumerate(fl):
            res = 'r%d' % i
            if f[0] == 'matrix':
                m = f[1]; vals = []
                for row in range(4):
                    vals += m[row * 5:row * 5 + 4] + [m[row * 5 + 4] / 255]
                body.append('<feColorMatrix in="%s" type="matrix" values="%s" result="%s"/>' % (prev, ' '.join('%g' % v for v in vals), res))
            elif f[0] == 'blur':
                body.append('<feGaussianBlur in="%s" stdDeviation="%g %g" result="%s"/>' % (prev, sd(f[1]), sd(f[2]), res))
            elif f[0] in ('glow', 'shadow'):
                if f[0] == 'glow': _, c, bx, by, st, inner, knock = f; dx = dy = 0
                else:
                    _, c, bx, by, ang, dist, st, inner, knock = f; dx, dy = math.cos(ang) * dist * 20, math.sin(ang) * dist * 20
                if inner: continue
                body.append('<feGaussianBlur in="%s" stdDeviation="%g %g" result="%sb"/>' % (prev, sd(bx), sd(by), res))
                body.append('<feOffset in="%sb" dx="%g" dy="%g" result="%so"/>' % (res, dx, dy, res))
                body.append('<feComponentTransfer in="%so" result="%sa"><feFuncA type="linear" slope="%g"/></feComponentTransfer>' % (res, res, st))
                body.append('<feFlood flood-color="%s" flood-opacity="%g"/><feComposite in2="%sa" operator="in" result="%sc"/>' % (col(c), c[3] / 255, res, res))
                if knock: body.append('<feComposite in="%sc" in2="%s" operator="out" result="%s"/>' % (res, prev, res))
                else: body.append('<feMerge result="%s"><feMergeNode in="%sc"/><feMergeNode in="%s"/></feMerge>' % (res, res, prev))
            else:
                continue
            prev = res
        if not body: return None
        s.defsvg.append('<filter id="%s" filterUnits="userSpaceOnUse" x="-100000" y="-100000" width="200000" height="200000" color-interpolation-filters="sRGB">%s</filter>' % (fid, ''.join(body)))
        return fid

    def cx_attr(s, cx):
        mm, aa = cx
        if all(v == 1.0 for v in mm[:3]) and not any(aa):
            return (' opacity="%g"' % mm[3]) if mm[3] != 1.0 else ''
        fid = s.nid('c')
        vals = [mm[0], 0, 0, 0, aa[0] / 255, 0, mm[1], 0, 0, aa[1] / 255, 0, 0, mm[2], 0, aa[2] / 255, 0, 0, 0, mm[3], aa[3] / 255]
        s.defsvg.append('<filter id="%s" color-interpolation-filters="sRGB"><feColorMatrix type="matrix" values="%s"/></filter>' % (fid, ' '.join('%g' % v for v in vals)))
        return ' filter="url(#%s)"' % fid

    def char(s, cid, keep=None, drop=()):
        c, b = s.defs[cid]
        if c in SHAPES: return '<use href="#%s"/>' % s.shape(cid)
        if c != 39: return ''
        layers = {}
        for ic, ib in hang.inner_tags(b):
            if ic == 1: break
            if ic in (26, 70, 4):
                p = s.place(ic, ib) if ic != 4 else None
                if p is None: continue
                cur = layers.get(p['depth'], {})
                if 'char' in p: cur = {}
                cur.update(p); layers[p['depth']] = cur
            elif ic == 28:
                layers.pop(struct.unpack_from('<H', ib)[0], None)
        out = []; clips = []
        for dep in sorted(layers):
            p = layers[dep]
            if 'char' not in p or p['char'] not in s.defs: continue
            if keep is not None and dep not in keep: continue
            if dep in drop: continue
            inner = s.char(p['char'])
            g = '<g transform="%s"' % mat(p.get('m', [1, 0, 0, 1, 0, 0]))
            if 'cx' in p: g += s.cx_attr(p['cx'])
            if p.get('filters'):
                fid = s.filter_svg(p['filters'])
                if fid: g += ' filter="url(#%s)"' % fid
            g += '>%s</g>' % inner
            if 'clip' in p:
                # a mask layer: the layers above it, up to its clip depth, are drawn inside it
                kid = s.nid('k'); s.defsvg.append('<clipPath id="%s">%s</clipPath>' % (kid, g))
                clips.append((dep, p['clip'], kid)); continue
            out.append((dep, g))
        res = []
        for dep, g in out:
            for low, top, kid in clips:
                if low < dep <= top: g = '<g clip-path="url(#%s)">%s</g>' % (kid, g)
            res.append(g)
        return ''.join(res)


def _img_w(s, img):
    import re
    for d in s.defsvg:
        if d.startswith('<image id="%s"' % img): return re.search(r'width="(\d+)"', d).group(1)
    return '1e6'


def _img_h(s, img):
    import re
    for d in s.defsvg:
        if d.startswith('<image id="%s"' % img): return re.search(r'height="(\d+)"', d).group(1)
    return '1e6'


def jpeg_size(j):
    i = 2
    while i < len(j):
        if j[i] != 0xff: i += 1; continue
        m = j[i + 1]
        if m in (0xc0, 0xc1, 0xc2):
            h, w = struct.unpack_from('>HH', j, i + 5); return w, h
        if m in (0xd8, 0xd9) or 0xd0 <= m <= 0xd7: i += 2; continue
        i += 2 + struct.unpack_from('>H', j, i + 2)[0]
    return 1, 1


def chain(edges):
    """Joins directed edges into closed paths (SVG path data, twips)."""
    from collections import defaultdict
    starts = defaultdict(list)
    for i, e in enumerate(edges): starts[(e[0], e[1])].append(i)
    used = [False] * len(edges); d = []
    for i in range(len(edges)):
        if used[i]: continue
        e = edges[i]; used[i] = True; sx, sy = e[0], e[1]
        d.append('M%d %d' % (sx, sy))
        while True:
            d.append(('Q%d %d %d %d' % (e[2][0], e[2][1], e[3], e[4])) if e[2] else ('L%d %d' % (e[3], e[4])))
            if (e[3], e[4]) == (sx, sy): break
            nxt = [j for j in starts[(e[3], e[4])] if not used[j]]
            if not nxt: break
            used[nxt[0]] = True; e = edges[nxt[0]]
        d.append('Z')
    return ''.join(d)


def main(src, dst, sid, sel='', pad=0):
    import isolate
    sid = int(sid); pad = float(pad) * 20; keep = None; drop = set()
    if sel.startswith('keep:'): keep = {int(x) for x in sel[5:].split(',') if x}
    elif sel: drop = {int(x) for x in sel.split(',') if x}
    d = open(src, 'rb').read(); d = d[:8] + (zlib.decompress(d[8:]) if d[:1] == b'C' else d[8:])
    nb = d[8] >> 3; o = 8 + ((5 + 4 * nb + 7) // 8) + 4
    doc = Doc(d, o)
    body = doc.char(sid, keep, drop)
    # bounds of the kept layers
    defs = {}
    for c, b, r in hang.raw_tags(d, o):
        if c in isolate.DEFS: defs[struct.unpack_from('<H', b)[0]] = (c, b)
    if keep is not None or drop:
        c, b = defs[sid]
        inner = [(ic, ib) for ic, ib in hang.inner_tags(b) if ic not in (26, 70)
                 or ((hang.Place(ic, ib).depth in keep) if keep is not None else hang.Place(ic, ib).depth not in drop)]
        nid = max(defs) + 1; defs[nid] = (39, struct.pack('<H', nid) + b[2:4] + b''.join(hang.tag(ic, ib) for ic, ib in inner))
        x0, x1, y0, y1 = isolate.bounds(defs, nid)
    else:
        x0, x1, y0, y1 = isolate.bounds(defs, sid)
    x0 -= pad; y0 -= pad; x1 += pad; y1 += pad
    svg = ('<svg xmlns="http://www.w3.org/2000/svg" xmlns:xlink="http://www.w3.org/1999/xlink" viewBox="%g %g %g %g" width="%g" height="%g">'
           '<defs>%s</defs><g transform="scale(0.05)">%s</g></svg>') % (
        x0 / 20, y0 / 20, (x1 - x0) / 20, (y1 - y0) / 20, (x1 - x0) / 20, (y1 - y0) / 20, ''.join(doc.defsvg), body)
    open(dst, 'w').write(svg)
    print('%s: %dx%d px, %d KB' % (dst, (x1 - x0) / 20, (y1 - y0) / 20, len(svg) // 1024))


if __name__ == '__main__':
    main(*sys.argv[1:6])
