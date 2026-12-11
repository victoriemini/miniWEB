"""Injects ExternalInterface.call hooks at the start of AS3 methods of a SWF (one DoABC per class).
patch.py in.swf out.swf hooks.json   hooks: [{"class": regex, "method": regex, "event": "name", "args": ["x","y"]}]"""
import sys, json, re, zlib, struct
sys.path.insert(0, __file__.rsplit('/', 1)[0])
import swf

def u30(v):
    out = bytearray()
    while True:
        b = v & 127; v >>= 7
        if v: out.append(b | 128)
        else: out.append(b); return bytes(out)

def s32(v): return u30(v & 0xffffffff)

class Pool:
    """Rebuilds the constant pool with appended entries (existing indices unchanged)."""
    def __init__(s, a):
        s.a = a; s.strs = list(a.strs); s.ns = list(a.ns); s.mn = list(a.mn); s.raw_mn_end = None
        s.new_mn = []
    def string(s, t):
        if t in s.strs[1:]: return s.strs.index(t, 1)
        s.strs.append(t); return len(s.strs) - 1
    def pkg(s, name):
        si = s.string(name)
        for i, n in enumerate(s.ns):
            if n and n[0] == 0x16 and n[1] == si: return i
        s.ns.append((0x16, si)); return len(s.ns) - 1
    def qname(s, pkg, name):
        ni = s.pkg(pkg); si = s.string(name)
        for i, m in enumerate(s.mn):
            if m and m[0] == 'Q' and m[1] == ni and m[2] == si: return i
        s.mn.append(('Q', ni, si)); s.new_mn.append(len(s.mn) - 1); return len(s.mn) - 1

def rebuild_cpool(a, pool):
    b = a.b; o = 4
    r = swf.ABC.__new__(swf.ABC); r.b = b; r.o = 4
    # ints, uints, doubles: copy raw
    start = r.o
    n = r.u30(); [r.s32() for _ in range(max(n - 1, 0))]
    n = r.u30(); [r.u30() for _ in range(max(n - 1, 0))]
    n = r.u30(); r.o += 8 * max(n - 1, 0)
    nums = b[start:r.o]
    n = r.u30()
    for _ in range(max(n - 1, 0)): l = r.u30(); r.o += l
    ns_start = r.o
    n = r.u30()
    for _ in range(max(n - 1, 0)): r.o += 1; r.u30()
    ns_end = r.o
    n = r.u30()
    for _ in range(max(n - 1, 0)): [r.u30() for _ in range(r.u30())]
    nss = b[ns_end:r.o]
    mn_start = r.o
    n = r.u30(); mn_body_start = r.o
    out = bytearray(b[:4]) + nums
    out += u30(len(pool.strs))
    for t in pool.strs[1:]:
        e = t.encode('utf-8'); out += u30(len(e)) + e
    out += u30(len(pool.ns))
    for k, si in pool.ns[1:]: out += bytes([k]) + u30(si)
    out += nss
    out += u30(len(pool.mn))
    out += b[mn_body_start:a.cpool_end]
    for i in pool.new_mn:
        m = pool.mn[i]; out += bytes([0x07]) + u30(m[1]) + u30(m[2])
    return bytes(out)

def hook_code(pool, event, args):
    ei = pool.qname('flash.external', 'ExternalInterface'); call = pool.qname('', 'call')
    c = bytearray([0x60]) + u30(ei) + bytes([0x2c]) + u30(pool.string('__mwEvent')) + bytes([0x2c]) + u30(pool.string(event))
    for ar in args:
        if ar.startswith('$'):   # method argument by index ($1 = first)
            c += bytes([0x62]) + u30(int(ar[1:]))
        else:
            c += bytes([0xd0, 0x66]) + u30(pool.qname('', ar))
    c += bytes([0x4f]) + u30(call) + u30(2 + len(args))
    return bytes(c), 3 + len(args)

OPS0 = {'getlocal0': 0xd0, 'getlocal1': 0xd1, 'dup': 0x2a, 'pop': 0x29, 'swap': 0x2b, 'add': 0xa0, 'subtract': 0xa1, 'multiply': 0xa2,
        'divide': 0xa3, 'returnvalue': 0x48, 'returnvoid': 0x47, 'greaterequals': 0xb0, 'negate': 0x90, 'pushtrue': 0x26, 'pushfalse': 0x27, 'pushnull': 0x20, 'not': 0x96,
        'convert_d': 0x75, 'convert_s': 0x70, 'istypelate': 0xb3, 'greaterthan': 0xaf, 'lessthan': 0xad,
        'oplabel': 0x09, 'getlocal2': 0xd2, 'getlocal3': 0xd3, 'pushundefined': 0x21,
        'bitor': 0xa9, 'bitand': 0xa8, 'equals': 0xab, 'strictequals': 0xac, 'lessequals': 0xae, 'coerce_a': 0x82, 'urshift': 0xa7}   # oplabel: the AVM2 'label' instruction, required where a backward jump lands
