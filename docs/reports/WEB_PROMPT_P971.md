# Web prompt P971: a new booking already given to Firestore is not "still queued" when it is deleted (after launch)

**28 Dec 2026: settled, rulebook 1.203.3** (`offlineLookIsFinal`, §2). Android asks it since then; the iPhone takes it with its first update after the launch. Nothing to paste any more.

For a website session: the rulebook's words and contract cases, then an iPhone hand-off. The website itself stays online only. Nothing stored is
wrong; a deleted booking can come back on the schedule. Read in the code on 27 Dec 2026, not seen happening. Known issue #1962 (Android).

RULEBOOK §2 "Offline delete" says `dropLocal`: "the booking was created offline and its create is still queued: both are removed and nothing is
sent". `QueuedOfflineDelete.createdOffline` in `bookingTombstones.ts` adds "it never reached the server". On a phone the two can part. When a
waiting booking is sent, the app gives it to Firestore, which keeps it in a queue of its own on the phone, and takes it off the app's list only
when the server has answered or a wait has run out. If the phone closes the app in between, the create is on both lists. Deleted then without a
signal, it leaves the app's list only, and Firestore sends its copy when the signal is back.

- **iPhone:** `OfflineOutboxStore.swift` `enqueueDeleteBooking` and `enqueueDeleteManagerSiteBooking` drop the create (no `changedFields`) and return
  `droppedLocal`; `enqueueReplaceBooking` marks such a booking `createdOffline`, so a Replace never deletes it. The replay of a delete
  (`FirebaseBackend+OfflineDelete.swift`) does not wait for Firestore's own writes, so a booking whose create is still on its way reads as gone.
- **Android** (built with rulebook 1.203.3): a create is marked in the queue's file right before Firestore gets it. A marked one is passed as
  `createdOffline: false`, and its delete is queued as a stored booking's is. A look that finds a booking missing without a tombstone, or changed,
  is final only once Firestore's own writes have landed (`waitForPendingWrites`); until then the item stays queued and no try is counted.

Wanted:

1. The owner's yes to: "still queued" means the create was never given to Firestore. One that was given is deleted, edited and replaced as a stored
   booking is. If he says no, Android goes on dropping it, as the merged app does.
2. §2 says so under `dropLocal` and for a Replace's `createdOffline`, and the comments of `QueuedOfflineDelete.createdOffline` and of the replaced
   booking in `offlineReplace.ts` say the same. The functions' answers stay as they are.
3. §2 says when a look on the server is final. Not until the phone's own writes have landed: `alreadyGone` without a tombstone; `refuseChanged`; and a
   Replace's `apply` or `createOnly` when any booking it replaces is missing without a tombstone (of two, one can be on the server and the other
   still on its way: `apply` would delete the first, and the second would come after it). Final at once: everything else. Better as a function than
   as words, so both phones ask the same: `offlineLookIsFinal({ decision, missingWithoutTombstone, ownWritesLanded })` → `true` / `false`, with
   `missingWithoutTombstone` true when any one of the bookings is. Android then drops its own test for it (`BookingReplay.kt`).
4. Contract cases: gone with a tombstone (final); gone without one (not final until landed); changed, for a delete and for a Replace (the same); a
   delete's `apply` (final); a Replace's `apply` with every replaced booking on the server or tombstoned (final); a Replace's `apply` with one on the
   server and one missing without a tombstone (not final until landed); `createOnly` with one missing without a tombstone (the same);
   `alreadyApplied` and `refusePermission` (final).
5. The fingerprint a queued delete or Replace keeps is that of the booking as last synced, or as last given to Firestore when that is
   newer (added 28 Dec 2026): an edit cut off in the same way is with Firestore too, and a delete compared with the copy before it is
   refused as changed elsewhere. An edit the server answered with an error was not kept: the copy before it counts again.
6. An iPhone hand-off for the two bullets above, with an edit of such a booking: it waits behind the create as an edit, never inside it.

| Factor | What changes |
|---|---|
| Web | The rulebook's words, one small function, contract cases. No screen |
| iOS | Marks a create before Firestore gets it; its delete and Replace wait for Firestore's own writes |
| Android | Built; asks the new function |
| Shared rule | `offlineDeleteReplayDecision` and `offlineReplaceReplayDecision` answer as before; when an answer is final is new |
