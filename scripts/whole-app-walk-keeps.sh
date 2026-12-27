#!/usr/bin/env bash
# For the walk on a shrunk app (`-PwalkShrunk`): writes app/src/walk/kept-for-the-walk.pro, R8's keep rules for exactly what the
# walk's own tests call in the app and its libraries. Whatever only the app itself calls is left to the release build's rules,
# so a class they wrongly take out or rename still shows as a fault on the walk.
#
#   ./gradlew -PwholeAppWalk :app:assembleDebug :app:assembleDebugAndroidTest :app:walkAppClasspath
#   scripts/whole-app-walk-keeps.sh
set -euo pipefail
cd "$(dirname "${BASH_SOURCE[0]}")/.."
sdk="${ANDROID_HOME:-/usr/local/lib/android/sdk}"
platform=$(ls -d "$sdk"/platforms/android-37* | sort -V | tail -1)
# R8 comes inside the Android Gradle plugin's builder.
r8=$(find "${GRADLE_USER_HOME:-$HOME/.gradle}/caches" -name 'builder-[0-9]*.jar' -path '*com.android.tools.build*' ! -name '*sources*' | sort -V | tail -1)
built=app/build/intermediates
work=app/build/walk-keeps
rules=app/src/walk/kept-for-the-walk.pro
mkdir -p "$work"
one() { find "$built" -path "$1" | sort | head -1; }

tests=$(one '*/built_in_kotlinc/debugAndroidTest/*/classes')
[ -d "$tests/us/projectplanner/android/walk" ] || { echo "::error::The walk's compiled tests are not there"; exit 1; }
rm -f "$work/walk.jar"
(cd "$tests" && zip -q -r "$OLDPWD/$work/walk.jar" us/projectplanner/android/walk &&
  find us/projectplanner/android/ui -maxdepth 1 -name '*.class' ! -name '*Test*' -print0 | xargs -0 zip -q "$OLDPWD/$work/walk.jar")

args=(--keep-rules --output "$rules" --map-diagnostics error warning --lib "$platform/android.jar")
for jar in "$platform"/optional/android.test.*.jar; do args+=(--lib "$jar"); done
args+=(--source "$work/walk.jar" --source "$(one '*/dex/debugAndroidTest/mergeExtDex*/classes.dex')")
# The app's classes as they were compiled: a jar of them is made only by other tasks, so on GitHub it was not there and nothing of the app was kept.
rm -f "$work/app.jar"
for classes in "$(one '*/built_in_kotlinc/debug/*/classes')" "$(one '*/javac/debug/*/classes')"; do
  [ -d "$classes" ] || { echo "::error::The app's compiled classes are not there"; exit 1; }
  (cd "$classes" && zip -q -r "$OLDPWD/$work/app.jar" .)
done
args+=(--target "$work/app.jar" --target "$(one '*/compile_r_class_jar/debug/*/R.jar')")
while read -r jar; do [ -n "$jar" ] && args+=(--target "$jar"); done < "$work/app-classpath.txt"
java -cp "$r8" com.android.tools.r8.tracereferences.TraceReferences "${args[@]}" > "$work/trace.txt" 2>&1 || true
grep -q '^-keep' "$rules" || { echo "::error::No keep rules were made"; tail -5 "$work/trace.txt"; exit 1; }
# Into a file first: `head` closing its end of a pipe early counts as a failure here, and the check would pass over a long list.
grep -E '^Missing (class|method|field) ([^ ]+ )?us\.projectplanner\.' "$work/trace.txt" > "$work/missing.txt" || true
if [ -s "$work/missing.txt" ]; then sed -n 1,5p "$work/missing.txt"; echo "::error::The walk's tests call what is not among the app's classes"; exit 1; fi
echo "$(grep -c '^-keep' "$rules") rules, $(grep -c 'us.projectplanner' "$rules") for the app's own classes; not found: $(grep -c '^Missing class' "$work/trace.txt" || true)"
