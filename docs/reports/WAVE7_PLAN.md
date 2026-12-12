# Wave 7 — site: plan (for the owner's go-ahead)

**Written:** 11 Dec 2026. **Rulebook:** 1.122.2 (the mirror on Android `main`).
**Read for this plan:** iOS `project-planner-ios` main e08f711 and web `project-planner-web` main d0cb6ea, including web's `firestore.rules`, `storage.rules` and the web app code under `lib/` (read only; nothing written there). The packed rulebook (`core/rulebook/src/main/assets/canonical/canonical-business.js`, `canonical-manifest.json`) was checked for every export named below, and the important ones were run.
**Status:** plan only. No code is in this PR. Nothing below is built until the owner says yes (questions at the end).
**Numbering:** new proposals are **P130–P142** (P143–P159 kept free). Owner questions are **Q90–Q101**. Known issues are named by their existing numbers only. Each slice opens its own known-issue row at the **next free number** when it is built.

## In plain English (for the owner)

Wave 7 is the site work: Health & Safety (toolbox talks, RAMS, signing), site audits (project audits and your private personal audits, with their PDF reports), variations (the editor, status, evidence, the VO tracker and the Excel export) and the site map. Android already shows all four, read only (PR #23, with viewers and "Report this file" added in wave 4).

- **What can start without web** [Certain]. Three things have every rule they need in the rulebook, send no notice, and are accepted by web's security rules:
  1. **Personal site audits**: create one (photos, titles, notes) and share its PDF.
  2. **The site audit report PDF** for audits that already exist. The rulebook lays out the whole report, page by page. Android only draws it.
  3. **The variations Excel export**. The rulebook gives every row and column. Android only writes the file. A few headings ("Variations", "Company", "Totals (3)") are iPhone code; I suggest copying them as plain headings until web adds them (Q93).
- **Most of wave 7 waits on web** [Certain]. The iPhone builds these records in its own Swift code: which fields, which ids, which times. Web does the same in its own app code. The rulebook checks the records and merges them, but does not build them. Android never writes its own copy (rule 3), so:
  1. **Project site audits (create and edit)** wait for the audit record builder, the four audit types and "who may edit" (P130), and for P28 (which audits an operative sees).
  2. **Variations (create, edit, status, evidence)** wait for the variation record builder and save plan (P132). The iPhone writes each variation to three places, and stamps some times with the phone's clock.
  3. **Health & Safety (issue a talk, upload RAMS and documents, reminders)** waits for the row builders and file paths (P134), the recipient rules (P135) and the toolbox talk library as data (P136).
  4. **Signing a toolbox talk** needs P28's list of "my talks" first. The signature write itself is already in the rulebook.
  5. **The site map** needs P28 (where a job sits and which jobs show), a map on Android (Q94) and the day summary (P139).
  6. **Notices.** Adding a variation, renumbering, issuing a talk and reminding people all send notices whose words are in Swift (P133). Under your Q14 answer, nothing ships without its notice.
- **Already asked of web and still waiting** [Certain: none of their exports is in 1.122.2]. P28 (site audit filter and stats, H&S hub stats, site map placement, the variations "old id" query, a date-and-time text), P10 (site audit offline queue), P49 (job location), P80 (who may report a variation file) and P92 (the photo resize rule).
- **Online only**, except signing a toolbox talk, which the rulebook allows offline (`health_safety.sign_toolbox_talk`). With no connection, every other button is greyed and says "Connect to the internet to change this".
- **Biggest risks:** a site audit lost on a bad connection (the rulebook says the phone must keep it until it is saved, §29); two people changing one job's H&S lists at once (the rulebook's merge handles it; Android must always merge against the stored copy); variation numbers (locked once submitted; the security rules refuse a wrong change); photos with their location (removed before upload, refused if it cannot be removed).

## Scope

