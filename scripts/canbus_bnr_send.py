import sys,re
sys.path.insert(0,r'C:\CodeProjects\wk2-climate\tools')
import dexlib
for d in dexlib.load_apk(sys.argv[1]):
    for n,cdo,svo in d.class_defs():
        if not cdo or not re.search(r'YLAirControlAct_BNR(\$2)?;',n): continue
        for m,co,sh in d._class_methods(cdo,with_shorty=True):
            if co and m in('sendCmd','run','onClick'):
                print('##',n[-28:],m)
                for i in d.decode(co): print('  %02x'%i.op,i.regs,i.const if i.const is not None else '',(i.ref or '')[-60:])
