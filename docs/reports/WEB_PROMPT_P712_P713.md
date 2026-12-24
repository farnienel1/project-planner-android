# Web prompt: P712 and P713, two booking rules Android had to put together

Paste into a web session. Found on Android on 24 Dec 2026, rulebook 1.164.0, while fixing Book people and Replace.

## P712: what an online Replace does

`offlineReplaceReplayDecision` (`lib/canonical/offlineReplace.ts`) answers for a Replace queued offline: when a replaced
booking is already gone it carries on (`createOnly`, or `apply` for the ones left). Online, `bookingReplaceWrite.ts` and
the iPhone's `runReplaceTransaction` refuse the whole Replace instead, each in its own code. Android still carries
on, because no rulebook function says otherwise; its fix waits for this answer.

There is one case the three may treat differently. The server saves the Replace, its reply is lost, and Firestore runs
the transaction again. The replaced booking is then gone because of this very Replace. The right answer is
"saved", found by looking for the new booking (or its tombstone). Web and the iPhone do not read the new booking, so they would say
"already removed on another device" although it was saved.

Please add one function for an online Replace. In: the new booking (exists, tombstoned) and each replaced booking as read
in the transaction, with the fingerprint the booker saw. Out: apply, already saved, or a refusal with its words (first one
in order: already gone, changed, not allowed). Then use it on web, with contract samples for: one of two gone, one gone and
one changed in both orders, and the run again after a lost reply.

## P713: "already on this job" for managers

`schedulablePeople` (`lib/canonical/bookingWizard.ts`) works out `hasBookingOnJob` from `{ operativeId, projectId, status }`.
A manager's or admin's bookings are in `managerSiteBookings` (`userId`, `locationType`, `locationId`), so they never count
unless the app reshapes them, as Android now does with `bookingJobId`.

Please let it take manager bookings as they are stored, with a contract sample for a manager booked on the job, on another
job and in the office.

## For the iPhone

`ScheduleOperativeView.swift` saves a manager or admin chosen in Book people as an operative's booking (`bookings`). Web and
now Android save a manager booking (`managerSiteBookings`), as `scheduleQuickAddTarget` says. Please add it to the iOS
hand-off.
