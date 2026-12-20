import os,re,sys,collections
root=sys.argv[1]; seen=collections.defaultdict(list)
pat=re.compile(r'^(?:internal |private |public )?(?:data |sealed |enum |abstract |open )*(?:class|interface|object|typealias) (\w+)',re.M)
for d,_,fs in os.walk(root):
    if '/build/' in d or '/.git' in d: continue
    for f in fs:
        if not f.endswith('.kt'): continue
        p=os.path.join(d,f); s=open(p,errors='ignore').read()
        m=re.search(r'^package ([\w.]+)',s,re.M)
        if not m: continue
        src='test' if '/src/test/' in p else 'androidTest' if '/src/androidTest/' in p else 'main'
        for n in pat.findall(s):
            # private top-level classes are file-scoped
            line=re.search(r'^.*\b(?:class|interface|object|typealias) '+n+r'\b',s,re.M).group(0)
            if line.startswith('private'): continue
            seen[(m.group(1),src,n)].append(os.path.relpath(p,root))
for k,v in seen.items():
    if len(set(v))>1: print(k,v)
