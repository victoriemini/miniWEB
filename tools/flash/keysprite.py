"""Rewrites DefineSprite #258 (long spacebar key) of main.swf into a square key: the arrow key shape (#245) over a
squeezed copy of the long key (#257) that fills the arrow cut-out. usage: keysprite.py main.swf out.swf"""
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

def tag(code, body):
    return struct.pack('<H', (code << 6) | 0x3f) + struct.pack('<I', len(body)) + body

src, out = sys.argv[1:3]
d = open(src, 'rb').read()
b = zlib.decompress(d[8:]) if d[:3] == b'CWS' else d[8:]
nb = b[0] >> 3; p = (5 + 4 * nb + 7) // 8 + 4
res = bytearray(b[:p]); done = False
while p < len(b):
    cl = struct.unpack_from('<H', b, p)[0]; code, ln, hl = cl >> 6, cl & 0x3f, 2
    if ln == 0x3f: ln, hl = struct.unpack_from('<I', b, p + 2)[0], 6
    t = b[p:p + hl + ln]
    if code == 39 and struct.unpack_from('<H', b, p + hl)[0] == 258:
        cx, cy = 66.6, 18.95
        sx, sy = 25 / 134.6, 25 / 37.4   # flat key face, 25x25, over the arrow drawn in the square key
        inner = place(1, 245, matrix(None, None, cx - 15.15, cy - 15.25)) + place(3, 257, matrix(sx, sy, cx - 66.6 * sx, cy - 18.95 * sy))
        body = struct.pack('<HH', 258, 1) + inner + struct.pack('<H', 1 << 6) + b'\0\0'
        t = tag(39, body); done = True
    res += t; p += hl + ln
assert done
data = bytes(res)
open(out, 'wb').write(b'CWS' + bytes([d[3]]) + struct.pack('<I', len(data) + 8) + zlib.compress(data, 9))
print('ok', out)
