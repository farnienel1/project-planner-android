#!/usr/bin/env bash
# Starts the shrunk release build (releaseCheck, R8 on) on a phone emulator and proves it runs (known issue #80 (2)).
# Used by .github/workflows/release-smoke.yml inside its emulator step.
#
#   scripts/release-smoke.sh [path/to/app-releaseCheck.apk]
#
# app/google-services.json is the owner's real Firebase project, so the phone is taken OFFLINE before the app is even
# installed, and stays offline: nothing here can reach production. No account, no sign-in, no secret.
#
# What it proves, in order (the first thing that fails stops it):
#   1. The app starts and shows the sign-in page. AppRoot shows that page only when the rule engine is Ready: the packed
#      rulebook loaded in V8, and its rulebookStamp() answered with the packed version (SandboxRulebookEngine).
#   2. The line under Sign In is the rulebook's own offline sentence (OFFLINE_ONLINE_ONLY_MESSAGE), read from the engine.
#   3. The engine answers a rule for the page: on "Forgot password?", Send Reset Link with an empty box shows what
#      signInEmailMessage("") says, word for word as in web's contract (CrossPlatformContract.json). The page stops there
#      and sends nothing.
#   4. Turned on its side and back, then put in the background and opened again, it still shows the page.
#   5. The phone's log has no crash and no "not responding" for the app.
#
# On a phone whose Android System WebView is older than 110 (the emulators of Android 10 to 13; a real phone gets a newer
# one from the Play Store) the engine can't run: there 1 is the page "This phone needs an update", 2 and 3 are left out,
# and 4 and 5 are as above.
#
# Everything goes to app/build/release-smoke (the phone's log, the last screen read, a picture of it).
set -euo pipefail

ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
cd "$ROOT"

apk="${1:-app/build/outputs/apk/releaseCheck/app-releaseCheck.apk}"
pkg=us.projectplanner.android
contract=core/rulebook/src/androidTest/assets/CrossPlatformContract.json
# Checked against the real engine by FileReportRulesTest; a rulebook that rewords it changes both.
offline_words="Connect to the internet to change this"
out=app/build/release-smoke
phone_xml=/data/local/tmp/release-smoke.xml
runner_port=8765
# The app's own words (unsupported_title) and the oldest WebView the rule engine is taken to run in:
# Android 13's emulator has 109, which can't take a script of the rulebook's size, and Android 14's has 113, which can.
update_words="This phone needs an update"
oldest_webview=110
old_webview=""
# Every call to the phone has a time limit, so a phone that stops answering can't hang the job.
call_seconds=60

mkdir -p "$out/empty"
app_pid=""
listener=""
: >"$out/screen.txt"

on_phone() { timeout "$call_seconds" adb shell "$@"; }

fail() {
  echo "::error::Release smoke test: $1"
  exit 1
}

save_log() { timeout "$call_seconds" adb logcat -d -v time >"$out/logcat.txt" 2>/dev/null || true; }

# A Kotlin or Java crash, "not responding", or a crash in native code, of this app only.
crash_lines="Process: ${pkg//./\\.}(:[^,]*)?, PID|ANR in ${pkg//./\\.}|>>> ${pkg//./\\.}"

# Always runs last: keeps the log and a picture, and after a failure prints the lines that matter.
finish() {
  local status=$?
  set +e
  [ -z "$listener" ] || kill "$listener" 2>/dev/null
  save_log
  timeout "$call_seconds" adb exec-out screencap -p >"$out/last-screen.png" 2>/dev/null
  if [ "$status" -ne 0 ]; then
    if grep -qE "$crash_lines" "$out/logcat.txt"; then
      echo "--- The crash in the phone's log (all of it: logcat.txt in the artifact)"
      grep -E -B 2 -A 60 "$crash_lines" "$out/logcat.txt" | head -n 200
    elif [ -n "$app_pid" ]; then
      echo "--- The app's last lines in the phone's log (all of it: logcat.txt in the artifact)"
      grep -E "\( *$app_pid\):" "$out/logcat.txt" | tail -n 80
    fi
  fi
  exit "$status"
}
trap finish EXIT
# A command that fails where no message is given still says where the test stopped.
trap 'echo "::error::Release smoke test: stopped at line $LINENO: $BASH_COMMAND"' ERR

