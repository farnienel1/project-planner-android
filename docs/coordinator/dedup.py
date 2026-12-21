import subprocess,sys,re
# usage: dedup.py FILE PREFIXREGEX  (run inside a worktree mid-merge commit: HEAD = merge commit, HEAD^1 = PR, HEAD^2 = main)
f,rx=sys.argv[1],re.compile(sys.argv[2])
def rows(rev):
    try: t=subprocess.run(['git','show',f'{rev}:{f}'],capture_output=True,text=True,check=True).stdout
    except: return {}
    d={}
    for l in t.split('\n'):
        m=rx.match(l)
        if m: d[m.group(0)]=l
    return d
base=subprocess.run(['git','merge-base','HEAD^1','HEAD^2'],capture_output=True,text=True).stdout.strip()
B,O,T=rows(base),rows('HEAD^1'),rows('HEAD^2')
lines=open(f).read().split('\n'); seen={}; out=[]; report=[]
keys=[rx.match(l).group(0) if rx.match(l) else None for l in lines]
from collections import Counter
c=Counter(k for k in keys if k)
for l,k in zip(lines,keys):
    if k and c[k]>1:
        b,o,t=B.get(k),O.get(k),T.get(k)
        keep = t if o==b else o if t==b else None
        if keep is None: report.append(f"BOTH CHANGED {k.strip()}"); out.append(l); continue
        if l!=keep or k in seen: continue
        seen[k]=1; out.append(l)
    else: out.append(l)
open(f,'w').write('\n'.join(out)); print('\n'.join(report) or 'resolved')
