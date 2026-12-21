# Web prompt: Android proposals P340–P342 (material lines, after rulebook 1.131.0)

Written 20 Dec 2026 from the Android chat (branch `materials-line-editor`), against the packed rulebook 1.131.0. Android's add / edit / delete of a job's material lines is on (parity A48, known issue #240). These three proposals cover what still differs from the iPhone because iOS decides it in Swift.

## For you

1. Open a **web** chat in `project-planner-web` and paste **PART A**.
2. When web has released the rulebook version, Android takes it with `scripts/sync-rulebook-from-web.sh` in its own PR ("Sync rulebook x.y.z").

## PART A (paste into the web chat)

Add these to `lib/canonical` with a rulebook version bump and a hand-off note for iOS. Do not change Firestore rules.

- **P340 — who may change a material line.** iOS `materialCanBeManagedByCurrentUser` (Swift): in operative mode a person may edit or delete only lines they added (`addedByUserId`, with a legacy match on the stored `addedBy` name); managers and admins any line. Export `canManageMaterialLine(person, line)` giving true / false.
- **P341 — the "Material added" notice.** iOS `NotificationService.notifyMaterialAdded` writes a notice titled "Material added" with "X added Y on Z." to the job's managers. Export a builder for its recipients and words (for example `materialAddedNotice(line, job, adder, roster)`) whose answer feeds `notificationCreateFields`.
- **P342 — a custom line added to the catalogue.** When an admin saves a line that is not from the catalogue, iOS `upsertMaterialCatalogueFromMaterial` (with `MaterialCatalogDuplicateDetection`) adds or updates a catalogue item, matching by name and code. Export a plan (for example `materialCatalogueUpsertFromLine(line, catalogue)` giving the write, or none), using the duplicate rule P68 asks for.

Until these ship, Android lets operatives add lines but not change them, sends no notice, and leaves the catalogue unchanged.
