# What the web chat is building, and where Android uses it (23 Dec 2026, 20:15 UTC)

For planning only. Never call or build on a function until its version is in Android's mirror (`docs/RULEBOOK.md`'s
`Version:` line). The web chat is the owner's "WEB/IOS 2"; how to reach it is in `docs/HANDOVER.md`. Its own state is in
`docs/HANDOVER.md` of project-planner-web, on branch `claude/handover-23dec` until that is merged. Its versions may still move.

**Merged on web `main`:** up to **1.167.0** (c6b7e82c, checked there 24 Dec). Android has had it on `main` since #415. Next on web, not merged at 18:00 UTC on 24 Dec:

- **1.168.0:** Replace with no signal, a variation's number and its copy in one save.
- **1.169.0 and 1.170.0:** leave notices to the other line managers (`leaveDecisionPeerNotices`: A62, A63), payment run lines
  (`paymentRunGlanceLines`: A76; `paymentRunScheduleRows`: A35), task search (`taskSearch`: A42), deadline history (A43), the catalogue's
  figures (`materialCatalogueCounts`: A50), qualification saves (A59), the leave allowance (`annualLeaveBalance.allowance`: A61), bookings
  waiting to be sent (`offlinePendingBookingOverlay`: A28 to A30, A81).
- **1.171.0:** making your own timesheet (P763 `timesheetSavePlan`: A65) and a reviewer's decisions in the figures before the person signs (P764
  `timesheetDecisionsApply(sheet)`: A67). A reviewer's save made from an older signed copy is refused, so the page must read it again; pass
  `loaded` as the sheet was opened, and send the saves of one sheet one after the other.
- **1.172.0:** P61 and P263 (A18), P78 and P80 (A24), P23 item 24 (A70), P679 (A77), P688, P748 (A54), P769 (A68), P775.
- **The version after that:** P785, the £0 after "Cancel changes".

The names come from the web chat: check each against web's manifest once it is on `main`.

