# Review follow-ups still open (updated 22 Dec 2026)

The docs items from the 20–21 Dec reviews were done in the docs catch-up PR (branch `docs-catchup-21dec`): checklist
and known-issue wording, new known issues #390–#393, and `docs/reports/WEB_PROMPT_P350_P352.md`. What is left:

## Code (tidy PRs in flight, 22 Dec)

- #287: `BookingToast` reads operative mode once at start (a role change is not picked up); its icon (CalendarMonth vs
  iOS `calendar.badge.plus`); the comment about waiting behind the app lock is wrong (the toast is lost, as on iOS).
- #288: the leave tile has no spoken label (TalkBack reads "AL, button").
- #285: an apostrophe inside CDATA is not flagged by `check-string-resources.sh`.
- #290: a blank category opened in the material line editor saves "Other" (compare against `OTHER`); `MaterialLineCard`
  long-press outside the `PPCard` clip (add `onLongClick` to `PPCard`).
- #291: P380(c) duplicates the copied empty-state line; loading has no weak-signal note; a blank company name is hidden
  (iOS shows "Organisation").
- #292: a late signature refusal is lost if the H&S page is closed (`SharedFlow` with no replay); a double sign before
  confirm clears the mark early.
- #293: the Task tile is hidden until the viewer loads; role preview.
- #295: `lastAttemptAtMs` is shared across accounts (clear it on a uid change).
- #302: `OnboardingDismisser` RulesUnavailable after the send may bring the card back though the write lands (add a
  comment); the `onboardingTarget` KDoc ("Manage users… not built") is stale.
- #304: `JsCalls` date arguments (`new Date(s)`) should refuse ISO text with no Z or offset; `beginSend` KDoc and two
  test comments still cite 20 Dec "Quote only"; `TimeInput` not checked at the largest text.
- #307: `JobVisibilityData.kt:109` / `JobEditor.kt:403` turn a stored value that is not a list into `[]` (pass it
  through instead).
- #308: `CatalogueCsvScreens.kt:378` limit line in Ink2 where iOS uses its muted colour.
- #314: the Hub's "See all" shares `showAllAssigned` with Tracking (iOS has separate flags); tiles stack above 1.3×
  text (consider a width-aware rule; `JobDayListSection` uses `> 1f`).
- #315: `UserDeleteNotices` is not organisation-scoped (store the org id or clear on an organisation switch); the
  Failed / RulesUnavailable "nothing written" text is not always true for an operatives manager; undated bookings
  (known issue #390).
- #316: `removeIssue` on the legacy second document returns NothingToRemove silently: add feedback the owner can see.
- #319: `online` defaults to `flowOf(true)` in `HomeOverviewData` / `WarningsData.clashes`, so a caller that omits it
  is treated as online.
- #320: `HolidayDecisionNoteRulesTest.kt:14` KDoc still says `HolidayRowView` shows "Note: …".
- #321: the canned `bookingLeaveConflicts` inputs were edited by hand (re-record them).
- `PeopleViewModels.kt` ~415: `noticePersonOf` sits between `nameOf` and its doc comment; `PeopleDataTest`: rebuild
  ollie from the original record plus `profilePhotoURL`.

## Owner questions

- #294: known issue #53's reversal changes timings: needs the owner's OK.
- #304 / known issue #340: iOS closes the delivery calendar on a day tap; Android keeps it open until OK.

## Rulebook questions and the next web prompt (see `WEB_PROMPTS_STATUS.md`)

- #315 (pre-existing): `parseUserDocument` falls back to the combined name field where iOS `fullName` shows the email.
- P450 (blocked / trial-blocked login messages and the login-block rule into `lib/canonical`); a multi-day slots
  export (#303); a day-bookable leave rule (known issue #310 (g)); iOS `saveBookingChange` permission for non-ghosts
  (known issue #310 (h), an iOS proposal).
