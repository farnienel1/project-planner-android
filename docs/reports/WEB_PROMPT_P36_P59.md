# Web and iOS prompt: Android proposals P37–P59 and P24 (a)–(g)

Written 9 Dec 2026 from the Android chat. Checked against web `main` d0cb6ea (rulebook 1.122.2) and iOS `main` e08f711. Nothing below exists in web `lib/canonical` yet.

## For you (5 lines)

1. This is one copy-paste prompt with every Android request to web and iOS that has not been sent yet (the morning prompt covered P12–P36).
2. Open a **web** chat in `project-planner-web` and paste everything in **PART A** (from "PART A" to "END OF PART A"). Let it finish, get its independent review, and merge it when green.
3. Inside PART A, the web chat does **P51, P53, P55 and P56 first**, as you agreed (they unblock new bookings and leave requests on Android). If it splits the work, those four go in the first release.
4. Then open an **iOS** chat in `project-planner-ios` and paste **PART B**. Its first section needs nothing from web; its second section waits for PART A's release.
5. When web reports the new rulebook version, type `rulebook <VERSION> merged` in the Android chat. Android syncs with `scripts/sync-rulebook-from-web.sh --github` in its own "Sync rulebook <VERSION>" PR.

## What was checked and left out

- **P36** (who sees Clients and Job types): already sent as morning prompt item 63.
- **P44, P45**: these numbers were never used in any Android document (skipped while renumbering), so there is nothing to send.
- **P29 web part, the leave report gate for iOS, items 57/58/62**: already in the morning prompt.
- **P24**: the morning prompt asked for the task limit, metric catalogue, quick actions, `formatMissingHours` and wholesalers (items 30–34). Only the later additions (a)–(g) are below.
- **P49, P50** and known issues **#44–#46** come from Android `main` (wave 2 works and leave, merged after the wave 3 plan branch was cut). They are included.
- iOS has already adopted P19's `worksCardProgress` / `worksCardDeadline` / `jobManagerDisplayName` and `homeHeaderDayLabel` in e08f711 [Likely], so PART B only asks iOS to confirm known issue #45 and close it.

---

## PART A — paste into the web chat

