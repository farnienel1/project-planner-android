#!/usr/bin/env bash
# Business dates use the organisation's time zone, passed to the rulebook explicitly (organizationTimeZone).
# The phone's own zone must never decide a day key, a pay week or "today" (rulebook 1.12.0: New Zealand days were
# one day out). Fails if app code reads the device zone. Tests are exempt. A deliberate, reviewed use can carry
# the comment `device-zone-ok: <reason>` on the same line (the reason may not be empty).
#
# Besides the direct reads (ZoneId.systemDefault, TimeZone.getDefault, LocalDate.now() …) it catches the indirect ones
# (launch checklist 6.6): method references (ZoneId::systemDefault, LocalDate::now), android.text.format.DateUtils's
# day helpers (isToday, relative times), android.text.format.Time, java.text.DateFormat.getInstance, and Material's
# DatePicker / DateRangePicker, which mark "today" from the phone's zone (known issue #135): each call needs its own
# reviewed `device-zone-ok:` comment saying how the day is read back (UTC midnight, PickedDay).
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
pattern+="|(DatePicker|DateRangePicker)\("
hits="$(grep -rnE "$pattern" --include='*.kt' --include='*.java' . \
  | grep -E '/src/main/' | grep -vE '^[^:]+:[0-9]+:[[:space:]]*(//|\*|/\*)' | grep -vE 'device-zone-ok: *[^ ]' || true)"
if [ -n "$hits" ]; then
  echo "App code reads the phone's time zone. Pass the organisation's zone to the rulebook instead:" >&2
  echo "$hits" >&2
  exit 1
fi
echo "No device time zone in app code."
