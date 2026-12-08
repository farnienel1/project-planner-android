# Briefs for the web session: P1, P8 and P10

Written 8 Dec 2026 from web `main` `d58b80d` (rulebook 1.113.3). The owner approved all three on 8 Dec.

**How to use these:**
- Paste **one brief per web chat or PR**, in the order below.
- Rulebook PRs merge in version order: P1 takes the next free version, P8 the one after, then P10.
- Each brief is self-contained.

**Before you start, in every brief:**
- Work in the web repo's own way: `CLAUDE.md`, Rule 0, the PR template, and an independent review before merge.
- The web repo's packing step copies files into `../project-planner-ios`. That is expected, and nothing writes into an Android folder. Keep it that way: **do not add any script step that writes into `../project-planner-android`**. Android syncs itself.

---

## P1: Forced update for Android (`minimumAndroidBuild`)

**What's wrong today** (checked in code):
- `lib/canonical/platformConfig.ts:14` already declares `AppUpdatePlatform = 'ios' | 'web' | 'android'`.
- But `appUpdateRequired` (`platformConfig.ts:54-70`) handles only `'ios'` and `'web'`. Every other platform falls through to `return false`.
- `AppUpdateConfig` has no Android field.
- So once Android ships, an old Android build can never be forced to update. That breaks guardrail 4 ("raise the minimum build before pay or write behaviour changes") for a third of the platforms.

**The change (shared rule):**
1. In `lib/canonical/platformConfig.ts`:
   - Add `minimumAndroidBuild?: unknown` to `AppUpdateConfig`. Its doc comment: "Android `versionCode` (a whole number). Builds below it must update."
   - In `appUpdateRequired`, add an `'android'` branch identical in shape to the iOS one: `finiteNumber(config.minimumAndroidBuild)` compared with `finiteNumber(running.runningBuild)`, blocking only when both are numbers and build < minimum.
   - Update the header comment (lines 1-9) and the doc comment at line 49 so they name Android.
2. Tests in `lib/canonical/canonical.test.ts` (or the platformConfig test file):
   - android below the minimum → true; equal → false; above → false;
   - missing field → false; non-number field → false; unreadable running build → false;
   - `minimumIosBuild` set but `minimumAndroidBuild` missing → Android false;
   - the iOS and web results are unchanged.
3. Rulebook §18: add `minimumAndroidBuild: number` (Android `versionCode`) to the `platformConfig/app` field list. Say the comparison is the same as iOS. A missing value never blocks.
4. `docs/SECURITY_SWITCHES.md` and the "raise `minimumIosBuild`" steps (rollout step 5 and similar): add "and `minimumAndroidBuild` once an Android build exists". Wording only.
5. The usual Rule 0 steps:
   - bump the rulebook version and add a changelog entry;
   - `npm run build:canonical`;
   - `npm run rulebook:handoff`;
   - give the owner the iOS hand-off. iOS only needs to sync; there's no iOS code change.

**What does not change:**
- `firestore.rules`: `platformConfig/{id}` is already owner-write and readable by anyone for `app` (`firestore.rules:2624-2627`).
- Cloud Functions: they carry `appUpdateRequired` in their packed copy (`functions/canonical-business.js:23541`) but don't call it, so no redeploy.

**Four-factor table:**

| | Change |
|---|---|
| Web | none on screens (web keeps `minimumWebVersion`) |
| iOS | sync only (rulebook mirror); no Swift change |
| Android | will call `appUpdateRequired({ platform: 'android', runningBuild: versionCode }, config)` on launch and on return to the foreground |
| Shared rule | `appUpdateRequired`, `AppUpdateConfig.minimumAndroidBuild` |

**Other PR fields:**
- Deploy needed: hosting only.
- `minimumIosBuild` needed: no.
- Owner step after merge: none until Android ships. Then the owner sets `platformConfig/app.minimumAndroidBuild` in the Firebase console.

---

## P8: Let Android send client error reports (`clientErrors.platform: 'android'`)

**What's wrong today** (checked in code):
- `lib/canonical/clientErrors.ts:35`: `CLIENT_ERROR_PLATFORMS = ['web', 'ios']`.
- `firestore.rules:2498`: `d.get('platform', '') in ['web', 'ios']`.
- Rulebook §32 says `platform` (web|ios).
- So every Android error report would be refused by the rules. The owner chose **no Crashlytics**; these reports are Android's only crash signal.

