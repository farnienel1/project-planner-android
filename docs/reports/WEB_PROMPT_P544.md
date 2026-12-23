# Web prompt: P544 (23 Dec 2026)

Written from the Android chat against rulebook 1.149.0. Rulebook 1.149.0 (P63, P64) gives every Warnings card its words (`warningCard`) and its Dismiss (`warningDismissRequest`). For a clash, both take the clash's `entries` (`ClashCardEntry`), and the rulebook has no builder for an entry. Web builds them in `lib/warnings` and iOS in Swift, and the two differ. So Android's clash cards keep their current words and get no Dismiss until this ships. The owner's rule (23 Dec) is that every shared decision lives in the rulebook and Android builds no temporary version. Android known issue #466.

## For you

1. Open a **web** chat in `project-planner-web` and paste the block below.
2. Merge it once it is green and reviewed, then tell the Android chat the version.

```text
Task: one rulebook minor release with one Android proposal for Warnings' clash cards (RULEBOOK §5, after 1.149.0 / P63, P64). Plain JSON in and out (day keys YYYY-MM-DD, the organisation's zone); contract ruleCalls, changelog and iOS hand-off as usual.

P544 — build a clash card's entries in the rulebook (clashCardEntry)
warningCard and warningDismissRequest take a clash's entries: { bookingId, managerBookingId?, jobNumber?, siteName?, isSmallWorks?, locationLabel, timeLabel, startMinutes, endMinutes, hoursLabel }. Today each app builds them in its own code:
 - web lib/scheduling/bookingClashUtils.ts clashEntryFromOperativeBooking and lib/warnings/managerClashWarnings.ts clashEntryFromManagerBooking (with lib/warnings/clashIntervals.ts operativeClashInterval / managerClashInterval / paidHoursForOperativeBooking, and formatWarningHours);
 - iOS Core/WarningsComputation.swift operativeTimelineEntry (:1670) and managerTimelineEntry (Swift).
Decisions in there that are in no rulebook function:
 1. The interval when slotInterval gives none: both apps use 08:00–17:00.
 2. The hours text (hoursLabel): web formatWarningHours, iOS ScheduleCoverageFormat.hours ("7.25h"). The two differ, and hoursLabel feeds clashEntryIsAllDay.
 3. A manager booking's place: iOS words it in Swift (Site survey, the custom name else "Custom", the job number else "Site", …). Web passes a locationLabel it builds elsewhere.
 4. A stored clock read as HH:mm before slotInterval (web clockText).
Ask: clashCardEntry(booking, { kind: 'operative' | 'manager', job, payrollPolicy, dayKey, timeZone }) → ClashCardEntry, from the stored booking (parseBookingDocument / parseManagerSiteBookingDocument) and its job, or one call per clash group. Web's two builders become thin wrappers. Please raise the hours text difference (2) with the owner, unless it is already decided.
```
