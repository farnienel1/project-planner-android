# Web prompt: the own timesheet's save and sign steps that are not in the rulebook yet (23 Dec 2026)

Written 23 Dec 2026 from the Android chat (branch `timesheets-own-save`), against the mirror at rulebook 1.140.0 and the
web repo as attached to the session.

**Why:** rulebook 1.139.0 / 1.140.0 put the timesheet save itself in the rulebook (`timesheetSavePlan`,
`timesheetSaveRefusal`, `timesheetDocumentWriteFields`, `timesheetSignOffWriteFields`, `timesheetSubmittedNotice`,
`timesheetSubmittedRecipients`). Before a save, though, the web page and the iPhone still decide in their own code what
the sheet passed as `next` looks like. Under the owner's rule (23 Dec: "no rulebook function means stop and report"),
Android cannot sign or save the person's own timesheet until these are rules. [Certain: read in the code named below]

| Proposal | What the page decides today | Web code | iOS code |
|---|---|---|---|
| P490 | **What a person's signature puts on the sheet**: the signature fields, the signed-bookings record with `operativeSignedBookingsAt: null`, `operativeSignedBookingsAtPending: true` and `operativeSignedBookingsSignedAt` set to the same instant, and, for a self-signed person, clearing any stored line manager signature (`applySelfApprovalIfNoLineManager`) | `components/timesheets/TimesheetPeriodPage.tsx` `handleOperativeSign`; `lib/timesheets/timesheetApprovalPolicy.ts` | `InvoicingView.swift` `applySelfApprovalIfNoLineManager` (:911) and the sign action |
| P491 | **The signed copy step of every save**: when the labour lines are collected for `timesheetSignedSnapshot` (`needsLines`: no copy yet, or not exported and either re-signed after a booking change or a copy frozen with no lines; only when fully approved), the `rebuildSnapshot` / `refreshSignedMoney` flags for each action (the person's signature: `bookingsReopened && selfSigned` / `selfSigned`; the counter-signature: `bookingsReopened` / true), and clearing `weeklyReportOverride` when the rule returns none | `lib/timesheets/weeklyReportOverride.ts` `applyWeeklyReportOverride`; `TimesheetPeriodPage.tsx` `persist` | `saveToCloud` (`InvoicingView.swift` :1323) |
| P492 | **The price work and expense entry forms**: a blank title is saved as "Untitled price work" / "Untitled expense"; a new entry's id; the date and end date checks before save (the rulebook says the form cannot be saved without them but names no function) | `TimesheetPeriodPage.tsx` entry dialog (:3800–3870) | the iPhone's entry sheets |
| P493 | **Clearing signatures** differs: web `clearSignatures` keeps `approvedAt`, the iPhone clears it, and both reset every entry to approved. One rule, so Android does not pick one | `timesheetApprovalPolicy.ts` `clearSignatures` | `InvoicingView.swift` `clearSignatures` (:927) |

Owner, 23 Dec: asked what the rulebook says. The rulebook treats `approvedAt` as the line manager's signature (`managerSignedAt`, or the older `approvedAt`, the fields the security rules test), so a cleared sheet that keeps `approvedAt` still reads as manager-signed. Recommendation: clear it, as the iPhone does.

Already in the rulebook, so it needs nothing here: the job number and evidence checks (`timesheetSaveRefusal`,
`priceWorkJobNumberError`, `EXPENSE_EVIDENCE_REQUIRED_MESSAGE`), the evidence path (`payeClaimEvidencePath`), the
signed-bookings record (`signedTimesheetBookingRecord`, `timesheetSignedLiveLines`), the "manager who agreed this"
suggestions (`agreedManagerSuggestions`, `AGREED_MANAGER_SUGGESTIONS_MAX`, 1.43.0), who gets "needs sign-off"
(`timesheetSubmittedRecipients`, `timesheetRequiresManagerCounterSign`) and its words (`timesheetSubmittedNotice`).

## For the owner

1. Open a **web** chat in `project-planner-web` and paste PART A.
2. P493: Owner to confirm (recommendation: clear it). When a signature is cleared, does `approvedAt` go too (iPhone) or stay (web)?
3. When it is merged, type `rulebook <VERSION> merged` in the Android chat. Android syncs it, then builds sign and save.

---

## PART A: paste into the web chat

Move these four steps of the own-timesheet save and sign into `lib/canonical`, unchanged in what they write (golden
tests recorded before the move, as for P234), with a rulebook version bump and `ruleCalls` in the contract:

1. P490 `timesheetOwnerSignNext({ sheet, signedAtMs, signedByName, signatureImageBase64, liveLines, liveBookings, selfSigned })` → the `next` sheet the person's signature saves through `timesheetSavePlan`.
2. P491 `timesheetSnapshotStep({ sheet, action: 'save' | 'ownerSign' | 'counterSign', bookingsReopened, selfSigned, fullyApproved, exportedAtStored })` → `{ collectLines, rebuildSnapshot, refreshSignedMoney }`, and `timesheetSignedSnapshot`'s "none" read as "clear the copy" inside the rule.
3. P492 `timesheetEntryDraft({ kind, title, details, amount, dateKey, endDateKey, includeEndDate, jobNumber, evidence, id })` → `{ entry, error }`, with the "Untitled …" words as constants.
4. P493 `timesheetClearedSignatures(sheet)` → the sheet with its signatures cleared, once the owner confirms `approvedAt` (recommendation: clear it).