**The change (shared rule + rules):**
1. In `lib/canonical/clientErrors.ts`:
   - change `CLIENT_ERROR_PLATFORMS` to `['web', 'ios', 'android']`;
   - update the file header (lines 3 and 9);
   - check `clientErrorCreateFields`, `parseClientErrorDocument` and the owner grouping, so an Android row is built, read and grouped like an iOS one;
   - the `source` value `uncaught` ("sent on the next launch") applies to Android too.
2. In `firestore.rules:2498`, change the list to `['web', 'ios', 'android']`. Nothing else in `clientErrorValid` changes.
   - Check that an Android `build` string such as `1.0.0 (12)` fits `[A-Za-z0-9 .()+_*-]{0,40}`. It does, but test it.
   - Check that Android routes will be lower-case paths matching `/[a-z0-9:/_-]{0,119}`. Write this into the rulebook so Android follows it.
3. Tests:
   - canonical: an Android create is accepted and grouped by platform;
   - rules suite: an Android report is accepted; an unknown platform (e.g. `windows`) is still refused.
4. Rulebook §32: `platform` is `web` | `ios` | `android`. Add a line for Android capture: "Android: logged errors and uncaught exceptions, sent on the next launch, as iOS."
5. The full **rules release bar** from the owner's working style:
   - compile cost below the live rules (`scripts/rules-cost/metric.py`);
   - emulator type check 0 errors;
   - rules suites pass on port 8080;
   - `RULES_STRICT_BUDGET=1` shows no new refusals.
6. Rule 0 steps: version bump, changelog, `build:canonical`, `rulebook:handoff`.

**Four-factor table:**

| | Change |
|---|---|
| Web | none on screens; the owner error viewer (`/api/owner/errors`) shows Android rows |
| iOS | sync only |
| Android | will write reports with `platform: 'android'` through `clientErrorCreateFields` |
| Shared rule | `CLIENT_ERROR_PLATFORMS`, `clientErrorValid` in `firestore.rules` |

**Other PR fields:**
- Deploy needed: **Firestore rules** (through the "Firebase rules deploy" workflow, after the rules bar), plus hosting.
- `minimumIosBuild` needed: no (iOS writes `ios`, which is unchanged).

---

## P10: Offline list: what to tell the web session (**corrected, see note**)

> **Correction to the Phase 1 audit.** I said iOS saves materials, material orders, deadlines and tasks offline. A closer read shows it **does not**:
> - iOS lists them as `UnlistedOfflineAction` (`Core/Offline/OfflinePolicy.swift:76-90`) and **disables them offline** with "Connect to the internet to change this". That is exactly what the rulebook says.
> - Materials: `Core/MaterialOfflineService.swift:44,59,76`.
> - Deadlines: `Views/ProjectDeadlinesView.swift:226,279`.
> - Tasks: iOS only keeps a read-only copy so the list opens offline (`Core/OfflineTaskLocalStore.swift`).
> - The outbox still has old operation names for materials and deadlines. [Likely] They exist to replay entries saved by older builds.
>
> **Site audits are the one real case:** they are saved on the device and sent later, **on web and iOS alike**. The rulebook allows this in §29 ("Saving never loses an audit"), but the §2 offline table doesn't list it.
>
> So "iOS is right" (option A) now means only: **add site audits to the §2 table.** Making materials, deadlines or tasks work offline would be a *new feature* for iOS *and* Android. That needs the owner's yes first. This brief covers only the narrow part until the owner answers.

**The change (shared rule, narrow):**
1. In `lib/canonical/offlinePolicy.ts`, add one row: `'site_audit.submit': 'allowedOffline'`, with a comment pointing to §29 (the audit and its photos are kept on the device and sent when possible; Retry and Discard).
   - iOS already queues these through `SiteAuditOfflineStore`, so no iOS behaviour changes.
   - If the web session prefers another id, pick one and say so in the hand-off. Android and iOS will use that id.
2. Rulebook §2, "Allowed offline" list: add "submitting a site audit (§29: kept on the device with its photos until it is saved)".
3. Test: `offlineAvailability('site_audit.submit') === 'allowedOffline'`, and unknown ids are still online only.
4. Rule 0 steps as usual.

**Four-factor table:**

| | Change |
|---|---|
| Web | none (web keeps its IndexedDB copy per §29) |
| iOS | sync; optionally move `site_audit.submit` into `OfflineAction` (no behaviour change) |
| Android | will queue site audits offline under this id |
| Shared rule | `OFFLINE_ACTIONS`, `offlineAvailability` |

**Other PR fields:**
- Deploy needed: hosting only.
- `minimumIosBuild` needed: no.

**Owner decision still open:** should materials, material orders and deadlines become **allowed offline** on iOS and Android? That's a new feature, with a new queue and conflict rules, and would be its own brief later.
