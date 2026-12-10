"""Dump sprite tree of exported symbols: sprites.py file.swf regex"""
import sys, struct, re
sys.path.insert(0, __file__.rsplit('/', 1)[0]); import swf
NAMES = {2:'Shape',22:'Shape2',32:'Shape3',83:'Shape4',39:'Sprite',37:'EditText',11:'Text',33:'Text2',6:'Bits',21:'JPEG2',35:'JPEG3',20:'Lossless',36:'Lossless2',90:'JPEG4',34:'Button2',7:'Button',46:'MorphShape',84:'Morph2'}
class Bits:
    def __init__(s, b, o): s.b = b; s.p = o * 8
    def u(s, n):
        v = 0
        for _ in range(n): v = (v << 1) | ((s.b[s.p >> 3] >> (7 - (s.p & 7))) & 1); s.p += 1
        return v
    def s(s_, n):
        v = s_.u(n); return v - (1 << n) if n and v >> (n - 1) else v
    def align(s): s.p = (s.p + 7) & ~7
def matrix(b, o):
    r = Bits(b, o); m = dict(a=1, d=1, b=0, c=0)
    if r.u(1): n = r.u(5); m['a'] = r.s(n) / 65536; m['d'] = r.s(n) / 65536
    if r.u(1): n = r.u(5); m['b'] = r.s(n) / 65536; m['c'] = r.s(n) / 65536
    n = r.u(5); m['tx'] = r.s(n) / 20; m['ty'] = r.s(n) / 20
    r.align(); return m, r.p >> 3
def bounds(b, o):
    r = Bits(b, o); n = r.u(5); v = [r.s(n) / 20 for _ in range(4)]; return v
def load(p):
    d = swf.load(p); hd, o = swf.header(d)
    chars = {}; names = {}
    for code, body in swf.tags(d, o):
        if code in NAMES and code != 39:
            cid = struct.unpack_from('<H', body)[0]; info = {'type': NAMES[code]}
            if code in (2, 22, 32, 83, 37, 11, 33): info['bounds'] = bounds(body, 2)
            if code == 37:
                txt = body; info['raw'] = body
                # variable name + initial text
                r = Bits(body, 2); n = r.u(5); r.p += 4 * n; r.align(); q = r.p >> 3
                fl = struct.unpack_from('<H', body, q)[0]; q += 2
                if fl & 0x0001 << 8: q += 4   # HasFont
                if fl & 0x8000 >> 0 and False: pass
                info['flags'] = fl
            chars[cid] = info
        if code == 39:
            cid, fc = struct.unpack_from('<HH', body)
            kids = []
            for c2, b2 in swf.tags(body, 4):
                if c2 in (26, 70):
                    fl = b2[0]; q = 1
                    if c2 == 70: q = 2
                    depth = struct.unpack_from('<H', b2, q)[0]; q += 2
                    if c2 == 70 and b2[1] & 8: _, q = swf.cstr(b2, q)
                    ch = None
                    if fl & 2: ch = struct.unpack_from('<H', b2, q)[0]; q += 2
                    m = None
                    if fl & 4: m, q = matrix(b2, q)
                    if fl & 8: q += 0  # color transform (not parsed further)
                    name = None
                    if fl & 32:
                        # skip ctx/ratio quickly is complex; search name via cstr heuristics
                        pass
                    kids.append((depth, ch, m))
                if c2 == 1: break
            chars[cid] = {'type': 'Sprite', 'kids': kids, 'frames': fc}
        if code in (76, 56):
            n = struct.unpack_from('<H', body)[0]; q = 2
            for _ in range(n):
                i = struct.unpack_from('<H', body, q)[0]; nm, q = swf.cstr(body, q + 2); names[nm] = i
    return chars, names
def tree(chars, cid, d=0, inv=None):
    c = chars.get(cid, {}); 
    for depth, ch, m in c.get('kids', []):
        if ch is None: continue
        k = chars.get(ch, {}); nm = inv.get(ch, '') if inv else ''
        print('  ' * d + '%d %s #%d %s b=%s m=%s' % (depth, k.get('type'), ch, nm, k.get('bounds'), {x: round(y, 2) for x, y in (m or {}).items()}))
        if k.get('type') == 'Sprite' and d < 4: tree(chars, ch, d + 1, inv)
if __name__ == '__main__':
    chars, names = load(sys.argv[1]); inv = {v: k for k, v in names.items()}
    for nm, cid in names.items():
        if re.search(sys.argv[2], nm): print('##', nm, '#%d' % cid); tree(chars, cid, 1, inv)
