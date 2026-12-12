# Android decisions

Decisions for the Android app only. Cross-platform decisions go to the owner for web `docs/OWNER_DECISIONS.md`, through a web session.

| Date | Decision | Who | Notes |
|---|---|---|---|
| 8 Dec 2026 | App id `us.projectplanner.android` | Owner | |
| 8 Dec 2026 | Minimum Android 10 (API 29) | Owner (delegated) | Android 8 failed the engine test (WebView 58, `isSupported()` false). Android 8 and 9 stopped getting WebView updates at version 138. A "this phone needs an update" screen is acceptable. Replaces the first answer, API 26. |
| 8 Dec 2026 | Maps: OpenStreetMap tiles, no Google Maps key, no location permission | Owner | Same idea as iOS (MapKit with OSM tiles). |
| 8 Dec 2026 | No Crashlytics; errors go through the existing `clientErrors` reports | Owner | Needs web P8 (`platform: 'android'`). |
| 8 Dec 2026 | `google-services.json` is committed, like the iOS plist; its API key restricted to the app id and fingerprints | Owner | `.gitignore` changed in Phase 4. |
| 8 Dec 2026 | Lapsed subscription: same as iOS (a message only, no billing link, for admins too) | Owner | No Google Play Billing. |
| 8 Dec 2026 | Phone layouts now, tablet layouts later | Owner | |
| 8 Dec 2026 | Web-only screens stay web-only: billing, two-step sign-in, company data export, delete organisation, owner console, organisation setup / confirm / set password | Owner | |
| 8 Dec 2026 | Offline: the rulebook §2 table only. Site audits are added (web P10); materials, material orders and deadlines stay online only, as on iOS | Owner (option A), detail delegated | Revisit as a cross-platform feature later. |
| 8 Dec 2026 | Signatures (timesheet, toolbox talk) are drawn only onto the printed / downloadable PDF, never stored | Owner | |
| 8 Dec 2026 | Proposals P1–P10 approved; each is done in a web or iOS session, never from this repo | Owner | See `docs/reports/WEB_BRIEFS_*.md`. P11 (signature file) waits for an owner yes/no. |
| 8 Dec 2026 | Rule engine: JavaScriptSandbox (`androidx.javascriptengine`); unsupported phones get a blocking "update Android System WebView" screen, no bundled second engine | Phase 2 + Phase 3 approval | 482/482 parity on the emulator. |
| 8 Dec 2026 | Kotlin + Jetpack Compose, not Kotlin Multiplatform, not Flutter / React Native | Phase 3 approval | The rules are already shared as one JavaScript file. |
| 8 Dec 2026 | Claude works on the owner's Mac in `~/Developer/project-planner-android` | Owner | |
| 9 Dec 2026 | The app lock (parity A6) is device-only: Kotlin mirrors iOS `AppLockPolicy` / `AppLockService` (30-minute grace, lock on a restored session but not after a password sign-in, offer once per person after a password sign-in, a check to turn it on or off, let go on sign-out with the choice kept) instead of asking the rulebook | Owner brief (device-only behaviour, like sounds and haptics), Claude | It is a per-person, per-phone preference that is never written to Firestore and decides nothing web or the other platforms decide (no permission, no data, no date); iOS's own `AppLockService.swift` header says there is no rulebook function for it, and the canonical manifest has no lock, biometric or privacy export. Each constant names its iOS source in `ui/applock/AppLockPolicy.kt`. Stored in the app's own preferences file `appLock` under iOS's keys, never in Firestore and never backed up. `androidx.biometric` 1.1.0 (with `androidx.fragment` 1.8.5, `MainActivity` is now a `FragmentActivity`). Differences: known issue #63. |
| 11 Dec 2026 | The legal pack check (`legal-pack-intact`) runs on push to main, daily and by hand, and on a pull request only when it changes the pack, its scripts or `rulebook.yml` (Q128: built on the recommended answer; owner to confirm) | Recommended, owner to confirm | A web terms edit must not turn unrelated PRs red; a "Sync rulebook" PR that changes the pack's two rulebook sentences must be able to land first. |
| 12 Dec 2026 | RULEBOOK §27's cache-snapshot merge is Android app code: `core/data` `LiveSnapshotMerge`, a line-for-line twin of iOS `LiveSnapshotMerge` (`apply`, `refusesUnreadSnapshot`), not a rulebook call (Q137: built on the recommended answer (b); owner to confirm) | Recommended, owner to confirm | §27 names each app's own store code for this merge (iOS `LiveSnapshotMerge`, `DataParityListenerLedger.merge`; web `mergeOrgCollectionSnapshot`, `retainLoadedRows`) and `canonical-manifest.json` exports none. Known issue #85 fixed. |
