# Pay screens after rulebook 1.178.0: A65, A67, A76 — plan
Written on branch `ready-pay`; nothing was built or run. **All of it is in rulebook 1.178.0** (in Android's mirror since 25 Dec); sections 2 to 4 were first planned for 1.179.0 and 1.180.0. The plan is older than the release: read the real names and shapes in `canonical-manifest.json` first.
Short paths: UI = `app/src/main/java/us/projectplanner/android/ui`, DATA = `core/data/src/main/java/us/projectplanner/android/data`, RULES = `core/rulebook/src/main/java/us/projectplanner/android/rulebook`. Line numbers are of `ready-pay`.
Every wrapper gets an emulator test on the real engine. No answer = "Couldn't load the rules — try again" where the text would stand.

## 1. A76, 1.178.0: `paymentRunMonthCoverage`, `payePaydayPendingChange`, `payePaydayShortMonthNote` (P788, #844)
| Step | Where |
|---|---|
| Three wrappers | `RULES/OrganisationSettingsRules.kt` after :171 (`paymentRunGlanceLines`). A null answer is an answer (no strip, no line): `Answered(null)` |
| Strip for the unsaved days | `DATA/OrganisationSettingsEditor.kt`: `payRunCoverage(draft)` in the interface beside :616 (`payRunWeek`), in the class beside :829 with the same `draftSettings(draft)`; `UI/orgsettings/OrgSettingsEditController.kt`: state `payRunCoverage` beside :148, asked in `refreshReminder` (:697) in its own `launch`, kept only while the draft is the same |
| Draw the strip | `UI/orgsettings/OrgSettingsEditPages.kt` after the `RunDaysRow`s (:644-651), inside the card; the drawing itself in `PayRunsParts.kt` |
| Look (iPhone `PaymentRunMonthCoverage`) | 16 days to a row, then 15; gap 4, cell 28 high, number 10.5 bold, radius 5. Run 1, run 2, both (red), none (hatched, dashed edge). Two 10 × 10 squares "Run 1", "Run 2", then the rulebook's text, green when complete, else red. On a well, radius 10, padding 12. The cells are hidden from TalkBack; the text is read |
| Change not started yet | `DATA/OrganisationSettingsData.kt`: `PayRunsView.payePending` beside :148, filled beside :365 with the organisation's today; `PayRunsParts.kt` `PayePaydayCard` (:233) right under the `$tag.payrun` line |
| Short months | `PayRunChoices` (`OrganisationSettingsEditor.kt` :519, :803): the note for each day of `payeDays`; `PayePaydayCard` between "Keep Day n" and "Press Save to apply it…" for the picked day |
Tests: `OrganisationSettingsRulesTest` (near `payePayrunPeriodLabelAndHelp`, :273): web's cases (1–15 / 16–31, one day missing, one in both, both kinds, no days, weekly = null). `OrganisationSettingsEditorTest.theStripIsAskedOfTheDraft`. `OrgSettingsEditControllerTest`: `theStripFollowsTheUnsavedDays`, `aWeeklyRunHasNoStrip`, `noAnswerLeavesTheFieldsUsable` (its `FakeSaves` needs the new call). `OrgSettingsContentTest`: strip complete, strip with gaps, the pending line, day 31's note, and the strip in `thePaymentRunsPageFitsEveryPhone`.

## 2. A67, 1.178.0: `timesheetSignedNotices` (P671, #152 (4))
| Step | Where |
|---|---|
| Wrapper | `RULES/TimesheetCounterSignRules.kt` after :176, answering whole rows |
| Send them | `DATA/TimesheetSignedNotices.kt` `TimesheetSignedNotifier.send`: one call replaces recipients, words, key and week start; the rows go to `NoticeRowWriter.rows` as now, with `organizationId` and `actorUserId` added. The "Not sent" paragraph in its comment goes |
| Then unused | `timesheetSignedRecipients`, `timesheetSignedNoticeText`, `timesheetSignedNoticeKey`, `TIMESHEET_SIGNED_NOTICE_TYPE`: delete with their tests if nothing else calls them |
| Check first | `NoticeRowWriter` and web's `firestore.rules` take type `line_manager_peer_update` from a line manager; a tap on that notice opens the person's sheet |
Tests: `TimesheetSignedNotifierTest`: `theOtherLineManagersAreTold`, `oneLineManagerMeansOnlyThePerson`, `anAdminWhoSignsTellsBoth`, `noAnswerWritesNothing`. `TimesheetCounterSignRulesTest`: web's samples.

## 3. A65, 1.178.0: `TIMESHEET_ADJUSTMENTS_HEADING`, `timesheetAdjustmentsSummary`, `timesheetEntryAdjustmentRows` (P759, #401)
| Step | Where |
|---|---|
| Wrappers | `RULES/TimesheetOwnerEntriesRules.kt`, at the end |
| Data | `DATA/OwnSheetCards.kt`: `adjustments` in `OwnSheetCards` (:83), filled in `OwnSheetCardBuilder.build` at :207 (it needs no other version of the sheet). Only when the line manager signed, as the rule says. Priced lines are `input.labour.payrollLines` |
| Draw | `UI/pay/OwnSheetCardParts.kt` `ownSheetTopCards`, after "Changed by your line manager" (:58): heading with a blue shield, the summary, each row with its coloured pill, title and detail |
| Check first | If only price work and expenses have a rule (the name says "Entry"), the days need one too, or P759 is only half answered: say so to the owner. **As merged: price work and expenses only; the rows for days are with the owner** |
Tests: `OwnSheetCardsTest.theAdjustmentsAreTheRulebooks`, `nothingAdjustedIsNoCard`; `OwnSheetCardsContentTest.theAdjustmentsCardStandsUnderTheirChanges` and the card in the phone conditions; `TimesheetOwnerEntriesRulesTest` for the real answers.

## 4. A65, 1.178.0: `timesheetGenerateLockedText` (P765, #699)
Take from `use-rulebook-1167`: **`c3248066` then `e83d6ab2`, nothing else** (the rest of that branch came in with `ready-1167`). It was never compiled.
| Its file | What to do |
|---|---|
| New: `UI/pay/OwnDocumentParts.kt`, `UI/pay/OwnTimesheetPdf.kt`, `UI/pay/claims/EvidencePagesPdf.kt`, `DATA/OwnTimesheetDocuments.kt`, `RULES/OwnTimesheetDocumentRules.kt`, three test files | Take whole |
| `PayRules.kt`, `PayData.kt` (4 conflicts) | Keep ours: its own "do the decisions count" is `timesheetDecisionsApply` now (P764). Take only `ownDocument` and what fills it |
| `UI/pay/claims/ClaimReportPdf.kt` (3 conflicts) | It moves the evidence pages into `EvidencePagesPdf.kt`; ours changed them since. Move ours |
| `PayScreens.kt`, `OwnSheetCardParts.kt` (1 each) | Keep the one top card (`timesheetTopCard`) and hand `StatusGenerateButton` in as its `below`; `own_status_elsewhere` goes. The second button stays under the signatures |
| `docs/reports/WEB_PROMPT_P765.md` | Keep ours |
| Its rows file | Do not take; #778 (the differences from the iPhone) is copied by hand, less what 1.178.0 settles |
Then `OwnDocumentOffers.offer` (`OwnTimesheetDocuments.kt`): `OwnDocumentLock` and its four strings go; the grey button's line is `timesheetGenerateLockedText`.
Tests: its own three files, `OwnSheetCardsContentTest` (the status card's button), `OwnTimesheetDocumentsTest.theGreyButtonsLineIsTheRulebooks`, and a PDF made on an emulator with a photo and a PDF as evidence.

## 5. Done on `ready-pay` without any new rule
A65: the payment runs card lists every run and payout as web and the iPhone; one top card. A67: the same top card, signatures with their time, no line manager's part for somebody who signs for themselves, no "Once exported…" note while the sheet can be corrected. A76: step 3's two choices.

## 6. What still stands after 1.178.0
- **A65:** the days in "Line manager adjustments" (P759, with the owner), else nothing known is missing. Builds, screen tests, review, the owner's phone.
- **A67:** P670 (which parts of the page are open is joined in each app's own code; nobody sees a difference), P497 (typed "£12" or "1,250"), P498, and P795, a question for the owner. 1.178.0 does not answer them.
- **A76:** nothing known is missing; written choices stay in #73 (8), #506, #663.
