# Web prompt: P750, a timesheet kept under a login that is gone can't be read by its owner

Paste this into a web session (`project-planner-web`). Android changes nothing on web or the iPhone itself.

**What happens today.** A person's timesheet can be stored under an older login (`timesheet_{oldId}_…`, `userId` the old id),
with the old id in `formerUserIds` on their own users document. `firestore.rules` `organizations/{org}/settings/{settingId}`:

- **write:** allowed. `tsIsSubject()` accepts a sheet whose id names one of the caller's own ids.
- **read, private pay off:** allowed.
- **read, private pay on:** refused, unless a `users` document or an Operatives row with the person's email still stands
  under the old id (`canViewPayOfAsMember`). When an invite is accepted, the placeholder document is deleted, so
  it usually does not.

So the person can't open, sign or add price work to that one sheet on web, the iPhone or Android. An admin still sees it.

- **list, with either switch:** refused to an operative for any id but their current one (`tests/timesheetLookups.rules.test.ts`, "known
  limit"), so My Timesheets leaves the sheet out and that pay run can look as if nobody had opened it.

**Checked** on the Firestore emulator with web's `firestore.rules` as published with rulebook 1.165.0, `enforcedReads`, `privatePay`
and `operativeOwnLeave` on: read 403, save 200; with the old `users` document still there: read 200, save 200.

**Please decide and change:** the read accepts a sheet whose id or `userId` is one of the caller's own ids, the same test the write
uses (`tsIdIsCallers`), for the single read and for the list (`userId ==` one of the caller's own ids), with a rules test for each case. This is a security rules change, so the owner deploys it.

**Android then:** `OwnTimesheetEntriesRulesEmulatorTest.aSheetUnderALoginThatIsGoneIsNotSaidToBeSaved` and
`OwnTimesheetSignRulesEmulatorTest.aSheetUnderALoginThatIsGoneIsNotSaidToBeSigned` fail and are changed to expect the save and the signature.
No app change: My Timesheets already asks for every id.

## A second question for the same session: whose managers may change a booking on a job stored twice

Some older jobs are stored in both `projects` and `smallWorks` under one id (known issue #842). Who may change a booking on
one has three answers today: §16 "Booking kind" and `firestore.rules` `managerMayWriteBookingData` go by the job the booking
names (`jobCollection`), and the security rules by the managers of either when it names none; the iPhone goes by the project's managers, except on
a job's own Schedule page, where it goes by that page's job (`ProjectDetailView.swift:1641`); `canWriteBooking` leaves the
choice of job to each app. **Proposal:** one function in `lib/canonical` that takes the booking and the stored jobs with its id
and answers whose managers may change it, the booking that names none included, used by all three apps.
