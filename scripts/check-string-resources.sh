#!/usr/bin/env bash
# Android string resources fail the build (aapt2: "Invalid unicode escape sequence" or an unescaped apostrophe)
# when a <string> or <item> holds a bare ' or a backslash that starts no valid escape. Builders here have no
# Android SDK, so this catches it before CI (PR #282's release build failed on "don't" and "day's").
# Write \' or the typographic ’ instead. Text inside double quotes ("...") is left alone, as aapt2 does.
#
#   bash scripts/check-string-resources.sh [--root <folder>]
set -euo pipefail
root="."
if [ "${1:-}" = "--root" ]; then root="$2"; fi
python3 - "$root" <<'PY'
import re, sys, pathlib
root = pathlib.Path(sys.argv[1])
bad = []
tag = re.compile(r'<(string|item)\b[^>]*>(.*?)</\1>', re.S)
for f in sorted(root.glob('**/src/main/res/values*/*.xml')):
    text = f.read_text(encoding='utf-8')
    for m in tag.finditer(text):
        body = m.group(2)
        if body.startswith('"') and body.endswith('"'):
            continue
        line = text.count('\n', 0, m.start()) + 1
        i = 0
        while i < len(body):
            c = body[i]
            if c == '\\':
                nxt = body[i+1:i+2]
                if nxt == 'u':
                    if not re.fullmatch(r'[0-9a-fA-F]{4}', body[i+2:i+6]):
                        bad.append(f"{f}:{line}: bad \\u escape"); break
                    i += 6; continue
                if nxt not in ("'", '"', '\\', 'n', 't', '@', '?', 'r'):
                    bad.append(f"{f}:{line}: backslash starts no valid escape (\\{nxt})"); break
                i += 2; continue
            if c == "'":
                bad.append(f"{f}:{line}: unescaped apostrophe: write \\' or ’"); break
            i += 1
if bad:
    print("String resources that would fail the Android build:")
    print("\n".join(bad))
    sys.exit(1)
print("String resources OK.")
PY
