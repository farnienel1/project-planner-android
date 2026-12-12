#!/usr/bin/env bash
# Kotlin never works out a shared business answer itself (AGENTS.md hard rule 3, "Never write a second calculator";
# Rule 0). It passes inputs to the rulebook through the typed RulebookEngine wrappers in core/rulebook and shows the
# answer. This guard fails the shapes that usually mean a screen, view model or repository decides a rule itself.
#
# What is scanned: every Kotlin and Java file under a src/ folder of every module except core/rulebook, in the shipped
# source sets (src/main, src/debug, src/release, flavours …). src/test*, src/androidTest* and src/testFixtures* are not.
# Comments are blanked first. String literals are blanked too, except for the two checks that look for a word inside
# a string (zone-literal, role-toggle). A comment or a string that only mentions a pattern doesn't count.
#
# The checks (name: what it catches):
#   raw-engine-call   engine.call(…), callWithMaps(…), RuleCall(…), or the packed script's object ProjectPlannerCanonical,
#                     outside core/rulebook. Screens and repositories go through the typed wrapper
#                     (suspend fun RulebookEngine.<rule>(…)), which is where the JSON shape and the iOS twin live.
#                     Exported constants (constant / textConstant / constantStrings …) stay allowed: they are read,
#                     not decided.
#   hours-pay-math    A decimal number used to multiply or divide on a line about hours, minutes, overtime or money
#                     (x * 1.5 on an overtime line, (end - start) / 60.0 for hours), or a value named …Hours / …Rate / …Pay / …Wage / …Salary / …Overtime / …Multiplier /
#                     …Amount / …Price / …Cost that is multiplied or divided. Hours, overtime and pay come from the
#                     rulebook (payrollHoursResult, payForHours, formatOverviewHours …). Float literals (0.5f) are
#                     not counted: Compose sizes and colours use them.
#   date-math         Counting or stepping business days and spans in Kotlin: ChronoUnit.X.between, Duration.between,
#                     Period.between, .until(…), plusDays / minusDays / plusWeeks / minusWeeks, toDays() / toHours() /
#                     toMinutes(), inWholeDays / inWholeHours / inWholeMinutes, daysUntil, datesUntil,
#                     DateTimeUnit.DAY / WEEK. Day keys are stepped and counted by the rulebook (addCalendarDayKeys …).
#   weekday-rule      Weekend or week decided from a weekday number or a week field: dayOfWeek compared with a number
#                     or tested with "in", DayOfWeek.SATURDAY / SUNDAY, WeekFields, IsoFields, ALIGNED_WEEK_OF_…,
#                     weekOfYear. The rulebook has isWeekendDayKey, weekendRuleForIsoWeekday and the pay weeks.
#   zone-literal      A hard-coded IANA zone ("Europe/London") or ZoneId.of("…"). The organisation's zone comes from
#                     the rulebook (organizationTimeZone). (The phone's own zone is check-no-device-zone.sh's job.)
#   role-toggle       The permission toggles adminAccess / managerAccess named in app code. Who is an admin or a
#                     manager is the rulebook's answer (permissionLevelOf, canManage…); a users document is passed whole.
#   email-equality    Two emails compared after lowercase() / trim(), or with equals(…, ignoreCase = true). Matching
#                     a person by email is the rulebook's (emailKey, linkedRosterRowFor …).
#   clock-hour        A fixed clock hour compared (.hour >= 9, hour >= 7 && hour < 18). Standard hours, cut-offs and
#                     windows come from the organisation's policy through the rulebook.
#
# Limits [Likely] (review still matters; this catches the common shapes, not every one):
#   - A value read by its JSON key (row.dbl("paidHours") * 60) has no name to match, so it is not seen by
#     hours-pay-math; nor is integer arithmetic on a name outside the list (minutes / 60 for a clock face is allowed).
#   - Status and role strings ("approved", "admin" …) compared in a when / if are NOT checked: on main they almost
#     all map the rulebook's own answer to a colour or a string resource, so no pattern tells a bypass apart.
#   - Calendar month grids (plusMonths, lengthOfMonth, dayOfWeek.value - 1 for leading blanks) are display layout and
#     are not checked.
#   - A string template that holds a quote inside "${…}" can confuse the blanker, which may hide or expose code after it.
#
# Allowlist: scripts/rulebook-bypass-allowlist.txt, one "check|path|count|reason" per line. A listed file may have
# exactly that many hits of that check: more fails (a new bypass), fewer fails until the count is lowered (so a fix is
# locked in), and an entry whose file or hits are gone fails until it is removed. Every entry needs a reason a reviewer
# can challenge and a row in docs/ANDROID_KNOWN_ISSUES.md.
#
# iOS twin: ProjectPlannerTests/RulebookBypassGuardTests.swift (the per-file ratchet with an allowList and baseline).
#
#   bash scripts/check-no-rulebook-bypass.sh                         check the repo
#   bash scripts/check-no-rulebook-bypass.sh --root DIR --allowlist FILE   check another tree (the self-test uses it)
#   bash scripts/test-check-no-rulebook-bypass.sh                    prove each check fires on a bad sample and passes a good one
set -euo pipefail
SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
ROOT="$(cd "$SCRIPT_DIR/.." && pwd)"
ALLOWLIST="$SCRIPT_DIR/rulebook-bypass-allowlist.txt"
while [ $# -gt 0 ]; do
  case "$1" in
    --root) ROOT="$(cd "$2" && pwd)"; shift 2 ;;
    --allowlist) ALLOWLIST="$2"; shift 2 ;;
    *) echo "check-no-rulebook-bypass: unknown argument $1" >&2; exit 2 ;;
  esac
