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

# A skipped test checked nothing: only the ones on the script's own list may be, and none counts as one that ran.
skip='<skipped>org.junit.AssumptionViolatedException: no emulators here</skipped>'
two="$tmp/parts/app-ui-test-reports-1/r.xml"
# also <package> <class> <test>: that class is in the source, and part 1's results say its test was skipped.
also() {
  printf 'package %s\nclass %s {\n    @Test fun %s() {}\n}\n' "$1" "$2" "$3" > "$tmp/src/$2.kt"
  sed -i "s#</testsuite>#<testcase classname=\"$1.$2\" name=\"$3\">$skip</testcase></testsuite>#" "$two"
}
says() { grep -qF -- "$2" "$tmp/out" || { echo "does not say it: $1"; cat "$tmp/out"; exit 1; }; }
app=us.projectplanner.android
fresh; echo "<testsuite><testcase classname=\"a.b.OneTest\" name=\"y\"/><testcase classname=\"a.b.TwoTest\" name=\"z\">$skip</testcase></testsuite>" > "$two"
fails "a class that was skipped whole" "skipped: a.b.TwoTest.z (org.junit.AssumptionViolatedException: no emulators here)"; says "it ran nothing" "no test ran from"
fresh; echo "<testsuite><testcase classname=\"a.b.OneTest\" name=\"y\"><skipped/></testcase><testcase classname=\"a.b.TwoTest\" name=\"z\"/></testsuite>" > "$two"; fails "one skipped test of a class that ran" "skipped: a.b.OneTest.y (no reason given)"
fresh; also "$app.walk" WalkOperativeTest steps; passes "the walk, skipped here"; says "skipped is counted apart" "Total: 3 tests run in 2 classes, 1 skipped"
fresh; also "$app.walking" OtherTest steps; fails "a package whose name only begins like the walk's" "skipped: $app.walking.OtherTest.steps"
fresh; also "$app.ui.auth" SignInContentTest withTheKeyboardOpenSignInScrollsAboveItAndCanBeTapped; passes "the keyboard test where no keyboard comes up"
fresh; also "$app.ui.auth" SignInContentTest anotherTest; fails "another test of the keyboard test's class" "skipped: $app.ui.auth.SignInContentTest.anotherTest"
fresh; echo "<testsuite><testcase classname=\"$app.walk.WalkOperativeTest\" name=\"steps\">$skip</testcase></testsuite>" > "$two"; fails "a part with nothing but skips" "part 1 ran no test: all 1 were skipped"
echo "check-app-test-parts self-test OK."
