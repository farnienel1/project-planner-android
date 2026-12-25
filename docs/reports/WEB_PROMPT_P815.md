# Web prompt: P815, who may open Daily Overview, and where its links go for whoever may not

Paste into a web session. Found on 25 Dec 2026 on rulebook 1.178.0 while reading an operative's day on Android; read in the code, not tried.

## What happens today

Who may see Daily Overview is worked out in four places: not in operative mode, and the `dailyOverview` permission in effect.

| Where | How | Somebody who may not |
|---|---|---|
| Rulebook | only for the tile on Home: `homeQuickActionEligible` and `homeQuickActionChoices` (`staff-daily`) | the card is not offered |
| Website | `lib/permissions.ts` `canViewDailyOverview`; `DailyOverviewScreen.tsx` asks it | sent to the dashboard |
| Android | `mayOpenDailyOverview`: `homeQuickActionEligible('staff-daily', …)`, the tile's answer (since branch `rules-left`) | the page closes (since branch `tester-operative`) |
| iPhone | `UserStore.canViewDailyOverview`, asked for Home's card only | **the page opens.** Its rows are `dailyOverviewDay`'s, told who is looking (`dailyOverviewScopeFor`): an operative gets an empty day, a manager without the permission sees themselves and their own team |

Three links lead to the page without asking:

- `notificationDestination` answers `dailyOverviewDay` for a manager whose booking notice names no catalogue, and for
  `booking_hours_changed_by_owner` whatever the role.
- "Open day" on Not synced: `offlineSyncResultRows` gives every row with a day the button. An operative meets it when they were a manager
  while the change waited on the phone and are not any more; a manager when they never had the permission.
- A warning's day.

## What is needed

1. `canOpenDailyOverview(user, organizationId)` exported, with the rule above, beside `canOpenWeeklyReport`; `homeQuickActionChoices` and the
   website's `canViewDailyOverview` call it.
2. `notificationDestination` takes an optional `canOpenDailyOverview`. When it is `false` it never answers `dailyOverviewDay`.
   **For the owner:** what it answers instead. Proposed: `mySchedule` on that day.
3. `offlineSyncResultRows` takes the same optional value. When it is `false`, `dayKey` is null (no "Open day"), or the row names the page its day
   opens. **For the owner:** which. Proposed: no button.
4. Without the new values both answer as today.
5. Contract cases: an admin, a manager with and without `dailyOverview`, an operative, and an account with manager rights that is in operative
   mode; each notice above for each; one Not synced row with the value `false`.

## For the owner, in an iOS session

`DailyOverviewView` should ask the same question before it reads anything, and close when the answer is no.

## Android after the sync

`mayOpenDailyOverview` asks `canOpenDailyOverview`; the inbox and Not synced pass it on. Known issue #1040.
