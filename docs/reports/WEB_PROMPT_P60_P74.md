# Web and iOS prompt: Android proposals P60, P61, P72–P75

Written 9 Dec 2026 from the Android chat, after wave 3 slice 3 (editing and deleting bookings, PRs #51–#55). Checked against Android `main` and the packed rulebook 1.122.2. Nothing below exists in web `lib/canonical` yet.

## For you (5 lines)

1. Send this **after** `WEB_PROMPT_P36_P59.md` PART A, or add it to the same web chat when that one finishes. It is smaller and nothing here blocks Android today.
2. Open a **web** chat in `project-planner-web` and paste **PART A**. Let it finish, get its independent review, and merge it when green.
3. Open an **iOS** chat in `project-planner-ios` and paste **PART B**. Section 1 asks you three yes/no questions first; section 2 waits for PART A's release.
4. When web reports the new rulebook version, type `rulebook <VERSION> merged` in the Android chat. Android syncs it in its own "Sync rulebook <VERSION>" PR.
5. P62–P71 are not here: they belong to the wave 4 plan (PR #50) and wait for your answers to Q13–Q20.

## What was checked and left out

- **P62–P71**: wave 4 plan only (not merged). They go in a later prompt.
- **P39 / P59** and everything up to P59: already in `WEB_PROMPT_P36_P59.md`.
- Each item below names the known issue Android keeps open until it ships.

---

## PART A — paste into the web chat

```text
Task: one small rulebook release with six proposals from the Android chat (P60, P61, P72, P73, P74, P75). All six are rules iOS decides today in Swift (or web in app code), so Android cannot build them without a third copy.

CONTEXT
- The Android app (project-planner-android) runs the packed rulebook (lib/canonical → dist/canonical-business.js) through RulebookEngine, the twin of iOS CanonicalBusinessEngine.swift. It never writes a business rule in Kotlin, not even as a stopgap. Until these ship, Android leaves the feature out or shows less.
- Android and iOS are read only from here. Do not change either repo. Write the iOS hand-off with npm run rulebook:handoff as usual.
- Rulebook version bump (minor) with a changelog entry in docs/RULEBOOK.md.

RULES FOR THIS JOB
- Keep behaviour identical to the iPhone today. Where web already does the same thing differently, STOP and ask the owner (plain English, one question per difference).
- Before adding a function, search lib/canonical for one that already does it; reuse it if so and say so.
- Plain JSON in and out. Days YYYY-MM-DD, moments ISO-8601 UTC or epoch ms, the organisation's IANA zone (never the device's). No Intl / toLocale text: use englishText.ts.
- Own branch, independent review, build:canonical, manifest updated, contract fixtures in cross-platform-contract.json, tests in canonical.test.ts. Do not merge without the owner.

ITEMS

P60 — offline Replace refusal texts (Android known issue #53)
iOS words two refusals in Swift: OfflineOutboxStore.replaceOfUnsentReplaceMessage ("That booking is still waiting to sync from an earlier Replace. Connect to the internet, or undo the earlier Replace, then try again.") and replaceWhileSendingMessage. Add both as rulebook text constants beside OFFLINE_REPLACE_CHANGED_MESSAGE (e.g. OFFLINE_REPLACE_OF_UNSENT_REPLACE_MESSAGE, OFFLINE_REPLACE_WHILE_SENDING_MESSAGE), same words as iOS.

P61 — the userEmails claim document (Android known issue #47)
iOS FirebaseBackend.linkedRowEmailClaims and web linkedRowEmailClaims read organizations/{orgId}/userEmails/{email}'s userId directly in app code. Add userEmailClaimPath(orgId, email) (with the email normalised exactly as web writes the claim) and parseUserEmailClaim(data) → userId or null.

P72 — the overtime reopen notice as one builder (Android known issue #55)
iOS NotificationService.notifyOvertimeLineReopened calls overtimeLineReopened, overtimeReopenedRecipients and overtimeReopenedMessage, but decides in Swift: the notification type per recipient (overtime_request_reviewed for the booked person, overtime_request_submitted for a line manager), the line manager's deepLinkUserId, the actor (notificationActorUserId) the related id (notificationRelatedId(for:) — every kind given the booking id — plus paymentDayKey), whether to send at all (only when the booked person's account is PAYE, person.isPayeEmployment, about L1715) and which account that is (notificationRecipientAccountId(personId, roster, catalogue)). Add overtimeReopenedNotifications({ before, after, organization, timeZone, roster, operatives, users, actorUserId, organizationId, jobNumber, personName, reviews, requests }) answering, per recipient, the full notificationCreateFields input (or the create fields themselves), so iOS and Android both call it. Android sends no reopen notice until then.

P73 — Edit booking's PAYE note (Android: note left out)
The pay-type rules exist (employmentTypeOnDay, isPayeAccount). Swift-only is finding the person's account: iOS LabourBookingEditOptions.isPaye (BookingHoursEditSheet.swift, about line 2405) first takes a booking saved under a users id as that account (AccountLabourBooking.account(forOperativeId:users:), about L2407–2410), otherwise matches the booking's operative row to a user account by email, then reads AppUser.employmentType(on:). Add the match (or the note's whole decision, e.g. bookingPersonIsPayeOnDay(booking, operatives, users, dayKey, timeZone)).

P74 — Edit booking's slot choices and named-slot writes (Android known issue #58)
iOS decides in Swift: which chips show (slotOffered: allowedTimeSlotsOnDay plus the slot the booking already stores; no chips for a stored Evening, Overtime or unknown slot); that a newly picked AM / PM writes isBreakRemoved = false while Full day keeps the switch (validateAndSave); that a chipless slot saved on the times it opened with keeps its word and times (openedTimesForChiplessSlot); and that a newly picked named slot clears the stored clock times (labourNamedSlot). Add one export, e.g. editSlotChoices(storedTimeSlot, dayKey, timeZone) → the chips, the one selected on opening and its times, plus the save decision for a named slot (timeSlot, clock times, isBreakRemoved). OWNER: RULEBOOK §1 says never re-save what wasn't changed; iOS today rewrites untouched times on save (see PART B question 2). Ask the owner which the rule should say before building the save decision.

P75 — a firm booking's people (Android known issue #59)
When a subcontractor booking's "Operatives on site" ticks change, iOS writes bookedContactIds AND bookedOperativeNames: SubcontractorStore.saveBooking (Core/SubcontractorStore.swift:134-138) works out the names from the ticked contacts in Swift (booking.bookedOperativeNames(subcontractor:)), and FirebaseBackend.swift (about L11216) writes them. subcontractorBookingWriteFields only writes the group it is given, and resolveSubcontractorBookingPeople shows stored names first, so the names must be written with the ids. Add e.g. subcontractorBookingPeopleWriteFields(contactIds, subcontractor) → { bookedContactIds, bookedOperativeNames } (match ids exactly as iOS does — Models/SubcontractorModels.swift:170 uses plain ==; if web's normalizeRecordId/idsMatch would match differently, ask the owner; and when the firm isn't loaded iOS writes no names and keeps the stored ones, SubcontractorStore.swift:137 — keep that), so iOS and Android both call it. Android shows the people read only until then.

REPORT BACK: PR link, new version, the exports added, any web/iOS difference you stopped on.
```

---

## PART B — paste into the iOS chat

```text
Task: (section 1) three questions for the owner and, where he says yes, small iOS fixes that need nothing from web; (section 2) once web ships the release for Android proposals P60, P61, P72–P75, switch the Swift copies to it. Own branch and PR per section, this repo's normal process, independent review, no merge without the owner.

Rules: nothing the user sees changes unless named below. If the engine has no answer, show "Couldn't load the rules — try again" or hide the item; never fall back to the old Swift.

SECTION 1 — ask the owner first (one plain-English question each), then fix what he approves

1. Subcontractor edit sheet shows a PAYE line. Views/BookingHoursEditSheet.swift (about L1191) shows "This user is PAYE and is not paid hourly." whenever !showsBreakControls || showsPayeNote, and Views/SubcontractorBookingEditSheet.swift passes showsBreakControls: false, so firms see a PAYE line that doesn't apply to them. Android leaves it off. Fix (if approved): show it only when showsPayeNote (check every caller that passes showsBreakControls: false first).
2. Untouched saves rewrite booking times. A custom booking stored off the quarter hour (e.g. 09:10–17:20) opens on 08:00/16:30 (clampToQuarterHour) and saving only the break writes 08:00–16:30; My Schedule's manager editor turns an untouched AM / PM / Full day booking into custom hours (ManagerSiteBooking.hoursEditChoice + always-custom save). RULEBOOK §1 says never re-save what wasn't changed; Android sends only fields changed since the sheet opened. Fix (if approved): send only changed fields.
3. My Schedule's row bin deletes with no confirmation (MyScheduleView.swift about L1925–1930, L1965–1970). Android asks "Delete this booking?" first, with the editor's dialog. Fix (if approved): same dialog.

SECTION 2 — after web's release (read web docs/ios-handoff/LATEST.md for <VERSION>)

1. Sync in its own "Sync rulebook <VERSION>" PR (scripts/sync-rulebook-from-web.sh); rulebook-guard must pass.
2. Add a CanonicalBusinessEngine wrapper for each new export. Run old and new side by side on every new contract fixture and list each difference; stop on any the hand-off does not name.
3. Switch and delete the Swift copy:
   - P60: OfflineOutboxStore replaceOfUnsentReplaceMessage / replaceWhileSendingMessage use the constants.
   - P61: FirebaseBackend.linkedRowEmailClaims uses userEmailClaimPath / parseUserEmailClaim.
   - P72: NotificationService.notifyOvertimeLineReopened uses overtimeReopenedNotifications.
   - P73: LabourBookingEditOptions.isPaye uses the new export.
   - P74: slotOffered, validateAndSave's named-slot writes, openedTimesForChiplessSlot and labourNamedSlot use editSlotChoices.
   - P75: SubcontractorStore.saveBooking uses subcontractorBookingPeopleWriteFields.
4. Prove it: build and tests green; contract fixtures pass; screenshots before/after of Edit booking (labour, manager, subcontractor) and an overtime reopen notice.

REPORT BACK: PR links, the owner's three answers, the side-by-side differences, screenshots.
```

---

## Summary

| Proposal | One line | Part | Android until then |
|---|---|---|---|
| P60 | Offline Replace refusal texts as constants | A, B2 | Queue refusal has no text (#53) |
| P61 | `userEmails` claim path and reader | A, B2 | Reads `userId` as iOS/web do (#47) |
| P72 | Overtime reopen notices as one builder | A, B2 | No reopen notice (#55) |
| P73 | Is the booked person PAYE that day | A, B2 | No PAYE note in Edit booking |
| P74 | Edit booking slot choices and named-slot writes | A, B2 | Rulebook's slots + Custom, changed fields only (#58) |
| P75 | A firm booking's people: ids and names written together | A, B2 | People shown read only (#59) |
| — | iOS: subcontractor PAYE line, untouched-time rewrites, bin without confirmation | B1 | Android already does the suggested behaviour |
