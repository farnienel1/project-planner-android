# Web and iOS prompt: Android proposals P78–P83

Written 11 Dec 2026 from the Android chat, after wave 4 slices 1 (viewers, Report this file), 2 (Warnings approve / un-approve), 3 (the material catalogue editor) and the first part of slice 7 (the materials WhatsApp message), and while the catalogue CSV upload is in review (branch `wave4-catalogue-upload`, draft PR #70, not merged). Checked against Android `main` (7e60609) and `wave4-catalogue-upload` (56a31da), the packed rulebook 1.122.2, web `d0cb6ea` (also 1.122.2) and iOS `e08f711`. None of the exports proposed below exists in web `lib/canonical` or in Android's `canonical-manifest.json` yet. Line numbers are from those commits; "about L…" means they may have drifted.

## For you (6 lines)

1. Send this **after** `WEB_PROMPT_P62_P71.md` PART A, or add it to the same web chat when that one finishes.
2. **P83 is urgent and goes first.** If you want the catalogue upload on Android sooner, you can send P83 on its own, earlier: paste PART A but tell the web chat "P83 only for now". Android's catalogue upload stays held until P83 ships, because without it a sheet with no Catalogue IDs cuts every material line off from its catalogue item.
3. Open a **web** chat in `project-planner-web` and paste **PART A**. It will stop and ask you up to thirteen plain questions (listed at the end of PART A). Let it finish, get its independent review, and merge it when green.
4. Open an **iOS** chat in `project-planner-ios` and paste **PART B** only after web reports its new rulebook version. It switches the iPhone's own Swift copies to the new exports.
5. When web reports the new rulebook version, type `rulebook <VERSION> merged` in the Android chat. Android syncs it in its own "Sync rulebook <VERSION>" PR.
6. Android keeps known issues #64–#69 open until this ships; your answer to Q27 (Replace entire catalogue) can wait for web's answer to P83.

## What was checked and left out

- **P62–P71**: already in `WEB_PROMPT_P62_P71.md`; **P72–P75** in `WEB_PROMPT_P60_P74.md`; **P76, P77** in `WEB_PROMPT_P76_P77.md`. P68 (the catalogue duplicate warning on create) and P71 (`catalogue.save`, `files.report` as offline ids) touch the same screens and stay where they are.
- **P83 and known issue #69** are only on branch `wave4-catalogue-upload` (PR #70) until it merges; this prompt quotes them as written there.
- Parts of #64–#69 that are not rules (Android's own words for a failed download, layout, no haptic, rotation, what was not run on an emulator) are not proposals.
- P80: web and iOS already agree on the two rules found (no report on your own variation evidence, none on your own certificate); iOS also hides it on evidence still uploading. No owner question.
- P82 (c) and P79 (a) are the same rule (first name and surname, else the email): one export is asked for both.

---

## PART A — paste into the web chat

```text
Task: one rulebook release with six proposals from the Android chat (P83 first and urgent, then P78, P79, P80, P81, P82). Each is a rule that web decides today in app code (components/, lib/materials, lib/healthSafety, lib/warnings) and iOS decides in Swift, so Android cannot build it without a third copy.

CONTEXT
- The Android app (project-planner-android) runs the packed rulebook (lib/canonical → dist/canonical-business.js) through RulebookEngine, the twin of iOS CanonicalBusinessEngine.swift. It never writes a business rule in Kotlin, not even as a stopgap. Until these ship, Android follows what the rulebook already answers and lists the gaps as known issues #64–#69.
- Android's catalogue CSV upload (Update and "Replace entire catalogue") is built but held: it matches a row to a stored item by Catalogue ID only, because the name-and-product-code match is app code on web and iOS. P83 unblocks it. If the owner says "P83 only for now", ship P83 as its own release and do the rest after.
- Android and iOS are read only from here. Do not change either repo. Write the iOS hand-off with npm run rulebook:handoff as usual.
- Rulebook version bump (minor) with a changelog entry in docs/RULEBOOK.md.

RULES FOR THIS JOB
- Keep behaviour identical to the iPhone today. Where web already does the same thing differently, STOP and ask the owner (plain English, one question per difference). The differences already found are listed under OWNER QUESTIONS below; do not pick an answer yourself.
- Before adding a function, search lib/canonical for one that already does it; reuse it if so and say so. Known ones to reuse: materialCatalogueWrites, materialCatalogueItemFields, materialCatalogueItemWriteFields, parseMaterialCatalogueCsv (and its rowKey), normalizeDocumentId, MATERIAL_CATALOGUE_CSV_MAX_BYTES, MATERIAL_CATALOGUE_CSV_MAX_ROWS, englishGroupedNumber, fileReportStoragePath, safeExternalUrl, storedFileKind, storedFileUploader, FILE_REPORT_SURFACES, FILE_REPORT_LINK_LABEL, materialWhatsAppRows, MATERIAL_WHATSAPP_ITEM_LIMIT, formatMaterialDeliveryRequired, organizationTimeZone, parseUserDocument, parseOperativeDocument, assignedQualificationExpiries, qualificationExpiryRows, withoutDismissedQualificationRows, qualificationDismissKey, rosterPersonName (not a drop-in, see P82 (c)), OFFLINE_SYNC_RESULT_DETAIL_PERMISSION.
- Plain JSON in and out. Days YYYY-MM-DD, moments ISO-8601 UTC or epoch ms, the organisation's IANA zone (never the device's). No Intl / toLocale text: use englishText.ts.
- Own branch, independent review, build:canonical, manifest updated, contract fixtures in cross-platform-contract.json, tests in canonical.test.ts. Do not merge without the owner.

ITEMS

P83 — URGENT. Catalogue CSV upload: match rows with no Catalogue ID to stored items (Android known issue #69, owner question Q27)
Today the match is app code on both other apps, with the same key duplicateKey(name, productCode) = trimmed, lower case, spaces folded, "name|code" (web lib/materials/materialCatalogSearch.ts L17, not lib/canonical; iOS MaterialCatalogStore.duplicateKey about L211 → MaterialCatalogDuplicateDetection.identityKey about L56). parseMaterialCatalogueCsv already uses the same key for in-file duplicates (rowKey, materialCatalogueCsv.ts about L229).
- Web components/materials/MaterialCatalogueScreen.tsx (about L374–424): Replace (about L374) and Update (about L397) both match a row by its Catalogue ID, then by duplicateKey, then newUuid(); Replace goes through materialCatalogueWrites (replaceAllItems); Update saves row by row and then deletes what is missing. Update compares the ID with its case (byId, about L398), Replace without (storedById, about L376).
- iOS Core/MaterialCatalogStore.swift makeImportPlan (about L232–352): Replace (.replaceAll, about L262–287) ignores the Catalogue ID column and keeps the stored id of the item with the same name and product code ("lines keep pointing at it"), keeping its createdAt and creator; Update (.updateExisting, about L289) matches by Catalogue ID, then by name and product code; a matched stored item is taken out of the pool, so it is claimed once. The save itself already goes through materialCatalogueWrites (FirebaseBackend.swift about L11337).
- materialCatalogueWrites({ stored, next, loaded }) (operationsDocuments.ts about L575) takes ids already chosen. Android may not choose them in Kotlin, so it matches by Catalogue ID only: a sheet without IDs makes every row a new item on a new id and deletes the stored ones, and every material line's catalogueItemId then points at nothing.
Ask:
(a) A rulebook step that matches, e.g. materialCatalogueImportPlan({ stored, rows, mode: 'update' | 'replace', loaded, actor: { createdByUserId, createdByName } }) → { write, remove, added, updated, removed, skippedDuplicates } (or the same inside materialCatalogueWrites). A row with no Catalogue ID, or an ID that names no stored item, is matched to a stored item by duplicateKey(name, productCode), in both modes. A stored item is claimed once. The stored id, createdAt and creator are kept (createdAt / createdByUserId / createdByName stay create-only, as materialCatalogueItemWriteFields already does). Export the key too (e.g. materialCatalogueIdentityKey) so P68's duplicate check can share it. Return the Added / Updated / Removed counts so every app shows the same numbers. Keep materialCatalogueWrites' guard: nothing is deleted after an empty or failed load.
(b) Whether Replace uses the Catalogue ID column (web) or ignores it and matches by name and product code only (iOS). OWNER QUESTION 1.
(c) An ID that names no stored item and matches nothing by name: iOS Update makes the new item on that ID (row.catalogueId ?? UUID(), about L331); web makes it on a new random id. OWNER QUESTION 2.
(d) The counts after a Replace: iOS shows every row as Added and none as Updated (about L284); web shows no counts. Android shows the plan's counts (new, changed, deleted). OWNER QUESTION 3.
(e) Refused rows: after "Import the other rows", a stored item whose row could not be read is missing from the rows sent and so is deleted. Web and iOS do the same today (Android is at parity). Option: the plan keeps stored items named by a refused row's Catalogue ID (the parser would return the refused rows' IDs, e.g. a keepIds list). OWNER QUESTION 4.
(f) Words for an upload stopped part-way (a batch refused), e.g. MATERIAL_CATALOGUE_UPLOAD_STOPPED_MESSAGE ("{saved} of {total} changes were saved…"). Web and iOS show only the error today; Android has its own words until then. No owner question: propose the words and show them to him in the PR.

P78 — Opening a stored file (Android known issue #64 (1), (2), (9))
(a) storedFileTarget into the rulebook. Web lib/healthSafety/storedFile.ts storedFileTarget (about L15, app code) and iOS Core/StoredFileLink.swift StoredFileTarget.target(for:) (about L29) decide with a pattern in app code: an http(s) link to a Firebase object (/v0/b/{bucket}/o/{path}) without token= opens through Storage (a fresh download link); any other link safeExternalUrl accepts opens as is; a gs:// URL or bare path opens through Storage (fileReportStoragePath); anything else is no file. Add storedFileTarget(fileRef) → { kind: 'url', url } | { kind: 'storage', path } | null to lib/canonical and have web's lib/healthSafety copy re-export it. Two differences found:
  - A plain http (not https) Google Storage link (storage.googleapis.com, or a Firebase link with a token): web tries safeExternalUrl first, which refuses it, then fileReportStoragePath, so it opens through Storage; iOS checks the http(s) prefix first and returns no file. OWNER QUESTION 5.
  - A reference no Storage rule allows (a bare file name such as "rams.pdf", or a path outside organizations/{orgId}/…): fileReportStoragePath returns it as a path, so web and iOS show View and then fail; Android checks storedFileKind and shows "No file". OWNER QUESTION 6.
(b) A viewer download limit. No app limits how large a file its in-app viewer downloads (iOS InAppRemoteDocumentViewer about L138 and TaskAttachmentViewerSheet about L78 use URLSession with no cap; web opens the link in the browser; Android stops only after 60 seconds). Add VIEWER_DOWNLOAD_MAX_BYTES and its sentence (e.g. VIEWER_DOWNLOAD_TOO_LARGE_MESSAGE), so iOS and Android stop the same way. OWNER QUESTION 7 (the number).

P79 — The materials WhatsApp message's input (Android known issue #65 (3), (4), (7), (10))
(a) Who signs. iOS MaterialsWhatsAppSheet.row (about L44–49) and web MaterialsSendListSheet.tsx (components/projects/materials, about L198) pass "first name surname", else the email, as requestingUserName; the same fallback signs the email request (about L323) and P82 (c)'s createdByName. Add one export over the parseUserDocument row (e.g. personSignatureName(user)), or let materialWhatsAppRows fall back to an email field. Android passes displayName only until then (a person with no name is signed "Project Planner"). Web and iOS agree; no owner question.
(b) The delivery's zone. MaterialWhatsAppInput.timeZone exists (materialWhatsApp.ts about L56) and prints "Required delivery" (about L199 → formatMaterialDeliveryRequired), but iOS MaterialWhatsAppRulebook.payload (about L66) and web leave it out, so the script uses London. Android passes organizationTimeZone(country). Proposal: when timeZone is missing, materialWhatsAppRows uses organizationTimeZone(countryCode), which the input already carries; then no app has to pass it. Same text for a UK organisation; an hour or more apart elsewhere. OWNER QUESTION 8.
(c) The line fields. iOS quantityFieldsForScript (Core/Rulebook+MaterialQuantity.swift about L265, used at MaterialsWhatsAppSheet.swift about L60) and web materialSendQuantityFields (lib/materials/sendListLogic.ts about L149, not lib/canonical) shape each line's unit / lengthDisplay in app code from materialQuantityWriteFields. Proposal: materialWhatsAppRows (and the email request body) accept the parseMaterialLineDocument row as it is, or lib/canonical exports the shaper. The printed line is materialLineText either way, so the message does not change. No owner question.
(d) The order of lines and the first contact. The order decides the message's line order, which lines fall past MATERIAL_WHATSAPP_ITEM_LIMIT (30), and the contact the page opens on. iOS passes the day's lines unsorted (AdminManagerMaterialsView.materialsForSend about L105; its own day list is sorted newest added first, about L28, but the Send list is not) and the wholesalers unsorted (FirebaseBackend.loadWholesalers about L10989). Web sorts lines by date, newest first (components/projects/features/ProjectMaterialsSection.tsx about L167), and wholesalers by name A to Z (lib/stores/wholesalerStore.ts about L89); both open on the first contact. Proposal: the rulebook owns the line order and the default contact (e.g. materialSendListOrder({ lines, wholesalers }) → { lineIds, contactIds }). OWNER QUESTIONS 9 and 10.

P80 — Who may report a file (Android known issue #66 (4))
Today: iOS VariationDetailView.swift (about L382) hides "Report a problem with this file" on variation evidence the viewer uploaded or that is still uploading (isPending); web VariationsWorkspace.tsx (about L662) hides it on the viewer's own uploads. A person's own certificate: iOS OperativeQualificationsEditorView.swift (about L497, !isMyQualifications) and web EditUserProfile.tsx (about L1881, showReportLink only for someone else) both hide it. Every other surface (site audit, task attachment, health & safety, deadline) offers it on both. Add fileReportAllowed({ surface, uid, uploadedBy, ownerUserId, pending }) → boolean. When uploadedBy is not stored, read it from the path with storedFileUploader (storedFiles.ts about L139). Android offers it wherever FILE_REPORT_LINK_LABEL answers until then. No owner question unless you find a surface where web and iOS differ.

P81 — Qualification rows' input as one rulebook step (Android known issue #67 (5))
iOS WarningsComputation.qualificationRows (Core/WarningsComputation.swift about L835) builds each operative's input in Swift: id = the stored document id, else Booking.operativeMatchKey(for:); isActive; email lower case; name "first last" (Operative.name, PeopleModels.swift about L233, no fallback); expiries from rulebookAssignedQualificationExpiries. It falls back to the undismissed rows when withoutDismissedQualificationRows does not answer (about L871), and reads dismissedWarnings once per scan, a failed read counting as none (FirebaseBackend.swift about L9335). Web qualificationExpiryOperatives (lib/warnings/generateOrgWarnings.ts about L96) passes id, isActive, name "first last" else the email, email as stored, and assignedQualificationExpiries. Add qualificationExpiryRowsForOperatives({ operatives: parseOperativeDocument rows, dismissedKeys, referenceIso, timeZone, scope }) → the visible rows, so no app assembles the input. Android passes the parsed row's id, isActive, lower-case email and name, and shows "Couldn't load the rules — try again" instead of falling back. The name differs for an operative with no first name or surname: iOS gives an empty name, web the email. OWNER QUESTION 11.

P82 — Material catalogue pieces (Android known issue #68 (4), (5), (11), (13))
(a) Category suggestions. iOS MaterialsCatalogueFlow.swift categorySuggestions (about L435): the catalogue's distinct trimmed categories, A to Z; the first six when nothing is typed, else those containing the typed text but not equal to it, case ignored; shown as chips in the item editor. Web shows no chips in its editor; its CSV page has a fixed list of suggested names, MATERIAL_CATEGORY_SUGGESTIONS (lib/materials/materialCategorySuggestions.ts, app code), in a "Material Category Suggestions" sheet. Proposal: materialCategorySuggestions(categories, typed) in lib/canonical (and the fixed list moved there too, if kept). OWNER QUESTION 12.
(b) The upload limits line. The rulebook refuses a file over MATERIAL_CATALOGUE_CSV_MAX_BYTES (2 MB) or MATERIAL_CATALOGUE_CSV_MAX_ROWS (10,000 rows). iOS shows a fixed "Max 5MB · 5,000 items" (MaterialsCatalogueFlow.swift about L1075), which is wrong; web shows ".csv files only (UTF-8) · max 2 MB · 10,000 items. The file is read on this device and never uploaded." (MaterialCatalogueScreen.tsx about L682). Export the line built from the two constants (e.g. MATERIAL_CATALOGUE_CSV_LIMITS_TEXT). OWNER QUESTION 13 (which wording).
(c) Who made it. iOS writes createdByName from AppUser.fullName ("first surname", else the email; AppModels.swift about L662; the editor about L601, the import about L1260 with "Admin" if no user); web the same rule in app code (MaterialCatalogueScreen.tsx about L66, L319, L369). rosterPersonName is not a drop-in: it falls back to the stored name / displayName before the email. Use the P79 (a) export for both. Web and iOS agree; no owner question.
(d) A refused permission. No sentence for a catalogue change the person may no longer make (canManageMaterialCatalogue says no between opening and saving); Android shows OFFLINE_SYNC_RESULT_DETAIL_PERMISSION ("you no longer have permission"). Add MATERIAL_CATALOGUE_NOT_ALLOWED_MESSAGE, in the style of ANNUAL_LEAVE_ADJUSTMENT_NOT_ALLOWED_MESSAGE. Neither app has one today; propose the words and show them to the owner in the PR.

OWNER QUESTIONS (ask each in plain English, one at a time; build only what he answers)
1. P83: when someone uploads a sheet with "Replace entire catalogue", should the app use the Catalogue ID column to find each item (website), or ignore it and find items only by name and product code (iPhone)?
2. P83: when a row has a Catalogue ID that matches no item and its name and product code match nothing either, should the new item keep that ID (iPhone) or get a fresh one (website)?
3. P83: after "Replace entire catalogue", should the result say how many items were added, updated and removed (Android), or count every row as added (iPhone)? The website shows no numbers.
4. P83: if some rows in the sheet could not be read and the person chooses "Import the other rows", should the items those rows name be kept (new), or deleted as missing from the sheet (all three apps today)?
5. P78: a stored file link that starts with plain "http://" (not "https://") to Google's file storage: should the app open it through storage (website) or show no file (iPhone)? This is rare.
6. P78: a stored file reference that names no allowed folder (for example just "rams.pdf"): should the app show View and then fail (website, iPhone), or show "No file" straight away (Android)?
7. P78: what is the largest file the in-app viewer should download before it stops and says the file is too large? (No app has a limit today.)
8. P79: in a WhatsApp order, should "Required delivery" be written in the company's own time zone (Android), or always in UK time (website and iPhone today)? Same for a UK company.
9. P79: in the WhatsApp message, should the materials be listed newest first (website) or in the order they come from the database (iPhone)? This also decides which lines are cut when there are more than 30.
10. P79: should the wholesaler contacts be listed A to Z by wholesaler (website) or in the order they come from the database (iPhone)? The page opens on the first one.
11. P81: when a person on the Warnings page has no first name or surname, should their qualification warning show their email (website) or no name (iPhone)?
12. P82: when typing a category for a catalogue item, should every app suggest the company's own categories already in the catalogue (iPhone), the fixed starter list (website's CSV page), or both?
13. P82: which limits line should the CSV page show: the website's ".csv files only (UTF-8) · max 2 MB · 10,000 items. The file is read on this device and never uploaded." or a short "Max 2 MB · 10,000 items"? (The iPhone's "Max 5MB · 5,000 items" is wrong either way.)

REPORT BACK: PR link, new version, the exports added (P83 first), the existing exports reused, the owner's answers, any web/iOS difference you stopped on. If P83 shipped on its own, say so and which items are left for the next release.
```

---

## PART B — paste into the iOS chat

```text
Task: once web ships the release for Android proposals P78–P83 (P83 may come first, on its own), switch the iPhone's Swift copies to the new exports. Own branch and PR per release, this repo's normal process, independent review, no merge without the owner.

Rules: nothing the user sees changes unless named below or answered by the owner in web's release (read web docs/ios-handoff/LATEST.md for <VERSION> and the owner's answers). If the engine has no answer, show "Couldn't load the rules — try again" or hide the item; never fall back to the old Swift.

STEPS

1. Sync in its own "Sync rulebook <VERSION>" PR (scripts/sync-rulebook-from-web.sh); rulebook-guard must pass.
2. Add a CanonicalBusinessEngine wrapper for each new export. Run old and new side by side on every new contract fixture and list each difference; stop on any the hand-off does not name.
3. Switch and delete the Swift copy:
   - P83 (first): MaterialCatalogStore.makeImportPlan (Core/MaterialCatalogStore.swift about L232–352) and duplicateKey (about L211) use the new import plan export; the result's Added / Updated / Removed come from it; MaterialCatalogDuplicateDetection.identityKey uses the exported key. FirebaseBackend.writeMaterialCatalogue keeps materialCatalogueWrites if web kept it underneath. The stopped-upload sentence, if web added one.
   - P78: StoredFileTarget.target(for:) (Core/StoredFileLink.swift about L29) uses storedFileTarget; InAppRemoteDocumentViewer (about L138) and TaskAttachmentViewerSheet (about L78) stop past VIEWER_DOWNLOAD_MAX_BYTES with its sentence.
   - P79: MaterialsWhatsAppSheet.row (about L44–49) signs with the new name export; MaterialWhatsAppRulebook.payload (about L66) passes the line rows as web's release says (no quantityFieldsForScript shaping) and the zone if web still asks for it; the Send list's line and contact order (AdminManagerMaterialsView.materialsForSend about L105, MaterialsSendListSheet loadWholesalers about L598) come from the new order export. The email request's senderName (MaterialsSendListSheet.swift about L670, fullName ?? "Unknown") uses the same name export.
   - P80: VariationDetailView (about L382), OperativeQualificationsEditorView (about L497) and every other FileReportMenuButton / fileReportContextMenu use fileReportAllowed.
   - P81: WarningsComputation.qualificationRows (Core/WarningsComputation.swift about L835) passes the parsed operative rows and dismissed keys to the new export; remove the Swift assembly and the fallback to undismissed rows.
   - P82: MaterialsCatalogueFlow categorySuggestions (about L435) uses materialCategorySuggestions; the "Max 5MB · 5,000 items" line (about L1075) shows the exported limits line; createdByName (about L601 and L1260) uses the name export; a refused save shows the new not-allowed sentence.
4. Prove it: build and tests green; contract fixtures pass; screenshots before/after of a catalogue upload result (a sheet with no Catalogue IDs, Update and Replace), the WhatsApp message for an order, the Warnings qualification rows, the catalogue editor's category chips and the CSV page's limits line.

REPORT BACK: PR links, the side-by-side differences, screenshots.
```

---

## Summary

| Proposal | One line | Part | Android until then |
|---|---|---|---|
| P83 (urgent) | Catalogue CSV rows with no Catalogue ID matched by name and product code in Update and Replace; ids, `createdAt` and creator kept; counts; refused rows; stopped-upload words | A, B | Catalogue upload held (PR #70); Replace hidden behind `CatalogueUploadFlags.REPLACE_ENTIRE_CATALOGUE` (#69, Q27) |
| P78 | `storedFileTarget` in the rulebook, viewer download limit | A, B | A tokenless Firebase link the server refuses fails; no size limit (#64) |
| P79 | WhatsApp message signer, zone, line fields, line order and first contact | A, B | Signed with `displayName`; organisation's zone passed; reader's fields and order (#65) |
| P80 | Who may report a file (`fileReportAllowed`, `storedFileUploader`) | A, B | Report offered wherever the label answers (#66) |
| P81 | Qualification rows' input as one rulebook step | A, B | Android assembles nothing extra; no fallback (#67) |
| P82 | Category suggestions, limits line, creator name, refused-permission sentence | A, B | No chips, no limits line, `rosterPersonName` creator, permission detail sentence (#68) |
