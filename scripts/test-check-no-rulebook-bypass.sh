#!/usr/bin/env bash
# Self-test for scripts/check-no-rulebook-bypass.sh. Builds small Kotlin samples in a temporary folder and proves that
# each check fails a bad sample (naming file:line and the check), passes the near-misses that are allowed, skips
# core/rulebook, tests, comments and strings, and that the allowlist's count ratchet works both ways.
#
#   bash scripts/test-check-no-rulebook-bypass.sh
set -euo pipefail
GUARD="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)/check-no-rulebook-bypass.sh"
WORK="$(mktemp -d)"
trap 'rm -rf "$WORK"' EXIT
pass=0
fail=0

APP="app/src/main/java/x"

# new_tree: an empty repo-shaped folder with an empty allowlist.
new_tree() {
  rm -rf "$WORK/t"
  mkdir -p "$WORK/t/$APP" "$WORK/t/core/rulebook/src/main/java/x" "$WORK/t/core/data/src/test/java/x"
  printf '# check|path|count|reason\n' >"$WORK/t/allow.txt"
}

# put <path> <code>: writes a Kotlin file inside the tree.
put() { mkdir -p "$(dirname "$WORK/t/$1")"; printf 'package x\n\n%s\n' "$2" >"$WORK/t/$1"; }

run_guard() { bash "$GUARD" --root "$WORK/t" --allowlist "$WORK/t/allow.txt" >"$WORK/out" 2>&1; }

ok() { pass=$((pass + 1)); }
bad() { fail=$((fail + 1)); echo "FAIL: $1"; sed 's/^/    | /' "$WORK/out"; }

# expect_hit <name> <check> <code>: the code (line 3 of Bad.kt) must fail with "Bad.kt:3: [check]".
expect_hit() {
  new_tree; put "$APP/Bad.kt" "$3"
  if run_guard; then bad "$1: guard passed, expected [$2]"; return; fi
  if grep -q "$APP/Bad.kt:3: \[$2\]" "$WORK/out"; then ok; else bad "$1: no \"Bad.kt:3: [$2]\" line"; fi
}

# expect_clean <name> <code>: the code must pass.
expect_clean() {
  new_tree; put "$APP/Good.kt" "$2"
  if run_guard; then ok; else bad "$1: guard failed on allowed code"; fi
}

# --- raw-engine-call
expect_hit "raw call by name"        raw-engine-call 'suspend fun f(engine: RulebookEngine) = engine.call("rosterPersonName", args)'
expect_hit "raw call, variable name" raw-engine-call 'suspend fun f(engine: RulebookEngine, n: String) = engine.call(n, args, memo = true)'
expect_hit "callWithMaps"            raw-engine-call 'suspend fun f(engine: RulebookEngine) = engine.callWithMaps("linkedRosterRowFor", input, listOf("emailClaims"))'
expect_hit "RuleCall batch"          raw-engine-call 'suspend fun f(engine: RulebookEngine) = engine.batch(listOf(RuleCall("isWeekendDayKey", args)))'
expect_hit "packed object in JS"     raw-engine-call 'val js = ProjectPlannerCanonical'
expect_clean "typed wrapper and constants" 'suspend fun f(engine: RulebookEngine, p: JsonObject) = engine.rosterPersonName(p) ?: engine.textConstant("OVERTIME_HUB_LABEL")'
expect_clean "function named recall"       'fun f() = recall(3)'

# --- hours-pay-math
expect_hit "overtime multiplier"     hours-pay-math 'val paid = clockHours * 1.5'
expect_hit "minutes to hours"        hours-pay-math 'val onSiteHours = (end - start) / 60.0'
expect_hit "rate times hours"        hours-pay-math 'val due = hourlyRate * worked'
expect_hit "pay divided"             hours-pay-math 'val each = grossPay / people'
expect_hit "times hours"             hours-pay-math 'val due = 12 * totalHours'
expect_clean "logo scale, float sizes, clock face" 'val scale = minOf(180.0 / logo.width, 60.0 / logo.height, 1.0)
val a = alpha * 0.5f
val hour = minutes / 60
val y = hour * 60 + minute'
expect_clean "generate and separate are not rate" 'val n = generate() * 2 + separate / 3'
expect_clean "a function call named like hours" 'val t = hoursText(h) + rate(x)'

# --- date-math
expect_hit "ChronoUnit between"      date-math 'val days = ChronoUnit.DAYS.between(a, b)'
expect_hit "Duration between"        date-math 'val d = Duration.between(start, end)'
expect_hit "plusDays"                date-math 'val next = LocalDate.parse(key).plusDays(1)'
expect_hit "minusWeeks"              date-math 'val prev = day.minusWeeks(1)'
expect_hit "toHours"                 date-math 'val h = span.toHours()'
expect_hit "inWholeDays"             date-math 'val n = gap.inWholeDays'
expect_hit "kotlinx daysUntil"       date-math 'val n = a.daysUntil(b)'
expect_hit "kotlinx DateTimeUnit"    date-math 'val n = a.plus(1, DateTimeUnit.DAY)'
expect_clean "month grid and ranges" 'val m = YearMonth.from(d).plusMonths(1)
val keys = (1..m.lengthOfMonth()).map { m.atDay(it).toString() }
for (i in 0 until n) println(i)
val blanks = m.atDay(1).dayOfWeek.value - 1'

