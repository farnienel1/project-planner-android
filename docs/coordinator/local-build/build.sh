#!/bin/bash
# usage: cd <your worktree> && <this folder>/build.sh [gradle tasks and options]
# With no tasks: compiles the app, the unit tests and the emulator tests, and runs every unit test.
# One build at a time (4 cores, 15 GB): a second one waits its turn.
set -uo pipefail
here="$(cd "$(dirname "$0")" && pwd)"
export ANDROID_HOME="${ANDROID_HOME:-/opt/android-sdk}"
[ -x ./gradlew ] || { echo "build: run it from a worktree that has gradlew"; exit 64; }
[ -d "$ANDROID_HOME/platforms" ] || { echo "build: run setup.sh first"; exit 64; }
[ $# -gt 0 ] || set -- --continue testDebugUnitTest :core:data:compileDebugAndroidTestKotlin :core:rulebook:compileDebugAndroidTestKotlin :app:compileDebugAndroidTestKotlin
exec 9>"${TMPDIR:-/tmp}/pp-build.lock"
flock -n 9 || { echo "build: waiting for another build, $(date -u +%H:%M:%S)"; flock 9; }
echo "build: started $(date -u +%H:%M:%S)"
./gradlew --console=plain -I "$here/cloud.init.gradle.kts" "$@" 9>&-
rc=$?; echo "build: ended with $rc, $(date -u +%H:%M:%S)"; exit $rc
