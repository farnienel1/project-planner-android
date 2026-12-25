# People: Manage users, Edit user, Managers and Operatives (A55, A56, A58) after 1.178.0
Read only; nothing here is built. Line numbers: branch `ready-people`. **All of it is in rulebook 1.178.0** (in Android's mirror since 25 Dec); sections 2 to 5 were first planned for 1.179.0. Web was at 1.176.0 when this was written, so **the names below are web's plan: take each function's input and answer from the merged RULEBOOK.md and `canonical-manifest.json` first**. No function, or no answer: "Couldn't load the rules — try again", never our own version.
Short paths: DATA = `core/data/src/main/java/us/projectplanner/android/data`, UI = `app/src/main/java/us/projectplanner/android/ui/people`, RULES = `core/rulebook/src/main/java/us/projectplanner/android/rulebook`.

## 1. 1.178.0: `peopleSearch`, `peopleFilter`, `PEOPLE_FILTER_SHEETS`, `peopleFilterLine` (P350, #251)
1. `RULES/PeopleRules.kt`:168 (end of file): one wrapper each. Null = no answer.
2. `UI/PeopleViewModels.kt`
   - `RosterUi` :81 and `RosterViewModel` :222: `search`, `filterField`, `filterText`, the sheet's fields and the "Filter: …" line. The rule is asked over the chosen segment's people; the three counts stay for everybody. `startAgain` :259 empties all three.
   - `ManageUsersViewModel.present` :363 becomes `suspend` (`combine(...)` then `mapLatest`) and takes `search`; `showTab` :347 and `startAgain` :357 empty it.
3. `UI/PeopleScreens.kt`
   - `RosterContent` :169. Operatives only: the search box "Search operatives by name", 12 under `SegmentCapsule` :201. Both pages: a filter button in `actions` :193, beside "+" on Operatives. A set filter: the line `peopleFilterLine` gives, with "Clear", on a white card with corners 14, first in the list.
   - `rosterEmptyTitle` :216: `No matches for "…"` over "Try another spelling, first name, surname, or email.", with a magnifier tile.
   - `ManageUsersContent` :517: the box under `StatusChips` :558 for an administrator, above them in Manage Operatives; words by tab ("Search admins by name", "Search managers by name", "Search operatives by name"). The count in the title :556 and "n people" :582 follow the search.
   - The box is a navy one, as on the iPhone; `SearchField` of `MaterialsScreens.kt` is the light one.
4. New `UI/PeopleFilterSheet.kt`: the fields of `PEOPLE_FILTER_SHEETS` with a tick, the text, Done. Titles: "Filter" (Operatives), "Filter Managers".
5. Start Date and Qualifications stand on the `operatives` row, not on the account. `DATA/PeopleData.kt`: `buildPeople` :374 (`RosterRow` :61, `rosterLists` :281) does not carry that row; `org.operatives` is there. Pass it only if the function asks for it.
6. **Day Rate:** the iPhone's filter does not ask who may see pay. Build it only if the merged rule leaves people out by `canViewPersonPay`; else leave that field off and tell the owner.
7. Ask at the merge which app web followed: best match first (iPhone) or by name (website); each word on its own or as one piece; the phone number on the account only or on the `operatives` row too; whether Managers gets a search box.

Tests: `core/rulebook` `PeopleRulesTest` (emulator): `everyWordMustMatch`, `aNameThatStartsWithItComesFirst`, `aPhoneNumberIsFound`, `eachFilterField`, and web's fixture cases. New JVM `PeopleSearchTest`: `aNewTabEmptiesTheSearch`, `countsStayForEverybody`, `noAnswerIsNotTheWholeList`. `PeopleContentTest`: box, clear, no matches, sheet, a long name, `showUnderEachCondition`.

## 2. 1.178.0: `personRosterRowsReadPlan`, `personRosterRowBelongs`, `personRosterRowLink` (P480, #380)
1. `RULES/UserDeleteRules.kt`:214 (end): the three wrappers.
2. `DATA/UserDeleter.kt`
   - `perform`, the two `rowsOnEmail` reads for `operatives` and `managers`: read what the plan says (by email, by the row's own id, by `linkedUserId` / `userId` / `uid`), join by document id, keep the rows `personRosterRowBelongs` accepts. A read that fails still stops the delete.
   - `rosterRow`: its Kotlin link (`linkedUserId`, else `userId`, else `uid`) becomes `personRosterRowLink`. `rowsOnEmail` goes; `emailQueryValues` and `idSpellings` too where the plan gives the spellings (bookings still use `idSpellings`).
   - Take out the comment on #380.
3. `DATA/UserDeleteReads.kt`: `query` :39 takes one field with many values already; a row filed under the person's own id needs `document` :33. An Operatives manager may be refused the `managers` reads: follow the plan, do not guess.

Tests: `UserDeleteRulesTest` (emulator, web's cases), `UserDeleterTest` (JVM): `aRowLinkedByAccountGoesToo`, `aLinkedRowOnSomebodyElsesEmailStays`, `aRowFiledUnderTheirOwnIdGoes`, `aFailedReadDeletesNothing`.

## 3. 1.178.0: `operativeDeletedNotice` (P481, #381)
`DATA/UserDeleter.kt`, just before `UserDeleteResult.Deleted(notice)` :256: the rule with the person as they were BEFORE the delete; null = no notice. Then the way `WarningDismissals.tell` does it (`DATA/WarningDismissals.kt`, `tell`): `companyActivityRecipients` for the administrators, `notificationDocumentId` from the notice's `dedupeKey`, `notices.companyActivity`. Best effort: a notice that fails never turns a delete into a failure. `UserDeleter`'s constructor gets that writer: tell `UserDeleterTest`.
Tests: `UserDeleteRulesTest` (an operative, a manager, an administrator, no name), `UserDeleterTest`: `theAdministratorsAreToldOnce`, `nobodyIsToldAboutAManager`, `aFailedNoticeStillDeletes`.

## 4. 1.178.0: `deleteUserQuestion` (P483, P540; #384, #460)
**As merged it takes the person only and says nothing about bookings** (the website's words; the iPhone's differ, with the owner). So the count in step 1, the wait in step 4 and the tests that name bookings fall away.
1. The wrapper in `RULES/UserDeleteRules.kt`. Its count needs the person's bookings: the reads in `UserDeleter.perform` (labour and site) move to a function both use, so the alert counts what the delete takes.
2. `UI/ManageUsersDeleteController.kt`: `RowDeleteTarget` gets `question`; `chooseDelete` asks for it before the alert opens. `UI/PeopleScreens.kt` `RowDeleteDialogs` :464 shows it in place of `manage_users_delete_message`.
3. `UI/EditUserController.kt` (`confirmDelete`) and `UI/EditUserScreen.kt`, `EditUserDialogs` (`edit_user_delete_message`, :784): the same sentence. Both string resources go.
4. While the bookings are read the Delete row waits; no answer: the rules line, and no Delete.

Tests: `UserDeleteRulesTest` (none, one, many; manager, operative), `ManageUsersDeleteControllerTest`: `theQuestionNamesTheBookings`, `noAnswerAsksNothingAndDeletesNothing`, `EditUserControllerTest`, and both alerts in `PeopleContentTest` / `EditUserContentTest`.

## 5. 1.178.0: `pickOpenInvitation` (P694, #685)
1. The wrapper in `RULES/AddUserRules.kt`. The invitations are read as the delete reads them: `invitationListConstraints`, `UserDeleteReads.query`, `invitationReadErrorIsSkippable`.
2. Sending: `UserAdder.resendSetupEmail(UnsentInvite)` (`DATA/AddUserData.kt`:507) sends an open invitation's email already. The iPhone makes a NEW invitation each time and closes the old ones; web sends the open one again. Follow the merged rule.
3. `UI/AccountActions.kt`, `accountActionRows` :308: the row "Resend sign-up email (verification code)" / "Resend verification email", with "They have not finished setting a password yet. Resend the invitation email so they receive a new code and setup link."
4. `UI/PeopleScreens.kt`, `ManageUserRow` :800: the blue envelope where the password key stands (:824) for somebody who has not set a password. The key's code is the pattern: `ManageUsersResetController`, `ResetKey` :447 and the "Email" alert.

Tests: `AddUserRulesTest` (emulator, web's cases: used, two open, none), `AccountActionsControllerTest`, `ManageUsersResetControllerTest`, `PeopleContentTest` (envelope, never beside the key).

## 6. Order and what stays open
- 1.178.0 is synced. Section 1 on its own branch; sections 2 to 4 together (all touch `UserDeleter.kt`); section 5 on its own.
- A58 can be ✅ after section 1, once the tests ran on a phone, the review is done and #910 (the iPhone's swipe Delete on Operatives) is answered or accepted.
- A55 after sections 1 to 5: only P796 / #878 (a person whose own company is another one).
- A56 after sections 2 to 5: P776 (another person's email), P778 ("1,250"), P796, P779 and P730, and #911.