OPSM = {'getproperty': 0x66, 'setproperty': 0x61, 'getlex': 0x60, 'findpropstrict': 0x5d}
OPSMN = {'callproperty': 0x46, 'callpropvoid': 0x4f, 'constructprop': 0x4a}
OPSJ = {'iffalse': 0x12, 'iftrue': 0x11, 'jump': 0x10, 'iflt': 0x15, 'ifgt': 0x17, 'ifne': 0x14, 'ifeq': 0x13, 'ifge': 0x18, 'ifle': 0x16, 'ifstricteq': 0x19, 'ifstrictne': 0x1a}

def assemble(pool, ops, traitmn=None, funcs=None):
    """Tiny AVM2 assembler: ops like "getlocal0", ["getproperty", "stage"], ["getlex", "pkg::Name"],
    ["callproperty", "name", n], ["pushshort", 400], ["pushbyte", -2], ["getlocal", 4], ["setlocal", 4],
    ["iffalse", "L1"], ["label", "L1"], ["newobject", n]. A hook's "locals": n makes room for local registers up to n - 1.
    Returns (code, max_stack_estimate)."""
    def mn(name):
        if name.startswith('@'):
            if '/' in name:   # "@pkg.Class/member": another class's member by its trait's multiname (protected too)
                cls, _, mem = name[1:].rpartition('/'); return pool.traits[cls][mem]
            return traitmn[name[1:]]   # the patched class's own member (private/protected too)
        pkg, _, n = name.rpartition('::'); return pool.qname(pkg, n)
    out = bytearray(); fix = []; labels = {}
    for op in ops:
        if isinstance(op, str): op = [op]
        k = op[0]
        if k in OPS0: out.append(OPS0[k])
        elif k in OPSM: out.append(OPSM[k]); out += u30(mn(op[1]))
        elif k in OPSMN: out.append(OPSMN[k]); out += u30(mn(op[1])) + u30(op[2])
        elif k == 'pushbyte': out += bytes([0x24, op[1] & 0xff])
        elif k == 'pushshort': out.append(0x25); out += u30(op[1] & 0xffffffff)
        elif k == 'pushstring': out.append(0x2c); out += u30(pool.string(op[1]))
        elif k == 'newarray': out.append(0x56); out += u30(op[1])
        elif k == 'newobject': out.append(0x55); out += u30(op[1])   # op[1] name/value pairs from the stack
        elif k == 'getlocal': out.append(0x62); out += u30(op[1])
        elif k == 'setlocal': out.append(0x63); out += u30(op[1])
        elif k in OPSJ: out.append(OPSJ[k]); fix.append((len(out), op[1])); out += b'\0\0\0'
        elif k == 'newfunction': out.append(0x40); out += u30(funcs[op[1]])   # a function from the hook's "functions"
        elif k == 'label': labels[op[1]] = len(out)
        else: raise ValueError('op ' + k)
    for at, lb in fix:
        out[at:at+3] = (labels[lb] - (at + 3)).to_bytes(3, 'little', signed=True)
    return bytes(out), 12

