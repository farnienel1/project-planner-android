# iOS prompt: Android proposals P177–P182, with P167 and P168 (iPhone only)

Written 14 Dec 2026 from the Android chat. It gathers every iPhone proposal that was waiting for a number or was raised since 12 Dec, plus P167 and P168, which had numbers but no prompt yet. Checked against iOS `main` `9ca3b11` (12 Dec, mirror 1.122.3), web `5ff59d8f` (rulebook 1.122.3) and Android `main` `0a22aef`. Every iOS file:line below was re-read at `9ca3b11`; where an Android doc cited an older iOS line, the line here is the current one.

These are **proposals for you**, done in an iOS chat through the iOS repo's own process (its own branch, PR template, review and tests). The Android chat never changes the iOS repo (AGENTS.md hard rule 1). The numbers P172–P182 were given by the Android chat, not by you.

## For you (6 lines)

1. **Order.** PART A needs nothing from web: paste it into an **iOS** chat in `project-planner-ios` any time (step 36 of `docs/reports/PARITY_ROADMAP.md`).
2. **PART B (P177)** waits for web's P173 (`WEB_PROMPT_P172_P176.md` PART A), because it uses the save-wait number and words web puts in the rulebook (step 38).
3. PART A asks you **three questions**: P180 (what the iPhone shows when the rules give no answer for the leave defaults), P181 (the same for the Tasks list) and P182 (the same for the week). Each is put neutrally, with what each choice means.
4. Let each part finish, get its independent review, and merge it when the checks are green.
5. Nothing here reads or changes live data, Firebase rules, indexes, Cloud Functions, billing or Firebase settings.
6. Nothing to sync on Android afterwards. Tell the Android chat when each PR merges, so it can close the matching known issues.

## What was checked and left out

