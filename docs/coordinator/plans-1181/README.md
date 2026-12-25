# The owner's ten answers and P811: who changes what, and with which rulebook version

Written 25 Dec 2026; brought up to date the same day after the website chat's news of 08:50 to 08:59. Line numbers are those of
`join-26` at `07ea0f43` (all 1.179.0 branches, `invitation-again` and `bars-stay` are in it). If a line has moved, go by the
function's name.

**Nothing here is built before its version is on web `main`.** Today web `main` and Android's copy are both 1.179.0. The names
below came through the website chat and **may still change**. First thing after the sync: look each one up in
`canonical-manifest.json` and RULEBOOK. Where they differ from this page, the rulebook wins. If a function is not there, that
part waits and the row says so: nothing is worked out in Kotlin.

Short paths: DATA = `core/data/src/main/java/us/projectplanner/android/data`, UI = `app/src/main/java/us/projectplanner/android/ui`,
RULES = `core/rulebook/src/main/java/us/projectplanner/android/rulebook`, RULETEST = `core/rulebook/src/androidTest/java/us/projectplanner/android/rulebook`,
JVM = `app/src/test/java/us/projectplanner/android/ui`, UITEST = `app/src/androidTest/java/us/projectplanner/android/ui`,
DATATEST = `core/data/src/test/java/us/projectplanner/android/data`, DATAEMU = `core/data/src/androidTest/java/us/projectplanner/android/data`.
iPhone = `project-planner-ios/Project Planner`.

## The order of the versions

| Version | What it brings | Before Android builds |
|---|---|---|
| 1.180.0 | Skipped | Nothing |
| **1.181.0, next** | Eight of the ten answers (1 to 4 and 7 to 10) and P811 (part 11) | The sync |
| 1.182.0 | P701 and P702 (parts 5 and 6), own manager bookings, deadlines | **The owner publishes the Firestore rules first**, then the sync |
| 1.183.0 | P110, P111 (e), P709 and P710, P776, P812 | The sync. Steps are in `LAST_14.md` |

## At a glance

| # | Answer | Comes with | Size on Android | Finishes |
|---|---|---|---|---|
| 1 | P778 / P497, a typed amount | 1.181.0 | Middle | #408; its part of #150 and #152; P497; A56 and A67 lose that part |
| 2 | P592, hours buttons | 1.181.0 | Small | #513, P592; A52 keeps only the owner's phone and two notes |
| 3 | P767, a task starts with its maker | 1.181.0 | Small | #782; A42 loses that part |
| 4 | P700, the date on an audit photo | 1.181.0 | Small to middle | #693, its part of #78, P700; A53 loses that part |
| 5 | P701, who may hide an audit | **1.182.0** | Small | #695, P701; A53 loses that part |
| 6 | P702, changing a saved audit | **1.182.0** | **Large, the longest of all** | #694, P702; A53 loses that part |
| 7 | P631 / P632, the people of a deadline | 1.181.0 | Middle | #600 (3), P631, P632; A43 loses that part |
| 8 | P694, Resend | Built (1.178.0) | **Nothing left** | Its words are in too (`invitation-again`) |
| 9 | P483, delete words | 1.181.0 | **No code**: Android shows the rule's words | Owner's part of #384, #460, #910 |
| 10 | P671 the notice, P765 the grey button | 1.181.0 | Small, twice | #152 (4), #699, P671, P765; A65 and A67 lose that part |
| 11 | P811, whose rate Edit user starts from | 1.181.0 | Middle | The pay part of #877, P811; A56 loses that part |

What can turn ✅ after each version, once the emulator tests are green and the owner has tried it on a phone (`LAST_14.md` has the
whole list): with 1.181.0 A42, A43, A52, A65 and A67; with 1.182.0 A53; with 1.183.0 A47, A54, A56 and A71.

## 1.181.0: six people at the same moment

One person first makes the sync PR (`scripts/sync-rulebook-from-web.sh`, "Sync rulebook 1.181.0") on top of batch 26.
Everybody starts from that branch. D is free until 1.182.0; G does what is new.

