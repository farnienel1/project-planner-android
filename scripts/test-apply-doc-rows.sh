#!/usr/bin/env bash
# Self-test for scripts/apply-doc-rows.py. Builds a tiny checklist and known-issues file in a temporary folder and
# proves the script replaces a row by its first cell or id, inserts a new row in number order, refuses bad row files
# (no heading, missing target, a target outside docs/ or the rulebook mirror, duplicate key or id, ambiguous id,
# header separator, a row with more or fewer cells than its table) without writing, and deletes applied
# files only with --apply.
#
#   bash scripts/test-apply-doc-rows.sh
set -euo pipefail
SCRIPT="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)/apply-doc-rows.py"
WORK="$(mktemp -d)"
trap 'rm -rf "$WORK"' EXIT
pass=0
fail=0
ok() { pass=$((pass + 1)); }
bad() { fail=$((fail + 1)); echo "FAIL: $1"; sed 's/^/    | /' "$WORK/out"; }

setup() {
  rm -rf "$WORK/t"
  mkdir -p "$WORK/t/docs/rows"
  cat >"$WORK/t/docs/CHECK.md" <<'EOF'
# Checklist

| # | Screen | Android |
|---|---|---|
| A1 | One | 🟡 old |
| A3 | Three | ⬜ |

| Proposal | What | Where |
|---|---|---|
| P29 (new, part 1) | first | x |
| P29 (new, part 2) | second | x |
| P40 (new) | forty | x |
EOF
  cat >"$WORK/t/docs/KI.md" <<'EOF'
| # | Issue | Effect | Plan |
|---|---|---|---|
| 1 | one | e | p |
| 5 | five | e | p |
EOF
}
rows() { cat >"$WORK/t/docs/rows/$1"; }
run() { python3 "$SCRIPT" "$@" --root "$WORK/t" >"$WORK/out" 2>&1; }

# 1. Replace by id, replace by exact first cell, insert in number order, both files; --check writes nothing.
setup
rows feature-x.md <<'EOF'
# Rows from branch feature-x

## docs/CHECK.md

| A1 | One | ✅ new |
| A2 | Two | 🟡 new row |
| P29 (new, part 2) | second, changed | x |
| P35 (new) | thirty-five | x |

## docs/KI.md

| 3 | three | e | p |
| 5 | five, changed | e | p |
EOF
before="$(cat "$WORK/t/docs/CHECK.md" "$WORK/t/docs/KI.md")"
if run --check && [ "$before" = "$(cat "$WORK/t/docs/CHECK.md" "$WORK/t/docs/KI.md")" ] && [ -f "$WORK/t/docs/rows/feature-x.md" ]; then ok; else bad "check mode wrote or failed"; fi
if run --apply; then ok; else bad "apply failed"; fi
expected_check='# Checklist

| # | Screen | Android |
|---|---|---|
| A1 | One | ✅ new |
| A2 | Two | 🟡 new row |
| A3 | Three | ⬜ |

| Proposal | What | Where |
|---|---|---|
| P29 (new, part 1) | first | x |
| P29 (new, part 2) | second, changed | x |
| P35 (new) | thirty-five | x |
| P40 (new) | forty | x |'
if [ "$(cat "$WORK/t/docs/CHECK.md")" = "$expected_check" ]; then ok; else bad "checklist result"; diff <(echo "$expected_check") "$WORK/t/docs/CHECK.md" || true; fi
expected_ki='| # | Issue | Effect | Plan |
|---|---|---|---|
| 1 | one | e | p |
| 3 | three | e | p |
| 5 | five, changed | e | p |'
if [ "$(cat "$WORK/t/docs/KI.md")" = "$expected_ki" ]; then ok; else bad "known issues result"; fi
if [ ! -e "$WORK/t/docs/rows/feature-x.md" ]; then ok; else bad "applied file not deleted"; fi
if grep -q '^  OLD | A1 | One | 🟡 old |' "$WORK/out" && grep -q '^  NEW | A1 | One | ✅ new |' "$WORK/out"; then ok; else bad "old and new text not printed"; fi

