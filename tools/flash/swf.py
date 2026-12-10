"""Minimal SWF + ABC (AVM2) reader: tags, symbol classes, frame labels, ABC constant pool, classes, methods,
and a small disassembler. Usage: swf.py <file.swf> [summary|strings|classes|dis <regex>]"""
import sys, zlib, struct, re

def load(p):
    d = open(p, 'rb').read()
    if d[:3] == b'CWS': d = d[:8] + zlib.decompress(d[8:])
    elif d[:3] == b'ZWS': raise SystemExit('LZMA swf')
    return d

def rect_len(d, o):
    n = d[o] >> 3
    return (5 + 4 * n + 7) // 8, n

def header(d):
    rl, n = rect_len(d, 8)
    bits = int.from_bytes(d[8:8+rl], 'big') ; total = rl * 8
    vals = []
    pos = 5
    for i in range(4):
        v = (bits >> (total - pos - n)) & ((1 << n) - 1)
        if v >> (n - 1): v -= 1 << n
        vals.append(v / 20); pos += n
    o = 8 + rl
    fps = d[o+1] + d[o] / 256; frames = struct.unpack_from('<H', d, o+2)[0]
    return dict(version=d[3], width=vals[1]-vals[0], height=vals[3]-vals[2], fps=fps, frames=frames), o + 4

def tags(d, o, end=None):
    end = end or len(d)
    while o < end:
        h = struct.unpack_from('<H', d, o)[0]; o += 2
        code, ln = h >> 6, h & 63
        if ln == 63: ln = struct.unpack_from('<I', d, o)[0]; o += 4
        yield code, d[o:o+ln]
        o += ln
        if code == 0: break

def cstr(b, o):
    e = b.index(0, o); return b[o:e].decode('utf-8', 'replace'), e + 1

class ABC:
    def __init__(s, b):
        s.b = b; s.o = 4
        s.ints = [0] + [s.s32() for _ in range(s.u30() - 1)] if s.peek() else (s.u30() and [0])
    def peek(s): return True
    def u30(s):
        r = 0; sh = 0
        while True:
            c = s.b[s.o]; s.o += 1; r |= (c & 127) << sh; sh += 7
            if not c & 128 or sh > 35: return r
    def s32(s):
        r = s.u30()
        return r - (1 << 32) if r & (1 << 31) else r

