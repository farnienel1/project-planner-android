# Web prompt: P777, the words for a timesheet that could not be read

Paste into a web session. Three sentences are missing from the rulebook; no rule changes. Found on rulebook 1.167.0.

## What happens today

| When | iPhone | Website |
|---|---|---|
| The pay-rate history could not be read | "Pay history could not be loaded, so pay cannot be worked out. Check your connection and tap Retry." (`PayInputsLoad.historyFailedMessage`) | **Different words:** "Could not load the pay settings or pay-rate history, so this timesheet cannot be signed, invoiced or exported yet." (`TIMESHEET_INPUTS_FAILED_MESSAGE`, `lib/timesheets/timesheetInputs.ts`; also said when the pay settings or pay details fail) |
| A signed sheet's bookings could not be checked | "Can't check the bookings on this timesheet right now — you may be offline. Check your connection and tap Retry." (`SignedTimesheetCheckAvailability.unavailableMessage`) | **No sentence of its own found:** the page uses `TIMESHEET_SNAPSHOT_FAILED_MESSAGE`, which speaks of signing |
| The sheet itself could not be read | "Couldn't check older timesheets — try again." (`TimesheetDraftStore.periodReadFailedMessage`) | The same words (`TIMESHEET_HISTORY_LOAD_FAILED_MESSAGE`, same file; the rulebook document names it, but it is not in `lib/canonical`) |

Android shows the iPhone's three, copied into the app. The rulebook's `PAY_HISTORY_NOT_LOADED_MESSAGE` does not fit: it ends "save
again", for a pay rate being changed.

## What is needed

1. Three exported constants in `lib/canonical`, beside `TIMESHEET_SNAPSHOT_FAILED_MESSAGE`:
   - `TIMESHEET_PAY_HISTORY_FAILED_MESSAGE`
   - `SIGNED_TIMESHEET_CHECK_FAILED_MESSAGE`
   - `TIMESHEET_READ_FAILED_MESSAGE`
2. The iPhone's words in each, unless the owner prefers the website's for the first.
3. The website uses them in place of its own; its sentence for pay settings and pay details stays as it is.

**Android then:** reads the three with `textConstant` and drops its copies. The iPhone can do the same.