| Who | Branch | Does | Code only this person touches |
|---|---|---|---|
| A | `amounts-1181` | 1 | UI`/people/AddUser*`, UI`/people/EditUserController.kt`, UI`/people/EditUserPayRows.kt`, DATA`/TimesheetEntryAmountEditor.kt`, DATA`/ManagerTimesheetSaver.kt` |
| B | `hours-and-tasks-1181` | 2, then 3 | UI`/site/Variation*`, DATA`/VariationsData.kt`, `strings_variations.xml`, UI`/tasks/TaskEditController.kt` |
| C | `audit-stamp-1181` | 4 | UI`/site/SiteAuditCreateController.kt`, `SiteAuditCreateScreens.kt`, `SiteAuditPhotoRedraw.kt`, UI`/pay/claims/ClaimEvidencePhotoDrawing.kt` |
| E | `deadline-people-1181` | 7 | DATA`/DeadlinesData.kt`, DATA`/DeadlineEditor.kt`, UI`/deadlines/*`, `strings_deadline_edit.xml` |
| F | `notices-1181` | 10 | DATA`/TimesheetSignedNotices.kt`, RULES`/TimesheetCounterSignRules.kt`, DATA`/OwnTimesheetDocuments.kt`, RULES`/OwnTimesheetDocumentRules.kt` |
| G | `own-company-rate-1181` | 11, then 9 | RULES`/PeopleRules.kt`, DATA`/EditUserPay.kt`, `EditUserData.kt`, `PeopleData.kt`, `PayRateNotice.kt` |

**No two of them share a file**, tests and row files included, if each keeps to this:

- Each new wrapper goes in a **new file** in RULES (names below), and its test in a new file in RULETEST. Only F and G change an old
  wrapper, each in a file of their own.
- UITEST`/people/EditUserContentTest.kt` and DATAEMU`/PeopleDataTest.kt` are G's. A's boxes are tested in
  UITEST`/people/EditUserPayContentTest.kt`.
- **A row file has one owner.** Rows on neighbouring lines of one file cannot be changed on two branches. A sentence for
  somebody else's file goes in your report, and its owner (or the coordinator, if that branch is closed) puts it in.