# expect_refused <name> <file text>: --check fails and nothing changes.
expect_refused() {
  setup
  printf '%s\n' "$2" >"$WORK/t/docs/rows/b.md"
  before="$(cat "$WORK/t/docs/CHECK.md" "$WORK/t/docs/KI.md")"
  if run --apply; then bad "$1: apply passed, expected refusal"; return; fi
  if [ "$before" = "$(cat "$WORK/t/docs/CHECK.md" "$WORK/t/docs/KI.md")" ] && [ -f "$WORK/t/docs/rows/b.md" ]; then ok; else bad "$1: wrote despite refusal"; fi
}
expect_refused "row before heading" '| A1 | One | x |'
expect_refused "missing target" $'## docs/NOPE.md\n\n| A1 | One | x |'
expect_refused "duplicate key" $'## docs/CHECK.md\n\n| A1 | One | x |\n| A1 | One | y |'
expect_refused "ambiguous id" $'## docs/CHECK.md\n\n| P29 | which part? | x |'
expect_refused "header separator" $'## docs/CHECK.md\n\n|---|---|---|\n| A1 | One | x |'
expect_refused "no id" $'## docs/CHECK.md\n\n| Screen | One | x |'
expect_refused "row split over lines" $'## docs/CHECK.md\n\n| A1 | One\n'
expect_refused "no rows" $'## docs/CHECK.md\n\nnothing here'
expect_refused "same row by id twice" $'## docs/KI.md\n\n| 5 | five, a | e | p |\n| ~~5~~ | five, b | e | p |'
expect_refused "new row twice by id" $'## docs/KI.md\n\n| 3 | three, a | e | p |\n| ~~3~~ | three, b | e | p |'
expect_refused "target outside docs" $'## ../CHECK.md\n\n| A1 | One | x |'
# GitHub drops a cell too many and leaves a missing one empty, so both are refused, replaced or new, in each table.
expect_refused "a cell too many" $'## docs/KI.md\n\n| 5 | five | more | e | p |'
if grep -q "the row has 5 cells and its table 4" "$WORK/out"; then ok; else bad "a cell too many: not said"; fi
expect_refused "a cell too few" $'## docs/KI.md\n\n| 5 | five | e |'
expect_refused "a new row with a cell too many" $'## docs/KI.md\n\n| 3 | three | more | e | p |'
expect_refused "a new last row with a cell too few" $'## docs/KI.md\n\n| 9 | nine | e |'
expect_refused "a cell too many in the second table" $'## docs/CHECK.md\n\n| P40 (new) | forty | more | x |'
# A bare | in code ends the cell on GitHub all the same.
expect_refused "a bare | in code" $'## docs/KI.md\n\n| 5 | five `a || b` | e | p |'
if grep -q "inside .code. ends the cell on GitHub" "$WORK/out"; then ok; else bad "a bare | in code: not said"; fi
# An escaped | is text, in words and in code.
setup
printf '%s\n' '## docs/KI.md' '' '| 5 | five \| `a \|\| b` | e | p |' >"$WORK/t/docs/rows/b.md"
if run --apply && grep -qF '| 5 | five \| `a \|\| b` | e | p |' "$WORK/t/docs/KI.md"; then ok; else bad "an escaped | was not read as text"; fi
# Two spellings of one target are one file: both rows are applied, and the same row by id is still refused.
setup
printf '## docs/KI.md\n\n| 1 | one, a | e | p |\n' >"$WORK/t/docs/rows/a.md"
printf '## ./docs//KI.md\n\n| 5 | five, b | e | p |\n' >"$WORK/t/docs/rows/b.md"
if run --apply && grep -q '| 1 | one, a |' "$WORK/t/docs/KI.md" && grep -q '| 5 | five, b |' "$WORK/t/docs/KI.md"; then ok; else bad "two spellings of one target lost a row"; fi
setup
printf '## docs/KI.md\n\n| 5 | five, a | e | p |\n' >"$WORK/t/docs/rows/a.md"
printf '## docs//KI.md\n\n| ~~5~~ | five, b | e | p |\n' >"$WORK/t/docs/rows/b.md"
if run --check; then bad "same row by id under two spellings passed"; else ok; fi

# The mirror exists here, so only the target rule can refuse it.
setup
printf '| # | a |\n|---|---|\n| A1 | x |\n' >"$WORK/t/docs/RULEBOOK.md"
printf '## docs/RULEBOOK.md\n\n| A1 | y |\n' >"$WORK/t/docs/rows/b.md"
if run --apply; then bad "rulebook mirror: apply passed"; elif grep -q '| A1 | x |' "$WORK/t/docs/RULEBOOK.md"; then ok; else bad "rulebook mirror: written"; fi

# 3. Two files may not give the same row, under the same first cell or the same id.
setup
printf '## docs/KI.md\n\n| 5 | five, a | e | p |\n' >"$WORK/t/docs/rows/a.md"
printf '## docs/KI.md\n\n| ~~5~~ | five, b | e | p |\n' >"$WORK/t/docs/rows/b.md"
if run --check; then bad "same row by id in two files passed"; else ok; fi

setup
printf '## docs/KI.md\n\n| 1 | one, a | e | p |\n' >"$WORK/t/docs/rows/a.md"
printf '## docs/KI.md\n\n| 1 | one, b | e | p |\n' >"$WORK/t/docs/rows/b.md"
if run --check; then bad "same row in two files passed"; else ok; fi

# 4. The README is not a row file, and no files is fine.
setup
printf '# How\n\n| A1 | example | x |\n' >"$WORK/t/docs/rows/README.md"
if run --check; then ok; else bad "README read as a row file"; fi

echo "apply-doc-rows self-test: $pass passed, $fail failed"
[ "$fail" -eq 0 ]