done
if ! command -v perl >/dev/null 2>&1; then
  echo "check-no-rulebook-bypass: perl is not installed, so no file can be checked. Install perl and run it again." >&2
  exit 2
fi
if [ ! -f "$ALLOWLIST" ]; then
  echo "check-no-rulebook-bypass: the allowlist $ALLOWLIST is missing." >&2
  exit 2
fi
ALLOWLIST="$(cd "$(dirname "$ALLOWLIST")" && pwd)/$(basename "$ALLOWLIST")"
cd "$ROOT"

# Scans the files named on the command line, compares the hits with the allowlist ($ALLOWLIST in the environment),
# prints every problem and exits 1 if there is one.
read -r -d '' DETECT <<'PERL' || true
use strict; use warnings;
my %reason = (
  'raw-engine-call' => "calls the rulebook engine by a function name. Use the typed wrapper in core/rulebook (suspend fun RulebookEngine.<rule>), or add one there.",
  'hours-pay-math'  => "works out hours, overtime or pay in Kotlin. Ask the rulebook (payrollHoursResult, payForHours, formatOverviewHours ...) and show its answer.",
  'date-math'       => "counts or steps business days or time spans in Kotlin. Ask the rulebook (addCalendarDayKeys, day-key rules ...) with the organisation's zone.",
  'weekday-rule'    => "decides a weekend or a week from a weekday number or week field. Ask the rulebook (isWeekendDayKey, weekendRuleForIsoWeekday, pay weeks).",
  'zone-literal'    => "hard-codes a time zone. Use the organisation's zone from the rulebook (organizationTimeZone).",
  'role-toggle'     => "reads the adminAccess / managerAccess toggle itself. Who is an admin or manager is the rulebook's answer (permissionLevelOf, canManage...).",
  'email-equality'  => "matches people by comparing emails in Kotlin. Ask the rulebook (emailKey, linkedRosterRowFor ...).",
  'clock-hour'      => "compares a fixed clock hour. Standard hours and cut-offs come from the organisation's policy through the rulebook.",
);
my $NAME = '(?:\w*(?:Hours|Rate|Pay|Wage|Salary|Overtime|Multiplier|Amount|Price|Cost)|hours|rate|pay|wage|salary|overtime|multiplier|amount|price|cost)';
my $WORD = '(?i:hour|minute|overtime|wage|salary|multiplier|amount|price|cost)|\\bpay|Pay|\\brate\\b|Rate\\b';
my $DEC = '\d[\d_]*\.\d+(?![\d.]|[fFeE])';
# Checks on code with comments AND strings blanked.
my @code = (
  ['raw-engine-call', qr/(?:\.|::)\s*(?:call|callWithMaps)\s*\(|\bcallWithMaps\s*\(|\bRuleCall\s*\(|\bProjectPlannerCanonical\b/],
  ['hours-pay-math',  qr/\b$NAME\b\s*\)?\s*[*\/](?![*\/])|[*\/]=?\s*\(?\s*$NAME\b(?!\s*\()/],
  # A decimal factor counts only on a line that is about time or money (a logo scaled by 60.0 is not).
  ['hours-pay-math',  qr/[*\/]=?\s*\(?\s*$DEC|(?<![\w.])$DEC\s*[*\/]/, qr/$WORD/],
  ['date-math',       qr/\bChronoUnit\s*\.\s*\w+\s*\.\s*between\b|\b(?:Duration|Period)\s*\.\s*between\b|\.\s*until\s*\(|\b(?:plus|minus)(?:Days|Weeks)\s*\(|\.\s*to(?:Days|Hours|Minutes)(?:Part)?\s*\(|\binWhole(?:Days|Hours|Minutes)\b|\b(?:days|months|years)Until\s*\(|\bdatesUntil\s*\(|\bDateTimeUnit\s*\.\s*(?:DAY|WEEK)\b/],
  ['weekday-rule',    qr/\bdayOfWeek\b[\w?.!:\s]*?\)?\s*(?:==|!=|>=|<=|>|<)\s*\d|\bdayOfWeek\b[\w?.!:\s]*?\)?\s+in\b|\bDayOfWeek\s*\.\s*(?:SATURDAY|SUNDAY)\b|\bWeekFields\b|\bIsoFields\b|\bALIGNED_WEEK_OF_\w+|\bweekOfYear\b|\bweekBasedYear\b/],
  ['email-equality',  qr/\b\w*[eE]mail\w*\b[\w?.!()\s]*?\.\s*(?:lowercase|uppercase|trim)\s*\(\s*\)[\w?.!()\s]*?(?:==|!=)|(?:==|!=)\s*[\w?.!()\s]*?\b\w*[eE]mail\w*\b[\w?.!()\s]*?\.\s*(?:lowercase|uppercase)\s*\(|\b\w*[eE]mail\w*\b[^\n]*?\.\s*equals\s*\([^\n]*?ignoreCase\s*=\s*true/],
  ['clock-hour',      qr/\.\s*hour\s*(?:==|!=|>=|<=|>|<)\s*\d|\bhour\s*(?:>=|>)\s*\d+\s*&&\s*\w*\s*hour\s*(?:<|<=)\s*\d/],
);
# Checks on code with comments blanked and strings kept (the word to find is inside a string).
my @text = (
  ['zone-literal',    qr/"(?:Africa|America|Antarctica|Asia|Atlantic|Australia|Europe|Indian|Pacific|Etc)\/[A-Za-z0-9_+\-\/]+"|\bZoneId\s*\.\s*of\s*\(\s*"/],
  ['role-toggle',     qr/\b(?:adminAccess|managerAccess)\b/],
);
my %reason_of = %reason;
my (@hits, %count);
for my $file (@ARGV) {
  open my $fh, '<', $file or die "$file: $!";
  my $src = do { local $/; <$fh> };
  close $fh;
  my @lines = split /\n/, $src, -1;
  my ($code, $text) = ($src, $src);
  my $blank = sub { my $m = shift; $m =~ s/[^\n]/ /g; $m };
  $code =~ s{(//[^\n]*|/\*.*?\*/|"""(?:.|\n)*?"""|"(?:\\.|[^"\\\n])*"|'(?:\\.|[^'\\\n])*')}{$blank->($1)}gse;
  $text =~ s{(//[^\n]*|/\*.*?\*/)|("""(?:.|\n)*?"""|"(?:\\.|[^"\\\n])*"|'(?:\\.|[^'\\\n])*')}{defined $1 ? $blank->($1) : $2}gse;
  my @c = split /\n/, $code, -1;
  my @t = split /\n/, $text, -1;
  for my $i (0 .. $#c) {
    my %seen;
    for my $k (@code, @text) {
      my $line = (grep { $_ == $k } @text) ? $t[$i] : $c[$i];
      next if $seen{$k->[0]} || $line !~ $k->[1] || ($k->[2] && $line !~ $k->[2]);
      $seen{$k->[0]} = 1;
      push @hits, [$k->[0], $file, $i + 1, $lines[$i]];
      $count{"$k->[0]|$file"}++;
    }
  }
}

# The allowlist: check|path|count|reason.
my $allow = $ENV{ALLOWLIST};
my (%allowed, @problems);
open my $al, '<', $allow or die "$allow: $!";
while (my $row = <$al>) {
  chomp $row;
  next if $row =~ /^\s*(#|$)/;
  my ($check, $path, $n, $why) = split /\|/, $row, 4;
  if (!defined $why || $path eq '' || $n !~ /^[1-9]\d*$/ || $why !~ /\S/) {
    push @problems, "$allow:$.: not \"check|path|count|reason\" with a count of 1 or more and a reason: $row";
  } elsif (!exists $reason_of{$check}) {
    push @problems, "$allow:$.: unknown check \"$check\".";
  } else {
    $allowed{"$check|$path"} = $n;
  }
}
close $al;

for my $key (sort keys %count) {
  my ($check, $path) = split /\|/, $key, 2;
  my ($n, $limit) = ($count{$key}, $allowed{$key} // 0);
  next if $n == $limit;
  if ($n < $limit) {
    push @problems, "$path: [$check] has $n, the allowlist says $limit. A bypass was removed: lower the count in $allow (and update its known-issues row).";
    next;
  }
  my $msg = $limit ? "$path: [$check] has $n, the allowlist allows $limit:\n" : '';
  for my $h (grep { $_->[0] eq $check && $_->[1] eq $path } @hits) {
    (my $shown = $h->[3]) =~ s/^\s+//;
    $msg .= "$h->[1]:$h->[2]: [$check] This line $reason_of{$check}\n    $shown\n";
  }
  chomp $msg;
  push @problems, $msg;
}
for my $key (sort keys %allowed) {
  next if $count{$key};
  my ($check, $path) = split /\|/, $key, 2;
  push @problems, "$path: [$check] is in the allowlist but has no hits (or the file is gone). Remove its line from $allow and close its known-issues row.";
}

if (@problems) {
  print STDERR "$_\n" for @problems;
  printf STDERR "\nBusiness rules written outside the rulebook (%d problem(s)). Kotlin passes inputs to the RulebookEngine wrappers and shows the answer; it never works one out (AGENTS.md hard rule 3).\n", scalar @problems;
  exit 1;
}
printf "No rulebook bypass in app code (%d files checked, %d allowlisted).\n", scalar @ARGV, scalar keys %allowed;
PERL

# Every Kotlin and Java file under a src/ folder, outside core/rulebook, tests and build output.
files=()
while IFS= read -r f; do
  rel="${f#./}"
  case "$rel" in
    core/rulebook/*) continue ;;
    */src/test*/*|*/src/androidTest*/*|*/src/testFixtures*/*) continue ;;
    */src/*) files+=("$rel") ;;
  esac
done < <(find . \( -name build -o -name .gradle -o -name .git -o -name node_modules \) -prune -o -type f \( -name '*.kt' -o -name '*.java' \) -print | LC_ALL=C sort)

ALLOWLIST="$ALLOWLIST" perl -e "$DETECT" ${files[@]+"${files[@]}"}
