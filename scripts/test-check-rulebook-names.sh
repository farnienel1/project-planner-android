#!/usr/bin/env bash
# Self-test for scripts/check-rulebook-names.sh. Copies the app's Kotlin and the list of packed names to a temporary
# folder, breaks the copy in one way at a time and proves the check fails with the right reason.
#
#   bash scripts/test-check-rulebook-names.sh
set -euo pipefail
here="$(cd "$(dirname "$0")" && pwd)"
tmp="$(mktemp -d)"
trap 'rm -rf "$tmp"' EXIT
rules=core/rulebook/src/main/java/us/projectplanner/android/rulebook
data=core/data/src/main/java/us/projectplanner/android/data
claims=app/src/main/java/us/projectplanner/android/ui/pay/claims/ClaimsController.kt

fresh() {
  rm -rf "$tmp/t"
  mkdir -p "$tmp/t"
  (cd "$here/.." && find core/rulebook/src/main core/data/src/main app/src/main \( -name '*.kt' -o -name canonical-manifest.json \) -print0 |
    xargs -0 cp --parents -t "$tmp/t")
}
run() { bash "$here/check-rulebook-names.sh" --root "$tmp/t" > "$tmp/out" 2>&1; }
passes() { run || { echo "should pass: $1"; cat "$tmp/out"; exit 1; }; }
fails() { if run; then echo "should fail: $1"; cat "$tmp/out"; exit 1; fi; grep -qF -- "$2" "$tmp/out" || { echo "wrong reason: $1"; cat "$tmp/out"; exit 1; }; }
add() { printf '%s\n' "$2" >> "$tmp/t/$1"; }
# swap <file> <old> <new>: the old text must be there, so a case cannot quietly test nothing.
swap() { grep -qF -- "$2" "$tmp/t/$1" || { echo "the sample text is gone from $1: $2"; exit 1; }; sed -i "s/$2/$3/" "$tmp/t/$1"; }

fresh; passes "the app as it is"
fresh; add "$rules/OvertimeRules.kt" 'suspend fun RulebookEngine.x() = constant("NOT_THERE")'; fails "a name that is not packed" ": NOT_THERE"
fresh; add "$rules/OvertimeRules.kt" 'suspend fun RulebookEngine.x(on: Boolean) = constant(if (on) "NOT_THERE" else "ALSO_NOT")'; fails "one of two names is not packed" ": ALSO_NOT"

# A helper that only passes its text on, and is in no list.
fresh; add "$rules/OvertimeRules.kt" 'private suspend fun RulebookEngine.fresh(name: String): String? = constant(name).valueOrNull().textOf()'; fails "a new helper" "fresh (its text 1 goes to constant)"
fresh; add "$rules/OvertimeRules.kt" 'private suspend fun RulebookEngine.fresh(row: JsonObject, name: String): String? {
    return call(function = name, args(row)).valueOrNull().textOf()
}'; fails "a new helper with the name second" "fresh (its text 2 goes to call)"
fresh; add "$rules/OvertimeRules.kt" 'private suspend fun RulebookEngine.outer(name: String): String? = inner(name)
private suspend fun RulebookEngine.inner(name: String): String? = constant(name).valueOrNull().textOf()'; fails "a helper of a new helper" "outer (its text 1 goes to inner)"
fresh; add "$rules/AddUserRules.kt" 'fun title(text: String) = text.trim()'; passes "a function that asks the engine nothing"

# The helpers of one file: each name given to them is read there, and only there.
fresh; add "$rules/AddUserRules.kt" 'suspend fun RulebookEngine.x() = text("NOT_THERE")'; fails "a name given to a helper of this file" ": NOT_THERE"
fresh; add "$rules/OvertimeRules.kt" 'fun x(row: JsonObject) = row.text("aField")'; passes "the same word in another file reads a field"
fresh; add "$data/OwnSheetChanges.kt" 'private suspend fun x() = words("OWN_SHEET_X", "OWN_SHEET_Y", "OWN_SHEET_Z")'; fails "the third name given to one helper" ": OWN_SHEET_Z"
fresh; swap "$claims" '"EXPENSE_ADD_LABEL"' '"EXPENSE_ADD_LABLE"'; fails "the second of two names given to a local helper" ": EXPENSE_ADD_LABLE"
fresh; swap "$rules/WarningsWaitRules.kt" 'RulebookEngine.seconds(name: String)' 'RulebookEngine.seconds(name: Int)'; fails "a listed helper that is one no more" "WarningsWaitRules.kt: seconds, text 1"
echo "check-rulebook-names self-test OK."