def parse_abc(b):
    a = ABC.__new__(ABC); a.b = b; a.o = 4
    n = a.u30(); a.ints = [0] + [a.s32() for _ in range(max(n - 1, 0))]
    n = a.u30(); a.uints = [0] + [a.u30() for _ in range(max(n - 1, 0))]
    n = a.u30(); a.dbls = [0.0]
    for _ in range(max(n - 1, 0)): a.dbls.append(struct.unpack_from('<d', b, a.o)[0]); a.o += 8
    n = a.u30(); a.strs = ['*']
    for _ in range(max(n - 1, 0)):
        l = a.u30(); a.strs.append(b[a.o:a.o+l].decode('utf-8', 'replace')); a.o += l
    n = a.u30(); a.ns = [None]
    for _ in range(max(n - 1, 0)): k = b[a.o]; a.o += 1; a.ns.append((k, a.u30()))
    n = a.u30(); a.nss = [None] + [[a.u30() for _ in range(a.u30())] for _ in range(max(n - 1, 0))]
    n = a.u30(); a.mn = [None]
    for _ in range(max(n - 1, 0)):
        k = b[a.o]; a.o += 1
        if k in (7, 0x0D): a.mn.append(('Q', a.u30(), a.u30()))
        elif k in (0x0F, 0x10): a.mn.append(('RTQ', a.u30()))
        elif k in (0x11, 0x12): a.mn.append(('RTQL',))
        elif k in (9, 0x0E): a.mn.append(('M', a.u30(), a.u30()))
        elif k in (0x1B, 0x1C): a.mn.append(('ML', a.u30()))
        elif k == 0x1D:
            q = a.u30(); c = a.u30(); a.mn.append(('G', q, [a.u30() for _ in range(c)]))
        else: raise ValueError('mn kind %x' % k)
    a.cpool_end = a.o
    n = a.u30(); a.methods = []; a.methods_first = a.o
    for _ in range(n):
        pc = a.u30(); rt = a.u30(); pts = [a.u30() for _ in range(pc)]; nm = a.u30(); fl = b[a.o]; a.o += 1
        if fl & 8:
            for _ in range(a.u30()): a.u30(); a.o += 1
        if fl & 0x80:
            for _ in range(pc): a.u30()
        a.methods.append(dict(name=a.strs[nm] if nm else "", params=pc, ptypes=pts, body=None))
    a.methods_end = a.o
    n = a.u30()
    for _ in range(n):
        a.u30()
        for _ in range(a.u30()): a.u30(); a.u30()
    n = a.u30(); a.inst = []
    for _ in range(n):
        nm = a.u30(); sup = a.u30(); fl = b[a.o]; a.o += 1
        if fl & 8: a.u30()
        ifs = [a.u30() for _ in range(a.u30())]; ii = a.u30()
        a.inst.append(dict(name=nm, super=sup, iinit=ii, traits=read_traits(a), ifs=ifs))
    a.cls = []
    for _ in range(n): ci = a.u30(); a.cls.append(dict(cinit=ci, traits=read_traits(a)))
    n = a.u30(); a.scripts = []
    for _ in range(n): si = a.u30(); a.scripts.append(dict(init=si, traits=read_traits(a)))
    a.bodies_count_at = a.o
    n = a.u30(); a.bodies_first = a.o
    a.bodies = {}
    for _ in range(n):
        bstart = a.o
        m = a.u30(); ms = a.u30(); ls = a.u30(); isd = a.u30(); msd = a.u30(); cl = a.u30()
        code = b[a.o:a.o+cl]; a.o += cl
        exc = [[a.u30() for _ in range(5)] for _ in range(a.u30())]
        tstart = a.o
        tr = read_traits(a)
        a.methods[m]['body'] = code
        a.bodies[m] = dict(start=bstart, end=a.o, ms=ms, ls=ls, isd=isd, msd=msd, code=code, exc=exc, traits=b[tstart:a.o])
    return a

def read_traits(a):
    out = []
    for _ in range(a.u30()):
        nm = a.u30(); k = a.b[a.o]; a.o += 1; kind = k & 15
        if kind in (0, 6):
            a.u30(); tn = a.u30(); vi = a.u30()
            if vi: a.o += 1
            out.append(('slot' if kind == 0 else 'const', nm, tn))
        elif kind == 4: a.u30(); out.append(('class', nm, a.u30()))
        elif kind == 5: a.u30(); out.append(('func', nm, a.u30()))
        else: a.u30(); out.append((['method', 'method', 'getter', 'setter'][kind], nm, a.u30()))
        if k & 0x40:
            for _ in range(a.u30()): a.u30()
    return out

def mname(a, i):
    if not i or i >= len(a.mn): return '*'
    m = a.mn[i]
    if m[0] in ('Q', 'M'):
        return a.strs[m[2] if m[0] == 'Q' else m[1]] if (m[2] if m[0] == 'Q' else m[1]) else '*'
    if m[0] == 'RTQ' or m[0] == 'ML': return a.strs[m[1]]
    if m[0] == 'G': return mname(a, m[1]) + '.<' + ','.join(mname(a, x) for x in m[2]) + '>'
    return '?'

def nsname(a, i):
    m = a.mn[i]
    if m[0] == 'Q':
        ns = a.ns[m[1]]; p = a.strs[ns[1]] if ns and ns[1] else ''
        return (p + '.' if p else '') + a.strs[m[2]]
    return mname(a, i)

