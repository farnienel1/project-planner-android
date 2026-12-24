# For the next docs PR (coordinator's list, 24 Dec 2026)

The 23 and 24 Dec lists are done: the row files are in the two tables, the web requests are up to rulebook 1.164.0, and `ANDROID_PARITY.md`,
`docs/HANDOVER.md` and the owner's list `docs/reports/NOT_FINISHED_24DEC.md` are written. For a new batch: `python3 scripts/apply-doc-rows.py
--check`, then `--apply` (read every OLD / NEW pair it prints), then the items below. `docs/coordinator/refresh-asks.py` holds a fixed list
of the numbers it moves (used up on 24 Dec): put the newly shipped ones in it first.

**Code, not docs**
- #387: clear the export's note (`UnfinishedExports`) in its own sign-out step.
- `docs/reports/NOT_FINISHED_24DEC.md`, "Still visible but not working": fix these first after launch, and take each line out when it is.