check_no_crash() {
  save_log
  [ -s "$out/logcat.txt" ] || fail "the phone's log could not be read, so a crash could have been missed"
  if grep -qE "$crash_lines" "$out/logcat.txt"; then
    fail "the shrunk app crashed or stopped responding ($1)"
  fi
}

running_pid() { on_phone pidof "$pkg" 2>/dev/null | tr -d '\r' || true; }

check_running() {
  local now
  now="$(running_pid)"
  # Asked twice before it counts: the slow emulator can miss one question.
  if [ "$now" != "$app_pid" ]; then
    sleep 2
    now="$(running_pid)"
  fi
  [ "$now" = "$app_pid" ] || fail "the app's process ended (it was $app_pid, now \"$now\")"
}

# Where to tap "Wait" when the phone's own System UI has stopped responding and says so over the app, as "x y"; nothing on
# any other screen. Only that one message, by its exact words: the same message about this app is never touched.
system_ui_wait_button() {
  python3 - "$1" <<'PY'
import re, sys, xml.etree.ElementTree as ET
nodes = [n for n in ET.parse(sys.argv[1]).getroot().iter("node") if n.get("package") == "android"]
if any(re.fullmatch(r"System UI (isn.t responding|keeps stopping)", n.get("text", "")) for n in nodes):
    for n in nodes:
        if n.get("resource-id") == "android:id/aerr_wait":
            left, top, right, bottom = map(int, re.findall(r"-?\d+", n.get("bounds")))
            print((left + right) // 2, (top + bottom) // 2)
PY
}

# Reads what the app shows into screen.txt, one "x y words" line for each piece of text, where x y is its middle, and a
# first line "0 0 [rotation N]". Fails when the phone can't read the screen just now (it is still moving); screen.txt then
# keeps the last screen that could be read.
read_screen() {
  # Removed first: a dump that fails must not leave the page before it to be read again.
  on_phone rm -f "$phone_xml" >/dev/null 2>&1 || return 1
  on_phone uiautomator dump "$phone_xml" >/dev/null 2>&1 || return 1
  timeout "$call_seconds" adb exec-out cat "$phone_xml" >"$out/screen.xml" 2>/dev/null || return 1
  local wait_button
  wait_button="$(system_ui_wait_button "$out/screen.xml" 2>/dev/null || true)"
  if [ -n "$wait_button" ]; then
    echo "Note: the phone's own System UI said it isn't responding, over the app. Pressed Wait."
    # shellcheck disable=SC2086
    on_phone input tap $wait_button || true
    return 1
  fi
  python3 - "$out/screen.xml" "$pkg" >"$out/screen.new" 2>/dev/null <<'PY' || return 1
import re, sys, xml.etree.ElementTree as ET
root = ET.parse(sys.argv[1]).getroot()
print(f"0 0 [rotation {root.get('rotation')}]")
for node in root.iter("node"):
    if node.get("package") != sys.argv[2]:
        continue
    left, top, right, bottom = map(int, re.findall(r"-?\d+", node.get("bounds", "[0,0][0,0]")))
    for words in {node.get("text", ""), node.get("content-desc", "")}:
        if words.strip():
            print((left + right) // 2, (top + bottom) // 2, " ".join(words.split()))
PY
  mv "$out/screen.new" "$out/screen.txt"
}

shows() { grep -qF -- "$1" "$out/screen.txt"; }
on_screen() { cut -d' ' -f3- "$out/screen.txt" | paste -sd'|' - | cut -c1-600; }

# The app's own pages for an engine that did not start or did not answer: no use waiting any longer.
check_rules_loaded() {
  if shows "Couldn't load the rules"; then fail "the rule engine does not work in the shrunk app: it shows \"Couldn't load the rules\""; fi
  if [ -z "$old_webview" ] && shows "$update_words"; then fail "the rule engine can't start on this emulator (its WebView is too old)"; fi
}

# wait_for SECONDS WHAT WORDS...: waits until the app shows all the words.
wait_for() {
  local limit="$1" what="$2" end missing words
  shift 2
  end=$((SECONDS + limit))
  while :; do
    check_running
    missing="a screen that can be read"
    if read_screen; then
      check_rules_loaded
      missing=""
      for words in "$@"; do
        shows "$words" || { missing="$words"; break; }
      done
    fi
    if [ -z "$missing" ]; then echo "OK: $what"; return 0; fi
    [ "$SECONDS" -lt "$end" ] || fail "not reached: $what. Waited ${limit}s for \"$missing\". On screen: $(on_screen)"
    sleep 2
  done
}

# tap_until SECONDS WHAT TAP EXPECTED: taps the words TAP until the app shows EXPECTED.
tap_until() {
  local limit="$1" what="$2" tap="$3" expected="$4" end x y _
  end=$((SECONDS + limit))
  while :; do
    check_running
    if read_screen; then
      check_rules_loaded
      if shows "$expected"; then echo "OK: $what"; return 0; fi
      if shows "$tap"; then
        read -r x y _ < <(grep -F -- "$tap" "$out/screen.txt")
        on_phone input tap "$x" "$y" || true
      fi
    fi
    [ "$SECONDS" -lt "$end" ] || fail "not reached: $what. Waited ${limit}s for \"$expected\". On screen: $(on_screen)"
    sleep 3
  done
}

# The phone sees the runner as 10.0.2.2. A small server there shows whether the phone has a network, without asking
# anything outside the runner.
phone_reaches_runner() { on_phone "echo | nc -w 3 -q 1 10.0.2.2 $runner_port >/dev/null 2>&1"; }

phone_is_offline() {
  on_phone dumpsys connectivity >"$out/connectivity.txt" 2>/dev/null || return 1
  ! grep -qE 'Active default network: [0-9]' "$out/connectivity.txt" || return 1
  ! phone_reaches_runner || return 1
  # The two lines above also hold for a phone that has stopped answering.
  [ "$(on_phone echo answers | tr -d '\r')" = answers ]
}

app_in_front() {
  on_phone dumpsys activity activities >"$out/activities.txt" 2>/dev/null || return 1
  grep -qE "(^| )(m|top|mTop)?ResumedActivity[:=].*${pkg//./\\.}/" "$out/activities.txt"
}

open_app() {
  local said
  said="$(on_phone am start -W -a android.intent.action.MAIN -c android.intent.category.LAUNCHER -n "$pkg/.MainActivity" 2>&1 || true)"
  echo "$said"
  ! grep -q '^Error' <<<"$said" || fail "the app could not be started"
}

# Whether it turned is read from the screen (wait_for "[rotation N]").
rotate() {
  on_phone settings put system accelerometer_rotation 0 || true
  on_phone settings put system user_rotation "$1" || true
}

[ -f "$apk" ] || fail "no APK at $apk (build it with ./gradlew :app:assembleReleaseCheck)"
# It switches the phone's network off, so never a real phone.
case "$(timeout "$call_seconds" adb get-serialno 2>/dev/null || true)" in
  emulator-*) ;;
  *) fail "this runs on one phone emulator only, never on a real phone" ;;
