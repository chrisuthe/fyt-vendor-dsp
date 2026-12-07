import sys, re
sys.path.insert(0, r'C:\CodeProjects\wk2-climate\tools')
import dexlib
pat = re.compile(sys.argv[2])
n = 0
for d in dexlib.load_apk(sys.argv[1]):
    for name, _, _ in d.class_defs():
        n += 1
        if pat.search(name): print(name)
print('total classes', n, file=sys.stderr)
