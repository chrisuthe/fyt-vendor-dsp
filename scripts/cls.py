import sys, collections
sys.path.insert(0, r'C:\CodeProjects\wk2-climate\tools')
import dexlib
c = collections.Counter()
for d in dexlib.load_apk(sys.argv[1]):
    for name, _, _ in d.class_defs():
        c['/'.join(name.split('/')[:4])] += 1
for k, v in c.most_common(25): print(v, k)
