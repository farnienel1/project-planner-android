# For the next docs PR (coordinator's list, 24 Dec 2026)

The 23 and 24 Dec lists are done: the row files are in the two tables, the web requests are up to rulebook 1.164.0, and `ANDROID_PARITY.md`,
`docs/HANDOVER.md` and the owner's list `docs/reports/NOT_FINISHED_24DEC.md` are written. For a new batch: `python3 scripts/apply-doc-rows.py
--check`, then `--apply` (read every OLD / NEW pair it prints), then the items below. `docs/coordinator/refresh-asks.py` holds a fixed list
of the numbers it moves (used up on 24 Dec): put the newly shipped ones in it first.

**Checklist (`docs/ANDROID_PARITY_CHECKLIST.md`)**
- A9, A31, A37 and A38 were marked ✅ by their own branch (`shell-lists-booking-parity`, #371, reviewed and merged). They are 🟡 "ready" until the
  coordinator confirms them; then the count goes from 10 to 14 of 82. Change the line in `ANDROID_PARITY.md` and `docs/HANDOVER.md` too.
- Update the owner's checklist page with A7, A16 and A80.

**Handover**
- Take "to confirm merged" off #405, #406 and this docs batch once they are in.

**Code, not docs**
- Known issue #631 (`DeadlineEditController.kt`): with the next deadlines work.
- Known issue #632 (`PayData`): keep the last known pay profile while it is read again; the iPhone's offline sentence.
- #387: clear the export's note (`UnfinishedExports`) in its own sign-out step.
- `docs/reports/NOT_FINISHED_24DEC.md`, "Still visible but not working": fix these first after launch, and take each line out when it is.
