# Web and iOS prompt: Android proposals P130–P142 (wave 7, site) and seven older open items

Written 11 Dec 2026 from the Android chat, from the wave 7 plan (`docs/reports/WAVE7_PLAN.md`, merged in PR #86; P130 (f) as updated by PR #87), in the order the plan's Q100 recommends: P28 first (already asked, not repeated), then P130, P132, P133, P142, P141, then P134–P140 and P131. It also carries seven older proposals that no earlier prompt asks for: P116, P117, P97, P118, P122, P126, and P127 (new: an upload file extension from a content type, known issue #76 (9)). Checked against Android `main` (04cac86), the packed rulebook 1.122.2, web `d0cb6ea` (also 1.122.2) and iOS `e08f711`. None of the exports proposed below is in Android's `canonical-manifest.json`, in web `lib/canonical`, or in an earlier `WEB_PROMPT_*.md` / `MORNING_PROMPT_P20_P35.md` (grep of every prompt file on `main` and on the open prompt branches for P97, P116–P118, P122, P126, P127). Where web already has a function in app code, this prompt asks to move it under its own name. Line numbers are from those commits. "About L…" means they may have drifted.

## For you (8 lines)

1. **First, P28.** Wave 7 needs P28 items 46–51 from the morning prompt (`MORNING_PROMPT_P20_P35.md`, PART A, L134–140: which site audits an operative sees, audit chips, H&S hub stats, site map placement, the variations "old id", a day-and-time text). If web has not shipped them yet (ask the web chat: "is `siteAuditsForViewer` in lib/canonical?"), send that first. Also make sure web's draft P10 (site audits in the offline table, 1.120.0, `WEB_BRIEFS_P1_P8_P10.md`) is merged.
2. **Order of the earlier prompts.** Paste this one **after** all the earlier ones: `WEB_PROMPT_P36_P59.md`, `WEB_PROMPT_P60_P74.md`, `WEB_PROMPT_P76_P77.md`, `WEB_PROMPT_P62_P71.md` (A then A2), `WEB_PROMPT_P78_P83.md`, `WEB_PROMPT_P84_P94.md`, then `WEB_PROMPT_P100_P115.md` (A1 then A2). Several items here use names those prompts ask for (P55, P62, P63, P90, P92, P111 (e), P114).
3. This prompt has three web halves. **A1** (P130, P132, P133, P142, P141) unblocks project site audits and variations. **A2** (P134–P140, P131) unblocks Health & Safety and the site map. **A3** (P116, P117, P97, P118, P122, P126, P127) is the small older items. Each is pasted on its own into a **web** chat in `project-planner-web`, in that order, each once the one before is merged. They can share one web chat.
4. Each half stops and asks you plain questions where web and the iPhone differ (the ones already found are Q102–Q109, written in each half with a recommendation: Q102–Q104 in A1, Q105–Q106 in A2, Q107–Q109 in A3). Let it finish, get its independent review, and merge it when the checks are green.
5. Three wave 7 plan questions decide web's work, so the web chat asks them too, with Android's recommendation: Q96 (the toolbox library as rulebook data), Q98 (H&S second copy) in A2, and Q99 (notices wait for their words) in A1. If you already answered them in the Android chat, tell the web chat your answers.
6. Open an **iOS** chat in `project-planner-ios` and paste **PART B** only once web reports its new rulebook version (after A1, after A2 and after A3).
7. Each time web reports a new rulebook version, type `rulebook <VERSION> merged` in the Android chat (for example `rulebook 1.131.0 merged`). Android takes it in its own "Sync rulebook <VERSION>" PR.
8. Nothing here asks for a Firebase settings change, a rules change, a Cloud Function deploy or a billing change. If the web chat finds one is needed, it stops and gives you the steps: that part is yours to do.

## What was checked and left out

- **Already proposed, not repeated:** P28 items 46–51 (`MORNING_PROMPT_P20_P35.md` L134–140; item 48 already asks for the bundled toolbox titles as data, P136 adds the rest); P10 (site audit offline queue, `site_audits.save`, owner decision 10 in `docs/ANDROID_DECISIONS.md`); P49 (`jobSiteLocation`); P51 (create builders' date convention); P55 (`notificationDocumentId`); P62 (`serverTimestampFields` / `timestampFields`); P63 (notice shape `{ type, title, message, relatedId, dedupeKey }`); P78 (stored file links); P80 (who may report a variation file); P90 (pay builders' times); P92 (one photo resize rule); P111 (e) (company map centre); P114 (server time not listed). Each item below names the one it uses.
- **Wave 7 plan questions:** Q90 answered yes (11 Dec, 'continue working'): slices 1–3 go ahead without web; slice 2 is merged (PR #87). Q96, Q98 and Q99 decide web's work and are asked again in A1 / A2, labelled with Android's recommendation. Q97 (times inside lists) is wave 5's Q30, already answered (match the iPhone; web decides in P90).
- **New differences between web and the iPhone found while writing this prompt** (each is an owner question in its item, with a recommendation; this prompt's new questions are Q102–Q109, in the order they appear: Q102 P130 b, Q103 P130 f, Q104 P132 d, Q105 P135, Q106 P131 c, Q107 P116, Q108 P117 wording, Q109 P126 wording):
  - Web's site audit types are three (`lib/ios-parity/enums.ts` L58: General, Variations, Snags); the iPhone has four (Pre-Start too, `SiteAuditView.swift` L8–13). P130 (b).
  - Web's "photos not drawn" sentence has a second wording for photos that could not be read (`lib/siteAudit/siteAuditPdfNotice.ts` L2–13); the iPhone has one (`SiteAuditPDFBuilder.swift` L199–209). P130 (f).
  - Web stores new variation evidence under `healthSafety/{parentId}/variations/` (`lib/firebase/storageUtils.ts` L325); the iPhone tries `healthSafety/{folderId}/variationEvidence/` first (`FirebaseBackend+Variations.swift` L1064–1066). P132 (d).
  - Who may be issued a toolbox talk: web takes operatives and managers by flag or role and leaves out pending people and ghosts (`lib/healthSafety/hsPeople.ts` L15–25); the iPhone takes operative mode, managers, admins and Super Admins (`ProjectHealthSafetyView.swift` `isEligibleRecipient` L2052–2054). P135.
  - Web already has `paymentRunModeChange` in `lib/canonical/organizationSettings.ts` L1275, but it is not in the packed bundle (not in `canonical-manifest.json`) and does not rebuild the deadline rows; web's setup page has its own copy (`components/setup/PaymentRunsSetupSection.tsx` L42–55). P116.
- **iOS lines corrected from the plan:** the H&S storage path is `FirebaseBackend.swift` `uploadHealthSafetyFile` L3156, category cleaned L3166–3171, path L3181 (the plan said L3170–3176); the "link could not be created" words are L3252 (not L3268); the eligible-recipient test is `isEligibleRecipient` L2052–2054 (the plan's L2028–2036 are its callers); P138 (b)'s words are `ProjectHealthSafetyView.swift` L282 and L96.
- **Not compared line by line:** the iPhone's `VariationCodec.firestoreMap` against web's `variationToFirestore` (`lib/variations/variationCodec.ts` L109), and the H&S row maps against web's `serializeHealthSafety.ts`. PART A1 / A2 ask the web chat to run both on the fixtures and stop on any difference.
- **Android known issues these close:** #25 (site pages, with P28), #71 / #75 / #76 (P126), #72 (P97), #73 (P116), #74 (P117), #75 (P118), #76 (P122, P127), #77 (P130 (f)). No new known issue is opened by this prompt.

---

## PART A1 — paste into the web chat (P130, P132, P133, P142, P141)

```text
Task: one rulebook release with five proposals from the Android chat's wave 7 (site) plan, in this order: P130, P132, P133, P142, P141. Each is a rule that web works out today in app code (lib/siteAudit, lib/variations, lib/healthSafety, components/) and iOS works out in Swift. Android cannot build project site audits, variations or the variation tracker without making a third copy. Two more pastes (PART A2: P134–P140 and P131; PART A3: older items) follow after this one merges.

CONTEXT
- The Android app (project-planner-android) runs the packed rulebook (lib/canonical → dist/canonical-business.js) through RulebookEngine, the twin of iOS CanonicalBusinessEngine.swift. It never writes a business rule in Kotlin, not even as a stopgap. Until these ship, Android's project site audits (create, edit, "Not sent"), variations (editor, status, evidence) and the tracker stay read only (wave 7 slices 4, 5, 6).
- Prerequisite: P28 items 46–51 (siteAuditsForViewer, canViewSiteAudit, siteAuditListStats, healthSafetyHubStats, siteMapPlacement, siteMapJobShown, the variations old-id query, a day-and-time text) from the Android morning prompt. If they are not in lib/canonical yet, STOP and tell the owner; do not build P130 (c) without canViewSiteAudit.
- Android and iOS are read only from here. Do not change either repo. Write the iOS hand-off with npm run rulebook:handoff as usual.
- Rulebook version bump (minor) with a changelog entry in docs/RULEBOOK.md (§29 site audits, the variations section and §13 notices updated).
- No Firebase rules, indexes, Cloud Functions or Firebase project settings change is asked. If one turns out to be needed, STOP and write the owner the steps; he deploys himself. Billing is not touched.

RULES FOR THIS JOB
- Keep behaviour identical to the iPhone today unless the owner answers otherwise. Where web already does the same thing differently, STOP and ask the owner (plain English, one question per difference, with your recommendation). The differences already found are written in the items as "OWNER QUESTION"; do not pick an answer yourself. Ask any new one the same way.
- Before adding a function, search lib/canonical for one that already does it; reuse it if so and say so. Known ones to reuse: parseSiteAuditDocument, siteAuditWriteFields, mergeStoredRows, siteAuditPhotoObjectPath, SITE_AUDIT_FIELD_LIMITS, SITE_AUDIT_FIELD_LABELS, siteAuditFieldLimitError, personalSiteAuditWriteFields, personalSiteAuditValidationError, siteAuditReportInput, siteAuditReportLayout, SITE_AUDIT_REPORT_COLORS, SITE_AUDIT_REPORT_MISSING_PHOTO, siteAuditReportFixtureForApps, variationWriteFields, variationLogWriteFields, variationLogItems, variationStatusWriteFields, VARIATION_STATUS_WRITE_GROUP, variationEvidenceAddWriteFields, variationEvidenceRemovalWriteFields, VARIATION_EVIDENCE_MAX_FILES, nextVariationNumber, variationNumberTaken, variationNumberTakenMessage, variationRenumberPlan, variationRenumberWriteFields, variationTrackerWriteFields, variationNumberChangeWriteFields, variationNumberChangeTrackerWriteFields, canRenumberVariations, canManageVariationTracker, canSeeVariationCosts, notificationCreateFields, notificationCatalogRow, notificationRelatedIdFor, receivesJobNotification, toolboxTalkRecipients, toolboxTalkAddedRecipients, healthSafetySignatureWriteFields, OFFLINE_ACTIONS, offlineAvailability, organizationTimeZone, organizationDayStartMs, writeMetadataFields, uploadAllowed, storedFileObjectName. Also the proposals already sent (use the same names if they have shipped): P28 items 46–51, P10, P51, P55 notificationDocumentId, P62 serverTimestampFields / timestampFields, P63's notice shape, P79 (a) personSignatureName, P90's in-list moment convention, P114. Do not propose those a second time; use them.
- Plain JSON in and out. Days YYYY-MM-DD, moments ISO-8601 UTC or epoch ms, the organisation's IANA zone (never the device's). No Intl / toLocale text: use englishText.ts. Every write answer lists its server-time fields (serverTimestampFields) and its Firestore timestamps written from a ms value (timestampFields), as P62 asked.
- Own branch, independent review, build:canonical, manifest updated, contract fixtures in cross-platform-contract.json, tests in canonical.test.ts. Copy the 4-factor table below into the PR body. Do not merge without the owner.

| | What changes | Files |
|---|---|---|
| Web | New exports below; web's own site audit, variation and notice code switched to them | lib/canonical, lib/siteAudit, lib/variations, lib/healthSafety |
| iOS | Nothing in this PR (hand-off file for the iOS chat) | — |
| Android | Nothing in this PR (synced later in "Sync rulebook <VERSION>") | — |
| Shared rule | P130, P132, P133, P142, P141 | lib/canonical, docs/RULEBOOK.md |

ITEMS

P130 — Site audit record, types, gates and words (Android wave 7 slices 1, 2, 4)
(a) The audit document. iOS FirebaseBackend.swift siteAuditPayload (L10808–10840) builds the whole siteAudits/{id} document in Swift: id and items[].id through WorkDocumentKeys.storedId, projectId through JobKeys.storedJobId, type from storedTypeText, date as Timestamp(date:) of the picked Date (the phone's calendar), createdAt / item createdAt / imageCapturedAt as Timestamps of phone times, then mergeStoredRows. saveSiteAudit (L10757–10808) runs siteAuditWriteFields against the server copy. Web builds it in lib/siteAudit/siteAuditSender.ts (about L90–120: projectId, items with createdAt new Date(item.takenAtMs)) from the outbox record (lib/siteAudit/siteAuditCreateDraft.ts siteAuditOutboxRecord L124).
Ask: siteAuditFields({ input, stored, actor, organizationId, timeZone, platform }) → { fields (the whole document on create, the next for siteAuditWriteFields on edit), serverTimestampFields, timestampFields, refusal }. date is the organisation's day start of a YYYY-MM-DD day (organizationDayStartMs; P51's convention), not a device Date. Item moments (createdAtMs, imageCapturedAtMs) come in as UTC ms (P142).
(b) The types. iOS SiteAuditType (Views/SiteAuditView.swift L8–13: Pre-Start, General, Variations, Snags), storedTypeText (L68–71: an unknown stored text kept when the type is still General), titles and subtitles in SiteAuditDesignSystem.swift. Web: lib/ios-parity/enums.ts SITE_AUDIT_TYPES (L58) has General, Variations, Snags only. OWNER QUESTION Q102 (P130 b): should "Pre-Start" be an audit type on every app (iPhone) or not (website)? Recommended: yes, all four, as the iPhone (audits saved as Pre-Start already exist on iPhones).
Ask: SITE_AUDIT_TYPES moved into lib/canonical with that name, each { stored, title, subtitle }, and siteAuditStoredType(chosen, storedText). The same list serves personal site audits (personalSiteAuditWriteFields stores "General" when blank today, keep that).
(c) Who may edit and set "Visible to operatives". iOS SiteAuditView.swift canEditSiteAudit (L222–231: admin, manager flag, or the creator by Firebase uid or app user id) and UserStore.swift canManageSiteAuditOperativeVisibility (L2236–2240: Super Admin, admin or manager, never in operative mode). The rules let any member write any audit (firestore.rules about L2297–2300), so this app gate is the only check. Ask: canEditSiteAudit(viewer, audit) and canManageSiteAuditVisibility(viewer), beside P28's canViewSiteAudit.
(d) The "Not sent" words that §29 describes but does not export: the row label, Retry, Discard, the discard confirmation and the photo states. iOS Core/SiteAuditOfflineStore.swift and the list in SiteAuditView.swift; web lib/siteAudit/siteAuditSender.ts and siteAuditCreateDraft.ts (SITE_AUDIT_LEAVE_CONFIRM_MESSAGE L95). Ask: SITE_AUDIT_UNSENT_TEXT as rulebook text. Compare both; any difference is an owner question.
(e) Personal audit progress and refusal words: "Uploading photo {i} of {n}", "Saving audit" (Views/SiteAudit/PersonalSiteAuditViews.swift L472, L483) and "This audit cannot be saved." (Core/FirebaseBackend+PayeClaims.swift L611). Ask: personalSiteAuditProgressText(step, index, count) and PERSONAL_SITE_AUDIT_SAVE_REFUSED_MESSAGE.
(f) The report PDF (updated by Android PR #87, known issue #77):
  - The photo notice. iOS SiteAuditPDFBuilder.swift photosNotDrawnNotice (L199–209): "The PDF was made, but {The photo | All n photos | k of n photos} could not be loaded and {is | are} shown as grey boxes. Check the connection and try again." Web lib/siteAudit/siteAuditPdfNotice.ts siteAuditPdfPhotosNotice (L2–13, app code) has the same sentence plus a second one when every missing photo could not be read: "… could not be read (the file is missing, too large, or not a picture this browser can show) and is shown as grey boxes." OWNER QUESTION Q103 (P130 f), part 1: keep web's second sentence for every app (worded without "browser"), or only the iPhone's one sentence? Recommended: keep both, with "not a picture this device can show".
  - The PDF photo cap: iOS SiteAuditMediaProcessor.swift pdfMaxPixelDimension 720 (L18); web lib/siteAudit/siteAuditPdf.ts SITE_AUDIT_PDF_PHOTO_MAX_PIXELS 1600 (L27). Android uses 720 meanwhile. OWNER QUESTION Q103 (P130 f), part 2: one number for every app? Recommended: 720, as the iPhone (smaller files to share; the photo box is 200 pt wide).
  - The fill of a photo that did not load: both renderers paint #EEF0F3, the same as SITE_AUDIT_REPORT_COLORS.border; name it (for example SITE_AUDIT_REPORT_COLORS.missingPhoto) inside the layout's missing-photo op.
  - A length cap on siteAuditReportLayout's fileName: the fixture every-field-huge gives 330 characters, over the 255-byte file name limit of Android and iOS; Android falls back to SiteAudit.pdf (iOS's name when the layout gives none).
  Ask: siteAuditPdfPhotosNotice({ photos, notDrawn, unreadable }) moved into lib/canonical with that name, SITE_AUDIT_REPORT_PHOTO_MAX_PIXELS, the fill in the layout, and fileName capped at 255 UTF-8 bytes (the stem shortened, the .pdf kept).
Fixtures: a new audit in Europe/London and in Pacific/Auckland on 31 Mar (date at each organisation's day start); an edit that adds an item to a stale copy (stored items kept); a stored type text "Pre-start check" kept on save; each type; canEditSiteAudit for an admin, a manager, the creator by uid, the creator by app id, another operative; the notice for 1 of 1, 3 of 3, 2 of 5 and 2 unreadable of 5; every-field-huge's fileName under 255 bytes.
Unblocks: Android slice 4 (project audits), the type tiles in slice 1 and the notice in slice 2.

P132 — Variation record and save plan (Android slice 5)
(a) The document. iOS Models/VariationModels.swift VariationCodec.firestoreMap (L434–545): ids, labour / materials / custom / subcontractor lines, createdByName, isDeleted, statusHistory entries with at as Timestamp of the phone's time (L497, L529), evidence entries. Web lib/variations/variationCodec.ts variationToFirestore (L109), variationEditWriteFields (L181), variationLogEntry (L190), app code. Ask: variationFields({ input, stored, actor, timeZone, platform }) → { fields (whole on create, the next for variationWriteFields on edit), serverTimestampFields, timestampFields }, with the creator's name through P79 (a) personSignatureName and isDeleted false on create (the rules refuse a create without it, firestore.rules about L2437–2457). Run iOS's and web's builders side by side on the fixtures; any difference is an owner question.
(b) A status change. variationStatusWriteFields gives only status and voNumberLocked; iOS adds the history entry and submittedAt / closedAt in Swift (VariationModels.swift L198; FirebaseBackend+Variations.swift). Web lib/variations/variationStorage.ts setVariationStatus (L717). Ask: variationStatusChangeFields({ stored, status, actor, atMs }) → the whole VARIATION_STATUS_WRITE_GROUP (status, statusHistory with the new entry, voNumberLocked, submittedAt / closedAt).
(c) Which documents a save writes. iOS saveVariation (Core/FirebaseBackend+Variations.swift L230–328) writes three: settings/variations_{parentId} through variationLogWriteFields with updatedAt = Timestamp(date: Date()) (L359), settings/variationItem_{id}, and variations/{id} through variationWriteFields (L286–318), each in its own try, so one can fail while the others land. Web createVariation / updateVariation (variationStorage.ts L487, L569) and variationCopyWarning (L220). Ask: variationSavePlan({ variation, opened, storedCopies, actor, platform }) → { writes: [{ path, op, fields }], serverTimestampFields } for all three, the log's updatedAt as server time, and the words when a copy fails (web's variationCopyWarning moved into lib/canonical).
(d) Evidence. The entry (id, fileName, contentType, sizeBytes, storagePath, downloadURL, uploadedByUid, uploadedAt) is built in Swift; iOS tries organizations/{org}/healthSafety/{folderId}/variationEvidence/{object} then organizations/{org}/variations/{id}/{object} (FirebaseBackend+Variations.swift L1062–1066). Web uses organizations/{org}/healthSafety/{parentId}/variations/{object} (lib/firebase/storageUtils.ts L325). storage.rules accept all three (about L245–267). OWNER QUESTION Q104 (P132 d): which one folder should every app use for new evidence? Recommended: organizations/{org}/variations/{variationId}/, the variation's own folder (it is not H&S, and old files keep their stored paths). Ask: variationEvidenceStoragePath({ organizationId, variationId, parentId, uid, fileName, nowMs }) built with storedFileObjectName, and variationEvidenceEntry({ upload, actor, atMs }).
(e) New-number words: "Enter a VO number." (Core/VariationStore.swift L116); the duplicate text is already variationNumberTakenMessage. Ask: VARIATION_NUMBER_REQUIRED_MESSAGE and newVariationNumberChoice(typed, existing, excludingId) → { voNumber, error }.
(f) Status confirmation and captions: "Submit to client?", "This variation has gone to the client and its number will be locked.", "An admin, or a manager assigned to this job, …" and the editor footer "Saves as Open on {parent} and notifies every admin" (Views/Variations/VariationDetailView.swift, VariationEditorSheet.swift; web lib/variations/variationStatusChoice.ts). Ask: VARIATION_STATUS_CONFIRM_TEXT and variationEditorFooterText(parentName). Compare web's words; any difference is an owner question.
Fixtures: a new variation with one line of each kind; an edit on a stale copy (a renumber done elsewhere kept); Open → Submitted (history entry, voNumberLocked, submittedAt); Submitted → Closed; the three-write plan with the log's updatedAt listed as server time; an evidence path; "" and " VO-3 " as new numbers.
Unblocks: Android slice 5 (add and edit variations), with P133, P142, P28 item 50 and P80.

P133 — Site notices: words and recipients (Android slices 5, 6, 8)
Today the words are app code on both:
- "New variation added" / "New variation added to {parent}": iOS Core/NotificationService.swift notifyVariationAdded (L760–806; words L796–797); recipients worked out in Swift by looping receivesJobNotification over the roster (L779–790). Web variationRecipientIds (lib/variations/variationStorage.ts L442).
- "Variation numbers updated" / "Variation numbers updated on {name} by {actor}": iOS notifyVariationRenumbered (L812–852; words L845).
- "Toolbox talk issued" / "{by} issued {talk} on {place}.": iOS notifyToolboxTalkIssued (L896–945; words L941–942); web lib/healthSafety/toolboxTalkNotices.ts (L33–34, toolboxTalkIssuedNotices L44, toolboxTalkAddedNotices L57). Same words.
- "Toolbox Talk Reminder" / "{title} is still awaiting your signature.": iOS Views/ProjectHealthSafetyView.swift sendReminder (L332; words L373–374).
Ask: siteActivityNotice(kind, input) → { type, title, message, relatedId, dedupeKey, recipients } for kind variation_added, variation_renumbered, toolbox_talk_issued, toolbox_talk_added, hs_toolbox_reminder, in P63's shape; the row id from P55's notificationDocumentId(dedupeKey); recipients through receivesJobNotification / toolboxTalkRecipients (no app loops the roster itself); relatedId through notificationRelatedIdFor; names through P79 (a). The dedupe key carries no phone clock.
OWNER QUESTION Q99 (from the Android wave 7 plan; Android's recommendation, pending the owner): as for waves 4 and 6 (Q14, Q53), adding a variation, renumbering, issuing a toolbox talk and reminding people wait on Android until these words are in the rulebook. Keep it that way? Android's recommendation: yes.
Fixtures: one per kind with its words, relatedId and recipients; a job manager without the job notification toggle (left out); a reminder to two people; a parent with no job number.
Unblocks: Android slices 5 (new variation), 6 (renumber) and 8 (issue and remind).

P142 — Times the builders leave to the app (wave 7)
P90's and P114's convention, extended to the wave 7 builders:
- Moments the app passes today: each personal audit item's takenAtMs and the createdAtMs given to siteAuditPhotoObjectPath (iOS PersonalSiteAuditViews.swift about L432 and L473: the phone's clock, UTC).
- Top-level times: the personal audit createdAt (iOS adds server time after personalSiteAuditWriteFields, FirebaseBackend+PayeClaims.swift about L612), the project audit createdAt (P130 a), the variation log updatedAt (phone time today, FirebaseBackend+Variations.swift L359).
- Times inside lists, where server time cannot be used: statusHistory[].at (VariationModels.swift L198, L497), numberHistory[].at (changeVariationNumber, Core/FirebaseBackend+Variations.swift L586, now from the phone at L619), signatures[].signedAt (the arrayUnion row, ProjectHealthSafetyView.swift signTalk L237; FirebaseBackend.swift saveHealthSafetySignature L12797).
Ask: personalSiteAuditWriteFields, siteAuditFields (P130), variationFields / variationStatusChangeFields / variationSavePlan (P132), variationNumberChangeWriteFields and healthSafetySignatureWriteFields list their serverTimestampFields and timestampFields; in-list moments are taken as an ISO-8601 UTC (or ms) input named in the builder, as P90 decided for pay. No change to stored documents. Q97 (wave 5 Q30, answered: match the iPhone) stands.
Fixtures: one per builder listing every field and which are server time; a signature row with signedAt from the input.

P141 — Offline ids for wave 7 (all Android wave 7 slices)
List in OFFLINE_ACTIONS (lib/canonical/offlinePolicy.ts L28) as onlineOnly: personal_site_audits.save, variations.save, variations.status, variations.evidence, variations.renumber, health_safety.issue, health_safety.upload, health_safety.remind, jobs.pin. iOS keeps variations.renumber in its own unlisted list (Core/Offline/OfflinePolicy.swift UnlistedOfflineAction L79–89); the others it gates with isOnline in Swift. health_safety.sign_toolbox_talk stays allowedOffline as it is. site_audits.save is not asked here: it is P10 (queued offline, owner decision 10). offlineAvailability already answers onlineOnly for an unlisted id, so nothing changes for a user; the list just says so and all apps share the ids. No owner question: web runs online.
Fixtures: offlineAvailability of each new id.

REPORT BACK: PR link, new version, the exports added (P130 first), the existing exports reused, the owner's answers (Q102, Q103, Q104, Q99 and any new one), any web/iOS difference you stopped on, and the iOS hand-off file name.
```

---

## PART A2 — paste into the web chat (P134, P135, P136, P137, P138, P139, P140, P131)

```text
Task: one rulebook release with eight proposals from the Android chat's wave 7 (site) plan, in this order: P134, P135, P136, P137, P138, P139, P140, P131. It follows PART A1 (P130, P132, P133, P142, P141), which must be merged first: P134 uses P133's notices and P142's time convention. Each item is a rule that web works out today in app code (lib/healthSafety, lib/maps, lib/variations, lib/siteAudit) and iOS works out in Swift.

CONTEXT
- The Android app (project-planner-android) runs the packed rulebook through RulebookEngine, the twin of iOS CanonicalBusinessEngine.swift. It never writes a business rule in Kotlin. Until these ship, Android's Health & Safety manager tools, toolbox signing, the site map and the Excel headings stay read only or use the interim the owner approved (Q93: the workbook headings copied as plain text).
- Android and iOS are read only from here. Do not change either repo. Write the iOS hand-off with npm run rulebook:handoff as usual.
- Rulebook version bump (minor) with a changelog entry in docs/RULEBOOK.md.
- No Firebase rules, indexes, Cloud Functions or Firebase project settings change is asked (P134 (d) may show one copy is no longer needed: if so, STOP and write the owner the steps). Billing is not touched.

RULES FOR THIS JOB
- Keep behaviour identical to the iPhone today unless the owner answers otherwise. Where web already does the same thing differently, STOP and ask the owner (plain English, one question per difference, with your recommendation). The ones already found are written as "OWNER QUESTION" below. The Android wave 7 plan's Q96 and Q98 are pending the owner: ask them.
- Before adding a function, search lib/canonical for one that already does it; reuse it if so and say so. Known ones to reuse: healthSafetyDocumentIds, parseHealthSafetyDocument, mergeHealthSafetyRowCopies, healthSafetyIssueStatus, foldHealthSafetySignatures, healthSafetyDocumentWriteFields, healthSafetySignatureRemovalWrites, HEALTH_SAFETY_ARRAY_FIELDS, healthSafetySignatureWriteFields, healthSafetySignatureKey, HS_SIGNATURE_RECORDS_FIELD, HEALTH_SAFETY_SIGNED_OFFLINE_LABEL, toolboxTalkRecipients, toolboxTalkAddedRecipients, uploadAllowed, uploadKindForStoragePath, storedFileObjectName, siteMapPins, siteMapLeaveSummary, jobWorkStatus, deadlineDayText, overtimeTotalText, jobManagerDisplayName, canEditJob, jobWriteFields, JOB_PIN_WRITE_GROUP, variationExportRows, variationExportFileName, VARIATION_EXPORT_SUMMARY_COLUMNS, VARIATION_EXPORT_LINE_COLUMNS, VARIATION_EXPORT_COST_KEYS, variationDateText, siteAuditReportLayout (the pattern for P137), photoPrepareRefusal, UPLOAD_PHOTO_MAX_PIXELS, organizationTimeZone, writeMetadataFields. Also: P28 items 48, 49, 51 (healthSafetyHubStats, siteMapPlacement, the day-and-time text), PART A1's siteActivityNotice and P142's convention, P78 (stored file links), P92 (the photo resize rule), P111 (e) (companyMapCentre). Do not propose those a second time; use them.
- Plain JSON in and out. Days YYYY-MM-DD, moments ISO-8601 UTC or epoch ms, the organisation's IANA zone (never the device's). No Intl / toLocale text: use englishText.ts. Write answers list serverTimestampFields and timestampFields (P62).
- Own branch, independent review, build:canonical, manifest updated, contract fixtures in cross-platform-contract.json, tests in canonical.test.ts. Copy the 4-factor table below into the PR body. Do not merge without the owner.

| | What changes | Files |
|---|---|---|
| Web | New exports below; web's H&S, site map, workbook and audit photo code switched to them | lib/canonical, lib/healthSafety, lib/maps, lib/variations, lib/siteAudit |
| iOS | Nothing in this PR (hand-off file for the iOS chat) | — |
| Android | Nothing in this PR (synced later in "Sync rulebook <VERSION>") | — |
| Shared rule | P134–P140, P131 | lib/canonical, docs/RULEBOOK.md |

ITEMS

P134 — Health & Safety rows, file path and save targets (Android slice 8)
(a) Row builders. iOS builds every row in Swift: the row maps (FirebaseBackend.swift hsTalkMap and the others, L12459–12538), issueTalk (Views/ProjectHealthSafetyView.swift L114–158: ids UUID(), issuedAt the phone's time, a pending signature row per recipient), addUploadedTalk (L160, id "TBT-UP-{8 chars}" L196), addRams (L485, auto-issued to the live recipients), issueRams (L543), addOtherDoc (L594), removeIssue (L394), addRecipients (L425). Web lib/healthSafety/serializeHealthSafety.ts (serializeTalk L17, serializeIssue L39, serializeSignature L54, serializeRams L68, serializeOtherDoc L81). Ask: healthSafetyIssueRows({ talk, recipients, weekKey, actor, atMs }) → { issue, pendingSignatures }, healthSafetyUploadedTalkRow, healthSafetyRamsRow, healthSafetyOtherDocumentRow, each with its id rule; weekCommencing as the organisation's week-start day (YYYY-MM-DD), never the phone's. Rows go through healthSafetyDocumentWriteFields as today.
(b) The file path. iOS FirebaseBackend.swift uploadHealthSafetyFile (L3156): the category lower-cased with spaces and slashes turned into "_" (L3166–3171), then organizations/{org}/healthSafety/{projectUUID}/{category}/{object} (L3181). Web lib/firebase/storageUtils.ts healthSafetyFilePath (L328–336). Ask: healthSafetyStoragePath({ organizationId, jobId, category, uid, fileName, nowMs }) built with storedFileObjectName, with the category rule inside.
(c) "Add RAMS" auto-issue (ProjectHealthSafetyView.swift L485–540): who it is issued to and when. Ask it as part of healthSafetyRamsRow's answer.
(d) Which documents a save writes. iOS writes only settings/healthSafety_{…} (FirebaseBackend.swift about L12392–12401); web also writes projects/{id}/healthSafety/data (lib/healthSafety/healthSafetyPaths.ts L1–13). OWNER QUESTION Q98 (from the Android wave 7 plan; Android's recommendation, pending the owner): should every app save only the rulebook's settings copy, and is web's second copy still needed by anything? Android's recommendation: only the settings copy; web says whether the nested copy can stop. Ask: healthSafetySaveTargets(jobId) by the answer.
(e) The download-link failure words: "The file uploaded but its link could not be created. Check your connection and try again." (FirebaseBackend.swift L3252). Ask: HEALTH_SAFETY_LINK_FAILED_MESSAGE.
Fixtures: an issue to two people (two pending rows, weekCommencing a Monday in Europe/London and the organisation's week start); an uploaded talk id; a RAMS auto-issued to the live recipients; the path for category "Method Statements / RAMS".

P135 — Who may be issued a toolbox talk, and the "Live" set (Android slice 8)
- Eligible: iOS ProjectHealthSafetyView.swift isEligibleRecipient (L2052–2054: operative mode, manager, admin access, admin role or Super Admin; active, L2026–2037). Web lib/healthSafety/hsPeople.ts isHsRecipient (L15–25: active, not pending, not a ghost; operative mode, operatives or manager flag, or role operative / manager; admins only through those flags). OWNER QUESTION Q105 (P135): should admins and the Super Admin always be in the recipient list (iPhone), and should pending people and ghosts be left out (website)? Recommended: both: admins and the Super Admin included, pending people and ghosts left out (they cannot sign in to sign).
- Live: manager site bookings plus labour bookings on the job that occupy the day, matched to accounts by email (iOS L894–915). Web lib/healthSafety/hsTracking.ts.
- Trade filters: "All", "Live" then the trades (iOS L2026–2032; web recipientTradeFilters L64).
Ask: healthSafetyRecipients({ users, viewer }), healthSafetyLiveRecipients({ users, labourBookings, managerBookings, jobId, dayKey }), healthSafetyRecipientFilters(users).
Fixtures: an inactive operative; a ghost; a pending invite; an admin; a person booked on the job today under an upper-case email; a person booked on another job.

P136 — The toolbox talk library as data (Android slice 8)
The bundled talks are app code on both: iOS Core/ToolboxTalkLibrary.swift (bundledTalks); web lib/healthSafety/toolboxTalkSeed.json and toolboxLibrary.ts. The platform library documents are read in order by iOS FirebaseBackend.swift loadPlatformToolboxLibrary (L12687). Category order and search: web hsTalks.ts (about L4, L64, L103). P28 item 48 already asks for the bundled titles as data; this adds the bodies, the platform order and search.
When a job's talk list is empty, iOS writes the whole bundled library into the job's document on open (ProjectHealthSafetyView.swift L58–66). OWNER QUESTION Q96 (from the Android wave 7 plan; Android's recommendation, pending the owner): should every app keep writing the library into a job when it is opened, or should the library live in the rulebook as data, with only issued and uploaded talks stored? Android's recommendation: the rulebook holds the library, and nothing is written just by opening a page.
Ask: TOOLBOX_TALK_LIBRARY (the bundled talks), toolboxTalkLibrary({ stored, platform }) → the merged list in order, TOOLBOX_TALK_CATEGORY_ORDER, toolboxTalkSearch(talks, text).
Fixtures: an empty job (the library shown, nothing written by Q96's answer); a job with one uploaded talk; a search "ladder".

P137 — H&S PDFs as rulebook layouts (Android slices 7, 8)
iOS draws three PDFs in Swift: the blank talk template (Views/ProjectHealthSafetyView.swift HSTalkPDFBuilder L3591), the signed talk (HSSignedTalkPDFBuilder L3865) and the custom signed sheet (HSHealthSafetyDocuments.swift about L392). Web lib/healthSafety/toolboxTalkPdf.ts. Ask: toolboxTalkPdfLayout(input) and toolboxTalkSignedPdfLayout(input) in siteAuditReportLayout's shape (pages of ops, fileName, a fixture for apps), so every app draws the same pages and none wraps text itself.
Fixtures: a talk with a long body (two pages); a signed talk with 12 signatures; the custom sheet.

P138 — Offline signatures and sign words (Android slice 7)
(a) The overlay. iOS Core/PendingToolboxSignatureStore.swift PendingToolboxSignatureRules.overlay (L48–89): a queued signature counts as confirmed, still pending, or lost. Ask: pendingToolboxSignatureOverlay({ pending, loaded, nowMs }) → rows with state.
(b) Words: "Connect to the internet to sign. Your signature was not saved." (ProjectHealthSafetyView.swift L282) and "A signature you made while offline did not reach the server. Please sign again." (L96). Ask: TOOLBOX_SIGN_OFFLINE_REFUSED_MESSAGE, TOOLBOX_SIGNATURE_LOST_MESSAGE.
(c) The overdue rule: week start + 7 days in the organisation's calendar (isIssueOverdue, L1380–1387), only if P28 item 48's healthSafetyHubStats does not already answer it. Ask: healthSafetyIssueOverdue(issue, nowMs, timeZone).
Fixtures: a pending signature confirmed by the loaded copy; one lost (not loaded after the server answered); overdue on the eighth day in Europe/London.

P139 — Site map: start region, day summary, card words (Android slice 9)
(a) Start region. iOS Views/OrgSitesMapView.swift initialRegion (L565–600): the organisation's default pin with a 10-mile radius, then the office address, then the country's capital (CountryCapitalDirectory, L594), then London. Web lib/maps/siteMapView.ts officeCentreFromOrganization (L21), OFFICE_VIEW_RADIUS_MILES 10 (L13), radiusBounds (L33). Use P111 (e)'s companyMapCentre answer. Ask: siteMapStartRegion({ organization, geocodedOffice, countryCode }) → { latitude, longitude, radiusMiles }.
(b) The day summary. iOS SiteMapJobDaySummary.make (L899–963: people, hours summed in Swift, the overtime text, on leave). Web siteMapJobSummary (siteMapView.ts L63). Ask: siteMapJobDaySummary({ job, bookings, results, leave, dayKey, timeZone }) → { peopleOnSite, hoursText, overtimeText, onLeaveNames }, using overtimeTotalText and siteMapLeaveSummary.
(c) The card and sheet words: "Tap a pin to view job info" (L52), "No bookings for this day." (L185), "Ask an admin to set the pin" (L530), "That pin could not be used. Try again." (L543), "Jobs without an address" (L469) and its footer. Ask: SITE_MAP_TEXT.
Fixtures: an organisation with a pin, one with only an office address, one in AE with neither (the capital), one with nothing (London); a day with two people and overtime; a day with no bookings.

P140 — Variations workbook words (Android slice 3)
iOS Core/VariationWorkbookBuilder.swift: "Variations", "Company", "Job", "Generated … by …" (L102–108), "Totals ({n})" (L124), "Line items" (L158). Web lib/variations/variationWorkbook.ts buildVariationWorkbook (L139; the same words L144–147, L159, L182). They agree. Ask: VARIATION_WORKBOOK_TEXT and variationWorkbookHeader({ companyName, jobNumber, jobName, generatedText, generatedBy }) next to variationExportRows. The generated day-and-time text is P28 item 51; do not repeat it. No owner question.
Fixtures: a header with and without a job number; Totals (0) and (3).

P131 — Site audit photo preparation (Android slice 4)
iOS Core/SiteAuditMediaProcessor.swift: upload 1280 px, display 1200, PDF 720 (L14–18); JPEG quality 0.82 for the copy kept on the phone (SiteAuditDraftSupport.swift L117, SiteAuditOfflineStore.swift L235) and 0.72 at upload (FirebaseBackend.swift about L3285). The date stamp "dd MMM yyyy HH:mm:ss", white bold on a 25 % black box (addTimestampWatermark L62–72), formatted in the PHONE's zone (no zone set on the formatter); project audits only (personal audits are not stamped, PersonalSiteAuditViews.swift L418–434). Web lib/siteAudit/prepareAuditPhoto.ts (auditPhotoStampLayout L5, prepareAuditPhoto L28).
Ask: (a) siteAuditPhotoStampText(takenAtMs, timeZone) in the organisation's zone; (b) SITE_AUDIT_PHOTO_SIZES { upload, display, pdf } and qualities as data, inside P92's single image rule; (c) for every photo upload that strips location (personal audits, claims, documents): whether HEIC / HEIF, which an app cannot rewrite, should be refused by the rulebook (for example a reason in photoPrepareRefusal or uploadAllowed). OWNER QUESTION Q106 (P131 c): refuse HEIC / HEIF photos where the app cannot remove their location, or keep accepting them? Recommended: refuse with a clear sentence ("This photo type can't be checked for its location. Choose a JPEG or PNG, or take a new photo.") on the pages where photos go to other people; the system photo picker usually converts them anyway.
Fixtures: the stamp at 23:30 UTC on 31 Dec in Europe/London and Pacific/Auckland; a HEIC refused or allowed by the answer.

REPORT BACK: PR link, new version, the exports added (P134 first), the existing exports reused, the owner's answers (Q96, Q98, Q105, Q106 and any new one), any web/iOS difference you stopped on, and the iOS hand-off file name.
```

---

## PART A3 — paste into the web chat (P116, P117, P97, P118, P122, P126, P127)

```text
Task: one rulebook release with seven small proposals from the Android chat (waves 5 and 6, found while building), in this order: P116, P117, P97, P118, P122, P126, P127. Each is a word, an id or a small rule that iOS keeps in Swift (or Android had to keep as its own text) because the rulebook has no export. It follows PART A2; it does not depend on it, so it may run first if the owner prefers.

CONTEXT
- The Android app runs the packed rulebook through RulebookEngine, the twin of iOS CanonicalBusinessEngine.swift. Until these ship, Android shows these words as its own strings (known issues #72, #73, #74, #75, #76, #71) or leaves the feature out.
- Android and iOS are read only from here. Do not change either repo. Write the iOS hand-off with npm run rulebook:handoff as usual.
- Rulebook version bump (minor) with a changelog entry in docs/RULEBOOK.md.
- No Firebase rules, indexes, Cloud Functions or Firebase project settings change. Billing is not touched.

RULES FOR THIS JOB
- Keep behaviour identical to the iPhone today unless the owner answers otherwise. Where web differs, STOP and ask the owner (plain English, one question per difference, with your recommendation).
- Reuse before adding. Known ones: paymentRunModeChange (already in lib/canonical/organizationSettings.ts L1275, not packed), validateInvoicingSettings, parseTimesheetSubmissionList, DEFAULT_PAYMENT_RUN_DATE_RANGES, dataParityLogEntry, dataParitySummary, overtimeReportRows, overtimeText, payeOvertimeLines, overtimeChoiceView, canEditOwnBookingOvertime, ORG_COMPLIANCE_ZIP_MAX_DOCUMENTS, orgComplianceZipEntryNames, orgComplianceZipFileName, ORG_COMPLIANCE_ZIP_MAX_BYTES, subcontractorDocumentStoragePath, subcontractorDocumentAddWriteFields, SUBCONTRACTOR_DOCUMENT_LINK_CONFIRM_MS (if packed), uploadAllowed, uploadRefusalMessage, UploadRefusalReason, uploadFileExtension, detectUploadContentType, normalizeUploadContentType, storedFileObjectName, OFFLINE_ACTIONS, offlineAvailability.
- Plain JSON in and out; no Intl / toLocale text (englishText.ts).
- Own branch, independent review, build:canonical, manifest updated, contract fixtures in cross-platform-contract.json, tests in canonical.test.ts. Copy the 4-factor table below into the PR body. Do not merge without the owner.

| | What changes | Files |
|---|---|---|
| Web | New exports below; web's payment runs, data check, overtime, compliance zip and upload code switched to them | lib/canonical, components/settings, lib/compliance, lib/subcontractors, lib/security |
| iOS | Nothing in this PR (hand-off file for the iOS chat) | — |
| Android | Nothing in this PR (synced later in "Sync rulebook <VERSION>") | — |
| Shared rule | P116, P117, P97, P118, P122, P126, P127 | lib/canonical, docs/RULEBOOK.md |

ITEMS

P116 — Payment-run mode change (Android wave 6 slice 1, known issue #73 (8))
iOS pairs the run mode and the pay-date mode in Swift: date ranges ↔ specific dates, recurring timeframe ↔ recurring date (Views/OrganisationInvoicingSettingsView.swift onChange L236–245, the pay-date picker L506–511); a change to date ranges adds two default ranges (ensureTwoDateRanges L538) and rebuilds the timesheet deadline rows (adoptTimesheetRowsFromScript L685, through parseTimesheetSubmissionList). Web: paymentRunModeChange in lib/canonical/organizationSettings.ts (L1275–1292) pairs the modes and keeps two ranges, but it is not in the packed bundle and does not rebuild timesheetSubmission; web's setup page has its own copy that always resets the ranges to the defaults (components/setup/PaymentRunsSetupSection.tsx L42–55). validateInvoicingSettings (L1344) accepts an unpaired result (recurring runs with specific_dates and empty deadline weekdays), data iOS can never write.
Ask: pack paymentRunModeChange(settings, nextRunMode) → the whole next settings (paired pay-date mode, two ranges, the rebuilt timesheetSubmission rows), and make validateInvoicingSettings refuse an unpaired pair. OWNER QUESTION Q107 (P116): when switching to date ranges, keep ranges already stored (iPhone and web settings page) or reset them to the defaults (web setup page)? Recommended: keep them, as the iPhone.
Fixtures: date ranges → recurring (recurring_date, deadline rows rebuilt); recurring → date ranges with none stored (two defaults) and with two stored (kept); an unpaired pair refused.
Unblocks: Android Payment runs mode switch (read only today).

P117 — Data check summary when nothing was compared (Android wave 6 slice 2, known issue #74)
lib/canonical/dataParity.ts dataParitySummary (L335) says "Data check: all lists match (checked {time})" whenever the entry has no mismatches (about L344–345), even when entry.checked is empty because every list was skipped (dataParityLogEntry L276 keeps checked and skipped). iOS shows the rulebook's text as it is (Views/DataParityPanel.swift L42; wrapper Core/Rulebook+DataParity.swift L146, L167), so there is no Swift copy to replace.
Ask: dataParitySummary answers a separate title (and tone) when checked is empty, for example "Data check: no lists could be compared this time (checked 14:05)" with the skipped reasons as lines. OWNER QUESTION Q108 (P117 wording): when the data check could not compare any list, what should it say? Recommended: "Data check: no lists could be compared this time (checked 14:05)", with the reasons listed under it.
Fixtures: an entry with checked [] and two skipped; checked [users] and no mismatches (unchanged words).

P97 — Overtime words and display rules still in Swift (Android wave 5 slice 3, known issue #72)
iOS Views/Overtime/OvertimeViews.swift writes in Swift: the action messages "Nothing on this booking is outside the working day." (L1189), "Sent for approval." (L1301), "Report saved. Send it to payroll yourself." (L1352); the line labels "{label} (not sent)" (L868), " (asked {start}–{end})" (L911), " · day {window}" (L913), "Withdraw request ({range})" (L768), "Overtime request · {range}" (L464, L994), "Waiting for their line manager or an admin." (L1057); the decider's request-line sentence describe(line) (L1077); the saved report tile "{hours} overtime"; and the display logic: which line is locked, gone, struck or "not sent" (lineCard L828), the booking reference given to canEditOwnBookingOvertime (editMode L1104), and which requests are pending on the page (pending requests whose range overlaps). Core/OvertimeReportPDFLayout.swift writes the PDF captions "Project Planner" (L234), "COMPANY", "NAME", "GENERATED", "PERIOD" (L255–258) and "Page {n} of {m}" (pageLabel L99). Web has the same in its overtime pages (app code).
Ask: overtimeLineView(line, look, pendingSend), overtimeEditModeInput(line), overtimePendingRequests(requests, lines, range), overtimeLineDetail(line), overtimeRequestLineText(line, booking), overtimeActionMessage(kind), and the captions and page label inside overtimeReportRows. Compare web's words; any difference is an owner question.
Fixtures: a line not sent; a cancelled booking's line (no edit call); a request overlapping the page by one day; a two-page report's page labels.

P118 — Compliance zip offline id and words (Android wave 6 slice 3, known issue #75 (5))
List compliance.zip as onlineOnly in OFFLINE_ACTIONS. The words are app code: the tick line "Tick documents to download them as a zip or share them with a 7-day link." / "{n} selected" (iOS Views/InsuranceAccreditationsView.swift L235); "Choose at least one document.", "Choose up to {max} documents." and "{title} could not be downloaded." (Core/FirebaseBackend+OrgCompliance.swift L177, L179, L194); web lib/compliance/complianceShareClient.ts L68 ("Choose up to …"), L76 ("{title} could not be opened."), L78 ("… could not be downloaded."). Android drops the tick line's share-link half until P110.
Ask: orgComplianceZipSelection({ selected, maxDocuments, shareLinksOn }) → { tickLine, refusal } and ORG_COMPLIANCE_ZIP_TEXT for the per-file failures (could not be opened, could not be downloaded).
Fixtures: 0, 1 and max+1 selected; share links on and off.

P122 — Sub contractor document words (Android wave 6 slice 4a, known issue #76 (2), (3))
iOS Views/SubcontractorDocumentsSection.swift: "Upload", "View", "Edit expiry" (L132, L287), "Remove", "Not uploaded — " (L179), "The date applies to all {n} files. Change one later with Edit expiry." (L349), "Upload document" / "Upload {n} documents" (L353). Core/FirebaseBackend+SubcontractorDocuments.swift: "This document could not be saved. Try again." (L172), the 20-second link wait subcontractorDocumentLinkConfirmSeconds (L176, web SUBCONTRACTOR_DOCUMENT_LINK_CONFIRM_MS) with "The file uploaded, but the server has not confirmed it on this sub contractor yet. Check your connection — it will appear here once it arrives. If it does not, upload it again." (L179–180), "This document was removed on another device." (L265). Android also needs "Expiry date", "OK", "Cancel", "Save" and "Actions for {name}" (its own today).
Ask: SUBCONTRACTOR_DOCUMENT_TEXT (every word above), subcontractorDocumentUploadTitle(count), subcontractorDocumentNotUploadedText(names), and SUBCONTRACTOR_DOCUMENT_LINK_CONFIRM_MS packed. Compare web's words (lib/subcontractors/subcontractorDocumentsWrites.ts and its component); any difference is an owner question.
Fixtures: 1 and 3 files; two failures.

P126 — Refusing a photo whose location could not be removed (Android wave 5 slice 2 follow-up; known issues #71, #75, #76)
Android does not redraw photos (P92 interim): it removes the location tags from its copy and refuses a JPEG, PNG or WebP whose location it could not remove. The refusal is an upload decision with Android-only words today: "This photo's location could not be removed, so it was not added. Try another photo." (claims and compliance) and "…, so it was not uploaded. Try another photo." (sub contractor documents). iOS (Core/StorageUploadPolicy.swift redrawnPhoto) and web (lib/security/stripPhotoLocation.ts prepareClientUpload L115) redraw every photo, so they never meet it; no iOS line is replaced.
Ask: a reason 'location_not_removed' in UploadRefusalReason (lib/canonical/uploadPolicy.ts L290–296) with its sentence from uploadRefusalMessage(kind, 'location_not_removed'). OWNER QUESTION Q109 (P126 wording): one sentence for every kind of upload when a photo's location could not be removed? Recommended: yes, "This photo's location could not be removed, so it was not added. Try another photo."
Fixtures: uploadRefusalMessage for paye_claim_evidence, org_compliance and subcontractor_document with the new reason.

P127 — Upload file extension from a content type (NEW; Android known issue #76 (9))
Android names a stored object's extension from the picked file's name (uploadFileExtension, uploadPolicy.ts L138), so a file the picker gives no name is stored as {uid}_{ms} with no extension (claims #71 (4), sub contractor documents #76 (9)). iOS names it from the detected type: Core/StorageUploadPolicy.swift prepareFileData picks "pdf" for application/pdf and "jpg" / "png" for a redrawn photo (L299–313, OutputBytes L387–425). Web names a photo from its redrawn type (lib/security/stripPhotoLocation.ts uploadedPhotoName L21–26, L106). The rulebook already maps extension → type (EXTENSION_TYPES, uploadPolicy.ts L147, not exported) but not type → extension.
Ask: uploadExtensionForContentType(contentType, kind?) → string ('' when unknown), the reverse of EXTENSION_TYPES with one canonical extension per type (image/jpeg → jpg, image/png → png, image/webp → webp, image/heic → heic, image/heif → heif, application/pdf → pdf, text/csv → csv), using normalizeUploadContentType first. Apps call it with the type uploadAllowed / detectUploadContentType read when the name has no extension. No owner question.
Fixtures: each type above; "IMAGE/JPEG; charset=binary"; an unknown type ('').
Unblocks: Android stores nameless picks with the right extension, as the iPhone.

REPORT BACK: PR link, new version, the exports added (P116 first), the existing exports reused, the owner's answers (Q107, Q108, Q109 and any new one), any web/iOS difference you stopped on, and the iOS hand-off file name.
```

---

## PART B — paste into the iOS chat

```text
Task: once web ships the releases for Android proposals P130–P142 (PART A1: P130, P132, P133, P142, P141; PART A2: P134–P140, P131) and the older items (PART A3: P116, P117, P97, P118, P122, P126, P127), switch the iPhone's Swift copies to the new exports. Own branch and PR per release, this repo's normal process, independent review, no merge without the owner.

Rules: nothing the user sees changes unless named below or answered by the owner in web's release (read web docs/ios-handoff/LATEST.md for <VERSION> and the owner's answers to Q96, Q98, Q99 and Q102–Q109, all asked in web's chat). If the engine has no answer, show "Couldn't load the rules — try again" or hide the item; never fall back to the old Swift. No Firebase setting, rules or Cloud Function change.

STEPS

1. Sync in its own "Sync rulebook <VERSION>" PR (scripts/sync-rulebook-from-web.sh); rulebook-guard must pass.
2. Add a CanonicalBusinessEngine wrapper for each new export. Run old and new side by side on every new contract fixture and list each difference; stop on any the hand-off does not name.
3. Switch and delete the Swift copy. After A1:
   - P130: FirebaseBackend.siteAuditPayload (L10808–10840) → siteAuditFields (date at the organisation's day start); SiteAuditType and storedTypeText (Views/SiteAuditView.swift L8–13, L68–71) → SITE_AUDIT_TYPES and siteAuditStoredType; canEditSiteAudit (L222–231) and UserStore.canManageSiteAuditOperativeVisibility (L2236–2240) → the new gates; the "Not sent" words; PersonalSiteAuditViews.swift L472, L483 and FirebaseBackend+PayeClaims.swift L611 → the progress and refusal words; SiteAuditPDFBuilder.photosNotDrawnNotice (L199–209) → siteAuditPdfPhotosNotice; SiteAuditMediaProcessor.pdfMaxPixelDimension (L18) → SITE_AUDIT_REPORT_PHOTO_MAX_PIXELS.
   - P132: VariationCodec.firestoreMap (Models/VariationModels.swift L434–545) → variationFields; the status history entry (L198) → variationStatusChangeFields; saveVariation (Core/FirebaseBackend+Variations.swift L230–328) writes variationSavePlan's three writes, the log's updatedAt (L359) as server time; the evidence paths (L1062–1066) → variationEvidenceStoragePath (P132 d); VariationStore.newVariationNumberChoice (L114–121) → the new export; the status captions and editor footer from the new text.
   - P133: NotificationService notifyVariationAdded (L760–806, the roster loop L779–790), notifyVariationRenumbered (L812–852), notifyToolboxTalkIssued (L896–945) and ProjectHealthSafetyView.sendReminder (L332, words L373–374) take words, relatedId, dedupeKey and recipients from siteActivityNotice; row ids from notificationDocumentId.
   - P142: the builders' serverTimestampFields replace the Swift server-time additions; in-list moments are passed as the builders name them.
   - P141: variations.renumber leaves UnlistedOfflineAction (Core/Offline/OfflinePolicy.swift L79–89); the isOnline checks on the other wave 7 actions use offlineAvailability with the new ids.
   After A2:
   - P134: the H&S row maps (FirebaseBackend.swift L12459–12538), issueTalk (ProjectHealthSafetyView.swift L114–158), addUploadedTalk (L160), addRams (L485), issueRams (L543), addOtherDoc (L594) → the row builders; uploadHealthSafetyFile's path (FirebaseBackend.swift L3166–3181) → healthSafetyStoragePath; the save targets by Q98; the link words (L3252).
   - P135: isEligibleRecipient (L2052–2054), the Live set (L894–915) and the filters (L2026–2032) → the new exports (Q105 answer).
   - P136: ToolboxTalkLibrary.bundledTalks and the write-on-open (ProjectHealthSafetyView.swift L58–66) follow Q96; loadPlatformToolboxLibrary (FirebaseBackend.swift L12687) merges through toolboxTalkLibrary.
   - P137: HSTalkPDFBuilder (L3591), HSSignedTalkPDFBuilder (L3865) and the custom sheet draw the rulebook's layouts.
   - P138: PendingToolboxSignatureRules.overlay (Core/PendingToolboxSignatureStore.swift L48–89) → pendingToolboxSignatureOverlay; the words (ProjectHealthSafetyView.swift L282, L96); isIssueOverdue (L1380–1387) → healthSafetyIssueOverdue.
   - P139: OrgSitesMapView.initialRegion (L565–600) → siteMapStartRegion; SiteMapJobDaySummary.make (L899–963) → siteMapJobDaySummary; the card words (L52, L185, L469, L530, L543) → SITE_MAP_TEXT.
   - P140: VariationWorkbookBuilder.swift L102–108, L124, L158 → VARIATION_WORKBOOK_TEXT / variationWorkbookHeader.
   - P131: SiteAuditMediaProcessor sizes (L14–18) and the stamp (L62–72) → SITE_AUDIT_PHOTO_SIZES and siteAuditPhotoStampText in the organisation's zone; HEIC handling by the Q106 answer.
   After A3:
   - P116: OrganisationInvoicingSettingsView onChange (L236–245), ensureTwoDateRanges (L538) and adoptTimesheetRowsFromScript (L685) → paymentRunModeChange.
   - P117: nothing to delete; DataParityPanel shows the new title.
   - P97: OvertimeViews.swift L464, L768, L828, L868, L911–913, L994, L1057, L1077, L1104, L1189, L1301, L1352 and OvertimeReportPDFLayout.swift L99, L234, L255–258 → the new overtime exports.
   - P118: InsuranceAccreditationsView.swift L235 and FirebaseBackend+OrgCompliance.swift L177, L179, L194 → orgComplianceZipSelection / ORG_COMPLIANCE_ZIP_TEXT; compliance.zip through offlineAvailability.
   - P122: SubcontractorDocumentsSection.swift L132, L179, L287, L349, L353 and FirebaseBackend+SubcontractorDocuments.swift L172, L176–180, L265 → SUBCONTRACTOR_DOCUMENT_TEXT and the packed confirm time.
   - P126, P127: nothing to delete (the iPhone redraws photos); use uploadExtensionForContentType in StorageUploadPolicy.prepareFileData (L299–313) if it gives the same answers, and list any difference.
4. Prove it: build and tests green; contract fixtures pass; screenshots before / after of a project site audit saved (its date in the organisation's zone), a variation submitted (history entry), the variation tracker renumbered (notice), a toolbox talk issued and signed offline, the site map on an organisation with no pin, and the Payment runs mode switch.

REPORT BACK: PR links, the side-by-side differences, screenshots.
```

---

## Summary

| Proposal | One line | Part | Android slice it unblocks |
|---|---|---|---|
| P28 | Items 46–51, already asked (`MORNING_PROMPT_P20_P35.md` L134–140): who sees which audit, chips, H&S hub stats, site map placement, variations old id, day-and-time text | before A1 | 2 (operatives), 4, 6, 7, 9 |
| P130 | Site audit document (`siteAuditFields`), `SITE_AUDIT_TYPES`, edit and visibility gates, "Not sent" and progress words, PDF notice, photo cap, fill, file name cap | A1, B | 4; tiles in 1; notice in 2 (#77) |
| P132 | Variation document (`variationFields`), status change, three-write save plan, evidence path and entry, number and status words | A1, B | 5 |
| P133 | Site notices (`siteActivityNotice`): variation added, renumbered, talk issued, reminder | A1, B | 5, 6, 8 (Q99) |
| P142 | `serverTimestampFields` / in-list moments for the wave 7 builders | A1, B | 1, 4, 5, 6, 7 |
| P141 | Nine wave 7 ids in `OFFLINE_ACTIONS` | A1, B | all wave 7 slices |
| P134 | H&S row builders, `healthSafetyStoragePath`, save targets (Q98), link words | A2, B | 8 |
| P135 | Toolbox talk recipients, Live set, filters | A2, B | 8 |
| P136 | Toolbox library as data (Q96) | A2, B | 8 |
| P137 | H&S PDFs as rulebook layouts | A2, B | 7, 8 |
| P138 | Offline signature overlay, sign words, overdue | A2, B | 7 |
| P139 | Site map start region, day summary, card words | A2, B | 9 |
| P140 | Variations workbook words (`VARIATION_WORKBOOK_TEXT`) | A2, B | 3 (closes the Q93 interim) |
| P131 | Site audit photo sizes, stamp in the organisation's zone, HEIC answer | A2, B | 4; HEIC for 1 |
| P116 | `paymentRunModeChange` packed and finished; unpaired pair refused | A3, B | wave 6 slice 1 (#73) |
| P117 | `dataParitySummary` when nothing was compared | A3, B | wave 6 slice 2 (#74) |
| P97 | Overtime words, line display and PDF captions | A3, B | wave 5 slice 3 (#72) |
| P118 | `compliance.zip` id and zip words (`orgComplianceZipSelection`) | A3, B | wave 6 slice 3 (#75) |
| P122 | Sub contractor document words and link wait (`SUBCONTRACTOR_DOCUMENT_TEXT`) | A3, B | wave 6 slice 4a (#76) |
| P126 | `location_not_removed` upload refusal and its sentence | A3 | #71, #75, #76 |
| P127 | `uploadExtensionForContentType` (new) | A3, B | #71 (4), #76 (9) |