```text
Task: one rulebook release (or two, see ORDER) that adds the rules Android needs for writes, push, organisation switching, settings, job location, leave adjustments and Home. Proposals P37–P43, P46–P59 and P24 (a)–(e) from the Android chat. Items marked OWNER are questions: ask the owner, then build the answer he gives.

CONTEXT
- The Android app (project-planner-android) runs the packed rulebook (lib/canonical → dist/canonical-business.js) through RulebookEngine, the twin of iOS CanonicalBusinessEngine.swift. It never writes a business rule in Kotlin, not even as a stopgap. When the rulebook has no answer, Android shows "Couldn't load the rules — try again" or leaves the feature out.
- Every item below is decided today only in iOS Swift (or in web app code, or nowhere), so Android cannot build it without a third copy.
- Android and iOS are read only from here. Do not change either repo. Write the iOS hand-off with npm run rulebook:handoff as usual.
- Every new rule needs a rulebook version bump (minor) with a changelog entry in docs/RULEBOOK.md.

RULES FOR THIS JOB
- Keep behaviour identical to the iPhone today, except where an item says the iPhone breaks a rulebook rule (for example the phone's time zone). Where web already does the same thing differently, STOP and ask the owner (plain English, one question per difference, what each choice means for real people).
- Before adding a function, search lib/canonical for one that already does it. If one exists, reuse it and say so.
- Plain JSON in and out. Days as YYYY-MM-DD, moments as ISO-8601 UTC or epoch ms, the organisation's IANA zone (never the device's). No Intl / toLocale text: use englishText.ts.
- Own branch, independent review, build:canonical, manifest updated, contract fixtures in cross-platform-contract.json, tests in canonical.test.ts. Do not merge without the owner.
- If the morning release (P12–P36) is still open, keep this separate: its own branch, PR and version.
- Copy the 4-factor table of each group into the PR body (pr-body check).

ORDER (owner decision 9 Dec)
First: P51, P53, P55, P56. Then the rest in the order below. If this is too big for one PR, ship the first four as release 1 and the rest as release 2.

iOS paths are under project-planner-ios/Project Planner/. Android paths are under project-planner-android/.

=== GROUP 1: new bookings and leave requests (FIRST) ===

1. P51 — create builders give a Firestore-ready document.
Problem: bookingWriteFields (bookings.ts ~L352), subcontractorBookingCreateFields (workDocumentReaders.ts) and holidayRequestWriteFields (leaveRequests.ts L195) return instants as millisecond numbers (date, createdAt, updatedAt; startDateMs / endDateMs) "for each app to write as its Timestamp type", and leave some fields to the app (leave: cancellationRequestedAt null, createdAt, updatedAt, approvedAt when approved). iOS builds the real document in Swift (Core/Offline/BookingWritePatch.swift labourValues; FirebaseBackend saveHolidayBooking) with setData(merge: true). If an app writes a number into date, the booking sorts below every Timestamp and drops out of every "date >= Monday" listener on every phone (Android: core/data/.../PlannedListener.kt L179). Android writes no create until this exists.
Ask: each create builder returns the full document as { set } plus timestampFields: string[] (the field paths the app must write as Timestamps from the ms value) and serverTimeFields: string[] (fields the app sets to its SDK server time), or accepts the app's timestamp/server-time values as opaque inputs and passes them through, as legalPackAcceptanceWriteFields (acceptedAt) and notificationCreateFields (serverTimestamp) already do. Pick one convention for all three. Also say the new-id form (iOS: upper-case UUID; RULEBOOK only says "a new document id"), e.g. NEW_DOCUMENT_ID_FORM.
Tests: fixture per builder listing every field and which are Timestamps; a leave request contains cancellationRequestedAt null and approvedAt only when approved.

2. P53 — the booking save plan.
Problem: turning Check these days choices (✓ book both / ✕ drop day / Replace) into the list of writes, the "every row resolved before Book" gate, bookedBy (iOS: "First Surname", else the email) and the multi-day bookingGroupId are Swift: BookingConflictGate (in Views/ProjectDetailView.swift, MyScheduleView.swift, DailyOverviewView.swift), Views/ScheduleOperativeView.swift proceedWithBooking (L1961), the BookLabourFlowView save.
Ask: bookingSavePlan({ requests, decisions, existing, booker }) → { canBook: boolean, create: request[], skipSame: requestId[], droppedDays: { personId, dayKey }[], replace: { requestId, replacedIds }[], bookedBy: string, bookingGroupId: string | null }. Reuse isSameBookingRequest, bookingRequestClashIds, bookingLeaveConflicts and bookingReplaceOffer inside it.
Tests: unresolved row → canBook false; ✕ drops only that day; an exact repeat is skipped; Replace lists the replaced ids; a 3-day save shares one bookingGroupId; bookedBy falls back to the email.

3. P55 — inbox notices for bookings and leave: title, message, row id.
Problem: Core/NotificationService.swift notifyBookedUsers (L537) writes "You've Been Booked" / "{booker} booked you for {job} on {dates}." with dates formatted by the phone's locale and zone (.formatted(date: .abbreviated…)), which breaks RULEBOOK §1 (one business time zone). notifyHolidayRequestSubmitted (L1170, L1201) writes "Annual Leave Request" / "Annual Leave Cancellation" / "{name} requested {what} {dates}. Tap to review." The dedupe keys and syntheticNotificationId (a UUID derived from the key, also in Core/TimesheetSignatureNotices.swift) are Swift, so the same notice from two apps could become two rows. Recipients and the document fields are already rulebook (bookingCreatedRecipients, holidayRequestRecipients, notificationCreateFields).
Ask: bookingCreatedNotice({ booker, job, dayKeys, timeZone }) → { id, title, message, dayKey }; holidayRequestNotice({ requester, timeSlot, startKey, endKey, cancellation, timeZone }) → { id, title, message, dayKey }; notificationDocumentId(dedupeKey) → the same UUID iOS derives today (so old and new rows match).
OWNER: dates in the organisation's zone with englishText (e.g. "11 Dec 2026") instead of the phone's format. The words otherwise stay as iOS. Confirm.
Tests: iOS's notificationDocumentId for a known key gives the same UUID; a booking across midnight UTC shows the organisation's day.

4. P56 — leave request checks.
Problem: "already has leave on a picked day" (Views/HolidayView.swift hasExistingHoliday L1754: the person's records that are not rejected, via leaveRecordDayKeys, checked in Swift) and the allowance warning ("In {year} you have N days of annual leave left (after booked and pending), but this selection needs M days. You can still send it, and your line manager can allow it."; Models/AnnualLeavePolicy.swift validateProposedDaySlots L256). Nothing checks either on replay of an offline request, so two phones can both request the same day.
Ask: leaveRequestCheck({ picks, records, balanceInputs }) → { refusal: string | null, warning: string | null }, usable before save and on offline replay. Reuse annualLeaveBalance and leaveRecordDayKeys.
Tests: a picked day with a pending record → refusal; a rejected record → no refusal; a selection over the balance → the warning word for word; half days count 0.5.

| Web | iOS | Android | Shared rule |
| create builders return Firestore-ready documents; new exports | BookingWritePatch, BookingConflictGate, NotificationService, HolidayView checks call the engine | New bookings and leave requests (wave 3 slices 4–5) | bookingWriteFields / subcontractorBookingCreateFields / holidayRequestWriteFields changed; bookingSavePlan, bookingCreatedNotice, holidayRequestNotice, notificationDocumentId, leaveRequestCheck |

=== GROUP 2: the rest of the booking, leave and account writes ===

5. P52 — manager schedule bookings.
Problem: managerSiteBookings has no create builder and no normalised "next" shape for managerSiteBookingUpdateWriteFields; iOS builds both in Swift (Core/Offline/BookingWritePatch.swift managerValues). Blocks Book yourself in, Book labour for managers and Replace with a manager booking on Android.
Ask: managerSiteBookingCreateFields(input) → the full document (same timestamp convention as P51): organizationId, userId, locationType / locationId / customLocationName, timeSlot and clock times, break, bookingGroupId, otMultiplierOverride, jobCollection for job places; and managerSiteBookingNext(before, edits) → the shape managerSiteBookingUpdateWriteFields expects.
Tests: an Office booking has userId = the signed-in manager (firestore.rules require it); a job booking carries jobCollection.

6. P54 — Schedule booking date rules.
Problem: "Book Saturday and Sunday separately, or align them in Organisation settings → Working hours." (Core/PayrollTimePolicyCatalog.swift saturdayAndSundayMatch, used in Core/ScheduleDateSelectionPolicy.swift saturdaySundaySelectionAllowed L63) and the quick chips "Next 3 / 5 working days" (quickSelect L45: skips Saturday and Sunday only) are Swift.
Ask: weekendPairSelectionAllowed(policy) → { allowed, message } and nextWorkingDays(fromKey, count, { bankHolidayKeys? }) → dayKey[].
OWNER: should "Next 5 working days" also skip bank holidays? (iOS doesn't today.)
Tests: Saturday and Sunday with different hours → the message; Friday + next 3 → Mon, Tue, Wed.

7. P57 — own leave changes.
Problem: Request cancellation (cancellationRequestedAt, cancellationRequestedByUserId) and the half-day editor (slot change; Models/AnnualLeavePolicy.swift validateTimeSlotIncreaseAgainstAllowance L296) are built in Swift (Core/HolidayStore.swift changedFields L686).
Ask: holidayCancellationRequestWriteFields(record, userId) → { set }; holidaySlotChangeWriteFields(record, newSlot) → { set } plus its allowance check → { refusal, warning }.
OWNER: allowed offline (an OFFLINE_ACTIONS id) or online only? Today neither has an id, so both are online only.

8. P58 — profile photo.
Problem: the Storage path organizations/{orgId}/userProfiles/{uid}/{name}, the limits (JPEG quality 0.82, 2 MB, "Profile photo is too large. It must be 2 MB or smaller.") and the { profilePhotoURL, profilePhotoUpdatedAt: server time } write are Swift (FirebaseBackend.swift uploadUserProfilePhoto L3390, updateUserProfilePhotoURL L7014). Android shows the photo but no Change button until this exists (owner agreed).
Ask: profilePhotoStoragePath(orgId, uid), profilePhotoWriteFields(url), PROFILE_PHOTO_LIMITS { maxBytes, jpegQuality, tooLargeMessage }, beside photoPrepareRefusal / uploadAllowed (uploadPolicy.ts).

9. P59 and P39 — two missing offline action ids (offlinePolicy.ts OFFLINE_ACTIONS).
Problem: My list picks (worksListPicks) and marking a notification read have no id, so both are online only by the default, while iOS lets Firestore queue both.
Ask: add 'works.my_list': 'allowedOffline' (owner decided 9 Dec: allowed offline). Add 'notifications.mark_read'.
OWNER: mark as read offline: allowed (recommended; it touches only your own row) or online only? Add the id with his answer either way.

10. P41 — push-token write (HIGH: no push reaches an Android phone until this ships).
Problem: the stored list is decided only in Swift: Core/LaunchStartupPolicy.swift nextStoredPushTokens (L172: newest first, cap pushTokenStoredLimit = 8, replaced and failed tokens dropped), Core/PushTokenDeviceMemory.swift tokensReplacedBy (L44) and tokensToRemoveOnSignOut (L52), and the { pushTokens, pushTokenUpdatedAt } write.
Ask, in pushTokens.ts: pushTokenWriteFields({ existing, currentToken, previousToken, failedTokens }) → { set: { pushTokens }, serverTimeFields: ['pushTokenUpdatedAt'] } or null when unchanged; pushTokenSignOutRemovals({ currentToken, previousToken }) → string[]; PUSH_TOKEN_STORED_LIMIT = 8.
Tests: port LaunchStartupPolicyTests and PushTokenDeviceMemoryTests cases as fixtures.

11. P42 — pushPayloadFields round trip.
Problem: pushPayloadFields (pushTokens.ts L190) reads deepLinkWeekStart, but the push function sends deepLinkWeekStartMs, so passing a received payload through it again drops the week. iOS reads deepLinkWeekStartMs itself (Navigation/NotificationDeepLink.swift L99).
Ask: pushPayloadFields also accepts deepLinkWeekStartMs (its own output key), so a phone passes a received payload straight through. Test: output → input → same output.

12. P37 — write timing constants.
Problem: Swift-only: 15 s default write wait (Core/FirestoreWriteAck.swift defaultTimeoutSeconds L23), booking saves 2 s first / 4 s budget / 1 s per later wait (BookingWriteSession), the server read wait before an edit (editReadOutcome, FirebaseBackend.swift L8392), 5 replay tries (Core/OfflineSyncCoordinator.swift maxAttempts L15), 5 s push-token removal on sign-out (signOutRemovingPushToken). Android copies the numbers as named constants today.
Ask: WRITE_TIMING = { writeAckMs, bookingFirstAckMs, bookingBudgetMs, bookingLaterAckMs, editReadMs, replayMaxAttempts, signOutTokenRemovalMs }.

13. P38 — write messages.
Problem: the sign-out "queued changes" warning and "Finishing sync…" (Views/SignOutConfirmation.swift) and the late-refusal message (lateRefusalMessage, Core/FirestoreWriteAck.swift L272) are Swift text.
Ask: signOutQueuedChangesText(count) and LATE_REFUSAL_MESSAGE, word for word as iOS.

14. P40 — which writes carry write metadata.
Problem: RULEBOOK §1 says in prose that booking tombstones, notification read and inbox-row creates carry no updatedBy / updatedFrom, and firestore.rules refuse metadata on worksListPicks/{uid} (L2352) and users/{uid}/private/taxIds (L907). Each app decides per call site.
Ask: every write builder's answer says it, e.g. withWriteMetadata: boolean (false for bookingTombstoneWriteFields, notificationReadWriteFields, notificationCreateFields, myWorksPicksWriteFields, sensitiveProfileWriteFields). Test: one fixture per builder.

| Web | iOS | Android | Shared rule |
| new exports and constants; OFFLINE_ACTIONS gains 2 ids | Swift constants, texts and push-token logic call the engine | Manager bookings, date chips, cancellation, photo, My list offline, push tokens, sign-out text | managerSiteBookingCreateFields, weekendPairSelectionAllowed, nextWorkingDays, holiday cancellation / slot builders, profilePhoto*, pushTokenWriteFields, WRITE_TIMING, withWriteMetadata |

=== GROUP 3: organisations, settings, job page, leave, Home ===

15. P46 — the person as they are in another organisation.
Problem: Core/FirebaseBackend+OrganizationMembership.swift loadDeviceSessionProfile (L556) builds the person from users/{uid}/orgMemberships/{orgId} in Swift (userPermissions(fromMembership:) L257, sessionPermissions(forMembersRole:isCreator:) L744 when there is no membership, plus the home document's name, email, phone, photo, organizationSelfManageFlags, organizationLineManagerFields). Android opens only the home organisation until this exists (core/data/.../SessionRepository.kt, OrganizationNotOnAndroid).
Ask: sessionPersonForOrganization({ organizationId, userId, userDocument, membership, organization, lineManagerRecord }) → { person (users-document shape every rule reads), active: boolean }.
OWNER: do any real accounts have no organizationId on users/{uid}? (Android then opens no company for them.)

16. P47 — the switcher's rows.
Problem: role label (roleDisplayName, Core/OrganizationMembershipSupport.swift / Views/SwitchOrganisationView.swift), open-company-first then name order, which rows can be entered (isActive && subscriptionHasAccess), and the deactivated gate leaving out the last-used company are Swift.
Ask: organizationSwitcherRows(memberships, openOrganizationId) → [{ organizationId, name, roleLabel, isOpen, canEnter, note }] in display order.

17. P43 — Settings hub header.
Problem: Views/SettingsView.swift settingsHubRoleBadge (Admin for super admin or admin access, Manager for permissions.manager, Operative for operativeMode, else none), settingsHubDisplayName (first + surname, else the email's local part capitalised, else "Account") and PlannerUIInitials.from are Swift. Android shows permissionLevelOf's label, which never answers "none" (Android known issue #39).
Ask: settingsProfileHeader(user, authEmail) → { name, initials, roleBadge: 'admin' | 'manager' | 'operative' | null }.

18. P48 — Delete my account: the service contract for a second client.
Problem: iOS Views/DeleteMyAccountView.swift and Core/AccountDeletionClient.swift call POST /api/account/delete (app/api/account/delete/route.ts) with the ID token (20 s limit, no redirects) and map each answer to a message in Swift. Only accountDeletionPath (organizationDeletion.ts) is rulebook. Google Play needs in-app deletion before release.
Ask: write the contract in RULEBOOK.md (request, every status/body, what the app does after each), and export accountDeletionOutcome(status, body) → { kind: 'deleted' | 'handoverRequired' | 'reauthRequired' | 'failed', message }. No server change.
OWNER: go-ahead for Android to call this service.

19. P49 — a job's site location.
Problem: Views/ProjectDetailView.swift decides in Swift: locationDisplayText (L2647: address, else the pin to 5 decimals), hasValidAddress (not "Site Location not available"), geocodeAddress (L2950: stored pin, else geocode) and openInGoogleMaps (L2995) / Apple Maps (pin first when stored). Android writes its own text and opens the address where iOS opens the pin (Android known issue #44).
Ask: jobSiteLocation(job) → { text, latitude, longitude, mapQuery } (mapQuery: the pin when stored, else the address).
OWNER (Android only, no web change): a map preview on Android needs a maps SDK and API key.

20. P50 — leave adjustments card.
Problem: Views/AnnualLeaveAdjustmentViews.swift AnnualLeaveAdjustmentsCard keeps only the adjustments whose yearKey equals the balance's, in Swift, and writes each date from createdAtMs with the phone's zone and locale. annualLeaveAdjustmentsForPerson (annualLeaveAdjustments.ts L190) takes no year. Android shows no card (Android known issue #46).
Ask: annualLeaveAdjustmentsForYear(adjustments, personIds, yearKey), and the row's day text for createdAtMs in the organisation's zone (reuse the morning prompt's date text, item 51, if it shipped).

21. P24 (a)–(e) — Home, later additions (items 30–34 were already sent).
Problem and ask, all from Views/HomeView.swift unless named:
(a) homeOverviewColumns(user, chosenIds) → three { id, title } columns: operatives get Tasks Due Today, Tasks Due This Week, My Tasks Overdue; admins their chosen ids (default today / week / warnings); everyone else … Open Tasks (My Tasks). Replaces overviewMetricPillsRow (L824) and Views/HomeOverviewCustomization.swift.
(b) homeOverviewHeadsUp(columns, figures, warningCount) → 'headsUp' | 'onTrack' with the words. Replaces todayOverviewIsHeadsUp (L598).
(c) warningsHomePillValue(ready, count) → "Checking…" / "All clear" / "N active". Replaces WarningsDisplayPhase.homePillValue (Core/WarningInputsReadiness.swift L265).
(d) homePendingCount({ assignedTasks, leaveDecisions, qualificationExpiries, operativeMode }) → number (open assigned tasks + leave decisions, or + own qualification expiries for operatives). Replaces assignedTasksCount (L870).
(e) homeUpNextRowText(row, booking, job, booker, location) → { title, subtitle } ("07:30 · C123 · Booker", manager place names, the slot's name when a manager row has no times, e.g. "Evening" for EVENING, the booker's email fallback) and dayHeadingText(dayKey) ("Monday 11th May"). Replaces Views/HomeUpNextSupport.swift upcomingDaySections (L55) and dayHeadingWithOrdinal (L140). homeUpNextRows (homeUpNext.ts) stays the source of the rows.
Tests: one fixture per role for (a); (b)–(d) edge cases (zero, loading); (e) a manager EVENING row with no times.

| Web | iOS | Android | Shared rule |
| new exports; RULEBOOK.md documents the deletion contract | Switch org, Settings header, job location, adjustments card, Home call the engine | Other companies, switcher rows, Settings header, Delete my account, Location page, adjustments card, Home overview | sessionPersonForOrganization, organizationSwitcherRows, settingsProfileHeader, accountDeletionOutcome, jobSiteLocation, annualLeaveAdjustmentsForYear, 6 Home exports |

PROVE IT
- Every new export has a test and a contract fixture; npm test, typecheck, lint and build green.
- Where web now calls a moved rule, its screens show the same as before.

REPORT BACK
- PR link(s) and the new rulebook version(s).
- Each export's name and input/output, and any item reused instead of added.
- Every OWNER question asked and the answer (P55 dates, P54 bank holidays, P57 offline, P39 offline, P46 accounts, P48 go-ahead).
- The iOS hand-off file name.
```

