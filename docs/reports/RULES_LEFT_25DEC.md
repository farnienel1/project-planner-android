# The rulebook lines still open on the owner's checklist (25 December 2026)

Checked against rulebook 1.179.0 (the packed list of names and web `lib/canonical`, web 3c9d670), the iPhone's main at ffb6a1c and Android's `join-25`
at 6f5fa20f. Read in the code; nothing was built or tried.

**In short:** nothing on this list holds up the launch. Three things the rulebook already answers were still partly decided on Android, and now
ask the rulebook (branch `rules-left`): who may open Daily Overview (P815), when "Draft ready to send" shows (P692), and which stored fields of
a materials send are moments (P404). Two decisions stay in Kotlin because the rulebook has no function for them: which of two accounts with one
email is an admin's, and when Daily Overview may show itself from the phone's own copy (both P18; asked of web in
`docs/reports/WEB_PROMPT_P817.md`).

"In Kotlin" means a decision Android still makes itself.

## The owner's list

| Line | Rulebook 1.179.0 | In Kotlin | Where it stands |
|---|---|---|---|
| **P15** one function that says which jobs a person sees | no | no: `OrganizationData.buildViewer` puts together rulebook answers in one place | **Not needed for launch.** Open with web: one export would stop each app putting it together |
| **P1** forced update | yes, `appUpdateRequired` with `minimumAndroidBuild` (1.129.0) | no | **Closed.** The owner sets the number in Firebase |
| **P2** Android in web's hand-off, and web's own check of the Android copy | the 1.179.0 hand-off has a part for Android; no check | no | **Not needed for launch**: Android's own `mirror-intact` check does the job. Web |
| **P3** samples of what Android writes | samples of what Android asks, none of what it writes | no | **Not needed for launch.** Web, then the iPhone's test must accept them |
| **P4** an Android column in web's screen map | no | no | **Not needed for launch**, papers only. Web |
| **P5** the number on the app's icon when a push arrives | no: the server sends it to iPhones only (`functions/index.js`) | no | **Open.** Web writes it, the owner deploys. The push itself arrives without it |
| **P6** Firebase steps | not a rule | no | **Closed** by the owner, 8 Dec |
| **P7** "both apps" in the rulebook where it means every app | no, still in many places | no | **Not needed for launch**, wording only. Web |
| **P8** error reports from Android in the owner's console | no: the security rules take `web` and `ios` only | no | **Not needed for launch**: Android uses Crashlytics, which the owner switches on. Web, then a rules deploy |
| **P9** an Android row in web's and the iPhone's PR check | no | no | **Not needed for launch**: Android's own PR check has it. Web and iOS |
| **P10** site audits without a connection | yes (`OFFLINE_ACTIONS`) | no | **Closed** |
| **P11** a list of each function's inputs and answers | no | no | **Not needed for launch**, optional. The owner says yes or no |
| **The iPhone deletes "duplicate" manager bookings** | not a rule | no, Android never does | **Closed.** The owner said on 24 Dec that it must not, and the iPhone's main has not since 25 Dec (iOS #386): two that look the same are both shown and neither is deleted (`ManagerScheduleStore.swift:748`, `sortedOnce`). A phone with an older version still does it until it is updated |
| **P18**, one person with two accounts on one email | `rosterPeople` joins them, but each app must first say which is an admin's | **yes**: `ClashWarningRows.kt:26` (`withAdminMarks`), for Warnings and the Weekly report; the other pages do not say it (known issue #10) | **Open, web (P817).** Not needed for launch: it changes a name only where two accounts share an email. The iPhone says it everywhere, as the website |
| **P18**, when Daily Overview may show itself | no: web has `dailyOverviewMayPublish` outside the rulebook | **yes**: `DailyOverviewData.kt:157`, the same test as web's | **Open, web (P817).** Not needed for launch. Android holds back the whole day where the website holds back only the unbooked names, so without a signal it can stay at "Loading…" (known issue #1290). The iPhone does not ask at all |
| **P21** people lists | search, filters, email check, qualification name, Delete's question: yes, all used | no | **Closed**, but for one question to the owner: the website's badge says "Super Admin", the phones' "Administrator" |
| **P23** company settings | yes: `organisationRoleCounts`, the postcode functions, `SETTINGS_CLOCK_OPTIONS`, `resolveWeekendCoverageDay`, `addUserLeaveDays`, `annualLeaveDaysPerYearCheck` | no | **Closed** |
| **P25** a name for the company the phone remembers | no | no | **Closed, not needed**: a new name would make every tester's phone forget its company once |
| **P29 (1)** all job cards in one call | no | no: Android asks for each card | **Not needed for launch**, speed with very many jobs only (known issue #27). Web |
| **P29 (2)** the website's menu for a company's founder | `isOrganizationSuperAdmin` is there; the website's menu does not ask it | no | **Open, web only** (known issue #26) |
| **P29 (3)** the leave report's first day | yes, `leaveReportFirstDayKey` | no | **Closed** |
| **P146** one list of the data the apps collect | no | not a rule | **Not needed for launch**: Android's answers are in `docs/release/PLAY_DATA_SAFETY.md`; the iPhone's file lists six kinds. The owner, with web |
| **P148** the words of "Update required" | no: only whether it shows (`appUpdateRequired`) | words only (`strings.xml:44`), the iPhone's | **Not needed for launch.** Web |
| **P149** the App Check header's name and which calls carry it | no | the name only; Android sends it with its emails and with Delete my account | **Not needed for launch.** Web names it. The iPhone sends it with its emails but not with Delete my account (iOS). The owner switches it on after that |
| **P815** who may open Daily Overview | yes, for its tile on Home (`homeQuickActionEligible`) | **was** `DailyOverviewViewModel.kt:209`; replaced | **Closed on Android** for the page. **Open:** links that lead there for somebody who may not (web); the iPhone's page does not ask (iOS) |
| **P826** a variation's hours in words | no | words only: `SiteParts.kt:59`, one decimal as the iPhone, so 7.25 hours reads "7.2" on the list and "7.25" in the Tracker (known issue #1100) | **Open, web.** The stored hours are right. Not needed for launch |

## Gaps found by later screens

No list has this name, so I took the proposals in `docs/ANDROID_PARITY_CHECKLIST.md` and `docs/rows/` that read as open, and looked up the
functions they ask for in 1.179.0.

- **The rulebook answers it, and Android did not ask: two, both replaced here.** P692 (`materialDraftSend`) was worked out from another
  function and the operative flag (`MaterialsData.kt:306`). P404 (`materialSendStatusUpdate`, `materialSendRecordCreateDocument`) had the four
  moments named in Kotlin (`MaterialRequestSender.kt:369`).
- **The rulebook answers it and Android already asks: nine**, only the row was out of date: P47, P169, P340, P402, P403, P405, P496, P510, P769.
  Their rows are in `docs/rows/rules-left.md`.
- **P22 (timesheets), nearly all used.** Two of its answers Android does not ask, and it decides neither itself: the heading "User Timesheets" or
  "Operative Timesheets" follows `seesEveryUserTimesheet` (`PayScreens.kt:570`), where the website asks `timesheetsLandingIsAdmin`; and Android
  looks back as many pay runs as `timesheetChangeScanRuns` says, where the website also uses `TIMESHEET_LOOKBACK_PERIODS` (24). Left as they are.
- **The rest wait for web, the iPhone or the owner.** What a user notices of them is in `docs/reports/NOT_FINISHED_25DEC.md`, page by page, with
  who each waits for.

**What this does not show:** 1,468 of the rulebook's 3,468 names are not named in Android's code. Most are the server's, or parts of functions
Android does ask. I skimmed the names; I did not check each one against the app.

**The iPhone, looked at again on its main (ffb6a1c, 25 Dec 07:43).** Two statements were wrong and are put right above: the deleted "duplicate"
bookings, and the App Check header (P149), which its emails already carry. The others still hold: its Daily Overview page does not ask who may open
it, its variation hours have one decimal, its badge says "Administrator", its "Update required" words are Android's, its privacy file lists six
kinds, its PR check has no Android row, and its contract test takes only the iPhone's samples where one carries a builder.
