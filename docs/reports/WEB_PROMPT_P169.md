# Web prompt: Android proposal P169 (on-site hours, including a finish after midnight)

Written 12 Dec 2026 from the Android chat, so that Android known issue #114 can be closed. Checked against Android `main` `8b417dd` (mirror 1.122.2), web `5ff59d8` (rulebook 1.122.3) and iOS `6362bd1`. Every file:line below was re-read at those commits.

The problem in one paragraph: the booking editor's "This booking at a glance" header shows "15h on site". Both phones work that number out themselves, as finish minus start of the two times on screen. Android does it in Kotlin (`BookingEditorController.kt` :401, `(i.end - i.start) / 60.0`, since PR #131; :378 before). iOS does it in Swift (`BookingHoursEditSheet.swift` :889–893, `onSiteHours`, "owner decision 2"). The rulebook only formats the number (`onSiteHoursText`, `lib/canonical/bookingHoursText.ts` :89–93). It never works it out. Android's rule is that no hours are worked out in Kotlin (AGENTS.md hard rule 3), so the line is on the bypass allowlist (`scripts/rulebook-bypass-allowlist.txt` line 4) until the rulebook can answer.

## For you (6 lines)

1. **Order.** This prompt is independent of every earlier one (it touches nothing they ask for). Paste it into a **web** chat in `project-planner-web` whenever you like. It is low priority, because nothing on screen is wrong today (see "What was checked").
2. It is one small rulebook release: one new function for on-site hours, with its tests and the usual hand-off file for the iPhone.
3. The web chat will ask you **one question**: when the finish is before the start (for example 22:00 to 02:00), is that a shift past midnight (4 hours on site) or a mistake (no on-site figure)? The recommended answer is "past midnight", the rule bookings already follow everywhere else. Let it finish, get its independent review and merge it when the checks are green.
4. Nothing here reads or changes live data, Firebase rules, indexes, Cloud Functions, billing or Firebase settings.
5. **For the iPhone:** after web merges, paste the section "For an iOS session" into an **iOS** chat in `project-planner-ios`. It switches the iPhone to the new function.
6. When web reports the new rulebook version, type `rulebook <VERSION> merged` in the Android chat (for example `rulebook 1.123.0 merged`). Android syncs it in its own PR titled "Sync rulebook <VERSION>". Then a second PR calls the new function and closes known issue #114.

## What was checked and left out

- **Nothing in the packed rulebook already gives on-site hours from two clock times** [Certain: grep of Android's `core/rulebook/src/main/assets/canonical/canonical-manifest.json` (1.122.2) and web's `lib/canonical/dist/canonical-manifest.json` (1.122.3)]. So #114 cannot be fixed on Android today, and P169 is needed. The closest exports, and why each one does not fit:
  - `onSiteHoursText({ hours, onSiteHours })` (`bookingHoursText.ts` :89–93) takes on-site hours as an **input**. It also gives the whole line "17.5 hours · 15h on site", and neither phone shows that line: both show "15h on site" on its own, under the hours count (iOS `BookingHoursEditSheet.swift` :1053, `"\(formatHours(onSiteHours))h on site"`; Android `strings_booking_edit.xml` :10, `%1$sh on site`, after `formatOverviewHours`). No web screen calls `onSiteHoursText` either (only its test, `bookingHoursText.test.ts` :67) [Certain: grep of web outside `dist`].
  - `slotInterval({ workStartTime, workEndTime })` (`engine.ts` :583) gives minutes, not hours, so a phone would still subtract. It also turns equal or blank times into the organisation's whole day, not "no on-site figure" [Certain: node on Android's packed 1.122.2: 22:00–02:00 gave `{ start: 1320, end: 1560 }`, 08:00–08:00 gave `{ start: 450, end: 960 }`].
  - `wallHours` (`payrollHours.ts` :419–422) and `clockSpanHours` (`bookingHoursExplanation.ts` :97–103) already work out finish minus start, adding 24 hours when the finish is earlier. Both are private helpers of `payrollHoursResult` and the hours explanation, not exports.
- **How iOS treats a finish before the start** [Certain: iOS `6362bd1`]. `BookingHoursEditSheet.swift` :889–893:
  ```swift
  let span = endMinutes - startMinutes
  if allowsOvernight && span < 0 { return Double(span + 24 * 60) / 60.0 }
  return Double(max(0, span)) / 60.0
  ```
  `allowsOvernight` (:558–561) is true only for the timesheet reviewer's Edit hours (`TimesheetManagerReviewSupport.swift` :628, `.withAmountPreview(allowsOvernight: true)`, RULEBOOK 1.46.0). Every booking flow leaves it off, and then a finish before the start gives 0.
