# The owner's ten answers (rulebook 1.181.0): who changes what

Written 25 Dec 2026 on `sync-1179` (`efbb2d80`). Line numbers are those of that commit.

**Nothing here is built before 1.181.0 is on web `main`.** Today web `main` and Android's copy are both 1.179.0. The answers
came through the website chat, so the names in *italics* are only expected names. First thing after the sync: look each one
up in `canonical-manifest.json` and RULEBOOK. Where they differ from this page, the rulebook wins. If a function is not
there, that part waits and the row says so: nothing is worked out in Kotlin.

Short paths: DATA = `core/data/src/main/java/us/projectplanner/android/data`, UI = `app/src/main/java/us/projectplanner/android/ui`,
RULES = `core/rulebook/src/main/java/us/projectplanner/android/rulebook`, RULETEST = `core/rulebook/src/androidTest/java/us/projectplanner/android/rulebook`,
JVM = `app/src/test/java/us/projectplanner/android/ui`, UITEST = `app/src/androidTest/java/us/projectplanner/android/ui`,
DATATEST = `core/data/src/test/java/us/projectplanner/android/data`. iPhone = `project-planner-ios/Project Planner`.

## At a glance

| # | Answer | Size on Android | Finishes |
|---|---|---|---|
| 1 | P778 / P497, a typed amount | Middle | #408; its part of #150 and #152; P497; A56 and A67 lose that part |
| 2 | P592, hours buttons | Small | #513, P592; A52 keeps only the owner's phone and two notes |
| 3 | P767, a task starts with its maker | Small | #782; A42 loses that part |
| 4 | P700, the date on an audit photo | Small to middle | #693, its part of #78, P700; A53 loses that part |
| 5 | P701, who may hide an audit | Small | #695, P701; A53 loses that part |
| 6 | P702, changing a saved audit | **Large, the longest of the ten** | #694, P702; A53 loses that part |
| 7 | P631 / P632, the people of a deadline | Middle | #600 (3), P631, P632; A43 loses that part |
| 8 | P694, Resend | **Already built** (1.178.0, in `sync-1179`) | Wording of #685 and P694, on branch `invitation-again` |
| 9 | P483, delete words | **No code**: Android shows the rule's words | Owner's part of #384, #460, #910 |
| 10 | P671 the notice, P765 the grey button | Small, twice | #152 (4), #699, P671, P765; A65 and A67 lose that part |

A47 is not finished by any of the ten: it waits for P110 (share links). No row turns ✅ from this page alone: each still needs
green emulator tests and a try on a real phone.

## Six people at the same moment

One person first makes the sync PR (`scripts/sync-rulebook-from-web.sh`, "Sync rulebook 1.181.0") on top of the 1.179.0
branches still open. Everybody starts from that branch.

| Who | Branch | Does | Files only this person touches |
|---|---|---|---|
| A | `amounts-1181` | 1 | `ui/people/AddUser*`, `ui/people/EditUserController.kt`, `EditUserPayRows.kt`, DATA`/TimesheetEntryAmountEditor.kt`, DATA`/ManagerTimesheetSaver.kt` |
| B | `hours-and-tasks-1181` | 2, then 3 | `ui/site/Variation*`, DATA`/VariationsData.kt`, `ui/tasks/TaskEditController.kt` |
| C | `audit-stamp-1181` | 4 | `ui/site/SiteAuditPhotoRedraw.kt`, `ui/pay/claims/ClaimEvidencePhotoDrawing.kt` |
| D | `audit-change-1181` | 5, then 6 | DATA`/SiteAuditSender.kt`, `SiteAuditDraftStore.kt`, `SiteAuditData.kt`, `ui/site/SiteAuditScreens.kt` |
| E | `deadline-people-1181` | 7 | DATA`/DeadlinesData.kt`, DATA`/DeadlineEditor.kt`, `ui/deadlines/*` |
| F | `notices-1181` | 10, then 9 | DATA`/TimesheetSignedNotices.kt`, DATA`/OwnTimesheetDocuments.kt`, delete tests and rows |

**The only two that meet: C and D**, in two files, at different places. C has UI`/site/SiteAuditCreateController.kt` :129 and
:417 to :433 and UI`/site/SiteAuditCreateScreens.kt` :207; D has the rest of both. C lands first, D merges it.
2 and 3 share no file: two people can take one each. 9 and 10 share none either.

