# Web and iOS prompt: Android proposals P76 and P77

Written 9 Dec 2026 from the Android chat, after wave 3 slice 3C1b (the leave clash gate, PR #57) and A22 Delete my account (PR #60). Checked against Android `main` (a2edaa7), the packed rulebook 1.122.2, web `d0cb6ea` (also 1.122.2) and iOS `e08f711`. None of the exports proposed below exists in web `lib/canonical` or in Android's `canonical-manifest.json` yet.

## For you (5 lines)

1. Send this **after** `WEB_PROMPT_P60_P74.md` PART A, or add it to the same web chat when that one finishes. Nothing here blocks Android today.
2. Open a **web** chat in `project-planner-web` and paste **PART A**. It will stop and ask you up to seven plain questions (listed at the end of PART A). Let it finish, get its independent review, and merge it when green.
3. Open an **iOS** chat in `project-planner-ios` and paste **PART B**. Section 1 asks you two yes/no questions first; section 2 waits for PART A's release.
4. When web reports the new rulebook version, type `rulebook <VERSION> merged` in the Android chat. Android syncs it in its own "Sync rulebook <VERSION>" PR.
5. Android keeps known issues #60 and #62 open until this ships.

## What was checked and left out

- **P60, P61, P72–P75**: already in `WEB_PROMPT_P60_P74.md`.
- **P48**: replaced by P77 (Android now calls the same web route as iOS).
- Parts of #60 and #62 that are not rules (no haptic, owner Q23; the gate page opening full screen; the terms gate's missing Switch organisation) are not proposals.
- #60 (1) and #62 (4) (Android stops when the rulebook does not answer) stay on Android by AGENTS.md rule 3; PART B section 1 asks whether iOS should do the same.

---

## PART A — paste into the web chat

```text
Task: one small rulebook release with two proposals from the Android chat (P76, P77). Both are rules that web decides today in app code (lib/scheduling, lib/account, components/settings) and iOS decides in Swift, so Android cannot build them without a third copy.

CONTEXT
- The Android app (project-planner-android) runs the packed rulebook (lib/canonical → dist/canonical-business.js) through RulebookEngine, the twin of iOS CanonicalBusinessEngine.swift. It never writes a business rule in Kotlin, not even as a stopgap. Until these ship, Android follows web's app code or shows the server's own sentence.
- Android and iOS are read only from here. Do not change either repo. Write the iOS hand-off with npm run rulebook:handoff as usual.
- Rulebook version bump (minor) with a changelog entry in docs/RULEBOOK.md.

RULES FOR THIS JOB
- Keep behaviour identical to the iPhone today. Where web already does the same thing differently, STOP and ask the owner (plain English, one question per difference). The differences already found are listed under OWNER QUESTIONS below; do not pick an answer yourself.
- Before adding a function, search lib/canonical for one that already does it; reuse it if so and say so. Known ones to reuse: bookingLeaveConflicts, resolveBookingPerson, bookingIdsForPerson, leaveHalfDayLabel (see P76 — not a drop-in), accountDeletionPath, ACCOUNT_HANDOVER_REQUIRED_MESSAGE, ACCOUNT_DELETE_WITH_COMPANY_MESSAGE, ORGANIZATION_DELETE_CONFIRMATION, organizationDeleteConfirmationError, isPlatformOwnerEmail / PLATFORM_OWNER_EMAIL, offlineAvailability / OFFLINE_ACTIONS, rememberedOrganizationSurvivesSignOut, shouldClearRememberedOrganization.
- Plain JSON in and out. Days YYYY-MM-DD, moments ISO-8601 UTC or epoch ms, the organisation's IANA zone (never the device's). No Intl / toLocale text: use englishText.ts.
- Own branch, independent review, build:canonical, manifest updated, contract fixtures in cross-platform-contract.json, tests in canonical.test.ts. Do not merge without the owner.

ITEMS

P76 — Edit booking's leave clash rows (Android known issue #60)
Two pieces around bookingLeaveConflicts are written in app code on every platform:
(a) The row's detail "Annual leave booked · Full day". Web lib/scheduling/leaveConflicts.ts leaveConflictDetail (about L62), iOS BookingLeaveConflict.detail (Core/Rulebook+BookingLeaveConflicts.swift about L30) and Android (a "Full day" string resource) each write `${label} · ${slot}` with FULL DAY worded "Full day" and AM / PM left bare. leaveHalfDayLabel already exists but is not a drop-in: it says "Full day" for a full day but adds the half's clock range for AM / PM ("AM 07:30–11:45"), where all three apps show the bare "AM" / "PM". Add leaveConflictDetail(row) (or a `detail` field on each bookingLeaveConflicts row), same words as today.
(b) The `people` entry for a stored booking person id. Web leaveCheckPersonForBookingId (leaveConflicts.ts about L73) and Android use resolveBookingPerson + bookingIdsForPerson: userId = the resolved accountId. iOS BookingLeaveConflictInputs.person(operativeId:operatives:users:) (same Swift file, about L84) also uses bookingIdsForPerson, but takes userId as the Operatives row's linkedUserId first, then the users row on the row's email, then the users row with the stored id (about L100). So an Operatives row linked to an account only by linkedUserId (different email) finds that account's leave on iOS, not on web or Android. The rulebook's BookingPersonInput operatives carry id, email and an optional name, no linkedUserId. Add one leaveCheckPerson(storedId, input) → { id, userId, operativeIds, email } that all three call (with linkedUserId on the operatives rows if the owner says iOS's match is the rule — OWNER QUESTION 1).

P77 — Delete my account's client side (Android known issue #62)
Web's route app/api/account/delete/route.ts is the server side and stays as it is. The client side is web-only on web (lib/account/requestAccountDelete.ts, components/settings/DeleteAccountDialog.tsx, ACCOUNT_DELETE_COPY in lib/account/accountDelete.ts) and Swift-only on iOS (Core/AccountDeletionClient.swift, Views/DeleteMyAccountView.swift). Add:
(a) "account.delete" to OFFLINE_ACTIONS as onlineOnly. offlineAvailability already answers onlineOnly for an unknown id; listing it makes the answer deliberate.
(b) One reader of the route's answer, e.g. accountDeleteResponse({ status, body, passwordConfirmedLocally, bearerTokenAttached }) → { outcome: 'deleted' | 'handover_required' | 'company_delete_required' | 'refused', message, handover?: { orgId, orgName }, orgs?: [{ orgId, orgName }] }. Note the shapes: the handover 409 carries orgId / orgName at the top level; the company 409 carries orgs[]. Today iOS AccountDeletionClient.interpret (about L465) needs body.ok === true for a 200 and rewrites: 401 "Password is incorrect." → "That password was not accepted." (or "The account could not be deleted." when Firebase had just accepted the password); 401 "Sign in required" or empty → "You need to sign in again." (or "The account could not be deleted." when a token was sent); 403 → the server's sentence; 429 → "Try again later."; 501 → "The delete could not be completed."; the retired 409 sole_admin → its own sentence (soleAdminMessage). Web's requestAccountDelete treats any 2xx as deleted and shows the server's error for everything else. OWNER QUESTION 2.
(c) Whether an unclear answer means the account may already be gone, and what proves it. iOS (ambiguousDeleteFailure about L412, promoteIfAuthIsGone about L346, sessionAfterFailure about L390, sessionEnded about L376) treats a timeout, a 502, "The account could not be deleted." and a wrong-password 401 as unclear, then asks Firebase (user reload, then token refresh); user-not-found, invalid-credential or user-token-expired means gone, and it finishes as deleted and signs out. Web does no such check. If the owner says yes (OWNER QUESTION 3), export the decision (e.g. accountDeleteFailureIsUnclear(outcome, status) and accountDeleteSessionGone({ reload, token }) on plain error codes such as "user-not-found"), not the Firebase calls.
(d) The check before anything is sent, e.g. accountDeleteRequestError({ typedConfirmation, password, email }) → message or null. iOS preflight (about L454): the support account (isProtectedSupportEmail, the same address as PLATFORM_OWNER_EMAIL) is refused with "info@projectplanner.us cannot delete this account."; then "DELETE" must match exactly (no trim) and a password of only spaces counts as empty. Web's dialog trims the typed word, accepts any non-empty password and does not check the support account (the route refuses it with 403 "The owner account cannot be deleted." via ownerAccountDeleteBlock / isPlatformOwnerEmail). Reuse isPlatformOwnerEmail. OWNER QUESTION 4.
(e) The page's words as exports: the three consequences (ACCOUNT_DELETE_COPY.body on web; the same three sentences typed in Swift in DeleteMyAccountView.swift about L28–30) and the client messages. iOS: "Type DELETE and enter your current password.", "That password was not accepted.", "You need to sign in again.", "The account could not be deleted.", "The delete timed out. Try again.", "Try again later.", "The delete could not be completed.", "That request was not accepted." (AccountDeletionClient.swift about L55–63). Web's dialog says "Type DELETE and enter your password to delete your account." and, after a failed Firebase reauth, "Password is incorrect.". OWNER QUESTION 5.
(f) What a client clears after a deletion. iOS finishDeletedLogin (about L427) clears the remembered organisation (cached_organizationId / cached_organizationName) and the phone's store for that user, then signs out. Android clears its offline queue, signs out and leaves the remembered organisation to rememberedOrganizationSurvivesSignOut, then shouldClearRememberedOrganization at the next sign-in. If the owner says a deleted account's remembered organisation is always cleared (OWNER QUESTION 6), say so in the rule (e.g. a flag on the sign-out rule), so every client reads it the same.
(g) One request time limit. iOS uses 20 seconds for the whole request (requestTimeout, about L65) and words a timeout "The delete timed out. Try again."; web sets none. Export the number if the owner wants one limit everywhere (OWNER QUESTION 7).

OWNER QUESTIONS (ask each in plain English, one at a time; build only what he answers)
1. P76: when an Operatives row is linked to a login by linkedUserId but has a different email, should the leave check look for leave filed under that login too (as the iPhone does), or not (as the website does today)?
2. P77: when the delete is refused, should every app show the server's own sentence (website today), or the iPhone's shorter sentences ("That password was not accepted.", "Try again later.", "The delete could not be completed."…)?
3. P77: when the answer is unclear (timeout, a 502, a wrong-password answer after the password was just accepted), should the app check whether the login is already gone and, if it is, treat the account as deleted (iPhone), or show the failure (website)?
4. P77: should "DELETE" have to be typed exactly (iPhone) or with spaces allowed around it (website), and should a password of only spaces count as empty (iPhone)? Should the app refuse the support account before sending (iPhone), or leave that to the server (website)?
5. P77: which sentence should the page show when DELETE or the password is missing: "Type DELETE and enter your current password." (iPhone) or "Type DELETE and enter your password to delete your account." (website)?
6. P77: after an account is deleted, should the phone always forget the remembered company (iPhone), or follow the normal sign-out rule (Android today)?
7. P77: should every app give up after 20 seconds (iPhone), or wait as long as the browser does (website)?

REPORT BACK: PR link, new version, the exports added, the existing exports reused, the owner's answers, any web/iOS difference you stopped on.
```

---

## PART B — paste into the iOS chat

```text
Task: (section 1) two questions for the owner and, where he says yes, small iOS fixes that need nothing from web; (section 2) once web ships the release for Android proposals P76 and P77, switch the Swift copies to it. Own branch and PR per section, this repo's normal process, independent review, no merge without the owner.

Rules: nothing the user sees changes unless named below or answered by the owner in web's release. If the engine has no answer, show "Couldn't load the rules — try again" or hide the item; never fall back to the old Swift.

SECTION 1 — ask the owner first (one plain-English question each), then fix what he approves

1. Leave check with no rulebook answer. Core/Rulebook+BookingLeaveConflicts.swift BookingLeaveConflictInputs.conflicts (about L164) returns `CanonicalBusinessEngine.bookingLeaveConflicts(input) ?? []`, so when the script does not answer the booking saves as if there were no leave. Android saves nothing and shows "Couldn't load the rules — try again". Question: should the iPhone also stop the save when the rules don't answer? Fix (if approved): return nil from conflicts and have every caller (Edit booking, Book labour, My Schedule) show the message and save nothing.
2. Delete my account with no rulebook answer. Views/DeleteMyAccountView.swift loadDeletionPath (about L167) reads `accountDeletionPath(...) ?? .delete`, so when the script does not answer the page offers the delete (the server still decides). Android shows "Couldn't load the rules — try again" and no button. Question: should the iPhone do the same? Fix (if approved): show the message and hide the button when the answer is nil (keep the gates' behaviour, where no roster is loaded and the server decides).

SECTION 2 — after web's release (read web docs/ios-handoff/LATEST.md for <VERSION>)

1. Sync in its own "Sync rulebook <VERSION>" PR (scripts/sync-rulebook-from-web.sh); rulebook-guard must pass.
2. Add a CanonicalBusinessEngine wrapper for each new export. Run old and new side by side on every new contract fixture and list each difference; stop on any the hand-off does not name.
3. Switch and delete the Swift copy:
   - P76: BookingLeaveConflict.detail uses the new detail export; BookingLeaveConflictInputs.person(operativeId:operatives:users:) uses leaveCheckPerson (and check BookingConflictRowsView.swift's person(operativeIds:userIds:email:), about L436, against it).
   - P77: AccountDeletionClient — preflight uses accountDeleteRequestError; interpret / unauthorized use accountDeleteResponse; ambiguousDeleteFailure / sessionAfterFailure / sessionEnded use the unclear-answer exports (if the owner kept the check); the message constants, requestTimeout and DeleteMyAccountView's three consequence sentences use the exported text; finishDeletedLogin follows the exported clear-after-delete rule. "account.delete" reads offlineAvailability.
4. Prove it: build and tests green; contract fixtures pass; screenshots before/after of "Check these days" (a full-day and a half-day leave row) and of Delete my account (the page, a wrong password, the handover answer).

REPORT BACK: PR links, the owner's two answers, the side-by-side differences, screenshots.
```

---

## Summary

| Proposal | One line | Part | Android until then |
|---|---|---|---|
| P76 | Leave clash row detail and one leave-check person (with `linkedUserId` if that is the rule) | A, B2 | "Full day" worded in a string resource; the person as web finds it (#60) |
| P77 | Delete my account client contract: offline listing, answer reader, unclear-answer check, request check, words, what to clear, time limit | A, B2 | Reads the route as written, shows the server's sentences and iOS's local ones, no "deleted after all?" check (#62) |
| — | iOS: leave check and Delete my account when the rules don't answer | B1 | Android already stops and says "Couldn't load the rules — try again" |
