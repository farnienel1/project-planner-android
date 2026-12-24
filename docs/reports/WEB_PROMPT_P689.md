# Web prompt: P689 (with P152), a booking not sent yet, in Book labour and the check before a save

Paste this into a web session (`project-planner-web`). Android changes nothing on web or the iPhone itself. P152
(`docs/reports/WEB_PROMPT_P150_P166.md`, part A3) asks for the same function for the schedules: one release answers both.

**What happens today.** A booking made without a signal waits on the phone and shows "Pending sync" (RULEBOOK §2). Book
labour's list (`bookLabourCandidates`) and the check before a save (`bookingSavePlan`) are given the bookings the server
has. So on Android a person booked offline stays in "Unbooked labour" until the booking is sent, and the check does not
see that booking: they can be booked twice for the same day.

The iPhone does count it [Certain, read in the code, not run], in Swift: `BookingStore.overlayingPendingOutbox`
(`Core/BookingStore.swift`), with `OfflineOutboxStore.pendingLabourBookings` and `pendingDeletedBookingIds`
(`Core/OfflineOutboxStore.swift`). Every iPhone page that reads the booking store therefore sees it, Daily Overview included.

**The question for the owner (Q138, still open).** RULEBOOK §2 says Daily Overview, warnings, weekly reports and My
Schedule "are never recalculated from unsynced local changes", and that "double bookings created offline are not
blocked". It says nothing of Book labour's list, a job's Scheduling grid or the check before a save. Should a booking
waiting on this phone count there? Recommended: yes in Book labour, Quick add, Schedule booking and the job's Scheduling
grid; no on the four pages §2 names.

**What is asked for, if yes.** One function in `lib/canonical`:
`offlinePendingBookingOverlay({ stored, queue, collection, organizationId, userId })` gives the documents to pass on, each
queued one marked so that an app can say "Pending sync". It settles:

1. which fields win for a queued edit: the whole queued copy, as the iPhone, or the queued changed fields over the stored
   copy, as Android queues them (`bookingUpdateWriteFields` `set` / `remove`, with the copy before the edit);
2. `managerSiteBookings`: the iPhone hides queued deletes there but does not lay queued saves over a new server answer;
3. a queued Replace: its new booking in, the ones it replaces out;
4. a queued edit of a booking the server no longer has (the iPhone still shows it);
5. an item the server already holds: counted once.

RULEBOOK §2 then names the pages that use it. Android uses it in Book labour, Quick add, Schedule booking and the job's
Scheduling grid (known issue #144 (12)), and drops its parked Kotlin copy (known issue #53).

**Tests.** A queued create, a queued edit to another day, a queued delete, a queued Replace, one the server already holds
(counted once), another account's or organisation's item (not counted), and none.