So that nobody meets anywhere else:
- Each new wrapper goes in a **new file** in RULES (names below), not in an old one, and its test in a new file in RULETEST.
- Rows: each branch edits the rows named under its number **where they stand** (`docs/rows/…`) and touches no other row. One
  row may not stand in two files with two texts. A56 is A's, A53 is D's (it takes C's sentence too), A67 is F's (it takes A's
  sentence too), A65 is F's. A and C hand those sentences to D and F.
- #384, #460 and P483 are in the file `invitation-again` changes, on lines next to its own: F starts from `invitation-again`.

**1.179.0 branches on the same files** (25 Dec, 08:40): `deadlines-1179` changes `DeadlineEditController.kt`,
`DeadlineEditor.kt` and their tests (E starts after it). `materials-1179` changes `EditUserPayRows.kt` (A). `tasks-1179`
changes the task list, not `TaskEditController.kt`. `own-sheets-1179` changes `PayData.kt`, not the two files of 10.
`people-1179` had nothing yet; it will meet A if it touches `EditUserController.kt`.

---

## 1. A typed amount (P778, P497): "1,250" is 1,250 everywhere, unclear is refused
Expected: *`parseTypedAmount(text)`* → an amount, "nothing typed", or a refusal with its sentence.

iPhone (three readings today): `Views/ManageUsersView.swift` :4824 `parseDayRate` (used :3487, :3856, :4626) and
`Views/AddUserView.swift` :1758, a comma is a full stop; `Views/OperativesView.swift` :18, commas are dropped;
`Views/InvoicingView.swift` :8964 (own entries) and `Views/TimesheetManagerReviewSupport.swift` :754 (the ⚙ sheet), only the
currency sign is taken out.

1. RULES`/TypedAmountRules.kt` (new): the wrapper, with three answers told apart: `Amount(value)`, `Nothing`, `Refused(message)`;
   null when the engine has no answer. **"Nothing typed" and "refused" must never be the same value** (step 3).
2. UI`/people/AddUserController.kt` :613, :614 `rate(text)`: goes. :569 (`inviteOf`) and :582 (`ghostOf`) ask the wrapper; a
   refusal stops Create and stands under the rate in red, where `payRateRequiredError` stands (:105).
3. UI`/people/EditUserController.kt` :593 `rateChange`: today null text → "cleared". A refused text must stop Save through
   `refuseRate` (:743), never go on as `Answered(null)`: that would take the person's rate away. :583 is its caller; :658
   (`setRate`, the PAYE question) asks the rule too, so it needs a coroutine, and a refused text asks nothing.
4. UI`/people/EditUserPayRows.kt` :155 and :165 `isRateText`: goes, with `accepts`. It stops "1,250.00" and "£1,250" from being
   typed at all, so the sentence could never be seen.
5. DATA`/TimesheetEntryAmountEditor.kt` :65 to :72 `typedAmount` and `DECIMAL`: go. :112 asks the wrapper before the
   transaction; DATA`/ManagerTimesheetSaver.kt` :279 the same. A refusal is `Refused(message)`, which the box already shows
   (UI`/pay/AmountEditSheet.kt` :85). Is "Nothing" a refusal here? If the rule does not say, pass "" on as today:
   `timesheetReviewAmountEdit` answers "Enter an amount of 0 or more.".
6. Nothing to change where the typed text goes to the rulebook as it is: own price work and expenses
   (DATA`/OwnTimesheetEntriesSaver.kt` :96), claims (UI`/pay/claims/ClaimFormController.kt` :262, :267), variation costs
   (`variationCostLineFields`). **To check in 1.181.0:** `timesheetEntryAmount` (web `timesheetEntryDraft.ts` :24) drops every
   comma today, so "12,50" is 1,250.00 there. "One shared parser" means it reads as the new one does; if not, tell web.

Not amounts, leave alone: leave days, hours, quantities.

Tests: RULETEST`/TypedAmountRulesTest.kt` (new), every contract sample. DATATEST`/TimesheetEntryAmountEditorTest.kt` :147 to :163
becomes the rule's answers and one refused text that writes nothing; `ManagerTimesheetSaverTest.kt` the same.
JVM`/people/EditUserPayTest.kt` :451 (the filter's test) goes; new: "1,250" saves 1250, **a refused text saves nothing and keeps
the old rate**, a cleared box still clears it, no answer = "Couldn't load the rules — try again". JVM`/people/AddUserControllerTest.kt`:
the same for an invitation and for a person without app access. RULETEST`/TimesheetAmountEditRulesTest.kt` :100 follows the rule.
UITEST: the sentence under each of the three boxes, under each phone condition.

Rows: #408 (`docs/rows/generate-timesheet.md`:5) closed; #150 (`rows-people.md`:9, its point 7); P497 (checklist :197); A56
(`resend-and-question.md`:9). The sentences on P778 in #152 and A67 go to F.

## 2. The hours buttons of a variation (P592)
Expected: *`variationHourShortcuts(weekdayPaidHours)`* → `[{ label, hours }]`: Half day, Full day, Day + 2.

iPhone: `Views/Variations/VariationEditorSheet.swift` :361 `hourPresets` (half, full, full + 2 of `weekdayPaidHours`; none when it is
0), the row :775, a new line starts at Full day :1622.

1. RULES`/VariationHourRules.kt` (new): the wrapper.
2. DATA`/VariationsData.kt` :138 `fullDayHours`, :371, :382 `fullDay()`: also the shortcuts, asked with the same hours.
3. UI`/site/VariationEditorController.kt` :206, :310, :477: carry the list. :478, :620, :622 (`freshLabour`) still start at a full
   day: from `fullDayHours`, as today, unless the rule marks which one to start with.
4. UI`/site/VariationEditorScreens.kt` :526 to :529: the comment goes; one `Chip` for each answer, in the rule's order, in a row that
   scrolls sideways as the trades above it (:507). Tags `variationEditor.labour.hours.<n>`. Labels from the rule, so
   `variation_editor_full_day` (`strings_variations.xml` :146) goes.

Tests: RULETEST`/VariationHourRulesTest.kt` (new; 8, 7.5, 0). JVM`/site/VariationEditorControllerTest.kt` :177, :342 (a full day is still
first) and a tap on each. UITEST`/site/VariationEditorContentTest.kt` :76, :242: three buttons, each sets its hours; none without
hours; the row on a small phone with the largest text.

Rows: #513 (`docs/rows/rows-settings.md`:12), P592 (`rows-settings.md`:5), A52 (`variation-rules.md`:7).

## 3. A new task starts with its maker (P767)
Expected: *`taskMeChoice({ viewer, managers, operatives, roster })`* → the row ids that are the person themself.

iPhone: `Views/ProjectDetailView.swift` :4148 `includeSelf = true`, :4476 the "Myself" pill, :4611 and :4619 the person's Managers and
Operatives rows, :4624 `mergedAssignmentSets` adds **both**. Web's "Me" adds one, the managers row first
(`useTaskWorkspace.ts` :175): the rule says which.

1. RULES`/TaskMeRules.kt` (new): the wrapper. An empty answer (they are in neither list) is an answer; null is not.
2. UI`/tasks/TaskEditController.kt` :318 `openNew`: after `today` (:322), ask it with `session.user`, `board.managerRows`,
   `board.operativeRows`, `board.roster`; put the ids in `TaskDraft(managerIds =, operativeIds =)` (:323). No answer =
   `rulesUnavailable(retry = retry)`, as for the priority. `openEdit` (:333) is not touched.
3. The new task counts as not changed: `opened` is this same draft (:364), so Back does not ask. Keep it so.
4. The picker already lists and unticks the person (`togglePerson`, :407). A "Me" button only if 1.181.0 asks for one: the word is
   there (`TASK_COPY.form.me`).

**To check in the rule:** may somebody who is no longer in `taskAssigneeCandidates` be the maker? `people()` (:387) would add them to
the picker because they are picked.

Tests: RULETEST`/TaskMeRulesTest.kt` (new): in both lists, one, neither, two rows of one email. JVM`/tasks/TaskEditControllerTest.kt`:
New task has the maker ticked; unticked, it is saved without them; Edit adds nobody; Back at once does not ask; no answer = the
rules line. UITEST`/tasks/TaskEditContentTest.kt`: the tick is there when it opens.

Rows: #782 (only in `docs/ANDROID_KNOWN_ISSUES.md`: a new row file `docs/rows/hours-and-tasks-1181.md`), A42 (`task-two-people.md`:5).

## 4. The date on a site audit photo (P700): "21 Dec 2026, 14:05", the company's time
Expected: *`siteAuditPhotoStampText(takenAtMs, timeZone)`*, or RULEBOOK saying `claimEvidencePhotoStampText` (there today, same
words) is for both.

iPhone: `Views/SiteAudit/SiteAuditMediaProcessor.swift` :62 `addTimestampWatermark` ("24 Dec 2026 10:15:30", the phone's zone, a box at
the bottom left), called at :34 and `Views/SiteAuditView.swift` :2138. Web: `lib/siteAudit/prepareAuditPhoto.ts` :29, a bar along the
bottom, the same bar Android draws on claims. **Where it goes** (bar or box) should be in the rule; if not, the bar.

1. RULES`/SiteAuditPhotoStampRules.kt` (new): the wrapper, if it is a new function.
2. UI`/pay/claims/ClaimEvidencePhotoDrawing.kt` :25 `claimStampLayout` and :57 to :75 (drawing the bar): lift the part that draws a
   stamp on a bitmap into one `internal fun`, used by both. Do not copy it. Claims must look as before.
3. UI`/site/SiteAuditPhotoRedraw.kt` :17: takes `stamp: String` and draws it after the photo is turned upright and made smaller,
   before `compress` (:27). The bitmap must be one that can be drawn on (`Bitmap.copy(ARGB_8888, true)` if `isMutable` is false).
4. UI`/site/SiteAuditCreateController.kt` :129 `redraw`: one more argument. :423 in `keep()`: ask for the text of `taken` (:418) with
   `session.timeZone` beside `siteAuditPhotoSpec()`; no answer = `noRules(source)`, the photo is not taken.
5. UI`/site/SiteAuditCreateScreens.kt` :207: pass it on.

**A personal audit's photos are not part of this** unless 1.181.0 says so: the iPhone draws no date on them
(`Views/SiteAudit/PersonalSiteAuditViews.swift` :433) and they go up as picked (#78 (2)). A photo kept in a draft before this
version stays without a date.

Tests: RULETEST`/SiteAuditPhotoStampRulesTest.kt` (new; a summer and a winter moment, a zone that is not the UK's).
JVM`/site/SiteAuditCreateControllerTest.kt` :291 `aPhotoIsKeptDrawnAgainAsAJpeg` (the text handed over is the rule's, with the
company's zone), :349 `withoutItsSizeAPhotoIsNotTaken` (the same without a stamp). UITEST`/site/SiteAuditPhotoRedrawTest.kt`: the
bottom of the photo is dark with light text, the rest unchanged, no location, size as before; `ClaimEvidencePhotoDrawingTest.kt`
stays green unchanged.

Rows: #693 (`docs/rows/audit-photos.md`:13; its last sentence, P819, stays open), #78 (:12, only the words on P700), P700
(`rows-settings.md`:6). The sentence in A53 goes to D.

## 5. Who may hide an audit from operatives (P701): admins and managers
Expected: *`canSetSiteAuditVisibility(user)`*.

iPhone: `Core/UserStore.swift` :2239 `canManageSiteAuditOperativeVisibility`; the switch is drawn only for them
(`Views/SiteAudit/SiteAuditRevampViews.swift` :293 to :318); anybody else's audit is always visible (`Views/SiteAuditView.swift` :1497).

1. RULES`/SiteAuditAccessRules.kt` (new, also used by 6): the wrapper.
2. DATA`/SiteAuditDraftStore.kt` :53 `SiteAuditDraft`: `visibleToOperatives: Boolean = true` (a default, so drafts already on phones
   still open).
3. DATA`/SiteAuditSender.kt` :389, :390: `JsonPrimitive(draft.visibleToOperatives)`. Before the write (:353) ask the rule again: a
   draft can wait on the phone while the person loses the right. "No" writes true, as the iPhone; no answer = not sent yet.
4. UI`/site/SiteAuditCreateController.kt` `load` (:177): ask it once with `session.user`; the page's state carries it.
5. UI`/site/SiteAuditCreateScreens.kt` :568 to :579: a switch for those who may; nothing at all for others, as the iPhone (today
   everybody sees the line). The words `site_audit_visible` and `site_audit_visible_note` are already the iPhone's.

Tests: RULETEST`/SiteAuditAccessRulesTest.kt` (new; admin, manager, manager in operative mode, operative). DATATEST`/SiteAuditSenderTest.kt`
:179: false is written when it was turned off, true when the person may not. `SiteAuditDraftStoreTest.kt`: a draft written before this
field opens as visible. JVM and UITEST: the switch is there or not; off survives Android closing the app.

Rows: #695 (`docs/rows/rows-settings.md`:15), P701 (:7), A53 (`audit-photos.md`:7).

## 6. Changing a saved audit (P702): admins, managers and its author; nobody deletes one
Expected: *`canEditSiteAudit(audit, viewer)`*, and perhaps *`siteAuditValidationError(draft)`*.

iPhone: `Views/SiteAuditView.swift` :222 `canEditSiteAudit`; on the audit's page (:2194 to :2217) the card opens the form and "Edit Site
Audit" stands beside Share; the form is the one that makes an audit, with the job locked (:2283 to :2297), filled at :1096; the id,
created moment, maker and each item's photo stay (:1491 to :1496); **online only**: "Connect to the internet to update this audit."
(:1476); a longer title already stored passes (:1481).

1. RULES`/SiteAuditAccessRules.kt`: the wrapper; the validation too if it is there, and then DATA`/SiteAuditSender.kt` :220 `problem()`
   asks it instead of the personal audit's.
2. DATA`/SiteAuditData.kt` :71 `SiteAuditView`: `canEdit`, asked in `siteAuditViews` (:242) for each audit. No answer: no button.
3. DATA`/SiteAuditDraftStore.kt` :30 and :53: a draft of a saved audit. `SiteAuditDraftItem.imageUrl` is there: a saved photo is an
   item with a link and no file (`photo = ""`); `SiteAuditDraft` needs the audit as opened (`editing: JsonObject? = null`).
   Such a draft is kept only for the page Android closed, never in the list of drafts (`drafts()`, sender :209).
4. DATA`/SiteAuditSender.kt`: a separate `update(session, draft)` beside `submit`, not a flag in `write` (:353). It uploads only items
   with a new photo, then one transaction: read the audit; gone = `EDIT_OF_MISSING_DOCUMENT_MESSAGE`; ask `canEditSiteAudit` on the
   audit **as stored now**; `siteAuditWriteFields(before = stored, next)`; write only what it answers. `document()` (:376) takes the
   created moment, the maker and `visibleToOperatives` from the stored audit unless the person changed the last.
5. UI`/site/SiteAuditCreateController.kt` :171 `open`: a third way in, an audit id. The job is locked; an item without a file shows its
   stored photo and is not "missing a photo" at `saveItem` (:287). `ui.sent` says "Changes saved", and there is no Discard.
6. UI`/site/SiteAuditScreens.kt` :698 `SiteAuditDetailContent`: `onEdit`; "Edit Site Audit" beside Share (`ShareReportRow`, :789) and the card opens the
   form too (`AuditCard`, :616, takes `onClick` already). UI`/site/SiteAuditCreateScreens.kt`: title, and the job without its picker.
7. No Delete anywhere. There is none today: a test keeps it so.

**To check in 1.181.0 first, it decides step 4:** what happens when two people change one audit. The iPhone writes its whole audit over
what is stored. If the rule is silent, tell web; until then the last save wins for the whole `items` list, and the row says so.
The security rules let any member of the company change an audit (`firestore.rules` :2298), so nothing has to be deployed.

Tests: RULETEST`/SiteAuditAccessRulesTest.kt`: admin, manager, author, another operative. DATATEST`/SiteAuditSenderTest.kt`: kept photos
are not uploaded again and keep their links; maker and created moment stay; one new photo goes up; gone, no longer allowed, offline
and no answer write nothing. JVM: the form opens filled, the job cannot be changed, a changed title is saved, Android closing the app
keeps the changes. UITEST`/site/SiteAuditContentTest.kt`: the button only for those who may, no Delete, each phone condition.

Rows: #694 (`docs/rows/rows-settings.md`:14), P702 (:8), A53 (`audit-photos.md`:7).

## 7. The people of a deadline (P631, P632): the iPhone's list, invited people included
Expected: *`deadlineAssignablePeople({ roster, … })`* → `[{ id, name, line, onJob }]`, in order.

iPhone: `Core/WorkAccess.swift` :255 `peopleForJob` (everybody active; on the job first, then by name; under the name "On this job",
"On this job · Plumber", the trade, else "Operative" or "Staff") and :212 `liveUserIds` (booked on the job or given a task on it).
The form: `Views/DLScreens.swift` :1128 `whoSection`: "Booked or tasked on this job", "Select all live users" / "Clear live" (:1142),
then "Add extra people" with its search (:1167).

1. RULES`/DeadlinePeopleRules.kt` (new): the wrapper.
2. DATA`/DeadlinesData.kt` :280 `formChoices`: its answer replaces `rosterPeople`, `rosterSegments`, `staffTradeLabels` and the sort
   for the people (:282 to :293); the trades stay. The comment :273 to :278 goes.
3. **What the page does not read today** and the rule needs: the job's bookings, manager site bookings and tasks, and the operatives and
   managers lists. All are in the organisation's shared lists (DATA`/OrganizationData.kt`, `managerBookings` :677 and beside it), so
   ask those once when the form opens, no new listener. Not loaded yet = everybody in one list, never "nobody on this job".
4. DATA`/DeadlineEditor.kt` :52 `DeadlinePerson`: `onJob: Boolean = false` (kept in the page's saved state, so a default).
5. UI`/deadlines/DeadlineEditController.kt` :351 to :370: people already on the deadline who are not in the answer stay added at the end,
   as today, unless the rule gives them.
6. UI`/deadlines/DeadlineEditScreens.kt` :201 to :226: two groups with the iPhone's words and "Select all live users" / "Clear live"; the
   search is over the second group only. New words in `strings_deadline_edit.xml`.

**To check:** an invited person who has not joined has a `users` document or only an invitation? The iPhone lists `users` documents. If the
rule reads `invitations` too, somebody who may manage deadlines but not people may not be allowed to list them: ask web.

Tests: RULETEST`/DeadlinePeopleRulesTest.kt` (new; on the job by booking, by task, invited, inactive, nobody on the job).
`core/data/src/androidTest/.../data/TasksDataTest.kt` :338 to :345 (`formChoices`, an emulator test): the rule's order and lines, and the lists not loaded.
JVM`/deadlines/DeadlineEditControllerTest.kt`: select all, clear, a person kept who is not in the list.
UITEST`/deadlines/DeadlineChangeScreensTest.kt`: both groups, the button's two words, the search, each phone condition.

Rows: #600 (only in `docs/ANDROID_KNOWN_ISSUES.md`:282; point (3) closed, the rest stays), P631 and P632 (checklist), A43
(`docs/rows/ready-deadlines-quals.md`:8, which `deadlines-1179` changes too: start from its text).

## 8. Resend sends the same open invitation (P694): already there
`pickOpenInvitation` is in Android's `canonical-manifest.json` and web `lib/canonical/inviteAccept.ts` :225 since 1.178.0. Android uses it in
`sync-1179`: DATA`/SignUpEmail.kt` `SignUpEmailResender`, RULES`/AddUserRules.kt` :324, with "Resend sign-up email" on Edit user and the
envelope on Manage users. Nothing is written, so the first email's link keeps working. Tests there: RULETEST`/AddUserRulesTest.kt` :96
(the contract's samples) and :110, DATATEST`/SignUpEmailTest.kt` :75, :91, :110, :133. Branch `invitation-again` changes only the words of
#685 and P694. The iPhone still writes a new invitation each time (`Views/ManageUsersView.swift` :1203): an iOS chat.

## 9. The delete words (P483): no code
"Delete Sam Lee? Their bookings from today on are removed; past ones stay. This cannot be undone." comes from `deleteUserQuestion`, which Android
shows whole on Edit user, Manage users and Operatives (RULES`/UserDeleteRules.kt` :189, UI`/people/DeleteQuestionDialog.kt`), so the new
words come with the sync.

iPhone: its own sentences, `Views/ManageUsersView.swift` :211 to :230 and :1491 to :1496, `Views/OperativesView.swift` :534 and :1044.

1. If the rule now needs more than the name (a person with no bookings?), RULES`/UserDeleteRules.kt` :189 sends it. Today it sends the
   first name and surname only.
2. UI`/people/DeleteQuestionDialog.kt`: if title and message are now one sentence, an empty title must not leave a gap.

Tests: RULETEST`/UserDeleteRulesTest.kt` :50 follows the contract by itself. Sample words in UITEST`/people/PeopleContentTest.kt` :567, :602,
:875 and `EditUserContentTest.kt` :136, :627: the new sentence, once under the largest text, as it is longer.

Rows: #384, #460, P483 (`docs/rows/resend-and-question.md`:15, :16, :10), #910 (`people-search.md`:12).

## 10. The other line managers' notice (P671) and the grey "Generate Timesheet" (P765)
### 10a. P671: the notice opens the signed timesheet
Already in the rulebook since 1.178.0: `timesheetSignedNotices` gives the other line managers' rows and has the switch
`otherLineManagersOpenSheet`. The owner's answer is `true`. That switch is on web
`main` today, so 10a does not have to wait; but 1.181.0 may take it away, and then step 1 is done twice.

iPhone: `Core/NotificationService.swift` :1521, :1540 and :1477 `notifyLineManagerPeerAction`: it writes the row but names no sheet.

1. DATA`/TimesheetSignedNotices.kt` :82, :83: `true` (or gone with the switch). :86: the filter on `type` goes, every row is
   written; :76 (`type`) goes with it. The comment :48 to :50 is rewritten.
2. RULES`/TimesheetCounterSignRules.kt` :149: the argument, only if the switch is gone.
3. The tap: `notificationDestination` decides (UI`/notifications/NotificationsInboxScreen.kt` :141, DATA`/PushTapResolver.kt`). Check with one
   test that a `line_manager_peer_update` row that names a sheet opens Review timesheet, and one of a leave decision still opens leave.

Tests: DATATEST`/TimesheetSignedNotifierTest.kt`: `theOtherLineManagersRowsAreNotWrittenYet` becomes "each is told once, and the row names the
sheet"; `nobodyIsToldWhenTheRuleHasNoRowForThePerson`: they signed it themself, so only the others are told.
RULETEST`/TimesheetCounterSignRulesTest.kt` :176 follows the contract; `ManagerTimesheetRulesEmulatorTest.kt`: the security rules take the row.

### 10b. P765: a grey "Generate Timesheet" says why
Expected: `timesheetGenerateLockedText` with more to go on, or a new *`{ allowed, message }`* with the lines after a change, with late extras
waiting, and while the line manager prepares an update.

iPhone: `Views/InvoicingView.swift` :3779 to :3806, four lines that never speak of a change.

1. DATA`/OwnTimesheetDocuments.kt` :66 `offer()`: the greys with no line today are :72 and :76 (the bookings are not read yet), :82 (changed since
   signed, or late extras) and :85 (the signed copy is being built again). :82 and :83 become one question to the rule, with
   `labour.change`. :72, :76 and :85 get a line only if the rule has one for them.
2. RULES`/OwnTimesheetDocumentRules.kt` :18: the new shape. UI`/pay/OwnDocumentParts.kt` draws `Locked.message` already: no change.

Tests: RULETEST`/OwnTimesheetDocumentRulesTest.kt` :38. DATATEST`/OwnTimesheetDocumentsTest.kt` :113 to :137 (:115, :116, :127 and :137 say "no line" today).
UITEST`/pay/OwnDocumentContentTest.kt` :129: after a change the line stands there, each phone condition.

Rows: #152 (4) (`docs/rows/signed-and-deleted.md`:11) and P671 (:7); #699 (`own-sheet-1178.md`:6), P765 (checklist), A65
(`own-sheet-1178.md`:11), A67 (`ready-pay.md`:9, with A's sentence on P778).

---

## Before each branch is handed in
The six guard scripts, `python3 scripts/apply-doc-rows.py --check`, `git diff --check`, and `git merge-tree` with the other five.
The iPhone still differs on 1, 3 (which entry), 4, 7 (only if the rule differs from it), 8, 9 and 10: those are for an iOS chat.
