# iOS prompt: Android proposals P177–P182 (iPhone only)

Written 14 Dec 2026 from the Android chat. It gathers every iPhone proposal that was waiting for a number or was raised since 12 Dec. Checked against iOS `main` `9ca3b11` (12 Dec, mirror 1.122.3), web `5ff59d8f` (rulebook 1.122.3) and Android `main` `0a22aef`. Every iOS file:line below was re-read at `9ca3b11`; where an Android doc cited an older iOS line, the line here is the current one.

These are **proposals for you**, done in an iOS chat through the iOS repo's own process (its own branch, PR template, review and tests). The Android chat never changes the iOS repo (AGENTS.md hard rule 1).

## For you (6 lines)

1. **Order.** PART A needs nothing from web: paste it into an **iOS** chat in `project-planner-ios` any time (step 28 of `docs/reports/PARITY_ROADMAP.md`).
2. **PART B (P177)** waits for web's P173 (`WEB_PROMPT_P172_P176.md` PART A), because it uses the save-wait numbers and words web puts in the rulebook (step 30).
3. PART A asks you **one question** (P181): when the rules give no answer, should the Tasks list say "Couldn't load the rules — try again", as Android does, instead of showing an empty or unfiltered list? Recommended: yes, so both phones match and neither guesses.
4. Let each part finish, get its independent review, and merge it when the checks are green.
5. Nothing here reads or changes live data, Firebase rules, indexes, Cloud Functions, billing or Firebase settings.
6. Nothing to sync on Android afterwards. Tell the Android chat when each PR merges, so it can close the matching known issues.

## What was checked and left out

