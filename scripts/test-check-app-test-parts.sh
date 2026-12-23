#!/usr/bin/env bash
# Proves scripts/check-app-test-parts.py passes a complete split and fails each way a split can lose a test.
set -euo pipefail
here="$(cd "$(dirname "$0")" && pwd)"
tmp="$(mktemp -d)"
trap 'rm -rf "$tmp"' EXIT

fresh() {
  rm -rf "$tmp/parts" "$tmp/src"
  mkdir -p "$tmp/parts/app-ui-test-reports-0" "$tmp/parts/app-ui-test-reports-1" "$tmp/src"
  printf 'matrix:\n  shard: [0, 1]\nenv:\n  SHARDS: 2\n' > "$tmp/w.yml"
  printf 'package a.b\nclass OneTest {\n    @Test fun x() {}\n    @Test fun y() {}\n}\n' > "$tmp/src/OneTest.kt"
  printf 'package a.b\nclass TwoTest {\n    @get:Rule val r = 1\n    @Test\n    fun z() {}\n}\n' > "$tmp/src/TwoTest.kt"
  printf 'package a.b\n// a helper: no @Test here\nclass Helper\n' > "$tmp/src/Helper.kt"
  echo '<testsuite><testcase classname="a.b.OneTest" name="x"/></testsuite>' > "$tmp/parts/app-ui-test-reports-0/r.xml"
  echo '<testsuite><testcase classname="a.b.OneTest" name="y"/><testcase classname="a.b.TwoTest" name="z"/></testsuite>' > "$tmp/parts/app-ui-test-reports-1/r.xml"
}
run() { python3 "$here/check-app-test-parts.py" "$tmp/parts" "$tmp/src" "$tmp/w.yml" > "$tmp/out" 2>&1; }
passes() { run || { echo "should pass: $1"; cat "$tmp/out"; exit 1; }; }
fails() { if run; then echo "should fail: $1"; cat "$tmp/out"; exit 1; fi; grep -q "$2" "$tmp/out" || { echo "wrong reason: $1"; cat "$tmp/out"; exit 1; }; }

fresh; passes "a complete split"
fresh; rm -r "$tmp/parts/app-ui-test-reports-1"; fails "a missing part" "part 1 has no results"
fresh; echo '<testsuite/>' > "$tmp/parts/app-ui-test-reports-0/r.xml"; fails "a part that ran nothing" "part 0 has no results"
fresh; echo '<testsuite><testcase classname="a.b.OneTest" name="y"/></testsuite>' > "$tmp/parts/app-ui-test-reports-1/r.xml"; fails "a test class no part ran" "no test ran from .*TwoTest.kt"
fresh; echo '<testsuite><testcase classname="a.b.TwoTest" name="z"/></testsuite>' > "$tmp/parts/app-ui-test-reports-0/r.xml"; fails "a test in two parts" "ran in parts"
fresh; echo '<testsuite><testcase classname="a.b.OneTest" name="x"><failure>no</failure></testcase></testsuite>' > "$tmp/parts/app-ui-test-reports-0/r.xml"; fails "a failed test" "failed: a.b.OneTest.x"
fresh; sed -i 's/SHARDS: 2/SHARDS: 3/' "$tmp/w.yml"; fails "more parts asked for than run" "SHARDS is 3"
echo "check-app-test-parts self-test OK."
