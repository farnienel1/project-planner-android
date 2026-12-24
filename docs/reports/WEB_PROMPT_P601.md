# Web prompt: P601, a signature on a timesheet that changed meanwhile

Paste this into a web session (`project-planner-web`). Android changes nothing on web or the iPhone itself.

**What happens today.** A person opens their own timesheet, and the sheet is changed on another device (a price work
entry, a booking decision) before they press sign.

| App | What it does |
|---|---|
| Web, iPhone | Save the signature on the newer sheet, which the person has not seen |
| Android (branch `own-timesheet-sign`) | Signs nothing and says: "This timesheet changed since you opened it, so it was not signed. Check it and sign again." |

Android compares the sheet it showed with the one just read (two `timesheetLoadedSheet` answers) and stops when they
differ. No rulebook function decides this, so each app has its own behaviour and Android its own words.

**Please add to `lib/canonical`, with a rulebook version bump:**

1. Owner decision first: does a signature stand on a sheet that changed since the person saw it? Recommendation: no.
   A line manager's signature already does not (`TIMESHEET_COUNTER_SIGN_CHANGED_MESSAGE`).
2. A refusal of the person's signature in `timesheetSavePlan`, beside the line manager's, judged on the sheet read just
   before the write, with its own message constant. Which differences count (the entries, the decisions, the bookings
   signed, not `updatedAt`) belongs in the rule.
3. Contract samples: unchanged, a changed entry, a changed decision, a sheet first stored meanwhile.
4. If wanted in the same version: constants for the words beside the button while something loads, and for a sheet that
   is not waiting for the person's signature.

Android then drops its own comparison and its own words.
