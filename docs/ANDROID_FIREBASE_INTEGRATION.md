# Android Firebase integration

**Status:** not connected yet. Firebase arrives in the next Phase 4 PR, once the owner has added the Android app in the Firebase console and downloaded `google-services.json` (proposal P6).

## The plan

The design is in `docs/ANDROID_ARCHITECTURE.md` §5 (data layer) and §6 (offline). The collections, listeners and web routes iOS uses, which Android copies, are listed in `docs/reports/PHASE1_AUDIT.md` sections C and D.

## Rules that never bend

- Android uses the Firebase **emulator** and the owner's **test organisation** only, until the owner says otherwise.
- Android never deploys or changes Firestore rules, indexes, Storage rules, Cloud Functions or project settings. Those come from the web repo, deployed by the owner.
- Every write uses a rulebook write builder plus `writeMetadataFields(uid, 'android')`, as a partial update.
- Every read goes through its rulebook reader.
- Every cache key includes the organisation id; sign-out and organisation switch clear listeners and caches.

## App Check

Play Integrity on phones; the debug provider on the emulator (its token is registered by the owner). Enforcement in the Firebase console is the owner's setting; Android must be registered before it is turned on.

This file lists each collection, listener and route as the slices that use them are built.

## Reads and writes so far (Phase 4b)

| What | Path | How | iOS twin |
|---|---|---|---|
| Sign in, password reset | Firebase Auth | `AuthRepository` | `FirebaseBackend.signIn`, `sendPasswordResetEmailFromLogin` |
| The account | `users/{uid}` | server, 8 s, then cache (`FirestoreDocumentReader.serverThenCache`) | `UserStore` load |
| The organisation | `organizations/{id}` | server, 8 s, then cache | `FirebaseBackend` organisation read |
| Organisation access probe | `organizations/{id}`, `users/{uid}/orgMemberships/{id}` | server only, 2.5 s (`serverOnly`) | `probeSessionOrganizationAccess` |
| Forced update | `PLATFORM_CONFIG_APP_PATH` (`platformConfig/app`) | live listener, signed out too | `ForcedUpdateGate` |

No writes yet. This phone remembers `cached_organizationId` and `cached_organizationOwnerUserId` in DataStore (`SessionStore`), with the iOS key names.
