# Web and iOS prompt: Android proposals P150–P166 (wave 8, found while building)

Written 12 Dec 2026 from the Android chat. It collects every proposal numbered P150 to P166 on Android `main` (`16fe485`), from `docs/reports/WAVE8_PLAN.md` ("Proposals found while building (P150–P159)", :171–183), `docs/HANDOVER.md` (:80, :86, :88–90, :92–93, :95, :97–98, :100–102), `docs/ANDROID_KNOWN_ISSUES.md` (#53, #87–#89, #91–#93, #96, #97, #99, #107, #108) and `docs/ANDROID_PARITY_CHECKLIST.md`. **P166 goes first**: it is the only item holding a screen that is already half built (Warnings' unbooked-labour and annual-leave rows, known issue #108). Checked against Android `main` `16fe485` (mirror 1.122.2), web `5ff59d8` (rulebook 1.122.3) and iOS `6362bd1`. Every web file:line below was re-read at `5ff59d8`. None of the exports proposed below is in web's packed manifest (`lib/canonical/dist/canonical-manifest.json`), in Android's mirror, or in an earlier `WEB_PROMPT_*.md` / `WEB_BRIEFS_*.md` / `MORNING_PROMPT_P20_P35.md` [Certain: grep of each name].

## For you (8 lines)

1. **Order.** Paste this one **after** every earlier prompt, ending with `WEB_PROMPT_P143_P149.md`. The one exception is **PART A1 (P166)**: it touches nothing the earlier prompts ask for, so it can go into a web chat as soon as you like, and it is the one Android is waiting on most.
2. This prompt has four web parts, each one rulebook release (or, for A4, one rules change). Paste each on its own into a **web** chat in `project-planner-web`, in order: **A1** (P166), **A2** (P165, P159, P160, P153, P154, P155, P158), **A3** (P157, P152, P150), then **A4** (P156) only if you answer **Q144** "yes". They can share one web chat; wait for each to merge before pasting the next.
3. Each part stops and asks you plain questions where web and the iPhone do the same thing differently, with a recommendation. A3 carries the questions already open here: **Q138** (queued booking changes on the schedules), **Q139** and **Q147** (group bookings and the job's day list). Let each part finish, get its independent review, and merge it when the checks are green.
4. **A4 is a Firestore rules change.** The web chat writes and tests it on the emulator only; you deploy the rules yourself, from the steps it gives you. Skip A4 if you answer Q144 "no" or "later".
5. Nothing here asks the web chat to read or change live data, Cloud Functions, indexes, billing or Firebase settings. If it finds one is needed, it stops and gives you the steps.
6. **P161 is for the iPhone only.** Paste the section "For an iOS session" into an **iOS** chat in `project-planner-ios` at any time; it needs nothing from web.
7. After each web release, the iOS chat swaps its Swift copies from web's hand-off file (`docs/ios-handoff/LATEST.md`), as usual. Nothing extra to paste for that.
8. Each time web reports a new rulebook version, type `rulebook <VERSION> merged` in the Android chat (for example `rulebook 1.123.0 merged`). Android takes each in its own PR titled "Sync rulebook <VERSION>" (`scripts/sync-rulebook-from-web.sh`), then wires the screens.

## What was checked and left out

- **Numbers reserved but never used: P151, P162, P163, P164.** No file on Android `main` names them [Certain: grep of `docs/`, the code and the scripts]. They are skipped; nothing is lost.
- **For iOS, not web: P161** (who sees the Working hours history). Its own section below. No web change.
- **Already done by web: none.** At web `5ff59d8` none of P150, P152–P160, P165, P166 has landed [Certain: grep of `lib/canonical`, `lib/canonical/dist/canonical-manifest.json` and `firestore.rules` for every name below; web's `docs/` mention none of these numbers]. Details per item:
  - P166: `labourPersonFromUser` (:152), `labourRosterOperative` (:176), `managerSiteBookingDisplayTitle` (:285), `holidayRecordLabourInput` (:335), `leavePeopleFrom` (:358) and `leaveCoverageRowsForDays` (:472) are in `lib/canonical/dailyOverviewPeople.ts` and re-exported by `lib/canonical/index.ts` (:2902–2909), but **not** by `lib/canonical/bundleEntry.ts`. They are bundled into `dist/canonical-business.js` only as private helpers of `dailyOverviewDay` (e.g. :37309, :37483), so a phone cannot call them. `unbookedLabourInputFromStores` is app code (`lib/warnings/unbookedLabourWarnings.ts` :33), used by Warnings (:220) and Book labour (`lib/book-labour/candidates.ts` :185).
  - P165: `accountTypeSyncState` (`lib/canonical/permissionLevels.ts` :696) reads `members.{person.id}` only; `ManageUsersScreen.tsx` :326–340 passes `liveMembers` null when there is no map.
  - P159: web still labels the note "Manager note: …" in `components/annual-leave/PersonalLeave.tsx` :657.
  - P160: days text is web app code, `lib/annualLeave/formatLeaveDays.ts` (`daysLabel`, `formatDayCount`, used by `components/settings/MyProfileFigures.tsx` :12).
  - P153 / P154: `lib/canonical/taskViewing.ts` has `taskFilterOptions` (:224), `parseTaskFilters` (:269), `filterTasks` (:292), but no search or prune; web's are `searched` (:293) and `prunedFilters` (:238) in `components/tasks/upgrade/TaskList.tsx`, people choices from `foldTaskFilterPeople` (`lib/tasks/taskAssigneePeople`, :211–212).
  - P155: `lib/navigation/sharedUiLabels.ts` (`DEFAULT_NAVIGATION_LABELS` :1, `FORCED_NAVIGATION_LABELS` :37, `getNavigationLabel` :43, the "Sub contractor" fix :54) is app code, not `lib/canonical`.
  - P158: `markerVersion` is private app code in `lib/auth/authClaimsRefresh.ts` :28; `lib/canonical/authClaims.ts` exports the path, the constants, `parseAuthClaims` and `authClaimsTokenIsStale`, but no marker reader.
  - P157: web shows no group bookings; `bookingGroupId` appears only in types and converters (`lib/scheduling/managerSiteBookingUtils.ts` :23, `lib/ios-parity/converters.ts` :385).
  - P150 / P152: web has no offline queue; `lib/canonical/offlinePolicy.ts` and `bookingTombstones.ts` hold the existing offline rules, with no retry delay or overlay.
  - P156: the `bookings` update (`firestore.rules` :1665–1675) and the own `users/{uid}` update (`userUpdateAllowed`, :762–763) still have no `writeMetadataKeysValid` call (the helper is at :471), and a booking delete does not require its `deletedBookings/{id}` tombstone in the same commit.
- **Web is one version ahead of Android's mirror** (1.122.3 against 1.122.2). That sync is separate and not asked here.
- **No new owner question numbers are opened by this prompt.** It uses the open ones (Q138, Q139, Q144, Q147). New differences the web chat finds are asked by the web chat, in its own numbering, as before.

---

## PART A1 — paste into the web chat (P166, first)

```text
Task: one rulebook release with one proposal from the Android chat, P166. It packs rules web already has in lib/canonical so the phones can call them. It is the most urgent Android item: Android's Warnings page cannot list unbooked labour or annual-leave rows until it ships.

CONTEXT
- The Android app (project-planner-android) runs the packed rulebook (lib/canonical → dist/canonical-business.js) through RulebookEngine, the twin of iOS CanonicalBusinessEngine.swift. It never writes a business rule in Kotlin, not even as a stopgap. Android already calls the packed unbookedLabourRows, unbookedScanDays, labourHolidayInput, leaveCoverageRows, bookingOccupiesDay and isWarningRowInScope (iOS twins: CanonicalBusinessEngine.unbookedLabourRows, .unbookedScanDays, .leaveCoverageRows; iOS Warnings calls objectRows(function: "unbookedLabourRows") in WarningsComputation.unbookedRows). What it cannot build without copying a rule is the people, roster and leave inputs: iOS works them out in Swift (WarningsComputation.unbookedRows and leaveRows), web in lib/canonical/dailyOverviewPeople.ts, which is not packed.
- Android and iOS are read only from here. Do not change either repo. Write the iOS hand-off with npm run rulebook:handoff as usual.
- Follow this repo's AGENTS.md / CLAUDE.md: Rule 0, a rulebook version bump (minor) with a changelog entry in docs/RULEBOOK.md (§5 Warnings, §9 Annual leave), tests in lib/canonical/canonical.test.ts, contract fixtures in cross-platform-contract.json, npm run build:canonical, the manifest updated, docs/CANONICAL_ARCHITECTURE.md updated (CLAUDE.md rule 3), npm test green.
- Do not read, query or change production data, and do not deploy. No Firebase rules, indexes, Cloud Functions or Firebase project settings change. Billing is not touched.

RULES FOR THIS JOB
- Nothing a web user sees changes. Web's Warnings, Book labour, Daily Overview and weekly report keep the same rows; switch them to the new export only where that removes app-code logic.
- Plain JSON in and out for every packed export: no Map, no Date. Days YYYY-MM-DD in the organisation's IANA zone (organizationTimeZone), moments ISO-8601 UTC or epoch ms. Never the browser's or a phone's zone.
- Where web and the iPhone build an input differently (for example iOS's isPlaceholder / profileWeight for roster rows, or its name fallback), STOP and ask the owner, plain English, one question per difference, with your recommendation. Do not pick an answer yourself.
- Own branch, independent review. Use this repo's own PR template (its 3-factor table: Web / iOS / Shared rule) and fill it from the table below; put the Android line in the PR's notes. Do not merge without the owner.

| | What changes | Files |
|---|---|---|
| Web | dailyOverviewPeople exports packed; Warnings and Book labour call the packed input builder | lib/canonical, lib/warnings, lib/book-labour |
| iOS | Nothing in this PR (hand-off file for the iOS chat) | — |
| Android | Nothing in this PR (synced later in "Sync rulebook <VERSION>") | — |
| Shared rule | P166 | lib/canonical/bundleEntry.ts, lib/canonical/dailyOverviewPeople.ts, docs/RULEBOOK.md |

ITEMS

P166 (a) — Pack five existing exports (Android known issue #108)
Add to lib/canonical/bundleEntry.ts, next to dailyOverviewDay (:2283) and labourHolidayInput (:488):
- labourPersonFromUser (lib/canonical/dailyOverviewPeople.ts :152): a users document → LabourPerson (name, isAdmin, formerIds with the roster fold's same-email aliases, ghost).
- labourRosterOperative (:176): an operatives row → RosterOperative.
- leavePeopleFrom (:358): one person per account, operative profiles joined by email, with userIdAliases.
- leaveCoverageRowsForDays (:472): the leave rows for a range of organisation days; keeps only bookings bookingOccupiesDay allows (:491) and labels manager site bookings with managerSiteBookingDisplayTitle (:515). The bookingOccupiesDay filter applies to labour bookings only; manager site bookings are filtered by person and date window, not status (:505–506): say if that is intended. Web's Warnings leave rows already go through it (lib/warnings/leaveCoverageWarnings.ts :53).
- managerSiteBookingDisplayTitle (:285). Its second argument is a Map (projectsById). For the packed export take plain JSON instead (for example the projects array { id, jobNumber, siteName }, or an id → title object), keeping web's own Map form if you prefer; say which you chose.
Do not pack holidayRecordLabourInput for Android: parseHolidayDocument plus the packed labourHolidayInput already cover it. Pack it too only if iOS needs it; say so.
Fixtures: each function on a small organisation (an admin, a manager, an operative, a ghost operative, a same-email pair folded by userIdAliases, a placeholder roster row); leaveCoverageRowsForDays with a confirmed and a cancelled booking on a leave day, a half-day leave, a bank holiday, and a manager office day.

P166 (b) — Ideally: a rulebook version of unbookedLabourInputFromStores
Today lib/warnings/unbookedLabourWarnings.ts :33–117 (app code) builds the unbookedLabourRows input: settings fields, weekdayPaidHours, the payroll policy state, people via labourPersonFromUser, operatives via labourRosterOperative, bookings filtered by bookingOccupiesDay(status), a set operativeId and the window (:88–92), each with its organisation-zone day key, manager site bookings filtered by userId and window only (:105–107), and holidays via holidayBookingLabourInput. The rule's LabourBooking has no status, so every app must repeat that filter, or a cancelled booking hides the person.
Ask: a packed builder (name your choice, for example unbookedLabourInput) taking plain JSON: { bookings (with status and a day key or an ISO moment), managerSiteBookings, operatives, users, holidays (labourHolidayInput rows), warningDetection, payrollPolicy, payrollPolicyState, startDayKey, endDayKey, timeZone, scope, userIdAliases, bankHolidayDayKeys } → the unbookedLabourRows input, with the same filters as today. Then web's Warnings, weekly report and Book labour call it. Say whether manager site bookings are meant to skip the status filter (they do today) and keep it as it is.
Fixtures: a cancelled booking does not hide the person; a booking outside the window is dropped; a same-email booking counts for the kept person; a manager office day counts.

Unblocks: Android's "Sync rulebook <VERSION>" PR, then Warnings lists the unbooked-labour and annual-leave rows (rows kept in the viewer's scope with isWarningRowInScope, as iOS). iOS can drop its Swift input builders in WarningsComputation.

REPORT BACK: PR link, new version, the exports added, the form chosen for managerSiteBookingDisplayTitle's projects, whether (b) shipped and under what name, any owner question asked and his answer, and the iOS hand-off file name. End with one line the owner can copy: "rulebook X.Y.Z merged".
```

---

## PART A2 — paste into the web chat (P165, P159, P160, P153, P154, P155, P158)

```text
Task: one rulebook release with seven small proposals from the Android chat, in this order: P165, P159, P160, P153, P154, P155, P158. Each is a rule or a piece of wording that web and iOS work out in app code today, so the three apps show different things. Android shows the rulebook's answer and leaves the rest out until these ship. It follows PART A1 (P166), which must be merged first.

CONTEXT
- The Android app runs the packed rulebook through RulebookEngine, the twin of iOS CanonicalBusinessEngine.swift, and never writes a business rule in Kotlin.
- Android and iOS are read only from here. Do not change either repo. Write the iOS hand-off with npm run rulebook:handoff as usual.
- Follow this repo's AGENTS.md / CLAUDE.md: Rule 0, a rulebook version bump (minor) with a changelog entry in docs/RULEBOOK.md (§11 Manage Users, §9 Annual leave, §12 My Profile, §34 Tasks, §35 main pages, §16 for the auth-claims marker), tests in canonical.test.ts, contract fixtures, build:canonical, the manifest updated, docs/CANONICAL_ARCHITECTURE.md updated (CLAUDE.md rule 3).
- No Firebase rules, indexes, Cloud Functions or Firebase project settings change. Do not read or query production data. Billing is not touched.

RULES FOR THIS JOB
- Before adding a function, search lib/canonical for one that already does it; reuse it and say so.
- Where web and the iPhone differ today (each item names the differences found), STOP and ask the owner, plain English, one question per difference, with your recommendation. Do not pick an answer yourself.
- Plain JSON in and out. No Intl / toLocale text: use englishText.ts.
- Own branch, independent review. One PR, or one per item if that reads better. Use this repo's own PR template (its 3-factor table: Web / iOS / Shared rule) and fill it from the table below; put the Android line in the PR's notes. Do not merge without the owner.

| | What changes | Files |
|---|---|---|
| Web | New exports below; Manage Users, My leave, My Profile figures, Tasks and the menu labels switched to them | lib/canonical, components/users, components/annual-leave, components/settings, components/tasks, lib/navigation, lib/auth |
| iOS | Nothing in this PR (hand-off file for the iOS chat) | — |
| Android | Nothing in this PR (synced later in "Sync rulebook <VERSION>") | — |
| Shared rule | P165, P159, P160, P153, P154, P155, P158 | lib/canonical, docs/RULEBOOK.md |

ITEMS

P165 — Same-email ids in accountTypeSyncState (Android known issue #107)
accountTypeSyncState (lib/canonical/permissionLevels.ts :696) reads members.{person.id} only. The roster keeps one users document per email (rosterPeople) and a type change writes every same-email document, so the kept id may not be the members key. iOS then looks the entry up under a same-email id that is a key, in Swift (AppUser.accountTypeSyncState(in:), Rulebook+PermissionLevels.swift :587–606, "Reported to web"); web ManageUsersScreen and Android pass the kept id, so such a person can be listed on web and Android and not on iOS.
Ask: accountTypeSyncState also reads person.sameEmailUserIds (the first that is a members key). Also settle what no members map means: web shows nothing (ManageUsersScreen.tsx :326–340, liveMembers null), iOS and Android compare with an empty map, so an admin with no entry is listed there. Write the answer into the rule or RULEBOOK §11. That second part is an owner question (recommendation yours).
Fixtures: a same-email pair where only the other id is a members key; no members map.

P159 — The leave decision-note line (Android known issue #96)
Android shows the rulebook's note ("Note: …", parseHolidayDecisionNote) for any status; iOS HolidayRowView hides it on a pending request (a Swift condition, HolidayView.swift :2352–2357); web labels it "Manager note: …" for any status (components/annual-leave/PersonalLeave.tsx :657).
Ask: holidayDecisionNoteLine(record) → the line to show (label included) or null, with the status rule. The label and the pending case are owner questions.
Fixtures: approved with a note, pending with a note left from an earlier decision, no note.

P160 — Days text and the My Profile figures card's words (Android known issue #97 (4))
iOS writes the card's days as "1 day" / "2.5 days" in Swift (MyProfileFiguresCard.daysText, one decimal) and its row values and captions ("23 days left", "after 1 day awaiting approval", "Days taken this leave year: 2.5", "1 expired · 1 expiring soon") in the view; web has its own (lib/annualLeave/formatLeaveDays.ts daysLabel / formatDayCount, used by components/settings/MyProfileFigures.tsx :12). Android writes the days text in Kotlin for display only, as a stopgap it wants to remove.
Ask: formatLeaveDays(days) in lib/canonical, and ideally myProfileFigureLabels(summary) over myProfileSummary's answer giving each row's value and caption. Compare web's and the iPhone's words; any difference is an owner question. Also Swift logic the iPhone's card leans on (Android plan WAVE8_PLAN.md :181): RulebookPeople.ownerIds (iOS listens to the account id only here) and the pay record / adjustments wait times. Say whether either belongs in the rulebook; if not, say so and leave it.
Fixtures: 0, 1, 1.5, 2.5, 23 days; an expired and an expiring allowance.

P153 — Task search (Android known issue #87)
iOS searches title, details, and the task's job number and site name on the Tasks hub (TasksDetailView.swift :172–186), title and details on a job's tab (ProjectDetailView.swift :2769–2775); web searches its own fields (title, job, assignee names: components/tasks/upgrade/TaskList.tsx searched, :293). The three apps do not match the same words; Android has no search box until this ships.
Ask: taskSearch(tasks, query, { locations, names }) in lib/canonical/taskViewing.ts (case- and space-insensitive, the fields named once). Optionally in the same change: taskAssigneeFilterOptions with counts for the "Assigned to" choices (web foldTaskFilterPeople, TaskList.tsx :211–212; iOS TaskAssigneeFilterChoices.build). Which fields count is an owner question.
Fixtures: a match on each field; mixed case and extra spaces; no match.

P154 — Pruning remembered task filters (Android known issue #88)
Once every list has loaded, iOS drops remembered filter values no longer offered (TaskViewingRulebook.pruned, Rulebook+TaskViewing.swift :310–328: project, small works, creator, and an assignee key not among the person keys unless it starts "id:"); web prunes project, small works and creator only (TaskList.tsx prunedFilters, :238). Android passes stored values to parseTaskFilters / filterTasks as they are.
Ask: pruneTaskFilters(filters, { locations, options, personKeys }) in lib/canonical/taskViewing.ts, called only once the screen's inputs have loaded. The assignee difference is an owner question.
Fixtures: a stale project id, a stale creator, a stale assignee, an "id:" assignee kept.

P155 — Organisation navigation labels (Android known issue #89)
Organisations can rename menu entries in organizations/{id}.settings.uiLabels.navigationLabels. Web reads them in app code, lib/navigation/sharedUiLabels.ts (DEFAULT_NAVIGATION_LABELS :1, FORCED_NAVIGATION_LABELS :37, getNavigationLabel :43, a stored "Sub contractor" read as "Sub Contractors" :54). iOS has its own (UserStore.navigationLabel / normalizedScheduleNavigationLabel, Core/UserStore.swift :1741–1764; OrganizationUILabels.defaultNavigationLabels, Models/AppModels.swift :1404–1425), and its defaults differ: "Small works" and "Operatives" against web's "Small Works" and "Manage Operatives". Android shows the default names and does not read the setting.
Ask: NAVIGATION_LABEL_DEFAULTS and navigationLabel(orgSettings, key, fallback) in lib/canonical (one default list, the forced names and the "Sub contractor" fix in one place), with the keys each app passes for each row. The differing defaults are an owner question (recommended: web's, since web owns the setting). This repo's AGENTS.md rule 4 says UI and navigation stay in the app: if only the label rule (defaults, forced names, the "Sub contractor" fix) belongs in lib/canonical and the keys per row stay in each app, do that and say so.
Fixtures: no setting; a rename; a forced key; "Sub contractor".

P158 — Reading the auth-claims marker (Android known issue #93; low priority)
The marker users/{uid}/private/authClaims { v } is read in app code on web (lib/auth/authClaimsRefresh.ts :28, markerVersion: a finite number) and iOS (FirebaseBackend+AuthClaims.swift :58–63, markerVersion(from:)). lib/canonical/authClaims.ts exports the path and authClaimsTokenIsStale but no reader.
Ask: authClaimsMarkerVersion(markerData) → number or null in lib/canonical/authClaims.ts, used by web for the "same v again" check. No owner question. Leave it for the next release if it delays this one, and say so.
Fixtures: { v: 3 }, { v: "3" }, { v: true }, {}, null.

REPORT BACK: PR link(s), new version, the exports added (in the order above), the existing exports reused, every owner question asked and his answer, and the iOS hand-off file name. End with one line the owner can copy: "rulebook X.Y.Z merged".
```

---

## PART A3 — paste into the web chat (P157, P152, P150)

```text
Task: one rulebook release with three proposals from the Android chat, in this order: P157, P152, P150. They are schedule and offline rules the iPhone works out in Swift today. Web has no offline queue and shows no group bookings, so web only owns the rule; the phones call it. It follows PART A2, which must be merged first.

CONTEXT
- The Android app runs the packed rulebook through RulebookEngine, the twin of iOS CanonicalBusinessEngine.swift, and never writes a business rule in Kotlin. Android parked its own copies (no PR) rather than ship them.
- Android and iOS are read only from here. Do not change either repo. Write the iOS hand-off with npm run rulebook:handoff as usual.
- Follow this repo's AGENTS.md / CLAUDE.md: Rule 0, a rulebook version bump (minor) with a changelog entry in docs/RULEBOOK.md (§2 Offline rules for P150 and P152; the scheduling section for P157), tests in canonical.test.ts, contract fixtures, build:canonical, the manifest updated, docs/CANONICAL_ARCHITECTURE.md updated (CLAUDE.md rule 3).
- Writes use the rulebook's write builders plus writeMetadataFields, partial updates only. No Firebase rules, indexes, Cloud Functions or Firebase project settings change. Do not read or query production data. Billing is not touched.

RULES FOR THIS JOB
- Reuse what exists: offlinePolicy.ts and bookingTombstones.ts (offlineDeleteReplayDecision, OFFLINE_PENDING_SYNC_LABEL), bookingUpdateWriteFields (workDocumentReaders.ts :333), writeMetadataFields, bookingOccupiesDay, organizationTimeZone, weekdayPaidHours, bookingHoursLabel.
- Owner questions already open in the Android chat are written below as Q138, Q139 and Q147: ask the owner each one, with the recommendation given. Ask any new difference the same way. Do not pick an answer yourself.
- Own branch, independent review. Use this repo's own PR template (its 3-factor table: Web / iOS / Shared rule) and fill it from the table below; put the Android line in the PR's notes. Do not merge without the owner.

| | What changes | Files |
|---|---|---|
| Web | New exports below (web shows the group header only if the owner says so) | lib/canonical |
| iOS | Nothing in this PR (hand-off file for the iOS chat) | — |
| Android | Nothing in this PR (synced later in "Sync rulebook <VERSION>") | — |
| Shared rule | P157, P152, P150 | lib/canonical, docs/RULEBOOK.md |

ITEMS

P157 — The job page's day list figures and group bookings (Android known issue #92)
iOS's day list on a job's Scheduling page (ProjectDetailView.swift: schedulingDayCard :2224–2288, schedulingGroupedOperativeRows :2290–2350, detachBookingFromGroupAndEdit :2352–2362) works out in Swift: (a) which of a day's labour bookings form a group (bookingGroupId not blank and more than one booking that day) and the header "Group booking · N people"; (b) the day's "N booked" (labour, manager schedule and subcontractor bookings that occupy the day, schedulingDayBookedCount :1907) and "+Xh OT (x1.5)" (each booking's overtime beyond the paid standard day, summed, rounded to the half hour, with the day's multiplier: schedulingDayOvertimeTotal :1913, formatSchedulingOTHours :1938, otMultiplierBadgeLabel :1946); (c) the order within each section (start time; firms by slot); (d) a tap on a group member first writes the booking without its bookingGroupId; (e) a firm booking's paid hours text and its colour (amber above 0.05h of overtime, :2470–2474). iOS makes groups when more than one person is booked at once (ScheduleBookingConflictSupport.swift :140–143). Web shows no group anywhere.
OWNER QUESTION Q139: show the iPhone's group bookings display (header and Edit group) on a job's Scheduling page? Recommended: yes.
OWNER QUESTION Q147: iOS has the day list's code but nothing at iOS 6362bd1 shows it; Android shows it under the grid. Keep it on Android (recommended), or remove it until iOS shows it again? Ask the owner, and note it for the iOS chat.
Ask: jobScheduleDayList({ dayKeys, bookings, managerSiteBookings, subcontractorBookings, settings, timeZone }) → per day: ordered rows with the group each belongs to, the group header text, bookedText, overtimeText, and a firm booking's paid hours text; and bookingLeaveGroupWriteFields(booking) (a partial update removing bookingGroupId, with writeMetadataFields) if leaving a group on tap stays a rule.
Fixtures: a group of three and a lone booking on one day; a cancelled booking not counted; overtime on two bookings; a firm's booking with overtime; a clocks-change day in Europe/London.

P152 — The schedules' overlay of queued booking changes (Android known issue #53)
iOS shows this phone's queued booking saves and hides its queued deletes on the schedules until replay, in Swift: OfflineOutboxStore.pendingLabourBookings (Core/OfflineOutboxStore.swift :258–287), pendingDeletedBookingIds (:290–307), BookingStore.overlayingPendingOutbox (Core/BookingStore.swift :1472–1482, called from applyRemoteBookings :1434–1440 and :250) and ManagerScheduleStore.withoutQueuedDeletes (:146–150). RULEBOOK §2 :93 says Daily Overview and My Schedule "are never recalculated from unsynced local changes". Android shows the server copy with a "Pending sync" mark and nothing else until replay.
OWNER QUESTION Q138: should queued booking changes feed Daily Overview and My Schedule? (a) show them on the schedules and in totals and warnings, as iOS seems to; (b) show them only as rows marked "Pending sync", never in totals or warnings; (c) keep Android's behaviour until this rule decides. Android recommended (c) for itself and asks you to settle (a) or (b) here so all three match.
Ask: offlinePendingBookingOverlay({ stored, queue, collection, organizationId }) → the documents to show, settling (a) which fields win for a queued edit (the whole queued copy, as iOS, or the queued changed fields over the stored copy, as Android queues them: bookingUpdateWriteFields set / remove with its previous copy), (b) whether managerSiteBookings saves are overlaid or only their deletes hidden, (c) how a queued Replace counts, (d) by Q138, whether the result may feed dailyOverviewDay and myScheduleClashMarkers or only the rows shown. Update RULEBOOK §2 :93 to match.
Fixtures: a queued edit, a queued delete, a queued Replace, a manager schedule save and delete.

P150 — Offline retry backoff (Android known issue #53)
iOS retries the offline queue on a timer while retryable changes wait: 60, 120, 300, then every 600 s; something newly queued restarts it at 60 s; timer passes do not count as tries; only online and only when no pass is running (Core/SmartCacheService.swift :26–46, OutboxRetryPolicy). Those are Swift constants; lib/canonical has no retry export. Android replays on reconnect, launch, sign-in, a new change, the app returning to the foreground, Retry now and Sync now, but has no timer.
Ask: OFFLINE_RETRY_DELAYS_SECONDS = [60, 120, 300, 600] and offlineRetryPlan({ pass, previousRetryable, retryable, online, syncing }) → { delaySeconds, restart, retryNow, keepRetrying } in lib/canonical/offlinePolicy.ts. No owner question unless you change iOS's numbers.
Fixtures: passes 0 to 5; a new change resets to 60; offline; a pass running.

REPORT BACK: PR link, new version, the exports added, the existing exports reused, the owner's answers to Q138, Q139, Q147 (and any new question), and the iOS hand-off file name. End with one line the owner can copy: "rulebook X.Y.Z merged".
```

---

## PART A4 — paste into the web chat only if the owner answers Q144 "yes" (P156, Firestore rules)

```text
Task: one Firestore rules change from the Android chat, P156. Low priority. It tightens two rules. Only Android's writes were tested (its writer rules tests on the Firebase emulator: none would be refused); you must check web's and iOS's writes before tightening (see RULES below). It needs a rules deploy, which the owner does himself.

CONTEXT
- Android's writer rules tests (BookingWriteRulesEmulatorTest, OwnAccountRulesEmulatorTest; Android known issue #91) found, against this repo's firestore.rules at 5ff59d8: (1) a booking edit (bookings update, firestore.rules :1665–1675) and a person's own users/{uid} update (userUpdateAllowed, :762–763) do not check the write metadata: an updatedBy naming someone else or an updatedFrom of 'desktop' is accepted, while the operatives and managers rules check both with writeMetadataKeysValid (:471); (2) a booking delete by an admin or the job's manager is accepted without its deletedBookings/{id} tombstone (the tombstone is the apps' discipline, RULEBOOK §2, not the rules').
- Three writes are refused WITH the metadata, by design, and must stay so: worksListPicks/{uid}, users/{uid}/private/taxIds, and a booking tombstone. The inbox mark-read writes { isRead } only (RULEBOOK §13).
- Android and iOS are read only from here. Do not change either repo.

RULES FOR THIS JOB
- Follow this repo's AGENTS.md / CLAUDE.md. CLAUDE.md rule 6 applies to any firestore.rules change: update the rule text in docs/RULEBOOK.md (§16), bump its Version with a changelog entry, run npm run build:canonical and npm run rulebook:handoff. Also its rules-change process: tests in tests/*.rules.test.ts (for example tests/bookingPersonId.rules.test.ts, tests/profileSave.rules.test.ts), run on the Firebase emulator only. Never deploy. Do not read or query production data. No Cloud Functions, indexes or Firebase project settings change. Billing is not touched.
- Before tightening, check every web and iOS write to bookings and to the own users document sends writeMetadataFields (grep the write builders and call sites). If one does not, STOP and tell the owner which; do not loosen or change the app in this PR.
- Requiring the tombstone in the same commit (existsAfter of deletedBookings/{id}) can refuse an old phone build's delete. Ask the owner before adding it (recommendation yours), and say whether minimumAndroidBuild or the iOS minimum should be raised first.
- Own branch, independent review. Use this repo's own PR template (its 3-factor table: Web / iOS / Shared rule) and fill it from the table below; put the Android line in the PR's notes. Do not merge without the owner.

| | What changes | Files |
|---|---|---|
| Web | firestore.rules: metadata checked on bookings update and own users update; (if the owner agrees) tombstone required on booking delete | firestore.rules, tests/*.rules.test.ts |
| iOS | The rulebook hand-off (npm run rulebook:handoff output) for the iOS chat; no iOS code change expected (its writes already send the metadata, to be confirmed by the check above) | docs/ios-handoff |
| Android | Nothing (its writer rules tests pin the result) | — |
| Shared rule | Required by CLAUDE.md rule 6: RULEBOOK §16 text, a version bump with a changelog entry, npm run build:canonical and npm run rulebook:handoff | docs/RULEBOOK.md, lib/canonical/dist |

Ask: add writeMetadataKeysValid(writtenKeys()) to the bookings update and to the own users/{uid} update; optionally require the tombstone on a booking delete. Tests: a booking edit and an own-user update with wrong metadata refused, with right metadata accepted; the three exceptions above still behave as today.

REPORT BACK: PR link, the writes checked, any app write that would have been refused, the owner's answer on the tombstone, and the numbered deploy steps for the owner (what to run, what he should see). End with one line the owner can copy: "web rules P156 merged, rulebook <VERSION>, deploy pending".
```

---

## For an iOS session (do not do these in web)

```text
Task: one small iOS change from the Android chat, P161. It needs nothing from web. Own branch and PR, this repo's normal process, independent review, no merge without the owner.

P161 — Who sees the Working hours history (Android known issue #99 (2))
iOS shows the Working hours history card when Swift isRosterAdmin is true (isSuperAdmin || adminAccess || role == .admin, Models/AppModels.swift :857), passed as showsHistory from OrganisationSettingsHubView.swift :166 to OrganisationWorkingHoursView (:70–73). That is a permission decision in Swift. Android asks the rulebook, permissionLevelOf(user) == "admin" (the Working hours save's gate), which also counts a stored role "super_admin" / "superadmin" with no flag.
Ask: pass showsHistory from CanonicalBusinessEngine.permissionLevelOf(user) == "admin" instead of isRosterAdmin. If the engine has no answer, hide the card, as today. List anyone who would now see or lose the card (a stored role super_admin / superadmin with no flag), and ask the owner if that changes who sees it in his test organisation. Getting started's link to the page is left as it is.
Tests: a ProjectPlannerTests case for admin, manager, operative and a stored "super_admin" role.

REPORT BACK: PR link, who changes, the owner's answer if asked.
```

The other iOS parts of P150, P152, P155, P157, P165 and P166 (calling the new exports instead of the Swift copies) come from web's hand-off file after each release, as usual; nothing extra to paste.

---

## Summary

| Proposal | One line | Part | What Android does after it lands, and what it unblocks |
|---|---|---|---|
| P166 | Pack `labourPersonFromUser`, `labourRosterOperative`, `leavePeopleFrom`, `leaveCoverageRowsForDays`, `managerSiteBookingDisplayTitle`; ideally a packed `unbookedLabourInputFromStores` | A1 | Sync, then Warnings lists unbooked-labour and annual-leave rows (closes known issue #108 except the card words, P64) |
| P165 | `accountTypeSyncState` reads same-email ids; what no `members` map means | A2 | Sync; Manage Users' notice matches iOS and web (#107 (1), (8)) |
| P159 | `holidayDecisionNoteLine` | A2 | My leave's note line from the rulebook (#96) |
| P160 | `formatLeaveDays` / `myProfileFigureLabels` | A2 | The figures card's Kotlin days text removed (#97 (4)) |
| P153 | `taskSearch` (and `taskAssigneeFilterOptions`) | A2 | Android adds the Tasks search box (#87) |
| P154 | `pruneTaskFilters` | A2 | Stale remembered filters dropped as on the other apps (#88) |
| P155 | `NAVIGATION_LABEL_DEFAULTS`, `navigationLabel` | A2 | The tab bar and More read the organisation's names (#89) |
| P158 | `authClaimsMarkerVersion` (low priority) | A2 | The marker read through the rulebook (#93) |
| P157 | `jobScheduleDayList`, `bookingLeaveGroupWriteFields` (Q139, Q147) | A3 | The job's day list gets group headers, "N booked" and overtime (#92) |
| P152 | `offlinePendingBookingOverlay` (Q138) | A3 | The parked overlay is rebuilt on the rule, or dropped (#53) |
| P150 | `OFFLINE_RETRY_DELAYS_SECONDS`, `offlineRetryPlan` | A3 | Android adds the retry timer (#53) |
| P156 | Rules: metadata on bookings and own-user updates; tombstone on delete (Q144) | A4 | Sync rulebook <VERSION>; then the writer rules tests expect the refusals (#91) |
| P161 | iOS asks `permissionLevelOf` for the Working hours history | iOS | Nothing (#99 (2) closes when iOS ships) |
| P151, P162, P163, P164 | Reserved, never used | — | — |

⏳ Waiting on the owner to paste PART A1 (P166) into a web chat · Next: A2, A3, then A4 if Q144 is "yes"; the iOS section at any time · Your move: paste PART A1 now; when web reports a version, type `rulebook <VERSION> merged` here.
