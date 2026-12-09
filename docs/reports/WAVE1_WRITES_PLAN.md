# Wave 1 writes — plan (for the owner's go-ahead)

**Written:** 9 Dec 2026. **Rulebook:** 1.122.2 (web `main` is also 1.122.2 today, so there is nothing to sync yet).
**Status:** plan only. No write code is in this PR. Nothing below is built until the owner says yes (questions at the end).

Wave 1 in the parity checklist is "foundations". This plan covers its write half: **A80** (write layer), **A81** (offline outbox), **A16** (offline banner, sync list, Not synced page), **A7** (sign-out warning about queued changes), **A14** (mark as read, bell dot, badge) and **A15** (push registration and tap routing). The real user writes (bookings, leave, own profile, own toggles) are wave 3; they all go through what is built here.

## What exists today

- [Certain] One write already ships: the legal pack acceptance (`core/data/.../LegalPackWriter.kt`, `legalPackAcceptanceWriteFields`). It adds `updatedAt` but not `updatedBy` / `updatedFrom` from `writeMetadataFields` (RULEBOOK §1 "Writes carry metadata"). Slice 1 moves it onto the new write layer and fixes that.
- [Certain] Every read-only page reads through the rulebook's document readers and the shared `SessionDataViewModel`.
- [Likely] Firestore's on-device cache is on (the Android SDK's default; the app sets no `FirebaseFirestoreSettings`). iOS relies on the same: a write Firestore holds is kept across an app kill and sent when it can.

## How iOS does it (read from GitHub, `project-planner-ios` main 7ba8500)

- **Bounded wait** (`Core/FirestoreWriteAck.swift`): a save waits up to 15 s for the server. After that it says "Pending sync" and leaves the write in Firestore's own queue. It is **never** copied into the app outbox (that sent writes twice). `SDKPendingWrites` remembers which documents still wait.
- **Edit of a missing document** (`editReadOutcome`): the edit reads the document first; if the server says it is gone, the edit is refused (`editOfMissingDocumentIsRefused`, `EDIT_OF_MISSING_DOCUMENT_MESSAGE`), never re-created.
- **App outbox** (`Core/OfflineOutboxStore.swift`, `Core/OfflineSyncCoordinator.swift`): only for actions started while the phone knows it is offline and only the ids `OFFLINE_ACTIONS` allows (`booking.create/edit/delete/replace`, `annual_leave.request`, `profile.own_fields`, `notifications.own_toggles`, `health_safety.sign_toolbox_talk`). Saved to disk, replayed on reconnect only for the account that queued it, with the rulebook deciding each delete and Replace (`offlineDeleteReplayDecision`, `offlineReplaceReplayDecision`, their refusal decisions).
- **Not synced** (`Core/OfflineSyncResultStore.swift`, `Views/NotSyncedView.swift`): refused replays become rows (`offlineSyncResultRows`), a local notification (`offlineSyncResultNotificationText`) or a banner (`OFFLINE_SYNC_RESULT_BANNER`).

Android copies this design. The timing values (15 s wait) are Swift constants, not rulebook rules; see proposal P37.

## The slices (one branch and PR each, in this order)

Each slice: independent review, fast tests here, emulator tests listed for the owner, green CI, then merge.

### Slice 1 — write layer, no new user-visible write (A80)