- **P177 (bounded saves).** Owner decision 17 Nov (web `docs/OWNER_DECISIONS.md` :44, "A save never sticks on Saving…": amber "waiting for the server" note, red "Not confirmed — reload and check" after about 90 s) and 23 Nov (:103, at most 20 s per write). iOS already bounds some saves (`Core/BoundedWait.swift` :18; `Views/OperativeQualificationsEditorView.swift` :60 `writeWaitSeconds = 20`, :734; `Core/FirestoreWriteAck.swift`). These still await the server with no limit [Certain: read; no `BoundedWait` in either file]: `Core/FirebaseBackend+PayeClaims.swift` :189, :309, :328, :391, :440, :615; `Core/FirebaseBackend+FileReports.swift` :64; `FirebaseBackend.swift` `recordLegalPackAcceptance` (:6771, the write at :6792), `writeChangedRosterRow` (:3644, writes at :3662 and :3677), `updateOrganizationData` (:2277, the write at :2290). Android bounds all of these (known issue #128). Still a real iPhone gap.
- **P178 (unnamed switches).** Nine `Toggle("", …)` with `.labelsHidden()` and no `accessibilityLabel` and no combined parent element within 25 lines [Certain: read]: `Views/OrganisationMaterialCutOffSettingsView.swift` :50, :93, :108; `Views/OrganisationWarningsSettingsView.swift` :739; `Views/ManageUserProfileChrome.swift` :311, :370; `Views/OrganisationWorkingHoursView.swift` :695; `Views/SettingsHubSupportViews.swift` :668; `Views/DLComponents.swift` :654. VoiceOver reads each as a bare "Switch". Also `Views/DailyOverviewView.swift` :1415 `DatePicker("", …)` with no label nearby [Likely: read].
- **P179 (Choose a day).** `Views/MyScheduleView.swift` :1308–1331: the "Choose a day" `DatePicker` sets no zone or calendar, and its unset value is `Date()` (:1313); `applySelectedDay` (:1335–1336) then takes `calendar.startOfDay(for:)` in the organisation's calendar (:820). With the phone in a far zone, the ring marks the phone's today and a pick can land on the neighbouring organisation day [Likely: read, not run]. Every other picker sets `.environment(\.timeZone, OrganizationRulebookContext.timeZone)` (for example `DailyOverviewView.swift` :1417, `InsuranceAccreditationsView.swift` :557). Android known issue #135; Android launch checklist 6.6.
- **P180 (leave defaults).** `FirebaseBackend.swift` :1645–1646 reads the organisation's `annualLeaveDefaults` map with Swift `organizationAnnualLeaveDefaultsFromFirestore` (:1716), which falls back to `.default` per field. Web reads it with the rulebook's `parseAnnualLeaveDefaults` (`lib/settings/organizationSettings.ts` :230); Android does the same. They differ on text numbers ("28"), out-of-range months and negative days [Certain: Android known issue #119, node on 1.122.2].
- **P181 (Tasks with no rule answer).** `Core/Rulebook+TaskViewing.swift`: `activeFilterCount` (:185–187) takes no answer as 0 filters (every task shown), and `filter` (:243–262) returns `[]` with no answer (:256–258). `visibleTasks` already returns nil with no answer (:154–156). Android shows "Couldn't load the rules — try again" in both cases (AGENTS.md hard rule 3). The two phones differ only when the engine fails. Android known issue #126 (b).
- **P182 (the week with no rule answer; optional).** `Core/OrganizationWeekSupport.swift` `weekDayKeys(containing:)` (:51) asks `organizationWeekDayKeys`, but with no seven-day answer works the week out in Swift as Monday-first (:60–64): a second calculator. Android shows "Couldn't load the rules — try again". Android known issue #122.
- **Left out: locking the claim approver, the compliance expiry switch and the evidence Remove buttons while saving.** You ruled that Android matches the iPhone, which does not lock them, so Android removes its locks instead. Nothing to ask iOS.
- **Left out: tile labels that wrap instead of shrinking.** Android known issue #136 does not list it as a proposal: its item (7) differences are questions for you about Android's look, not asks for iOS.
- **Left out, older and not marked pending:** a firm booking edit queued offline (Android known issue #55 (5), a question for an iOS session) and white text on light fills (#23). They stay in those rows until you ask for them.

---

## PART A — paste into the iOS chat (P178, P179, P180, P181, P182)

```text
Task: small iOS changes from the Android chat: P178 (name the unnamed switches), P179 (Choose a day in the organisation's zone), P180 (read the organisation's leave defaults through the rulebook), P181 (Tasks with no rule answer), and P182 (the week with no rule answer, optional). They need nothing from web.

Follow this repo's own process: AGENTS.md / CLAUDE.md, own branch, this repo's PR template (fill its 4-factor table: Web nothing, iOS these files, Android nothing (it already does this), Shared rule existing exports only), independent review, ProjectPlannerTests green, no merge without the owner. The Android and web repos are read only from here. Do not read or change production data.

P178 — Unnamed switches (VoiceOver reads "Switch")
These Toggle("", …) use .labelsHidden() with no accessibilityLabel: Views/OrganisationMaterialCutOffSettingsView.swift :50, :93, :108; Views/OrganisationWarningsSettingsView.swift :739; Views/ManageUserProfileChrome.swift :311, :370; Views/OrganisationWorkingHoursView.swift :695; Views/SettingsHubSupportViews.swift :668; Views/DLComponents.swift :654. Also check Views/DailyOverviewView.swift :1415 DatePicker("", …).
Ask: give each the words shown beside it (Toggle(title, isOn:) with .labelsHidden(), or .accessibilityLabel(title)), so VoiceOver reads the name. No visual change. Add a UI or unit test that finds no unnamed switch on these screens, if this repo has a pattern for it.

P179 — Choose a day in the organisation's zone (Android known issue #135)
Views/MyScheduleView.swift :1308–1331: the "Choose a day" DatePicker sets no zone, unlike the other pickers (DailyOverviewView.swift :1417, InsuranceAccreditationsView.swift :557). applySelectedDay (:1335–1336) then takes calendar.startOfDay in the organisation's calendar, so a pick made with the phone in a far zone may land on the neighbouring organisation day.
Ask: add .environment(\.timeZone, OrganizationRulebookContext.timeZone) to that picker, and read the pick as the organisation's calendar day (as the other pickers do), not the phone's. Test: a phone in Pacific/Kiritimati or Pacific/Pago_Pago, organisation in Europe/London, picking a day near midnight selects that day.

P180 — Leave defaults through the rulebook (Android known issue #119)
FirebaseBackend.swift :1645–1646 reads organizations/{id}.annualLeaveDefaults with Swift organizationAnnualLeaveDefaultsFromFirestore (:1716). Web reads the same map with the rulebook's parseAnnualLeaveDefaults (web lib/settings/organizationSettings.ts :230), and so does Android. They differ on text numbers ("28"), out-of-range months or days, and negative days.
Ask: add (or reuse) the CanonicalBusinessEngine wrapper for parseAnnualLeaveDefaults and use it there; with no engine answer keep today's .default (say so in the PR). Remove the Swift parser. Test: "28" as text, month 13, -2 days, a missing endMonth.

P181 — Tasks with no rule answer (Android known issue #126 (b))
Core/Rulebook+TaskViewing.swift: activeFilterCount (:185–187) takes no answer as 0 filters, so every task shows unfiltered; filter (:243–262) returns [] with no answer (:256–258). visibleTasks already returns nil with no answer (:154–156).
Ask the owner first (plain English, with the recommendation): when the rules give no answer, should the Tasks list show "Couldn't load the rules — try again" (as Android does, and as visibleTasks's nil already allows) instead of an empty or unfiltered list? Recommended: yes. If yes: filter and activeFilterCount return nil with no answer and the Tasks screens show that state. Test: a stubbed engine with no answer.

P182 — The week with no rule answer (optional; Android known issue #122)
Core/OrganizationWeekSupport.swift weekDayKeys(containing:) (:51) asks organizationWeekDayKeys, but with no seven-day answer works the week out in Swift as Monday-first (:60–64). Android shows "Couldn't load the rules — try again".
Ask the owner whether to drop the Swift fallback (return no week, and the callers show their "couldn't load" state). Recommended: yes, for the same reason as P181. Only build it if he says yes.

REPORT BACK: PR link, each item done or not (and why), the owner's answers for P181 and P182, and anything that now looks or reads differently.
```

---

## PART B — paste into the iOS chat after web's P173 is merged (P177)

```text
Task: one iOS change from the Android chat, P177: no save waits for the server for ever. Do it only after web's P173 release (the save-wait numbers and words in the rulebook) is merged and synced into iOS from web's hand-off file (docs/ios-handoff/LATEST.md). Follow this repo's own process: own branch, PR template, independent review, ProjectPlannerTests green, no merge without the owner.

Owner decisions: 17 Nov (web docs/OWNER_DECISIONS.md :44, "A save never sticks on Saving…": stay on the page with an amber "waiting for the server" note, red "Not confirmed — reload and check" after about 90 s; a refusal brings Save back) and 23 Nov (:103, at most 20 s per write; web's P173 report says which number the owner chose).
iOS already does this for qualifications (Views/OperativeQualificationsEditorView.swift :60 writeWaitSeconds, :734 BoundedWait.run; Core/BoundedWait.swift :18). These saves still await the server with no limit:
- Core/FirebaseBackend+PayeClaims.swift :189, :309, :328, :391, :440, :615 (claims, approve, the claim report, the personal site audit)
- Core/FirebaseBackend+FileReports.swift :64 (file report)
- FirebaseBackend.swift recordLegalPackAcceptance (:6771, write :6792), writeChangedRosterRow (:3644, writes :3662, :3677), updateOrganizationData (:2277, write :2290)
Ask: bound each with BoundedWait using web's new timing constants (not Swift numbers), show the rulebook's amber and red sentences, and never show a plain failure while the write may still land; a late success runs the normal saved path, a late refusal the normal refusal. Replace writeWaitSeconds / waitingForServerMessage in OperativeQualificationsEditorView with the rulebook's constants too.
Tests: a stub server that never answers (amber at the limit, red at about 90 s), a late success and a late refusal for one claim save and the organisation settings save.

REPORT BACK: PR link, the saves bounded, and anything that now shows differently.
```

---

## Summary

| Proposal | One line | Part | Android known issue |
|---|---|---|---|
| P177 | Bound the claim, file report, legal pack, roster row and organisation settings saves with web's P173 timings and words | B (after web P173) | #128 |
| P178 | Name the nine unnamed `Toggle("")` (and one `DatePicker("")`) for VoiceOver | A | — (accessibility parity with Android's named switches) |
| P179 | "Choose a day" in the organisation's zone, the pick read as an organisation day | A | #135, launch checklist 6.6 |
| P180 | Read `annualLeaveDefaults` with the rulebook's `parseAnnualLeaveDefaults` | A | #119 |
| P181 | Tasks: no rule answer shows "Couldn't load the rules" (owner question) | A | #126 (b) |
| P182 | The week: drop the Swift Monday-first fallback (optional, owner question) | A | #122 |

⏳ Waiting on you to paste PART A into an iOS chat (step 28 of `PARITY_ROADMAP.md`) · Next: PART B after web's P173 merges · Your move: paste PART A whenever you like.
