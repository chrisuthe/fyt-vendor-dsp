import sys, struct
sys.path.insert(0, r'C:\CodeProjects\wk2-climate\tools')
import dexlib
W = dexlib.W
KEY = int(sys.argv[2])
for d in dexlib.load_apk(sys.argv[1]):
    for name, cdo, _ in d.class_defs():
        if name != 'Lk0/rt;' or not cdo: continue
        for mname, co, sh in d._class_methods(cdo, with_shorty=True):
            if mname != 'i0' or not co: continue
            b = d.b
            n, = struct.unpack_from('<I', b, co + 12)
            base = co + 16
            # linear walk recording instruction offsets (code units)
            insns = {}
            p = 0
            while p < n:
                u0 = struct.unpack_from('<H', b, base + 2*p)[0]
                op = u0 & 0xff
                if op == 0 and u0 in (0x100, 0x200, 0x300):
                    if u0 == 0x100: sz = struct.unpack_from('<H', b, base+2*p+2)[0]; p += 4 + sz*2
                    elif u0 == 0x200: sz = struct.unpack_from('<H', b, base+2*p+2)[0]; p += 2 + sz*4
                    else:
                        ew, sz = struct.unpack_from('<HI', b, base+2*p+2); p += 4 + (ew*sz+1)//2
                    continue
                insns[p] = (op, u0)
                p += W[op]
            def targets(p):
                op, u0 = insns[p]
                off = struct.unpack_from('<i', b, base + 2*p + 2)[0]
                pl = base + 2*(p + off)
                ident, size = struct.unpack_from('<HH', b, pl)
                if ident == 0x100:
                    first = struct.unpack_from('<i', b, pl + 4)[0]
                    tg = struct.unpack_from('<%di' % size, b, pl + 8)
                    return {first + k: p + t for k, t in enumerate(tg)}
                keys = struct.unpack_from('<%di' % size, b, pl + 4)
                tg = struct.unpack_from('<%di' % size, b, pl + 4 + 4*size)
                return {k: p + t for k, t in zip(keys, tg)}
            sw = [q for q, (op, _) in insns.items() if op in (0x2b, 0x2c)]
            print('switches:', len(sw))
            order = sorted(insns)
            for q in sw:
                t = targets(q)
                if KEY in t:
                    start = t[KEY]
                    print(f'switch @{q} key {KEY} -> @{start}')
                    i = order.index(start)
                    for qq in order[i:i+40]:
                        op, u0 = insns[qq]
                        extra = ''
                        if op == 0x22: extra = d.types[struct.unpack_from('<H', b, base+2*qq+2)[0]]
                        elif op in (0x12,0x13,0x14): extra = 'const'
                        elif 0x32 <= op <= 0x3d: extra = 'if -> @%d' % (qq + struct.unpack_from('<h', b, base+2*qq+2)[0])
                        elif op == 0x28: extra = 'goto'
                        elif op in (0x11, 0x0f, 0x10, 0x0e): extra = 'return'
                        if op == 0x13: extra = 'const/16 %d' % struct.unpack_from('<h', b, base+2*qq+2)[0]
                        if op == 0x12: v = u0 >> 12; extra = 'const/4 %d' % (v-16 if v > 7 else v)
                        print(f'  @{qq} op {op:#04x} {extra}')
                        if op in (0x11,): break