From the parity checklist, Part B "Wave 7": **A44** site map (map, info card, unplaced jobs, Set pin), **A52** variations (editor, status, evidence, tracker, Excel export), **A53** site audits (create details / items / preview, drafts, PDF; personal site audits), **A54** Health & Safety (hub, library, tracking, RAMS, other documents, toolbox signing, issuing, scheduled talks, sign-off tracking, uploads).
Part D sections: D3 "Site map", "Map pin picker"; D4 "Variations list" to "Variation tracker", "Site audit list" to "Personal site audits", "Health & Safety hub" to "H&S design tokens", and D4's opening notes on offline actions.
Part C: **P28** items 46–51 (site audits, H&S, site map, variations; known issue #25) and **P10** (site audit offline queue).

Not in this plan: creating and editing jobs and the job's map pin from Edit job (wave 6 slice 10, Q47); the job's Location page map preview (known issue #44, P49); a job's Active users (P32).

## What exists today

- [Certain] Read-only site pages on `main` (PR #23, commit `fedf5a7`; review fixes `48fd52f`): Variations list and detail (`core/data/.../VariationsData.kt`, `app/.../ui/site/VariationsScreens.kt`), site audits hub, job audits, an audit and personal audits (`SiteAuditData.kt`, `SiteAuditScreens.kt`), Health & Safety Tracking, RAMS and Other (`HealthSafetyData.kt`, `HealthSafetyScreen.kt`) and the site map as a day's job list (`SiteMapData.kt`, `SiteMapScreen.kt`). Wrappers: `core/rulebook/.../SiteRules.kt`, `VariationRules.kt`. Known issue #25 lists what they leave out.
- [Certain] Operatives see "Couldn't load the rules — try again" on a job's site audits, because which audits an operative sees is Swift only (`SiteAuditData.kt` :89–90; iOS `SiteAuditView.swift` :214–220).
- [Certain] Wave 4 added the in-app viewer for H&S documents, variation evidence and site audit photos, and "Report this file" on them (PR #64, #67).
- [Certain] Wave 5 slice 2 added what wave 7 reuses:
  - `StorageUploader` + `FirebaseObjectStore` (`core/data/.../StorageUpload.kt` :79, `FirebaseObjectStore.kt` :20): `uploadAllowed`, `photoPrepareRefusal`, the path from a rulebook export, cancel, `deleteEach`.
  - The fail-closed `stripPhotoLocation` (`app/.../ui/pay/claims/PhotoLocation.kt` :45, result `LocationStrip`).
  - The PDF patterns `ClaimReportPdf.kt`, `OvertimeReportPdf.kt` and `AuditCopyPdf.kt`. `AuditCopyPdf` already draws a personal site audit from `personalSiteAuditPdfRows`.
- [Certain] `FirestoreWriter` (`core/data/.../write/FirestoreWriter.kt`) has `update`, `setMerge`, `setDocument`, `create`, `transaction` (`TransactionWriter.update` / `set` / `setMerge` :688–745), `batch` and `batchInChunks`, `serverTimeFields`, and `FieldValue.delete()` through the sink. **It has no `arrayUnion` token** (grep of `core/data/.../write/`). Signing needs one (see A54).
- [Certain] No `.xlsx` writer is on `main`. Wave 5 slice 4 (weekly report) planned one written as XML parts (wave 5 Q32), but that slice waits on P89 / P93. Whichever slice comes first builds it.

## Firebase rules that decide whether an Android write is accepted (web `firestore.rules`, `storage.rules`, read only)

- [Certain] `siteAudits/{auditId}` (`firestore.rules` 2297–2300): **any member** may read, create and update; delete admins only. So the rules let an operative write any audit. Who may create, edit and set "Visible to operatives" is decided by the app (iOS Swift, P130).
- [Certain] `personalSiteAudits/{auditId}` (1643–1662): only the owner (`payeClaimOwnerWriter(ownerUserId)`) reads and writes. Keys only `ownerUserId, jobNumber, jobName, type, customTitle, date, authorName, items, createdAt, updatedAt, updatedBy, updatedFrom`. `jobName` 1–200, `jobNumber` 0–60, `date` a day key, 1–100 items, valid write metadata.
- [Certain] `variations/{variationId}` (2437–2457): read, create and update by admins or managers (`isOrgManagerOrAdmin`). A create needs `isDeleted == false` and a `parentId`; `parentId` never changes. A change to `voNumber` / `sequence` passes `variationNumberWrite()`: a change to `voNumber` itself is refused on a submitted, closed or locked variation (2441–2443; a `sequence`-only change is not), never while the tracker's `orderLocked` is on, and only by an admin or the job's manager (`callerManagesJobIn`).
- [Certain] `variationTrackers/{parentId}` (2459–2464): read by managers and admins; write by admins, or a manager of that job.
- [Certain] `settings/{settingId}` (1685–1818): `variation(s|Item)_…` documents (the variation copies iOS writes) are read and written by managers and admins only (1786, 1805) and never deleted (1813). `healthSafety_…` documents are read and written by **any member** (1805), as long as the stored `userId` does not change, and any member may also **delete** one (1813: `healthSafety_` is in the delete branch's member list).
- [Certain] `projects/{id}/healthSafety/{doc}` and `smallWorks/{id}/healthSafety/{doc}` (1171–1175, 1185–1189): the nested copy web also writes (`lib/healthSafety/healthSafetyPaths.ts` :1–13); any member may write. iOS writes only the `settings` copy (`FirebaseBackend.swift` :12392–12401). See Q98.
- [Certain] `projects` / `smallWorks` update (`jobUpdateAllowed`, 1154–1162): a caller who sees every job, or a manager on the job whose write touches no manager-list key. That covers "Set pin" (`JOB_PIN_WRITE_GROUP`: `latitude`, `longitude`, `usesMapPinForLocation`).
- [Certain] `notifications` create (1880–1886): only the listed keys, `isRead` false, the recipient a member. The words are the app's (P133).
- [Certain] `storage.rules`:
  - Variation evidence (245–267): staff only (`staffLike`, 111–115: admins, and managers not in operative mode); photos or PDF, 10 MB. Three paths: `healthSafety/{parentId}/variations/`, `healthSafety/{parentId}/variationEvidence/` (iOS's first choice) and `variations/{variationId}/`.
  - Site audit photos (286–291): any member; **photos only** (`isPhoto`), 10 MB.
  - H&S files (306–310): any member; photos or PDF, 10 MB; the variation folders excluded.
  - Personal site audit photos (351–357): the owner only; photos only, 10 MB. Delete only by the uploader within 15 minutes (`uploaderWithinUndoWindow`, 166–171).
  - Every create is a new object or the uploader's retry within 15 minutes (`newOrOwnRetry`, 179–181). The object name starts with the uploader's uid by convention (`storedFileObjectName`); a new object's name is not checked on these paths. The prefix only matters for the uploader's retry, overwrite and undo-window delete (`uploaderWithinUndoWindow`, 166–171), and only the compliance create rule enforces it on create (281) [Certain].
- [Certain] The rulebook reads every one of these paths: `uploadKindForStoragePath` / `storedFileKind` answer `variation_evidence`, `health_safety`, `site_audit_photo` and `personal_site_audit` for them (run against 1.122.2). The kinds' types and limits are in `UPLOAD_ALLOWED_TYPES`: `site_audit_photo` and `personal_site_audit` take photos only.

---

## Item by item

Legend: ✅ Kotlin wrapper on `main` · ➕ to add (iOS twin named) · ⛔ no rulebook export (becomes a proposal). iOS files are under `Project Planner/`. iOS wraps every export as `CanonicalBusinessEngine.<same name>` (`Core/Rulebook+*.swift`).

### A53 — Personal site audits: create and share PDF

**iPhone:** `Views/SiteAudit/PersonalSiteAuditViews.swift`. List: `personalSiteAuditsFor`, `PERSONAL_SITE_AUDIT_PRIVATE_NOTE`. Create form: type tiles, job number, job name, title, author, date (`OrganizationRulebookContext.dayKey(date)`, :446), and photos each with a title, location and comments. Save (:452–495):
1. `personalSiteAuditValidationError` and `siteAuditFieldLimitError` before any upload.
2. Each photo uploaded to `siteAuditPhotoObjectPath({ kind: 'personal', … })` (`FirebaseBackend+PayeClaims.swift` :566–581), with progress "Uploading photo i of n".
3. "Saving audit": `personalSiteAuditWriteFields`, then `createdAt: server time` + metadata, `setData` (:604–614).
4. If it fails, the uploaded photos are deleted when `fileDeletePermission` allows (:585–600).

Detail: "Share PDF" (`PersonalSiteAuditPDF`). Offline: online only (D4 notes; no id in `OFFLINE_ACTIONS`, so `offlineAvailability` answers online only).

| Step | Rulebook export | Kotlin | iOS twin |
|---|---|---|---|
| List, note, title | `personalSiteAuditsFor`, `personalSiteAuditTitle`, `PERSONAL_SITE_AUDIT_PRIVATE_NOTE`, `PERSONAL_SITE_AUDIT_SECTION_LABEL`, `canViewPersonalSiteAudit` | ✅ (gate ➕) | `Rulebook+PayeClaims.swift` |
| Create button, field labels, counters, limits | `PERSONAL_SITE_AUDIT_CREATE_LABEL`, `SITE_AUDIT_FIELD_LABELS`, `SITE_AUDIT_FIELD_LIMITS`, `siteAuditFieldCounter`, `siteAuditFieldLength`, `siteAuditFieldLimitError` | ➕ | `Rulebook+SiteAuditReport.swift`, `siteAuditFieldLabel` |
| Check and build | `personalSiteAuditValidationError`, `personalSiteAuditWriteFields`, `PERSONAL_SITE_AUDIT_ITEMS_MAX` | ➕ | same |
| Photo path, check | `siteAuditPhotoObjectPath`, `personalSiteAuditImagePath`, `uploadAllowed` (`personal_site_audit`), `photoPrepareRefusal`, `fileDeletePermission`, `FILE_KEPT_ON_REMOVE_COPY` | ➕ (upload ✅) | `FirebaseBackend+PayeClaims.swift` |
| Day | `organizationTimeZone`, the organisation's day key of the chosen date | ✅ | `OrganizationRulebookContext.dayKey` |
| PDF | `personalSiteAuditPdfRows` | ✅ (`AuditCopyPdf`) | `PersonalSiteAuditPDF` |
| Type tiles (Pre-Start, General, Variations, Snags) | ⛔ | — | `SiteAuditView.swift` :8–14, `SiteAuditDesignSystem.swift` → **P130** (b) |
| "Taken d MMM yyyy, HH:mm" | ⛔ | — | :310 → **P28** item 51 |
| "Uploading photo i of n", "Saving audit", "This audit cannot be saved." | ⛔ | — | :472, :483; `FirebaseBackend+PayeClaims.swift` :609 → **P130** (e) |
| Photo resize and JPEG fit | ⛔ | — | `StorageUploadPolicy.jpegDataFittingUploadLimit` (`PersonalSiteAuditViews.swift` :425–431, quality from 0.85, shrinks until under the upload limit) → **P92** |

**Writes:** Storage objects first, then one `setDocument` of `personalSiteAudits/{id}` with the builder's fields, `createdAt` as server time (`serverTimeFields`, as iOS :612 and the Q13 / Q28 convention) and metadata. The id is a new random id, used for the photo folder and the document. [Certain]
**Interim (Q91, Q92):**
- The type is left blank, so the builder stores "General" (`personalSiteAuditWriteFields`, `canonical-business.js` :29764). The type tiles come after P130.
- Photos are uploaded as picked: location removed by `stripPhotoLocation`, a JPEG / PNG / WebP refused when it cannot be removed (P126 words). [Certain] iOS does **not** stamp personal audit photos: `addPhoto` (`PersonalSiteAuditViews.swift` :418–434) only calls `photoPrepareRefusal` and `jpegDataFittingUploadLimit`; the stamp (`SiteAuditMediaProcessor.addTimestampWatermark`) is used for project audits only (`SiteAuditView.swift` :2138, `SiteAuditMediaProcessor.swift` :34). So Android matches iOS on the stamp.
- Shrinking: iOS re-encodes every photo as JPEG and shrinks it until it fits the upload limit. Android cannot match that without choosing qualities and steps in Kotlin, which is P92's rule. Until P92, a photo over the limit is refused with the rulebook's words, not shrunk [Certain: no shrink export in rulebook 1.122.2].
- HEIC / HEIF: storage.rules :128–131 accept them, but `stripPhotoLocation` cannot rewrite them (`NotRewritable`), so they would upload **with** their location. `photoPrepareRefusal` checks size and pixels only (`canonical-business.js` :27258–27268), and `UPLOAD_PHOTO_CONTENT_TYPES` allows HEIC (:26914), so the rulebook gives no way to refuse them without a Kotlin rule. This is a known risk (as known issue #71 for claims), opened at the next free number; the photos are private to their owner. A rulebook answer is asked in P131 (c).
- Times: each item's `takenAtMs` (`canonical-business.js` :29756–29757) and the `createdAtMs` given to `siteAuditPhotoObjectPath` (:29706–29708) are UTC moments from the phone's clock, as iOS passes them (`takenAt: Date()`, :432). Listed in P142.
- The "Taken" line: `dayKeyInOrganizationZone(takenAt ISO, zone)` (:3248), then `taskDateText(dayKey)` (:33747), so the day without the time until P28 item 51.
- The progress words are Android's own until P130 (e).

**Gaps:** P130 (b, e), P28 item 51, P92, P131 (c), P142. **Risks:** a photo with its location [Certain: handled fail-closed for JPEG / PNG / WebP; HEIC / HEIF keep it, see above]; a half-saved audit (photos uploaded, document refused): the uploads are deleted within the 15-minute window, as iOS [Certain].

### A53 — Site audit report PDF (existing audits)

**iPhone:** `Views/SiteAuditView.swift` `SiteAuditDetailView` (:2143), `buildPDFPreview` (:2460–2520): the logo (15 s) and photos (20 s each) load in parallel. Then `SiteAuditPDFBuilder.makePDF` (`Views/SiteAudit/SiteAuditPDFBuilder.swift` :70–140): `siteAuditReportInput` → `siteAuditReportLayout` → draw the ops in Helvetica. Share sheet. Nothing is stored.

| Step | Rulebook export | Kotlin | iOS twin |
|---|---|---|---|
| Input | `siteAuditReportInput`, `siteAuditReportSiteAddress`, `SITE_AUDIT_REPORT_MISSING_PHOTO`, `imageDimensionsFromHeader` | ➕ (dimensions ✅) | `Rulebook+SiteAuditReport.swift` |
| Layout | `siteAuditReportLayout` (pages of ops, `fileName`, `reference`), `SITE_AUDIT_REPORT_PAGE`, `SITE_AUDIT_REPORT_COLORS` | ➕ | same |
| Test fixture | `siteAuditReportFixtureForApps`, `siteAuditReportTextLines` | ➕ (test only) | `SiteAuditReportLayoutTests` |
| Missing photo box | `SITE_AUDIT_REPORT_MISSING_PHOTO` (inside the layout) | ➕ | same |
| "The PDF was made, but … shown as grey boxes." | ⛔ | — | `SiteAuditPDFBuilder.photosNotDrawnNotice` (:199–209) → **P130** (f) |

**Writes:** none. **Gaps:** none for drawing [Certain: §29 "Neither app wraps, sizes or breaks pages itself"]. The notice under a PDF with photos that did not load is Swift (P130 (f)); until then Android shows the rulebook's grey boxes without that sentence (known issue). Android draws the ops with `PdfDocument`, using Helvetica-metric text. The rulebook already wrapped every line; Android must not re-wrap. A font whose widths differ from Helvetica can overrun a column, so the slice uses a Helvetica-metric font or draws text unscaled at the given positions [Likely]. Operatives stay on "Couldn't load the rules — try again" for job audits until P28 item 46.

### A53 — Project site audits: create, edit, drafts, "Not sent"

**iPhone:**
- `Views/SiteAuditView.swift` `SiteAuditCreateFlowView` (:882): details step, items step, preview, then "Submit & generate PDF".
- `Core/SiteAuditDraftStore.swift`: drafts on the phone. `Core/SiteAuditOfflineStore.swift`: every submitted audit is queued on the phone, then uploaded.
- `FirebaseBackend.swift` `uploadSiteAuditImage` (:3275, `siteAuditPhotoObjectPath`, resized to 1280 px).
- `saveSiteAudit` (:10757–10808): `siteAuditWriteFields` against the server copy. The document is built in Swift by `siteAuditPayload` (:10808–10840): stored ids, `date` as a Timestamp of the picked `Date`, items with `createdAt` / `imageCapturedAt` from the phone, `mergeStoredRows`.
- `canEditSiteAudit` (`SiteAuditView.swift` :222–231) and `canManageSiteAuditOperativeVisibility` (`UserStore.swift` :2236–2240) are Swift.

| Step | Rulebook export | Kotlin | iOS twin |
|---|---|---|---|
| Read, list | `parseSiteAuditDocument` | ✅ | same |
| Who sees which audit, chips, stats | ⛔ | — | **P28** items 46, 47 |
| Field limits, counters | `SITE_AUDIT_FIELD_*`, `siteAuditFieldCounter`, `siteAuditFieldLimitError` | ➕ | same |
| Merge, diff | `mergeStoredRows`, `siteAuditWriteFields` | ➕ | `writeOperationsDocument` |
| Photo path | `siteAuditPhotoObjectPath` (`kind: 'project'`) | ➕ | `uploadSiteAuditImage` |
| The audit document | ⛔ | — | `siteAuditPayload` → **P130** (a) |
| Types | ⛔ | — | `SiteAuditType`, `storedTypeText` (:68–71) → **P130** (b) |
| Who may edit, set visibility | ⛔ | — | **P130** (c) |
| Offline queue, "Not sent" | ⛔ (no id) | — | **P10**, **P141** |
| Photo resize, quality, date stamp | ⛔ | — | `SiteAuditMediaProcessor.swift` :16, :62–72 → **P131**, **P92** |

**Rulebook §29** (`docs/RULEBOOK.md` :892): "Saving never loses an audit." The audit and its photos are kept on the device before any upload and listed as **Not sent** with Retry and Discard until the document is saved. Android must build this device store whatever the offline answer is. [Certain]
**Gaps:** P130, P131, P10 / P141, P28 items 46–47, P92. **Risks:** the rules let any member write any audit [Certain], so a wrong Android gate is not caught by the server. This slice waits for P130 (c) rather than guess.

### A52 — Variations: Excel export

**iPhone:** `Core/VariationWorkbookBuilder.swift`: the rows from `variationExportRows(variations, { timeZone, includeCost })`, where `includeCost` is `canSeeVariationCosts` (`VariationsListView.swift` :341), and the file name from `variationExportFileName`. It writes the `.xlsx` zip itself, with the logo as a drawing part. Its header block and labels are Swift (:102–108: "Variations", "Company", "Job", "Generated … by …"; :122 "Totals (n)"; :158 "Line items"; generated time in the organisation's zone :62–66). Web has the same in app code (`lib/variations/variationWorkbook.ts`, named in the iOS header comment :8).

| Step | Rulebook export | Kotlin | iOS twin |
|---|---|---|---|
| Rows, columns, totals | `variationExportRows`, `VARIATION_EXPORT_SUMMARY_COLUMNS`, `VARIATION_EXPORT_LINE_COLUMNS`, `VARIATION_EXPORT_COST_KEYS` | ➕ | `Rulebook+Variations.swift` |
| File name | `variationExportFileName` | ➕ | same |
| Cost columns | `canSeeVariationCosts` → `includeCost`; drop columns whose key is in `VARIATION_EXPORT_COST_KEYS` when `includeCost` is false | ✅ | `VariationWorkbookBuilder.swift` :99–100 |
| Money format | `resolveOrganizationCurrency`, `currencySymbol` | ✅ | same |
| Logo size | `imageDimensionsFromHeader`, `safeExternalUrl` | ✅ | same |
| Header words, sheet names, "Totals (n)" | ⛔ | — | **P140** |
| "Generated" day and time | ⛔ (`variationDateText` gives the day only) | — | `VariationWorkbookBuilder.swift` :61–67 ("d MMM yyyy, HH:mm" in Swift) → **P28** item 51 |

**Writes:** none (a file shared from the cache folder). **Interim (Q93):** the header words copied as app strings, with a known issue (the wave 6 slice 3 precedent, P118). The "Generated" line shows the **day only**, from `variationDateText(nowMs, zone)` [Certain: it formats `dayShortMonthYear`, `canonical-business.js` :20734–20741]. iOS adds the time in Swift (`VariationWorkbookBuilder.swift` :61–67); Android never formats the time in Kotlin, so the time waits for P28 item 51 (known issue at the next free number). Cost columns: `variationExportRows` always returns the cost columns in `summaryColumns` / `lineColumns` (:20866–20868, with `includeCost` as a flag), so Android drops every column whose key is in `VARIATION_EXPORT_COST_KEYS` when `includeCost` is false, exactly as iOS (`VariationWorkbookBuilder.swift` :99–100). Money: `resolveOrganizationCurrency`, then `currencySymbol`. **Gaps:** P140, P28 item 51.

### A52 — Variations: editor, status, evidence

**iPhone:**
- `Views/Variations/VariationEditorSheet.swift`, `VariationDetailView.swift`; `Core/FirebaseBackend+Variations.swift`.
- `saveVariation` (:230–328) builds the whole document in Swift (`Models/VariationModels.swift` `VariationCodec.firestoreMap` :434–545): ids, `createdAt` / `updatedAt` and `statusHistory[].at` from the phone's clock, `createdByName`, `isDeleted`, evidence entries.
- It writes **three places**: the settings log `settings/variations_{parentId}` through `variationLogWriteFields`, with `updatedAt` = the phone's time (:359); the settings item `settings/variationItem_{id}`; and `variations/{id}` (:288–318), each through `variationWriteFields`.
- Status: `variationStatusWriteFields` gives only `status` and `voNumberLocked` (`canonical-business.js` :20896–20899). The history entry and `submittedAt` / `closedAt` are Swift.
- Evidence: two Storage paths built in Swift (:1063–1066), then a link transaction (`linkVariationEvidence` :1237, `variationEvidenceAddWriteFields`) and a removal (`recordVariationEvidenceRemoval` :398, `variationEvidenceRemovalWriteFields`).
- New number: `newVariationNumberChoice` (`Core/VariationStore.swift` :114–121; "Enter a VO number." is Swift; the duplicate text is `variationNumberTakenMessage`).
- Notice: `notifyVariationAdded` (`Core/NotificationService.swift` :760–806).

| Step | Rulebook export | Kotlin | iOS twin |
|---|---|---|---|
| Lines | `variationLabourLineFields`, `variationMaterialLineFields`, `variationCustomLineFields`, `variationSubcontractorLineFields`, `variationLineId`, `variationTotals`, `VARIATION_MATERIAL_UNITS`, `variation*Error`, `parseVariationMaterialQuantity` | ➕ (totals ✅) | `Rulebook+Variations.swift` |
| Trades | `parseVariationTrades`, `variationTradesWriteFields`, `VARIATION_TRADES_DOCUMENT_ID` | ➕ | `Core/VariationTrades.swift` |
| Presets, suggestions | `weekdayPaidHours`, `rankMaterialRecords` | ➕ | same |
| Number | `nextVariationNumber`, `variationNumberTaken`, `variationNumberTakenMessage` | ➕ | `VariationStore` |
| Diff, log | `variationWriteFields`, `variationLogWriteFields`, `variationLogItems` | ➕ | `saveVariation` |
| Status | `variationStatusWriteFields`, `VARIATION_STATUS_WRITE_GROUP` | ➕ | same |
| Evidence | `uploadAllowed` (`variation_evidence`), `VARIATION_EVIDENCE_MAX_FILES`, `variationEvidenceAddWriteFields`, `variationEvidenceRemovalWriteFields`, `fileDeletePermission`, `FILE_KEPT_ON_REMOVE_COPY`, `canViewRemovedEvidence` | ➕ (✅ last) | same |
| The variation document, three-place save plan, history entry, evidence entry and path | ⛔ | — | **P132** |
| "Enter a VO number.", "Submit to client?", status captions, "Saves as Open … and notifies every admin" | ⛔ | — | **P132** (f) |
| Notice words and recipients | ⛔ | — | **P133** |
| Old variations under the job's UUID id | ⛔ | — | **P28** item 50 |
| Who may report an evidence file | ⛔ | — | **P80** |

**Gaps:** P132, P133, P28 item 50, P80, P142. **Risks:** three copies of one variation can drift if Android writes fewer or different copies than iOS [Certain: iOS writes all three, :288–318]. A number change on a submitted variation is refused by the rules [Certain].

### A52 — Variation tracker: renumber, change number, unlock order

**iPhone:**
- `Views/Variations/VariationTrackerView.swift`. The gate is `canRenumberVariations(role, { managesJob })` (`Rulebook+Variations.swift` :411).
- `applyVariationOrder` (:485): `variationRenumberPlan`, `variationRenumberWriteFields`, the tracker lock fields, then `notifyVariationRenumbered` (`NotificationService.swift` :812–852).
- `changeVariationNumber` (:586): it queries `parentId in variationParentIdForms(parentId)` (Swift :1481, P28 item 50), stamps `now` from the phone (:619), and uses `variationNumberChangeWriteFields` and `variationNumberChangeTrackerWriteFields`.
- `unlockVariationTrackerOrder` (:816): `variationTrackerWriteFields`.

| Step | Rulebook export | Kotlin | iOS twin |
|---|---|---|---|
| Rows, words | `variationRenumberPlan`, `variationTrackerOrder`, `VARIATION_TRACKER_NUMBER_NOTE`, `VARIATION_ORDER_LOCKED_MESSAGE`, `VARIATION_UNLOCK_ORDER_BUTTON_LABEL`, `variationPinnedMoveText`, `VARIATION_REOPEN_BUTTON_LABEL`, `variationRenumberSavedMessage`, `VARIATION_RENUMBER_STALE_MESSAGE` | ➕ (order ✅) | `Rulebook+Variations.swift` |
| Writes | `variationRenumberWriteFields`, `variationTrackerWriteFields`, `variationRenumberConflict`, `variationStaleNumberLocks`, `variationNumberChangeChoice`, `variationNumberChangeWriteFields`, `variationNumberChangeTrackerWriteFields` | ➕ | `FirebaseBackend+Variations` |
| Gate | `canRenumberVariations`, `canManageVariationTracker` | ➕ | `UserStore` |
| Old id query | ⛔ | — | **P28** item 50 |
| Notice | ⛔ | — | **P133** |
| Offline id `variations.renumber` | ⛔ (not in `OFFLINE_ACTIONS`; unknown ids answer online only) | — | **P141** |
| Times inside `numberHistory` | ⛔ | — | **P142** |

**Gaps:** P28 item 50 (the query), P133 (renumber notice), P141, P142.

### A54 — Health & Safety: signing a toolbox talk

**iPhone:** `Views/ProjectHealthSafetyView.swift` `signTalk` (:218–316):
1. Online, or offline when `OfflinePolicy.signToolboxTalk` allows (:231).
2. `saveHealthSafetySignature` (`FirebaseBackend.swift` :12797–12827): `healthSafetySignatureWriteFields`, one `update` of `signatureRecords.{key}` plus an `arrayUnion` row onto `signatures`, plus metadata. If the document is missing, a merge-set instead.
3. Offline: `queueHealthSafetySignature` (:12835) hands it to Firestore's own queue. `PendingToolboxSignatureStore` keeps a device copy, shown as "Signed — will sync when online".
4. Then the issues' statuses are saved again (`persist(fields: ["issues"])`).

`signedAt` is the phone's clock (:237). The overlay that drops a lost offline signature is Swift (`Core/PendingToolboxSignatureStore.swift` :48–89).

| Step | Rulebook export | Kotlin | iOS twin |
|---|---|---|---|
| Offline answer | `offlineAvailability('health_safety.sign_toolbox_talk')` = `allowedOffline`, `HEALTH_SAFETY_SIGNED_OFFLINE_LABEL` | ✅ ➕ | `OfflinePolicy` |
| Signature write | `healthSafetySignatureWriteFields`, `healthSafetySignatureKey`, `HS_SIGNATURE_RECORDS_FIELD` | ➕ | `saveHealthSafetySignature` |
| Status save | `healthSafetyIssueStatus`, `healthSafetyDocumentWriteFields` (issue rows as `{ id, status }` over the stored rows) | ✅ ➕ | `saveHealthSafetyData` |
| Which talks are "mine", banner count, week chips | ⛔ | — | **P28** item 48 |
| Lost offline signature, sign words | ⛔ | — | **P138** |
| Signed talk view, signed PDF | ⛔ | — | **P137** |

[Certain] `healthSafetyDocumentWriteFields` replaces a list with the rows it is given, laid over the stored rows by id (`canonical-business.js` :21433–21465). So Android must pass every stored issue's id, never a subset: a missing id would remove that issue. Passing `{ id, status }` per stored issue keeps every other field.
**Writes:** `update` with the field path, an `arrayUnion` row and metadata. Android's `FirestoreWriter` needs an `arrayUnion` token (plumbing, no rule). `signedAt` is a moment: P142 and Q97. **Gaps:** P28 item 48, P137, P138, P142.

### A54 — Health & Safety: issue, upload, remind, recipients, library, hub

**iPhone:** `Views/ProjectHealthSafetyView.swift`:
- Load (:50–77): `healthSafetyDocumentIds`, merged copies. **When the job's talk list is empty, the bundled library is written into the job's document on open** (:60–65, `Core/ToolboxTalkLibrary.swift`).
- Actions: `issueTalk` (:114–158, ids `UUID()`, `issuedAt` from the phone, pending signature rows per recipient), `addUploadedTalk` (:160, id `TBT-UP-…`), `addRams` (:485, auto-issued to the live recipients), `issueRams` (:543), `addOtherDoc` (:594), `removeIssue` (:394), `addRecipients` (:425), `sendReminder` (:332, words :373–374).
- Row maps (`FirebaseBackend.swift` :12461–12538), all Swift.
- Storage path `organizations/{org}/healthSafety/{projectUUID}/{category}/{object}` (:3176), Swift.
- Live recipients (:894–915) and eligible recipients (:2028–2036), Swift.
- Overdue: week start + 7 days in the organisation's calendar (:1380–1387), Swift.
- Notice `notifyToolboxTalkIssued` (`NotificationService.swift` :896–945).

Web has the same in app code: `lib/healthSafety/serializeHealthSafety.ts`, `hsPeople.ts`, `hsTalks.ts`, `hsTracking.ts`, `toolboxTalkNotices.ts`, `toolboxTalkSeed.json`.

| Step | Rulebook export | Kotlin | iOS twin |
|---|---|---|---|
| Read | `healthSafetyDocumentIds`, `parseHealthSafetyDocument`, `mergeHealthSafetyRowCopies`, `healthSafetyIssueStatus`, `foldHealthSafetySignatures` | ✅ (fold ➕) | same |
| Save | `healthSafetyDocumentWriteFields`, `healthSafetySignatureRemovalWrites`, `HEALTH_SAFETY_ARRAY_FIELDS` | ➕ (fields ✅) | `saveHealthSafetyData` |
| Recipients told | `toolboxTalkRecipients`, `toolboxTalkAddedRecipients`, `notificationRelatedIdFor` | ➕ | `notifyToolboxTalkIssued` |
| Upload check | `uploadAllowed` (`health_safety`), `uploadKindForStoragePath` | ➕ | `StorageUploadPolicy` |
| Row shapes, ids, path, week, auto-issue | ⛔ | — | **P134** |
| Eligible and live recipients | ⛔ | — | **P135** |
| Library, seed on open, search order | ⛔ | — | **P136** |
| PDFs (blank template, signed talk) | ⛔ | — | **P137** |
| Hub stats, overdue, scheduled split | ⛔ | — | **P28** item 48 (overdue added in **P138** (c)) |
| Notice words | ⛔ | — | **P133** |

**Gaps:** P133–P138, P28 item 48. **Risks:** the H&S document is one document with five lists that any member may write (rules 1805) [Certain]. Every save must merge against the stored copy through the rulebook, as iOS reads the server copy first (`FirebaseBackend.swift` :12753).

### A44 — Site map: the map, info card, unplaced jobs, Set pin

**iPhone:** `Views/OrgSitesMapView.swift`:
- `siteMapPins` (:260–284), `jobWorkStatus` / `worksTab` (:292).
- Placement `Core/SiteMapPlacement.swift`: the stored pin, then "lat, lng" text, then a postcodes.io lookup that sends only the postcode, then Apple geocoding of the postcode. Web has the same in `lib/maps/siteMapPlacement.ts` :100–160 (app code; `POSTCODES_IO_BULK_URL` :175).
- OSM tiles `https://tile.openstreetmap.org/{z}/{x}/{y}.png` (:732).
- Starting region (:566–600): the organisation's default lat/lng, then the office address, then the capital, then London.
- Day summary `SiteMapJobDaySummary.make` (:899–963): hours summed in Swift, the overtime text.
- Leave `siteMapLeaveSummary` (:642).
- Set pin: `canEditJob`, `MapPinPickerView`, `updateProject` with the pin.

| Step | Rulebook export | Kotlin | iOS twin |
|---|---|---|---|
| Pins, status, day label | `siteMapPins`, `jobWorkStatus`, `deadlineDayText` | ✅ | same |
| Leave line | `siteMapLeaveSummary` | ➕ | `Rulebook+SiteMapLeave.swift` |
| Manager, client | `jobManagerDisplayName` | ✅ | same |
| Overtime text | `overtimeTotalText` | ➕ | same |
| Set pin gate and write | `canEditJob`, `jobWriteFields`, `JOB_PIN_WRITE_GROUP`, `jobWriteWithoutManagerList` | ➕ | `ProjectStore.updateProject` |
| Placement, "Show completed jobs" | ⛔ | — | **P28** item 49 |
| Start region, day summary, card words | ⛔ | — | **P139** (start region also **P111** (e)) |
| A map on Android | owner decision | — | **Q94** (follows Q47) |

**Gaps:** P28 item 49, P139, Q94, Q95. **Risks:** sending postcodes to a public service (Q95); OSM's tile usage policy (Q94).

---

## Swift-only and web-app-only logic found (gaps → proposals P130–P142)

- **P130 — Site audit record, types and gates.**
  - (a) `siteAuditFields(input, stored)` → the whole `siteAudits/{id}` document as iOS `siteAuditPayload` builds it (`FirebaseBackend.swift` :10808–10840): stored ids, `projectId` as the job's stored id, items with `createdAt` / `imageCapturedAt`. `date` should be the **organisation's** day start of a `YYYY-MM-DD` (iOS stores the picked `Date`).
  - (b) `SITE_AUDIT_TYPES`: Pre-Start, General, Variations, Snags, each with its stored text, title and subtitle (`SiteAuditView.swift` :8–14, `storedTypeText` :68–71, `SiteAuditDesignSystem.swift`). The same list serves personal audits.
  - (c) `canEditSiteAudit(viewer, audit)` and `canManageSiteAuditVisibility(viewer)` (`SiteAuditView.swift` :222–231, `UserStore.swift` :2236–2240), with `canViewSiteAudit` from P28 item 46.
  - (d) The "Not sent" words (Retry, Discard, photo states) that §29 describes but does not export.
  - (e) The personal audit progress and refusal words: "Uploading photo i of n", "Saving audit", "This audit cannot be saved." (`PersonalSiteAuditViews.swift` :472, :483; `FirebaseBackend+PayeClaims.swift` :609). Added by slice 1 (known issue #78 (6)): a `personalSiteAuditPdfFileName` export, so the shared personal audit PDF has one name on every app (iOS writes `personal-site-audit-{date}.pdf` in Swift; Android uses the claim copy's `site-audit-{id}-….pdf` from `AuditCopyPdf` meanwhile). Not in the web prompt already sent: to add to the next one.
  - (f) The report's photo notice: "The PDF was made, but {n of m photos} could not be loaded and {is / are} shown as grey boxes. Check the connection and try again." (`SiteAuditPDFBuilder.swift` :199–209). Added by slice 2 (known issue #77): the rulebook should also export the PDF photo cap (iOS `pdfMaxPixelDimension` 720, web 1600; Android uses 720 meanwhile), name the fill of a picture that did not load (both renderers write `#EEF0F3`, the same as `SITE_AUDIT_REPORT_COLORS.border`, which Android uses), and cap `siteAuditReportLayout`'s `fileName` length (the fixture `every-field-huge` gives 330 characters, over the 255-byte file name limit; Android falls back to `SiteAudit.pdf`).
- **P131 — Site audit photo preparation.** Upload size 1280 px, display 1200, PDF 720 (`SiteAuditMediaProcessor.swift` :14–18); JPEG quality 0.82 for the copy kept on the phone (`SiteAuditDraftSupport.swift` :117, `SiteAuditOfflineStore.swift` :235) and 0.72 at upload (`FirebaseBackend.swift` :3285). The date stamp is "dd MMM yyyy HH:mm:ss", white bold on a 25 % black box (:62–72), formatted **in the phone's zone** (no zone is set on the formatter). Scope: **project** site audits only; iOS does not stamp personal audit photos (`PersonalSiteAuditViews.swift` :418–434). Proposal: (a) the stamp text in the organisation's zone; (b) the sizes and qualities as rulebook data, with P92's single image rule; (c) for all photo uploads with location stripping (personal audits too): whether HEIC / HEIF, which cannot be rewritten, should be refused by a rulebook answer (for example in `photoPrepareRefusal` or `uploadAllowed`).
- **P132 — Variation record and save plan.**
  - (a) `variationFields(input)` → the whole document as `VariationCodec.firestoreMap` builds it (`Models/VariationModels.swift` :434–545), including the creator's name and `isDeleted`.
  - (b) `variationStatusChangeFields(stored, status, actor, atMs)` → the whole `VARIATION_STATUS_WRITE_GROUP` (`status`, `statusHistory` with the new entry, `voNumberLocked`, `submittedAt` / `closedAt`). `variationStatusWriteFields` gives only two of the five keys.
  - (c) `variationSavePlan` → which documents a save writes (`variations/{id}`, `settings/variationItem_{id}`, `settings/variations_{parentId}`) and their times. iOS writes the log's `updatedAt` from the phone (`FirebaseBackend+Variations.swift` :359).
  - (d) The evidence entry (`id, fileName, contentType, sizeBytes, storagePath, downloadURL, uploadedByUid, uploadedAt`) and `variationEvidenceStoragePath`: iOS tries `healthSafety/{folderId}/variationEvidence/` then `variations/{id}/` (:1063–1066); web uses `lib/variations/variationStorage.ts`. One path for new uploads.
  - (e) The new-number check words: "Enter a VO number." (`VariationStore.swift` :116).
  - (f) The status confirmation and captions ("Submit to client?", "This variation has gone to the client and its number will be locked.", "An admin, or a manager assigned to this job, …") and the editor footer "Saves as Open on {parent} and notifies every admin".
- **P133 — Site notices: words and recipients.**
  - "New variation added" / "New variation added to {parent}" (`NotificationService.swift` :796–797). Recipients are worked out in Swift by looping `receivesJobNotification` over the roster (:779–790).
  - "Variation numbers updated" / "Variation numbers updated on {name} by {actor}" (:847–848).
  - "Toolbox talk issued" / "{by} issued {talk} on {place}." (:941–942).
  - "Toolbox Talk Reminder" / "{title} is still awaiting your signature." (`ProjectHealthSafetyView.swift` :373–374).

  Web has its own copy (`lib/healthSafety/toolboxTalkNotices.ts`). Proposal: one `siteActivityNotice(kind, input)` → `{ type, title, message, relatedId, recipients }` (the P63 pattern), with the row id from P55.
- **P134 — Health & Safety rows, paths and save targets.**
  - (a) Row builders for an issue, an uploaded talk (id `TBT-UP-…`), a RAMS document, an other document, and the pending signature rows created on issue (`FirebaseBackend.swift` :12461–12538; `ProjectHealthSafetyView.swift` :114–158, :160–200, :485–640). `weekCommencing` should be the organisation's week-start day.
  - (b) `healthSafetyStoragePath(orgId, jobId, category, objectName)`: iOS uses the job's UUID and a Swift-cleaned category (`FirebaseBackend.swift` :3170–3176).
  - (c) "Add RAMS" auto-issue (:485–540).
  - (d) Which documents a save writes. Web also writes `projects/{id}/healthSafety/data` (`lib/healthSafety/healthSafetyPaths.ts` :1–13); iOS writes only the `settings` copy. (Q98)
  - (e) The download-link failure words (`FirebaseBackend.swift` :3268, "The file uploaded but its link could not be created. …").
- **P135 — H&S recipients.** Who may be issued a talk: active, and operative, manager, admin or super admin (`ProjectHealthSafetyView.swift` :2028–2036; web `lib/healthSafety/hsPeople.ts` :15). The "Live" set: manager site bookings plus labour bookings on the job that occupy the day, matched to accounts by email (:894–915). The recipient trade filters.
- **P136 — Toolbox talk library as data.** The bundled talks (`Core/ToolboxTalkLibrary.swift`; web `lib/healthSafety/toolboxTalkSeed.json`, `toolboxLibrary.ts`), the platform library documents read in order (`FirebaseBackend.swift` `loadPlatformToolboxLibrary`), the category order and search (web `hsTalks.ts` :4, :64, :103). Also whether a job's empty list is **written** on open (iOS :60–65) or only shown (Q96). Overlap: P28 item 48 already asks for "the bundled toolbox library titles as data" (`docs/reports/MORNING_PROMPT_P20_P35.md` :137). P136 adds the talk bodies, the platform library order, search and the seed-on-open question; web can answer both together.
- **P137 — H&S PDFs as rulebook layouts.** The blank talk template, the signed talk PDF and the custom signed sheet (iOS `HSTalkPDFBuilder`, `HSSignedTalkPDFBuilder`, `HSHealthSafetyDocuments.swift` :392; web `lib/healthSafety/toolboxTalkPdf.ts`), as `siteAuditReportLayout` already is, so every app draws the same pages.
- **P138 — Offline signatures and sign words.**
  - (a) The overlay: `PendingToolboxSignatureRules.overlay` (`PendingToolboxSignatureStore.swift` :48–89): when a queued signature counts as confirmed, still pending or lost.
  - (b) The words "Connect to the internet to sign. Your signature was not saved." (:282) and "A signature you made while offline did not reach the server. Please sign again." (:96).
  - (c) The overdue rule (week start + 7 days, organisation calendar, :1380–1387), if P28 item 48 does not cover it.
- **P139 — Site map: start region, day summary, card words.**
  - (a) The start region: the organisation's default pin with a 10-mile radius, then the office address, then the country's capital, then London (`OrgSitesMapView.swift` :566–600), with P111 (e).
  - (b) `siteMapJobDaySummary`: people, hours, the overtime text, on leave (:899–963; the hours are summed in Swift).
  - (c) The card and sheet words: "Tap a pin to view job info", "No bookings for this day.", "Ask an admin to set the pin", "That pin could not be used. Try again.", "Jobs without an address" and its footer (D3 "Site map").
- **P140 — Variations workbook words.** Sheet names and header block ("Variations", "Company", "Job", "Generated … by …", "Totals (n)", "Line items") (`VariationWorkbookBuilder.swift` :102–108, :122, :158; web `lib/variations/variationWorkbook.ts`), as rulebook text next to `variationExportRows`. The generated day-and-time text is not repeated here: it is P28 item 51 (`VariationWorkbookBuilder.swift` :61–67). Also (review of PR #89): the rulebook should cap or split text over 32,767 characters for Excel (Excel's limit for one cell), so web, iOS and Android write the same cells; Android does not cut text in Kotlin meanwhile (known issue #79 (10)).
- **P141 — Offline ids for wave 7.** List as `onlineOnly` in `OFFLINE_ACTIONS` so every app uses the same ids: `personal_site_audits.save`, `variations.save`, `variations.status`, `variations.evidence`, `variations.renumber` (iOS already refuses it offline; D4 notes), `health_safety.issue`, `health_safety.upload`, `health_safety.remind`, `jobs.pin`. `site_audits.save` is not asked again: the owner already decided site audits are queued offline once web adds the id (decision 10, `docs/ANDROID_DECISIONS.md` :15, 8 Dec; `docs/ANDROID_ARCHITECTURE.md` :24, :128, :140–143), so it stays with P10.
- **P142 — Times the builders leave to the app (wave 7).**
  - Personal audit moments the app passes today: each item's `takenAtMs` and the `createdAtMs` for `siteAuditPhotoObjectPath` (phone clock, UTC; iOS `PersonalSiteAuditViews.swift` :432).
  - Top-level times: the personal and project audit `createdAt` (iOS server time, `FirebaseBackend+PayeClaims.swift` :612) and the variation log `updatedAt` (phone, `FirebaseBackend+Variations.swift` :359).
  - **Times inside lists**, where the server's time cannot be used: `statusHistory[].at`, `numberHistory[].at`, `signatures[].signedAt` (the `arrayUnion` row).

  Proposal: each builder lists its `serverTimestampFields` and takes the in-list moments as an ISO-8601 UTC input, so every app passes the same thing. This extends **P90** (pay builders) and **P114** (server time not listed) to the wave 7 builders; it is not a new question (Q97 = wave 5 Q30).

Already asked and still needed by wave 7 (not repeated here): **P28** items 46–51 (Morning prompt P20–P35; known issue #25), **P10**, **P49**, **P51** (date convention), **P55** (`notificationDocumentId`), **P63** pattern, **P78** (stored file links: H&S rows hold download URLs), **P80** (variation evidence report menu), **P92** (photo fitting), **P111** (e) (map centre), **P114** pattern, **P126** (location refusal words). [Certain: none of their exports is in rulebook 1.122.2; checked against `canonical-manifest.json` for `siteAuditsForViewer`, `canViewSiteAudit`, `siteAuditListStats`, `healthSafetyHubStats`, `siteMapPlacement`, `siteMapJobShown`, `variationParentIdForms`.]

## Dependencies on earlier waves

- **Wave 1:** `FirestoreWriter`, metadata, offline awareness and the greyed "Connect to the internet" buttons. Signing offline uses Firestore's own queue (`wait = null`), as iOS does. [Certain]
- **Wave 4:** the viewers and "Report this file" (A24), already on these pages. [Certain]
- **Wave 5:**
  - `StorageUploader`, `stripPhotoLocation` (fail-closed) and the PDF patterns (`ClaimReportPdf`, `OvertimeReportPdf`, `AuditCopyPdf`). [Certain]
  - Q36 linked "Add site audit" on a claim to wave 7: slice 1 lets a person create one from there. [Certain: `WAVE5_PLAN.md` :367]
  - Q32 (an `.xlsx` written as XML parts): slice 3 builds the writer, and wave 5 slice 4 reuses it. [Certain]
- **Wave 6:** slice 10 (Edit job, map pin) and Q47 (address only for now). Q94 decides the map for both. [Certain]
- **Sign-out:** iOS counts unsent site audits in its sign-out warning (`WAVE1_WRITES_PLAN.md` :61). The project-audit slice adds them to Android's. [Certain]
- **Server-side:** nothing new. No Cloud Function or web route is called by these slices. [Certain: iOS calls none for these pages; the postcodes.io lookup is a public service called from the phone, `SiteMapPlacement.swift` header.]

## Risks

- **Lost audits.** [Certain] §29 requires the phone to keep a submitted audit and its photos until the document is saved. The project-audit slice builds that store before anything else.
- **H&S lists overwritten or deleted.** [Certain] Any member may write the job's H&S document (rules 1805), and any member may delete a `healthSafety_…` settings document (rules 1813). Every save goes through `healthSafetyDocumentWriteFields` against the server copy, with every stored row id passed (see A54).
- **Variation copies drifting.** [Certain] iOS writes three copies (:288–318). Android waits for P132's plan rather than write fewer.
- **Variation numbers.** [Certain] The rules refuse number changes on submitted or locked variations, and while the order is locked. Emulator tests cover each one.
- **Photo location.** [Certain] Removed before upload, refused when it cannot be removed (JPEG, PNG, WebP). A HEIC / HEIF keeps its tags (storage.rules :128–131 accept them; `photoPrepareRefusal` does not refuse them), as known issue #71 says for claims; personal audit photos are private to their owner. Asked in P131 (c).
- **The rules allow more than the app.** [Certain] Site audits and H&S are writable by any member, so the app's gates (P130 (c), P135) are the only check. Android waits for them instead of guessing.
- **Public services.** [Likely] OSM tiles and postcodes.io are free public services with usage policies. iOS and web already use them; Android would add its users (Q94, Q95).

## The slices (one branch and PR each, in this order)

Each slice: independent review, fast tests (`./gradlew testDebugUnitTest`), the emulator tests listed, green CI, then merge. Each PR carries the 4-factor table. Each opens one known-issue row at the next free number.

### Slice 1 — Personal site audits: create and share PDF (A53 personal) — **no web wait** (Q90, Q91, Q92)

- "Create Personal Site Audit" in Personal and from a claim's "Add site audit" (wave 5 Q36).
- Form: job number, job name, title, author, date (organisation day), and photos (camera or library, location stripped fail-closed) with title, location and comments, each with counters.
- Check, upload with progress, save, and clean up on failure.
- "Share PDF" on the detail page (`AuditCopyPdf`).
- Type saved as "General" until P130 (b). No date stamp, as iOS (personal audits are not stamped on iOS either).
- Times passed as UTC moments: `takenAtMs` per item and `createdAtMs` for `siteAuditPhotoObjectPath`; the "Taken" line through `dayKeyInOrganizationZone` then `taskDateText`.
- Photos over the upload limit are refused, not shrunk (P92); HEIC / HEIF upload with their location (known risk, next free known issue).
- Wrappers ➕: the A53 personal table rows.

| Web | iOS | Android | Shared rule |
|---|---|---|---|
| No change (P130, P131, P142 proposed) | No change | Create personal site audits | `personalSiteAuditWriteFields`, `personalSiteAuditValidationError`, `siteAuditPhotoObjectPath`, `photoPrepareRefusal`, `dayKeyInOrganizationZone`, `taskDateText` |

### Slice 2 — Site audit report PDF for existing audits (A53) — **no web wait**

- On an audit's page (staff; operatives after P28 item 46): load the logo and photos with time limits, then `siteAuditReportInput` → `siteAuditReportLayout` → draw the ops with `PdfDocument`, then share.
- The fixture test: Android's drawn pages match `SITE_AUDIT_REPORT_FIXTURE_EXPECTED` (page count and every page's text lines).

| Web | iOS | Android | Shared rule |
|---|---|---|---|
| No change | No change | Site audit report PDF | `siteAuditReportInput`, `siteAuditReportLayout`, `siteAuditReportFixtureForApps` |

### Slice 3 — Variations Excel export (A52) — **no web wait** (Q93)

- The share button "Export variations to Excel" on the Variations list.
- The `.xlsx` written as XML parts (wave 5 Q32), with cost columns only for `canSeeVariationCosts`, and the logo.
- Header words as app strings until P140. The "Generated" line shows the day only until P28 item 51 (known issue, next free).
- Cost columns removed by `VARIATION_EXPORT_COST_KEYS` when `includeCost` is false, as iOS.

| Web | iOS | Android | Shared rule |
|---|---|---|---|
| No change (P140 proposed; time after P28 item 51) | No change | Export variations | `variationExportRows`, `variationExportFileName`, `VARIATION_EXPORT_COST_KEYS`, `variationDateText`, `resolveOrganizationCurrency`, `currencySymbol` |

### Slice 4 — Project site audits: create, edit, drafts, "Not sent" (A53) — **after P130, P131, P141 (with P10), P28 items 46–47**

- The device store first (§29), then details, items (multi-add up to 20), preview, "Submit & generate PDF" (slice 2's drawing), Retry and Discard, and the sign-out warning count.
- Operatives' list and chips come with P28.

| Web | iOS | Android | Shared rule |
|---|---|---|---|
| P130, P131, P141, P28 | Switch `siteAuditPayload` to P130 | Create and edit site audits | P130, `siteAuditWriteFields`, `mergeStoredRows` |

### Slice 5 — Variations: editor, status, evidence (A52) — **after P132, P133, P142, P28 item 50** (report menu after P80)

- New and Edit variation (labour, materials, custom and subcontractor lines with cost gates, trades, evidence up to 10), the status card with its confirmation, Removed evidence, and the "New variation added" notice.

| Web | iOS | Android | Shared rule |
|---|---|---|---|
| P132, P133, P142, P28 | Switch `VariationCodec.firestoreMap` to P132 | Add and edit variations | P132, `variationWriteFields`, `variationEvidenceAddWriteFields` |

### Slice 6 — Variation tracker (A52) — **after P28 item 50, P133, P141, P142**

- Reorder (drag or arrows), Save order with its notice, Change number, Unlock order, and the pinned-row Reopen.

| Web | iOS | Android | Shared rule |
|---|---|---|---|
| P28, P133, P141, P142 | Switch the Swift copies when synced | Renumber variations | `variationRenumberPlan`, `variationRenumberWriteFields`, `variationNumberChangeWriteFields` |

### Slice 7 — H&S signing (A54 operative Toolbox tab) — **after P28 item 48, P138, P142** (signed PDF after P137)

- "N toolbox talks to sign", week chips, Open to sign, the signature pad, Submit signature (online, or queued offline with the rulebook's label), the issue status save, and View signed.
- `FirestoreWriter` gets an `arrayUnion` token.

| Web | iOS | Android | Shared rule |
|---|---|---|---|
| P28, P137, P138, P142 | Switch the overlay when synced | Sign toolbox talks | `healthSafetySignatureWriteFields`, `healthSafetyDocumentWriteFields`, `healthSafetyIssueStatus` |

### Slice 8 — H&S manager tools (A54) — **after P133, P134, P135, P136, P141, P28 item 48** (PDFs after P137)

- Hub tab and stats, Library tab (search, trades, My uploads), Issue toolbox talk, Upload talk, Upload RAMS, Add H&S document, scheduled talks, sign-off tracking with Send to further operatives, Remind pending and Remove.

| Web | iOS | Android | Shared rule |
|---|---|---|---|
| P133–P136, P141, P28 | Switch the row maps and library when synced | Manage H&S | P134, P135, `healthSafetyDocumentWriteFields`, `toolboxTalkRecipients` |

### Slice 9 — Site map: the map, info card, unplaced jobs, Set pin (A44) — **after Q94, Q95, P28 item 49, P139, P141**

- The map with pins (legend, "Show completed jobs"), the info card with the day's figures and Previous / Next, "Jobs without an address" with Retry, and the pin picker with `canEditJob` and the pin write. Fixes known issue #25's map part; with Q94 it also unlocks the job Location map (known issue #44, after P49).

| Web | iOS | Android | Shared rule |
|---|---|---|---|
| P28, P139, P141 | Switch `SiteMapPlacement` and the day summary when synced | Site map | `siteMapPins`, P28 `siteMapPlacement`, `jobWriteFields` |

## Emulator tests the owner will run on the Mac (per slice)

The cloud session cannot start the emulator. Run one module per Gradle call:

1. `./gradlew :core:rulebook:connectedDebugAndroidTest` — every new wrapper answers from the real rulebook (all slices). Slice 2 also checks `siteAuditReportFixtureForApps`: the layout's pages and text lines match the expected fixture. You should see `BUILD SUCCESSFUL`.
2. `./gradlew :core:data:connectedDebugAndroidTest` with the Firebase emulator running web's real rules (read in place, Q7):
   - Slice 1: the owner's create is accepted. These are refused: a document with another person's `ownerUserId`, one with no `jobName`, one with 101 items, and reading someone else's audit. In Storage, these are refused: a photo in someone else's folder, a PDF in the audit folder (`isPhoto`), and deleting a photo after 15 minutes.
   - Slice 2: no writes. The drawn PDF has the fixture's page count.
   - Slice 3: no writes. A JVM test checks the `.xlsx` opens (its XML parts parse) and has no cost columns when `includeCost` is false.
   - Slice 4: an operative's create is accepted (the rules allow any member; the app gate decides), and a manager's delete is refused. A photo upload that is not a photo is refused. An audit kept on the device survives the app being stopped before its document is saved.
   - Slice 5: a manager's create is accepted and an operative's refused; a create without `isDeleted: false` is refused; a `parentId` change is refused. A Storage upload of evidence by an operative (or a manager in operative mode) is refused (`staffLike`).
   - Slice 6: these are refused: a number change on a submitted variation, a change while the tracker's `orderLocked` is on, and a tracker write by a manager who is not on the job.
   - Slice 7: an operative's signature is accepted; two signers at the same time both keep their signatures; a write that changes the stored `userId` is refused. An offline signature is sent when the connection comes back.
   - Slice 8: two managers saving different lists at the same time both keep their rows. A save that leaves out a stored issue id is caught by the test before it is written.
   - Slice 9: a manager's pin on their own job is accepted. These are refused: a pin write that also names `managerIds`, and a pin by a manager who is not on the job.
3. `./gradlew :app:connectedDebugAndroidTest` — the screens (Compose tests). You should see `BUILD SUCCESSFUL`.
4. Then, on your test organisation only: the same action on Android and on the iPhone, side by side, with the result checked on web. Open each PDF and the Excel file on the Mac. Slices 7–9 also need two phones: one signs while the other is offline.

## Questions for the owner

- **Q90 — Go-ahead without web.** May I build slices 1 (personal site audits), 2 (site audit PDF) and 3 (variations Excel) now? The rulebook has the rule for every step, none of them sends a notice, and web's rules accept them. Recommended: yes.
- **Q91 — Personal audit type.** The four audit types (Pre-Start, General, Variations, Snags) are iPhone code. Until web adds them (P130), Android saves new personal audits as "General" and shows no type tiles. OK? Recommended: yes.
- **Q92 — Photos on personal audits.** The iPhone shrinks each personal audit photo to fit the upload limit, and does **not** stamp the date on it (only project audit photos are stamped). Until web adds the shrink rule (P92), Android uploads the photo as picked, with its location removed (refused if that fails), not shrunk, with no stamp (the same as the iPhone). Photos over the rulebook's size limit are refused, not shrunk. One gap: HEIC / HEIF photos are allowed by the storage rules, but their location cannot be removed, so they would upload with it. The rulebook has no rule to refuse them, so Android cannot refuse them without its own rule; I have asked web (P131 (c)) and will log it as a known risk. The photos are private to their owner. OK? Recommended: yes.
- **Q93 — Excel headings.** The Excel file's headings ("Variations", "Company", "Job", "Generated", "Totals (3)", "Line items") are iPhone and web code. Copy them as plain headings until web adds them (P140), as we did for the insurance zip words? Also: the "Generated" line will show the **day only** (for example "11 Dec 2026"), not the time the iPhone adds, because the rulebook has no day-and-time text yet (P28 item 51); I will log it as a known issue. Recommended: yes. Every number and column comes from the rulebook.
- **Q94 — A map on Android.** Wave 6 Q47 left maps for later; the site map needs one now. The iPhone draws OpenStreetMap tiles. Android can do the same with the free osmdroid library: no key, and it looks closest to the iPhone. OpenStreetMap asks apps to name themselves and not to use its tiles heavily; a paid tile service can replace it later. The other choices are Google Maps (a key you create; I would give you the steps, and it never goes in chat or code) or no map (the list stays). Recommended: osmdroid with OpenStreetMap, built after P28 item 49. It also unlocks the job Location map (known issue #44).
- **Q95 — Postcode lookups.** To place jobs that have no pin, the iPhone and web send each job's postcode (only the postcode) to postcodes.io, a free public service. May Android do the same once web puts the rule in the rulebook (P28 item 49)? Recommended: yes, the same as the other apps.
- **Q96 — The toolbox talk library.** When someone opens a job's Health & Safety with no talks stored, the iPhone writes the whole bundled library into that job's record. Web keeps its own copy of the library. Should every app keep writing it, or should the library live in the rulebook as data, with only issued and uploaded talks stored (P136)? Recommended: the rulebook holds the library, and nothing is written just by opening a page.
- **Q97 — Times inside lists.** Same as wave 5 Q30, already answered (HANDOVER.md :49: match the iPhone; web decides in P90 / Q54). A signature's time, a variation's status and number history, and a personal audit photo's taken time use the phone's clock in UTC, as the iPhone. No new answer needed; P142 extends P90 / P114 to wave 7.
- **Q98 — Health & Safety's second copy.** Web saves each job's H&S record twice (in the job and in settings). The iPhone saves only the settings copy, which the rulebook names. Should Android save only the rulebook's copy, and should web say whether the second copy is still needed (P134 (d))? Recommended: yes to both.
- **Q99 — Notices.** As you answered for waves 4 and 6 (Q14, Q53): adding a variation, renumbering, issuing a toolbox talk and reminding people wait for their words from web (P133). Recommended: keep it that way.
- **Q100 — Sending P130–P142 to web.** Write one web prompt (`docs/reports/WEB_PROMPT_P130_P142.md`): P28 first (it unblocks operatives on slice 2's pages and slices 4, 6, 7 and 9), then P130, P132, P133, P142, P141, then P134–P140 and P131. Then the iOS prompt. Send it after the earlier prompts. Recommended: yes.
- **Q101 — Test data.** On your test organisation please keep: one test job with a few variations (one submitted), a site audit made by an operative and one by a manager, a toolbox talk issued to two test people, and a job with no address (for the map's "Jobs without an address"). Recommended: yes. Nothing is created on the live organisation.

⏳ Waiting on your answers to Q90–Q101 · Next: slices 1, 2 and 3 if Q90 is yes, and the web prompt for P130–P142 if Q100 is yes · Your move: answer Q90 first (one word is enough), then Q94 and Q95 when convenient.