- `core/data/write/RulebookWrite.kt`: turns a rulebook write answer (`{ set, remove }`, field paths, server-time tokens) into a Firestore partial update. `remove` → `FieldValue.delete()`. Generalises the converter that is inside `LegalPackWriter` today.
- `FirestoreWriter`: the only class that calls `update` / `set` / batches.
  - Refuses unless the trigger is allowed: `syncWriteAllowed(trigger)` (`SYNC_WRITE_TRIGGERS`: `userAction`, `offlineReplay`). The device-owned fields (`lastSeenAt`, this device's push token) use their own named entry point, as RULEBOOK §1 lists.
  - Adds `writeMetadataFields(uid, "android")` plus the server `updatedAt` to every write **except** the ones the rulebook says carry none: booking tombstones (`bookingTombstoneWriteFields`) and marking a notification read (`notificationReadWriteFields`, "isRead only"). Each call site names its builder.
  - Partial updates only. A create uses a new document id (§2 "A new booking never replaces or hides another").
  - Bounded wait: returns `Saved`, `PendingSync` (wait ran out; Firestore keeps the write), `Refused(message)`, or `RulesUnavailable` ("Couldn't load the rules — try again").
  - Edit-of-missing check: read first, refuse with `EDIT_OF_MISSING_DOCUMENT_MESSAGE` when the server says it is gone (`editOfMissingDocumentIsRefused`).
- `PendingWrites`: in-memory set of documents waiting for the server, for "Pending sync" (`OFFLINE_PENDING_SYNC_LABEL`).
- Move `LegalPackWriter` onto `FirestoreWriter` (now with `updatedBy` / `updatedFrom`).
- Rulebook wrappers to add in `core/rulebook` (each mirrors an iOS `CanonicalBusinessEngine` call): `writeMetadataFields`, `syncWriteAllowed`, `editOfMissingDocumentIsRefused`, `documentWriteFields`, `replayRefusedIsFinal`, `offlineAvailability`.
- Tests: JVM tests for the converter and writer with a fake engine and fake Firestore; emulator test that every wrapper answers from the real pack.

### Slice 2 — offline awareness, read only (A16 first half)

- A connectivity monitor (Android `ConnectivityManager`) feeding one `isOnline` flow.
- Offline banner and "Last updated …" (`offlineLastUpdatedLabel`, organisation zone).
- A shared "online only" guard for buttons: `offlineAvailability(actionId)`; `onlineOnly` shows `OFFLINE_ONLINE_ONLY_MESSAGE` and disables the control. An unknown id is online only (the rulebook's answer).

### Slice 3 — outbox and replay (A81), no producer yet

- `OfflineOutboxStore`: entries saved as one JSON file in the app's private storage (kotlinx.serialization, already a dependency; no new library). Each entry: id, action id, organisation id, user id, payload, created at. Only action ids whose `offlineAvailability` is `allowedOffline` can be queued.
- `OfflineSyncCoordinator`: on reconnect (and on app start while online), replays entries **only for the signed-in account that queued them**, with trigger `offlineReplay`. Deletes and Replace go through `offlineDeleteReplayDecision` / `offlineReplaceReplayDecision` in one transaction; server refusals through `offlineDeleteRefusalDecision` / `offlineReplaceRefusalDecision`; edits refused as gone through `bookingReplayRefusedIsFinal`.
- Exercised with fake entries in tests; real entries arrive with wave 3.

### Slice 4 — sync list, Not synced, sign-out warning (A16 second half, A7)

- Sync list sheet (queued items, "Pending sync", undo while not sent).
- Not synced page (`OFFLINE_SYNC_RESULT_TITLE`, `offlineSyncResultRows`, dismiss), banner (`OFFLINE_SYNC_RESULT_BANNER`) and the local notification (`offlineSyncResultNotificationText`, `OFFLINE_SYNC_RESULT_NOTIFICATION_TITLE`) — never a Firestore inbox row.
- Sign-out confirmation warns about queued changes and waits for "Finishing sync…" as iOS `SignOutConfirmation.swift` does (wording from iOS; see proposal P38).

### Slice 5 — notifications inbox writes (A14) — **the first real write**

- Tap a row → mark it read (`notificationReadWriteFields`, `isRead` only, no metadata), as iOS `markNotificationRead`.
- Bell dot and app badge count: `unreadNotificationBadgeCount` (icon number is that count; `NOTIFICATION_ICON_BADGE_CLEARS_ON_FOREGROUND` is false).
- Online only for now: the rulebook has no offline action id for it (question Q2 / proposal P39).

### Slice 6 — push (A15)

- Firebase Cloud Messaging token → `users/{uid}.pushTokens` of the signed-in account only (device-owned field; never an invite placeholder id, `isPushTokenPlaceholderUserId`); removed from every document it was written to on sign-out (RULEBOOK §13, `pushTokenOwnerWrites` is enforced by the server).
- Android 13+ notification permission asked at the same moment iOS asks, with the same wording.
- Tapping a push: `pushPayloadFields` → `notificationDestination`, switching organisation first when `notificationOrganizationSwitch` says so.
- [Likely] No web or Firebase change is needed: web's `functions/index.js` sends with `sendEachForMulticast` and a plain `notification` block, which Android phones receive. To be proved on the owner's test organisation (push cannot be tested on the Firebase emulator).

## Web proposals this plan raises (for a web session; Android never works around them)

- **P37** — write timing constants (15 s write wait, server read wait before an edit) live only in Swift. Proposal: rulebook constants, so both phones wait the same.
- **P38** — sign-out "queued changes" wording is Swift-only. Proposal: rulebook texts.
- **P39** — marking a notification read has no `OFFLINE_ACTIONS` id, so it is online only by the rulebook's default. Proposal: the owner decides; web adds `notifications.mark_read` either way so it is explicit.
- **P40** — which writes carry write metadata is said in prose (tombstones and notification read are exceptions). Proposal: each write builder's answer says it, so no app decides.

## Emulator tests the owner will run on the Mac (per slice)

The cloud session cannot start the emulator. After each slice I will list the exact commands; they will be of this form (one module at a time):

1. `./gradlew :core:rulebook:connectedDebugAndroidTest` — the new wrappers answer from the real rulebook. You should see `BUILD SUCCESSFUL`.
2. `./gradlew :core:data:connectedDebugAndroidTest` — the writer against the Firestore emulator. You should see `BUILD SUCCESSFUL`. [Certain] No Android test uses the Firestore emulator yet, so this needs the Firebase emulator running on the Mac first (question Q3).
3. `./gradlew :app:connectedDebugAndroidTest` — screens. You should see `BUILD SUCCESSFUL`.

## Questions for the owner

- **Q1 — go-ahead.** May I build slices 1–4 (no new user-visible write; the legal pack write gains `updatedBy` / `updatedFrom`) and then slice 5, the first real write (marking a notification read, on your test organisation only)? Recommended: yes.
- **Q2 — mark as read offline.** iOS writes it straight to Firestore, which queues it when offline. The rulebook has no offline id for it, so Android would grey it out offline. Recommended: allowed offline (it only touches your own row); web adds the id first (P39).
- **Q3 — Firestore emulator on your Mac.** Writer tests need `firebase emulators:start --only firestore` running (Firebase CLI installed). Is it installed? If not, I will give the steps when slice 1 is ready.
- **Q4 — push testing.** Slice 6 can only be proved with a real push on your test organisation, on a phone or the emulator with Google Play. OK to do that when we get there?
