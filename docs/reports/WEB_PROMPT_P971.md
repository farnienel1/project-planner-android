# Web prompt P971: a new booking already given to Firestore is not "still queued" when it is deleted (after launch)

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
- **Android** (branch `left-13`): a create is marked in the queue's file right before Firestore gets it. A marked one is passed as
  `createdOffline: false`, and its delete is queued as a stored booking's is. A look that finds a booking missing without a tombstone, or changed,
  is final only once Firestore's own writes have landed (`waitForPendingWrites`); until then the item stays queued and no try is counted.

Wanted:

1. The owner's yes to: "still queued" means the create was never given to Firestore. One that was given is deleted, edited and replaced as a stored
   booking is. If he says no, Android goes back to dropping it.
2. §2 says so under `dropLocal` and for a Replace's `createdOffline`, and the comments of `QueuedOfflineDelete.createdOffline` and of the replaced
   booking in `offlineReplace.ts` say the same. The functions' answers stay as they are.
3. §2 says when a look on the server is final: `alreadyGone` without a tombstone, `refuseChanged`, and a Replace's `createOnly` with a booking
   missing without a tombstone wait until the phone's own writes have landed. Better as a function than as words, so both phones ask the same:
   `offlineLookIsFinal({ decision, missingWithoutTombstone, ownWritesLanded })` → `true` / `false`. Android then drops its own test for it
   (`BookingReplay.kt`).
4. Contract cases: gone with a tombstone (final), gone without one (not final until landed), changed (the same), `apply` and `refusePermission` (final).
5. An iPhone hand-off for the two bullets above, with an edit of such a booking: it waits behind the create as an edit, never inside it.

| Factor | What changes |
|---|---|
| Web | The rulebook's words, one small function, contract cases. No screen |
| iOS | Marks a create before Firestore gets it; its delete and Replace wait for Firestore's own writes |
| Android | Built already on `left-13`; asks the new function instead of its own test |
| Shared rule | `offlineDeleteReplayDecision` and `offlineReplaceReplayDecision` answer as before; when an answer is final is new |
