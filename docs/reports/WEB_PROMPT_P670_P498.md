# Web prompt: P670 and P498, Review Timesheet (A67)

Written 25 Dec 2026 from the Android chat, against rulebook 1.176.0, which has no function for either. P497 (typed "£12" or
"1,250") is the same question as P778 and is not asked here.

## For you

1. Open a **web** chat in `project-planner-web` and paste the first box. When it is merged, paste the second one.
2. **P670 changes one thing on web:** a late extra a line manager has already approved or declined keeps its ✓ ✕ ⚙ until the
   timesheet is exported, as on the iPhone. Today web hides them once nothing waits any more.
3. **P498 changes one line on web and the iPhone:** after £40.00 was changed to £25.00, the ⚙ box says "Original: £40.00".
   Today it says "Original: £25.00". If you want either to stay as it is, say so when you paste.
4. After each merge type `rulebook <VERSION> merged` in the Android chat.

## P670

```text
Task: one small, additive rulebook release for Android proposal P670. No existing function changes.

Today web (components/timesheets/TimesheetPeriodPage.tsx, canManagerReview, canReviewLateExtras, bookingsReopened), the
iPhone (InvoicingView.swift OperativeTimesheetReviewView, canManagerReview, canReviewLateExtra, handleSignOffTapped) and
Android each join the same rulebook answers in their own code to decide which parts of Review Timesheet are open. The
labour lines, price work and expenses come out the same. Late extras do not: once every late extra is decided, web closes
them (lateExtrasOnlyWaiting is false), while the iPhone and Android let the line manager decide again until the sheet is
exported, which is what timesheetLateExtraReviewable allows.

Please export, beside signedTimesheetActions, one function that only joins the existing ones:

timesheetReviewerStanding({ sheet, change, viewerIsReviewer, selfSigned }) ->
  { canReview, lateExtrasOnly, lateExtrasOpen, declinedOpen, bookingsReopened }

- open = viewerIsReviewer, timesheetLineReviewActionsAllowed(sheet), and change.waitingFor is not 'person'
- lateExtrasOnly = change.reopened, change.bookingsChanged === false, and change.signedEntriesChanged is not true
- canReview = open, not selfSigned, the person has signed, and the line manager has not signed, or
  change.waitingFor is 'lineManager' and not lateExtrasOnly
- lateExtrasOpen = canReview, or open and the line manager has signed (each one still asks timesheetLateExtraReviewable)
- declinedOpen = viewerIsReviewer, selfSigned and not exported (1.167.0: a declined entry the person changed since)
- bookingsReopened = signedTimesheetActions(change).rebuildSnapshot and change.bookingsChanged !== false
- change null (nobody signed): nothing is reopened.

sheet is read with parseTimesheetStatusFields, change is signedTimesheetChangeForPeriod's answer, selfSigned is
timesheetSelfSigned(user), viewerIsReviewer is timesheetWriterIsReviewer's answer.

Contract cases: waiting for the line manager; the person has not signed; signed off; signed off with a late extra waiting;
signed off with every late extra decided; bookings changed (the person signs again); only pay changed (the line manager
signs again); exported; the person signs for themselves; a viewer who is not the reviewer. Say in RULEBOOK §8 that a
decided late extra can be decided again until export. Call it from web, and name the iOS lines that can call it.
Bump the version.
```

## P498

```text
Task: one small, additive rulebook release for Android proposal P498. No existing function changes.

Today the ⚙ amount box of a price work entry, an expense or a late extra on Review Timesheet (web AmountEditSheet in
components/timesheets/TimesheetPeriodPage.tsx, iPhone TimesheetManagerAmountEditSheet) opens with "managerRevisedAmount ??
amount", and calls that same figure "Original:". So after £40.00 was changed to £25.00 it says "Original: £25.00", though
timesheetEntryAmountEdit compares with £40.00 (typing that approves the entry). An entry changed since it was declined is
stored with a revised amount of 0 (timesheetEntryDeclinedWaiting, 1.167.0): web opens the box on its own amount for a signed
entry but not for a late extra, and the iPhone (code of 23 Dec) opens it on £0.00.

Please export from lib/canonical/timesheetAmountEdit.ts:

timesheetEntryAmountEditStart({ amount, managerDecision, managerRevisedAmount }) -> { amount, originalAmount }

- amount, what the box opens with: the revised amount when the decision is 'edited', else the entry's own
- originalAmount, for the "Original:" line: always the entry's own amount

Contract cases: pending; approved; edited (40 changed to 25 gives amount 25, originalAmount 40); declined; changed since it
was declined (pending with a revised amount of 0 gives its own amount for both); an old approved entry with a revised amount
beside it (its own for both). Call it from web for signed entries and late extras, and name the iOS lines that can call it.
Bump the version.
```