| Release, in merge order | What | Android work it unblocks |
|---|---|---|
| **1.149.0**, merged (Android: #380) | P63 dismissing warnings, P64 card words, P157 job day list, P73 PAYE note | P157 and P73 are in #383, the wrappers for P63 / P64 in #384. Clash cards wait for P544 |
| **1.150.0** = D, merged (Android: in) | P542 weekly report figures | Weekly report: totals and files |
| **1.151.0** = B, merged (Android: #390) | P490-P496 signing your own timesheet, and `personPayProfileIds` / `personPayProfile` | Own timesheet: sign, add, edit and delete (A65). Two pay reads that use only the current id: `core/data/.../PayData.kt` (own timesheet labour, known issue #404) and `core/data/.../AccountData.kt` (My Account pay) |
| **1.152.0 to 1.157.0**, merged together (Android: #393) | G, E, F, I, K and J, the rows below. Exact shapes: web's `docs/ios-handoff/notes/v1.152.0.md` to `v1.157.0.md`, each with an "Android" part | See each row |
| **I** | P241, P242, P238-P240, P13, P113 | Deadlines (changing them) and tasks; the rest is per proposal in `docs/reports/` |
| **G** | P482, P20, P500, P360, P472 | Leave remainders and issuing toolbox talks |
| **E** | P430 calendar export | My Schedule's "Add to calendar": share the .ics file (owner: .ics, P431) |
| **F**, **J**, **K** | P84, P276, P277, P91, P92, P94; P28, P10, P510, P140, P243, P12, P117 and others; materials and sub contractors | See each number in `docs/ANDROID_KNOWN_ISSUES.md` and `docs/rows/` |
| **1.158.0** and **1.159.0**, merged (Android: branch `sync-rulebook-1.161.0`) | P561-P568 Clients and Job types, `variationParentName` (P596 c); clash cards `operativeClashCards` / `managerClashCards` (P544, erased people left out: P598), P585, P583, P573, P580. Shapes: web's `docs/ios-handoff/notes/v1.158.0.md` and `v1.159.0.md` | Dismiss, the rulebook's words and P598 on double-booking cards (core flow 1): branch `clash-cards`. After launch: Clients and Job types (A45), "Add variation" (A52), P585 (#505), P573's `changeId` (#493, #72) |
| **1.160.0** and **1.161.0**, merged (same branch) | The owner's answers of 23 Dec: a booking saved without changing its hours keeps them (`editSlotSave`, `editHoursOnlySave`), a firm's people, Active users, leave one row per record, material send, an admin's trade; one preferred Operatives row | The first three and the preferred row are in that branch. After launch: `materialOneOffRecipientsWith`, `inviteTradeFields`, `leavePhoneLists`, `formerPeople` (#572) |
| **1.162.0**, merged (Android: branch `sync-rulebook-1.162.0`, the copy only) | Toolbox talks, P470 (a) to (d): the library and picker, who can be sent a talk, the schedule time, issuing, sending to further operatives. Shapes: web's `docs/ios-handoff/notes/v1.162.0.md` | Issuing toolbox talks (core flow 3). Pass the sender's own names in `issuer`; make `issueId` once per opened form; read the stored document in the same transaction. The same `issueId` pressed again with more people picked answers `action: "none"`, no message, and notices only for the stored people: show the stored issue's people and send the added ones with `toolboxTalkAddRecipientsWrite` (P610 asks for a fuller answer). A save can be stored and its reply lost: keep the notices of the write you sent until its answer is known, because adding people again gives none. Counts: `toolboxTalkAwaitingCount`, `toolboxTalkSignOffTotals`, and `bannerCount` of `toolboxTalksToSign` (it counts scheduled talks: open owner question, 23 Dec). Settled by the owner, 24 Dec, all as 1.162.0 behaves: nobody who has not finished sign-up is offered; the library keeps the rulebook's trade order; people are told about a scheduled talk when it is saved. Built on branch `issue-toolbox-talk` |
| **1.163.0**, merged (same branch, the copy only) | A job's deadline list in one call (`deadlineList`: tabs, summary, search, filters, sections, order, timeline, empty words), and P600. Shapes: web's `docs/ios-handoff/notes/v1.163.0.md` | Deadlines (core flow 6): the list. Changing a deadline is already in 1.157.0 (row **I**). Pass `items` as stored, each through `parseDeadlineItem`, then `scopedDeadlines`; don't sort; show `responsibleValue`. |
| **1.164.0**, merged (Android: branch `sync-rulebook-1.164.0`, the copy only) | The owner's eleven answers on toolbox talks and deadlines, no new export: two deadlines due the same day go A to Z by title; a job with none says "No deadlines yet" even with a filter on; a missing due date stays missing (`dueMs` null, "No due date", under Later, off the timeline, saved as null). Shapes: web's `docs/ios-handoff/notes/v1.164.0.md` | Deadlines (core flow 6). `sortDeadlines` takes the time zone as a third input; `deadlineEmptyText` takes `noDeadlines` |

## 1.151.0, signing your own timesheet (merged)

The names are checked against the manifest on web `main`; the shapes are the web chat's, so read `docs/RULEBOOK.md` and the contract samples when you sync.
`sheet` is always what `timesheetLoadedSheet` returns.

1. **P490, signing.** `timesheetOwnerSignNext({ sheet, signedAtMs, signedByName, signatureImageBase64, liveLines, liveBookings?, selfSigned })` gives the sheet;
   `timesheetSelfApproved(sheet, { selfSigned })` gives the sheet; `timesheetPersonSigned(sheet)`, `timesheetLineManagerSigned(sheet)` and
   `timesheetSignaturesFrozen(sheet)` are yes or no.
2. **P491, when to rebuild the signed copy.** `timesheetSnapshotStep({ sheet, action: 'save' | 'ownerSign' | 'counterSign', bookingsReopened, selfSigned, fullyApproved? })`
   gives `{ collectLines, rebuildSnapshot, refreshSignedMoney }`.
3. **P492, the price work and expense form.** `timesheetEntryDraft({ kind: 'priceWork' | 'expense', id, title?, details?, jobNumber?, amount, dateKey, includeEndDate?,
   endDateKey?, agreedManagerName?, evidence?, receiptName?, lateExtra?, timeZone })` gives `{ entry, error, errors: { jobNumber, amount, date, endDate, evidence } }`
   (the entry's dates are epoch milliseconds); `timesheetEntryAmount(typed)` gives a number or null.
4. **P493, changing entries after signing.** `timesheetEntryChangeWarning(sheet, { selfSigned })`: show its text before the change.
   `timesheetOwnerEntriesNext({ before, sheet, selfSigned, entriesChanged? })` gives `{ sheet, signatureRemoved }`; `timesheetClearedSignatures(sheet)`;
   `timesheetOwnerEntriesChanged(before, next)`. `timesheetSavePlan` now also returns `signatureRemoved` and refuses more cases, with the words in `refusal`.
5. **P494, amounts shown.** `timesheetLineAmountShown({ amount, paidAmount, decision, decisionsApply })` gives `{ amount, was }`;
   `timesheetTotalsShown({ ...the timesheetTotals inputs, managerHasSigned })` gives `{ totals, extrasLabel, extras, extrasWas, note }`;
   `timesheetEntryListTitles(managerHasSigned)` gives `{ priceWork, expenses }`.
6. **P495, P496.** `personPayProfileIds(person)`, `personPayProfile(person, profiles)`, and `PAY_RATE_HISTORY_COLLECTION`.

Rules it follows: changing price work or an expense after the person signed (the line manager not yet) removes the signature after
the warning. A self-signed person on a sheet an earlier line manager signed can save; the old sign-off goes and they sign
again; the rulebook puts that clearing in the same write as their signature. For a person who has a line manager nothing clears an
old sign-off: it stays stored, readers ignore it, and the line manager's next signature replaces it. "Includes line manager adjustments" shows only when the total differs. An amount the line manager retypes pays the
new amount (owner, 23 Dec).

## 1.150.0, the Weekly report (merged)

Read each person's stored timesheets as `weeklyReportTimesheetReads({ users, range, invoicing, timeZone })` says, pass every stored sheet to
`weeklyReportTimesheetInputs({ users, operatives, storedSheets: [{ id, data }], bookings, managerSiteBookings, jobs, payRateHistory, policyState,
invoicing, range, timeZone, bookingsCoverFromDayKey, nowMs })`, and give its `weeks` and `sheets` to `weeklyReportFigures` as `timesheetWeeks` and
`timesheetSheets`. `bookingsCoverFromDayKey` is a day, '' when every booking is loaded, or null when that isn't known. Before Generate ask
`reportReadsCheck({ timesheetsFailedNames, payRateHistoryFailed, clashApprovalsFailed })`: when `ready` is false show its `message` and Retry. An error from
`weeklyReportTimesheetInputs` also stops the report; it is never shown with gaps. These reads come from the server, not the phone's saved copy.
The exact shapes are in `docs/RULEBOOK.md` §7 and §8 and in the contract samples.

## 1.152.0 to 1.157.0 (merged): what to know before building

Names below are in web's manifest at efde2c3b. The rest is what the web chat said on 23 Dec: check it in the notes.

- **Toolbox talks (1.152.0):** `toolboxTalkReminder` returns `fieldWrites` (`{ fieldPath, value }`) and `arrayRows`, written in one update. Pass it parsed rows.
  `reminderSentAt` is stored as a Timestamp in both. Never write a reminder with `healthSafetySignatureWriteFields`: it replaces the whole entry.
- **Leave lists (1.152.0):** `leavePhoneLists`, `leavePersonPageLists`, `teamLeaveHero`. Today back-to-back records join into one row. The owner has since
  chosen one row per booking, which comes in 1.160.0 with the same name and shape. Do not build on the join.
- **Leave notices (1.152.0):** the three Android already calls also take the person's record (`decidedBy`, `bookedBy`, `manager`), with better fallback names; the names Android passes still work.
- **Your requests (1.152.0):** `leaveRowsForPerson` now gives the latest start first. The comment at `LeaveDisplayRules.kt:95` still says "in the order given": correct it with the leave work.
- **Calendar (1.153.0):** `scheduleCalendarEvents`, `scheduleCalendarIcs`, `scheduleCalendarPackedEvent`, `scheduleCalendarName`, `scheduleCalendarFileName`,
  `scheduleCalendarLeftOutMessage`, `scheduleCalendarResultMessage`, `scheduleCalendarFileMessage`, `SCHEDULE_CALENDAR_COPY`. Its `destinations` subtitles say "on this iPhone": don't show those.
- **Payrun Snapshot and PAYE (1.154.0):** `payrunSnapshotBookingChanges` needs `nowMs`, and each roster person needs `organizationSuperAdmin`
  (`isOrganizationSuperAdmin`), or a founder's own sheet reads as waiting for a line manager; `payrunSnapshotRowHasUnreadSheet` and the two messages serve known issue #570.
- **Deadlines (1.155.0):** `deadlineRescheduled`, `deadlineProgressed`, `deadlineCompleted`, `deadlineReopened`, `deadlineFormSave`, `deadlineFileAttached`, then
  `deadlineListSavePlan` in one Firestore transaction. When a second press finds the deadline already stored, still write the assignments.
- **Sub contractors and wholesalers (1.156.0):** keep one new id for as long as a firm or operative sheet is open, so a retry never makes a second record.
  `wholesalerFields` also takes `wholesalerId`; the stored contacts go in as stored.
- **Site map, audits, H&S hub, sign-in, reminders (1.157.0):** `materialCutOffReminderPlan` takes null when the settings did not load and `{}` when none are stored.

**Merged on web since (1.158.0 to 1.161.0):** see the two rows for them in the table at the top.

## For web, still open (24 Dec)

- **P602** (`docs/reports/WEB_PROMPT_P602.md`, found with #399): `timesheetTimestampMs` drops the nanoseconds of a stored time, so Android reads a signature's time to the whole second.
- **`docs/RULEBOOK.md:2271`**, an old changelog entry, says "Rules 1.148.0" where it said "Rules x.y.z": a find-and-replace changed it by mistake.
- **P601 is agreed** (owner, 24 Dec) and in rulebook 1.167.0: a signature is for the figures the person saw. Android has it on branch
  `use-rulebook-1167`, not joined yet (known issue #574 (1)).
- The other new files are listed under "New since 23 Dec" in `docs/reports/WEB_ASKS_FOR_LAUNCH.md`.