END OF PART A

---

## PART B — paste into the iOS chat

```text
Task: two small iOS changes that need nothing new from web (section 1), then, once web ships the release for Android proposals P37–P59, switch the Swift copies to it (section 2). Own branch and PR per section, this repo's normal process, independent review, no merge without the owner.

Rules: nothing the user sees changes unless named below. If the engine has no answer, show "Couldn't load the rules — try again" or hide the item; never fall back to the old Swift.

SECTION 1 — now (rulebook 1.122.2 already has these exports)

1. P24 (f), Home Site map card. Views/HomeView.swift homeLightSheet (about L716) shows siteMapHomeCard behind !userStore.isOperativeMode() && userStore.hasAdminAccess() in Swift. Call CanonicalBusinessEngine's wrapper for isAdminOutsideOperativeMode (lib/canonical/leaveRequests.ts L420; add the wrapper if missing). The date line already uses homeHeaderDayLabel (L2139) — nothing to do there.

2. P24 (g), Home active project count. Core/WorkAccess.swift homeActiveProjectCount (L100) builds WorksListContextBuilder.context without deadlineJobIds, so an operative's Home count leaves out jobs they reach only through a deadline, which the Projects lists show under Active (Android known issue #43). Pass the operative's deadline job ids, as the lists do (Core/Rulebook+WorksLists.swift context(…, deadlineJobIds:) L207).

3. Known issue #45, works cards: confirm only. Android's job cards and job hero follow worksCardProgress, worksCardDeadline and jobWorkStatus (a job past its end day is Completed). In e08f711, Views/WorksDashboardCard.swift (L298–300), Views/ProjectsView.swift (L873) and Views/ProjectDetailView.swift heroDaysLeftStat (L462) already call the engine. Check that no Swift path is left (WorksListProgress, WorksDashboardDeadline, a red ring or "N days over" / "Ended" for a live job past its end), and report "done" or what is left. Also say whether the job page's Manager row should list names with jobManagerDisplayNames (worksCards.ts L245) as Android does, or keep jobManagerDisplayName's joined text (same words today).

Prove it: build and tests green; screenshots of Home as an admin and an operative with a deadline-only job, before and after.

SECTION 2 — after web's release (read web docs/ios-handoff/LATEST.md for <VERSION>)

1. Sync in its own "Sync rulebook <VERSION>" PR (scripts/sync-rulebook-from-web.sh); rulebook-guard must pass.
2. Add a CanonicalBusinessEngine wrapper for each new export. Before deleting Swift, run old and new side by side on every new contract fixture and list each difference; stop on any the hand-off does not name.
3. Switch and delete the Swift copy:
   - P51 / P52: Core/Offline/BookingWritePatch.swift labourValues / managerValues and saveHolidayBooking use the builders' documents.
   - P53: BookingConflictGate and ScheduleOperativeView proceedWithBooking use bookingSavePlan.
   - P55: NotificationService notifyBookedUsers / notifyHolidayRequestSubmitted use the notice exports (dates move to the organisation's zone if the owner approved it) and notificationDocumentId.
   - P56 / P57: HolidayView hasExistingHoliday, AnnualLeavePolicy validateProposedDaySlots / validateTimeSlotIncreaseAgainstAllowance, HolidayStore changedFields.
   - P54: ScheduleDateSelectionPolicy.
   - P58: uploadUserProfilePhoto / updateUserProfilePhotoURL.
   - P41 / P42 / P37 / P38: LaunchStartupPolicy nextStoredPushTokens, PushTokenDeviceMemory, NotificationDeepLink, FirestoreWriteAck and OfflineSyncCoordinator constants, SignOutConfirmation text.
   - P46 / P47 / P43: loadDeviceSessionProfile, SwitchOrganisationView rows, SettingsView header.
   - P48: AccountDeletionClient maps answers with accountDeletionOutcome.
   - P49 / P50: ProjectDetailView location, AnnualLeaveAdjustmentsCard.
   - P24 (a)–(e): HomeView overview columns, heads up, Warnings pill, pending count; HomeUpNextSupport row text and day heading.
4. Prove it: build and tests green; contract fixtures pass; screenshots before/after of Home, Switch organisation, Settings, a job's Location, Annual leave, Book labour and the inbox.

REPORT BACK: PR links, the side-by-side differences, screenshots, anything unexpected.
```

