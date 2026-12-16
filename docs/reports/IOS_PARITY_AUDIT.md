# iOS parity audit: what Android still lacks compared with the iPhone

**Written:** 14 Dec 2026. **Docs only:** no code changed.
**Read:** iOS `project-planner-ios` main `9ca3b11` (12 Dec), web `project-planner-web` main `5ff59d8f` (rulebook **1.122.3**), Android `main` `0a22aef` (mirror **1.122.2**).
**Numbering:** this audit takes **no new P, Q or known-issue numbers**. New web proposals are written "P number pending"; new owner questions "Q number pending". Existing numbers (P1–P171, Q1–Q154, D1–D3, known issues up to #136) are quoted as the earlier plans gave them.

## In plain English (for the owner)

You asked how far Android is from looking and working exactly like the iPhone. I compared every iPhone page, sheet and pop-up page with Android, one by one.

1. **Android has about half of the iPhone today** [Likely]. Of the iPhone's **218 pages and sheets**, Android has **63 fully**, **74 in part** (usually you can look but not change), and **81 not at all**. Scoring a full page as 1, a part page as ½ and a missing page as 0 gives **46%**. A second check gives the same picture: **56%** of the iPhone's fixed screen words (1,310 button, title and label texts) also exist in Android's text.
2. **What is done well** [Certain]: signing in, the gates, Settings and your own account pages (92–93%), overtime and PAYE claims (68%), offline and sync, and reading almost everything (Daily Overview, My Schedule, jobs, leave, timesheets, materials, warnings, people).
3. **What is missing is mostly "doing" things** [Certain]: making new bookings, booking or approving leave, signing timesheets, creating tasks, adding materials, adding or editing users, creating jobs, generating the weekly report, and the Health & Safety tools.
4. **Why it is missing** [Certain]: for **144 of the 155** pages that are not fully built, the main reason is that **web has not yet put the rule Android needs into the shared rulebook**. Android is not allowed to write those rules itself (AGENTS.md hard rule 3), so it waits. Web's rulebook has not gained a new function since 1.122.2 (8 Dec): 1.122.3 only adds wording about who gets Book labour (`canScheduleOperatives`, already used by Android). Only **7** pages are waiting on Android work alone, and **4** on a decision from you.
5. **Pushes still never reach an Android phone** [Certain]: web must first let Android save its push token (P41). This is the most visible difference after the missing actions.
6. **What Android can build now, without waiting** [Likely]: four small slices (list below); the first, the rulebook 1.122.3 sync, is already PR #195. They lift the screen score by only 1–2 points (five overtime and PAYE claims pages become whole, and three built pages get iOS's words). Everything bigger waits on web or on a new rule.
7. **New rules found that only the iPhone works out** [Likely]: six (N2, N3, N4, N6, N7, N8), listed at the end, as possible new web proposals. Two earlier candidates are not new: N1 is already P27 item 44, and N5 was wrong (iOS passes the organisation's calendar).

**Your choices** (the facts for each are in "Owner decisions" below; no option is preferred here):
- (a) whether to build the "build now" slices, and in which order;
- (b) which web work to ask for first. The top five gaps wait on: the booking and leave builders (P51–P57), the timesheet set (P84–P90), and the task and materials set (P62–P69). The paste order in place now is `docs/reports/PARITY_ROADMAP.md`; changing it is yours;
- (c) whether to send the six new proposals (N2, N3, N4, N6, N7, N8) with that web prompt, later, or not at all.

## How this was measured

- **iOS screens** [Certain]: every SwiftUI `View` that is shown as a page, sheet or full-screen cover (found by reading each `.sheet`, `.fullScreenCover`, `.navigationDestination` and `NavigationLink` and the type it opens; 180 such types), plus the tab and root pages they hang from. The independent review found 11 sheets and pages the first pass missed (two PAYE claims pages, two timesheet manager sheets, the job page's site audits, three H&S upload sheets, two booking editor sheets and a Help category page); they are counted here. Small parts inside a page (rows, cards, tiles) are not counted as screens. Alerts and confirmation dialogs (127 on iOS) are counted as part of their page's actions. iOS has no new screen file since the parity checklist of 8 Dec (`git diff --diff-filter=A` over `Views/`, `PPDesign/`, `Core/` from 717854c to 9ca3b11 adds only six `Core/` helper files).
- **Not counted** (legacy, unused on iOS; owner decision D3): `CreateManagerView`, `EditOperativeView` (`OperativesView.swift` :821), `EditMaterialView`, `EditWholesalerView`, `AppearanceModeView`, and the old `GeneralAppSettingsView` sheet route.
- **Android match** [Certain]: each iOS screen is matched to its Android screen through `ui/nav/PageRegistry.kt`, `ui/tabs/MainTabs.kt` and each feature package, and the status taken from the screen code and the parity checklist's A-rows (`docs/ANDROID_PARITY_CHECKLIST.md`, kept up to date by every merged slice), checked against the code. **Built** = the page and its main actions are there (small word or layout differences may remain, with a known-issue number). **Partly** = the page is there but actions or states are missing. **Missing** = no Android page.
- **Score** = (Built × 1 + Partly × ½) ÷ all screens. It is rough: a big page and a small sheet count the same.
- **Words** [Likely]: every fixed text in `Text("…")`, `Button("…")`, `Label("…")`, `navigationTitle`, `Section`, `Toggle`, `alert` and `confirmationDialog` in iOS `Views/` was looked for in Android's strings and Kotlin. 731 of 1,310 were found (56%). Buttons and labels alone: 71%, but short words such as Cancel and Save lift that figure. Texts with a variable in them and texts that come from the rulebook are not in this count, so the real match is somewhat higher.
- **Paths**: iOS paths start at `Project Planner/`. Android paths starting `ui/` are under `app/src/main/java/us/projectplanner/android/`; `res/` paths are under `app/src/main/`.
- **Gap types**: (a) missing screen; (b) missing action or control; (c) behaviour difference (states, empty or error texts, offline, notices sent); (d) look or word difference; (e) a rule iOS works out in Swift with no rulebook export.
- **Causes**: Android not built yet; waiting on a web rulebook export (P number); waiting on an owner decision (Q or D number); iOS-only rule (iOS works it out in Swift; a new web proposal, or iOS should follow the rulebook).
- **Size**: S about a day, M a few days, L a week or more.

## Summary numbers

### Screens by area

| Area | iOS screens and sheets | Built | Partly | Missing | Match score |
|---|---|---|---|---|---|
| Start-up and gates | 12 | 10 | 2 | 0 | 92% |
| Home and shell | 10 | 4 | 4 | 2 | 60% |
| Notifications and offline | 4 | 2 | 2 | 0 | 75% |
| Settings and account | 14 | 12 | 2 | 0 | 93% |
| Daily Overview and My Schedule | 9 | 2 | 3 | 4 | 39% |
| Bookings | 12 | 2 | 3 | 7 | 29% |
| Works and job page | 14 | 1 | 6 | 7 | 29% |
| Tasks | 9 | 2 | 3 | 4 | 39% |
| Deadlines | 6 | 0 | 2 | 4 | 17% |
| Warnings and reports | 5 | 2 | 2 | 1 | 60% |
| Annual leave | 8 | 2 | 3 | 3 | 44% |
| Timesheets | 12 | 0 | 4 | 8 | 17% |
| Overtime and claims | 14 | 7 | 5 | 2 | 68% |
| Materials and wholesalers | 15 | 4 | 6 | 5 | 47% |
| People and qualifications | 17 | 1 | 6 | 10 | 24% |
| Clients, subcontractors, compliance | 14 | 3 | 6 | 5 | 43% |
| Organisation settings | 10 | 2 | 7 | 1 | 55% |
| Site | 33 | 7 | 8 | 18 | 33% |
| **All areas** | **218** | **63** | **74** | **81** | **46%** |

"Match score" counts Built as 1, Partly as ½, Missing as 0. [Likely]

### Why things are missing

| Cause | Screens not fully built (main cause) | Detailed gaps in the 15 deep areas |
|---|---|---|
| Android not built yet | 7 | 5 |
| Waiting on a web rulebook export | 144 | 71 |
| Waiting on an owner decision | 4 | 5 |
| iOS-only rule | 0 | 7 |
| **Total** | **155** | **88** |

A screen can wait on several causes; the table counts the main one. Of the 155 screens not fully built, **5 can be built now and 2 in part**; of the 88 detailed gaps, **4 can be built now and 1 in part**. "iOS-only rule" in the screens column is 0 because every such screen also waits on a web export, which is counted as its main cause. [Likely]

### The 15 biggest gaps for people using the app

Ranked by how many people hit them and how often. "Waits on" names what must happen first.

| # | Gap (plain English) | Who it hits | Waits on | Size | Detail |
|---|---|---|---|---|---|
| 1 | **No new bookings.** Book labour, Schedule booking from a job, quick add on the grid, Schedule subcontractor and Book yourself in are all missing; only existing bookings can be edited or deleted | Every manager, every day | Web: P51, P52, P53, P54, P55. Who gets Book labour is settled (rulebook 1.122.3) | L | G19, G21, G25–G28 |
| 2 | **Can't book time off or cancel leave** | Everyone | Web: P51, P55, P56, P57 | L | G57, G58 |
| 3 | **Can't approve or decline leave** (Team "Waiting for you", Tasks hub) | Line managers, admins | Web: P62, P63, P65 | M | G45, G59 |
| 4 | **Can't sign your own timesheet**, add price work or expenses to it | Every operative, each pay period | Web: P84, P85, P86, P87, P90 | L | G65, G66 |
| 5 | **Managers can't review, sign off or export timesheets** | Line managers, admins | Web: after 4, plus P22, P88 | L | G69, G70 |
| 6 | **Push notifications never arrive on Android**; no phone reminders (cut-off, expiries, deadlines, timesheets) | Everyone | Web: P41, P5; reminders P70 | M (push), L (reminders) | G12, G15 |
| 7 | **Tasks can't be created, edited, started or completed** | Managers and operatives | Web: P62, P63, P66 | L | G43, G44 |
| 8 | **Materials can't be added or sent** (lines, Submit All, quote and order emails) | Managers and operatives ordering | Web: P62, P63, P68, P69, P79 | L | G76, G77 |
| 9 | **Weekly report can't be generated** (Excel and PDF) | Admins, each week | Web: P89, P93 | L | G55 |
| 10 | **Can't add or edit users** (Add user wizard, Edit user, row actions, user type) | Admins | Web: P100–P106, P21 | L | G82–G85 |
| 11 | **Can't create or edit projects and small works** (and assigned managers, map pin) | Admins, managers | Web: P109, P101, P113; owner Q47 | L | G34, G39 |
| 12 | **Warnings are incomplete**: no unbooked-labour or leave-cover cards, no Dismiss, no "Book labour for this day" | Managers | Web: P166, P63, P64, P71 | M | G49–G51 |
| 13 | **Home is thinner**: no three figures, Heads up pill, Warnings and Tasks chips, Quick actions or Main Menu quick create | Everyone, every launch | Web: P24; Main Menu quick create also P109, P100, P62 | M–L | G1–G7 |
| 14 | **Deadlines can't be created, rescheduled, completed or seen on a timeline** | Managers | Web: P67, P21 | L | inventory "Deadlines" |
| 15 | **Health & Safety tools**: no issuing, signing or tracking of toolbox talks, no document upload | Managers and operatives on site | Web: P28, P133–P138, P141, P142 | L | inventory "Site" |

Next in line: the site map has no map (owner Q94, Q95; P28 item 49, P139); project site audits can't be created (P130, P131, P141, P10); the variation editor and tracker (P132, P133, P141, P142); "Add this week to Calendar" (P147); forced update for Android (P1); profile photo (P58).

### What Android can build now, without waiting on web

Each slice uses only functions already in the rulebook and needs no owner answer. Each is its own branch and PR, with an independent review. The order below is only the order of size and dependency; which slices to build, and when, is your call. [Likely] for all, unless tagged.

| # | Slice | What it adds | Rulebook function (iOS wrapper) | Size |
|---|---|---|---|---|
| 1 | **Sync rulebook 1.122.3** | Already open as **PR #195** ("Sync rulebook 1.122.3"). Nothing more to build here [Certain] | none new | — |
| 2 | **"Custom date range" pages** (overtime and PAYE claims) | The "Custom date range" tile and page on a person's overtime ranges and on the PAYE claims ranges (G71) | `payeCustomRange` (`CanonicalBusinessEngine.payeCustomRange`, `Core/Rulebook+PayeOvertime.swift:735`); iOS `Views/Overtime/OvertimeViews.swift:571`, `Views/Overtime/PayeClaimsViews.swift:252` | S |
| 3 | **Past payruns pages** (PAYE claims, and the overtime twin) | Past payruns as their own page, as on iOS, instead of inline on the ranges page (`ui/pay/PayScreens.kt:144`), with the saved reports; iOS's headings "SAVED OVERTIME REPORTS" and "Saved reports could not be loaded." (G73) | `payePastPayruns` (`Core/Rulebook+PayeOvertime.swift:709`); iOS `Views/Overtime/PayeClaimsViews.swift:161`, `Views/Overtime/OvertimeViews.swift:492` | S |
| 4 | **Word fixes on built screens** | Claims audit picker empty text ("You have no personal site audits. Create one in Site audits → Personal.", G75); "Opening weekly report…" (G55); "Checking your account…" on the terms gate | none (words only) | S |

**Taken off the build-now list after review** [Certain unless tagged]:
- **Timesheet status cards (G67, G68)** wait on **P84**. `signedTimesheetChangeDetails` needs the sheet's live lines, which iOS builds in Swift (`Core/TimesheetPayrollCollector.swift:89`, `Core/Rulebook+SignedTimesheetChanges.swift:579`, `Views/InvoicingView.swift:3057`). A possible part [Guessing]: for an **unsigned** sheet iOS passes no change (`Views/InvoicingView.swift:3010`), and the other inputs of `timesheetNextStep` (`Core/Rulebook+TimesheetClarity.swift:135`) come from exports (`timesheetSelfSigned`, `hasActiveLineManager`, `timesheetDaysForPerson`, `canCreateTimesheetRevision`). But iOS's own "is this sheet signed" test is Swift (`Core/Rulebook+SignedTimesheetChanges.swift:609`: operative signed, or a weekly-report override), and the export `isTimesheetOperativeSigned` may not match it. So that part needs a check before it can be listed.
- **Tasks hub "Qualification reminders" (G46)**: the rows come from `qualificationExpiryRows` (`Core/Rulebook+PeopleHome.swift:243`), but iOS chooses each row's line in Swift (`Views/TasksDetailView.swift:59–77`). New proposal N7, and an owner question on the words.
- **Works lists empty states (G40, G41)**: which empty state shows is chosen in Swift (`Views/ProjectsView.swift:569–595`, `:685`, `:598–602`). Waits on new proposal N2.
- **Overtime "WAITING FOR APPROVAL" list (G72)**: Android already reads the requests through `parseOvertimeRequestDocument` (`core/data/.../OvertimeWork.kt:104`; iOS `Core/Rulebook+PayeOvertime.swift:1186`), but no export says which requests are waiting: iOS tests `status == "pending"` in Swift (`Core/Rulebook+PayeOvertime.swift:406`) and words the tile "Overtime request · {range}" / "N line(s)" in Swift (`Views/Overtime/OvertimeViews.swift:449–466`; the dates come from the rulebook's `formatPayePayrunDay`). Waits on new proposal N8.
- **Home "Main Menu" button (G5)**: not build-now. It sits in the Quick actions header (`Views/HomeView.swift:1211`), which waits on P24, and its Quick create rows open New project, New small work, Add user and New task, which wait on P109, P100 and P62. Android already has the menu catalogue itself (`ui/tabs/MainTabs.kt:516`).

Also not build-now: the iPhone's booking toast needs P55; the font (D1) and Android's extra Daily Overview card on Home need your decision.

### Owner decisions this audit needs

Facts only; no option is preferred here.

Your ruling of 14 Dec (`docs/HANDOVER.md`): Android matches the iPhone exactly, and where they differ the default is the iPhone's way. The questions below stay open because each also touches an AGENTS.md rule, a new rulebook export, or an iPhone feature nobody can reach; the ruling's default is noted in each.

- **D1** (open since 8 Dec): the font. iOS uses SF Pro and SF Rounded, which can't ship on Android; Android uses its system font. Every screen looks slightly different until this is chosen.
- **Q number pending: Android's extra "Daily Overview today" card on Home** (`ui/home/HomeScreen.kt:77`; iOS has none). Keep: Android shows today's overview on Home, which iOS does not. Remove: Home matches iOS (the ruling's default).
- **Q number pending: Daily Overview's error text.** iOS says "This day could not be worked out. Pull to refresh or try again shortly." (`Views/DailyOverviewView.swift:44`). Android says "Couldn't load the rules — try again", the wording AGENTS.md hard rule 3 sets. Options: keep Android's and ask iOS to match; or change AGENTS.md so Android may use iOS's words; or keep both as they are. The ruling's default would be iOS's words, which needs the AGENTS.md change.
- **Q number pending: the words of a qualification reminder.** The rulebook row has its own `message` (web `lib/canonical/warningRows.ts:47–57`, written at :309–314: "{name}'s {qualification} expired N days ago", "… expires today", "… expires in N days"). iOS ignores it on the Tasks hub and writes its own lines (`Views/TasksDetailView.swift:59–77`: "Expired N days ago. Tell your manager when you have renewed it.", "Renew today — tell your manager when complete.", "N days remaining. Tell your manager when you have renewed it."). Options: show the rulebook `message` on all apps; or add iOS's words to the rulebook (N7) so all apps use them (the ruling's default).
- **Q number pending: iOS's role-preview banner.** iOS has a "Role preview: {role}" banner (`ContentView.swift:806`), but nothing switches it on: `roleTestingPreset` is only ever set to nil (`Core/UserStore.swift:1642`, `ProjectPlannerRootView.swift:766`) [Certain]. Options: leave it off Android (iOS users never see it); or build it on Android once iOS has a way to switch it on, with a rule for who may preview. The ruling's default (match the iPhone) gives Android no banner either, as no iPhone user sees it.
- **The order of the web work.** Which web set comes first (bookings and leave P51–P57, timesheets P84–P90, tasks and materials P62–P69, push P41, or another) is your call. Each unlocks the gaps listed against it in the top-15 table. The paste order in place now is `docs/reports/PARITY_ROADMAP.md` (PR #192); this audit does not change it.
- Already open and blocking: Q27 (catalogue upload), Q43 (cut-off time), Q47 (map pin and maps SDK), Q94 and Q95 (site map), Q149 (bank-holiday notice on My Schedule).

## Screen inventory: every iOS page and sheet, with Android's twin

### Start-up and gates

| iOS screen | iOS file:line | Android file:line | Status | Gap types | Cause | Build now? | Size | Confidence | Notes |
|---|---|---|---|---|---|---|---|---|---|
| Sign in | `AuthenticationView.swift:28` | `ui/auth/SignInScreen.kt:103` | Built | e | Web export: P12 | No | S | [Certain] | Form messages still worded in Kotlin until P12 |
| Password reset sheet | `PasswordResetView.swift:4` | `ui/auth/PasswordResetScreen.kt:79` | Built | — | — | — | — | [Certain] | Full page with system back on Android (platform) |
| Forced update | `Views/ForcedUpdateView.swift:12` | `ui/gates/GateScreens.kt:113` | Partly | c | Web export: P1 | No | S | [Certain] | Built, but the rulebook answers false for Android until P1 |
| Account deactivated | `Views/AccountDeactivatedView.swift:11` | `ui/gates/GateScreens.kt:68` | Built | — | — | — | — | [Certain] | — |
| Subscription lapsed | `Views/SubscriptionLapsedView.swift:12` | `ui/gates/GateScreens.kt:68` | Built | — | — | — | — | [Certain] | Message only, no billing link (owner decision) |
| No organisation | `Views/GateAccountActions.swift:84` | `ui/gates/GateScreens.kt:68` | Built | — | — | — | — | [Certain] | — |
| Organisation deleted | `Views/GateAccountActions.swift:121` | `ui/gates/GateScreens.kt:68` | Built | — | — | — | — | [Certain] | — |
| Customer terms gate | `Views/PolicyAcceptanceView.swift:13` | `ui/legal/LegalTermsScreen.kt:92` | Built | d | Android not built yet | Yes | S | [Likely] | "Checking your account…" wording not found on Android |
| App lock | `Views/AppLockViews.swift:12` | `ui/applock/AppLockScreens.kt:175` | Built | — | — | — | — | [Certain] | Owner emulator check pending |
| Privacy cover | `Views/AppLockViews.swift:86` | `ui/applock/AppLockCovering.kt` | Built | — | — | — | — | [Certain] | — |
| Sign-in offer (app lock) | `Views/AppLockViews.swift:99` | `ui/applock/AppLockScreens.kt:290` | Built | — | — | — | — | [Certain] | — |
| Switch organisation | `Views/SwitchOrganisationView.swift:10` | `ui/switchorg/SwitchOrganisationScreen.kt:55` | Partly | c, e | Web export: P46 | No | M | [Certain] | Opens the home organisation only; rows order and roles P47 |

### Home and shell

| iOS screen | iOS file:line | Android file:line | Status | Gap types | Cause | Build now? | Size | Confidence | Notes |
|---|---|---|---|---|---|---|---|---|---|
| Main shell and tab bar | `ContentView.swift:51` | `ui/tabs/MainTabs.kt` | Partly | b, c | Web export: P55, P155 | No | M | [Likely] | No booking toast (ContentView.swift:130, P55); organisation tab names not read (known issue #89, P155). iOS's role-preview banner (:806) is not counted: nothing on iOS switches it on (owner question) |
| Home | `Views/HomeView.swift:12` | `ui/home/HomeScreen.kt:77` | Partly | b, c, e | Web export: P207, P208, P209 | No | L | [Certain] | Figures, pill and chips built from 1.124.0 (branch `home-overview-figures`, known issue #142); no Quick actions, task-limit banner, Tasks chip count |
| Home profile sheet | `Views/HomeView.swift:1922` | `ui/profile/MyProfileScreen.kt:304` | Built | — | — | — | — | [Certain] | — |
| Admin overview customise sheet | `Views/HomeOverviewCustomization.swift:52` | `ui/home/HomeMetricsSheet.kt` | Built | — | — | — | — | [Certain] | Branch `home-overview-figures` |
| Add quick action sheet | `Views/HomeView.swift:1978` | — | Missing | a | Web export: P24 | No | S | [Certain] | — |
| Main Menu sheet (quick create + catalogue) | `Views/QuickMenuSheet.swift:10` | `ui/tabs/MainTabs.kt:516 (More sheet only)` | Partly | a, b | Web export: P109, P100, P62 | No | M | [Likely] | Quick create opens New project, New small work, Add user and New task, which wait on P109, P100 and P62; the Home button sits in the Quick actions header (P24) |
| More sheet | `Views/MainMenuMoreSheet.swift:10` | `ui/tabs/MainTabs.kt:516` | Built | c | — | — | — | [Certain] | Differences in known issue #89 |
| Getting started card | `Views/GettingStartedHomeCard.swift:13` | `ui/home/HomeCards.kt:80` | Partly | c | Web export: P35 | No | S | [Certain] | Never shows until P35 (team count) |
| Insurance reminder card | `Views/OrgComplianceHomeReminderCard.swift:15` | `ui/home/HomeCards.kt:80` | Built | — | — | — | — | [Certain] | — |
| My qualifications (read only) | `Views/HomeView.swift:1869` | `ui/qualifications/QualificationsScreens.kt:280` | Built | — | — | — | — | [Certain] | — |

### Notifications and offline

| iOS screen | iOS file:line | Android file:line | Status | Gap types | Cause | Build now? | Size | Confidence | Notes |
|---|---|---|---|---|---|---|---|---|---|
| Notifications inbox | `Views/NotificationsView.swift:10` | `ui/notifications/NotificationsInboxScreen.kt:157` | Partly | c | Web export: P39 | No | S | [Certain] | Mark as read is online only until P39 |
| Notifications check card | `Views/NotificationsCheckCard.swift:9` | `ui/notifications/NotificationsCheck.kt` | Partly | b, c | Web export: P41 | No | M | [Certain] | Token rows, Send test notification and Check again wait on P41 |
| Sync queue sheet | `Views/OfflineStatusBanner.swift:214` | `ui/offline/SyncQueueSheet.kt:48` | Built | — | — | — | — | [Certain] | — |
| Not synced | `Views/NotSyncedView.swift:13` | `ui/offline/NotSyncedScreen.kt:74` | Built | — | — | — | — | [Certain] | — |

### Settings and account

| iOS screen | iOS file:line | Android file:line | Status | Gap types | Cause | Build now? | Size | Confidence | Notes |
|---|---|---|---|---|---|---|---|---|---|
| Settings hub | `Views/SettingsView.swift:13` | `ui/settings/SettingsScreen.kt:77` | Partly | d, e | Web export: P43 | No | S | [Certain] | Role pill and name fallback wait on P43; font D1 |
| My Profile | `Views/SettingsHubSupportViews.swift:149` | `ui/profile/MyProfileScreen.kt:304` | Partly | b | Web export: P58 | No | M | [Certain] | No profile photo change (Take Photo / Photo Library) |
| My profile figures card | `Views/MyProfileFiguresCard.swift:12` | `ui/profile/MyProfileFiguresCard.kt` | Built | c | — | — | — | [Certain] | Differences known issue #97 |
| My notifications | `Views/SettingsHubSupportViews.swift:616` | `ui/notifications/MyNotificationsScreen.kt:189` | Built | — | — | — | — | [Certain] | — |
| Sounds and haptics card | `Views/FeedbackSettingsCard.swift:6` | `ui/feedback/FeedbackSettingsCard.kt` | Built | — | — | — | — | [Certain] | — |
| Appearance | `Views/AppearanceSettingsView.swift:10` | `ui/settings/AppearanceScreen.kt:36` | Built | — | — | — | — | [Certain] | — |
| Help and topics | `Views/HelpView.swift:11` | `ui/help/HelpScreen.kt:94` | Built | — | — | — | — | [Certain] | — |
| Help category | `Views/HelpView.swift:154` | `ui/help/HelpScreen.kt:209` | Built | — | — | — | — | [Certain] | — |
| Privacy and terms | `Views/PrivacyPolicyView.swift:10` | `ui/help/PrivacyTermsScreen.kt:39` | Built | — | — | — | — | [Certain] | — |
| Sign-in and password | `Views/ChangePasswordView.swift:11` | `ui/settings/ChangePasswordScreen.kt:192` | Built | — | — | — | — | [Certain] | — |
| Delete my account | `Views/DeleteMyAccountView.swift:11` | `ui/settings/DeleteMyAccountScreen.kt:214` | Built | c | — | — | — | [Certain] | Differences known issue #62 |
| Report this file | `Views/FileReportSheet.swift:45` | `ui/filereport/FileReportSheet.kt:177` | Built | — | — | — | — | [Certain] | — |
| Document viewer | `Views/InAppRemoteDocumentViewer.swift:17` | `ui/viewer/FileViewer.kt:99` | Built | — | — | — | — | [Certain] | — |
| Data health | `Views/DataParityPanel.swift:17` | `ui/settings/DataHealthScreen.kt:84` | Built | — | — | — | — | [Certain] | — |

### Daily Overview and My Schedule

| iOS screen | iOS file:line | Android file:line | Status | Gap types | Cause | Build now? | Size | Confidence | Notes |
|---|---|---|---|---|---|---|---|---|---|
| Daily Overview | `Views/DailyOverviewView.swift:44` | `ui/overview/DailyOverviewScreen.kt:76` | Partly | b, c | Web export: P51, P53 | No | L | [Certain] | No Book labour (DailyOverviewView.swift:613, :683) |
| Date overview (historic) | `Views/DailyOverviewView.swift:1393` | `ui/overview/DailyOverviewScreen.kt:570` | Built | — | — | — | — | [Certain] | — |
| My Schedule | `Views/MyScheduleView.swift:718` | `ui/schedule/MyScheduleScreen.kt:90` | Partly | b, c | Web export: P52 | No | L | [Certain] | No + Add booking, Book yourself in, Total hours, calendar export |
| Manager custom hours sheet | `Views/MyScheduleView.swift:568` | `ui/booking/BookingHoursEditor.kt:107 (edit only)` | Partly | b | Web export: P52 | No | M | [Certain] | New custom-hours bookings not possible |
| Book yourself in: place picker | `Views/MyScheduleView.swift:2211` | — | Missing | a | Web export: P52 | No | M | [Certain] | — |
| Book yourself in: entry | `Views/MyScheduleView.swift:2479` | — | Missing | a | Web export: P52 | No | M | [Certain] | — |
| Book yourself in: job list | `Views/MyScheduleView.swift:2735` | — | Missing | a | Web export: P52 | No | S | [Certain] | — |
| Clash marker sheet | `Views/MyScheduleClashMarkerViews.swift:54` | `ui/schedule/MyScheduleScreen.kt:146` | Built | — | — | — | — | [Certain] | — |
| Calendar export picker | `Views/ScheduleCalendarExport.swift:429` | — | Missing | a | Web export: P147 | No | M | [Certain] | "Add this week to Calendar" (MyScheduleView.swift:2196) |

### Bookings

| iOS screen | iOS file:line | Android file:line | Status | Gap types | Cause | Build now? | Size | Confidence | Notes |
|---|---|---|---|---|---|---|---|---|---|
| Book labour flow | `Views/BookLabourFlowView.swift:73` | — | Missing | a | Web export: P51, P53 | No | L | [Certain] | Who gets it is settled in rulebook 1.122.3 (canScheduleOperatives) |
| Schedule booking (dates, hours, people, confirm) | `Views/ScheduleOperativeView.swift:12` | — | Missing | a | Web export: P51, P53, P54, P55 | No | L | [Certain] | — |
| Select people | `Views/SelectOperativesView.swift:8` | — | Missing | a | Web export: P53 | No | M | [Certain] | — |
| Check these days (clash and leave) | `Views/BookingConflictRowsView.swift:373` | `ui/booking/BookingLeaveGateSheet.kt:79` | Partly | b, c | Web export: P53, P76 | No | M | [Certain] | Leave rows only; no double-booking rows, no Replace |
| Multi-person blocks | `Views/MultiPersonBookingBlocksView.swift:12` | — | Missing | a | Web export: P53 | No | M | [Certain] | — |
| Booking confirmation | `Views/BookingConfirmationView.swift:10` | — | Missing | a | Web export: P53 | No | S | [Certain] | — |
| Quick add (empty grid tile) | `Views/ScheduleQuickAddSheet.swift:10` | — | Missing | a | Web export: P51, P53 | No | M | [Certain] | — |
| Schedule subcontractor | `Views/ScheduleSubcontractorView.swift:3` | — | Missing | a | Web export: P51, P75 | No | M | [Certain] | — |
| Subcontractor booking edit | `Views/SubcontractorBookingEditSheet.swift:8` | `ui/booking/BookingHoursEditor.kt:107` | Partly | b | Web export: P75 | No | S | [Certain] | Times only; "Operatives on site" waits on P75 |
| Booking hours editor | `Views/BookingHoursEditSheet.swift:515` | `ui/booking/BookingHoursEditor.kt:107` | Partly | c, d | Web export: P73, P74 | No | S | [Certain] | No PAYE note (P73); slot chips (P74) |
| Overtime rate sheet | `Views/BookingHoursEditSheet.swift:1909` | `ui/booking/BookingHoursEditor.kt:738` | Built | — | — | — | — | [Certain] | — |
| Unpaid break warning | `Views/BookingHoursEditSheet.swift:2098` | `ui/booking/BookingHoursEditor.kt:860` | Built | — | — | — | — | [Certain] | — |

### Works and job page

| iOS screen | iOS file:line | Android file:line | Status | Gap types | Cause | Build now? | Size | Confidence | Notes |
|---|---|---|---|---|---|---|---|---|---|
| Projects list | `Views/ProjectsView.swift:16` | `ui/works/WorksListScreen.kt:154` | Partly | b, c, d | Web export: P109; iOS-only rule (P number pending) | No | S | [Certain] | No Add Project (P109); one empty-state text instead of four, no "Show all projects": iOS picks the empty state in Swift (ProjectsView.swift:569–595, :685; new proposal N2) |
| Small works list | `Views/SmallWorksView.swift:12` | `ui/works/WorksListScreen.kt:154` | Partly | b, c, d | Web export: P109; iOS-only rule (P number pending) | No | S | [Certain] | Same as Projects (P109 and N2) |
| My list picker | `Views/MyWorksPickerSheet.swift:75` | `ui/works/MyWorksPickerSheet.kt:121` | Built | c | Web export: P59 | No | S | [Certain] | Online only until P59 |
| Job page | `Views/ProjectDetailView.swift:24` | `ui/job/JobDetailScreen.kt:133` | Partly | b, c | Web export: P109, P32, P49 | No | L | [Certain] | No edit pencil (:217), no Active users tile (:128), no map preview |
| Job scheduling grid | `Views/ProjectDetailView.swift:744` | `ui/schedule/JobSchedulingScreen.kt:75` | Partly | b, c | Web export: P51, P53, P157 | No | L | [Certain] | No quick add or Book; no group booking header (:2310) |
| Site location | `Views/ProjectDetailView.swift:2522` | `ui/job/JobDetailScreen.kt:426` | Partly | c, e | Web export: P49 | No | S | [Certain] | No map preview; place text worked out in Kotlin until P49 |
| View (hide job from operatives) | `Views/ProjectDetailView.swift:3302` | `ui/jobview/JobVisibilityScreen.kt:83` | Partly | b | Web export: P31 | No | S | [Certain] | No ticking, no search |
| Active users | `Views/ProjectActiveOperativesView.swift:31` | — | Missing | a | Web export: P32 | No | M | [Certain] | — |
| Booked person history | `Views/ProjectActiveOperativesView.swift:267` | — | Missing | a | Web export: P32 | No | S | [Certain] | — |
| Create project | `Views/CreateProjectView.swift:12` | — | Missing | a | Web export: P109, P101, P113 | No | L | [Certain] | — |
| Create small works | `Views/CreateSmallWorksView.swift:12` | — | Missing | a | Web export: P109, P101, P113 | No | M | [Certain] | — |
| Edit project or small works | `Views/EditProjectView.swift:17` | — | Missing | a | Web export: P109 | No | M | [Certain] | — |
| Assigned managers picker | `Views/ProjectAssignedManagersEditor.swift:167` | — | Missing | a | Web export: P109 | No | S | [Certain] | — |
| Map pin picker | `Views/MapPinPickerView.swift:13` | — | Missing | a | Owner decision: Q47 | No | M | [Certain] | Needs a maps SDK and key |

### Tasks

| iOS screen | iOS file:line | Android file:line | Status | Gap types | Cause | Build now? | Size | Confidence | Notes |
|---|---|---|---|---|---|---|---|---|---|
| Tasks hub | `Views/TasksDetailView.swift:24` | `ui/tasks/TasksScreens.kt:180` | Partly | b, c | Web export: P62, P63, P65, P153; iOS-only rule (P number pending) | No | M | [Certain] | No New task, no search, no leave approvals (:462) or qualification reminders (:480) sections; the reminders' wording is chosen in Swift (:59–77, new proposal N7) |
| A job's Tasks | `Views/ProjectDetailView.swift:3066` | `ui/tasks/TasksScreens.kt:276` | Partly | b | Web export: P62, P63, P66 | No | M | [Certain] | — |
| New task | `Views/ProjectDetailView.swift:4106` | — | Missing | a | Web export: P62, P63, P66 | No | L | [Certain] | — |
| Edit task | `Views/ProjectDetailView.swift:5098` | — | Missing | a | Web export: P62, P66 | No | M | [Certain] | — |
| Complete task | `Views/ProjectDetailView.swift:5521` | — | Missing | a | Web export: P62, P63, P66 | No | M | [Certain] | — |
| Task detail | `Views/ProjectDetailView.swift:6470` | `ui/tasks/TasksScreens.kt:367` | Partly | b | Web export: P62, P63 | No | M | [Certain] | No start, reopen, delete, checklist ticks |
| Task people pickers | `Views/ProjectDetailView.swift:3686` | — | Missing | a | Web export: P63 | No | S | [Certain] | Also TaskPersonMultiSelectView (:7261) |
| Task filters | `Views/TaskFilterViews.swift:12` | `ui/tasks/TaskFilterViews.kt:145` | Built | — | — | — | — | [Certain] | — |
| Task attachment viewer | `Views/TaskAttachmentViewer.swift:22` | `ui/viewer/FileViewer.kt:99` | Built | d | — | — | — | [Certain] | Rows, not thumbnails (known issue #64) |

### Deadlines

| iOS screen | iOS file:line | Android file:line | Status | Gap types | Cause | Build now? | Size | Confidence | Notes |
|---|---|---|---|---|---|---|---|---|---|
| Deadlines list | `Views/ProjectDeadlinesView.swift:6` | `ui/deadlines/DeadlinesScreen.kt:85` | Partly | b | Web export: P67 | No | L | [Certain] | No timeline, no new deadline |
| Deadline detail | `Views/DLScreens.swift:315` | `ui/deadlines/DeadlinesScreen.kt:214` | Partly | b | Web export: P67 | No | M | [Certain] | No Mark complete, Save progress |
| Reschedule | `Views/DLScreens.swift:691` | — | Missing | a | Web export: P67 | No | M | [Certain] | — |
| Edit or new deadline | `Views/DLScreens.swift:899` | — | Missing | a | Web export: P67, P21 | No | L | [Certain] | — |
| Attach site audit | `Views/DLScreens.swift:1379` | — | Missing | a | Web export: P67 | No | S | [Certain] | — |
| Deadline filters | `Views/DLComponents.swift:736` | — | Missing | a | Web export: P67 | No | S | [Likely] | All locations, Critical path only, Clear filters |

### Warnings and reports

| iOS screen | iOS file:line | Android file:line | Status | Gap types | Cause | Build now? | Size | Confidence | Notes |
|---|---|---|---|---|---|---|---|---|---|
| Warnings | `Views/WarningsDetailView.swift:49` | `ui/warnings/WarningsScreen.kt:67` | Partly | b, c, d | Web export: P166, P64 | No | L | [Certain] | No unbooked or leave cards, Dismiss, Book labour for this day, trash |
| Dismiss warning sheet | `Views/WarningsDetailView.swift:1619` | — | Missing | a | Web export: P63, P64, P71 | No | S | [Certain] | — |
| Weekly report launch | `Views/WeeklyReportLaunch.swift:58` | `ui/report/WeeklyReportScreen.kt:64` | Built | d | Android not built yet | Yes | S | [Likely] | "Opening weekly report…" not on Android |
| Weekly report | `Views/WeeklyReportView.swift:28` | `ui/report/WeeklyReportScreen.kt:64` | Partly | b | Web export: P89, P93 | No | L | [Certain] | "Generate Report" says it comes later (strings_schedule.xml:97) |
| Payrun snapshot | `Views/PayrunSnapshotView.swift:18` | `ui/report/PayrunSnapshotScreen.kt:60` | Built | — | — | — | — | [Certain] | — |

### Annual leave

| iOS screen | iOS file:line | Android file:line | Status | Gap types | Cause | Build now? | Size | Confidence | Notes |
|---|---|---|---|---|---|---|---|---|---|
| Annual leave (My leave, Team) | `Views/HolidayView.swift:11` | `ui/leave/AnnualLeaveScreen.kt:130` | Partly | b, c, d | Web export: P51, P55, P56, P20 | No | L | [Certain] | No Book time off (:637), no Approve / Decline (:849, :450), no Upcoming leave filters |
| Half-day editor | `Views/HolidayView.swift:2281` | — | Missing | a | Web export: P57 | No | M | [Certain] | — |
| Team leave hub, directory, approved list | `Views/OperativeAnnualLeaveViews.swift:48` | `ui/leave/AnnualLeaveScreen.kt:130` | Partly | b, d | Web export: P20 | No | M | [Likely] | No trade filter ("All trades"), no search or sort |
| Person leave calendar | `Views/OperativeAnnualLeaveViews.swift:549` | `ui/leave/PersonLeaveScreen.kt:57` | Partly | b | Web export: P51, P57, P63, P65 | No | L | [Certain] | No Book leave (:754), change or delete |
| Leave adjustments card | `Views/AnnualLeaveAdjustmentViews.swift:14` | `ui/leave/PersonLeaveScreen.kt:65` | Built | — | — | — | — | [Certain] | — |
| Leave adjustment form | `Views/AnnualLeaveAdjustmentViews.swift:74` | — | Missing | a | Web export: P55, P62 | No | S | [Certain] | Builder exists (annualLeaveAdjustmentCreateFields); dates and notice wait |
| Annual leave report | `Views/HolidayReportView.swift:3` | `ui/leave/PersonLeaveScreen.kt:119` | Built | c | Web export: P29 | No | S | [Certain] | First day as iOS until P29 |
| Entitlement editor | `Views/AnnualLeaveEntitlementEditor.swift:10` | — | Missing | a | Web export: P102 | No | M | [Certain] | — |

### Timesheets

| iOS screen | iOS file:line | Android file:line | Status | Gap types | Cause | Build now? | Size | Confidence | Notes |
|---|---|---|---|---|---|---|---|---|---|
| Timesheets landing | `Views/InvoicingView.swift:13` | `ui/pay/PayScreens.kt:199` | Partly | b | Web export: P22 | No | S | [Certain] | — |
| My Timesheets hub | `Views/InvoicingView.swift:2307` | `ui/pay/PayScreens.kt:310` | Partly | b | Web export: P84 | No | S | [Certain] | — |
| Own timesheet | `Views/InvoicingView.swift:2756` | `ui/pay/PayScreens.kt:471` | Partly | b, c | Web export: P84, P85, P86, P87, P90 | No | L | [Certain] | No lines edit, extras, note; "whose turn" and "changed since you signed" cards wait on P84 (live lines built in Swift) |
| Sign timesheet | `Views/InvoicingView.swift:9293` | — | Missing | a | Web export: P84, P85, P86, P87, P90 | No | M | [Certain] | — |
| Money entry (price work, expenses on a timesheet) | `Views/InvoicingView.swift:8878` | — | Missing | a | Web export: P85 | No | M | [Certain] | — |
| UTR blank warning | `Views/InvoicingView.swift:9482` | — | Missing | a | Web export: P22 | No | S | [Certain] | — |
| Invoice generated | `Views/InvoicingView.swift:9514` | — | Missing | a | Web export: P22 | No | S | [Certain] | — |
| User / Operative timesheets | `Views/InvoicingView.swift:4868` | `ui/pay/PayScreens.kt:387` | Partly | b | Web export: P22, P88 | No | M | [Certain] | No export by email, no PDF |
| Review timesheet and manager sign-off | `Views/InvoicingView.swift:6579` | — | Missing | a | Web export: P84, P86, P87 | No | L | [Certain] | "Sign off & finalise" (:7827) |
| Manager amount edit | `Views/TimesheetManagerReviewSupport.swift:752` | — | Missing | a | Web export: P87 | No | S | [Certain] | — |
| Edit line hours (manager review) | `Views/TimesheetManagerReviewSupport.swift:554` | — | Missing | a | Web export: P87 | No | S | [Certain] | — |
| Manager sign-off | `Views/InvoicingView.swift:9413` | — | Missing | a | Web export: P84, P86, P87 | No | M | [Certain] | — |

### Overtime and claims

| iOS screen | iOS file:line | Android file:line | Status | Gap types | Cause | Build now? | Size | Confidence | Notes |
|---|---|---|---|---|---|---|---|---|---|
| Overtime hub | `Views/Overtime/OvertimeViews.swift:175` | `ui/pay/PayScreens.kt:578` | Built | — | — | — | — | [Certain] | — |
| Overtime people | `Views/Overtime/OvertimeViews.swift:302` | `ui/pay/PayScreens.kt:603` | Built | — | — | — | — | [Certain] | — |
| Overtime person | `Views/Overtime/OvertimeViews.swift:350` | `ui/pay/PayScreens.kt:627` | Built | — | — | — | — | [Certain] | — |
| Overtime ranges | `Views/Overtime/OvertimeViews.swift:389` | `ui/pay/PayScreens.kt:649` | Partly | b, d | Android not built yet | Part | S | [Likely] | No "Custom date range" tile (build now); no WAITING FOR APPROVAL list (:449–466), which iOS picks and words in Swift (new proposal N8) |
| Past payruns (overtime) | `Views/Overtime/OvertimeViews.swift:492` | `ui/pay/PayScreens.kt:649 (inline)` | Partly | d | Android not built yet | Yes | S | [Likely] | Inline section, not its own page; "SAVED OVERTIME REPORTS" (:529) vs "SAVED REPORTS FOR THIS RANGE" |
| Custom date range | `Views/Overtime/OvertimeViews.swift:571` | — | Missing | a | Android not built yet | Yes | S | [Likely] | payeCustomRange is exported and unused on Android |
| Overtime lines | `Views/Overtime/OvertimeViews.swift:609` | `ui/pay/OvertimeLinesScreen.kt:85` | Partly | b | Web export: P87 | No | M | [Certain] | Direct changes wait on P87 |
| Overtime cog sheet | `Views/Overtime/OvertimeViews.swift:1394` | `ui/pay/OvertimeLinesScreen.kt:403` | Built | — | — | — | — | [Certain] | — |
| PAYE claims section and ranges | `Views/Overtime/PayeClaimsViews.swift:78` | `ui/pay/PayScreens.kt:649` | Partly | d | Android not built yet | Yes | S | [Likely] | Past payruns and saved reports shown inline on the ranges page (PayScreens.kt:144), not behind iOS's past-payruns row (:115); same as the overtime twin |
| PAYE claims custom range | `Views/Overtime/PayeClaimsViews.swift:252` | — | Missing | a | Android not built yet | Yes | S | [Likely] | Same export as overtime (payeCustomRange) |
| Past PAYE payruns (claims) | `Views/Overtime/PayeClaimsViews.swift:161` | `ui/pay/PayScreens.kt:144 (inline)` | Partly | d | Android not built yet | Yes | S | [Likely] | Inline under the ranges, not its own page; uses payePastPayruns and the saved claim reports |
| PAYE claims for a range | `Views/Overtime/PayeClaimsViews.swift:293` | `ui/pay/ClaimsScreens.kt:181` | Built | — | — | — | — | [Certain] | — |
| PAYE claim detail | `Views/Overtime/PayeClaimsViews.swift:707` | `ui/pay/ClaimsScreens.kt:327` | Built | — | — | — | — | [Certain] | — |
| Add or edit PAYE claim | `Views/Overtime/PayeClaimsViews.swift:867` | `ui/pay/ClaimsScreens.kt:456` | Built | d | Android not built yet | Yes | S | [Likely] | Audit picker empty text differs (PayeClaimsViews.swift:1193 vs strings_pay.xml:141); known issue #71 |

### Materials and wholesalers

| iOS screen | iOS file:line | Android file:line | Status | Gap types | Cause | Build now? | Size | Confidence | Notes |
|---|---|---|---|---|---|---|---|---|---|
| A job's Materials | `Views/MaterialsView.swift:12` | `ui/materials/MaterialsScreens.kt:89` | Partly | b | Web export: P62, P63, P68 | No | L | [Certain] | No add, edit, delete, Submit All |
| Add material (with catalogue) | `Views/MaterialsAddWithCatalogueSheet.swift:26` | — | Missing | a | Web export: P62, P68 | No | M | [Certain] | — |
| Order history | `Views/MaterialsProjectListUI.swift:403` | `ui/materials/MaterialsScreens.kt:322` | Built | — | — | — | — | [Certain] | — |
| Send list (emails) | `Views/MaterialsSendListSheet.swift:8` | `ui/materials/MaterialSendListScreens.kt:174` | Partly | b | Web export: P69, P79 | No | L | [Certain] | WhatsApp only; no quote or order email, one-off emails |
| Resend review | `Views/MaterialsSendListSheet.swift:864` | — | Missing | a | Web export: P69 | No | S | [Certain] | — |
| WhatsApp message | `Views/MaterialsWhatsAppSheet.swift:13` | `ui/materials/MaterialSendListScreens.kt:436` | Built | c | — | — | — | [Certain] | Differences known issue #65 |
| Material catalogue | `Views/MaterialsCatalogueFlow.swift:12` | `ui/materials/MaterialsScreens.kt:429` | Built | — | — | — | — | [Certain] | — |
| Catalogue editor | `Views/MaterialsCatalogueFlow.swift:411` | `ui/materials/CatalogueEditScreens.kt:177` | Partly | c | Web export: P68, P82 | No | S | [Certain] | No duplicate warning, no category suggestions |
| Catalogue item detail | `Views/MaterialsCatalogueFlow.swift:726` | `ui/materials/MaterialsScreens.kt:589` | Built | — | — | — | — | [Certain] | — |
| Catalogue upload and download | `Views/MaterialsCatalogueFlow.swift:820` | `ui/materials/CatalogueCsvScreens.kt:130` | Partly | b | Owner decision: Q27 | No | M | [Certain] | Preview only; saving an upload held for Q27 / P83 |
| Wholesalers list | `Views/WholesalersView.swift:9` | `ui/materials/WholesalersScreens.kt:112` | Partly | b | Web export: P68, P24 | No | M | [Certain] | No add, search, stats |
| Wholesaler detail | `Views/WholesalersRevampViews.swift:351` | `ui/materials/WholesalersScreens.kt:220` | Partly | b | Web export: P68 | No | S | [Certain] | No edit, no recent activity |
| Wholesaler send history | `Views/WholesalersRevampViews.swift:717` | — | Missing | a | Android not built yet | Part | M | [Guessing] | Send records reader exists; filter by wholesaler needs a check |
| Wholesaler editor | `Views/WholesalersRevampViews.swift:1026` | — | Missing | a | Web export: P68 | No | M | [Certain] | — |
| Add wholesaler contact | `Views/WholesalersView.swift:185` | — | Missing | a | Web export: P68 | No | S | [Certain] | — |

### People and qualifications

| iOS screen | iOS file:line | Android file:line | Status | Gap types | Cause | Build now? | Size | Confidence | Notes |
|---|---|---|---|---|---|---|---|---|---|
| Manage users | `Views/ManageUsersView.swift:13` | `ui/people/PeopleScreens.kt:288` | Partly | b | Web export: P101, P103, P104 | No | L | [Certain] | No Add user, no row swipe or menu actions (:842, :642) |
| Edit user | `Views/ManageUsersView.swift:1555` | — | Missing | a | Web export: P102, P106, P21 | No | L | [Certain] | — |
| Change user type | `Views/ManageUsersView.swift:2441` | — | Missing | a | Web export: P101, P103 | No | M | [Certain] | — |
| Add user wizard | `Views/AddUserView.swift:10` | `ui/nav/PageRegistry.kt:319 (placeholder)` | Missing | a | Web export: P100, P101, P104, P21 | No | L | [Certain] | Menu row opens "arrives in a later update" |
| Managers | `Views/ManagersView.swift:11` | `ui/people/PeopleScreens.kt:109` | Partly | b | Web export: P21 | No | S | [Certain] | — |
| Managers filter sheet | `Views/ManagersView.swift:394` | — | Missing | a | Web export: P21 | No | S | [Certain] | — |
| Operatives | `Views/OperativesView.swift:27` | `ui/people/PeopleScreens.kt:109` | Partly | b | Web export: P21 | No | S | [Certain] | — |
| Operatives filter sheet | `Views/OperativesView.swift:674` | — | Missing | a | Web export: P21 | No | S | [Certain] | — |
| Person page | `Views/UserProfileSummaryView.swift:21` | `ui/people/PeopleScreens.kt:551` | Partly | b | Web export: P102 | No | S | [Certain] | No Edit profile |
| Qualifications editor | `Views/OperativeQualificationsEditorView.swift:12` | — | Missing | a | Web export: P115 | No | L | [Certain] | — |
| Qualifications management | `Views/QualificationsManagementView.swift:24` | `ui/qualifications/QualificationsScreens.kt:139` | Partly | b, e | Web export: P115, P21, P27 | No | M | [Certain] | Add / edit / delete missing; who may manage is Swift and web app code (new proposal) |
| Add or edit organisation qualification | `Views/QualificationsManagementView.swift:239` | — | Missing | a | Web export: P115, P27 | No | S | [Certain] | Also EditOrganisationQualificationView (:326) |
| Qualification library browser | `Views/QualificationLibraryBrowser.swift:5` | `ui/qualifications/QualificationsScreens.kt:139` | Built | — | — | — | — | [Certain] | — |
| Assign qualifications picker | `Views/AssignQualificationsPickerView.swift:5` | — | Missing | a | Web export: P115 | No | S | [Certain] | — |
| Line managers picker | `Views/LineManagersMultiSelectSheet.swift:3` | — | Missing | a | Web export: P102 | No | S | [Certain] | — |
| Trade type section | `Views/StaffTradeTypeFormSection.swift:9` | — | Missing | a | Web export: P102 | No | S | [Certain] | — |
| Sensitive fields (VAT, UTR) | `Views/SensitiveFieldRow.swift` | `ui/profile/MyProfileScreen.kt:510` | Partly | b | Web export: P102 | No | S | [Certain] | Own profile only |

### Clients, subcontractors, compliance

| iOS screen | iOS file:line | Android file:line | Status | Gap types | Cause | Build now? | Size | Confidence | Notes |
|---|---|---|---|---|---|---|---|---|---|
| Clients | `Views/ClientsView.swift:10` | `ui/clients/ClientsScreens.kt:135` | Partly | c | Web export: P36 | No | S | [Certain] | Built but closed until P36 |
| Client detail | `Views/ClientsView.swift:203` | `ui/clients/ClientsScreens.kt:223` | Partly | c | Web export: P36 | No | S | [Certain] | Closed until P36 |
| New client | `Views/CreateClientView.swift:10` | — | Missing | a | Web export: P36, P108 | No | M | [Certain] | — |
| Edit client | `Views/EditClientView.swift:10` | — | Missing | a | Web export: P36, P108 | No | S | [Certain] | — |
| Job types | `Views/JobTypesManagementView.swift:3` | `ui/clients/ClientsScreens.kt:293` | Partly | b, c | Web export: P36 | No | S | [Certain] | Closed until P36 |
| Add job type | `Views/JobTypesManagementView.swift:145` | — | Missing | a | Web export: P36, P113 | No | S | [Certain] | — |
| Sub contractors list | `Views/SubcontractorsView.swift:3` | `ui/subcontractors/SubcontractorsScreens.kt:308` | Partly | b | Web export: P106, P107 | No | S | [Certain] | No add |
| Firm page | `Views/SubcontractorsView.swift:366` | `ui/subcontractors/SubcontractorsScreens.kt:409` | Partly | b | Web export: P106, P107 | No | S | [Certain] | Documents built; no edit |
| Firm editor | `Views/SubcontractorsView.swift:611` | — | Missing | a | Web export: P106, P107, P113 | No | M | [Certain] | — |
| Firm operative editor | `Views/SubcontractorsView.swift:866` | — | Missing | a | Web export: P106, P107 | No | S | [Certain] | — |
| Firm document upload | `Views/SubcontractorDocumentsSection.swift:320` | `ui/subcontractors/SubcontractorDocumentsSection.kt:288` | Built | — | — | — | — | [Certain] | — |
| Firm document expiry | `Views/SubcontractorDocumentsSection.swift:246` | `ui/subcontractors/SubcontractorDocumentsSection.kt:328` | Built | — | — | — | — | [Certain] | — |
| Insurance and accreditations | `Views/InsuranceAccreditationsView.swift:15` | `ui/compliance/InsuranceAccreditationsScreen.kt:242` | Partly | b | Web export: P110 | No | S | [Certain] | No share links |
| Compliance document form | `Views/InsuranceAccreditationsView.swift:471` | `ui/compliance/ComplianceFormDialog.kt:56` | Built | — | — | — | — | [Certain] | — |

### Organisation settings

| iOS screen | iOS file:line | Android file:line | Status | Gap types | Cause | Build now? | Size | Confidence | Notes |
|---|---|---|---|---|---|---|---|---|---|
| Organisation settings hub | `Views/OrganisationSettingsHubView.swift:10` | `ui/orgsettings/OrgSettingsScreens.kt:171` | Partly | c | Web export: P23 | No | S | [Certain] | No role counts |
| Company details | `Views/CompanyDetailsEditView.swift:11` | `ui/orgsettings/OrgSettingsEditPages.kt:112` | Partly | b | Web export: P111 | No | M | [Certain] | No logo, map centre |
| Currency | `Views/OrganisationCurrencyView.swift:8` | `ui/orgsettings/OrgSettingsEditPages.kt:112` | Built | — | — | — | — | [Certain] | — |
| Working hours and overtime | `Views/OrganisationWorkingHoursView.swift:48` | `ui/orgsettings/OrgSettingsEditPages.kt:112` | Partly | d | Web export: P23, P161 | No | S | [Certain] | No WEEK AT A GLANCE chart |
| Warnings settings | `Views/OrganisationWarningsSettingsView.swift:10` | `ui/orgsettings/OrgSettingsScreens.kt:323` | Partly | b | Web export: P23 | No | M | [Certain] | Read only, top-level settings only |
| Excluded users picker | `Views/OrganisationWarningsSettingsView.swift:885` | — | Missing | a | Web export: P23 | No | S | [Certain] | — |
| Material cut-off | `Views/OrganisationMaterialCutOffSettingsView.swift:10` | `ui/orgsettings/OrgSettingsEditPages.kt:112` | Partly | b | Owner decision: Q43 | No | S | [Certain] | Time not editable |
| Payment runs and timesheets | `Views/OrganisationInvoicingSettingsView.swift:8` | `ui/orgsettings/OrgSettingsEditPages.kt:112` | Partly | b | Web export: P111, P116 | No | M | [Certain] | Run and pay-date modes not changeable |
| Annual leave defaults | `Views/OrganisationAnnualLeaveDefaultsView.swift:8` | `ui/orgsettings/OrgSettingsScreens.kt:323` | Partly | b | Web export: P111, P113 | No | S | [Certain] | Read only |
| My Schedule options | `Views/GeneralAppSettingsView.swift:44` | `ui/orgsettings/OrgSettingsEditPages.kt:112` | Built | — | — | — | — | [Certain] | — |

### Site

| iOS screen | iOS file:line | Android file:line | Status | Gap types | Cause | Build now? | Size | Confidence | Notes |
|---|---|---|---|---|---|---|---|---|---|
| Variations list | `Views/Variations/VariationsListView.swift:8` | `ui/site/VariationsScreens.kt:212` | Partly | b | Web export: P132, P133 | No | M | [Certain] | Excel export built; no new variation |
| Variation detail | `Views/Variations/VariationDetailView.swift:9` | `ui/site/VariationsScreens.kt:427` | Partly | b | Web export: P132, P142 | No | M | [Certain] | No status change ("Mark submitted") |
| Variation evidence viewer | `Views/Variations/VariationDetailView.swift:474` | `ui/viewer/FileViewer.kt:99` | Built | — | — | — | — | [Certain] | — |
| Variation editor | `Views/Variations/VariationEditorSheet.swift:213` | — | Missing | a | Web export: P132, P133, P142 | No | L | [Certain] | — |
| Variation tracker | `Views/Variations/VariationTrackerView.swift:17` | — | Missing | a | Web export: P133, P141, P142 | No | M | [Certain] | — |
| Variation number change | `Views/Variations/VariationTrackerView.swift:699` | — | Missing | a | Web export: P133 | No | S | [Certain] | — |
| Site audit hub | `Views/SiteAuditView.swift:232` | `ui/site/SiteAuditScreens.kt:234` | Built | c | Web export: P28 | No | S | [Certain] | No stats |
| Site audit job browser | `Views/SiteAuditView.swift:455` | `ui/site/SiteAuditScreens.kt:253` | Built | — | — | — | — | [Certain] | — |
| A job's site audits | `Views/SiteAuditView.swift:713` | `ui/site/SiteAuditScreens.kt:286` | Partly | b | Web export: P130, P131 | No | M | [Certain] | No create, drafts, chips |
| Site audits from the job page | `Views/SiteAuditView.swift:805` | `ui/site/SiteAuditScreens.kt:286` | Partly | b | Web export: P130, P131 | No | M | [Certain] | Opened from the job (ProjectDetailView.swift:672; Android PageRegistry.kt:275); same list, no create |
| Create site audit (details, items, preview) | `Views/SiteAuditView.swift:882` | — | Missing | a | Web export: P130, P131, P141, P10 | No | L | [Certain] | — |
| Site audit sent | `Views/SiteAuditView.swift:1600` | — | Missing | a | Web export: P130 | No | S | [Certain] | — |
| Site audit job picker | `Views/SiteAuditView.swift:1785` | — | Missing | a | Web export: P130 | No | S | [Certain] | — |
| Site audit add item | `Views/SiteAuditView.swift:1888` | — | Missing | a | Web export: P130, P131 | No | M | [Certain] | — |
| Site audit detail and PDF | `Views/SiteAuditView.swift:2143` | `ui/site/SiteAuditScreens.kt:336` | Built | c | — | — | — | [Certain] | Differences known issue #77 |
| Personal site audits | `Views/SiteAudit/PersonalSiteAuditViews.swift:18` | `ui/site/SiteAuditScreens.kt:478` | Built | — | — | — | — | [Certain] | — |
| Personal site audit detail | `Views/SiteAudit/PersonalSiteAuditViews.swift:109` | `ui/site/SiteAuditScreens.kt:516` | Built | — | — | — | — | [Certain] | — |
| Create personal site audit | `Views/SiteAudit/PersonalSiteAuditViews.swift:222` | `ui/site/PersonalSiteAuditCreateScreens.kt:138` | Built | c | — | — | — | [Certain] | Differences known issue #78 |
| Health and Safety | `Views/ProjectHealthSafetyView.swift:722` | `ui/site/HealthSafetyScreen.kt:118` | Partly | b | Web export: P28, P133, P134, P135, P136 | No | L | [Certain] | Tracking, RAMS, Other read only; no hub stats, library, Add H&S Document (:3413) |
| Issue toolbox talk | `Views/ProjectHealthSafetyView.swift:1979` | — | Missing | a | Web export: P134, P135, P141 | No | M | [Certain] | — |
| Toolbox talk detail | `Views/ProjectHealthSafetyView.swift:2334` | — | Missing | a | Web export: P28 | No | S | [Certain] | — |
| Scheduled talks | `Views/ProjectHealthSafetyView.swift:2468` | — | Missing | a | Web export: P134 | No | S | [Certain] | Also scheduled talk detail (:2522) |
| Add recipients | `Views/ProjectHealthSafetyView.swift:2661` | — | Missing | a | Web export: P135 | No | S | [Certain] | — |
| Sign-off tracking | `Views/ProjectHealthSafetyView.swift:2816` | — | Missing | a | Web export: P28 | No | M | [Certain] | — |
| Sign a toolbox talk | `Views/ProjectHealthSafetyView.swift:2937` | — | Missing | a | Web export: P28, P138, P142 | No | M | [Certain] | — |
| Signed talk | `Views/ProjectHealthSafetyView.swift:3135` | — | Missing | a | Web export: P137 | No | S | [Certain] | — |
| RAMS document detail | `Views/HSHealthSafetyDocuments.swift:89` | `ui/site/HealthSafetyScreen.kt:140` | Partly | b | Web export: P137 | No | S | [Likely] | Opens the file; no preview or Send for signatures |
| Other H&S document detail | `Views/HSHealthSafetyDocuments.swift:250` | `ui/site/HealthSafetyScreen.kt:140` | Partly | b | Web export: P137 | No | S | [Likely] | — |
| Upload toolbox talk | `Views/ProjectHealthSafetyView.swift:3195` | — | Missing | a | Web export: P134 | No | S | [Certain] | — |
| Upload RAMS | `Views/ProjectHealthSafetyView.swift:3304` | — | Missing | a | Web export: P134 | No | S | [Certain] | — |
| Upload other H&S document | `Views/ProjectHealthSafetyView.swift:3398` | — | Missing | a | Web export: P134 | No | S | [Certain] | — |
| Custom signed talk | `Views/HSHealthSafetyDocuments.swift:392` | — | Missing | a | Web export: P137 | No | S | [Certain] | — |
| Site map | `Views/OrgSitesMapView.swift:4` | `ui/site/SiteMapScreen.kt:113` | Partly | a, b | Owner decision: Q94,Q95 | No | L | [Certain] | List only, no map, no Set pin, no "Show completed jobs" (:403); also P28 item 49, P139 |

## Deep dive: the 15 most-used areas, gap by gap

Home, Daily Overview, My Schedule, the job page and grid, bookings, leave, timesheets, overtime, claims, materials, tasks, warnings, people, settings and notifications. Every gap names the iOS place and the Android place. The inventory above covers the other areas (deadlines, site, organisation settings, clients and subcontractors) at screen level with their main actions.

### Home

| # | Gap | Type | iOS file:line | Android file:line | Cause | Build now? | Size | Confidence |
|---|---|---|---|---|---|---|---|---|
| G1 | Three overview figures under the title (Tasks Due Today, This Week, Overdue or Open Tasks; admins' chosen three) | c | `Views/HomeView.swift:824` | `ui/home/HomeScreen.kt:74` | Web export: P24 | No | M | [Certain] |
| G2 | "Heads up" / "On track" status pill | c | `Views/HomeView.swift:832` | `ui/home/HomeScreen.kt:74` | Web export: P24 | No | S | [Certain] |
| G3 | Warnings chip ("Checking…" / "All clear" / "N active") and Tasks chip ("N pending") | b | `Views/HomeView.swift:29` | `ui/home/HomeScreen.kt:74` | Web export: P24 | No | S | [Certain] |
| G4 | Quick actions grid with Customise, drag to reorder, remove, "Add quick action" sheet | a, b | `Views/HomeView.swift:1228` | `ui/home/HomeOverview.kt:101` | Web export: P24 | No | L | [Certain] |
| G5 | "Main Menu" button (in the Quick actions header) and Main Menu sheet with Quick create (Project, Small work, User, Task) | a, b | `Views/HomeView.swift:1211`; `Views/QuickMenuSheet.swift:82` | `ui/tabs/MainTabs.kt:516` | Web export: P24, P109, P100, P62 | No | M | [Likely] |
| G6 | Admin dashboard metrics customise sheet (gear) | a | `Views/HomeOverviewCustomization.swift:52` | — | Web export: P24 | No | M | [Certain] |
| G7 | Task-limit banner ("Warning: Task limit reached", 500 tasks) | c | `Views/HomeView.swift:1633` | `ui/home/HomeScreen.kt:74` | Web export: P24 | No | S | [Certain] |
| G8 | Getting started card never shows (team count) | c | `Views/GettingStartedHomeCard.swift:13` | `ui/home/HomeCards.kt:80` | Web export: P35 | No | S | [Certain] |
| G9 | Android-only Daily Overview "today" card on Home | d | `Views/HomeView.swift:12` | `ui/home/HomeScreen.kt:77` | Owner decision: Q number pending | No | S | [Certain] |
| G10 | Booking toast over the tab bar after someone books you | c | `ContentView.swift:130` | `ui/tabs/MainTabs.kt` | Web export: P55 | No | S | [Likely] |
| G11 | Font: SF Pro / SF Rounded on iOS, Android system font | d | `PPDesign/PPTheme.swift` | `ui/theme/Theme.kt` | Owner decision: D1 | No | M | [Certain] |

### Notifications

| # | Gap | Type | iOS file:line | Android file:line | Cause | Build now? | Size | Confidence |
|---|---|---|---|---|---|---|---|---|
| G12 | Pushes never reach Android (no token saved) | c | `Core/PushTokenDeviceMemory.swift` | `ui/notifications/NotificationsCheck.kt` | Web export: P41, P5 | No | M | [Certain] |
| G13 | Mark as read works offline on iOS, online only on Android | c | `Views/NotificationsView.swift:94` | `ui/notifications/NotificationsInboxScreen.kt:157` | Web export: P39 | No | S | [Certain] |
| G14 | Notifications check: token rows, Send test notification, Check again | b | `Views/NotificationsCheckCard.swift:9` | `res/values/strings_account.xml:77` | Web export: P41 | No | S | [Certain] |
| G15 | Local reminders (material cut-off, qualification expiry, deadlines, timesheet submission) | c | `Core/LocalNotificationService.swift` | — | Web export: P70 | No | L | [Certain] |

### Settings

| # | Gap | Type | iOS file:line | Android file:line | Cause | Build now? | Size | Confidence |
|---|---|---|---|---|---|---|---|---|
| G16 | Role pill and name fallback in the hub header | d, e | `Views/SettingsView.swift:13` | `ui/settings/SettingsScreen.kt:77` | Web export: P43 | No | S | [Certain] |
| G17 | Change profile photo (Take Photo, Photo Library) | b | `Views/SettingsHubSupportViews.swift:149` | `ui/profile/MyProfileScreen.kt:304` | Web export: P58 | No | M | [Certain] |
| G18 | Organisation's renamed tab and menu names not shown (known issue #89) | d | `Navigation/MainMenuCatalog.swift` | `ui/nav/MenuCatalog.kt` | Web export: P155 | No | S | [Certain] |

### Daily Overview

| # | Gap | Type | iOS file:line | Android file:line | Cause | Build now? | Size | Confidence |
|---|---|---|---|---|---|---|---|---|
| G19 | "Book labour" buttons (day and By project cards) | b | `Views/DailyOverviewView.swift:613` | `ui/overview/DailyOverviewScreen.kt:73` | Web export: P51, P53 | No | L | [Certain] |
| G20 | Error text "This day could not be worked out. Pull to refresh or try again shortly." vs Android's "Couldn't load the rules — try again" | d | `Views/DailyOverviewView.swift:44` | `ui/overview/DailyOverviewScreen.kt:76` | Owner decision: Q number pending | No | S | [Likely] |

### My Schedule

| # | Gap | Type | iOS file:line | Android file:line | Cause | Build now? | Size | Confidence |
|---|---|---|---|---|---|---|---|---|
| G21 | "+ Add booking" / "Book yourself in" (Office or a job, custom hours) | a, b | `Views/MyScheduleView.swift:1732`; `:2303` | `ui/schedule/MyScheduleScreen.kt:90` | Web export: P52 | No | L | [Certain] |
| G22 | "Add this week to Calendar" export | b | `Views/MyScheduleView.swift:2196` | — | Web export: P147 | No | M | [Certain] |
| G23 | "Total hours" day card: the several-rates "incl. Nh OT" line is worded in Swift (new proposal N6) | c, e | `Views/MyScheduleView.swift:441` | `ui/schedule/MyScheduleScreen.kt:90` | iOS-only rule (P number pending) | No | S | [Guessing] |
| G24 | Bank-holiday "not counted" notice shown on Android only | c | `Views/MyScheduleView.swift:718` | `ui/schedule/MyScheduleScreen.kt:90` | Owner decision: Q149 | No | S | [Certain] |

### Bookings

| # | Gap | Type | iOS file:line | Android file:line | Cause | Build now? | Size | Confidence |
|---|---|---|---|---|---|---|---|---|
| G25 | New labour booking from the job (Schedule booking: dates, hours, people, confirm) | a | `Views/ProjectDetailView.swift:230` | `ui/schedule/JobSchedulingScreen.kt:75` | Web export: P51, P53, P54, P55 | No | L | [Certain] |
| G26 | Quick add on an empty grid tile | a | `Views/ProjectDetailView.swift:288` | `ui/schedule/JobSchedulingScreen.kt:75` | Web export: P51, P53 | No | M | [Certain] |
| G27 | Schedule subcontractor (new firm booking) | a | `Views/ProjectDetailView.swift:279` | — | Web export: P51, P75 | No | M | [Certain] |
| G28 | Double-booking rows and Replace in "Check these days" | b, c | `Views/BookingConflictRowsView.swift:373` | `ui/booking/BookingLeaveGateSheet.kt:79` | Web export: P53, P60 | No | M | [Certain] |
| G29 | "You've Been Booked" notice to the booked person | c | `Core/NotificationService.swift` | — | Web export: P55 | No | S | [Certain] |
| G30 | PAYE note in Edit booking | c | `Views/BookingHoursEditSheet.swift:515` | `ui/booking/BookingHoursEditor.kt:107` | Web export: P73 | No | S | [Certain] |
| G31 | Slot chips follow Swift rules (stored slot kept, AM/PM break) | e | `Views/BookingHoursEditSheet.swift:515` | `ui/booking/BookingHoursEditor.kt:107` | Web export: P74 | No | S | [Certain] |
| G32 | Overtime reopen notice after editing a booking with sent overtime | c | `Core/OvertimeReopenNotice.swift` | `ui/booking/BookingEditorController.kt` | Web export: P72 | No | S | [Certain] |
| G33 | Subcontractor booking: change "Operatives on site" | b | `Views/SubcontractorBookingEditSheet.swift:8` | `ui/booking/BookingHoursEditor.kt:107` | Web export: P75 | No | S | [Certain] |

### Job page

| # | Gap | Type | iOS file:line | Android file:line | Cause | Build now? | Size | Confidence |
|---|---|---|---|---|---|---|---|---|
| G34 | Edit pencil (Edit project details) | b | `Views/ProjectDetailView.swift:217` | `ui/job/JobDetailScreen.kt:133` | Web export: P109 | No | M | [Certain] |
| G35 | "Active users" tile and page | a | `Views/ProjectDetailView.swift:128` | `ui/job/JobDetailScreen.kt:133` | Web export: P32 | No | M | [Certain] |
| G36 | Map preview on the job and Location page | d | `Views/ProjectDetailView.swift:2544` | `ui/job/JobDetailScreen.kt:426` | Web export: P49 | No | M | [Certain] |
| G37 | Group booking header in the day list ("Group booking · N people", Edit group) | b, c | `Views/ProjectDetailView.swift:2310` | `ui/schedule/JobDayListSection.kt` | Web export: P157 | No | M | [Certain] |
| G38 | View: tick or untick operatives, search | b | `Views/ProjectDetailView.swift:3302` | `ui/jobview/JobVisibilityScreen.kt:83` | Web export: P31 | No | S | [Certain] |

### Works lists

| # | Gap | Type | iOS file:line | Android file:line | Cause | Build now? | Size | Confidence |
|---|---|---|---|---|---|---|---|---|
| G39 | "Add Project" / create small works from the list | b | `Views/ProjectsView.swift:981` | `ui/works/WorksListScreen.kt:154` | Web export: P109 | No | L | [Certain] |
| G40 | Empty states: "No projects in this filter" with "Show all projects", "Couldn't load projects" with Retry, the create prompt; Android shows only "Nothing here right now." iOS picks the state in Swift (new proposal N2) | c, d | `Views/ProjectsView.swift:569–595`; `:685` | `ui/works/WorksListScreen.kt:257` | iOS-only rule (P number pending) | No | S | [Likely] |
| G41 | Empty state "Jobs couldn't be matched to you" for an unmatched operative (part of new proposal N2) | c | `Views/ProjectsView.swift:587` | `ui/works/WorksListScreen.kt:257` | iOS-only rule (P number pending) | No | S | [Likely] |
| G42 | Red ring and "N days over" after the end date (Android: Completed, from the rulebook) | d | `Views/ProjectsView.swift:16` | `ui/works/WorksListScreen.kt:154` | iOS-only rule (known issue #45; iOS to follow the rulebook) | No | S | [Certain] |

### Tasks

| # | Gap | Type | iOS file:line | Android file:line | Cause | Build now? | Size | Confidence |
|---|---|---|---|---|---|---|---|---|
| G43 | New task (title, assignees, checklist, files, due date) | a | `Views/ProjectDetailView.swift:3213` | `ui/tasks/TasksScreens.kt:276` | Web export: P62, P63, P66 | No | L | [Certain] |
| G44 | Edit, start, complete, reopen, delete a task; tick checklist items | a, b | `Views/ProjectDetailView.swift:3583`; `:6738` | `ui/tasks/TasksScreens.kt:367` | Web export: P62, P63, P66 | No | L | [Certain] |
| G45 | Hub "Annual leave approvals" section with Approve / Decline | b | `Views/TasksDetailView.swift:462` | `ui/tasks/TasksScreens.kt:180` | Web export: P62, P63, P65 | No | M | [Certain] |
| G46 | Hub "Qualification reminders" section (operatives): rows from the rulebook, but each line ("Expired N days ago…", "Renew today…", "N days remaining…") is chosen in Swift (new proposal N7; owner question on the words) | b | `Views/TasksDetailView.swift:480`; `:59–77` | `ui/tasks/TasksScreens.kt:180` | iOS-only rule (P number pending) | No | S | [Certain] |
| G47 | Search on the hub | b | `Views/TasksDetailView.swift:24` | `ui/tasks/TasksScreens.kt:180` | Web export: P153 | No | S | [Certain] |
| G48 | Remembered filters not pruned | c | `Views/TaskFilterViews.swift:12` | `ui/tasks/TaskFilterViews.kt:145` | Web export: P154 | No | S | [Certain] |

### Warnings

| # | Gap | Type | iOS file:line | Android file:line | Cause | Build now? | Size | Confidence |
|---|---|---|---|---|---|---|---|---|
| G49 | Unbooked labour and leave cover cards | c | `Views/WarningsDetailView.swift:49` | `ui/warnings/WarningsScreen.kt:67` | Web export: P166 | No | M | [Certain] |
| G50 | "Book labour for this day", "Open daily overview" (unbooked card) | b | `Views/WarningsDetailView.swift:798`; `:816` | `ui/warnings/WarningsScreen.kt:67` | Web export: P166, P51 | No | M | [Certain] |
| G51 | Dismiss and "Dismiss this warning?" sheet, notice "Warning dismissed by…" | a, b, c | `Views/WarningsDetailView.swift:1639` | `ui/warnings/WarningsScreen.kt:67` | Web export: P63, P64, P71 | No | M | [Certain] |
| G52 | Trash on a clash row (deletes the booking, sends overtime reopen notice) | b | `Views/WarningsDetailView.swift:49` | `ui/warnings/WarningsScreen.kt:67` | Web export: P72 | No | S | [Certain] |
| G53 | Materials card words and Low badge ("Managers should confirm material lists with site teams.") | d, e | `Views/WarningsDetailView.swift:49` | `ui/warnings/WarningsScreen.kt:67` | Web export: P64 | No | S | [Certain] |
| G54 | "Open operative" on a qualification card | b | `Views/WarningsDetailView.swift:1075` | `ui/warnings/WarningsScreen.kt:67` | Web export: P81 | No | S | [Guessing] |

### Weekly report

| # | Gap | Type | iOS file:line | Android file:line | Cause | Build now? | Size | Confidence |
|---|---|---|---|---|---|---|---|---|
| G55 | Generate Report (Excel and PDF), share, "Report Generated Successfully" | b | `Views/WeeklyReportView.swift:534` | `res/values/strings_schedule.xml:97` | Web export: P89, P93 | No | L | [Certain] |
| G56 | "Opening weekly report…" while it opens | d | `Views/WeeklyReportLaunch.swift:90` | `ui/report/WeeklyReportScreen.kt:64` | Android not built yet | Yes | S | [Likely] |

### Annual leave

| # | Gap | Type | iOS file:line | Android file:line | Cause | Build now? | Size | Confidence |
|---|---|---|---|---|---|---|---|---|
| G57 | Book time off (own request) | a, b | `Views/HolidayView.swift:637` | `ui/leave/AnnualLeaveScreen.kt:130` | Web export: P51, P55, P56 | No | L | [Certain] |
| G58 | Request cancellation / Remove own leave; half-day editor | b | `Views/HolidayView.swift:1420`; `:2281` | `ui/leave/AnnualLeaveScreen.kt:130` | Web export: P57 | No | M | [Certain] |
| G59 | Approve / Decline / Keep Booking on Team "Waiting for you" | b | `Views/HolidayView.swift:849`; `:450`; `:829` | `ui/leave/AnnualLeaveScreen.kt:625` | Web export: P62, P63, P65 | No | M | [Certain] |
| G60 | Upcoming leave and Your requests filters, "Remaining after", "Also off", trade filter | b, c | `Views/HolidayView.swift:1405` | `ui/leave/AnnualLeaveScreen.kt:130` | Web export: P20 | No | M | [Certain] |
| G61 | "Annual Leave Overlap" alert | c | `Views/HolidayView.swift:2473` | — | Web export: P56 | No | S | [Certain] |
| G62 | A person's calendar: Book leave, change approved booking, delete | b | `Views/OperativeAnnualLeaveViews.swift:754` | `ui/leave/PersonLeaveScreen.kt:57` | Web export: P51, P57, P63, P65 | No | L | [Certain] |
| G63 | Adjust leave for this year (Add days / Take off days) | a | `Views/AnnualLeaveAdjustmentViews.swift:74` | `ui/leave/PersonLeaveScreen.kt:65` | Web export: P55, P62 | No | S | [Certain] |
| G64 | Leave notices sent only after a queued request syncs | c | `Core/DeferredLeaveNotices.swift:5` | — | iOS-only rule (P number pending) | No | S | [Likely] |

### Timesheets

| # | Gap | Type | iOS file:line | Android file:line | Cause | Build now? | Size | Confidence |
|---|---|---|---|---|---|---|---|---|
| G65 | Sign own timesheet ("By signing you confirm…") | a | `Views/InvoicingView.swift:9368` | `ui/pay/PayScreens.kt:471` | Web export: P84, P85, P86, P87, P90 | No | L | [Certain] |
| G66 | Add price work / Add expense on a timesheet | b | `Views/InvoicingView.swift:3141` | `ui/pay/PayScreens.kt:471` | Web export: P85 | No | M | [Certain] |
| G67 | "Whose turn" card (Your turn / Waiting / Done). A part for unsigned sheets may be possible; see the build-now notes | c | `Views/TimesheetClarityViews.swift:14` | `ui/pay/PayScreens.kt:471` | Web export: P84 | No | S | [Likely] |
| G68 | "Changed since you signed" card: needs the sheet's live lines, which iOS builds in Swift (TimesheetPayrollCollector.swift:89) | c | `Views/TimesheetClarityViews.swift:106`; `Core/Rulebook+SignedTimesheetChanges.swift:579` | `ui/pay/PayScreens.kt:471` | Web export: P84 | No | S | [Certain] |
| G69 | Review timesheet, edit amounts, "Sign off & finalise" | a | `Views/InvoicingView.swift:7827` | — | Web export: P84, P86, P87 | No | L | [Certain] |
| G70 | Export by email, PDF, exported history | b | `Views/InvoicingView.swift:4868` | `ui/pay/PayScreens.kt:387` | Web export: P22, P88 | No | M | [Certain] |

### Overtime

| # | Gap | Type | iOS file:line | Android file:line | Cause | Build now? | Size | Confidence |
|---|---|---|---|---|---|---|---|---|
| G71 | "Custom date range" tile and page (overtime and PAYE claims) | a | `Views/Overtime/OvertimeViews.swift:571`; `Views/Overtime/PayeClaimsViews.swift:252` | `ui/pay/PayScreens.kt:649` | Android not built yet | Yes | S | [Likely] |
| G72 | "WAITING FOR APPROVAL" list on a person's ranges: which requests count as waiting (status "pending") and the tile words ("Overtime request · {range}", "N line(s)") are Swift (new proposal N8) | b | `Views/Overtime/OvertimeViews.swift:449–466`; `Core/Rulebook+PayeOvertime.swift:406` | `ui/pay/PayScreens.kt:649` | iOS-only rule (P number pending) | No | S | [Certain] |
| G73 | Heading words: "SAVED OVERTIME REPORTS", "Saved reports could not be loaded." | d | `Views/Overtime/OvertimeViews.swift:526`; `:529` | `res/values/strings_overtime.xml:14` | Android not built yet | Yes | S | [Likely] |
| G74 | Direct changes on overtime lines by a manager | b | `Views/Overtime/OvertimeViews.swift:609` | `ui/pay/OvertimeLinesScreen.kt:85` | Web export: P87 | No | M | [Certain] |

### Claims

| # | Gap | Type | iOS file:line | Android file:line | Cause | Build now? | Size | Confidence |
|---|---|---|---|---|---|---|---|---|
| G75 | Audit picker empty text ("You have no personal site audits. Create one in Site audits → Personal.") | d | `Views/Overtime/PayeClaimsViews.swift:1193` | `res/values/strings_pay.xml:141` | Android not built yet | Yes | S | [Likely] |

### Materials

| # | Gap | Type | iOS file:line | Android file:line | Cause | Build now? | Size | Confidence |
|---|---|---|---|---|---|---|---|---|
| G76 | Add, edit, delete material lines; Submit All | a, b | `Views/MaterialsView.swift:230` | `ui/materials/MaterialsScreens.kt:89` | Web export: P62, P63, P68 | No | L | [Certain] |
| G77 | Quote and order emails, one-off emails, resend review | b | `Views/MaterialsSendListSheet.swift:8` | `ui/materials/MaterialSendListScreens.kt:174` | Web export: P69, P79 | No | L | [Certain] |
| G78 | Duplicate material warning, category suggestions | c | `Views/MaterialsCatalogueFlow.swift:411` | `ui/materials/CatalogueEditScreens.kt:177` | Web export: P68, P82 | No | S | [Certain] |
| G79 | Save a catalogue upload, "Replace entire catalogue" | b | `Views/MaterialsCatalogueFlow.swift:820` | `ui/materials/CatalogueCsvScreens.kt:130` | Owner decision: Q27 | No | M | [Certain] |
| G80 | Wholesaler add, edit, delete, contacts, search, stats | a, b | `Views/WholesalersRevampViews.swift:230`; `:1026` | `ui/materials/WholesalersScreens.kt:112` | Web export: P68, P24 | No | M | [Certain] |
| G81 | Wholesaler send history ("RECENT ACTIVITY") | a | `Views/WholesalersRevampViews.swift:717` | `ui/materials/WholesalersScreens.kt:220` | Android not built yet | Part | M | [Guessing] |

### People

| # | Gap | Type | iOS file:line | Android file:line | Cause | Build now? | Size | Confidence |
|---|---|---|---|---|---|---|---|---|
| G82 | Add user wizard (4 steps, ghosts) | a | `Views/ManageUsersView.swift:118` | `ui/nav/PageRegistry.kt:319` | Web export: P100, P101, P104, P21 | No | L | [Certain] |
| G83 | Edit user (details, role, leave, permissions, account actions) | a | `Views/ManageUsersView.swift:145` | `ui/people/PeopleScreens.kt:551` | Web export: P102, P106, P21 | No | L | [Certain] |
| G84 | Row swipe and menu actions (deactivate, resend invite, delete) | b | `Views/ManageUsersView.swift:842`; `:642` | `ui/people/PeopleScreens.kt:288` | Web export: P101, P103, P104 | No | M | [Certain] |
| G85 | Change user type, Change Super Admin | b | `Views/ManageUsersView.swift:2441`; `:1733` | — | Web export: P101, P103 | No | M | [Certain] |
| G86 | Managers and Operatives filter sheets | b | `Views/ManagersView.swift:394`; `Views/OperativesView.swift:674` | `ui/people/PeopleScreens.kt:109` | Web export: P21 | No | S | [Certain] |
| G87 | Who may manage the organisation's qualification list (Swift and web app code; already proposed as P27 item 44) | e | `Core/QualificationsAccessPolicy.swift:18` | `ui/qualifications/QualificationsScreens.kt:139` | Web export: P27 | No | S | [Certain] |
| G88 | Qualifications: add, edit, delete, assign, certificates | a, b | `Views/QualificationsManagementView.swift:239`; `Views/OperativeQualificationsEditorView.swift:12` | `ui/qualifications/QualificationsScreens.kt:139` | Web export: P115, P21, P27, P105 | No | L | [Certain] |

## Rules iOS works out in Swift with no export in web `lib/canonical` (new web proposals)

Checked against the 2,533 exports of `canonical-manifest.json` (web 1.122.3 has the same list as Android's 1.122.2) and against the existing register (`docs/ANDROID_PARITY_CHECKLIST.md` Part C and the wave plans' P lists). The table lists only rules **not already proposed**. N1 and N5 from the first draft are kept as numbers so the review can trace them, but are not new proposals: N1 is already P27 item 44 (`docs/reports/MORNING_PROMPT_P20_P35.md:129`, `canManageOrganisationQualifications`), and N5 was wrong (see below). Android copies none of these rules (AGENTS.md hard rule 3).

| # | Rule | iOS (Swift) | Web today | Proposal | Number |
|---|---|---|---|---|---|
| N2 | **Which empty state the works lists show, and its words**: filter-only empty ("No projects in this filter" + "Show all projects"), unmatched operative ("Jobs couldn't be matched to you"), load problem ("Couldn't load projects" + Retry), the create prompt, or "Nothing here right now." [Certain] | `Views/ProjectsView.swift` :569–595 (title, message), :598–602 (`isUnmatchedOperativeWithJobs`), :685 (`isEmptyDueToStatusFilterOnly`), :548 (Retry) | App code, not the rulebook: `components/projects/ProjectsListScreen.tsx` :152 | `worksListEmptyState({ tab, counts, filterOnly, operativeMatched, loadFailed, canCreate })` → `{ title, message, action }`, so all three apps choose and word the same empty states | P number pending |
| N3 | **When leave notices are sent for a request made offline**: only after the queued request reaches the server, and only for that organisation [Likely] | `Core/DeferredLeaveNotices.swift` :5–12, :99, :111 | Web has no offline queue | Add to P55's notice export a "send when synced" rule, or an `OFFLINE_ACTIONS` note for `leave.create` saying notices wait for the server's confirmation | P number pending |
| N4 | **Text written into exports and emails**: HTML escaping, spreadsheet cell escaping, e-mail subject, sender name and reply-to clean-up [Likely] | `Core/ExportTextEscaping.swift` :13, :87, :92, :97 | App code in several places (for example `lib/timesheets/timesheetExport.ts`, `lib/interest/notifyEmail.ts`); the rulebook has `materialCatalogueCsvCell` for the catalogue only [Likely] | One rulebook set (`escapeExportCell`, `cleanEmailSubject`, `cleanSenderName`, `cleanReplyTo`) used by every export and email Android will build (weekly report, timesheets, materials) | P number pending |
| N6 | **The several-overtime-rates line on My Schedule's day card** ("incl. Nh OT" when a day has more than one rate) is worded in Swift; one rate uses the rulebook's `overtimeIncludedText` [Guessing] | `Views/MyScheduleView.swift` :441–449 | n/a | `overtimeIncludedText` accepts several rates and returns the line itself | P number pending |
| N7 | **The line under each qualification reminder on the Tasks hub** ("Expired N days ago…", "Renew today…", "N days remaining…"), chosen in Swift from `daysUntilExpiry`; the rulebook row's own `message` is not used [Certain] | `Views/TasksDetailView.swift` :59–77 | The rulebook row carries `message` (`lib/canonical/warningRows.ts` :47–57, :309–314) in other words | Depends on the owner question: either the apps show `message`, or `qualificationExpiryRows` gains the reminder line (for example `reminderText`) | P number pending |
| N8 | **Which overtime requests show under "WAITING FOR APPROVAL", and the tile words** ("Overtime request · {range}", "N line(s)"): iOS tests `status == "pending"` and writes the words in Swift [Certain] | `Views/Overtime/OvertimeViews.swift` :449–466; `Core/Rulebook+PayeOvertime.swift` :406 (`isPending`) | No export for waiting requests; `parseOvertimeRequestDocument` returns the status only | `overtimeRequestsWaiting(requests)` → rows with `{ title, subtitle, range }` | P number pending |

**N5 withdrawn** [Certain]: `MondayFirstCalendarSupport` takes the calendar it is given (it defaults to `.current` only when none is passed), and the scheduling callers pass `OrganizationRulebookContext.calendar` (`Views/ScheduleOperativeView.swift:1564`, `Views/ScheduleSubcontractorView.swift:555`), not the phone's.

Already proposed and still open (not new; listed so nothing is lost): who may manage the qualification list P27 item 44 (first draft's N1; the "who may open Qualifications" check, web `lib/permissions.ts:172`, is not named there and could be added to it); home figures and quick actions P24; Settings header P43; leave texts and filters P20; leave adjustments P50; job location P49; active users P32; job View ticks P31; slot chips P74; PAYE note P73; subcontractor people P75; leave clash detail P76; qualification rows input P81; warnings cards and dismiss P64; on-site hours P169; weekend days P168 (iOS); pay-profile reader P167 (iOS).

## Notes and limits

- The detailed gap list is complete for the 15 deep areas at the level of pages, actions and the words checked by the string comparison. It does not repeat every wording or spacing item already in `docs/ANDROID_PARITY_CHECKLIST.md` Part D or in a known issue; those stay where they are.
- Status for each Android screen was read from the code and the parity checklist's A-rows; where the two disagreed, the code won. [Likely]
- "Build now" means: no new rulebook function is needed and no owner question is open. Every slice still needs its own branch, PR, independent review and emulator tests.
- Nothing here changes `project-planner-web` or `project-planner-ios`; every web item above is a proposal for the owner to send.
