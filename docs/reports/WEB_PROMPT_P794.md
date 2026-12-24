# Web prompt: P794, Cancel changes does not find an entry stored without an id

Paste into a web session. Found on 24 Dec 2026 in the review of Android's take-up of rulebook 1.173.0 (P785); read in the code, not tried.
**Small:** no way to meet it with today's apps was found.

Since 1.173.0 Cancel changes also puts back the decision an entry itself keeps (`timesheetReviewerUndoPlan`, `entries`;
`lib/canonical/timesheetReviewerUndo.ts`). It finds the entry with `storedEntry(sheet, entryId)`, without the sheet's document id. An entry
stored without an id is known by a derived one (`timesheetEntryId`), and that cannot be worked out without the document id, so such an entry is
not found: its review goes back, its own `managerDecision` stays, and a decline still pays £0. `timesheetReviewerReviewRecord` does take
`sheetDocId` for this.

Today every save that writes a decision also writes the derived id onto the entry, so Cancel changes finds it (`timesheetUndoDecision.test.ts`,
"an entry stored without an id is found by the id every app gives it"). It goes wrong only when the list was written again without ids in
between, by an old app build or by hand.

**What is needed**

- `timesheetReviewerUndoPlan` takes an optional `sheetDocId` and passes it to `storedEntry`. Without it, it answers as today.
- The website passes `input.documentId` in both calls (`lib/timesheets/timesheetReviewerUndoWrite.ts`). Android and the iPhone pass the sheet's
  id after their sync.
- A contract case: a sheet signed off, an entry without an id declined since, its record under the derived id; with `sheetDocId` the plan's
  `entries` names it, without it the plan has none. One more on a revision (`…_rev1`), whose entries derive from the first sheet's id.
