# Web prompt: P620 and P621 (the Weekly report's reads)

Paste into a web session. Android found both while building Generate Report on rulebook 1.163.0 (RULEBOOK §7, "Built only from complete reads"). Neither holds up launch: Android does what the website and the iPhone do today (owner, 24 Dec). In both cases, though, all three apps make a report with something missing and say nothing about it.

**P620. Bank holidays that cannot be loaded.** §7 lets Generate Report run only when "the bank holidays are loaded" (`weeklyReportGenerateCheck`, `bankHolidaysLoaded`). `components/annual-leave/useOrgBankHolidays.ts` counts a failed load as loaded with none, so a bank holiday inside a week of leave counts as leave. Please decide, and put it in the rulebook:

1. A failed load: does the report stop, or go on and say so? With which words?
2. A country the holiday service has no list for: is that "loaded with none"? If it stops the report, that company can never make one.
3. A range over two years where one year fails: the website drops every day, the iPhone and Android keep the year that loaded. Which is right?

**P621. The list of deleted people that cannot be read.** `reportReadsCheck` takes no input for `organizations/{org}/deletedPeople`. A failed read is the same as an empty list on all three apps, so a deleted person's leave loses "Former: Jane Smith" and nobody is told. Please add `formerPeopleFailed` to `reportReadsCheck`, or write in §7 that the report may go on without the names.

For each: the function or words, the contract samples, and the rulebook version, so Android can take it with its next sync.
