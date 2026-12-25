#!/usr/bin/env bash
# Self-test for scripts/check-text-cursor.sh. Writes small Kotlin samples in a temporary folder and proves the guard
# fails a BasicTextField or BasicSecureTextField with no cursorBrush (naming file:line) and passes one that has it, other
# text boxes, comments, strings, single characters, imports and test source sets.
#
#   bash scripts/test-check-text-cursor.sh
set -euo pipefail
GUARD="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)/check-text-cursor.sh"
WORK="$(mktemp -d)"
trap 'rm -rf "$WORK"' EXIT
pass=0
fail=0
APP="app/src/main/java/x"

put() { rm -rf "$WORK/t"; mkdir -p "$(dirname "$WORK/t/$1")"; printf 'package x\n\n%s\n' "$2" >"$WORK/t/$1"; }
run_guard() { bash "$GUARD" --root "$WORK/t" >"$WORK/out" 2>&1; }
ok() { pass=$((pass + 1)); }
bad() { fail=$((fail + 1)); echo "FAIL: $1"; sed 's/^/    | /' "$WORK/out"; }

# expect_hit <name> <code> [line] [box]: the code (from line 3 of Bad.kt) must fail once, with "Bad.kt:<line>: <box>" (3 and
# BasicTextField if not given).
expect_hit() {
  put "$APP/Bad.kt" "$2"
  if run_guard; then bad "$1: guard passed, expected a hit"; return; fi
  if grep -q "$APP/Bad.kt:${3:-3}: ${4:-BasicTextField} without cursorBrush" "$WORK/out" && [ "$(grep -c 'without cursorBrush' "$WORK/out")" -eq 1 ]; then ok
  else bad "$1: not one \"Bad.kt:${3:-3}:\" line"; fi
}

# expect_clean <name> <path> <code>: the code must pass.
expect_clean() {
  put "$2" "$3"
  if run_guard; then ok; else bad "$1: guard failed, expected clean"; fi
}

expect_hit "one line" 'BasicTextField(value, onChange)'
expect_hit "several lines" $'BasicTextField(\n    value = value,\n    onValueChange = { if (ok(it)) { typed = it } },\n    modifier = Modifier.testTag(tag),\n)'
expect_hit "cursorBrush only in a comment" $'BasicTextField(\n    value = value,\n    // cursorBrush = SolidColor(PPInk.Blue),\n    onValueChange = onChange,\n)'
expect_hit "cursorBrush only in a string" 'BasicTextField(value, onChange, Modifier.testTag("cursorBrush = x"))'
expect_hit "cursorBrush only after the call" $'BasicTextField(value, onChange)\nBox(cursorBrush = SolidColor(c))'
expect_hit "the second of two" $'BasicTextField(value, onChange, cursorBrush = b)\nBasicTextField(value, onChange)' 4
expect_hit "a bracket in a string" 'BasicTextField(value, onChange, Modifier.testTag(")")); Box(cursorBrush = b)'
expect_hit "a closing bracket as a character" "BasicTextField(value, { if (it.last() != ')') onChange(it) }); Box(cursorBrush = b)"
expect_hit "a quote as a character" "BasicTextField(value, { it.trim('\"') }); Box(tag(\"a\"), cursorBrush = b)"
expect_hit "a password box" $'BasicSecureTextField(\n    state = state,\n    modifier = Modifier.testTag(tag),\n)' 3 BasicSecureTextField
expect_hit "a call that never closes" $'BasicTextField(\n    value = value,'

expect_clean "one line with it" "$APP/Good.kt" 'BasicTextField(value, onChange, cursorBrush = SolidColor(PPInk.Blue))'
expect_clean "several lines with it" "$APP/Good.kt" $'BasicTextField(\n    value = value,\n    onValueChange = { typed = it },\n    cursorBrush = SolidColor(PPInk.Blue),\n    decorationBox = { inner -> Box { inner() } },\n)'
expect_clean "a password box with it" "$APP/Good.kt" 'BasicSecureTextField(state, cursorBrush = SolidColor(PPInk.Blue))'
expect_clean "an opening bracket as a character" "$APP/Good.kt" "BasicTextField(value, { it.substringBefore('(') }, cursorBrush = b)"
expect_clean "characters written with a backslash" "$APP/Good.kt" "BasicTextField(value, { it.trim('\\'', '\\u0028', '\"') }, cursorBrush = b)"
expect_clean "a Material password box" "$APP/Good.kt" 'OutlinedSecureTextField(state = state)'
expect_clean "a Material box" "$APP/Good.kt" 'OutlinedTextField(value = value, onValueChange = onChange)'
expect_clean "an import" "$APP/Good.kt" 'import androidx.compose.foundation.text.BasicTextField'
expect_clean "a line comment" "$APP/Good.kt" '// BasicTextField(value, onChange) draws a black cursor'
expect_clean "a KDoc line" "$APP/Good.kt" ' * As BasicTextField(value, onChange).'
expect_clean "a longer name" "$APP/Good.kt" 'MyBasicTextField(value, onChange)'
expect_clean "test source set" "app/src/test/java/x/T.kt" 'BasicTextField(value, onChange)'
expect_clean "androidTest source set" "app/src/androidTest/java/x/T.kt" 'BasicTextField(value, onChange)'

echo "check-text-cursor self-test: $pass passed, $fail failed."
[ "$fail" -eq 0 ]