def patch_abc(a, hooks, log):
    pool = Pool(a); edits = {}; locs = {}; newfn = []   # newfn: (params, code, stack, locals, scope depth); locs: method -> local registers the injected code needs
    pool.traits = {cn: {swf.mname(a, t[1]): t[1] for t in a.inst[i]['traits']} for i, cn, _ in swf.classes(a)}   # every class's members, for "@pkg.Class/member"
    for i, cname, sup in swf.classes(a):
        ins = a.inst[i]
        ms = [('<init>', ins['iinit'])] + [(swf.mname(a, t[1]), t[2]) for t in ins['traits'] if t[0] in ('method', 'getter', 'setter')]
        ms += [('static ' + swf.mname(a, t[1]), t[2]) for t in a.cls[i]['traits'] if t[0] in ('method', 'getter', 'setter')]
        for mn, mi in ms:
            for h in hooks:
                if re.search(h['class'], cname) and re.fullmatch(h['method'], mn) and mi in a.bodies:
                    if 'code' in h:
                        traitmn = {swf.mname(a, t[1]): t[1] for t in ins['traits']}
                        funcs = {}
                        for fname, f in h.get('functions', {}).items():   # new anonymous functions, for newfunction
                            fc, fstk = assemble(pool, f['code'], traitmn)
                            funcs[fname] = len(a.methods) + len(newfn)
                            newfn.append((f.get('params', 0), fc, fstk, f.get('locals', f.get('params', 0) + 1), a.bodies[mi]['msd']))
                            log.append(cname + '.' + mn + ' function ' + fname)
                        c, stk = assemble(pool, h['code'], traitmn, funcs); prev = edits.get(mi, (b'', 0))
                        edits[mi] = (prev[0] + c, max(prev[1], stk)); log.append(cname + '.' + mn + ' code')
                        if h.get('locals'): locs[mi] = max(locs.get(mi, 0), h['locals'])
                        continue
                    if 'callbacks' in h:
                        traitmn = {swf.mname(a, t[1]): t[1] for t in ins['traits']}
                        ei = pool.qname('flash.external', 'ExternalInterface'); add = pool.qname('', 'addCallback')
                        c = bytearray()
                        for js, meth in h['callbacks'].items():
                            c += bytes([0x60]) + u30(ei) + bytes([0x2c]) + u30(pool.string(js)) + bytes([0xd0, 0x66]) + u30(traitmn[meth]) + bytes([0x4f]) + u30(add) + u30(2)
                        prev = edits.get(mi, (b'', 0))
                        edits[mi] = (prev[0] + bytes(c), max(prev[1], 3)); log.append(cname + '.' + mn + ' callbacks ' + ','.join(h['callbacks']))
                        continue
                    ev = h.get('event', '{m}').replace('{m}', mn).replace('{c}', cname.rsplit('.', 1)[-1])
                    hc = hook_code(pool, ev, h.get('args', [])); prev = edits.get(mi, (b'', 0))
                    edits[mi] = (prev[0] + hc[0], max(prev[1], hc[1]))
                    log.append(cname + '.' + mn + ' -> ' + ev)
    if not edits: return None
    cp = rebuild_cpool(a, pool)
    b = a.b; out = bytearray(cp); pos = a.cpool_end
    if newfn:   # method_info for each new function (untyped params, no name), then the body count
        out += u30(len(a.methods) + len(newfn)) + b[a.methods_first:a.methods_end]
        for pc, *_ in newfn: out += u30(pc) + u30(0) + b''.join(u30(0) for _ in range(pc)) + u30(0) + b'\0'
        out += b[a.methods_end:a.bodies_count_at] + u30(len(a.bodies) + len(newfn)); pos = a.bodies_first
    for mi in sorted(edits, key=lambda m: a.bodies[m]['start']):
        bd = a.bodies[mi]; pre, stk = edits[mi]; code = bd['code']
        at = 2 if code[:2] == b'\xd0\x30' else 0     # after "getlocal0; pushscope"
        newcode = code[:at] + pre + code[at:]
        out += b[pos:bd['start']]
        out += u30(mi) + u30(bd['ms'] + stk) + u30(max(bd['ls'], locs.get(mi, 0))) + u30(bd['isd']) + u30(bd['msd']) + u30(len(newcode)) + newcode
        out += u30(len(bd['exc']))
        for f, t, tg, et, vn in bd['exc']:
            sh = lambda x: x + len(pre) if x >= at else x
            out += u30(sh(f)) + u30(sh(t)) + u30(sh(tg)) + u30(et) + u30(vn)
        out += bd['traits']; pos = bd['end']
    out += b[pos:]
    for k, (pc, fc, fstk, fl, sd) in enumerate(newfn):   # bodies go last; the closure keeps the hook's scope
        out += u30(len(a.methods) + k) + u30(fstk) + u30(fl) + u30(sd) + u30(sd + 1) + u30(len(fc)) + fc + u30(0) + u30(0)
    return bytes(out)

def main():
    src, dst, hk = sys.argv[1:4]
    hooks = json.load(open(hk)); d = swf.load(src); hd, o = swf.header(d)
    out = bytearray(d[:o]); log = []
    for code, body in swf.tags(d, o):
        if code == 82:
            fl = body[:4]; nm, p = swf.cstr(body, 4)
            a = swf.parse_abc(body[p:]); new = patch_abc(a, hooks, log)
            if new is not None: body = body[:p] + new
        ln = len(body)
        out += struct.pack('<HI', (code << 6) | 63, ln) + body if ln >= 63 or code in (82, 72) else struct.pack('<H', (code << 6) | ln) + body
    out[4:8] = struct.pack('<I', len(out))
    open(dst, 'wb').write(b'CWS' + bytes(out[3:8]) + zlib.compress(bytes(out[8:]), 9))
    print('\n'.join(log)); print(len(log), 'hooks')

if __name__ == '__main__': main()