esac

empty_email_words="$(python3 - "$contract" <<'PY'
import json, sys
calls = json.load(open(sys.argv[1], encoding="utf-8"))["ruleCalls"]
print(next(c["expected"] for c in calls if c["function"] == "signInEmailMessage" and c["args"] == [""]))
PY
)" || fail "web's contract no longer has signInEmailMessage(\"\")"

# System UI's own trouble on the slow emulator, as app-ui-tests.yml: no dialog over the app, no timing of its animations.
# One that opened before this is closed in read_screen (24 Dec 2026: it hid the sign-in page for 180 seconds).
on_phone settings put global hide_error_dialogs 1 || true
on_phone device_config put interaction_jank_monitor enabled false || true

# 1. Offline first. The server shows that the check works (the phone reaches it), then that the phone is cut off.
python3 -m http.server "$runner_port" --bind 127.0.0.1 --directory "$out/empty" >/dev/null 2>&1 &
listener=$!
end=$((SECONDS + 120))
until phone_reaches_runner; do
  [ "$SECONDS" -lt "$end" ] || fail "the phone never reached the runner, so it can't be shown to go offline"
  sleep 2
done
# What counts is phone_is_offline below, not what these commands answer.
on_phone svc wifi disable || true
on_phone svc data disable || true
on_phone cmd connectivity airplane-mode enable || true
end=$((SECONDS + 60))
until phone_is_offline; do
  [ "$SECONDS" -lt "$end" ] || fail "the phone is still online, so the app was not started (it would reach the real Firebase project)"
  sleep 2
