import sys, re
sys.path.insert(0, r'C:\CodeProjects\wk2-climate\tools')
import dexlib
pat = re.compile(sys.argv[2])
for d in dexlib.load_apk(sys.argv[1]):
    for s in d.strs:
        if pat.search(s): print(repr(s[:160]))
