# Web prompt: P620 and P621 (the Weekly report's reads)

Paste into a web session. Android found both while building Generate Report on rulebook 1.163.0 (RULEBOOK §7, "Built only from complete reads"). Neither holds up launch: Android refuses the report in both cases, which is the safe side.

**P620. Bank holidays that cannot be loaded.** §7 lets Generate Report run only when "the bank holidays are loaded" (`weeklyReportGenerateCheck`, `bankHolidaysLoaded`). `components/annual-leave/useOrgBankHolidays.ts` counts a failed load as loaded with none, so the website makes a report in which a bank holiday inside a week of leave counts as leave. Android stops with `WEEKLY_REPORT_GENERATE_FAILED_MESSAGE`. Please decide, and put it in the rulebook:

1. A failed load: does the report stop (and with which words), or go on and say so?
2. A country the holiday service has no list for: is that "loaded with none"? If not, that company can never make a report.

**P621. The list of deleted people that cannot be read.** `reportReadsCheck` takes no input for `organizations/{org}/deletedPeople`. On the website a failed read is the same as an empty list, so a deleted person's leave loses "Former: Jane Smith" and nobody is told. Android stops. Please add `formerPeopleFailed` to `reportReadsCheck`, or write in §7 that the report may go on without the names.

For each: the function or words, the contract samples, and the rulebook version, so Android can take it with its next sync.
