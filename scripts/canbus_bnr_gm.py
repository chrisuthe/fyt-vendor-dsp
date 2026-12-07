import sys,struct,re
sys.path.insert(0,r'C:\CodeProjects\wk2-climate\tools')
import dexlib
def show(d,name,pat):
    for n,cdo,_ in d.class_defs():
        if n==name and cdo:
            for m,co,sh in d._class_methods(cdo,with_shorty=True):
                if co and re.search(pat,m):
                    print('--',n,m,sh)
                    for i in d.decode(co):
                        # raw const-string / ops
                        if i.const is not None or i.ref: print('   %02x'%i.op,i.regs,i.const if i.const is not None else '',i.ref or '')
for d in dexlib.load_apk(sys.argv[1]):
    names=[n for n,_,_ in d.class_defs()]
    print([n for n in names if re.search(r'yinglang|xp/gm|0379',n)][:120])
    show(d,'Lcom/syu/ui/air/Air_0379_BNR_GM;','onDraw')
    show(d,'Lcom/syu/module/canbus/Callback_0379_BNR_XP1_GM;','update')
