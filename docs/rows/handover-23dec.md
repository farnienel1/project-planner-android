# Rows from branch handover-23dec

## docs/ANDROID_KNOWN_ISSUES.md

| 570 | **Payrun snapshot can show figures when something did not load** (A36). Rulebook 1.150.0 (§7, `reportReadsCheck`) says the Payrun Snapshot stops, names the people and offers Retry when timesheets, overtime, price work or expense records could not be loaded, and that these reads come from the server. `PayrunSnapshotData.kt` still answers with figures from the phone's saved copy, marked offline. [Certain: read in the code] | Offline, or when one person's records fail to load, the figures can be too low without saying whose are missing | Pass what failed to `reportReadsCheck` and show its `message` with Retry instead of the figures, in the same PR as the Weekly report (A35, P542). |