# --- weekday-rule
expect_hit "weekday number"          weekday-rule 'val weekend = date.dayOfWeek.value >= 6'
expect_hit "weekday number, nullable" weekday-rule 'fun w(k: String) = (date(k)?.dayOfWeek?.value ?: 0) >= 6'
expect_hit "weekday in a range"      weekday-rule 'val weekend = date.dayOfWeek.value in 6..7'
expect_hit "DayOfWeek.SATURDAY"      weekday-rule 'val sat = d.dayOfWeek == DayOfWeek.SATURDAY'
expect_hit "WeekFields"              weekday-rule 'val week = d.get(WeekFields.ISO.weekOfWeekBasedYear())'
expect_clean "weekday for a label" 'val label = d.dayOfWeek.getDisplayName(TextStyle.SHORT, Locale.UK)'

# --- zone-literal
expect_hit "London literal"          zone-literal 'val zone = "Europe/London"'
expect_hit "ZoneId.of literal"       zone-literal 'val zone = ZoneId.of("UTC")'
expect_clean "the organisation zone" 'val zone = ZoneId.of(session.timeZone)
val utc = ZoneOffset.UTC'

# --- role-toggle
expect_hit "adminAccess read"        role-toggle 'val admin = (user["permissions"] as? JsonObject)?.get("adminAccess") == JsonPrimitive(true)'
expect_hit "managerAccess property"  role-toggle 'val m = user.permissions.managerAccess'
expect_clean "the rulebook's level" 'val admin = session.permissionLevel == "admin"'

# --- email-equality
expect_hit "lowercase emails equal"  email-equality 'val same = a.email.lowercase() == b.email.lowercase()'
expect_hit "trimmed email equal"     email-equality 'val same = person.email?.trim() == signedIn'
expect_hit "equals ignoreCase"       email-equality 'val same = userEmail.equals(other, ignoreCase = true)'
expect_clean "email shown" 'val shown = person.email?.trim().orEmpty()'

# --- clock-hour
expect_hit "fixed hour"              clock-hour 'val late = now.hour >= 17'
expect_hit "hour window"             clock-hour 'val day = hour >= 7 && hour < 18'
expect_clean "hour from minutes" 'val hour = minutes / 60
val picked = h == hour'

# --- scope: comments, strings, core/rulebook, tests and build output are not scanned
new_tree
put "$APP/Mentions.kt" '// engine.call("x", args) and clockHours * 1.5 in a comment
/* ChronoUnit.DAYS.between(a, b) */
val words = "pay * 1.5, plusDays(1), dayOfWeek.value >= 6"
val doc = """engine.call("x")"""'
put "core/rulebook/src/main/java/x/Rules.kt" 'suspend fun RulebookEngine.isWeekendDayKey(d: String) = call("isWeekendDayKey", args(d))'
put "core/data/src/test/java/x/FakeTest.kt" 'val h = (end - start) / 60.0 ; engine.call("x", a)'
put "app/src/androidTest/java/x/UiTest.kt" 'val zone = "Europe/London"'
put "app/build/generated/x/Gen.kt" 'val zone = "Europe/London"'
if run_guard; then ok; else bad "comments, strings, core/rulebook, tests and build output must not count"; fi

# --- the hit names the file and line, and Java is scanned too
new_tree
put "core/data/src/debug/java/x/Dbg.java" 'class Dbg { double h(double m) { return m / 60.0 * hours; } }'
if run_guard; then bad "Java in src/debug must be scanned"; elif grep -q 'core/data/src/debug/java/x/Dbg.java:3: \[hours-pay-math\]' "$WORK/out"; then ok; else bad "Java hit not reported as file:line"; fi

# --- allowlist ratchet
new_tree; put "$APP/Bad.kt" 'val a = d.dayOfWeek.value >= 6
val b = e.dayOfWeek.value >= 6'
echo "weekday-rule|$APP/Bad.kt|2|shading only, test" >>"$WORK/t/allow.txt"
if run_guard; then ok; else bad "allowlist with the exact count must pass"; fi
echo "weekday-rule|$APP/Bad.kt|1|shading only, test" >"$WORK/t/allow.txt"
if run_guard; then bad "a count above the allowlist must fail"; elif grep -q "has 2, the allowlist allows 1" "$WORK/out"; then ok; else bad "count above: wrong message"; fi
echo "weekday-rule|$APP/Bad.kt|3|shading only, test" >"$WORK/t/allow.txt"
if run_guard; then bad "a count below the allowlist must fail"; elif grep -q "lower the count" "$WORK/out"; then ok; else bad "count below: wrong message"; fi
printf 'weekday-rule|%s|2|shading only, test\nclock-hour|%s/Gone.kt|1|stale, test\n' "$APP/Bad.kt" "$APP" >"$WORK/t/allow.txt"
if run_guard; then bad "a stale allowlist entry must fail"; elif grep -q "Gone.kt: \[clock-hour\] is in the allowlist but has no hits" "$WORK/out"; then ok; else bad "stale entry: wrong message"; fi
echo "weekday-rule|$APP/Bad.kt|2|" >"$WORK/t/allow.txt"
if run_guard; then bad "an entry with no reason must fail"; else ok; fi
echo "no-such-check|$APP/Bad.kt|2|a reason" >"$WORK/t/allow.txt"
if run_guard; then bad "an unknown check must fail"; elif grep -q 'unknown check' "$WORK/out"; then ok; else bad "unknown check: wrong message"; fi
echo "weekday-rule|$APP/Bad.kt|2|shading only, test" >"$WORK/t/allow.txt"
put "$APP/Other.kt" 'val c = f.dayOfWeek.value >= 6'
if run_guard; then bad "an allowlisted file must not cover another file"; elif grep -q "$APP/Other.kt:3: \[weekday-rule\]" "$WORK/out"; then ok; else bad "other file: not reported"; fi

echo "check-no-rulebook-bypass self-test: $pass passed, $fail failed."
[ "$fail" -eq 0 ]
