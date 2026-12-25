# Rows from branch holidays-quiet-2

Daily Overview and a job's Scheduling no longer say that bank holidays could not be loaded, as the website and the iPhone.

## docs/ANDROID_KNOWN_ISSUES.md

| 9 | ~~Android's Daily Overview gets no bank holidays~~ **Fixed** | — | Android loads Nager.Date `PublicHolidays/{year}/{country}` as iOS does (no key; `HttpNagerDateSource`, saved in the app's cache folder for offline use) for the country `bankHolidayNagerCountry` gives for the organisation's region (`parseCompanyDetails`), and passes `bankHolidayDayKeysForRegion`'s days (`bankHolidaysForRegion`, rulebook 1.121.0) as `bankHolidayDayKeys` to `dailyOverviewDay`, as `nonWorkingDayKeys` to `siteMapLeaveSummary` and to the job grid's `jobScheduleLeaveMarks`. When they can't be loaded the day, the map and the job grid show without them and say nothing of it, as the website and the iPhone (Q149, branch `holidays-quiet-2`; ~~Daily Overview and a job's Scheduling had a notice of their own~~). Annual leave still says so, as the iPhone's page does. `DailyOverviewDataTest`, `ScheduleDataTest` and `AnnualLeaveDataTest` check it with a fake source. |
