# Web prompt: P470–P473, issuing and following up toolbox talks (21 Dec 2026)

Written 21 Dec 2026 from the Android chat, against Android `main` (rulebook mirror 1.133.0) and web `main` `993b6ac` (rulebook 1.133.0).

Known issues #371 and #372 (in the H&S PRs) point to this file as `WEB_PROMPT_P470_P472.md`; P473 was added afterwards, so the file is named `WEB_PROMPT_P470_P473.md`.

**Why:** on the iPhone a manager or admin can issue a toolbox talk from the library, send it to more operatives, remind
the ones who have not signed, open the signed PDF and upload RAMS / other documents. Android can sign, track and remove
talks (rulebook `toolboxTalkRecipients`, `healthSafetySignatureWriteFields`, `healthSafetyDocumentWriteFields`,
`healthSafetySignatureRemovalWrites`), but it cannot issue one: [Certain] the rulebook manifest has no export for the
talk library, the issue row, who may receive a talk, the issued / reminder notice words, the signed PDF or the H&S
storage paths. Web keeps all of these in app code (`lib/healthSafety/*`), outside `lib/canonical`, and iOS writes its
own copy in Swift. Android may not write a third copy, so these buttons are missing (known issues #371, #372, #374).

## For you

1. Open a **web** chat in `project-planner-web` and paste the block below.
2. Merge it when its checks are green and its review is done.
3. In the Android chat, type `rulebook <VERSION> merged`; Android syncs it and adds Issue, Library, Send to more,
   Remind and the signed PDF.

```text
Task: P470–P473 — move toolbox talk issuing into lib/canonical, so iOS and Android stop keeping their own copies.

CONTEXT
- Android runs the packed rulebook through RulebookEngine (twin of iOS CanonicalBusinessEngine.swift); it may not decide
  business rules in Kotlin. Android and iOS are read only from here; write the iOS hand-off with npm run rulebook:handoff.
- Bump the rulebook's minor version, changelog in docs/RULEBOOK.md, own branch, independent review, build:canonical,
  manifest, contract fixtures, tests in canonical.test.ts.
- Today the logic sits in lib/healthSafety/ (toolboxLibrary.ts, toolboxTalkSeed.json, hsTalks.ts, hsPeople.ts,
  hsTracking.ts, serializeHealthSafety.ts, toolboxTalkNotices.ts, toolboxTalkPdf.ts, healthSafetyPaths.ts) and in
  lib/stores/healthSafetyStore.ts. Move the pure parts into lib/canonical and have web import them from there.

ASK
P470 — issuing.
(a) Library reader: the bundled talks (toolboxTalkSeed.json, bundledToolboxTalks), mergeToolboxTalkLibraries /
    overlayToolboxLibraries, canonicalTalkCategory, TALK_CATEGORY_ORDER, groupTalksByCategory, filterToolboxTalks,
    talkTradeFilters and findTalkForIssue, as one reader that turns stored library + project talks into rows.
    Replaces iOS Core/ToolboxTalkLibrary.swift.
(b) Recipients rule: isHsRecipient / filterHsRecipients / recipientsWithIssuer, plus the "live on this job" list (people
    with a booking or manager site booking on the job), as one export giving eligible and live user ids. Say which of
    web's isHsRecipient and iOS's HSIssueTalkSheet.isEligibleRecipient (operativeMode, manager, adminAccess, admin role,
    superAdmin) is right; they differ on admins. Replaces iOS ProjectHealthSafetyView.swift isEligibleRecipient and
    liveRecipientUserIds.
(c) Issue write builder: given the stored H&S document, talk, recipient ids, issuer, issue time (ISO-8601 UTC) and an
    optional publishAt, return the new issue row (serializeIssue shape) and one pending signature row per recipient
    (serializeSignature shape), with the ids supplied by the caller, ready for healthSafetyDocumentWriteFields. Also the
    "send to further operatives" form (new pending rows on an existing issue). Replaces iOS
    ProjectHealthSafetyView.issueTalk and FirebaseBackend.hsIssueMap.
(d) Issued notice: toolboxTalkIssuedNotices / toolboxTalkAddedNotices ("Toolbox talk issued", "${by} issued ${detail}
    on ${place}.") as canonical notice builders. Replaces iOS NotificationService.notifyToolboxTalkIssued.
P471 — signed talk PDF: the layout data for the signed talk sheet (title, reference, job, issued by / on, one row per
    signer with name, trade, signed date and time in the organisation's zone), as data each platform draws. Replaces
    iOS HSSignedTalkPDFBuilder / HSTalkPDFBuilder.
P472 — reminders: who is reminded (pending signers of an issued, not scheduled, talk) and the words ("Toolbox Talk
    Reminder", "<talk title> is still awaiting your signature."). Replaces iOS ProjectHealthSafetyView.sendReminder.
P473 — storage and uploads: healthSafetyDocPath / HEALTH_SAFETY_DOC_ID / legacyHealthSafetySettingsDocId, the file
    storage path for RAMS, other documents and talk files, and serializeRams / serializeOtherDoc as row builders.
    Replaces iOS ProjectHealthSafetyView upload sheets.
Keep the iPhone's behaviour exactly; say in the hand-off where web's H&S page differs.
```