| Who | Row files (`docs/rows/…`) | Takes a sentence from |
|---|---|---|
| A | `generate-timesheet.md` (#408), `rows-people.md` (#150), new `amounts-1181.md` (P497) | |
| B | `rows-settings.md` (P592, #513, P700), `variation-rules.md` (A52), `rows-25.md` (#782), `task-two-people.md` (A42) | C, for P700 |
| C | `audit-photos.md` (#78, #693, A53) | |
| E | `ready-deadlines-quals.md` (A43), new `deadline-people-1181.md` (#600, P631, P632) | |
| F | `signed-and-deleted.md` (P671, #152), `ready-pay.md` (A67), `own-sheet-1178.md` (#699, A65), new `notices-1181.md` (P765) | A, for #152 and A67 (P778) |
| G | `home-company-edit.md` (#877, P811), `resend-and-question.md` (#384, #460, P483, A56), `people-search.md` (#910) | A, for A56 (P778) |

If the coordinator has taken a row file into the two tables by then, find the row by its number and put it in a new file named
after your branch.

---

## 1. A typed amount (P778, P497): "1,250" is 1,250 everywhere, unclear is refused
**1.181.0, A.** `typedMoney(typed)` → `{ amount, error }`. Nothing typed: both null. Refused: `amount` null and the sentence in `error`.
`timesheetEntryAmount` goes through it too.

iPhone (three readings today): `Views/ManageUsersView.swift` :4824 `parseDayRate` (used :3487, :3856, :4626) and
`Views/AddUserView.swift` :1758, a comma is a full stop; `Views/OperativesView.swift` :18, commas are dropped;
`Views/InvoicingView.swift` :8964 (own entries) and `Views/TimesheetManagerReviewSupport.swift` :754 (the ⚙ sheet), only the
currency sign is taken out.

1. RULES`/TypedAmountRules.kt` (new): the wrapper, with three answers told apart: `Amount(value)`, `Nothing`, `Refused(message)`; null
   when the engine has no answer. **`amount` is null for "nothing typed" and for "refused": look at `error` first, and never pass
   `amount` on alone** (step 3).
2. UI`/people/AddUserController.kt` :616 `rate(text)`: goes. :571 (`inviteOf`, only where the person may set pay) and :584 (`ghostOf`)
   ask the wrapper; a refusal stops Create and stands under the rate in red, where `payRateRequiredError` stands (`rateFieldError`
   :108). UI`/people/AddUserScreen.kt`: the invitation's box (:462) has that red line (:465); **a ghost's two boxes (`GhostPay`, :502 and
   :504) have none, so put it there too.** **`derive` asks `ghostOf` at every key** (:336): while a
   refused text stands there the page must say neither "Couldn't load the rules" nor that the rate is missing.
3. UI`/people/EditUserController.kt` :599 `rateChange` (called at :589): today a text that is no number becomes `Answered(null)`, which
   **takes the person's rate away**. Only `Nothing` may do that; a refused text stops Save through `refuseRate` (:751). `setRate` (:664,
   reads the text at :666 for the PAYE question) asks the rule too, so it needs a coroutine; a refused text asks nothing.
4. UI`/people/EditUserPayRows.kt` :152 and :162 `isRateText`, with `accepts` (:188, :205): go. They stop "1,250.00" and "£1,250" from being
   typed at all, so the sentence could never be seen.
5. DATA`/TimesheetEntryAmountEditor.kt` :65 `typedAmount` and :71 `DECIMAL`: go. :112 asks the wrapper before the transaction;
   DATA`/ManagerTimesheetSaver.kt` :279 does so inside it: ask before the transaction there too. A refusal is `Refused(message)`,
   which the box already shows (UI`/pay/AmountEditSheet.kt` :88). `Nothing`: pass "" on as today, and `timesheetReviewAmountEdit` says
   "Enter an amount of 0 or more.".
6. Nothing to change where the typed text goes to the rulebook as it is: own price work and expenses
   (DATA`/OwnTimesheetEntriesSaver.kt` :96), claims (UI`/pay/claims/ClaimFormController.kt` :262, :267), variation costs
   (`variationCostLineFields`).

**To check in 1.181.0:** (a) what `typedMoney` says to "0", "£" alone and "-3": a reviewer may type 0, and "Enter an amount of 0 or
more." should still be the answer to -3; (b) that own price work and expenses show `typedMoney`'s sentence (`errors.amount` of
`timesheetEntryDraft`).

Not amounts, leave alone: leave days (UI`/people/EditUserLeave.kt`), hours (`typedNumber` in `VariationEditorController.kt` and
`OrgSettingsEditPages.kt`), quantities (`MaterialLineEditor`).

Tests: RULETEST`/TypedAmountRulesTest.kt` (new), every contract sample. DATATEST`/TimesheetEntryAmountEditorTest.kt` :143 to :163
becomes the rule's answers and one refused text that writes nothing; `ManagerTimesheetSaverTest.kt` the same.
JVM`/people/EditUserPayTest.kt` :453 `onlyARateCanBeTyped` goes; new: "1,250" saves 1250, **a refused text saves nothing and keeps the
old rate**, a cleared box still clears it, no answer = "Couldn't load the rules — try again". JVM`/people/AddUserControllerTest.kt`: the
same for an invitation and for a person without app access, and a refused text while typing (step 2). RULETEST`/TimesheetAmountEditRulesTest.kt`
:100 follows the rule. The sentence under each box, under each phone condition: UITEST`/people/AddUserContentTest.kt`,
`/people/EditUserPayContentTest.kt`, `/pay/ReviewAmountEditContentTest.kt`: all three are there (`ready-1181`), only the ghost's two boxes are missing.

Rows: #408 closed; #150, its point 7; P497. The sentences on P778 in #152 and A67 go to F, the one in A56 to G.

## 2. The hours buttons of a variation (P592)
**1.181.0, B.** `variationHourShortcuts`: Half day, Full day, Day + 2. What it is given and the shape of its answer are not told yet.

iPhone: `Views/Variations/VariationEditorSheet.swift` :361 `hourPresets` (half, full, full + 2 of `weekdayPaidHours`; none when it is
0), the row :775, a new line starts at Full day :1622.

1. RULES`/VariationHourRules.kt` (new): the wrapper.
2. DATA`/VariationsData.kt` :138 `fullDayHours`, :371, :382 `fullDay()`: also the shortcuts, asked with the same hours.
3. UI`/site/VariationEditorController.kt` :208, :311, :478: carry the list. :479, :621, :623 (`freshLabour`) still start at a full
   day: from `fullDayHours`, as today, unless the rule marks which one to start with.
4. UI`/site/VariationEditorScreens.kt` :531 to :534: the comment goes; one `Chip` for each answer, in the rule's order, in a row that
   scrolls sideways as the trades above it (:512). Tags `variationEditor.labour.hours.<n>`. Labels from the rule, so
   `variation_editor_full_day` (`strings_variations.xml` :145) goes.

Tests: RULETEST`/VariationHourRulesTest.kt` (new; 8, 7.5, 0). JVM`/site/VariationEditorControllerTest.kt` :177 (a full day is still
first) and a tap on each. UITEST`/site/VariationEditorContentTest.kt` :77, :243: three buttons, each sets its hours; none without
hours; the row on a small phone with the largest text.

Rows: #513, P592, A52.

## 3. A new task starts with its maker (P767)
**1.181.0, B.** `newTaskAssignees`: who is ticked on a new task. What it is given is not told yet.

iPhone: `Views/ProjectDetailView.swift` :4148 `includeSelf = true`, :4476 the "Myself" pill, :4611 and :4619 the person's Managers and
Operatives rows, :4624 `mergedAssignmentSets` adds **both**. Web's "Me" adds one, the managers row first
(`useTaskWorkspace.ts` :175): the rule says which.

1. RULES`/NewTaskRules.kt` (new): the wrapper. An empty answer (they are in neither list) is an answer; null is not.
2. UI`/tasks/TaskEditController.kt` :320 `openNew`: after `today` (:324), ask it with `session.user` and the board's rows
   (`board.managerRows`, `board.operativeRows`, `board.roster`); put the ids in `TaskDraft(managerIds =, operativeIds =)` (:325). No
   answer = `rulesUnavailable(retry = retry)`, as for the priority. `openEdit` (:335) is not touched.
3. The new task counts as not changed: `opened` is this same draft (:366), so Back does not ask. Keep it so.
4. The picker already lists and unticks the person (`togglePerson`, :409). A "Me" button only if 1.181.0 asks for one: the word is
   there (`TASK_COPY.form.me`).

**To check in the rule:** may somebody who is no longer in `taskAssigneeCandidates` be the maker? `people()` (:389) would add them to
the picker because they are picked.

Tests: RULETEST`/NewTaskRulesTest.kt` (new): in both lists, one, neither, two rows of one email. JVM`/tasks/TaskEditControllerTest.kt`:
New task has the maker ticked; unticked, it is saved without them; Edit adds nobody; Back at once does not ask; no answer = the
rules line. UITEST`/tasks/TaskEditContentTest.kt`: the tick is there when it opens.

Rows: #782, A42.

## 4. The date on a site audit photo (P700): "21 Dec 2026, 14:05", the company's time
**1.181.0, C.** `siteAuditPhotoStampText`: expected with the moment and the company's time zone, as `claimEvidencePhotoStampText`.

iPhone: `Views/SiteAudit/SiteAuditMediaProcessor.swift` :62 `addTimestampWatermark` ("24 Dec 2026 10:15:30", the phone's zone, a box at
the bottom left), called at :34 and `Views/SiteAuditView.swift` :2138. Web: `lib/siteAudit/prepareAuditPhoto.ts` :29, a bar along the
bottom, the same bar Android draws on claims. **Where it goes** (bar or box) should be in the rule; if not, the bar.

1. RULES`/SiteAuditPhotoStampRules.kt` (new): the wrapper.
2. UI`/pay/claims/ClaimEvidencePhotoDrawing.kt` :25 `claimStampLayout` and :57 `stamped` (drawing the bar): the part that draws
   the bar is `drawPhotoStamp` on `ready-1181`, already used by claims: use it, do not copy it. Claims must look as before.
3. UI`/site/SiteAuditPhotoRedraw.kt` :17: takes `stamp: String` and draws it after the photo is turned upright and made smaller,
   before `compress` (:27). The bitmap must be one that can be drawn on (`Bitmap.copy(ARGB_8888, true)` if `isMutable` is false).
4. UI`/site/SiteAuditCreateController.kt` :163 `redraw`: one more argument. In `keep()` (:565): ask for the text of `taken` (:566) with
   `session.timeZone` beside `siteAuditPhotoSpec()` (:570); no answer = `noRules(source)`, the photo is not taken. Several photos
   picked at once each pass through `keep()`, so each has its own date.
5. UI`/site/SiteAuditCreateScreens.kt` :209: pass it on.

**A personal audit's photos are not part of this** unless 1.181.0 says so: the iPhone draws no date on them
(`Views/SiteAudit/PersonalSiteAuditViews.swift` :433) and they go up as picked (#78 (2)). A photo kept in a draft before this
version stays without a date.

Tests: RULETEST`/SiteAuditPhotoStampRulesTest.kt` (new; a summer and a winter moment, a zone that is not the UK's).
JVM`/site/SiteAuditCreateControllerTest.kt` :293 `aPhotoIsKeptDrawnAgainAsAJpeg` (the text handed over is the rule's, with the
company's zone), :375 `withoutItsSizeAPhotoIsNotTaken` (the same without a stamp); the fake `redraw` is at :114.
UITEST`/site/SiteAuditPhotoRedrawTest.kt`: the bottom of the photo is dark with light text, the rest unchanged, no location, size as
before; `ClaimEvidencePhotoDrawingTest.kt` stays green unchanged.

Rows: #693 (its last sentence, P819, stays open), #78 (only the words on P700), A53. The words for P700 go to B.

## 7. The people of a deadline (P631, P632): the iPhone's list, invited people included
**1.181.0, E.** `deadlinePeopleForJob`: given the job's id, `users`, `claimedEmails`, `operatives`, `managers`, `bookings`,
`managerSiteBookings` and `tasks`; answers `id`, `name`, `subtitle` and `isLive` for each person, in order.

iPhone: `Core/WorkAccess.swift` :255 `peopleForJob` (everybody active; on the job first, then by name; under the name "On this job",
"On this job · Plumber", the trade, else "Operative" or "Staff") and :212 `liveUserIds` (booked on the job or given a task on it).
The form: `Views/DLScreens.swift` :1128 `whoSection`: "Booked or tasked on this job", "Select all live users" / "Clear live" (:1142),
then "Add extra people" with its search, "Search everyone else" (:1167).

**Who is "not joined yet":** a `users` document that has not signed up and whose invitation is live. That is `listedRosterUsers` with
the ids of `userEmails` as `claimedEmails`: **null when that read failed**, never an empty list. The form does not read `invitations`, and every
member of the company may read `userEmails` (`firestore.rules` :980).

1. RULES`/DeadlinePeopleRules.kt` (new): the wrapper.
2. DATA`/DeadlinesData.kt` :280 `formChoices`: its answer replaces `rosterPeople`, `rosterSegments`, `staffTradeLabels` and the sort
   for the people (:282 to :291); the trades stay. The comment :273 to :279 is rewritten.
3. The inputs, one answer of each when the form opens, no new listener: `org.users`, `org.operatives`, `org.managers`, `org.bookings`,
   `org.managerBookings`, `org.tasks` (DATA`/OrganizationData.kt` :446, :289, :290, :684, :685, :698) and `claimedEmailsOf(listener, organizationId)`
   (DATA`/JobVisibilityData.kt` :138, null as above). The class has `org`, `listener`, `session` and `jobId`, so
   UI`/deadlines/DeadlinesViewModel.kt` :201 stays as it is. The shared bookings are what the phone holds, as on the iPhone: do not ask
   for the whole history. A list that has not come yet or failed must never read as "nobody on this job": wait for it as the
   form's other reads do, else "Couldn't load the rules — try again".
4. DATA`/DeadlineEditor.kt` :52 `DeadlinePerson`: `line` is the `subtitle`; new `isLive: Boolean = false` (kept in the page's saved state,
   so a default).
5. UI`/deadlines/DeadlineEditController.kt` :334 and :352 ask it; :364 to :371: people already on the deadline who are not in the answer
   stay added at the end, as today.
6. UI`/deadlines/DeadlineEditScreens.kt` :205 to :235 (one person's row is `PersonLine` since `ready-1181`: use it in both): two groups with the iPhone's words and "Select all live users" / "Clear live"; the
   search is over the second group only. New words in `strings_deadline_edit.xml`; "No people available to assign yet." is there.

Tests: RULETEST`/DeadlinePeopleRulesTest.kt` (new; on the job by booking, by manager booking, by task, invited and not joined, the
`userEmails` read failed, inactive, nobody on the job). DATAEMU`/TasksDataTest.kt` :395 `theDeadlineFormsChoices`: the rule's order and
lines. JVM`/deadlines/DeadlineEditControllerTest.kt` (the choices are made at :90): select all, clear, a person kept who is not in the
list. UITEST`/deadlines/DeadlineChangeScreensTest.kt` with `DeadlineSample.kt` :82: both groups, the button's two words, the search, each
phone condition.

Rows: #600 (point (3) closed, the rest stays), P631, P632, A43.

## 8. Resend sends the same open invitation (P694): nothing left to do
`pickOpenInvitation` since 1.178.0: DATA`/SignUpEmail.kt` `SignUpEmailResender`, with "Resend sign-up email" on Edit user and the envelope on
Manage users. Nothing is written, so the first email's link keeps working. The words of #685 and P694 say that the owner chose it.
The iPhone still writes a new invitation each time (`Views/ManageUsersView.swift` :1203): an iOS chat.

## 9. The delete words (P483): no code
**1.181.0, G.** "Delete Sam Lee? Their bookings from today on are removed; past ones stay. This cannot be undone." comes from
`deleteUserQuestion`, which Android shows whole on Edit user, Manage users and Operatives (RULES`/UserDeleteRules.kt` :195,
UI`/people/DeleteQuestionDialog.kt`), so the new words come with the sync.

iPhone: its own sentences, `Views/ManageUsersView.swift` :211 to :230 and :1491 to :1496, `Views/OperativesView.swift` :534 and :1044.

1. Check that the rule still needs only the first name and surname (:195 sends those).
2. UI`/people/DeleteQuestionDialog.kt` :23: if title and message are now one sentence, an empty title must not leave a gap.

Tests: RULETEST`/UserDeleteRulesTest.kt` :71 follows the contract by itself. A longer question under each phone
condition is on `ready-1181` (`aLongDeleteQuestionStaysUsableUnderEachCondition`). The sentences in `PeopleContentTest.kt` and `EditUserContentTest.kt` are samples: leave them.

Rows: #384, #460, P483, #910.

## 10. The other line managers' notice (P671) and the grey "Generate Timesheet" (P765)
### 10a. P671: the notice opens the signed timesheet
**1.181.0, F.** `timesheetSignedNotices` gives the other line managers' rows since 1.178.0. Its switch `otherLineManagersOpenSheet` **goes away**:
every row opens its sheet. Wait for 1.181.0, or the same lines are changed twice.

iPhone: `Core/NotificationService.swift` :1521, :1540 and :1477 `notifyLineManagerPeerAction`: it writes the row but names no sheet.

1. RULES`/TimesheetCounterSignRules.kt` :151 and :167: the argument goes, and its words at :143.
2. DATA`/TimesheetSignedNotices.kt` :82, :83: the switch goes. :86: the filter on `type` goes, every row is written; :76 (`type`) goes with
   it. The comment :48 to :50 is rewritten.
3. The tap: `notificationDestination` decides (UI`/notifications/NotificationsInboxScreen.kt` :141, DATA`/PushTapResolver.kt`). Check with one
   test that a `line_manager_peer_update` row that names a sheet opens Review timesheet: written on `ready-1181` (`AccountWrappersTest`).
   **One about a leave decision does not open leave today**, here or on the iPhone; the website does open it. Its row names nobody, and
   Android passes the row's own `userId` instead, the line manager it was sent to (RULES`/AccountRules.kt` :352; iPhone
   `Navigation/NotificationDeepLink.swift` :31), so the rule opens the signed timesheets. Known issue #1320, web proposal P830. **Leave
   that line alone until P830 is in the rulebook:** a timesheet signed on an iPhone opens the right list only because of it.

Tests: DATATEST`/TimesheetSignedNotifierTest.kt` :66 `theOtherLineManagersRowsAreNotWrittenYet` becomes "each is told once, and the row names
the sheet"; :71 `nobodyIsToldWhenTheRuleHasNoRowForThePerson`: they signed it themself, so only the others are told.
RULETEST`/TimesheetCounterSignRulesTest.kt` :176 follows the contract; DATAEMU`/ManagerTimesheetRulesEmulatorTest.kt` :265: the security
rules take the row.

### 10b. P765: a grey "Generate Timesheet" says why
**1.181.0, F.** `timesheetGenerateButton`: expected to say whether it may be pressed, and the line under it when not.

iPhone: `Views/InvoicingView.swift` :3779 to :3806, four lines that never speak of a change.

1. RULES`/OwnTimesheetDocumentRules.kt` :18: the new wrapper in the place of `timesheetGenerateLockedText`.
2. DATA`/OwnTimesheetDocuments.kt` :69 `offer()`: the greys with no line today are :75 and :79 (the bookings are not read yet), :85 (changed
   since signed, or late extras) and :88 (the signed copy is being built again). :85 and :86 become one question to the rule, with
   `labour.change`. :75, :79 and :88 get a line only if the rule has one for them.
3. UI`/pay/OwnDocumentParts.kt` :210 draws `Locked.message` already: no change.

Tests: RULETEST`/OwnTimesheetDocumentRulesTest.kt` :36. DATATEST`/OwnTimesheetDocumentsTest.kt` :117, :125 and :138 ("no line" today).
UITEST`/pay/OwnDocumentContentTest.kt` :132: after a change the line stands there, each phone condition.

Rows: #152 (4), P671, #699, P765, A65, A67; #152 and A67 with A's sentence on P778.

## 11. Whose rate Edit user starts from (P811): never another company's
**1.181.0, G.** `payEditorStartingValues(person, profile, { privatePay, organizationId })`. The whole question is in
`docs/reports/WEB_PROMPT_P811.md`. Until then Android shows no pay for such a person on Edit user (`people-1179`); the page behind
"View full profile" still shows the rate on their account, as the website and the iPhone do.

iPhone: `Core/Rulebook+PayPrivacy.swift` :427 `payEditorRecord`, for Edit user, the person's page and the pay-rate notice alike.

1. RULES`/PeopleRules.kt` :137: `organizationId` goes along. With only one company told, the rule can know the person's own company only
   from `person.organizationId`, as `organizationPayPerson` does.
2. **So the person passed must name their own company.** For the signed-in person in a second company the row's `organizationId` is the
   open one: pass `homeOrganizationOf(stored)` in its place, as DATA`/UserEditor.kt` :392 does. Both callers: DATA`/EditUserPay.kt` :197 and
   DATA`/PeopleData.kt` :599.
3. DATA`/EditUserPay.kt` :201 `read`: with no pay record here it goes back to the account (`person`), so the other company's employment type
   would still show. It must be read from the rule's `record` there too. The comment :78 to :81 is rewritten.
4. DATA`/EditUserData.kt` :511 `takeUnless { people.visiting }` and :523 `ProfilePay.Hidden`: go, with their comments (:304, :508). The pay shows
   again, and with private pay off the sentence "Change this in Sam's own company." beside it (`elsewhereMessage`, built).
5. DATA`/PayRateNotice.kt` :101 lays pay over with `overlayPayProfiles`, and with private pay off (:65) takes the rows as read, so a rate
   of the other company counts as one here. It should ask `payEditorStartingValues` for each person (in trips), or the notice and
   the page disagree. Check first what 1.181.0 says of the notice.

**To check in 1.181.0:** (a) the employment type of somebody with no pay record here. A missing one reads as self-employed
(`normalizeEmploymentType`), and `payRateRequiredError` is asked before every Save: an admin who changes only the line manager of such a
person would be asked for a rate first. (b) With private pay off, is the rate left out, or shown to read as today?

Tests: RULETEST`/PeopleRulesTest.kt` :157 to :165 with the contract's new samples. DATAEMU`/PeopleDataTest.kt` :223
`aVisitorsPageShowsNoPayWithPrivatePayOnOrOff` makes way for the test kept in the prompt, with two more (no record here; a record
without a rate); :206, :263 and :272 say "no pay" today. `UserEditorRulesEmulatorTest.kt` :226: the first rate typed here writes **one** row of
history, not two. DATATEST`/UserEditorHomeCompanyTest.kt`, `PayRateNoticeBuilderTest.kt`: a rate at the other company is no rate here.
UITEST`/people/EditUserContentTest.kt` :608 `anotherCompanysPersonShowsOnlyWhatThisCompanyKeeps`.

Rows: #877 (VAT and UTR and Change Super Admin stay with the owner), P811, A56.

---

# 1.182.0: after the owner has published the Firestore rules

**D, branch `audit-change-1182`: 5, then 6.** D starts from C merged (both change the form that makes an audit) and alone has DATA`/SiteAuditSender.kt`,
`SiteAuditDraftStore.kt`, `SiteAuditData.kt`, UI`/site/SiteAuditScreens.kt`, `SiteAuditCreateController.kt` and `SiteAuditCreateScreens.kt`, and the rows
`rows-settings.md` (#694, #695, P701, P702) and `audit-photos.md` (A53).

**Order: the owner publishes the rules, then 1.182.0 is synced, then this is released.** Against the old rules a save could be refused.

Two more parts of 1.182.0 [Likely, read from their names only]; look at both after the sync:
- **Own manager bookings**, #733: somebody moved from manager to operative during a pay run. `bookingQueryPlan` decides which bookings
  are asked for, so Android should follow with the sync. DATATEST`/OperativeSheetReadsTest.kt` :101 has today's answer as a stand-in.
- **Deadlines**, #605 (P635): the server takes a change of a deadline only from staff. Nothing to build; DATAEMU`/DeadlineRulesEmulatorTest.kt`
  runs web's rules and shows whether Android's saves still pass.

## 5. Who may hide an audit from operatives (P701): admins and managers
**1.182.0, D.** `canSetSiteAuditVisibility`.

iPhone: `Core/UserStore.swift` :2239 `canManageSiteAuditOperativeVisibility`; the switch is drawn only for them
(`Views/SiteAudit/SiteAuditRevampViews.swift` :293 to :318); anybody else's audit is always visible (`Views/SiteAuditView.swift` :1497).

1. RULES`/SiteAuditAccessRules.kt` (new, also used by 6): the wrapper.
2. DATA`/SiteAuditDraftStore.kt` :53 `SiteAuditDraft`: `visibleToOperatives: Boolean = true` (a default, so drafts already on phones
   still open).
3. DATA`/SiteAuditSender.kt` :390: `JsonPrimitive(draft.visibleToOperatives)`. Before the write (:353) ask the rule again: a draft can wait
   on the phone while the person loses the right. "No" writes true, as the iPhone; no answer = not sent yet.
4. UI`/site/SiteAuditCreateController.kt` `load` (:223): ask it once with `session.user`; the page's state carries it.
5. UI`/site/SiteAuditCreateScreens.kt` :586 to :596: a switch for those who may; nothing at all for others, as the iPhone (today
   everybody sees the line). The words `site_audit_visible` and `site_audit_visible_note` are already the iPhone's.

Tests: RULETEST`/SiteAuditAccessRulesTest.kt` (new; admin, manager, manager in operative mode, operative). DATATEST`/SiteAuditSenderTest.kt`
:179: false is written when it was turned off, true when the person may not. `SiteAuditDraftStoreTest.kt`: a draft written before this
field opens as visible. JVM and UITEST: the switch is there or not; off survives Android closing the app.

Rows: #695, P701, A53.

## 6. Changing a saved audit (P702): admins, managers and its author; nobody deletes one
**1.182.0, D.** `canEditSiteAudit`, and `siteAuditEditFields({ auditId, stored, opened, next, user })`: only what this person changed since they
opened the audit, laid over the audit as it is stored now. Write with `siteAuditWriteFields(stored, fields)`.

iPhone: `Views/SiteAuditView.swift` :222 `canEditSiteAudit`; on the audit's page (:2194 to :2217) the card opens the form and "Edit Site
Audit" stands beside Share; the form is the one that makes an audit, with the job locked (:2283 to :2297), filled at :1096; the id,
created moment, maker and each item's photo stay (:1491 to :1496); **online only**: "Connect to the internet to update this audit."
(:1476); a longer title already stored passes (:1481).

1. RULES`/SiteAuditAccessRules.kt`: both wrappers (`siteAuditWriteFields` is in RULES`/SiteAuditRules.kt` :83). If there is a rule for what is
   missing in an audit, DATA`/SiteAuditSender.kt` :220 `problem()` asks it instead of the personal audit's.
2. DATA`/SiteAuditData.kt` :73 `SiteAuditView`: `canEdit`, asked in `siteAuditViews` (:244) for each audit. No answer: no button.
3. DATA`/SiteAuditDraftStore.kt` :30 and :53: a draft of a saved audit. `SiteAuditDraftItem.imageUrl` is there: a saved photo is an
   item with a link and no file (`photo = ""`); `SiteAuditDraft` needs the audit **as this person opened it** (`opened: JsonObject? = null`),
   whole, because the rule compares with it. Such a draft is kept only for the page Android closed, never in the list of drafts
   (`drafts()`, sender :209).
4. DATA`/SiteAuditSender.kt`: a separate `update(session, draft)` beside `submit` (:243), not a flag in `write` (:353). It uploads only items
   with a new photo, then one transaction: read the audit **fresh**; gone = `EDIT_OF_MISSING_DOCUMENT_MESSAGE`; ask `canEditSiteAudit` on
   it as stored now; `siteAuditEditFields` with `stored`, `opened` and `next`; `siteAuditWriteFields(stored, fields)`; write only what it answers.
   `dateKey` goes along **only when the date was changed**. Two people who change one audit then keep both changes.
5. UI`/site/SiteAuditCreateController.kt` :217 `open`: a third way in, an audit id. The job is locked; an item without a file shows its
   stored photo and is not "missing a photo" at `saveItem` (:343). `ui.sent` says "Changes saved", and there is no Discard.
6. UI`/site/SiteAuditScreens.kt` :699 `SiteAuditDetailContent`: `onEdit`; "Edit Site Audit" beside Share (`ShareReportRow`, :791) and the card
   opens the form too (`AuditCard`, :617, takes `onClick` already). UI`/site/SiteAuditCreateScreens.kt`: title, and the job without its picker.
7. No Delete anywhere. There is none today: a test keeps it so.

Tests: RULETEST`/SiteAuditAccessRulesTest.kt`: admin, manager, author, another operative; the contract's samples of `siteAuditEditFields`.
DATATEST`/SiteAuditSenderTest.kt`: kept photos are not uploaded again and keep their links; maker and created moment stay; one new photo
goes up; **somebody else's change since it was opened stays**; `dateKey` only with a new date; gone, no longer allowed, offline and no
answer write nothing. JVM: the form opens filled, the job cannot be changed, a changed title is saved, Android closing the app keeps
the changes and what it was opened with. UITEST`/site/SiteAuditContentTest.kt`: the button only for those who may, no Delete, each phone
condition. One emulator test against web's new security rules: the author, a manager, another operative.

Rows: #694, P702, A53.

---

# 1.183.0
P110 (A47), P111 (e) (A71), P709 and P710 (A54), P776 (A56) and P812 (#1020: Android passes the company's accounts). The steps are in
`LAST_14.md` beside this page. No names yet.

---

## Before each branch is handed in
The six guard scripts, `python3 scripts/apply-doc-rows.py --check`, `git diff --check`, and `git merge-tree` with the other five.
The iPhone still differs on 1, 3 (which entry), 4, 7 (only if the rule differs from it), 8, 9, 10 and 11: those are for an iOS chat.
