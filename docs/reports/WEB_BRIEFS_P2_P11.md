# Briefs for web and iOS sessions: P2, P3, P4, P5, P7, P9 and P11

Written 8 Dec 2026 against web `main` (rulebook 1.113.3). The owner approved P1–P10 on 8 Dec; P11 is a new optional proposal.

**How to use these:**
- One brief per chat and PR.
- Rulebook-changing PRs merge in version order, **after** P1, P8 and P10, which are already in progress.
- Every brief follows the receiving repo's own rules: Rule 0, the PR template, an independent review before merge.
- **Never write files into `../project-planner-android`.**

**Suggested order:**
1. **P2 and P9**, before Android's Phase 4 skeleton merges.
2. **P5**, before the push slice.
3. **P4 and P7**, any time.
4. **P3**, after Android writes its first documents (Phase 5).
5. **P11**, optional.

---

## P2: Android hand-off and `android-mirror` CI (web)

**Why:** every rule change must tell the Android repo to sync, the way `docs/ios-handoff/LATEST.md` tells iOS.

**Change:**
1. **`scripts/rulebook-sync.mjs handoff`:** also write `docs/android-handoff/v<version>.md` and `LATEST.md`.
   - Same contents as the iOS file (packed hash, rulebook sha, contract and data-parity shas, exports added or removed, new rulebook headings, notes, checklist).
   - Android paths:
     - `core/rulebook/src/main/assets/canonical/canonical-business.js`, `.js.sha256` and `canonical-manifest.json`;
     - `docs/RULEBOOK.md`;
     - `core/rulebook/src/androidTest/assets/{CanonicalParityFixture,CrossPlatformContract,DataParityFixture}.json`.
   - Instruction: "Android: run `scripts/sync-rulebook-from-web.sh`; never edit by hand."
2. **`check`:** require the Android hand-off to be fresh, the same as the iOS one.
3. **`scripts/build-canonical-bundle.mjs`:** **do not** copy into `../project-planner-android`. Android pulls; it is never pushed to. This is deliberate, after the iOS-overwrite incidents.
4. **`.github/workflows/rulebook.yml`:** add an `android-mirror` job, the same as `ios-mirror`.
   - It clones `farnienel1/project-planner-android` and compares its manifest `bundleSha256` and `RULEBOOK.md` with web's.
   - It is **allowed to fail until Android's Phase 4 skeleton has merged**: `continue-on-error` until then, with a TODO naming the date to make it required.
5. **`docs/agent-rules/shared-operational-change.md`:** the follow-on box gains an Android target line.

**Four-factor table:**

| | Change |
|---|---|
| Web | tooling and CI only |
| iOS | none |
| Android | receives `docs/android-handoff/LATEST.md` |
| Shared rule | none (no `lib/canonical` change); no rulebook version bump unless `rulebook-sync check` requires one |

**Deploy:** none.

---

## P3: "As Android writes it" contract samples (web, after Android writes)

**Why:** the contract proves every writer's document shape. Android writes through the same packed writers, but its app-added fields (server timestamps, `updatedFrom: 'android'`) must be pinned too.

**Change:**
1. In `lib/canonical/crossPlatformContract.samples.ts`, add `platform: 'android'` samples for every collection Android writes. Start with bookings, manager site bookings, leave requests, own profile fields, notification preferences and site audits.
   - Each sample uses a `builder` (writer + input + `timestampKeys` + `appAdds`) like the iOS builder samples. `appAdds` includes `updatedFrom: 'android'`.
2. Regenerate with `npx tsx lib/canonical/crossPlatformContract.samples.ts --write`.
3. In `crossPlatformContract.test.ts`, allow `platform: 'android'`, and builder samples for it.
4. Rulebook §1: "as each app (web, iOS, Android) writes it".
5. Rule 0 steps.

**Four-factor table:**

| | Change |
|---|---|
| Web | contract and test only |
| iOS | sync; the iOS contract test must tolerate Android samples (check `CrossPlatformContractTests` asserts "only iOS samples carry a builder": **it does, at the line `XCTAssertEqual(sample["platform"], "ios")`**, so an iOS follow-up must relax it to iOS **or Android**) |
| Android | the contract test checks its own builder samples |
| Shared rule | the contract |

**Deploy:** hosting only.

---

## P4: SCREEN_MAP Android column (web)

