# Web prompt: P790, the day a leave request was made, and one order for "Annual leave approvals"

Paste into a web session. Found on rulebook 1.167.0 while building "Annual leave approvals" on Android's Tasks page. Who sees a
request, and who may decide it, is the same in all three apps (`leaveDecisionQueue`). Only the order differs.

## What happens today

`leaveDecisionQueue` answers "in input order", and each app gives it a different order:

| App | Order on the Tasks page | Where |
|---|---|---|
| iPhone | Newest request first, by the stored `createdAt`, sorted in Swift after the queue | `TasksDetailView.swift` :507-518 (`pendingHolidayApprovals`) |
| Website | Latest first day of leave first (the store's own sort, kept by the queue) | `holidayStore.ts` :463, then `getPendingHolidayApprovalsForUser` |
| Android | As the records were read, in no order a person would recognise | `LeaveApprovalsData.kt` |

Android can do neither: it reads leave only through `parseHolidayDocument`, which does not give `createdAt`. The iPhone and the
website read that field from the document themselves, and both use the present time when it is missing, so an old record without one
comes first on the iPhone.

## What is needed

1. `parseHolidayDocument` (and `parseHolidayDocuments`) also answers `createdAt`: when the request was made, epoch milliseconds,
   through `documentInstantMs`, present only when stored. The same way as `cancellationRequestedAt` (1.132.0, P299).
2. One order from `leaveDecisionQueue`, so no app sorts: the owner says which. The iPhone's (newest request first) is the one a
   person deciding would expect. For a cancellation request, whether it counts from the day the leave was asked for (the iPhone
   today) or from `cancellationRequestedAt`.
3. A record with no `createdAt`: a fixed place (last), never "now". Equal times: by `startDayKey`, then by id, so the order never
   jumps.
4. Contract cases: two requests made on different days; a cancellation request among them; one without `createdAt`; two made at the
   same moment.
5. `docs/RULEBOOK.md` §9 says the order in words. The website and the iPhone then drop their own sort for this list.

Annual leave's own Team page ("Waiting for you") uses the same queue on Android, so it would take the same order. Say if it should not.

## Android after the sync

Nothing to add but the sync and a test: `leaveWaitingFor` is the one place that asks the queue, for both pages (known issue #843).
