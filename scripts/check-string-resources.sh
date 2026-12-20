#!/usr/bin/env bash
# Android string resources fail the build (aapt2: "Invalid unicode escape sequence" or an unescaped apostrophe)
# when a <string> or <item> holds a bare ' outside double quotes, or a \u that is not followed by 4 hex digits.
# Builders here have no Android SDK, so this catches it before CI (PR #282's release build failed on "don't" and
# "day's"). Write \' or the typographic ’ instead. Text inside unescaped double quotes and inline markup tags
# (<b>, <a href='x'>) are left alone, as aapt2 does; other backslash escapes keep their character, as aapt2 does.
#
#   bash scripts/check-string-resources.sh [--root <folder>]   # exit 0 OK, 1 bad strings, 2 usage
#   bash scripts/check-string-resources.sh --self-test
set -euo pipefail
root="."; selftest=0
while [ $# -gt 0 ]; do
  case "$1" in
    --root) [ $# -ge 2 ] || { echo "--root needs a folder" >&2; exit 2; }; root="$2"; shift 2 ;;
    --self-test) selftest=1; shift ;;
    *) echo "Unknown option: $1" >&2; exit 2 ;;
  esac
done
[ -d "$root" ] || { echo "No such folder: $root" >&2; exit 2; }
python3 - "$root" "$selftest" <<'PY'
import re, sys, pathlib

TAG = re.compile(r'<(string|item)(?=[\s>])[^>]*>(.*?)</\1\s*>', re.S)
COMMENT = re.compile(r'<!--.*?-->', re.S)
CDATA = re.compile(r'<!\[CDATA\[.*?\]\]>', re.S)

def problems(text):
    """(line, message) for each <string>/<item> body aapt2 would refuse."""
    out = []
    blank = lambda m: re.sub(r'[^\n]', ' ', m.group(0))   # keep line numbers
    text = COMMENT.sub(blank, text)
    text = CDATA.sub(blank, text)
    for m in TAG.finditer(text):
        body = m.group(2)
        line = text.count('\n', 0, m.start()) + 1
        quoted = False
        i = 0
        while i < len(body):
            c = body[i]
            if c == '\\':
                if body[i+1:i+2] == 'u':
                    if not re.fullmatch(r'[0-9a-fA-F]{4}', body[i+2:i+6]):
                        out.append((line, "bad \\u escape (needs 4 hex digits)")); break
                    i += 6; continue
                i += 2; continue
            if c == '"':
                quoted = not quoted
            elif c == '<' and not quoted:
                end = body.find('>', i)
                if end != -1:
                    i = end + 1; continue
            elif c == "'" and not quoted:
                out.append((line, "unescaped apostrophe: write \\' or ’")); break
            i += 1
    return out

def self_test():
    ok = [
        '<string name="a">don\\\'t</string>', '<string name="a">"don\'t"</string>',
        '<string name="a">Say "don\'t" now</string>', '<string name="a">\n    "don\'t"\n</string>',
        '<string name="a">Tap <a href=\'x\'>here</a></string>', '<string name="a">\\u00A3 %1$s \\@ \\? \\n \\t \\# \\\\</string>',
        '<string name="a"><![CDATA[it\'s]]></string>', '<!-- <string name="a">it\'s</string> -->',
        '<string-array name="a"><item>"don\'t"</item></string-array><string name="b">ok</string>',
        '<plurals name="a"><item quantity="one">%d day\\\'s</item></plurals>',
        '<string name="a" translatable="false" tools:ignore="X">it’s</string>',
    ]
    bad = [
        '<string name="a">don\'t</string>', '<string name="a">\\u12</string>',
        '<plurals name="a"><item quantity="one">day\'s</item></plurals>',
        '<string-array name="a"><item>it\'s</item></string-array>',
        '<string name="a">"ok" but it\'s</string>',
    ]
    fails = [s for s in ok if problems(s)] + [s for s in bad if not problems(s)]
    for s in fails: print("self-test wrong on:", s)
    print("Self-test", "failed." if fails else "passed.")
    sys.exit(1 if fails else 0)

if sys.argv[2] == "1":
    self_test()
root = pathlib.Path(sys.argv[1])
bad = []
for f in sorted(root.glob('**/src/*/res/values*/*.xml')):
    for line, msg in problems(f.read_text(encoding='utf-8')):
        bad.append(f"{f}:{line}: {msg}")
if bad:
    print("String resources that would fail the Android build:")
    print("\n".join(bad))
    sys.exit(1)
print("String resources OK.")
PY
