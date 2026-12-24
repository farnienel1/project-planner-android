# Web prompt: P689, Book labour and a booking not sent yet

Paste this into a web session (`project-planner-web`). Android changes nothing on web or the iPhone itself.

**What happens today.** A booking made without a signal waits on the phone and shows "Pending sync" (RULEBOOK §2). Book
labour's list (`bookLabourCandidates`) and the check before a save (`bookingSavePlan`) are given the bookings the server
has. So on Android a person booked offline stays in "Unbooked labour" until the booking is sent, and the check does not
see that booking: they can be booked twice for the same day. The iPhone saves through Firestore's own cache, so its list
probably drops them at once [Likely, not run].

**The question.** RULEBOOK §2 says Daily Overview, warnings, weekly reports and My Schedule "are never recalculated from
unsynced local changes". It says nothing of Book labour's list or of the check before a save. Should a booking waiting on
this phone count there?

**What is asked for, if yes.** One function in `lib/canonical`, for example `bookingsWithQueued(bookings, queued)`, that takes
the server's bookings and this account's queued creates, edits, deletes and Replaces, and gives the list those two rules
are asked about, each queued one marked so that an app can say "Pending sync" beside the person. RULEBOOK §2 then names
the pages that use it. Android uses it in Book labour, Quick add and Schedule booking (known issue #144 (12)).

**Tests.** A queued create, a queued edit to another day, a queued delete, a queued Replace, one the server already holds
(counted once), and none.
