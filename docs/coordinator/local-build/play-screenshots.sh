#!/bin/bash
# usage: cd <your worktree> && docs/coordinator/local-build/play-screenshots.sh
# Draws the phone pictures for Google Play (docs/release/play/screenshots/): the app's own pages with the made-up company in
# play-screenshots/src/test, 1242 x 2208 (414 x 736 dp, 9:16: the shape Play shows in its large rows). Nothing is added to a page or drawn over it.
# Not a test and not part of the app: no CI job runs it. Run setup.sh and then screen-tests.sh once first (it downloads what this needs).
set -uo pipefail
here="$(cd "$(dirname "$0")" && pwd)"
export SCREEN_TESTS_DIR="$here/screen-tests" PLAY_SCREENSHOTS_DIR="$here/play-screenshots" ROBOLECTRIC_JARS="${ROBOLECTRIC_JARS:-$HOME/.robolectric-jars}"
export PLAY_SCREENSHOTS_OUT="${PLAY_SCREENSHOTS_OUT:-$PWD/docs/release/play/screenshots}"
[ -d app/src/androidTest/java ] || { echo "play-screenshots: run it from a worktree of this repo"; exit 64; }
mkdir -p "$PLAY_SCREENSHOTS_OUT"
results=app/build/test-results/testDebugUnitTest
rm -rf "$results"
"$here/build.sh" -I "$SCREEN_TESTS_DIR/init.gradle" -I "$PLAY_SCREENSHOTS_DIR/init.gradle" :app:testDebugUnitTest --tests "playscreenshots.*" || exit $?
# A page that could not be drawn does not fail the build (screen-tests/init.gradle), so it is read here.
python3 -I "$here/screen-tests/failures.py" "$results" /dev/null
