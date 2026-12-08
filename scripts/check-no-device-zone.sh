#!/usr/bin/env bash
# Business dates use the organisation's time zone, passed to the rulebook explicitly (organizationTimeZone).
# The phone's own zone must never decide a day key, a pay week or "today" (rulebook 1.12.0: New Zealand days were
# one day out). Fails if app code reads the device zone. Tests are exempt. A deliberate, reviewed use can carry
# the comment `device-zone-ok: <reason>` on the same line.
set -euo pipefail
ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
cd "$ROOT"
pattern='ZoneId\.systemDefault|TimeZone\.getDefault|TimeZone\.currentSystemDefault|ZoneOffset\.systemDefault|Clock\.systemDefaultZone|Calendar\.getInstance|GregorianCalendar\(|SimpleDateFormat|DateFormat\.(getDateFormat|getTimeFormat|getMediumDateFormat|getLongDateFormat|getDateInstance|getTimeInstance|getDateTimeInstance|format)|DateUtils\.formatDateTime|(LocalDate|LocalDateTime|LocalTime|ZonedDateTime|OffsetDateTime|OffsetTime|YearMonth|Year|MonthDay)\.now\(\)|todayIn\('
hits="$(grep -rnE "$pattern" --include='*.kt' --include='*.java' . \
  | grep -E '/src/main/' | grep -v 'device-zone-ok:' || true)"
if [ -n "$hits" ]; then
  echo "App code reads the phone's time zone. Pass the organisation's zone to the rulebook instead:" >&2
  echo "$hits" >&2
  exit 1
fi
echo "No device time zone in app code."
