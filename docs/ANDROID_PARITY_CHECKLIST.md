# Android ↔ iPhone parity checklist

**Built:** 8 Dec 2026, from a line-by-line read of the iOS app (`project-planner-ios` at dd4d5b74: 162 screen files, about 108,000 lines, plus `Core/`).
**Purpose:** the full list of what Android must have to look and work like the iPhone, and in step with web and the rulebook. It replaces the 14 broad rows in section 1 of the launch checklist page, which were too coarse to show the real gap.
**Size:** about 1,840 iPhone items. Android today: about 6,000 lines of Kotlin. Done or started: sign-in, gates, the terms screen, a basic tab bar (Home, Projects, Small works, More with Leave and Settings) and read-only Daily Overview, Projects and Small works lists.

## How to read it

- **Part A** is the screen index: one row per iPhone screen, with Android's status and the wave it is built in. The launch checklist page shows these rows.
- **Part B** is the build order (waves).
- **Part C** is the register of iPhone logic that is written in Swift, not in the rulebook. Under hard rule 3 none of it is copied into Kotlin: each item becomes a web proposal, and Android shows it once the rulebook has it.
- **Part D** holds the detailed checklists, screen by screen (every section, button, wording, state and write). A slice is finished only when every box of its screens is ticked or marked as waiting on a proposal.

Status: ✅ done · 🟡 partly done · ⬜ not started · ⏸ waits on a web proposal (named).

## Copy rules for "looks exactly like the iPhone"

1. **Colours, sizes, spacing, corner radii, wording and order** are copied exactly from iOS (`PPDesign/`, `Theme.swift`, the `*Theme` files). They are presentation, not business rules, so copying them is allowed.
2. **Icons:** Apple's SF Symbols may not be shipped on Android (Apple licence). Android uses the closest Material Symbols, drawn at the iOS sizes inside the same `PPIconTile` shapes and colours. [Certain]
3. **Font:** SF Pro and SF Pro Rounded may not be shipped on Android either. Proposed: Inter for body text, plus a separate rounded face (Nunito suggested; Inter has no rounded version) for the headings iOS draws in SF Rounded, sizes matched point for point. **Owner decision D1.**
4. **Platform behaviour stays Android:** system back, the share sheet, the photo picker, notification permission and biometrics use Android's own versions, with the same wording.
5. **Business rules** (who sees what, counts, hours, dates, statuses, labels the rulebook exports) only come from `RulebookEngine`. Anything Part D marks "Swift-only" goes to Part C.

## Part A: screen index

| # | Screen (iOS file) | Android | Wave | Waits on |
|---|---|---|---|---|
| A1 | Design system: PPTheme colours, families, PPIconTile, navy header, content sheet, grouped cards, menu rows, booking components | ✅ **No part of the design system is missing, and the cards' corners have been read against the iPhone's.** Material catalogue's three figures are in (A50, `materialCatalogueCounts`, #681). The "Timesheet generated successfully" page belongs to A65 and is counted there. **Card corners** (branches `home-looks`, `corners-last`, `cards-together` and, for the top of a timesheet, `ready-pay`, 24 and 25 Dec), read against their Swift twins; the ones found different are the iPhone's now: 22 for a page's card (`PPMetrics.cardRadius`: warnings, the leave calendars, settings, qualifications, Insurance & accreditations, the Payrun Snapshot, empty pages); 20 for a row's card (`rowCardRadius`: clients, firms, users, people, tasks, leave, a leave report, materials with the delivery day and "Remove from catalogue", the WhatsApp page, variations, audits) and every card of Health & Safety and Deadlines (`HSMetric.cardRadius`); 18 for the two booking wizards (`ppBookingCard`) and a job's week, one card round the days, everybody booked and the firms; 16 for the working hours' history and a timesheet's lines and totals; 14 for the top of a timesheet, one card with lines between its parts (whose turn it is with the corrections under it, what changed, the notices; iOS `TimesheetTopCard`), its note and its signatures; 12 for its earlier versions and pay runs, its notices when they stand alone, the signature box on the line manager's sign-off page (the heading and who signs are straight on the page), a day of a job's schedule, a job's location and Book yourself in, where each job of a list has a card of its own; 15 for the hours editor's two buttons (`PPBottomActionBar`); 10 and 11 for Add material's boxes, which stand straight on the page; 14 to 18 for the task and subcontractor forms. Three places have no card, as on the iPhone: the job form's read-only managers, "Signed off" on a timesheet (a green band of 12) and "You can't open scheduling". (`GroupedCardContentTest`, `HomeOverviewContentTest`, `HomeFiguresContentTest`, `OwnSheetCardsContentTest`, `ManagerReviewContentTest`, `ScheduleContentTest`, `BookLabourContentTest`, `MaterialLineEditContentTest`, `PayContentTest`, `JobFormContentTest`; they run with the joined pull request.) The space around the words in some rows may be a point or two off (#471 (1)). Kept on purpose: some colours, because the iPhone's cannot be read well enough (#140 (7), (8)), the ripple of a pressed button, More closed with Back or a swipe, the system's own pop-ups and calendars (#471 (4), (5)); corners of 22 where the iPhone uses the system's own list or form, whose corners change with the iOS version (the qualifications editor and library, the insurance form, the site map's jobs without an address, a job's View page, custom dates, a person's booking history on a job; #471 (7)). Everything else is built and compared. Not tried on a phone yet. **Headers, icons and empty pages, page by page (branch `looks-last`, 24 Dec):** every big icon (28 points or more), every empty page and every header block in the iPhone's Views was ticked against the Android page that shows it, and what was missing was built: the large rounded title with its line in capitals, its note and its icon (`NavyTitles.kt`, iOS `PPNavyPageTitle`, `PPOverviewTitle`, `PPOnNavyPill`), the figures at iOS's 28 and 22 points (`NavyStats.kt`, iOS `PPStat`, `PPStatRow`), the three steps and the booking at a glance at the top of Schedule booking and Book sub contractors (`JobHeaderTitle.kt`, iOS `PPStepTracker`, `PPGlanceHeadline`), one drawing for a page with nothing to show (`UnavailableNotice.kt`, iOS `ContentUnavailableView`), the calendar on a job's Deadlines, the green shield on Health & Safety, the people icon while nobody is chosen, "No Projects" / "No Small Works" on Site audits, "Could not load history" on a job's quote and order history, the finished task's page, Daily Overview's date from 22, the white cards of the PAYE claim form (`DeadlinesContentTest`, `HealthSafetyContentTest`, `MaterialsContentTest`, `WholesalerHistoryContentTest`, `TasksContentTest`, `ScheduleBookingContentTest`, `SiteAuditContentTest`, `TaskEditContentTest`, `DailyOverviewContentTest`, `ClaimFormDialogTest`, `PayContentTest`, `AddUserContentTest`). **The big icons** (known issue #140 (2), (3)), all iOS's lifted `PPIconTile` with its soft shadow: branch `rows-shell-last`: Home's quick actions and a job's Manage tiles are one tile with no white card, and so are the big icons of the empty pages (`HomeQuickActionsContentTest`, `JobDetailContentTest`, `TasksContentTest`, `MaterialsContentTest`, `CatalogueContentTest`, `NotificationsInboxContentTest`); branch `looks-last`: the top of Schedule booking and Book sub contractors shows the job's green building, or an amber hammer for small works, beside its number and name (`JobHeaderTitle.kt`, iOS `PPJobHeaderBlock`); a job with no site audits, an empty list of jobs to audit, a new audit with no items (with its plus and iOS's Tip) and a submitted audit (a tick once saved, a cloud until then); My Schedule's "only available to administrators and managers" page (the lock over the words); the clash marker's window (red, grey once approved) and the unpaid break warning; the two booking cards on a job's schedule; Add user's account types in their family's colours, not pale squares (`ScheduleBookingContentTest`, `ScheduleSubcontractorContentTest`, `SiteAuditContentTest`, `SiteAuditCreateContentTest`, `ScheduleContentTest`, `BookingHoursEditorContentTest`, `AddUserContentTest`). **Rows with words only (branch `looks-last`):** the Overtime pages (the hub, Users' overtime, a person's Overtime / Expenses / Price work, the pay runs, the requests that wait, the saved reports) and Personal site audits draw iOS's `OvertimeTile`, each row a card of its own with no icon or initials, and a personal audit says how many items it has (`OvertimeTile.kt`; `OvertimePagesContentTest`, `SiteAuditContentTest`). The long double-barrelled surname on the Organisation settings hub is whole at the largest text: its test passed on 24 Dec (#471 (6)). Every other page's screen tests were run with the new sizes on 24 Dec, before the day's last merges, and none changed because of them. Every component of iOS `PPDesign` compared with its Android twin (23 Dec, branch `design-system-menu-rows`), and iOS's text sizes and line heights are the app's own since branch `close-shell` (`PPTypography` in `ui/theme/Theme.kt`: body 17 on 22, subheadline 15 on 20, footnote 13 on 18, title3 20 on 25 and so on; group titles from 20, row lines 0.5 from 58). Done: colours, families and icon tiles, navy backdrop and header, content sheet, grouped cards, the rounded face (Nunito, D1 settled 14 Dec), menu rows and group titles in iOS's sizes and weights, page by page (this branch), the booking components (`BookingHoursEditor`, `ScheduleBookingScreen`) and the Add user parts (`AddUserScreen`: chips, wizard header, footer, info box, callout). Other differences kept: known issues #23, #83, #136, #141. The quick-create card and large sheet header belong to the Main Menu row. Tests: `RoundedFontContentTest`, `PayMenuRowWeightTest`, `InkContrastTest`, each page's phone conditions | 1 | #140, #471 |
| A2 | Login (`AuthenticationView`) | ✅ visual check (wave 2): every size, spacing, colour and wording against iOS; placeholders white 50 % so they can be read (iOS 28 %, known issue #23), 17-point fields, 16-point eye, "Forgot password?" 4 points up as iOS. Since branch `rows-home-account` the messages under the form are the rulebook's (`signInFormMessages`, iOS `AuthFormValidation.loginMessages`; Kotlin's copy is gone), Sign In is off with the rulebook's offline sentence under it without internet (iOS `.onlineOnly`), the keyboard doesn't capitalise or correct the email, password managers can fill both fields, and the page says why the app signed someone out (locked company, second trial). No rulebook answer: "Couldn't load the rules — try again", nothing sent. The app lock offer after a password sign-in is A6's | 2 | — |
| A3 | Password reset sheet | ✅ the email's message is the rulebook's (`signInEmailMessage`, iOS `AuthFormValidation.emailMessage`; branch `rows-home-account`); visual check (wave 2): the iOS sheet in dark mode (Cancel, 60-point key, large title, explainer, rounded field, Send Reset Link, spinner, green "Check your email", Done); a full page with system back on Android. Since branch `reset-email-web-route` it sends the app's own email through the website's route, as the website does; the iPhone's login page still sends Firebase's own (known issue #89 (2)) | 2 | |
| A4 | Gates: forced update, account deactivated, subscription lapsed, no organisation, organisation deleted, gate account actions | ✅ iPhone icons, wording and layout; Switch organisation (blue button on deactivated / lapsed, link on no organisation, deleted only with another company) and red Sign Out (`GateAccountActions`); the Switch sheet with Close. Wave 3: "Delete my account" (14 medium, red 85%) on deactivated, subscription lapsed, no organisation, not-on-Android and a company that refuses to open (never on organisation deleted), opening A22 full screen with "Close" in the bar in place of the back chevron (iOS's sheet with Close, `{idPrefix}.closeDelete`; the phone's Back closes it too; branch `terms-gate-switch-org`). Forced update: since rulebook 1.129.0 (P1) `appUpdateRequired` answers for Android, so the overlay blocks a build below `platformConfig/app` `minimumAndroidBuild` (tests: `ReleaseReadinessRulesTest.anOlderAndroidBuildIsBlocked`). Second-trial block (branch `rows-home-account`): a locked company, or a second trial, signs the person out and the login page gives the rulebook's sentence (`trialLoginBlockMessage`, `organizationIsTrial`; iOS `rejectTrialBlockedOrganizationIfNeeded`); Switch organisation shows the same sentence and stays. Since branch `switch-away` somebody who belongs to another company stays signed in then, on a page with that sentence, Switch organisation and Sign Out (#1610); "Organisation not found" and a company that can't be read offer them Switch organisation too (#1611). The iPhone has neither. With very large text the gates scroll instead of cutting | 2 | |
| A5 | Customer terms (`PolicyAcceptanceView`) | ✅ (23 Dec, branch `terms-gate-switch-org`) visual check (wave 2): standard bar, iOS sizes and system colours, web links, orange disclaimer, document cards with chevrons, blue / gray Welcome button, "Saving acceptance…" toast. Under the button, as iOS `GateAccountActions(idPrefix: "policyAcceptance")` with its defaults: "Switch organisation" (15 semibold, the app's tint; known issue #62 (9) fixed), opening the gates' Switch organisation page with Close and the terms gate's company marked Active (a chosen company reopens the session through every gate), the red text "Sign Out" (15 semibold, was an outlined button; asks first, A7), and Delete my account (14 medium, red 85%) opening A22 with Close: the gates' own `GateAccountActions`. No rulebook function of its own beyond A8's and A22's | 2 | |
| A6 | App lock, privacy cover, sign-in offer | ✅ Not tried on a phone yet (the phone's own fingerprint, face or PIN prompt is faked in every test). Compared line by line with iOS `AppLockViews.swift` and `AppLockService.swift` (23 Dec and again 24 Dec, branch `signout-question-app-lock-parity`; every difference fixed or in known issue #63): iOS `AppLockService` / `AppLockPolicy` mirrored in `ui/applock` (device-only, no rulebook function: decisions 9 Dec), `androidx.biometric` prompt with the screen lock as fallback, the same per-person keys (`appLock.enabled.{uid}`, `appLock.offered.{uid}`) in the phone's own preferences, 30-minute grace on the elapsed-time clock, the lock screen in its own window over the app (gates included; added again on top each time it locks, and the app's self-opening dialogs and sheets wait until it is unlocked), the privacy cover and no Recents picture while the lock is on, Settings "Lock with …" switch, the once-only offer after a password sign-in, let go on sign-out (choice kept). The lock, the cover and the offer are drawn in iOS's own colours for them (`ProjectWorksRevampColors`), the unlock button is iOS's 280 wide, and all three scroll at the largest text with Sign out always on screen. Tests: `AppLockPolicyTest` (JVM), `AppLockContentTest` (with the phone conditions), `AppLockDeferralTest`; the phone's own prompt is faked in them. Differences: known issue #63; wording owner Q26 | 1 | |
| A7 | Sign-out confirmation (queued-changes warning, "Finishing sync…") | ✅ (23 Dec, branch `signout-question-app-lock-parity`: compared line by line with iOS `SignOutConfirmation.swift`; the one difference left is known issue #168) every `SignOutButton` and the More sheet's Sign out: "Are you sure you want to sign out?", and with queued changes "Changes waiting to sync" with the count, Sync now / Sign out anyway / Cancel, "Finishing sync…" on iOS's card and the question again if changes are left; a second press while it finishes does nothing (`SignOutFlow`, iOS `guard !isSyncing`). Every word is the rulebook's: `signOutConfirmationText({ pendingCount, siteAuditDraftCount })` (iOS `CanonicalBusinessEngine.signOutConfirmationText`) gives the title, message and buttons, `SIGN_OUT_FINISHING_SYNC_TEXT` the wait. With no answer (engine starting, failed or unsupported) the question still opens with "Couldn't load the rules — try again" and every action, under Android's fallback labels, so a sign-out is never blocked. The message scrolls at the largest text. Android keeps no site audit drafts or site audit queue on the phone, so those two lines never show (known issue #168). The app lock's own Sign out asks with iOS `AppLockView`'s alert, not this one (as iOS). Tests: `SignOutFlowTest`, `OfflineSyncControlTest` (JVM), `SignOutRulesTest` (real rulebook), `SignOutQuestionContentTest` (with the phone conditions), `OfflineSyncScreensTest`, `ReleaseReadinessScreensTest` | 1 | |
| A8 | Switch organisation | ✅ (23 Dec, coordinator: every difference fixed or a known issue, #173) the page as iOS (intro card, YOUR ORGANISATIONS with Active, the administrator note, the error line), known companies painted first, online only (`offlineAvailability("account.switch_organization")`). **Rows from the rulebook (P47, branch `switch-org-rows-p47`):** name, role ("Admin", "Manager", "Member"…), order (open company first, then by name), the **Trial** and **Locked** pills, "subscription is not active" and who may be entered are `organizationSwitcherRows`; the pill words and "Active" are `ORGANIZATION_SWITCHER_TEXT` (iOS `SwitchOrganisationView` / `OrganizationTrialPolicy.membershipSummary`). A tap checks the switch (`orgAccessProbeFromReads`, `chooseSessionOrganization`) and reopens the session through every gate (`SessionUi.Switching`, "Loading your jobs"), remembered on this phone only. **Every company the rulebook lets in opens (P46, P264, P265, branch `multi-company-p46`, rulebook 1.130.1):** whether it opens is `organizationOpenDecision` (refused in the rulebook's words, never with the home company's rights), and the person there is `organizationSessionUser` (iOS `loadDeviceSessionProfile`), read from its membership, `members` entry, creator and line manager record; the live `users/{uid}` listeners use it too; differences known issue #173. Pull to refresh reads the memberships again, as iOS `reloadMemberships` (no outbox pass, as iOS); the tap on the empty card still reloads too | 2 | — |
| A9 | Main shell: custom bottom bar, role tabs, edit-bar jiggle, booking toast, role-preview banner | ✅ Custom bar (branch `feature-tab-bar-edit`): Home plus the first movable tabs (Projects, Small Works, Manage Operatives by default), then More; every tab is a `navigationPages` page (rulebook 1.122.2, P17 synced), no answer shows Home and More only. Edit main menu bar: icons jiggle, a drag swaps two tabs, the order is saved per account on the phone and merged with newly allowed pages (iOS `LocalLayoutPreferences`), Done or Back ends it. **Booking toast built (branch `shell-booking-toast`):** an operative (`permissionLevelOf` "operative", as iOS `isOperativeMode()`) gets the green toast with the message of a new unread "You've Been Booked" row (type `BOOKING_CREATED_NOTICE_TYPE`) for 3 seconds over every tab and page, including one that arrived while the app was closed (time kept on the phone, as iOS); a backlog raises none; differences known issue #280. **Role-preview banner: nothing to build** [Certain]: iOS never sets `roleTestingPreset` (only ever cleared, `UserStore.swift` :1642, `ContentView.swift` :820, `ProjectPlannerRootView.swift` :766), so the iPhone never shows it. **Read again line by line against `ContentView` (branch `shell-lists-booking-parity`):** the bar's names are the rulebook's `NAVIGATION_PAGE_LABELS` (1.133.0, P155 shipped: one fixed name each, no organisation names on any platform; "Help & support" on two lines, "Small works", "Sub contractors"); More is highlighted only while its sheet is open; the bar stays under the pages iOS pushes inside a tab (Settings' pages, a team member's leave, a sub contractor, a wholesaler) and is covered by pages over Home and by a job page, and hides under the keyboard; a drag in edit mode carries a tab across rows. Left, by the rulebook or an owner answer, not missing pieces: known issues #89 (4)–(7), #280 | 1 | — |
| A10 | Main Menu sheet and More sheet (quick create, NAVIGATE / TOOLS / TEAM / APP & ACCOUNT) | ✅ More sheet: "Edit main menu bar" card first (not in operative mode, `permissionLevelOf`), the catalogue's sections (rows with a page key shown only when `navigationPages` gives that page, the others only when `homeQuickActionChoices` gives that page's tile, so More and Home agree; Projects, Small Works, Operatives, Managers, Annual Leave, Sub Contractors, Settings, Help select their tab), Reset password (everyone; the app's own reset email and iOS's "Reset password" alert) and Sign out (the sign-out question); "Couldn't load the rules" with no answer. **Quick create, all four iPhone tiles (branch `shell-more-quick-create`):** Project and Small work (`canCreateJob`, iOS `MainMenuCatalog.canCreateProject` / `canCreateSmallWorks`), User (with the "Add user" row: `homeQuickActionChoices`' `staff-add-user`, known issue #530; opens Add user) and Task (everyone, as iOS; opens Tasks), each in iOS's `quickCreateFamily`, the word cut at 2 lines with "…" as iOS. **Row details (branch `more-row-details`, rulebook 1.137.0, P381):** the grey detail on the right of Clients "N on file", Projects "N in progress", Small Works "N open", Operatives "N team members", Managers "N active" and Qualifications "N expiring" (none when 0) is `mainMenuRowDetails` (iOS `MainMenuCatalog.subtitle` / `toolBadge`), over the session's own clients, jobs, operatives, managers and viewer in the organisation's zone, in iOS's `PPMenuRowLabel` detail style (15, figures of one width, grey, one line with "…"); nothing while the lists load, one "Couldn't load the rules — try again" line (tap to ask again) with no answer, the rows always open; no row has a subtitle under its title, as iOS's More sheet (Timesheets' and Material catalogue's dropped; known issues #282 fixed, #430). **Read again line by line (branch `shell-lists-booking-parity`):** Home's "Main Menu" now opens iOS's own `QuickMenuSheet` (large title, Done, the navy "Quick create / Start something new" card, Edit main menu bar, the sections, Sign out, the version line), beside the bar's More (`MainMenuMoreSheet`: centred title, close button, sections in iOS's order); the row words are `MENU_ITEM_LABELS` (P155, 1.133.0); the eight rows iOS does not have are gone (Daily overview, My Schedule, Warnings, Tasks, Weekly report and Notifications open from Home, Deadlines from the job page, Organisation settings from Settings); a row opens its page over Home, as iOS. The Clients and Job types rows are on (branch `clients-job-types-build`, A45). Read again on branch `close-jobs-materials`: nothing else is left to build. "Reset password" sends the app's own email through the website's route, Firebase's only when the route says it cannot send (branch `reset-email-web-route`; no Firestore write). Differences: known issues #89, #530 | 1 | — |
| A11 | Home: navy header, overview metrics, chips, quick actions (customise), Up next, site map card, maintenance teaser, task-limit banner | ✅ Not tried on a real phone yet. **Read against the iPhone a second time (24 Dec, branch `home-looks`)** and the small differences fixed: 34 above "TODAY'S OVERVIEW", the greeting row aligned to its top with 1 between the date and the greeting, 6 at the top of the sheet, corners of 20 on Up next's rows and the Maintenance card, 20 under "Site map", Getting started and the insurance reminder 32 from the edge (16 above 1.3× text, so the long words stay whole), the task-limit rows on orange at 5 % with "And N more" at 12, and an account with no first name greeted with its email's first part (`settingsHeaderText`), as the iPhone. The avatar's letters can differ from the iPhone's for a few people (known issue #167, P258). Tests: `HomeGreetingTest`, `HomeOverviewContentTest`, `HomeCardsContentTest`, `HomeQuickActionsContentTest` (written on this branch; they run with the joined pull request). The Site map card ("Open full map") is on for admins, as on the iPhone, and opens the map (branch `site-map`, A44). One title differs because the rulebook's words bind: "Add user" for an Operatives manager, "Add operative" on the iPhone, which also gives them a "Manage operatives" tile (known issue #205 (2), (2b); P685 asks web to settle it). The rest compared line by line with iOS `HomeView` and `PPHomeComponents` (24 Dec, branch `close-shell`: the company name under the greeting is gone, as on the iPhone, and the date, figure titles, chips and status pill are in iOS's text sizes). Navy header with the date line (`homeHeaderDayLabel`, as iOS), greeting, bell, avatar, "TODAY'S OVERVIEW" with "N active project(s)" (`activeJobsCount`, the lists' visibility context), no Daily Overview today card (removed, branch `match-iphone-look-decisions`: iOS `HomeView` has none; owner ruling 16 Dec; Daily Overview opens from More), the light content sheet; Up next (`homeUpNextRows`; day heading `homeUpNextDayHeading`, row words `homeUpNextManagerRowText` / `homeUpNextLabourRowText`, booker `homeUpNextBookerName`, with the email fallback (P213, branch `home-quick-actions-p207`); See all and every row open My Schedule); Site map card (`isAdminOutsideOperativeMode`); Maintenance teaser (not `taskViewerRole.isOperativeMode`). Built from rulebook 1.124.0 (branch `home-overview-figures`): the figures under the title (`homeOverviewMetrics` over the organisation's day and `dailyOverviewScopeFor`, then `homeOverviewPills`: operatives Due today / Due this week / Overdue, admins their chosen three, everyone else Due today / Due this week / Open Tasks, its count `homePendingTasks` (P208, branch `home-quick-actions-p207`); an admin's figures wait for the choice stored on the phone and say "Couldn't load the rules" without a storage key), the Heads up / On track pill (`homeTodayStatus`), the Warnings chip (`canViewStaffWarnings`; `homeWarningsStatusLabel`: "Scanning…" / "All clear" / "N active", the count from the Warnings page's own scan) and the Tasks chip (opens Tasks; "N pending" from `homePendingTasks`, P208). Since branch `home-chips-quick-actions-loading` each chip is drawn on its own, as iOS `homeSecondaryStatusRow` (HomeView.swift:887–913), whether the figures loaded or not: a chip with no number shows "–" and still opens its page (the Warnings chip no longer disappears when the Warnings scan has no answer); the Quick actions grid no longer waits for the organisation document (iOS does not) and shows "Loading…" until the rulebook answers. Built from rulebook 1.131.0 (branch `home-quick-actions-p207`): Quick actions under Getting started with "Main Menu" (opens the More sheet) and Customise (remove badge, "+" sheet, long-press drag, TalkBack moves; `homeQuickActionLayout`, `homeQuickActionChoices`, `homeQuickActionRemovable`, `HOME_QUICK_ACTION_TILES`; order kept on the phone under `homeQuickActionOrder.{uid}`; since branch `home-quick-actions-143` the order and the Customise hint are kept under the rulebook's keys, `homeQuickActionOrderStorageKey(uid)` and `homeQuickActionHintStorageKey(uid)` (1.141.0, P301; the same strings as iOS, so a saved layout stays), and no answer for a key is "Couldn't load the rules — try again"), and the admins' task-limit banner (`homeTaskLimitBanner`, P209). Differences: known issues #142, #205. The ↻ Refresh button (spinner while busy, label "Refresh") and pull to refresh run iOS `refreshHomeConnection` (branch `feature-pull-to-refresh`): online, one outbox pass (`OfflineSyncControl.refreshConnectionAndSync`, the Retry now pass, waited for), then Home's figures are asked again from the held lists (`HomeOverviewData.retry`, `HomeCardsData.retry`, as `refreshHomeDerivedData`); no listener is restarted. The count waits for the tasks and deadline listeners; Up next and the cards don't, and without a count answer the title shows no number | 2 | P685 (one title) |
| A12 | Home profile sheet, admin metrics customise sheet, add quick action | ✅ Not tried on a phone yet. "Dashboard metrics" has the iPhone's corners of 22 round "Add metrics" and its ⊕ at 26, with the touch area kept at 48; the avatar's letters are 13 points, medium, as the iPhone's (branch `home-looks`, `HomeFiguresContentTest`, `HomeCardsContentTest`). Which letters: known issue #167, P258. The tiles' titles are the rulebook's, which bind: an Operatives manager reads "Add user" where the iPhone says "Add operative", and the iPhone capitalises every second word ("Site Map") and gives them a "Manage operatives" tile the rulebook and the website keep for admins (known issue #205 (2), (2b); P685 asks web to settle it). The Home avatar (photo or initials, `safeExternalUrl`) opens My Profile with a gear to Settings, as iOS `HomeProfileCardSheet`. The gear pushes Settings over the profile (route `settingsPage`, Settings with a back button, as iOS `SettingsView(popsNavigationOnBack: true)`), so Back returns to the profile (branch `fix-nav-ui-gaps`). Admin metrics customise sheet built (branch `home-overview-figures`): the ⚙ beside the title (admins outside operative mode) opens it; the catalogue, its titles, the limit and the cleaned choice come from the rulebook (`HOME_OVERVIEW_METRIC_IDS`, `HOME_OVERVIEW_CATALOG_TITLES`, `HOME_OVERVIEW_METRICS_MAX`, `homeOverviewChosenMetrics`, `homeOverviewMetricValue`); saved on the phone only under `homeOverviewMetricsStorageKey`, as iOS `UserDefaults`. Add quick action built (branch `home-quick-actions-p207`): Customise's "+" opens "Add quick action" with `homeQuickActionChoices` not shown yet; Look read line by line (branch `rows-home-account`): the profile has the gear on the left and "Done" on the right, "Add quick action" its large title and a list of plain coloured symbols, "Dashboard metrics" iOS's text sizes and navy backdrop. Clients and Job types are offered with their pages (A45, branch `clients-job-types-build`), by `homeQuickActionEligible` and `homeQuickActionChoices` (`canOpenClients`, `canOpenJobTypes`). Some tile titles read differently from iOS: known issue #205 (2), web proposal P685 | 2 | |
| A13 | Getting started card, insurance reminder card | ✅ admins (`canManageOrganizationCompliance`) get the insurance reminder (`orgComplianceReminder` over `orgComplianceCounts` of `parseOrgComplianceDocuments`, today from `orgComplianceTodayKey`) and the Getting started card when `onboardingCardVisible` says so (`onboardingChecklist`). Since branch `home-quick-actions-143` the "Invite your team" count is the rulebook's (`onboardingTeamCount` over `rosterPeople` of the organisation's users and the stored `creatorUserId`, 1.141.0, P35; `pendingInvites` 0 beside it, RULEBOOK §33), passed once the users listener has answered from the server, so the card now shows to admins while a required step is open; no answer is "Couldn't load the rules — try again" (known issue #35 for what still differs). Hide built (branch `home-getting-started-hide`): the card's Hide asks first (`ONBOARDING_DISMISS_CONFIRM`, `ONBOARDING_DISMISS_LABEL`), hides the card at once on the phone and writes `organizations/{orgId}` once (`onboardingDismissWriteFields` + `ONBOARDING_DISMISSED_AT_FIELD` as the server time + write metadata, as iOS `dismissOnboardingChecklist`); a refusal brings the card back with "Could not hide the card. Try again."; Manage users opens Manage users; the reminder and the Insurance & accreditations step open Insurance & accreditations (A47). Look read line by line (branch `rows-home-account`): no line round the cards, iOS's text sizes, plain progress bar, outlined shield | 6 | |
| A14 | Notifications inbox, bell dot, badge | ✅ **Nothing left to build. Not tried on a real phone yet.** One difference stays, written down as known issue #81: the number on the app's icon. The iPhone's icon shows how many notices are unread, also when one arrives while the app is closed, and keeps it until they are read. Web sends that number to iPhones only (`functions/index.js`, the `apns` block), so an Android phone shows its own dot with such a notice, without the unread number, and the dot goes when the notice is swiped away ([Likely], it depends on the phone; known issue #81 (1), (2)). P5 puts the number on such a notice; it does not make it last until the notices are read, because Android has no number for the icon itself (#81 (1)): that difference stays. Everything else matches; not tried on a phone yet. A notice opens what the iPhone opens for it (branch `close-shell`): a team timesheet notice the awaiting or signed list and, over it, that person's sheet for its week (`resolveTimesheetPeriod`, `timesheetDocumentId`; iOS `captureTimesheetDeepLink`), an overtime notice its payrun (`overtimeNotificationRange`; iOS `OvertimeDeepLinkView`), both only for somebody whose sheets or overtime this person may still see (`userTimesheetSubjects` before the sheet opens, `overtimeUserSubjects` on the overtime page; the iPhone checks neither, known issue #745), an old toolbox talk notice the job its talk is on (`healthSafetyIssueJob`; iOS `toolboxNoticeJob`); inbox newest first (`inboxNotificationVisibleToUser`, `compareInboxNotificationsByCreatedAt`), tap opens the page (`notificationDestination`); a day kind (`dailyOverviewDay`, `mySchedule`) opens on its `dayKey` (branch `fix-nav-ui-gaps`, known issue #52). Mark as read and the bell dot are built (wave 1 slice 5, PR #38): a tap marks the row read (`notificationReadWriteFields`, a partial update with no write metadata, `NotificationReadWriter`; iOS `NotificationService.markAsRead` → `FirebaseBackend.markNotificationRead`), offline too since rulebook 1.124.0 (`offlineAvailability('notifications.mark_read')` is `allowedOffline`, P39; branch `notices-s2`), as iOS; Home's bell shows the red dot while `unreadNotificationBadgeCount` is above 0 (iOS `PPBellDot`). Wave 8 slice 6: the app's own notifications carry the icon number (`unreadNotificationBadgeCount`); pushes after P5 (known issue #81). Pull to refresh (branch `feature-pull-to-refresh`, known issue #90): the inbox listener is kept (iOS reloads with `loadNotifications`); a pull sends what is waiting (online only). iOS look and tap (branch `account-inbox-iphone`): inline "Notifications" over the navy band and the content sheet, 18 above the first card and 10 between, the time as iOS writes it ("8 Dec 2026 at 09:00", organisation zone, tabular digits); a tap closes the inbox and routes the row as a tapped push (Home, then its page), as iOS `NotificationsView.open`. Since branch `rows-home-account`: "Done" on the right, the time in the phone's 12 or 24-hour clock, the lifted empty tile; a job notice opens its section over the job (Scheduling on its day, materials, health & safety), leave notices open the requests or the person, an overtime notice the person's page, and a variation or small works notice without its job first finds it ("Loading…", then the job; a message with Back when it is gone). The inbox and the bell read the newest 150 by `createdAt` (RULEBOOK §1, P718), and a reminder shows when it falls due while the app is open (branch `profile-saves-bell`, known issues #719, #720). What known issue #220 still lists is Android's own way: nothing is missing. A long message ends in "…" at six lines, and "Show more" is the iPhone's size (branch `close-shell`) | 1 | P5 |
| A17 | Settings hub (profile header, PERSONAL, COMPANY-WIDE, DATA HEALTH, SUPPORT & LEGAL, footers) | ✅ (23 Dec, coordinator: every difference fixed or listed here) read only, iOS layout (wave 2): inline "Settings", 34-point name, organisation, 26-point role pill, `PPGroupLabel` titles, 31-point tiles, 58-point dividers, PAYE banner as `PayePaydayBannerText`, navy hub card, caption, version / rules / document-count footers. Switch organisation opens the Switch organisation page (A8); Sign-in & password opens A21 and Delete my account opens A22 (wave 3). "Lock with …" switch between Sign-in & password and My notifications (A6, wave 3). Chrome as iOS `SettingsView.swift` :115–152, 498–506 (branch `feature-settings-chrome`): the 36-point glass back chevron (`PPOnNavyCircleButtonStyle(size: 36)`, `PPPage(glassBack = true)`) on both ways in: the tab shows Home (iOS posts `goBackToPreviousTab`, which `ContentView` answers with `selectTab(0)`, so Home, not the tab before; Android `Navigator.showTab(HOME_TAB)`), the page pushed from the Home profile's gear (`settingsPage`, A12) closes; the content sheet (`ppContentSheet()`: page colour, top corners 28 over the navy, 20 below the header; `PPPage(contentSheet = true)`); the red card "Sign out" (`PPSignOutButtonStyle`: card colour, radius 22, 52 tall, 22 above, body semibold `PPColor.Danger`; `PPSignOutCard`, `SignOutButton(card = true)`, same question as before, A7). All colours are `PPInk` / `PPColor` tokens, so dark mode follows (#101). Small differences: Material's rounded chevron and logout glyphs for SF `chevron.left` / `rectangle.portrait.and.arrow.right`, and Android's ripple for iOS's pressed `systemFill` on the card. Header words (branch `settings-header-p43`): name, company line, role badge and initials are `settingsHeaderText`'s answer (P43 shipped, rulebook §36; known issue #39 fixed). The font is the iPhone's rounded Nunito since PR #236 (D1). Left: only Material's glyphs for the SF symbols and Android's ripple for iOS's pressed fill (both listed above) | 2 | — |
| A15 | Push registration and tap routing (deep links) | ✅ Not tried on a phone yet. What the app may write by itself at launch is held by a guard list, `pushTokens`, `pushTokenUpdatedAt` and `lastSeenAt`, taken from RULEBOOK §1's own text (the heartbeat of A79 uses the same one); the iPhone names these fields in Swift too (`writePushTokens`, `updateUserLastSeenAt`) and does not ask the rulebook whether it may write them, so a user misses nothing (P257 asks web to export the list). A tapped timesheet, overtime or old toolbox talk push opens what it names since branch `close-shell` (as the inbox, A14); tap routing, channel and prompt built (slice 6). **Token write built (branch `claude/cool-ride-3pfnfw`, rulebook 1.124.0 P41):** at launch with an account signed in, on every sign-in and on Firebase's new token (`PushTokenService.onNewToken`) this phone's FCM token is saved to the Firebase Auth uid's own `users/{uid}` in one transaction (`isPushTokenPlaceholderUserId`, `pushTokensReplacedBy`, `nextStoredPushTokens`; `pushTokens` + `pushTokenUpdatedAt` only when the list changes, through `FirestoreWriter.deviceOwnedTransaction`, RULEBOOK §1's device-owned exception), and every sign-out removes `pushTokensToRemoveOnSignOut` first within `WRITE_TIMINGS.signOutCleanupSeconds` (`AuthRepository.signOut`, the one path). Differences from iOS: known issue #166; web proposal P257. Another company's tap: `notificationOrganizationSwitch` now gets the person's real company list, so a tap from a company they're not in routes in the open one (as iOS; while that list is incomplete because a read failed, such a tap opens Home only), and one from another of their companies starts a switch and is routed once that company opens (iOS `pendingAfterOrganizationSwitch`). Since P46 (branch `multi-company-p46`) that switch opens any of their companies. **A push while the app is open is shown** (branch `rows-home-account`; before, Android showed nothing): the banner, sound and tap of a closed-app push, when the person's own switch for its kind is on (`devicePushAllowed`, iOS `foregroundPresentationOptions`), with the unread count as the icon number | 1 | |
| A16 | Offline banner, sync queue sheet, Not synced page | ✅ (23 Dec, branch `menu-offline-lock-rows`: compared line by line with iOS `OfflineStatusBanner.swift`, `OfflineOutboxStore.swift` and `NotSyncedView.swift`; every difference is fixed or in known issues #51, #52 and #470). Under each waiting change: why its last try failed, else the day and time it was queued (`claimEvidencePhotoStampText`, iOS `claimEvidencePhotoStampText(at:)`, organisation zone; no line without an answer). Built: banner, sync list (Retry now, Retry, Discard) and sign-out warning built in wave 1. Wave 3 slice 2: the red "Not synced" row first in the banner (`OFFLINE_SYNC_RESULT_BANNER`, shown when the local notification could not be), the sync list's "Not synced (N)" row (`OFFLINE_SYNC_RESULT_TITLE`), Undo delete / Undo replace on queued booking deletes and Replaces, booking titles in the sync list (iOS `displayTitle`, Swift strings P38), the sign-out warning's words from the rulebook (`signOutConfirmationText`, `SIGN_OUT_FINISHING_SYNC_TEXT`, branch `signout-words-p38`; `READ_TIMED_OUT_MESSAGE` has no Android place: a read before an edit that times out falls back to the phone's copy and shows nothing, as iOS), and the Not synced page (rows, Open day, Got it, empty text from `offlineSyncResultRows`, `OFFLINE_SYNC_RESULT_EMPTY`; Done) with its one local notification (`offlineSyncResultNotificationText`). Open day opens Daily Overview on the row's day (`dayKey` page argument through the rulebook's `pageDayKey`; branch `fix-nav-ui-gaps`, known issue #52). Bookings (create, edit, delete, Replace), leave, the profile, My schedule and notification switches and My list ticks queue here. Look (this branch): iOS's grouped lists and fixed bars, the sync list in iOS's order (status, Not synced, Waiting to sync), the banner rows in iOS's layout; nothing cut off at the largest text. Tests: `SyncQueueSheetTest`, `OfflineSyncScreensTest` (each with the phone conditions), `OfflineSyncUiTest`, `BookingOfflineRulesTest` and `PayeClaimRulesTest` (real rulebook) | 1 | |
| A19 | My notifications toggles, notifications check, sounds & haptics | ✅ the rulebook's toggles for the role, with the live stored values, can be switched; sticky Save writes only the changed switches (`userNotificationPreferenceFieldPatch`, dotted partial update with metadata), queued offline (`notifications.own_toggles`); "Not saved" alert; "Unsaved changes" alert on Back (follow-ups). Notifications check card: Permission (Allowed / Not asked yet / Turned off in phone settings, "Open notification settings" when off; branch `fix-nav-ui-gaps`), Phone token, Saved to your account and Check again (A15, rulebook 1.124.0 P41), and **Send test notification** (branch `notifications-check-p41`: one `push_test` row to the signed-in user, `pushTestRecipients` + `PUSH_TEST_NOTICE_TYPE` + `notificationCreateDocument`, online only, its result under the buttons, iOS's footer under the card). Since branch `rows-home-account` **Last saved** shows when this session last saved the phone's token, in the organisation's zone (`claimEvidencePhotoStampText`), else "Not this session" and the test's words are the rulebook's (`PUSH_TEST_NOTICE_TITLE`, `PUSH_TEST_NOTICE_MESSAGE`). Not shown: Apple registration (no Android step); differences from iOS: known issue #180. Sounds & haptics card built (A78, branch `feature-sounds-haptics`: `ui/feedback/FeedbackSettingsCard.kt`, two switches kept on this phone only, outside the Save; differences: known issue #127). Re-scheduling the phone's own reminders after a save belongs to the reminders themselves (A77). Bar title (branch `account-settings-titles`): iOS's inline "My notifications" on the navy bar (fixed 17, as UIKit's). | 3 | — |
| A18 | My Profile, photo, mobile number, billing details (VAT/UTR), My profile figures card | ✅ nothing on the iPhone's screen is missing. Since rulebook 1.172.0 (branch `profile-settings`) where the email claim is and whose it is come from `userEmailClaimPath` and `parseUserEmailClaim` (P61; Add user's and Give app access's claim too), and the photo's redraw numbers from `PROFILE_PHOTO_PHONE_REDRAW` (P263: the iPhone's own numbers, aiming at 2 MB where the iPhone aims at 2.5 MB; the cap is 2 MB on both); without an answer nothing is copied or uploaded. The iPhone's "Link organisation manually" shows only to somebody with no organisation, and both apps then show their "No organisation" page instead, so nobody reaches it here. Not tried on a real phone yet. Wave 3 slice 1: the page follows the live `users/{uid}` document (known issue #22 fixed). Mobile number editable, saved with `userProfileWriteFields` as a partial update with `writeMetadataFields(uid, 'android')` (iOS `patchUserIdentity`), queued offline (`profile.own_fields`). VAT / UTR editors (masked with Show / Hide, Remove / Undo, typing cut at `SENSITIVE_VALUE_MAX`), saved whole to `sensitiveProfileDocPath` with `sensitiveProfileWriteFields` + server `updatedAt`, no metadata, queued whole offline; once the server has it, online or from the queue, the old copies on `users/{uid}` are removed (`SENSITIVE_PROFILE_FIELDS`, branch `profile-saves-bell`, known issue #718). Sticky Save, "saved" / Pending sync / refused lines. Follow-ups: once the server confirms the number it is copied onto the person's own Operatives row (`linkedRosterRowFor` with the `userEmails` claims passed as a JavaScript Map through the bridge's new map arguments, then `linkedRosterRowProfileFields`, a partial update with metadata; iOS `UserStore.linkedRowCopy`); "Saved. Updating your Operatives record failed: …" when it fails; the "Unsaved changes" alert on Back. **Your figures card** (branch `feature-my-profile-figures`, iOS `MyProfileFiguresCard`): after the details, before the billing details, the rulebook's `myProfileSummary` (wrapper `RulebookEngine.myProfileSummary`, iOS `CanonicalBusinessEngine.myProfileSummary`) laid out as Annual leave this year (days left and awaiting approval, or days taken), Hours booked this week (`formatOverviewHours`), Open tasks (overdue / due this week), Qualifications (expired / expiring soon) and every line manager by name; the inputs are iOS's (`MyProfileSummaryInput.build`) gathered by `MyProfileFiguresData` (core/data) with organisation-zone day keys, the bank holiday years from `myProfileBankHolidayRange`, the person's own pay record (`annualLeaveEmploymentInput`) and leave adjustments; nothing shows until those and this week's bookings from Monday (`organizationWeekDayKeys`, asked for first) have loaded (or 5 s for the bank holidays); "try again" reads them all again, and "Couldn't load the rules — try again" (tap to retry) when the rulebook has no answer, including no answer for this week's Monday or for moving the booking download back to it ("try again" asks both again; branch `feature-profile-figures-followups`). Rows open Annual leave (the tab), My Schedule, Tasks and My Qualifications. The days are worded by the rulebook (`leaveDaysText`, `leaveAllowanceDaysText`; iOS `daysText`; branch `rows-home-account`). Differences from iOS: known issue #97; Q150. **Photo Change** (branch `profile-photo-p58`, rulebook 1.125.0 P58; iOS `SettingsProfileDetailView` / `UserStore.updateUserProfilePhoto`): "Change" opens iOS's "Profile photo" choice (Take Photo when the phone has a camera, Photo Library, Cancel); the pick is checked with `photoPrepareRefusal`, redrawn on the phone as JPEG under `UPLOAD_ALLOWED_TYPES.profile_photo.maxBytes` (`PROFILE_PHOTO_TOO_LARGE_MESSAGE`, `PROFILE_PHOTO_PROCESS_FAILED_MESSAGE`), uploaded through `StorageUploader` (`uploadAllowed('profile_photo')`) to `profilePhotoStoragePath`, then its download link is written on `users/{uid}` with `profilePhotoWriteFields` (partial update, server `profilePhotoUpdatedAt` / `updatedAt`, `writeMetadataFields(uid, 'android')`); a failed upload writes nothing; alert "Profile photo updated." / "Could not upload profile photo: …"; online only (`offlineAvailability`). **Square crop** (branch `rows-home-account`): a picked or taken photo is moved and pinched behind a square, then Choose or Cancel (iOS's picker with `allowsEditing`); only the square is sent. Differences (no Remove as on iOS and web): known issue #172. A number the server confirms late is copied to the Operatives row then (known issue #47). Bar title (branch `account-settings-titles`): iOS's inline "My Profile" on the navy bar, a fixed 17 that does not grow with the text size, as UIKit's. | 3 | - |
| A20 | Appearance (light / dark / system) | ✅ built (branch `feature-dark-mode`, owner emulator check pending): COLOUR MODE card with Light mode / Dark mode / System and the brand checkmark, iOS footer ("phone" for "iPhone"). Saved on the phone as iOS (`appAppearanceMode`, default light), applied at once app-wide (gates, app lock, privacy cover); every colour token has iOS's dark value; PDFs and `.xlsx` stay light. Known issue #21 fixed; differences in #83 (Q136: one choice per phone vs iOS's per-person copy) | 2 | |
| A21 | Sign-in & password (change password) | ✅ (23 Dec, coordinator: every difference fixed or a known issue, #441) wave 3 slice 1: current / new / confirm fields, sticky Save, the rulebook's `passwordPolicyError` (with the account email) then "The new passwords do not match.", Firebase `reauthenticate` + `updatePassword`, green "Password changed successfully" and close after 2 s, online only (`account.password`, `OFFLINE_ONLINE_ONLY_MESSAGE`); an expired session signs out with the iOS message. Follow-ups: each field's grey eye shows / hides what was typed (iOS `CustomSecureField`), and the "Unsaved changes" alert on Back are built. Bar title (branch `account-settings-titles`): iOS's inline "Sign-in & password" on the navy bar (fixed 17, as UIKit's). Small differences: known issue #441. | 3 | |
| A22 | Delete my account | ✅ (Play requires it): Settings › Delete my account and the gates (A4, A5). iOS layout: navy "Delete your account?", the three numbered consequences, "Type DELETE", "Current password" (grey eye), red "Delete my account" / "Deleting…". Before anything is typed the rulebook's `accountDeletionPath` for the open organisation (roster and organisation document from the server): `handover_required` shows `ACCOUNT_HANDOVER_REQUIRED_MESSAGE` in red and no Delete button, and (branch `yes-accounts`, as the website; the iPhone shows the sentence only) "Change Super Admin" with Edit user's list, question and transfer (`canChangeSuperAdmin`, `superAdminSuccessors`, `superAdminTransferWrites`); the Delete button comes only once `accountDeletionPath`, asked again about the server's own documents, no longer says hand over, and a lost answer has "Check again" first; `delete_with_company` shows `ACCOUNT_DELETE_WITH_COMPANY_MESSAGE` and "Type the company name: X". A press checks each name with `organizationDeleteConfirmationError`, the word against `ORGANIZATION_DELETE_CONFIRMATION`, the password with Firebase `reauthenticate`, then calls web `POST https://projectplanner.us/api/account/delete` (ID token; `{ confirmation, password, companyNames? }`) as iOS does; the answer is read by the rulebook's `accountDeletionOutcome` (§36, P48; branch `account-deletion-outcome-words`): `handoverRequired` / `companyNamesRequired` reshape the page and an `error` shows the rule's sentence; Android's own sentences are the `ACCOUNT_DELETION_*_MESSAGE` constants. After `{ ok: true }`: the queue is cleared and the person signed out. One press at a time for the whole app (`AccountDeletionRunner`): leaving the page while "Deleting…" shows neither sends it again nor cancels it or the sign-out; one 20-second limit as iOS. Online only (`account.delete`, unknown to the offline table, so `onlineOnly`). From a gate the page has "Close" in the bar in place of the back chevron (iOS's sheet, branch `terms-gate-switch-org`; known issue #62 (7) fixed). Gates ask nothing first (no roster there); the server decides. No rulebook answer: "Couldn't load the rules — try again", nothing sent. After an answer the rule marks `ambiguous`, a timeout or a lost connection the app asks Firebase whether the login is gone, and if so clears up and signs out as for a deletion (iOS `promoteIfAuthIsGone`; branch `rows-home-account`). Differences left: known issue #62. Owner Q25: go-ahead to run it against the live service with a throwaway test account only. Bar title (branch `account-settings-titles`): iOS's inline "Delete your account?" on the navy bar (fixed 17, as UIKit's). | 3 | P77 |
| A23 | Help (topics, FAQ), Privacy & terms | ✅ (23 Dec, branch `help-topic-sheet`) visual check (wave 2): `SettingsHubChrome` cards, brand-gradient topic tiles, topic card with steps and tips, FAQ chevrons, every text checked word for word; Privacy & terms links, disclaimer and document cards as iOS. Now as iOS `HelpView`: "Help & support" inline on the navy bar (fixed 17, as UIKit's), the 36-point glass back circle when Help is the More-menu tab (`HelpView(showsTabBackButton: true)`; plain chevron when pushed from Settings), and a topic opens as a full-height sheet over Help (`.sheet(item: $selectedCategory)` → `CategoryHelpView`) with its own navy bar, the topic's inline title and a white semibold "Done" (`categoryHelp.done`); a swipe down or Back closes it too, and the open topic survives a rotation. The topic page route is gone. Privacy & terms' body sits on iOS's `ppContentSheet()`. No rulebook function (app help text and the web legal pack, as iOS). Left: the Privacy & terms bar (known issue #440) | 2 | |
| A24 | File report sheet, in-app document viewer, attachment viewer | ✅ compared with the iPhone line by line; not tried on a real phone. **A file whose saved link has lost its access key opens in the document viewer** (a task's attachment, a completion proof and a site audit's photo still fail, as in the iPhone's own attachment viewer, known issue #64 (1); branch `files-catalogue`, rulebook 1.172.0 `storedFileTarget`; it showed "Server returned status 403."): such a link, a `gs://` address and a bare path are read through a fresh link, any other link as `safeExternalUrl` allows. **"Report a problem with this file" is not offered on variation evidence you uploaded yourself, nor on your own certificate** (`fileReportAllowed`), whichever page shows it: your own certificate opened through Edit user has it on the iPhone, and not on the website or Android. **One difference left for a user**: a Word or Excel file opens in the phone's own app, the iPhone shows it inside the app (known issue #64 (5)). In detail (branch `open-any-file`): **a task attachment of any other kind** (Word, Excel, text, a locked PDF) **opens in the phone's own app for it**, where iOS shows it in Quick Look, and when no app can open it the page says so and offers Share (known issue #64 (5)); and a document that cannot be shown keeps Share, as iOS's document viewer, which itself shows PDFs and pictures only. The same branch makes every Share and Take photo in the app work: the four file providers named no folders in the manifest, so each would have closed the app (`FileProvidersTest`). Built: wave 4 slice 1, read-only part (branch `wave4-viewers`): the document viewer (iOS `InAppRemoteDocumentViewer`: PDF pages with `PdfRenderer`, images, Share, "Loading {noun}…", "Couldn’t open {noun}" with the reason) opens H&S RAMS and other documents, variation evidence and a person's certificates; the attachment viewer (iOS `TaskAttachmentViewerSheet`: "Opening…", "This file can't be opened…", Try again) opens task attachments. Which files open comes strictly from the rulebook (`StoredFileFetcher`): `storedFileTarget` for a document, `safeExternalUrl` for an attachment; Share's type: an image's from `detectUploadContentType`; any other file's from its name's ending, then the file server, then `detectUploadContentType` (which reads only "zip" in a Word file). Temporary files in the cache, deleted on close (one that was shared or opened in another app after an hour); the open viewer survives a rotation. **Report this file** (branch `wave4-file-report`, owner Q13): a long press on a task attachment, variation evidence tile, H&S document's View button, toolbox talk's Preview button, deadline's file, task's completion proof, site audit item photo or, since branch `close-quals-deadlines`, someone else's certificate in Edit user's Qualifications (`qualification_certificate`, not on your own, as iOS) shows the rulebook's `fileReportLinkLabel` (only where `fileReportAllowed` and `fileReportStoragePath` answer) and opens the sheet (`fileReportReasons` / `fileReportReasonCopy`, details capped at `fileReportDetailsMax`, `fileReportSentCopy`, closes after 1.5 s). Send: `offlineAvailability("files.report")` gate, then one create at `fileReportCollectionPath` with exactly `fileReportWriteFields` plus server-time `createdAt`, no write metadata (the rules refuse it). **A site audit photo opens in the app's own viewer** (branch `files-and-logo`; it opened the web browser): "Close", "Opening…", its failure with Try again, and iOS's "…" with "Report a problem with this file", which stays there whatever the file does; and a task's photos are called "Image 1", "Image 2", as on the iPhone. Screen tests pass here; not tried on a real phone. Two fingers zoom a PDF or a photo up to 5 times (branch `rows-home-account`; iOS `PDFView`, Quick Look). Differences: known issues #64 and #66 | 4 | P71 |
| A25 | Data health panel | ✅ the check itself is tested against the Firebase emulator (`DataParityEmulatorTest`: counts match, "Check now" with no list open, a planted gap found on the second look and healed by the reload, a gap that stays) and the panel by `SettingsTitlesTest.dataHealthsCheckStaysUsable`; the silent data check (`DataParityMonitor`: server `count()` of each listener's own query, two looks, reload and re-check, log on this phone) on open, foreground, timer and "Check now"; the panel shows `dataParitySummary` of the last check (organisation zone) with "Check now" / "Checking…". Each check holds the session's lists until they have a server answer. An empty check says so in the rulebook's words (P117, 1.157.0); the icon is in the text colour as iOS. Differences from iOS: known issue #74. Bar (branch `account-settings-titles`): the system bar with "Data health", as iOS `DataHealthView` has no navy. | 6 | |
| A26 | Daily Overview (+ Historic, edit sheets, Book labour entry) | ✅ **"Move to another job" in Edit booking (branches `yes-bookings`, owner, and `ios-bookings`, now in the iPhone's words):** a labour or manager schedule booking moves to another job, after its clash check (known issues #1496, #1792). The day shown and Date Overview move on at midnight (known issue #1793), and a firm's booking that is not saved keeps its editor open (known issue #1791). **The page as the iPhone's (branch `rows-schedule`):** the centred title, Today and "View by date", the four figures with the weekend-window hint ("07:30–13:00 counts as a full day", in the model before but never shown) and the overtime sum or its clock hours, Team utilisation with the striped unbooked part, Unbooked labour, Half-day unbooked, Annual leave (only when somebody is off, from the day's own `leaveRows`), Other as one card with each person counted once, Site survey and By project, every row with its initials, its Type chip (`cell.tone` in `JOB_SCHEDULE_LEGEND`'s words) and amber when it is overtime, and the "No bookings" card. The words come from `dailyOverviewDay`, `LEAVE_COVER_WARNING_TITLE`, `JOB_SCHEDULE_LEGEND` and `nameInitials` in one trip (`overviewDayWords`). Before that: wave 3 slice 3C1: By project labour rows and Site survey manager rows open Edit booking (chevron) when `canScheduleOperatives` and `canWriteBooking` allow; Other rows stay read only; the outcome is a sound and haptic only, as iOS (`DailyOverviewView.swift:1290–1293`), except "Couldn't load the rules — try again", and a refused labour delete from the editor shows the "Booking not deleted" alert (applied by Claude under the owner's 14 Dec general rule, Android works as the iPhone; branch `match-ios-owner-14dec`). Slice 3C2: subcontractor rows (`sub-{id}`) open the subcontractor editor (see A33). Slice 3C1b: Save asks "Check these days" first when the booking's slot or times change and `bookingLeaveConflicts` finds the person's leave (see A32). Slice 3 follow-ups: a delete on a day of the person's signed timesheet ends in iOS's "Booking deleted" alert with `bookingDeleteSignedTimesheetWarning` (known issue #57 fixed, see A32); outcomes through the shared `BookingEditNotice` (as My Schedule); By project labour and manager rows and the manager rows of Other and Site survey show "Pending sync" (`OFFLINE_PENDING_SYNC_LABEL`) while the queue, or Firestore after its wait, still holds a change of the booking (iOS `PendingSyncIndicator`; known issue #61). Day pickers (branch `feature-day-pickers`, known issue #86): "TODAY · TAP TO CHANGE" and the "View by date" pill open Date Overview (iOS `HistoricDailyOverviewView`): "Select date" with a calendar from `addCalendarDayKeys(today, ∓365)` around `dayKeyInOrganizationZone`'s today (iOS ±1 calendar year), the picked day read in UTC only then `pageDayKey`, shown underneath with its rows (edit as on the day screen), Done or Back closes it; each By project card of a loaded job ends in "Open project →" / "Open small works →" (iOS `liveProjectRevampCard`, `openCataloguePage`): Daily Overview closes and the job page opens on the Projects or Small works tab. The Unbooked labour and Half-day unbooked cards show "Book labour" (S7, see A28) when `canScheduleOperatives` allows. Differences: known issues #52, #61, #86, #677 | 3 | P16, P18 |
| A27 | My Schedule (manager view, custom hours, Book yourself in, operative week, clash markers, calendar export) | ✅ **Nothing left to build; with the owner:** the words when none of your own jobs match what you typed in Book yourself in: Android's are the iPhone's (#270 (4)). Not tried on a real phone yet. **The search on "Book yourself in" (branch `book-yourself-search`, rulebook 1.178.0, P774)**, the last thing to build: one box over the page (`SELF_BOOKING_SEARCH_PLACEHOLDER`) keeps the company's places, the viewer's own jobs and the counts whose title holds what is typed (`selfBookingPlaceSearch`, iOS `ManagerSelfBookingLocationPickerSheet`'s filters); the three headings stay, "No projects or small works assigned to you." is the rulebook's (`ownJobsMessage`), and Projects and Small works open on the jobs their count said, with the same words in the list's own box. What is typed is kept coming back from a list. No answer says "Couldn't load the rules — try again". **Read line by line against the Swift again (branch `ready-schedule-company`)**: the manager day's leave row opens Annual leave, a long place on a booking is shown whole, the day in the header has the iPhone's size and lettering, an empty day has the grey calendar, a company's own place says "Custom location" and Book yourself in's job lists name the client; the small differences in looks are fixed (branch `settings-close`, #940). **A booking not sent yet (branch `waiting-bookings`, rulebook 1.170.0):** booking yourself in again asks about it (`offlinePendingBookingOverlay`). The week itself stays as last synced, as RULEBOOK §2 says (Q138 answered): a booking changed, replaced or deleted offline keeps its synced details with the waiting change named under it, a new one is only under Not synced (known issue #53); the iPhone redraws them. **One hours page (branch `book-yourself-in`):** "Book yourself in" has the place, "Standard day set", the 6:00–18:00 bar, FULL DAY / AM / PM, Start time / End time, "How the hours add up", the overtime rate and Save booking on one page (iOS `ManagerSelfBookingEntryView`); a slot is chosen, then saved. **The week's figures and "Total hours" (branch `rows-schedule`):** the manager header's Booking(s) / Total hrs / Days booked this week and the own week's Days booked / Booking(s) / Day(s) on leave (iOS `managerNavyHeader`, `operativeNavyHeader`), and the "Total hours" card (iOS `MyScheduleTodaysHoursCard`) with the day's own hours, the paid day, the total, "incl. 2h OT × 1.5 = 3h", the 6:00–18:00 bar and the unpaid break, all from `scheduleDayHours` (`personDayHours`, `customHoursPrefillForDays`, `weekdayPaidHours`, `unpaidBreakAppliesOnDay`, `payrollBreakOnDay`, `dayOvertimeIncludedText`) and each booking's `payrollHoursResult`. **A day of several bookings with overtime (branch `schedule-overtime`, rulebook 1.172.0, P688)** has the line too, the iPhone's words for the whole day: "incl. 4h OT × 1.5 = 6h", and "incl. 4h OT" when the rates differ; on a day of leave the bar is the leave (`normalizeHolidayTimeSlot`). **Built before:** manager day view with week strip, operative week view, booking rows (`payrollHoursResult`, `bookingHoursLabel`, `slotInterval`), leave (`leaveDayKind`, with the region's bank holidays as non-working days since branch `fix-my-schedule-bank-holidays`, known issue #23; when they could not be loaded the page says nothing of it, as the website and iOS, Q149), clash markers (`myScheduleClashMarkers`). Wave 3 slice 3C3: in the manager view, "Bookings" and "Project / small works" rows the rulebook lets this person edit (`canWriteBooking`) open Edit booking from the title or "Edit" (no slot chips, no PAYE note; labour with the overtime rate and the place as subtitle, manager schedule bookings with no rate and `timesheetChangeDayLabel` · place), and rows `bookingRemoveAction` lets them delete show the trash, which deletes at once with no question, as iOS (`MyScheduleView.swift:333–343`, :1926–1931; owner decision 14 Dec, match iOS); the editor's Delete still asks first, as iOS's (`BookingHoursEditSheet.swift:985–1021`); operative-mode rows stay read only. Slice 3C1b: an edit that changes the times asks "Check these days" first when it clashes with the person's leave (see A32). Slice 3 follow-ups: a row delete on a day of a signed timesheet ends in the "Booking deleted" alert with `bookingDeleteSignedTimesheetWarning` (known issue #57 fixed); rows in both views show "Pending sync" (`OFFLINE_PENDING_SYNC_LABEL`) while the queue holds a change of the booking (iOS `MyScheduleBookingStripeRow`'s `PendingSyncIndicator(entityId:)`; known issue #61). Day picker (branch `feature-day-pickers`): in the manager view the "Tap to pick a day" caption opens "Choose a day" (iOS `showingDayPicker`, `onDayPicked`), which closes as soon as a day is picked; the day is read in UTC only, then `pageDayKey` (`addCalendarDayKeys(key, 0)`), and its week goes into the booking download (`bookingLoadStart`, iOS `noteScheduleNeedsDate`). Book yourself in (branch `sched-book-yourself-in`): the manager view's dashed "+ Add booking" and its footnote (iOS `dashedAddBookingButton`) open "Book yourself in" on the day shown (iOS `ManagerSelfBookingLocationPickerSheet`): Company locations (`enabledScheduleLocations`, only when `canBookOtherLocationsFor(viewer, [me])` allows), My projects and small works (`bookableJobs` for a manager site booking, mine by `isJobManager`), Jobs (Projects / Small works "2 active", the lists behind searchable with `worksListSearch`), then the hours page: FULL DAY / AM / PM (`allowedTimeSlotsOnDay`, their times `slotInterval`) or custom hours once a time is changed (`customHoursBookingFields`, `overtimeRateCreateControl`, `bookingHoursBreakdownDays`); saved as the viewer's manager schedule booking through Book labour's save (`bookingSavePlan`: orange clash rows with Replace and purple leave rows in "Check these days", `managerSiteBookingCreateDocument` + `writeMetadataFields`, the offline outbox). Book more than one day (branch `sched-multi-day-self-booking`): the header's "Book more than one day" / "Booking N days" pill and "Clear" (iOS `managerNavyHeader`); a strip tile tapped while it is on is picked or unpicked (glow outline), and a day that would mix weekdays and weekend days is refused with iOS's "Choose days" alert and `WEEKEND_WEEKDAY_MIX_MESSAGE` (`bookingDaysMixWeekdayAndWeekend`); "+ Add booking" then books every picked day (one request per day in `bookingSavePlan`, each day priced under its own `dailyOverviewSettings`; `weekendBookingNotes`, `customHoursPrefillForDays` and the hours page over all the days). Another booking this day (branch `schedule-second-booking`, rulebook 1.137.0, P370): a one-day Book yourself in on a day that already holds one of the viewer's manager schedule bookings asks first, before "Check these days" (iOS `runBookingFlow`, `secondBookingDialog`): `secondBookingPrompt` decides and words it ("You already have: … Add: PM?", `secondBookingTimeLabel`, `secondBookingPlaceLabel`; no question when the save plan already shows an orange row or an exact repeat, and labour bookings never count), with `SECOND_BOOKING_ADD_LABEL` / `SECOND_BOOKING_CANCEL_LABEL`; no answer says "Couldn't load the rules — try again" and saves nothing. Calendar (branch `schedule-calendar-export`, rulebook 1.153.0, P430; owner chose sharing an `.ics`, P431): "Add this week to Calendar" (`SCHEDULE_CALENDAR_COPY.button`) is the last thing on the manager view and stays under the scrolling days of the operative week, as iOS (:1961, :3013). It shares the shown Monday–Sunday week as `my-schedule-2026-12-21.ics` through the Android share sheet, with no calendar permission: `scheduleCalendarEvents` (which bookings, their hours, days and titles in the organisation's zone), `scheduleCalendarName`, `scheduleCalendarIcs`, `scheduleCalendarFileName`. Until the server has answered for the whole week (`bookingsCover`, and both booking lists' `serverAnswered`) the button is greyed and says "Loading bookings…", as Warnings waits: not while offline, and for 10 seconds at most. When some bookings may then still be missing (offline before the server had answered, a failed read, no answer in time), the app says so before anything is shared, with "Cancel" and "Share", and never calls the week empty. An empty week says "No bookings this week to add." and shares nothing; a booking the rule leaves out is named; no answer says "Couldn't load the rules — try again". For the owner's phone: which calendar apps the share sheet offers (known issue #610). Differences: known issues #270, #330, #331, #678, #940 | 3 | — |
| A28 | Book labour flow | ✅ **Somebody booked without a signal is off the list at once (branch `waiting-bookings`, rulebook 1.170.0, P689):** the list and the check before a save go by the server's bookings with this phone's waiting changes over them (`offlinePendingBookingOverlay`; iOS `BookingStore.overlayingPendingOutbox`), a manager's own bookings too (known issue #846). **Read again line by line against the iPhone (branch `rows-schedule`):** times go in quarter hours, at least 15 minutes, and 24:00 is offered only when it is already the finish; Warnings' "Book labour for this day" and "Book the PM" open the page with those people first (`focusedUserIds`, as iOS). **Built before:** S7 (branch `book-labour-s7`), on rulebook 1.146.0 since branch `book-labour-146` (P214–P216): opened from Daily Overview's "Book labour" capsules, shown when `canScheduleOperatives` allows (iOS `canOpenJobScheduling`, web the same). The list is `bookLabourCandidates`: fully unbooked and "Half-day unbooked" people, all bookable, in the rulebook's order. Each row shows its `personRoleChips` and the trade, and a half-day row's line is the rulebook's `leaveCover.line`. A viewer whose warning scope cannot list unbooked labour (`warningScopeFor` + `warningScopeListsUnbookedLabour`) would get "You can't see unbooked labour for the whole company", as web `bookLabourListPhase`; in rulebook 1.146.0–1.148.0 nobody who may open Book labour has such a scope (known issue #502). Then people (single or multi-select, `multiPersonBookingBlocks`) and Book to Other / Projects / Small works. Several people, or anyone not booked as labour, get Select slot or Custom (the S5 Hours sheet). One operative booked onto a job gets the clock page (iOS `pickSlotOperativeView`, `bookLabourOperativeDraft`): job, quick options, Start / End wheels, "No break on this booking", Existing / New / Total booked, "How the hours add up" (`bookingHoursBreakdownDays`), the shortfall, the "Unpaid break" confirm (`customHoursBreakWarning`), Save booking and Advanced editor. The hours set are kept per person and job while Book labour is open (iOS keeps them per job), and Save asks the rulebook again on the hours last set. The people picked stay on their page when their booking reaches the phone's own list. A "Half-day unbooked" operative opens straight on custom hours for their gap. Saves go through S4 (`bookingSavePlan`, `bookingCreateDocument` / `managerSiteBookingCreateDocument`). A confirmed save closes with no "Booking Confirmed" message, as iOS. Differences: known issues #144, #500–#504; a real phone check is the owner's. Replacing a booking that is itself the new one of a waiting Replace, or one being sent at that moment, says why and what to do, as the iPhone does (branch `offline-replace-words`, rulebook 1.175.0, P60) | 3 | P584 |
| A29 | Job scheduling page (week grid, cells, quick add, edit booking) | ✅ **A change made without a signal shows on the grid and the day list at once (branch `waiting-bookings`, rulebook 1.170.0, P152 / P689; `offlinePendingBookingOverlay`, iOS `BookingStore.overlayingPendingOutbox`):** a new booking stands on its day, a changed one in its new hours, a deleted or replaced one is gone, and Quick add asks before the same person is booked twice. A row still says "Pending sync" until it is sent, now without "Changes to: …" under it, as the row already is the changed booking. **The top of the page as the iPhone's (branch `rows-schedule`)** (`schedulingNavyHeader`, `schedulingGridHeader`, `schedulingSectionLabel`): the client and place with the job's type (`jobTypeDisplay`, `formatPostcodeForDisplay`), the job number over the site's name, "Week of 7 Dec 2026", the week's people and firms, each day's count, today filled, the weekend greyed, each section's count, and each person's initials and role pill (Admin, Mgr, Op, Sub; `rosterListKind`, new wrapper, iOS `AppUser.rosterListKind`). "Edit group" is not missing: the iPhone has no way to it today (known issue #92 (1)). Built before: week grid for people and subcontractors, Edit booking from a tile, the day list, Schedule subcontractor on a firm's empty tile (S8) and Quick Add on a person's empty tile (S6). A person's leave day with no booking opens Schedule booking when `canWriteBooking` allows a new labour booking on the job, as "Book people" (branch `sched-grid-leave-day`; iOS `openSchedulingBooking` → `ScheduleGridTapGate.scheduleDay(subcontractor: false)`; without a rulebook answer it stays shut for everyone, admins included, RULEBOOK §37 P198, where iOS lets an admin in). The grid (`scheduleDayCell`, `subcontractorScheduleCell`, `jobScheduleLeaveMarks`), opened from the job page's Scheduling tile (`canScheduleOperatives`). Slice 3C2: a tile whose booking `canWriteBooking` allows opens Edit booking (labour: rate and inline START/FINISH wheels; manager schedule: times and break, no rate; a firm's booking: the subcontractor editor); several bookings open the chooser; saves end in the "Booking saved" / "Booking saved — Pending sync" / "Booking not saved" alerts; slice 3C1b: a labour or manager schedule edit that changes the times asks "Check these days" first when it clashes with the person's leave (see A32). Slice 3 follow-ups: a delete on a day of a signed timesheet ends in the "Booking deleted" alert with `bookingDeleteSignedTimesheetWarning` (known issue #57 fixed). Tiles carry no "Pending sync" mark (iOS neither: its mark is on the day list's rows; known issue #61). Day list (branch `feature-job-grid-group-bookings`, owner question Q139, raised in chat by the lead session (group bookings display in the job grid, recommended yes; not in the repo docs before this branch), built on its recommended answer; iOS `ProjectDetailView` `schedulingDayCard` :2224–2288): under the grid, one card per day of the week ("Tue · 8 Dec · Today", today open, a tap opens or closes a day), each booking a row in iOS's order of sections (manager schedule, labour, subcontractors), the rulebook's "Pending sync" mark on labour and manager rows (`OFFLINE_PENDING_SYNC_LABEL`, iOS `PendingSyncIndicator`), and a tap opening Edit booking when `canWriteBooking` allows. **The day list from the rulebook (branch `job-day-list-149`, rulebook 1.149.0, P157):** each day's title, "3 booked" / "No bookings", overtime ("+2.5h OT (x1.5)"), the order of its rows, their times and hours and the "Group booking · 3 people" header are `jobScheduleDayList`'s; the names, the firm's people and the taps are the grid's. A booking opened from inside a group leaves the group only when its edit is saved, in the same write (`bookingLeaveGroupWriteFields`; owner, 23 Dec). Differences: known issue #92. iOS's day list has no caller in `ProjectDetailView` at iOS `6362bd1` (Q147). Slice S6 (rulebook 1.128.0): an empty tile of a person's row opens Quick Add when `scheduleQuickAddTarget` books the person in a collection `canWriteBooking` lets the viewer write on the job, and saves through the Schedule booking wizard's `bookingSavePlan` save (known issue #199). "Book people" stays off when `canWriteBooking` has no answer, for everyone (RULEBOOK §37 P198; `GridEditRouting.mayBookPeople`). Replacing a booking that is itself the new one of a waiting Replace, or one being sent at that moment, says why and what to do, as the iPhone does (branch `offline-replace-words`, rulebook 1.175.0, P60). | 3 | — |
| A30 | Schedule booking (dates, hours, operatives, confirm), Select people | ✅ **Somebody booked without a signal is asked about before they are booked again (branch `waiting-bookings`, rulebook 1.170.0, P689):** the people, "On this job" and the check before a save go by the server's bookings with this phone's waiting changes over them (`offlinePendingBookingOverlay`; iOS `BookingStore.overlayingPendingOutbox`). **What was missing (branch `rows-schedule`):** the trade picker on Select people (`STAFF_TRADE_TYPES`), the "Done" folds of Dates and Hours with Edit, the days of the months before and after faded and pickable with the band joining days, the first day drawn from 00 to 24, the overtime in the green line, and "How the hours add up" for a weekend (`isWeekendDayKeys`, `bookingHoursBreakdownDays`). Known issues #139, #143. Before: slice S5 (PR #208): the job Scheduling page's Book people card opens Schedule booking (iOS `ScheduleOperativeView`) and Select people (iOS `SelectOperativesView`); saves through S4's `BookingSaver`. Custom hours and per-person hours since `wizard-custom-hours` (#220). People list, hours totals, Full day's window, clash label and save outcome are the rulebook's since 1.125.0 (`schedulablePeople`, `scheduleBookingHoursTotals`, `canBookStandardDayWindow`, `bookingClashRowText`, `bookingSaveOutcome`; branch `booking-stopgaps-1.125.0`, known issue #157). Since `booking-notices-1.125.0` (#235): a save's "You've Been Booked" rows are `bookingCreatedNotices` (P191 / P192: one per person whichever ids were booked, iOS still one per booked id) and each row is `notificationCreateDocument` (P190: a row whose stored copy cannot be read is still written). Since `booking-hours-p210-p212` (rulebook 1.127.0): each person's hours line is `bookingPersonHoursText` ("Operative · FULL DAY · 07:30–16:00"), the green line adds `bookingOnSiteHours` ("9h on site") and the Hours sheet's wheels open off-quarter times with `bookingWheelTimes` (known issues #143, #206). Since `booking-faults`: each person is booked where `scheduleQuickAddTarget` says, as Quick add and Book labour do: an operative in `bookings`, a manager or admin in `managerSiteBookings` with the job's `locationType` (before, every one was saved as an operative's booking; known issue #709). "On this job" counts a manager's bookings too. Replacing a booking that is itself the new one of a waiting Replace, or one being sent at that moment, says why and what to do, as the iPhone does (branch `offline-replace-words`, rulebook 1.175.0, P60). | 3 | P186, P187 |
| A31 | Check these days (clash / leave gate), multi-person blocks, booking confirmation | ✅ slice 3C1b: "Check these days" with leave rows only, for Edit booking's Save (`BookingLeaveGate`, `BookingLeaveGateSheet.kt`; known issue #56 fixed, differences #60); the booked person is `leaveCheckPersonForBooking` since 1.133.0 (P76, branch `booking-leave-check-person`; iOS `BookingLeaveConflictInputs.person` with `CanonicalBusinessEngine.leaveCheckPersonForBooking`). Status checked 20 Dec 2026 (branch `sched-a31-status`): the rest is built since S4–S8 on the shared sheets (`BookingSaveSheets.kt`; iOS `BookingConflictRowsView`, `MultiPersonBookingBlocksView`, `BookingConfirmationView`): orange double-booking rows with ✓ / ✕ / Replace (`bookingSavePlan`, `bookingClashRowText`, `replaceOffered` from `bookingSavePlan` / `bookingReplaceWrites`, `BOOKING_REPLACE_LABEL` / `_HELP` / `_CHOSEN_TEXT`, `BOOKING_ALREADY_BOOKED_LABEL`) and purple leave rows in Schedule booking and Select people (inline, as iOS Select Operatives), Quick Add (inline) and Book labour ("Check these days" sheet); the "remove them" blocks (`multiPersonBookingBlocks`, `MULTI_PERSON_ALREADY_BOOKED_REMOVE_LABEL`) in Schedule booking, Select people and Book labour; the "Booking Confirmed" sheet after a Schedule booking save (`bookingSaveOutcome`; Book labour closes with no message, as iOS); P51 has shipped (1.123.0). Edit booking keeps leave rows only, as iOS's editor (web's edit also lists orange rows, RULEBOOK §5). **Read again line by line against `BookingConflictRowsView`, `MultiPersonBookingBlocksView` and `BookingConfirmationView` (branch `shell-lists-booking-parity`):** Edit booking's question is now the same drawing as every other "Check these days" (one `CheckDaysContent`, as iOS's one `BookingConflictSheet`: the canvas page, half height first, words never split); the dot, the name and the buttons start at the top of a row; Book labour's list plays the warning haptic once a save (iOS `runChoices` / `skipsWarningHaptic`); Remove is a pale red button with no outline; the confirmation has no grabber. Left, by the rulebook or AGENTS.md rule 3, not missing pieces: known issue #60 (1). The wizard's own gaps are A30 (#139) and Book labour's are A28 (#144) | 3 | — |
| A32 | Booking hours editor (overtime rate, unpaid break, delete) | ✅ **Compared with `BookingHoursEditSheet.swift` label by label, twice (branch `rows-schedule`):** the three TalkBack hints were missing and are in ("Opens the start time picker", "Opens the end time picker", "Shows every overtime rate for this booking"); "Revised amount (this booking)" belongs to the timesheet page, no booking screen passes it; what differs is the rulebook's words and answers, known issues #61, #490, #493, #494. History: wave 3 slice 3A: the rulebook wrappers only, no screen yet (`BookingEditRules.kt`: `canWriteBooking`, `canDeleteBooking`, `bookingRemoveAction`, `bookingUpdateWriteFields`, `managerSiteBookingUpdateWriteFields`, `subcontractorBookingWriteFields`, the hours-shown texts and tiles, the overtime-rate control and writes, `bookingDeleteSignedTimesheetWarning`, `bookingHoursChangedRecipients`, `overtimeLineReopened`, `overtimeReopenedRecipients`, `overtimeReopenedMessage`). Slice 3B: the data layer, no screen (`BookingEditor`: permission, edit through the builders and the rate (`overtimeMultiplierValidationError` first), delete with its tombstone online and queued offline, the signed-timesheet warning as data). The overtime reopen notice came with `booking-rules-144` (below). Slice 3C1: the Edit booking screen for labour and manager site bookings from Daily Overview (`BookingHoursEditor`, `BookingEditorController`): slot chips, quarter-hour START / END with the live guards, Unpaid break (on = deducted), overtime rate chips and More rates, HOW THE HOURS ADD UP, the unpaid-break warning, delete with its confirm; only the changed fields go to `BookingEditor`. New wrappers: `isWeekendDayKey`, `allowedTimeSlotsOnDay`, `namedSlotKind`, `halfDayWindows`, `customHoursPrefillForDays`, `weekendBookingNotes`, `customHoursBreakWarning`, `timesheetChangeDayLabel`. The chips were `allowedTimeSlotsOnDay`'s slots plus Custom until `booking-rules-144` (below; known issue #58, P74). Slice 3C3: the same editor from My Schedule's manager view (A27), with `BookingEditOptions(showsSlotChips = false, showsRate = labour)`. Slice 3C2: the job grid's tiles and the subcontractor editor (A29, A33) through `BookingEditOptions` (one options set for every caller). Slice 3C1b: the leave clash gate (known issue #56 fixed): Save of a labour or manager schedule booking whose slot or times change asks `bookingLeaveConflicts` (`BookingLeaveRules.kt` with `resolveBookingPerson`, `bookingIdsForPerson`, `BOOKING_CONFLICTS_HEADING`; `BookingLeaveCheck` in core:data) and, on a clash, shows iOS's "Check these days" (✕ drop / ✓ confirm, Cancel / Book; a dropped day saves nothing); no rulebook answer saves nothing (iOS saves unchecked; differences in known issue #60). Slice 3 follow-ups (known issue #57 fixed): after a labour or manager schedule delete that went ahead (done, queued or dropped from the queue) on Daily Overview, My Schedule or the job grid, the booked person's timesheets (`SignedTimesheetSheets` in core:data: the person through the booking's reader, `resolveBookingPerson` and `personIdSet`; their `settings` sheets by `userId` and by the `TIMESHEET_DOCUMENT_PREFIX` id range, `timesheetDocumentSubjectId`, `parsePayrunSnapshotSheet`) go to `bookingDeleteSignedTimesheetWarning` (`BookingEditor.deleteWarning`), and a warning is iOS's "Booking deleted" alert (`BookingDeleteWarning`); new wrappers `parsePayrunSnapshotSheet`, `timesheetDocumentPrefix`. Differences: known issue #61. **The PAYE note (branch `job-day-list-149`, rulebook 1.149.0, P73):** a labour booking opened from Daily Overview or the job page shows `BOOKING_PERSON_PAYE_NOTE` when `bookingPersonIsPayeOnDay` is true and `canViewPersonPay` lets this viewer see the person's pay (iOS `LabourBookingEditOptions.isPaye`, in Swift, asks nobody); while pay is private the person's pay profile is read first. My Schedule shows none, as iOS. Differences: known issue #494. Since `booking-hours-p210-p212` (rulebook 1.127.0): the "Nh on site" line is `bookingOnSiteHours` (Kotlin sum gone, known issue #114 fixed) and the wheels open stored times off the quarter hour with `bookingWheelTimes`, saving the stored time when a wheel is not touched (known issue #206). **Booking cancelled (branch `booking-cancelled-notices`, rulebook 1.138.0 / 1.138.1):** once the server confirms the delete of a labour or manager schedule booking it still held (Daily Overview, My Schedule and the job grid through `BookingEditor`; a Replace; a queued delete or Replace when its replay is applied; an overtime Return's deletes, with the requester and those it told as `alreadyNotifiedUserIds`), the booker and the job's managers get the rows `bookingCancelledNotices` gives, written through `notificationCreateDocument` (created once at the rulebook's id) with `actorUserId`; every users document, the Operatives and managers lists and the job (read once when not loaded) are passed; a refused or already-gone delete tells nobody. New bookings store `bookedByUserId` (the create builders' 1.138.0 input). Known issue #480. **Slot chips (branch `booking-rules-144`, rulebook 1.144.0, P74, known issue #58 fixed):** the chips, their words, the one selected and the times to open on are `editSlotChoices` (the day's slots plus the one the booking stores: a stored AM or PM keeps its chip on a weekday, a stored Full day on a weekend), and a labour or manager schedule save stores `editSlotSave`'s slot, times and break; `BookingEditRouting.next` still leaves out what the person did not change. My Schedule keeps no chip row, as iOS. A firm's booking is its times only, as iOS. Differences from iOS and web: known issue #490 (P570). **Overtime reopen notice (branch `booking-rules-144`, rulebook 1.146.0, P72, known issue #55 (1) fixed):** once the server confirms an edit, a delete or a Replace of a labour or manager schedule booking (one Firestore held past its wait is told when the server confirms it; a queued one when its replay is applied; a refused one never), `OvertimeReopenNotifier` asks `overtimeReopenedNotifications` with the booking before and after, the organisation, the people and the person's overtime reviews and requests (null when this viewer may not read them) and writes its rows through `notificationCreateDocument`, once per change. iOS: `notifyOvertimeLineReopened`. Differences: known issue #493. | 3 | P76, P550, P570 |
| A33 | Schedule subcontractor, subcontractor booking edit | ✅ **Start and finish times for a firm's Custom day** (P220, owner decision 20 Dec: as the website; branch `rows-schedule`): Book labour's own Start and End tiles and quarter-hour wheel on each Custom day, opened on that day's hours (`customHoursPrefillForDays`), Confirm greyed with the rulebook's words when they cannot be booked (`customHoursTimesError`), saved as `customHoursBookingFields` gives them; the week grid, the day's list, Daily Overview and Edit booking show them. The iPhone still saves none (an iOS session builds it; known issue #147 (1)). **The firm list** (search, trade chips, order) is the rulebook's since 1.156.0: `subcontractorFirmList` and `subcontractorTrades` (P219 done). **Compared with `ScheduleSubcontractorView.swift` and the subcontractor editor label by label, twice (branch `rows-schedule`):** the firm picked now has the iPhone's filled ring, not a tick; the iPhone's "Booking Summary" block is drawn by no screen; the days of the months before and after now show faded and can be picked; what differs is in known issues #147, #492. History: slice 3C2: subcontractor booking edit from the job grid and Daily Overview (times only: no rate, break, breakdown or chips, a solid timeline; the hidden break saved as removed, as iOS; delete online only with `OFFLINE_ONLINE_ONLY_MESSAGE`); the PAYE line "This user is PAYE and is not paid hourly." shows, as iOS (`BookingHoursEditSheet.swift:1191–1196`; applied by Claude under the owner's 14 Dec general rule). Slice S8 (branch `schedule-subcontractor-s8`): Schedule subcontractor (iOS `ScheduleSubcontractorView`) from the job Scheduling page's Book a sub card and from an empty day of a firm's row (`canWriteBooking`), firm-wide ("General") until the switch is turned off, online only, saved through `subcontractorBookingCreateDocument` (known issues #146, #147). **The firm's people** (rulebook 1.144.0, P75 / P218; branch `booking-rules-144`): "Operatives on site" ticks in Edit booking and the "Who's attending" people on a new booking, both saved as `subcontractorBookingPeopleWriteFields` gives them (ids and names together; nothing sent when the ticks did not change), and the names under the firm on the job's day list (`resolveSubcontractorBookingPeople`). What still differs from the iPhone: known issues #147, #492. A person has not run it on a phone yet | 3 | P220 (built; the iPhone to follow), P572 (web and iPhone to follow; nothing Android waits on) |
| A34 | Warnings (hero, filters, clash / unbooked / leave / materials / qualification cards, dismiss, approved clashes) | ✅ **Refresh** on the bar, left of the gear, as the iPhone's `warnings.refresh`: it attaches the page's reads again, asks at once any read that had failed, spins while the list stays, and says "Updated · N active · {mode} · {days}" (`parseWarningDetection`, `coverageWindow`) only when every check has the server's answer, else "Still loading. Warnings will appear when ready."; its small differences are known issue #281. **The cards as the iPhone draws them (branch `rows-schedule`):** the coloured header by priority with the white badge; a clash's bookings in their own colours, the small drawing of the day and "Show full timeline" (`clashOverlapAnalysis`, `clashEntryIsAllDay`; the hours' words from `formatClockMinutes`); the trash on a booking `bookingRemoveAction` lets the viewer delete, which deletes only that booking and never dismisses the clash (RULEBOOK §5, owner 20 Dec); and the buttons "Book labour for this day", "Book the PM" (`canScheduleOperatives`), "Annual leave" and "Open operative" (`editUserAccess`), each shown only when its page would open. **Built before:** wave 4 slice 2 (branch `wave4-warnings-approve`, PR #68). Built: clash cards (`operativeClashCards`, `managerClashCards`, `isWarningActive`, lookahead notice) with **Approve for weekly report** (`clashApprovalWrites`, one batch per card, online and staff only); approved clashes with **Un-approve** (`clashDocumentsToRemove` over `parseWarningResolutionDocument`, one batch of deletes); **qualification rows** listed plainly with the rulebook's title and message (`assignedQualificationExpiries`, `qualificationExpiryRows`, `withoutDismissedQualificationRows`); filters All / Clashes / Materials / Qualifications; **material cut-off rows** (`materialCutOffWarningRows`) and **unverified account rows** (`unverifiedOperativeRows`, under Qualifications as iOS) listed plainly with the rulebook's words (wave 8, branch `feature-warning-rows-material-unverified`, known issue #109); **Oldest / Newest saved per person** (`parseWarningsSortDirection`, iOS `WarningsSortPreference`). Staff only (`canViewStaffWarnings`). **Open daily overview** on clash cards (branch `warnings-open-daily-overview`): iOS `BookingClashWarningCard.footer`, Daily Overview on the clash's day (a page here, a sheet on iOS); beside Dismiss, as on the unbooked and leave cards. **Bar, hero and empty state as iOS (branch `shell-warnings-page`):** the company under the title, the admin's gear to Organisation settings › Warnings (`permissionLevelOf` "admin", iOS `hasAdminAccess()`), the hero's "ACTIVE ISSUES", count, "need attention" and alert tile, iOS's loading words and its empty state (tick, "No active warnings", the priorities line, no chips or sort), known issue #281. **When something fails (branch `warnings-diagnostics`):** "Couldn't load the rules — try again" now names the input or rule that failed ("Details: …", and the log); each family of rows stands on its own as iOS, and a family whose rule had no answer is left out and named ("Some checks could not run: …"). **Priorities (branch `warnings-p380`, rulebook 1.137.0, P380 shipped):** every row keeps the rulebook's `severity` (a clash's `group.severity`: operative high, manager or admin medium; `qualificationExpiryRows` / `materialCutOffWarningRows` / `unverifiedOperativeRows` low); the hero's count and its High / Medium / Low figures are `warningSeverityCounts` (iOS `WarningsService.totals` over `uniqueActive`), its legend `WARNINGS_PRIORITY_LEGEND_TEXT`, the empty state `WARNINGS_EMPTY_TITLE` / `WARNINGS_EMPTY_PRIORITY_TEXT`; each card has iOS's HIGH / MEDIUM / LOW badge and a coloured edge by priority; the All chip and Home's figure are the same total. Home never says "All clear" / 0 on a guess (the owner's wrong 0, known issue #394). **Unbooked labour rows (branch `warnings-unbooked-143`, rulebook 1.143.0):** one row per person and day from `unbookedScanDays` (with the region's bank holidays), `rosterPeople`, `unbookedLabourInputFromRecords` and `unbookedLabourRows` (in the viewer's `warningScopeFor`, without dismissed rows by `isWarningActive`), each with the rulebook's `message`, day and High badge, under the Unbooked chip with its count and in the hero's figures; when the leave or the bank holidays can't be read, or a rule has no answer, the check is named as not run and the chip says "–"; while they load only that family waits ("Still checking", "–"), the rest is listed; any chip whose check did not run (Clashes, Materials and Qualifications too) shows "–" and no "No active warnings". They are shown as the rulebook's day cards (below). **Annual leave rows (branch `leave-rows-deadlines-148`, rulebook 1.148.0, P166 shipped):** "Booked during annual leave" and "Half-day unbooked" from `leaveCoverageRowsForDays` over the rulebook's coverage window (`coverageWindow`: in Full week mode Monday to Friday, as web and the iPhone) with the folded roster (`rosterPeople`), `labourHolidayInput`, the bookings' `dayKey` and the bank holidays, in scope by `isWarningRowInScope`, without dismissed rows (`isWarningActive`), with the rulebook's title, message and badge, under the Annual leave chip with its count; Home's figure is now the real one. **Cards and Dismiss (branch `warnings-dismiss`, rulebook 1.149.0, P63 / P64 shipped):** every row but a clash is the rulebook's card (`warningCard`; a day's unbooked people on one card, `unbookedWarningDays`) with "Open daily overview" on the unbooked and leave cards and **Dismiss** on the unbooked, leave, material and unverified cards: the rulebook's question (`WARNING_DISMISS_COPY`, `warningDismissRequest`), then `warningDismissWrites` in one batch, then the admins' "Warning dismissed by …" (`warningRemovedNotice`) once the server has it. An expired qualification is dismissed straight away with no notice (`qualificationDismissWriteFields`), as the iPhone. Staff only, online only. When the rulebook has no answer for a card, its question or whether it may be used, "Couldn't load the rules — try again" stands where Dismiss, Approve or Un-approve would be. **Double bookings (branch `clash-cards`, rulebook 1.159.0, P544 shipped):** each clash is the rulebook's own card (`operativeClashCards`, `managerClashCards` over the stored bookings, the folded roster and today's working hours): its title ("Operative / Manager / Admin booking clash"), "… is booked in two places on …", the approve note, the person and day, how long the bookings overlap, each booking with its time and its share of the clash; **Dismiss** beside "Open daily overview" asks and writes as the other cards' (each overlapping pair, or a manager's own key). A person whose account was erased has no clash (P598, the rule's). So **every warning on the page can be dismissed**. Differences: known issues #67, #281, #360, #394, #395, #465, #466, #571 | 4 | |
| A35 | Weekly report (launch, ranges, generate Excel + PDF, share) | ✅ Built (branches `weekly-report-files`, `rows-report-options`, `pay-words`, `weekly-report-1176`). **The Invoicing Period card lists the payment runs** in the rulebook's words ("Period 1 · 1st – 15th of each month", or "Schedule · In arrears: Monday to Sunday (of the previous week)" for a weekly run: `paymentRunScheduleRows`, 1.170.0, iOS `InvoicingPeriodResolver.scheduleRows`), above the current period, which is the part that picks the range. **The page reads as the iPhone's**: the heading (PROJECT PLANNER, the company's name, its logo or WEEKLY REPORT, the chosen days), Custom range as the fourth quick choice with Start and End under it, and the paragraph above Generate that says what the figures are made from. This Week, Last Week, invoicing period and custom range (`invoicingPeriod`, `weeklyReportDatesText`). **Generate Report** gathers every input from the server, asks `reportReadsCheck` and `weeklyReportGenerateCheck`, works the report out with `weeklyReportTimesheetReads`, `weeklyReportTimesheetInputs`, `weeklyReportFigures` and `weeklyReportSections`, and makes the PDF and the Excel workbook (`weeklyReportWorkbookSheets` and `weeklyReportWorkbookMoneyFormat` since 1.205.0: two sheets, each project and person with a bold total, numbers Excel can add up; `weeklyReportFileName`), each shared from its own button. **The PDF heading has the company name at the left and the company logo alone at the top right** (`documentBrandRow` with no name, iOS `DocumentBrandRow`, RULEBOOK §29.1 since 1.203.2, branch `sync-heading-offline`); a long name is made smaller until it fits on its line. Bookings, jobs, leave or bank holidays that did not come from the server stop it in the rulebook's words too, which name each (`reportReadsCheck` `bookingsFailed`, `leaveFailed`, `bankHolidaysFailed`, 1.176.0); a country the holiday service has no list for has no bank holidays (`bankHolidayServiceAnswer`). **People have the name this company gave them** (`memberNames`, #701 (a)). A failed read stops the report and says so, with Try again, except the names of deleted people, where it goes on as web and iPhone do (known issue #591). Somebody in two companies who opened the other one last is in it too, as on web and iPhone (`rosterMembersForOrganization`, `organizationLevelFor`, `AnchoredPeople`, known issue #594), paid at this company's rate only (`organizationPayPerson`, 1.176.0). One of them who could not be read stops it by name (`weeklyReportUnreadNames`); one the server refuses is left out, and a line on the page and in both files says so (`weeklyReportUnreadNotice`). Admins only (`canOpenWeeklyReport`). The two PDF tests that need a real Android (`WeeklyReportPdfTest.thePagesOpen`, `bothFilesAreWrittenUnderTheirNames`) run on GitHub's emulator with the joined pull request. Known issues #590 to #594, #794 | 5 | P621, P808 |
| A36 | Payrun snapshot | ✅ compared with the iPhone line by line (branch `close-people`); the emulator tests run on GitHub with the joined pull request; not tried on a real phone yet. Wave 5 slice 1, read only (branch `wave5-payrun-snapshot`): Weekly report → "PAYRUN" card → Payrun Snapshot. Gate `canOpenWeeklyReport`; periods `payrunSnapshotPeriods` / `payrunSnapshotCustomPeriod`; rows `payrunSnapshotRows` with every input iOS passes (sheets `parsePayrunSnapshotSheet`, `parseOvertimeRequest/Review/ReportDocument`, `parsePayeClaimReportDocument`, `parsePriceWork/ExpenseDocument`, bookings as `OvertimeBookingInput`, operatives, viewer, `userTimesheetSubjects`); privatePay overlay `securitySwitchOn` → `payProfileReadPlan` → `parsePayProfileDocument` → `overlayPayProfile`; words `PAYRUN_SNAPSHOT_*`. Cells open the read-only Timesheet, Overtime lines and PAYE claims pages. Since branch `weekly-report-files` the timesheets and records are read from the server when the page opens, and a failed read shows `reportReadsCheck`'s message with Try again instead of figures (known issue #570); people who opened their other company last are on it too, as on web and iPhone (known issue #594). A signed sheet whose bookings changed since reads "Awaiting re-sign" (or "Revision due" once exported) from `payrunSnapshotBookingChanges` (branch `payrun-task-notices`); the rows wait until the server has given the bookings back to the first pay run shown, and a sheet that could not be read says so on its row (`payrunSnapshotRowHasUnreadSheet`, `PAYRUN_SNAPSHOT_SHEET_UNREAD_NOTE`). The signal going while the page is open stops it with `reportReadsCheck`'s message. Bookings or jobs that are only the phone's copy stop it too (`reportReadsCheck` `bookingsFailed`, 1.166.0), and pay that could not be read stops it in the rulebook's words (`reportPayCheck`, P93, branch `close-people`). Known issues #70, #645, #737 | 5 | — |
| A37 | Projects and Small works lists (hero, tiles, search, chips, cards with ring and deadline tag) | ✅ cards with ring, days tag, type colour and label, manager line, and search, all from the rulebook (P19 in 1.122.2: `worksCardProgress`, `worksCardDeadline`, `jobTypeDisplay`, `jobManagerDisplayName`, `worksListSearch`). Wave 2 visual pass: the search row's filter menu (My / All / Active / Upcoming / Completed with `worksTabCounts`), tiles at radius 19 with the tint and faint stroke when selected, Active in the projects green on both lists (tiles and status tag), card shadow, meta-row icons and iOS ink colours, wrapping number / type chip and tags. The ⚙ My list picker and the empty My list's choose button are A38 (wave 3). Pull to refresh (branch `feature-pull-to-refresh`, known issue #90): both lists keep their live listener (iOS `projectStore.loadData()`); a pull sends what is waiting (online only). Empty states as iOS `emptyStateView` / `emptySearchState` / `myListEmptyState` (branch `jobs-works-empty-states`): icon tile, "No projects found" with the create prompt when `canCreateJob`, "No projects in this filter" with "Show all projects", "Couldn’t load projects" with Retry; "Jobs couldn’t be matched to you" (branch `works-unmatched-operative`, rulebook 1.137.0 P330): an operative no `operatives` row matches while the organisation holds jobs of the kind sees `WORKS_LIST_UNMATCHED_OPERATIVE_TITLE` / `_MESSAGE` with `WORKS_LIST_RETRY_LABEL`, when `worksListUnmatchedOperative` says so (iOS `isUnmatchedOperativeWithJobs`), on both lists; differences in known issue #231. **Read again line by line against `ProjectsView` / `SmallWorksView` / `WorksDashboardCard` (branch `shell-lists-booking-parity`):** the bar's back circle (goes Home) and "+" ("New project" / "New small work") on their own row over the title; the page's rounded top over the navy; the dark ⚙ on a card-colour circle; "Loading projects..." / "Loading small works..." / "Loading your list…" in the middle; a new visit to the tab starts on the rulebook's default tab, with no search and at the top (a job page closed again keeps all three); choosing the list again from a menu goes back to the default tab; an operative's list keeps its header and says "Finding jobs assigned to you..." while it loads; My list's save note on My list only; the ring draws itself in 0.4 s; tiles, chips and the card speak iOS's words to TalkBack. Left, not missing pieces: known issues #90 (Q145, Q146), #231, #531 | 2 | — |
| A38 | My works picker (⚙ My list) | ✅ wave 3 slice 1: ⚙ beside My list opens the picker: rows from `myWorksPickerRows` (snapshot), ticks from `myWorksIds` through `myWorksPicksAfterToggle`, chips with `worksTabCounts` / `worksInTab`, search `worksListSearch`, loading and pre-fill notes, Cancel always on, Save set-merges `myWorksPicksWriteFields` on `myWorksPicksPath` (server `updatedAt`, no metadata); ticks replayed on the server's list when it arrives. Offline (rulebook 1.124.0 `works.my_list`, P59): queued as a set-merge, shown at once with "Pending sync" until sent (branch `my-list-offline-p59`). The empty My list's `myWorksEmptyActionLabel` button ("Choose projects" / "Choose small works") opens the picker. The save's haptic as iOS (`Feedback.saved` once it settles: saved, Pending sync or refused). Layout as iOS (branch `jobs-my-list-picker-search`): the search field under the bar (iOS `.navigationBarDrawer(.always)`), then the explanation, notes, chips and rows scrolling together as one list (iOS `List`), checked at the largest text, dark mode and a small phone. **Read again line by line against `MyWorksPickerSheet` (branch `shell-lists-booking-parity`, known issue #230 fixed):** the sheet closes only when Firestore or the phone's queue holds the list; a Save nothing took keeps the sheet open with the ticks and says why in red; the title centred, the unpicked chips in the card colour with a hairline, "No projects found." centred, as iOS. A picked chip's words are dark on the accent (iOS: white, under 4.5:1; known issue #23) | 3 | — |
| A39 | Job detail root (navy hero, Manage tiles with badges, Details, Location) | ✅ Not tried on a real phone yet. Hero with the progress bar, "% Complete" and days stat (`worksCardProgress`, `worksCardDeadline`; iOS still Swift until P19 Part B) and open tasks, Manage tiles (`jobTileBadges`, `canScheduleOperatives`, `canCreateJob`, `canSeeVariations`, `canViewJobActiveUsers`; the Active users tile with its badge, last as on iOS, branch `booking-rules-144`, P32, known issue #32 fixed), Details as iOS `PPDetailRowLabel` icon rows with the Manager row from `jobManagerDisplayNames`, Location page with the address as iOS shows it (`tidyUkPostcodesInText`, iOS `UKPostcodeText.tidyAddress`; else the pin) and Maps / Google Maps buttons that open the rulebook's link (`openMapsForProject`, P49 shipped in 1.124.0: the pin when the job uses one, else the address; hidden when nothing can be mapped; branch `job-maps-buttons-p49`, known issue #44 fixed). Edit opens Edit job (A40, `canEditJob`). The small "Active users" button on the Location page, for whoever has the tile (branch `rows-settings-rest`, known issue #491 (7) fixed). Read again line by line (branches `close-jobs-materials`, `close-jobs-2`), differences fixed: the header is in the iPhone's order ("Project" or "Small work" in the bar, then the client, the job number, the site name, with the status beside them); the Variations tile shows how many are open (`openVariationCount`, read only for people `canSeeVariations` allows); operatives see the client and the managers too, as on the iPhone's and the website's job page (Android hid them by a rule of its own; no manager, no row, as the iPhone); the tasks tile is "My Tasks" for everyone. Under the buttons, a small still map with the job's pin (`siteMapPlacement`, OpenStreetMap; branch `site-map`, known issue #171 fixed; an address with no postcode has none, #689) | 2 | — |
| A40 | Create project, Create small works, Edit job, Assigned managers editor, map pin picker | ✅ Not tried on a real phone yet. On (rulebook 1.128.0, branch `jobs-p222-p224`, known issue #149): the Create project / Create small works / Edit job forms as iOS with the managers editor (`canChangeJobManagers`, `jobManagerCandidates`, `jobManagerAssignmentsOnRoster`); the required count and its message (`jobFormRequiredProgress`), the default end day (`jobFormDefaultEndDay`), Edit's "Project duration" (`jobDurationText`); a new job is `jobCreateDocument` through `FirestoreWriter.createDocument`, an edit `jobSaveFields` through `FirestoreWriter.update`, both with `writeMetadataFields`; the admins are told with `jobCreatedNotices` (`notificationCreateDocument`); online only (`OFFLINE_ACTIONS`, P225); ways in: lists' "+" and Quick create by `canCreateJob`, the job page's Edit by `canEditJob`. "Set pin on map" on all three forms opens the map picker (iOS `MapPinPickerView`; branch `site-map`, known issue #148 fixed), saved with the job's other fields by `jobCreateDocument` / `jobSaveFields`. "Create client…" and "Manage job types…" are on (branch `clients-job-types-build`). Read again line by line (branch `close-jobs-materials`): the three forms and the managers editor match the iPhone (two colours fixed: "Create small works" is rust, and the duration line on Edit is blue for a small work too), except "Create manager…", left out as on the website and by the rulebook (known issue #781: a manager made that way can never be picked for the job) | 6 | P766 (iPhone only) |
| A41 | Hide job from operatives (View), Active users | ✅ View page from the job's View tile (`canCreateJob`): operative-mode accounts (`parseUserDocument`) that `listedRosterUsers` lists, All / Active / Inactive / Pending filter (`userRosterSegment`), tick when the job isn't hidden from them (`jobHiddenFromPerson` over every id they go by, `personIdSet`; 1.132.0 P31), a tap saves `hiddenOperativeIdsAfterToggle` (`jobSaveFields`). "Search" opens iOS's "Search user" field (name or email), and the list leaves out what is left of an invite that was taken back (`listedRosterUsers` with the organisation's claimed emails, as iOS `GhostRulebook.listed`; branch `rows-schedule`). For an id that is a second alias the tick may differ from iOS (known issue #391). Active users (branch `booking-rules-144`; iOS `ProjectActiveOperativesView`, known issue #32 fixed): everyone booked on the job with days, hours, first and last day, and each person's days, all `jobActiveUsers` over the whole booking history; who may open it `canViewJobActiveUsers` (1.144.0, P32). What differs from iOS: known issue #491 | 6 | P31, P571 |
| A42 | Tasks (job page, hub, new / edit / complete / detail, filters) | ✅ **Nothing left to build**; not tried on a real phone yet. Writes (branch `tasks-writes`, known issue #154): New task from a job's Tasks page, Edit, Start / Complete (complete step with ticks and notes) / Reopen, Save progress and Delete task, online only, through `TaskEditor` (`taskFields`, `taskWriteFields`, `taskAccess`, `taskCompleteStep`, `TASK_COPY`), online only as the rulebook says. **Two people on one task** (branch `task-two-people`, rulebook 1.174.0, RULEBOOK §34): every save of a stored task (Edit, Start, Complete, Reopen, Save progress, their files and ticks) is one transaction that gives `taskEditFields` the task as the person's screen opened it, their change and the task as stored now, then writes `taskWriteFields(stored, fields)`, as the website's `taskStore.saveTask`. What a colleague saved meanwhile stays, a task they completed stays completed by them, and "Changes saved. Your PDF replaced one somebody else put on this task while you had it open." is the rulebook's `message`, in place of "Changes saved". The iPhone does not do this yet: it writes its whole task over what is stored (web's v1.174.0 note asks it for the same, `taskEditFields(stored:opened:next:)`); the rulebook binds, so Android follows it (known issues #154 (9), #669 (5)). Notices (branch `payrun-task-notices`): once the server has the task, "New Task Assigned" and "Task Completed" are written as `taskCreatedNotices` and `taskCompletedNotices` say. **Attachments** on New / Edit task and **Proof of work** on the complete step (branch `deadline-attachments`): camera, photo library, files and a site audit of the job (the ones `siteAuditsVisibleToViewer` shows the person, branch `use-rulebook-1166`), with the words, limits and sources of `TASK_ATTACHMENT_HELP`, `taskAttachmentCheck` and `taskAttachmentSources`; checked when picked, sent on Save three at a time with `taskUploadProgressText`, Retry and Remove, to `taskFileStoragePath`, then the task is saved once by `taskFields` (known issues #154 (2), #669, #670). The 500-task limit on New task is `jobTaskLimitError` (`JOB_TASK_LIMIT`, P209, branch `home-quick-actions-p207`; known issue #154 (4)). Reads: hub, a job's Tasks with pills, task page (TaskRulebook functions). Filters sheet, chips, sort and "Filters (n)" on the hub and a job's Tasks, remembered per organisation and screen on the phone (`feature-task-filters-sort`: `filterTasks`, `taskFilterOptions`, `parseTaskFilters`, `sortTasks`, `parseTaskSort`, `TASK_SORTS` / `taskSortLabel`, `taskActiveFilterCount`). Completion proof on the task page (branch `ki64-deadline-task-attachments`, iOS `completionSummarySection`): each `completionImages` / `completionFiles` link from `parseTaskDocument`, checked by `safeExternalUrl`, opens in the attachment viewer with "Report a problem with this file" (`task_attachment`); proof photos as iOS's grid of 90 dp thumbnails (branch `tasks-proof-thumbnails`, iOS `TaskCompletionImageView`: spinner while loading, "Failed to load"), and "File" as the file's name (known issue #64 (7)). **Choosing people** (branch `close-jobs-materials`): "Search name, email, or trade…" and the Trade menu over the managers and operatives, as the iPhone's people picker (`staffTradeLabel`), A to Z, with "trade · email" under each name (branch `close-jobs-2`); whoever is already chosen always stays in view. **On the cards** (branch `tasks-gaps`): each card on the Tasks hub has Start / Complete / Reopen where the rulebook lets the person act (`taskActions(status).primary`, `TASK_ACTION_LABELS`, `taskAccess(role, { isAssignee }).canAct`; iOS `TaskRulebook.actions`, `actionLabel`, `access`): "Saving…" on that card, a refusal under it, and Complete opens the complete step; each card on a job's Tasks page has the pencil where `taskAccess(role).canEdit`, opening Edit task. **Annual leave approvals** on the hub (branch `tasks-gaps`), above the filters and only when something waits: the queue of Annual leave → Team (`leaveDecisionQueue`), its card and buttons, and the same `LeaveDecider`, in the iPhone's words; when the leave could not be read, somebody with a Team is told, with Retry (known issue #843). **The website** (`TaskList.tsx`) puts these in other places: the leave waiting is an "Approvals" tab beside Active, Overdue and Completed, there only while something waits, in the queue's order (:383); Start / Complete / Reopen is on every task it lists, a job's own list too (:710); and Edit is in each task's "…" menu, on its Tasks page too (:736). Android follows the iPhone: the button on the hub only, the pencil on a job's cards only. **The people on a card** (branch `tasks-last`): a hub card shows the first three people's initials in overlapping circles beside the priority (`nameInitials`, `taskAssigneeDisplay`; iOS `assigneeInitialsRow`), "?" for somebody removed, and TalkBack reads everybody's name; a job's card writes the names out, operatives first. In the same branch, as the iPhone: "Unknown job" on a card and page whose job is not there, the pills under the filters on a job's Tasks page, the details and names on its cards whole, a tap on a task's checklist opens the complete step where the rulebook offers Complete, the file above the photos and "1 file", and on the complete step a ticked line struck through with its note under it. **The iPhone's layout** (branches `tasks-layout` and `tasks-layout-2`): a job's card in the order of `ProjectTaskRow`; on a task's page the heading in one card, an icon before each detail, the "…" menu, the buttons fixed at the bottom, the progress bar, "Tap to view" with an eye, the time it was completed (`savedReportTimeText`, the organisation's zone) and who created it; New task's heading card; the boxes to tick or untick on Edit, as web (`taskToggleChecklistItem`), and its Delete task; the complete step's progress bar and fixed buttons. **Search** (branch `reminders-search`): the iPhone's box on the hub, over My tasks / Everyone, and on a job's Tasks, under its counts. The tasks it keeps are `taskSearch`'s (1.169.0, P153): title, details, the job's number and site, and the names on the task; the counts are taken before it. The box's words and "No tasks match …" are `TASK_COPY`'s, as the website's (known issue #87). **Qualification reminders** (branch `tasks-1179`, rulebook 1.179.0, P791; iOS `qualificationBannersSection`): above the tasks of somebody in operative mode, under the leave and over the filters, their own qualifications that have run out or do within a month, in the rulebook's words and order (`ownQualificationReminders`, `OWN_QUALIFICATION_REMINDERS_HEADING`) over every `operatives` row of their account (`bookingIdsForAccount`); nothing to renew, no section; phones only. **Remembered filters** (same branch, P154): a job or an "Assigned by" that is no longer offered is dropped by `pruneTaskFilters` and forgotten on the phone, on the hub and on a job's Tasks (#88). **A new task starts with whoever makes it** (branch `vars-audit-1181`, rulebook 1.181.0, P767; the iPhone's "Myself"): one tick, on their managers row, else their operatives row (`newTaskAssignees`), which they can take off; Back at once does not ask (#782). Small differences that do not hold the page up: the iPhone's own words and rules (#888), and the order of the leave approvals, P790 (#843). New task on the Tasks page itself is web only, not on the iPhone (#154 (5), P683). Pull to refresh (branch `feature-pull-to-refresh`, known issue #90): the hub keeps its listeners (iOS `taskStore.loadData()`, `holidayStore.loadData()`); a pull sends what is waiting (online only). A job's Tasks page has none, as iOS. A job with no tasks (branch `looks-last`): iOS's clipboard tile, and "Create a task" on the Active tab for whoever may create one, opening the same form as "+" | 4 | P683, P790 |
| A43 | Deadlines (list, timeline, detail, reschedule, edit, attach audit) | ✅ **Every part of the iPhone's screens is here** [Certain from the code; its newest tests have not run yet]. **Who** in the New / Edit form is the iPhone's (branch `deadline-notice-1181`, rulebook 1.181.0, `deadlinePeopleForJob`, P631 and P632): the people booked or tasked on this job first, with "Select all live users" / "Clear live", then "Add extra people" with its search, people who have not joined yet included. The trades are one list for every app (`deadlineFormTrades`, rulebook 1.187.0, P633, branch `r187-lists`), and a deadline without a due date opens, sorts and saves without one. Not tried on a phone yet. Read again line by line against the iPhone (branch `ready-deadlines-quals`): the progress card has PROGRESS, the stored status with its symbol and colour, teal while in progress (`deadlineStatusLabel`, iOS `DLStatus.label`), how far it is under the bar and five steps on one line; the details have the iPhone's squares and small capitals; the buttons under the page, the grouping and the empty pages have their symbols; the ring is the iPhone's size. What still differs is known issue #930. Built: the list, the six week timeline, a deadline's page and every change (branches `deadline-changes`, `deadline-attachments`, `close-quals-deadlines`, `reminders-search`, `deadline-form-kept`). **List and timeline**: one `deadlineList` call gives the tabs, summary, search, filters, grouping, sort, sections, cards, timeline and empty words (`DEADLINE_LIST_COPY`); iOS still draws its list from Swift (`DLStore`). **A deadline's page**: the job's name in the bar, then the iPhone's card on the colour of the rulebook's tone with the critical path flag, `deadlineMovedNote` and the countdown ring (`deadlineDisplay`), progress with its pace, the details, Attached, "Knock-on effects" (what must finish first, branch `rows-site`, and what waits on it, both from `deadlineDependants`), Scope and History (`deadlineHistoryLines`, 1.169.0, with the iPhone's sentence under it). **Changes**, for whoever `canManageDeadlines` allows (1.166.0), online only (`offlineAvailability('deadlines.save')`): New / Edit (opens with `deadlineFormValues`, saves with `deadlineFormSave`; when somebody else changed or deleted the deadline while it was open, what was typed is kept over theirs and the form says so, `deadlineFormOverNewer`, 1.169.0, as web, and names "file" when both attached one, P793, 1.179.0, branch `deadlines-1179`; the iPhone keeps nothing), Reschedule (`deadlineRescheduled`, `DEADLINE_RESCHEDULE_REASONS`; "2 deadlines depend on this" while the new day is later), progress (`deadlineProgressed`), Mark complete (`deadlineCompleted`), Reopen (`deadlineReopened`), a file (`deadlineFileAttached`) and a site audit (`deadlineSiteAuditTitle`), saved by `deadlineListSavePlan` in one transaction; the people added are told by `deadlineAssignedNotices`. The form looks as the iPhone's: a coloured square before every row, and the floors on one line that slides (branch `rows-site`, #862). Who sees which is `scopedDeadlines`; "Remind me" reminds on the phone too (A77). The rest of #600 to #607 is small or for the owner. The emulator tests run on GitHub; the ones of branches `ready-deadlines-quals`, `deadlines-2`, `deadlines-1179` and `deadline-notice-1181` have not run yet | 4 | P633 |
| A44 | Site map (OSM, info card, unplaced jobs) | ✅ Not tried on a real phone yet. (Branch `site-map`, 24 Dec.) OpenStreetMap tiles drawn in Compose (no map library, no key, no location permission; tiles kept on the phone as the server says, a week when it says nothing; credit shown), a blue or red pin for each job shown (`siteMapPins`, `siteMapJobShown` with "Show completed jobs"), placed by the rulebook (`siteMapPlacement`: the saved pin, coordinates in the address, else its postcode through postcodes.io with `parsePostcodesIoBulk`), opening on the office pin (`parseCompanyDetails`) or London. Tap a pin: the job's card with Previous / Next day, people on site, hours and overtime (`dailyOverviewDay`), leave (`siteMapLeavePeople`), manager (`jobManagerDisplayName`) and who is booked; the day's figures wait ("…") until that day's bookings are on the phone, by My Schedule's own check. Offline, or with no answer in ten seconds, the card says some bookings may be missing; that line and "Couldn't load the rules" have Try again. Under the map, a list of the jobs on it by site name, each opening its card (the focus moves to the card, for a screen reader; not tried with TalkBack yet), as on the website, so two jobs at one postcode are both reached (#691). The jobs that could not be placed with the reason (`siteMapUnplacedText`, `siteMapUnplacedReason`), Retry, and "Set pin" for whoever may edit the job (`canEditJob`; saved with `jobSaveFields`, A40). Home's "Open full map" card is back (`siteMapHomeCard`). Differences: no Apple search when postcodes.io is down (known issue #689), the overtime tile's words (#690, P697), how the map looks (#691) | 7 | P697 (small) |
| A45 | Clients (list, detail, new, edit), Job types | ✅ **On** (branches `clients-job-types-build`, rulebook 1.158.0, P561–P568, and `leave-days-job-types`, 1.175.0, P655). Clients: by name (`clientsListOrder`), a client's projects and small works (`clientJobs`), each as the Projects list's card (`worksCards`: type, status, client, address, managers, dates, progress), addresses with their postcode tidied (`tidyUkPostcodesInText`), New Client, Edit Client, Delete Client for admins (`canDeleteClient`; "Couldn't load the rules — try again" where it would be with no answer), the admins told of a new client (`clientCreatedNotices`). Job types: the list, Add Job Type (the button is grey without a name, as on the iPhone; a name the page shows is refused in the rulebook's words: `jobTypeNameRefusal`, iOS `AddJobTypeView.addJobType`), Delete on every row; a default, or a name a job still has, shows again at once with nothing said, as on the iPhone (RULEBOOK §1). Opened from the More and Main Menu rows, Home's tiles, a "New client" notice and the job form's "Create client…" and "Manage job types…", behind `canOpenClients` / `canOpenJobTypes`. Tests: each page's gate, the forms and the savers (JVM); every wrapper against the real engine, the pages' data, and every write and refusal against web's security rules (emulator, GitHub); screen tests of each page and form with the phone conditions. Differences: known issues #560, #633, #634 | 6 | |
| A46 | Subcontractors (list, firm, editors, documents) | ✅ list and firm page (`canManageSubcontractors`); wave 6 slice 4a: Insurance and RAMS documents on the firm page (upload one or many with one optional expiry, Edit expiry, Remove, View; `parseSubcontractorDocuments`, `subcontractorDocumentExpiryState`, `subcontractorDocumentStoragePath`, `subcontractorDocumentAddWriteFields` / `…ExpiryWriteFields` / `…RemoveWriteFields` in one transaction each, `fileDeletePermission`; online only) (known issue #76). Editors (branch `rows-jobs-materials`): "+", the pencil, "Add" and an operative's row open iOS's firm and operative sheets; the list has its search and trade chips (`subcontractorFirmList`, `subcontractorTrades`); may it be saved, the contact and the whole contacts list are `subcontractorFirmFields`, `subcontractorContactFields`, `subcontractorContactsWith`, the write `subcontractorWriteFields` with `writeMetadataFields(uid, 'android')`; an edit is one transaction on the stored firm, judged against the firm as it was opened (1.174.0), so what a colleague changed meanwhile stays, also on the same operative, and never writes `documents`; online only; a new trade joins the company's trade types (`tradeTypeInventoryWriteFields`). Differences: known issue #682 | 6 | |
| A47 | Insurance & accreditations (zip, share links) | ✅ **Nothing left to build.** Not tried on a real phone yet. **New** (branch `audit-photos-1184`, rulebook 1.184.0; the owner's answer to Q83, 25 Dec): a link's line says until when it works, in the company's time zone, and how often it was opened (`orgComplianceShareLinkRowText`; iOS `linkDetail`), and the card of a new link has the rulebook's words (`ORG_COMPLIANCE_SHARE_CREATED_CARD`). Small differences: #75, #1440. Share links built with rulebook 1.182.0 (branch `share-links-1182`, P110): Create share link of the ticked documents, the card with its address, Copy link and Share, "Active share links" with Turn off, and why a link stopped (`orgComplianceShareSelection`, `orgComplianceShareRequest`, `orgComplianceShareOutcome`, `ORG_COMPLIANCE_SHARE_LINK_DAYS`; iOS `OrgComplianceShareClient`), made and turned off by the website's server, online only (`compliance.share`). Not tried on a real phone yet. Built: the page for whoever `canManageOrganizationCompliance` allows, with its counts, sections and order (`orgComplianceCounts`, `ORG_COMPLIANCE_SECTIONS`, `orgComplianceSortedEntries`, `orgComplianceExpiryStatus`), the Compliance row and the Home reminder; View; Upload, Edit details, Replace file and Remove (`orgComplianceDetailsError`, `uploadAllowed`, `orgComplianceAddWriteFields` / `…UpdateWriteFields` / `…ReplaceWriteFields` / `…RemoveWriteFields`, `orgComplianceMergePayload`; one transaction each) and Download zip (`orgComplianceZipEntryNames`), online only | 6 | P110 |
| A48 | Materials (week strip, cards, add / edit with catalogue search, history) | ✅ Week strip, line cards, history as before (`parseMaterialLineDocument`, `organizationWeekDayKeys`, `materialSizeText`, `calendarDaysBetween`, `canViewMaterialOrderHistory`, `parseMaterialSendRecordDocument`, `materialSendLineText`); pull to refresh (known issue #90 (5)). Add / edit / delete a line (branch `materials-line-editor`, iOS `MaterialsAddWithCatalogueSheet`): "Add" on each day and "Add material" on an empty week, the sheet with the MATERIAL search over the catalogue and the job's past lines (`materialIdentityKey` to drop repeats, `catalogueRecordFromItem` + `rankMaterialRecords`), the matched card (⚙ / ✕), "Use … as custom item", ITEM DETAILS, QUANTITY with the rulebook's units (`MATERIAL_ORDER_UNITS` / `_DETAILS`), DATE NEEDED in the organisation's days, NOTES; Save checks `materialQuantityError` + `materialContentError` and writes `materialLineFields` → `materialLineWriteFields` (whole on add, only what changed on edit) with `writeMetadataFields(uid, 'android')`; a line's long press offers Delete. A new line tells the job's managers once it is saved (`materialAddedNotices`, branch `payrun-task-notices`). Online only (`offlineAvailability('materials.save_line' / 'materials.delete_line')`). Since branch `rows-jobs-materials`: an operative edits and deletes the lines they added (`canManageMaterialLine`; an older line is claimed first), "Duplicate material" asks before a typed line the catalogue already has (`materialCatalogueDuplicate`), a typed line joins the catalogue for who keeps it (`materialCatalogueItemFromLine`, its own order unit), category suggestions (`materialCategoryChips`), the list opens on the nearest day with lines (`materialsNearestDayWithLines`), the history's "Required …" line (`formatMaterialDeliveryRequired`), "Draft ready to send" with "Cut-off 16:00 today" (`partitionMaterialsForResend`, `resolveMaterialCutOffClock`, `formatMaterialCutOffClock`). Since branch `close-jobs-materials`: a press on that banner opens the Send list of the day on screen, as the iPhone and the website both do (known issue #684 fixed), and the page was read again line by line beside `AdminManagerMaterialsView` / `MaterialsView`: nothing else differs. The iPhone's "Materials orders retention" alert is left out on purpose: nothing ever deletes a material line (P693 answered). Differences: known issues #90 (5), #240 | 4 | — |
| A49 | Send list (quote / order email, one-off emails, resend review, confirmation), WhatsApp | ✅ WhatsApp part and Quote / Order emails built, **Order on** (owner 21 Dec 2026: "Quote and order for launch"; branch `materials-order-emails`, the `ORDER_EMAILS_SHOWN` flag removed). WhatsApp (wave 4 slice 7): the paper plane on a job's Materials day opens the Send list and iOS's "WhatsApp message" page, from `materialWhatsAppRows` (`MaterialWhatsAppRules.kt`). Email (PR #297): the footer bar (plain-text switch, "N items · N recipients", the cut-off from `resolveMaterialCutOffClock` / `formatMaterialCutOffClock`), Quote and Order for people `canSendMaterialOrders` allows, online only (`offlineAvailability("materials.send_request")`), the one-off rows (`MATERIAL_ORDER_TYPED_RECIPIENTS_MAX`), `materialOrderRecipientCheck`, the email through the `sendEmail` function (template `material_request`), the status and record writes (`materialSendStatusWriteFields`, `materialSendRecordCreateFields`), "Could not send" and the sent page. A press follows iOS `beginSend`'s order: who may send, online only and the recipient check, then **one wholesaler per order** (`materialOrderWholesalerCheck`, the "Multiple wholesalers" alert from `MATERIAL_ORDER_ONE_WHOLESALER_TITLE` / `_MESSAGE`, P400), then **the resend review** (`partitionMaterialsForResend`: iOS's "Review materials" sheet with `resendHeadline`, `resendSubheadline`, `MATERIAL_RESEND_REVIEW_COPY`, the red × / + on lines already quoted or ordered, Continue needs one line, Cancel sends nothing, P401); `MaterialSendReviewRules.kt`, emulator test `MaterialSendReviewRulesTest`. Required delivery editor (iOS `MaterialRequiredDeliveryEditor`) now on every Send list, as iOS: iOS's title and note, Day (the organisation calendar) and Time, the line "Friday 11 December at 08:00"; the reading from `dayKeyInOrganizationZone`, `clockMinutesFromDeliveryInstant`, `englishDayKeyText`, `formatClockMinutes`, `formatMaterialDeliveryRequired`, a pick from `materialDeliveryInstant` (right on clock-change days since 1.135.0, P440); an order and the WhatsApp order carry the picked delivery. Since branch `rows-jobs-materials`: one-off rows are read by `materialOneOffRecipient` and `materialOneOffRecipientsWith` (what is missing or repeated in the rulebook's words), a failed send tries again by itself as `materialSendRetryStep` says, "Save mobile to this contact" on the WhatsApp page (for who `canManageWholesalers` allows), each line's quantity from `materialSendLineQuantityFields`, signed by `personSignatureName`. Differences: known issues #65, #300, #340, #420 | 4 | — |
| A50 | Material catalogue (browse, editor, detail, CSV import / export) | ✅ compared with the iPhone page by page (root, item, editor, upload and download); not tried on a real phone. **Its three figures** (branch `files-catalogue`, rulebook 1.169.0 `materialCatalogueCounts`): Brands, Categories and Added today under the number of items, of the whole catalogue whatever is searched, "today" being the company's day, so the last one goes back to 0 at the company's midnight; with no answer the list stays and "Couldn't load the rules — try again" stands in their place. The iPhone counts in its own code: a brand written with other capitals once, and today by the phone's clock (the owner's question 67); Android follows the rule. Wave 4 slice 3, catalogue half (branch `wave4-catalogue`): browse, search and detail as before (`parseMaterialCatalogueDocument`, `catalogueRecordFromItem`, `rankMaterialRecords`, `MATERIAL_ORDER_UNIT_DETAILS`); for people `canManageMaterialCatalogue` allows (admins), "Upload / Download", "Add item", the item's Edit and "Remove from catalogue". The editor sheet (New / Edit material: name, category, brand, code, the rulebook's order units with hint, "What's in one" and measure, size) saves through `materialCatalogueItemFields` + `materialCatalogueItemWriteFields` (a whole new document, or only what changed) with `writeMetadataFields(uid, 'android')`; "What's in one" checked by `materialContentError`; Remove is one delete. Online only (`offlineAvailability('catalogue.save')`, P71). The CSV page downloads the catalogue (`materialQuantityWriteFields` + `materialCatalogueCsvExport`) or the blank template (`MATERIAL_CATALOGUE_CSV_HEADER`) through the share sheet, and saves a picked file, Update or "Replace entire catalogue" (branch `catalogue-upload-save`, rulebook 1.128.0): the file's checks (`materialCatalogueCsvFileError`, `materialCatalogueCsvTextError`, `parseMaterialCatalogueCsv`), iOS's "Some rows cannot be imported" / "Import the other rows", a full server read of the catalogue, then `materialCatalogueImportPlan` (rows keep their item by Catalogue ID, else name and product code; nothing removed when a row was refused or the catalogue could not be read) written in batches of 500 with `writeMetadataFields`, with iOS's progress and result. Since branch `rows-jobs-materials`: "Duplicate material" with "Add anyway" (`materialCatalogueDuplicate`) and category suggestions (`materialCategoryChips`); "Add item" waits for the catalogue as the server holds it. Differences: known issues #68, #201 | 4 | P295, P296 |
| A51 | Wholesalers (list, detail, history, editor) | ✅ list and detail with contacts, mail and copy (`parseWholesalerDocument`). Editor on since rulebook 1.128.0 (branch `wholesalers-p68-p256`): Add Wholesaler ("+" and the "Add wholesaler" row), Edit Wholesaler and Delete, for whom `canManageWholesalers` allows (P256); Save's form check, the contacts kept, the primary and the stored rows are `wholesalerFields` (P68 a), then `wholesalerWriteFields` with the write metadata; an edit is one transaction judged against the wholesaler as it was opened (`opened`, 1.174.0), so what a colleague changed meanwhile stays; online only (`offlineAvailability('wholesalers.save')` / `('wholesalers.delete')`). Since branch `rows-jobs-materials`: the search (`wholesalerList`), the town and the tidied address (`wholesalerCity`, `tidyUkPostcodesInText`), Total orders ("—" until the server's orders are read), Last order and Recent activity (`wholesalerActivity`), and the "Quote & order history" page with its filters (`wholesalerHistoryMatches`, `wholesalerSendSummary`). Differences: known issues #165, #683, #876 | 4 | — |
| A52 | Variations (list, detail, editor, tracker, Excel export) | ✅ **Nothing left to build**; not tried on a real phone yet (read again line by line against the iPhone, branch `ready-variations-audits`: one segmented filter, evidence tiles in a grid, the dashed evidence box, plain fields, the handle on rows that can move, the cursor going where the iPhone puts it, and the words a screen reader says). **The lines are added as on the iPhone and the website** (branch `variation-rules`, rulebook 1.178.0): the standard trades with your own (`variationTradeOptions`), a typed one saved for next time (`variationTradesWriteFields`), "Add separate" or "Merge" when the trade is already on the variation (`variationLabourTwin`, `variationLabourMergedLine`), a blank quantity saved as 1 (`variationMaterialQuantityTyped`) and a picked material's own unit (`variationMaterialUnitFor`). **The hours buttons** (branch `vars-audit-1181`, rulebook 1.181.0): "Half day", "Full day" and "Day + 2" under "Hours each", from the company's own working hours (`variationHourShortcuts`; iOS `hourPresets`); none while those are not known. With the owner, built as the iPhone has it until then: when a typed trade is saved (the iPhone at once, the website after the variation), and the words of the box for a trade already there (the iPhone's say "at 8 hrs each", the website's do not). Small differences: #901. **Add variation and the whole Tracker page are on** (branch `variations-add-tracker`, rulebook 1.164.0). List with totals and status segments, detail (`parseVariationDocument`, `mergeVariationSources`, `variationTrackerOrder`, `variationListTotals`, `variationTotals`, `openVariationCount`, `variationLineTotal`, `formatMoney`, `canSeeVariations`). Excel export from the list's toolbar (wave 7 slice 3: `variationExportRows` with `VARIATION_EXPORT_COST_KEYS` and `canSeeVariationCosts`, `variationExportFileName`, `variationDateText`, `resolveOrganizationCurrency`, `currencySymbol`; its header words with the day and time `VARIATION_WORKBOOK_TEXT`; the .xlsx written by `VariationWorkbook` / `XlsxParts`: known issue #79). Tracker page from the list's "Tracker" button while the tracker is on (branch `parity-next`, iOS `VariationTrackerView`): the stored order and numbers (`variationRenumberPlan`), pinned rows and their words (`variationPinnedMoveText`), the totals line (`variationListTotals`), who may reorder (`isJobManager`, `canRenumberVariations`), the order lock (`parseVariationTrackerDocument`, `variationDateText`, `VARIATION_ORDER_LOCKED_MESSAGE`, `VARIATION_TRACKER_NUMBER_NOTE`) and **Unlock order** (`variationTrackerWriteFields` `unlockOrder` in one transaction, online only by `offlineAvailability('variations.renumber')`). **A new order** (↑ ↓ on each open row, or press and hold and drag; iOS `applyVariationOrder`): `variationStaleNumberLocks`, `variationRenumberConflict`, `variationRenumberPlan` with the new order, `variationRenumberMissingRefusal`, `variationRenumberWriteFields`, `variationTrackerWriteFields` `renumbered`. **Change number** (tap an open row; iOS `changeVariationNumber`): `variationNumberChangeChoice` (which reads the typed number with `normalizeVariationNumberInput` and asks `canRenumberVariations`), `variationNumberChangeWriteFields`, `variationNumberChangeTrackerWriteFields`. Both in one transaction with the variation's copies (`variationRenumberCopyWrites`, `variationLogSave`), then "Variation numbers updated" (`variationRenumberedNotices`), in the rulebook's words (`variationRenumberSavedMessage`, `variationRenumberFailedMessage`). **Reopen** beside a Submitted or Closed row's words (the status control's own save, `variationReopenedMessage`). **Add variation, Edit and the status control** (branch `variations-save-146`, rulebook 1.146.0; iOS `VariationEditorSheet`, `VariationDetailView`): the number (`nextVariationNumber`), a new variation's stored job name (`variationParentName`), labour, material, custom and subcontractor lines (`variationLabourLineFields`, `variationLabourText`, `VARIATION_MATERIAL_UNITS`, `variationMaterialQuantityError`, `variationMaterialLineFields`, `variationMaterialQuantity`, `variationCustomLineError` / `Fields`, `variationSubcontractorLineError` / `Fields`, `variationTotals`, `variationLineTotal`, `formatMoney`), a full day's hours (`payrollTimePolicyTimeline`, `weekdayPaidHours`), and one transaction for the variation, its `variationItem_{id}` copy and the job's log (`newVariationRow`, `variationSaveRow`, `variationRowWithCounters`, `variationFields`, `variationEditFields`, `variationRowWithStatus`, `variationStatusChangeFields`, `variationItemCopyFields`, `variationLogEntryFields`, `variationLogSave`, `variationCopyDocumentIds`), online only by `offlineAvailability('variations.save')`; "New variation added" goes out through the notice writer (`variationAddedNotices`, `jobManagerUserIds`). **Photos and files** (branch `hs-pdfs-rams`; iOS `evidenceCard`, `uploadQueuedEvidence`, `removeEvidence`): the camera, the photo library or files, checked with `uploadAllowed`, up to `VARIATION_EVIDENCE_MAX_FILES`; they go up after the variation is saved (`healthSafetyFileStoragePath`) and are put on it, its copy and the log in one transaction (`variationEvidenceAddWriteFields`, `variationEvidenceKeys`); a file taken off is recorded (`variationEvidenceRemovalWriteFields`) and deleted only where `fileDeletePermission` allows (known issue #756). The name stored with a new variation and a status change is `personSignatureName`. Variations stored under a job's old id form are read too, as on the iPhone (`variationParentIdForms`). No tracker toggle | 7 | |
| A53 | Site audits (list, create details / items / preview, drafts, PDF), personal site audits | ✅ **Nothing left to build.** Not tried on a real phone yet. The hub, a job's audits with type chips, an audit with its photos, annotations and report PDF, for operatives too (`siteAuditsVisibleToViewer`, `siteAuditTypeChip`, `siteAuditListStats`, `siteAuditReferenceCode`, `siteAuditReportLayout`); a new audit on a job with Multi-add, preview, drafts and Submit, kept on the phone first and sent once, also after a time without a signal (`siteAuditWriteFields`, `siteAuditPhotoObjectPath`, `offlineAvailability("site_audit.submit")`); photos at the size both other apps send with the date along their foot (`SITE_AUDIT_PHOTO_SPEC`, `siteAuditPhotoStampText`, #693); personal audits with their PDF, kept on the phone until there is a signal like a job's (1.190.0, branch `r190-kept`) (`personalSiteAuditWriteFields`, `personalSiteAuditPdfRows`). **New** (branch `audit-photos-1184`, rulebook 1.184.0): added, taken-again and deleted photos of a saved audit are the rule's too, and the page says when a colleague took off an item that was changed here (`siteAuditEditFields` with `itemsOpened` and `itemsNow`, `siteAuditDroppedItemsText`). Before that (branch `audit-change-1183`, rulebook 1.183.0): the switch "Visible to operatives" (#695, `canSetSiteAuditVisibility`, `siteAuditVisibilityToSave`) and "Edit Site Audit" on a saved audit (#694, `canEditSiteAudit`, `siteAuditEditError`, `siteAuditEditFields`), with a signal only; nobody deletes one. Small differences: #77, #78, #696, #900, #1460, #1486 | 7 | P701, P702, P836 |
| A54 | Health & Safety (hub, library, tracking, RAMS, other, toolbox signing, issue, scheduled, sign-off tracking, uploads) | ✅ **Nothing left to build. Not tried on a real phone yet.** P471 (one shared layout for a talk's PDF) is a small difference written down as known issue #755; it does not hold this row. **Send for signatures** on a RAMS's own page (branch `rams-sign`, rulebook 1.184.0): the people list a talk has, with "Live" after "All" and those asked already left out (`ramsRecipientChoices`, `RAMS_SIGNATURE_COPY`), saved by `ramsSignatureWrite` with one id a sheet; it then stands in Tracking. An upload saves only the document, as `newRamsDocument`, `newOtherHealthSafetyDocument` and `newCompanyToolboxTalk` build it, and a RAMS's status is `ramsDocumentStatus` (known issue #706). Read again against the iPhone (branch `ready-deadlines-quals`): every empty card has its symbol and stands in the middle, the tabs have theirs, the Hub's quick actions have their arrow, "Download blank template" and "Upload your own" stand side by side, and the page of a talk the company uploaded has the "…" with "Report a problem with this file". What still differs is known issue #931. Open: which layout every app's signed talk PDF uses (known issue #755, P471, an owner question on the website's list). "Signed by … at" shows the day and the time (`savedReportTimeText`, P361 closed), and the sign page now has a test at the largest text and in dark mode (new on this branch; it runs with the joined pull request). **Search on RAMS and Other** (branch `hs-search`, rulebook 1.172.0): the iPhone's box over each list, for operatives too, each with its own text and a clear button; which documents match and the words are `healthSafetyDocumentSearch` and `HEALTH_SAFETY_DOCUMENT_SEARCH_COPY` (iOS `filteredRamsDocuments`, `filteredOtherDocuments`). **A document's own page** (branch `hs-pdfs-rams`): a tap on a RAMS or Other row opens its details with Preview, "Download / share" (any kind of file, under its own name: `fileNameSafeText`) and the report menu (`parseHealthSafetyDocument`, `savedReportTimeText`, `variationDateText`), for operatives too. **A talk's row in the Library** says its purpose, trade, "Approved" or "Draft" and "Your upload" (`toolboxTalksForJob`, `toolboxTalkTradeText`). The emulator tests run on GitHub with the joined pull request, the one that writes a real PDF file among them. Read: Tracking, RAMS, Other (`healthSafetyDocumentIds`, `mergeHealthSafetyRowCopies`, `parseHealthSafetyDocument`, `healthSafetyIssueStatus`, `safeExternalUrl`). Operative Toolbox tab and signing built (PR #292: "N toolbox talks to sign", Your talks, Sign Toolbox Talk, Signed Talk; `healthSafetySignatureWriteFields` + `arrayUnion`, `offlineAvailability`, `HEALTH_SAFETY_SIGNED_OFFLINE_LABEL`, statuses saved through `healthSafetyDocumentWriteFields`). A manager or admin signs talks issued to them from Tracking's "Assigned to me" (Sign now / View signed, "N of M operatives signed", See all), under the sign-off hero "All sent RAMS & talks" and the Tracking (N) count (branch `hs-assigned-to-me`, known issue #370). Issued talks open **Sign-off tracking** (Open, or Details on an assigned talk): the hero, Signed with the day, Awaiting with Pending; names `rosterPersonName`, trades `staffTradeLabel` (branch `hs-signoff-tracking`, known issue #371). Managers start on the **Hub** (branch `hs-hub`): Manager access, My toolbox talks (Sign now / Details, See all), Talks issued, Awaiting signatures and RAMS documents (known issue #372). **Remove** on the tracking page removes the issue and its signatures (branch `hs-remove-issue`: `healthSafetyDocumentWriteFields` with `removedIds`, `healthSafetySignatureRemovalWrites`, one transaction; known issue #373). **Issuing** (branch `issue-toolbox-talk`, rulebook 1.162.0): "Issue toolbox talk" from the Hub's quick action and the "Issue a talk" button on the empty Hub and Tracking cards: the library picker (`toolboxTalkPicker`, `toolboxTalkById`), who gets it (`toolboxTalkRecipientChoices`), now or scheduled (`toolboxScheduleDefaults`, `toolboxScheduleTime`), Sign as issuer; saved with its notices by `toolboxTalkIssueWrite`. **Send to further operatives** on Sign-off tracking (`toolboxTalkAddRecipientsWrite`). **Scheduled talks**: a fourth Hub tile, a quick action and their own page (`toolboxScheduledTalks`); a scheduled talk is no longer listed as issued or asked for before its time, nor counted for staff (`toolboxTalkAwaitingCount`, `toolboxTalkSignOffTotals`); an operative's "N toolbox talks to sign" is the rulebook's `openCount`, which leaves out what is not published yet (the owner's choice, 26 Dec 2026; known issues #260 (9), #374, #580 to #582). **Remind pending** on Sign-off tracking (branch `hs-remind-weeks`, rulebook 1.164.0: `toolboxTalkReminder`, `toolboxReminderTalkTitle`; one transaction, then a notice a person; known issue #649). An operative's talks **by week** with a chip a week, and **Overdue** there, on Tracking, the Hub and Assigned to me (`toolboxTalksToSign`, `toolboxIssueIsOverdue`, `toolboxIssueTitle`). The manager's **Library** tab (`toolboxTalkPicker`) and a talk's own page (`toolboxTalkById`, `toolboxTalkTradeText`), each with Issue (known issue #650). **Uploads** (branch `hs-uploads`): Upload RAMS and Add H&S document from the Hub and their tabs, and the company's own toolbox talk from the Hub and the Library ("Upload your own"): the file through `uploadAllowed` to `healthSafetyFileStoragePath`, then one transaction adds the new row with `healthSafetyDocumentWriteFields` (known issues #705, #706). A red cross takes **one person off a scheduled talk** (`healthSafetySignatureRemovalWrites`; known issue #707). "Preview talk" on the sign page opens a library talk as a page to read before signing (known issue #708). **A talk as a PDF** (branch `hs-pdfs-rams`; iOS `HSTalkPDFBuilder`, `HSCustomSignedTalkPDFBuilder`, `HSCustomSignedTalkView`): "View signed toolbox talk" on Sign-off tracking draws the signed talk with every signature and its day and time (a talk the company uploaded opens its signature list, and that as a PDF); "Download" on a Library talk; "Preview / download talk" before signing; "Download blank template" on the Library. Each opens in the app and shares from there. The talk is `toolboxTalkById` / `parseHealthSafetyDocument`, the times `savedReportTimeText`, the file name `fileNameSafeText`; the layout and labels are the iPhone's (known issue #755). Above 1.3× text the Hub's tiles stack one per row, where iOS keeps two columns (readability at the largest text) | 7 | P471 |
| A55 | Manage Users (lists, notices, row actions), Manage Operatives mode | ✅ **Nothing left to build. The joined pull request's tests and a review come first: if either finds something here, this row goes back to 🟡. Not tried on a real phone yet.** The search box is built (`peopleSearch`, branch `people-search`, #251). A person whose own company is another one can't be deleted from here: `userDeleteRefusal` with both companies (rulebook 1.179.0, P796, branch `people-1179`), so their long press has no Delete. Open for all three apps alike: such a person shows under their own company's Active or Inactive (#878, with the owner, after the launch), and a delete that in two rare cases takes a staff row linked to somebody else (#1020, P812, comes in rulebook 1.183.0). Where each function goes: `docs/coordinator/plans-1178/people.md`. **A delete** takes every staff row of the person, not only by email (`personRosterRowsReadPlan`, `personRosterRowBelongs`, `personRosterRowLink`; #380, P480), and tells the other administrators "Operative deleted" (`operativeDeletedNotice`; #381, P481), both branch `signed-and-deleted`, rulebook 1.178.0. Built: Manage users lists and notices (`usersMissingLevel`, `usersMissingLineManager`, `userLevelLabel`, `ghostBadgeLabel`, and the partly saved user type notice from `accountTypeSyncState` / `ACCOUNT_TYPE_OUT_OF_SYNC_MESSAGE`, branch `feature-account-type-sync-notice`, known issue #107; the pay-rate notice from `usersMissingPayRate` / `PAY_RATE_REQUIRED_MESSAGE` over the roster with its private-pay overlay, branch `a55-pay-rate-notice`). Each notice's names open Edit user for that person, as iOS `directEditUser` (branch `people-notice-names-edit`). Delete user is on Edit user (branch `manage-users-delete-user`, `userDeleteRefusal` / `userDeleteWrites` / `formerPersonRecordFields`). Each row's long-press "Delete" (branch `people-list-delete`, iOS row `.contextMenu` / `.swipeActions` "Delete", then the question and "Could not delete"): offered when the rulebook's `userDeleteRefusal` allows it (iOS `userStore.canDeleteUser`, the same rule) and online, then the same `UserDeleter` (`userDeleteRefusal`, `lineManagerChangeBlock`, `userDeleteWrites`, `formerPersonRecordFields`; iOS `UserStore.deleteUser`); the question is the rulebook's `deleteUserQuestion` (1.178.0, P483; branch `resend-and-question`), and without its answer there is Try again and no Delete. iOS opens Edit user as a sheet; Android opens it as a page (system Back closes it). Rulebook 1.125.0: each row's trade is `staffTradeLabel` (P197); "—" is not shown on a row, as iOS. **Compared with the Swift again** (branch `ready-people`): the email, or "No app login" for a ghost, under the name and the badges under the whole row; "Verified" for somebody who has set a password; Inactive in grey; `OFFLINE_ONLINE_ONLY_MESSAGE` at the top of the list while offline; "No Users Yet" with "Add First User" for whoever may add; an icon on each notice; the purple key on a row, "Send password reset email", with the "Email" alert (`editUserAccess(...).canEdit` for everybody at once, `mayEditUsers`; iOS `ManageUserRowView.keyActionButton` / `sendPasswordResetFromRow`; the app's own email, sent by the website as Edit user's, branch `leave-balance`, #783). The key is stricter than the iPhone's, which gives it for anybody who has set a password, a person marked Super Admin only to a Super Admin (`canShowPasswordResetOnRow`): so an Operatives manager has it there, not here, for an operative whose own company is another one, and an admin for the company's creator when they are not marked Super Admin. Edit user lets neither of them change those people on Android, and the key follows it. While the rulebook has no answer nobody has the key, and Try again and a pull ask again (branch `fix-people`). **The blue envelope** in the key's place (branch `resend-and-question`; iOS `ManageUserRowView.signUpActionButton`), an administrator's, for a manager or an operative who has not set a password, somebody just given app access ("No app login · Invited") too, as on the iPhone (branch `envelope-gap`, #886 (6)): their open invitation goes out again (`SignUpEmailResender`: `invitationListConstraints`, `pickOpenInvitation`, `RESEND_NO_OPEN_INVITATION_MESSAGE`), where the iPhone writes a new one each time (#685). Tests written for the joined build: `PeopleContentTest`, `PersonRowUiTest`, `ManageUsersResetControllerTest`, `PeopleFormRulesTest`, `PeopleDataTest`, `ManageUsersDeleteControllerTest`, `SignUpEmailTest`, `PeopleFinderTest`, `PeopleFindTest`, `UserDeleterTest`, `UserDeleteRulesTest`. | 6 | P812 |
| A56 | Edit user (details, role setup, leave, permissions, account actions), Change user type | ✅ **Nothing left to build. Not tried on a real phone yet.** With the owner or after the launch, and holding nothing up: which checks a new email gets (#1430), VAT and UTR of a member whose own company is another one, and Change Super Admin on your own page in a second company (#877), Active in the lists (#878), P730 and P779 (known issue #150), a delete that in two rare cases takes a staff row linked to somebody else (#1020, second part of P812), small differences in looks (#911). On since 1.128.0 (branch `people-p226-p231`, `PeopleFeatures.editUser = true`): the gate and every section are `editUserAccess` (P226, the organisation creator protected). The page: **name, employment type, employment date, day rate and previous day rates** (branch `rows-last-bits`; who may: `canWriteMemberName`, `canViewPersonPay`, `canChangePersonPay`; what is asked and written: `memberNameValidationError`, `personIdentityWrites`, `payRateRequiredError` before every Save, `applyEmploymentTypeChange`, `employmentEffectiveLabel`, `payRateChangeWrites`, `sharedDocumentPayWrite`, `payProfileWriteFieldsFromProfileWrite`; the person, their pay profile, their pay copy `operativeProfiles/{uid}` (`operativeProfileWriteFields`) and each new pay history row in one batch; the amount is stored under its one basis by `exclusiveRates`), **the camera on the person's photo** (branch `rows-last-bits`, for admins: "Profile photo" with Take Photo, Photo Library and Cancel, the square, then the upload to `profilePhotoStoragePath` and `profilePhotoWriteFields` on the person's record; who may: `editUserAccess` and `fileDeletePermission`; one code with My Profile's, `ProfilePhotoChange`), **another person's email** (branch `people-1182`, rulebook 1.182.0, P776: typed by an admin, whom `editUserAccess(...)` lets edit the person with `sections.adminMembershipWrite`; read only for anybody else and on somebody without the app; hint "name@company.com"), **your own email on your own page** (branch `own-email`, #1431: `selfEmailChangeAction`, then Firebase's link to the new address and "Check your email" with `selfEmailChangeSentMessage`; after signing in with it `signInEmailSyncWrites`), **the mobile number** (branch `rows-people`: typed by whoever `editUserAccess(...).canEdit` lets edit the person, hint "Optional", no row on somebody without the app). A changed name, email or mobile asks `personIdentityWrites`: it says what changes on the person's record and on every other document (the company's claim on the address, the name on the other accounts and the Operatives and Managers rows on the address they have after the save, this company's own name for them) or refuses; all of it goes in the one batch of the save. Who is on the address is read from the server first; unread, nothing is saved and the page says so. Then their own Operatives row by `linkedRosterRowFor` (found on the old address too) / `linkedRosterRowProfileFields`, RULEBOOK §11, line managers, allowance switch, VAT / UTR (then the old copies off that person's `users/{uid}`, known issue #718), Active, permissions (`permissionToggleRows`, `permissionsWriteMap`, `userProfileWriteFields`; only the toggles that changed are sent, branch `profile-saves-bell`, known issue #717), Change user type (`accountTypeChangeWrites`), Deactivate / Reactivate (`lineManagerChangeBlock`, `userActiveWrites`, `jobManagerRemovalWrites`). Delete user (branch `manage-users-delete-user`): the iPhone row, the rulebook's "Delete user?" (`deleteUserQuestion`, 1.178.0, branch `resend-and-question`; what happens to their bookings, 1.181.0, branch `pay-1181`: without its answer there is Try again and no Delete), refusal from `userDeleteRefusal`, writes from `userDeleteWrites` in NonCancellable; it takes every staff row of the person, not only by email (`personRosterRowsReadPlan`, `personRosterRowBelongs`, `personRosterRowLink`; #380, P480), and tells the other administrators "Operative deleted" (`operativeDeletedNotice`; #381, P481), both branch `signed-and-deleted`, rulebook 1.178.0. The row shows to whoever `userDeleteRefusal` lets delete the person, on the read only page too, as on the iPhone (branch `known-gaps`, known issue #462). The Super Admin card and wording are `editUserAccess(...).targetIsSuperAdmin` (1.147.0, P282, the creator included). **A member whose own account names another company opens too** (branch `home-company-edit`, known issue #734 fixed), as on the website and the iPhone: an admin edits, others view. This company's name, line manager, user type and Active are changed there (`personIdentityWrites`, `orgLineManagerEditTarget`, `accountTypeChangeWrites`, `userActiveWrites`); Active is what their membership of this company says (`organizationMemberActive`); a toggle, the trade, a leave setting, the mobile number or the photo is refused in the rulebook's words (`homeCompanyEditRefusal`, 1.174.0, 1.179.0), the photo before its upload. Their pay is on the page (branch `pay-1181`, rulebook 1.181.0, P811): with private pay on here it starts from this company's own record, never their own company's rate (`payEditorStartingValues` with `organizationId`), only this company's records are written, and a new name or line manager is saved without a rate (`payRateRequiredError` with both companies and what the page opened with); with it off no rate shows and the same sentence stands in its place (1.184.0, branch `staff-entry`). Delete user is not there (`userDeleteRefusal` with both companies). Their Operatives entry here takes neither the pay nor the status of their account (`linkedRosterRowProfileFields` with both companies and `activeHere`), and Change Super Admin doesn't list them (`superAdminSuccessors`): branch `people-1179`, P796. The Qualifications row opens the editor. Account actions (branch `rows-people-overtime`, iOS `actionsChromeSection`): **Send password reset** (the app's own email, sent by the website, once they have a password: branch `leave-balance`, #783; the small line under it, "Email a password reset link to this user", is the website's, the iPhone has none), **Resend sign-up email** in its place for somebody who has not set a password (branch `resend-and-question`; "Resend verification email" for an administrator; iOS `resendVerificationEmail`): their open invitation goes out again (`SignUpEmailResender`: `invitationListConstraints`, `pickOpenInvitation`, `RESEND_NO_OPEN_INVITATION_MESSAGE`; #685), **Annual leave report** for a manager or operative, and **Give app access** to a ghost (`canUpgradeGhost`, `ghostUpgradeRefusalMessage`, `ghostUpgradeWrites`: the person's record, the invitation and the email claim in one batch, then the set-up email; iOS `UserStore.giveGhostAppAccess`). **Change Super Admin** (branch `profile-settings`, rulebook 1.170.0) on the Super Admin's own page: the row, the people who may take over and "Change Super Admin?" as on the iPhone; `canChangeSuperAdmin`, `superAdminSuccessors`, `SUPER_ADMIN_SUCCESSOR_EMPTY`, then `superAdminTransferWrites` in one transaction, which is never kept on the phone to land later. The rulebook also offers it to the company's creator whose record is not marked Super Admin, where the iPhone looks only at the mark. **Compared with the Swift again** (branch `ready-people`): Save and the reason it is off stay at the foot of the screen; a tap on a permission's name shows what it is and only the switch changes it; a locked switch says why (the row's note, the administrators' message, or "… is always on for managers."); "Loading pay…" with Save off until the pay is read; the header chips' icons, each permission's own icon and colour (Add user's rows take them too), sizes and spacing. Tests written for the joined build: `EditUserContentTest`, `UserEditorHomeCompanyTest`, `UserEditorPayTest`, `UserEditorIdentityTest`, `PersonIdentityRulesTest`, `OwnEmailChangeTest`, `OwnEmailRulesTest`, `UserEditorRulesEmulatorTest`, `LinkedRowCopierTest`, `ProfilePhotoSaverTest`, `EditUserControllerTest`, `UserEditRulesTest`, `PeopleDataTest`. | 6 | P730, P779, P812 |
| A57 | Add user wizard (4 steps, ghosts) | ✅ invites and ghosts on since 1.128.0 (branch `people-p226-p231`): the 4 steps (type, details, access, review), ghosts (`ghostAddFormRows`, `ghostToggleVisible`, `ghostCreateError`, `ghostCreateWrites`), the duplicate-name warning (`usersWithSameName`, `rosterStatusLabel`), line managers (`lineManagerCandidates`, `lineManagerRequiredError`, `addUserDefaultLineManagers`), leave (`leaveYearEndMonth`, `validateLeaveYearMonths`, `addUserLeaveDays`), pay (`payRateRequiredError`, `canChangePersonPay`), the details check (`inviteDetailsError`), the trade picker (`STAFF_TRADE_TYPES`, `staffTradeComplete`, shown by `inviteNeedsTrade`, 1.147.0 P285), the invite (`invitationCreateFields`, `resolveInviteEmailClaim`, `permissionsWriteMap`, `invitePlaceholderUserCreateFields`, the `sendEmail` set-up email) and the admins' notice (`operativeCreatedNotices`). Since branch `rows-people-overtime`: the suggestions while typing an "Other" trade, from a fixed list and the trades typed on this phone before (iOS `TradeTypeInventory`: the same 24 trades, kept on the phone, not a rule), the trade on the Review step, and **a set-up email that did not go can be sent again** from the last page (the same invitation, `sendEmail`). "Create operative from Home" is not on the iPhone's Home either. **The four steps were read line by line against `AddUserView.swift`** and made the same: Cancel, the title and "Step 1 of 4" in the bar, the header's chips with the trade, Back and Next in a bar that stays at the bottom, "Trade type *" under the employment type, VAT and UTR side by side, a module's description opened by a tap and "Included" on one that is locked on, both months of the leave year (`leaveYearEndMonth`) with the iPhone's words, and Review's rows, short months and ticks and crosses. **Somebody invited on a deleted person's email** (branch `link-former`; as the website, the iPhone does not ask): an admin is asked first, "Link their old records" or "Keep separate" (`formerPeopleForEmail` over `deletedPeople`, `formerPersonLinkOfferMessage`); linking adds the old ids to the new person's own document after the invitation (`formerPersonLinkWriteFields`; no booking is written), less an id a colleague goes by since (rulebook 1.187.0: every account of the company is read from the server first, and unless all of them could be, nothing is linked). When colleagues go by all of them now, nothing is written and nothing is said, as on the website; when the link failed, `FORMER_PERSON_LINK_FAILED_NOTE` is said on the last page with a button to do it again, or over the app when the page has closed (`LateRefusals`, which says nothing of one company while another is open); from the invitation on, leaving the page or the company stops nothing. Differences: known issue #151 | 6 | — |
| A59 | Qualifications (editor, organisation library, picker, My qualifications) | ✅ **Nothing left to build. Not tried on a real phone yet.** Both questions that stood with the owner are answered (25 Dec, as the iPhone does) and built: a manager who can't change pay adds somebody's first qualification with the pay left out (#864, branch `first-qualification`), and a staff entry stored under an earlier login, linked to the person or on another email of theirs opens (#658, branch `staff-entry`, rulebook 1.184.0: `qualificationRowPlan` with `formerUserIds` and every account of the company), never a colleague's on a shared email. The company's ready-made library is filled on Android too (#659; branch `starter-library`, rulebook 1.178.0: `starterQualificationWrites`, iOS `seedStarterQualificationLibraryIfEmpty`): when somebody `canManageOrganisationQualifications` allows opens the organisation's list or a person's qualifications, the entries the server does not have are made, each only if it is still missing when it is written; an empty library stays on its loading state meanwhile, for ten seconds at most (a slower fill goes on behind the empty page), nobody else's phone writes any, and a fill that did not work is not said. To know, no question: #932 (a deleted starter entry comes back, as on web and the iPhone). Read again line by line against the iPhone (branch `ready-deadlines-quals`): a library row has its arrow for whoever may change it, Save on My Qualifications is there from the start and greyed until something changes, and the picker has its hint under the chips and the blue plus. Built: the editor for your own (My Qualifications) and for anyone you may edit (Edit user → Qualifications): add from the picker (chips and search), remove, expiry date, certificate photo or PDF upload, view and remove; the organisation library with chips and search, and for whoever keeps it adding, renaming and deleting an entry in the iPhone's form ("Add", "Create New Qualification" while it is empty, and a tap on a row; branch `profile-settings`, rulebook 1.169.0: `qualificationNameCheck`, `qualificationLibraryWrite`) (`personQualifications`, `mergeOperativeQualificationWrite`, `withQualificationExpiry`, `removedQualificationCertificateIds`, `mergeQualificationCertificateUrls`, `parseQualificationDocument`, `qualificationSearchRecordFromItem`, `rankQualificationRecords`, `qualificationLibraryFilterChips`, `qualificationCertificateStoragePath`). Branch `close-quals-deadlines`: the menu's page is the iPhone's hub, with "Organisation Qualifications" and "My Qualifications" for whoever `canManageOrganisationQualifications` allows and My Qualifications alone for everybody else; Filter on a person's list; "Report a problem with this file" on somebody else's certificate (surface `qualification_certificate`). Whoever keeps the library also has the iPhone's "Add" inside the picker, with the same form (branch `qualifications-rest`). Somebody with no staff profile starts with an empty list, and the first save by a manager or an admin makes their `operatives` row (#658, branch `qualifications-rest`: `qualificationRowPlan`, `operativeRowDuplicateOf`, `qualificationRowCreateDocument`, with pay left out while private pay is on); anybody else sees "Profile not linked" with the rulebook's words (#864: whom the server lets make one). The emulator tests run on GitHub; the ones of branches `ready-deadlines-quals` and `starter-library` have not run yet | 6 | — |
| A58 | Managers tab, Operatives tab, user profile summary | ✅ **Built whole** (branch `people-search`, rulebook 1.178.0; it counts once that branch is green and reviewed). The search box and the filter sheets, the last parts missing (#251, P350): Operatives has the box, "No matches for “…”" and the filter (First Name, Surname, Email, Start Date, Qualifications, Day Rate), Managers its filter (First Name, Surname, Email, Mobile Number): `peopleSearch`, `peopleFilter`, `PEOPLE_FILTER_SHEETS`, `peopleFilterLine` through `PeopleFinder` (no iOS wrapper yet: `ManageOperativesSearch`, `operativeUserPassesTextFilter`, `ManagersView.filteredManagers`). Start dates and qualifications are the person's own `operatives` rows (`operativeRowsForPerson`, `personQualifications`; of several, the start date is `preferredOperativeRow`'s, or another of theirs when that one has none), read as days of the company. Day Rate looks only at people whose pay `canViewPersonPay` (`profile`) lets the viewer see (`readStoredRates` after `personPayProfile`, `overlayPayProfile`, `organizationPayPerson`); nobody else's is read. With no answer from the rules the box, tabs and counts stay and the list says so, never everybody. An Active or Inactive Operatives row's long press has Delete, after the rulebook's question (`deleteUserQuestion`, #910; the iPhone swipes). On purpose unlike the iPhone: the line "Filter: …" with Clear also stands over an empty list and on Pending, so a filter can always be seen and taken off. Built: Managers and Operatives tabs (`rosterListFor`, `rosterSegment`, `canManageOperatives`), a person's page with line manager (`lineManagerSummary`), pay only when `canViewPersonPay` allows, qualifications (`operativeRowsForPerson`, `personQualifications`, `qualificationExpiryRows`). Pull to refresh (branch `feature-pull-to-refresh`, known issue #90): Managers, Operatives and Manage users keep their listeners (iOS `loadOrganizationUsers()`); a pull sends what is waiting (online only). Rulebook 1.125.0: the trade on rows and the profile is `staffTradeLabel` (P197; iOS `StaffTradeType.displayLabel`, the same answer). The profile and Edit user headers show the person's photo (`safeExternalUrl` of `profilePhotoURL`, iOS `ProfilePhotoAvatar`), initials until it loads (branch `people-profile-photo`). A photo or logo that fails to load is tried again after 5, 30 and 120 seconds and whenever the app comes back to the front, and one already loaded shows at once on the next page (branch `known-gaps`, `loadPhotoWithRetries`, `RecentPhotos`; iOS `ProfilePhotoAvatar`, `ProfilePhotoAvatarCache`; Android keeps it by its link, which a new upload always changes). A photo or logo whose stored link no longer opens is asked for once more from Storage, and the link that opened is used from then on (branch `ready-people`, `currentStorageLink`, `PhotoLinks`; iOS `ProfilePhotoAvatar.load`; the stored link is not changed). **Compared with the Swift again** (branch `ready-people`): an Operatives row shows the name, email, ghost badge, and a pill only for a pending or inactive person; a Managers row also the trade, phone and a pill for everybody; the avatar is grey for somebody not active; the loading words; the summary's sizes, icons and spacing. Tests written for the joined build: `PeopleContentTest`, `PeopleDataTest`, `PeopleRulesTest`, `PeopleFinderTest`, `PeopleFindTest`, `PersonRowUiTest`, `RemotePhotoRetryTest`. | 6 | P350 |
| A62 | Annual leave: Team (hero, waiting for you, decisions, team calendar, your team) | ✅ everything on the iPhone's page is built; screen tests pass here; the emulator tests run on GitHub with the joined pull request; not tried on a real phone yet. **The other line managers are told (rulebook 1.169.0, P664; branch `leave-peers`):** after any of the four decisions the person's other active line managers get the "Line manager update" line, never the decider and never the person (one line for each person's leave, also when two are off on the same dates: known issue #851, rulebook 1.178.0): `leaveDecisionPeerNotices` gives the whole rows (words, ids, who), as the iPhone's `notifyPeerLineManagers` → `NotificationService.notifyLineManagerPeerAction` writes them; both names are `personSignatureName`. It is sent on its own: neither this notice nor the person's own can stop the other, and neither undoes the decision. **The allowance with this year's adjustments in it (1.170.0, P676):** a row says "of 27 left" and a request card "Remaining after" for somebody with an adjustment too (`annualLeaveBalance`'s `allowance`; iPhone `AnnualLeavePolicy` `entitlementDays`). **Rulebook 1.144.0 (P20, branch `leave-team-144`):** the hero names the organisation's leave year (`leaveYearLabel`) and shows who is away today and the ring with "3 soon" (`teamLeaveSoon`, `TEAM_LEAVE_SOON_DAYS`: the Team list's own people, each with every id their leave is filed under, `bookingIdsForAccount`); each "Waiting for you" card has its days (its `leaveRowsForPerson` row), the half day, the day count (`leaveDaysText`) and "Also off: …" (`leaveAlsoOff`), and its "Cancellation" tag from the row's status; next year's bank holidays are loaded for leave that runs into it; every day of the team calendar is `leaveCalendarDayColour`'s colour (one, two or more, the amber ring while any is a request, bank holiday with the iPhone's dot, weekend), an opened day is named "Mon 8 Dec" and the legend is the iPhone's six entries. Where the iPhone's own Swift answer differs: #482. Tab shown by `annualLeaveTeamTabVisible`, waiting count and list (`leaveDecisionQueue`) as iOS `teamRequestCard` (initials, name, violet "Cancellation" tag, dates and day count from `leaveDaysInRange` in a soft box, amber / violet stripe), your team (`annualLeaveTeamPeople`), empty text. team hero (away today, waiting, people) and "Who is off, and when" calendar with day summary and bank holidays. **Decisions (wave 4, branch `leave-decisions`; rulebook 1.131.0, branch `leave-decisions-1.131.0`):** Approve, Decline (iOS's "Decline request" sheet, optional reason), Approve Cancellation (the record is removed) and Keep Booking (`holidayCancellationRefusalWriteFields`) on each "Waiting for you" card, as `leaveDecisionActions(viewer, record, roster)` offers them (no Kotlin check of the record), online only by `offlineAvailability('approvals.annual_leave')`; written in one transaction that reads the record again and asks `leaveDecisionActions`, then `holidayDecisionWriteFields` + `HOLIDAY_DECISION_SERVER_TIME_FIELDS` + write metadata, the refusal, or the delete; the requester told with `holidayDecisionNotice` (`holidayDecisionRecipients`). **Search, order, trade and balances (branch `leave-company-settings`, rulebook 1.152.0):** each person's row is `annualLeaveTeamPersonRow` (name, trade), searched, ordered and filtered by `annualLeaveTeamFilter` with `annualLeaveTeamTrades`, the empty words `annualLeaveTeamEmptyMessage`; the days left (or taken) on each row, "Remaining after" on a waiting card (`leaveRemainingAfterText`) and the three figures at the top with "Days booked" (`teamLeaveHero`) come from everybody's `annualLeaveBalance`, read only while the Team page is open, in two listeners; one person's refused read leaves only their figure out. Where it still differs from the iPhone: known issues #46, #203, #482, #661, #850. | 2 read, 4 decide | — |
| A63 | Person leave calendar, adjustments, half-day editor | ✅ everything on the iPhone's page is built; screen tests pass here; the emulator tests run on GitHub with the joined pull request; not tried on a real phone yet. A decision made here tells the person's other line managers as on the Team page (`leaveDecisionPeerNotices`, rulebook 1.169.0, P664; branch `leave-peers`), and the "Allowance" tile and the ring are there in a year with adjustments too (`annualLeaveBalance`'s `allowance`, 1.170.0, P676). Small differences written down: #28, #190, #203, #310, #483, #850. **Lists (rulebook 1.144.0, P20; branch `leave-team-144`):** "Booked annual leave" and "Pending requests" above the calendar and "Upcoming booked annual leave" under it are `leavePersonPageLists`' (branch `leave-company-settings`, 1.152.0), titles, empty words and status words too, with "Remove" on the booked and upcoming rows the viewer may decide (`canDecideLeave`, the same confirm as the day panel); under them every record of the person with its year, in the rulebook's slot and status words, colour and day count (`leaveRowsForPerson`, `leaveDaysText`); each day's colour is `leaveCalendarDayColour`'s, an opened day drawn as the iPhone's. Differences from the iPhone's own lists: #483. Opened from "Your team" (only people `annualLeaveTeamPeople` lists), month calendar (`leaveDayKind`), the person's records with days and status (`leaveRecordsForAccount`, `leaveDaysInRange`), with the region's bank holidays (branch `fix-leave-bank-holidays-and-notes`, known issue #95: `bankHolidaysForRegion` for the month's and the records' years, for the month's year and each record's first and last day's years, marked on the calendar and not counted as leave; shown at once and counted again as they arrive, as iOS; a notice when they could not be loaded), link to the report for accounts `canViewAnnualLeaveAdjustments` allows. Balance hero (branch `a63-team-leave-balance`, iOS `AnnualLeaveBalanceHero` with "Awaiting approval"): My leave's hero and data path for the person (`annualLeaveBalance`, `annualLeaveBalanceNotes`, `annualLeaveBankHolidayRange`, `annualLeaveEmploymentInput` from their pay record, `parseAnnualLeaveAdjustmentDocument` only when `canViewAnnualLeaveAdjustments` allows, the person's users row with the organisation's leave defaults); the same figures for a line manager and an admin, the notes name the employment type only when `canViewPersonPay` (profile) allows (an admin yes, a line manager no); a catalogue person with no account (admins) is counted with no type (self-employed) and nothing of an account read; hidden with a notice without the bank holidays or the adjustments (#15); a pay record that could not be read is counted as the website and the iPhone count it, `payProfileRead` false (branch `leave-balance`, #30). Adjustments card, read only (branch `a63-leave-adjustments-card`, iOS `AnnualLeaveAdjustmentsCard`): under the hero on the person's page with who made each (`showAuthor: true`) and on My leave without (`showAuthor: false`); every word one rulebook answer, `annualLeaveAdjustmentsCard` (P50, branch `leave-adjustments-p50`): exactly this leave year's rows, oldest first, amount (red by the rule's `negative`), reason or "No reason given", caption (the organisation's day or "Saving…", " · by {name}" when shown; iOS still uses the phone's zone and locale), "Kept, but not counted…" without a paid allowance; no card with no rows or when `canViewAnnualLeaveAdjustments` does not allow (known issue #28). Adjustment form (branch `leave-adjustment-form`, iOS `AnnualLeaveAdjustmentForm`, `addAnnualLeaveAdjustment`, `notifyAnnualLeaveAdjusted`): under the hero for an account when `canAdjustAnnualLeave` allows and the balance has a paid allowance; the note `ANNUAL_LEAVE_ADJUSTMENT_NOTE`, Add / Take off, half-day stepper, the label `annualLeaveAdjustmentLabel`, "Remaining becomes" from `annualLeaveBalance` with the new adjustment added, checks `annualLeaveAdjustmentValidationError`, fields `annualLeaveAdjustmentCreateFields` (this leave year only), written new with `createdAt` the server time and write metadata; online only by `offlineAvailability('annual_leave.adjust')` (`OFFLINE_ACTIONS` since 1.131.0); every admin but the writer told (`annualLeaveAdjustedNotices`, 1.131.0 P281: the rows whole, reason inbox only); the form's words `ANNUAL_LEAVE_ADJUSTMENT_COPY`, title `annualLeaveAdjustmentTitle`, steps `ANNUAL_LEAVE_ADJUSTMENT_STEP_DAYS` / `_MIN_DAYS` / `_MAX_DAYS`, "Remaining becomes" `annualLeaveAdjustmentPreview`, "Success" / `annualLeaveAdjustmentSuccessMessage` (held for sync: `PENDING_SYNC_MESSAGE`; a late refusal: the app's "Change not saved" alert; known issue #190). **Pending-day panel (branch `leave-decisions`, iOS `requestPanel`):** a tapped pending day shows "Pending request", the day and slot, and Approve / Decline when the rulebook offers this viewer a request decision (`leaveDecisionActions`, which asks `leaveDecisionRequester` + `canDecideLeave`), else "This request goes to the people who approve this person's leave."; the same writes as A62, iOS's "Request approved." / "Request declined." toast. **Book and change panels (branch `leave-book-for-person`, iOS `bookPanel` / `changePanel`):** a free working day opens "Book annual leave for {name}" with Full day / AM / PM and "Confirm annual leave booking", an approved day "Change approved booking" ("{day} · currently AM") and "Confirm annual leave booking change" (off on the stored slot), each confirmed in iOS's alert and answered with iOS's "Success" / "Error"; a weekend or bank holiday says why it cannot be booked. Who: `canBookLeaveFor` (iOS `CanonicalBusinessEngine.canBookLeaveFor` / `canDecideLeave`; else iOS's "Only this person's line manager or an admin…" and the button off); online only by `offlineAvailability('annual_leave.book_for_other')`; a booking is `leaveRequestCheck` (a day already taken), `holidayRequestRanges` + `holidayRequestCreateDocument` approved by the viewer with write metadata; a change `holidaySlotChangeWriteFields`, a partial update. **Remove and notices (branch `leave-remove-other`, rulebook 1.137.0 P410, P411; iOS `changePanel`, `removeApprovedBooking`):** an approved day whose record the viewer may decide (`canDecideLeave` on `leaveDecisionRequester`) shows the red "Remove this annual leave day", asked in "Remove annual leave?" (Keep it / Remove) and answered "Success" / "Annual leave deleted." (`OTHER_LEAVE_REMOVE_COPY`); online only (`offlineAvailability('annual_leave.remove_for_other')`, the iPhone queued it); one transaction that reads the stored record, asks `canDecideLeave` on it and deletes it, so it is confirmed by the server or not done. A booking, a slot change and a removal tell the person once the server has the change (a book or change Firestore holds past its wait tells them when it lands, never when refused) (`holidayDecisionRecipients`, then `holidayBookedForYouNotice` / `holidayCancelledByManagerNotice`, named by `noticePersonName`), written as every other notice (`notificationCreateDocument`); leave booked for an account carries its catalogue row (`leaveOperativeRowIdForAccount`). Remaining differences: known issue #310. The header says "Operative · email" and has the trade pill (`annualLeaveTeamPersonRow`); the requester told of a decision (`holidayDecisionNotice`, #184 fixed) | 4 | — |
| A61 | Annual leave: My leave (balance hero, calendar, book time off, upcoming, requests) | ✅ every section built and compared with the iPhone line by line (branch `close-people`); screen tests pass here; the emulator tests run on GitHub with the joined pull request; not tried on a real phone yet. **The "Allowance" tile in a leave year with adjustments** (rulebook 1.170.0, P676; branch `leave-peers`): always shown with an allowance, as on the iPhone, from `annualLeaveBalance`'s `allowance` (the allowance with the year's adjustments in it; iPhone `AnnualLeavePolicy` `entitlementDays`, added up in Swift); the ring is drawn out of that same figure and Kotlin no longer works out a total. Leave that could not be read says "Some annual leave data could not be synced" with Retry, as the iPhone; under that card the balance and "Nothing is waiting…" still show from what the phone holds, also as the iPhone: **"Upcoming leave" and "Your requests" (rulebook 1.144.0, P20; branch `leave-lists-144`)** are `leaveRowsForPerson`'s lists (`upcoming`; `requests`, then `declined`), each row's title, slot, status word and colour the rulebook's, with the iPhone's headings and empty sentences, the violet "Cancellation pending manager approval" line, and Remove / Request cancellation under Upcoming only; each calendar day's colour is `leaveCalendarDayColour`'s (bank holiday, then leave, then weekend) with the iPhone's Mon to Sun heads. The iPhone still works all of this out in Swift; where its answer differs is #481. Balance hero with its ring (taken and waiting out of the year's whole allowance, the days taken in the middle; branch `close-people`) and the adjustments card (`annualLeaveBalance`, `annualLeaveBalanceNotes`, `annualLeaveAdjustmentLabel`, `annualLeaveAdjustmentsCard`: iOS `AnnualLeaveAdjustmentsCard` from one rulebook answer, P50 shipped, branch `leave-adjustments-p50`), calendar (`leaveDayKind`) with bank holidays (`bankHolidaysForRegion`), the decision note on each row (`leaveDecisionNoteText`, "Manager note: …", 1.133.0 P159), pull to refresh (known issue #90). Book time off (S3, branch `book-time-off-s3`; `leaveRequestCheck`, `holidayRequestRanges`, `holidayRequestCreateDocument`, `leavePicksSummary` P199, approvers told through S2's notices with `leaveRequesterName` P189 a). **Own leave changes (web P57, rulebook 1.124.0; branch `own-leave-cancel-slot-p57`)**: the half-day slot editor ("Update booking": `leaveSlotIncreaseCheck`, then `holidaySlotChangeWriteFields`) is on; "Request cancellation" (`holidayCancellationRequestWriteFields`, approvers told with `holidayRequestNotice` `cancellation: true`) is on where `ownLeaveRowAction(record, { selfBooks })` answers `requestCancellation` (rulebook 1.131.0, P272; branch `leave-decisions-1.131.0`). Both online only as `offlineAvailability('annual_leave.cancel_request')` / `('annual_leave.change_slot')` say; iOS twins none yet (Swift `HolidayStore.requestCancellation`, `HalfDayHolidayBookingEditorSheet`, `AnnualLeavePolicy.validateTimeSlotIncreaseAgainstAllowance`). **Remove (rulebook 1.133.0, P300; branch `own-leave-remove`)**: a self-booker's "Remove" where `ownLeaveRowAction(record, { selfBooks, todayDayKey })` answers `remove` (the organisation's today), "Remove this booking?" in `OWN_LEAVE_REMOVE_COPY`, a bare delete allowed offline (`annual_leave.remove_own`), then `ownLeaveRemoveOutcomeText` in the toast; iOS twins `CanonicalBusinessEngine.ownLeaveRowAction` / `ownLeaveRemoveCopy` / `ownLeaveRemoveOutcomeText` (`Rulebook+OwnLeave.swift`). Differences: known issues #182, #203, #382, #481. | 2 read, 3 write | — |
| A60 | Line managers picker, sensitive fields, trade type section | ✅ On since 1.128.0 (branch `people-p226-p231`): the line managers picker (`lineManagerCandidates`, `lineManagerSelectedIds`, `lineManagerOptions`; saved with `memberLineManagerWriteFields` / `orgLineManagerEditTarget`), VAT / UTR (`sensitiveProfileWriteFields`, "Held by admin"), each shown as `editUserAccess` says. **Trade type** (1.146.0, P303, branch `trade-payrun-logo-146`): whoever `editUserAccess(...).sections.trade` allows, a ghost included, picks it from `staffTradeTypes` as iOS `tradeTypePickSection` ("Trade type", the list, "Enter trade name" for Other; another trade drops Other's words); anyone else sees it read only (`staffTradeLabel`). Save checks a changed trade with `editUserTradeError` (`EDIT_USER_TRADE_REQUIRED_MESSAGE`, on the Save tap as iOS), writes it with `userProfileWriteFields`. After every save that wrote the profile or Active (review of #372), the person's own roster row follows the record as saved (`linkedRosterRowFor`, `linkedRosterRowProfileFields` as staff, §11); a copy that does not go through says so and Save tries it again. Since branch `rows-people-overtime` each person in the line managers picker shows their email, and a tax number taken back with Undo is masked again, as on the iPhone. The VAT and UTR rows were read line by line against `billingDetailsCard`, `taxIdRow` and `SensitiveFieldEditor`; one difference, on purpose: numbers that could not be read say so and cannot be typed over (known issue #718), where the iPhone shows blank fields. The box for an "Other" trade has no suggestions here, as on the iPhone (they are in Add user). One more difference kept: known issue #687. When the person was saved but their own Operatives entry was not, the page stays open and says so in the rulebook's words (`profileSaveStepFailedText`, 1.159.0), where the iPhone says nothing. Known issue #150 | 6 | — |
| A64 | Annual leave report, entitlement editor | ✅ built and compared with the iPhone line by line (branches `rows-settings-rest`, `rows-people-overtime`, `close-quals-deadlines`); the emulator tests run on GitHub with the joined pull request; not tried on a real phone yet. **Entitlement editor** on Edit user, for whoever the rulebook gives the allowance section: days per year (`addUserLeaveDays`), the 12-month leave year (`leaveYearEndMonth` / `leaveYearStartMonth`, `validateLeaveYearMonths`), carry over, "Remaining this leave year" (the balance of their leave page, `annualLeaveBalance` and `leaveDaysText`; since branch `close-quals-deadlines` also on your own page and for a pending or inactive person, when `canViewAnnualLeaveAdjustments` allows) and, for admins as on the iPhone, the start date. Only what was changed is written (`userProfileWriteFields`). **Report**, read only as on the iPhone, compared with `HolidayReportView` line by line (24 Dec): the bar's title, the person and their email, year pills (`leaveReportYears` from `leaveReportFirstDayKey` over `annualLeaveReportYearMonths`, `annualLeaveEmploymentInput`), the year's total and approved rows (`leaveReportRows`, `leaveDaysText`) with its bank holidays (#95), for whoever `canViewAnnualLeaveAdjustments` allows; opened from the person's leave page and, for admins as on the iPhone, from Edit user. What still differs is #740; P734 would only move two answers all three apps give in their own code into the rulebook, and nobody misses anything without it | 6 | P734 |
| A65 | Timesheets landing, My Timesheets hub, own timesheet, sign, money entry | ✅ **Every part of the iPhone's screens is here** [Certain from the code; its tests passed on GitHub on 30 Dec 2026, #504]. What differs is written as known issues. With the owner: the line manager's changed days in the adjustments card, without which the card is not shown on such a sheet (#401), a total without a signal (#401), pay runs from before the company joined (#836) and, for somebody whose login was replaced, which of two timesheets of one pay run is listed when the two were stored at different moments (#819). With web: Add, Edit and Delete on a self-signed sheet that was exported (#643, P661). Not tried on a phone yet. Timesheets landing and My Timesheets (`timesheetListBucket`, `timesheetVersionsForPeriod`, `timesheetRevisionLabel`), one timesheet with its signed and exported state (`parseTimesheetStatusFields`, `isTimesheetOperativeSigned`, `isTimesheetManagerSigned`, `isTimesheetExported`), ids from `timesheetDocumentId`. The person's own sheet now shows its labour lines, totals and "changed since signed" note, read only (branch `timesheets-own-sign`: `timesheetPayrollLines`, `signedTimesheetChangeForPeriod`, `timesheetTotals`, `timesheetLineDisplayOrder`, `timesheetLineDisplay`, `timesheetSnapshotReady`, `liveDayRateOvertimeText`, `payrollLineReview`, `rateHistoryQueryPlan`, `parsePayRateHistoryDocuments`, `parsePayrollTimePolicyState`, `timesheetLineIsEmptyStandardPart`, `personIdSet`; built, not device-tested). The person can sign it (branch `own-timesheet-sign`, rulebook 1.161.0: `timesheetOwnerSignNext`, `timesheetSnapshotStep`, `timesheetSignedSnapshot`, `timesheetSavePlan`, `signedTimesheetActions`, `timesheetRevisionDraftState`, `timesheetReviewerChangesForPerson`, `timesheetSubmittedRecipients`, `timesheetSubmittedNotice`, `personPayProfileIds`, `personPayProfile`): the note, "Continue to sign" / "Review and sign again", the Sign Timesheet page and the signed state, online only, with the notice to the line manager; built, not device-tested (known issues #573, #574, #575). They can add, change and delete price work, expenses and, after the line manager signed, late extras, with evidence (branch `own-timesheet-entries`: `timesheetOwnerCanAddExtras`, `timesheetOwnerCanAddLateExtras`, `canEditTimesheetEntry`, `timesheetEntryChangeWarning`, `timesheetEntryDraft`, `timesheetOwnerEntriesNext`, `timesheetSavePlan`, `timesheetLateExtraLabel`, `timesheetLateExtraSignedAmount`, `agreedManagerSuggestions`, `jobNumberSuggestions`, `payeClaimEvidencePath`, `timesheetEntryEvidenceToDelete`; online only), and the line manager's changes show on the lines, the extras and the total (`timesheetLineAmountShown`, `timesheetTotalsShown`, `timesheetEntryListTitles`); built, not device-tested (known issues #641, #643). **Cards** (branch `timesheet-lists`): whose turn it is (`timesheetNextStep`, iOS `TimesheetNextStepCard`), "Changed since you signed" (`signedTimesheetChangeDetails`), "Changed by your line manager" (`timesheetReviewerChangesForPerson`), the pay run's earlier versions (`timesheetEarlierVersions`, `timesheetRevisionDue`), the leave of the pay run with its times (`timesheetLeaveLines`, `leaveHalfDayWindows`) and every payment run with its payout and the company's note (as web and the iPhone list them, branch `ready-pay`; `parseInvoicing`, `paymentRunScheduleRows`, `capitalizeTimesheetWeekday`); the sheet never waits for them. My Timesheets, price work and expenses read under every id the person goes by; an old login, a second one or an Operatives row the rules refuse is no rows, never a page that could not load (web `personTimesheetDocs`, `listenPersonPayeClaims`; `timesheetLookupPlan` is not in the packed script). **Correct this timesheet** (branch `own-sheet-rest`, #699): the status card's one entry makes the update to an exported sheet, which the person signs as any other, or adds late extras, or says whom to ask (`timesheetCorrectionOption`, `canCreateTimesheetRevision`, `timesheetLatestVersion`, `timesheetRevisionCreateFields`; iOS `MyTimesheetView.createRevisionAndOpen`). **Note to manager** (same branch, #642): saved as it is typed, one save per pause (`timesheetOwnerEntriesNext`, `timesheetSavePlan`, `timesheetSignaturesFrozen`, `timesheetRevisionDraftState`; known issue #779). **Past pay runs** (branch `past-runs`): My Timesheets lists every run before this one, opened yet or not, in the iPhone's order and words (`selectableTimesheetPaymentRunPeriods`, iOS `TimesheetPayrollPolicy.selectablePayPeriods`; known issues #836, #838), and a run nobody opened opens as the person's own sheet to check and sign. A run where the person was PAYE on every day is left out (`showsMyTimesheets`, known issue #836), and a signed sheet whose bookings changed says so with the yellow triangle and is under Pending (`payrunSnapshotBookingChanges`, `timesheetListBucket`, `signedTimesheetActions`, `timesheetRevisionDue`). The landing's My Timesheets button has that triangle too (iOS `ownSheetTriangleMessage`). **Signing the figures seen** (branch `ready-1167`, rulebook 1.167.0, P601): the Sign Timesheet page keeps the figures and bookings it opened with, and `timesheetSavePlan` gets both (`loaded`; `bookingsShown` from `signedTimesheetBookingRecord`). When price work, an expense, a late extra, a line manager's decision or a booking changed since, it is refused with `TIMESHEET_SIGN_CHANGED_MESSAGE`, nothing is saved, and the page closes on the new figures. A note saved from another phone meanwhile stays. **Two phones** (branch `timesheets-save-plan`, rulebook 1.171.0, P763): price work, an expense or a late extra is saved over the sheet as its form opened with it (`timesheetSavePlan`, `loaded`), so what another phone added, changed or deleted meanwhile stays, and an entry changed on both keeps both changes, field by field. **The line manager's decisions count before anyone signs** (branch `timesheets-shown-sheet`, rulebook 1.171.0, P764: `timesheetDecisionsApply`): a line or entry they changed or declined shows its new amount with the old one struck through, in the total and on the Sign Timesheet page too; a sheet exported with no line manager's signature stays as it was exported. **One top card** (branch `ready-pay`, iOS `TimesheetTopCard`): whose turn it is with its buttons, what changed and the notices are one card, with the iPhone's bar of the status's colour down its left edge and a coloured dot before each notice (branch `cards-and-pay`). **Generate Timesheet** (branch `generate-timesheet`, iOS `MyTimesheetView` and `InvoicePDFGenerationSupport`): once it is signed off the person makes their own PDF, on the status card and under the signatures, with the switch for the UTR and VAT number, the question when the UTR is blank and Share, and a page per piece of evidence after it (`isTimesheetFullySigned`, `signedTimesheetActions`, `timesheetSnapshotNeedsRebuild`, `canViewSensitiveProfile`, `timesheetDocumentLines`, `timesheetRateChangeNotes`, `timesheetDocument`, `timesheetEvidencePages`, `timesheetGeneratedFileName`; known issue #778). **What it waits for** (branch `deadline-notice-1181`, rulebook 1.181.0, P765): the line under the grey button always says why, after a change, while late extras wait and while a copy is built again too (`timesheetGenerateButton`). **Line manager adjustments** (branch `own-sheet-1178`, P759): once they signed, the price work and expenses they declined or edited, with both amounts (`TIMESHEET_ADJUSTMENTS_HEADING`, `timesheetAdjustmentsSummary`, `timesheetEntryAdjustmentRows`; iOS `TimesheetManagerAdjustmentSummaryCard`). **One timesheet for each pay run** (branch `own-sheets-1179`, rulebook 1.179.0, P781, known issue #819): of two, one under each login, My Timesheets lists the one under the login they use now (`ownTimesheetPerPeriod`, `documentInstantMs`; built, tests not run yet). **One day, one timesheet, also when the payment runs are changed** (branch `sync-1.205.0`, rulebook 1.204.0, §4.5): the current pay run is the one that holds today (`paymentRunHoldingDay`), for one person the listed run that holds it, so a day of a run that ended is never on a second timesheet; where the payment runs were ever changed, the card says "Loading…" and opens none until the server has given all their timesheets, for 10 seconds at most (iOS `currentRunAwaitsSheets`). Who has My Timesheets (`showsMyTimesheets`) follows their private pay profile, not the users row, and nothing is decided until it is read (branch `own-pay-type`, #625) | 5 | P661, P759 (days) |
| A66 | User / Operative timesheets (awaiting, signed off, exported, export by email, PDF) | ✅ built and compared line by line with the iPhone (branch `close-lists`). Who sees whose: `canOpenUserTimesheets`, `seesEveryUserTimesheet`, `userTimesheetSubjects`, `exportedTimesheetHistorySubjects`. **Lists:** `userTimesheetQueue`, given each signed sheet's booking change (`payrunSnapshotBookingChanges`, the last six pay runs), so a signed sheet whose bookings changed leaves both lists until the person signs again, or goes back to Awaiting when only the line manager must, here and on the Timesheets page, and its own page says "Bookings changed — sign again" (`SIGNED_TIMESHEET_CHANGED_STATUS`); the pay period on top; each row's hours, overtime, price work and expenses (`timesheetRowFigures`), once the server has answered for the bookings; "Update to sign" on an exported run that needs one (`timesheetRevisionDue`); a PAYE person is known by their pay profile. **Exported:** search, four sorts, pay run filter, versions with totals and own PDFs (`timesheetVersionsForPeriod`), people who have left. **Email and export** and **Download PDF** (`signedTimesheetActions`, `timesheetExportStampDecision`, `timesheetExportEmailData`). The line manager's signature is built and belongs to A67. Small differences, none of them missing from the lists: #620, #621, #622, #697, #698, #766 | 5 | P650, P651, P653, P654, P703 |
| A67 | Review timesheet, manager sign-off, revisions | ✅ **Nothing left to build. Not tried on a real phone yet.** P498, P670 and P795 are small differences written down as known issues; they do not hold this row. Review Timesheet for a line manager or admin (iOS `OperativeTimesheetReviewView`), branch `timesheet-manager-signoff`: the person's **labour lines** and the Breakdown figures (`timesheetPayrollLines`, `payrollLineReview`, `timesheetLineAmountShown`, `timesheetTotals`), the change and overlap notes, **"Sign off & finalise"** and "Counter-sign again" (`timesheetSignOffWriteFields`, `timesheetSnapshotStep`, `timesheetSignedSnapshot`, `timesheetSavePlan` in one transaction, then the notice to the person: `timesheetSignedRecipients`, `timesheetSignedNoticeText`, `timesheetNotificationDedupeKey`), ✓ on a labour line, **✕ on a labour line** (its booking: `timesheetReviewOvertimeStrike`, `timesheetReviewBookingDelete`, recorded with `timesheetReviewerBookingEditRecord` in the same commit), ✓ ✕ ⚙ on price work and expenses, and on **late extras** (`timesheetLateExtraReviewable`). Who may do what: `timesheetWriterIsReviewer`, `timesheetLabourLineReviewActions`, `signedTimesheetChangeForPeriod`, `signedTimesheetActions`. Online only. Built, not device-tested. **Correcting a sheet** (branch `timesheet-rest`): **⚙ on a labour line** opens Edit Hours and saves to the booking (`timesheetPayrollLineEdit`, `timesheetReviewBookingEditWrites`, `canonicalBookingEditError`), **"Correct this timesheet"** after sign-off (`timesheetCorrectionOption`, `timesheetMakeChangesAction`: ✕ and ⚙, never ✓, and it goes back to review only once something is changed), **"Cancel changes"** (`timesheetReviewerUndoPlan`), and for an exported sheet a **revision**: made as a draft (`canCreateTimesheetRevision`, `timesheetRevisionCreateFields`), "Save changes and send" (`timesheetRevisionDraftState`, `timesheetRevisionDraftSendWriteFields`, then the notice to the person: `timesheetRevisionToSignRecipients`, `timesheetRevisionNoticeKey`) or "Cancel revision" (`timesheetRevisionCancelOutcome`). The status, "what changed" and earlier versions cards (`timesheetNextStep`, `signedTimesheetChangeDetails`, `timesheetEarlierVersions`), and each entry's files to open. **The figures of a sheet that is not (yet) theirs to review** show the line manager's decisions too, as on the person's own sheet (branch `timesheets-shown-sheet`, rulebook 1.171.0: `timesheetDecisionsApply`, iOS `reviewTotals`). **Leave** (branch `pay-gaps`, iOS `TimesheetLeaveInfoRows`): the person's approved leave in the pay run stands after the lines with its times and "No hours or pay" (`leaveRecordsForAccount`, `timesheetLeaveLines`, `leaveHalfDayWindows`); the page never waits for it, and says when it could not be loaded. "No bookings found for this period." shows only with no line and no leave. **A sheet that changed meanwhile** (branch `timesheets-save-plan`, rulebook 1.171.0, P763): every decision and the sign-off are saved over the sheet as the page, the ⚙ box or the Sign Off page showed it (`timesheetSavePlan`, `loaded`). What another device stored since stays. A signature, or a decision that changes what is paid, on figures not shown is refused in the rulebook's words (`TIMESHEET_SIGN_CHANGED_MESSAGE`, `TIMESHEET_REVIEW_CHANGED_MESSAGE`), and the box or page closes on the new figures. The next press waits until the page shows the last save (known issue #858). **Cancel changes pays as before** (same branch, rulebook 1.173.0, P785): a decision that is put back goes back on the entry itself too (`timesheetReviewerUndoPlan`, `entries`; known issue #840). **As the iPhone and web since branch `ready-pay`:** whose turn it is, the correcting buttons, what changed and the notices are one card, with the coloured bar and dots (branch `cards-and-pay`); a signature says its day and time under the drawing; somebody who signs for themselves has no line manager's part; and "Once exported it never changes…" is not said while the sheet can be corrected or its help line speaks. **The notices after a sign-off** (branches `signed-and-deleted` and `deadline-notice-1181`, rulebook 1.181.0, P671, known issue #152 (4)): the person and their other line managers are told, each row the rulebook's, whole, and each opens the sheet that was signed (`timesheetSignedNotices`). **Left:** which parts of the page are open, joined from the rulebook's answers in each app's own code (P670: the bookings, price work and expenses come out the same; a late extra already decided can be decided again until export here and on the iPhone, not on web); what the ⚙ box opens with and calls "Original" (P498, known issue #409); and the total of an old exported sheet (P795). P498, P670 and P795 are not answered yet. Then the owner's phone | 5 | P498, P670, P795 |
| A68 | Overtime hub, users, person, ranges, lines with approve / decline buttons, cog sheet, overtime report PDF | ✅ built and compared with the iPhone line by line; the differences kept are in known issue #72. **Overtime reports of rulebook 1.194.2** (branch `overtime-1942`): both lists of saved reports are checked with `overtimeReportCheck`, the PDF has the overtime's own times and the out-of-date note, overtime before and after the working day is listed per part, and a report of a period that still runs asks first (`overtimeReportEarlyWarning`): known issue #72 (14). **Requests still waiting** (branch `overtime-pending-cards`, rulebook 1.175.0): a request whose bookings were all deleted since has its card too, with Return for whoever decides it and Withdraw for the person, as on the iPhone and the website (`overtimePendingRequests`, iOS's own filter in `OvertimeLinesView` and `OvertimeRangesView`): the page of one range shows every waiting request that shares a day with it, "Waiting for approval" under the ranges shows them all, newest first. Built: hub, users, person, ranges, price work / expenses, and the lines page, which writes. The ranges page has iOS's three tiles (branch `pay-range-pages`, G71 / G73): **Past PAYE payruns** is its own page (`payePastPayruns`, "Paid …" `formatPayePayrunDay`, then "SAVED OVERTIME REPORTS" from `parseOvertimeReportDocument` / `overtimeReportRows`, a tap shares the PDF; "Saved reports could not be loaded." when the read fails) and **Custom date range** picks Start and End on the organisation's calendar and opens `payeCustomRange`'s range (known issue #186). The person: ✓ ✕ ⚙ per line (`overtimeLineChoice`, `overtimeChoiceAfter`, `overtimeChoiceView`, `overtimeStrikeOutcome` with `OVERTIME_DELETE_WARNING`), the ⚙ sheet (`overtimeRateControl`, `overtimeCogPreview`), Send for approval (`overtimeSubmitReady`, `overtimeSubmitLines`, `overtimeRequestWriteFields`, `overtimeRequestsSuperseded`, one batch, server `createdAt`) with its notice (`overtimeRequestRecipients`, `overtimeRequestSubmittedMessage`), Withdraw (`overtimeRequestWithdrawWriteFields`, server `withdrawnAt`), Generate overtime report (`overtimeGenerateReady`, `overtimeReportSnapshot`, server `generatedAt`) and its PDF with `PdfDocument` from `overtimeReportRows`, saved reports of the range with "Out of date" (`overtimeReportCheck`, 1.194.2: only once every list has come from the server). A line manager or admin (`canDecideOvertimeRequest`): ✓ ✕ ⚙ per request line and Return overtime (`overtimeReturnReady`, `overtimeReturnWrites`, one transaction with tombstones, server `reviewedAt` / `decidedAt` / `deletedAt`) with its notice (`overtimeReturnedRecipients`, `overtimeReturnedMessage`). Online only (`offlineAvailability` `overtime.send` / `overtime.withdraw` / `overtime.decide` / `overtime.report`). **An admin's or manager's own overtime** (branch `rows-people-overtime`): ✓ ✕ ⚙ change the booking at once (`overtimeDirectWrites` in one transaction with the review, a removed booking with its tombstone; `overtimeStrikeOutcome` first), then "Hours changed" to the job's managers and their line managers (`bookingHoursChangedRecipients`, `bookingHoursChangedNotice`) and "Booking cancelled" for a removed one; iOS `applyDirectOvertime`, `notifyBookingHoursChangedByOwner`. The report PDF prints a long company, name, period and total whole. **Quarter hours** (branch `ready-1167`, rulebook 1.167.0, owner 24 Dec): ⚙ refuses a changed start or finish that is not on 00, 15, 30 or 45 minutes, in the rulebook's words, before anything is kept or saved (`overtimeEditValidationError`), on a request as on an admin's or manager's own booking; an old time nobody changed still passes. For whoever decides a request, ⚙ opens at the times and rate the person asked for (`overtimeCogStart`). **What a line says** (branch `overtime-words`, rulebook 1.172.0): its day, times, the times asked for in a waiting change and the working day (`overtimeLineDetailText`, iOS `lineDetail`); on a request to return, one sentence that says what the person asks ("Changed to 07:00–18:00 at ×1.5: 1h → 2.5h", `overtimeRequestLineText`, iOS `describe`). **Since branch `overtime-68`, read line by line against `OvertimeViews.swift`, `OvertimeCogSheet.swift` and `OvertimeReportPDFLayout.swift`:** Users' overtime is by name, with a search, Everyone / PAYE / Self-employed and each person's pay type (`isPayeAccount` with their pay profile, `personPayProfiles`, `overlayPayProfiles`; somebody whose pay cannot be read has none); the ranges page lists the requests "Waiting for approval", each opening its own days, or says that the rules could not be loaded, with Try again (`overtimeRequestTitle`, `PAYE_PAGES_COPY`); ✓ ✕ ⚙ are circles, filled, outlined or grey as `overtimeChoiceView` says; the ⚙ sheet says which booking it is, over cards; the lines page says when some rows could not be read; a saved report reads "2h overtime · … · Share PDF", or "saving…" until the server's time is back; and the report PDF has the company's logo and name (`documentBrandRow`), "Project Planner", the captions (`PAYE_CLAIM_REPORT_CAPTIONS`), "Page 1 of 2" (`siteAuditReportPageLabel`) and the iPhone's file name. Differences: known issue #72. Whether the page has their own overtime, and whether a person is PAYE, follow their private pay profile (`overlayPayProfile`, as web `withOwnPay` and the iPhone), not the users row (branch `own-pay-type`, #625) | 5 | Nothing that holds it up; P573 (b), a decider with no name (#72 (3)) |
| A69 | PAYE claims (price work, expenses, evidence, claim form, claim report PDF) | ✅ add / edit / delete price work and expenses (`priceWorkWriteFields`, `expenseWriteFields`, update builders, `canWritePayeClaim`), evidence by camera, photo or file through the shared upload helper (`uploadAllowed`, `payeClaimEvidencePath`), "Add site audit" for existing audits, review (`payeClaimReviewWrites`), claim report and PDF (`payeClaimReportSnapshot`, `payeClaimReportRows`). Past PAYE payruns with the saved reports of the kind (`payeClaimReportsOfKind`) and Custom date range (`payeCustomRange`) are their own pages, as iOS (branch `pay-range-pages`, G71 / G73, known issue #186). **A claim photo is redrawn as on the iPhone and web** (branch `rows-people-overtime`): at most 2560 px, about 2.5 MB, the date and time stamped on it, no location left (`CLAIM_EVIDENCE_PHOTO_SPEC`, `claimEvidencePhotoStampText`, `claimEvidencePhotoEncodeAttempts`, `claimEvidencePhotoStampScale`; iOS `StorageUploadPolicy.claimEvidencePhotoJPEG`), so a photo of up to 40 MB can be used; the same on the price work and expenses of the person's own timesheet (A65). **Since branch `rows-overtime-claims`, read line by line against `PayeClaimsViews.swift`, `ClaimEvidenceEditor.swift` and `PayeClaimReportPDF.swift`**: the Expenses page asked for a label the rulebook does not have and never got its words, so nobody could add an expense or make its report: fixed, with a test of every name asked for. A self-employed person's page lists the entries on their timesheets, read only, with their files (`timesheetClaimRows`, `parseTimesheetEntries` with every login of theirs). An **Add** tile on the ranges page opens the form at once. The form says "Evidence (at least one)" / "(optional)" (`claimEvidenceHeadingText`), what is required, the currency beside the amount, what each picked file is, and puts the rulebook's message on the card it is about. **The report PDF** has the logo and company name (`documentBrandRow`), the captions (`PAYE_CLAIM_REPORT_CAPTIONS`), the counts, the total band, "Page 1 of 3" (`siteAuditReportPageLabel`), a file's own pages at their own size (`payeClaimEvidencePagesText`), and nothing cut short; `payeClaimReportNotice` says when evidence could not be shown or the PDF not made. The pages' words are `PAYE_PAGES_COPY`, `payeRangeText`, `payePayrunPaidText`. The self-employed note is on the ranges page only, evidence opens under "Evidence", and the form's bar has Cancel and Add / Save (branch `overtime-68`). Small differences: known issue #71. A claim report names the company from its record as it is when the report is made (`parseOrganizationName`), not the name held since sign-in, as web; the name held is used only when the record can't be read (branch `timesheet-lists`). Whether a person is PAYE follows their private pay profile, not the users row (branch `own-pay-type`, #625) | 5 | — |
| A70 | Organisation settings hub | ✅ hub read only as on the iPhone; admins (`permissionLevelOf`) open the pages below as editors with a sticky Save, online only (`offlineAvailability` `settings.*`) and "Unsaved changes" (wave 6 slice 1, known issue #73). The header names the owner and "Since Oct '26" (branch `rows-settings-rest`: `isOrganizationSuperAdmin`, `documentInstantMs`, `dayKeyInOrganizationZone`); both follow the iPhone while the owner's Q86 (P111 (c)) is open; not tried on a real phone yet. **How many admins, managers and operatives** show under "Roles & permissions" ("1 admin · 3 managers · 12 ops"; branch `profile-settings`, rulebook 1.172.0): `organisationRoleCounts` over the people Manage users lists (`rosterPeople`, then `listedRosterUsers` with the claimed emails), inactive people left out. **The letters where the logo would be** (branch `ready-schedule-company`): the saved abbreviation, and with none the rulebook's `nameInitials` of the company's name, two letters, as the website shows ("Sarah James Electrical" is SJ, "Planner" is PL); Kotlin's own count is gone. The owner was told so on 24 Dec 2026, unless he says no; he has not answered (`docs/ANDROID_DECISIONS.md`, #741 (3)). **Nothing is left to build here.** If he prefers the iPhone's three letters, that is a rule for the website first (P789). The header's and rows' drawing differences were closed by branch `org-settings-gaps`; what still looks different is in #741 (4) | 6 | P111, P789 |
| A71 | Company details, Currency | ✅ **The map centre is in** (branch `address-search`, rulebook 1.184.0, P111 (e); the owner's yes of 25 Dec 2026): Save looks the whole office address up with the phone's own address search in the company's country (`companyMapCentreQuery`; iOS `resolveMapCenter`), and stores the place found, else the country's capital (`companyMapCentre`); a save that leaves the address and country alone looks nothing up and leaves the map (`companyMapCentreStays`, the website's; the iPhone looks it up on every save). The line "Map default: …" is #1492. Built, laid out as the iPhone's: company name, the abbreviation (typed through `normalizeDocumentAbbreviation`, with the iPhone's "Only 3 characters" message; branch `close-quals-deadlines`), country, bank holiday region and office address (`companyDetailsValidationError`, `companyDetailsWriteFields`, `launchCountryOptions`, `bankHolidayRegionsForCountry`, `defaultBankHolidayRegionForCountry`, `companyDetailsRegionPrompt`, red with Save off until a region is picked, `postcodeInputValue`), the logo (`uploadAllowed('company_logo')`, `companyLogoStoragePath`, `companyLogoWriteFields`; its small differences are #443, waiting on P530) and the currency (`CURRENCY_OPTIONS`, `organizationCurrencyWriteFields`). **Read line by line against the Swift again (branch `ready-schedule-company`):** Currency is one menu under "Organisation currency" with the iPhone's sentence below it (it was a list of every currency); both pages close once they are saved, Company details after a moment of "Saved."; the country and region are blue menus; a country with no bank-holiday calendar shows only that sentence; the abbreviation and postcode open the keyboard on capitals. **Left:** #1492, the logo's words (#443, P530) and #73 (9); none misleads. The iPhone's grey hint in an empty abbreviation field ("e.g. RM") is its own guess and is left out. | 6 | – |
| A72 | Working hours & overtime | ✅ built and compared with the iPhone line by line (branch `close-people`); the emulator tests run on GitHub with the joined pull request; not tried on a real phone yet. Saves: apply from today, schedule for a later date, cancel scheduled, in a transaction (`withDerivedWeekdayPaidHours`, `validatePayrollTimePolicy`, `payrollTimePolicySaveConflict`, `payrollTimePolicyApplyNowWriteFields`, `payrollTimePolicyScheduleDateError`, `payrollTimePolicyScheduleWriteFields`, `payrollTimePolicyCancelScheduleWriteFields`). Times and lunch lengths are picked from lists on the rulebook's steps (`PAYROLL_POLICY_TIME_STEP_MINUTES`, `PAYROLL_BREAK_TIME_STEP_MINUTES`, `PAYROLL_POLICY_LIMITS`); a stored one off its step stays as stored and is marked "(saved)" (`payrollPolicyTimeOnStep`, `payrollBreakTimeOnStep`, `payrollBreakMinutesOnStep`; Q42). The later date is picked on the organisation's calendar. Working hours history card for admins, a drop-down that is closed when the screen opens (RULEBOOK §4.3, 1.205.0; owner, 30 Dec 2026; branch `sync-1.205.0`) (`payrollPolicyHistoryRows` over the `payrollTimePolicyTimeline` state and the organisation's day key; who sees it: `permissionLevelOf` = admin; branch `feature-working-hours-history`, #99). The day drawn from 05:00 to 21:00 and "Week at a glance", following what is being changed (branch `rows-settings-rest`: `weekdayPaidDayPreview`, `weekendCountsAsHours`, `formatOverviewHours`). The weekend lunch break has its own paid switch, length and times (`weekendBreakFor`, `weekendLunchBreakCopy`: the weekday lunch until changed) and each day its day rate note (`weekdayDayRateNote`, `weekendDayRateNote`). "Same as Monday–Friday" and the "Counts as" − and + (`weekendCountsAsCopy`, `weekendCountsAsHours`, `weekendCountsAsMax`, `weekendCountsAsStep`; iOS: the same names on `CanonicalBusinessEngine`), and each weekend day's worked example (`weekendDayPreview`). Small differences: known issues #742, #73 (4) | 6 | — |
| A73 | Annual leave defaults, Schedule options (My Schedule general options) | ✅ Days per year are checked by `annualLeaveDaysPerYearCheck` (1.175.0, P678, branch `leave-days-job-types`; iOS `OrganisationAnnualLeaveDefaultsView.save`): nothing typed, words, 0, less than 0 and more than 365 are refused with "Enter a valid annual leave allowance (a positive number of days, up to 365).", as on the website, and nothing is saved. Schedule options save (`scheduleOptionsWriteFields` at `settings.myScheduleOptions`), and the page reads as the iPhone's (branch `rows-report-options`): titled My Schedule, the intro sentence, Additional Options, Custom Items with a bin each, and "+" opening "Add My Schedule Item"; leave defaults save (branch `leave-company-settings`, 1.154.0 P111 (a)): days per year, the 12-month leave year (`leaveYearEndMonth` / `leaveYearStartMonth`: choosing one month moves the other), carrying over and its cap (`parseMaxCarryOverDays`, `SUGGESTED_MAX_CARRY_OVER_DAYS` shown) and the bank holiday region (`bankHolidayRegionsForCountry`), written as `annualLeaveDefaultsWriteFields` answers, online only (`settings.annual_leave`); not tried on a real phone yet. Small gaps written down: #73 (6), #662, #879, #880 | 6 | |
| A74 | Warnings settings (detection period, excluded users, weekend cover) | ✅ editable (branch `orgsettings-warnings-edit`): detection period and days, scan window (`clashScanDays`), invoicing panel, excluded users with full picker (`listedCurrentLabourPeople`, `personIdSets`), read line by line against `WarningExcludedUsersPickerView`: somebody who has left is shown by name, on the page and as "Removed user" in the list (branch `rows-people-overtime`), clash and weekend switches, weekend hours (`parseWeekendCoverage`, `resolveWeekendCoverageDay`), where a typed time that is not one is put back as on the iPhone, severity guide; saves `warningDetection.*` from `warningDetectionToFirestore` + `writeMetadataFields`. An organisation whose settings are in the older place (`settings.warningDetection`) shows and saves them too (`resolveWarningDetectionRaw`, branch `rows-people-overtime`), here, in Warnings and in My Schedule. Nothing is waiting on web: P23 (the hours a weekend day starts with) and P310 (the list of people who can be excluded) ask for one shared function each, and Android already gives the iPhone's answer for both. Known issue #210 | 6 | — |
| A75 | Material cut-off settings | ✅ switches save (on / off, Saturday, Sunday: `materialCutOffToFirestore` at `settings.materialCutOff`); the time is chosen from the half hours the iPhone and web offer (branch `leave-company-settings`: `materialCutOffClockMinutes`, `formatMaterialCutOffClock`, checked by `parseMaterialCutOff`), and, with the weekend switches, only while the notification is on; screen tests pass here; the emulator tests run on GitHub with the joined pull request; not tried on a real phone yet. The reminder itself is A77. Small gaps written down: #662 | 6 | P677 |
| A76 | Payment runs & timesheets settings (pay periods, pay day, reminders, PAYE payday) | ✅ **Nothing left to build.** Compared with the iPhone; not tried on a real phone yet. **The strip of the days 1–31** (branch `month-strip`, rulebook 1.178.0, P788, #844; iOS `PaymentRunMonthStrip`): under the two runs, each day in its run's colour, red in both, hatched in none, then "✓ Every day covered once" or what is missing, for the days as they are being picked (`paymentRunMonthCoverage`; a weekly run has none). **The PAYE payday card's two lines** (the same branch): a change that has not started yet, "Changes to the 25th from 26 Nov." as the website says it (the owner's choice, 26 Dec 2026, #844; `payePaydayPendingChange`, `monthDayOrdinal`), and what a payday on the 29th or later does in a shorter month (`payePaydayShortMonthNote`). **Built as the iPhone** (branch `pay-gaps`): the seven numbered steps with what each is for; the days of a run, the payment dates and the pay day are picked from menus (`monthDayOrdinal`, `capitalizeTimesheetWeekday`), never typed; the line manager reminder's words (`LINE_MANAGER_REMINDER_LABEL`, `…_DAYS_LABEL`, `…_HELP`, `…_ADMIN_NOTE`); the PAYE payday as a grid of days with its banner and "Keep Day 25" / "Clear — leave Not set" (`payePaydayBanner`, `PAYE_PAYDAY_CONTROL_LABEL`, `PAYE_PAYDAY_MIN`, `PAYE_PAYDAY_MAX`); and what would stop a save, said while the choices are changed (`validateInvoicingSettings`, iOS `inlineValidationError`). It saves as `invoicing.{key}` paths in a transaction (`parseInvoicing`, `paymentRunHistoryAfterChange`, `validateInvoicingSettings`, `invoicingToFirestore`, `timesheetSubmissionAfterPaymentDayChange` / `…WeekdayChange`), line-manager reminder (`lineManagerReminderWriteFields`) and PAYE payday (`payePaydayWriteFields`). **How you run pay** (1.146.0, P116, branch `trade-payrun-logo-146`): iOS's two `paymentRunModeButton`s (title, what it means, an example); a switch is `paymentRunSettingsAfterModeChange(settings, mode).draft` and Save writes its `.saved` (the reminders rebuilt for the mode), so the run mode and the payment date setting always change together; every Save writes `.saved` (review of #372, as web). **Step 3** (branch `ready-pay`, iOS `paymentDateModePicker`): "Set payment date/s" and "Recurring payment date", the one the run mode does not use greyed, as web and the iPhone. **At a glance** (review of #372): for the unsaved choices, a line for each run and its pay day (`paymentRunGlanceLines`, 1.169.0, branch `pay-words`), then the current run (`activePaymentRunSummary` over the draft, iOS `currentRunLine`); a weekly run says its week under its two days (`paymentRunScheduleRows`, 1.170.0). The weekly words are the rulebook's, not the iPhone's (#506). A company with no `invoicing` map stored yet starts from the rulebook's defaults and the save makes the map (branch `leave-company-settings`; the same field paths as web `saveInvoicingSettings`, the same map as the iPhone). **Timesheet reminders** (branch `leave-company-settings`, iOS `timesheetSubmissionSection`): each run's deadline and reminder day and time, the words people will get and "Reset to payment-day defaults" (`parseTimesheetSubmissionList`, `defaultTimesheetSubmissionFromPaymentDay` / `…Weekday`, `timesheetSubmissionNoticeCopy`), saved with the page; screen tests pass here; the emulator tests run on GitHub with the joined pull request; not tried on a real phone yet. The phone reminder for timesheets is A77 (#156). A save writes the PAYE payday and the reminder days only when they were changed here; it writes the other fields too, each one nobody changed here with the newest value this phone has received (#845, fixed). Small differences written down: #73 (8), #506, #663, #844, #845 | 6 | — |
| A77 | Local reminders: material cut-off, qualification expiry, deadlines, timesheet submission | ✅ all four built. On this phone's own clock alerts: **material cut-off** (`materialCutOffReminderPlan`), **a qualification about to run out** (`qualificationExpiryReminders`), **deadlines** (`deadlineReminderNotices`), each at the company's time, following My notifications, planned again when anything they come from changes, kept over a restart, cancelled on sign-out or a switch of company. The cut-off goes on for ever as the iPhone's, also when the app is never opened: the phone asks `materialCutOffReminderInstants` for more when half are gone (branch `reminders-search`). One missed while the phone was off shows until the rulebook's `endsAtMs`, never from it on. **A deadline's reminder and its due morning are lines in Notifications too** (branch `reminders-search`): `deadlineReminderRowPlan` gives them when somebody opens the job's Deadlines and after each change, as on the iPhone; each is written once, so a line that was read stays read. **Submit your timesheet** (branch `close-lists`): the person's own line in Notifications, which the server pushes; who, when, the words and the row id are `timesheetParticipant`, `dueTimesheetSubmissionNotices` and `timesheetSubmissionNoticeDedupKey`, so the website, the iPhone and Android write one line between them. Small gaps written down: #666, #668, #852. The emulator tests run on GitHub with the joined pull request; not tried on a real phone yet | 4 | — |
| A78 | Client error reporting, sounds and haptics, welcome chord | 🟡 **nothing is left to build; waiting on the owner: he switches Crashlytics on in the Firebase console** (O8 in `docs/release/RELEASE_GUIDE.md`), and until he does no error report arrives. Sounds, haptics, the Sounds & haptics card and the welcome chord play where the iPhone plays them (`ui/feedback/`; the differences are known issue #127): the timesheet signed, counter-signed and signed again since branch `rows-last-bits`, a reviewer's changes and an export since `review-haptics`, and Send password reset and Give app access on Edit user since `rows-last-bits`. Errors in released builds go to Firebase Crashlytics (branch `signout-currency-crashlytics`, #379) | 1 | |
| A79 | Data loading parity: every live listener, read plans, retry, stale-cache watchdog, foreground reload, last-seen heartbeat | ✅ org data, bookings, jobs, leave, roster. **`data-last-seen-heartbeat`:** the last-seen heartbeat (`LastSeenHeartbeat`: `users/{uid}.lastSeenAt` on launch, sign-in and each return to the app, then every 15 minutes while open, at most once in 2 minutes: the rulebook's `LAST_SEEN_TIMINGS` since branch `data-offline`, no answer, no write; RULEBOOK §1's device-owned write through `FirestoreWriter.deviceOwnedTransaction`; iOS `recordCurrentUserLastSeenIfDue` and `LastSeenHeartbeat`). **`data-foreground-listener-reattach`:** on each return to the app every failed live list, and the organisation document, is attached again at once, its retries starting afresh, working ones untouched; a single job document the rules refuse an operative is not asked for again (`AppForegrounds` → `FirestorePlannedListener.reattachNow`; iOS `ReloadOnForeground.swift`, `LiveListenerClock.resetFailures`). Not needed on Android: the stale-cache watchdog (`LiveListenerAttachPolicy.needsServerRead`, `plannedListenerNeedsReattach`) and the unknown-booked-person refresh (`UnknownBookedPersonRefresh`), both for iOS listeners that removed themselves after a failure; Android's planned listeners never drop a failed query source (it retries until its screen closes), so a list never stands on its cache alone with no listener. **`data-offline`:** the roster shows each person as this company names them, live (`memberNames`: `parseMemberNameDocuments`, `applyMemberNames`; iOS `UserStore.listenToMemberNames`, `MemberNameOverlay`), and `LiveListenerCoverage` (iOS `IOSLiveListenerCoverage`) is checked against the packed `LIVE_COLLECTIONS`: a collection web adds fails that test until it is named there, with its listener or with why there is none. The roster (`OrganizationData.users`) holds everyone the rulebook keeps on it, each member whose own account names another company read live by id (`rosterMembersForOrganization`, `organizationLevelFor`; iOS `rosterAnchors`), with this company's line manager for them from the live `memberLineManagers` list (`parseMemberLineManagerDocuments`, `withOrganizationLineManager`; iOS `UserStore.listenToMemberLineManagers`). **Rare gaps, written down:** somebody in two companies whom this company lists only by email or a staff link is not added, and an admin away from their home company is refused such people, as on web (both #594). Editing such a member is A56 (#734) | 1 | — |
| A80 | Write layer: write metadata, write acks, bounded waits, write discipline, edit-of-missing refusal | ✅ (23 Dec, branch `signout-question-app-lock-parity`: compared with iOS `FirestoreWriteAck.swift`, `BookingWritePatch.swift` and `FirebaseBackend.saveBooking`; every difference is in known issues #49 and #55) every Firestore write goes through `core/data/.../write/` (`scripts/check-write-path.sh` in CI, no file excepted). `FirestoreWriter`: `syncWriteAllowed`, `writeMetadataFields(uid, 'android')`, partial updates, a bounded wait then "Pending sync" (`PendingWrites`), late refusals told once, `editOfMissingDocumentIsRefused`; whole documents only from the rulebook's create builders (`createDocument`, `CreateGuard`), transactions and batches all or nothing. Booking saves wait `bookingWriteWaitSeconds`. P51 and P52 shipped (1.123.0, 1.124.0). Tests: `FirestoreWriterTest`, `…CreateTest`, `…CreateDocumentTest`, `…BatchTest`, `…DeviceOwnedTest`, `RulebookWriteTest`, `ServerConfirmationTest` (JVM), `WriteRulesTest` (real rulebook), `BookingWriteRulesEmulatorTest` and the other `…RulesEmulatorTest`s (Firestore emulator with web's security rules). Plan: `docs/reports/WAVE1_WRITES_PLAN.md` | 1 | |
| A81 | Offline outbox, replay, replace, tombstones, Not synced results | ✅ built: changes made without a signal are kept in order and sent when it is back, when the app comes to the front, on Retry now, and on the rulebook's timer (`offlineRetryDelaySeconds`: 1, 2, 5, then every 10 minutes): bookings made, changed, deleted and replaced, with undo (`offlineDeleteReplayDecision`, `offlineReplaceReplayDecision`, `bookingTombstoneWriteFields`), leave requests, and the person's own details, notification switches and My list. Signing a toolbox talk, removing your own leave and marking a notice read are also allowed, and Firestore holds them; anything else says it needs a signal, as `offlineAvailability` answers. What was refused is on Not synced (`offlineSyncResultRows`). When the app itself signs somebody out, what they made waits for them for `KEPT_ON_DEVICE_DAYS` and is checked before it goes (`waitingChangesPlan`, `keptChangeDecision`, 1.190.0, branch `r190-kept`). A submitted site audit is on the same timer and counted in the banner, the sync list and the sign-out question, and Sync now sends it too (branch `close-lists`, as iOS `SiteAuditOfflineStore`). A booking changed without a signal moves at once on a job's Scheduling, and Book labour, Schedule booking and Book yourself in count it (`offlinePendingBookingOverlay`, rulebook 1.170.0, branch `waiting-bookings`); Daily Overview and My Schedule stay as last synced and say what will change, as RULEBOOK §2 says (#53). **The last missing piece (branch `offline-replace-words`, rulebook 1.175.0, P60):** a Replace refused before it is queued says why and what to do, in the iPhone's words: the booking is the new one of an earlier Replace not yet sent (`OFFLINE_REPLACE_OF_UNSENT_REPLACE_MESSAGE`), or its own change is being sent at that moment (`OFFLINE_REPLACE_WHILE_SENDING_MESSAGE`; both iOS `OfflineOutboxStore.enqueueReplaceBooking`). Nothing is queued for that booking, the earlier change stays as it was, and the page stays open unless other people in the same save were kept ("Some bookings not saved"). Differences: known issues #53, #470, #493, #846, #881 | 1 | — |
| A82 | Tests mirrored from iOS (fixtures, contract, data parity, per-release suites, UI and snapshot tests) | ✅ the shared fixtures, the contract and the data-parity fixture run through Android's own code (`DataParityFixtureTest`), and every rulebook function Android calls that an iPhone test checks has an Android test (counted again 24 Dec on rulebook 1.167.0, #472); every one Android calls at all is asked of the real packed rulebook, by its own name or through its wrapper (branch `rows-report-options`; those tests run on GitHub's emulator). **Picture tests** (branch `picture-tests`; the owner, 24 Dec 2026: "What does web app ios say? Go with that"): `FixedSampleScreenPictureTest` compares 14 of the iPhone's 17 screens with stored pictures in light mode, dark mode and the largest text, inside the unit tests on every pull request (`docs/PICTURE_TESTS.md`). The other three have no page on Android: two the iPhone no longer opens, and "New Manager", left out on purpose (#781). Pages other branches are still building bring their own tests | every wave | #472 |

## Part B: build order

Each wave ends with a side-by-side check against the iPhone, by me first and then by you.

1. **Wave 1, foundations (no new screens, but every later screen depends on it):** A1, A6, A7, A9, A10, A14, A15, A16, A78, A79, A80, A81. The design system first, so later screens are built once in the right look.
2. **Wave 2, finish what's started, read only:** A2–A5, A8, A11, A12, A17, A20, A23, A37, A39, A61 and A62 read only.
3. **Wave 3, first writes (the actions the iPhone allows offline):** bookings (A26–A33), leave requests (A61), own profile and notification toggles (A18, A19), change password, delete my account (A21, A22), My list picker (A38).
4. **Wave 4, rest of daily work:** warnings (A34), tasks (A42), deadlines (A43), materials, catalogue and wholesalers (A48–A51), leave decisions and person calendar (A62, A63), local reminders (A77), viewers (A24).
5. **Wave 5, pay:** weekly report, payrun snapshot, timesheets, overtime, PAYE claims (A35, A36, A65–A69).
6. **Wave 6, people and admin:** users, add / edit user, operatives, managers, qualifications, subcontractors, clients, job types, compliance, organisation settings, getting started, data health (A13, A25, A40, A41, A45–A47, A55–A60, A64, A70–A76).
7. **Wave 7, site:** H&S, site audits, variations, site map (A44, A52–A54).
8. **Wave 8, release:** the launch checklist's sections 3–6.

## Part C: Swift-only logic register (each becomes a web proposal; Android never copies it)

| Proposal | What the iPhone does in Swift today | Found in |
|---|---|---|
| P12 (existing) | Sign-in form messages | Login |
| P14 / P16 (existing) | Daily Overview texts, counts, sort orders; who may book labour | Daily Overview |
| P17 (existing) | Which tabs and pages each person gets | Shell, menus |
| P18 (existing) | ~~Bank holiday region filter~~ (in 1.121.0, used by Android), ~~day label~~ (1.122.2). ~~`dailyOverviewMayPublish`~~ (1.185.0, used by Android). Left, for web: the roster folded from the users documents with its `admin` / `listed` marks (known issue #10), asked for in P817 (`docs/reports/WEB_PROMPT_P817.md`) | Daily Overview, leave |
| P19 (existing) | Works card progress ring, days left / over, job-type colour and label, manager name, list search | Works lists |
| P20 (shipped, rulebook 1.144.0) | Leave as the apps show it, `lib/canonical/leaveDisplay.ts`: `leaveRowsForPerson`, `leaveRowStatus`, `LEAVE_ROW_STATUS_LABELS`, `leaveSpanText`, `leaveDaysText`, `teamLeaveSoon`, `TEAM_LEAVE_SOON_DAYS`, `leaveAlsoOff`, `leaveCalendarDayColour`, `leaveRecordColour`, `annualLeaveTeamFilter`, `annualLeaveTeamSorted`, `annualLeaveTeamTrades`. Android wraps every one (`LeaveDisplayRules.kt`, branch `leave-lists-144`) and uses them on My leave (A61), on Team, the person page and the report (A62 to A64, branch `leave-team-144`). Not used yet: `annualLeaveTeamFilter`, `annualLeaveTeamSorted`, `annualLeaveTeamTrades` (they take list rows no export builds: P569 a) and `leaveRecordColour` (Android's rows take their colour from `leaveRowStatus`'s `tone`). The iPhone still has its own copies (web hand-off v1.144.0) | Annual leave |
| P21 (new) | People lists. Done: ~~email format check~~ (`inviteEmailValid`), ~~`staffMaterialsAlwaysOn`~~ (`lockedPermissionFields`), ~~duplicate qualification name check~~ (`qualificationNameCheck`, 1.169.0), the lists' segments (`rosterSegment`), ~~operative search ranking and the Operatives filters~~ (`peopleSearch`, `peopleFilter`, 1.178.0, P350, known issue #251), ~~what the delete alert says~~ (`deleteUserQuestion`, P483). Left: the roster badges (the website shows a Super Admin as "Super Admin", the iPhone and Android as "Administrator", `userLevelLabel`): owner's question | Manage Users, Add / Edit user |
| P22 (new) | Pay: Timesheets landing admin check, job-number and agreed-manager suggestions, 24-period look-back, rate change notes and the timesheet PDF's contents, export email size limits and retry | Timesheets |
| P23 (new) | Organisation settings. Done: ~~role counts on the hub~~ (`organisationRoleCounts`, 1.172.0), ~~UK postcode formatting~~ (`formatUkPostcode`), ~~the 30-minute cut-off options~~ (`SETTINGS_CLOCK_OPTIONS`, 1.170.0, P677), ~~weekend cover auto-fill~~ (`resolveWeekendCoverageDay`), ~~"days" text parsing~~ (`addUserLeaveDays`, `annualLeaveDaysPerYearCheck`, 1.175.0). Not needed: working-hours clamping (`sanitizePolicy`): `parsePayrollPolicy` reads the numbers within their limits and `validatePayrollTimePolicy` refuses a time that is not one on every save | Settings |
| P24 (new, extended 9 Dec by the Home slice; (a), (b), (c) and (e) shipped in 1.124.0 as `homeOverviewPills`, `homeTodayStatus`, `homeWarningsStatusLabel`, `homeUpNext*RowText` and used on Android, branch `home-overview-figures`; (d) is P208, the banner P209, quick actions P207) | Home task-limit banner (≥500 tasks), home metrics catalogue and default, quick-action registry gates and default orders; Warnings missing-hours text (`formatMissingHours`); Wholesalers search and stats. Home also needs: (a) `homeOverviewColumns(user, chosenIds)`: the three figures for operatives (Tasks Due Today, Tasks Due This Week, My Tasks Overdue), admins (their chosen ids, default today / week / warnings) and everyone else (… Open Tasks (My Tasks)), with titles (`HomeView.overviewMetricPillsRow`, `HomeOverviewCustomization.swift`); (b) `homeOverviewHeadsUp(columns, figures, warningCount)` ("Heads up" / "On track", `HomeView.todayOverviewIsHeadsUp` :597); (c) `warningsHomePillValue(ready, count)` ("Checking…" / "All clear" / "N active", `WarningsDisplayPhase.homePillValue`); (d) `homePendingCount({ assignedTasks, leaveDecisions, qualificationExpiries, operativeMode })` (the Tasks chip: assigned open tasks plus leave decisions, or plus own qualification expiries for operatives, `HomeView.assignedTasksCount` :1576); (e) `homeUpNextRowText(row, booking, job, booker, location)` (titles, "07:30 · C123 · Booker", manager place names, the slot display name when a manager row has no time range ("Evening" for a stored `EVENING`; Android shows the start time alone until then), and the booker's email fallback, `HomeUpNextSupport.upcomingDaySections`) and a day-key heading text ("Monday 11th May", `dayHeadingWithOrdinal`); (f) for iOS: call `homeHeaderDayLabel` for the date line (today `todayWeekdayLine` uses the phone's zone) and `isAdminOutsideOperativeMode` for the Site map card; (g) for iOS: pass the operative's deadline job ids (`deadlineJobIds`) to `activeJobsCount` in `WorkAccess.homeActiveProjectCount` (today it passes none, so an operative's Home count leaves out jobs they reach only through a deadline, which the lists show under Active; known issue #43) | Home, Warnings, Wholesalers |
| P213 (new, 16 Dec, branch `home-overview-figures`) | Up next booker name: a `homeUpNextBookedByName(booking, roster)` export giving the booker's roster name with the iPhone's email fallback (`HomeUpNextSupport.upcomingDaySections`), so `homeUpNextLabourRowText` gets its `bookedByName` from the rulebook; Android passes `rosterPersonName` alone today (known issue #142 (6)) | Home |
| P25 (new) | ~~Android's own remembered-organisation key~~ **not needed** (25 Dec 2026): `chooseSessionOrganization` takes the remembered company, not the name it is kept under; Android keeps it under the rulebook's `IOS_SESSION_ORGANIZATION_STORAGE_KEY` in the phone's own private storage, and a new name would make every tester's phone forget its company once. `minimumAndroidBuild` stays P1 (done, 1.129.0) | Start-up |
| P29 (new, part 1) | A list-level `worksCards(jobs, now, timeZone, roster)`: today each card's `jobManagerDisplayName` call carries the whole roster (known issue #27) | Works lists |
| P29 (new, part 2, web only) | Web's menu (`dashboardNavigation.ts` `getDashboardNav`) asks `navigationPages` with `organizationSuperAdmin` from `isOrganizationSuperAdmin`, as iOS and Android do, so the organisation's creator gets the same pages (known issue #26) | Web menu |
| P29 (new, part 3; **shipped in 1.133.0**, on Android in branch `leave-note-report-first-day`) | Annual leave report's first day: `leaveReportFirstDayKey` in web `lib/canonical` (web uses the earliest of `employmentStartDate` and the person's earliest leave; iOS `joinDate` uses the catalogue row's start date, the `linkedUserId` row for an account with no email, else the account's creation). Android uses it since branch `leave-note-report-first-day` (PR #320), so earlier leave years can be chosen (known issue #28). Also for iOS: gate the report with `canViewAnnualLeaveAdjustments` instead of the Swift-only Edit User check | Leave |
| P31 (shipped 1.132.0 as `jobHiddenFromPerson` / `hiddenOperativeIdsAfterToggle`, used) | A job's View page: a `jobHiddenFromUser(job, userIds)` check (iOS ticks with an exact `hiddenOperativeUserIds.contains` in Swift; `visibleJobs` matches ids without case or `user:`), and the page's name search (known issue #31) | Job View |
| P32 (new) | **Shipped in 1.144.0** as `jobActiveUsers`, `canViewJobActiveUsers` and `jobActiveUserHoursText`, on Android in branch `booking-rules-144`; iOS still decides in Swift. Active users: `jobActiveUsers(input)` (people booked on a job, grouped by person, days, hours by each day's policy, date range, day-by-day rows) and `canViewJobActiveUsers(viewer, job)` (iOS: admin, or a manager assigned to the job, in Swift) (known issue #32) | Job page |
| P35 (done, rulebook 1.141.0) | Home "Getting started": the "Invite your team" count. Rulebook 1.141.0 `onboardingTeamCount({ roster, creatorUserId, userIdAliases })` (§33) leaves the creator out under every id they go by; Android passes `rosterPeople` of the users and the stored creator (branch `home-quick-actions-143`), so the card shows (known issue #35) | Home |
| P49 (new, wave 2) | A job's site location: which place the page shows and hands to maps. iOS `ProjectDetailView` decides in Swift: `locationDisplayText` (address, else the pin to 5 decimals), `hasValidAddress` (not "Site Location not available"), `geocodeAddress` (the stored pin for the map, else geocode the address) and `openInGoogleMaps` / `openInAppleMaps` (the pin first when stored). Proposal: `jobSiteLocation(job)` → `{ text, latitude, longitude, mapQuery }` in web `lib/canonical`. **Shipped** in rulebook 1.124.0 as the website's rule (owner decision 14 Dec): `openMapsForProject`, `isMappableSiteAddress`, `formatSiteAddress`, `formatPostcodeForDisplay`, `projectLocalityText`. Android's Maps buttons open `openMapsForProject`'s link (branch `job-maps-buttons-p49`, known issue #44 fixed); the map preview waits on a maps SDK and key from the owner (known issue #171) | Job page |
| P50 (new, wave 2) | Leave adjustments card ("Adjustments this leave year"): iOS `AnnualLeaveAdjustmentsCard.rows` keeps the person's adjustments whose `yearKey` equals the balance's in Swift, and writes each row's date from `createdAtMs` with the phone's zone and locale (`.formatted(date: .abbreviated)`). Proposal: `annualLeaveAdjustmentsForPerson` takes the leave year's `yearKey` (or a new `annualLeaveAdjustmentsForYear(adjustments, personIds, yearKey)`), and a day text for `createdAtMs` in the organisation's zone; then Android shows the card (known issue #46) | Annual leave |
| P43 (new, wave 2) | Settings hub header: the role pill (`settingsHubRoleBadge`: Admin for a super admin or admin access, Manager for `permissions.manager`, Operative for `permissions.operativeMode`, otherwise none; Android shows the label for `permissionLevelOf`, which always answers one of the three), the name fallback (`settingsHubDisplayName`: first name and surname, else the email's local part capitalised, else "Account") and the avatar initials (`PlannerUIInitials.from`). Proposal: `settingsProfileHeader(user, authEmail)` → `{ name, initials, roleBadge }` in web `lib/canonical` (known issue #39) | Settings |
| P46 (new) | The person as they are in another organisation: `loadDeviceSessionProfile` builds the session profile from `users/{uid}/orgMemberships/{orgId}` in Swift (`parseAppUserDocument` of the membership, `userPermissions(fromMembership:)`, `sessionPermissions(forMembersRole:isCreator:)` when there is no membership, the home document's name, email, phone and photo, `organizationSelfManageFlags`, `organizationLineManagerFields`). Proposal: one `sessionPersonForOrganization({ organizationId, userId, userDocument, membership, organization, lineManagerRecord })` returning the users-document-shaped person every rule reads, plus its active flag. Until then Android opens only the home organisation (`SessionGate.OrganizationNotOnAndroid`, checked before every other gate), and an account whose `users/{uid}` has no `organizationId` opens no company at all (owner question: do any real accounts lack it?) | Switch organisation, push taps |
| P47 (new) | ~~The switcher's rows~~ **Done**: `organizationSwitcherRows` (1.124.0) gives the order, the words and which companies can be opened; Android's Switch organisation asks it | Switch organisation |
| P48 (superseded by P77) | Delete my account: iOS `DeleteMyAccountView` reauthenticates and calls web's account-deletion service (`AccountDeletionClient`), deciding with `accountDeletionPath`. Android now calls the same route as written in web `app/api/account/delete/route.ts` (A22); what the rulebook should export so every client reads it the same is P77 | Gates, Settings |
| P60 (new, wave 3 slice 2) | **Done** (rulebook 1.175.0: `OFFLINE_REPLACE_OF_UNSENT_REPLACE_MESSAGE`, `OFFLINE_REPLACE_WHILE_SENDING_MESSAGE`; used since branch `offline-replace-words`). It was: the refusal text for an offline Replace that would remove a booking that is itself the unsent new booking of another queued Replace (and the "being sent right now" case). iOS words both in Swift (`OfflineOutboxStore.replaceOfUnsentReplaceMessage`: "That booking is still waiting to sync from an earlier Replace. Connect to the internet, or undo the earlier Replace, then try again."; `replaceWhileSendingMessage`). Proposal: both as rulebook text constants (for example `OFFLINE_REPLACE_OF_UNSENT_REPLACE_MESSAGE`, `OFFLINE_REPLACE_WHILE_SENDING_MESSAGE`) beside `OFFLINE_REPLACE_CHANGED_MESSAGE`. | Offline Replace |
| P61 (new, wave 3 slice 1 follow-ups) | **Done** (rulebook 1.172.0, `userEmailClaimPath` and `parseUserEmailClaim`; used since branch `profile-settings`). It was: the `userEmails` claim document: iOS `FirebaseBackend.linkedRowEmailClaims` and web `linkedRowEmailClaims` read `organizations/{orgId}/userEmails/{email}`'s `userId` directly in app code (Swift / TypeScript); the rulebook has neither the path nor a reader. Proposal: `userEmailClaimPath(orgId, email)` and `parseUserEmailClaim(data)` in web `lib/canonical`. Until then Android's `FirestoreLinkedRowReads` reads the `userId` text as iOS and web do, for the linked Operatives row copy (known issue #47) | My Profile |
| P72 (new, wave 3 slice 3B) | **Shipped in 1.146.0** as `overtimeReopenedNotifications`, on Android in branch `booking-rules-144`; iOS still decides in Swift. The overtime reopen notice as one rulebook builder. iOS `NotificationService.notifyOvertimeLineReopened` calls `overtimeLineReopened`, `overtimeReopenedRecipients` and `overtimeReopenedMessage`, but decides in Swift which notification type each recipient's row gets (`overtime_request_reviewed` for the booked person, `overtime_request_submitted` for a line manager), the line manager's `deepLinkUserId`, the actor (`notificationActorUserId`) and the related id (`notificationRelatedId(for:)` with every kind given the booking id, plus `paymentDayKey`), whether to send at all (only when the booked person's account is PAYE, `person.isPayeEmployment`) and which account that is (`notificationRecipientAccountId`). Proposal: `overtimeReopenedNotifications({ before, after, organization, timeZone, roster, operatives, users, actorUserId, organizationId, jobNumber, personName, reviews, requests })` in web `lib/canonical`, answering the full `notificationCreateFields` input (or the create fields) for each recipient, so iOS and Android both call it. Android sends it after a booking edit, delete or Replace (known issue #55 (1) fixed; differences #493) | Booking edit / delete |
| P73 (new, wave 3 slice 3C1) | **Shipped in 1.149.0** as `bookingPersonIsPayeOnDay` and `BOOKING_PERSON_PAYE_NOTE`, on Android in branch `job-day-list-149`; iOS still decides in Swift. Edit booking's PAYE note needs to know whether the booked person is PAYE on the booking's day. The pay-type rules exist in the rulebook (`employmentTypeOnDay`, `isPayeAccount`); what is Swift-only is finding the person's account: iOS `LabourBookingEditOptions.isPaye` (BookingHoursEditSheet.swift, about line 2405) matches the booking's operative row to a user account by email, then reads `AppUser.employmentType(on:)`. Proposal: a rulebook export for the operative-to-account match (or the note's whole decision, e.g. `bookingPersonIsPayeOnDay(booking, operatives, users, dayKey, timeZone)`), so Android does not copy the email match | Edit booking (`OperativeCustomHoursSheet`) |
| P74 (new, wave 3 slice 3C1, review) | **Shipped in 1.144.0** as `editSlotChoices`, `editSlotSave` and `EDIT_BOOKING_SLOT_LABELS`, on Android in branch `booking-rules-144`; iOS still decides in Swift. Edit booking's slot choices and the named-slot writes. iOS decides in Swift: which chips show (`slotOffered`: `allowedTimeSlotsOnDay` plus the slot the booking already stores; no chips for a stored Evening, Overtime or unknown slot), that a newly picked AM / PM writes `isBreakRemoved = false` while Full day keeps the switch (`validateAndSave`), and that a chipless slot saved on the times it opened with keeps its word and times (`openedTimesForChiplessSlot`). Proposal: one export such as `editSlotChoices(storedTimeSlot, dayKey, timeZone)` → the chips, the one selected on opening and its times, plus the save decision for a named slot (its `timeSlot`, clock times and `isBreakRemoved`), so iOS and Android both call it. | Edit booking (`OperativeCustomHoursSheet`, `ScheduleBookingEditSave`) |
| P75 (new, wave 3 slice 3C2, review) | **Shipped in 1.144.0** as `subcontractorBookingPeopleWriteFields` and `resolveSubcontractorBookingPeople`, on Android in branch `booking-rules-144`; iOS still works the names out in Swift (P572). A subcontractor booking's people. iOS `SubcontractorBookingEditSheet` saves the ticked contacts as `bookedContactIds` **and** their names as `bookedOperativeNames`, worked out in Swift (`SubcontractorStore.saveBooking` → `bookedOperativeNames(subcontractor:)`). `subcontractorBookingWriteFields` writes the two as one group but only from what it is given, and `resolveSubcontractorBookingPeople` shows the stored names first, so a client that sends only the ids leaves the old names on every platform. Proposal: an export such as `subcontractorBookingPeopleWriteFields(contactIds, subcontractor)` → `{ bookedContactIds, bookedOperativeNames }` (ids matched exactly as iOS does, `==` in `SubcontractorModels.swift`; when the firm isn't loaded iOS writes no names and keeps the stored ones), or a names-for-ids reader, plus `resolveSubcontractorBookingPeople` exported for showing who is booked. Known issue #59 is fixed | Subcontractor booking edit (`SubcontractorBookingEditSheet`, `SubcontractorStore`) |
| P76 (new, wave 3 slice 3C1b) | Edit booking's leave clash rows, two Swift / app-code pieces around `bookingLeaveConflicts`: (a) the row's detail "Annual leave booked · Full day" (`label` plus the slot, `FULL DAY` worded "Full day") is written in app code on every platform (web `lib/scheduling/leaveConflicts.ts` `leaveConflictDetail`, iOS `BookingLeaveConflict.detail`, Android a string resource). The rulebook already exports `leaveHalfDayLabel`, but it is not a drop-in: it gives "Full day" for a full day and adds a clock range for AM / PM (e.g. "AM 07:30–11:45" for a 07:30–16:00 day), where all three apps show the bare "AM" / "PM"; (b) the `people` entry for a stored booking person id is built differently: web `leaveCheckPersonForBookingId` and Android use `resolveBookingPerson` + `bookingIdsForPerson`, iOS `BookingLeaveConflictInputs.person(operativeId:)` also takes the Operatives row's `linkedUserId` as `userId` (the rulebook's `BookingPersonInput` operatives carry id, email and an optional name, no `linkedUserId`; iOS also falls back to the users row on the operative's email, then on the stored id). Proposal: export `leaveConflictDetail(row)` (or a `detail` field on each `bookingLeaveConflicts` row) and a `leaveCheckPerson(storedId, input)` (with `linkedUserId` on the operatives rows if iOS's match is the rule), so all three call them. Until then Android words "Full day" itself and follows web for the person (known issue #60) | Edit booking leave gate (`BookingConflictRowsView.swift`, `Rulebook+BookingLeaveConflicts.swift`) |
| P77 (new, A22 Delete my account) | Delete my account's client side is Swift-only on iOS (`AccountDeletionClient.swift`) and web-only on web (the call in `lib/account/requestAccountDelete.ts`, the page in `DeleteAccountDialog.tsx`, its words `ACCOUNT_DELETE_COPY` in `lib/account/accountDelete.ts`): (a) `account.delete` is not in `OFFLINE_ACTIONS` (an unknown id already reads `onlineOnly`; list it so the answer is deliberate); (b) the route's codes `handover_required`, `company_delete_required` (and the retired `sole_admin`) and its answer shape, exported as one reader such as `accountDeleteResponse(status, body)` → `{ outcome: deleted \| handover_required \| company_delete_required \| refused, message, handover?, orgs? }` (the `handover_required` 409 carries `orgId` / `orgName` at the top level, the `company_delete_required` 409 an `orgs[]` list; web's client counts any 2xx as deleted, iOS needs `ok: true`), including iOS's rewording (a 401 "Sign in required" or "Password is incorrect." after a local reauth shown as "The account could not be deleted.", 429 as "Try again later.", 501 as "The delete could not be completed.") if that is the rule; (c) whether an unclear answer (timeout, 502, iOS's "The account could not be deleted.", a wrong-password 401) means the account may already be gone, and what proves it (iOS `promoteIfAuthIsGone`, `sessionAfterFailure`: Firebase `reload` / token refresh failing with user-not-found, invalid-credential or token-expired); (d) the request check before anything is sent (`DELETE` exactly, a non-blank password, the support account refused: iOS `preflight` with `info@…`; web checks the support account only on the server, with its app-code `ownerAccountDeleteBlock` over the rulebook's existing `isPlatformOwnerEmail` / `PLATFORM_OWNER_EMAIL`, to reuse), as `accountDeleteRequestError({ typedConfirmation, password, email })`; iOS wants `DELETE` exactly and counts an all-spaces password as empty, web's dialog trims the word and accepts any non-empty password; (e) the consequences text (`ACCOUNT_DELETE_COPY.body`, worded in Swift on iOS) and the client messages ("Type DELETE and enter your current password.", "That password was not accepted.", "You need to sign in again.", "The account could not be deleted.", "The delete timed out. Try again.", "That request was not accepted."; web's dialog says "Type DELETE and enter your password to delete your account.") as exports; (f) what a client clears after a deletion (iOS clears the remembered organisation and the phone's store before sign-out; Android leaves the remembered organisation to `rememberedOrganizationSurvivesSignOut` / `shouldClearRememberedOrganization`); (g) one request time limit (iOS 20 seconds for the whole request, web none). Until then Android reads the route as written, shows the server's own sentences and iOS's local sentences, and does not probe (known issue #62) | Delete my account (`DeleteMyAccountView`, `AccountDeletionClient`) |
| P78 (new, wave 4 slice 1, A24) | **(a) shipped in 1.172.0** as `storedFileTarget`; on Android in branch `files-catalogue`. **Left: (b)**, no size limit in the rulebook. Original proposal: opening a stored file, two pieces: (a) **link or Storage**: iOS `StoredFileTarget` (`Core/StoredFileLink.swift`) and web `storedFileTarget` (`lib/healthSafety/storedFile.ts`, app code, not `lib/canonical`) decide with a pattern in app code: an http(s) link to a Firebase object (`/v0/b/{bucket}/o/{path}`) **without** `token=` opens through Storage (a fresh download link), any other link `safeExternalUrl` accepts opens as is, a `gs://` URL or bare path opens through Storage, anything else is no file. Proposal: `storedFileTarget(fileRef)` → `{ kind: 'url', url } \| { kind: 'storage', path } \| null` in web `lib/canonical` (with `storedFileKind` refusing a path no rule allows), used by web, iOS and Android. Until then Android opens an accepted link as that link only, so a tokenless Firebase link the server refuses fails on Android (known issue #64 (1)); (b) **a viewer download limit**: no app limits how large a file the viewers download; proposal: `VIEWER_DOWNLOAD_MAX_BYTES` (and its words) in the rulebook, so every app stops a download past it the same way (known issue #64 (9)) | Viewers |
| P79 (new, wave 4 slice 7, A49 WhatsApp) | The materials WhatsApp message's input, three pieces worked out in app code around `materialWhatsAppRows`: (a) **who signs**: iOS `MaterialsWhatsAppSheet.row` and web `MaterialsSendListSheet.tsx` pass the person's first name and surname, else their email, as `requestingUserName` (the same fallback signs the email request, web `senderName`); proposal: the rulebook decides it (a `materialSenderName(user)` export over the `parseUserDocument` row, or `materialWhatsAppRows` falling back to an email field), so every client signs the same. Android passes `displayName` only until then; (b) **the delivery's zone**: `MaterialWhatsAppInput.timeZone` exists and prints "Required delivery", but iOS `MaterialWhatsAppRulebook.payload` and web leave it out, so the script uses London; proposal, two routes for the owner to pick (owner question in `WEB_PROMPT_P78_P83.md`): web and iOS pass the organisation's zone (`organizationTimeZone(country)`), as Android does, or `materialWhatsAppRows` defaults to `organizationTimeZone(countryCode)` when `timeZone` is missing; (c) **the line fields**: iOS `quantityFieldsForScript` and web `materialSendQuantityFields` (`lib/materials/sendListLogic.ts`, not `lib/canonical`) shape each line's `unit` / `lengthDisplay` in app code; proposal: `materialWhatsAppRows` (and the email request) accept the line reader's rows as they are, or `lib/canonical` exports the shaper. Android passes the reader's fields (known issue #65); (d) **the order of lines and the first contact**: iOS passes the day's lines (`AdminManagerMaterialsView.materialsForSend`) and the wholesalers (`FirebaseBackend.loadWholesalers`) unsorted, web sorts lines by date, newest first (`ProjectMaterialsSection.tsx`); the order decides the message's line order, the `MATERIAL_WHATSAPP_ITEM_LIMIT` cut and the contact the page opens on. Proposal: the rulebook owns the line order and the default contact (owner question for web: iOS unsorted or web newest first). Android passes the readers' order until then (known issue #65 (10)) | Materials Send list |
| P80 (new, wave 4 slice 1, A24 Report this file) | **Shipped in 1.172.0** as `fileReportAllowed`; on Android in branch `files-catalogue`. Original proposal: who may report a file. iOS decides in Swift which files get the report menu: variation evidence hides it when the person uploaded the file or it is still pending (`VariationEvidenceTile`), and a person's own qualifications are reported only from `OperativeQualificationsEditorView`. Proposal: the rulebook answers it (for example a `fileReportAllowed({ surface, uploadedBy, uid, pending })` export, or `fileReportLinkLabel` taking those inputs), so every client offers the menu on the same files. The rulebook already reads the uploader from a Storage path (`storedFileUploader(path)`), so web can export the whole decision. Android offers it wherever `fileReportLinkLabel` answers (known issue #66) | Web |
| P81 (new, wave 4 slice 2, A34 Warnings) | The qualification rows' input as one rulebook step. iOS `WarningsComputation.qualificationRows` builds each operative's input in Swift: the row id is the stored document id, else `Booking.operativeMatchKey(for:)`; the email lowercased; `isActive`; the name; and each expiry from `Operative.rulebookAssignedQualificationExpiries`. It also falls back to the undismissed rows when `withoutDismissedQualificationRows` gives no answer, and reads `dismissedWarnings` once per scan, a failed read counting as none. Proposal: a rulebook `qualificationExpiryRowsForOperatives({ operatives: parseOperativeDocument rows, dismissedKeys, referenceIso, timeZone, scope })` that does all of it, so Android and iOS pass stored rows and nothing is assembled in app code. Android today passes the parsed row's `id`, `isActive`, lowercased `email` and `name` with `assignedQualificationExpiries`, and shows "Couldn't load the rules" instead of falling back (known issue #67). | Web |
| P82 (new, wave 4 slice 3, A50 catalogue) | Two catalogue pieces worked out in Swift: (a) **category suggestions**: iOS `MaterialCatalogueEditorSheet.categorySuggestions` (the catalogue's distinct trimmed categories, A to Z; the first six when nothing is typed, else those containing the typed text but not equal to it, case ignored); proposal: `materialCategorySuggestions(categories, typed)` in web `lib/canonical`, shown by all three apps. (b) **the upload limits line**: iOS shows a fixed "Max 5MB · 5,000 items" while the rulebook refuses a file over `MATERIAL_CATALOGUE_CSV_MAX_BYTES` (2 MB) or `MATERIAL_CATALOGUE_CSV_MAX_ROWS` (10,000 rows); proposal: export the line from those constants (for example `MATERIAL_CATALOGUE_CSV_LIMITS_TEXT`) and have iOS and Android show it. (c) **who made it**: iOS writes `createdByName` from Swift `AppUser.fullName` ("first surname", else the email); the rulebook's nearest export, `rosterPersonName`, falls back to the stored `name` / `displayName` instead; proposal: one export for the creator's name (or `materialCatalogueItemFields` taking the person) used by all three apps. (d) **refused permission**: no sentence for a catalogue change the person may no longer make; Android shows `OFFLINE_SYNC_RESULT_DETAIL_PERMISSION` ("you no longer have permission"); proposal: a `..._NOT_ALLOWED_MESSAGE` for it. Android shows no chips and no limits line until then (known issue #68). | Material catalogue editor, catalogue CSV |
| P149 (new, A22 Delete my account) | The App Check header on `POST /api/account/delete`. Android sends its token with the request since branch `old-briefs` (`WebAccountDeletionRoute`), and the request goes without one when none comes within 5 seconds. The website does not ask for it today, so nothing changes for anybody. ~~The header's name and the phone routes that take it as rulebook exports~~ (1.185.0 `APP_CHECK_HEADER`, `APP_CHECK_PHONE_ROUTES`, used by Android; no answer from the rules means no header, which nothing refuses today). Left: the same header on the iPhone (`AccountDeletionClient.swift` sends none); enforcement stays off until both phones send it | Delete my account |
| P166 (new, A34 Warnings unbooked and leave rows) | The people, roster, leave-people and leave-booking inputs of `unbookedLabourRows` and `leaveCoverageRows`. iOS builds them in Swift (`WarningsComputation.unbookedRows` / `leaveRows`: the person's name, `isAdmin`, the roster row's `isPlaceholder` and `profileWeight`, the leave people fold, the booking filter); web has them as rulebook functions in `lib/canonical/dailyOverviewPeople.ts` that are left out of `bundleEntry.ts`, so neither Android nor iOS can call them. Ask: export from `lib/canonical/bundleEntry.ts` (with a rulebook version bump) `labourPersonFromUser`, `labourRosterOperative`, `leavePeopleFrom`, `leaveCoverageRowsForDays` and `managerSiteBookingDisplayTitle` (`lib/canonical/dailyOverviewPeople.ts`; web's Warnings leave rows go through `leaveCoverageRowsForDays` (:472), which keeps only bookings `bookingOccupiesDay` allows and labels them with `managerSiteBookingDisplayTitle`). Ideally also a rulebook version of web's `unbookedLabourInputFromStores` (`lib/warnings/unbookedLabourWarnings.ts`), so no platform rebuilds the booking filter (only bookings where `bookingOccupiesDay(status)` is true; the rule's `LabourBooking` has no status). `holidayRecordLabourInput` is not needed on Android: `parseHolidayDocument` plus the packed `labourHolidayInput` cover it. iOS keeps leave rows in the viewer's scope with the packed `isWarningRowInScope`; Android will do the same. Then iOS swaps its Swift copies and Android wires Warnings (known issue #108). The card words and one-card-per-day grouping stay with P64 (a), (b) | Warnings |
| P167 (new, known issue #111, for iOS) | iOS `AnnualLeaveEmploymentModel` passes the raw pay-profile document to `annualLeaveEmploymentInput` as `fields`; Android reads it with `parsePayProfileDocument` first (AGENTS.md Rule 0). Same figures today. Proposal: iOS reads through `parsePayProfileDocument` too. No web change. | iOS |
| P168 (new, known issue #116, for iOS) | Weekend shading and blocking in Swift: iOS `AnnualLeaveCalendarRules.isWeekend` (leave calendar colour, `blockReason` and `bookingContainsWeekend`), `PayrollTimePolicyCatalog.isWeekend` (used by `ScheduleOperativeView` and `ScheduleDateSelectionPolicy`) and the job grid's `index >= 5` (`ProjectDetailView.schedulingGridHeader`, `ProjectSchedulingV2Support`) decide Saturday and Sunday from the calendar's weekday. The rulebook already answers it: `isWeekendDayKey(dayKey, timeZone)` (iOS wrapper `CanonicalBusinessEngine.isWeekendDayKey`, `Rulebook+BookingDayBreakdown.swift`). Android asks it for every day shown, in one trip (known issue #116). Same days today [Certain: the packed rule is ISO weekday 6 or 7 of the day key]. Proposal: iOS calls `isWeekendDayKey` in these places and drops them from its bypass baseline. No web change. | iOS |
| P169 (new, known issue #114, for web then iOS) | ~~On-site hours ("15h on site" in the booking editor's glance)~~ **Done** on Android: `bookingOnSiteHours(start, end)` (1.127.0, P211). Left: the iPhone still works it out in Swift (`BookingHoursEditSheet.onSiteHours`) | iOS |
| P295 (new, A50 catalogue upload, known issue #201) | The catalogue's offline id: `OFFLINE_ACTIONS` (1.128.0) lists no catalogue action, so Android's `offlineAvailability('catalogue.save')` gets the rulebook's answer for an unknown id (`onlineOnly`). Proposal: list `catalogue.save` (the editor's add, edit and remove, and the CSV upload) as `onlineOnly`, as 1.128.0 did for `wholesalers.save`, and name it in RULEBOOK §2, so iOS and Android ask the same id. | Material catalogue editor, catalogue CSV upload |
| P296 (new, A50 catalogue upload, known issue #201) | Words for the catalogue upload that match the 1.127.0 rule (`materialCatalogueImportPlan`). (a) **Replace**: iOS's Step 3 line "Erases every current catalogue item, then imports this file as new materials." and its "Replace entire catalogue?" text ("…all current catalogue items will be erased…") overstate what Replace removes: rows keep their items, and Update and Replace do the same thing. Recommended text, Step 3: "Makes the catalogue exactly this file: matching items are updated, new rows are added, and items not in the file are removed." Confirmation: "Every current catalogue item that is not in this file will be removed. Items in the file keep their Catalogue ID. Please download your current catalogue and save it before using this option." (b) **Refused rows**: iOS's "Some rows cannot be imported" alert lists the rows but does not say that, with any refused row, nothing is removed from the catalogue (`unreadRows`); a sentence for it. (c) **an upload stopped part way** ("N of M changes … were made", and a batch the server did not confirm) and (d) **one that did not start** (not signed in to the organisation yet, another upload running) have no rulebook sentence; Android shows its own. Proposal: export these sentences from `lib/canonical/materialCatalogueImport.ts` for all three apps. | Catalogue CSV upload |
| P303 (new, A60 Edit user trade, known issue #150) | Changing a person's trade on Edit user. iOS decides in Swift who may change it (`EditUserView`: `canEditPermissionsMatrix` and `dayRateEligible`, i.e. operative mode, manager or admin access), refuses with a Swift-only sentence ("Please choose a trade type. If you select Other, enter the trade name.") and then copies the trade to the roster row (`UserStore.updateUserStaffTrade`, `syncStaffTradeFromUserToRoster`). Ask web for: (a) a `trade` section in `editUserAccess` (editable / shown), (b) the refusal message as a constant beside `INVITE_TRADE_REQUIRED_MESSAGE`, (c) confirm that the save is `userProfileWriteFields` with `tradeTypePreset` / `tradeTypeCustom` and the roster copy is `linkedRosterRowFor` + `linkedRosterRowProfileFields` with actor `staff`. Then Android builds the picker Add user uses. | Web (shipped in 1.146.0, used) |
| P440 (new, A49 delivery editor, known issue #340) | ~~**A delivery on a clock-change day.**~~ Fixed in rulebook 1.135.0: `materialDeliveryInstant(dayKey, clockMinutes, timeZone)` builds the instant from the wall-clock time in the zone (London 29 Mar 2026 09:00 is 08:00 UTC); pinned in `MaterialWhatsAppRulesTest`. Android calls it unchanged (branch `materials-order-emails`). | Materials Send list (delivery editor), WhatsApp order |
| P340 (new, A48 material lines, known issue #240) | ~~**Who may edit or delete a material line**~~ **Done** on Android: `canManageMaterialLine` (1.156.0) | Materials (A48) |
| P341 (new, A48 material lines, known issue #240) | **The "Material added" notice.** iOS `NotificationService.notifyMaterialAdded` writes, in Swift, a notice titled "Material added" ("X added Y on Z.") to the job's managers when a line is added. Proposal: a rulebook builder for its recipients and words (`materialAddedNotice(line, job, adder, roster)` giving `notificationCreateFields` input), used by all three apps. Android sends no notice until then. | Materials (A48) |
| P342 (new, A48 material lines, known issue #240) | **A custom line added to the catalogue.** When an admin saves a line that is not from the catalogue, iOS (`upsertMaterialCatalogueFromMaterial`, `MaterialCatalogDuplicateDetection`) adds or updates a catalogue item in Swift, matching by name and code. Proposal: a rulebook plan for it (`materialCatalogueUpsertFromLine(line, catalogue)` giving the write, or none), with the duplicate rule P68 asks for, used by all three apps. Android leaves the catalogue unchanged until then. | Materials (A48), Material catalogue (A50) |
| P400 (new, A49 email, known issue #300) | ~~**One wholesaler per order.**~~ In rulebook 1.135.0 (`materialOrderWholesalerCheck`, `MATERIAL_ORDER_ONE_WHOLESALER_TITLE` / `_MESSAGE`), used by Android (branch `materials-order-emails`). iOS still decides it in Swift (`MaterialsSendListSheet.beginSend`), web in `orderBlockedForMultipleWholesalers` (`lib/materials/sendListLogic.ts`); both give the same answer. | Materials Send list |
| P401 (new, A49 email, known issue #300) | ~~**The resend review.**~~ In rulebook 1.135.0 (`partitionMaterialsForResend`, `resendHeadline`, `resendSubheadline`, `MATERIAL_RESEND_REVIEW_COPY`), used by Android (branch `materials-order-emails`). iOS still decides it in Swift (`beginSend`, `MaterialsResendIncludeExcludeSheet`), web calls the rulebook's `partitionMaterialsForResend`. | Materials Send list |
| P402 (new, A49 email, known issue #300) | ~~**A one-off row's address**~~ **Done** on Android: `materialOneOffRecipient` and `materialOneOffNeedsName` (1.147.0) | Materials Send list |
| P403 (new, A49 email, known issue #300) | ~~**An address added twice**~~ **Done** on Android: `materialOneOffRecipientsWith` (1.160.0) puts the new row in place of the old one | Materials Send list |
| P404 (new, A49 email, known issue #300) | ~~**The send's write values**~~ **Done** on Android (branch `rules-left`): `materialSendStatusUpdate` and `materialSendRecordCreateDocument` (1.147.0) give the fields and name the ones stored as Timestamps; Kotlin named them itself before. What is stored is the same. The iPhone still names them in Swift | Materials Send list |
| P405 (new, A49 email, known issue #300) | ~~**Retries**~~ **Done** on Android: `materialSendRetryStep` (1.147.0), which the iPhone asks too (`MaterialRequestSendRetry`) | Materials Send list |
| P410 (new, A63, known issue #310) | Notices when someone else books, changes or removes your leave. RULEBOOK §13 names `holiday_booked_for_you` and `holiday_cancelled_by_manager` (recipients `holidayDecisionRecipients`) but no export words them. Proposal: `holidayBookedForYouNotice({ holidayId, recipientUserId, bookedByName, startDayKey, endDayKey, timeSlot })` and `holidayCancelledByManagerNotice({ … })` returning `{ id, type, title, message, userId, relatedId }` as `holidayDecisionNotice` does (iOS `notifyAnnualLeaveBookingConfirmation`, `notifyAnnualLeaveCancelledByManager`); and a rulebook answer for the Operatives row that belongs to an account (iOS matches it by email in `AnnualLeavePersonBuilder.candidateRows`), so a booking for someone writes the same `operativeId` on every platform. | Leave |
| P411 (new, A63, known issue #310) | Removing someone else's approved leave from their calendar (iOS "Remove this annual leave day", `removeApprovedBooking` → `HolidayStore.deleteBooking`, allowed by `canDecideLeave`): an `OFFLINE_ACTIONS` id for it (online only, as `approvals.annual_leave`) and the words iOS uses ("Remove annual leave?", "Are you sure you want to remove this user's annual leave booking? It has already been approved and booked in.", "Annual leave deleted."), so Android can build it. Pairs with P300 (a), removing your own. | Leave |
| P299 (new, A61 / A62, known issue #203; **shipped in 1.132.0**, used) | One reading of a cancellation request. The reader (`parseHolidayDocument`) marks a record stored with only `cancellationRequestedAt` as `cancellationRequested: true` but does not keep the time; `holidayCancellationRequested`, given that reader record (as Android and iOS pass it to `leaveDecisionActions`, `ownLeaveRowAction` and `leaveDecisionQueue`), reads only `cancellationRequestedAt` / `cancellationRequestedByUserId` and answers no. So such a record shows "Cancellation requested" but offers no decision, and its owner is offered "Request cancellation" again. Proposal: `holidayCancellationRequested` also counts `cancellationRequested === true`, or the reader keeps `cancellationRequestedAt`. | Web (shipped in 1.132.0) |
| P300 (new, A61 / A62, known issue #203) | What 1.131.0 left in Swift around leave decisions: (a) **removing your own leave** (`ownLeaveRowAction` → `remove` for a self-booker): an `OFFLINE_ACTIONS` id for it and the words iOS uses (confirmation, "Annual leave removed."), so Android can build Remove (iOS `HolidayStore.deleteBooking`); (b) **the line-manager peer notice** of a decision: a `lineManagerPeerNotice({ kind, holidayId, recipientUserId, deciderName, requesterName, startDayKey, endDayKey, timeSlot })` row builder (iOS `notifyLineManagerPeerAction`, "{decider} approved {name}'s annual leave request. {dates}", recipients `lineManagerPeerRecipients`), as `holidayDecisionNotice` does for the requester. | Web |
| P480 (new, A55 / A56 Delete user, known issue #380) | ~~Which Operatives / Managers rows belong to a person being deleted~~ **Done** in 1.178.0 (branch `signed-and-deleted`): `personRosterRowsReadPlan`, `personRosterRowBelongs`, `personRosterRowLink`. Left for the owner: whether a delete stops when one of these reads fails, as on Android and the iPhone, or goes on, as on the website | Edit user › Delete user |
| P481 (new, A55 / A56 Delete user, known issue #381) | ~~The "Operative deleted" notification~~ **Done** in 1.178.0 (branch `signed-and-deleted`): `operativeDeletedNotice`. Left for the owner: whether somebody deleted a second time under the same login gives a second notice, as on the website, or none, as on Android and the iPhone | Edit user › Delete user |
| P482 (new, A61, known issue #383; part answered by rulebook 1.144.0, the rest is with web) | My leave's two sections: `leaveRowsForPerson` gives the lists, the row titles and the status words Android now shows (branch `leave-lists-144`). Still to come from web: the iPhone's one row for leave booked back to back and newest first in "Your requests", by start day and inside `leaveRowsForPerson` (the iPhone and the website each sort it themselves today) (web owner questions of 23 Dec, "leave rows"; known issue #481); the two headings and empty sentences are each app's own words. | My leave |
| P483 (new, A55 / A56 Delete user, known issue #384) | ~~The "Delete user?" question for a manager with bookings~~ **Done** in 1.178.0 (branch `resend-and-question`) and, with what happens to the bookings, in 1.181.0 (branch `pay-1181`): `deleteUserQuestion(person, { actorManagesOperatives })`, told of the signed-in person what `userDeleteWrites` is: "Delete Sam Lee? Their bookings from today on are removed; past ones stay. This cannot be undone.", and for a manager with the Operatives permission, whose delete leaves today's bookings, "from tomorrow on". The same on Edit user, Manage users and Operatives. The iPhone's own sentences (one of them untrue) go in an iOS chat | Edit user › Delete user |
| P490 (new, A65 sign, known issue #402) | Answered in rulebook 1.151.0: `timesheetOwnerSignNext` puts the signature, the bookings signed and a self-signed person's cleared line manager sign-off on the sheet. Used by Android's own-sheet signing (branch `own-timesheet-sign`) | Timesheets |
| P491 (new, A65 save, known issue #402) | Answered in rulebook 1.151.0: `timesheetSnapshotStep` says what each save asks `timesheetSignedSnapshot` for. Android asks it when the person signs (branch `own-timesheet-sign`) | Timesheets |
| P492 (new, A65 money entry, known issue #402) | The price work and expense entry forms' defaults and checks ("Untitled price work" / "Untitled expense", a new entry's id, the date and end date checks) are web and iOS screen code | Timesheets |
| P493 (new, A65, known issue #402) | Answered in rulebook 1.151.0 (owner decision 23 Dec): `timesheetClearedSignatures` clears `approvedAt` too and keeps every decision the line manager made. Android clears signatures only once price work and expenses can be entered (known issue #400) | Timesheets |
| P494 (new, A65 adjustments, known issue #403) | **Shipped in 1.151.0** and used on Android (`timesheetLineAmountShown`, `timesheetTotalsShown`, `timesheetEntryListTitles`); the iPhone still decides it in Swift. When the person's own sheet shows a line manager's adjustment (a labour line or extra at another amount, declined, struck through; the submitted extras and "Includes line manager adjustments") as one rule; today iOS `TimesheetAdjustedAmountText` and web decide it | Timesheets |
| P495 (new, A65 pay profile, known issue #404) | Answered in rulebook 1.151.0: `personPayProfileIds` (their own id, then former ids) and `personPayProfile` say which private pay counts. Android prices the own sheet by them (branch `own-timesheet-sign`) | Timesheets |
| P496 (new, A65, known issue #405) | ~~A rulebook constant for the pay-rate history collection~~ **Done**: `PAY_RATE_HISTORY_COLLECTION` (1.151.0), used on Android | Timesheets |
| P497 (new, A67 ⚙, known issue #408) | ~~How typed text becomes an amount in the reviewer's ⚙ box (currency sign, thousands comma, decimal comma)~~ **Answered with P778 (rulebook 1.181.0) and built** (branch `money-1181`): `typedMoney`, for the ⚙ box and every typed pay rate | Timesheets |
| P498 (new, A67 ⚙, known issue #409) | What the ⚙ box opens with and what its "Original:" line shows (iOS and web both show the revised amount, else the entry's own, and label it "Original"); a rule would let every app show the entry's own amount there if the owner wants | Timesheets |
| P500 (new, A63 notices, known issue #310) | A notice for leave on a catalogue row with no account. `holidayDecisionRecipients(leaveDecisionRequester(record, roster), …)` answers the row's own `operativeId` for a record with no `userId` (`leaveDecisionRequester` falls back to `{ id }`), so `holidayBookedForYouNotice` / `holidayCancelledByManagerNotice` / `holidayDecisionNotice` word a row to an id no account has; the iPhone sends none then (`resolvedNotificationUserId` finds no account; `booking.userId ?? person.userId` is nil). Proposal: the recipients export answers no one for a requester that is not a roster account (or the notice builders return null for one), so no app writes an unread notice row. Until then Android follows the rulebook. | Leave |
| P510 (new, A49 resend review, known issue #420) | ~~**A material line's status in words**~~ **Done** on Android: `MATERIAL_STATUS_LABELS` (1.157.0) on the Materials page, the Send list and "Review materials" | Materials, Send list |
| P530 (new, A71 company logo, known issue #443) | What Company details' logo still decides outside the rulebook (1.141.0 gave the path and the write only): (a) **its words**: iOS says "Company logo is too large. It must be 5 MB or smaller.", "Failed to process logo image" and "Could not read that PDF." in Swift; Android shows `uploadAllowed`'s refusal and its own "Could not read that file." / "Couldn't upload the logo — try again" — proposal: `COMPANY_LOGO_*` messages as `PROFILE_PHOTO_TOO_LARGE_MESSAGE` / `PROFILE_PHOTO_PROCESS_FAILED_MESSAGE`; (b) **whether a stored logo is a PDF** for the preview (iOS `CompanyLogoPreviewKind.isPDF`: the path ends `.pdf`, shown as "PDF logo"; a failed load "Couldn't load") — proposal: `companyLogoPreviewKind(url)` → `image` / `pdf` / `none` with its labels; (c) **the redraw's numbers**: §24 states the redraw (EXIF / GPS dropped, at most 2560 px on the long edge, about 2.5 MB, a JPEG stays JPEG and anything else becomes PNG) and Android does it; it does not state the JPEG quality or the steps that bring a photo to about 2.5 MB, so Android uses the profile photo's (iOS's Swift numbers, known issue #172, P263); iOS redraws a logo to 900 px wide at JPEG 0.75, which differs from §24 — proposal: those numbers as exports, e.g. `uploadRedrawPlan('company_logo', sourceContentType)`; (d) **the footer**: iOS "Image or PDF, up to 5 MB. Shown on Home and Site Audit report header."; Android shows `uploadAllowedHint('company_logo')` then the second sentence — proposal: one footer text from the rulebook. Paste-ready: `docs/reports/WEB_PROMPT_P530.md`. | Company details › Company logo |
| P550 (new, A32, known issue #480) | "Booking cancelled" input from a stored booking. Each app maps its reader's row into `CancelledBooking` itself (`personId` = `operativeId` or `userId`, `dayKey` = `dateMs` in the organisation zone, the status, `bookedBy` / `bookedByUserId`, the place); web does it in `lib/notifications/bookingCancelledNotices.ts` `cancelledBookingInput`, Android in `BookingCancelledNotifier`. Proposal: `cancelledBookingFromStored(collection, readerRow, timeZone)` (or `bookingCancelledNotices` accepting the reader's row with its collection), so no app copies the mapping. Web prompt `docs/reports/WEB_PROMPT_P550.md`. | Bookings |
| P561 (new, A45 Clients, known issue #560) | **Done:** rulebook 1.158.0, used on Android by branch `clients-job-types-build` (`clientJobs`). A client's jobs. Web lists projects whose `client.id` is the client's (never small works), iOS projects and small works, each in its own code, then `visibleWorks`. **Owner, 23 Dec 2026: projects and small works.** | Client details |
| P562 (new, A45 New client, known issue #560) | **Done:** rulebook 1.158.0, used on Android by branch `clients-job-types-build` (`clientCreateDocument`). The new client document. Web and iOS build it themselves (a new UUID, `""` for empty fields, `createdAt` and `updatedAt`; web's lacks `updatedBy` / `updatedFrom`). **Owner, 23 Dec 2026: `updatedAt` saved; an empty field stays `""`.** | New client |
| P563 (new, A45 Edit client, known issue #560) | **Done:** rulebook 1.158.0, used on Android by branch `clients-job-types-build` (`clientEditFields`). What an edit hands `clientWriteFields`, built by each app; both save `updatedAt` as the server time. **Owner, 23 Dec 2026: keep `updatedAt`; an emptied field stays `""`.** | Edit client |
| P564 (new, A45 New client, known issue #560) | **Done:** rulebook 1.158.0, used on Android by branch `clients-job-types-build` (`clientCreatedNotices`). The "New Client Created" notices: web (`notifyClientCreated`) and iOS (`NotificationService.notifyClientCreated`) build the words and rows themselves. Proposal: `clientCreatedNotices(client, context)`, as `jobCreatedNotices`. | New client |
| P565 (new, A45 Edit client, known issue #560) | **Done:** rulebook 1.158.0, used on Android by branch `clients-job-types-build` (`canDeleteClient`). Who sees Delete client: web admins only (`hasAdminAccess`), iOS everyone who can edit (the server refuses non-admins). **Owner, 23 Dec 2026: admins only.** | Edit client |
| P566 (new, A45 Job types, known issue #560) | **Done:** rulebook 1.158.0, used on Android by branch `clients-job-types-build` (`jobTypesRecoveredFromJobs`). The job type names recovered from jobs (`mergeJobTypeCatalogues`' `recovered`): web reads `jobType`, `type`, `worksType`, `projectWorksType` and `customJobType`, iOS `customJobType` and `jobType`, each in its own code. Proposal: `jobTypesRecoveredFromJobs(jobs)`. | Job types |
| P567 (new, A45 Job types, known issue #560) | **Done:** rulebook 1.158.0, used on Android by branch `clients-job-types-build` (`offlineAvailability` for `clients.save`, `clients.delete`, `settings.job_types`). Job types offline: iOS treats it as online-only organisation settings; `OFFLINE_ACTIONS` has no id for it. Proposal: name `settings.job_types` (online only), and the client writes, save and delete (online only, as the iPhone treats them). | Job types, Clients |
| P568 (new, A45 Clients, known issue #560) | **Done:** rulebook 1.158.0, used on Android by branch `clients-job-types-build` (`clientsListOrder`). The Clients list order. Web sorts by name ignoring case (`ClientsScreen.tsx`); iOS shows the stored order. **Owner, 23 Dec 2026: by name.** | Clients |
| P569 (new, A62 / A63) | What the Team and person pages still need after 1.144.0 (`docs/reports/WEB_PROMPT_P569.md`). **(a)** One builder for the Team list's rows. `annualLeaveTeamFilter`, `annualLeaveTeamSorted` and `annualLeaveTeamTrades` (1.144.0) take rows with a name, sort names and a trade, but no export builds such a row from a person: the website does it in `lib/annualLeave/annualLeavePerson.ts` and the iPhone in `AnnualLeavePersonBuilder` (Swift), and the iPhone leaves "General" out of the trade choices where the website keeps it. Proposal: an export that gives, for `annualLeaveTeamPeople`'s people and the Operatives rows, each row's display name, subtitle (role hint), trade label, first-name and surname sort keys, and says whether "General" is a choice. Until then Android shows no search, order or trade filter on Team, no trade on a row or card, and no role hint or trade pill on the person page. **(b)** Two team figures the iPhone adds up in Swift: "Remaining after: X of Y" on a waiting request (`remainingAfterNote`) and "Days booked" on the team hero (`teamDaysBooked`, every person's booked days this leave year). Proposal: an export for each, from `annualLeaveBalance`'s inputs for the person (and nothing where the person has no allowance), saying who may see it. Until then Android shows neither. **(c)** The person page's lists. The iPhone shows "Booked annual leave" (all approved, newest first), "Pending requests" (pending, newest first) and "Upcoming booked annual leave" (approved, no cancellation asked, not over); `leaveRowsForPerson` gives `upcoming` with pending and cancelling leave in it and `requests` with cancellations in it, in the order given. Proposal: the owner says which the person page should have on every platform, then `leaveRowsForPerson` (or an option of it) gives those lists. Until then Android shows the rulebook's two lists and, under them, every record (known issue #483). | Annual leave |
| P570 (new, A32, known issue #490) | **What a break-only change writes in Edit booking.** **Shipped in 1.160.0**, on Android in branch `sync-rulebook-1.161.0`: `editSlotSave` gives `hoursChanged`, a Full day keeps its own times when only its break moves, and an Evening with its own times becomes custom hours, as on web. **Changed in 1.188.0:** an Evening or Overtime keeps its slot and times when only its break moves (branch `r188-work`), as the iPhone. What was asked: only the "Unpaid break" switch moved, not the slot or a time: (a) on a stored Evening or Overtime booking web saves the whole slot as custom hours (its `timesChanged` includes the break), iOS keeps the word and writes only `isBreakRemoved`; (b) on a Full day that stores its own clock times (07:00–15:00) `editSlotSave` removes the times, so the day would be paid as the standard day, iOS keeps them. Proposal: `editSlotSave` takes `breakChanged` apart from `timesChanged` and gives back the stored slot and times with the new break when only the break moved (RULEBOOK §1 "never re-save what you didn't change"), or the rulebook says a break change is a times change. Also for iOS: take `editSlotChoices` / `editSlotSave` in place of `slotOffered` and `validateAndSave`. | Edit booking |
| P571 (new, A39 / A41, known issue #491) | **iPhone: take the rulebook's Active users.** The owner's part is answered in 1.160.0 (different days, shown to the nearest half hour), on web and Android. Left, for the iPhone: (a) iOS builds the list, the hours and who may see it in Swift: call `jobActiveUsers` and `canViewJobActiveUsers`. (b) iOS lists only the bookings its stores have downloaded (from today unless a screen asked for earlier days), so people who worked only before that are missing; RULEBOOK §1 says a history screen asks for the full archive (`bookingLoadStart` with `fullHistory`), as web and Android do. (c) iOS shows the number of bookings as "days" (two bookings on one day read "2 days"); the rulebook's `days` are different days. (d) `jobActiveUserHoursText` rounds one person's single day to the half hour (6.75h reads "7h"); the iPhone shows that day's exact paid hours. | Active users |
| P572 (new, A33, known issue #492) | **One way to name a firm booking's people.** **Shipped in 1.160.0** (the rule takes the stored booking: the same people write nothing, and somebody the firm no longer lists keeps their name), on web, and on Android in branch `sync-rulebook-1.161.0`. Left: the iPhone. What was asked: (a) web's `pickedPeopleFields` and iOS's `bookedOperativeNames(subcontractor:)` call `subcontractorBookingPeopleWriteFields` unchanged (letter case ignored; a firm that is not loaded leaves the stored names). (b) A person on the booking whom the firm no longer lists: today the id stays and the name is dropped at the next change of ticks. The owner chose to keep the name (23 Dec). `docs/reports/WEB_PROMPT_P572.md` | Subcontractor booking edit, Schedule subcontractor |
| P573 (new, A32 / A68, known issues #493 and #72 (3)) | **Two small gaps around the overtime notices.** (a) **A name for the reopen notice's row id.** The rulebook gives the row whole but not its id: iOS uses a random UUID, so a retry can write the row twice; Android uses `notificationDocumentId("overtimeReopened\|{change}\|{booking}\|{recipient}")`. Proposal: `overtimeReopenedNotifications` takes a `changeId` and gives each row its `id`, as `bookingCancelledNotices` does. (b) **Who returned the overtime.** RULEBOOK §13 names a person in a notice with `noticePersonName` (name, else email). Web and iOS pass `overtimeReturnedMessage` the decider's first name and surname or nothing ("Your line manager has returned…"); Android passes their email then. Owner question: the email, or "Your line manager" / "An admin"? Then all three pass the same. `docs/reports/WEB_PROMPT_P573.md` | Booking edit / delete / Replace, Overtime return |
| P580 (new, A28, known issue #500) | Book labour's clock page: `bookLabourOperativeDraft` gives one quick button ("Full day"; none on a day with one slot); iOS shows FULL DAY / AM / PM, each `offeredSlots` allows. Web: return the AM and PM windows in `quickSlots`, or confirm "Full day" only | Book labour |
| P581 (new, A28, known issue #501) | **Withdrawn:** the iPhone has this view in its code and never shows it, so the pages match. Book labour's clock page: iOS draws the day's timeline (`BookLabourRectifyTimeline`, existing bookings and the new one) in Swift. Web: a rulebook function giving the timeline's blocks, or a decision that mobile shows none | Book labour |
| P583 (new, A28, known issue #503) | Book labour's clock page wheels: iOS steps 30 minutes and keeps Start at least 30 minutes before End (Swift ranges); the rulebook has `MIN_DRAFT` inside `bookLabourOperativeDraft` but no wheel step or range. Web: export the step and the allowed ranges | Book labour |
| P584 (new, A28, known issue #504; owner decision: iOS and the rulebook differ) | Book labour's clock page opening draft: iOS starts with "No break on this booking" on when the day pays every hour at a multiplier (`allHoursAtMultiplier`, Swift); `bookLabourOperativeDraft` starts with the break on. Owner: which one? | Book labour |
| P590 (new, A52 editor, known issue #512) | ~~**The standard variation trades and the picker's order.**~~ **Done** in 1.178.0 (branch `variation-rules`): `VARIATION_STANDARD_TRADES`, `variationTradeOptions(customTrades)` | Variations |
| P591 (new, A52 editor, known issue #516) | **The job name stored on a variation.** Web `parentDisplayName(jobNumber, siteName)` answers "Job" when both are blank, iOS an empty text. The owner chooses the wording; web exports it | Variations |
| P592 (new, A52 editor, known issue #513) | ~~**The "Hours each" shortcuts**~~ **Done** in 1.181.0 (owner, 25 Dec: as the iPhone): `variationHourShortcuts({ policy, dayKey })` answers "Half day", "Full day" and "Day + 2" from the company's own working hours, none while they are not known; Android shows them (branch `vars-audit-1181`) | Variations |
| P593 (new, A52 editor, known issue #514) | ~~**A catalogue item's unit on a variation.**~~ **Done** in 1.178.0 (branch `variation-rules`): `variationMaterialUnitFor(defaultUnit)` | Variations |
| P594 (new, A52 editor, known issue #517) | ~~**Merging two labour lines of one trade.**~~ **Done** in 1.178.0 (branch `variation-rules`): `variationLabourMergedLine(existing, added)` | Variations |
| P595 (new, A52 editor, known issue #518) | ~~**A material with no quantity typed.**~~ **Done** in 1.178.0 (branch `variation-rules`): `variationMaterialQuantityTyped(typed)` | Variations |
| P596 (new, A52 editor, known issues #517 and #519) | ~~(a) When two labour lines are the same trade~~ **Done** in 1.178.0 (branch `variation-rules`): `variationLabourTwin(lines, trade)`. ~~(b) The name stored for a person with no name~~ **Answered** by `personSignatureName` (known issue #519). ~~(c) The stored `parentName`~~ **Done** in 1.158.0 (`variationParentName`) | Variations |
| P597 (new, A66 timesheet PDF, known issue #412) | **Money on the timesheet PDF is never shortened.** Web `lib/timesheets/invoicePdf.ts` cuts the row amount to 56 pt, the total to 74 pt and each value under a label to its column with "…", and the iPhone's `InvoicePDFBuilder` row amount is cut the same way, so "CA$1,234.56" (67.8 pt in a row, 82.5 pt in the total) or "Rate not set" (80.1 pt) prints cut. Proposal: one drawing rule for the invoice family's PDFs on all three apps: the amount and the total end at the table's inner edge and are drawn smaller until whole, a value under a label wraps to two lines (smaller if needed), notes wrap. Android does this now (`TimesheetPdf.kt`). Paste-ready: `docs/reports/WEB_PROMPT_P597.md` | Timesheet PDF |
| P601 (new, A65 sign, known issue #574) | **Shipped in 1.167.0**: `timesheetSavePlan` refuses a new signature when what it signs for changed after the page was opened (`loaded`, `bookingsShown`, `TIMESHEET_SIGN_CHANGED_MESSAGE`); on Android in branch `ready-1167`. Not part of it: the loading and "not waiting for your signature" words beside the button, still each app's own (`docs/reports/WEB_PROMPT_P601.md`) | Timesheets |
| P610 (new, A54 issue a toolbox talk, known issue #582) | **Shipped in 1.166.0** as `sameTalk` and `notOnIssueUserIds` (`toolboxTalkIssueWrite`), `addedUserIds` and `earlierTry` (`toolboxTalkAddRecipientsWrite`), the sentences in `TOOLBOX_ISSUE_COPY` and `toolboxTalkNotNotifiedText`; on Android in branch `use-rulebook-1166`. The sentences are proposed: the owner has not confirmed them. Original proposal: What a repeated `issueId` came to: `toolboxTalkIssueWrite` answers `none` alone. Proposal: with `none`, also whether the stored talk is the one picked and which of the picked people are not on it; notices for people a retry of `toolboxTalkAddRecipientsWrite` finds already added; and words for it (`TOOLBOX_ISSUE_COPY`: already sent or scheduled, the new people added, another talk had been sent, nobody new, could not be confirmed, N people could not be notified). The iPhone makes a new id per press and has no such answer | Health & Safety |
| P620 (new, A35, known issue #590) | **Shipped in 1.176.0** (`reportReadsCheck` `bankHolidaysFailed`, `bankHolidayServiceAnswer`), on Android on branch `weekly-report-1176`: a failed load stops the report, and a country with no list has none. Original proposal: **Bank holidays that cannot be loaded.** RULEBOOK §7 lets Generate Report run only when "the bank holidays are loaded". All three apps count a failed load, and a country the holiday service has no list for, as loaded (owner 24 Dec for Android), so a report can count a bank holiday as leave and say nothing. Proposal: the rulebook says whether the report goes on in each case, and the words that tell the reader | Weekly report |
| P621 (new, A35, known issue #591) | **The list of deleted people that cannot be read.** `reportReadsCheck` has no input for it. All three apps carry on without it (owner 24 Dec for Android), so a deleted person's leave loses their name and nothing says so. Proposal: `formerPeopleFailed` in `reportReadsCheck`, or a line saying the report may go on without it | Weekly report |
| P622 (new, A35, A36, known issue #594) | **Answered for the Weekly report in 1.176.0** (`organizationPayPerson`, `weeklyReportUnreadNames`, `weeklyReportUnreadNotice`), on Android on branch `weekly-report-1176`. **The rate on the other pages** in 1.189.0 (branches `pay-people`, `pay-sheets`) and **the active flag** in 1.191.0 (`isActiveHere`, branch `r191-company`, known issue #878). Still open: their leave settings on another person's page, and what the other pages say about somebody the server refuses. Original proposal: **What this company sees of somebody whose users document names another company.** `rosterMembersForOrganization` gives who and at which level; the rest of their document stays as stored, on all three apps. So this company's report uses the other company's rate when there is no pay profile here (or private pay is off), and the other company's active flag. Proposal: web decides for all three apps whether that is right, whether the membership must be read, and what a refused or failed read says (a refused person is left out with nothing said) | Weekly report, Payrun Snapshot, then every page with a roster |
| P630 (new, A43, known issue #155) | **Shipped in 1.166.0** as `canManageDeadlines(user)`; on Android in branch `use-rulebook-1166` (the deadline pages and `DeadlineEditor`; without an answer nothing can be changed and the page says the rules could not be loaded). iOS still asks `!isOperativeMode()`. Original proposal: **Who may add and change deadlines**: `canManageDeadlines(user)` answering yes or no. Each app asks in its own words (Android: `permissionLevelOf` is admin or manager; web and the iPhone: not in operative mode). All three give the same answer today; this is only so there is one function to ask | Deadlines |
| P631 (new, A43, known issue #600) | ~~**Who can be put on a deadline**~~ **Done** in 1.181.0 (owner, 25 Dec: the iPhone's list on every app; branch `deadline-notice-1181`): `deadlinePeopleForJob`, every active person, those who have not joined yet included | Deadlines |
| P632 (new, A43, known issue #600) | ~~**People on this job first**~~ **Done** in 1.181.0 (branch `deadline-notice-1181`): the same function answers who is on the job (`isLive`), the order and the line under each name | Deadlines |
| P633 (new, A43, known issue #600) | ~~**The trades a deadline offers**~~ **Done** (rulebook 1.187.0): `deadlineFormTrades(current)`, used on Android since branch `r187-lists`. The floors are still the same constants in each app | Deadlines |
| P634 (new, A43, known issue #603) | **Shipped in 1.169.0** as `deadlineHistoryLines(item, timeZone)` and `deadlineDependants(items, id, timeZone)`; on Android in branch `reminders-search` (a deadline's page and Reschedule). What the deadline itself waits on is not in it (#603) | Deadlines |
| P635 (new, A43, known issue #605) | **Security rules**: let only admins and managers write `settings/deadlines_*` and `settings/deadlineAssignments`; today any member can. Not a question for the owner: every app already shows the buttons to admins and managers only, and web has it on its own list | Deadlines |
| P636 (new, A43, known issue #601) | **Shipped in 1.169.0** as `deadlineFormValues(item, { nowMs, timeZone })` and `deadlineFormOverNewer({ opened, typed, newer, timeZone })`; on Android in branch `deadline-form-kept` (`DeadlineEditController.keepTyped`). It covers the New / Edit form only, not Reschedule. Original proposal: **A form somebody else overtook**: `deadlineFormOverNewer({ opened, typed, newer })` and its words, so what was typed is kept over somebody else's newer copy | Deadlines |
| P650 (new, A66 export, known issue #621) | **The first half shipped in 1.176.0** (RULEBOOK §8, "What is exported is the timesheet as it stands"): web now stamps the sheet as it is stored at that moment, as Android already did. Still open: a stamp whose answer was lost. Original proposal: **A sheet that changed between preparing an export and stamping it, and a stamp whose answer was lost.** Web and the iPhone build the signed copy first and, in the transaction, ask only `timesheetExportStampDecision` (already exported, late extras waiting; the iPhone also a later version), so an older signed copy can be written over a sheet that changed. Android only hands the same rulebook functions the sheet as it is stored at that moment. And when Firestore runs a saved stamp again, web and the iPhone read their own stamp as "already exported", so that PDF is never emailed. One rule for all three: what the transaction must ask, what is written, and which stamp is one's own (`docs/reports/WEB_PROMPT_P650_P654.md`) | Timesheets |
| P651 (new, A66 export, known issue #620) | **When an export email is tried again, and what counts as sent.** The iPhone tries any answer that is not a refusal once more with the same request id; web tries again only on 429, through its own route. Neither has a rulebook answer for "the service did not confirm". One rule for all three (`docs/reports/WEB_PROMPT_P650_P654.md`) | Timesheets |
| P652 (new, A66 export, known issue #624) | **Shipped in 1.166.0** in `timesheetExportFileName` itself, so Android needs no code. Original proposal: **A person's name that the email refuses.** `timesheetExportFileName` does not clean the name; `sendEmail` refuses a file name with `/`, `\` or `"`, and with it the whole email of that pay run, after the sheets are stamped. Clean it as `timesheetGeneratedFileName` does (`docs/reports/WEB_PROMPT_P650_P654.md`) | Timesheets |
| P653 (new, A66 export, known issue #620) | **Tax ids that were asked for but could not be read.** All three apps leave them off the PDF without a word. Owner decision: should the message say whose are missing? (`docs/reports/WEB_PROMPT_P650_P654.md`) | Timesheets |
| P654 (new, A66 export, known issue #620) | **Words that name a Retry button only web has.** `TIMESHEET_EXPORT_PAY_UNKNOWN_MESSAGE` and `timesheetExportPayRefusal`; both phones use their own words until then (`docs/reports/WEB_PROMPT_P650_P654.md`) | Timesheets |
| P655 (new, A45 Job types, known issue #633) | **Shipped in 1.175.0** as `jobTypeNameRefusal(typed, shown)`: the words for an empty name and for one the page shows; on Android in branch `leave-days-job-types` (`JobTypesEditor.add`). Which names can be removed, and words for one that comes back, are not in it: RULEBOOK §1 writes down that a default, or a name a job still has, shows again with nothing said, on all apps, and the words are with the owner, after launch (`docs/reports/WEB_PROMPT_P655.md`, #633). | Job types |
| P658 (new, A52, known issue #637) | **Two people adding a variation at once can get the same number.** Web's `createVariation` works the number out before its save and never checks again; nor does the iPhone's `saveVariation`. Proposal: read the job's log and ask `newVariationRow` again inside the save's transaction, and write the log in it, as Android does. Prompt: `docs/reports/WEB_PROMPT_P658_P659.md` | Variations |
| P659 (new, A52, known issue #638) | **Shipped in 1.168.0** (#638). Web did not see variations stored under a job's old id form. Older iPhone builds stored the job's id in capitals; the iPhone and Android read both forms (`variationParentIdForms`), web only one, so it could give their numbers out again. Prompt: `docs/reports/WEB_PROMPT_P658_P659.md` | Variations |
| P661 (new, A65 entries, known issue #643) | A self-signed timesheet that has been exported still offers adding and changing price work and expenses: `timesheetOwnerCanAddExtras` allows it for `selfSigned` before it looks at the export, and the server then refuses the save. The rule should answer `TIMESHEET_EXPORTED_EXTRAS_MESSAGE`, as it does for late extras (`docs/reports/WEB_PROMPT_P661.md`) | Timesheets |
| P667 (new, A54 Library, known issue #650) | ~~**What a talk's row in the library shows**: the purpose line, the trade, "Approved" / "Draft" and "Your upload"~~ **Not needed** (branch `hs-pdfs-rams`): `toolboxTalksForJob` gives all four already | Health & Safety |
| P671 (new, A67, known issue #152 (4)) | ~~The notices after a line manager signs a timesheet, as whole rows~~ **Done** in 1.178.0 and 1.181.0 (branches `signed-and-deleted`, `deadline-notice-1181`): `timesheetSignedNotices`. Android writes every row: the person's own and one for each of their other line managers, and each opens the sheet that was signed (owner, 25 Dec) | Timesheets |
| P678 (new, A73, known issue #662 (b)) | **Shipped in 1.175.0** as `annualLeaveDaysPerYearCheck(typed)`, `LEAVE_DAYS_PER_YEAR_MAX` (365) and `LEAVE_DAYS_PER_YEAR_MESSAGE`; on Android in branch `leave-days-job-types` (`OrganisationSettingsEditor.saveLeaveDefaults`). The iPhone still stores 366 at most without a word; web has asked the owner (#879). | Annual leave defaults |
| P682 (new, A42, known issue #669 (5)) | **Done** (rulebook 1.174.0, branch `task-two-people`): `taskEditFields({ stored, opened, next })` does it for the whole task, its files included, so P246 is answered too. ~~**Two people changing one task's files**: `taskAttachmentsOverNewer({ opened, form, newer })`, so a photo or PDF somebody else added meanwhile stays on the task, and one they took off stays off~~ | Tasks |
| P683 (new, A42, known issue #154 (5)) | **Shipped in 1.188.0** as `newTaskJobs` (every live job, projects first), on Android in branch `r188-work`; the iPhone's Tasks page has no New task yet. What was asked: **Which jobs New task offers when it is not opened from a job**: `taskLocationChoices(jobs, viewer, context)`, in order, with each one's line. Web's Tasks page lists every live job for everybody (`useTaskWorkspace.liveLocations`, app code); the iPhone's Tasks page has no New task. For the owner: do the phones get it, and does a person see only the jobs `visibleJobs` gives them | Tasks |
| P685 (new, A11 and A12, known issue #205) | Home tile titles by viewer: iOS says "Add operative" on `staff-add-user` for an Operatives manager and capitalises the second word of every tile, in Swift (`displayTitleForQuickAction`); `HOME_QUICK_ACTION_TILES` has one title for everyone. (`staff-manage-users` is for admins only, so its title needs no change; the iPhone's hand-off drops its "Manage operatives" tile.) Proposal: `homeQuickActionLayout` and `homeQuickActionChoices` answer each tile's title for that viewer (`docs/reports/WEB_PROMPT_P685.md`) | Home |
| P694 (new, A55 / A56, known issue #685) | ~~Sending a sign-up email again~~ **Done** in 1.178.0 (branch `resend-and-question`), the website's way: `pickOpenInvitation`, `RESEND_NO_OPEN_INVITATION_MESSAGE`. **The owner's answer (reported by the website chat, 25 Dec 2026):** the same open invitation goes again, on every app. Android and the website do; the iPhone still writes a new one each time, so the first email's link stops working there until it is changed in an iOS chat | Edit user › account actions |
| P700 (new, A53 photos, known issue #693) | ~~**The date printed on a site audit photo**~~ **Done** in 1.181.0 (owner, 25 Dec): `siteAuditPhotoStampText(takenAtMs, timeZone)` answers "21 Dec 2026, 14:05" in the company's time zone; Android prints it on the photos of a job's audit, in the bar the website draws (branch `vars-audit-1181`). Still with the owner: the photos of a personal audit, and the box the iPhone draws around the date | Site audits |
| P701 (new, A53 visibility, known issue #695) | ~~**Who may hide a site audit from operatives**~~ **Done** in 1.183.0 (owner, 25 Dec: the iPhone's rule): `canSetSiteAuditVisibility(user)` offers it to admins and managers, not in operative mode; `siteAuditVisibilityToSave` answers what is stored. Android has the switch (branch `audit-change-1183`) | Site audits |
| P702 (new, A53 edit, known issue #694) | ~~**Who may edit or delete a site audit, and its checks before saving**~~ **Done** in 1.183.0 (owner, 25 Dec: the iPhone's rule): `canEditSiteAudit` (admins, managers and its author), `siteAuditEditError` and `siteAuditEditFields`; nobody deletes one. Android has "Edit Site Audit" (branch `audit-change-1183`) | Site audits |
| P703 (new, A66 Exported, known issue #697) | **"Total not available (older export)" as a rulebook constant, and whether the Exported list's search and sort are shared rules.** Web and the iPhone each build the words themselves; both filter and sort in app code (`docs/reports/WEB_PROMPT_P703.md`) | Timesheets |
| P709 (new, A54 uploads, known issue #706) | **Shipped in 1.184.0** and used on Android (`newRamsDocument`, `newOtherHealthSafetyDocument`, `newCompanyToolboxTalk`, `ramsDocumentStatus`): the row of a new RAMS, H&S document or toolbox talk, so all three apps store the same; the iPhone still builds it in Swift | Health & Safety |
| P710 (new, A54 uploads, known issue #706) | **Shipped in 1.184.0** and used on Android (`ramsRecipientChoices`, `ramsSignatureRequest`, `ramsSignatureWrite`, `RAMS_SIGNATURE_COPY`): an upload asks nobody to sign, "Send for signatures" on the RAMS does, and nobody gets a notice; the iPhone still sends a new one to everybody booked on the job | Health & Safety |
| P712 (new, A30, A31, known issue #710) | **An online Replace had no rulebook answer of its own**, so web and the iPhone each decided it in their own code and Android used the rule for a Replace queued offline, which carries on when a replaced booking is gone. **Shipped in 1.168.0** as `onlineReplaceDecision` (RULEBOOK §5 "Online"): apply, already saved, or the refusal with its words, from the new booking and every replaced one as read in the transaction. Used on web (`runBookingReplaceTransaction`) and on Android in branch `replace-people-1172` (`BookingSaver.replaceOnline`). The iPhone (`runReplaceTransaction`) refuses the same way in its own code and takes the function in its own session. A Replace queued offline keeps `offlineReplaceReplayDecision`. Prompt: `docs/reports/WEB_PROMPT_P712_P713.md` | Bookings |
| P713 (new, A30, known issue #709) | **`schedulablePeople` read only operatives' bookings for `hasBookingOnJob`**, though a manager's are in `managerSiteBookings`. **Shipped in 1.168.0**: it takes `managerSiteBookings` as stored and says itself which are on the job. Android passes them in branch `replace-people-1172` (`ScheduleBookingData.schedulablePeopleOf`); nothing changes on screen. Web passes no job there and shows no such mark. Prompt: `docs/reports/WEB_PROMPT_P712_P713.md` | Bookings |
| P718 (new, A14 inbox, known issue #719) | **How many notifications the inbox reads.** RULEBOOK §1 says the newest 150 by `createdAt`, but no function or constant says it: web has `INBOX_LISTENER_LIMIT`, the iPhone and Android a number in the app. One exported plan for all three (`docs/reports/WEB_PROMPT_P718.md`) | Notifications inbox |
| P719 (new, A18, A56, known issue #718) | **Billing details that could not be read are shown as none saved.** The iPhone (My Profile and Edit user) and web's Edit user open blank VAT and UTR fields after a failed read, and a save sends both, so typing one erases the other. Web's My Profile and Android close the fields instead (`docs/reports/WEB_PROMPT_P719.md`) | My Profile, Edit user |
| P721 (new, A27 / A65, known issue #722) | **Which ids a person's own bookings may be asked for under, once `enforcedReads` is on.** The security rules refuse a second people record on the same email unless the person's own users document lists it, so all three apps leave it out, and its bookings are missing from the timesheet they sign with nothing said. One refused id still refuses the whole read (an Operatives row whose email has a space beside it). One answer for every app (`docs/reports/WEB_PROMPT_P721.md`) | Schedule, timesheets |
| P727 (new, bookings and annual leave, known issue #730) | **An operative working in a second company with an old login saw no bookings and no leave there.** **Shipped in 1.170.0** as `ownReadIdsForAccount`; on web (`ownReadIdsFor` in `lib/access/readPlan.ts`, `holidayStore.ts`) and on Android in branch `own-ids-1172`: asked once with `enforcedReads` for `bookingQueryPlan` and once with `operativeOwnLeave` for `leaveQueryPlan`, with the company the person's own users document names. In another company a former or linked login is no longer asked for, so the rules no longer refuse the whole query; an Operatives row on their email stays. Rows already read are still matched by `bookingIdsForAccount`. **Still open on the iPhone**, for an iOS session: `JobAccessContext.recomputeOwnBookingIds` (`Core/Rulebook+JobAccess.swift`) asks for one list by `bookingIdsForAccount` for both reads | My Schedule, jobs, Annual leave |
| P746 (new, A54 PDFs, known issue #755) | **What is the blank toolbox talk template?** The iPhone downloads a PDF, web an Excel file. Android follows the iPhone. The owner picks one for all three (`docs/reports/WEB_PROMPT_P746_P747.md`) | Health & Safety |
| P747 (new, A52 evidence, known issue #756) | **The iPhone's words under a variation's Evidence are out of date**: "photos, videos, or files" and "20 MB", where the rulebook takes photos and PDFs up to 10 MB. An iPhone fix, with the words from the rulebook for all three (`docs/reports/WEB_PROMPT_P746_P747.md`) | Variations |
| P748 (new, A54 RAMS and Other, known issue #757) | **Shipped in 1.172.0** as `healthSafetyDocumentSearch` and `HEALTH_SAFETY_DOCUMENT_SEARCH_COPY`; on Android in branch `hs-search` | Health & Safety |
| P750 (new, A65, known issue #760) | ~~**A timesheet kept under a login that no longer exists can't be read by its owner once `privatePay` is on.**~~ **Done in rulebook 1.194.1** (branch `sync-1.194.1`): web's rules let the person read a sheet under a login that is on their own `formerUserIds` and that nobody goes by any more, by itself and in the list. No app change; two emulator tests now expect the save and the signature | Timesheets |
| P759 (new, A65 and the export, known issue #401) | **The "Line manager adjustments" card as a rulebook list.** Web (`managerAdjustmentRows`) and the iPhone (`TimesheetManagerAdjustmentSummaryCard`) each decide which lines and entries it lists, and write its words (`docs/reports/WEB_PROMPT_P759.md`) | Timesheets |
| P763 (new, A65 sign, known issue #574) | **The first signature of a timesheet can blank a note saved from another phone a moment before.** `timesheetSavePlan` with `loaded: null` (nothing was stored when the page was drawn) and a stored sheet that holds a `managerNote` answers `managerNote: ''`; with the page's empty sheet as `loaded` it keeps the note. Android always passes the sheet on the page, so it loses none; an app that passes `null` does. Ask: with `loaded: null`, a stored note the person did not change is kept (`docs/reports/WEB_PROMPT_P763_P764.md`) | Timesheets |
| P764 (new, A65, known issues #699 and #777) | **Whether the line manager's decisions count on the person's own sheet, as a function.** RULEBOOK §8 (1.167.0) says it in words, and web works it out in `TimesheetPeriodPage` (`decisionsApply`: signed off, or not exported, or a signed copy); every app must pass the answer to `timesheetLineAmountShown` and `timesheetTotals` itself. Ask: one function of the stored sheet, so no app writes the condition (`docs/reports/WEB_PROMPT_P763_P764.md`) | Timesheets |
| P765 (new, A65, known issue #699) | ~~**The lines under a grey "Generate Timesheet"**~~ **Done** in 1.181.0 (branch `deadline-notice-1181`): `timesheetGenerateButton` says whether it can be pressed and, when not, always why | Timesheets |
| P769 (new, A68, known issue #72) | ~~**Two texts of the overtime pages**~~ **Done** on Android: `overtimeLineDetailText` and `overtimeRequestLineText` (1.172.0) | Overtime |
| P775 (new, A55 and A56, known issues #462 and #869) | **Exported in 1.172.0: `staffAccountRoleOf(user)`**, and used on Android for Delete user (branch `hs-search`). **Still open:** for the role "operative" with the Manager permission left on it says `isManager: false`, web's own `staffAccountRole` (`lib/permissions.ts`) says true, as `editUserAccess` and `firestore.rules` read it. Ask: read the stored permission, and web's `staffAccountRole` calls it (`docs/reports/WEB_PROMPT_P775.md`, step 2) | People |
| P776 (new, A56, known issues #150, #1430) | ~~**What a changed name, email or mobile writes**~~ **Done in rulebook 1.182.0** (branch `people-1182`): `personIdentityWrites`, and Edit user has the email box. Three lines of it follow the website until the owner has answered (`PERSON_IDENTITY_RULE`, #1430); when he does, Android changes with the next rulebook, with no code of its own. Prompt was `docs/reports/WEB_PROMPT_P776.md` | People |
| P777 (new, A65 and A67, branch `retry-timesheets`) | **Three sentences for a timesheet that could not be read, as constants in `lib/canonical`:** pay history failed, a signed sheet's bookings could not be checked, the sheet itself could not be read. Web and iOS each keep their own, and the first differs; Android copies the iPhone's into `strings_pay.xml` until then (`docs/reports/WEB_PROMPT_P777.md`) | Timesheets |
| P784 (new, A49, known issue #831, branch `launch-audit`) | **`materialSendOutcome`: one answer for a materials quote or order when the email service refuses some addresses**, in `lib/canonical`: who the send record names and the sentence the sender is told. No export does this. Told today: web and Android yes, the iPhone no. Record today: web leaves refused addresses out in its own page (`MaterialsSendListSheet.tsx`); Android too since 26 Dec 2026 (branch `owner-19`, the owner's decision for all three apps); the iPhone names everybody. Android no longer waits for this: one shared answer would only keep the three alike. Prompt: `docs/reports/WEB_PROMPT_P784.md` | Materials quotes and orders. Not needed before launch |
| P786 (new, branch `odd-data`, known issues #824 and #827) | **One odd stored value must not fail a whole reader:** `documentInstantMs`, `bookingDateMs`, `holidayDocumentDayKey` and `timesheetTimestampMs` read an instant outside the years 0001 to 9999 as no date (today the readers built on them, `parsePriceWorkDocument`, `parseExpenseDocument` and `parsePayrunSnapshotSheet` among them, throw "Invalid time value" or give a five-digit year; `deadlineListSavePlan` reads every stored deadline, so one stops every save on that job), and `rosterPeople` uses `formerUserIds` and `sameEmailUserIds` only when they are lists. **And a question:** how a dropped pay, leave or booking record is told to the user, and whether a sheet may be signed without it (`docs/reports/WEB_PROMPT_P786.md`) | Every list |
| P793 (new, A43, known issue #601) | **Shipped in 1.179.0** as `pickedFileName` and `pickedFileURL` of `deadlineFormOverNewer`; on Android in branch `deadlines-1179` (`DeadlineEditController.keepTyped`). Original proposal: **Two people attach a file to one deadline**: the second save replaced the first person's file without a word, on Android and web | Deadlines |
| P794 (new, A67, known issue #859) | **Cancel changes finds an entry by the id stored on it only**: `timesheetReviewerUndoPlan` takes no `sheetDocId`, which `timesheetReviewerReviewRecord` has taken since 1.173.0. Wanted: the same optional value there, so an entry stored without an id is found by its derived one. Paste-ready in `docs/reports/WEB_PROMPT_P794.md` | Review Timesheet |
| P795 (new, A67, known issue #152) | **Which total a reviewer sees on an old exported timesheet with no line manager's signature and no signed copy, when its price work or expenses hold decisions.** The website totals the decided amounts, the iPhone and Android the submitted ones, and the rulebook says both (`timesheetDecisionsApply`; RULEBOOK §8 "Timesheet totals"). A question for the owner first, then one function's answer for every app (`docs/reports/WEB_PROMPT_P795.md`) | Review Timesheet |
| P796 (new, A56, known issues #877, #878) | **What a company may see and change of a person whose own company is another one.** (1) Pay: while `privatePay` is off, the day rate and employment type are written to the person's one account (`sharedDocumentPayWrite` leaves them on `users/{uid}`) and `homeCompanyEditRefusal` lets them through, so a change made in company B changes the person in company A; and `firestore.rules` go by the person's own company's `privatePay`, so with it on in A and off in B the whole save is refused. (2) Delete user deletes the whole account, A's too. (3) VAT and UTR are one document that only A's admins may read, while the rulebook says any admin. (4) The photo and the mobile number are on the one account, and the security rules let only the person's own company's admins write there. (5) A save in B copies A's status, and with `privatePay` off A's pay, onto their Operatives entry in B. (6) Active on web and the iPhone is A's, whatever B set. (7) Change Super Admin writes both people's one account (`superAdminTransferWrites`): somebody who made B and passes it on there gets `role: admin` and `isSuperAdmin: false` on their account, which A reads; a visiting admin it is passed to gets `isSuperAdmin: true` on theirs, so they would read as Super Admin in A. The security rules seem to refuse most of these, and then the whole change fails. The same on web and the iPhone [Certain, from the code; not tried]. Asked: a rule for each. `docs/reports/WEB_PROMPT_P796.md`. **Answered in 1.179.0, and built on Android** (branch `people-1179`): (1), (4) `homeCompanyEditRefusal` with `privatePay` and `isSelf`, the pay on the page since P811 (1.181.0, branch `pay-1181`); (2) `userDeleteRefusal` with `organizationId` and `homeOrganizationId`, `userDeleteRefusalText`; (5) `linkedRosterRowProfileFields` with `organizationId`, `homeOrganizationId` and `activeHere`, `qualificationRowCreateDocument` with `homeOrganizationId`; (7) `superAdminSuccessors` with `organizationId`; `ownCompanyIsAnother` for the page itself. **With the owner, after the launch:** (3) VAT and UTR, (6) Active as the lists show it, and (7) who made a company while their own is another one | Edit user |
| P806 (new, iPhone, A65, known issue #885) | **On the iPhone, somebody with a line manager sees £0 labour on their own page for a signed copy without labour lines, until the line manager opens the sheet.** `InvoicingView.swift` takes the figures from the stored copy (`draftForFigures`) and asks `timesheetSnapshotNeedsRebuild` only before the save (`snapshotNeedsRebuild`). Ask: the figures from the live bookings while the rule says so, as the website's `draftForFiguresWithRebuild` and Android. For an iPhone session | Timesheets |
| P808 (new, A35, known issue #29) | **A stored bank holiday region that is not a two-letter country.** The website's own route (`app/api/bank-holidays/route.ts`) answers an empty list for it without asking the service; the phones ask the service, whose refusal counts as "did not load", so the Weekly report stops and the leave balance is hidden. Proposal: the rulebook answers it for all three apps (`bankHolidayNagerCountry` says there is no country to ask for) | Weekly report, Annual leave |
| P811 (new, A56, known issue #877) | ~~**Whose rate Edit user starts from for a person whose own company is another one**~~ **Done** in 1.181.0 (branch `pay-1181`): never another company's. While private pay is on here, `payEditorStartingValues` is told the open company (`organizationId`) and is given the person with their own, and leaves the rate on their account out; the page, the "View full profile" page and what a save is compared with all use its `record`. So the first rate typed here is one row of this company's history, and the Weekly report never prices earlier days with the other company's rate. `payRateRequiredError` is told both companies and what the page opened with, so a new name or line manager is saved without a rate. The employment type stays as read from the account. Since 1.184.0 (branch `staff-entry`) also while private pay is off: no rate shows, on Edit user and on the profile, and `homeCompanyEditRefusal`'s sentence stands in its place; the notice on Manage Users is `organizationUsersMissingPayRate`. iOS wrapper: `UserStore.payEditorRecord` (`Core/Rulebook+PayPrivacy.swift`), which follows in an iOS chat (web's note `v1.181.0.md`, 11). `docs/reports/WEB_PROMPT_P811.md` | Edit user |
| P812 (new, A55 / A56 Delete user, known issue #1020) | **A deleted person can take a row that is linked to somebody else.** First part ~~the company's claim on a shared email~~ **done in rulebook 1.182.0** (branch `people-1182`): Android reads whose the claim is first (`userEmailClaimPath`, `parseUserEmailClaim`) and passes it with every account of the company to `userDeleteWrites`, which leaves a colleague's claim alone. Second part still with web, after launch: `personRosterRowBelongs` takes a row on the person's email whoever it is linked to, and a row with no email when any of its links is the person, even an old one (`docs/reports/WEB_PROMPT_P812.md`) | Edit user, Manage users |
| P815 (new, known issue #1040) | **Who may open Daily Overview, and where its links go for whoever may not**: the rulebook has the answer only for the page's tile on Home (`homeQuickActionEligible`, `staff-daily`). Android's page asks that (branch `rules-left`); web works it out itself, and the iPhone's page does not ask at all. Wanted: `canOpenDailyOverview`, and `notificationDestination` and `offlineSyncResultRows` told whether the viewer may open it, so that no link leads to a page that closes. Paste-ready in `docs/reports/WEB_PROMPT_P815.md` | Daily Overview, Not synced, Notifications, Warnings |
| P817 (new, known issues #10 and #1290; the rest of P18) | **One answer Android still works out itself, because the rulebook has no function for it.** (a) `rosterPeopleFromUsers(users)`: which of two accounts on one email is kept, with the rule for an admin's inside it. Android marks an admin's account itself for Warnings and the Weekly report (`withAdminMarks`) and not at all elsewhere. (b) ~~when Daily Overview may name who is unbooked~~ (1.185.0 `dailyOverviewMayPublish`, used by Android). Paste-ready in `docs/reports/WEB_PROMPT_P817.md`, with three questions for the owner | Daily Overview, Home, Warnings, every page that joins two accounts |
| P826 (new, A52 hours, known issue #1100) | **One way to write a variation's hours.** `variationHoursText(hours)`, for the list, its card, the detail page, the form and the Tracker on every app, with the same number of decimals as `variationLabourText` (two: "7.25") and as the spreadsheet. The rulebook has such texts for other pages (`formatOverviewHours`: "8", "7.5", "7.27"), none for a variation. In the same place: the spreadsheet's number format `#,##0.##` leaves a dot after a whole number in Excel ("8."), on all three apps; `General` does not. | Variations |
| P828 (new, A14, known issue #1111) | **Whether tapping a push marks its notice read.** The push carries the row's id (`pushPayloadFields`: `notificationId`) and `notificationReadWriteFields` says what marking read writes, but RULEBOOK §13 does not say whether opening a notice from the push counts as reading it. The iPhone opens the page and leaves the row unread; Android does the same. Wanted: the owner's answer, one line in §13, and the same on both phones | Notifications |
| P829 (new, A4, A16, A53, known issues #1223 and #1224) | **What becomes of work done without a signal.** (a) When the app itself signs somebody out (a locked company, a second trial company), their waiting bookings and leave are deleted on both phones without a word; §29 has the rule for site audit drafts only. (b) May a personal site audit wait for a signal? The note over `site_audit.submit` in `offlinePolicy.ts` says yes, `offlineAvailability('personal_site_audits.save')` says no, web keeps it, the iPhone does not. Both are the owner's to answer: `docs/reports/WEB_PROMPT_P829.md` | Session, Site audits |
| P830 (new, A14, known issue #1320) | ~~**Where a "Line manager update" opens**~~ **Done in rulebook 1.182.0** (branch `people-1182`): `notificationDestination` goes by the record the notice names, and Android passes the row's own `deepLinkUserId` only, never who the notice was sent to. Prompt was `docs/reports/WEB_PROMPT_P830.md` | Notifications |
Each proposal is checked against web before it is sent: where web already exports the rule, Android calls it and the row is removed.

## Owner decisions this list needs

- **D1:** the Android font (Inter plus Nunito for rounded headings suggested, or Android's Roboto; SF fonts can't ship on Android).
- **D2:** iPad-style tablet layouts: the iPhone app runs on iPad in all orientations. Android tablets get the phone layout stretched, unless you want more.
- **D3:** the legacy iOS screens the readers found unused (Create manager, Edit operative, old materials editor, Edit wholesaler, `AppearanceModeView`, General settings route). Suggested: not ported.

---

# Part D: detailed checklists

The seven parts below are the readers' line-by-line lists of the iPhone, edited only for layout. "Swift-only" lines go to Part C, never into Kotlin.

**Not yet tagged:** D1–D4 do not mark Swift-only logic (the tags start in D5). Until each slice's tagging pass, treat every `userStore.can…()` gate, search, sort, count or text format named in D1–D4 as Swift-only unless the line names a rulebook function, and check it against `canonical-manifest.json` before building. Access gates belong to P17.


## D1. App shell, sign-in, gates, Home, menus, Settings, design system

All paths are under `/Users/farnienel/Developer/project-planner-ios/Project Planner/`.

**Two navigation surfaces carry most of the logic:**
- **NotificationCenter routing.** Screens open by posting named events: `selectTab`, `mainMenuOpenSurface` (with a `route`), `openWorkCatalogueDetail`, `openHoliday`, `openTasksDetail`, `navigateToWarnings`, `goBackToPreviousTab` and `resetNavigationForTab`. On Android this maps to one shared event bus or a ViewModel `SharedFlow`.
- **`HomeView` owns almost every top-level sheet.** If a surface is requested while another tab is open, ContentView switches to Home and posts the event again 0.25 s later (`ContentView.swift:175-188`).

---

#### App root / launch gate stack (`Project_PlannerApp.swift`, `ProjectPlannerRootView.swift`, `AppBranding.swift`)
- Opened from: app launch. The root is a ZStack whose layers are decided in this order (`ProjectPlannerRootView.swift:460-542`).
- [ ] `WindowGroup` content fills the whole window and ignores the safe area. Each screen measures its own status-bar overlap (`StatusBarOverlap`).
- [x] Theme: `appSettings.settings.theme.applyToKeyWindows()` sets the window's light/dark/unspecified style. It runs on change, and Home applies it 0.4 s after first draw. Never apply it on the first frame (that gave a black window). **Android (deliberate difference):** the activity applies the saved mode in `onCreate`, before the first frame, and again on every change; the 0.4 s delay is an iOS window workaround Android does not need (no black window here). The launch window before that follows the phone's mode (known issue #83 (7)).
- [ ] Not signed in → `AuthenticationView`.
- [ ] Signed in, in priority order:
  1. `userStore.isDeactivatedForLastUsedOrganization` → `AccountDeactivatedView`
  2. org `deletionState.isLocked` and not `CanonicalBusinessEngine.isPlatformOwnerEmail` → `OrganizationDeletedView`
  3. `organization.subscriptionAccess(viewer:) != .open` → `SubscriptionLapsedView`
  4. `sessionHasNoOrganization` → `NoOrganisationView`
  5. `legalGateState == .gate` → `PolicyAcceptanceView`
  6. `.checking` → `LegalGateCheckingView`, which waits `LegalGateState.cacheGraceSeconds` and then fails closed
  7. otherwise `VStack { OfflineStatusBanner; ContentView }`
- [x] Splash `AppLaunchSplashView` shows only while `isSwitchingOrganization`: 120pt AppLogo (radius 26, shadow 0.08/12/y4), spinner, "Loading your jobs" (subheadline semibold, secondary), systemBackground. *(Android: spinner and "Loading your jobs" while the session reopens; no logo yet)*
- [ ] `ForcedUpdateView` sits on top (z 2) when `platformConfig/app.minimumIosBuild` blocks the build. It is checked on launch, on uid change and on every foreground.
- [x] App lock is drawn in a separate UIWindow at alert+1 level. `.locked` → `AppLockView`; `.privacy` (enabled, not authenticating, scene not active) → `AppPrivacyCover`. *(Android: a full-screen dialog window over the app, gates and the forced update included, from `AppLockPolicy.overlay`; "not active" is the activity not resumed. Android stacks windows by the order they are added, not by level, so the window is added again each time the overlay changes, and the dialogs and sheets that can open by themselves (Not synced, sync list, refused-change alert, booking and save answers, leave check, unpaid-break warning, sign-out questions, the offer, the notification prompt) wait while it is up (`LocalAppLockCovering`), and the app's own window is covered by an opaque sheet meanwhile (`AppLockMainWindowCover`); known issue #63 (13))*
- [x] After a password sign-in, the `AppLockSignInOfferView` sheet is shown. *(Android: a bottom sheet on the signed-in app)*
- [ ] Alert "Couldn't switch organisation" with the error text and an OK button.
- [x] Org switch (`performQueuedOrganizationSwitch`): `switchActiveOrganization`, then discard every store, then bootstrap again, then force a warnings refresh. `contentShellEpoch` changes, which remounts ContentView. *(Android: the session is opened again for the chosen company and every view model of the old one is cleared)*
- [ ] Bootstrap (`bootstrapOrgDataIfNeeded`):
  - Single-flight: projects, operatives and bookings, then managerSchedule and tasks.
  - Then org live listeners start (holidays, projects, operatives, subcontractors, tasks, dismissed warnings, users).
  - 30 s launch-quiet period.
  - Holidays load after 2.5 s, subcontractors 0.5 s after that.
  - The notification inbox listener starts after 4 s.
  - A stale-cache watchdog runs at 21 s.
- [ ] The push token is registered again on org load and whenever `currentUser.id` changes (`users/{uid}.pushTokens`).
- [ ] `DataParityMonitor.appBecameActive()` runs on each foreground.
- [ ] `AppBranding` URLs: web `https://www.projectplanner.us`, `/privacy`, `/terms`, `/processors`. `appStoreId` is nil, so the update screen has no button.

#### Login (`AuthenticationView.swift`)
- Who sees it: anyone signed out. Always dark (`preferredColorScheme(.dark)`).
- [ ] Background:
  - vertical gradient #060E1A → #0B1828 → #071422
  - cyan glow circle (#22E5FF @12%, 300pt, blur 60, y −220)
  - blue glow (#1A6BF5 @15%, 220pt, blur 50, offset 100,320)
  - 40pt grid, stroke rgb(0,180,255) @4%, layer opacity 0.5
- [ ] Logo tile:
  - 88pt rounded rect, radius 22, gradient #0D1B2E→#0A1525
  - cyan stroke @25%, cyan glow shadow r18
  - 64pt AppLogo inside
  - 52pt top padding, 44pt bottom padding
- [ ] Wordmark "PROJECT" (white) over "PLANNER" (cyan): 30pt black weight, tracking −0.5.
- [ ] Tagline "BUILT FOR CONSTRUCTION TEAMS": 12pt medium, tracking 1.5, white @50%.
- [ ] Fields "EMAIL" / "PASSWORD":
  - label 12pt semibold uppercase, tracking 0.8
  - field 52pt tall, radius 14, fill white 5% (8% when focused)
  - border white 10% (cyan 50% plus cyan glow when focused)
  - placeholders "your@email.com" / "Enter your password" at white 28%
  - UIKit fields so password autofill works; keyboard appearance dark
- [ ] Eye toggle (`eye` / `eye.slash`): cyan when the password is shown, white 25% otherwise.
- [ ] Error box:
  - 13pt medium, text #FF6B6B, fill red @10%, stroke @20%, radius 10, centred
  - clears on every keystroke
  - fallback text "Sign in failed. Please check your email/password and try again."
- [ ] "Forgot password?" is right-aligned (cyan 80%) and opens the `PasswordResetView` sheet.
- [ ] Sign In button:
  - 56pt tall, radius 16, horizontal gradient #1A6BF5→#0E4FD8→#0A3EC4
  - 40% opacity while invalid or loading; shadow blue 45%
  - white spinner while loading
  - online-only (`.onlineOnly`); offline shows `OfflinePolicy.onlineOnlyMessage`
- [ ] Validation comes from `AuthFormValidation.loginMessages`. Return on email moves to password; Return on password submits.
- [ ] On success: `AppLockService.noteInteractiveSignIn()`, then the `SignInWelcome` chord (sound).
- [ ] Divider row "New to Project Planner?", then "New organisations are set up by your company administrator." There is no sign-up link (App Store 3.1.1).
- [ ] Links "Privacy Policy" and "Terms of Service" (cyan, link trait) open in an external browser.
- [ ] Footer "v{version} · Project Planner": 11pt, white 18%.

#### Password reset sheet (`PasswordResetView.swift`)
- [ ] Inline title "Reset Password"; "Cancel" on the leading side.
- [ ] Blue 60pt `key.fill`, largeTitle "Reset Password", and the explanatory text.
- [ ] TextField "Email Address" (rounded border), then "Send Reset Link" (PrimaryButtonStyle #0D67ED, radius 10) with a spinner.
- [ ] Validation: `AuthFormValidation.emailMessage`. Sends with Firebase `sendPasswordResetEmailFromLogin`.
- [ ] Success state: green checkmark, "Check your email", "If an account exists for {email}, you'll receive a password reset link shortly.", and "Done".

#### CustomSecureField (`CustomSecureField.swift`)
- [ ] *(Android: the eye on Change password, wave 3 slice 1 follow-ups; sign-in has its own eye. No rounded border, as the iOS settings card)* Rounded-border SecureField that swaps to a TextField. Gray `eye.slash`/`eye` toggle. No autocorrect, no capitalisation, submit label "done".

#### Forced update (`Views/ForcedUpdateView.swift`)
- [ ] Centred and blocking: 48pt blue `arrow.down.app`, "Update required" (20 semibold).
- [ ] Body: "This version of Project Planner is no longer supported. Update the app to keep using it." (15, muted).
- [ ] Optional "Open the App Store" button: blueFill, radius 14. Content max width 420.

#### App lock (`Views/AppLockViews.swift`)
- [x] `AppLockView` *(Android `AppLockContent`; the name is the phone's kind, "fingerprint", "face unlock", "biometrics" or "screen lock", owner Q26)*:
  - 96pt logo (radius 22), "Project Planner is locked" (18 semibold), `lastError` in 13pt muted
  - "Unlock with {Face ID/Touch ID}" button: max width 280, blueFill, radius 14; 40% opacity if the device can't lock
  - "Sign out" link → alert "Sign Out" with "You'll need your email and password to sign back in."
  - The biometric prompt runs automatically once per lock, when the app is active.
- [x] `AppPrivacyCover`: logo only, on canvas. *(Android: also no Recents picture while the lock is on; known issue #63)*
- [x] `AppLockSignInOfferView` (sheet, height 380):
  - 44pt biometry icon, "Lock the app with {name}?"
  - explainer mentioning 30 minutes away
  - "Turn on {name}" (blueFill) and "Not now"
  - can't be dismissed while authenticating

#### Account deactivated (`Views/AccountDeactivatedView.swift`)
- Shown when `isDeactivatedForLastUsedOrganization`.
- [x] Muted 44pt `person.crop.circle.badge.xmark`; "Your account has been deactivated, please contact your organisation" (17 semibold).
- [x] Spinner while memberships load. "Switch organisation" (blueFill) appears only if other orgs exist (`fetchOrganizationsForCurrentUser` minus the last-used org).
- [x] Bottom: `GateAccountActions(showsSwitchOrganisation:false)`. The Switch sheet has "Close" on the leading side. *(Android: Delete my account opens A22 full screen, wave 3)*

#### Subscription lapsed (`Views/SubscriptionLapsedView.swift`)
- Shown when `subscriptionAccess != .open`. Same message for admins (no billing screen on iOS).
- [x] 44pt `exclamationmark.circle`; headline `CanonicalBusinessEngine.subscriptionLapsedMessage`; optional detail from `SubscriptionLapsedCopy.detail`. *(Android: no detail, as iOS today)*
- [x] "Switch organisation" button, then GateAccountActions (Sign Out, Delete my account). *(Android: Delete my account, wave 3)*

#### No organisation / Organisation deleted (`Views/GateAccountActions.swift`)
- [x] `NoOrganisationView`: `building.2` icon, "You're not a member of an organisation yet", "Ask your company administrator to invite you, then sign in again or switch organisation.", and all three actions. *(Android: Switch, Sign Out and Delete my account, wave 3)*
- [x] `OrganizationDeletedView`: `building.2.crop.circle`, org name, `organization.deletedMessage`. Switch is shown only if another membership exists; no Delete account.
- [x] `GateAccountActions` (stacked, spacing 14): *(Android wave 3: Delete my account opens A22 full screen with the back chevron instead of a sheet with "Close")*
  - "Switch organisation" (15 semibold) → sheet
  - "Sign Out" (red) → sign-out confirmation
  - "Delete my account" (red 85%) → sheet with title "Delete my account" and "Close"

#### Sign-out confirmation (`Views/SignOutConfirmation.swift`)
- [x] With nothing pending: alert "Sign Out", "Are you sure you want to sign out?", Cancel / Sign Out (destructive).
- [x] With pending changes (outbox + site-audit queue): alert "Changes waiting to sync". *(Android: the outbox only, known issue #168)*
  - Message: "You have N change(s) waiting to sync. Signing out will discard it/them."
  - Buttons: "Sync now", "Sign out anyway", "Cancel".
- [ ] Extra paragraph when drafts exist: "Your N site audit draft(s) on this phone will be deleted."
- [ ] "Finishing sync…" modal: black 25% scrim, material card, at most 12 s. If changes are still pending after Sync now, the alert opens again with the new count.

#### Customer terms gate (`Views/PolicyAcceptanceView.swift`)
- Shown when `legalPackNeedsAcceptance` (`AppUser.legalGateState`).
- [ ] Inline nav title "Customer terms"; systemGroupedBackground.
- [ ] Title "Welcome — please review the customer terms" (title2 bold), the intro naming the org, and `CustomerLegalPack.summary`.
- [ ] `CustomerLegalWebLinks`: "Privacy on web", "Terms on web", "Processors on web" (blue).
- [ ] Toolbox-talk disclaimer box: orange 12%, radius 12.
- [ ] One `LegalDocumentCard` per document (SaaS, DPA, AUP, Privacy):
  - collapsible header with title, "Agreement" or "Acknowledgement", chevron
  - intro and body text
  - blue accept button (`document.acceptLabel`) that becomes a green "Accepted" check
- [ ] Super admin only: toggle "I confirm that I am authorised to accept these terms on behalf of the organisation…".
- [ ] "Welcome to Project Planner" (blue, gray when disabled; "Saving…" while saving):
  - writes `users/{uid}` through `recordLegalPackAcceptance` (policyAccepted, version, authorisedToBind)
  - haptic `Feedback.saved`
- [ ] Error alert "Could not save acceptance". "Saving acceptance…" toast at the bottom while saving.
- [ ] GateAccountActions at the bottom. Ticks survive rebuilds (`PolicyAcceptanceDraft`). *(Android: Sign Out and, wave 3, Delete my account)*
- [ ] `LegalGateCheckingView`: spinner and "Checking your account…". *(Android: no matching state; the gate is decided once under "Opening your organisation…" from `users/{uid}` read server first (the cache only when the server can't be reached), so there is no cached-copy wait to word. Not added)*

#### Switch organisation (`Views/SwitchOrganisationView.swift`)
- Opened from: Settings → Personal, and from the gate screens.
- [x] Navy inline bar "Switch organisation". Page background `PPColor.page`. Pull to refresh. *(Android: pull to refresh reads the memberships again (`feature-pull-to-refresh`); a tap on the empty card also does)*
- [x] Intro card: "Work across teams" and "Choose which organisation you want to use in the app. Your schedule, projects, and settings will update to match."
- [x] Loading: "Loading organisations…". Empty card: "No organisations found" and "If you were invited to another organisation, pull to refresh or sign out and sign in again."
- [x] Section "YOUR ORGANISATIONS". Each row: *(Android: Trial / Locked pills from `organizationSwitcherRows` since P47; a lock and "Not available on Android yet" for a company Android cannot open, P46)*
  - `building.2.fill` tile: `.plan` family if current, `.system` otherwise
  - name; role; "Trial" pill (amber 18%); "Locked" pill (red 12%)
  - "subscription is not active" when lapsed
  - trailing: "Active" capsule (brand 12%), red lock if inactive, spinner while switching, else chevron
- [x] The list is online-only. A tap calls `queueOrganizationSwitch`. Known memberships paint first.
- [x] Footer well: "New organisations are set up by your company administrator." Errors show in red.

#### Main shell + tab bar (`ContentView.swift`)
- [ ] There is no TabView. `selectedTab` maps to content:
  - 0 Home; 1 ProjectsView; 2 SmallWorksView; 3 Operatives
  - 4 Managers (admin); 5 Settings; 6 Help (not operative)
  - 7 Wholesalers; 8 HolidayView (annual leave); 9 Subcontractors
- [ ] An invalid tab falls back to 0 (`isValidTabTag`, `:1005`).
- [ ] Role-preview banner on top:
  - orange gradient, `theatermasks.fill`, "Role preview: {title}"
  - caveat text, "Reset" button
- [ ] Custom bottom bar:
  - Background: systemBackground at 0.9 opacity, two upward shadows.
  - Each row is an `.ultraThinMaterial` capsule.
  - Buttons: icon 20pt medium over a 10pt label. Selected: brand colour on a brand 18% fill, radius 14. Otherwise primary 85%.
- [ ] Primary row: Home `house.fill`, then the first movable tabs (defaults: Projects `folder.fill`, "Small\nWorks" `hammer.fill`, "Manage\nOperatives" `person.3.fill`), then "More" (`ellipsis.circle` → `.fill` when open).
- [ ] More opens `MainMenuMoreSheet`.
- [ ] Movable secondary tabs:
  - Annual Leave `sun.max.fill`
  - Managers `person.badge.key.fill`
  - Wholesalers `building.2.fill`
  - Sub Contractors `person.2.badge.gearshape.fill`
  - Settings `gearshape.fill`
  - Help `questionmark.circle.fill`
  - Operatives get only AL and Settings.
- [ ] Edit mode ("Edit main menu bar"):
  - "Drag icons to reorder" capsule; secondary rows slide up; an "Edit"/"Done" toggle
  - movable icons jiggle ±1.4° every 120 ms
  - drag over another tab swaps them
  - order saved per uid (`LocalLayoutPreferences.saveTabOrder`), merged with new permissions without wiping
- [ ] Re-selecting the open tab:
  - Tabs 5, 6, 7, 8, 9 rebuild at their root.
  - If a Settings draft is dirty, alert "Discard unsaved changes?" with "Keep editing" / "Discard".
  - Always posts `resetNavigationForTab`.
- [ ] Tab switches are never animated.
- [ ] A screen can hide the bottom bar through the `HideBottomMenuKey` preference (0.3 s ease).
- [ ] Booking toast at the top: green 95%, `calendar.badge.plus`, white text, radius 12, slides in from the top, auto-hides after 3 s.
- [ ] Annual Leave can open as a sheet (`HolidayView(presentedAsSheet:true)`) or switch to tab 8 (`openHoliday` event, `showRequests`).
- [ ] Foreground:
  - clear the app icon badge
  - reload the user and org data, re-attach listeners *(Android: failed listeners attached again at once, `data-foreground-listener-reattach`; working listeners stay attached, so nothing to reload)*
  - reload the user and org data, re-attach listeners
  - lastSeen heartbeat every 15 min (`users/{uid}.lastSeenAt`) *(Android `data-last-seen-heartbeat`: `LastSeenHeartbeat`, A79)*
- [ ] `authClaimsDidRefresh` triggers a reload. Booking, manager-schedule, live-input or roster changes trigger a debounced warnings scan. *(Android: the refresh re-attaches failing listeners; no reload of the session, known issue #93, Q148)*

#### Home (`Views/HomeView.swift`)
- Who sees it: everyone (tab 0). It is not inside a NavigationStack.
- [x] One ScrollView with pull-to-refresh (`smartCache.refreshConnectionAndSync` + derived refresh). Page background `PPColor.page`. *(Android `feature-pull-to-refresh`: `OfflineSyncControl.refreshConnectionAndSync`, then `HomeOverviewData.retry` / `HomeCardsData.retry`)*
- [ ] Task-limit banner (admins): any project with ≥500 tasks shows:
  - orange "Warning: Task limit reached"
  - up to 3 lines "{jobNumber}: Delete first 50 completed tasks to clear some space"
  - "And N more project(s)..."
- [ ] Navy header (`ppNavyHeader`, bleeds 900pt upward, forced dark). Top padding is 8 + status-bar overlap; bottom 44.
  - [ ] Greeting:
    - date "EEEE d MMM" (footnote medium, white 62%)
    - "Hi, {firstName}" (largeTitle rounded bold, white, minimum scale 0.8)
    - first name falls back to the capitalised email prefix, then "there"
  - [ ] 40pt glass circle buttons:
    - Refresh `arrow.clockwise` (spinner while busy; a11y "Refresh") *(Android: built, `home.refresh`, `feature-pull-to-refresh`)*
    - Bell `bell.fill` → NotificationsView sheet; red `PPBellDot` when `notificationService.unreadCount > 0`
    - Avatar (`ProfilePhotoAvatar` or initials on blue, 13pt) → `HomeProfileCardSheet`
  - [x] Overview title: "TODAY'S OVERVIEW" eyebrow, then "{n}" and "active project(s)". (Android: `activeJobsCount`)
    - n = `WorkAccess.homeActiveProjectCount` (RULEBOOK §21 `activeJobsCount`).
  - [ ] Admins get a 32pt gear → `AdminHomeOverviewCustomizeSheet`.
  - [ ] Status pill (hi-vis #FFD43B, ink #14171C, dot, height 32): "Heads up" if any metric counts, else "On track" (`todayOverviewIsHeadsUp`, `:597`).
  - [ ] Three stat columns with hairline dividers (title rounded bold; Warnings value in amber #FFB547):
    - operative: Tasks Due Today, Tasks Due This Week, My Tasks Overdue
    - admin: the 3 chosen `HomeOverviewMetricID`s
    - others: Tasks Due Today, Tasks Due This Week, Open Tasks (My Tasks)
    - Figures come from `CanonicalBusinessEngine.homeOverviewMetrics` (RULEBOOK §23, scoped by `dailyOverviewScopeFor`).
  - [ ] Chips row:
    - Warnings (when `canViewStaffWarnings`; `.alert` tile, value from `WarningsDisplayPhase.homePillValue`: "Checking…" / "All clear" / "N active") → WarningsDetailView sheet
    - Tasks (`checklist` tile, "N pending") → TasksDetailView sheet
    - Pending = `TaskAssignmentRulebook.assignedTasks`, plus leave approvals (`AnnualLeaveApproval.decidableRequests`), or plus own qualification expiries for operatives (`qualificationExpiryCount`)
    - Chip style: radius 18, white 9% fill, 16% stroke
- [ ] Light content sheet: top corners 28, overlaps the navy by 24, gutter 16.
  - [ ] `GettingStartedHomeCard` (admins only, see below).
  - [ ] Header "Quick actions" (title3 rounded bold) with trailing controls:
    - `plus.circle.fill` while customising and something can be added → `HomeQuickActionAddSheet`
    - "Main Menu" with `arrow.up.left.and.arrow.down.right` (brand) → `QuickMenuSheet`
    - "Customise"/"Done" (secondary)
  - [ ] Grid: 4 columns, 58pt lifted icon tiles, 2-line labels (12.5pt semibold, max width 82), press scale 0.95.
  - [ ] Customise mode:
    - drag and drop to reorder (no jiggle)
    - remove badge (22pt graphite circle with xmark)
    - first-time alert "Quick actions" / "Drag the icons to your desired layout."
    - layout saved per uid (`LocalLayoutPreferences.saveQuickActionOrder`)
    - operative defaults are always merged back in
  - [ ] `OrgComplianceHomeReminderCard` (admins).
  - [x] "Up next" with "See all" (brand) → MyScheduleView sheet. (Android: `homeUpNextRows`; row words `homeUpNextManagerRowText` / `homeUpNextLabourRowText` / `homeUpNextDayHeading`, 1.124.0)
    - Days from `CanonicalBusinessEngine.homeUpNextRows` (first 2 days, 48 rows max).
    - Day heading "Monday 11th May". Row = calendar stub (red weekday band) + site name + "07:30 · C123 · Booker".
    - Tapping a row opens My Schedule.
    - Empty: "No upcoming bookings on your schedule."
  - [x] Site map card (admins, not operative mode): (Android: `isAdminOutsideOperativeMode`)
    - header "Site map" / "Open full map"
    - card: `map.fill` tile, "Today's jobs on the map", blue dot "Project", red dot "Small works", chevron → OrgSitesMapView sheet
  - [x] Maintenance teaser (`canViewProjects`, not operative): `PPComingSoonCard` "Maintenance", "SOON" badge, "Coming in a future update", dashed border.
- [ ] Sheets and covers owned by Home:
  - Warnings, Tasks, Notifications
  - CreateClient, CreateProject, CreateSmallWorks
  - AddUser (`mode .admin`; ghost variant for create-operative)
  - Qualifications, My Qualifications (`OperativeQualificationsReadOnlyView`; "Profile not linked" empty state)
  - JobTypes, MaterialCatalogue, Wholesalers
  - DailyOverview (optional dayKey), WeeklyReport (`canOpenWeeklyReport`)
  - OrgSitesMap, MySchedule, SiteAudit
  - Full-screen: Clients, ManageUsers (no animation, reads as a pushed page), Invoicing/Timesheets (with targetUserId / weekStart / surface deep link)
  - ProfileCard, QuickMenu, GeneralAppSettings
- [ ] Reset password (from the menu): `firebaseBackend.resetPassword(email)`, then alert "Reset password" with "A password reset email has been sent to {email}." or the failure text.
- [ ] Derived data refreshes when a store count changes: 1 s debounce, 2.5 s during bootstrap or launch quiet. Task figures keep their last values until tasks are known.
- [ ] Home never auto-scans warnings; the badge reads the cache. If no scan has published yet, `requestFirstScanWhenInputsReady`.

#### Home profile sheet (`HomeView.swift:1921`)
- [ ] NavigationStack root `SettingsProfileDetailView(isSheetRoot:true)`.
- [x] Leading `gearshape.fill` pushes `SettingsView(popsNavigationOnBack:true)`. *(Android: route `settingsPage`, Back returns to the profile; branch `fix-nav-ui-gaps`)*
- [ ] "Done" asks first if the draft is dirty; swipe-down is disabled while dirty.

#### Quick action registry (`Views/HomeQuickActionRegistry.swift`)
| id | title | gate |
|---|---|---|
| op-projects / op-small / op-schedule / op-settings | Projects / "Small\nworks" / "My\nSchedule" / Settings | operative mode |
| op-leave | "Annual\nleave" | operative + `isAnnualLeaveFeatureEnabled` |
| op-audit | "Site\naudit" | operative + `canViewSiteAudit` (or still loading) |
| staff-weekly | "Weekly\nreport" | `canViewWeeklyReports` (admins) |
| staff-daily | "Daily\noverview" | `canViewDailyOverview` |
| staff-tasks | Tasks | not operative |
| staff-projects / staff-small / staff-schedule | | `canViewProjects` |
| staff-leave | | AL feature + (admin or manager) |
| staff-audit | | `canViewSiteAudit` |
| staff-managers / staff-map / staff-job-types | | `hasAdminAccess` |
| staff-operatives | | `canViewOperatives` |
| staff-subs | | `canManageSubcontractors` |
| staff-settings / staff-clients / staff-help | | not operative |
| staff-create-project / staff-create-small | | `canManageWorkCatalogue(.projects / .smallWorks)` |
| staff-qualifications | "Qualifi-\ncations" | `canAccessQualificationsHub` |
| staff-my-qualifications | | operative |
| staff-wholesalers | "Whole-\nsalers" | `canAccessWholesalers` |
| staff-material-catalogue | | `canManageMaterialCatalogue` |
| staff-add-user / staff-manage-users | "Add operative" / "Manage operatives" for non-admins | `canManageUsers` or (manager + operatives permission) |
| staff-invoicing | Timesheets | `canAccessTimesheetsSurface` |

- [ ] Barred from Home: `staff-holiday`, `staff-skills`, `staff-general-app`, account reset, sign-out.
- [ ] Default order for operatives: projects, small, leave, audit, invoicing, schedule, settings.
- [ ] Default order for staff: weekly, daily, tasks, projects, small, leave, schedule, audit, managers, operatives, subs, map, settings, invoicing.
- [ ] Titles can be renamed per org through `userStore.navigationLabel(key)`. The second word is capitalised for display (`HomeView.swift:1034`).
- [ ] Symbols and families on Home are overridden by `PPMidnightAppearance.quickActionSymbol/Family`.

#### Admin overview customise sheet (`Views/HomeOverviewCustomization.swift`)
- [ ] Navy inline bar "Dashboard metrics"; Cancel / Save in white; Save disabled when empty.
- [ ] "Shown on home (up to 3)": three navy replica pills, each with a minus badge (only when more than 1). Empty slots are dashed outlines.
- [ ] "These are just organisation metrics."
- [ ] "Add metrics" list: catalog title, "Current: N", and `plus.circle.fill` (disabled at 3).
- [ ] Metric catalogue:
  - Tasks Due Today (My Tasks)
  - Tasks Due This Week (My Tasks)
  - Warnings
  - People on Site (Operatives + Managers)
  - Managers on Site
  - Operatives on AL
  - Managers on AL
  - Open Tasks (All Users)
- [ ] Saved locally (`UserDefaults homeOverviewMetrics.v1.{uid}`); success haptic. Default: today, week, warnings.

#### Add quick action sheet (`HomeView.swift:1977`)
- [ ] "Add quick action" list with tinted SF icons. Empty state: "No more actions" / "All available quick actions are already on your home screen." Cancel.

#### Main Menu sheet (`Views/QuickMenuSheet.swift`)
- Opened from: Home "Main Menu".
- [ ] Nav bar hidden. Large rounded header "Main Menu" with a prominent "Done" capsule (glass on iOS 26).
- [ ] Navy Quick create card (radius 24):
  - eyebrow "Quick create", title "Start something new", decorative sparkle circle
  - tiles on navy: Project (if `canCreateProject`), Small work, User (`canManageUsers`), Task (always)
  - each tile has a "+" badge
- [ ] "Edit main menu bar" prominent card (not for operative mode) with its subtitle.
- [ ] Grouped cards NAVIGATE / TOOLS / TEAM / APP & ACCOUNT (see Navigation). Row detail on the right:
  - "N on file", "N in progress", "N open", "N team members", "N active"
  - Qualifications badge "N expiring"
- [ ] Red Sign out button (`PPSignOutButtonStyle`).
- [ ] Footer "Project Planner · v{x}".
- [ ] Tapping a row dismisses the sheet, then emits the action after 0.15 s.

#### More sheet (`Views/MainMenuMoreSheet.swift`)
- [ ] Centred title "More" with a glass close `xmark.circle.fill` on the leading side. Drag indicator; corner radius 24.
- [ ] Order: edit-bar row, then "QUICK CREATE" in a light card (icon tiles, not navy), then the groups, then Sign out. No version footer.
- [ ] Emits the action 0.18 s after dismiss.

#### Getting started card (`Views/GettingStartedHomeCard.swift`)
- Who sees it: admins (`canManageOrganizationCompliance`), only while `CanonicalBusinessEngine.onboardingCardVisible` returns a checklist.
- [ ] Card (radius 14):
  - title and "Hide" (opens confirm `ONBOARDING_DISMISS_CONFIRM`)
  - subtitle
  - ProgressView (brand) and progress label "3 of 6 done"
- [ ] Items: circle / green check, strikethrough when done, "· Optional" suffix, detail line, chevron.
- [ ] Item destinations:
  - companyDetails, projects
  - workingHours, paymentRuns, manageUsers, insuranceAccreditations (sheet with "Done")
- [ ] Hide calls `dismissOnboardingChecklist` (writes the org document). Error text: "Could not hide the card. Try again."

#### Insurance reminder card (`Views/OrgComplianceHomeReminderCard.swift`)
- [ ] Admins only. Shown when `orgComplianceReminder(orgComplianceCounts)` returns a value (expired or ≤30 days).
- [ ] Orange `checkmark.shield`, title, detail, chevron → `InsuranceAccreditationsView` sheet.
- [ ] Starts and stops the `OrgComplianceStore` listener.

#### Works dashboard components (`Views/WorksDashboardCard.swift`)
- Used by ProjectsView, SmallWorksView and SiteAuditView.
- [ ] Own palette `WorksDashboardPalette` (light/dark pairs): bg #F2F5FA / #0B1220, card white / #131C2E, proj green #0EA97C, sw orange #E07B22, plus blue, amber, red, violet, teal, slate with tints.
- [ ] Hero:
  - 46pt tile, radius 15
  - title largeTitle heavy
  - Projects: "Main project pipeline", `folder`
  - Small works: "Reactive and ad-hoc jobs", `wrench.and.screwdriver`
- [x] Stats row: Active / Upcoming / Completed tiles (radius 19, 4pt left rail). Tapping toggles the filter. (Android: selection tick, CLOCK_TICK, `feature-sounds-haptics`.)
- [x] Search row (radius 16): placeholders "Search projects, addresses" / "Search small works, addresses", plus a filter menu slot.
- [ ] Card (radius 24, 6pt job-type rail, shadow 0.06/10/y6; 72% opacity when completed):
  - job number (title3 heavy) and job-type chip (CAT A green, CAT B blue, Decarbonisation teal, Maintenance amber, New Build violet, Small Works orange, otherwise slate)
  - site name
  - meta rows: client `building.2`, address `mappin.and.ellipse`, manager `person`, dates "d MMM yyyy – …" `calendar`
- [ ] 74pt progress ring:
  - animates over 0.4 s once; respects reduce-motion
  - red if live and past its end date
- [ ] Footer:
  - deadline tag "N days left" (amber when ≤14 days), "N days over" (red), or "Completed"
  - status tag
  - "Open ›" in the list accent
- [ ] Empty prompt: "Nothing here right now. Tap + to start a project/small works job."

#### Notifications inbox (`Views/NotificationsView.swift`)
- Opened from: Home bell, or a push or deep link to `notifications`.
- [ ] Navy inline bar "Notifications" with a white "Done". A 44pt navy band with the light sheet overlapping it.
- [ ] Loads on open (`loadNotifications`); pull to refresh. Opening the inbox does not mark anything read. *(Android: pull to refresh built; the live inbox listener is kept and a pull sends what is waiting, known issue #90)*
- [ ] Empty: 58pt `bell.slash` tile, "No Notifications", "You're all caught up!".
- [ ] Row card (radius 20):
  - 36pt type icon tile (map at `NotificationsView.swift` iconForType/familyForType)
  - title, message (6 lines, then "Show more"/"Show less" if longer than 180 characters or multi-line)
  - optional `detail`, date in caption
- [ ] Tapping a row: `markAsRead`, dismiss, post `openNotificationDeepLink` after 0.25 s.

#### Notifications check (`Views/NotificationsCheckCard.swift`)
- In Settings → My notifications.
- [ ] Section "NOTIFICATIONS CHECK". Rows (failing values in red):
  - Permission: Allowed / Allowed quietly / Turned off in iPhone Settings / Not asked yet *(Android, branch `fix-nav-ui-gaps`: Allowed / Not asked yet / Turned off in phone settings (red); Android has no "quietly")*
  - Apple registration *(Android: not shown, no separate step: Firebase gives the token itself)*
  - Phone token: "Present …xxxx" or "Missing" *(Android: A15)*
  - Saved to your account *(Android: A15)*
  - Last saved *(Android: not shown, known issue #166 d)*
- [x] "Send test notification" sends a `push_test` to self. "Check again" force-refreshes the token. *(Android: Check again since A15; Send test since branch `notifications-check-p41`, `PushTestSender`: `pushTestRecipients`, `PUSH_TEST_NOTICE_TYPE`, `notificationCreateDocument`; online only; known issue #180)*
- [x] "Open iPhone notification settings" appears when permission is denied. *(Android: "Open notification settings", the app's notification settings, when turned off)*
- [x] Footer about the notification centre. *(Android: branch `notifications-check-p41`)*

#### Offline banner + sync queue (`Views/OfflineStatusBanner.swift`)
- Sits above ContentView for everyone. Tinted 12% rows; the status-bar strip uses the same tint.
- [ ] Red "Not synced" row (`CanonicalBusinessEngine.offlineSyncResultBanner`) → `NotSyncedView`. *(Android wave 3 slice 2: built, `offlineBanner.notSynced`, first above the other row)*
- [ ] Blue syncing row: "Syncing N change(s)…" or "Syncing your offline changes…".
- [ ] Orange offline row (`wifi.slash`): "You are working offline. N change(s) will sync when signal returns. Tap to see the queue." or the generic text.
- [ ] Orange pending row (`icloud.and.arrow.up` / `envelope.badge`): "N change(s) waiting to sync. Tap to see the queue." Prefixed with "N material email(s) have NOT been sent yet." when emails are queued.
- [ ] Red failed row: "N change(s) could not sync. Tap to review and retry."
- [ ] Alert "Change not saved" or "Booking deleted" with the outbox refusal or notice text.
- [ ] `OfflineSyncQueueSheet` (medium/large detents, title "Changes to sync"):
  - Online/Offline header; "Nothing waiting to sync."
  - Not-synced link
  - entries with a pending badge, "Undo delete", "Undo replace" *(Android wave 3 slice 2: Not-synced link and both Undo buttons built; nothing queues a booking item until slice 3)*
  - after max attempts: "Couldn't sync after N tries." with Retry / Discard
  - "Done" and "Retry now"

#### Not synced (`Views/NotSyncedView.swift`)
- [ ] List of refused rows: title, orange detail, when.
- [x] `openDayLabel` pushes `DailyOverviewView(date)`. `dismissLabel` ("Got it") clears the row. *(Android wave 3 slice 2: page built with the rulebook's rows; Open day opens Daily Overview on the row's day since branch `fix-nav-ui-gaps` (known issue #52; Android keeps the day arrows where iOS shows a fixed day); the detail is in the body colour, not orange)*
- [ ] Empty text: `offlineSyncResultEmpty`. Opening marks the rows seen.

#### Plumbing: ReloadOnForeground / StatusBarOverlap
- [ ] `reloadsOnForeground` runs the screen's load each time the app returns to the foreground.
- [ ] `listensWhileOpen` attaches one Firestore listener while the screen is visible; it re-runs only on server snapshots.
- [ ] `measuresStatusBarOverlap` adds top padding equal to the safe-area overlap.

#### Settings hub (`Views/SettingsView.swift`)
- Opened from: tab 5, or the Home profile gear (pushed). Everyone sees it.
- [ ] Navy inline bar "Settings". Custom back is a 36pt glass chevron: posts `goBackToPreviousTab`, or dismisses when pushed.
- [ ] Navy profile header:
  - 64pt avatar (photo, or a glow→brand gradient with initials)
  - `PPNavyPageTitle(name, org name via displayOrganizationName)`
  - role pill with `checkmark.shield.fill`: "Admin" / "Manager" / "Operative"
- [ ] PERSONAL card:
  - Switch organisation (`building.2.fill`, plan; subtitle org)
  - My Profile (`person.fill`, people; "Name, photo, contact details")
  - Appearance (`circle.lefthalf.filled`, system; current theme name)
  - Sign-in & password (`key.fill`, people; "Email, password, security")
  - Lock with Face ID: inline toggle; subtitle "Asks for X after 30 minutes away" / "Ask for X when opening the app" / "Set a passcode on this iPhone to use this" *(Android: built with A6, "Lock with fingerprint" and so on)*
  - My notifications (`bell.fill`, trade; "Choose which reminders you receive")
  - Delete my account (`trash.fill`, alert; "Permanently delete your login")
- [ ] COMPANY-WIDE (admin, org loaded):
  - PAYE payday banner (`payePaydayBanner`) → pushes OrganisationInvoicingSettingsView
  - navy "Organisation Settings Hub" card → OrganisationSettingsHubView
  - caption "Tap to manage how {org} runs — affects everyone in your team."
- [ ] DATA HEALTH (admin and `platformConfig/app.dataCheckPanel` on): row "Data health" / "Compare this device's lists with the server".
- [ ] SUPPORT & LEGAL:
  - Help & support ("Get in touch, browse FAQs")
  - Privacy & terms ("Legal information")
- [ ] Red Sign out → sign-out confirmation.
- [ ] Footers: "Project Planner · v{x}", `rulebookVersionLabel()`, and `projectStore.jobDocumentCountsLine` (caption2).

#### Settings chrome (`Views/SettingsHubChrome.swift`)
- [ ] Section title: footnote semibold, uppercase, tracking 0.8.
- [ ] Card: `PPColor.card`, radius 22. Footer: footnote, secondary. Divider: 0.5pt.
- [ ] Sticky Save bar (`.ultraThinMaterial`):
  - hint "Changes are only saved when you press Save." / "Save your changes, or they will be lost if you leave."
  - 52pt button, radius 16; gray well when clean, brand when dirty
  - can be online-only
- [x] `settingsUnsavedLeave`: custom navy back button; swipe-back disabled while dirty; alert "Unsaved changes" with Cancel / Continue. *(Android: `UnsavedLeaveGuard` on My Profile, My notifications and Change password: the page's back button and system back ask while dirty; wave 3 slice 1 follow-ups)*
- [x] `SettingsUnsavedDrafts` is read by the shell before rebuilding a tab. *(Android, branch `fix-nav-ui-gaps`: `UnsavedDrafts` on the navigator; a tab shown from a push tap, an inbox row or a Home card asks "Discard unsaved changes?" (Keep editing / Discard) before it closes the pages; known issue #48)*

#### My Profile (`Views/SettingsHubSupportViews.swift:149`)
- [x] Navy bar "My Profile"; sticky Save. *(Android: wave 3 slice 1, `StickySaveBar`)*
- [ ] PROFILE IMAGE card: *(Android: photo and captions; no Change until P58, owner answer Q12)*
  - 52pt avatar, "Profile photo", "Used across Home and Settings", "Change"
  - Change opens a dialog: Take Photo / Photo Library / Cancel
  - `ProfileImagePicker` with square crop, refused above 40 MB / 50 MP
  - uploads with `updateUserProfilePhoto` (Storage + `users/{uid}`), then alert "Profile photo updated."
- [ ] Info card:
  - Name, Email
  - Mobile number (editable phone pad, keyboard "Done"; saves with `updateOwnMobileNumber`, copied to the operatives row; "Mobile number saved.") *(Android: wave 3 slice 1, `userProfileWriteFields` partial update with metadata, queued offline; follow-ups: the operatives row copy after a confirmed save (`LinkedRowCopier`: `linkedRosterRowFor` with the claims as a Map, `linkedRosterRowProfileFields`, partial update with metadata), not yet after an offline save, known issue #47)*
  - Organisation ("Not linked" in red)
  - Day rate / Hourly rate (`readStoredRates`, `OrgMoney.format`, pay profile when `privatePay` is on)
  - Employment type
  - Qualifications ("None added")
- [ ] `MyProfileFiguresCard`.
- [x] BILLING DETAILS: *(Android: wave 3 slice 1, `sensitiveProfileWriteFields` written whole to `sensitiveProfileDocPath` with server `updatedAt`, no metadata; queued whole offline)*
  - VAT and UTR `SensitiveFieldEditor`s, saved with `updateUserBillingProfile`
  - pending-sync indicator; "Billing details saved."
  - footer mentioning `sensitiveExportOptionLabel`
- [ ] With no org: "Link organisation manually" (ID sheet).

#### My notifications (`SettingsHubSupportViews.swift:616`)
- [ ] Toggles come from `CanonicalBusinessEngine.visibleNotificationPreferenceKeys(audience)`; copy from `notificationPreferenceCopy`.
- [ ] Empty: "Notification options for this account are managed by your organisation."
- [ ] Footer about cut-off time and Schedule options.
- [x] Save patches only the changed keys (`appSettings.updateNotifications`), then re-schedules local reminders. Failure alert "Not saved". *(Android: wave 3 slice 1, `userNotificationPreferenceFieldPatch`, queued offline; values follow the live `users/{uid}`. No local reminders on Android yet)*
- [ ] Followed by NotificationsCheckCard and FeedbackSettingsCard. *(Android: NotificationsCheckCard since branch `fix-nav-ui-gaps`, its push rows and Check again since A15, Send test since branch `notifications-check-p41`; FeedbackSettingsCard: see Sounds & haptics below)*

#### Sounds & haptics (`Views/FeedbackSettingsCard.swift`)
- [x] "SOUNDS & HAPTICS": Sounds and Haptics toggles, device-only (`pp.feedback.sounds` / `pp.feedback.haptics`), default on. *(Android `FeedbackSettingsCard`, under the notifications check)*
- [x] "Play a sample" (`speaker.wave.2`), disabled when both are off. Footer "Applies to this iPhone only." *(Android: "Applies to this phone only.")*

#### Appearance (`Views/AppearanceSettingsView.swift`; alt `AppearanceModeView.swift`)
- [x] "COLOUR MODE" card: "Light mode" / "Dark mode" / "System" with a brand checkmark on the selected one. Calls `appSettings.updateTheme`.
- [x] Footer: "Light keeps the usual white screens. Dark uses black and white. Match system follows your iPhone appearance setting."
- [ ] Alternative `AppearanceModeView` ("Choose Mode"): cards with a 52pt preview swatch, "Dim canvas, light text" / "Bright canvas, original look", and a 1.5pt brand border when selected.

#### General (`Views/GeneralAppSettingsView.swift`)
- [ ] "General" → "My Schedule" row → `MyScheduleGeneralOptionsView`:
  - toggles Office, Working From Home, Site Survey
  - custom items with delete
  - "Add My Schedule Item" alert
  - Save via `updateMyScheduleOptions`
- [ ] Not reachable from the menu: the route is a no-op on Home.

#### Help (`Views/HelpView.swift`)
- [ ] Tab 6 (with navy back) or pushed from Settings.
- [ ] Intro card: "Find answers and how-to guides".
- [ ] Search field "Search topics" filters categories.
- [ ] BROWSE TOPICS (7 categories):
  - Projects `folder.fill`
  - Small Works `hammer.fill`
  - Operatives `person.3.fill`
  - Managers `person.badge.key.fill`
  - Bookings `calendar`
  - Clients `building.2.fill`
  - Settings `gearshape.fill`
  - Each opens a `CategoryHelpView` sheet: numbered brand steps, "Tips", "Done".
- [ ] FAQ: 10 expandable Q&As with an animated chevron.

#### Privacy & terms (`Views/PrivacyPolicyView.swift`)
- [ ] Own NavigationStack; navy header "Privacy & terms" with `CustomerLegalPack.summary`; light sheet.
- [ ] Web links; amber 14% disclaimer; one card per legal document.
- [ ] Optional "I Accept"; "Done" (white) when acceptance isn't required.

#### Sign-in & password (`Views/ChangePasswordView.swift`)
- [x] Sentence-case section "Change password". Three `CustomSecureField`s: current, new, confirm. *(Android: wave 3 slice 1; the eye on each field and the "Unsaved changes" alert since the follow-ups)*
- [x] Validation: *(Android: the rulebook's message first, then the mismatch, as iOS; no rulebook answer shows "Couldn't load the rules — try again")*
  - `CanonicalBusinessEngine.passwordPolicyError`
  - "The new passwords do not match."
- [x] Sticky Save, online-only. Calls `firebaseBackend.changePassword` (reauthenticates). *(Android: `OfflineGate` with `account.password`; `AuthRepository.changePassword`)*
- [x] Green "Password changed successfully", then auto-dismiss after 2 s.

#### Delete my account (`Views/DeleteMyAccountView.swift`)
- [x] Navy bar "Delete your account?". Numbered consequences card (3 lines).
- [x] Path from `CanonicalBusinessEngine.accountDeletionPath`: *(Android: `AccountDeleter.start`; no answer is "Couldn't load the rules — try again" and no button, where iOS falls back to delete)*
  - handoverRequired: red message, no button
  - deleteWithCompany: `accountDeleteWithCompanyMessage` plus "Type the company name: X" fields
- [x] "Type DELETE" field and current password field.
- [x] Red "Delete my account" / "Deleting…": reauthenticates, then calls `AccountDeletionClient.perform` (server delete API with ID token), then clears local data and signs out. *(Android: `AccountDeleter.delete` → the same route; clears the queue, then signs out; response rewording and the after-failure probe are Swift-only, P77, known issue #62)*
- [ ] Haptic `Feedback.saved(refusal:)`. *(Android has no haptics yet, owner Q23)*

#### File report sheet (`Views/FileReportSheet.swift`)
- [x] Opened from a file's context or "…" menu (`FileReportMenuButton`, `exclamationmark.bubble`). Label comes from `fileReportLinkLabel`; shown only for Storage paths. *(Android `ui/filereport/FileReportSheet.kt`: long-press menu with the Feedback icon on task attachments, variation evidence, H&S document View buttons and site audit item photos; shown only where `isFileReportSurface` and `fileReportStoragePath` answer. Not on person page certificates, deadlines, toolbox talks, task completion proof or in the viewers; iOS hides it on own or pending variation evidence, Android doesn't (known issue #66, P80))*
- [x] Form header "An admin in your company will review it."; reason list (`fileReportReasons` / `fileReportReasonCopy`) with checkmark selection.
- [x] "Details (optional)": 3–8 lines, capped at `fileReportDetailsMax`.
- [x] Error: "The report could not be sent. Try again."
- [x] Cancel / "Send report" (calls `submitFileReport`). Success shows a green check with `fileReportSentCopy`, then auto-dismiss after 1.5 s. *(Android `FileReporter.send`: online only (`files.report` is `onlineOnly`, P71); one create at `fileReportCollectionPath` with `fileReportWriteFields` plus server-time `createdAt`, no write metadata (rules); waits for the server as iOS, so a late refusal shows the error; a rotation keeps the report on its way (known issue #66))*

#### In-app document viewer (`Views/InAppRemoteDocumentViewer.swift`)
- [x] Title (default "Certificate"); "Done"; share button `square.and.arrow.up` → system share sheet. *(Android `ui/viewer/FileViewer.kt`: full-screen dialog, Share through FileProvider / `ACTION_SEND` once the file shows; opened from H&S RAMS ("RAMS") and other documents ("document"), variation evidence ("Evidence" / "document") and a person's certificates ("Certificate" / "certificate"))*
- [x] Loading: "Loading {noun}…".
- [x] PDF: continuous vertical PDFView. Image: scrollable fit. *(Android: `PdfRenderer` pages one under the other at the screen's width, no pinch zoom; images decoded with their EXIF turn, at most 2048 px)*
- [x] Failure: "Couldn't open {noun}" with the reason ("Server returned status N." / "The {noun} file was empty." / "This file doesn't look like a readable PDF." / "Unsupported {noun} format. Use PDF or an image."). *(Android also: "This file could not be opened. Try again." (iOS `StoredFileLink.Unopenable`), its own no-connection sentence and "Couldn't load the rules — try again" with Try again; known issue #64)*

#### Data health (`Views/DataParityPanel.swift`)
- [x] Title "Data health". Panel: "Data check" label (`checklist`), "Check now"/"Checking…". *(Android `ui/settings/DataHealthScreen.kt`, wave 6 slice 2)*
- [x] Summary title (red when tone is warning) and lines, from `CanonicalBusinessEngine.dataParitySummary`. *(Android: of this phone's last check, `DataParityMonitor.log`)*
- [x] Panel fill secondary 8%, radius 10.

#### ProfileImagePicker / ProfilePhotoAvatar
- [ ] Picker: camera or library, `allowsEditing`, refusal callback.
- [ ] Avatar:
  - shows the placeholder until loaded
  - cache key is url + updatedAt in ms
  - on failure, re-resolves the Storage download URL
  - retries after 5 s, 30 s, 120 s, and on becoming active
  - in-memory cache

---

#### Design system (PPDesign/*, Theme.swift)
- **Colours (`PPTheme.swift`):**
  - navy #0E1A2E, navyRaised #16284A, glow #4B87FF
  - on-navy: secondary white 62%, caption 66%, hairline 12%, fill 10%, stroke 18%
  - brand #2457D6 / dark #5A8BFF
  - warningAmber #FFB547; hiVis #FFD43B with ink #14171C
  - danger #D93A3F / dark #FF6369
  - page = systemGroupedBackground, card = secondarySystemGroupedBackground, well = tertiarySystemFill
- **Families (top→bottom gradient):**
  - plan #4B87FF→#2257D9
  - sites #25B894→#0A8A6B
  - people #7A73F0→#4A43C6
  - trade #F4A640→#D2760B
  - system #8F96A6→#5C6374
  - alert #F2676B→#D12F35
- **Metrics:**
  - gutter 16, header bottom padding 44, content overlap 24, content radius 28
  - quick-action icon 58, 4 columns, row spacing 18, column spacing 6
  - menu icon 31, quick-create icon 36, chip icon 30
  - card radius 22, row card radius 20
  - header button 40, small header button 32
- **Press effect:** scale 0.95, spring (response 0.25, damping 0.7).
- **`PPIconTile`:**
  - corner radius = size × 0.29, continuous
  - white semibold glyph at size × 0.44, or fitted into a glyph box (58 × 0.46)
  - 0.5pt white 22% border
  - "lifted" shadow: family bottom @35%, radius 7, y 5
- **Navy header:**
  - `PPNavyBackdrop`: navy, plus an 18pt grid at white 5.5% masked by a diagonal gradient, plus a radial glow (glow 55%, r150, offset 90,−60)
  - `ppNavyHeader` forces dark mode and bleeds 900pt upward
  - `ppContentSheet`: page colour, top radius 28, overlap 24
  - `ppNavyNavigationBar`: solid navy toolbar, dark colour scheme
- **Components:**
  - Home: PPOnNavyCircleButtonStyle (white 12%/20% fill), PPBellDot (#FF4D55, 8pt, navy ring), PPGreetingLabel, PPOverviewTitle, PPStat/PPStatDivider, PPOnNavyChipButtonStyle (radius 18), PPStatusChipLabel, PPSectionHeader (title3 rounded bold, top 24, bottom 12)
  - Tiles and rows: PPQuickActionTile, PPRemoveBadgeLabel, PPCalendarStub (46w, danger weekday band, radius 12), PPTagPill (brand 12%, radius 6), PPUpNextRowLabel, PPDayHeading, PPComingSoonCard (dashed 4/3)
  - Menus: PPGroupedCard, PPRowDivider (inset 58), PPGroupLabel, PPMenuRowLabel (min height 54/64, detail on the right in monospaced digits), PPMenuRowButtonStyle (systemFill on press), PPQuickCreateCard, PPQuickCreateTileLabel (radius 16, PPPlusBadge 16pt), PPLargeSheetHeader, PPInlineSheetHeader, PPSignOutButtonStyle (52pt, danger text, card fill), PPVersionFooter
  - Navy pages: PPNavyPageTitle, PPOnNavyPill (26h), PPOnNavyProgressBar (glow→white), PPManageTileLabel (count badge), PPDetailRowLabel
  - Booking (PPBookingComponents): PPBookingColor (overtime = trade, leave #9A5B27, selected #0E1A2E/#3A5FA8), PPChipTone, PPDiagonalStripes/PPOvertimeFill, PPBookingActionCard (38 icon, radius 18, min height 72), PPSheetSectionTitle, PPGlanceHeadline, PPStatRow, PPDayTimelineBar/Axis/Legend, PPTimeTileLabel, PPChip/PPChipRow, PPBottomActionBar, PPSegmentedPills, PPOnNavyPillButtonStyle, PPJobHeaderBlock, PPStepTracker, PPInitialsAvatar
  - Add user (PPAddUserComponents): colours headerMuted #93A1BC, selected #2F6FE0, included green, error red set, info #EEF4FF; PPFormSectionLabel, PPInfoBox, PPErrorCallout, PPUserPreviewCard, PPToggleRow (module icons e.g. adminAccess `shield.fill`, timesheetSelfSign `signature`, qualifications `rosette`), PPWizardBottomBar, PPWrapLayout, PPAccessChip
- **Liquid Glass (iOS 26, with fallbacks):** `ppProminentCapsule` (Done), `ppGlassCircle` (close), `ppTabBarStyle`.
- **Legacy `Theme.swift`:**
  - `Color.theme.primary` #0D67ED (per-org `AppColorScheme` tint), primaryLight #139CFE
  - Primary / Secondary / Destructive / Success button styles (radius 10, press 0.95)
  - `cardStyle` (radius 12), `inputFieldStyle` (radius 8)
  - `AccessibilityID.token` for test IDs
  - `ProjectWorksRevampColors` (blue, blueFill, muted, ink, canvas, tints) is defined outside this file set
- **Menu catalogue appearance (`PPMidnightAppearance`):**
  - plan: holiday, invoicing
  - sites: clients, projects, site_map, site_audit, help
  - trade: small_works, qualifications, my_qualifications, job_types, wholesalers, material_catalogue
  - people: operatives, managers, subcontractors, add_user, manage_users
  - system: everything else, including settings, reset_password, sign_out, edit_tab_bar
  - Quick create: Project `folder.fill.badge.plus` (sites), Small work `hammer.fill` (trade), User `person.fill.badge.plus` (people), Task `checklist` (plan)

#### Navigation

**MainMenuCatalog** (`Navigation/MainMenuCatalog.swift`). Same rows in Main Menu and More. Icons shown are the PPMidnightAppearance overrides.

| Section | Row | Icon | Who | Action |
|---|---|---|---|---|
| (edit) | Edit main menu bar — "Icons jiggle — drag onto a slot in the bar below to reorder." | dock.arrow.down.rectangle | not operative | tab-bar jiggle |
| NAVIGATE | Clients ("N on file") | briefcase.fill | not operative | fullscreen ClientsView |
| | Projects ("N in progress", `worksTabCounts(visibleJobs(worksListMembership))`.active) | folder.fill | canViewProjects | tab 1 |
| | Small works ("N open") | hammer.fill | canViewProjects | tab 2 |
| | Operatives ("N team members", active) | person.3.fill | canViewOperatives | tab 3 |
| | Managers ("N active") | person.badge.shield.checkmark.fill | canViewManagers | tab 4 |
| | Annual Leave | sun.max.fill | isAnnualLeaveFeatureEnabled | tab 8 |
| | Site map | map.fill | hasAdminAccess | OrgSitesMap sheet |
| | Site audit | doc.viewfinder.fill | canViewSiteAudit (or loading) | SiteAuditHub sheet |
| | Timesheets — "My timesheets and operative sign-off" | list.clipboard.fill | canAccessTimesheetsSurface or `overtimeHubAccess().showButton` | Invoicing fullscreen |
| TOOLS | Qualifications (badge "N expiring", `qualificationExpiryCount`) | graduationcap.fill | canAccessQualificationsHub | sheet |
| | My qualifications | graduationcap.fill | operative | sheet |
| | Job types | square.grid.2x2.fill | hasAdminAccess | sheet |
| | Wholesalers | building.2.fill | canAccessWholesalers | sheet |
| | Material catalogue — "Organisation materials library" | shippingbox.fill | canManageMaterialCatalogue | sheet |
| | Sub contractors | person.2.badge.gearshape.fill | canManageSubcontractors | tab 9 |
| TEAM | Add user | person.fill.badge.plus | canManageUsers | AddUser sheet |
| | Manage users / "Manage operatives" | person.2.fill | canManageUsers or (manager + operatives) | ManageUsers fullscreen |
| APP & ACCOUNT | Settings | gearshape.fill | all | tab 5 |
| | Help & support | questionmark.circle.fill | not operative | tab 6 |
| | Reset password | key.fill | all | Firebase reset email + alert |
| | Sign out (separate red button) | rectangle.portrait.and.arrow.right | all | sign-out confirmation |

- Titles can be renamed with `navigationLabel` keys: `dashboard_projects`, `dashboard_small_works`, `dashboard_operatives`, `dashboard_managers`, `site_audit`, `dashboard_settings`. "General" rows are filtered out.
- Surface routes (`MainMenuSurfaceRoute`): clients, createProject, createSmallWorks, qualifications, myQualifications, jobTypes, wholesalers, materialCatalogue, addUser, manageUsers, tasksDetail, generalAppSettings (no-op), orgSitesMap, siteAudit, invoicing, mySchedule, dailyOverview, warnings, notifications.

**Notification deep links** (`Navigation/NotificationDeepLink.swift`)
- [ ] Payload keys:
  - in-app: `pp_type`, `pp_relatedId`, `pp_userId`, `pp_weekStart`, `pp_dayKey`, `pp_catalogue`, `pp_organizationId`, `pp_notificationId`
  - push: plain keys plus `deepLinkUserId` and `deepLinkWeekStartMs`
  - normalised by `CanonicalBusinessEngine.pushPayloadFields`
- [x] A notice from another org switches org first (`notificationOrganizationSwitch`), then routes once `organizationDidLoad` fires. *(Android: every company since P46, branch `multi-company-p46`)*
- [ ] Role comes from `accountKindFromFlags`. Destination comes from `CanonicalBusinessEngine.notificationDestination(type, relatedId, dayKey, catalogue, role, deepLinkUserId)`.
- [ ] Person-specific kinds from a push without `deepLinkUserId` fall back to the list.
- [ ] Routing always goes to Home first, then waits 0.3 s.

Destination kinds:
- `variations` / `variationDetail`: job → Variations section. Parent is looked up with `FirebaseBackend.variationParent`; with no job, Projects or Small works tab.
- `dailyOverviewDay`: DailyOverview sheet at dayKey.
- `projectScheduling` / `smallWorksScheduling`: job, section "scheduling".
- `mySchedule`: MySchedule sheet. *(Android opens it on the notice's `dayKey`, as web; iOS ignores the day: known issue #52)*
- `annualLeave`: holiday tab. `annualLeavePending` and `annualLeavePerson`: holiday with requests shown; `annualLeavePerson` sets `pendingPersonUserId`.
- `projectDetail` / `smallWorksDetail`: job detail. `projectsList` / `smallWorksList`: tab 1 / tab 2.
- `warnings`: Warnings sheet.
- `materialOrders`: Wholesalers. `jobMaterials`: job, section "materials".
- `clients`, `manageUsers`, `userEdit` (opens with `editUserId`), `tasks` (Tasks sheet).
- `healthSafety`: job, section "healthSafety". An older issue id is resolved through `toolboxNoticeJob`.
- Timesheets:
  - `timesheetMine`: invoicing, surface "mine", dayKey / weekStart
  - `timesheetTeamAwaiting` / `timesheetTeamSigned`: surfaces teamAwaiting / teamSigned with `targetUserId` and weekStart
  - `overtimeMine` / `overtimeUser`: invoicing, sets `OvertimeDeepLinkContext.pending`
- `qualifications`, `home` (tab 0), `notifications`. Anything unknown goes to Notifications.
- Job opens go through `WorkCatalogueDeepLink.set(projectId, isSmallWorks, dayKey, section)`, then the tab switch, then `pushWorkCatalogueDetail` is posted twice.
- Local "Not synced" notice → `openOfflineSyncResults`. Timesheet reminder → `timesheetSubmissionNoticeFired`, which refreshes the reminders.

## D2. Scheduling, bookings, warnings, weekly report, deadlines

All files below are in `/Users/farnienel/Developer/project-planner-ios/Project Planner/Views/`, except `PPBookingComponents.swift`, which is at `/Users/farnienel/Developer/project-planner-ios/Project Planner/PPDesign/PPBookingComponents.swift`.

**Rules that apply to every screen:**
- **Time zone:** days, keys and date pickers always use the organisation's zone (`OrganizationRulebookContext.calendar/timeZone/dayKey`), never the phone's zone.
- **Haptics:** saves play `Feedback.play(result, success: .bookingSaved / .bookingEdited / .bookingDeleted)`. A save that writes several bookings plays exactly one sound via `Feedback.play(results:)`.
- **Clash and leave checks:** every booking save goes through `BookingConflictGate` (run / runSingle / runChoices / runSingleReplacing). It plays a `.warningShown` haptic when the sheet opens and waits 450 ms after it closes.
- **Offline:**
  - Read-only screens show `LastUpdatedOfflineLabel` while offline.
  - Rows with queued changes show `PendingSyncIndicator` ("Pending sync").
  - Deletes and replaces are allowed only when `OfflinePolicy.isEnabled(...)` is true; otherwise show `OfflinePolicy.onlineOnlyMessage`.
- **Who can book:** `userStore.canOpenJobScheduling()` (RULEBOOK §2 canScheduleOperatives) and `userStore.canWriteBooking(on:)`.
- **Who can delete:**
  - Labour bookings: `bookingStore.canDeleteBooking`.
  - Manager bookings: `managerScheduleStore.canDeleteBooking`.
  - Subcontractor bookings: `JobAccessContext.bookingRemoveAction(collection:"subcontractorBookings") == "delete"`.

---

#### Daily overview (`DailyOverviewView.swift`)
Opened from / who sees it: the Home tile; Warnings "Open daily overview" (as a sheet, with `displayDate`); and from inside Historic overview. Rows shown are filtered by `DailyOverviewScopeSupport` (`dailyOverviewScopeFor` / `isDailyOverviewRowInScope`): an admin sees everyone, a manager sees themselves plus their reports, and subcontractor rows are admin only. Editing needs `canOpenJobScheduling`. While `JobAccessContext.viewerPending`, show a progress spinner with a message.

**Header and day navigation**
- [ ] Navy header. Inline nav title "Daily overview"; white "Done" button.
- [ ] Top-right "View by date" on-navy pill with a calendar icon (:558). Opens the Historic overview sheet.
- [ ] Day navigator: round ‹ › buttons calling `shiftOverviewDay(±1)` (:397). Only shown when `displayDate == nil`.
  - Caption "TODAY · TAP TO CHANGE" (today) or "TAP TO CHANGE" (other days).
  - Date shown as "EEEE, d MMMM yyyy" with a calendar icon.
- [ ] Fixed-date mode shows `PPNavyPageTitle` with eyebrow "Today" or "Daily overview".
- [ ] Moving to a day that isn't loaded calls `noteScheduleNeedsDate` (on-demand load of older days).

**Hero card: "Today at a glance" / "Day at a glance"**
- [ ] Headline: total paid hours plus "· N person/people".
- [ ] Amber capsule "N unbooked" with a triangle icon.
- [ ] Three stats:
  - Standard hours: label from `dailyOverviewStandardHoursLabel` / `dailyOverviewStandardHoursText`, with a hint.
  - Overtime: from `overtimeTotalText`, e.g. "12h OT × 1.5 = 18h". With mixed rates it shows clock hours only, "Xh OT". With none, "0h OT".
  - "Job(s) active".
- [ ] "WHERE THE TEAM IS" with "N booked · N unbooked".
- [ ] Distribution bar: office / WFH / on site / unbooked (the unbooked segment is striped).
- [ ] Legend: Office (building.2.fill), WFH (house.fill), On site, Unbooked (person.fill.questionmark). A legend item is dimmed when its count is 0.

**Sections, in this order**
- [ ] Offline "Last updated" label.
- [ ] Unbooked labour card (:906)
  - Red border, `PPIconTile` person.fill.questionmark (alert family), title "Unbooked labour".
  - Subtitle "N person/people with nothing booked".
  - Red capsule "Book labour", shown when `canBookLabour`. Pushes `BookLabourFlowView(bookDate, embedsNavigationStack:false)`.
  - Rows: 26pt initials circle plus "Name (missing Xh)".
  - Data: `WarningsComputation.unbookedLabourRowsOnDay` with scope `.dailyOverview`.
- [ ] Leave-cover card
  - Orange border, sun.max.fill tile, title `leaveCoverWarningTitle` ("Half-day unbooked").
  - Subtitle "N with half a day not booked"; orange "Book labour" button.
  - Rows: "{leaveLabel} annual leave · Not booked: ranges".
- [ ] Annual leave block
  - Ids come from `dailyOverviewLeaveRecordIds`. If that returns nil, show "Annual leave for this day could not be worked out. Pull to refresh or try again shortly."
  - Each row: name, then "Annual leave · {leaveHalfDayLabel}", on a gradient picked by hashing the name across 4 palettes.
- [ ] "Other" section
  - Trailing "N person(s)". Groups: Office / Working from home / custom locations.
  - Inner caption "Managers / admins". Rows here are read-only.
- [ ] "Site survey" section: manager rows, editable.
- [ ] "By project" section, sorted by siteName. Each project card has:
  - Folder or hammer tile, jobNumber plus siteName, and a "SMALL WORKS" tag for small works.
  - Subtitle "N people · {bookedWithOvertimeText}".
  - Person rows: initials, name, subcontractor operative names, subtitle "Custom 07:00–22:00" (timesOnlySubtitle), and `PendingSyncIndicator`.
  - Hours pill "Xh", amber when overtime is emphasised.
  - Type chip `DailyOverviewTypeChip` with Standard / Std + OT / OT only / Half day, from `constant("JOB_SCHEDULE_LEGEND")`.
  - Chevron when the row is editable. Rows sorted by `minutesSortKey`, then name.
  - Footer "Open project →" or "Open small works →" (:1146). Dismisses, then posts `openWorkCatalogueDetail` after 0.25 s.
- [ ] Empty state: "No bookings" with a calendar tile (:1350).

**Behaviour**
- [ ] Refresh: after `bookingStoreDidChange` or `managerScheduleDidChange`, warnings refresh once, coalesced, 1.2 s later.

#### Daily overview: edit booking sheets (`DailyOverviewView.swift` → `BookingHoursEditSheet.swift`)
Opened from / who sees it: tapping an editable row in Daily overview (needs `canOpenJobScheduling`).

- [ ] Operative booking: `OperativeCustomHoursSheet` titled "Edit booking".
  - Subtitle "EEE d MMM · jobNo site". Options from `LabourBookingEditOptions.forOperative`, plus `.withSlotChoice`.
  - Save (`saveOperativeBookingEdit`): uses `savedOtMultiplierOverride`; runs the leave check if times changed; writes `bookingStore.updateBooking`; haptic `.bookingEdited`.
  - Delete: needs `canDeleteBooking`; calls `deleteBookingReportingRefusal`. A refusal shows the alert "Booking not deleted" with OK (:1318).
  - Offline, delete is disabled and the reason is shown.
- [ ] Manager booking: same sheet with `allowsOtMultiplierOverride=true`. Saves via `managerScheduleStore.saveBooking`; delete only if `canDeleteBooking`.
- [ ] Subcontractor booking: `SubcontractorBookingEditSheet`. Delete is online only.

#### Historic daily overview (`DailyOverviewView.swift`, about :1708)
Opened from / who sees it: the "View by date" pill.

- [ ] Nav title "Date Overview"; Done button.
- [ ] "Select date" graphical DatePicker, range ±1 year from today. Shows the chosen day's `DailyOverviewView(displayDate:)`.

#### My Schedule (`MyScheduleView.swift`)
Opened from / who sees it: the Home tile. Routing:
- `isOperativeMode()` → the operative week view.
- `canOpenJobScheduling()` → the manager view.
- Anyone else → a lock tile reading "Office and site attendance booking is only available to administrators and managers." (:770).

- [ ] Nav title "My Schedule", Done, offline "Last updated" label. Calls `managerScheduleStore.loadData()` on appear.

#### My Schedule: manager view (`MyScheduleView.swift`)
Opened from / who sees it: managers and admins (`canOpenJobScheduling`).

**Header and day picker**
- [ ] Navy header with `MyScheduleDayNavigatorCard`.
  - ‹ › arrows. Caption "Today · Tap to pick a day"; title "EEEE, d MMM".
  - Tapping opens the "Choose a day" sheet: graphical DatePicker, medium/large detents, closes as soon as a day is picked (`onDayPicked`), Done button.
- [ ] Stats: "Bookings" count, "Total hrs", "Days booked this week" shown as N/7.
- [ ] Multi-day pill (:1785) toggles between "Book more than one day" and "Booking N days". A "Clear" pill appears while multi-day is on.
- [ ] Week strip: 48×64 tiles showing weekday and day number, an amber dot for leave and a glow dot for bookings. Selected days get a glow border.
- [ ] Mixing weekend and weekday days is blocked by `weekendWeekdayMixRefusal`, which shows the alert "Choose days" (:1292).

**Total hours card (`MyScheduleTodaysHoursCard`)**
- [ ] Title "Total hours".
- [ ] Subtitle "Standard hh:mm–hh:mm · X hrs" from `weekdayPaidHours`; "paid day unavailable" if that fails.
- [ ] Big hours figure plus "incl. 6h OT × 1.5 = 9h" from `overtimeIncludedText`.
- [ ] Timeline bar with ticks at 6:00, 9:00, 12:00, 15:00, 18:00.
- [ ] Line "{min}-minute unpaid break (hh:mm–hh:mm)", shown when `unpaidBreakAppliesOnDay`.
- [ ] Leave variant: amber "Annual Leave" pill and a brown gradient bar (full day or half).

**Lists**
- [ ] "Annual leave" section. Tapping a row posts `openHoliday`.
- [ ] "Bookings" section (`MyScheduleBookingStripeRow`)
  - Icon by location: office building.2.fill (plan), WFH house.fill (people), survey mappin.and.ellipse (trade), project hammer.fill, small work wrench.and.screwdriver.fill, custom mappin.
  - Subtitle "HH:mm – HH:mm · paidHoursLabel"; chip "OT {multipliedHours.text}"; clash marker.
  - "Edit" opens the edit sheet. The trash button deletes straight away with no confirmation, and appears only if `canDeleteBooking`.
- [ ] Empty: "No bookings for this day."
- [ ] Dashed "+ Add booking" button opens the "Book yourself in" picker.
- [ ] "Project / small works" section: the user's own operative bookings.
  - Edit sheet uses `allowsOtMultiplierOverride=true` and posts `bookingStoreDidChange`.
- [ ] Footer: "Tap + Add booking to choose company locations, projects, or small works."
- [ ] "Add this week to Calendar" (borderedProminent).
  - With nothing to add, shows the alert "Calendar": "No bookings this week to add." (:2191).
  - Otherwise opens `ScheduleCalendarDestinationPicker`.

**Save flow (`runBookingFlow`)**
1. Check `weekendWeekdayMixRefusal`.
2. Duplicate check (`isSameBookingRequest`) adds the row "Already booked · this matches a booking you already have".
3. Overlap check (`BookingClashWindow`, the day ±1) adds the row "Already booked · {labels}".
4. Add leave rows, then run `leaveGate.run`.
5. For a single day that already has bookings, show the confirmation dialog "Another booking this day" (:1604): "You already have:\n• …\n\nAdd: X?" with "Add booking" (:1271) and Cancel.
6. Write `managerScheduleStore.saveBooking` (collection `managerSiteBookings`) once per day. Custom hours use `createOtMultiplierOverride`. Play one haptic via `Feedback.play(results:)`.

- [ ] Slot buttons: Full / AM / PM as offered by `ManagerTimeSlot.offered` (from `slotOffered`), plus an amber "Custom…".

#### Manager custom hours sheet (`MyScheduleView.swift`, ManagerCustomHoursSheet)
Opened from / who sees it: "Custom…" in the manager view.

- [ ] Form fields "Start (HH:mm)" and "End (HH:mm)".
- [ ] Toggle "No break (on this booking)", shown only when the unpaid break applies (`unpaidBreakAppliesOnDay`).
- [ ] `WeekendBookingNoteView`; `HoursBreakdownCardView` (`hoursBreakdown`); `BookingCreateOvertimeRateField` (`overtimeRateCreateControl`).
- [ ] Footer: "Uses your organisation standard day (...) as the default. Touching times ... are allowed."
- [ ] Error: "Enter valid times (HH:mm) with end after start."
- [ ] Alert "Unpaid break" (:676) from `customHoursBreakWarning`, with "Go back" / "Save anyway".

#### Book yourself in (`MyScheduleView.swift`, ManagerSelfBookingLocationPickerSheet + ManagerSelfBookingEntryView)
Opened from / who sees it: "+ Add booking".

**Picker**
- [ ] Title "Book yourself in" plus the abbreviated date. Search placeholder "Search office, project, small works...". Close button.
- [ ] "Company locations": Office / WFH / Site survey / custom ("Custom location"). Gated by `canBookOtherLocationsFor` and the per-location My schedule settings toggles.
- [ ] "My projects and small works". Empty: "No projects or small works assigned to you."
- [ ] "Jobs": "Projects" and "Small works" navigation rows, each with "N active".

**Entry view**
- [ ] Title plus "Standard day set: x–y"; timeline card.
- [ ] Preset buttons FULL DAY / AM / PM.
- [ ] Compact time DatePickers that round to the quarter hour. Changing a time switches the slot to custom.
- [ ] "Overtime rate" field (custom hours only).
- [ ] Error: "End time must be after start time."
- [ ] "Save booking" button.
- [ ] Legacy ManagerBookingSheet: "You're already booked here for this slot." with "Remove booking" / "Confirm booking".

#### My Schedule: operative week (`MyScheduleView.swift`, OperativeScheduleContentView)
Opened from / who sees it: operative mode. Read-only.

- [ ] Week navigation ‹ › with "This week" or "Week", and the range "d MMM – d MMM".
- [ ] Stats: Days booked / Bookings / Days on leave.
- [ ] One block per day:
  - `PPCalendarStub` with "EEEE, d MMM" and a "Today" tag.
  - Leave row: "Annual Leave" or "Pending Annual Leave".
  - Labels: "Annual Leave - Full Day", "AM (06:30–10:30)", "Pending Annual Leave - …".
  - "No bookings" when empty.
  - Hours card; captions "Your attendance" and "On-site bookings"; rows have no actions.
- [ ] Bottom "Add this week to Calendar".

#### Clash marker (`MyScheduleClashMarkerViews.swift`)
Opened from / who sees it: booking rows in My Schedule. Data from `myScheduleClashMarkers`.

- [ ] Triangle button: red while the clash is unapproved, system grey once approved.
- [ ] Opens a medium-detent sheet with an icon tile, title and message.
- [ ] Optional action button (`actionLabel`). Posts `mainMenuOpenSurface` (warnings) and `navigateToWarnings`.
- [ ] "Close".

#### Book labour flow (`BookLabourFlowView.swift`)
Opened from / who sees it: Daily overview "Book labour", Warnings "Book labour for this day" / "Book the PM" (full screen, with `focusedUserIds`).
- `displayUser == nil` shows a ProgressView.
- `!canOpenJobScheduling` shows a ContentUnavailable lock with `JobSchedulingAccessCopy`.
- `embedsNavigationStack` decides whether the flow has its own navigation stack.

**Navigation**
- [ ] Phases: pickPerson → pickDestination → pickOtherLocation / pickProject → pickSlotManager / pickSlotOperative → pickCustomManager / pickCustomOperative.
- [ ] Toolbar: Close (first step) or Back. Title "Book labour", or "Custom hours" on the custom steps.
- [ ] Alerts: "Could not book" (:326); "Unpaid break" with Go back / Save anyway.

**Step 1: people**
- [ ] Candidates are `unbookedLabourRowsOnDay` plus `leaveCoverRowsOnDay`, with focused users listed first.
- [ ] While `viewerPending`: spinner, or wifi.slash when offline. Never show "Everyone is booked" or "no access" while loading (:466).
- [ ] No scope (`warningScopeListsUnbookedLabour` false): "You can't see unbooked labour for the whole company" / "Unbooked labour is listed for people who can see every booking. Ask an admin to book this day." (:2901).
- [ ] Empty: "Everyone is booked" / "No unbooked team members for this day."
- [ ] Band stats: "N unbooked" (red) and "N half-day unbooked" (amber).
- [ ] Header "Select a person" or "Select people", with "day · N unbooked".
- [ ] Buttons "Select all" / "Clear" and "Multi-select" / "Multi-select on".
- [ ] Person row:
  - Optional tick; 38pt avatar, blue for operatives and purple for everyone else.
  - Role chips: Operative/trade, or Manager/Admin/trade/User.
  - Cover line "{leave} annual leave · book the {working} hh:mm–hh:mm".
  - Chip "Half-day unbooked" (amber) or "Unbooked" (red); chevron.
- [ ] Hint (:501): "Tap anywhere on a row..." or "Tick everyone to book, then Continue."
- [ ] Multi-select bottom bar "Continue · N", with "N selected" or "No one selected", and `MultiPersonBookingBlocksView` (`multiPersonBookingBlocks`).
  - If that check fails: "Couldn't check who is already booked — try again."

**Step 2: destination**
- [ ] Person summary card.
- [ ] "Book to" card with three options:
  - Other: blue ellipsis.circle. Disabled unless `canBookOtherLocationsFor` and at least one location is enabled.
  - Projects: green folder.fill.
  - Small works: amber hammer.fill.
- [ ] Notes explaining why Other is off: "Enable at least one location under App & account → General → My schedule to use Other." (:855) or "Other is only available when every selected person can be booked to office / WFH locations."

**Other locations**
- [ ] "Select location" list. Icon colours: office blue, WFH green, survey rose, custom amber.
- [ ] Empty: "No locations" / "Configure My schedule under General in app settings."

**Project list**
- [ ] Search "Search projects…" or "Search small works…"; label "Active projects · N".
- [ ] Rows: jobNumber, site, town plus postcode. "No matches" when the search finds nothing.
- [ ] Empty: "No live projects" / "Create or activate work to book here."
- [ ] Error "No operative profile is linked to this user." (or "...one of the selected users.").

**Slot steps**
- [ ] Manager slot: location label, day, weekend note, "Select slot" card with Full / AM / PM (`slotOffered`) plus "Custom".
- [ ] Operative slot:
  - "Quick options" FULL DAY / AM / PM.
  - "Custom hours" card with wheel pickers at 30-minute steps (`slotInterval`).
  - Toggle "No break on this booking".
  - Breakdown box: Existing booked / New booking / Total booked, `HoursBreakdownCardView`, and a shortfall line (`bookingShortfall` / `shortfallRow`).
  - "Save booking" (gated by `customHoursBreakWarning`); "Advanced editor" goes to the custom step.

**Save**
1. Re-check multi-person blocks; failures read "Name: message".
2. Clash rows: "Already booked · overlaps another booking that day", or one line per clash, with Replace offered from `bookingReplaceOffer` / `bookingReplaceCandidates`.
3. Add leave rows; run `leaveGate.runChoices`.
4. Operative path: `bookingStore.bookOperative`, or `addBookingReplacing` when replacing, then `notificationService.notifyBookedUsers`. Manager path: `managerScheduleStore.saveBooking` or `saveBookingReplacing`.
5. Errors: "Not signed in." and "That booking already exists." (:2252).
6. On success: dismiss and play one haptic.

#### Schedule booking, project scheduling (`ScheduleOperativeView.swift`)
Opened from / who sees it: project or small-works Scheduling, with `canOpenJobScheduling`. Takes optional `editingBooking` / `editingGroupId` and an `onBooked` callback.

**Header**
- [ ] Nav title "Schedule booking" with a custom "‹ Back" button.
- [ ] `PPJobHeaderBlock`: job, site, "client · type", address.
- [ ] Before the booking is ready: `PPStepTracker` with Dates / Hours / Operatives.
- [ ] When ready: "Booking at a glance" (`bookingHoursCountText`, "N shifts"), with stats Days / People / "Paid hrs / day" (or "Mixed / custom").

**Dates step**
- [ ] Chip "N selected".
- [ ] Month calendar starting Monday, with ‹ ›. Today is ringed, selected days are filled, and consecutive selected days are joined by a band.
- [ ] Quick chips: "Today", "Next 3 working days", "Next 5 working days" (:1517).
- [ ] Text listing the selected dates. "Done" collapses the step into a summary card with "Edit".
- [ ] A message from `ScheduleDateSelectionPolicy.toggle` shows the alert "Date selection" (:244).

**Hours step**
- [ ] `PPSegmentedPills` AM / PM / Full day / Custom (`slotOffered`). Custom and the time tiles open the Hours sheet.
- [ ] Weekend note; `PPDayTimelineBar`.
- [ ] Confirmation line "X hours · Yh on site less Nm unpaid break · OT …", green or amber. If the selection is a weekend, show only the breakdown card.

**Operatives step**
- [ ] Multi-person blocks; "Add people" opens Select people.
- [ ] Empty card: "Choose who is on this job. You can set hours per person after they're selected." plus "Select dates first." Tapping Add with no dates shows the alert "Select dates first" (:223).
- [ ] Person row:
  - Avatar, name, clash triangle.
  - "role · hours" subtitle, one of: "Varies by day · tap to edit", "FULL DAY · x–y", "Standard · …", "s–e · no break · OT 1.5×".
  - Dates, "Xh", and a ✕ remove button.
- [ ] `ScheduleOperativeMainConflictBlock` under the list.
- [ ] Note while the group prefill is still loading. Kept pending bookings are shown read-only ("A person who cannot be booked").
- [ ] Red notice: "Acknowledge each clash above before you can confirm booking." (:1469).
- [ ] Alert "Hours caused clashes", shown once per session (:229).

**Bottom bar (`PPBottomActionBar`)**
- [ ] Title "Confirm N shift(s)" with trailing "Xh".
- [ ] Disabled titles: "Choose dates to confirm", "Add operatives to confirm", "Booking…", "Book Saturday and Sunday separately to confirm", "Couldn't check…", "Remove people already booked to confirm", "Acknowledge each clash to confirm".
- [ ] Chips include an amber "missing" chip and "Some people have custom hours — tap a name above to review."

**Save (`proceedWithBooking`, :1961)**
- [ ] Editing a booking is a partial update of the same id (`updateBookingReportingProblem`).
- [ ] Duplicates are skipped. Replacing uses `addBookingReplacing`; a batch uses `addBookingsReportingProblem` (collection `bookings`).
- [ ] Notifications are sent from a detached Task.
- [ ] Outcome (`ScheduleBookingSaveOutcome`):
  - Confirmed: show `BookingConfirmationView` at a 0.35 detent, auto-close after 1.2 s, then dismiss.
  - Any other outcome: show an alert, and close the screen if the outcome requires it.

#### Clash rows and acknowledgement (`ScheduleOperativeConflictViews.swift`, `ScheduleOverlapWarningViews.swift`)
Opened from / who sees it: inline in Schedule booking and Select people.

- [ ] `ScheduleConflictRowView`.
- [ ] Main block: header "Clashes need acknowledgement" (red) or "Booking days"; heading from `bookingConflictsHeading`; legend; rows.
- [ ] `OperativeClashReviewPanel`: "Don't book" / "Confirm booking".

#### Check these days (`BookingConflictRowsView.swift`)
Opened from / who sees it: `BookingConflictGate` on any booking save that has clash or leave rows.

- [x] Nav title "Check these days" (:387); Cancel / Book. Book is enabled only once every row is resolved. *(Android slice 3C1b: Edit booking's leave gate.)*
- [x] Row ids use the form `personKey|dayKey|kind`.
- [x] Legend: orange dot "Already booked", purple dot "Annual leave".
- [ ] Row: *(Android: leave rows done — dot, name · day (`timesheetChangeDayLabel`), detail, the suffixes, strike-through, ✕ / ✓; Replace waits for the double-booking rows.)*
  - Dot, "Name · EEE d MMM", detail.
  - Suffix " · confirmed", " · day dropped", or `bookingReplaceChosenText`. A dropped row is struck through.
  - Buttons: ✕ (drop the day), Replace capsule (`bookingReplaceLabel`, help text `bookingReplaceHelp`), ✓ (confirm).
- [x] Pending leave is shown at 0.8 opacity.
- [ ] Offline, Replace is replaced by a wifi.slash label (`OfflinePolicy .replaceBooking`).

#### Multi-person blocks (`MultiPersonBookingBlocksView.swift`)
Opened from / who sees it: Book labour multi-select, Schedule booking, Select people.

- [ ] Red box. Each entry shows "Name · days", a message, and a Remove button labelled with `multiPersonAlreadyBookedRemoveLabel`.

#### Booking confirmation (`BookingConfirmationView.swift`)
- [ ] Animated green check, "Booking Confirmed", "Operatives have been successfully booked.", Done. Closes itself after 1.2 s.

#### Select people (`SelectOperativesView.swift`)
Opened from / who sees it: Schedule booking, "Add people".

- [ ] Title "Select people"; ‹ back; Save, enabled only when `canSave`.
- [ ] Search "Search by name, email, or trade".
- [ ] Segmented filter All / Available / On this job / Annual Leave; Trade picker defaulting to "All trades".
- [ ] Multi-person blocks.
- [ ] Loading: "Loading people…". Empty: "No matching people" / "Try a different filter or add staff in Manage Users."
- [ ] Row:
  - Radio, name, role capsule, clash triangle, email, trade.
  - "Dropped from booking: …" when relevant.
  - Expand chevron reveals the conflict rows.

#### Quick add (`ScheduleQuickAddSheet.swift`)
Opened from / who sees it: tapping a cell in the job schedule grid (`canOpenJobScheduling`). Android (slice S6, rulebook 1.128.0): an empty tile of a person's row, when `scheduleQuickAddTarget` books the person in a collection `canWriteBooking` allows (known issue #199).

- [x] Title "Quick Add" and the day line (`englishDayKeyText`).
- [x] "SLOT" chips Full day / AM / PM / Custom, each showing its range, or "Set times" for Custom (exactly the slots `allowedTimeSlotsOnDay` offers).
- [x] Custom: Start and End menus at 30-minute steps (opened on `customHoursPrefillForDays`).
- [x] "HOURS BREAKDOWN": breakdown card plus Existing / New / Total and the shortfall (`bookingHoursBreakdownDays`, `personDayHours`).
- [x] "NOTES" field (when `scheduleQuickAddTarget` says `showNotes`).
- [x] Clash rows shown inline. Save button shows "Saving…" while busy.
- [ ] Errors:
  - [x] The `bookingConflictsHeading` text while rows are unresolved.
  - [ ] "Working hours are not available." (not shown on Android: an iPhone sentence with no rulebook constant, P293; known issue #199).
  - [x] "Choose an end time after the start time." (`customHoursTimesError`).
- [x] If the only day is dropped, the add is cancelled.

#### Schedule subcontractor (`ScheduleSubcontractorView.swift`)
Opened from / who sees it: project Scheduling, with `canOpenJobScheduling`. Android (slice S8): the Book a sub card and an empty day of a firm's row, when `canWriteBooking` allows a firm booking on the job.

**Choose a firm**
- [x] Title "Schedule subcontractor". Search "Search sub contractors..."; trade chips starting with "All trades".
- [x] Row: initials, name, type, chip "N op(s)", radio.
- [x] Empty: "No sub contractors available. Add one first." or "...match this search/filter."
- [x] Selecting a firm pre-selects today.

**Who's attending**
- [x] Toggle "{name} (General)" with hint "Use if named operatives are not confirmed yet." (on and fixed on Android, known issue #146).
- [ ] Contact checkboxes (wait on P75 / P218, known issue #146).

**Dates**
- [x] Calendar plus quick chips (the chips skip bank holidays, `scheduleQuickSelectDays`; known issue #147).
- [x] "Selected dates" list: each day has segmented AM / PM / FULL DAY / Custom and a ✕ (the slots are `allowedTimeSlotsOnDay`'s: FULL DAY and Custom on a weekday, Custom on a weekend).

**Footer and save**
- [x] "Confirm booking". Disabled titles: "Choose a subcontractor to confirm" / "Choose dates to confirm" (offline: "Connect to the internet to change this", known issue #147).
- [x] Chips: "{name} · slot" and "N days".
- [x] Writes `SubcontractorBooking` to `subcontractorBookings` via `subcontractorStore.saveBooking`, with `bookedBy` "Project Planner" (Android: `subcontractorBookingCreateDocument`, `bookedBy` = `bookingBookedByText`, owner decision 14 Dec; known issue #147).

#### Subcontractor booking edit (`SubcontractorBookingEditSheet.swift`)
Opened from / who sees it: Daily overview, project schedule.

- [ ] Section "Operatives on site" with the text "Select who from X is booked. Leave none selected for firm-wide attendance." Checkmarks are purple.
- [ ] Uses `OperativeCustomHoursSheet` with no overtime, no break and no breakdown; the timeline is solid blue.
- [ ] Save: `subcontractorStore.saveBooking`.
- [ ] Delete: allowed only when `bookingRemoveAction == "delete"`, and only online (never queued). Play `.actionRefused` if the booking is still there afterwards.

#### Booking hours editor (`BookingHoursEditSheet.swift`, OperativeCustomHoursSheet)
Opened from / who sees it: every Edit booking / Custom hours entry point, with `canWriteBooking(on:)`.

**Header and glance**
- [ ] Navy header: avatar, name, subtitle.
- [ ] Glance block "This booking at a glance" (or "At a glance"): `bookingHoursCountText` ("per day" when several days), "Xh on site", tiles from `bookingHoursTiles`.

**"The day" card**
- [ ] Times, "· {bookingBreakText}", a timeline with Standard / OT labels, and a legend.
- [ ] Slot chips via `.withSlotChoice`.
- [ ] Start and End tiles open quarter-hour wheels, or inline START / FINISH wheels.
- [ ] Banners that auto-hide after 2.8 s: "The start time cannot be later than the end time." / "The end time cannot be earlier than the start time."

**Unpaid break card**
- [ ] Toggle. Caption from `bookingBreakDeductionText`, or "Removed · full hours in total" when off.
- [ ] Amber note when off: "Operative will be paid for the full elapsed hours. This time will be included within the weekly report and invoicing."

**Overtime rate card**
- [ ] Data from `overtimeRateControl` / `savedOtMultiplierOverride`.
- [ ] Chips ×1 / Org / ×2 / ×3, with captions such as "Org · 6h"; "More rates".
- [ ] Note: "Only prices this booking's overtime. Signed timesheets keep their figures."
- [ ] "More rates" opens OvertimeRateSheet:
  - Heading "OR A CUSTOM RATE FOR THIS BOOKING".
  - "From Org settings · follows any future change".
  - "Use ×N · X hours".
  - "Signed timesheets keep their figures. Only this booking is re-priced."
  - Validation from `overtimeMultiplierValidationError` (1–3 in 0.25 steps).

**Other lines**
- [ ] PAYE note: "This user is PAYE and is not paid hourly."
- [ ] "Revised amount (this booking)", using `revisedPayrollLineTimesError`.
- [ ] Error label: "Choose an end time after the start time."

**Save and delete**
- [ ] Save button text from `saveHoursLabel` ("Save · X hours").
- [ ] Toolbar: Cancel, plus a trash button (or Save when there is no delete).
- [ ] Delete confirmation (:1009): "Delete this booking?" with "Delete booking" / "Keep booking", and the message "This removes it from the schedule, daily overview, warnings, weekly report, timesheets, and My Schedule."

**Unpaid break warning (UnpaidBreakWarningSheet, :2125)**
- [ ] Eyebrow "HEADS UP"; title "This booking runs through lunch".
- [ ] Option "Keep the break": "N mins deducted, as set", Xh.
- [ ] Option "Pay the full day": "Turns off the unpaid break for this booking".
- [ ] Link "Go back and change the hours".

**Create-time field**
- [ ] `BookingCreateOvertimeRateField`: a Picker "Overtime rate" (`overtimeMultiplierCreateFields`).

#### Job schedule grid cells (`ProjectSchedulingV2Support.swift`)
Opened from / who sees it: the project Scheduling grid.

- [ ] `SchedulingV2BookingCell`: 46pt, corner radius 10. Kind from `scheduleCellKind`, hours from `scheduleCellHours`.
  - Empty: dashed outline.
  - Standard: blue, "Xh STD".
  - Overtime: stripes, "OT".
  - Split and half day variants.
  - Annual leave: "AL", "AL AM", or "AL?" for pending leave (paler).
- [ ] A 10pt leave band across the top of the cell; today has a border.
- [ ] Day label from `scheduleDayCell` (hoursText, countText, caption).
- [ ] Colours: standard #3B6BBF, OT #1E3A7A, AL #9A5B27, half day #5B82C7.
- [ ] Legend: Standard / Std + OT / OT only / Ann. leave / Half day / "AL? = leave requested".

#### Calendar export (`ScheduleCalendarExport.swift`)
Opened from / who sees it: My Schedule "Add this week to Calendar".

- [ ] Picker titled "Add this week" with Apple Calendar / Google Calendar / Outlook (each with a subtitle), and Cancel.
- [ ] Apple: EventKit save, with `Feedback.saved(Bool)`.
- [ ] Google: `com.google.calendar://`, or the calendar.google.com render URL.
- [ ] Outlook: `ms-outlook://events/new`, or the Outlook web compose URL.
- [ ] Google and Outlook get one weekly event "Project Planner — dates".
- [ ] Event titles: "{place} – {scheduleLabel}".
- [ ] Messages:
  - "Added N event(s) to Apple Calendar."
  - "Could not add events..."
  - The access-denied text.
  - "Added N event(s) and opened X."
  - "Opened X with this week's bookings. Save the event to add it."
  - "Could not open X. Install the app, or add the account in iOS Settings > Calendar."

#### Date picker auto-close (`DatePickerAutoClose.swift`)
- [ ] `closesCalendarOnDayPick` / `onDayPicked(date){...}`: a graphical picker closes when the day changes (not when only the month changes). Used by My Schedule, Weekly report and Historic overview.

#### Warnings (`WarningsDetailView.swift` + `WarningsRevampViews.swift`)
Opened from / who sees it: the Home Warnings tile and the Weekly report sheet. Staff lists need `userStore.canViewStaffWarnings()`. The gear button needs `hasAdminAccess` and opens `OrganisationWarningsSettingsView` full screen. Book-labour buttons need `canOpenJobScheduling`.

**Nav bar**
- [ ] Custom navy bar: Done; "Warnings" with the organisation name; refresh button (spinner while refreshing); gear.

**Banners**
- [ ] Incomplete data (wifi.exclamationmark).
- [ ] Lookahead fallback.
- [ ] Offline "Last updated".
- [ ] Saved / weak-signal / updating notes.

**States**
- [ ] Phases: loading / incomplete / ready / saved.
- [ ] Loading: "Loading warnings…" or "Scanning for warnings…" plus the inputs message. Data scan waits for every input (`WarningInputsReadiness`, :1418). 🟡 Android (branch `warnings-wait-for-server`): the scan now waits for every input's server answer (or failure) before any count, on the page and Home's chip; after 10 s without the server, or offline, the cached list shows under the offline label. Offline with an empty cached list Home's chip shows "–" where iOS shows "Checking…". No inputs message, saved scan or weak-signal note yet (known issues #360, #365, P465).
- [ ] Empty: "No active warnings" plus the severity explanation, and the approved clashes section.

**Hero and filters**
- [ ] `WarningsHeroCard`:
  - "Active issues", the count, "need attention".
  - High / medium / low counts.
  - Caption: "High: operative booking clashes, unbooked labour, and bookings during annual leave (approve clashes for the weekly report) · Medium: manager/admin overlaps and {leaveCoverWarningTitle lowercased} · Low: materials and qualifications".
- [ ] `WarningsFilterChipsRow`: chips "{name} · N" for all / clashes / unbooked / annualLeave / materials / qualifications. The selected chip is brand-filled; others are card-coloured with a hairline border.
- [x] Sort Oldest / Newest, saved per user (`WarningsSortPreference`, `sortWarningsByDate`). *(Android `ui/warnings/WarningsSortPreference.kt`: same key `warningsSortDirection:{uid}`, stored only when `parseWarningsSortDirection` reads it back unchanged; wave 4 slice 2.)*
- [ ] `WarningPriorityBadge`: triangle plus label on a white 0.18 capsule.

**Clash card (`BookingClashWarningCard.swift`)**
- [ ] Header gradient by severity: high red, medium orange, low slate.
- [ ] Lede: "{Name} is booked in {N} places on {EEE d MMM}." followed by "Approve if it's intentional and it'll be noted on the weekly report."
- [ ] Person row; summary "Xh overlap · hh:mm–hh:mm · up to N at once"; mini strip with the overlap hatched.
- [ ] Booking rows: house or building icon, code, title, "time · sub · Xm clashing".
- [ ] Trash on a row, shown only when `clashEntryRemovable` (`canDeleteBooking`, :1236). *(Android: not built. iOS's `deleteBooking` sends the overtime reopen notice, so under owner Q14 it waits on P72 / known issue #55, with Q15's dismissal.)*
  - Deletes with `bookingStore.deleteBooking` or `managerScheduleStore.deleteBooking`.
  - Then dismisses the warning locally and posts `warningsNeedsHomeRefresh`. No rescan while the sheet is open.
  - Haptic: `.allWarningsClear` if the list is now empty, otherwise `.bookingDeleted` (:1291).
- [ ] "Show full timeline" / "Hide full timeline".
- [x] Green "Approve for weekly report" (`.onlineOnly`, :1302). *(Android `ClashApprovals.approve`: `clashApprovalWrites` per pair in one batch, server `resolvedAt` / `acceptedAt` (owner Q13, P62); greyed offline with the rulebook's `OFFLINE_ONLINE_ONLY_MESSAGE`; no haptics.)*
  - Offline: show `onlineOnlyMessage`.
  - Not staff: "Only admins and managers can approve clashes." plus `.actionRefused`.
  - Success: `warningResolved` haptic.
- [ ] Footer: "Open daily overview" | "Dismiss".

**Unbooked labour card (:720)**
- [ ] One card per day; red high header.
- [ ] Text "N person is/people are not booked on **DATE**."
- [ ] Person rows: initials avatar (colour hashed from the name), name, red hours badge.
- [ ] Blue "Book labour for this day" button (calendar.badge.plus). Opens Book labour full screen with `personKeys` as the focused users.
- [ ] Footer "Open daily overview" | "Dismiss". Dismiss clears every unbooked warning for that day (:1220).

**Annual leave card (:861)**
- [ ] Header uses the alert gradient for `leave_clash` / high severity, otherwise the trade gradient.
- [ ] Message, then "Not booked: ranges (X hours)". Hours text: Swift-only (`WarningsDetailView` `formatMissingHours`, `%.1f`, so 7.25 shows "7.2"); goes to Part C P24.
- [ ] Blue "Book the {workingLabel|PM}", shown only when it isn't a clash.
- [ ] Footer "Open daily overview" | "Annual leave" | "Dismiss".
  - "Annual leave" dismisses the screen, then posts `openHoliday` 0.35 s later with `showRequests` = not the viewer. It also sets `AnnualLeaveDeepLinkContext.pendingPersonUserId` (:979).

**Materials card (:1006)**
- [ ] Low header; message; "job · site".
- [ ] "Managers should confirm material lists with site teams."; Dismiss.

**Qualification card (:1053)**
- [ ] Low header; message. *(Android: listed with the rulebook's title, message and day on an amber stripe. The rulebook's `severity` ("Low") is not shown; no "Open operative" or Dismiss yet: known issue #67, slice 8.)*
- [ ] "Open operative": opens `EditUserView` as a sheet, only if `WarningOperativeAccess.destination` allows it.
- [ ] "Dismiss" only when `canDismiss`. Calls `firebaseBackend.dismissExpiredQualification`, then `Feedback.saved`, then a today-only refresh.

**Legacy card**
- [ ] Low header, message, Dismiss.

**Dismiss sheet (WarningDismissConfirmationSheet)**
- [ ] Title "Dismiss this warning?"
- [ ] Text "Are you sure … will not reappear again." and "All admins will get a notification with who dismissed it..."
- [ ] Buttons "Dismiss permanently" / "Keep warning".
- [ ] `notifyWarningRemoved` is sent only once at least one dismissal write has been accepted (`WarningDismissNoticeGate`, :1191).
- [ ] Haptic: `warningResolved(remaining)`, or `.actionRefused`.

**"Approved clashes" section (:1350, staff only)**
- [x] Caption "Noted on the weekly report. Un-approve to list a clash as a warning again."
- [ ] Row: person name, "title · medium date".
- [x] Bordered "Un-approve" button: spinner while working; disabled offline. *(Android `ClashApprovals.unapprove`: `clashDocumentsToRemove` per pair plus the cluster's own key, one batch of deletes; one at a time.)*
  - Errors: "Could not un-approve this clash. Check your connection, or ask an admin." / "Only admins and managers can un-approve clashes."
- [x] Offline label: wifi.slash with `onlineOnlyMessage`. *(Android: the rulebook's text under the button, no icon.)*

#### Weekly report launch (`WeeklyReportLaunch.swift`)
Opened from / who sees it: Home quick action. Gated by `userStore.canOpenWeeklyReport()`: not operative mode and `user.canOpenWeeklyReport` (admins and super admins only; `CanonicalBusinessEngine.canOpenWeeklyReport`, RULEBOOK §7/§11).

- [ ] A settling phase shows a spinner, "Opening weekly report…", and Close (in the body and the toolbar). *(Android: the page's loading row says "Opening weekly report…" while it asks `canOpenWeeklyReport` and loads; the header's back closes it, no Close in the body)*
- [ ] While settling it calls `setWeeklyReportVisible(true)`, cancels the in-flight warnings refresh, and runs `prepareForHeavySheet`.
- [ ] It re-checks the gate before showing the report; if the check fails, it dismisses.

#### Weekly report (`WeeklyReportView.swift`)
Opened from / who sees it: the launch shell (admins only).

**Header**
- [ ] Navy bar: "✕ Close" capsule on the left; "Weekly Report" in the centre.
- [ ] Brand header:
  - Bar-chart icon; "PROJECT" (white) and " PLANNER" (cyan); organisation name.
  - Organisation logo (56×44), or the text "WEEKLY / REPORT".
  - Orange and cyan rule.
  - Pill "d → d" (calendar.badge.clock).
- [ ] If full history is needed, loads it on appear (`noteScheduleNeedsFullHistory`).

**Range selection**
- [ ] "QUICK SELECT" card with radio rows: This Week, Last Week, Current invoicing period, Custom range.
  - Weeks run Monday to Sunday in the organisation's zone.
  - Choosing Custom reveals Start and End rows. Each expands an inline graphical picker (End limited to ≥ start) that closes on pick. Only one picker is open at a time. Changing Start pushes End forward if needed.
- [ ] "INVOICING PERIOD" card:
  - Schedule rows (date-ranges mode) or "Schedule" plus the recurring summary.
  - Green "CURRENT INVOICING PERIOD" button with the label and "Tap to use this range · configured in Settings → Invoicing."
- [x] "PAYRUN" card: a row titled `payrunSnapshotText("PAYRUN_SNAPSHOT_LABEL")` with subtitle "Where everyone's timesheet, overtime, expenses and price work stand". Pushes `PayrunSnapshotView`. (wave 5 slice 1; Android's "Payrun Snapshot" until the rulebook answers, #70)

**Generate**
- [ ] Centred explanation note (:185).
- [ ] Range capsule; "Generate Report" button (plan gradient), which shows "Generating Report…" with a spinner while busy; caption "Generates Excel (.xlsx) and PDF files ready to share."
- [ ] Message text under the button. A "Retry" button appears when the pay check failed; it reloads pay profiles and the catalogue pay overlay.
- [ ] Generate pipeline (:882). Each step stops with a message on failure:
  1. Scan this period's warnings privately (`WarningsDataCompleteness.blockingReason`).
  2. Load pay history (`PayInputsLoad.blockMessage`).
  3. Load the logo and former people.
  4. Load timesheets (`WeeklyReportTimesheetFeed`; stops on `calculationFailedMessage`).
  5. Check pay (`reportPayGate`).
  6. Build the files (`WeeklyReportExportBuilder.makeExports`). On error: "Failed to generate report: …".

**File sections, in order**
1. Warnings Summary, with columns Status / Priority / Type / Date / Description / Detail / For. Open rows use `weeklyReportWarningOpen`; empty: "No warnings in period".
2. Project Breakdown, with per-project "Project Total" rows (bold) and "All Project Work Total".
3. Sub Contractors.
4. Annual Leave (`weeklyReportLeaveRows`).
5. Manager / Admin Additional Schedule.
6. PAYE overtime (`weeklyReportPayeOvertime`).
7. Price Work.
8. Expenses.
9. Pay Summary, with columns from `weeklyReportPayColumns` and rows from `weeklyReportPayRows`.

**Success sheet**
- [ ] Medium/large detents. Check icon, "Report Generated Successfully", "Your weekly report is ready to share."
- [ ] Two panels: Excel (.xlsx, green) and PDF (.pdf, blue). Each has a "Share" ShareLink, or "File not ready" if the file is missing.
- [ ] `warningsCard` ("Warnings in Period": All Clear / High-Medium-Low chips / "View All Warnings") is defined at :433 but not rendered in the current scroll layout. Not needed for parity.

#### Deadlines (`DLScreens.swift`, `DLComponents.swift`, `DLModels.swift`)
Opened from / who sees it: project or small work → Deadlines (`ProjectDeadlinesView.swift:73`).
- `canManage` is the job's manage rights AND `OfflinePolicy.isEnabled(.saveDeadlines)`, so add and edit are off offline.
- People without manage rights only see deadlines assigned to them (`restrictToAssigneeUserId`).
- Data is stored in `settings/deadlines_{projects|smallWorks}_{ID}` plus `deadlineAssignments`, with a live listener while open. Errors show the alert "Deadlines" / OK.
- Only the main labels were checked; layout details were not read line by line.

**Main screen**
- [ ] Nav bar "Deadlines" with subtitle "name · ref". Buttons: list/timeline toggle; "+" when `canManage`.
- [ ] Tabs (`DEADLINE_TABS`, with counts from `deadlineTabCounts`): All / Overdue / This week / Behind pace / Completed.
- [ ] Search "Search deadlines, floors, trades"; filter button showing the active count (opens `DLFilterSheet`); grouping button (Date / Floor-area / Trade / Responsible).
- [ ] Sort options: Due date / Critical first / Least progress first / Trade / Responsible.
- [ ] Cards (`DLDeadlineCard`): due line from `deadlineDayText`, critical flag with a reason, "Update" pill when `canManage`. Tapping a card opens the detail sheet. *(Android: the moved chip "Moved 1 day from 27 Nov" from `deadlineMovedNote`, also under the detail's due line; branch `feature-deadline-moved-note`)*
- [ ] Empty titles:
  - All: "No deadlines yet". Message for managers: "Add the key dates for this {project/small work} — first fix, sign-offs, handovers — and they will show here in order of urgency." For others: "Deadlines assigned to you on this … will show here." Managers also get "Add a deadline".
  - Overdue: "Nothing overdue".
  - Behind pace: "Everything on pace".
  - This week: "Nothing due this week".
  - Completed: "Nothing completed yet".
  - Other tabs' message: "Nothing matches this filter right now. Switch back to All to see the full programme."
- [ ] Filtered to nothing: "No deadlines match these filters" / "Change or clear the filters to see more." / "Clear filters".
- [ ] Timeline mode: "Six week view", "Today" line; empty "Nothing to plot". Note: "Bars run start to due. The pale end of a bar is work still outstanding; the teal line is today."

**Detail sheet**
- [ ] Actions: Edit deadline / Reschedule / Mark complete.
- [ ] "PROGRESS" picker with "Save progress" and "{status}: {pace} by today."
- [ ] Fields: Location, Trade, Responsible, Reminder, each with a "Not set" / "Unassigned" / "None" fallback.
- [ ] Attached file and site audit; Knock-on effects; Scope.
- [ ] History, with the note: "Every date change is recorded with who moved it and why. This is the record you will want if the programme is ever disputed."

**Reschedule sheet**
- [ ] CURRENTLY → MOVING TO.
- [ ] "Reason — required": Materials / Preceding trade / Access / Weather / Labour / Client change / Design change / Inspection / Other.
- [ ] Note field: "Add a note (required)" when the reason is Other, else "Add detail (optional)".
- [ ] Disabled titles: "Pick a different date to continue" / "Choose a reason to continue". Enabled: "Confirm new date".
- [ ] Knock-on list "N deadline(s)…" with "· title — currently due …" and "They are not moved automatically. Review them after saving."

**Edit / New screen**
- [ ] Title "New deadline" or "Edit deadline"; button "Add deadline" or "Save changes". Disabled: "Give the deadline a title to continue".
- [ ] "What is due": title placeholder "e.g. 3rd Floor WC 1st Fix"; "Scope detail (optional)".
- [ ] "Where": floor chips Ground Floor / Roof / Risers / External / Basement / Multiple floors, or Custom "Type floor or area (comma for several)".
- [ ] "When":
  - Toggle "Has a start date" ("Needed for pace tracking and the timeline"), with "Starts".
  - People: "Select all live users" / "Clear live"; "Booked or tasked on this job"; "Add extra people" with search "Search everyone else"; Trade.
  - Empty: "No people available to assign yet."
- [ ] "Attach": File; Site audit ("None — tap to attach one").
- [ ] "Priority and reminders": toggle "On the critical path" ("Slipping this pushes the whole programme"); "Remind me".

**Attach site audit**
- [ ] "Attach site audit" ("One per deadline").
- [ ] Rows: "author · N items · date".
- [ ] Empty: "No site audits yet" / "Create a site audit on this job first, then attach it here."
- [ ] Buttons: "Remove site audit" / "Use this site audit" / "Done".

#### Shared booking components (`PPBookingComponents.swift`)
These are the building blocks every screen above uses.

- [ ] `PPBookingColor`:
  - standard = brand; overtime = trade.top; overtimeDeep = trade.bottom; leave = #9A5B27.
  - halfDayLight = brand at 0.35 opacity.
  - selected = #0E1A2E light / #3A5FA8 dark.
  - field = `PPColor.well`; headerTint = glow; cardBorder = separator at 0.5.
  - primaryGradient = plan family gradient.
- [ ] `PPChipTone` ink / background:
  - blue: brand / brand 0.12.
  - amber: #8A5300 / #FFC56B ink on trade.top 0.18.
  - green: #0A7A5E / #5FD8B4 ink on sites.top 0.16.
  - red: danger / danger 0.12.
  - neutral: secondary / well.
  - onNavy: white / onNavyFill.
- [ ] `PPDiagonalStripes` / `PPOvertimeFill`: the overtime stripe pattern.
- [ ] Other components: `PPDayTimelineBar`, `PPTimelineAxis`, `PPTimelineLegend`, `PPTimeTileLabel`, `PPChipRow`, `PPSegmentedPills`, `PPJobHeaderBlock`, `PPStepTracker`, `PPGlanceHeadline`, `PPStatRow`, `PPSheetSectionTitle`, `PPOnNavyEyebrow`, `PPInitialsAvatar`, `PPBookingActionCardLabel`.
- [ ] `PPBottomActionBar`:
  - Shows `disabledTitle` when disabled, and a spinner when `isBusy`.
  - Headline font with a monospaced-digit trailing value.
  - Minimum height 52; horizontal padding 18, vertical 12.
  - Sits on `.regularMaterial` with screen-gutter side padding, 10 pt top and 8 pt bottom.
  - Chip row above the button.

## D3. Works lists, job detail, tasks, clients, subcontractors, compliance

All files are in `/Users/farnienel/Developer/project-planner-ios/Project Planner/Views/`. Line numbers are given only where they were checked.

---

#### Shared tokens (`ProjectSmallWorksRevampTokens.swift`)
Not a screen. Every Works screen uses these.
- [ ] `ProjectWorksRevampColors`, light / dark:

  | Token | Light | Dark |
  |---|---|---|
  | canvas | #F7F8FA | #12141A |
  | surface | white | #1C1F28 |
  | ink | #0B1020 | #F3F5F8 |
  | muted | #6B7280 | #9EA7B5 |
  | border | #EEF0F3 | #2E3240 |
  | searchBorder | #E5E7EB | #383D4C |
  | blue | #185FA5 | #61A7E8 |
  | blueLight | #378ADD | #7AB8F0 |
  | activeGreen | #0F6E56 | #4AD3A7 |
  | upcomingAmber | #854F0B | #F4C460 |
  | blueFill | #185FA5 | #2968B0 |

  Single values:

  | Token | Value |
  |---|---|
  | jobTypePill | bg #EEEDFE, ink #3C3489 |
  | requiredPill | fg #A32D2D, bg #FCEBEB |
  | placeholderInk | #C5C9D2 |
  | pinRose | bg #FBEAF0, fg #993556 |
  | endDate | bg #FAECE7, fg #993C1D |
  | leavePurple | #7C3AED |
  | clashOrange | #D97706 |

  Also: greenTint, amberTint, grayTint, wellFill, disabledFill.
- [ ] `WorksListStatusCounts.from(...)`: when the rulebook gives no "all" count, use the list length. Also `tab(for:)`, `jobs`, `matches`.
- [ ] `WorksListProgress.fraction` / `percentDisplay`: progress comes from the timeline (start to end against today), not from tasks.
- [ ] `WorksListSearchRow`: corner radius 12, 0.5 searchBorder stroke.
- [ ] `WorksRevampFilterChip`:
  - Text is subheadline semibold, padding 15 horizontal / 9 vertical.
  - Selected: accent fill, white text.
  - Not selected: surface fill with a searchBorder stroke.
- [ ] Also defined here: `WorksListStatsRow`, `PlannerUIInitials` (initials helper), and the `appChromeCardContainer` modifier.

---

#### Projects list (`ProjectsView.swift`)
Opened from: tab 1 (NavigationStack). Everyone with access to works sees it. Which jobs are listed comes from §21:
- `CanonicalBusinessEngine.worksListMembership`, `visibleJobs`, `worksTabCounts`, `worksInTab`, `worksTab`, `jobWorkStatus`.
- Cached by `WorksListScreenCache`.

Operatives also get the jobs whose deadlines are assigned to them, via `loadDeadlineAssignedProjectIds`.

- [ ] **Toolbar**
  - Leading: chevron.left in a 36pt on-navy circle. It posts `goBackToPreviousTab`.
  - Trailing: "+" only if `userStore.canManageWorkCatalogue(.projects)`. It opens the CreateProjectView sheet.
- [ ] **Navy header**
  - `PPNavyPageTitle` with the `WorksDashboardListStyle.projects` title and subtitle.
  - `WorksDashboardStatsRow`: the stat tiles can be tapped and set the status filter.
  - [x] `WorksDashboardSearchRow` plus a filter Menu: "My · n", "All · n", "Active · n", "Upcoming · n", "Completed · n". (Android: wave 2, counts from `worksTabCounts`.)
- [ ] **Chip row**
  - The My chip, shown when `hasMyWorksList`; label from `myWorksTabLabel(kind)`. When the My list is showing, a 36pt circular gear button opens MyWorksPickerSheet. *(Android: the gear, wave 3 slice 1)*
  - Then All / Active / Upcoming / Completed.
- [ ] **Default tab**
  - Active.
  - The My list is the default when `defaultWorksListTab` / `myListIsDefault` says so.
  - Re-selecting the tab clears navigation and resets to Active (or My).
- [ ] **Search**: case-insensitive on jobNumber, siteName, siteAddress and client name.
- [ ] **States**, checked in this order:
  1. `WorksProfileLoadingState` when `displayJobAccessViewer` is nil.
  2. Operative still waiting for assignments: "Finding jobs assigned to you...".
  3. My list loading: "Loading your list…".
  4. My list empty: star icon tile, `myWorksEmptyTitle`, and a `myWorksEmptyActionLabel` button that opens the picker. *(Android: the title and the button, wave 3 slice 1 follow-ups; no star tile)*
  5. Search with no match: "No projects match your search."
  6. Empty view:
     - "No projects in this filter" with a "Show all projects" button.
     - "Jobs couldn't be matched to you".
     - "Couldn't load projects" (wifi.exclamationmark) with a Retry button.
     - "No projects found" with `emptyCreatePrompt`, or "Nothing here right now."
  7. Blocking "Loading projects..." spinner. It gives up after 8 s and shows the content or empty state (lines 296-306).
- [ ] Pull-to-refresh calls `projectStore.loadData()`. *(Android: pull to refresh built on Projects and Small works; the live jobs listener is kept and a pull sends what is waiting, known issue #90)*
- [ ] A save note under the chips: `myWorks.saveError` in red, otherwise the `pendingSyncMessage` text.
- [ ] **Cards**
  - `WorksDashboardCard`, vertical spacing 13.
  - `showsClientAndManager` is false for operatives.
  - Tapping pushes ProjectDetailView through a UUID navigation token.
- [ ] Deep link: `WorkCatalogueDeepLink.take` opens a job's detail.
- [ ] **`ProjectDetailRowView`** (also used inside ClientDetails)
  - Operatives get a compact card.
  - The full card has:
    - jobNumber, 16pt medium.
    - Job-type pill, 9pt (jobTypePill colours).
    - Status pill: a dot, or a checkmark when completed. Tints: green Active, amber Upcoming, gray Completed.
    - Rows for client, address and manager.
    - Date range formatted "d MMM yyyy – d MMM yyyy".
    - 5pt progress bar with a gradient fill; gray when completed.
- [ ] `AddProjectView` is a legacy Form and is not used on the main path.

#### Small works list (`SmallWorksView.swift`)
Same as Projects, with these differences:
- [ ] Tab 2. Title "Small works"; accent `WorksDashboardListStyle.smallWorks`.
- [ ] Empty icon is hammer.fill (trade family). The reset button reads "Show all small works".
- [ ] Pushes `Project` with `NavigationLink(value:)`, not a UUID token.
- [ ] No 8 s loader cap.
- [ ] Deep link uses `WorkCatalogueDeepLink.peek` then `take`, and checks again whenever the projects count changes.
- [ ] Has an EditProjectView sheet that is never used; do not port it.

#### Profile loading gate (`WorksProfileLoadingState.swift`)
- [ ] Spinner with "Loading your profile...". Calls `userStore.loadCurrentUser` again once.
- [ ] After 10 s it shows the load error, or "Your profile hasn't loaded yet, so your jobs can't be listed.", plus a "Try again" button.

#### My works picker (`MyWorksPickerSheet.swift`)
Opened from the gear or the empty-list button on Projects or Small works. *(Android: the gear only; the empty-list button is not built)* Shown only when `hasMyWorksList`. Saves to `organizations/{orgId}/worksListPicks/{uid}`.
- [x] Title `myWorksTabLabel(kind)`. Uses a List. *(Android: a bottom sheet)*
- [x] Intro text: "Tick the {noun} you want on your list. Your list is the same on the web and on iPhone."
- [x] A "Loading your list…" row until the server answers.
- [x] Prefill note when the server can't be reached: "Couldn't reach the server. Your list starts from the jobs you manage; saving replaces a list saved on another device."
- [x] Errors in red. *(Android: a refused save shows on the list, as the sheet has closed)*
- [x] Chips All / Active / Upcoming / Completed with counts. Counts come from `worksTabCounts`; the rows come from a `worksInTab` snapshot taken when the sheet opens.
- [x] **Rows** (from `myWorksPickerRows`)
  - checkmark.circle.fill or circle, in the accent colour.
  - siteName in semibold (jobNumber if there is no name), with jobNumber as a caption below.
  - Tapping calls `myWorksPicksAfterToggle`.
- [x] Empty: "No {noun} found."
- [x] `.searchable` with the prompt "Search {noun}…".
- [x] Cancel is always enabled.
- [ ] Save: *(Android: disabled until ready; offline it is queued (rulebook 1.124.0, P59) and the list shows "Pending sync"; writes and closes at once; no haptics)*
  - Disabled until the list is ready.
  - Writes the whole list and closes the sheet straight away.
  - Haptic for saved / pendingSync / refused.
- [x] Toggles made before the server answers are applied again on top of the answer (`MyWorksPickerGate.ids`).

---

#### Project / Small work detail root (`ProjectDetailView.swift`)
Opened from: a Projects or Small works card, ClientDetails, or a deep link. The tiles are gated per user (lines 593-613).
- [ ] Title "Project" or "Small work". Swipe-back stays enabled.
- [ ] Toolbar:
  - Back chevron dismisses.
  - Ellipsis opens the EditProjectView sheet, only if `userStore.canEditJob(project)`.
- [ ] **Navy hero**
  - Eyebrow: client. Title: jobNumber. Subtitle: siteName.
  - Status pill with a dot.
  - Job-type pill, except on small works.
  - [x] On-navy progress bar (`worksCardProgress`).
  - [x] Three stats:
    - "% Complete" (`worksCardProgress`).
    - "Day left" / "Days left". Shows "—" with the label Completed, Inactive or Ended when there is no count. (Android: `worksCardDeadline`'s days, else "—" with its label; the rulebook says "Completed" after the end where iOS says "Ended", known issue #45.)
    - Open tasks.
- [ ] "Manage" header, then `PPQuickActionGrid` of `PPManageTileLabel` tiles, each with an optional badge.
- [ ] **Tiles in operative mode**: Tasks; Materials (if `canViewMaterials`); H&S; Deadlines; Site Audit (if `canViewSiteAudit`).
- [ ] **Tiles for everyone else**:
  - Scheduling, if `canOpenJobScheduling`.
  - View, if `canManageWorkCatalogue`.
  - My Tasks, Materials, H&S, Deadlines, Site Audit.
  - Variations, if `WorkAccess.canAccessVariations`.
  - Active users, for admin / superadmin or a manager assigned to the job.
- [ ] **Tile icons**:

  | Tile | Icon |
  |---|---|
  | Scheduling | calendar |
  | View | eye |
  | Tasks | checklist |
  | Materials | shippingbox |
  | H&S | cross.case.fill |
  | Deadlines | calendar.badge.clock |
  | Site Audit | clipboard.fill |
  | Variations | plus.rectangle.on.folder |
  | Active users | person.3.fill |

- [ ] **Badges**, all from `CanonicalBusinessEngine.jobTileBadges` (lines 499-520):
  - Scheduling: tentative bookings count, in the danger colour.
  - Tasks: open tasks.
  - Variations: `countOpenVariations`, only when above 0.
  - Active users: count.
- [ ] **Where each tile goes**:

  | Tile | Destination |
  |---|---|
  | View | ProjectVisibilitySettingsView |
  | Site Audit | SiteAuditProjectHubView |
  | Variations | VariationsListView |
  | Materials | MaterialsView |
  | H&S | ProjectHealthSafetyView |
  | Deadlines | ProjectDeadlinesView |
  | Active users | ProjectActiveOperativesView |
  | Scheduling | Scheduling page, or the lock view below |
  | Tasks | Tasks page |

  The Scheduling lock view is a ContentUnavailableView: "You can't open scheduling" / "Scheduling is for admins and managers. Your own bookings are on My Schedule."
- [ ] **"Details" grouped card**
  - Client.
  - Manager: every assigned manager, joined.
  - Timeline: "dd MMM yy – dd MMM yy".
  - Description, or "No description added" in grey.
  - Location row in the brand colour with a chevron; pushes the Location page.
- [ ] Deep-link focus (lines 862-883): a day key opens that week in Scheduling. Section healthSafety / variations / materials opens that tile.

#### Scheduling page (`ProjectDetailView.swift`)
Gate: `canOpenJobScheduling`. Writes are gated by `ScheduleGridTapGate.canWriteBooking`.
- [ ] **Navy header**
  - "CLIENT · TOWN POSTCODE" in uppercase.
  - Category pill: "SMALL WORKS" or the job type.
  - jobNumber in largeTitle, rounded, bold; siteName below.
- [ ] **Week picker card**
  - Prev / next buttons, 36pt circles.
  - "Week of" over "d MMM yyyy", in the organisation time zone.
  - White fill at 0.07 opacity, radius 18.
- [ ] **Stat row**: "Operatives & managers" and "Subcontractors", each counting unique people this week.
- [ ] **Two action cards**
  - "Book people": subtitle "Operatives & managers", person.2.fill. Opens the ScheduleOperativeView sheet.
  - "Book a sub": building.2.fill. Opens the ScheduleSubcontractorView sheet.
  - Both show at 0.4 opacity and are disabled unless the gate returns `.openScheduler`.
- [ ] **Week grid card** (`ppBookingCard`, padding 12)
  - Header of 7 columns, Mon–Sun: day name, day number, headcount capsule. Today is in the selected colour; weekends are dimmed.
  - "OPERATIVES & MANAGERS" label with "n people".
  - "Loading people…" while the roster loads.
  - Empty: dashed row "No operatives or managers booked this week".
  - **Person row**:
    - 26pt initials circle in the role colour.
    - Name.
    - Role badge, or an orange "unresolved" chip (`unresolvedBookingPersonChip`).
    - Seven `SchedulingV2BookingCell`s, each with kind, leave band and dayLabel, from `scheduleDayCell` / `jobScheduleLeaveMarks`.
  - Subcontractor section only when somebody is booked (`ScheduleWeekGrid.showsSubcontractorSection`, `subcontractorScheduleCell`).
  - `SchedulingV2Legend` at the bottom.
- [x] Bank holidays load per week (`resolvedBankHolidayRegion`). Leave marks stay hidden until they have loaded (`ScheduleLeaveMarksGate`). (Android: the grid waits for them; if they can't be loaded the marks are drawn without them and nothing is said of it, as on the iPhone.)
- [ ] **Cell tap** (lines 1654-1705)
  - More than one booking on the day opens a chooser sheet:
    - Detents medium and large. Title: name plus the full date.
    - Each row shows a label and a place: "Labour · job", "Manager schedule · job" or "Sub contractor · job".
    - Footer: "Pick the booking to open."
  - A labour booking opens `OperativeCustomHoursSheet`:
    - Title "Edit booking"; subtitle "EEE d MMM · job".
    - Inline time wheels, overtime override options, and `.withSlotChoice` (Full day / Custom).
    - Delete only if `canDeleteBooking`.
    - When offline, controls are disabled and the reason is shown.
  - A manager booking opens the same sheet without the overtime override.
  - A sub booking opens `SubcontractorBookingEditSheet`. Delete works online only.
  - An empty day opens `ScheduleQuickAddSheet`:
    - Clash rows in orange: "Already booked · …" with a Replace button (`bookingReplaceOffer` / `bookingReplaceCandidates`).
    - Leave conflict rows.
    - Commits through `bookingStore.bookOperative` / `addBookingReplacing` or `managerScheduleStore.saveBooking` / `saveBookingReplacing`, then notifies the people booked.
- [ ] **Saving an edit**
  - Runs after the sheet has closed.
  - If the times changed, a leave check runs first (`updateBookingReportingProblem`).
  - The result alert waits until no sheet is showing.
  - A refused delete shows the alert "Booking not deleted" with the reason.
- [ ] Do not port the dead code: `schedulingListWeekOverview`, `schedulingCompactWeekGrid`, `settingsContent`, `toggleWeekViewMode`, `showingMapOptions`.

#### Site Location page (`ProjectDetailView.swift` 2544-2637)
- [ ] "Site Location" header with a paperplane icon. An "Active users" capsule link when the user is allowed.
- [x] Address text (UK postcodes "SW1X 9HR", `tidyUkPostcodesInText`), or "lat, lng" to 5 decimals when only a pin exists.
- [x] Apple Maps button (filled): Android's "Maps" opens the rulebook's `openMapsForProject` link with whichever app the phone uses (P49; iOS's Apple Maps link is iOS-only, `appleMapsUrlForProject`).
- [x] Google Maps button (gray6): the same link in the Google Maps app if installed, else the browser.
- [x] The buttons are hidden when `openMapsForProject` has no link (nothing stored, or an address such as "TBC" that `isMappableSiteAddress` refuses). iOS still shows them for any address or pin (Swift, not yet on the rulebook).
- [ ] Map: not interactive, height 200, one Marker (known issue #171: needs a maps SDK and an API key from the owner).
  - Uses the stored pin when `usesMapPinForLocation`.
  - Otherwise geocodes the address with MKLocalSearch.
- [ ] Fallback text: "Site Location not available".

#### Tasks page inside a job (`ProjectDetailView.swift` 3075-3251)
- [ ] Blue "+" circle (36pt) opens AddProjectTaskView.
- [ ] Three stat chips: Active (amber), Overdue (red), Completed (green). Overdue uses `isTaskOverdue`.
- [ ] Search field "Search tasks…" matches title and details.
- [ ] `TaskFilterSortBar` with prefix "projectDetail". Filters are remembered under scope "location", with no project or small-works filters (`TaskViewingRulebook`).
- [ ] Scope pills: "Assigned to me", "Active · n", "Overdue[ · n]", "Completed[ · n]". Default Active. Counts from `TaskRulebook.tabCounts` / `tabs`.
- [ ] Failed state with Retry; loading spinner.
- [ ] **Empty card**
  - Clipboard icon in a 56pt square with a blueTint fill.
  - A title for each scope.
  - On Active, a "Create a task" capsule button.
- [ ] **`ProjectTaskRow`**
  - Title in headline.
  - Priority capsule: low gray, normal blue, high orange, urgent red.
  - Pencil edit button only if `TaskRulebook.access.canEdit`.
  - Status badge: todo orange, inProgress blue, completed green.
  - Details text.
  - Operative names (person.fill) and manager names (person.text.rectangle), from `TaskPeopleRulebook.assigneeNames`.
  - Due label from `dueText`, red when overdue.
  - Divider, then "Created by X".
  - Tapping the row opens the CompletedTaskDetailView sheet. The pencil opens EditProjectTaskView.

#### View: hide job from operatives (`ProjectVisibilitySettingsView`, in `ProjectDetailView.swift`)
Gate: `canManageWorkCatalogue`.
- [ ] Title "Hide this job from these operatives", with explanatory text.
- [ ] Filter menu All / Active / Inactive / Pending, using `GhostRulebook.segment`. Default Active.
- [ ] A Search toggle button that shows a text field.
- [ ] List of operative-mode users, sorted by name. A blue checkmark.circle.fill means the user can see the job.
- [ ] Toggling changes `hiddenOperativeUserIds` and saves with `projectStore.updateProject(editedFrom:)`.

#### New task sheet (`AddProjectTaskView`, in `ProjectDetailView.swift`)
- [ ] Hero: "Create a new task" / "Assign to a manager or operative".
- [ ] **TASK** (required): title and description fields, plus a tip.
- [ ] **CHECKLIST** (optional): rows with a local tick, a text field, a drag handle and a minus to remove. "Add checklist item" button.
- [ ] **ASSIGN TO** (required)
  - Pills Myself / Manager / Operatives; Myself is on by default.
  - A picker row opens `TaskPeoplePickerSheet`:
    - Selected people as chips.
    - Search "Search name, email, or trade…".
    - Trade menu.
    - Sections Managers / Operatives / "Already assigned".
    - Done.
  - Uses `TaskPeopleRulebook.pickerPeople`, `toggle` and `isSelected`.
- [ ] **PRIORITY**: 2x2 grid Low / Normal / High / Urgent.
- [ ] **DUE DATE** (required): date picker with a flag icon.
- [ ] **ATTACHMENTS**
  - Dashed buttons: Photo, Camera (disabled when the device has no camera), File.
  - Helper text "Files up to 10MB…".
  - Image previews 100x100 with a remove button; a file card with Remove.
  - Limits: `TaskRulebook.photosAllowed`, `attachmentRefusal`, `StorageUploadPolicy.refusal`.
- [ ] **Bottom bar**: "Create task".
  - When disabled it shows "Add a title and assignee to continue".
  - While saving it reads "Saving…".
- [ ] **Uploads**
  - Images go 3 at a time through `uploadTaskImage`. A retry keeps the photos that already uploaded.
  - The file goes through `uploadTaskFile`; HEIC files are renamed to .jpg.
  - Then `taskStore.addTask`, then `notifyTaskCreated`.
  - Failures show an "Error" alert.

#### Edit task (`EditProjectTaskView`, in `ProjectDetailView.swift`)
- [ ] Form titled "Edit Task".
- [ ] Fields: title, description, Priority (segmented).
- [ ] Checklist items, each with an optional note; a green "Add checklist item" button.
- [ ] **Assignments**
  - Trade filter picker.
  - Managers and Operatives rows open `TaskPersonMultiSelectView` (List with checkmarks, an "Already assigned" section, Done).
  - Assigned people listed with remove buttons.
- [ ] Due date.
- [ ] Status: segmented To do / In progress. A completed task shows a read-only LabeledContent instead, with a footer hint. Logic from `TaskRulebook.editStatus` and `checklistAfterEdit`.
- [ ] Save error shown inline. Saves with `updateTaskReportingError`.
- [ ] "Delete task" for admins only. It asks first in an alert using the `TaskRulebook.copy` texts, then calls `deleteTaskReportingError`.

#### Complete task (`TaskCompletionPopupView`, in `ProjectDetailView.swift`)
- [ ] Green gradient hero with the task title and job line.
- [ ] **CHECKLIST**
  - REQUIRED pill when there is more than one item.
  - "x of y" and a progress bar.
  - Tick rows: green fill and strikethrough when done.
  - Helper text.
- [ ] **PROOF OF WORK**: Take photo / From library / Add file. 78pt thumbnails with an x to remove.
- [ ] **NOTES**: placeholder "Anything the manager should know…".
- [ ] **Bottom buttons**
  - "Save progress": enabled only when something changed; keeps the current status.
  - "Complete task": needs `TaskRulebook.completeStep.completeEnabled`.
  - A hint line below.
- [ ] Photos get a timestamp watermark "dd MMM yyyy HH:mm:ss" in the bottom-left, on a black 0.2-opacity rounded background.
- [ ] Alerts: "Photo not added", "Cannot complete task".

#### Task detail (`CompletedTaskDetailView`, in `ProjectDetailView.swift`)
Opened from task rows here and from the Tasks hub.
- [ ] Sheet titled "Task". Circular back button.
- [ ] Ellipsis menu:
  - Edit, when `canEdit` and the job still exists.
  - Delete, admins only.
- [ ] Hero: title, status capsule (`statusLabel`), details, priority pill (`priorityLabel`), job capsule.
- [ ] **DETAILS card**
  - "Created by · d MMM".
  - Due: the label plus a secondary line.
  - Assigned to: "You + n others", up to 4 avatars, "?" for users who were removed (`assigneeEntries`).
- [ ] Amber note to editors when an assignee has been removed.
- [ ] **CHECKLIST**: header "x of y done", read-only card. Tapping it opens the complete flow when `canAct`.
- [ ] **ATTACHMENTS · n files**
  - Each row opens `TaskAttachmentViewerSheet`.
  - Long-press shows a context menu to report the file.
- [ ] **COMPLETION**: completed by, completed at, notes, image grid, files.
- [ ] **ACTIVITY**: "created", plus "Task updated" when updatedAt is more than 60 s after createdAt.
- [ ] Bottom primary button: Start / Complete / Reopen, from `TaskRulebook.actions`, `actionStatus`, `actionLabel` and `applyingStatus`. Completing a task calls `notifyTaskCompleted`.

---

#### Create project (`CreateProjectView.swift`)
Opened from the "+" on Projects (gate `canManageWorkCatalogue(.projects)`).
- [ ] Sheet titled "New project". Navy bar with a white Cancel.
- [ ] Hero: "Create a new project" / "Fill in the essentials, add the rest later".
- [ ] Required-fields progress bar: "n of 7".
- [ ] **BASICS**: Project reference (placeholder "e.g. C646"), Site name ("e.g. Lancelot Place").
- [ ] **ADDRESS**
  - Badge: REQUIRED (requiredPill), or "MAP PIN SET" in green.
  - Fields: line 1, line 2 (optional), Town/City, Postcode.
  - Postcode is uppercase, uses `UKPostcodeText.inputValue`, and has no autocorrect.
  - With a pin set, the fields collapse into an "Address fields hidden" row and the asterisks turn into green checks.
- [ ] **"Set pin on map"** row (pinRose) opens MapPinPickerView. It centres on, in order of preference:
  1. The organisation's default lat/lng.
  2. The geocoded office address.
  3. London.
- [ ] **TIMELINE**
  - Start and end, shown as "EEE d MMM yyyy"; end uses the endDate tint.
  - Banner "Duration: n days".
  - End defaults to start + 30 days.
- [ ] **CLASSIFICATION**
  - Client menu, including "Create client…" (opens CreateClientView).
  - Job type menu from `projectStore.jobTypes`, with "Manage job types…" (opens JobTypesManagementView). When there are no job types, a "Manage…" button instead.
- [ ] **TEAM**: `ProjectAssignedManagersEditor`. **DESCRIPTION**: TextEditor.
- [ ] **Bottom button** "Create project" (folder.badge.plus)
  - Enabled: blueFill. Disabled: placeholderInk, with the hint "Fill the 7 required fields to continue".
  - While saving: a "Saving…" overlay.
- [ ] Validation messages:
  - "Please select a client".
  - `CanonicalBusinessEngine.jobManagerRequiredError`.
  - "End date must be on or after start date."
- [ ] Save:
  - `projectStore.addProject`.
  - Job type mapping: smallWorks becomes catA; anything else goes in `customJobType`.
  - managerName = the first manager. Managers go through `resolveManagersForSave`.

#### Create small works (`CreateSmallWorksView.swift`)
Same layout as Create project, with these differences:
- [ ] Accent is rust (0.6, 0.235, 0.114) on a soft background (1.0, 0.94, 0.88). Hammer icon (trade family).
- [ ] Title "New small works"; hero "Create a new small works job"; reference placeholder "e.g. SW-1024".
- [ ] End defaults to start + 7 days. The first client is selected automatically when the sheet opens.
- [ ] jobType `.smallWorks`. Button "Create small works". Saves with `projectStore.addSmallWorks`.
- [ ] Date error text: "End date must be after start date."

#### Edit project / small work (`EditProjectView.swift`)
Opened from the detail ellipsis. Gate: `canEditJob`.
- [ ] Title "Edit project" or "Edit small work".
- [ ] Cancel capsule and Save capsule. Save is in the brand colour only when `canSaveEdits`: the form is valid and differs from the snapshot taken on open.
- [ ] Hero: 64pt icon tile, jobNumber, type pill, "Update details, dates and team".
- [ ] **PROJECT**: reference and name.
- [ ] **LOCATION**
  - Segmented control Address / Map pin. The two are exclusive, and the address is kept as a backup.
  - Pin card: "Pinned at %.5f, %.5f" or "No pin set yet", a "Set pin on map" button, and "Set address" (opens a quick address Form sheet).
- [ ] **TIMELINE**: two date pickers and "Project duration: m months, d days".
- [ ] **CLASSIFICATION**: client and job type menus.
- [ ] **TEAM**
  - The editor, if `canChangeJobManagers(kind:)`.
  - Otherwise read-only text: "Only an admin, or a manager with the … permission, can change a job's managers." plus notes about former managers.
- [ ] Description TextEditor.
- [ ] Save:
  - Builds `editedJob`, keeping sourceCollection, storedManagerIds and managerName.
  - Calls `projectStore.updateProject(_, editedFrom:)`.
  - On failure shows `projectStore.errorMessage`.

#### Assigned managers editor (`ProjectAssignedManagersEditor.swift`)
- [ ] "Managers" header with a "+ Add" button.
- [ ] **Rows**
  - 34pt initials circle with a gradient: purple, or amber for a former manager.
  - Name, or "Assigned manager".
  - Email.
  - Amber note for a former manager.
  - Red minus to remove.
- [ ] Empty: "No managers assigned".
- [ ] **`ProjectManagersMultiPickSheet`**
  - Title "Managers (n)". Cancel / Done.
  - Searchable, prompt "Search managers and admins".
  - Circle ticks.
  - When nobody is left to add: "All managers added", or `jobManagerNoCandidatesMessage`.
  - "Create manager…" row.

#### Active users (`ProjectActiveOperativesView.swift`)
Gate: admin / superadmin, or a manager assigned to the job.
- [ ] Navy header: eyebrow jobNumber, title siteName, "n users previously booked on this job".
- [ ] **Rows**
  - 44pt initials circle. Colour family: operative = plan, staff = people, sub = trade.
  - Name.
  - Subtitle: "Operative", "Manager / staff", "Staff", or the sub's type.
  - "n days · Xh" and the date range.
  - Chevron.
- [ ] Empty: "No booking history".
- [ ] **Detail page**
  - Total hours, Days booked, Job.
  - "Day by day" rows: full date, schedule label, and the hours label in the brand colour.
  - Hours follow `payrollPolicyInEffect`; overtime text from `overtimeTotalText`.

#### Deadlines (`ProjectDeadlinesView.swift`)
Opened from the Deadlines tile.
- [ ] Wraps `DLDeadlinesScreen` with the nav bar hidden.
- [ ] While loading: `HSNavBar` header with placeholder stats (Deadlines / Met / Overdue, "0 of 0 deadlines met").
- [ ] `canManage` means not an operative and online (`OfflinePolicy.saveDeadlines`). Operatives see only the deadlines assigned to them.
- [ ] Trade options: "General" plus the StaffTradeType values.
- [ ] **Loading**
  - `firebaseBackend.loadDeadlinesState`, falling back to `OfflineDeadlineLocalStore`.
  - A live listener on the `settings` docs: `deadlines_<kind>_<ID>` and `deadlineAssignments` (`deadlinesDocumentId`).
- [ ] **Saving**
  - `saveDeadlineChanges` compares the base with the new state. On conflict: "Not saved — changed or deleted on another device: …".
  - Saves run one at a time.
  - Files upload through `uploadHealthSafetyFile` (category "deadlines").
  - A history entry is added, new assignees are notified, and local and inbox notifications are synced.
- [ ] Alert title: "Deadlines".

---

#### Tasks hub (`TasksDetailView.swift`)
Opened from the Home / Tasks entry point. Permissions from `TaskRulebook.access`; the tasks shown from `TaskAssignmentRulebook.assignedTasks`.
- [ ] Done button.
- [ ] **Navy header**
  - Stats: Active, Overdue (highlighted), Completed.
  - Search field on the navy.
  - Scope pills: "My tasks" / "Everyone". Everyone appears only if `seesEveryone`. The choice is saved in UserDefaults under "pp.tasks.scope".
  - Tab pills with counts.
- [ ] **Annual leave approvals** (`HolidayApprovalTaskCard`)
  - Buttons Approve / Decline, or "Approve Cancellation" / "Keep Booking" for a cancellation request.
  - Online only.
  - Uses `AnnualLeaveApproval` and holidayStore approve / reject / delete / refuseCancellation, then sends notifications.
- [ ] Qualification reminders for operatives, from `qualificationExpiryRows`.
- [ ] Filter bar with scope "main" (Project and Small works filters are included). Failed, loading and empty states.
- [ ] **`MyTasksRedesignTaskCard`**
  - 4pt strip down the left edge: red overdue, amber in progress, green done, gray todo.
  - Title and status capsule.
  - Project line with a hammer (small works) or folder icon.
  - Due label coloured by tone.
  - Checklist "x of y items" or "No checklist".
  - Start / Complete / Reopen action button.
  - Progress bar.
  - Up to 3 assignee avatars.
  - Priority pill.
  - Tapping the card opens CompletedTaskDetailView.
- [ ] Search also matches job number and site name.

#### Task filters (`TaskFilterViews.swift`)
- [ ] **`TaskFilterSheet`** titled "Filters"
  - Groups: Project and Small works (main scope only), Assigned by, Assigned to, Priority, Due.
  - Options read "label (count)", plus a "Selected (0)" entry.
  - "Clear all" and Done.
  - Data from `TaskViewingRulebook.filterOptions`, `dueFilterChoices` and `TaskAssigneeFilterChoices`.
- [ ] **`TaskFilterChips`**: blueLight capsules with an x, plus "Clear all".
- [ ] **`TaskFilterSortBar`**
  - "Filters (n)" button, n from `activeFilterCount`.
  - Sort menu (`sortChoices`) with a checkmark on the current choice.
  - Chips show only once the data is ready.
  - Filters are cleaned with `pruned` and stored with `remember*` / `remembered*`.

#### Attachment viewer (`TaskAttachmentViewer.swift`)
- [x] Accepts only https URLs that pass `safeExternalURL`. *(Android `StoredFileFetcher` in `FetchMode.Attachment`: `safeExternalUrl` only, never Storage)*
- [x] Downloads to a temporary file and shows it in QuickLook. "Opening…" while downloading. *(Android: PDFs and images in the app's own viewer, Share in the top bar; no QuickLook for other kinds, known issue #64)*
- [x] Any non-2xx response counts as a failure: "This file can't be opened. Check your connection and try again." with "Try again" and Close.
- [x] The file extension comes from the URL path or the MIME type. The temporary file is deleted on close. *(Android: what is shown comes from the file itself, not its extension: a PDF by its name ending `.pdf` or its first bytes `%PDF`, otherwise an image the phone can decode. The temporary copy is renamed with `.pdf` or the name's image extension (else `.jpg`) only so a shared copy opens elsewhere, and Share's type comes from the rulebook's `detectUploadContentType`. The copy is deleted on close unless it was shared (then within an hour). The task page's attachment rows open it; completion photos and files are not shown on Android yet)*

---

#### Site map (`OrgSitesMapView.swift`)
- [ ] Title "Site Map". Done resets the region and closes. Spinner while loading.
- [ ] **Controls bar**
  - Legend: Project in blue, Small works in red.
  - "Show completed jobs" toggle, off by default.
  - "… See which" link for jobs that could not be placed.
- [ ] **Map**
  - MKMapView with an OpenStreetMap tile overlay drawn above labels.
  - Marker glyph "•", tinted by kind.
  - Selecting a pin zooms to a 0.02 span.
- [ ] **Info card**
  - Title and kind capsule.
  - Rows Job Number / Job Name / Client / Manager; "N/A" when empty.
  - Four tiles: On site, Hours, Overtime, On leave.
  - "On annual leave: …".
  - Day label "EEE d MMM yyyy" with Previous / Next buttons.
  - Schedule rows "slot - name", or "No bookings for this day."
- [ ] With no pin selected, the footer reads "Tap a pin to view job info".
- [ ] **Data**
  - Pins from `siteMapPins`. Visibility uses `jobWorkStatus` / `worksTab` and `SiteMapPlacementRules.jobShown`.
  - Placement order: the stored pin, then "lat,lng" text in the address, then a postcodes.io lookup.
  - Leave from `siteMapLeaveSummary`; daily figures from `SiteMapJobDaySummary`.
- [ ] **Starting region**, in order of preference:
  1. The organisation's default lat/lng with a 10-mile radius.
  2. The geocoded office address.
  3. The country's capital.
  4. London.
- [ ] **Unplaced sheet** "Jobs without an address"
  - Rows: dot, name, "job · kind · address · reason".
  - Retry when the lookup failed.
  - "Set pin" if `canEditJob`: opens MapPinPicker, then `updateProject` with lat/lng and `usesMapPinForLocation`.
  - Otherwise the row reads "Ask an admin to set the pin".
  - Explanatory footer.
  - Errors: "That pin could not be used. Try again." / "This was deleted on another device."

#### Map pin picker (`MapPinPickerView.swift`)
- [ ] Title "Set pin on map". Cancel and "Use this pin".
- [ ] Tapping anywhere moves the red marker (mappin.circle.fill). Span 0.02, points of interest hidden, rotation allowed.
- [ ] Watch for this quirk: the bindings update on every pin move, so pressing Cancel after a tap still leaves the new lat/lng set.

---

#### Clients (`ClientsView.swift`)
- [ ] Navy header: `PPOverviewTitle` "Your clients" with the count, and "The companies or individuals you work for."
- [ ] Toolbar: Done, and "New Client" (opens CreateClientView).
- [ ] Empty card: "No Clients Added Yet" with a "Create Client" button.
- [ ] "Clients" group label.
- [ ] `ClientCardView` rows: 38pt building icon, name, phone (phone.fill), email, and the tidied address on up to 2 lines.
- [ ] **Tapping a client** opens the `ClientDetailsView` sheet:
  - Large name.
  - Email, phone and address with coloured icons.
  - "Projects (n)" listed with ProjectDetailRowView, filtered by `WorkAccess.visibleWorks`.
  - Done; Edit opens EditClientView.
  - Data reloads when the sheet closes.

#### New client (`CreateClientView.swift`)
- [ ] Form titled "New Client" with Client Name, Email, Phone, Address.
- [ ] "Create Client" button: brand colour, or gray when disabled. The name is required (trimmed).
- [ ] Calls `projectStore.addClient`, then `onCreated`.
- [ ] Then an alert "Client Created": "Client 'X' has been created successfully!". OK closes the sheet.

#### Edit client (`EditClientView.swift`)
- [ ] Titled "Edit Client". Same fields. "Save Changes" calls `updateClient`.
- [ ] "Delete Client" in the danger colour asks first: "Are you sure you want to delete X? This action cannot be undone." It then calls `deleteClient`.

#### Job types (`JobTypesManagementView.swift`)
Opened from the Create / Edit project job-type menus ("Manage job types…" / "Manage…").
- [ ] NavigationView titled "Job Types Management" (inline), navy bar.
- [ ] Leading button: xmark in a 36pt on-navy circle; closes.
- [ ] Trailing button: "Add Job Type", white semibold. Disabled offline.
- [ ] Navy header: `PPOverviewTitle` eyebrow "Your job types", the count, "job type" / "job types", and "Options shown when you create or edit a project." in onNavySecondary.
- [ ] **Empty card**
  - folder.fill tile (people family, lifted).
  - "No Job Types Added Yet" in title2, rounded, bold.
  - Body: "Add job types that you can assign to your projects. These will appear as options when creating or editing projects."
  - Footnote: "Recommended: Create job types like 'CAT A', 'CAT B', 'Small Works', 'Maintenance', or any custom types you use."
  - Prominent capsule "Add Your First Job Type", online only.
- [ ] **List**
  - When offline, a "wifi.slash" label with `OfflinePolicy.onlineOnlyMessage`.
  - "Job types" group label.
  - Plain list sorted alphabetically. Rows: folder.fill tile and the name.
  - Swipe to delete, disabled offline. It calls `projectStore.removeJobType` with no result reported; the haptic is always "saved".
- [ ] **`AddJobTypeView`**
  - "Add New Job Type" heading and helper text.
  - "Job Type Name" field, placeholder "e.g., Renovation, New Build, Repair".
  - Errors: "Job type name cannot be empty", "This job type already exists" (exact match).
  - "Create New Job Type" button (borderedProminent): disabled when the name is blank, online only. It calls `projectStore.addJobType` and closes.
  - Done button.

---

#### Sub contractors list (`SubcontractorsView.swift`)
Gate: `canManageSubcontractors` (staff).
- [ ] Toolbar: "< Back" posts `goBackToPreviousTab`; "+" only when `canManageSubcontractors`.
- [ ] **Navy header**
  - "YOUR SUB CONTRACTORS".
  - Stats Firms / Operatives.
  - Search "Search firms or trades…".
  - Trade chips: All plus one per trade. The selected chip is white.
- [ ] "Firms" label.
- [ ] **Firm card**
  - 44pt initials tile with a gradient by trade: electrical, plumbing, carpentry, drylining, bricklaying and mechanical each have their own; other trades get a colour hashed from the name.
  - Name, trade capsule, "n Operatives".
  - Up to 3 contact previews (20pt avatars in 4 colours), then "More (+n)".
- [ ] Empty: "No sub contractors yet".
- [ ] Loads the organisation's trade types into `TradeTypeInventory`.
- [ ] **Firm details page**
  - Title "Firm details", pencil to edit.
  - Navy header: 64pt tile, name, trade pill and operatives pill.
  - "OPERATIVES · n" with "+ Add". Operative rows open the operative edit sheet.
  - "FIRM CONTACT": Website and Address, or "Not set".
  - Then `SubcontractorDocumentsSection`.
  - Saves with `saveSubcontractor(.update)`. Failure shows a "Not saved" alert.
- [ ] **Firm editor**
  - Title "New sub contractor" or "Edit sub contractor".
  - Name* and trade*; trade suggests up to 6 matches.
  - Website and address.
  - Operatives list with an x to remove; a dashed "Add operative" button; caption "Names only · no logins".
  - Saves with `saveSubcontractor(.create / .update)` and registers the trade.
- [ ] **Operative editor**
  - Title "Add operative" or "Edit operative".
  - Card showing the firm.
  - First* and last* name; email; phone.
  - Trade search suggesting up to 8 matches from positions and known trades.
  - Saving calls `mergeOrganizationTradeTypes`.

#### Sub contractor documents (`SubcontractorDocumentsSection.swift`)
Shown on the Firm details page, staff only (RULEBOOK §30).
- [ ] One block for each `CanonicalBusinessEngine.subcontractorDocumentKinds` (Insurance and RAMS). Label from `subcontractorDocumentLabel(kind)`.
- [ ] **Block header** (lines 72-96)
  - "LABEL · n": footnote semibold, uppercase, tracking 0.8.
  - "Upload" button with arrow.up.doc, brand tint. It turns into a spinner for the kind being uploaded, and all upload buttons are disabled while any upload runs.
- [ ] Card. Empty: `subcontractorDocumentsEmptyText`.
- [ ] **Document row** (lines 113-142)
  - doc.richtext icon for PDFs, photo otherwise.
  - Name, up to 2 lines.
  - Expiry label from `subcontractorDocumentExpiryState(expiresOn:, timeZone: org tz)`, coloured by state: expired or expiresToday red, expiringSoon orange, valid green, otherwise secondary.
  - Menu (ellipsis.circle) with View, "Edit expiry", and Remove (destructive).
  - Minimum height 58.
- [ ] **Picking files**
  - `fileImporter` allows pdf, jpeg, png, heic, heif and webP, several at once.
  - Picked files open the upload sheet.
- [ ] **Upload sheet** (lines 320-381)
  - Title "Upload document", or "Upload n documents".
  - A section named after the kind lists the files.
  - Toggle `subcontractorDocumentExpiryLabel`; when on, an "Expiry date" picker in the organisation time zone.
  - With more than one file, footer: "The date applies to all n files. Change one later with Edit expiry."
  - Cancel and Upload. Upload turns into a spinner while working, and the sheet can't be swiped away.
  - The sheet closes even if some files fail.
  - Detents medium and large.
- [ ] **Upload**
  - One file at a time through `uploadSubcontractorDocument(data, fileName, contentType from the extension's MIME type, orgId, subcontractorId, kind, expiresOn as a day key or nil)`.
  - Failures show in red under the blocks: "Not uploaded — name: err · …".
- [ ] **Edit expiry sheet** (lines 246-308)
  - Medium detent.
  - Shows the file name, the toggle and the date picker.
  - Save calls `setSubcontractorDocumentExpiry`; errors show inside the sheet.
- [ ] **View**: gets a download URL from `subcontractorDocumentDownloadURL(path)`, checks it with `safeExternalURL`, then opens it. Otherwise "This file cannot be opened."
- [ ] **Remove**
  - Calls `removeSubcontractorDocument(..., viewerRole: staffAccountRole)`.
  - If the file is kept in storage, shows `fileKeptOnRemoveCopy`.
  - No confirmation step.

#### Insurance & accreditations (`InsuranceAccreditationsView.swift`)
Opened from: Settings › Organisation › Compliance (RULEBOOK §31). Gate: `canManageOrganizationCompliance(permissionSubject)`, which means admins.
- [ ] Without permission the page shows only "Only an admin can open insurance & accreditations."
- [ ] Title `orgCompliancePageTitle` (inline); subtitle `orgCompliancePageSubtitle`.
- [ ] Data: `store.start(orgId, db)` live, plus the share links loaded for the organisation.
- [ ] **Stat chips**, from `orgComplianceCounts`, on card backgrounds with radius 12:
  - Documents (green).
  - Expiring soon (orange).
  - Expired (red).
- [ ] Errors (`store.loadError`, or the last action's message) in red. A spinner while loading.
- [ ] **Share / zip bar** (lines 232-277)
  - Helper text "Tick documents to download them as a zip or share them with a 7-day link.", or "n selected".
  - "Download zip" (doc.zipper, bordered):
    - Calls `orgComplianceZip`, then opens the share sheet.
    - The temporary zip is deleted when the share sheet closes.
  - "Create share link" (link, borderedProminent):
    - Selection checked with `orgComplianceShareSelection` first.
    - Then `OrgComplianceShareClient.create`.
  - Both are disabled when nothing is ticked or work is running.
  - **Created-link card**:
    - "Share link (works for 7 days, read only)".
    - The URL in monospaced, selectable text.
    - "Copy link" copies to the clipboard; "Share" opens the system share.
- [ ] **One block per `orgComplianceSections`** (lines 132-165)
  - Group label "Title · n" with helper text.
  - Upload button labelled `orgComplianceLabel("upload")`.
  - Empty card: emptyTitle in semibold, emptyBody below.
- [ ] **Rows** (lines 167-211), sorted by `orgComplianceSortedEntries`
  - Tick box: checkmark.square.fill in the brand colour, or square.
  - PDF or photo icon.
  - Title.
  - Detail line: issuer · reference · cover (`orgComplianceCoverText`).
  - Status label from `orgComplianceExpiryStatus`, coloured by tone (red / amber=orange / green).
  - Menu: View, "Edit details", "Replace file", Remove.
  - Minimum height 62.
- [ ] **Remove** asks first in a confirmationDialog (title = the document's title, message "Remove this document?"), then calls `removeOrgComplianceDocument`.
- [ ] **Active share links**
  - Shown when there are active links or a links error.
  - Label "Active share links · n".
  - Rows: "n document(s)"; "Expires d MMM yyyy, HH:mm · Opened n time(s)"; a red statusText when present.
  - "Turn off" (destructive) calls `OrgComplianceShareClient.revoke`.
- [ ] **Document form** (Add to {section} / Edit details / Replace file; lines 471-635)
  - File section (Add and Replace only): "Choose a file" / "Change file", single pick, same file types as above. Replace shows the `replaceHelper` footer.
  - Document type Picker from the section's documentTypes. A stored type that is not in the list is still offered. Changing the type sets the title to that type's name unless the user has edited the title.
  - Name field.
  - "Has an expiry date" toggle and date picker, with the `expiryHelper` footer.
  - "{issuerLabel} (optional)", "{referenceLabel} (optional)", and "{coverLabel} (optional)" (number pad, only when the section has a cover field).
  - Submit:
    - Checked with `orgComplianceDetailsError`.
    - "Choose a file." when a file is required and missing.
    - Then add / replace / update the document (`addOrgComplianceDocument`, `replaceOrgComplianceFile`, `updateOrgComplianceDocument`).
  - Errors show in the form. The sheet can't be swiped away while saving.
- [ ] **View**: `orgComplianceDownloadURL`, then `safeExternalURL`, then open. Otherwise "This file cannot be opened."

## D4. Materials, wholesalers, variations, site audits, Health & Safety

All paths are under `/Users/farnienel/Developer/project-planner-ios/Project Planner/Views/`. The rulebook is `CanonicalBusinessEngine`, a JS bridge called through `callJSON`.

**Offline actions that are refused, never queued:**
- materials.save_line, materials.delete_line, materials.send_request
- variations.renumber
- the personal site audit save

The refusal message is `OFFLINE_ONLINE_ONLY_MESSAGE`, with fallback "Connect to the internet to change this".

**The one action that queues offline:** health_safety.sign_toolbox_talk (rulebook 1.96.0).

**Days and weeks:** all day and week maths use `OrganizationRulebookContext.calendar`, `timeZone` and `dayKey`. Weeks start on Monday in the organisation's time zone.

**Legacy or unused (do not port):**
- In `MaterialsView.swift`: the private `OperativeMaterialsView`, `MaterialItemRow`, `AddMaterialView` (multi-entry, "Submit All", "Material Time Check" alert) and the old editor.
- `EditMaterialView.swift`.
- `EditWholesalerView.swift`.
- `EditWholesalerContactView` and `AddWholesalerContactView` in `WholesalersView.swift`.

**Unused parameter:** `canSendQuoteOrOrder` is passed to the add sheet but never read.

---

#### Materials entry (`MaterialsView.swift`)
Opens from the Materials tile in ProjectDetailView:592-612. In operative mode the tile shows only if `userStore.canViewMaterials()` (`effectivePermissions.materials`). Non-operatives always see it. `isOperativeMode()` picks `OperativeMaterialsPanel`; otherwise it shows `AdminManagerMaterialsView`.

- [ ] Loading state: ProgressView "Loading materials...".
- [ ] `.task` keyed on org id: set the selected day and week to today, then `firebaseBackend.loadMaterialItems`.
- [ ] Merge the loaded lines with `MaterialOfflineService.mergedMaterials` (OfflineMaterialLocalStore).
- [ ] Attach the live listener `observeMaterialItems` after `resolveOrganizationIdForMaterials` (`listensWhileOpen`).
- [ ] Pull to refresh.
- [ ] On the "reloadMaterials" notification (userInfo `materialBookingDayIntervals`), jump to the earliest booked day.
- [ ] `syncWeekSelectionToLoadedMaterialsIfNothingForCurrentDay`: on non-initial loads, if today has no lines, jump to the nearest day that has lines.
- [ ] `MaterialsWeekNavigation.applyWeekDelta` keeps the same weekday offset when the week changes.
- [ ] One-time alert "Materials orders retention", non-operatives only.
  - UserDefaults key: `materialsOneYearRetentionNoticeShown_{uid}_{projectId}`.
  - Text: "Material orders are kept in the app for about one year per job (by the date the material is needed). Older lines are removed automatically to keep lists manageable."

#### Week navigator and day strip (`MaterialsProjectListUI.swift`)
Shown in the navy header of both materials panels.

- [ ] MaterialsWeekNavigator:
  - 36pt circle chevron buttons (PPOnNavyCircleButtonStyle) that shift the week by ±7 days.
  - Title such as "3 – 9 Mar 2026" in rounded headline bold white.
  - Subtitle "N items this week" in onNavySecondary.
- [ ] MaterialsDayStrip: seven Mon–Sun buttons, each with an EEE label and the day number.
  - Selected: white fill, navy text.
  - Day has lines: onNavyFill plus a 6pt amber dot at top-right.
  - Otherwise: clear fill.
  - All buttons: 0.5pt onNavyStroke, corner radius 12.

#### Material line card (`MaterialsProjectListUI.swift`)
- [ ] Leading `shippingbox` PPIconTile (trade family). Name in semibold, then `subtitleLine`.
- [ ] MaterialsQuantityBadge: capsule on primaryTint. The text is `quantityText` from rulebook `materialLineText`, for example "2no 50m drums".
- [ ] MaterialsStatusPill, uppercase `status.displayLabel`:
  - draft: muted text on well
  - sentForQuote: white on primary
  - ordered: white on success
- [ ] Meta line:
  - draft: "Not yet sent"
  - otherwise: "{who} · {relative lastSentAt}"
- [ ] When the user cannot manage the line: `allowsHitTesting(canManage)` is false and opacity is 0.92.

#### Operative materials panel (`MaterialsProjectListUI.swift`, OperativeMaterialsPanel)
Shown to operatives with the materials permission.

- [ ] Navy header containing the week navigator and day strip.
- [ ] Day title "d MMM · N items".
- [ ] "Quote/Order History" bordered capsule (muted). Shows only if `CanonicalBusinessEngine.canViewMaterialOrderHistory(staffAccountRole)`. Opens MaterialsOrderHistorySheet.
- [ ] "Add" borderedProminent capsule (primary). Opens MaterialsAddWithCatalogueSheet.
- [ ] Empty state: "No materials for this day".
- [ ] Tapping a card opens the edit sheet only if `materialCanBeManagedByCurrentUser`:
  - operative mode: `addedByUserId == uid`, falling back to a name or email match with `addedBy`
  - non-operatives: always
- [ ] Context menu "Delete":
  - disabled when offline
  - calls `MaterialOfflineService.deleteMaterial`; the server enforces `canCurrentUserDeleteMaterial`
  - error alert "Could Not Delete Material"

#### Admin/manager materials panel (`AdminManagerMaterialsView.swift`)
Shown to non-operatives.

- [ ] Same navy header as the operative panel.
- [ ] Day header buttons:
  - History (same gate as the operative panel)
  - "Add"
  - green paperplane circle, disabled when the day is empty; opens MaterialsSendListSheet with the day's lines and `materialsDay`
- [ ] Empty card: "No materials for {medium date}" / "Add what you need delivered on this day." with an "Add material" prominent capsule.
- [ ] Cards are always manageable. Context menu Delete works as on the operative panel.
- [ ] MaterialsDraftSendBanner, shown if any draft exists across the job:
  - PPNavyBackdrop, paperplane icon, "Draft ready to send", chevron
  - "Cut-off {HH:mm} today" from `formatMaterialCutOffClock(OrgMaterialCutOff.resolve)`
  - Quirk: the banner sets `selectedMaterials` to all drafts, but the sheet still receives the selected day's lines.

#### Quote & order history (`MaterialsProjectListUI.swift`, MaterialsOrderHistorySheet)
Gate: `canViewMaterialOrderHistory`. Detents medium and large; Close button.

- [ ] Title "Quote & order history"; navy subtitle "Every quote and order sent for this job".
- [ ] Load `loadMaterialSendRecords`. Fall back to `loadAllMaterialSendRecords` filtered by project.
- [ ] Live listener `listenMaterialSendRecords` (key "materialSendRecords").
- [ ] States:
  - loading
  - error card "Could not load history"
  - empty: "No quotes or orders for this job yet" / "When you send a quote or order to a wholesaler, it appears here."
- [ ] Collapsible card per record:
  - QUOTE chip (plan family) or ORDER chip (sites family), plus sentAt
  - "{itemCountLabel} · sent by X"
  - recipients: "To: A (Firm), B +N more", or "No recipients recorded"
  - `requiredDeliverySummary`
  - line names joined with " · "
- [ ] Expanded card:
  - "SENT TO" list (name, email, firm)
  - "MATERIALS ON THIS QUOTE/ORDER" using the stored `line.historyText` (`materialSendLineText`). Show it as stored; never re-render it.

#### Order unit row (`MaterialsProjectListUI.swift`, MaterialsOrderUnitRow)
Used in the add/edit material sheet.

- [ ] QUANTITY field: decimalPad if the unit has `decimalQuantity`, otherwise numberPad.
- [ ] ORDER UNIT menu: options from `CanonicalBusinessEngine.materialOrderUnits`, labelled by `materialOrderUnitDetails[unit].label`, with a hint line.
- [ ] "WHAT'S IN ONE (OPTIONAL)" amount ("e.g. 50") with a MEASURE menu. Shown only if the unit has measures. Changing the unit calls `fitMeasureToUnit`.
- [ ] Validation: `MaterialQuantityDraft.validationError(comparedWith:)`, which wraps rulebook `materialQuantityError` and `materialContentError`.

#### Add / edit material (`MaterialsAddWithCatalogueSheet.swift`)
Opens from "Add" or from tapping a card. Navy bar; title "Add material" or "Edit material"; Cancel and Save.

- [ ] Save is enabled only when the name is non-empty, quantity > 0, nothing is saving, and the device is online.
- [ ] Loads MaterialCatalogStore and the job's previous lines (recents).
- [ ] Suggestion pool: catalogue plus recents, deduped by normalizeName|normalizeCode. Ranked with `installMaterialSearchRecords` + `rankMaterialRecords` (limit 80, cacheIdentity).
- [ ] MATERIAL section search field "Try 2.5mm LS or a product code" with a brand-colour stroke.
- [ ] Suggestions card:
  - header "N matches" or "No items match"
  - row icon: shippingbox for catalogue items, clock for recents
  - matched text highlighted with warnTint
  - subtitle "{brand via materialBrandText, else N/A} · {code or —} · {materialCatalogueUnitSummary} · Size: {materialSizeText}"
  - tag "In catalogue" or "Previously used"
  - footer row "Use “q” as custom item" / "Not in catalogue · add details below"
- [ ] Matched card:
  - name, green check, brand, "Code:" in monospace, size or length
  - gear toggles line-item detail editing; × removes the match
  - banner "Matched from organisation catalogue · auto-filled", or "· line-item detail edit enabled"
- [ ] Hint: "Predictions use your catalogue and previously used materials (name · brand · code · unit · size/length)."
- [ ] ITEM DETAILS:
  - Item name * (custom items only)
  - Category * (default "Other") with up to 6 suggestion chips
  - Manufacturer (Optional), Code (Optional), Size (Optional), Product website URL (Optional)
- [ ] Order unit row, then a DATE NEEDED date picker in the org calendar.
- [ ] "NOTES · OPTIONAL" with placeholder "e.g. for Level 3 plant room".
- [ ] New lines:
  - `MaterialCatalogDuplicateDetection.findCatalogueMatch` → alert "Duplicate material" with "Add anyway"
  - status `.draft`
  - brand via `materialBrandStored` (never stores "Custom")
- [ ] Edits stamp editedBy, editedByUserId and editedAt, and save with `opened:`. `materialSaveMode` refuses a line that was deleted elsewhere.
- [ ] Write: `organizations/{org}/materials/{id}` with `materialLineWriteFields` (`peopleDocumentWrite`) through MaterialOfflineService. Throws `OnlineOnlyActionError` when offline.
- [ ] On create: `notificationService.notifyMaterialAdded`, recipients from `MaterialOrderRecipientsRulebook.recipientUserIds` (rulebook §13 `materialOrderRecipients`, excluding the actor).
- [ ] Afterwards: post "reloadMaterials" and fire `Feedback.saved`. Error alert "Could not save".

#### Send list (`MaterialsSendListSheet.swift`)
Opens from the green send circle or the draft banner. Gate: `canSendMaterialOrders` (admins and super admins outside operative mode; managers).

- [ ] Project card:
  - jobNumber in primary colour, siteName, address
  - "N items" menu with a checkbox per line
  - expandable "Materials in this send": checkbox, quantityText, status pill, lastSentAt
- [ ] MaterialRequiredDeliveryEditor:
  - text "What day and time is the material delivery required"
  - subtext "Used on orders only. Quotes ask the wholesaler to confirm availability and time."
  - day and time pickers in `businessCalendar`
  - default from `defaultMaterialDeliveryRequiredAt`; label from `formatMaterialDeliveryRequired`
  - composed via `dayKeyInOrganizationZone`, `clockMinutesFromDeliveryInstant` and `materialDeliveryInstant`
  - fallback "Required delivery time is unavailable."
- [ ] "WHOLESALERS · N selected":
  - expandable groups with a 2-letter monogram on primaryGradient, "N contacts", "N selected"
  - contact rows with checkboxes
- [ ] "ONE-OFF EMAIL · not saved to wholesalers":
  - fields "Name (for email greeting)" and "Email"; added rows have a ×
  - orange "Add a name to include this email." when an email has no name
  - cap of `materialOrderTypedRecipientsMax`, message `materialOrderTypedRecipientsMessage`
  - a filled pending row counts without pressing Add
  - keyboard Done button; the footer hides while a one-off field has focus
- [ ] Footer:
  - toggle "Send Material List in Plain Text"; the subtext switches between plain and styled HTML
  - "N items · N recipients" and "Cut-off X"
  - "Quote" (bordered) and "Order" (prominent green); both disabled when nothing is selected, there are no recipients, a send is in progress, `!canSendMaterialOrders`, or offline
- [x] "Send via WhatsApp", shown if `MaterialWhatsAppRulebook.isAvailable`. Note: "Opens WhatsApp with the message prepared. You press Send there — this does not mark the list as sent." *(Android `MaterialSendListContent`: always shown, the packed rulebook exports it; greyed out with no line ticked; the Send list itself has only the lines, wholesaler contacts and this button so far, known issue #65 (1))*
- [ ] beginSend checks, in this order:
  1. `canSendOrders` — "Only admins and managers can send quotes and orders."
  2. `materialOrderRecipientCheck(recipients, savedContactEmails, senderEmail)`
  3. An order to more than one wholesaler → alert "Multiple wholesalers" / "Orders can only go to one wholesaler at a time."
  4. Lines already quoted (for a quote) or already quoted/ordered (for an order) → resend review.
- [ ] MaterialsResendIncludeExcludeSheet ("Review materials"):
  - sections "Already sent for quote" / "Already ordered", each row with a red ×/+ toggle that strikes the line through
  - "New items" section
  - Continue disabled when nothing is selected
- [ ] Request contents:
  - sender signature (name, phone, email, org), `companyLogoURL`, `sendAsPlainText`
  - `requiredDeliveryDate` only if `materialOrderIncludesDeliveryRequired`
  - `MaterialSendRecord` with recipient snapshots and `sendLineSnapshot`
- [ ] Sending:
  - `firebaseBackend.sendMaterialRequest` calls the sendEmail function with a `requestId` for dedupe (`MaterialRequestRetryIds`, `MaterialRequestEmailPayload.contentSignature`)
  - retries via `MaterialRequestSendRetry`
  - then writes material status, plus `materialSendRecords` via `materialSendRecordCreateFields`
- [ ] Timeout throws `MaterialSendUnconfirmedError` with the "may already have been sent … Pressing Send again is safe" message.
- [ ] MaterialsSendConfirmationView (overlay; interactive dismiss disabled):
  - success: "Quote sent" / "Order placed", "Sent to N recipients · N items", green Done
  - queued or unconfirmed: "...not sent yet" / "...not confirmed yet" with an orange warning box ("has NOT received / may not have received … Pending sync")
  - Done posts "reloadMaterials"
- [ ] Error alert "Could not send" with `sendFailureMessage`. Afterwards post "materialSendHistoryDidChange".

#### WhatsApp message (`MaterialsWhatsAppSheet.swift`)
Opens from "Send via WhatsApp". Back button.

*(Android: `MaterialsWhatsAppContent` and `MaterialSendListController`, wave 4 slice 7 first part; rulebook wrappers `materialWhatsAppRows`, `defaultMaterialDeliveryRequiredAt` in `MaterialWhatsAppRules.kt`, iOS twins `MaterialWhatsAppRulebook.rows(for:)`, `CanonicalBusinessEngine.defaultMaterialDeliveryRequiredAt`.)*

- [x] Segmented Order / Quote.
- [x] Contact picker if there is more than one recipient; otherwise show name and firm.
- [x] "Mobile (for WhatsApp)" phone field.
- [ ] "Save mobile to this contact": only for a saved wholesaler contact whose phone changed; calls `saveWholesaler`. *(Not built: a write, known issue #65 (2).)*
- [x] Row from `MaterialWhatsAppRulebook.rows(input)`:
  - if refused: show the reason in red
  - otherwise: "WhatsApp will open a chat with +digits" and the monospace, selectable message
- [ ] Fallback text: "WhatsApp messages are not available yet. Update the app, or email the list instead." *(Android: "Couldn't load the rules — try again" with Try again, known issue #65 (5).)*
- [x] "Copy message" copies to the pasteboard and shows "Message copied."
- [x] "Open WhatsApp" (enabled when `row.ok`) opens the URL, with a hint for both the opened and failed cases. *(Android: the `wa.me` link in WhatsApp when installed, else what opens links, known issue #65 (6).)*
- [x] Writes no send record and does not change status.

#### Materials theme (`MaterialsOrderingTheme.swift`)
- [ ] primary = PPColor.brand.
- [ ] primaryTint: light (0.890, 0.949, 0.996), dark (0.110, 0.173, 0.247).
- [ ] success = activeGreen; successTint: light (0.886, 0.965, 0.918), dark (0.090, 0.220, 0.165).
- [ ] danger = requiredPillFg; warn = upcomingAmber.
- [ ] warnTint: light (0.984, 0.949, 0.886), dark (0.239, 0.180, 0.090).
- [ ] muted, ink and disabled come from ProjectWorksRevampColors.
- [ ] primaryGradient = PPFamily.plan.gradient.

#### Material catalogue (`MaterialsCatalogueFlow.swift`, MaterialCatalogueRootView)
Opens from a HomeView sheet (MainMenuSurfaceRoute.materialCatalogue or the quick action). Gate: `userStore.canManageMaterialCatalogue()` → `CanonicalBusinessEngine.canManageMaterialCatalogue`; never shown in operative mode.

- [ ] Title "Material catalogue"; Done on the left.
- [ ] Navy hero:
  - PPOverviewTitle "Catalogue" with an "items" count
  - stats Brands / Categories / Added today
  - [x] "Upload / Download" (bordered) and "Add item" (prominent), for `canManageMaterialCatalogue` only (A50, wave 4 slice 3)
- [ ] Search "Search by name, brand or code" → `store.search`. Results header "N matches" or "No items match".
- [ ] Category DisclosureGroups: uppercase category name and "N items"; a blank category shows as "Other".
- [ ] Rows: name, brand text (N/A when empty), code chip, `orderUnitSummary` chip, "Size:" chip.
- [ ] States:
  - "Loading catalogue…"
  - empty: "No catalogue items yet" (or "Catalogue could not be loaded") / "Add materials manually or update the catalogue from a CSV."
- [ ] Live listener on the `materialCatalogue` collection.

#### Catalogue item editor (`MaterialsCatalogueFlow.swift`)
- [x] Title "New material" or "Edit material".
- [ ] Fields:
  - Name *
  - Category * ("e.g. Electrical") with suggestion chips (chips not built: Swift-only, P82 (a))
  - Manufacturer / Brand
  - Product code
- [x] ORDER UNIT: 3-column grid of unit buttons with a hint; "What's in one" with a Measure menu; Size.
- [x] `materialContentError` runs only when the unit changed.
- [ ] Duplicate check (create only): "“name” with code “x” is already in your catalogue. Add this entry anyway?" (waits for P68, owner Q13)
- [x] Saves through `store.save(mode:)` using `materialCatalogueItemFields`.

#### Catalogue item detail (`MaterialsCatalogueFlow.swift`)
- [ ] Title "Item details"; Close and Edit.
- [ ] Spec rows: Order unit, Size, Category, "Added {d} by {name}".
- [x] "Remove from catalogue" → confirmation "Remove from catalogue?" → `store.delete`.

#### Catalogue CSV (`MaterialsCatalogueFlow.swift`, bulk import)
- [x] Info banner at the top.
- [x] STEP 1: "Download Material Catalogue" (gradient) and "Download blank template".
  - Both show alert "⚠️ CSV Warning" first.
  - Then `MaterialCatalogCSV` is written to a temp file and opened in the share sheet.
- [ ] STEP 2: dashed drop zone "Use this to upload your updated catalogue" (mode updateExisting). Picking and the preview are built; saving waits for the batch writer (slice 2).
- [ ] STEP 3: amber "Use this to upload a brand new catalogue" → custom confirm "Replace entire catalogue?" (green Continue, red Cancel) → replaceAll. Not built: waits for the batch writer (slice 2).
- [ ] File importer: .commaSeparatedText only; "Max 5MB · 5,000 items". Picker built; the limits line is left out (the rulebook refuses at 2 MB / 10,000 rows, P82 (b)).
- [ ] `MaterialCatalogCSV.parse`. Row errors show alert "Some rows cannot be imported" (first 8 listed) with "Import the other rows".
- [ ] `store.importCSV` with a progress overlay: "Keep this screen open until the upload finishes."
- [ ] Result overlay "Catalogue updated" or "No changes needed", with counts Added / Updated / Removed / Duplicates skipped.
- [ ] Close is disabled while busy.

#### Wholesalers list (`WholesalersView.swift` + `WholesalersRevampViews.swift`)
Opens from a HomeView sheet (`WholesalersView(presentedAsSheet:true)`) and from ContentView tab 7. Gate `canAccessWholesalers()`:
- never in operative mode
- super admin: always
- otherwise: staff manager or admin with `effectivePermissions.wholesalersOrderHistory`

- [ ] NavigationStack around WholesalersListContent, titled "Wholesalers". Listener on the `wholesalers` collection; also handles "reloadWholesalers".
- [ ] Done: dismisses the sheet, or posts "goBackToPreviousTab" when shown as a tab. "+" button is a 36pt circle.
- [ ] Navy "YOUR WHOLESALERS" hero with Wholesalers / Contacts stats and an "Add wholesaler" menu row.
- [ ] Search "Search by name, trade or contact…" matches name, trade, city, contact name and contact email. List sorted by name.
- [ ] Empty: "No wholesalers yet" with "+ Add Wholesaler".
- [ ] Card:
  - 48pt monogram (`WholesalerFormatting.monogram`) on the people gradient
  - amber trade chip, city (`cityFromAddress`), "N contacts"
  - first 2 contacts: initial avatar, green PRIMARY tag, email or "No email"
  - "+N more contacts"
- [ ] Loads all send records to compute stats.

#### Wholesaler detail (`WholesalersRevampViews.swift`, WholesalerDetailView)
- [ ] Title "Wholesaler", with an edit icon that opens the editor sheet.
- [ ] Navy hero:
  - 54pt monogram, name, "trade · city"
  - stats Total orders / Contacts / Last order (relative, via `WholesalerActivity`)
- [ ] "Quote & order history" row, gated by `canViewWholesalerOrderHistory()` (same as `canAccessWholesalers`).
- [ ] "CONTACTS · N": coloured avatars and an envelope button that opens mailto:.
- [ ] DETAILS:
  - Address via `UKPostcodeText.tidyAddress`
  - "ACCOUNT NUMBER" with a copy button
- [ ] "RECENT ACTIVITY": the last 5 sends.

#### Wholesaler send history (`WholesalersRevampViews.swift`, WholesalerSendHistoryView)
- [ ] Title "{name} history". Segmented Quotes / Orders.
- [ ] Filters:
  - Job menu ("All jobs")
  - "Ordered by" menu: "Anyone", plus past senders and active users with `canSendMaterialOrders`
  - toggle "Filter by materials day" with a date picker
  - materials search (`rankMaterialRecords`)
  - Clear
- [ ] Expandable record cards, laid out like the job history sheet.
- [ ] Empty: "No quotes match your filters".

#### Wholesaler editor (`WholesalersRevampViews.swift`, WholesalerEditorSheet)
- [ ] Title "Add Wholesaler" or "Edit Wholesaler"; capsule Cancel and Save.
- [ ] Fields: Name (required); "Trade / category"; "Address · optional"; "Account number · optional".
- [ ] "STAFF / CONTACTS · N" rows:
  - Name, Email, "Mobile · WhatsApp (optional)"
  - "PRIMARY · order & quote emails go here", or a "Make primary" button
  - ellipsis menu with Remove when there is more than one contact
  - "Add contact" button
- [ ] Save requires a name and at least one contact with both name and email.
- [ ] On save:
  - drop blank contacts and set `primaryContactId`
  - `saveWholesaler` → `organizations/{org}/wholesalers` via `writeOperationsDocument(writeFields:"wholesalerWriteFields")`
  - no offline gate
- [ ] Delete Wholesaler alert: "Are you sure you want to delete X? This cannot be undone." → `deleteWholesaler`.

#### Variations list (`Variations/VariationsListView.swift`)
Opens from the Variations tile. Gate: `WorkAccess.canAccessVariations` → `CanonicalBusinessEngine.canSeeVariations(staffAccountRole)`.

- [ ] Data: `VariationStore(parentId:, parentType)` with start/stop listeners. Also loads catalogue names.
- [ ] Navy PPNavyPageTitle:
  - eyebrow `VariationNumbering.parentName`
  - subtitle "Variations add up on a project, so capturing the materials and labour is key."
- [ ] Stats:
  - Variations
  - Hours logged (`variationListTotals`)
  - Cost, only if `canSeeVariationCosts` and custom or subcontractor lines exist (`OrgMoney.format`)
- [ ] 6pt stacked status bar (orange / green / red) with a legend.
- [ ] Segmented "All n / Open n / Submitted n / Closed n", plus a status definition card.
- [ ] Empty: ContentUnavailableView "No variations".
- [ ] Card:
  - blue VO number chip; purple "From tracker" chip
  - status tag: Open orange, Submitted green, Closed red
  - heading, or "Untitled variation"
  - "was VO-003" (`variationPreviousNumbers`)
  - 2-line description
  - chips: hrs, materials, cost, paperclip count
  - "Raised by X · date" (`variationDateText`, org zone)
  - opacity `status.listOpacity`; saturation 0.85 unless Open
- [ ] Floating bottom "Add variation" capsule (if `canAccessVariations`) opens the editor.
- [x] Toolbar share button "Export variations to Excel" (wave 7 slice 3; known issue #79):
  - `VariationWorkbookBuilder.writeFile` (`variationExportRows`, logo, includeCost) → share sheet (Android: `VariationsExportController`, `VariationWorkbook`, shared from the viewer folder)
  - error alert "Could not export" (Android: "Couldn't load the rules — try again" with Try again when the rulebook has no answer; "This file could not be opened. Try again." when the file cannot be written)
- [ ] Toolbar "Tracker" link, shown if `store.tracker.enabled`.

#### Variation detail (`Variations/VariationDetailView.swift`)
- [ ] Navy header:
  - VO pill, "From tracker" pill, coloured status pill, heading, description
  - stats Hours / Materials / Evidence (highlighted when 0) / Cost (cost only with `canSeeVariationCosts`)
- [ ] Status card:
  - segmented Open / Submitted / Closed, disabled unless `canEdit`
  - choosing Submitted asks "Submit to client?" — "This variation has gone to the client and its number will be locked."
  - write: `opened.withStatus` (`variationStatusWriteFields`) through `saveVariation(opened:)`
  - captions: "An admin, or a manager assigned to this job, can mark it submitted or closed." or "Only an admin..."
- [ ] Sections:
  - "Labour · N hrs": rows via `variationLabourText`; empty "No labour logged"
  - "Materials": empty "No materials"
  - "Costs · total": custom and subcontractor rows, `variationLineTotal`, "q × cost"
- [ ] "Evidence" thumbnail grid:
  - tap opens InAppRemoteDocumentViewer
  - context menu FileReportMenuButton (surface "variation_evidence"), except on the user's own or pending files
  - empty state in red: "Please upload any supporting evidence here"
- [ ] "Removed evidence (n)" (`removedEvidenceHeading`), gated `canViewRemovedEvidence(role:)`: name, path, "Removed by X on date".
- [ ] "History": raised, then each status change as "from → to".
- [ ] Edit toolbar button if `canEdit`. Missing record shows "Variation not found".

#### Variation editor (`Variations/VariationEditorSheet.swift`)
- [ ] Title "New variation" or "Edit variation".
- [ ] VO pill "VO-001 · next number / next in tracker / your number / fixed".
  - New variations only: tapping it opens alert "VO number" with Save and "Use next number".
  - Duplicate number check: `newVariationNumberChoice`.
- [ ] Heading field (21pt bold). Description placeholder "What changed, who asked for it, and where.", with More detail / Less.
- [ ] Labour card ("Labour", pill "N hrs"):
  - rows: trade, "2 × 4h = 8h", hrs chip, gear to edit, × to remove (undo toast)
  - "Choose a trade" opens the "All trades" sheet: searchable, "+ Custom trade" → `addCustomVariationTrade`, note "Saved to your organisation’s trade list for next time."
  - up to 6 trade chips
  - steppers: Operatives (min 1) and Hours each (step 0.5)
  - presets Half day / Full day / Day + 2 from `weekdayPaidHours`; none if it returns nothing
  - duplicate trade warning with "Add separate" / "Merge"
  - button "Add · N hrs" or "Update line item"
  - fields and totals via `variationLabourLineFields` and `variationTotals`
- [ ] Materials card:
  - Name and Qty fields; unit segmented control from `variationMaterialUnits`
  - suggestions via `rankMaterialRecords` (catalogue) or `rankedItems` (names)
  - validation `variationMaterialQuantityError`
- [ ] "Custom items" card (only with `canSeeVariationCosts`):
  - Name, Description, Quantity, "Cost each (£)", "Line total"
  - validation `variationCustomLineError`
- [ ] "Subcontractors" card (only with `canSeeVariationCosts`):
  - "Pick a subcontractor" menu (`loadSubcontractors`), name, quote number, quantity, cost
  - validation `variationSubcontractorLineError`
- [ ] Evidence card:
  - empty state: dashed box "Take photos or choose files", "up to 10 … 20 MB"
  - "Evidence" dialog: Take photo / Photo library / Choose files (`StorageUploadPolicy.workFileContentTypes`)
  - `uploadAllowed(kind:"variation_evidence")`
  - photos re-encoded to JPEG (`VariationEvidenceProcessor`, `preparablePhoto` limits 40MB / 50MP)
  - files queue as pending ("— queued"); "+ Add more evidence"; "n of 10 added"
  - removal: `recordVariationEvidenceRemoval` then `deleteVariationEvidenceFile` (`fileDeletePermission`); if the file is kept, show `fileKeptOnRemoveCopy`
- [ ] Footer:
  - pills hrs / materials / evidence
  - "Save variation"
  - "Saves as Open on {parent} and notifies every admin"
- [ ] Undo toast lasts 5 seconds.
- [ ] Save flow:
  - refused if any line's hours cannot be worked out
  - `saveVariation(opened:)`; on create, `notifyVariationAdded`
  - then `uploadVariationEvidence` and `linkVariationEvidence` (2 attempts); unlinked uploads are deleted
  - partial failure message: "The variation was saved. One file did not upload."

#### Variation tracker (`Variations/VariationTrackerView.swift`)
Opens from the "Tracker" toolbar link. Reorder gate: `userStore.canRenumberVariations(on:)`. Online only (variations.renumber).

- [ ] Navy PPOverviewTitle with "x hrs · n materials · n evidence".
- [ ] Info card. Text depends on state:
  - read-only: "Admins and this job's managers change the order of the variations."
  - offline: an offline note
  - editable: "Drag an open variation to change the order. The numbers follow; Submitted and Closed keep theirs."
- [ ] Info card extras:
  - `variationTrackerNumberNote`
  - when locked: "Locked by X · date. {variationOrderLockedMessage}" with button `variationUnlockOrderButtonLabel` → `unlockVariationTrackerOrder`
- [ ] Rows from `variationRenumberPlan`: drag handle, status dot, new number, pin icon if pinned, heading, status pill, ↑/↓ buttons.
- [ ] Reordering:
  - drag and drop or the arrows stage a pending order
  - a bar shows "This order is not saved yet." with Undo and Save order
  - Save calls `applyVariationOrder`, shows `variationRenumberSavedMessage`, then `notifyVariationRenumbered`
- [ ] Context menu "Change number" → VariationNumberChangeSheet (`variationNumberChangeChoice`, reuse confirmation `variationNumberReuseConfirmButtonLabel`, `changeVariationNumber`).
- [ ] Tapping a pinned row shows `variationPinnedMoveText` with a Reopen button (`variationReopenButtonLabel`).

#### Site audit list (`SiteAudit/SiteAuditRevampViews.swift`, SiteAuditProjectListView)
Opens from the Site audit tile via SiteAuditView.swift (SiteAuditProjectHubView:805; that file is out of scope). Operatives need `canViewSiteAudit()` (`effectivePermissions.siteAudit`).

- [ ] Principal title: jobNumber over "Site audits"; "+ Add" pill.
- [ ] Hero: Audits / Photos stats and "Last submitted {relative} by X". Loading header while loading.
- [ ] Filter chips: All plus each type, with counts.
- [ ] Empty: "No site audits" / "Create your first audit for this project."
- [ ] Card: type icon chip, type pill, Draft pill, job name, author, "n items".

#### Site audit create: details step (`SiteAuditRevampViews.swift`)
Opened from SiteAuditView:1154.

- [ ] Type grid.
- [ ] Details card:
  - Project: locked, or picker "Select Project/Small Works"
  - Title with `siteAuditFieldLabel` and `siteAuditFieldCounter`
  - Author and Date
- [ ] Toggle "Visible to operatives", shown if `canManageVisibility`.

#### Site audit create: items step (`SiteAuditRevampViews.swift`)
Opened from SiteAuditView:1171.

- [ ] Summary card with savedLabel ("Draft saved on this phone").
- [ ] "Add item" button and a "Multi-add" PhotosPicker (max 20); failure banner and loading text.
- [ ] Item card: thumbnail, #n, title, comments, assignee or "Needs review", trash button; swipe or context menu Delete.
- [ ] Empty: "No items yet" with a tip.

#### Site audit create: preview step (`SiteAuditRevampViews.swift`)
Opened from SiteAuditView:1197.

- [ ] Navy hero "Site audit report": type, title, org initials badge, Project, Date.
- [ ] Summary: Author ("Manager"), Client, Items ("Ready"); then the item list.
- [ ] Bottom bar: Edit and "Submit & generate PDF" (shows "Working…" while busy).

#### Site audit types and pills (`SiteAudit/SiteAuditDesignSystem.swift`)
- [ ] preStart: amber, `checkmark.seal`, "Site state before work begins".
- [ ] general: blue, `doc.text`, "Ad-hoc walkthrough".
- [ ] variations: purple, `book`, "Changes from spec".
- [ ] snags: red, `exclamationmark.triangle`, "Defects to fix".
- [ ] Pill styles and colours are defined here as well.

#### Site audit drafts, media and PDF (`SiteAuditDraftSupport.swift`, `SiteAuditMediaProcessor.swift`, `SiteAuditPDFBuilder.swift`)
- [ ] Drafts autosave on the phone, debounced; photos stored at 1280px, JPEG quality 0.82.
- [ ] CompanyLogoLoader with a 15s timeout.
- [ ] `SiteAuditBackgroundUpload.start` uploads; offline work queues in `SiteAuditOfflineStore`.
- [ ] Image sizes: display 1200, upload 1280, PDF 720.
- [ ] Timestamp watermark "dd MMM yyyy HH:mm:ss": white bold text on a 25% black rounded box at bottom-left.
- [x] PDF of a saved audit (wave 7 slice 2; known issue #77):
  - drawn from `siteAuditReportInput` / `siteAuditReportLayout` ops (Android: `LayoutOpRenderer` / `LayoutOpPdf`)
  - Helvetica widths (`siteAuditReportTextWidth`; Android's sans-serif fitted to them); footer "Page n of N"
  - photos that fail to load become grey boxes; the `photosNotDrawnNotice` text waits for P130 (f)

#### Personal site audits (`SiteAudit/PersonalSiteAuditViews.swift`)
Opens from SiteAuditView:435 (`showingPersonal` sheet). Owner only: `canViewPersonalSiteAudit`.

- [x] List ("Personal"; Done): *(Android: wave 7 slice 1, the create button opens Create Personal Site Audit; known issue #78)*
  - note `PERSONAL_SITE_AUDIT_PRIVATE_NOTE`
  - "Create Personal Site Audit" button
  - live `personalSiteAudits` where ownerUserId == uid
  - "Loading…" / "No personal site audits yet."
  - rows are OvertimeTile with title `personalSiteAuditTitle`
- [x] Detail: *(Android: header and Share PDF ("Making PDF…", `personalSiteAuditPdfRows` through `AuditCopyPdf`) done in wave 7 slice 1; photos on the page since branch `ki78-personal-audit-photos`: the PDF's fetch (`fetchAuditPhoto`) after `openableStoredFileRefs`, fetched when on screen, two at a time, eight held; a failed or refused photo says "This photo could not be read." where iOS draws nothing, known issue #78 (8))*
  - header line
  - "Share PDF" (shows "Making PDF…") via `PersonalSiteAuditPDF.makeData` → share sheet
  - photos loaded with `payeClaimStoredFileData` *(Android: `fetchAuditPhoto` through `StoredFileFetcher`, the fetch the shared PDF uses)*
- [ ] Create form: *(Android: wave 7 slice 1 has every field with its counter, photo cards ("Taken" shows the day only) and Take photo / Photo library; no type grid until P130 (b), no `jpegDataFittingUploadLimit` shrink (P92); known issue #78)*
  - type grid
  - Job number ("e.g. J-1042"), Job name, Title, Author (read-only), Date, each with a counter
  - photo cards: "Taken d MMM yyyy, HH:mm", Title, Location, Comments, Remove
  - Take photo / Photo library (`photoPrepareRefusal`, `jpegDataFittingUploadLimit`)
- [x] Save (online only): *(Android: wave 7 slice 1, `PersonalSiteAuditEditor`; the photos are deleted where `fileDeletePermission` allows)*
  - validate with `personalSiteAuditValidationError` and `siteAuditFieldLimitError`
  - upload "Uploading photo i of n" (`uploadPersonalSiteAuditPhoto`, `siteAuditPhotoObjectPath`)
  - "Saving audit": `personalSiteAuditWriteFields` with setData
  - on failure, delete the photos already uploaded

#### Health & Safety hub (`ProjectHealthSafetyView.swift`)
Opens from the H&S tile; everyone sees it. Manager vs operative is decided only by `userStore.isOperativeMode()`.

- [ ] Loading:
  - `loadHealthSafetyData` reads the `settings` documents (`healthSafetyDocumentIds`)
  - an empty library is seeded with `ToolboxTalkLibrary.bundledTalks()` and saved
  - otherwise missing bundled talks are shown but not saved
- [ ] Saving:
  - `saveHealthSafetyData(fields:removedIds:signatureRemovals:)`
  - on failure: reload, then "Your change was not saved. {reason} Try again."
- [ ] Custom HSNavBar "Health & Safety" with subtitle "job · site"; the system nav bar is hidden.
- [ ] Navy PPNavyPageTitle: eyebrow "job · Project/Small Work", title siteName, shield tile.
- [ ] HSSegmented tabs:
  - manager: Hub / Library / Tracking (pending count) / RAMS (count) / Other (count)
  - operative: Toolbox (my pending count) / RAMS / Other
- [ ] Loading overlay "Loading H&S...". A single alert titled "Health & Safety" for errors and reminder results.

#### H&S manager Hub tab (`ProjectHealthSafetyView.swift`)
- [ ] Blue "Manager access" card: "Add, edit, issue & track all H&S records".
- [ ] "My toolbox talks": 3 shown with "See all"; empty "Nothing to sign" with "Issue a talk".
- [ ] "This project" 2x2 HSStatTile grid: Talks issued, Awaiting signatures, RAMS documents, Scheduled talks.
- [ ] Quick actions:
  - Issue a toolbox talk
  - Upload a toolbox talk
  - Upload RAMS
  - Add H&S document ("Safe isolation, COSHH, permits and more")
  - Scheduled toolbox talks (with badge)

#### H&S Library tab (`ProjectHealthSafetyView.swift`)
- [ ] Search "Search {max(n,100)}+ talks…".
- [ ] Trade chips: All, General, each trade, "My uploads".
- [ ] "Download blank template" (HSTalkPDFBuilder → share sheet) and "Upload your own".
- [ ] Talks grouped in a preferred trade order; HSLibraryRow has open and issue actions.
- [ ] Empty: "No talks found".

#### H&S Tracking tab (`ProjectHealthSafetyView.swift`)
- [ ] HSSignOffHero "All sent RAMS & talks".
- [ ] "Assigned to me" section.
- [ ] "Issued talks" as HSTalkCard with Open, which goes to Sign-off tracking.
- [ ] Empty: "Nothing sent yet".
- [ ] A talk is overdue once its week start (org zone) + 7 days has passed.
- [ ] Issue status comes from `healthSafetyIssueStatus`.

#### H&S RAMS and Other tabs (`ProjectHealthSafetyView.swift`)
- [ ] Search fields.
- [ ] "Upload RAMS" / "Add trade / site doc" buttons, non-operatives only.
- [ ] Rows: title, "trade · vN", "Uploaded d", status badge, HSRowFileButton (View, or "No file").
- [ ] Empty states for both tabs.

#### H&S operative Toolbox tab (`ProjectHealthSafetyView.swift`)
- [ ] Banner "N toolbox talks to sign".
- [ ] Week chips.
- [ ] "Your talks": "Open to sign" or "View signed".
- [ ] Empty: "No talks this week".

#### H&S writes and notifications (`ProjectHealthSafetyView.swift`)
- [ ] `issueTalk`, then `notifyToolboxTalkIssued`.
- [ ] `addUploadedTalk`: `uploadHealthSafetyFile` to the talks folder, id prefixed TBT-UP-.
- [ ] `signTalk`:
  - per signer, `saveHealthSafetySignature` (`healthSafetySignatureWriteFields`), then persist ["issues"]
  - offline: `queueHealthSafetySignature` (Firestore's own write queue) plus `PendingToolboxSignatureStore`, with the `PendingToolboxSignatureRules` overlay and "Signed — will sync when online"
  - other messages: "Connect to the internet to sign. Your signature was not saved."; a lost offline signature asks the user to sign again
- [ ] `sendReminder`:
  - stamps reminderSentAt
  - recipients from `toolboxTalkRecipients`
  - AppNotification `hsToolboxReminder`, title "Toolbox Talk Reminder", body "{title} is still awaiting your signature." (relatedKey `notificationRelatedIdFor`)
- [ ] Remove issue; add and remove recipients.
- [ ] `addRams` is auto-issued to live recipients; also `issueRams` and `addOtherDoc`.
- [ ] Live recipients = manager site bookings plus labour bookings on the job.

#### Issue Toolbox Talk (`ProjectHealthSafetyView.swift`, HSIssueTalkSheet)
- [ ] Selected talk card, with a "View Library" picker (search and trade chips).
- [ ] Collapsible graphical date picker.
- [ ] "Choose recipients":
  - trade chips All / Live / each trade
  - "Search operative"
  - "Select all in trade"
  - eligible users: active, and operative, manager, admin or super admin
- [ ] "Names Selected Recipients" chips.
- [ ] Teal "Issue to N operatives", disabled when the selection is invalid.

#### Toolbox Talk detail (`ProjectHealthSafetyView.swift`, HSToolboxTalkDetailView)
- [ ] Badge "Library · id" or "Your upload · id".
- [ ] Purpose, or "About this talk"; Key points.
- [ ] Buttons: Issue; Download (PDF), or "Preview / download original file" for uploads.
- [ ] Ellipsis menu with a file report option.

#### Scheduled talks (`ProjectHealthSafetyView.swift`)
- [ ] HSScheduledTalksView: title "Scheduled Toolbox Talks"; empty "No scheduled toolbox talks."
- [ ] HSScheduledTalkDetailView ("Scheduled Talk"):
  - summary
  - Recipients list with remove
  - Add Recipients: trade chips and "Search users in organization", then "Add Selected Recipients"
  - destructive "Cancel Toolbox Talk"
- [ ] HSAddRecipientsSheet: "Add Recipients", "Filter recipients by trade", "Add N recipients".

#### Sign-off tracking (`ProjectHealthSafetyView.swift`, HSTrackIssueView ~2816)
- [ ] Title "Sign-off tracking"; Close; destructive "Remove" (removes the issue, then dismisses).
- [ ] HSSignOffHero showing signed / total and the talk title (or "RAMS").
- [ ] "Signed n" section:
  - HSOperativeRow: name (else email, else uid), trade, "Signed {dateLine} {timeLine}"
  - empty card: "No signatures yet."
- [ ] "Awaiting n" section, only if any are pending.
- [ ] Actions (HSActionRow):
  - "View signed toolbox talk" (blue) — subtitle "Open the custom talk signature sheet" for uploads, or "Preview or download the signed talk PDF"
  - "Send to further operatives" (teal) — "Add more people to this issue"
  - "Remind pending" (amber) — "Notify people who have not signed yet"

#### Sign and signed talk views (`ProjectHealthSafetyView.swift`, `HSHealthSafetyDocuments.swift`)
- [ ] HSSignTalkView ("Sign Toolbox Talk"):
  - Key control points
  - HSSignaturePad (PencilKit; HSStrokeSignaturePad in HSComponents:1000)
  - "Submit signature", which produces a base64 PNG
- [ ] HSSignedTalkView ("Signed Talk"): "Signed by X at {date} {time}". The PDF comes from HSSignedTalkPDFBuilder.
- [ ] HSCustomSignedTalkView ("Signed toolbox talk", Close; `HSHealthSafetyDocuments.swift`:392):
  - title, trade, purpose, "W/C {date}", signature rows "date · time"
  - "Preview signature PDF" (blue filled) and "Download / share PDF" (ghost)

#### Upload sheets (`ProjectHealthSafetyView.swift`)
- [ ] HSUploadTalkSheet ("Upload Toolbox Talk"): PDF only; Talk title, Trade menu, description; "Save to library".
- [ ] HSRamsUploadSheet:
  - "Document title", "Trade / area", "Review date"
  - "Publish RAMS"
  - accepts `workFileContentTypes`
- [ ] HSOtherDocumentUploadSheet ("Add H&S Document"):
  - Category trade / site_wide
  - toggle "Issuable to client"
  - "Save document"

#### RAMS and H&S document detail (`HSHealthSafetyDocuments.swift`)
- [ ] HSRamsDocumentDetailView (:89, "RAMS", Close):
  - title and file name (fallback "RAMS document")
  - uppercase label/value spec rows
  - "Preview RAMS" (blue filled; long-press opens the file report menu)
  - "Download / share" (ghost)
  - "Send for signatures" (teal filled)
  - toolbar "More" FileReportMenuButton
- [ ] HSOtherDocumentDetailView (:250, "H&S document", Close): same pattern as the RAMS detail.
- [ ] HSRowFileButton (:30): "View", or a disabled "No file".
- [ ] HSDocumentPreviewItem: wraps a document for preview.

#### H&S design tokens (`HSTheme.swift`, `HSComponents.swift`)
- [ ] Colours, each light / dark:

  | Token | Light | Dark |
  |---|---|---|
  | bg | #F4F6FA | #0B1017 |
  | card | #FFFFFF | #151C26 |
  | line | #E6EBF2 | #252F3D |
  | fill | #EFF2F7 | #1B2430 |
  | ink | #0E1726 | #F2F5F9 |
  | slate | #667488 | #9AA7B8 |
  | blue | #2F6BFF | #6B95FF |
  | navy | #12233C | #0D1622 |
  | teal | #0FAE9E | #2BD3C1 |
  | green | #12A46A | #2ED18D |
  | amber | #E08A1E | #F2AE45 |
  | red | #E2493F | #FF6F63 |
  | violet | #6D5AE6 | #9585F5 |

- [ ] Tinted backgrounds, light / dark:
  - greenBg #E3F6ED / #12321F
  - amberBg #FDF3E3 / #382A12
  - redBg #FCEBEA / #3A1E1B
  - blueBg #E9F0FF / #16244A
  - tealBg #E2F6F4 / #0E3230
- [ ] Gradients: heroBlue, heroTeal, heroNavy.
- [ ] HSMetric:
  - screenPad 18, cardRadius 20, cardPad 16
  - rowGap 10, sectionGapTop 22, sectionGapBot 10
  - controlRadius 14, tileRadius 12, minTap 44
- [ ] HSFont:
  - screenTitle 20 bold; heroTitle 24 bold; heroSub 13 medium
  - sectionLabel 11.5 bold; cardTitle 16 semibold; body 14; meta 12.5 medium
  - badge 11 bold; stat 28 heavy; statLabel 12 medium
  - button 16 bold; buttonSm 13.5 bold
- [ ] Haptics: notification, light impact and rigid impact generators.
- [ ] Components to match one-to-one: HSSectionHeader, HSBadge, HSIconTile, HSFilledButton (tone), HSGhostButton, HSPillButton, HSNavBar, HSContextHero, HSSegmented, HSStatTile, HSTalkCard, HSLibraryRow, HSActionRow, HSSignOffHero, HSOperativeRow (signed / pending), HSRowGroup, HSDivider, HSSearchField, HSChipRow, HSEmptyState, HSBottomBar, HSStrokeSignaturePad.

## D5. Users, operatives, qualifications, annual leave

All paths are under `/Users/farnienel/Developer/project-planner-ios/Project Planner/Views/`. "Swift-only" means the logic lives in the Swift code, not in the CanonicalBusinessEngine (JS rulebook) or its wrappers. Under hard rule 3 it is never copied into Kotlin: it goes to Part C as a web proposal.

---

#### Manage Users page (`ManageUsersView.swift`)
Opened from: Home (`ManageUsersPushedFromHome`, ~L5122) and the Settings hub, as a pushed page. Admins see the full screen. A non-admin with `CanonicalBusinessEngine.canManageOperatives(permissionSubject)` sees "Manage Operatives" mode. Everyone else sees access denied.
- [ ] While `needsProfileBeforeManageUsersGate`: spinner with "Loading profile…".
- [ ] Access denied view: `lock.shield.fill` icon, text "Only users with admin access can manage users...".
- [ ] Org has no users: "No Users Yet" plus an "Add First User" button (online only).
- [ ] Nav: inline title "Manage Users" ("Manage Operatives" in operative mode), `ppNavyNavigationBar`. Toolbar "Add" is white semibold, disabled offline, and opens `AddUserView(mode: .admin)` as a sheet. Reload users on dismiss. No Add in operatives mode.
- [ ] Navy header (~L468): `PPOverviewTitle` with eyebrow Administrators/Managers/Operatives, count = `filteredUsers.count`, countLabel = segment title lowercased.
- [ ] Role segment capsule Admins / Managers / Operatives. Selected: white bg, navy text. Unselected: white at 0.82.
- [ ] Status chips `UserRosterSegment.allCases` (Active / Inactive / Pending), each with a count badge, radius 12, selected white.
- [ ] Search field: `onNavyFill`, radius 14, placeholder "Search admins/managers/operatives by name", xmark clear button.
- [ ] Changing tab resets the segment to Active and clears search.
- [ ] Operatives mode shows only operatives, with the search field above the chips.
- [ ] Admin-only notices (orange 0.12 bg, radius 10). Each name is a blue button that opens EditUserView directly:
  - [ ] `AnnualLeaveApproval.usersMissingLineManager`: "N people need a line manager for timesheet and annual leave approval."
  - [x] `PayRateRequiredRulebook.usersMissingPayRate`, only once the privatePay overlay is ready (`PayEditorLoadGate`): "N self-employed people need a pay rate" plus `payRateRequiredMessage`. *(Android branch `a55-pay-rate-notice`: wrappers `usersMissingPayRate`, `payRateRequiredMessage` (`PeopleRules.kt`) and `overlayPayProfiles` (`AccountRules.kt`, the list form of `overlayPayProfile`); `PayRateNoticeBuilder` and `PeopleData`. Admins only, as iOS `hasAdminAccess`; the active people on the lists; banknote icon (`Payments`), `PPInk` words on the orange 0.12 tint, between the line manager and partly saved user type notices. While `privatePay` is on, the pay profiles come from `RosterPayOverlay` (`securitySwitchOn`, `payProfileReadPlan`, `parsePayProfileDocument`; the reader the Payrun Snapshot uses, moved out of `PayrunSnapshotData`), laid over each stored users document and read back by `parseUserDocument`. Differs from iOS: (1) nothing shows until the whole overlay is read from the server, and nothing at all when it cannot be read (offline, refused), where iOS lists everyone except the people whose own read failed (a Swift filter on `rosterPayFailedIds`, not copied); (2) the names are not buttons (Edit user is not built), as on the other notices; (3) no fallback text when the rulebook has no answer: "Couldn't load the rules — try again" in the notice.)*
  - [x] `accountTypeSyncState` / `accountTypeOutOfSyncMessage`. *(Android branch `feature-account-type-sync-notice`: `AccountTypeSyncRules.kt` wrappers `accountTypeSyncState`, `accountTypeSyncStates`, `accountTypeOutOfSyncMessage`; the active people on the lists against the organisation's `members` map, admins only, between the line manager and user level notices. Names are not buttons yet (Edit user is not built), and iOS's same-email `members` key swap is Swift-only, not copied: known issue #107, P165.)*
  - [ ] `RulebookRosterLists.usersMissingLevel`: "N people have no user level" plus `missingLevelMessage`.
- [ ] Offline label with a `wifi.slash` icon.
- [ ] List header: uppercase role title plus "N people".
- [ ] List pipeline: `rosterList(tab)`, then `GhostRulebook.listed(claimedEmails:)`, then segment filter, then `ManageOperativesSearch.matches` / `sorted` (Swift-only).
- [ ] Empty card with a query: "No matches for “q”" and "Try another spelling...". Without a query: "No {segment} {role}", with different admin and non-admin copy.
- [ ] Row tap opens the `UserProfileSummaryView` sheet, only when `isStoredUserDocument`.
- [ ] Context menu "Delete", shown when `canDeleteUser` and online. It opens the alert "Delete User", whose copy includes booking counts (Swift-only): manager bookings are reassigned to the super admin; operative bookings are deleted via `labourBookingIds`. Then `deleteUser`.
- [ ] Alerts: "Deleted" (`deleteNotice`), "Could not delete", "Check your email" (`selfEmailChangeNotice`).
- [ ] Deep link: `WorkCatalogueDeepLink.pendingEditUserId` / `userToHighlight` opens EditUserView directly.

#### Manage user row (`ManageUsersView.swift` ~L998, `ManageUserRowView`)
Used in the Manage Users list.
- [ ] Avatar: 46pt circle with a family gradient (operative `.sites`, admin `.people`, otherwise `.plan`). Initials fall back to the email prefix.
- [ ] Name in semibold. Below it, the email, or the ghost badge for ghosts.
- [ ] Trailing key button (purple bg) sends a password reset via `userStore.sendPasswordResetEmail`. Shown when `passwordSet`; for another super admin only when the viewer is super admin.
- [ ] Trailing `envelope.badge.fill` button (admins; pending manager or operative with an email) resends the sign-up email. It writes a new `invitations` doc (`InvitationDocument`), calls `closeEarlierInvitations`, then `sendSignUpEmailWithVerification`. Alert "Email" with a success or failure message.
- [ ] Badge flow (11.5pt semibold, radius 8):
  - Role: Administrator `#E11D48` on `#FDECF1`; Manager blue; Operative `#15A34A` on `#E9F9EF`.
  - Trade: custom trade, or a preset other than "Other"; grey, bordered.
  - Ghost badge.
  - Status: Inactive; Pending invite `#E08600` on `#FFF5E6`; Verified.
  - On the Managers tab, an "Admin" badge goes first for admins.
  - Badge choice and colours are Swift-only.

#### Edit User sheet (`ManageUsersView.swift` ~L1555, `EditUserView`)
Opened from: Manage Users notices, deep links, and the "Edit profile" button in UserProfileSummaryView (gated by `canOpenEditProfile`). Shown as a NavigationStack sheet.
- [ ] Title "Edit operative" or "Edit user".
- [ ] Toolbar: Cancel capsule; Save capsule, blue when `hasChanges`.
- [ ] Bottom safe-area footer: red blocking message plus a full-width Save. Save is disabled while updating, with no changes, when the line manager is blocked, offline, or while the pay record is loading.
- [ ] Banners: offline; account type out of sync (orange); "Loading pay…" (privatePay).
- [ ] Header: 84pt photo or initials (gradient `#7F77DD` to `#534AB7`).
  - [ ] Camera button opens a confirmationDialog: Take Photo / Photo Library, then `updateUserProfilePhoto`.
  - [ ] Chips: role, Verified or Pending, Active or Inactive.
- [ ] "User details" section:
  - [ ] Name edit row, disabled unless `canEditName`. Note "The name {org} uses for them..." or `memberNameRefusedMessage`.
  - [ ] Email and mobile fields; hidden for ghosts.
  - [ ] For ghosts, an "App access" row.
  - [ ] Last active: `LastActiveText`, format "d MMM yyyy 'at' HH:mm" in org timezone. Admins only; others see "—".
  - [ ] Employment type: a Menu when `canChangePay`, otherwise static text. Hidden for ghosts or when `!canViewPay(.profile)`.
  - [ ] Employment date: `employmentEffectiveLabel`.
- [ ] Role setup card (Operative / Manager / Administrator / Super Admin):
  - [ ] Line manager row opens `LineManagersMultiSelectSheet`. Locked by `LineManagerRulebook` `canChangeLineManager`, with `lineManagerLockedMessage`.
  - [ ] Day rate row (`sterlingsign`, coral) with `payBasisSaveNote`. PAYE warning alert.
  - [ ] Trade Menu from `StaffTradeType.pickerCases`, plus "Enter trade name".
  - [ ] "Previous day rates" list (live listener `operativeDayRateHistory`).
  - [ ] Qualifications nav row: `ensureOperativeProfileForAppUser`, then `OperativeQualificationsEditorView(.manageQualifications)`.
- [ ] "Annual leave allowance" toggle with `annualLeaveAllowanceCopy`.
- [ ] Annual leave section:
  - [ ] `AnnualLeaveEntitlementEditor` (form style).
  - [ ] "Remaining this leave year" or "Counting leave…" (`AnnualLeavePolicy.usageSummary`), plus an adjust note.
  - [ ] Start date row (admins) with Set / Clear.
- [ ] Employment & timesheets section: VAT and UTR `SensitiveField` rows, or `HeldByAdmin` for non-admins.
- [ ] Account status: Active toggle (admins; not on a super admin).
- [ ] Permissions:
  - [ ] Super admin: locked card with two disabled toggles that are on, plus `SUPER_ADMIN_SELF_MANAGE_MESSAGE`.
  - [ ] Viewer without permission: text only.
  - [ ] Manager viewing an operative: only materials and siteAudit.
  - [ ] Otherwise: `permissionToggleRows(level, mode: .edit, viewerIsSubject)`. Icon map at ~L4314; help notes per row. Tapping a locked row shows alert "Admin Access" with `adminLockedPermissionMessage`.
- [ ] Line manager validation text above the Account actions.
- [ ] Account actions (`AccountActionButton` rows):
  - [ ] Send password reset / Resend sign-up (verification code) / Resend verification email, with explanatory text.
  - [ ] Change Super Admin (crown icon): picker of active admins with `passwordSet`, confirm alert, then `transferSuperAdmin`.
  - [ ] "Annual leave report": opens `HolidayReportView`.
  - [ ] Give app access: `GhostRulebook.canUpgrade`, `ghostUpgradeLabel` / help. Sheet with an email field and "Send invitation", then `giveGhostAppAccess`.
  - [ ] Change user type: opens the sheet below.
  - [ ] Deactivate / Reactivate (amber, confirm alert).
  - [ ] Delete user (red, confirm alert).
- [ ] Save flow (`saveChanges` ~L4411). Checks run in this order:
  1. Line manager lock (`lineManagerChanged`).
  2. `AnnualLeaveApproval.lineManagerRequiredError`.
  3. `PayRateRequiredRulebook` `payRateRequiredError`.
  4. `leaveYearMonthsError`.
  5. Confirm alert when turning self-book off.
  6. Employment type confirm alert, then an effective-date sheet: Today / Tomorrow / pick a date, with "Use this date".
  7. Email validity (Swift-only regex).
  8. Day rate effective-date confirmationDialog: Today / Tomorrow.
- [ ] Persist (`runPersistUserEdits`), writes in this order:
  - `updateUserPermissions` (`UserPermissionsDraftMerge`; materials and siteAudit forced on for staff (Swift-only `staffMaterialsAlwaysOn`); manager=true unless admin or operative).
  - `changeAccountType` repair.
  - `updateUserActiveStatus`.
  - `updateOperativeProfileFields`.
  - `updateManagerDayRate`.
  - `updateUserStaffTrade` (validation "Please choose a trade type...").
  - `updateUserEmploymentType`.
  - `updateUserEmploymentStartDate`.
  - `updateUserAnnualLeaveEnabled`.
  - `updateUserAnnualLeaveEntitlement` (`fieldsToWrite`, `applyRemainingOverride`).
  - `updateUserBillingProfile`.
  - `updateUserIdentityProfile`.
  Dismiss only if every write succeeds; otherwise alert "Could Not Save".

#### Change user type sheet (`ManageUsersView.swift` ~L2795)
Opened from: Edit User, Account actions. Admins only.
- [ ] Segmented Picker of `ManagedAccountKind`.
- [ ] Manager toggles: operatives, annualLeaveSelfBook, weeklyReports (if listed), dailyOverview, subContractors, qualifications, projects, smallWorks. Labels and help from `permissionToggleText`.
- [ ] Admin: self-book toggle plus "Other administrator permissions are granted automatically."
- [ ] Operative: materials and siteAudit toggles.
- [ ] "Apply" is disabled when nothing changes.
- [ ] Promoting to admin shows the overlay "Make this user an administrator?".
- [ ] Writes `accountTypePermissions` / `accountTypeWritePermissions`, then `userStore.changeAccountType`.

#### Operative search (`ManageOperativesSearch.swift`), Swift-only
- [ ] Every query token must match (AND) one of: first name, surname, full name, email, mobile.
- [ ] Rank 0: full or first name starts with the query. 1: surname starts with it. 2: full name contains it. 3: email starts with it. 4: email contains it. 5: anything else.
- [ ] Sort by rank, then by name.

#### Profile chrome (`ManageUserProfileChrome.swift`)
- [ ] Tokens: `primaryBlue`; chip colours with light and dark RGB; `cardCornerRadius` 18; icon chip 34pt, radius 9; avatar gradient.
- [ ] `ManageUserSectionTitle`: 11pt semibold, uppercase, tracking 0.4. `ManageUserCard`: 0.5pt border.
- [ ] Rows: DetailStatic, DetailTextField, NameEdit, Chevron.
- [ ] DayRateEdit: "Day rate", placeholder "Leave blank if not set", decimal keyboard.
- [ ] PermissionToggleRow: 13pt semibold title, 11pt subtitle, toggle scaled 0.86, opacity 0.55 when disabled.
- [ ] ExpandablePermissionToggleRow: tapping the title rotates a chevron and expands the description. A disabled row has a tap overlay.
- [ ] NavigationSubtitleRow.
- [ ] AccountActionButton: radius 14, title and subtitle, border colour, optional chevron.

#### Add User wizard (`AddUserView.swift`, chrome in `PPDesign/PPAddUserComponents.swift`)
Opened from: Manage Users "Add" / "Add First User" (`.admin`) and Operatives "+" (`.managerAddingOperative`). `startAsGhost` init option.
- [ ] Sheet style `ppAddUserSheet` (top radius 28).
- [ ] Navy backdrop header: "Cancel" pill, "Add new user", "Step N of 4".
- [ ] `PPUserPreviewCard`: placeholder "New user" / "Choose an account type to start". Chips for type, employment, trade, "Line manager: …". Ghost label.
- [ ] On review, `PPStatRow`: Account type; Modules "x of y"; Annual leave days or "Off".
- [ ] `PPStepTracker`: Type / Details / Access / Review.
- [ ] Step 1, Account type:
  - [ ] Ghost toggle card, shown when `GhostRulebook.canCreateGhost` and the `SecuritySwitchContext.ghostAccounts` switch is on. Includes a DisclosureGroup "What is a ghost account?".
  - [ ] Three cards with a radio check: Administrator (shield), Manager (briefcase), Operative (wrench).
  - [ ] Selecting a type reseeds permissions (`AddUserPermissionSeeding`) and leave defaults, and applies `LineManagerRulebook.selectionChanged` / `lineManagerSelectionAfterLevelChange`.
- [ ] Step 2, Details:
  - [ ] First Name, Surname, Email, Mobile. Email and mobile hidden for ghosts (`ghostAddFormRows`).
  - [ ] Employment pills (`EmploymentType`).
  - [ ] "Trade type *" card (`StaffTradeTypeFormSection`, card style) for operatives and managers.
  - [ ] "Day rate *" or "(optional)" with `payRateRequiredMessage`.
  - [ ] VAT / UTR when `canViewSensitiveProfile("")`, max length `sensitiveValueMax` 20.
  - [ ] `PPInfoBox` timesheets note (admin mode).
  - [ ] Ghost: pay basis pills Day / Hourly, plus `ghostRateRequiredMessage`.
  - [ ] Line manager(s) card: dashed "Choose line manager" button or a chip; footnote required/optional; `PPErrorCallout` with `lineManagerRequiredError`. Disabled by `canChangeLineManager(isCreate:)`.
- [ ] Step 3, Access:
  - [ ] Operative info box.
  - [ ] `PPFormSectionLabel` "Modules", then `PPToggleRow` from `permissionToggleRows(mode: .add)`. Locked-on rows show an "Included" lock capsule.
  - [ ] Ghost explanatory text.
  - [ ] Annual leave allowance toggle, its copy, and `AnnualLeaveEntitlementEditor` in `.card` style.
- [ ] Step 4, Review:
  - [ ] Rows: Type, Name, Email, Employment type, Mobile, Line manager, Day/Hourly rate, Trade, Annual leave.
  - [ ] Permissions summary: "Can access" / "Can't access" chips (`mode: .summary`, `PPAccessChip` in `PPWrapLayout`).
- [ ] Footer `PPWizardBottomBar`:
  - [ ] Back button (well style).
  - [ ] Primary button: "Next: details" / "Next: access" / "Next: review" / "Create User" (envelope) / "Add ghost" (`person.fill.badge.plus`). Disabled state shows the reason as its title.
  - [ ] Height ≥52, radius 15. Gradient when enabled, well when disabled.
  - [ ] Offline label; refusal callout.
- [ ] `canProceed` for step 2: names present, email regex (Swift-only), trade valid, line manager valid. For ghosts, `ghostCreateError`.
- [ ] `createUser` checks, in order:
  1. Operative-mode level/permission combination refusal.
  2. Rate error.
  3. `leaveYearMonthsError`.
  4. `DuplicateNameRulebook` `usersWithSameName`: alert using `duplicateNameWarningTitle` / Cancel / Confirm labels and `sameNamePersonContactLabel`.
  5. `inviteEmailClaimInput` / `inviteEmailHasLiveClaim`: "A user with the email address ... already exists".
  6. `RulebookRosterLists.requireInviteLevel` / `inviteHasNoLevel`.
- [ ] Then `userStore.inviteUser(... permissionsWriteMap, timesheetsEnabled: defaultTimesheetsEnabled)`, which writes the `invitations` doc and sends the invite email. For operatives, also `notifyOperativeInvited`.
- [ ] Ghost path: `userStore.createGhost(ghostCreateWrites)`.
- [ ] Success view: checkmark, "User Created Successfully!". If the email failed, red `lastInviteEmailProblem` text. Ghost-specific copy. "Done" button.

#### Add-user design tokens (`PPDesign/PPAddUserComponents.swift`)
- [ ] Colours (light / dark):
  - headerMuted `93A1BC`
  - selected `2F6FE0` / `5A8BFF`
  - stepDone `3B7BF0`
  - includedInk `0B6B47` / `5FD8B4`; includedBg `EAF7F1` / `123A2C`
  - errorInk `9F1C22`; errorBg `FDECEC`; errorBorder `F4B4B7`; errorIcon `E5484D`
  - infoBg `EEF4FF` / `16284A`
  - field `F6F8FC` / `1C1C1E`
- [ ] `ppFormCard`: radius 18, error border 1.5pt.
- [ ] `ppFormField`: radius 12, min height 44.
- [ ] `PPFormSectionLabel`: caption semibold, uppercase, tracking 0.8.
- [ ] `PPToggleRow` icon tile: `.plan` family when on, `.system` when off.

#### Managers tab (`ManagersView.swift`)
Opened from: a tab page (navigation bar hidden). Read-only list; no add or delete.
- [ ] Navy header: back circle (posts `goBackToPreviousTab`), title "Managers", filter circle.
- [ ] Filter circle opens `ManagerFilterOptionsView`: Form "Filter By" picker (First Name / Surname / Email / Mobile Number), a search TextField, "Done".
- [ ] Stat tiles Active / Inactive / Pending invite; the current segment's tile is highlighted.
- [ ] Segment capsule using `OperativeTabButton`.
- [ ] List: `rosterList(.managers)` through `GhostRulebook.listed`.
- [ ] Filter bar "Filter: X - text" with "Clear".
- [ ] Loading: "Loading managers...".
- [ ] Empty: "No Managers Added Yet" / "No Active/Inactive/Pending Managers".
- [ ] `ManagerUserRowView`: avatar (`.people`, or `.system` when inactive); name plus a green "Admin" pill; email; trade; phone; segment pill (orange / green / red).
- [ ] Row tap opens `UserProfileSummaryView`.
- [ ] Filtering is Swift-only.

#### Create Manager (legacy) (`CreateManagerView.swift`)
- [ ] Form titled "New Manager" / "Create New Manager".
- [ ] Fields: First, Last, Email, Mobile (required, marked *), trade, Department, Notes.
- [ ] Saves with `operativeStore.addManager`, then `notifyManagerCreated`. Errors shown inline.
- [ ] Probably unused; check before porting.

#### Manage Operatives page (`OperativesView.swift`)
Opened from: the Operatives entry for users with `canViewOperatives` / `canManageOperatives`.
- [ ] Title "Manage Operatives". Toolbar: back circle; "+" opens `AddUserView(.managerAddingOperative)`; filter opens `OperativeFilterOptionsView`.
- [ ] Filter sheet: list of `pickerCases` (First Name / Surname / Email / Start Date / Qualifications / Day Rate) with a checkmark on the selected one, plus search text.
- [ ] Navy header: stat tiles, segment (`OperativeTabButton`, capsule height 34), live search "Search operatives by name".
- [ ] Pending segment lists `OperativeUserRowView`. Active / Inactive segments only list users with an operative row.
- [ ] Swipe action "Delete" (red) opens alert "Delete Operative" with the booking count, then `operativeStore.deleteOperative`. "Deleted" notice alert afterwards.
- [ ] Row tap opens `UserProfileSummaryView`.
- [ ] Row pills: ghost badge (grey), Pending (orange), Inactive (red).
- [ ] Legacy views in the same file:
  - [ ] EditOperativeView: Form sections Personal Info / Qualifications / Additional Info; `payRateChangeWrites`; `recordOperativeDayRateChange`.
  - [ ] FinishOperativeSetupView, FilterOptionsView, PendingUserRowView, OperativeDetailRowView.
  - [ ] All Swift-only legacy views: never ported (owner decision D3; any rule in them goes to Part C).

#### Qualifications editor (`OperativeQualificationsEditorView.swift`)
Opened from: Edit User "Qualifications" (`.manageQualifications`) and the My Qualifications tab (`.myQualifications`).
- [ ] Manage mode: title "Qualifications"; Cancel / Save, both dismiss.
- [ ] Mine mode: "+" to add; Cancel reverts, Done dismisses; Save keeps the screen open.
- [ ] Filter toolbar button opens a "Filter list" sheet with search.
- [ ] Section title "Current qualifications" (manage) or "My qualifications" (mine). Separate empty-state copy for each.
- [ ] Each row:
  - [ ] `graduationcap` tile, name, check/circle toggle.
  - [ ] Expiry segmented control No / Yes, with a DatePicker using the org calendar.
  - [ ] "Upload Certificate" via a file importer. Types: pdf, jpeg, png, heic, heif, webp. Gated by `uploadAllowed` / `uploadAllowedHint`; `StorageUploadPolicy` 10 MB limit.
  - [ ] States: "Ready to upload…"; "Certificate uploaded" with "View certificate" (`safeExternalURL`, `InAppRemoteDocumentViewer`, report context menu); "No certificate uploaded".
  - [ ] "Remove Certificate" in red.
- [ ] "Add qualifications" opens `AssignQualificationsPickerView` full-screen.
- [ ] Save:
  - [ ] `OperativeQualificationPatch.mergedWrite` / `changes`, then `patchOperativeQualificationMaps` (20 s `BoundedWait`).
  - [ ] `uploadQualificationDocument` (180 s timeout).
  - [ ] On timeout, `waitingForServerMessage`.
  - [ ] Then `refreshQualificationExpiryReminders`.

#### Qualifications management (`QualificationsManagementView.swift`)
Opened from: the Qualifications hub. Org mode only with `canManageOrganisationQualifications`.
- [ ] NavigationStack with a navy header. Segmented control "Organisation Qualifications" / "My Qualifications" (only when the user can manage); otherwise Mine only. Close xmark.
- [ ] Org mode:
  - [ ] "Add" opens `AddQualificationView`: name field; duplicate-name refusal (Swift-only); `addQualification`.
  - [ ] Empty card "No Qualifications Added Yet" with "Create New Qualification".
  - [ ] List: `QualificationLibraryBrowser`. Row opens `EditOrganisationQualificationView`: rename; "Delete" with a confirmationDialog; footer note.
- [ ] Mine mode:
  - [ ] Resolve the operative by email, or `ensureOperativeProfileForAppUser`.
  - [ ] Loading: "Loading your qualifications…".
  - [ ] Failure: `ContentUnavailableView` "Profile not linked".

#### Qualification library browser (`QualificationLibraryBrowser.swift`)
- [ ] Search field.
- [ ] Filter chips from `qualificationLibraryFilterChips`, labelled "label · count"; selected chip is blue.
- [ ] Ranking via `rankQualificationRecords`.
- [ ] Row: name plus `librarySubtitle`. Trailing: plus/check in toggle mode, checkmark when active, otherwise a chevron.
- [ ] Empty-state labels.

#### Assign qualifications picker (`AssignQualificationsPickerView.swift`)
- [ ] Nav title "Add qualifications", "Done".
- [ ] "Add" (if the user can manage) opens `AddQualificationView`.
- [ ] Already-assigned items are excluded. Hint text and empty texts.

#### Line managers multi-select (`LineManagersMultiSelectSheet.swift`)
Opened from: Edit User and the Add User wizard.
- [ ] Pink info box at the top.
- [ ] "No line manager" option, only when `LineManagerRulebook.allowsNoLineManager`. Selecting it dismisses the sheet.
- [ ] "Line managers" list from `LineManagerRulebook.candidates`. Initials circle uses `leaveTint`; selected rows get a leave-colour border.
- [ ] "Clear all" (red) opens a confirm alert.
- [ ] "Done" validates (error "Line manager required"). Swipe-to-dismiss is disabled (`interactiveDismissDisabled`).

#### User profile summary (`UserProfileSummaryView.swift`)
Opened from: row taps in Manage Users, Managers, and Operatives.
- [ ] Title "User profile", "Close".
- [ ] Header: 64pt avatar; name 20pt bold; chips (`userLevelLabel`, ghost badge or Verified/Pending, segment).
- [ ] "Edit profile" or "View full profile" (with a "View only" label), via `canOpenEditProfile`. Opens the EditUserView sheet.
- [ ] Details rows:
  - [ ] Email, Mobile, Last active, Trade, Employment.
  - [ ] Day or Hourly rate, only if `canViewPay(.profile)`; "Loading…" while privatePay loads.
  - [ ] Line manager summary (`LineManagerRulebook.summary`).
- [ ] Qualifications rows with expiry chips (expired red, expiring soon amber) and "View certificate".
- [ ] After the user is deleted: "User not found".

#### My profile figures card (`MyProfileFiguresCard.swift`)
Shown on the My Profile screen; data from `myProfileSummary`.
- [ ] Title "Your figures".
- [ ] "Annual leave this year": "X days left", "after N awaiting approval", or "Days taken this leave year: N". Tap opens HolidayView as a sheet.
- [ ] "Hours booked this week": "Mon–Sun, unpaid breaks taken off". Tap opens MyScheduleView.
- [ ] "Open tasks": "N overdue · N due this week". Tap opens TasksDetailView.
- [ ] "Qualifications": "None" or "x expired · y expiring soon". Tap opens OperativeQualificationsReadOnlyView.
- [ ] "Line manager(s)" list.
- [ ] Waits for bank holidays (5 s cap), employment, and adjustments before showing the leave figure.

#### Sensitive fields (`SensitiveFieldRow.swift`)
- [ ] `SensitiveFieldValue`: masked with `maskSensitiveValue`; Show / Hide; "Not set".
- [ ] Editor: Remove, then "Will be removed" with Undo. Hint "Saved: ••• — type to replace". Max length `sensitiveValueMax`.
- [ ] `HeldByAdmin` copy (`sensitiveHeldByAdminCopy`). `SensitiveExportToggle`.

#### Trade type section (`StaffTradeTypeFormSection.swift`)
- [ ] Form style: headline plus a menu picker "Select trade".
- [ ] Card style: amber wrench tile and a `chevron.up.chevron.down` indicator.
- [ ] "Other": text field "Enter trade type here" plus up to 6 suggestion chips from `TradeTypeInventory`.
- [ ] Valid when `StaffTradeType.isComplete`.

---

#### Annual leave (`HolidayView.swift`)
Opened from: the bottom tab (back button posts `goBackToPreviousTab`), or as a sheet (`presentedAsSheet`) from My profile figures.
- [ ] Loading: "Loading…" with "Retry". Sync error card.
- [ ] Navy title "Annual leave".
- [ ] Tabs "My leave" / "Team", only when `annualLeaveTeamTabVisible`. Team tab shows an amber badge with the count.
- [ ] My leave tab:
  - [x] Adjustments read error (red) replaces the balance.
  - [ ] Otherwise `AnnualLeaveBalanceHero` (pending caption "Yours awaiting") and `AnnualLeaveAdjustmentsCard` (`showAuthor: false`).
  - [ ] "Book time off": request copy vs self-book copy, from `AnnualLeaveSelfBookPolicy.canSelfBookAnnualLeave` / `usesAnnualLeaveRequestFlow`.
  - [ ] No-line-manager notice: `AnnualLeaveApproval.showsNoLineManagerNotice`.
  - [x] Month navigator. Legend, with a bank holiday load-error note.
  - [ ] Month grid, Monday first.
- [ ] Day cell tap behaviour:
  - [ ] Weekend or bank holiday: tooltip sheet (height 220).
  - [ ] Already booked: shows "Already booked"; for a half day, opens the half-day editor sheet.
  - [ ] Otherwise toggles selection as a full day.
  - [ ] Cell drawn with `AnnualLeaveDayFace`.
- [ ] Submit area:
  - [ ] `FlowDayChips` per picked day: Full / AM / PM toggle and an x.
  - [ ] Total and "Remaining after" (red when negative).
  - [ ] `validateProposedDaySlots` allowance violation shown with a red tint.
  - [ ] Submit button: `paperplane` / `checkmark` icon; label `leaveSubmitLabel` ("Submit" / "Submit request"); leave pink, grey when disabled.
- [ ] `submitHoliday`:
  - [ ] Overlap check.
  - [ ] `holidayStore.createRequests`. Status is pending for the operative/request flow, or approved with `approvedByUserId` for self-book.
  - [ ] `notifyHolidayRequestSubmittedWhenSynced`.
  - [ ] Success toast at the bottom (ink colour, 2.2 s).
- [ ] "Upcoming leave" list (`displaySpans`, `HolidayRowView`). Action "Remove" (self-book: `deleteBooking` after `AnnualLeaveRemoveBookingConfirm`) or "Request cancellation" (`requestCancellation` plus notify).
- [ ] "Your requests": pending, cancellation requested, and rejected future bookings.
- [ ] Team tab hero:
  - [ ] "TEAM · {leave year label}", away today.
  - [ ] Ring showing away out of people. "N soon" = next 14 days (Swift-only).
  - [ ] Tiles: Requests waiting / People / Days booked.
- [ ] "Waiting for you" cards (`AnnualLeaveApproval.decidableRequests` / `canDecide`):
  - [ ] Initials, trade, violet "Cancellation" tag, dates and day count, "Remaining after".
  - [ ] "Also off:" in amber (`conflictingApprovedOperatives`, Swift-only).
  - [ ] Left stripe: amber for requests, violet for cancellations.
  - [ ] Buttons, online only: Decline or "Keep Booking"; green Approve or "Approve Cancellation".
- [ ] Decline sheet with an optional reason.
- [ ] Decision writes:
  - [ ] Approve: `approveBooking`.
  - [ ] Approve cancellation: `deleteBooking` plus `notifyAnnualLeaveCancelledByManager`.
  - [ ] Reject: `rejectBooking`.
  - [ ] Keep booking: `refuseCancellation`.
  - [ ] Every decision then sends `notifyDecision` and `notifyAnnualLeavePeerManagers`.
- [ ] Team calendar ("Who is off, and when"):
  - [ ] Initials in cells. Two or more away uses manyAway blue. Pending days get a ring.
  - [ ] Tapping a day shows a summary: Full day / AM / PM, with a Pending or Approved pill.
  - [ ] Legend with `showsManyAway`.
- [ ] "Your team" list:
  - [ ] Search, Sort picker (`AnnualLeavePersonSort`), Trade picker.
  - [ ] Rows show "X of Y left" or days used. Tap opens `OperativeAnnualLeaveCalendarView`.
- [ ] Deep link: `AnnualLeaveDeepLinkContext`.
- [ ] `HalfDayHolidayBookingEditorSheet`: "Update booking", inline Duration picker, `validateTimeSlotIncreaseAgainstAllowance`.
- [ ] `HolidayRowView`:
  - [ ] Status text and colours: orange / green / red.
  - [ ] `PendingSyncIndicator`.
  - [x] Decision note via `parseHolidayDecisionNote`. *(Android `LeaveCard` on My leave, branch `fix-leave-bank-holidays-and-notes`: "Note: …" with the rulebook's note for any status; iOS hides it on a pending request (Swift condition); web labels it "Manager note" (known issue #96, P159).)*
  - [ ] Coloured left stripe.

#### Person leave calendar (`OperativeAnnualLeaveViews.swift`, `OperativeAnnualLeaveCalendarView` ~L549)
Opened from: HolidayView "Your team" rows, deep links, and the directory/hub.
- [ ] Inline title = person's display name, navy nav bar.
- [ ] Gates: `canDecideLeave` (~L607), `canAdjustAnnualLeave` (~L617), `canViewAnnualLeaveAdjustments` (~L626).
- [ ] Content order (~L673-722):
  1. Adjustments read error (red, `AnnualLeaveAdjustmentsModel.readError`), or `AnnualLeaveBalanceHero` (pending caption "Awaiting approval"; employment type shown only if `canViewPay`).
  2. `AnnualLeaveAdjustmentForm`, when the viewer can adjust and the person has an allowance.
  3. `AnnualLeaveAdjustmentsCard` (`showAuthor: true`).
  4. Booked leave card.
  5. Pending leave card.
  6. Legend.
  7. Month navigator.
  8. Grid.
  9. Day action panel.
  10. "Upcoming booked annual leave" (empty text: "No upcoming approved leave for this person.").
- [ ] Saving an adjustment:
  - [ ] Ghosts or people without an app account are refused: "Only people with an app account can have their leave adjusted."
  - [ ] Writes `addAnnualLeaveAdjustment`, then `notifyAnnualLeaveAdjusted`.
  - [ ] Success alert "Annual leave adjusted for {name}."
- [ ] Day action panel (~L844), by day kind:
  - [ ] Free day: "Book annual leave for {name}", date, slot picker (Full / AM / PM chips). If the viewer can't book: "Only this person's line manager or an admin can book their annual leave." Button "Confirm annual leave booking" opens alert "Confirm annual leave booking" with "Book {slot} annual leave for {name} on {date}?" and buttons Cancel / "Book leave".
  - [ ] Approved day: "Change approved booking", "{date} · currently {slot}", slot picker, "Confirm annual leave booking change" (disabled if the slot is unchanged). Opens alert with "Save change". If `canDecide`, also "Remove this annual leave day" (`xmark.circle.fill`, pending-colour tint 0.08), which opens the `AnnualLeaveRemoveBookingConfirm` overlay (black 0.32 scrim).
  - [ ] Pending day: "Pending request", date · slot. Approve (green) and Reject buttons, or "This request goes to the people who approve this person's leave." when the viewer can't decide.
- [ ] Booking a day (`bookSelectedDay` ~L1506):
  - [ ] Ghost person: `GhostRulebook.leaveBooking`. Saved as approved, no notification.
  - [ ] Otherwise: `holidayStore.createRequests` (approved), then `notifyAnnualLeaveBookingConfirmation`.
- [ ] Changing a booking: `saveBooking`, then `notifyAnnualLeaveBookingConfirmation`.
- [ ] Removing a booking: `deleteBooking`, then `notifyAnnualLeaveCancelledByManager`.
- [ ] Approve / reject: `approveBooking` / `rejectBooking`, then `notifyHolidayRequestDecisionToUser` and peer-manager notifications.
- [ ] Haptics: `FeedbackDecision.leaveEvent` (Booked / Edited / Declined).
- [ ] Other alerts: "Error"; "Success"; "Cancel and delete annual leave" (Delete is destructive); bank holiday tooltip alert.
- [ ] Bank holidays: loaded for the resolved region plus `leaveBalanceBankHolidayYears`; force-refreshed when the region changes.
- [ ] Day kinds come from `CanonicalBusinessEngine.leaveDayKind` (~L1271).
- [ ] Also in this file:
  - [ ] `OperativeAnnualLeaveHubView`: title "View and manage user annual leave", segmented "Team view".
  - [ ] Directory: "Active team", "All trades" filter, empty text "No active team members match your filters.", help text "Select a person to view their calendar, book approved leave, or approve pending requests."
  - [ ] Approved list: empty "No approved operative bookings."
  - [ ] Requests list: empty "Nothing is waiting. New leave requests and cancellation requests will show here."
  - [ ] Team membership: `annualLeaveTeamPeopleIds` / `annualLeaveTeamTabVisible` / `annualLeaveTeamPersonIsCurrent` (~L1762-1788).

#### Annual leave report (`HolidayReportView.swift`)
Opened from: Edit User, "Annual leave report" (admins).
- [ ] NavigationView, inline title "Annual leave report", trailing "Done" (white semibold).
- [ ] Navy header `PPNavyPageTitle`: eyebrow "Annual leave report", title = full name, subtitle = email.
- [ ] Year pills: horizontal scroll of capsules, height 34, rounded bold monospaced. Selected: white bg, navy text. Unselected: `onNavyFill` with a 0.5pt stroke.
  - [ ] Pill label: "2026" when the leave year starts 1 Jan, otherwise "2026/27".
  - [ ] Years from `CanonicalBusinessEngine.leaveReportYears` (join date = operative row startDate, else createdAt; through today), newest first.
- [ ] Start month: `annualLeaveReportYearMonths`. Returns nil until employment (pay record) is ready, and then the report shows nothing.
- [ ] Rows: `leaveReportRows`. Person ids = `RulebookPeople.ownerIds` plus operative ids sharing the same email. Bank holidays come from `OrganizationBankHolidays.dayKeys`.
- [ ] "Summary" card: `sun.max.fill` tile (38pt), text "{N day(s)} approved in {year}".
- [ ] "Approved annual leave" list: rows with a sun tile, "{start} – {end}" (medium date style, org timezone), and the day count in footnote. Min height 54.
- [ ] Empty: calendar tile with "No approved annual leave for {year}."
- [ ] Day format: integer, or 1 decimal place; "day"/"days" pluralised.
- [ ] Loads with `holidayStore.loadData()` on task.

#### Organisation annual leave defaults (`OrganisationAnnualLeaveDefaultsView.swift`)
Opened from: Settings hub, "Annual leave" (admins). Inline title "Annual leave", navy nav bar.
- [ ] Top card (brand 0.10 tint): "Applies to new users only" plus the explanatory text.
- [ ] Section "Allowance" (footer "Applied when adding new manager / operative users."):
  - [ ] "Days per year" with subtitle "Half days are allowed, e.g. 25.5".
  - [ ] Decimal field, placeholder "e.g. 25", width 72, right-aligned bold, followed by "days".
- [ ] Section "Company leave year":
  - [ ] Footer text about the first day of the start month to the last day of the end month.
  - [ ] Starts / Ends month menus with "→" between them. Each syncs the other via `leaveYearEndMonth` / `leaveYearStartMonth(endingIn:)`.
  - [ ] Pill "Leave year: 1 {Start} – end of {End}".
  - [ ] Toggle "Carry unused days into next leave year" with subtitle.
  - [ ] When the toggle is on: "Most days carried over" field. Placeholder = `suggestedMaxCarryOverDays`. Hint "Leave blank for no limit. X is a common limit." The suggested value is never saved.
- [ ] Section "Bank holiday region":
  - [ ] Choices from `bankHolidayRegionsForCountry(org country, default GB)`. If none: "No bank-holiday calendar is listed for this country."
  - [ ] Menu picker. An unlisted saved region is shown as "Choose…" or its label.
  - [ ] Pill "Currently set to {`bankHolidayRegionLabel`}".
- [ ] Initial region: `normalizeBankHolidayRegionId(stored)`, then the stored value, then `defaultBankHolidayRegionForCountry`.
- [ ] Error text in red at the bottom.
- [ ] Sticky `SettingsStickySaveBar(isDirty, isSaving, isOnline)`. `settingsUnsavedLeave` restores the baseline on discard.
- [ ] Save:
  1. Days parsed with "," treated as "."; must be > 0, else "Enter a valid annual leave allowance (a positive number of days)."
  2. `annualLeaveDefaultsError`.
  3. `maxCarryOverDays` = `parseMaxCarryOverDays` only when carry-over is on, else nil.
  4. `updateOrganizationAnnualLeaveSettings(defaults, bankHolidayRegionId)`.
  5. `BankHolidayService` invalidates its cache and force-reloads.
  6. Haptic `Feedback.saved`.

#### Annual leave dashboard UI (`AnnualLeaveDashboardUI.swift`)
- [ ] `AnnualLeavePalette` RGB: leave pink (0.878, 0.271, 0.494); approved green; amber; violet; blue; manyAway `#2563EB`; red. Copy exact values from the file.
- [ ] `AnnualLeaveDateFormat`:
  - [ ] Single day "EEE d MMM", en_GB, org timezone.
  - [ ] `dayCount`, `bookingTitle`, `leaveDays` via `leaveDaysInRange`, `displaySpans`.
- [x] Legend items: Approved; Half day (gradient); Pending (bordered); Bank holiday (violet); Weekend (grey); "Two or more on leave". *(My leave and a person's calendar, branch `match-iphone-look-decisions`: iOS's "Half day" swatch, approved fading to its tint top left to bottom right. The Team calendar's legend keeps Approved / Pending / Two or more: its cells draw no half days yet. Known issue #140 item 8.)*
- [ ] Day face:
  - [ ] Radius 13, min height 44.
  - [ ] Selected: blue shadow.
  - [x] Half day: diagonal split gradient. *(Branch `match-iphone-look-decisions`: a hard split at 0.5 from the top left to the bottom right corner, as iOS; a pending half day is the amber tint all over, as iOS's `.pending`. The colours keep Android's 4.5:1 fills, known issue #140 item 8.)*
  - [ ] Pending: amber tint plus amber stroke.
  - [x] Bank holiday: violet tint plus a 5pt dot.
  - [ ] Today: ink3 stroke, 2.5pt.
  - [ ] Initials inside the cell.
- [ ] `AnnualLeaveBalanceHero`:
  - [x] Pink gradient card, radius 26, year capsule.
  - [x] Big number: days left, "day over", or days taken.
  - [ ] 86pt white ring.
  - [x] Tiles Taken / pending / Allowance (Android leaves Allowance out when the year has adjustments: iOS adds them in Swift).
  - [x] Carry-over line, adjustment label, `annualLeaveBalanceNotes`.
- [ ] Also: `FlowDayChips`, `notifyAnnualLeavePeerManagers`, `AnnualLeaveBankHolidayNote`.

#### Leave chrome and decorations (`HolidayChrome.swift`, `AnnualLeaveCalendarDayDecorations.swift`, `AnnualLeaveUsageHeroView.swift`)
- [ ] `AnnualLeaveRemoveBookingConfirm` card: "Remove annual leave?", buttons "Keep it" / "Remove" (red).
- [ ] Weekend fill and stroke; bank holiday stroke. `AnnualLeaveBlockedDayStyle` circle style is legacy.
- [ ] Legacy usage hero: "Current leave year", Remaining / Allowance, Taken / Pending, ProgressView, carry forward, `formatLeaveDays`.

#### Leave adjustments (`AnnualLeaveAdjustmentViews.swift`)
- [ ] Adjustments card:
  - [ ] Title "Adjustments this leave year". Note when the person has no allowance.
  - [ ] Each row: reason (or "No reason given"); "date · by author" (`annualLeaveAdjustmentAuthorName`, only when `showAuthor`); label `annualLeaveAdjustmentLabel` in red or green.
- [ ] Adjustment form:
  - [ ] Collapsed button "Adjust leave for this year" (`plusminus`), disabled offline.
  - [ ] Open: title "Adjust {name}'s leave", `annualLeaveAdjustmentNote`.
  - [ ] Add / Take off segmented control. Stepper 0.5 to 365 in steps of 0.5.
  - [ ] "Reason" field (required).
  - [ ] Preview "Remaining becomes …".
  - [ ] Validation `annualLeaveAdjustmentValidationError`.
  - [ ] Buttons Cancel / "Save adjustment".

#### Entitlement editor (`AnnualLeaveEntitlementEditor.swift`)
- [ ] Form style:
  - [ ] "Days per year".
  - [ ] "Company leave year" From → To menus, synced via `leaveYearEndMonth` / `leaveYearStartMonth(endingIn:)`.
  - [ ] `leaveYearMonthsError` in red.
  - [ ] Carry-over toggle.
- [ ] Card style: the same fields side by side, with month pills.

##### Swift-only logic (to Part C, not Kotlin)
- [ ] `ManageOperativesSearch` ranking.
- [ ] Roster badge selection and colours.
- [ ] Delete-alert booking counts.
- [ ] Email regex.
- [ ] `staffMaterialsAlwaysOn`.
- [ ] `conflictingApprovedOperatives` ("Also off:", matched on `assignedApprover`).
- [ ] Team "soon" window of 14 days.
- [ ] Managers and Operatives filter sheets.
- [ ] AddQualification duplicate-name check.
- [ ] HolidayReport year-pill title format.
- [ ] Org defaults "days" text parsing (comma treated as decimal point).
- [ ] Legacy EditOperativeView / FinishOperativeSetupView / CreateManagerView.

## D6. Timesheets, overtime, payrun, organisation settings

Two conventions apply throughout:
- "Engine" means `CanonicalBusinessEngine` (the JS rulebook bridge).
- "Swift-only" marks logic that is not routed through the rulebook. It goes to Part C as a web proposal; Android does not copy it.

---

#### Timesheets landing (`InvoicingView.swift` L13–756)
Opened full screen from Home. Visibility is decided by four `UserStore` checks: `canAccessTimesheetsSurface`, `canAccessMyTimesheets`, `canAccessOperativeTimesheets` and `shouldShowTimesheetsDisabledMessage`. The Overtime card is gated separately by `CanonicalBusinessEngine.overtimeHubAccess`. Deep links arrive through `initialSurface`, with these values: mine, teamAwaiting, teamSigned, overtimeMine, overtimeUser (`OvertimeDeepLinkContext`).

**Layout**
- [ ] Toolbar has "Done" at the leading edge. The nav title is "Timesheets", inline, on a navy bar (`ppNavyNavigationBar`). The body is a `ppContentSheet` panel on `PPColor.page`.
- [ ] The navy header shows one of two things:
  - The plain title "Timesheets", when the surface is disabled.
  - Otherwise, a payment summary:
    - eyebrow "CURRENT PAYMENT RUN"
    - title "Day X - Day Y" in dateRanges mode, or else `recurringRunDisplaySummary`
    - `PPOnNavyPill` with a banknote icon: "Paid on day A & B" or "Paid every {weekday}"
    - an optional user-note card with a `text.quote` icon

**Own-pay states**
- [ ] While own pay is loading: a spinner with `PrivatePayOverlayReadiness.loadingMessage`.
- [ ] On failure: ContentUnavailableView "Pay details unavailable". The icon is `wifi.slash` when offline and `wifi.exclamationmark` otherwise.

**No-access and disabled states**
- [ ] No access: "Timesheets unavailable", lock icon, "No timesheet section is available for this account." This is skipped when the overtime card can be shown instead.
- [ ] Disabled: card "Timesheets follow employment type" with the PAYE explanation.

**Manager landing**
- [ ] Optional red error label (`UserTimesheetQueueRulebook.loadFailedMessage`).
- [ ] `PPGroupedCard` with these tiles:
  - "My Timesheets" / "Your own hours, expenses and price work". It carries a yellow triangle overlay when `SignedTimesheetChangeContext.ownSheetTriangleMessage` is non-nil.
  - The Overtime tile. Its label comes from `overtimeText(OVERTIME_HUB_LABEL)` ("Overtime, Expenses & Price Work"). Its subtitle depends on access: "Your PAYE overtime, and your team's" / "Your PAYE overtime" / "Your team's overtime, expenses and price work".
  - "User Timesheets" (admins) or "Operative Timesheets", subtitle "Review, sign off and export company timesheets" or "...your team's sheets". It shows a brand-colour capsule "{n} new".
- [ ] Three stat mini-cards, each showing "–" until loaded:
  - "Awaiting sign-off" (trade colour)
  - "Signed off" (sites colour)
  - "Exported" (secondary)
- [ ] Where the counts come from:
  - Awaiting and signed: `UserTimesheetQueueRulebook.rows`, falling back to `TimesheetApprovalPolicy.awaitingPayPeriodStarts` / `timesheetListBucket`.
  - Exported: the `ExportedTimesheetHistoryLoader` row count.
- [ ] Switching organisation resets all counts.

**Operative landing**
- [ ] A "My Timesheets" card ("Current pay run, pending sign-off, and past timesheets.") plus the Overtime card.

**Swift-only**
- [ ] The admin check: `isSuperAdmin || adminAccess || role == .admin`.

#### TimesheetApprovalPolicy / TimesheetDraftStore (`InvoicingView.swift` L758–2306), non-visual
- [ ] Every rule is delegated to the Engine:
  - Status: `timesheetWriterIsReviewer`, `isTimesheetFullySigned`, `isTimesheetAwaitingSignOff`, `isTimesheetExported`, `timesheetListBucket`, `pickTimesheetRowForPeriod`.
  - Review: `timesheetLineReviewActionsAllowed`, `timesheetEntryReviewWriteFields`, `timesheetReviewerReviewRecord`.
  - Write fields: `timesheetSignOffWriteFields`, `timesheetExportWriteFields`, `timesheetChangedFields`, `timesheetOwnerWritableKeys`.
  - Owner checks: `timesheetOwnerEntriesError`, `timesheetOwnerCanAddLateExtras`.
  - Revisions: `canCreateTimesheetRevision`, `timesheetRevisionDue`, `timesheetRevisionLabel`.
  - Parsing: `parseTimesheetEntries`.
- [ ] Document id comes from the rulebook's `timesheetDocumentId(userId, startDayKey, zone)` (path `organizations/{org}/settings/<id>`; revisions add `_rev{N}`). Never build the id by hand.
- [ ] `saveToCloud` writes only the changed fields (`updateData` with `timesheetChangedFields`).
- [ ] Whether a manager must counter-sign comes from `RulebookRosterSnapshot.timesheetSelfSigned` (negated).

#### My Timesheets hub (`InvoicingView.swift` L2307–2747)
Opened from the "My Timesheets" tile or the `mine` deep link. Shown to anyone with `canAccessMyTimesheets`.

**Header**
- [ ] Title "My Timesheets".
- [ ] Navy header: eyebrow "Current pay run period" and the week title.
- [ ] Two PPStats: "Pending manager signature" (highlighted when > 0) and "Past timesheets".

**Current period card**
- [ ] Calendar icon. Title "Current pay run period", subtitle = the week title, detail "Review bookings, add extras, and sign your timesheet."

**"Pending timesheets" group**
- [ ] Built from the current period plus the last 24 periods. A sheet appears if any of these hold:
  - it has a change with `waitingForPerson`
  - `timesheetRevisionDue` is true
  - it is counter-signed and awaiting the manager
- [ ] Subtitle: `timesheetRevisionDueStatus`, `signedTimesheetChangedStatus`, or "Timesheet pending manager signature".
- [ ] Detail: "You signed — waiting for your line manager to counter-sign.", or the change or revision message.

**"Past timesheets" group**
- [ ] "Loading past pay runs…" spinner while loading.
- [ ] Each card's subtitle is the first that applies: "Exported", revision due, changed, "Signed off", "Timesheet pending manager signature", "Partially signed", "Saved draft".
- [ ] Detail: "View breakdown, signatures, and generate the timesheet again."
- [ ] Cards carry `TimesheetRevisionBadge` (indigo capsule "REV n") and the yellow triangle overlay.

**Data**
- [ ] `listPersonTimesheetStates` (limit 200), keyed by `PersonTimesheetLookup.lookupPlan` / `ownSheetUserId` to handle alias ids.
- [ ] `refreshFromCloud` runs on the 24 most recent periods.

#### Timesheet (own sheet) (`InvoicingView.swift` L2756–4837)
Pushed from the hub, the payrun snapshot or a deep link. The owner edits; everything else is read-only.

**Header and status card**
- [ ] Nav title "Timesheet". Header shows the week title plus the REV badge.
- [ ] `TimesheetTopCard` contains, in order:
  1. `TimesheetNextStepCard` built from `timesheetNextStep`. It has an inline "Generate Timesheet" button when allowed.
  2. A red save error, when there is one.
  3. `TimesheetCorrectionEntryView` built from `timesheetCorrectionOption`. Its actions:
     - reviewAndSignAgain
     - createRevision → `TimesheetDraftStore.createRevision`
     - addLateExtras → confirmationDialog "Add price work" / "Add expense"
  4. Help line from `timesheetRevisionDraftState.personMessage`.
  5. `TimesheetChangesCard` from `signedTimesheetChangeDetails`.
  6. `TimesheetNoticesCard`: change notice, revision due, and `overlappingBookingNote(reviewing:false)`.

**Version and change cards**
- [ ] Earlier versions list (`timesheetEarlierVersions`).
- [ ] "Changed by your line manager" card (`timesheetReviewerChangesForPerson`).
- [ ] `TimesheetManagerAdjustmentSummaryCard`, shown once the manager has signed and adjustments exist.

**"THIS PERIOD" lines**
- [ ] Rows follow `timesheetLineDisplayOrder`. Each row shows:
  - the date in bold
  - a title from `timesheetLineDisplay`
  - clock text
  - a rate line: `payLineHoursText` plus the rate annotation, orange when highlighted
  - an amber "Overlaps another booking" chip, when it applies
  - the amount via `TimesheetAdjustedAmountText`
- [ ] Removed rows are struck through at 55% opacity.
- [ ] Leave rows (`TimesheetLeaveInfoRows`) have a blue tint and read "No hours or pay".
- [ ] Empty text: "No bookings found for this payment period yet. Hours from site, office, site survey and other schedule entries will appear here automatically."
- [ ] Totals come from `timesheetTotals` via `TimesheetTotalsSource`:
  - "Hours subtotal"
  - "Approved extras" or "Extras (price work & expenses)". When changed, the original is struck through and the new value is green.
  - "Total", with the caption "Includes line manager adjustments" when it applies.

**Pay and extras**
- [ ] "Payment Runs and Payouts" card: run bullets, payout lines and a note.
- [ ] Price Work and Expenses cards. Once the manager has signed, their titles get " (after review)". Each item shows:
  - title, details
  - `claimEvidenceCountText` and `ClaimEvidenceLinks`
  - a decision label
  - Edit / Delete, gated by `canEditTimesheetEntry`, with labels from `timesheetEntryEditLabel` / `timesheetEntryDeleteLabel`
- [ ] "Added after sign-off" late-extras card:
  - each label from `timesheetLateExtraLabel`
  - `timesheetLateExtraSignedAmount` for items whose review has gone stale
  - Edit / Delete while `timesheetOwnerCanAddLateExtras` allows
- [ ] "ADD TO THIS TIMESHEET" has two tiles:
  - "Price Work" / "Agreed extras" (bolt icon, purple)
  - "Expenses" / "+ receipts" (sterling sign, orange)
  - Both are disabled unless `timesheetOwnerCanAddExtras` or the late-extras check allows.
  - Notes below: `timesheetLateExtraAddConfirmMessage`, or an amber locked message.

**Note and disclaimer**
- [ ] "Note to manager" TextEditor. It autosaves on every change and is hidden on self-signed sheets.
- [ ] Red disclaimer: "If you don't agree with the hours shown, contact your line manager..." The self-signed variant drops the line-manager wording.
- [ ] `PayInputsFailureBanner` with a Retry button.

**Signing**
- [ ] If a draft revision blocks signing, show `timesheetRevisionDraftRefusedMessage`.
- [ ] Otherwise a blue button, "Continue to sign" or "Review and sign again", which pushes `SignTimesheetView`.
- [ ] Once signed: the signature image and green "Signed by X on {date}".
- [ ] Manager block: "Manager: X · {date}".

**Generate Timesheet**
- [ ] Green and enabled only when fully approved and `signedTimesheetActions.mayGenerateInvoice` is true.
- [ ] `SensitiveExportToggle` ("include tax ids", `InvoiceTaxIdsOption`), shown only with `canViewSensitiveProfile`.
- [ ] A spinner with `SignedTimesheetCheckAvailability.checkingMessage` while checking.
- [ ] Otherwise a grey placeholder with an explanation.
- [ ] Counter-signed note: "To edit this timesheet, please go to the signed off timesheets page, export it..."

**Overlays, dialogs and sheets**
- [ ] When the period can't be read: `TimesheetPeriodLoadFailedView` with Retry.
- [ ] A live listener (`listenTimesheetState`) keeps the sheet current.
- [ ] Dialog "Re-sign required", buttons "Accept — add anyway" / "Decline". Accepting clears the signatures.
- [ ] Sheets: `TimesheetMoneyEntrySheet` (add / edit / late extra), `InvoiceUTRBlankWarningSheet`, `InvoiceGeneratedSuccessSheet`.
- [ ] Alerts: delete confirm (`timesheetEntryDeleteConfirmMessage`) and the "Added after sign-off" confirm ("Continue").

**Sign flow (`markTimesheetSigned`)**
- [ ] Steps in order:
  1. `applySignOff(role:"operative")`
  2. `stampSignedBookings`
  3. `applySelfApprovalIfNoLineManager`
  4. `saveDraft(refreshSignedMoney:true)`
  5. `notifyTimesheetSubmitted`, only when a line manager must counter-sign
- [ ] Haptic: `Feedback.play(.timesheetSigned)`.

**Save flow (`saveDraft`)**
- [ ] Guarded by `TimesheetWeeklyReportOverrideBuilder.saveRefusalWhilePayInputsBlocked`, then `applyIfFullyApproved`, then `saveToCloud`.

**Swift-only**
- [ ] The `rateChangeNotes` block on the PDF.

#### Sign Timesheet (`InvoicingView.swift`, SignTimesheetView)
Pushed from the own sheet. Owner only, online only.
- [ ] Title "Sign Timesheet".
- [ ] "You're approving" card: Period, Hours, Price work, Expenses, then a navy "Timesheet total" bar, rgb(0.055, 0.122, 0.2).
- [ ] Reviewer-changes card, when changes exist.
- [ ] "Your signature" / "Signing as X", with a 120pt `TimesheetSignaturePad` and "Sign above · tap to clear".
- [ ] Red line: "By signing you confirm these hours match the work you carried out."
- [ ] Green button: "Confirm and send to line managers", or "Confirm Signature and Approve" when there is no line manager.
  - Submits only once.
  - `.onlineOnly`.
  - The signature is stored as base64 PNG.

#### TimesheetSignaturePad (`InvoicingView.swift`)
- [ ] "Signature" label with a "Clear" button.
- [ ] Dashed border; background rgb(0.98, 0.985, 0.992).
- [ ] Pen colour rgb(0.086, 0.125, 0.18), width 3. iOS draws on a PencilKit canvas; Android needs a Canvas path recorder exported as PNG.

#### TimesheetMoneyEntrySheet (`InvoicingView.swift` L8878–9291)
Opened from the own sheet: the add tiles, Edit, and the late-extra dialog.

**Header and toolbar**
- [ ] Title "Add Price Work" / "Add Expense", or `timesheetEntryEditTitle` when editing.
- [ ] Toolbar: Cancel, plus a confirm button labelled "Add expense" / "Add price work" / `timesheetEntrySaveChangesLabel`. It shows the progress step while saving.

**Fields**
- [ ] Name.
- [ ] Description, 3 lines.
- [ ] Job number, "(required)" for price work:
  - Horizontal suggestion chips, at most 6. The matcher is Swift-only.
  - `priceWorkJobNumberError` shown in red.
- [ ] Amount, labelled by `claimAmountLabel`.
- [ ] Price work only: "MANAGER WHO AGREED THIS" field with an `agreedManagerSuggestions` list (at most 6).
- [ ] Dates:
  - "Date", or "Start date" for price work.
  - Price work adds an "Add end date" toggle and an End date picker.
- [ ] `ClaimEvidenceEditor`, required for expenses.

**Validation and save**
- [ ] `canSave` requires amount > 0, no job-number error, and evidence present for expenses.
- [ ] Defaults: "Untitled expense" / "Untitled price work". The manager falls back to "Manager".
- [ ] If the save is refused, the uploaded evidence is discarded.

#### InvoiceUTRBlankWarningSheet / InvoiceGeneratedSuccessSheet (`InvoicingView.swift`)
- [ ] UTR warning sheet:
  - Medium detent.
  - "Before you generate your timesheet", then the UTR message.
  - Buttons "Back" / "Accept".
- [ ] Success sheet:
  - Check icon, "Timesheet generated successfully".
  - Buttons "Share timesheet" (opens the `InvoicingShareSheet` activity view) and "Done".

#### User / Operative Timesheets (`InvoicingView.swift` L4868–6230)
Opened from the landing tile, or the teamAwaiting / teamSigned deep links. Requires `canAccessOperativeTimesheets`. The title is "User Timesheets" for admins and "Operative Timesheets" otherwise. Line managers see only their own reports.

**Header and tabs**
- [ ] Navy header: eyebrow "Pay period", the week title, and three PPStats (Awaiting sign-off / Signed off / Exported), each "–" until loaded.
- [ ] Segmented tabs "Awaiting sign-off" | "Signed off" | "Exported", each with its own help text (L6561–6576).
- [ ] Queue error label.
- [ ] `exportMessage`: red if it contains "Failed", green otherwise.

**Rows**
- [ ] 40pt initials avatar with the people gradient.
- [ ] Name.
- [ ] Summary "{week} · Hrs x · OT y · PW £ · Exp £", from `timesheetTotals` (decided values).
- [ ] Admins also see "Line manager: X" (`LineManagerLabelCache` / `lineManagerSummary`).
- [ ] Status pill: Revision due (yellow), Exported, Changed (yellow), Signed off (green), Pending (trade colour), Not signed. Plus the REV badge.
- [ ] Chevron. Dividers are inset 66.

**Awaiting tab**
- [ ] Empty: "No timesheets awaiting sign-off" / "When someone signs a timesheet that needs your counter-signature, it appears here."

**Exported tab**
- [ ] Filter card:
  - TextField "Name or payment run"
  - Segmented sort: First name / Last name / Date newest / Date oldest
  - Picker "Payment run", default "All payment runs"
- [ ] States:
  - Loading: "Loading exported timesheets…"
  - Empty: "No Exported Timesheets" (tray icon) / "Exported timesheets stay here for years after you email them."
  - No match: "No matching exported timesheets" / "Try another name, sort, or payment run."
- [ ] Row meta: "16–30 Nov 2026 · Exported 24 Nov, 20:07", in the organisation's time zone. A "Former person" chip (`formerPersonChip`) when it applies.
- [ ] Context menu "Download PDF", and an inline "PDF" button.
- [ ] "Versions · N" toggle, which expands `TimesheetExportedVersionsList` / `TimesheetEarlierVersionsList`.
- [ ] Alert "Rebuild this PDF?" with "Rebuild PDF", shown when the stored snapshot is missing.
- [ ] The PDF opens in the share sheet.

**Signed off tab**
- [ ] `SensitiveExportToggle`, admins only.
- [ ] Button "Email and export {n} timesheets" (envelope icon). It reads "Sending timesheets…" while busy and is online only.
- [ ] `ownSheetExportNotice` from `timesheetExportOwnSheetNotice`.

**Export pipeline (L5712–6021)**
1. [ ] Prepare each sheet:
   - run the gates
   - re-read it fresh
   - check `signedTimesheetActions.mayExport`
   - `applyIfFullyApproved`, then `applyExport`
2. [ ] Stamp it with `firebaseBackend.stampTimesheetExport`. The result is stamped / late-extras-waiting / already-exported / superseded.
3. [ ] Deliver per pay run with `TimesheetExportHelper.deliver`:
   - `makeSheetPDF`
   - `uploadTimesheetExportPDF` (backup copy)
   - `AppEmailClient.send` with the `.timesheetExport` template to the caller's own Auth email
   - Over 10 MB or 80 files it sends backup links instead of attachments.
   - It retries twice with the same requestId.
4. [ ] Summary message from `TimesheetExportMessages.summaryMessage`, plus skipped lines from:
   - `signedTimesheetExportSkippedMessage`
   - `timesheetLateExtrasExportSkippedMessage`
   - `PrivatePayOverlayReadiness.exportSkippedMessage`
5. [ ] Switch to the Exported tab.

**Timesheet PDF**
- [ ] A4 (595×842), drawn with `InvoicePDFBuilder`.
- [ ] File name: "{name} timesheet for payment run date dd.MM.yy dd.MM.yy.pdf".
- [ ] Contents:
  - Title "Timesheet", "Project Planner".
  - Meta: COMPANY, NAME, GENERATED, TIMESHEET NO., REVISION, VAT NUMBER, UTR NUMBER, and a "PAYMENT RUN" label on exports.
  - Columns: Date / Project, Details, Amount.
  - "Total timesheet amount".
  - "Rate change notes" (Swift-only).
  - Signature notes.
  - Evidence pages appended via `PayeClaimReportPDF.appendTimesheetEvidence`.

#### Review Timesheet (`InvoicingView.swift` L6579–8560)
Pushed from a User Timesheets row. `viewerIsReviewer = timesheetWriterIsReviewer`. The reviewer can act (`canManagerReview`) only when the sheet is not exported and `timesheetLineReviewActionsAllowed` is true. Everyone else gets a read-only view.

**Header card**
- [ ] Name (title3), the week plus REV badge.
- [ ] Status capsule: "Operative signed" (green) or "Awaiting operative signature" (orange).
- [ ] `PayInputsFailureBanner`.

**Clarity section**
- [ ] The next-step card.
- [ ] Its accessory is either `TimesheetRevisionDraftButtons` (`timesheetRevisionDraftState`) or the correction entry:
  - makeChanges sets `makingChangesFor`
  - createRevision calls `createRevisionForPerson`
- [ ] Notices: revision-due reviewer message, change reviewer message, `timesheetRevisionReviewerEditNote`, overlap.

**Breakdown card**
- [ ] Help text: "Review each day... ✓ approve, ✕ decline, or ⚙ edit..."
- [ ] Each line has a `TimesheetManagerReviewActionBar`, gated by `timesheetLabourLineReviewActions`.
- [ ] Summary rows:
  - "Hours · N shifts (Xh)"
  - Overtime
  - "Price work · n"
  - "Expenses · n"
  - "{n} added after sign-off waiting for a decision (not in the total)"
  - "Approved total" or "Total"
  - the note to manager

**Line actions**
- [ ] ✓: writes `payrollLineReviews` = approved, then saves.
- [ ] ✕ (`requestReviewRemoval`):
  1. `readTimesheetReviewBooking`
  2. either `timesheetReviewOvertimeStrike` (trims overtime) or `timesheetReviewDeleteBookingWarning` + `timesheetReviewBookingDelete`
  3. a confirm alert
  4. `deleteTimesheetReviewBooking` or `applyTimesheetReviewBookingUpdate`, recorded via `TimesheetReviewerEditRecorder`
- [ ] ⚙: opens `TimesheetPayrollLineEditHoursSheet`, which saves via `timesheetReviewBookingEditWrites`.

**Expenses / Price work cards**
- [ ] The title adds "— review required" when the items are reviewable.
- [ ] `managerExtraRow` has ✓ / ✕ / ⚙. The ⚙ opens `TimesheetManagerAmountEditSheet`, which saves `roundPennies` and a decision of approved or edited.

**Late extras card**
- [ ] `timesheetLateExtrasReviewerMessage`.
- [ ] ✓ / ✕ / ⚙ on each item where `timesheetLateExtraReviewable` is true.

**Signatures card**
- [ ] Operative block. When unsigned it shows "Operative has not signed this week yet." in orange.
- [ ] Manager block: a dashed box with serif italic "Manager signature".

**Sign-off section**
- [ ] When `waitingForLineManager`: "Counter-sign again" button, plus "Cancel changes" when `timesheetReviewerCancelChangesOffered` is true. Cancel confirms with `timesheetReviewerCancelChangesConfirmMessage`, then runs `cancelTimesheetReviewerChanges`.
- [ ] When already signed: green "Signed off" plus help text. Make-changes notes use `timesheetMakeChangesActiveNote` / `timesheetMakeChangesCancelLabel`.
- [ ] "Sign off & finalise" is disabled until the operative has signed and the booking check is ready.
- [ ] Orange line: "Approve, decline or edit every expense and price-work line before signing off."

**Alerts**
- [ ] "Review required".
- [ ] Cancel-revision confirm (`timesheetRevisionCancelConfirmMessage`, button "Keep it").
- [ ] "Timesheet review" notice.
- [ ] The removal warning.

**Revision draft**
- [ ] Send: `sendTimesheetRevisionDraft`, then `notifyTimesheetRevisionToSign`.
- [ ] Cancel: `cancelTimesheetReviewerChanges`, then `timesheetRevisionCancelOutcome`, then `cancelTimesheetRevisionDraft`.

#### Manager sign-off sheet (`InvoicingView.swift`, ManagerTimesheetSignOffView)
- [ ] "Manager sign-off" / "Sign as X to finalise this timesheet."
- [ ] 140pt signature pad.
- [ ] Buttons "Sign off & finalise" and Cancel.
- [ ] Steps on sign:
  1. `applySignOff(role:"manager")`
  2. `saveDraft(refreshSignedMoney:true)`
  3. `notifyTimesheetCounterSigned`, with changedByReviewer from `timesheetSheetChangedByReviewer` and payChanged

#### TimesheetClarityViews (`TimesheetClarityViews.swift`)
- [ ] `TimesheetNextStepCard`:
  - Kicker "YOUR TURN" (blue), "DONE" (green) or "WAITING" (orange), or `timesheetGenerateInvoicePrompt`.
  - 4pt left accent bar in the kicker colour.
  - Error label, accessory slot, help text.
- [ ] `TimesheetChangesCard`:
  - Heading, summary and count.
  - Rows: dayLabel, title, struck-through "before", bold "after", and a chip (green added / red removed / orange changed).
  - "Show all (N)" / "Show fewer".
- [ ] `TimesheetCorrectionEntryView`: blue pencil button, "Working…" while busy, help line.
- [ ] `TimesheetNoticesCard`: rows with coloured dots, plus a footer.
- [ ] `TimesheetRevisionDraftButtons`:
  - Blue send button, grey when it can't send; red cancel button.
  - `ViewThatFits` switches between HStack and VStack.
- [ ] `TimesheetTopCard`: radius 14, 1pt border, no inner borders.

#### Manager review support (`TimesheetManagerReviewSupport.swift`)
- [ ] Decision labels: Awaiting review (orange), Approved (green), Declined (red), Edited (blue). A pending decision is displayed as approved.
- [ ] `TimesheetManagerReviewActionBar`: 34×34 rounded buttons (radius 9) for ✓ / ✕ / gear.
- [ ] `TimesheetPayrollLineEditHoursSheet` (wraps `OperativeCustomHoursSheet`):
  - "Edit Hours", with a "Save to booking" button and `timesheetReviewEditBookingNote`.
  - Alert "Cannot save these hours".
  - Uses `revisedPayrollLineAmounts` and `revisedPayrollLineTimesError`.
- [ ] `TimesheetAdjustedAmountText`: original struck through, new value shown.
- [ ] `TimesheetManagerAdjustmentSummaryCard`: "Line manager adjustments", rows like "Day adjusted · Mon 23 Nov · J-1042…".
- [ ] `TimesheetManagerAmountEditSheet`:
  - A Form with a currency-symbol amount field and "Original: £…".
  - Cancel / Save. The value must be ≥ 0.

#### Signed timesheet change views (`SignedTimesheetChangeViews.swift`)
- [ ] Yellow triangle button that opens an alert. The title is `timesheetRevisionDueNoticeTitle` or `signedTimesheetChangedLabel`.
- [ ] Change banner.
- [ ] Indigo REV badge.
- [ ] `TimesheetEarlierVersionsList`:
  - `timesheetEarlierVersionsLabel`, `timesheetOriginalVersionLabel`
  - "Exported {date}"
  - "Download PDF"
- [ ] `TimesheetExportedVersionsList`:
  - Header "Versions of this pay run · N"
  - "Latest" tag
  - invoice number, signed date, total, difference
  - "Download PDF"

#### Overtime hub (`Overtime/OvertimeViews.swift`)
Opened from the landing Overtime tile and the overtimeMine / overtimeUser deep links. Gated by `overtimeHubAccess`.
- [ ] Banner from `payePaydayBanner`.
- [ ] Tiles:
  - Mine: `OVERTIME_MINE_LABEL` / "Your overtime, expenses and price work as PAYE."
  - Users: `OVERTIME_USERS_LABEL` / "The people you manage." or "Everyone you can see. Read-only except approvals."
- [ ] No access: "This section is for PAYE staff, admins and line managers."

#### Overtime users list (`Overtime/OvertimeViews.swift`)
- [ ] Search field "Search people".
- [ ] Segmented Everyone / PAYE / Self-employed.
- [ ] List from `overtimeUserSubjects`.
- [ ] Empty: "Nobody to show."

#### Overtime person view (`Overtime/OvertimeViews.swift`)
- [ ] Three tiles: Overtime / Expenses / Price work. Expenses and Price work open `PayeClaimsSectionView`.

#### Overtime ranges view (`Overtime/OvertimeViews.swift`)
- [ ] Shows `payePayrunLabel`, or `PAYE_PAYDAY_NOT_SET_MESSAGE` when no payday is set.
- [x] Tiles: Current PAYE payrun / Past PAYE payruns / Custom date range.
- [ ] "WAITING FOR APPROVAL" request tiles.
- [ ] Self-employed people get a message instead.

#### Past PAYE payruns (`Overtime/OvertimeViews.swift`)
- [x] Rows from `payePastPayruns` ("Paid {date}").
- [x] "SAVED OVERTIME REPORTS" rows share the PDF; each shows `reportGeneratedText` (through `overtimeReportRows`; not sorted newest first, known issue #186).
- [x] Error: "Saved reports could not be loaded."

#### Custom range (`Overtime/OvertimeViews.swift`)
- [x] Start / End date pickers.
- [x] Green "View Overtime" button, which uses `payeCustomRange`.

#### Overtime lines view (`Overtime/OvertimeViews.swift`)
Who can edit:
- [ ] The owner, per `canEditOwnBookingOvertime`, until `overtimeEditableUntil`.
- [ ] A decider, per `canDecideOvertimeRequest`.

**Line cards**
- [ ] Lines come from `payeOvertimeLines`.
- [ ] Each card shows a title, a detail line, a figure stack, a state pill coloured per state, and a "(not sent)" label when unsent.
- [ ] Buttons:
  - ✕ "I didn't work these overtime hours"
  - ✓ "Confirm this line"
  - cog "Change start, finish or rate"
- [ ] Total from `overtimeLinesTotal`.

**Request review cards**
- [ ] Decider buttons and a stale pill.
- [ ] "Return overtime" button, enabled by `overtimeReturnReady`.
- [ ] "Waiting for their line manager or an admin."

**Actions**
- [ ] "Send for approval" (Mine):
  - gated by `overtimeSubmitReady`
  - builds `overtimeSubmitLines`, writes `sendOvertimeRequest` to `overtimeRequests`, calls `notifyOvertimeRequestSubmitted`
  - message "Sent for approval."
- [ ] "Generate overtime report":
  - gated by `overtimeGenerateReady`
  - `saveOvertimeReport` writes to `overtimeReports`, then `OvertimeReportPDF` is built and shared
  - message "Report saved. Send it to payroll yourself."
- [ ] "Withdraw request (…)".
- [ ] Direct edits: `applyDirectOvertime`, then `notifyBookingHoursChangedByOwner`.
- [ ] Delete alert, worded from `overtimeStrikeOutcome` / `overtimeDeleteWarning`.
- [ ] Decisions write to `overtimeReviews`.

**Other**
- [ ] "SAVED REPORTS FOR THIS RANGE", with an "Out of date" tag where it applies.
- [ ] Offline message; all actions are `.onlineOnly`.

#### Overtime cog sheet (`Overtime/OvertimeViews.swift`)
- [ ] Title "Change hours or overtime rate".
- [ ] Start / Finish pickers in quarter-hour steps.
- [ ] Rate picker: "Organisation (×1.5)" or "Custom ×N", with steps from `overtimeMultiplierSteps`.
- [ ] Before / After preview from `overtimeCogPreview`.

#### PAYE claims section (`Overtime/PayeClaimsViews.swift`)
- [ ] Range tiles plus an add tile (`kind.addLabel`, "Online only").
- [ ] Note: "Open Custom date range to add … until the PAYE payday is set."
- [ ] Self-employed people get a read-only note.

#### PAYE claims range view (`Overtime/PayeClaimsViews.swift`)
**Rows**
- [ ] Built from `payeClaimListRow`: title, figure, subtitle, evidence count.
- [ ] Review-state pill from `payeClaimReviewState`.
- [ ] "Ticked (not saved)" / "Crossed (not saved)" for unsaved decisions.

**Reviewing**
- [ ] Reviewers (`canReviewPayeClaims`) get ✕ / ✓ on each row.
- [ ] Help: "{name} adds these themselves. Tick or cross each item, then Approve."
- [ ] Approve runs `payeClaimReviewWrites`, then `savePayeClaimReviews`.

**Other**
- [ ] Total from `payeClaimsTotal`.
- [ ] Add button, shown when `canWritePayeClaim`.
- [ ] Generate report: `savePayeClaimReport` (collection `payeClaimReports`) plus `PayeClaimReportPDF`, notice "Report ready…".
- [ ] Self-employed people: rows come from `timesheetClaimRows`, labelled "read-only, from their timesheets".

#### PAYE claim detail sheet (`Overtime/PayeClaimsViews.swift`)
- [ ] "EVIDENCE" list; each item opens `InAppRemoteDocumentViewer`.
- [ ] Edit / Delete when `canEditPayeClaim`. Delete confirms with `payeClaimDeleteConfirmMessage`, button "Keep it".
- [ ] Close.

#### PAYE claim add/edit sheet (`Overtime/PayeClaimsViews.swift`)
**Cards**
- [ ] Details.
- [ ] Dates (From / To).
- [ ] Approved by, price work only. Picker from `priceWorkApproverCandidates`; note "They are not notified…".
- [ ] Amount.
- [ ] Evidence.

**Validation and saving**
- [ ] Errors come from `priceWorkValidationError` / `expenseValidationError` and are shown on the matching card via `PayeClaimFormSection`.
- [ ] Bottom action bar plus a toolbar Add / Save.
- [ ] `payeClaimEditReviewNote` shown when editing.
- [ ] Writes via `addPriceWork` / `addExpense` / `updatePayeClaim`, to `priceWorkItems` / `expenseItems`.

**Related sheet**
- [ ] `PersonalSiteAuditPickerSheet`. *(Android: empty text "You have no personal site audits. Create one in Site audits → Personal." as iOS)*

#### ClaimEvidenceEditor (`Overtime/PayeClaimsViews.swift`)
- [ ] Heading from `claimEvidenceHeading`, with "(at least one)" or "(optional)", plus help text.
- [ ] Buttons: Take photo / Choose photo / Add site audit / Add file.
- [ ] Maximum `payeClaimEvidenceMax` items (20).
- [ ] Each upload is checked against `uploadAllowed`.

#### Payrun snapshot (`PayrunSnapshotView.swift`)
Opened from the Weekly report. Admins only (`canOpenWeeklyReport`).
- [x] Period chooser rows from `payrunSnapshotPeriods`: Current PAYE period / Current payment run period / Custom range. Each has a tick, or "Not available".
- [x] Custom Start / End pickers, plus a period note.
- [x] States (the pay gate with Android's own words until P93, #70):
  - load error
  - "Loading"
  - pay-gate failure with Retry (`retryPayProfiles`)
- [x] Rows from `payrunSnapshotRows` (no `bookingsChange` until P84, #70):
  - name, "not active", "{level} · {employment}", note
  - a 2×2 grid: Timesheet / Overtime / Expenses / Price work
  - each cell toned good / warn / blocked / neutral, with a chevron when it links somewhere
- [ ] (Android opens the read-only Timesheet page, Overtime lines and PAYE claims; not iOS's timesheet lists, #70) The links open `MyTimesheetView`, `OperativeTimesheetsView`, `OvertimeLinesView` or `PayeClaimsRangeView`.

#### Organisation settings hub (`OrganisationSettingsHubView.swift`)
Opened from Settings when `userStore.hasAdminAccess()` is true and an organisation is open.

**Header**
- [ ] Toolbar principal: "Settings ›" above "Organisation".
- [ ] Navy hero:
  - the logo (`safeExternalURL`), or an initials badge
  - the name (`displayOrganizationName`)
  - "{country} · Company"
  - owner row "OWNER & SUPER ADMIN", with "· you" when it is you
  - "Since Mon 'YY" pill

**Sections**
- [ ] Identity:
  - Company details (opens a sheet)
  - Currency ("£ GBP")
- [ ] Compliance, when `canManageOrganizationCompliance`: `orgCompliancePageTitle` with an orange attention badge.
- [ ] Defaults for new operatives:
  - Working hours & overtime (subtitle from `weekdayPaidHours`)
  - Annual leave
- [ ] Booking & scheduling:
  - Schedule options
  - Warnings ("Change and alter warning defaults")
  - Material cut-off ("Daily at X" / "Notifications off")
- [ ] Payment runs & timesheets.
- [ ] Team: Roles & permissions, subtitle "n admin · n managers · n ops". The counts are Swift-only.
- [ ] Danger zone: "Delete Organisation", red-bordered. Its alert reads "To delete the organisation entirely, email info@projectplanner.us."

#### Company details (`CompanyDetailsEditView.swift`, sheet)
**Fields**
- [ ] Organisation name.
- [ ] Abbreviation, at most 3 characters. Typing more shows a toast "Only 3 characters for the abbreviation".
- [ ] Office toggle.
- [ ] Country picker (`launchCountryOptions`).
- [ ] Bank-holiday region picker, or "No bank-holiday calendar…"; prompt from `companyDetailsRegionPrompt`.
- [ ] Address fields. Postcode formatting uses `UKPostcodeText` (Swift-only).
- [ ] "Map default: …" line.

**Logo**
- [ ] "Upload logo (JPEG)": PhotosPicker, resized to 900px.
- [ ] "Upload PDF": fileImporter, checked by `StorageUploadPolicy`.
- [ ] "Remove logo".

**States and feedback**
- [ ] Section footers.
- [ ] Error text, and "Saved." on success.
- [ ] `SettingsStickySaveBar`.
- [ ] Loading overlay with a timeout and Retry.

**Cancel and save**
- [ ] Cancel when there are changes: "Unsaved changes" alert.
- [ ] Save steps:
  1. `companyDetailsValidationError`
  2. `updateOrganizationCompanyDetails`
  3. logo upload or update
  4. reload bank holidays
  5. dismiss after 0.6 s

#### Currency (`OrganisationCurrencyView.swift`)
- [ ] Picker rows "{symbol} {code} — {title}", plus a footer.
- [ ] Preview card: Symbol / Code / Example (1250 formatted).
- [ ] "Save currency" button, online only. It calls `updateOrganizationCurrencyCode`.

#### Working hours & overtime (`OrganisationWorkingHoursView.swift`)
**Navigation**
- [ ] The back button is hidden; there is a Cancel button instead, with an unsaved-changes alert.
- [ ] Principal title "Working hours" / "Organisation default".

**Top of page**
- [ ] Intro text.
- [ ] Scheduled-change banner with "Cancel scheduled change" and a confirm.
- [ ] History card, admins only (`payrollPolicyHistoryRows`), with badges "In effect today" / "Scheduled".
- [ ] Success banner.
- [ ] Day timeline on a 05–21 axis, with a legend.
- [ ] "WEEK AT A GLANCE".

**Weekday section**
- [ ] Day starts / Day ends.
- [ ] "Paid hours for a full day", using `weekdayPaidDayPreview` and `weekdayDayRateNote`.
- [ ] Lunch break Unpaid / Paid, break length in 15-minute steps, break window.
- [ ] Overtime multiplier.

**Saturday**
- [ ] Mode: "All hours at one rate" or "Standard window + overtime".
- [ ] Time window.
- [ ] "Same as Monday–Friday" toggle, and a "Counts as" stepper (`weekendCountsAs*`).
- [ ] Rate outside the window.
- [ ] Lunch break (`weekendLunchBreakCopy`).
- [ ] Preview (`weekendDayPreview`).

**Sunday**
- [ ] "Same setup as Saturday" toggle; otherwise the same controls as Saturday.

**Validation and save**
- [ ] Validation: `validateDerivedPayrollTimePolicy`.
- [ ] Bottom bar: Save / Schedule / Clear.
  - Save asks "Apply changes today?" and then calls `applyOrganizationPayrollTimePolicyImmediately`.
  - Schedule opens a sheet with an "Effective from" date and calls `scheduleOrganizationPayrollTimePolicyChange`.

**Swift-only**
- [ ] `sanitizePolicy`, which clamps values on load.

#### Warnings (`OrganisationWarningsSettingsView.swift`)
Opened from the hub's Warnings row.

**Navigation**
- [ ] Title "Warnings", inline, navy bar. The system back button is hidden and replaced by a custom chevron, shown as "‹ Warnings" when `exitsToHomeOnBack` (L150–169).
- [ ] Swipe-back is blocked while there are changes (`SettingsSwipeBackGuard`).
- [ ] Leaving with changes shows "Unsaved changes" / "You have changes that have not been saved. Leave this page and discard them?", buttons Cancel / Continue.
- [ ] Navy header: "Warnings" / "Control how and when your team is alerted to scheduling issues".

**Loading the draft**
- [ ] On open: `refreshWarningDetectionFromServer`, then sync the draft.
- [ ] Live updates from the server are taken only while there are no changes (L186–193).

**Detection period card (clock icon)**
- [ ] Three radio cards (L243–285). The selected card has a brand-colour border and an 8% brand fill.
  - "Set number of days"
  - "Invoicing period"
  - "Full week"
- [ ] Choosing a mode clears `clashLookaheadDaysFallback`.
- [ ] `lookaheadFallbackNotice`.
- [ ] Days mode: "Days ahead" stepper, range 1–365, with an info box (scanSummary / `warningScanWindow`).
- [ ] Invoicing mode:
  - "Loading payment runs…" while loading.
  - Then either a "YOUR INVOICING SCHEDULE" / "Active payment run" {label} table (`warningsPaymentRunSummary` → `activePaymentRunSummary`),
  - or "No payment runs are set up for this company…" with a "Set up payment runs" link that pushes the Payment runs screen.
- [ ] Footnote: "Save updates the organisation setting…"

**Excluded users card**
- [ ] "Manage excluded users" row with a count capsule and a chevron that rotates 90° when expanded.
- [ ] "Open full exclusion list" pushes `WarningExcludedUsersPickerView` ("Excluded users", `listedCurrentLabourPeople`, "Removed user"). The page is marked changed when you come back.
- [ ] Expanded preview: initials circles, each with a red ✕ remove button. Empty text: "No users excluded — all operatives will appear in warnings."
- [ ] Caption: "Only exclude users who are permanently not bookable…"

**Warning types card**
- [ ] "Booking clashes" toggle.
- [ ] "Include weekends in unbooked labour" toggle. Turning it on also enables both Saturday and Sunday.
- [ ] Saturday / Sunday rows: a toggle, and when on, "Hours to cover" start–end time fields. Defaults come from `parseWeekendCoverage` / `resolvedWeekendCoverage(policy)`. Editing one end fills in the other (L594–636).

**Severity guide**
- [ ] High (red), Medium (orange), Low (blue). The Low text includes the cut-off time via `formatMaterialCutOffClock`.

**Save**
- [ ] Error caption in red.
- [ ] Success: "Settings saved. Warnings have been updated."
- [ ] `SettingsStickySaveBar`, online only. It calls `updateOrganizationWarningDetectionSettings`.

#### Material cut-off (`OrganisationMaterialCutOffSettingsView.swift`)
- [ ] Title "Material cut-off", navy bar.
- [ ] Intro: "Remind all managers when materials still need ordering before the daily cut-off."
- [ ] Toggle row "Material cut-off notification" / "Email all managers".
- [ ] "DAILY CUT-OFF" card:
  - "Cut-off time" menu picker with 30-minute steps from 00:00 to 23:30. Labels come from `formatMaterialCutOffClock`.
  - The picker is disabled when the notification is off or the page hasn't loaded (L70–81).
  - Footer is one of: "Loading the organisation cut-off", "Turn on the notification to choose a time", or "Managers are reminded daily at X".
- [ ] "Include Saturday" / "Include Sunday" toggles, disabled when the notification is off.
- [ ] Load: `OrgMaterialCutOff.resolve`, then `materialCutOffClockMinutes`.
- [ ] Save (sticky bar, online only):
  1. `updateOrganizationMaterialCutOff`
  2. `notificationService.refreshDailyMaterialCutOffReminder`
  3. `Feedback.saved`
  - On error the global error is "Failed to save material cut-off: …".
- [ ] `settingsUnsavedLeave` guard on leaving.

#### Payment runs & timesheets (`OrganisationInvoicingSettingsView.swift`)
Opened from the hub, or from the Warnings "Set up payment runs" link. Title "Payment runs & timesheets".

**At a glance card**
- [ ] "Current run: {span} · Paid on {day}", built from `activePaymentRunSummary`, `formatPaymentRunDay` and `paymentRunPayDate`.
- [ ] Hint: "Set your pay periods first, then the pay day…"

**Numbered steps**
1. [ ] "How you run pay": two mode cards.
   - "Set payment run date ranges" (e.g. 1st–15th and 16th–31st)
   - "Choose recurring timeframe" (e.g. Monday to Sunday, paid Friday)
2. [ ] "Pay periods":
   - Ranges mode: "Run 1/2" rows with Start / End day menus, plus a `PaymentRunMonthStrip` legend (Run 1 / Run 2) shown when `paymentRunShowsMonthCoverage` is true. Ranges are normalised with `normalizePaymentRunRange`.
   - Recurring mode: Start day / End day menus and a `recurringRunDisplaySummary` pill.
3. [ ] "Pay day":
   - Mode buttons "Set payment date/s" / "Recurring payment date", each enabled only for the matching run mode.
   - "Payment date 1/2" menus (`monthDayOrdinal`), or "Every {weekday}".
4. [ ] "Timesheet reminders":
   - One editor per run: "Timesheets to be submitted by", "Deadline time", "When to send the notification", "Notification time".
   - Notice copy from `timesheetSubmissionNoticeCopy`.
   - "Reset to payment-day defaults", with the note "Auto-filled from the payment day. Edit to keep a custom pair."
   - Rows are derived with `timesheetSubmissionAfterPaymentDayChange` / `timesheetSubmissionAfterPaymentWeekdayChange`, `defaultTimesheetSubmissionFrom*` and `parseTimesheetSubmissionList`.
   - Fallback text: "Timesheet reminder times will appear when these payment settings can be read."
5. [ ] Line-manager reminder:
   - Label and help: `lineManagerReminderLabel` / `lineManagerReminderHelp`.
   - Days picker: `lineManagerReminderDaysOptions`, with `lineManagerReminderSummary`.
   - Note: `lineManagerReminderAdminNote`.
6. [ ] "Note to operatives": TextEditor, minimum height 120.
7. [ ] "PAYE payday":
   - Help: `overtimeText(PAYE_PAYDAY_HELP)`.
   - Current: `payePayrunLabel`, or "No PAYE payday set.".
   - Pending: "Changes to day N from {date}.", from `payePaydayHistory`.
   - "Set PAYE payday" day grid.
   - Notes: "In shorter months the payday is the last day of the month." and "Press Save to apply it from the next PAYE payrun."

**Validation and save**
- [ ] Inline validation box (red on a pink background) from `validateInvoicingSettings`. Save also checks `payePaydayValidationError`.
- [ ] Sticky "Save" bar, online only. It calls `updateOrganizationInvoicingSettings(draft, payePayday:)`.

---

**Swift-only items (to Part C, not Kotlin)**
- The admin check on the Timesheets landing.
- The job-number and agreed-manager suggestion matchers (at most 6 each).
- The PDF drawing, including the rate-change notes.
- The email size limits (10 MB / 80 files) and the retry rule.
- The 24-period look-back.
- The role counts on the settings hub.
- UK postcode formatting.
- `sanitizePolicy` clamping in Working hours.
- The 30-minute cut-off time options.
- The weekend-coverage auto-fill rule.

## D7. Cross-cutting: start-up, data, writes, offline, notifications, integrations, platform, engine, tests

### 1. Startup and session

- [ ] Configure Firebase as early as possible. Install the App Check provider factory **before** `FirebaseApp.configure()`. iOS calls configure from willFinishLaunching, didFinishLaunching, `App.init` and `FirebaseBackend.ensureFirebaseAppConfigured` (`P/Project_PlannerApp.swift` `FirebaseStartup`, `P/AppCheckProviderFactory.swift`).
- [ ] App Check: iOS uses the debug provider on the simulator and App Attest on devices (DeviceCheck before iOS 14). Android: use Play Integrity, with the debug provider on emulators. App Check tokens are sent but not enforced on `sendEmail` (`Core/AppEmailClient.swift`, header `X-Firebase-AppCheck`).
- [ ] Turn off Firebase Messaging auto-proxy. iOS sets `FirebaseAppDelegateProxyEnabled=NO` and forwards the APNs token by hand (`Supporting/Info.plist`, the pbxproj build phase).
- [ ] At launch, wipe the temporary insurance/accreditation zip files (`OrgComplianceZipFiles.removeAll()`, Rulebook §31). Install `ClientErrorReporter` in `App.init`.
- [ ] One app-wide Firebase Auth state listener posts `firebaseAuthUIDChanged`. When a uid appears, send any crash report that was kept on the device (`installAuthUIDNotifications`).
- [ ] **How long a user stays signed in:** with no expiry. The Firebase Auth session in the keychain is restored on every launch, and the app adds no session limit. Sign-out happens only when:
  - the user chooses it
  - an Auth error 17017, 17021 or 17014 occurs during an org load or password change (shows "Your session has expired…")
  - a trial is blocked.

  See `FirebaseBackend.swift` around lines 1017–1030, 1301, 2184 and `Core/FirebaseBackend+OrganizationMembership.swift:372`.
- [ ] Ignore a spurious "signed out" event while `Auth.currentUser` is still set. Never wipe the profile on it (`ProjectPlannerRootView.swift` lines 580–613).
- [ ] Before the first frame, `installLaunchSession` does the following:
  - syncs auth into published state
  - calls `prepareRememberedOrganizationOwner` (clears the remembered org only when a different uid signs in, `shouldClearRememberedOrganization`)
  - publishes the provisional org (`provisionalOrganizationId`)
  - unblocks a placeholder launch profile.
- [ ] **Org selection** goes through the rulebook's `chooseSessionOrganization`, with priority: explicit switch → remembered `cached_organizationId` (key from `IOS_SESSION_ORGANIZATION_STORAGE_KEY`) → `users/{uid}.organizationId`.
  - Each candidate is probed with `probeSessionOrganizationAccess`. A timeout, denied or missing read counts as "unknown", never "denied".
  - Persist the chosen org only when `persistOrganizationId` is non-null.
  - Device keys: `cached_organizationId`, `cached_organizationName`, `cached_organizationOwnerUserId`.
  - On sign-out, `rememberedOrganizationSurvivesSignOut()` decides whether the remembered org is kept.
  - Files: `Core/FirebaseBackend+OrganizationMembership.swift` lines 408–460, `FirebaseBackend.swift` lines 1340–1460.
- [ ] Org recovery: if no org has loaded after about 5 s (50 × 100 ms), call `recoverMissingOrganizationLink`. The profile wait before that is at most 60 × 50 ms (`PlannerStoreWiring.bootstrapOrgDataIfNeeded`).
- [ ] **Gate order** (`ProjectPlannerRootView.authenticatedShell`):
  1. Signed out → AuthenticationView.
  2. Deactivated for the last-used org → AccountDeactivatedView.
  3. `organization.deletionState.isLocked` and the user is not the platform owner → OrganizationDeletedView.
  4. `subscriptionAccess(viewer) != open` → SubscriptionLapsedView. iOS has no billing screen; admins see the same block.
  5. `sessionHasNoOrganization` → NoOrganisationView.
  6. Legal pack `legalGateState == .gate` → PolicyAcceptanceView.
  7. `.checking` → LegalGateCheckingView. A cached "not accepted" waits `cacheGraceSeconds = 5` for the server copy, then fails closed (`Core/CustomerLegalPack.swift:316`).
  8. Otherwise OfflineStatusBanner + ContentView.

  Overlays above the gates: an org-switch splash (z1) and ForcedUpdateView (z2).
- [ ] **Forced update** (`Core/ForcedUpdateGate.swift`):
  - Read `platformConfig/app`: from the cache first (only while the switches are still unknown), then from the server, then attach one live listener.
  - Re-check at launch, on every foreground and when the uid changes. The document is readable while signed out.
  - The decision is `appUpdateRequired({platform, runningBuild}, config)`.
  - It never blocks on a missing document, a failed read or a script that does not answer.
  - A cache "document missing" before the switches are known is ignored.
  - The same document carries the security switches `enforcedReads` and `privatePay` (`SecuritySwitchContext`).
  - After the check, post `jobReadPlanDidChange` (replan).
  - **Gap:** the rulebook's `appUpdateRequired` only knows `ios` (`minimumIosBuild`) and `web` (`minimumWebVersion`). ~~Android needs `minimumAndroidBuild` added on web first.~~ **Closed 18 Dec 2026:** rulebook 1.129.0 (P1) added `minimumAndroidBuild`; the gate is live (`ReleaseReadinessRulesTest.anOlderAndroidBuildIsBlocked`).
- [x] **App lock** (`Core/AppLockService.swift`) is per user and per device and never synced: *(Android `ui/applock/AppLockService.kt`, `AppLockPolicy.kt`; differences in known issue #63)*
  - Keys: `appLock.enabled.{uid}`, `appLock.offered.{uid}`.
  - Grace period: 30 min in the background before it locks.
  - A cold launch or restored session locks if enabled. A password sign-in just typed does not lock.
  - Offered once per user right after an interactive sign-in, only if the device has a passcode.
  - Turning it on or off requires a successful biometric/passcode check (`.deviceOwnerAuthentication`, passcode fallback "Use Passcode"). If the passcode has been removed, the user may switch it off without a check.
  - A privacy cover hides content whenever the scene is not active (app switcher), except while the app's own prompt is showing.
  - Sign-out deactivates the lock but keeps the saved preference.
  - Error copy: "Set a passcode on this iPhone first…", "Couldn't confirm it's you. Try again."
- [ ] Sign-out order (`Core/AppSignOut.swift` `SignOutSequence`, `FirebaseBackend.signOutRemovingPushToken`):
  1. If the user chose it: stop site-audit uploads and delete their uploaded photos.
  2. Remove this device's push token, waiting at most 5 s.
  3. `auth.signOut()`.
  4. Clear the outbox, SiteAuditOfflineStore and TimesheetDraftStore. Site-audit drafts are deleted on a chosen sign-out and kept on a forced one.
  5. Reset LiveListenerClock and UnknownBookedPersonRefresh, then post `appDidSignOut` (clears SmartCache, the inbox and the badge).

  A forced sign-out discards pending changes and only logs it.
- [x] Sign-in chord: plays once, only after an interactive sign-in, when Home first draws, and only if `pp.feedback.sounds` is on (`Core/Feedback/WelcomeChord.swift`). *(Android `ui/feedback/WelcomeChord.kt`, `AudioTrack`)*
- [ ] The password policy comes from the rulebook's `passwordPolicyError`: 8 characters, 10 for the platform-owner account. Password reset uses Firebase `sendPasswordReset`.
- [x] Auth claims: listen to `users/{uid}/private/authClaims {v}`. When `authClaimsTokenIsStale` says so, force an ID-token refresh, then post `authClaimsDidRefresh`, which runs the same reload as a foreground return. A refused read of the marker is ignored (`Core/FirebaseBackend+AuthClaims.swift`). *(Android, branch `feature-auth-claims-refresh`: `core/data` `AuthClaimsMarker` / `AuthClaimsMarkerCoordinator` with rulebook `authClaimsMarkerPath` and `authClaimsTokenIsStale`, one listener per signed-in account (kept across a switch, stopped on sign-out); after a refresh every failing listener is attached again at once (`AuthClaimsRefreshes` → `FirestorePlannedListener`). Differences: known issue #93)*
- [ ] Org switch (`performQueuedOrganizationSwitch`):
  1. Server read, then membership, trial and subscription checks.
  2. Stop every listener.
  3. Discard the in-memory stores.
  4. Bootstrap again.
  5. Force a warnings refresh.

  On error, show the alert "Couldn't switch organisation".

### 2. Data loading

- [ ] Bootstrap is single-flight (`hasBootstrappedOrgDataLoad` / `isBootstrappingOrgDataLoad`):
  1. Warm the local job cache.
  2. projects, operatives and bookings.
  3. Yield, then manager schedule, then tasks.
  4. Attach the live listeners.
  5. `launchQuietUntil = now + 30 s`: warnings and reminders stay quiet.
  6. Leave (holidays) after a further 2.5 s, subcontractors 0.5 s after that, then attach the listeners again.
  7. Inbox listener after 4 s.
- [ ] Live listeners for the open org (`PlannerStoreWiring.startOrgLiveListeners`): holidays, projects, smallWorks, clients, `settings/jobTypes`, operatives, managers, qualifications, subcontractors, subcontractorBookings, tasks, dismissedWarnings, and the users roster (`users where organizationId ==`).
  - Also always on: the org document (`organizations/{orgId}`, metadata changes on), `users/{uid}` (metadata changes on), memberNames, memberLineManagers, warningResolutions, acceptedBookingClashes.
  - Full coverage map: `IOSLiveListenerCoverage.listeners` in `Core/OrgLiveListeners.swift` lines 531–588. Port it 1:1 and assert `uncoveredListenIds(LIVE_COLLECTIONS) == []`.
- [ ] Screen-scoped listeners (`listensWhileOpen`, `Views/ReloadOnForeground.swift`) are attached on appear, removed on disappear, re-attached on foreground and org change, and only react to server snapshots:
  - wholesalers, siteAudits, healthSafety, deadlines (`settings/deadlines_{KEY}` + deadlineAssignments), materialCatalogue
  - operativeDayRateHistory, materials per job (`projectId in`), materialSendRecords
  - variations / variationTrackers
  - overtimeRequests / overtimeReviews (`userId ==`); PAYE priceWorkItems / expenseItems (`userId ==`); personalSiteAudits (`ownerUserId ==`)
  - annualLeaveAdjustments (one `userId ==` query per person)
  - orgCompliance/documents (admins only)
  - open timesheet `settings/timesheet_*` (latest version of the chain).
- [ ] **Read plans** (Rulebook §17, `Core/FirebaseBackend+ReadPlans.swift`):
  - Jobs: `jobQueryPlan(viewer, operativeJobIds, enforced)`. Kinds are `all` or `documents` (point-document listeners).
  - Bookings: `bookingQueryPlan(viewer, visibleJobIds, ownBookingIds, enforced)`. Kinds are `all` or `own` (`operativeId in` / `==`).
  - Leave: `leaveQueryPlan` via `LeaveReadDecision`. Kinds are `all`, `own` (an OR of `userId in` and `operativeId in`; an empty part is left out) or `nothing`.
  - With no viewer yet, read the whole collection.
  - Sources are merged by document id. A plan counts as "from cache" until every source has answered from the server.
  - The plan signature is the listener target: the same plan is a no-op, a new plan replaces the listeners.
- [ ] `bookings` and `managerSiteBookings` are bounded by `date >= bookingLoadStart` (the earlier of the warning window start and this week's Monday). On `failed-precondition` (index still building), fall back to the query without the date bound.
- [ ] Planned listener retry:
  - Uncapped: 2, 4, 8, 16, 32, then 60 s.
  - Capped (`LiveListenerAttachPolicy.retryDelay`): 5, 15, 45, 120, 300 s, then give up. A permission-denied is retried once after 30 s.
  - A refusal marks the plan for re-attach on the next replan.
  - A failed point-document read counts as answered and is not retried.
  - Each failure posts `plannedListenerFailed`; failures of bookings and managerSiteBookings also post `bookingsListenerFailed`, which shows the "Last updated" state.
- [ ] Metadata-only snapshots go to the ledger only. They are passed on to the store when the server is confirming rows previously delivered from cache. A snapshot with `hasPendingWrites` counts as not confirmed.
- [ ] Stale-cache watchdog: 21 s after the listeners attach, read operatives, users and the org doc from the server if they have had no server snapshot (`needsServerRead`, grace 20 s). Re-attach a planned key (`projects`, `smallWorks`, `subcontractorBookings`, `bookings`, `managerSiteBookings`) only when none is recorded and the device is online.
- [ ] Unknown booked person: one fresh server read of the operatives and roster, at most once per org per session (`UnknownBookedPersonRefresh`).
- [ ] Booking read health: record total/refused/repaired/scriptFailed. The warning scan shows an error instead of treating missing bookings as unbooked (`Core/BookingReadHealth.swift`, `WarningsDataCompleteness.swift`).
- [ ] Cache:
  - The Firestore SDK's default persistent cache is on (iOS sets no `FirestoreSettings`).
  - SmartCache keeps in-memory copies per org.
  - Device snapshots: tasks (`OfflineTaskLocalStore`), manager schedule, materials overlay, deadlines (per org/project in UserDefaults).
  - Leave holidays come from the Nager.Date cache (§6).
  - `lastSyncedAt` per org: key `offline_last_synced_at_{org}`.
- [ ] "A cache may give the first paint; it is never the only read" (Rulebook §1). Apply it to every list.
- [ ] Foreground (`ContentView.reloadOpenOrganizationData`):
  1. Reload the current user.
  2. `bookingStore.loadData()` and `managerScheduleStore.loadData(force:)`.
  3. Re-attach the live listeners (resets the failure counts).
  4. If the role level changed or claims were refreshed (`UserStore.rosterNeedsFreshLoad`), reload operatives and force-reload the roster.

  Also on foreground: refresh notification permission, inbox and timesheet reminders; clear/sync the badge; promote scheduled deadline rows; forced-update check; data-parity check; SmartCache `refreshConnectionAndSync`. Do not reload the full inbox.
- [ ] Last-seen heartbeat every 15 min in the foreground (2-minute throttle), and on every foreground (`LastSeenHeartbeat`, `ContentView.swift:1233`).
- [x] Data parity monitor (`Core/DataParityMonitor.swift`, Rulebook §27): *(Android `core/data` `DataParityMonitor`, `DataParityLedger`, `FirestoreDataParityServer`, wave 6 slice 2; differences in known issue #74)*
  - Silent and read-only. For each `DATA_PARITY_CHECKS` list, compare the server `count()` with the ledger's stored ids, before any filters.
  - Skip a list with pending writes (unless `waitForPendingWrites` finishes within 5 s) or with no server snapshot yet.
  - Confirm a difference with a second look after `DATA_PARITY_CONFIRM_DELAY_MS`, then remove and re-attach the listener (self-heal) and re-check after 3 s.
  - Keep the last 20 results on the device only: `pp.dataParity.v1.{org}`.
  - Runs 20 s after open, on foreground and every 10 min (`dataParityCheckDue`), never offline.
  - The admin "Check now" panel shows only while `platformConfig/app.dataCheckPanel` is on.
  - Ledger: `Core/DataParityListenerLedger.swift`.

### 3. Writes

- [ ] Write metadata: every partial update of a shared document merges `writeMetadataFields(uid, platform)` → `{updatedBy, updatedFrom}` plus `updatedAt: serverTimestamp`.
  - `WRITE_PLATFORMS = ["web","ios","android"]`, so Android must pass `"android"`.
  - Metadata never overrides a key the caller set, except `updatedAt`.
  - It is left off documents whose rules allow only their own keys (`stampsWriteMetadata=false`).
  - Files: `Core/RulebookFoundation.swift` lines 126–145, `canonical-business.js` 11846.
- [ ] Partial writes only (Rulebook §1). A save says whether it is a `create` or an `update`. An edit of a missing document is refused (`editOfMissingDocumentIsRefused`, `EDIT_OF_MISSING_DOCUMENT_MESSAGE`) and never re-created. Never re-save what wasn't changed (`ProjectStoreChangeSet`, `Core/RecordWritePlan.swift`).
- [ ] `syncWriteAllowed(trigger)`: only `userAction` and `offlineReplay` may write. Never write from launch, foreground, reconnect, background sync, pull-to-refresh, a listener snapshot or the weekly report (`Core/Rulebook+WriteDiscipline.swift`).
- [ ] Write acks (`Core/FirestoreWriteAck.swift`, `BookingWriteSession`):
  - The first wait for the server ack is 2 s, and the read before an edit is also 2 s.
  - The org check read is 2 s. The whole save has a 4 s budget. After any timeout, every later wait in that save is 1 s and the edit reads from the local cache.
  - On timeout throw `TimedOut` and show "Saved on this phone. Pending sync…".
  - Do **not** copy the write into the app outbox; the SDK queue owns it. `SDKPendingWrites` tracks the path and announces a later refusal ("Change not saved").
  - The default timeout outside a session is 15 s.
- [ ] Edit read outcome:
  - document exists → diff against the stored copy (`bookingUpdateWriteFields`)
  - the server says it is missing → refuse
  - the read timed out → write the edited fields unchecked with `update` (the server refuses if the document is gone).
- [ ] Leave writes (`Core/LeaveWriteAck.swift`) follow the booking pattern: request, edit, cancel request, decision and delete. A pending leave write holds its approver notices until confirmed and drops them if refused.
- [ ] `BoundedWait`: no Storage upload or Firestore write may stick on "Saving…". Give up after a fixed time with a real message (`Core/BoundedWait.swift`).
- [ ] Write path families. Each set of fields comes from the rulebook writer named, called through `CanonicalBusinessEngine`; Android should call the same JS exports.
  - [ ] Bookings: `bookingWrite`, `bookingUpdateWriteFields`, `bookingJobCollectionFields`, `bookingPersonIdForWrite`, `bookingReplaceWrites` (create + delete + tombstone in one batch), `bookingTombstoneWriteFields`/`Path`, `managerSiteBookingUpdateWriteFields`, `subcontractorBookingCreateFields`/`WriteFields`, `clashApprovalWrites`, `acceptedClashWriteFields`, `overtimeDeciderMayWriteBooking`. Edits also send the overtime-reopen notice (`Core/OvertimeReopenNotice.swift`).
  - [ ] Leave: `holidayRequestWriteFields`, `holidayDecisionWriteFields`, `annualLeavePendingOmitFields`, `annualLeaveAdjustmentCreateFields` (collection `ANNUAL_LEAVE_ADJUSTMENTS_COLLECTION`).
  - [ ] Timesheets (`settings/timesheet_*` with a version chain): `timesheetOwnerWriteFields`, `timesheetEntryReviewWriteFields`, `timesheetEntryReviewsAfterWrite`, `timesheetEntryEvidenceWriteFields`, `timesheetRevisionCreateFields`, `timesheetRevisionDraftSendWriteFields`, `timesheetReviewBookingEditWrites`, `timesheetChangedFields`, plus the sign-off fields.
  - [ ] Materials: `materialLineFields`, `materialQuantityWriteFields`, `materialSendRecordCreateFields`, `materialSendStatusWriteFields`, `materialCatalogueItemFields`, `materialCatalogueWrites`, `wholesalerWriteFields`. Sending goes through the `sendEmail` function (template `material_request`, fixed `requestId`).
  - [ ] Tasks: `taskFields`. Deadlines: `deadlineAssignmentWriteFields`, `deadlineLocationWriteFields`, `deadlineReopenFields` (`settings/deadlines_{KEY}`, `deadlineAssignments`).
  - [ ] H&S: `healthSafetyDocumentWriteFields`, `healthSafetySignatureWriteFields` (field-path + `arrayUnion`), `healthSafetySignatureRemovalWrites`.
  - [ ] Audits: `siteAuditWriteFields`, `personalSiteAuditWriteFields`, `siteAuditReport*`.
  - [ ] Overtime: `overtimeRequestWriteFields`, `overtimeRequestLineFields`, `overtimeRequestWithdrawWriteFields`, `overtimeReturnWrites`, `overtimeDirectWrites`, `overtimeMultiplierCreateFields`/`MoveFields`.
  - [ ] PAYE claims: `priceWorkWriteFields`/`UpdateWriteFields`, `expenseWriteFields`/`UpdateWriteFields`, `payeClaimReviewWrites`, `payePaydayWriteFields`, `canWritePayeClaim`.
  - [ ] Variations: `variationWriteFields`, `variationStatusWriteFields`, `variationLogWriteFields`, `variationTrackerWriteFields`, `variationRenumberWriteFields`, `variationNumberChange*`, `variationEvidenceAdd`/`RemovalWriteFields`, `variationTradesWriteFields`, and line fields (labour, material, subcontractor, custom).
  - [ ] Users/invites: `invitationCreateFields`, `invitationUsedWriteFields`, `userProfileWriteFields`, `operativeRowWriteFields`, `operativeProfileWriteFields`, `managerRowWriteFields`, `permissionsWriteMap`, `lockedPermissionFields`, `accountTypeChangeWrites`, `userActiveWrites`, `userDeleteWrites`, `formerPersonRecordFields` (`deletedPeople`), `ghostCreateWrites`/`UpgradeWrites`, `memberNameWriteFields`, `memberLineManagerWriteFields`, `orgMembershipWriteFields`, `payRateHistoryWriteFields`, `payRateChangeWrites`, `payProfileWriteFieldsFromProfileWrite`, `sharedDocumentPayWrite`, `taxIdsDocumentFields` (`users/{uid}/private/taxIds`), `superAdminTransferWrites`, `signInEmailSyncWrites`, `legalPackAcceptanceWriteFields`, `lineManagerReminderWriteFields`, `myWorksPicksWriteFields`. *(Android wave 3 slice 1: `userProfileWriteFields` for the own mobile number, `sensitiveProfileWriteFields` for `taxIds`, `myWorksPicksWriteFields` set-merged)*
  - [ ] Org settings: `organizationCreateFields`, `companyDetailsWriteFields`, `organizationCurrencyWriteFields`, `scheduleOptionsWriteFields`, `payrollTimePolicy{Schedule,CancelSchedule,ApplyNow}WriteFields`, `jobTypesWriteFields`, `tradeTypeInventoryWriteFields`, `onboardingDismissWriteFields` (+ `onboardingDismissedAt` server time), `orgCompliance{Add,Update,Replace,Remove}WriteFields`, `organizationLineManagerFields`, `warningResolutionWriteFields`/`MigrationWrites`, `skillsCatalogueWrites`.
  - [ ] Notifications: `notificationCreateFields` (with `actorUserId` = the signed-in uid unless it is a scheduled row), `notificationReadWriteFields`. Client errors: `clientErrorCreateFields`.

### 4. Offline

- [ ] The offline table comes from the rulebook (`OFFLINE_ACTIONS`, `offlineAvailability`). Any id not in the table is online-only. Stable ids are in `Core/Offline/OfflinePolicy.swift`.
  - Allowed offline: `booking.create`, `booking.edit`, `booking.delete` (labour and manager), `booking.replace`, `annual_leave.request`, `profile.own_fields`, `notifications.own_toggles`, and `health_safety.sign_toolbox_talk` (from 1.96.0).
  - Read-only offline: daily overview, warnings, weekly report, My Schedule.
  - Everything else (settings, Manage Users, approvals, sign-in, password, org switch, subcontractor delete, materials, deadlines, variation renumber) is disabled with `OFFLINE_ONLINE_ONLY_MESSAGE`.
  - Labels: `OFFLINE_PENDING_SYNC_LABEL`; "Last updated" via `offlineLastUpdatedLabel(iso, orgTZ)`.
- [ ] Outbox (`Core/OfflineOutboxStore.swift`, key `offline_outbox_v1`, a JSON array in UserDefaults, sorted by `createdAt`).
  - Operations: `saveBooking`, `deleteBooking`, `saveManagerSiteBooking`, `deleteManagerSiteBooking`, `saveMaterialItem`, `deleteMaterialItem`, `sendMaterialRequest`, `saveDeadlines` (the last four are legacy; their actions are now online-only), `saveAnnualLeaveRequest`, `saveOwnProfileFields`, `saveOwnNotificationToggles`, `replaceBooking`. *(Android wave 3 slice 1: own profile fields, own billing details (a whole-document entry) and own notification toggles are queued as partial updates of the person's own documents)*
  - Each entry has `userId`, `organizationId`, `entityId`, `attemptCount` and `lastError`.
- [ ] Merge rules:
  - Two edits of one document become one row, with the changed fields added together.
  - An edit after a queued create stays a create.
  - A delete keeps the baseline fingerprint (`bookingDeleteFingerprint`) of the last synced copy.
  - Created and then deleted offline: drop locally and send nothing.
  - An offline Replace is one item holding the new booking plus each replaced booking's tombstone. It absorbs queued edits of the replaced bookings and marks any that were `createdOffline`.
  - *(Android wave 3 slice 2: every merge rule above is built in `OutboxStore`, the drops asked of the rulebook's `dropLocal`)*
  - An edit of a queued Replace's new booking merges into that item.
  - A Replace that would remove another Replace's unsent new booking is refused.
- [ ] Replay (`Core/OfflineSyncCoordinator.processOutbox`): *(Android wave 3 slice 2: booking deletes, Replace and edit refusals replay through the rulebook decisions below, deletes and Replace each in one transaction; creates wait for P51; no `stillSending` case, as Android has no write server)*
  - Nothing replays while nobody is signed in. An entry queued by another account is dropped.
  - `maxAttempts = 5`, after which the entry waits for Retry or Discard.
  - Each entry is claimed per pass (no double send) and marked in-flight so a concurrent delete waits for it.
  - Results:
    - Success: remove the entry and post `offlineOutboxEntrySynced`.
    - `TimedOut`: the write now belongs to the SDK; remove the entry.
    - `stillSending` (409 `inProgress`): keep it, and do not count an attempt.
    - `RecordDeletedElsewhereError` or a refusal that is final (`bookingReplayRefusedIsFinal` / `replayRefusedIsFinal`): remove it, record it and restore the local copy.
    - Deletes: `offlineDeleteReplayDecision` / `offlineDeleteRefusalDecision`. Not-found means already gone; permission-denied means refused and the booking comes back.
    - Replace: `offlineReplaceReplayDecision` / `offlineReplaceRefusalDecision`, one transaction. Not-found or denied: read again and decide once more. A second denial is final. Outcomes are `alreadyApplied` / `dropLocal` / `refuseChanged` / `refusePermission`.
- [ ] Sync triggers all go through one single-flight runner: network back online, foreground, Retry now, pull-to-refresh, sign-out "Sync now", and a backoff timer of 60, 120, 300, then every 600 s while retryable work exists. Something newly queued restarts the backoff, and timer passes do not count as attempts (`Core/SmartCacheService.swift` `OutboxRetryPolicy`, `SingleFlight`). *(Android: partly built (`fix-offline-gaps`): network back online, launch, a new or retried change, foreground, Retry now and sign-out Sync now each start a pass (`OutboxSync`, `OfflineSyncControl`; the replayer runs one pass at a time). Pull to refresh starts a pass on Home (as iOS) and on the lists that have it (Android extra, known issue #90; `feature-pull-to-refresh`); the backoff timer waits on P150)*
- [ ] Local overlays: stores overlay server snapshots with queued saves and filter out queued deletes until replay (`pendingLabourBookings`, `pendingDeletedBookingIds`). Tombstones and undo go through `offlineBookingDeleteRestored`, `offlineReplaceHidBookings` and related notifications. *(Android: not built; waits on P152 and owner question Q138, known issue #53; a Kotlin version is parked on branch `parked-queued-booking-overlay`)*
- [ ] Other local stores:
  - `SiteAuditOfflineStore` (`site_audit_offline_v1` + photo folders)
  - `SiteAuditDraftStore` (Application Support/SiteAuditDrafts/<user>/<org>/<draft>/draft.json + jpgs; device-only)
  - `PendingToolboxSignatureStore` (`pending_toolbox_signatures_v1`)
  - `DeferredLeaveNoticeQueue` (`deferred_leave_notices_v1`: approver notices sent only after the outbox confirms)
  - `TimesheetDraftStore`
  - `OfflineDeadline`, `ManagerSchedule`, `Material` and `Task` local stores.
- [ ] "Not synced" results (`Core/OfflineSyncResultStore.swift`):
  - Records are per account (`offline_sync_results_v1`, banner flag `offline_sync_results_banner_v1`). Kinds are replace/delete/edit; reasons are changed/permission/missing.
  - After a pass that recorded new results, send ONE immediate local notification (id and type `offline_sync_result`, text from `offlineSyncResultNotificationText`). If notifications are off, show `OFFLINE_SYNC_RESULT_BANNER` instead.
  - A tap opens the "Not synced" page. On a cold launch the tap is held in `pendingOpen`.
  - Rows are built by `offlineSyncResultRows` and cleared by "Got it".
  - *(Android wave 3 slice 2: built in `OfflineSyncResultStore` (a file in the app's private storage, per account), the notification on the push channel; a tap opens Not synced, held until the signed-in app opens)*
- [ ] Banner (`OfflineStatusBanner`): shown when offline, syncing, `pending > 0` or `failed > 0`. It shows the last refusal message once and the signed-timesheet delete warning once. The queue sheet offers Retry, Discard and Undo for deletes and Replaces. *(Android wave 3 slice 2: Undo built; the signed-timesheet warning comes with deletes in slice 3)*
- [ ] Sign-out warns when changes are queued (`ReleaseReadinessTests.testSignOutWarningCountsTheQueuedChanges`).

### 5. Notifications

- [ ] Push token:
  - Hold the FCM token until someone signs in.
  - Write it only to the signed-in uid's `users/{uid}`, in a transaction: `pushTokens` (newest first, at most 8, the previously written token for this device replaced) plus `pushTokenUpdatedAt`.
  - Never write it to a same-email copy or an invite placeholder.
  - Rewrite it on sign-in, on user load and on org load. Skip a write that changes nothing.
  - Device memory of the last written token per uid: `PushTokenDeviceMemory`.
  - On sign-out, `arrayRemove` the current and previous tokens from the user's own doc and from any same-email users in the same org (limit 250).
  - Files: `FirebaseBackend.swift` lines 7285–7450, `Core/LaunchStartupPolicy.nextStoredPushTokens`.
- [ ] Permission prompt: not shown at launch. The signed-in shell asks when the status is notDetermined (`ensureSystemNotificationAuthorizationIfNeeded`, on foreground). Register for remote notifications only when authorised. `PushRegistrationStatus` keeps a diagnostic of each step on the device.
- [ ] Inbox (`Core/NotificationService.swift`):
  - One listener on `organizations/{org}/notifications where userId == uid orderBy createdAt desc limit 150`. On `failed-precondition`, switch to the unordered query and sort on the device.
  - Other errors retry after 5, 10 … 60 s. A reset (sign-out or org switch) cancels the retry.
  - Visibility and order come from `listedInbox`. Toggles never hide a row (`notificationShowsInInbox`).
  - Read writes use `notificationReadWriteFields`.
  - Deadline rows with a future `createdAt` are hidden until due, then promoted on foreground.
- [ ] Preferences:
  - The full map is kept locally. Only changed keys go to Firestore, as dotted `notificationPreferences.{key}`; this is allowed offline through the outbox.
  - `notificationPreferenceAllowsDelivery` gates local banners. `devicePushAllowed` / `notificationDeliversDevicePush` decide what is server-pushed.
  - A type with no toggle key, or no answer from the script, stays allowed.
- [ ] Local notifications:
  - Material cut-off: a repeating calendar trigger per weekday at the org clock (`daily-material-order-cutoff` + weekday). Only for admins and managers not in operative mode, when the org's `materialOrderCutOff` is on and the toggle allows it. Recomputed with a 1 s debounce.
  - Qualification expiry: one-shots 3 months, 1 month, 1 week and 1 day before expiry at 09:00 **in the org time zone**. Ids are `qual-exp-v2-{personKey}-{qualId}-{3m|1m|1w|1d}-{op|lm}`. Sent to the operative for their own qualifications, or to each line manager for their reports. All are cleared and rebuilt on each refresh.
  - Deadline reminder and due: one-shots at the row's `createdAt` (`DeadlineLocalNotifications`, `Core/WorkAccess.swift` around line 400).
  - Offline sync result: immediate.
  - Mirrors of inbox rows as local banners, de-duplicated by `type|relatedId|target|id` (400 keys kept, `NotificationService.localAlertDedupKeysV2` + `lastProcessedNotificationAtV1`).
  - Material cut-off and qualification reminders run 35 s after first org load (and again with operative sync at about 55 s).
- [ ] Banner policy (`Core/LocalNotificationBannerPolicy.swift`):
  - No local banner when the row targets another user, is read, is a future deadline, is one of the on-device clock types (`deadlineReminder`, `deadlineDue`, `materialOrderCutOff`, `qualificationExpiry`), is `timesheetSubmissionReminder` (FCM delivers it), or is a server-push type.
  - Synthetic rows only for `holidayRequestSubmitted`.
  - Foreground: a remote push shows a banner only if `devicePushAllowed`; local notifications always show banner, sound and list.
- [ ] Timesheet submission reminder:
  - Written as an inbox row only (`onlyIfMissing`, `stampsActor=false`), with dedup id from `timesheetSubmissionNoticeDedupKey`.
  - Rows come from `dueTimesheetSubmissionNotices` at offsets 0, 14, 28 and 42 days; only those due now are written.
  - Nothing is written before `SecuritySwitchContext.hasRead` and the user's own pay record is settled (`ownPaySettled`).
- [ ] Deferred leave notices: approvers (`holidayRequestRecipients`) are told only after the offline write is confirmed. A refusal notifies nobody.
- [ ] Deep links (`P/Navigation/NotificationDeepLink.swift`):
  - In-app taps use `pp_*` keys. Pushes use `pushPayloadFields` (`notificationId`, `type`, `relatedId`, `dayKey`, `catalogue`, `userId`, `organizationId`, `deepLinkUserId`, `deepLinkWeekStartMs`).
  - A push's `userId` is the recipient: never route a person-specific screen to it without `deepLinkUserId`.
  - A row from another org the user belongs to: `notificationOrganizationSwitch` → queue the switch → route after `organizationDidLoad`.
  - The destination comes from the script, by account kind (`accountKindFromFlags`).
  - No URL schemes or universal links are registered.
- [ ] Badge = the unread inbox count, always. `NOTIFICATION_ICON_BADGE_CLEARS_ON_FOREGROUND=false`. Only set after the inbox has loaded this session, so it is never 0 then the count. Synced on background and on count changes. Cleared on sign-out.
- [ ] `requiresPermission` broadcast filters: `hasAdminAccess`, `canBookWork`, `canViewOperatives`/`Managers`/`Projects`, `superAdminOrAdmin`, `operativeMode`.

### 6. Integrations

- [ ] `sendEmail` Cloud Function:
  - POST `https://us-central1-{projectId}.cloudfunctions.net/sendEmail` with `Authorization: Bearer <ID token>` and an optional `X-Firebase-AppCheck` header. Timeout 20 s, or 90 s with attachments.
  - Body: `{orgId, template, to[] (lowercased, de-duplicated), data, attachments?[{filename, content base64}], requestId?}`.
  - Templates: `invite_setup`, `password_reset_link`, `timesheet_export` (only Firebase Storage links allowed), `leave_cancelled`, `material_request`.
  - Limits: 80 files, 10 MB in total. A 409 with `inProgress` means still sending.
  - Files: `Core/AppEmailClient.swift`, `Core/MaterialRequestEmailClient.swift`.
- [ ] Account deletion:
  - First re-authenticate locally with email and password.
  - POST `{webBase}/api/account/delete` with Bearer token and `{confirmation:"DELETE", password, companyNames?}`. Timeout 20 s.
  - Rewrite `www.projectplanner.us` to the bare host, and never follow redirects (a 308 drops the bearer).
  - `info@projectplanner.us` cannot delete itself.
  - On success, clear the remembered org and local persistence, then sign out. Error copy is in the file.
  - Files: `Core/AccountDeletionClient.swift`, `P/AppBranding.swift`.
- [ ] Insurance/accreditation share links: `/api/compliance/share-links` and `/revoke` with the ID token, no redirects, 7-day read-only links (`Core/OrgComplianceShareClient.swift`).
- [x] Bank holidays: Nager.Date `https://date.nager.at/api/v3/PublicHolidays/{year}/{countryCode}`, using the region from `BANK_HOLIDAY_REGIONS`. (Android: `HttpNagerDateSource`, country from `bankHolidayNagerCountry`, rows filtered by `bankHolidaysForRegion`; saved per country and year in the app's cache folder.) Cached per region and year as JSON in Application Support (`bank-holiday-cache-v4.json`, schema 4). Day keys are in the org time zone (`Core/BankHolidayService.swift`).
- [ ] Geocoding: the platform geocoder. The address is tidied first (`UKPostcodeText.tidyAddress`), with an in-memory cache plus device storage `geocode_cache_{lowercased address}` = "lat,lon". Site-map postcodes are stored under `pp.siteMap.postcodes.v1`.
- [ ] Calendar export (`Views/ScheduleCalendarExport.swift`): the week's bookings go to the system calendar (EventKit write), or to Google Calendar, Gmail or Outlook via their app schemes and web URLs.
- [x] WhatsApp: the message text and `wa.me` number come only from `materialWhatsAppRows`. The button is hidden unless the script exports it (`Core/MaterialWhatsAppRulebook.swift`). *(Android `MaterialWhatsAppRules.kt`; the button always shows, the packed rulebook exports it; no answer is "Couldn't load the rules — try again".)*
- [ ] PDF and Excel: PDFs are generated on the device (site audit, PAYE claim, overtime report, H&S, timesheets). `.xlsx` is built through a store-only zip writer (`Core/SimpleZipWriter.swift`, `VariationWorkbookBuilder.swift`, `WeeklyReportExportBuilder.swift`). Export text is escaped (`ExportTextEscaping`).
- [ ] Uploads: `uploadAllowed`, `UPLOAD_ALLOWED_TYPES`, `photoPrepareRefusal`, `imageDimensionsFromHeader`. Photos are re-encoded (EXIF/GPS stripped, longest side 2560 px, about 2.5 MB) and objects are named with `storedFileObjectName`. Stored-file opening goes through `safeExternalUrl`, or a fresh Storage download URL for `gs://` and bare paths (`Core/StorageUploadPolicy.swift`, `Core/StoredFileLink.swift`).
- [ ] File reports: `FirebaseBackend+FileReports.swift`, using the rulebook's surface code and `fileReportStoragePath`.
- [ ] Client error reporting (`Core/ClientErrorReporter.swift`, §32):
  - Writes `clientErrors/{id}` while signed in only. Contents: kind, code, file/function, route, build, a known-message key and the SHA-256 of the message — never the message text.
  - At most 20 per person per UTC day (`clientErrorThrottle`/`NextSlot`), and the same error once per session.
  - An uncaught exception is stored (`pp.clientErrors.pendingUncaught`) and sent after the next launch or sign-in. State key: `pp.clientErrors.state`.
- [x] Feedback (`Core/Feedback/FeedbackCenter.swift`): *(Android `ui/feedback/`: same events, files, volume, throttle and settings; closest system haptics; known issue #127)*
  - Seven shared wav files: success, sent, approved, resolved, removed, error, queued. Event→sound/haptic map lines 50–140. Volume 0.6; ambient audio (the silent switch mutes it); 0.4 s throttle.
  - Plays only for the user's own successful, queued or refused action.
  - Settings `pp.feedback.sounds` and `pp.feedback.haptics`, both on by default.
  - The welcome chord is generated in code (D major 9).
- [ ] Legal links: `https://www.projectplanner.us/privacy`, `/terms`, `/processors`. `appStoreId` is nil, so there is no store link yet.

### 7. Settings stores (per device)

- [ ] `AppSettings` (via `PersistenceService`, key `{uid}_{org}_{base}`): theme (light/dark/system, default light), colorScheme (blue/green/yellow/pink, default blue), `autoSync`, notifications (local mirror), `myScheduleOptions` (owned by the org document, never merged back), `lastSyncDate` (`Models/AppModels.swift` around line 1798).
- [ ] Appearance is also stored under `appAppearanceMode` and applied to every window on change, but not during the first frame.
- [ ] Layout per user: `homeQuickActionOrder.{uid}` (array) and `bottomBarMovableTabOrder.{uid}` (CSV). An "anonymous" layout migrates to the user on first use (`Core/LocalLayoutPreferences.swift`).
- [ ] Other device-only keys:
  - `appLock.*`, `pp.feedback.*`, `pp.clientErrors.*`, `pp.dataParity.v1.*`
  - `offline_*`, `deferred_leave_notices_v1`, `pending_toolbox_signatures_v1`
  - `warning_resolution_*_v1` (legacy), `warnings-live-cache-*`, warnings sort preference
  - `tradeTypeInventory.v1`, `geocode_cache_*`, push token memory
  - `NotificationService.*` dedup keys.

  None of these are synced (Rulebook §15).

### 8. Platform

- [ ] Entitlements: `aps-environment` (development for Debug, production for Release) and App Attest environment (dev/prod). No app groups, iCloud, associated domains or keychain sharing.
- [ ] Background modes: `remote-notification` only. A silent push is passed to FCM and the app reports `.newData`. There is no background fetch and no background tasks.
- [ ] Privacy manifest: no tracking. Data collected and linked, for app functionality: Name, Email, Phone, Photos/Videos, UserID, Other user content. Required-reason APIs: UserDefaults (CA92.1) and FileTimestamp (C617.1). Mirror this in the Play Data safety form. It is asserted by `ReleaseReadinessTests.testThePrivacyManifestDeclaresTheRequiredReasonAPIs`.
- [ ] Permission copy:
  - Calendar (full and write-only): "add your scheduled work bookings…"
  - Camera: profile photos, site audits, task attachments
  - Photo library read and add
  - Face ID: "Use Face ID to unlock Project Planner."
  - Encryption: `ITSAppUsesNonExemptEncryption=NO`.
- [ ] No widgets, app extensions or notification service extension. Two test targets plus UI tests.
- [ ] App icon: one 1024 px "skyline" with dark and tinted appearances. Accent colour asset; AppLogo and ProjectPlannerText images. Launch screen generated (no splash covers Home on launch; a splash shows only during an org switch). The launch-shell rules are guarded by `scripts/verify-launch-shell.sh`.
- [ ] Localisation: English only (en/Base, string catalogs on). The business calendar is `en_GB`, Monday first, in the org time zone (`organizationTimeZone(countryCode)`); the default country on org create is GB.
- [ ] Accessibility: about 1,830 `accessibilityIdentifier`s (UI-test contract, e.g. `settings.rulesVersion`) and about 150 `accessibilityLabel`s. Dynamic Type is clamped in places (`HolidayView` `.xSmall…accessibility1`).
- [ ] Minimum OS iOS 17.0; iPhone and iPad (iPad has all orientations; iPhone has no upside-down). Version 1.1, build 26. Bundle id `farnie.Project-Planner`. Firebase SDK products used: Auth, Core, Firestore, Storage, Messaging, AppCheck.

### 9. Rulebook engine

- [ ] The engine is `Canonical/canonical-business.js` (about 1.9 MB, generated by web `lib/canonical`), evaluated once lazily in a JavaScriptCore context guarded by a lock. The global is `ProjectPlannerCanonical` (`Canonical/CanonicalBusinessEngine.swift` lines 363–385).
- [ ] sha256 checks run at build/test time, **not at runtime**:
  - `canonical-manifest.json` holds `rulebookVersion` (1.117.1), `rulebookSha256`, `bundleSha256`, `crossPlatformContractSha256`, `dataParityFixtureSha256` and `exports[]`. `canonical-business.js.sha256` must equal `bundleSha256`.
  - `RulebookParityTests` checks the script against the manifest and the sha file, the `rulebookStamp()` against the docs/RULEBOOK mirror, that every manifest export exists, and the contract and fixture shas.
  - `scripts/sync-rulebook-from-web.sh` copies from `../project-planner-web` and verifies.
  - `scripts/rulebook-guard.sh` is a Claude hook that blocks mismatches and new Swift logic that bypasses the engine.

  Android should copy this exactly: the same files, a test-time sha check, and an optional runtime check.
- [ ] Calling the engine: `callJSON(name, args)`, which is JSON in and JSON out. A thrown error or a failure to load returns nil. 21 pure timesheet functions are memoised (LRU of 64, keyed by SHA-256 of the sorted-key argument JSON). A Map-argument variant exists. Typed wrappers are in `Core/Rulebook+*.swift`.
- [ ] Error handling:
  - The exception handler swaps in a no-op handler while reading the error (this prevented a recursion crash), logs "Canonical business script error", and the evaluation returns nil.
  - **Nil is never replaced with a hand-built answer.** Typical outcomes: forced update does not block; preference gates allow; reads fall back to the whole collection; saves are refused with "…could not be checked. Try again."; optional buttons are hidden (`isAvailable`); the timesheet-extras answer is "The rulebook did not answer. Try again."
- [ ] Version label: Settings footer shows "Project Planner · v{CFBundleShortVersionString}", then `rulebookVersionLabel()` (shown to everyone, hidden if empty), then the job document counts line (`Views/SettingsView.swift` lines 95–113).
- [ ] Constants read from the script include `LIVE_COLLECTIONS`, `OFFLINE_ACTIONS`, `CURRENCY_OPTIONS`, `PLATFORM_CONFIG_APP_PATH`, `IOS_SESSION_ORGANIZATION_STORAGE_KEY`, `SECURITY_SWITCHES` and `BANK_HOLIDAY_REGIONS`. Android needs its own storage-key decision; there is no ANDROID key in the script.

### 10. Tests to mirror (`ProjectPlannerTests/`, about 250 files)

- [ ] Shared parity fixtures (copy them byte-for-byte from web):
  - `CanonicalParityFixture.json` + `CanonicalParityFixtureTests` (every case matches its expectation; only exported functions are named)
  - `CrossPlatformContract.json` + `CrossPlatformContractTests` (readers and writers round-trip the iOS samples; bookings carry the job collection; membership round-trip)
  - `DataParityFixture.json` + `DataParityFixtureTests` (ledger counts stored ids, two looks before a heal, heal stays in its org, panel switch, throttle).
- [ ] Engine integrity: `RulebookParityTests`, `RulebookBypassGuardTests` (bypass counts never rise; deleted second calculators stay deleted), `RulebookSweepTests`, `OnePipelineWiringTests`.
- [ ] Per-release rulebook suites `Rulebook1100…1990*Tests` (job access, permission levels, write discipline, task viewing, pay privacy, PAYE/overtime, offline delete, offline replace, not-synced, ghosts, duplicate names, annual leave, uploads, undo, pay marker). Each one asserts the iOS wiring of that release's rules.
- [ ] Startup and session: `LaunchStartupPolicyTests`, `SessionOrganizationCanonicalTests`, `LegalPackGateTests`, `AppLockPolicyTests`, `AuthClaimsRefreshTests`, `SignInAuthErrorTests`, `AuthFormValidationTests`, `SignOutAndAddUserPermissionTests`, `SubscriptionHasAccessTests`, `ReleaseReadinessTests` (forced update, privacy manifest, sign-out queue warning, no price or web links), `AccountDeletionClientTests`.
- [ ] Listeners and loading: `LiveListenerAttachPolicyTests`, `OrgLiveListenersTests`, `ProjectStoreLiveListTests`, `PayHistoryLiveListenerTests`, `ReaderYieldGuardTests`, `JobVisibilityParityTests`, `BookingSourceParityTests`, `MaterialsTimesheetsParityTests`.
- [ ] Writes and offline: `RecordWritePlanTests`, `BookingEditSaveParityTests`, `LeaveWriteAckTests`, `OfflineOutboxReplayTests`, `OfflineOwnWritesTests`, `OfflineBookingTombstoneTests`, `BookingOutboxOverlayTests`, `OutboxRetryPolicyTests`, `OfflineBannerAndToolboxSignatureTests`, `MaterialRequestSendRetryTests`, `MaterialRequestEmailPayloadTests`, `StorageUploadPolicyTests`.
- [ ] Notifications: `LocalNotificationBannerPolicyTests`, `NotificationInboxUnreadTests`, `NotificationPreferenceCanonicalTests`, `PushTokenDeviceMemoryTests`, `PushRegistrationStatusTests`, `QualificationReminderZoneTests`, `MaterialCutOffReminderPlanTests`, `ToolboxTalkAddedRecipientsTests`.
- [ ] Domain logic: timesheets (about 10 suites), warnings (about 9, including speed and performance), annual leave, schedule grid and week, variations, site audits (draft store, media, PDF layout), PAYE/overtime layouts, `ClientErrorReporterTests`, `FeedbackCenterTests`, `WelcomeChordTests`, `ExportTextEscapingTests`, `UKPostcodeTextTests`.
- [ ] Snapshot tests (`FixedSampleScreenSnapshotTests`, `__Snapshots__`, swift-snapshot-testing) and `DarkModeThemeTokenTests`.
- [ ] UI tests (`ProjectPlannerUITests`): Auth, Home, Leave, Library, Navigation, People, Permissions, Projects, Schedule, Settings, SiteAudit, SmallWorks, Tasks, Timesheets, Variations, Warnings, a screenshot tour and role surfaces. They use `UITestingMode` launch arguments (auto-login role, `-keepAppLock`, `-showAppLockOffer`, skip network bootstrap).
- [ ] `app-tests/`: Firestore and Storage security-rules tests against the emulator (`firestore.rules.test.mjs`, `storage.rules.test.mjs`, `tenant-boundary.test.mjs`) for `P/firestore.rules`. The README notes that no `storage.rules` is wired in `firebase.json`. These are platform-neutral and Android can reuse them.
