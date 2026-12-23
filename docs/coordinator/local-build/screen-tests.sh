#!/bin/bash
# usage: cd <your worktree> && <this folder>/screen-tests.sh [test class, or class.test ...]
#   screen-tests.sh                                  every screen test (about 8 minutes)
#   screen-tests.sh VariationEditorContentTest       one class (about a minute)
# Runs app/src/androidTest here, with no phone. Run setup.sh first. It finds most mistakes before a push;
# GitHub's emulator is still what decides (README.md, "Screen tests here").
set -uo pipefail
here="$(cd "$(dirname "$0")" && pwd)"
export SCREEN_TESTS_DIR="$here/screen-tests" ROBOLECTRIC_JARS="${ROBOLECTRIC_JARS:-$HOME/.robolectric-jars}"
jar=android-all-instrumented-16-robolectric-13921718-i7.jar
sha=16f1f751643d1d3d5592008846bbdfc1e57cff15e6ec303d26584de3b6ac25ec
if ! echo "$sha  $ROBOLECTRIC_JARS/$jar" | sha256sum -c --status 2>/dev/null; then
  mkdir -p "$ROBOLECTRIC_JARS"
  curl -fsSL -o "$ROBOLECTRIC_JARS/$jar.part" "https://maven-central.storage-download.googleapis.com/maven2/org/robolectric/android-all-instrumented/16-robolectric-13921718-i7/$jar" || { echo "screen-tests: could not download $jar"; exit 1; }
  echo "$sha  $ROBOLECTRIC_JARS/$jar.part" | sha256sum -c --status || { echo "screen-tests: $jar is not the file expected"; exit 1; }
  mv "$ROBOLECTRIC_JARS/$jar.part" "$ROBOLECTRIC_JARS/$jar"
fi
[ -d app/src/androidTest/java ] || { echo "screen-tests: run it from a worktree of this repo"; exit 64; }
# By class name, not file name: PhoneZoneScreensTest.kt holds two classes.
[ $# -gt 0 ] || set -- $(grep -rhoE '^(internal |public )?class [A-Za-z0-9_]+Test\b' app/src/androidTest/java | awk '{print $NF}' | sort -u)
tests=()
for t in "$@"; do
  grep -rqwE "class ${t%%.*}" app/src/androidTest/java || { echo "screen-tests: no screen test class called ${t%%.*}"; exit 64; }
  tests+=(--tests "*.$t")
done
rm -rf app/build/test-results/testDebugUnitTest
"$here/build.sh" -I "$SCREEN_TESTS_DIR/init.gradle" :app:testDebugUnitTest --continue "${tests[@]}"; rc=$?
python3 -I "$here/screen-tests/failures.py" app/build/test-results/testDebugUnitTest "$here/screen-tests/only-here.txt"; found=$?
# A failed test does not fail the build (init.gradle), so a failed build means it did not compile or the run was cut short.
[ $rc = 0 ] || { echo "screen-tests: THE BUILD OR THE TEST RUN DID NOT FINISH ($rc); the list above is not the whole result"; exit $rc; }
exit $found
