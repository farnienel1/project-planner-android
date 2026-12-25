#!/usr/bin/env bash
# A text box drawn with BasicTextField must name its typing cursor's colour. Compose's own default (`cursorBrush`) is
# black, so on a dark card the cursor cannot be seen and the person cannot tell where they are typing (My profile,
# Change password, Edit user, 25 Dec 2026). The app's boxes pass `cursorBrush = SolidColor(PPInk.Blue)`, or white on
# the navy bar. Material's OutlinedTextField and TextField take theirs from the theme and are not looked at.
#
# What is scanned: every Kotlin file under a src/ folder, except test source sets (src/test*, src/androidTest*,
# src/testFixtures*). Each `BasicTextField(` call is read to its closing bracket, over as many lines as it takes, with
# string literals blanked and comments left out; it fails when `cursorBrush =` is not in it.
#
# Limits [Likely]: the colour itself is not checked (cursorBrush = SolidColor(Color.Black) passes; review covers it);
# nor is an argument list passed on by another function.
#
#   bash scripts/check-text-cursor.sh                check the repo
#   bash scripts/check-text-cursor.sh --root DIR     check another tree (the self-test uses it)
#   bash scripts/test-check-text-cursor.sh           prove it fails bad samples and passes good ones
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
    grep -q 'BasicTextField' "$f" || continue
    awk -v path="${f#"$ROOT"/}" '
      function report() {
        printf "%s:%d: BasicTextField without cursorBrush: its cursor is black, and cannot be seen on a dark card (add cursorBrush = SolidColor(PPInk.Blue))\n", path, start
      }
      # Reads the rest of an open call on this line; depth 0 is its closing bracket. Gives back what follows it.
      function read_call(text,    i, c) {
        for (i = 1; i <= length(text); i++) {
          c = substr(text, i, 1)
          if (c == "(") depth++
          else if (c == ")" && --depth == 0) {
            if ((call substr(text, 1, i)) !~ /(^|[^A-Za-z0-9_])cursorBrush[ \t]*=/) report()
            inside = 0
            return substr(text, i + 1)
          }
        }
        call = call text " "
        return ""
      }
      {
        code = $0
        gsub(/"([^"\\]|\\.)*"/, "\"\"", code)        # blank string literals
        sub(/\/\/.*/, "", code)                        # cut a trailing // comment
        trimmed = code; sub(/^[ \t]+/, "", trimmed)
        if (trimmed ~ /^(\*|\/\*)/) next               # KDoc and block comment lines
        if (inside) code = read_call(code)
        while (!inside && match(code, /(^|[^A-Za-z0-9_])BasicTextField[ \t]*\(/)) {
          code = substr(code, RSTART + RLENGTH - 1)    # from the opening bracket
          inside = 1; depth = 0; call = ""; start = FNR
          code = read_call(code)
        }
      }
      END { if (inside) report() }                     # a call that never closed: not read, so not passed
    ' "$f"
  done
)"

if [ -n "$hits" ]; then
  echo "$hits"
  echo
  echo "Name the typing cursor's colour on every BasicTextField, or it cannot be seen in dark mode."
  exit 1
fi
echo "Every BasicTextField names its cursor's colour (${#files[@]} files checked)."
