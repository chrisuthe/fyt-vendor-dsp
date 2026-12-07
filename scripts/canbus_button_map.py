import sys,re,struct
sys.path.insert(0,r'C:\CodeProjects\wk2-climate\tools')
import dexlib
W=dexlib.W
names={}
import subprocess
def arsc_ids(): pass
for d in dexlib.load_apk(sys.argv[1]):
    for n,cdo,svo in d.class_defs():
        if not cdo: continue
        if n.endswith('/R$id;') and 'syu' in n and svo:
            k,j=dexlib.uleb(d.b,svo)
            for f in d._class_static_fields(cdo)[:k]:
                v,j=d.enc_value(j)
                if isinstance(v,int): names[v]=f
    for n,cdo,svo in d.class_defs():
        if not cdo: continue
        for m,co,sh in d._class_methods(cdo,with_shorty=True):
            if not co: continue
            if re.search(r'xp/yinglang/(XpMrbAirControlAct|YLAirControlAct_BNR);',n) and m=='onClick':
                b=d.b; nn,=struct.unpack_from('<I',b,co+12); base=co+16; p=0; ins={}
                while p<nn:
                    u0=struct.unpack_from('<H',b,base+2*p)[0]; op=u0&0xff
                    if u0==0x100: p+=4+struct.unpack_from('<H',b,base+2*p+2)[0]*2; continue
                    if u0==0x200: p+=2+struct.unpack_from('<H',b,base+2*p+2)[0]*4; continue
                    ins[p]=(op,u0); p+=W[op]
                def cv(q):
                    op,u0=ins[q]
                    if op==0x12: v=u0>>12; return v-16 if v>7 else v
                    if op==0x13: return struct.unpack_from('<h',b,base+2*q+2)[0]
                for q,(op,u0) in sorted(ins.items()):
                    if op==0x2c:
                        pl=q+struct.unpack_from('<i',b,base+2*q+2)[0]
                        sz=struct.unpack_from('<H',b,base+2*pl+2)[0]
                        ks=struct.unpack_from('<%di'%sz,b,base+2*pl+4); ts=struct.unpack_from('<%di'%sz,b,base+2*pl+4+4*sz)
                        dflt=q+3
                        print('##',n.split('/')[-1])
                        for k,t in zip(ks,ts):
                            seq=[cv(x) for x in sorted(ins) if x>=q+t][:3]
                            print('   ',k,names.get(k),'->',seq)
            s=[i.const for i in d.decode(co) if i.const is not None]
            for off in range(0):pass
        if re.search(r'module/canbus|syu/canbus/|Receiver',n):
            for m,co,sh in d._class_methods(cdo,with_shorty=True):
                if not co: continue
                nn,=struct.unpack_from('<I',d.b,co+12); p=0
                while p<nn:
                    u0=struct.unpack_from('<H',d.b,co+16+2*p)[0]; op=u0&0xff
                    if u0==0x100: p+=4+struct.unpack_from('<H',d.b,co+18+2*p)[0]*2; continue
                    if u0==0x200: p+=2+struct.unpack_from('<H',d.b,co+18+2*p)[0]*4; continue
                    if u0==0x300:
                        ew,sz=struct.unpack_from('<HI',d.b,co+18+2*p); p+=4+(ew*sz+1)//2; continue
                    if op==0x1c:
                        t=d.types[struct.unpack_from('<H',d.b,co+18+2*p)[0]]
                        if re.search(r'XpMrbAirControlAct|YLAirControlAct_BNR',t): print('opened from',n,m,t)
                    p+=W[op]