# opcode table: name, operand spec (u=u30, b=byte, s=s24, c=case)
OPS = {0x01:('bkpt',''),0x02:('nop',''),0x03:('throw',''),0x04:('getsuper','m'),0x05:('setsuper','m'),0x06:('dxns','u'),0x07:('dxnslate',''),
0x08:('kill','u'),0x09:('label',''),0x0c:('ifnlt','s'),0x0d:('ifnle','s'),0x0e:('ifngt','s'),0x0f:('ifnge','s'),0x10:('jump','s'),0x11:('iftrue','s'),
0x12:('iffalse','s'),0x13:('ifeq','s'),0x14:('ifne','s'),0x15:('iflt','s'),0x16:('ifle','s'),0x17:('ifgt','s'),0x18:('ifge','s'),0x19:('ifstricteq','s'),
0x1a:('ifstrictne','s'),0x1b:('lookupswitch','c'),0x1c:('pushwith',''),0x1d:('popscope',''),0x1e:('nextname',''),0x1f:('hasnext',''),0x20:('pushnull',''),
0x21:('pushundefined',''),0x23:('nextvalue',''),0x24:('pushbyte','b'),0x25:('pushshort','u'),0x26:('pushtrue',''),0x27:('pushfalse',''),0x28:('pushnan',''),
0x29:('pop',''),0x2a:('dup',''),0x2b:('swap',''),0x2c:('pushstring','S'),0x2d:('pushint','I'),0x2e:('pushuint','u'),0x2f:('pushdouble','D'),0x30:('pushscope',''),
0x31:('pushnamespace','u'),0x32:('hasnext2','uu'),0x40:('newfunction','u'),0x41:('call','u'),0x42:('construct','u'),0x43:('callmethod','uu'),0x44:('callstatic','uu'),
0x45:('callsuper','mu'),0x46:('callproperty','mu'),0x47:('returnvoid',''),0x48:('returnvalue',''),0x49:('constructsuper','u'),0x4a:('constructprop','mu'),
0x4c:('callproplex','mu'),0x4e:('callsupervoid','mu'),0x4f:('callpropvoid','mu'),0x53:('applytype','u'),0x55:('newobject','u'),0x56:('newarray','u'),0x57:('newactivation',''),
0x58:('newclass','u'),0x59:('getdescendants','m'),0x5a:('newcatch','u'),0x5d:('findpropstrict','m'),0x5e:('findproperty','m'),0x5f:('finddef','m'),0x60:('getlex','m'),
0x61:('setproperty','m'),0x62:('getlocal','u'),0x63:('setlocal','u'),0x64:('getglobalscope',''),0x65:('getscopeobject','b'),0x66:('getproperty','m'),0x68:('initproperty','m'),
0x6a:('deleteproperty','m'),0x6c:('getslot','u'),0x6d:('setslot','u'),0x6e:('getglobalslot','u'),0x6f:('setglobalslot','u'),0x70:('convert_s',''),0x71:('esc_xelem',''),
0x72:('esc_xattr',''),0x73:('convert_i',''),0x74:('convert_u',''),0x75:('convert_d',''),0x76:('convert_b',''),0x77:('convert_o',''),0x78:('checkfilter',''),0x80:('coerce','m'),
0x81:('coerce_b',''),0x82:('coerce_a',''),0x83:('coerce_i',''),0x84:('coerce_d',''),0x85:('coerce_s',''),0x86:('astype','m'),0x87:('astypelate',''),0x88:('coerce_u',''),
0x89:('coerce_o',''),0x90:('negate',''),0x91:('increment',''),0x92:('inclocal','u'),0x93:('decrement',''),0x94:('declocal','u'),0x95:('typeof',''),0x96:('not',''),
0x97:('bitnot',''),0xa0:('add',''),0xa1:('subtract',''),0xa2:('multiply',''),0xa3:('divide',''),0xa4:('modulo',''),0xa5:('lshift',''),0xa6:('rshift',''),0xa7:('urshift',''),
0xa8:('bitand',''),0xa9:('bitor',''),0xaa:('bitxor',''),0xab:('equals',''),0xac:('strictequals',''),0xad:('lessthan',''),0xae:('lessequals',''),0xaf:('greaterthan',''),
0xb0:('greaterequals',''),0xb1:('instanceof',''),0xb2:('istype','m'),0xb3:('istypelate',''),0xb4:('in',''),0xc0:('increment_i',''),0xc1:('decrement_i',''),0xc2:('inclocal_i','u'),
0xc3:('declocal_i','u'),0xc4:('negate_i',''),0xc5:('add_i',''),0xc6:('subtract_i',''),0xc7:('multiply_i',''),0xd0:('getlocal0',''),0xd1:('getlocal1',''),0xd2:('getlocal2',''),
0xd3:('getlocal3',''),0xd4:('setlocal0',''),0xd5:('setlocal1',''),0xd6:('setlocal2',''),0xd7:('setlocal3',''),0xef:('debug','bubu'),0xf0:('debugline','u'),0xf1:('debugfile','u')}

