"""Rewrites DefineSprite #258 (long spacebar key) of main.swf into a square key like the arrow keys: a copy of the arrow
key shape (#245) with the arrow painted in the key's face colour; and the key's label (EditText #264, "SPACEBAR" in
the original, now the remapped button, e.g. "A") in the bold font, as tall as the arrows and in their yellow.
usage: keysprite.py main.swf out.swf"""
import struct, sys, zlib

def bits(fields):
    s = ''.join(format(v & ((1 << n) - 1), '0%db' % n) for v, n in fields)
    s += '0' * (-len(s) % 8)
    return bytes(int(s[i:i + 8], 2) for i in range(0, len(s), 8))

def nb_signed(vals):
    return max(max(abs(v).bit_length() + 1 for v in vals), 1)

def matrix(sx=None, sy=None, tx=0, ty=0):
    f = []
    if sx is not None:
        a, d = int(round(sx * 65536)), int(round(sy * 65536)); n = nb_signed([a, d])
        f += [(1, 1), (n, 5), (a, n), (d, n)]
    else:
        f += [(0, 1)]
    f += [(0, 1)]
    x, y = int(round(tx * 20)), int(round(ty * 20)); n = nb_signed([x, y])
    f += [(n, 5), (x, n), (y, n)]
    return bits(f)

def place(depth, cid, m):
    body = bytes([0x06]) + struct.pack('<HH', depth, cid) + m
    return struct.pack('<H', (26 << 6) | 0x3f) + struct.pack('<I', len(body)) + body

def rect(x0, x1, y0, y1):
    v = [int(round(t * 20)) for t in (x0, x1, y0, y1)]; n = nb_signed(v)
    return bits([(n, 5)] + [(t, n) for t in v])

ARROW, FACE = bytes.fromhex('f1c013ff'), bytes.fromhex('bf5400ff')
LABEL_SIZE, LABEL_DY = 26, -6.5   # label font size (px) and its shift up, to centre it on the square key

def label(b):
    """EditText #264 with font #24 (the bold "Big Bimbo NC"), LABEL_SIZE px, a taller box moved up by LABEL_DY."""
    nb = b[2] >> 3; p = 2 + (5 + 4 * nb + 7) // 8
    f1, f2 = b[p], b[p + 1]; assert f1 & 1 and f1 & 0x80 and f2 & 0x02, 'unexpected EditText'
    rest = bytearray(b[p:]); q = 2
    rest[q:q + 4] = struct.pack('<HH', 24, LABEL_SIZE * 20)
    html = bytes(rest).split(b'<p', 1)
    t = b'<p' + html[1]
    t = t.replace(b'size="14"', b'size="%d"' % LABEL_SIZE).replace(b'<font ', b'<b><font ', 1).replace(b'</font>', b'</font></b>', 1)
    return struct.pack('<H', 264) + rect(-2, 121.85, -2 + LABEL_DY, 22.7 + 13 + LABEL_DY) + html[0] + t

def tag(code, body):
    return struct.pack('<H', (code << 6) | 0x3f) + struct.pack('<I', len(body)) + body

src, out = sys.argv[1:3]
d = open(src, 'rb').read()
b = zlib.decompress(d[8:]) if d[:3] == b'CWS' else d[8:]
nb = b[0] >> 3; p = (5 + 4 * nb + 7) // 8 + 4
res = bytearray(b[:p]); done = 0
NEW = 60000   # id of the arrowless key shape (free: the file's ids end far below)
while p < len(b):
    cl = struct.unpack_from('<H', b, p)[0]; code, ln, hl = cl >> 6, cl & 0x3f, 2
    if ln == 0x3f: ln, hl = struct.unpack_from('<I', b, p + 2)[0], 6
    t = b[p:p + hl + ln]
    cid = struct.unpack_from('<H', b, p + hl)[0] if ln >= 2 else -1
    if code == 83 and cid == 245:
        # the arrow key shape, then a copy whose arrow has the face colour
        body = bytearray(b[p + hl:p + hl + ln]); assert body.count(ARROW) == 1
        body[body.index(ARROW):body.index(ARROW) + 4] = FACE; body[0:2] = struct.pack('<H', NEW)
        t = t + tag(83, bytes(body)); done += 1
    elif code == 37 and cid == 264:
        t = tag(37, label(b[p + hl:p + hl + ln])); done += 1
    elif code == 39 and cid == 258:
        cx, cy = 66.6, 18.95
        inner = place(1, NEW, matrix(None, None, cx - 15.15, cy - 15.25))
        body = struct.pack('<HH', 258, 1) + inner + struct.pack('<H', 1 << 6) + b'\0\0'
        t = tag(39, body); done += 1
    res += t; p += hl + ln
assert done == 3, done
data = bytes(res)
open(out, 'wb').write(b'CWS' + bytes([d[3]]) + struct.pack('<I', len(data) + 8) + zlib.compress(data, 9))
print('ok', out)
