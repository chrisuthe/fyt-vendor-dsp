import sys
sys.path.insert(0,r'C:\CodeProjects\wk2-climate\tools')
import dexlib,re
ds=dexlib.load_apk(sys.argv[1])
for d in ds:
    for name,cdo,svo in d.class_defs():
        if 'FinalCanbus' in name and cdo and svo:
            n,j=dexlib.uleb(d.b,svo)
            for f in d._class_static_fields(cdo)[:n]:
                v,j=d.enc_value(j)
                if re.search(r'CTS|Cadillac|CADILLAC|SRX|ATS|XTS|Escalade|KaiDiLa|_GM_|HuiTeng',f) and isinstance(v,int): print(f,v,'base',v&0xffff,'var',v>>16)
    for name,rec in d.records():
        if re.search(r'Air_0379_BNR_GM|Callback_0379_BNR_XP1_GM',name):
            print('##',name,sorted(set(rec['methods'])),rec['sendcmd'][:60],rec['iput'][:40])
