# Web prompt: the "Booking cancelled" input from a stored booking (P550)

Written 23 Dec 2026 from the Android chat, against the rulebook mirror 1.140.0. Android branch `booking-cancelled-notices`
(parity A32, known issue #480) sends the "Booking cancelled" notice as RULEBOOK §13 (1.138.0 / 1.138.1) says. One small
step is still copied in each app.

## For you

1. Open a **web** chat in `project-planner-web` and paste the block below.
2. Let it finish, get its independent review, and merge it when the checks are green.
3. In the Android chat, type `rulebook <VERSION> merged`. Android syncs it in its own "Sync rulebook <VERSION>" PR, then
   calls the new export in place of its own mapping.

This is low priority: nothing is wrong for the people told today. It only stops the apps copying the same mapping.

```text
Task: Android proposal P550 (RULEBOOK §13, "Booking cancelled"). Keep every other answer as it is.

Today: bookingCancelledNotices takes a CancelledBooking ({ id, collection, personId, dayKey, status, bookedBy,
bookedByUserId, locationType, customLocationName }). Each app builds it from its reader's row itself: web in
lib/notifications/bookingCancelledNotices.ts cancelledBookingInput (personId = operativeId for bookings, userId for
managerSiteBookings; dayKey = the booking's date in the organisation zone), Android the same in Kotlin.

Proposal: export cancelledBookingFromStored(collection, readerRow, timeZone) that gives the CancelledBooking from the
row parseBookingDocument / parseManagerSiteBookingDocument returns (or let bookingCancelledNotices accept that row with
its collection), so no app maps the fields itself. Add contract ruleCalls for a labour booking, an office booking and a
manager booking on a job. Bump the rulebook version and note it in the changelog.
```
