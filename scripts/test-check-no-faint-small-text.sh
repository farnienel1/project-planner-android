#!/usr/bin/env bash
# Self-test for scripts/check-no-faint-small-text.sh. Writes small Kotlin samples in a temporary folder and proves the
# guard fails each kind of Ink3 text (naming file:line) and passes icon tints, allow-commented lines, comments,
# strings, Ink2 and test source sets.
#
#   bash scripts/test-check-no-faint-small-text.sh
set -euo pipefail
GUARD="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)/check-no-faint-small-text.sh"
WORK="$(mktemp -d)"
trap 'rm -rf "$WORK"' EXIT
pass=0
fail=0
APP="app/src/main/java/x"

put() { rm -rf "$WORK/t"; mkdir -p "$(dirname "$WORK/t/$1")"; printf 'package x\n\n%s\n' "$2" >"$WORK/t/$1"; }
run_guard() { bash "$GUARD" --root "$WORK/t" >"$WORK/out" 2>&1; }
ok() { pass=$((pass + 1)); }
bad() { fail=$((fail + 1)); echo "FAIL: $1"; sed 's/^/    | /' "$WORK/out"; }

# expect_hit <name> <code>: the code (line 3 of Bad.kt) must fail with "Bad.kt:3:".
expect_hit() {
  put "$APP/Bad.kt" "$2"
  if run_guard; then bad "$1: guard passed, expected a hit"; return; fi
  if grep -q "$APP/Bad.kt:3: Ink3 used for text" "$WORK/out"; then ok; else bad "$1: no \"Bad.kt:3:\" line"; fi
}

# expect_clean <name> <path> <code>: the code must pass.
expect_clean() {
  put "$2" "$3"
  if run_guard; then ok; else bad "$1: guard failed, expected clean"; fi
}

expect_hit "Text with Ink3" 'Text("Last updated", color = PPInk.Ink3)'
expect_hit "colour line inside a Text" '    color = PPInk.Ink3,'
expect_hit "screen palette copy" 'Text(label, style = s, color = LeavePalette.Ink3)'
expect_hit "fixed light copy" '    color = PPInkLight.Ink3, modifier = m,'
expect_hit "Ink3 in a branch" 'Text(x, color = if (done) PPInk.Ink3 else PPInk.Ink)'
expect_hit "empty allow reason" 'Text(x, color = PPInk.Ink3) // ink3-ok:'

expect_clean "icon tint" "$APP/Good.kt" 'Icon(Icons.Rounded.Info, contentDescription = null, tint = PPInk.Ink3)'
expect_clean "background" "$APP/Good.kt" 'Box(Modifier.background(PPInk.Ink3))'
expect_clean "Ink2 text" "$APP/Good.kt" 'Text("Last updated", color = PPInk.Ink2)'
expect_clean "allow comment" "$APP/Good.kt" 'Text(value, fontSize = 28.sp, color = PPInk.Ink3) // ink3-ok: 28sp hero number, large text'
expect_clean "line comment" "$APP/Good.kt" '// Text(x, color = PPInk.Ink3) was the old look'
expect_clean "trailing comment" "$APP/Good.kt" 'Text(x, color = PPInk.Ink2) // not PPInk.Ink3'
expect_clean "KDoc line" "$APP/Good.kt" ' * Never Text(color = PPInk.Ink3): use Ink2.'
expect_clean "string" "$APP/Good.kt" 'Text("color = PPInk.Ink3")'
expect_clean "token definition" "$APP/Good.kt" 'val Ink3: Color get() = ppDynamic(PPInkLight.Ink3, Color(0xFF7E8CA5))'
expect_clean "longer name" "$APP/Good.kt" 'Text(x, color = PPInk.Ink30)'
expect_clean "test source set" "app/src/test/java/x/T.kt" 'Text(x, color = PPInk.Ink3)'
expect_clean "androidTest source set" "app/src/androidTest/java/x/T.kt" 'Text(x, color = PPInk.Ink3)'

echo "check-no-faint-small-text self-test: $pass passed, $fail failed."
[ "$fail" -eq 0 ]
