import sys,re,struct
sys.path.insert(0,r'C:\CodeProjects\wk2-climate\tools')
import dexlib
for d in dexlib.load_apk(sys.argv[1]):
    for n,cdo,svo in d.class_defs():
        if not cdo: continue
        for m,co,sh in d._class_methods(cdo,with_shorty=True):
            if not co: continue
            if re.search(r'YLAirControlAct_BNR;',n) and m=='sendCmd':
                nn,=struct.unpack_from('<I',d.b,co+12); p=co+16; end=p+2*nn
                while p<end:
                    u0=struct.unpack_from('<H',d.b,p)[0]
                    if u0&0xff==0x16: print('release delay ms',struct.unpack_from('<h',d.b,p+2)[0])
                    p+=2*dexlib.W[u0&0xff]
            if re.search(r'xp/yinglang/(XpMrbAirControlAct|YLAirControlAct_LYDD);',n) and m in('onClick','sendCmd','onTouch','setCmd'):
                print('##',n.split('/')[-1],m,sh); print('   ',' '.join('%s%s'%(i.const if i.const is not None else '',(i.ref or '').split(';.')[-1]+str(i.regs) if i.ref else '') for i in d.decode(co) if i.const is not None or i.ref))
        for m,co,sh in d._class_methods(cdo,with_shorty=True):
            if co:
                for i in d.decode(co):
                    if i.ref and i.ref.startswith('Lcom/syu/carinfo/xp/yinglang/YLFunc;.CAR_AIR_CONTROL'): print('caller',n,m)
