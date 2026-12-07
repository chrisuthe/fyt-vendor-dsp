import sys, zipfile, struct, re
b = zipfile.ZipFile(sys.argv[1]).read('resources.arsc')
pat = re.compile(sys.argv[2])
def strpool(off):
    _, hsz, sz, cnt, scnt, flags, sstart, _ = struct.unpack_from('<HHIIIIII', b, off)
    utf8 = flags & 0x100
    idx = struct.unpack_from('<%dI' % cnt, b, off + hsz)
    out = []
    for o in idx:
        p = off + sstart + o
        if utf8:
            n = b[p]; p += 2 if n & 0x80 else 1
            n = b[p]
            if n & 0x80: n = ((n & 0x7f) << 8) | b[p+1]; p += 2
            else: p += 1
            out.append(b[p:p+n].decode('utf-8','replace'))
        else:
            n = struct.unpack_from('<H', b, p)[0]; p += 2
            if n & 0x8000: n = ((n & 0x7fff) << 16) | struct.unpack_from('<H', b, p)[0]; p += 2
            out.append(b[p:p+2*n].decode('utf-16-le','replace'))
    return out, off + sz
_, hsz, sz, npk = struct.unpack_from('<HHII', b, 0)
gs, p = strpool(hsz)
hits = {i for i, s in enumerate(gs) if pat.search(s)}
_, phsz, psz, pid = struct.unpack_from('<HHII', b, p)
typeStrings, _, keyStrings = struct.unpack_from('<III', b, p + 12 + 256)
types, _ = strpool(p + typeStrings)
keys, _ = strpool(p + keyStrings)
q = p + phsz; end = p + psz; seen = set()
while q < end:
    t, h, s = struct.unpack_from('<HHI', b, q)
    if t == 0x0201:
        tid = b[q+8]; tflags = b[q+9]
        ecount, estart = struct.unpack_from('<II', b, q+12)
        if tflags & 1:
            pairs = [struct.unpack_from('<HH', b, q + h + 4*k) for k in range(ecount)]
            ents = [(i, o * 4) for i, o in pairs]
        elif tflags & 2:
            ents = [(k, o * 4) for k, o in enumerate(struct.unpack_from('<%dH' % ecount, b, q + h)) if o != 0xFFFF]
        else:
            ents = [(k, o) for k, o in enumerate(struct.unpack_from('<%dI' % ecount, b, q + h)) if o != 0xFFFFFFFF]
        for ei, eo in ents:
            e = q + estart + eo
            esz, eflags, kidx = struct.unpack_from('<HHI', b, e)
            if eflags & 1: continue
            if eflags & 8:
                kidx, dtype, data = esz, eflags >> 8, kidx
            else:
                _, _, dtype, data = struct.unpack_from('<HBBI', b, e + esz)
            if dtype == 3 and data in hits and kidx < len(keys) and keys[kidx] not in seen:
                seen.add(keys[kidx])
                print(types[tid-1], keys[kidx], hex(0x7f000000 | (tid << 16) | ei), gs[data])
    q += s
