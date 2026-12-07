import sys
sys.path.insert(0, r'C:\CodeProjects\wk2-climate\tools')
import dexlib
for apk in sys.argv[1:]:
    dexes = dexlib.load_apk(apk)
    print('==', apk, len(dexes), 'dex')
    for d in dexes:
        for name, cdo, svo in d.class_defs():
            n = name.lower()
            if ('374' in n) or ('jeep' in n) or ('_pa_' in n and 'car' in n):
                print(name)
