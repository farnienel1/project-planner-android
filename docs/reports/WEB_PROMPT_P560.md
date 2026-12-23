# Web prompt: the time a change was queued offline (P560)

Written 23 Dec 2026 from the Android chat, against the rulebook mirror 1.143.0 (parity A16, known issue #470).

On the iPhone, each change waiting to sync shows when it was made ("23 Dec 2026 at 09:14") in the sync list. The
iPhone words that itself, in the phone's own time zone. Android may not word a date itself, so its list leaves it out.

## For you

1. Open a **web** chat in `project-planner-web` and paste the block below.
2. Let it finish, get its independent review, and merge it when the checks are green.
3. In the Android chat, type `rulebook <VERSION> merged`. Android syncs it in its own "Sync rulebook <VERSION>" PR, then
   shows the line and closes the row.

```text
Task: Android proposal P560 (RULEBOOK §2, the offline queue). Keep every other answer as it is.

Today: offlineLastUpdatedLabel(instant, timeZone) gives "Last updated 24 Oct 2026, 14:05". Nothing gives the same date
and time without "Last updated", for a change waiting to sync. iOS words it in Swift, in the phone's zone
(OfflineOutboxStore.swift displayDetail: createdAt.formatted(date: .abbreviated, time: .shortened)).

Proposal: export offlineQueuedAtLabel(instant, timeZone), the date and time a queued change was made, in the
organisation's zone, worded as offlineLastUpdatedLabel words it ("24 Oct 2026, 14:05"). An unknown zone or an invalid
instant is handled as offlineLastUpdatedLabel handles it. Name it in the rulebook next to offlineLastUpdatedLabel, and
add contract ruleCalls: one in winter, one in summer time, one in a zone ahead of UTC that changes the day. Bump the
rulebook version and note it in the changelog.

For the iPhone (its own session): use it in the sync list, so both apps show the organisation's time.
```
