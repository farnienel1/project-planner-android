# For the next batch docs PR (coordinator's list, 23 Dec 2026)

Do these after the next combined run has merged, in one docs PR: `python3 scripts/apply-doc-rows.py --apply`, then
`python3 docs/coordinator/refresh-asks.py`, then the items below. Read every OLD / NEW pair the first script prints.

**Checklist (`docs/ANDROID_PARITY_CHECKLIST.md`)**
- A7, A16 and A80 are ready for ✅ once #376 has merged and its screen tests passed. A1, A6 and A82 stay 🟡 (A6 needs the
  owner's phone check of the app lock). Then update the owner's checklist page too.
- A26 / A28: drop P14 from the waiting column. A72: drop P161. A78: P8 is now Crashlytics. A49 / A69: P79 is `personSignatureName` (1.147.0).

**Known issues (`docs/ANDROID_KNOWN_ISSUES.md`)**
- #145 is stale: the booking toast is built (#287, `BookingToastTracker`). Left: which notice raises it is copied from Swift until P217.
- #67, #109, #465 and A34 still say Dismiss or the card words wait for P63 / P64. Those shipped in 1.149.0: what is left is
  Android's own work, except clash cards (P544).
- New Low from #382's review: the Clashes chip on Warnings still shows "· 0" and "No active warnings" when its check was skipped
  (`WarningsScreen.kt`, `SKIPPED_BY_FILTER`).
- Row 150: keep the combined text in `docs/rows/trade-payrun-logo-146.md` and delete the copy in `docs/rows/edit-add-user-147.md`.

**Web requests (`docs/reports/WEB_ASKS_FOR_LAUNCH.md`)**
- Drop P14, P161 (iPhone only), P8 and P560, and every number shipped in 1.144.0-1.149.0. Move P217 and P77 out of the blocking group.
- Tell web: `docs/RULEBOOK.md:2271` (an old changelog entry) says "Rules 1.148.0" where it said "Rules x.y.z".

**Other**
- `docs/ANDROID_DECISIONS.md:10` and `docs/ANDROID_ARCHITECTURE.md:20` still say "No Crashlytics" (8 Dec). The owner chose
  Crashlytics on 23 Dec: correct both with or after #379.
- Bring `ANDROID_PARITY.md` (feature list, repo root) up to date and write the final report the owner asked for in his 23 Dec brief.
