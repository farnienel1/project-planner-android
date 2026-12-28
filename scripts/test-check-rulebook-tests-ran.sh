#!/usr/bin/env bash
# Proves scripts/check-rulebook-tests-ran.py passes a run in which every core/rulebook test class ran and fails each way
# one can have checked nothing.
set -euo pipefail
here="$(cd "$(dirname "$0")" && pwd)"
tmp="$(mktemp -d)"
trap 'rm -rf "$tmp"' EXIT
rulebook="$tmp/core/rulebook/build/outputs/androidTest-results/connected/debug"
data="$tmp/core/data/build/outputs/androidTest-results/connected/debug"
source="$tmp/core/rulebook/src/androidTest"
skip='<skipped>org.junit.AssumptionViolatedException: not here</skipped>'

fresh() {
  rm -rf "$tmp/core"
  mkdir -p "$rulebook" "$data" "$source"
  printf 'package a.b\n@RunWith(AndroidJUnit4::class)\nclass OneTest {\n    @Test fun x() {}\n    @Test fun y() {}\n}\n' > "$source/OneTest.kt"
  printf 'package a.b\nprivate class Sample\n\ninternal class TwoTest {\n    @get:Rule val r = 1\n    @Test\n    fun z() {}\n}\n' > "$source/TwoTest.kt"
  printf 'package a.b\n// a helper: no @Test here\nclass Helper\n' > "$source/Helper.kt"
  echo '<testsuite><testcase classname="a.b.OneTest" name="x"/><testcase classname="a.b.OneTest" name="y"/><testcase classname="a.b.TwoTest" name="z"/></testsuite>' > "$rulebook/r.xml"
  echo "<testsuite><testcase classname=\"a.c.WriterEmulatorTest\" name=\"w\">$skip</testcase></testsuite>" > "$data/r.xml"
}
run() { python3 "$here/check-rulebook-tests-ran.py" "$tmp" > "$tmp/out" 2>&1; }
passes() { run || { echo "should pass: $1"; cat "$tmp/out"; exit 1; }; grep -qF -- "$2" "$tmp/out" || { echo "does not say it: $1"; cat "$tmp/out"; exit 1; }; }
fails() { if run; then echo "should fail: $1"; cat "$tmp/out"; exit 1; fi; grep -qF -- "$2" "$tmp/out" || { echo "wrong reason: $1"; cat "$tmp/out"; exit 1; }; }

fresh; passes "every class ran; core/data's skipped ones are only listed" "a.c.WriterEmulatorTest: 0 run, 1 skipped"
fresh; sed -i 's#name="y"/>#name="y"><skipped/></testcase>#' "$rulebook/r.xml"; passes "one skipped test of a class that ran" "a.b.OneTest: 1 run, 1 skipped"
fresh; sed -i 's#<testcase classname="a.b.TwoTest" name="z"/>##' "$rulebook/r.xml"; fails "a class that is not in the results" "a.b.TwoTest ran no test (0 skipped)"
fresh; sed -i "s#name=\"z\"/>#name=\"z\">$skip</testcase>#" "$rulebook/r.xml"; fails "a class that was skipped whole" "a.b.TwoTest ran no test (1 skipped)"
fresh; rm "$rulebook/r.xml"; fails "no core/rulebook results, only core/data's" "a.b.OneTest ran no test"
fresh; rm "$rulebook/r.xml" "$data/r.xml"; fails "no results at all" "no result file was written"
fresh; echo '<testsuite><testcase' > "$rulebook/r2.xml"; fails "a half-written result file" "unreadable result file"
fresh; rm "$source/OneTest.kt" "$source/TwoTest.kt"; fails "the tests moved to another folder" "no test class found"
echo "check-rulebook-tests-ran self-test OK."
