# Web prompt: P602, signature times lose their milliseconds on the phones

Paste into a web session. Found on Android on 24 Dec 2026, rulebook 1.163.0, by a test against web's real security rules.

`timesheetTimestampMs` (`lib/canonical/timesheetPeriod.ts`) reads a `{ seconds, nanoseconds }` value as `seconds * 1000` and
drops the nanoseconds. The website hands over the SDK's Timestamp (`toDate`), so it gets the millisecond. The phones hand
over JSON, so `parseTimesheetStatusFields` and `timesheetLoadedSheet` give them `operativeSignedAt`, `managerSignedAt` and
`exportedAt` rounded down to the second. `documentInstantMs` reads the same value exactly.

In practice: a phone that compares or passes on one of these times differs from the website by up to a second, for example a
notice id made from the signature time (`|sig{ms}`).

Please decide, and put it in the rulebook:

1. Should `timesheetTimestampMs` add `Math.floor(nanoseconds / 1e6)`, as `documentInstantMs` does?
2. Does anything stored or compared today depend on the rounded value (`TIMESHEET_INVOICE_EXPORT_LEFTOVER_MS`, notice ids)?

With contract samples whose nanoseconds are not 0, and the rulebook version, so Android can take it with its next sync.
