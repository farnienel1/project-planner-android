# Web prompt: P785, "Cancel changes" leaves an expense at £0 (money)

Paste into a web session. Found on rulebook 1.167.0 by Android's security rules test, then read in all three apps. **It is about
money, so it is worth doing before launch.**

## What happens today, on every app

1. A person's timesheet has a £12.50 expense. Their line manager approves it and signs the sheet off.
2. The line manager presses **Make changes** and declines the expense.
3. They press **Cancel changes**. The app says every change was put back.
4. The expense still pays £0, and the sheet asks the line manager to sign it off again.

## Why

A decision is stored in two places: the review map (`extraEntryReviews`) and, for older builds, on the entry itself
(`managerDecision`, RULEBOOK §8). `timesheetReviewerUndoPlan` answers the review to put back, not the entry's own value. The entry
keeps `declined`, and `timesheetEntryDecision` takes the entry's own value whenever it pays less (`inline-lower`).

The other direction is right: a declined expense, approved and then cancelled, is declined again.

| App | Where it cancels | Writes only |
|---|---|---|
| Website | `lib/timesheets/timesheetReviewerUndoWrite.ts` | `plan.reviews`, `plan.removeRecordKeys` |
| iPhone | `Rulebook+TimesheetReviewerUndo.swift`, `undoReviews` | the same |
| Android | `ReviewerChangesUndo.kt`, `undoDecisions` | the same |

The same is true of an amount edited down and then cancelled.

## What is needed

- `timesheetReviewerUndoPlan` also answers the entries' own `managerDecision` and `managerRevisedAmount` as they were before the
  change (what the review put back says; when there was none, what an unreviewed entry stores). For example
  `entries: { priceWorkEntries?, expenseEntries? }`, the whole arrays to write, or null when nothing differs.
- Records made before this version have no entry value of their own: use the review they hold.
- A contract case for: approved then declined; approved then edited down; unreviewed then declined; two entries, one changed.
- The website and the iPhone write what the plan answers, in the same transaction. Android does the same after the sync.
