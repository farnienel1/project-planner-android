#!/usr/bin/env bash
# One part of the whole-app walk (.github/workflows/whole-app-walk.yml), inside its emulator step with the Firebase
# emulators running: puts the app and its tests on the phone, seeds the invented company, runs the part, and starts it
# again after a crash (the test goes on with the step after the one that crashed). Pulls the pictures and the table to
# app/build/walk after every start. Fails when a step found something wrong or the part did not get to its end.
#
#   scripts/whole-app-walk.sh <test class> <test method> [only these steps, as "31;33"] [light or dark]
set -uo pipefail
class="us.projectplanner.android.walk.$1"
method="$2"
only="${3:-}"
look="${4:-light}"
app=us.projectplanner.android
runner="$app.test/$app.walk.WalkRunner"
out=app/build/walk
mkdir -p "$out"

call() { timeout 60 adb "$@"; }
# The run prints OK or the failure; `instrument` itself always ends with 0.
run() { timeout 1500 adb shell "am instrument -w ${only:+-e only '$only'} -e look '$look' -e class '$class#$1' $runner" 2>&1 | tr -d '\r' | tee -a "$out/instrument.txt"; }

# Safety first: the APK must be the walk's own, holding the invented Firebase project and no other.
aapt2=$(ls "${ANDROID_HOME:-/usr/local/lib/android/sdk}"/build-tools/*/aapt2 | tail -1)
project=$("$aapt2" dump resources app/build/outputs/apk/debug/app-debug.apk | grep -A1 'string/project_id$' | sed -n 's/.*"\(.*\)".*/\1/p')
if [ "$project" != demo-pp-walk ]; then
  echo "::error::This APK is not built for the walk (its Firebase project is not demo-pp-walk). Nothing was run."
  exit 1
fi

# Before anything of the app is on the phone: nothing on it reaches more than the emulators, and that is proved, or the job
# stops here. (This also makes adb root, which the pull below needs.)
scripts/whole-app-walk-lock.sh shut 2>&1 | tee "$out/lock.txt"
[ "${PIPESTATUS[0]}" -eq 0 ] || exit 1
timeout 180 adb install -r -t app/build/outputs/apk/debug/app-debug.apk || exit 1
timeout 180 adb install -r -t app/build/outputs/apk/androidTest/debug/app-debug-androidTest.apk || exit 1
call shell pm grant "$app" android.permission.POST_NOTIFICATIONS || true
# The camera app's own permissions, as somebody who has used it before: its first-start questions are not the walk's.
for permission in CAMERA RECORD_AUDIO ACCESS_COARSE_LOCATION ACCESS_FINE_LOCATION; do
  call shell pm grant com.android.camera2 "android.permission.$permission" >/dev/null 2>&1 || true
done
class_seed=us.projectplanner.android.walk.WholeAppWalkTest
timeout 300 adb shell am instrument -w -e class "$class_seed#seed" "$runner" 2>&1 | tr -d '\r' | tee "$out/seed.txt"
grep -q '^OK (1 test)' "$out/seed.txt" || { echo "::error::The invented company could not be put into the Firebase emulators"; exit 1; }

for start in 1 2 3 4 5 6 7 8 9 10; do
  scripts/whole-app-walk-lock.sh still 2>&1 | tee -a "$out/lock.txt"
  [ "${PIPESTATUS[0]}" -eq 0 ] || exit 1
  echo "== $class#$method, start $start"
  run "$method"
  call shell am force-stop "$app" || true
  timeout 180 adb pull "/sdcard/Android/data/$app/files/walk/." "$out/" >/dev/null 2>&1 || timeout 180 adb pull "/data/media/0/Android/data/$app/files/walk/." "$out/" || true
  ls "$out"/*/finished >/dev/null 2>&1 && break
done
# The steps that stop the app itself, from here instead of from a test inside it.
if [ "$1" = WalkAdminHandTest ]; then timeout 1500 python3 scripts/whole-app-walk-hand.py "$out" || true; fi
call shell logcat -b crash -d -v time > "$out/crashes.txt" 2>/dev/null || true
python3 scripts/whole-app-walk-table.py "$out"