**Change:**
1. `docs/SCREEN_MAP.md`: add an **Android file(s)** column after iOS, in all 22 tables (105 rows). Use `—` for now, and "web only" where the owner decided (Billing, two-step sign-in, company data export, delete organisation, owner console, organisation setup / confirm / set password).
2. `docs/agent-rules/feature-completeness.md`: a PR that touches a screen updates its Android cell too, once Android has that screen.
3. `.github/pull_request_template.md`: "Screen map rows updated" mentions the Android column.

**Four-factor table:** docs only. **Deploy:** none.

---

## P5: FCM `android` block in the push send (web `functions/`)

**Why:** `functions/index.js` (around lines 179–195) sends `sendEachForMulticast({ tokens, notification, data, apns })`. There is an `apns` block but no `android` block. Android still receives the push, but:
- with no channel, so it falls into the default channel;
- with no priority;
- with no unread count.

**Change:**
1. Add `android: { priority: 'high', notification: { channelId: <from the rulebook>, notificationCount: <badge> } }`.
2. The channel per notification type must come from a **rulebook function**, so the app and the function agree.
   - Add `androidNotificationChannel(type)` to `lib/canonical/notificationPreferences.ts` (or `pushTokens.ts`).
   - Channels: `bookings`, `leave`, `timesheets`, `materials`, `health_safety`, `general`.
   - Unknown type → `general`.
   - Export it, test it, and add it to the rulebook §13.
3. The unread count reuses what the `apns.badge` already uses.
4. Rule 0 steps. **Deploy:** Cloud Functions (the push function) **by the owner**, plus hosting.

**Four-factor table:**

| | Change |
|---|---|
| Web | none on screens |
| iOS | none (`apns` unchanged); sync |
| Android | creates the same channel ids at start-up from `androidNotificationChannel` |
| Shared rule | `androidNotificationChannel` |

---

## P7: Rulebook wording, so it names Android (web)

**Why:** about 60 places say "both apps" or "web and iOS", or name an iOS-only thing that is really a mobile-app duty.

**Change (wording only; patch version):**
1. Where "both apps" means every client, write "every app".
2. Mobile-only duties become "the mobile apps (iOS, Android)":
   - local notifications (§13: `material_order_cut_off`, `qualification_expiry`, `deadline_reminder`/`deadline_due`);
   - the push-token sign-out path;
   - the claim-evidence photo labels (§8);
   - leave offline with cached bank holidays (§12);
   - the lapsed-subscription iOS rule (§19), with "Android: the same (owner decision 8 Dec 2026)";
   - forced-update rollout steps ("raise `minimumIosBuild` and `minimumAndroidBuild`").
3. §2: fix the stale changelog line 1.41.0 ("Replace online only"), which is already superseded by 1.86.0 (add a note, don't rewrite history).
4. §1 note on ids: "iOS upper-case UUIDs; web and Android may be lower case; comparisons ignore case".
5. Rule 0 steps (patch bump).

**Deploy:** none.

---

## P9: Android row in the PR checkers (web **and** iOS, one PR each)

**Why:** the owner's rule is a factor table in every brief and PR. Today `scripts/check-pr-body.mjs` in both repos requires the rows **Web**, **iOS** and **Shared rule**.

**Change in each repo:**
1. `scripts/check-pr-body.mjs`: require an **Android** row too (it may say "n/a" or "none").
2. `scripts/check-pr-body.test.mjs`: update the cases.
3. `.github/pull_request_template.md`: add the row; rename "3-factor" to "4-factor", and accept either heading during the change-over.
4. `docs/agent-rules/owner-working-style.md`: "3-factor table (Web / iOS / Shared rule)" becomes "4-factor table (Web / iOS / Android / Shared rule)".

**Deploy:** none. **Four-factor:** tooling only.

---

## P11 (new, optional): signatures for generated Android wrappers (web)

**Why:** Android will hand-write Kotlin wrappers per feature, the way iOS hand-wrote about 300 Swift wrappers. A machine-readable list of each export's parameter and return types would let Android generate them and catch type drift at build time.

**Change:**
1. A build step next to `build-canonical-bundle.mjs` emits `lib/canonical/dist/canonical-signatures.json`: for each export, its parameter names and types and its return type as JSON Schema. For example, use the TypeScript compiler API, or `ts-json-schema-generator` on the exported types.
2. Add its sha256 to `canonical-manifest.json` as `signaturesSha256`.
3. iOS ignores the file. Android's sync copies it (the iOS sync stays at 7 files).
4. Its own PR, after P2.

**Deploy:** none. **Owner decision needed:** yes or no. My recommendation: later, after the first two Android slices show how many wrappers there really are.