- **P177 (bounded saves).** Owner decision 17 Nov (web `docs/OWNER_DECISIONS.md` :44, "A save never sticks on Saving…": 15 s, then an amber "waiting for the server" note, red "Not confirmed — reload and check" after about 90 s) and 23 Nov (:103, 20 s for certificate writes). The iPhone's general write wait is 15 s (`Core/FirestoreWriteAck.swift` :23, `defaultTimeoutSeconds`); 20 s only for qualification writes (`Views/OperativeQualificationsEditorView.swift` :60, :734) and the sub contractor document link (`Core/FirebaseBackend+SubcontractorDocuments.swift` :177). These saves still await the server with **no limit** [Certain: read; no `BoundedWait` or `FirestoreWriteAck` in either file]: `Core/FirebaseBackend+PayeClaims.swift` :189, :309, :328, :391, :440, :615; `Core/FirebaseBackend+FileReports.swift` :64; `FirebaseBackend.swift` `recordLegalPackAcceptance` (:6771, the write at :6792), `writeChangedRosterRow` (:3644, writes at :3662 and :3677), `updateOrganizationData` (:2277, the write at :2290). Android bounds these (at 20 s today; Android known issue #137 asks you which number). Still a real iPhone gap.
- **P178 (unnamed controls).** Nine `Toggle("", …)` with `.labelsHidden()`, no `accessibilityLabel` and no combined parent element within 25 lines [Certain: read]: `Views/OrganisationMaterialCutOffSettingsView.swift` :50, :93, :108; `Views/OrganisationWarningsSettingsView.swift` :739; `Views/ManageUserProfileChrome.swift` :311, :370; `Views/OrganisationWorkingHoursView.swift` :695; `Views/SettingsHubSupportViews.swift` :668; `Views/DLComponents.swift` :654. And fifteen `DatePicker("", …)` [Certain: grep; whether each has a label elsewhere is not checked]: `Views/CreateSmallWorksView.swift` :514; `Views/WeeklyReportView.swift` :740, :749; `Views/EditProjectView.swift` :428, :441; `Views/WholesalersRevampViews.swift` :895; `Views/MaterialsAddWithCatalogueSheet.swift` :590; `Views/CreateProjectView.swift` :517; `Views/ProjectDetailView.swift` :4706; `Views/DailyOverviewView.swift` :1415; `Views/SiteAudit/PersonalSiteAuditViews.swift` :290; `Views/SiteAudit/SiteAuditRevampViews.swift` :281; `Views/DLScreens.swift` :762, :1109, :1117. VoiceOver may read each as a bare "Switch" or date. The prompt asks the iOS chat to sweep for all of them.
- **P179 (pickers with no organisation zone).** Many iPhone date pickers set no zone. A search for `DatePicker(` with no `timeZone` within 12 lines finds 28 of 45 [Likely: a zone set further up the view would not show in this search]: `Views/CreateSmallWorksView.swift` :514, `Views/EditProjectView.swift` :428, :441, `Views/WholesalersRevampViews.swift` :895, `Views/ProjectHealthSafetyView.swift` :2180, :3346, `Views/MaterialsAddWithCatalogueSheet.swift` :590, `Views/OrganisationWorkingHoursView.swift` :1201, `Views/PayrunSnapshotView.swift` :118, :124, `Views/CreateProjectView.swift` :517, `Views/OperativesView.swift` :919, `Views/EditMaterialView.swift` :60, `Views/ProjectDetailView.swift` :4706, :5343, `Views/MyScheduleView.swift` :1310, `Views/SiteAudit/SiteAuditRevampViews.swift` :281, `Views/MaterialsSendListSheet.swift` :802, :805, `Views/ManageUsersView.swift` :1523, `Views/ProjectsView.swift` :957, :960, `Views/Overtime/OvertimeViews.swift` :580, :582, `Views/DLScreens.swift` :762, :1109, :1117, `Views/MaterialsView.swift` :829. The one Android studied is My Schedule's "Choose a day" (`MyScheduleView.swift` :1308–1331; unset value `Date()` at :1313; `applySelectedDay` :1335–1336 takes `startOfDay` in the organisation's calendar, :820): with the phone in a far zone, the ring marks the phone's today and a pick can land on the neighbouring organisation day [Likely: read, not run]. Some pickers do set the zone (for example `DailyOverviewView.swift` :1417, `InsuranceAccreditationsView.swift` :557). Android known issue #135; Android launch checklist 6.6.
- **P180 (leave defaults).** `FirebaseBackend.swift` :1645–1646 reads the organisation's `annualLeaveDefaults` map with Swift `organizationAnnualLeaveDefaultsFromFirestore` (:1716), which falls back to `.default` per field. Web reads it with the rulebook's `parseAnnualLeaveDefaults` (`lib/settings/organizationSettings.ts` :230); Android does the same. They differ on text numbers ("28"), out-of-range months and negative days [Certain: Android known issue #119]. When the iPhone has no organisation answer it uses `.default` (`Models/AppModels.swift` :912, :932): a guess, where Android sends no map and lets the rulebook answer with `annualLeaveDefaultsPending` true. A question for you.
- **P181 (Tasks with no rule answer).** `Core/Rulebook+TaskViewing.swift`: `activeFilterCount` (:185–187) takes no answer as 0 filters (every task shown unfiltered); `filter` (:243) returns `[]` with no answer (:257–259). `visibleTasks` already returns nil with no answer (:154–156). Android shows "Couldn't load the rules — try again" in both cases (AGENTS.md hard rule 3). The two phones differ only when the engine fails. Android known issue #126 (b).
- **P182 (the week with no rule answer; optional).** `Core/OrganizationWeekSupport.swift` `weekDayKeys(containing:)` (:51) asks `organizationWeekDayKeys`, but with no seven-day answer works the week out in Swift as Monday-first (:60–64): a second calculator. Android shows "Couldn't load the rules — try again". Android known issue #122.
- **P167 (already numbered, no prompt yet).** `Core/AnnualLeaveEmploymentModel.swift` reads the pay profile as a raw document (`readPayProfileForLeave`, :20–27, `firestoreJSON(data)`) and passes it as `payProfileFields` to `annualLeaveEmploymentInput` (:92–96; `Core/Rulebook+AnnualLeaveTeam.swift` :186). Android reads it with the rulebook's `parsePayProfileDocument` first. Same figures today. Android known issue #111; `docs/reports/WAVE8_PLAN.md` P167.
- **P168 (already numbered, no prompt yet).** Weekend shading is decided in Swift: `Core/AnnualLeaveCalendarRules.swift` :14–17 and `Core/PayrollTimePolicyCatalog.swift` :199–202 (weekday 1 or 7), and the job grid's `index >= 5` (`Views/ProjectDetailView.swift` :1500, :1622). The rulebook's `isWeekendDayKey` already answers it, and iOS has a wrapper (`Core/Rulebook+BookingDayBreakdown.swift` :552). Same days today. Android known issue #116.
- **Left out: locking the claim approver, the compliance expiry switch and the evidence Remove buttons while saving.** You ruled on 14 Dec that Android matches the iPhone, which does not lock them; Android removes its locks instead (PR #193). Nothing to ask iOS.
- **Left out: tile labels that wrap instead of shrinking.** Android known issue #136 does not list it as a proposal.
- **Left out, older and not marked pending:** a firm booking edit queued offline (Android known issue #55 (5)) and white text on light fills (#23). They stay in those rows until you ask for them.

---

## PART A — paste into the iOS chat (P178, P179, P180, P181, P182, P167, P168)

```text
Task: small iOS changes from the Android chat: P178 (name unnamed controls), P179 (the organisation's zone on every date picker), P180 (read the organisation's leave defaults through the rulebook), P181 (Tasks with no rule answer), P182 (the week with no rule answer, optional), P167 (read the pay profile through the rulebook) and P168 (weekend shading from the rulebook). They need nothing from web.

Follow this repo's own process: AGENTS.md / CLAUDE.md, own branch, this repo's PR template (fill its 4-factor table: Web nothing, iOS these files, Android nothing, Shared rule existing exports only), independent review, ProjectPlannerTests green, no merge without the owner. The Android and web repos are read only from here: do not change them. Do not read or change production data. Ask the owner each question neutrally, saying what each choice means for real people; do not pick for him.

P178 — Unnamed controls (VoiceOver)
These Toggle("", …) use .labelsHidden() with no accessibilityLabel: Views/OrganisationMaterialCutOffSettingsView.swift :50, :93, :108; Views/OrganisationWarningsSettingsView.swift :739; Views/ManageUserProfileChrome.swift :311, :370; Views/OrganisationWorkingHoursView.swift :695; Views/SettingsHubSupportViews.swift :668; Views/DLComponents.swift :654. There are also fifteen DatePicker("", …), for example CreateSmallWorksView.swift :514, EditProjectView.swift :428 / :441, ProjectDetailView.swift :4706, DailyOverviewView.swift :1415, DLScreens.swift :762.
Ask: sweep the whole app for Toggle("", DatePicker("", Picker("" and similar unnamed controls, list each, and give each the words shown beside it (a title with .labelsHidden(), or .accessibilityLabel(title)), so VoiceOver reads the name. No visual change. Add a test that finds no unnamed control on these screens, if this repo has a pattern for it.

P179 — The organisation's zone on every date picker (Android known issue #135)
Many DatePickers set no zone; a quick search found about 28 of 45 with no .environment(\.timeZone, …) nearby, for example CreateSmallWorksView.swift :514, EditProjectView.swift :428 / :441, ProjectDetailView.swift :4706, DLScreens.swift :762, ManageUsersView.swift :1523, Overtime/OvertimeViews.swift :580 and MyScheduleView.swift :1310. On My Schedule's "Choose a day" (:1308–1331) the unset value is Date() (:1313) and applySelectedDay (:1335–1336) takes startOfDay in the organisation's calendar, so a pick made with the phone in a far zone may land on the neighbouring organisation day.
Ask: list every DatePicker in the app and whether it sets the organisation's zone (OrganizationRulebookContext.timeZone) directly or through a parent; set it on each one that does not, and read each pick as the organisation's calendar day. Test: a phone in Pacific/Kiritimati or Pacific/Pago_Pago, organisation in Europe/London, picking a day near midnight on "Choose a day" selects that day.

P180 — Leave defaults through the rulebook (Android known issue #119)
FirebaseBackend.swift :1645–1646 reads organizations/{id}.annualLeaveDefaults with Swift organizationAnnualLeaveDefaultsFromFirestore (:1716). Web reads the same map with the rulebook's parseAnnualLeaveDefaults (web lib/settings/organizationSettings.ts :230), and so does Android. They differ on text numbers ("28"), out-of-range months or days, and negative days.
Ask: add (or reuse) the CanonicalBusinessEngine wrapper for parseAnnualLeaveDefaults and use it there; remove the Swift parser. Test: "28" as text, month 13, -2 days, a missing endMonth.
OWNER QUESTION: with no engine answer (or before the organisation loads), the iPhone uses OrganizationAnnualLeaveDefaults.default (Models/AppModels.swift :912, :932), which is a guess; Android sends no map and the rulebook answers with annualLeaveDefaultsPending true. Should the iPhone (a) keep .default, or (b) do as Android does? Today the two differ only in that flag; it matters once a phone writes users documents.

P181 — Tasks with no rule answer (Android known issue #126 (b))
Core/Rulebook+TaskViewing.swift: activeFilterCount (:185–187) takes no answer as 0 filters, so every task shows unfiltered; filter (:243) returns [] with no answer (:257–259). visibleTasks already returns nil with no answer (:154–156).
OWNER QUESTION: when the rules give no answer, should the Tasks list (a) stay as today (an empty or unfiltered list), or (b) show "Couldn't load the rules — try again", as Android does and as visibleTasks's nil already allows? If (b): filter and activeFilterCount return nil with no answer and the Tasks screens show that state. Test: a stubbed engine with no answer.

P182 — The week with no rule answer (optional; Android known issue #122)
Core/OrganizationWeekSupport.swift weekDayKeys(containing:) (:51) asks organizationWeekDayKeys, but with no seven-day answer works the week out in Swift as Monday-first (:60–64). Android shows "Couldn't load the rules — try again".
OWNER QUESTION: (a) keep the Swift fallback, or (b) drop it (no week, and the callers show their "couldn't load" state)? Build only on (b).

P167 — The pay profile through the rulebook (Android known issue #111)
Core/AnnualLeaveEmploymentModel.swift reads the pay profile as a raw document (readPayProfileForLeave :20–27, firestoreJSON) and passes it as payProfileFields to annualLeaveEmploymentInput (:92–96). Ask: read it with the rulebook's parsePayProfileDocument first and pass that answer, as Android does. Same figures today; say if any test changes.

P168 — Weekend shading from the rulebook (Android known issue #116)
Core/AnnualLeaveCalendarRules.swift :14–17 and Core/PayrollTimePolicyCatalog.swift :199–202 decide a weekend from the weekday number in Swift, and the job grid uses index >= 5 (Views/ProjectDetailView.swift :1500, :1622). Ask: use the existing CanonicalBusinessEngine.isWeekendDayKey (Core/Rulebook+BookingDayBreakdown.swift :552) with the organisation's zone for each day shown, and remove the Swift checks (and their bypass-baseline lines). Same days today.

REPORT BACK: PR link, each item done or not (and why), the owner's answers for P180, P181 and P182, and anything that now looks or reads differently.
```

---

## PART B — paste into the iOS chat after web's P173 is merged (P177)

```text
Task: one iOS change from the Android chat, P177: no save waits for the server for ever. Do it only after web's P173 release (the save-wait number and words in the rulebook, in WRITE_TIMING.writeAckMs) is merged and synced into iOS from web's hand-off file (docs/ios-handoff/LATEST.md). Follow this repo's own process (AGENTS.md / CLAUDE.md): own branch, this repo's PR template, independent review, ProjectPlannerTests green, no merge without the owner. The Android and web repos are read only from here: do not change them. Do not read or change production data.

Owner decisions: 17 Nov (web docs/OWNER_DECISIONS.md :44, "A save never sticks on Saving…": 15 s, then an amber "waiting for the server" note, red "Not confirmed — reload and check" after about 90 s; a refusal brings Save back) and 23 Nov (:103, 20 s for certificate writes). Web's P173 report says which number the owner chose for these saves.
iOS bounds most writes with FirestoreWriteAck (Core/FirestoreWriteAck.swift :23, 15 s) and qualifications with BoundedWait (Views/OperativeQualificationsEditorView.swift :60, :734). These saves still await the server with no limit:
- Core/FirebaseBackend+PayeClaims.swift :189, :309, :328, :391, :440, :615 (claims, approve, the claim report, the personal site audit)
- Core/FirebaseBackend+FileReports.swift :64 (file report)
- FirebaseBackend.swift recordLegalPackAcceptance (:6771, write :6792), writeChangedRosterRow (:3644, writes :3662, :3677), updateOrganizationData (:2277, write :2290)
Ask: bound each with the rulebook's WRITE_TIMING.writeAckMs (not a Swift number), show the rulebook's amber and red sentences, and never show a plain failure while the write may still land; a late success runs the normal saved path, a late refusal the normal refusal. If FirestoreWriteAck.defaultTimeoutSeconds and writeWaitSeconds now differ from the rulebook's numbers, list them for the owner rather than changing them in this PR.
Tests: a stub server that never answers (amber at the limit, red at about 90 s), a late success and a late refusal for one claim save and the organisation settings save.

REPORT BACK: PR link, the saves bounded, and anything that now shows differently.
```

---

## Summary

| Proposal | One line | Part | Android known issue |
|---|---|---|---|
| P177 | Bound the claim, file report, legal pack, roster row and organisation settings saves with web's P173 number and words | B (after web P173) | #128, #137 |
| P178 | Name the unnamed `Toggle("")`, `DatePicker("")` and similar controls for VoiceOver (a sweep) | A | — |
| P179 | The organisation's zone on every date picker that lacks it (a sweep; "Choose a day" first) | A | #135, launch checklist 6.6 |
| P180 | Read `annualLeaveDefaults` with the rulebook's `parseAnnualLeaveDefaults`; what to show with no answer (owner question) | A | #119 |
| P181 | Tasks with no rule answer (owner question) | A | #126 (b) |
| P182 | The week with no rule answer (optional, owner question) | A | #122 |
| P167 | Read the pay profile with `parsePayProfileDocument` before the leave employment input | A | #111 |
| P168 | Weekend shading from `isWeekendDayKey` | A | #116 |

⏳ Waiting on you to paste PART A into an iOS chat (step 36 of `PARITY_ROADMAP.md`) · Next: PART B after web's P173 merges · Your move: paste PART A whenever you like.
