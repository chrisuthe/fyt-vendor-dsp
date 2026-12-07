import sys,re
sys.path.insert(0,r'C:\CodeProjects\wk2-climate\tools')
import dexlib
W=re.compile(r'xp/yinglang/(YLAirControlAct_BNR(\$\d)?|YLTireAct(\$\d)?|YLFunc|XpMrbAirControlAct);')
for d in dexlib.load_apk(sys.argv[1]):
    for n,cdo,svo in d.class_defs():
        if not cdo or not W.search(n): continue
        for m,co,sh in d._class_methods(cdo,with_shorty=True):
            if not co: continue
            L=[]
            for i in d.decode(co):
                if i.op in(0x12,0x13,0x14): L.append('%s=v%d'%(i.const,i.regs[0]))
                elif i.ref and re.search(r'cmd|sendCmd|DATA|PROXY|FinalCanbus|GmConst|sCanbusId',i.ref): L.append(i.ref.split(';.')[-1]+str(i.regs))
            if L: print('##',n.split('/')[-1],m,sh,' '.join(L)[:1300])
