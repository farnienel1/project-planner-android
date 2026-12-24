# Web prompt: P602, signature times lose their milliseconds on Android

Paste into a web session. Found on Android on 24 Dec 2026, rulebook 1.163.0, by a test against web's real security rules.

`timesheetTimestampMs` (`lib/canonical/timesheetPeriod.ts`) reads a `{ seconds, nanoseconds }` value as `seconds * 1000` and
drops the nanoseconds. The website hands over the SDK's Timestamp (`toDate`), so it gets the millisecond. Android hands
over JSON, so `parseTimesheetStatusFields` and `timesheetLoadedSheet` give it `operativeSignedAt`, `managerSignedAt` and
`exportedAt` rounded down to the second. `documentInstantMs` reads the same value exactly.

(The iPhone's code never calls `timesheetLoadedSheet`, so whether it meets the rounding is not known.)

In practice: Android, when it compares or passes on one of these times, differs from the website by up to a second, for example a
notice id made from the signature time (`|sig{ms}`).

Please decide, and put it in the rulebook:

1. Should `timesheetTimestampMs` add `Math.floor(nanoseconds / 1e6)`, as `documentInstantMs` does?
2. Does anything stored or compared today depend on the rounded value (`TIMESHEET_INVOICE_EXPORT_LEFTOVER_MS`, notice ids)?

With contract samples whose nanoseconds are not 0, and the rulebook version, so Android can take it with its next sync.