- **Neither phone shows on-site hours for a finish after midnight today** [Certain, by reading the code]. iOS shows the figure only inside the glance header (:1046–1053), and the glance needs `endMinutes > startMinutes` (`showsGlance`, :880–882). So iOS's overnight branch at :892 is never seen on screen. Android's glance needs `valid = i.end > i.start` (`BookingEditorController.kt` :370, :371). The two apps agree on every figure they show. #114 is about where the sum is done, not a wrong number. The overnight case matters once a phone shows the glance for an overnight booking (iOS's timesheet Edit hours, or a future Android one).
- **Web already treats a finish before the start as past midnight** in every booking rule: `slotInterval` (`engine.ts` :587, RULEBOOK 1.13.0 §5), `wallHours`, `clockSpanHours`, the timesheet line display (`timesheetLineDisplay.ts` :197) and `revisedPayrollLineTimesError` (`timesheetLineEdit.ts` :52–62, 1.46.0: only blank or equal times are refused). The recommended answer to the owner question in the prompt follows that rule.
- **Not asked:** the hours count, the tiles and the Save label. Both phones already take those from the rulebook (`bookingHoursCountText`, `bookingHoursTiles`, `saveHoursLabel`).
- **Web is one version ahead of Android's mirror** (1.122.3 against 1.122.2). That sync is separate and not asked here.
- **No new owner question numbers are opened by this prompt.** The web chat asks its one question in its own numbering, as before.

---

## Paste into the web chat (P169)

```text
Task: one small rulebook release with one proposal from the Android chat, P169: a packed function that gives a booking's on-site hours (finish minus start, clock time) from its two times, so the phones stop working the number out themselves. Low priority: no figure on screen is wrong today.

CONTEXT
- The Android app (project-planner-android) runs the packed rulebook (lib/canonical → dist/canonical-business.js) through RulebookEngine, the twin of iOS CanonicalBusinessEngine.swift. It never writes a business rule in Kotlin, not even as a stopgap.
- The booking editor's glance header shows "15h on site" under the hours count. RULEBOOK §4.3 (docs/RULEBOOK.md :180) names onSiteHoursText (lib/canonical/bookingHoursText.ts :89–93, "on site = finish − start, clock time"), but that function takes onSiteHours as an INPUT. So each phone works it out: iOS in Swift (BookingHoursEditSheet.onSiteHours, BookingHoursEditSheet.swift :889–893, "owner decision 2"), Android in Kotlin (BookingEditorController.kt :401, (end − start) / 60). Android's CI bypass guard flags that line (Android known issue #114).
- iOS today: span = endMinutes − startMinutes; when allowsOvernight (timesheet reviewer's Edit hours only, RULEBOOK 1.46.0) and span < 0 it adds 24 hours; otherwise it gives max(0, span) / 60. Android has no overnight case (it shows the glance only when end > start). Both phones show the figure only when finish > start today, so they agree on screen.
- What web already has: slotInterval (engine.ts :583; exported, but it gives minutes and turns equal or blank times into the organisation's day), and the private helpers wallHours (payrollHours.ts :419–422) and clockSpanHours (bookingHoursExplanation.ts :97–103), which already give finish − start with +24 h when the finish is earlier. parseClockMinutes (engine.ts :434) reads "HH:mm".
- Android and iOS are read only from here. Do not change either repo.
- Follow this repo's AGENTS.md / CLAUDE.md: Rule 0; CLAUDE.md rule 3 (export through lib/canonical/bundleEntry.ts, a test in lib/canonical/canonical.test.ts or bookingHoursText.test.ts, docs/CANONICAL_ARCHITECTURE.md updated); CLAUDE.md rule 6 (update the rule text in docs/RULEBOOK.md §4.3 next to onSiteHoursText, bump Version (minor) with a "### <version> — <date>" changelog entry, run npm run build:canonical and npm run rulebook:handoff, and give the owner docs/ios-handoff/LATEST.md as the iOS follow-on). npm test green.
- Do not read, query or change production data, and do not deploy. No Firebase rules, indexes, Cloud Functions or Firebase project settings change. Billing is not touched.

ASK
1. Before adding anything, search lib/canonical for an export that already gives these hours. If there is one, reuse it, say which, and skip step 2.
2. Add and pack a function (name your choice; suggested onSiteHoursBetween). Both phones hold the editor's times as "HH:mm" text (iOS startText / endText; Android writes workStartTime / workEndTime), and that is how bookings store them, so take the two strings:
     onSiteHoursBetween(startTime: string, endTime: string) → number | null
   - Hours, finish minus start, clock time, rounded as the other hours helpers round (say which).
   - Read each time as parseClockMinutes (engine.ts :434) already reads it ("HH:mm" or "H:mm", or a number of minutes from 0 to 1440), so the apps and the rulebook agree on what a time is. null when either time is blank or not something parseClockMinutes accepts, or when the two are equal (no on-site figure; onSiteHoursText then gives the count alone).
   - A finish before the start: see the owner question below.
   Reuse the logic of wallHours / clockSpanHours (one copy: have them call the new function, or share a helper) rather than writing a third one. Plain JSON in and out.
   The existing helpers must keep their current answers for equal or blank times: clockSpanHours (bookingHoursExplanation.ts :101) gives 24 h for equal times, and wallHours (payrollHours.ts :422–428) falls back to the slot's hours when the times are equal or blank. If they share code with the new function, share only the finish-minus-start (+24 h) step; the null for equal or blank times stays in the new public function only. Add tests that pin those old answers (equal and blank times through payrollHoursResult and the hours explanation) before refactoring.
3. Optional, recommended: both phones show only "15h on site" (not onSiteHoursText's whole "17.5 hours · 15h on site" line). Add onSiteHoursLabel(startTime, endTime) → "15h on site", or "" when onSiteHoursBetween is null, using the same h() wording as onSiteHoursText. Keep onSiteHoursText as it is.

OWNER QUESTION (ask the owner in plain English, with your recommendation; do not pick yourself)
When the finish is before the start (22:00 to 02:00), is that (a) a shift past midnight: 4 hours on site, the same as slotInterval (RULEBOOK 1.13.0 §5), wallHours and the timesheet Edit hours (1.46.0) already treat it, or (b) no on-site figure (null), as the iPhone's booking flows show today (they refuse those times before saving)? Recommended: (a). Booking flows that refuse a finish before the start still refuse it with their own rule; this function only reports hours. Record the answer in RULEBOOK §4.3.

RULES FOR THIS JOB
- Nothing a web user sees changes (no web screen calls onSiteHoursText today).
- Own branch, independent review. Use this repo's own PR template (its 3-factor table: Web / iOS / Shared rule) and fill it from the table below; put the Android line in the PR's notes. Do not merge without the owner.

| | What changes | Files |
|---|---|---|
| Web | Nothing a user sees; wallHours / clockSpanHours share the new helper | lib/canonical/payrollHours.ts, lib/canonical/bookingHoursExplanation.ts |
| iOS | Nothing in this PR (hand-off file for the iOS chat; then BookingHoursEditSheet.onSiteHours calls the new function) | docs/ios-handoff |
| Android | Nothing in this PR (synced later in "Sync rulebook <VERSION>"; then BookingEditorController calls the new function and closes known issue #114) | — |
| Shared rule | P169: onSiteHoursBetween (and onSiteHoursLabel) | lib/canonical/bookingHoursText.ts, lib/canonical/bundleEntry.ts, docs/RULEBOOK.md, lib/canonical/dist |

TESTS (canonical.test.ts or bookingHoursText.test.ts, plus cross-platform-contract.json samples if this repo keeps them for hours helpers)
- 07:30–17:00 → 9.5; 08:00–08:15 → 0.25; 22:00–02:00 → 4 (or null, per the owner's answer); 00:00–23:59 → 23.98 (or as rounded); 08:00–08:00 → null; "" or "8am" → null.
- onSiteHoursLabel: "9.5h on site", "" for null.
- wallHours / payrollHoursResult and the hours explanation give the same figures as before (existing tests stay green), including new tests that pin today's answers for equal times (clockSpanHours 24 h; wallHours the slot's hours) and blank times (the slot's hours).
- onSiteHoursBetween accepts what parseClockMinutes accepts: "7:30"–"17:00" → 9.5; 450 and 1020 (minutes) → 9.5; "25:00" → null.

REPORT BACK: PR link, the new rulebook version, the function name(s) and exact signature(s), the rounding used, the owner's answer on a finish before the start, and the iOS hand-off file name. End with one line the owner can copy: "rulebook X.Y.Z merged".
```

