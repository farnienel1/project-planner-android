Addendum to today's launch prompt (21 Dec) — priority change from the owner.

The owner has set the Android launch scope for 27 Dec to "core flows": Home, schedule, warnings, health & safety signing, annual leave and timesheets must work for staff and operatives. Android cannot build timesheet signing until web publishes the rules for it in lib/canonical.

Please change the order of the earlier prompt:

1. Finish Release 1 as written (P400, P401, P440).
2. Next, before Release 1b and Release 2, do these timesheet items, in this order:
   - P232: a timesheet's labour lines and its signed snapshot.
   - P234: the person's own timesheet, sign and money entry. Say what timesheetOwnerWriteFields / timesheetSignOffWriteFields already cover.
   - P233: a reviewer's edited amount.
3. Then go back to Release 1b, Release 2 and the rest, in the order given.

Each release follows your normal process: rulebook version bump, changelog, review, merge. When each release merges, tell the owner the version number, so he can type "rulebook <version> merged" in the Android chat.

If P232, P233 or P234 cannot be done by 24 Dec, say so straight away, so that Android can hide timesheet signing cleanly for launch instead.