---

## Summary

| Proposal | One line | Part | Priority |
|---|---|---|---|
| P51 | Create builders return Firestore-ready documents (dates, server time, new id) | A | 1 (first) |
| P53 | `bookingSavePlan`: Check these days choices to writes, `bookedBy`, group id | A | 1 (first) |
| P55 | Booking and leave notice titles, messages and row ids, in the organisation's zone | A | 1 (first) |
| P56 | `leaveRequestCheck`: day already has leave; over-allowance warning | A | 1 (first) |
| P41 | Push-token write and sign-out removal (no Android push until then) | A | 2 (high) |
| P52 | Manager schedule booking create builder and next shape | A | 2 |
| P54 | Saturday-and-Sunday rule; next N working days (owner: bank holidays?) | A | 2 |
| P57 | Request cancellation and half-day change builders (owner: offline?) | A | 2 |
| P59 | `works.my_list` offline id (owner said allowed) | A | 2 |
| P39 | `notifications.mark_read` offline id (owner question open) | A | 2 |
| P58 | Profile photo path, limits and write | A | 3 |
| P42 | `pushPayloadFields` accepts `deepLinkWeekStartMs` | A | 3 |
| P37 | Write timing constants | A | 3 |
| P38 | Sign-out queued-changes text, late-refusal message | A | 3 |
| P40 | Each write builder says whether it carries metadata | A | 3 |
| P46 | `sessionPersonForOrganization` (other companies on Android) | A | 3 |
| P47 | `organizationSwitcherRows` | A | 3 |
| P43 | `settingsProfileHeader` (role pill, name, initials) | A | 4 |
| P48 | Account deletion contract and `accountDeletionOutcome` (owner go-ahead) | A | 3 (before release) |
| P49 | `jobSiteLocation` (text, pin, maps query) | A | 4 |
| P50 | Adjustments for the leave year, date in the organisation's zone | A | 4 |
| P24 (a)–(e) | Home overview columns, heads up, Warnings pill, pending count, Up next text | A | 4 |
| P24 (f) | iOS Home Site map card uses `isAdminOutsideOperativeMode` | B | 3 |
| P24 (g) | iOS Home active count passes deadline job ids (#43) | B | 3 |
| #45 | iOS confirms works cards follow P19 (likely done) | B | 4 |
| P37–P59 switch | iOS calls the new exports after web ships | B | after A |
