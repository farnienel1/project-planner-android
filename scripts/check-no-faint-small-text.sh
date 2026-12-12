#!/usr/bin/env bash
# Small text must reach WCAG's 4.5:1 contrast (known issue #23). The faint grey Ink3 (PPInk.Ink3, PPInkLight.Ink3 and
# the screen palettes' copies, #7A879B light) is only 3.1–3.6:1 in light mode, so it is kept for icons, chevrons and
# large text, and small text uses Ink2. This guard fails a line that draws text in Ink3, so it can't come back.
#
# What is scanned: every Kotlin file under a src/ folder, except test source sets (src/test*, src/androidTest*,
# src/testFixtures*). A line fails when its code (string literals blanked, "//" comments cut off, comment lines skipped)
# names Ink3 and also has `Text(` or `color =` on it: Text("…", color = PPInk.Ink3), or `color = PPInk.Ink3,` inside a
# Text( … ) or a TextStyle. Icon tints (tint = PPInk.Ink3), backgrounds and borders are not text and pass.
#
# Allowed: a line that ends with the comment `// ink3-ok: <reason>` (large text, 18sp+ or 14sp+ bold, or a disabled
# control, which WCAG exempts). The reason must not be empty. A reviewer checks it.
#
# Limits [Likely]: a colour picked on one line and drawn on another (val c = PPInk.Ink3 … Text(color = c)) is not seen;
# nor is a status tone other than Ink3 (InkContrastTest covers the tokens; review covers the rest).
#
#   bash scripts/check-no-faint-small-text.sh                check the repo
#   bash scripts/check-no-faint-small-text.sh --root DIR     check another tree (the self-test uses it)
#   bash scripts/test-check-no-faint-small-text.sh           prove it fails bad samples and passes good ones
set -euo pipefail
ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
while [ $# -gt 0 ]; do
  case "$1" in
    --root) ROOT="$(cd "$2" && pwd)"; shift 2 ;;
    *) echo "Unknown argument: $1" >&2; exit 2 ;;
  esac
done

files=()
while IFS= read -r -d '' f; do files+=("$f"); done < <(
  find "$ROOT" -type f -name '*.kt' -path '*/src/*' \
    -not -path '*/src/test*' -not -path '*/src/androidTest*' -not -path '*/src/testFixtures*' \
    -not -path '*/build/*' -not -path '*/.git/*' -print0 | sort -z
)

hits="$(
  for f in "${files[@]+"${files[@]}"}"; do
    awk -v path="${f#"$ROOT"/}" '
      {
        raw = $0
        code = raw
        gsub(/"([^"\\]|\\.)*"/, "\"\"", code)      # blank string literals
        sub(/\/\/.*/, "", code)                      # cut a trailing // comment
        trimmed = code; sub(/^[ \t]+/, "", trimmed)
        if (trimmed ~ /^(\*|\/\*)/) next             # KDoc and block comment lines
        if (code !~ /(^|[^A-Za-z0-9_])Ink3([^A-Za-z0-9_]|$)/) next
        if (code !~ /Text\(/ && code !~ /color[ \t]*=/) next
        if (raw ~ /\/\/[ \t]*ink3-ok:[ \t]*[^ \t]/) next
        printf "%s:%d: Ink3 used for text (use Ink2, or end the line with // ink3-ok: <reason> for large text): %s\n", path, FNR, trimmed
      }
    ' "$f"
  done
)"

if [ -n "$hits" ]; then
  echo "$hits"
  echo
  echo "Small text in Ink3 is under 4.5:1 in light mode (known issue #23). Draw it in PPInk.Ink2."
  exit 1
fi
echo "No small text in Ink3 (${#files[@]} files checked)."
