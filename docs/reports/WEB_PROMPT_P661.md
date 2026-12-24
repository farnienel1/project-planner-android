# Web prompt: P661, adding to a self-signed timesheet that has been exported

Paste this into a web session (`project-planner-web`). Android changes nothing on web or the iPhone itself.

## What happens today

Somebody who signs their own timesheet (`timesheetSelfSigned`, no line manager signs after them) exports it. Their page
still offers Add price work, Add expense, Edit and Delete, because `timesheetOwnerCanAddExtras` answers "allowed" for
`selfSigned: true` before it looks at anything else, and `canEditTimesheetEntry` calls it.

Nothing can be saved: `firestore.rules` refuses every write to an exported sheet (`tsExportedIn`). The person fills in the
form and uploads a receipt first, and is told only afterwards.

For a sheet a line manager signed this is already right: `timesheetOwnerCanAddLateExtras` answers
`TIMESHEET_EXPORTED_EXTRAS_MESSAGE` once the sheet is exported, and the buttons are off with those words.

## Please change in `lib/canonical`, with a rulebook version bump

1. `timesheetOwnerCanAddExtras(sheet, { selfSigned: true })` answers
   `{ allowed: false, message: TIMESHEET_EXPORTED_EXTRAS_MESSAGE }` once the sheet is exported, read as the late extras rule
   reads it (`exportedAtStored`, else `timesheetExportedFieldSet(exportedAt)`). `canEditTimesheetEntry` follows by itself.
2. The answers for a revision, for a sheet a line manager signs, and for a self-signed sheet that is not exported stay as
   they are.
3. Contract samples: self-signed and exported (both spellings of the export time), self-signed and not exported, signed by a
   line manager and exported, a revision.
4. Check that no web or iPhone screen depends on "allowed" for an exported self-signed sheet.

## What Android does until then

It shows what the rulebook answers, as web does, and adds no rule of its own (known issue #643). After the sync it needs no
change: the buttons go grey with the rulebook's words.
