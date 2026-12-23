#!/usr/bin/env python3
"""Lists the failed tests, grouped by reason, and sets aside those known to fail only without a phone."""
import collections, glob, re, sys, xml.etree.ElementTree as ET

known = {l.split('#')[0].strip() for l in open(sys.argv[2], encoding='utf-8')} - {''}
total, here_only, new = 0, [], collections.defaultdict(list)
for path in glob.glob(sys.argv[1] + '/*.xml'):
    for case in ET.parse(path).getroot().iter('testcase'):
        total += 1
        bad = case.find('failure') if case.find('failure') is not None else case.find('error')
        if bad is None:
            continue
        name = case.get('classname').split('.')[-1] + '.' + case.get('name')
        if name in known:
            here_only.append(name)
            continue
        why = re.sub(r'\s+', ' ', bad.get('message') or bad.text or '')
        new[re.sub(r"'[^']*'|\d+", '#', why)[:110]].append((name, why))
count = sum(map(len, new.values()))
print(f'{total} tests: {total - count - len(here_only)} passed, {count} failed, {len(here_only)} fail only here')
for group in sorted(new.values(), key=len, reverse=True):
    print(f'\n{len(group)} x {group[0][1][:400]}')
    for name, _ in group:
        print('   ' + name)
sys.exit(1 if count or not total else 0)
