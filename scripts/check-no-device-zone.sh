#!/usr/bin/env bash
# Business dates use the organisation's time zone, passed to the rulebook explicitly (organizationTimeZone).
# The phone's own zone must never decide a day key, a pay week or "today" (rulebook 1.12.0: New Zealand days were
# one day out). Fails if app code reads the device zone. Tests are exempt. A deliberate, reviewed use can carry
# the line comment `// device-zone-ok: <reason>` on the same line (the reason starts with a word; not inside /* */ or a string).
#
# Besides the direct reads (ZoneId.systemDefault, TimeZone.getDefault, LocalDate.now() …) it catches the indirect ones
# (launch checklist 6.6): method references (ZoneId::systemDefault, LocalDate::now), android.text.format.DateUtils's
# day helpers (isToday, relative times), android.text.format.Time, java.text.DateFormat.getInstance, and Material's
# DatePicker / DateRangePicker, which mark "today" from the phone's zone (known issue #135). The app's day pickers draw
# the organisation's calendar instead (ui/dates OrganizationDayPicker, from the rulebook's days), so none is left; a new
# Material call needs its own reviewed `device-zone-ok:` comment saying why it can't use that one.
#
#   bash scripts/check-no-device-zone.sh [--root <folder>]     (self-test: scripts/test-check-no-device-zone.sh)
set -euo pipefail
ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
if [ "${1:-}" = "--root" ]; then ROOT="$(cd "$2" && pwd)"; fi
cd "$ROOT"
types='LocalDate|LocalDateTime|LocalTime|ZonedDateTime|OffsetDateTime|OffsetTime|YearMonth|Year|MonthDay'
pattern="ZoneId\.systemDefault|TimeZone\.getDefault|TimeZone\.currentSystemDefault|ZoneOffset\.systemDefault|Clock\.systemDefaultZone"
pattern+="|(ZoneId|ZoneOffset|TimeZone|Clock)::(systemDefault|getDefault|currentSystemDefault|systemDefaultZone)"
pattern+="|Calendar\.getInstance|GregorianCalendar\(|SimpleDateFormat"
pattern+="|DateFormat\.(getDateFormat|getTimeFormat|getMediumDateFormat|getLongDateFormat|getDateInstance|getTimeInstance|getDateTimeInstance|getInstance|format)"
pattern+="|DateUtils\.(formatDateTime|isToday|getRelativeTimeSpanString|getRelativeDateTimeString|formatSameDayTime|formatDateRange)"
pattern+="|android\.text\.format\.Time([^A-Za-z]|$)"
pattern+="|($types)\.now\([[:space:]]*\)|($types)::now([^A-Za-z]|$)|todayIn\("
pattern+="|(^|[^A-Za-z0-9_])(DatePicker|DateRangePicker)[[:space:]]*\("
# keep_hits: drops lines that are only a comment (a // line, a KDoc "*" line, a /* … */ or /* opening line with no code
# after it) and lines whose own // comment (outside any string) says `device-zone-ok:` followed by a word. A /* … */
# before code, a tab-only or empty reason, a reason inside /* */ and the token inside a string literal all still count.
keep_hits() {
  awk '
    {
      line = $0
      sub(/^[^:]*:[0-9]+:/, "", line)          # the code after "path:line:"
      code = line
      sub(/^[ \t]+/, "", code)
      if (code ~ /^\/\//) next                  # // comment line
      if (code ~ /^\*\//) { rest = substr(code, 3); if (rest ~ /^[ \t]*$/) next }
      else if (code ~ /^\*/) next                # KDoc / block comment middle line
      if (code ~ /^\/\*/) {
        end = index(code, "*/")
        if (end == 0) next                       # opens a comment that goes on below
        if (substr(code, end + 2) ~ /^[ \t]*$/) next
      }
      # The first // outside a string literal starts the line comment.
      instr = 0; cpos = 0
      for (i = 1; i <= length(line); i++) {
        c = substr(line, i, 1)
        if (instr && c == "\\") { i++; continue }
        if (c == "\"") { instr = !instr; continue }
        if (!instr && c == "/" && substr(line, i + 1, 1) == "/") { cpos = i; break }
      }
      if (cpos > 0 && substr(line, cpos) ~ /device-zone-ok: +[A-Za-z0-9_]/) next
      print $0
    }'
}
hits="$(grep -rnE "$pattern" --include='*.kt' --include='*.java' . | grep -E '/src/main/' | keep_hits || true)"
if [ -n "$hits" ]; then
  echo "App code reads the phone's time zone. Pass the organisation's zone to the rulebook instead:" >&2
  echo "$hits" >&2
  exit 1
fi
echo "No device time zone in app code."