done
echo "OK: the phone is offline"

# 2. Install and start. The settings: no "Isn't responding" dialog of the slow emulator's own System UI over the app (as
# app-ui-tests.yml; a crash of this app is read from the log; set above), no wait for Google to check the APK, screen kept on.
on_phone settings put global verifier_verify_adb_installs 0 || true
on_phone svc power stayon true || true
on_phone wm dismiss-keyguard || true
rotate 0
timeout 180 adb install -r "$apk" || fail "the shrunk APK could not be installed"
timeout "$call_seconds" adb logcat -G 16M || true
timeout "$call_seconds" adb logcat -c || true
# "Current WebView package (name, version): (com.google.android.webview, 113.0.5672.136)"
webview="$(on_phone dumpsys webviewupdate | tr -d '\r' | sed -nE 's/.*Current WebView package[^(]*\([^)]*\): \([^,]+, ([0-9]+)[^)]*\).*/\1/p' | head -n 1)"
[ -n "$webview" ] || fail "the phone doesn't say which WebView it has"
echo "Android $(on_phone getprop ro.build.version.release | tr -d '\r'), WebView $webview"
[ "$webview" -ge "$oldest_webview" ] || old_webview=yes
open_app
app_pid="$(running_pid)"
[ -n "$app_pid" ] || fail "the app ended as it started"
if [ -n "$old_webview" ]; then
  first_page=("$update_words")
  on_its_side=("$update_words")
  wait_for 180 "the app says that this phone needs an update" "${first_page[@]}"
else
  first_page=("Sign In" "$offline_words")
  # On its side only the top of the page fits, so its words are the ones above the form.
  on_its_side=("BUILT FOR CONSTRUCTION TEAMS")
  wait_for 180 "the sign-in page shows, with the rulebook's offline sentence" "Forgot password?" "${first_page[@]}"

  # 3. The engine answers a rule.
  tap_until 60 "the reset page opens" "Forgot password?" "Send Reset Link"
  tap_until 60 "the rule engine answered signInEmailMessage(\"\"): $empty_email_words" "Send Reset Link" "$empty_email_words"
  tap_until 60 "back to the sign-in page" "Cancel" "Forgot password?"
fi
check_no_crash "on the signed-out pages"

# 4. Turned, and turned back.
rotate 1
wait_for 60 "turned on its side" "[rotation 1]" "${on_its_side[@]}"
rotate 0
wait_for 60 "turned back" "[rotation 0]" "${first_page[@]}"

app_in_front || fail "the phone doesn't say the app is in front, so the background check would prove nothing"
on_phone input keyevent KEYCODE_HOME
end=$((SECONDS + 60))
while app_in_front; do
  [ "$SECONDS" -lt "$end" ] || fail "the app did not go to the background"
  sleep 2
done
sleep 10
check_no_crash "in the background"
open_app
# The phone may end an app in the background to free memory, which is no crash; then it starts again here.
was="$app_pid"
app_pid="$(running_pid)"
[ -n "$app_pid" ] || fail "the app ended as it was opened again"
[ "$was" = "$app_pid" ] || echo "Note: the phone had ended the app in the background (process $was, now $app_pid)."
wait_for 120 "opened again from the background" "${first_page[@]}"

# 5. The whole log once more.
check_no_crash "by the end"
if [ -n "$old_webview" ]; then
  echo "The shrunk release build starts, says that this phone needs an update, and nothing crashed."
else
  echo "The shrunk release build starts, its rule engine answers, and nothing crashed."
fi
