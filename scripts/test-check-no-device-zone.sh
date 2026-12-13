#!/usr/bin/env bash
# Self-test for scripts/check-no-device-zone.sh. Writes small Kotlin samples in a temporary folder and proves the
# guard fails each way of reading the phone's time zone (direct and indirect, launch checklist 6.6) and passes the
# organisation's zone, UTC, reviewed `device-zone-ok:` lines, comments and test source sets.
#
#   bash scripts/test-check-no-device-zone.sh
set -euo pipefail
GUARD="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)/check-no-device-zone.sh"
WORK="$(mktemp -d)"
trap 'rm -rf "$WORK"' EXIT
pass=0
fail=0
APP="app/src/main/java/x"

put() { rm -rf "$WORK/t"; mkdir -p "$(dirname "$WORK/t/$1")"; printf 'package x\n\n%s\n' "$2" >"$WORK/t/$1"; }
run_guard() { bash "$GUARD" --root "$WORK/t" >"$WORK/out" 2>&1; }
ok() { pass=$((pass + 1)); }
bad() { fail=$((fail + 1)); echo "FAIL: $1"; sed 's/^/    | /' "$WORK/out"; }

# expect_hit <name> <code>: the code (line 3 of Bad.kt) must fail, naming Bad.kt:3.
expect_hit() {
  put "$APP/Bad.kt" "$2"
  if run_guard; then bad "$1: guard passed, expected a hit"; return; fi
  if grep -q "$APP/Bad.kt:3:" "$WORK/out"; then ok; else bad "$1: no \"Bad.kt:3:\" line"; fi
}

# expect_clean <name> <path> <code>: the code must pass.
expect_clean() {
  put "$2" "$3"
  if run_guard; then ok; else bad "$1: guard failed, expected clean"; fi
}

# Direct reads (already caught before 6.6).
expect_hit "ZoneId.systemDefault" 'val z = ZoneId.systemDefault()'
expect_hit "TimeZone.getDefault" 'val z = java.util.TimeZone.getDefault()'
expect_hit "LocalDate.now()" 'val today = LocalDate.now()'
expect_hit "Calendar.getInstance" 'val c = Calendar.getInstance()'
expect_hit "SimpleDateFormat" 'val f = SimpleDateFormat("d MMM")'
expect_hit "android DateFormat" 'val f = DateFormat.getDateFormat(context)'
expect_hit "DateUtils.formatDateTime" 'val s = DateUtils.formatDateTime(context, ms, 0)'
expect_hit "kotlinx todayIn" 'val d = Clock.System.todayIn(TimeZone.currentSystemDefault())'
# Indirect reads (new in 6.6).
expect_hit "LocalDate.now with spaces" 'val today = LocalDate.now( )'
expect_hit "YearMonth.now()" 'val month = YearMonth.now()'
expect_hit "ZoneId::systemDefault" 'val zone = lazy(ZoneId::systemDefault)'
expect_hit "TimeZone::getDefault" 'val zone = run(TimeZone::getDefault)'
expect_hit "LocalDate::now" 'val today: () -> LocalDate = LocalDate::now'
expect_hit "DateUtils.isToday" 'val isToday = DateUtils.isToday(ms)'
expect_hit "relative time" 'val s = DateUtils.getRelativeTimeSpanString(ms)'
expect_hit "java.text.DateFormat.getInstance" 'val f = java.text.DateFormat.getInstance()'
expect_hit "android.text.format.Time" 'val t = android.text.format.Time()'
expect_hit "Material DatePicker" ') { DatePicker(picker) }'
expect_hit "Material DateRangePicker" 'DateRangePicker(state)'
expect_hit "empty allow reason" 'val z = ZoneId.systemDefault() // device-zone-ok:'
expect_hit "block comment before code" '/* note */ val z = ZoneId.systemDefault()'
expect_hit "KDoc end before code" ' */ val z = ZoneId.systemDefault()'
expect_hit "allow reason only a tab" "$(printf 'val z = ZoneId.systemDefault() // device-zone-ok:\t')"
expect_hit "allow reason not a word" 'val z = ZoneId.systemDefault() // device-zone-ok: -'
expect_hit "allow token in a block comment" 'val z = ZoneId.systemDefault() /* device-zone-ok: reviewed */'
expect_hit "allow token in a string" 'val z = "// device-zone-ok: reviewed" + ZoneId.systemDefault()'
expect_hit "space before the picker bracket" 'DatePicker (state)'
expect_hit "picker at line start" 'DatePicker('

# Allowed.
expect_clean "organisation zone" "$APP/Good.kt" 'val at = Instant.ofEpochMilli(ms).atZone(ZoneId.of(timeZone))'
expect_clean "UTC" "$APP/Good.kt" 'val day = Instant.ofEpochMilli(ms).atOffset(ZoneOffset.UTC).toLocalDate()'
expect_clean "now in a zone" "$APP/Good.kt" 'val d = LocalDate.now(ZoneId.of(timeZone))'
expect_clean "picker state and dialog" "$APP/Good.kt" 'val s = rememberDatePickerState(initialSelectedDateMillis = m); DatePickerDialog(onDismissRequest = {}) {}'
expect_clean "reviewed picker" "$APP/Good.kt" 'DatePicker(state) // device-zone-ok: Material rings the phone today; read back in UTC'
expect_clean "line comment" "$APP/Good.kt" '// iOS `DatePicker(label, selection:)` in the organisation calendar'
expect_clean "KDoc line" "$APP/Good.kt" ' * Never ZoneId.systemDefault(): use organizationTimeZone.'
expect_clean "one-line block comment" "$APP/Good.kt" '/* ZoneId.systemDefault() is never used here */'
expect_clean "block comment opening" "$APP/Good.kt" '/* LocalDate.now() would be the phone'"'"'s day, so'
expect_clean "own name ending in DatePicker" "$APP/Good.kt" 'ExpiryDatePicker(state)'
expect_clean "allow reason after a URL in a string" "$APP/Good.kt" 'val u = "https://x.test"; DatePicker(s) // device-zone-ok: read back in UTC'
expect_clean "test source set" "app/src/test/java/x/T.kt" 'TimeZone.setDefault(TimeZone.getTimeZone("Pacific/Kiritimati")); val z = ZoneId.systemDefault()'
expect_clean "androidTest source set" "app/src/androidTest/java/x/T.kt" 'val before = TimeZone.getDefault()'

echo "check-no-device-zone self-test: $pass passed, $fail failed."
[ "$fail" -eq 0 ]
