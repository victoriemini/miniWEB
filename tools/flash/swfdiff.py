#!/usr/bin/env python3
"""Makes a tag-level patch (.swfpatch) from an original .swf and a patched one; the app applies it while serving the
game (GamePatch.java), so the game file itself is never changed.

Format (little-endian): b"MWSP", u8 version=1, 20-byte SHA-1 of the original's uncompressed body (after the 8-byte
header), u32 op count, then ops: u8 0 = copy original tags (u32 first, u32 count) | u8 1 = new tag (u32 len, bytes).
The movie header (stage rect, frame rate, frame count) is taken from the original.

usage: swfdiff.py original.swf patched.swf out.swfpatch
"""
import difflib, hashlib, struct, sys, zlib


def body(path):
    d = open(path, 'rb').read()
    sig = d[:3]
    if sig == b'CWS':
        return zlib.decompress(d[8:])
    if sig == b'FWS':
        return d[8:]
    raise SystemExit(path + ': unsupported SWF (' + repr(sig) + ')')


def split(b):
    nbits = b[0] >> 3
    p = (5 + 4 * nbits + 7) // 8 + 4
    head, tags = b[:p], []
    while p < len(b):
        code_len = struct.unpack_from('<H', b, p)[0]
        ln, hl = code_len & 0x3f, 2
        if ln == 0x3f:
            ln, hl = struct.unpack_from('<I', b, p + 2)[0], 6
        tags.append(b[p:p + hl + ln])
        p += hl + ln
    return head, tags


def main(a, b, out):
    ba, bb = body(a), body(b)
    ha, ta = split(ba)
    hb, tb = split(bb)
    if ha != hb:
        raise SystemExit('movie headers differ; not supported')
    ops = []
    sm = difflib.SequenceMatcher(None, ta, tb, autojunk=False)
    for tag, i1, i2, j1, j2 in sm.get_opcodes():
        if tag == 'equal':
            ops.append(struct.pack('<BII', 0, i1, i2 - i1))
        elif tag in ('replace', 'insert'):
            for t in tb[j1:j2]:
                ops.append(struct.pack('<BI', 1, len(t)) + t)
    data = b'MWSP' + bytes([1]) + hashlib.sha1(ba).digest() + struct.pack('<I', len(ops)) + b''.join(ops)
    open(out, 'wb').write(data)
    changed = sum(1 for o in ops if o[0] == 1)
    print('%s: %d tags, %d new/changed, %d bytes' % (out, len(tb), changed, len(data)))


if __name__ == '__main__':
    main(*sys.argv[1:4])