---

## For an iOS session (after web merges; do not do this in web)

```text
Task: one small iOS change from the Android chat, P169 (iOS side). Do it only after web's P169 release is merged and the rulebook is synced into iOS from web's hand-off file (docs/ios-handoff/LATEST.md). Own branch and PR, this repo's normal process, independent review, no merge without the owner.

BookingHoursEditSheet.onSiteHours (Project Planner/Views/BookingHoursEditSheet.swift :889–893) works out on-site hours in Swift: endMinutes − startMinutes, +24 h when allowsOvernight and the finish is earlier, else max(0, span). Web's new packed function (suggested name onSiteHoursBetween(startTime, endTime), see web's report for the final name and the owner's answer on a finish before the start) now gives the same number.
Ask: add the CanonicalBusinessEngine wrapper and use it for the glance line (:1053), passing startText / endText. If the engine has no answer, show no on-site line (do not fall back to the Swift sum). If web also added onSiteHoursLabel, use it for the whole "15h on site" text. Remove onSiteHours and, if it is listed, its line on the iOS bypass baseline.
Tests: a ProjectPlannerTests case for 07:30–17:00, equal times and 22:00–02:00 (with allowsOvernight on and off), matching web's answers.

REPORT BACK: PR link, the wrapper name, and anything that now shows differently.
```

---

## Summary

| Proposal | One line | Where | What Android does after it lands |
|---|---|---|---|
| P169 | A packed `onSiteHoursBetween(startTime, endTime)` (and ideally `onSiteHoursLabel`), with the finish-before-start rule decided by the owner and written in RULEBOOK §4.3 | Web, then iOS | "Sync rulebook <VERSION>", then `BookingEditorController` asks the rulebook for the on-site figure, its line leaves `scripts/rulebook-bypass-allowlist.txt`, and known issue #114 closes |

⏳ Waiting on the owner to paste the web part into a web chat (low priority) · Next: web's release, then the iOS part, then "Sync rulebook <VERSION>" and the #114 fix on Android · Your move: paste the web part when convenient; when web reports a version, type `rulebook <VERSION> merged` here.
