#!/usr/bin/env python3
"""Declares a maximum size for the memory of Ruffle's .wasm files (in place; running it again is harmless).

Why: Ruffle's module declares no maximum. On a 32-bit WebView renderer (common on Android handhelds: the system
WebView runs its renderer with the WebView's primary ABI, often 32-bit even on 64-bit devices) V8 then reserves only
the current size, and every growth must find a new contiguous block and copy the old one. Heavier games need a few
hundred MB at once (e.g. Fight-O-Sphere when a level starts), the growth fails, Ruffle's allocator aborts and the game
dies with "RuntimeError: unreachable". With a declared maximum, V8 reserves the address space up front (while it is
still free) and grows in place.

usage: ruffle-memory-max.py <max MB> file.wasm...
"""
import sys

PAGE = 65536


def leb(b, i):
    r = s = 0
    while True:
        x = b[i]
        i += 1
        r |= (x & 127) << s
        s += 7
        if x < 128:
            return r, i


def enc(v):
    out = bytearray()
    while True:
        x = v & 127
        v >>= 7
        if v:
            out.append(x | 128)
        else:
            out.append(x)
            return bytes(out)


def patch(path, max_pages):
    b = open(path, 'rb').read()
    if b[:4] != b'\0asm':
        raise SystemExit(path + ': not a wasm file')
    out = bytearray(b[:8])
    i = 8
    done = False
    while i < len(b):
        sid = b[i]
        n, j = leb(b, i + 1)
        body = b[j:j + n]
        if sid == 5:   # memory section: count, then limits (flags, min[, max])
            k = 0
            cnt, k = leb(body, k)
            if cnt != 1:
                raise SystemExit(path + ': %d memories' % cnt)
            flags = body[k]
            k += 1
            mn, k = leb(body, k)
            old = None
            if flags & 1:
                old, k = leb(body, k)
            if flags & ~1:
                raise SystemExit(path + ': unsupported memory flags %d' % flags)
            body = enc(1) + bytes([1]) + enc(mn) + enc(max(max_pages, mn)) + body[k:]
            print('%s: memory min %d MB, max %s -> %d MB' % (path, mn * PAGE >> 20,
                  'none' if old is None else '%d MB' % (old * PAGE >> 20), max_pages * PAGE >> 20))
            done = True
        out += bytes([sid]) + enc(len(body)) + body
        i = j + n
    if not done:
        raise SystemExit(path + ': no memory section (imported memory?)')
    open(path, 'wb').write(bytes(out))


if __name__ == '__main__':
    mb = int(sys.argv[1])
    for p in sys.argv[2:]:
        patch(p, mb * 1048576 // PAGE)