def dis(a, code):
    o = 0; out = []
    r = ABC.__new__(ABC); r.b = code
    while o < len(code):
        op = code[o]; start = o; o += 1
        name, spec = OPS.get(op, ('op%02x' % op, ''))
        args = []
        r.o = o
        for c in spec:
            if c == 'b': args.append(str(struct.unpack_from('b', code, r.o)[0])); r.o += 1
            elif c == 's': v = int.from_bytes(code[r.o:r.o+3], 'little', signed=True); r.o += 3; args.append('->%d' % (r.o + v))
            elif c == 'u': args.append(str(r.u30()))
            elif c == 'm': args.append(mname(a, r.u30()))
            elif c == 'S': args.append(repr(a.strs[r.u30()]))
            elif c == 'I': args.append(str(a.ints[r.u30()]))
            elif c == 'D': args.append(str(a.dbls[r.u30()]))
            elif c == 'c':
                r.o += 3; cnt = r.u30()
                for _ in range(cnt + 1): r.o += 3
                args.append('cases=%d' % (cnt + 1))
        o = r.o
        if name in ('debugline', 'debugfile', 'debug', 'label', 'nop'): continue
        out.append('%5d %s %s' % (start, name, ' '.join(args)))
    return out

def abcs(d):
    hd, o = header(d)
    for code, body in tags(d, o):
        if code == 82:
            fl = struct.unpack_from('<I', body)[0]; nm, p = cstr(body, 4); yield nm, parse_abc(body[p:])
        elif code == 72: yield '', parse_abc(body)

def classes(a):
    for i, ins in enumerate(a.inst):
        yield i, nsname(a, ins['name']), (nsname(a, ins['super']) if ins['super'] else '')

if __name__ == '__main__':
    p = sys.argv[1]; mode = sys.argv[2] if len(sys.argv) > 2 else 'summary'
    d = load(p); hd, o = header(d)
    if mode == 'summary':
        print(hd)
        cnt = {}; labels = []; syms = []
        for code, body in tags(d, o):
            cnt[code] = cnt.get(code, 0) + 1
            if code == 43: labels.append(cstr(body, 0)[0])
            if code == 76 or code == 56:
                n = struct.unpack_from('<H', body)[0]; q = 2
                for _ in range(n):
                    cid = struct.unpack_from('<H', body, q)[0]; nm, q = cstr(body, q + 2); syms.append(nm)
            if code == 39:
                sid, fc = struct.unpack_from('<HH', body)
                for c2, b2 in tags(body, 4):
                    if c2 == 43: labels.append('%d:%s' % (sid, cstr(b2, 0)[0]))
        print('tags', dict(sorted(cnt.items())))
        print('labels', len(labels), labels[:200])
        print('symbols', len(syms), syms[:400])
    elif mode == 'classes':
        for nm, a in abcs(d):
            for i, c, s in classes(a):
                ins = a.inst[i]
                print('%s extends %s  [%s]' % (c, s, ', '.join(mname(a, t[1]) for t in ins['traits'])))
    elif mode == 'strings':
        for nm, a in abcs(d): print('\n'.join(a.strs))
    elif mode == 'dis':
        rx = re.compile(sys.argv[3])
        for nm, a in abcs(d):
            for i, c, s in classes(a):
                ins = a.inst[i]
                ms = [('<init>', ins['iinit'])] + [(mname(a, t[1]), t[2]) for t in ins['traits'] if t[0] in ('method', 'getter', 'setter')]
                ms += [('static ' + mname(a, t[1]), t[2]) for t in a.cls[i]['traits'] if t[0] in ('method', 'getter', 'setter')] + [('<cinit>', a.cls[i]['cinit'])]
                for mn, mi in ms:
                    full = c + '.' + mn
                    if rx.search(full) and a.methods[mi]['body'] is not None:
                        print('==== ' + full); print('\n'.join(dis(a, a.methods[mi]['body'])))
