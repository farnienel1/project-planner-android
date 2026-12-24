# Web prompt: P688, a day's overtime over several bookings

Paste this into a web session (`project-planner-web`). Android changes nothing on web or the iPhone itself.

**What happens today.** My Schedule's "Total hours" card says how much of the day is overtime: "incl. 2h OT × 1.5 = 3h"
(`overtimeIncludedText`). With one booking on the day, Android gets the figures from `payrollMultipliedHours`. With two or
more bookings that each have overtime, the iPhone adds them in Swift (`MyScheduleView.swift` `mergedDaySegments`): the clock
hours and the breaks are summed, one rate gives "incl. 4h OT × 1.5 = 6h", and several rates give "incl. 4h OT" with no sum.
The rulebook has no function for that, so Android leaves the line out on such a day. The day's total is right on all of them.

**What is asked for.** One function in `lib/canonical`, for example `dayOvertimeIncludedText(results)`, that takes the
day's `payrollHoursResult` answers (or their `payrollMultipliedHours`) and gives the finished words, '' with no overtime:

1. one rate: "incl. 4h OT × 1.5 = 6h", with the breaks worked in them taken off as `overtimeTotalText` does;
2. several rates: "incl. 4h OT", as `bookedWithOvertimeText` already does for a week.

**Who uses it.** Android's My Schedule at once (known issue #678); the iPhone can then drop its own sum.

**Tests.** One booking, two at one rate, two at different rates, one with a break worked in the overtime, none.
