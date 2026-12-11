# Release guide for the owner: Google Play, upload key, Firebase

**Written:** 11 Dec 2026, wave 8 slice 4. These are the owner steps O1–O7 from `docs/reports/WAVE8_PLAN.md`, copied here in the order you do them, with the warnings beside the step they belong to. Nothing new was added: if a step here and the plan ever disagree, the plan wins. Tell me, and I fix this page.

**Who does what.** You do every step on this page, in your own accounts, when you choose to. Claude never opens Play Console, never changes Firebase or Google Cloud settings, and never uploads a build (AGENTS.md hard rules 4 and 5).

**Menu names.** Google renames Play Console and Firebase menus often. Every menu path is tagged [Likely]. If a name differs, look for the nearest match, and tell me so I can fix this page.

## Before you start: five safety rules

1. **Secrets stay with you.** The upload key file, its password, the reviewer account's password and the App Check debug token never go into chat, the repo, a doc or a commit. You type them only where a step says to.
2. **No production or closed release.** Internal testing only, until you say otherwise (hard rule 5, Q121).
3. **No tester upload before P1 is synced.** Without P1 you can't force a broken build off testers' phones. This is the plan's recommendation; you haven't answered Q122 yet.
4. **The API-key restriction (O3 step 5) comes last.** Do it only when you have all three SHA-1 fingerprints. If one is missing, every build signed with that key stops signing in, including testers' phones. Step 5 says how to undo it.
5. **App Check stays on "Monitoring".** Never click Enforce (O4 step 3) until we've looked at a week of numbers together (Q123).

## Decisions already made for these steps

You said "carry on working" on 11 Dec, so these are answered as the plan recommended:

- **Q118, Data safety:** declare the iPhone's list plus files and documents, financial info, device ids, and diagnostics once P8 ships. None shared, none for ads. The answers are in `docs/release/PLAY_DATA_SAFETY.md`.
- **Q119, reviewer account:** one account for Google's reviewers in your **test organisation**, with a manager role and made-up data. Never an account on the live organisation. You type its password only into Play Console.
- **Q120, target age:** "16–17" and "18 and over", nothing younger. It matches the terms (web `customerLegalPack.ts` :60).
- **Q121, first testers:** internal testing only (at most 100 people, by email list), starting with you and two or three people from the test organisation, each on their own Android phone.

**Still open:** Q126 (a personal or an organisation developer account) must be answered before O1 step 1. Q122 and Q123 are above.

## The order

| When | Steps |
|---|---|
| Whenever you're ready (no upload) | O1, then O2, then O3 steps 1, 2 and 4, then O4 steps 1–4, then O5 |
| Before the first internal build | The checklist below |
| First internal build | O6 steps 1–4, then O6 step 5 (which runs O3 step 3, O3 step 5 and, a week later, O4 step 5) |
| Each later build | O6 step 6 |
| After a web merge | O7 |

## O1 — Play Console app (once; no upload yet)

1. Open `https://play.google.com/console` and sign in with the Google account that will own the app. You should see the Play Console home, or "Create a developer account" if you have none (Q126 decides personal or organisation).
2. Click **Create app**. [Likely]
3. Fill in: Name **Project Planner**; default language **English (United Kingdom)**; **App**; **Free**.
4. Tick the two declarations, then click **Create app**. You should see the app's dashboard.
5. Open **Policy and programs › App content** [Likely: menu names change]. Fill in one form at a time:
   1. **Privacy policy:** `https://www.projectplanner.us/privacy`.
   2. **Ads:** No.
   3. **App access:** "All or some functionality is restricted". Add the reviewer account from Q119. The password goes into this form only, never in chat.
   4. **Content rating:** complete the questionnaire (a business app, no user-to-user public content).
   5. **Target audience:** "16–17" and "18 and over" (Q120).
   6. **Advertising ID:** "No", the app does not use an advertising ID. Slice 1's manifest check confirms `com.google.android.gms.permission.AD_ID` is absent.
   7. **News app:** No. **Government app:** No. **Financial features:** "My app doesn't provide any financial features". **Health:** none.
   8. **Data safety:** see O5.
6. Do not create any production or closed release.

## O2 — Upload key (on your Mac; never in the repo, chat, docs or commits)

1. In Terminal: `mkdir -p ~/Keys/project-planner`. This creates a folder outside every repo. You see no output.
2. In Terminal: `"/Applications/Android Studio.app/Contents/jbr/Contents/Home/bin/keytool" -genkeypair -v -keystore ~/Keys/project-planner/upload.jks -alias upload -keyalg RSA -keysize 2048 -validity 10000`. This creates the key with the keytool inside Android Studio [Likely: this is its path on a Mac]. It asks for a password twice, then your name and company. You should see "Storing …/upload.jks". The file has **one** password: the key password is the same as the store password.
3. Save the password in your password manager, under a name such as "Project Planner Android upload key".
4. Copy `upload.jks` to your offline backup (an encrypted USB stick, or an attachment in the password manager).
5. In Terminal: `"/Applications/Android Studio.app/Contents/jbr/Contents/Home/bin/keytool" -list -v -keystore ~/Keys/project-planner/upload.jks -alias upload`. This shows the fingerprints. Note the `SHA1:` and `SHA256:` lines. They are not secret.
6. In Terminal: `mkdir -p ~/.gradle && touch ~/.gradle/gradle.properties`. This makes sure **your user** Gradle file exists (not the project's). You see no output.
7. In Terminal: `open -e ~/.gradle/gradle.properties`. This opens the file in TextEdit. Add these four lines, then save:
   - `PP_UPLOAD_STORE_FILE=/Users/<you>/Keys/project-planner/upload.jks`
   - `PP_UPLOAD_KEY_ALIAS=upload`
   - `PP_UPLOAD_STORE_PASSWORD=…`
   - `PP_UPLOAD_KEY_PASSWORD=…` (the same password as the store, see step 2)

   Slice 1 reads them.
8. In Terminal: `chmod 600 ~/.gradle/gradle.properties`. This lets only your Mac user read the file. You see no output.
9. In Terminal, in your Android checkout: `./gradlew :app:signingReport`. This shows the debug key's `SHA1` and `SHA-256` under "Variant: debug". Note both.

## O3 — Firebase Android app fingerprints (Firebase console; you change it, Claude never does)

1. Open `https://console.firebase.google.com`, project **project-planner-f986c**, then the gear › **Project settings** › **Your apps** › the Android app `us.projectplanner.android` [Likely].
2. Click **Add fingerprint** and paste the debug SHA-1 from O2 step 9, then the debug SHA-256, unless they are already listed. Repeat for the upload key's SHA-1 and SHA-256 (O2 step 5). Keep a list of every SHA-1 you add: step 5 needs all of them.
3. **Do this in O6 step 5, after the first internal upload.** In Play Console, **Test and release › App integrity › App signing** [Likely], copy the **App signing key certificate** SHA-1 and SHA-256, and add both here too. Installs from Play are signed with this key, not your upload key.
4. If the page offers a new `google-services.json`, tell me. I compare it and change it in its own PR. You don't need to download it otherwise.
5. **The API-key restriction. Do this in O6 step 5, after step 3 above, when you have all three SHA-1s (debug, upload, Play app signing).**

   > **Warning:** if one SHA-1 is missing from this restriction, every build signed with that key can no longer sign in or read data, including testers' Play installs.

   1. Open Google Cloud console › **APIs & Services › Credentials** [Likely] › the key named "Android key (auto created by Firebase)".
   2. Check that its first and last four characters match `current_key` in `app/google-services.json`. If they don't, stop and tell me.
   3. Under **Application restrictions**, choose **Android apps**.
   4. Add `us.projectplanner.android` with each of the three SHA-1s. Do not change the web or iOS keys.
   5. Click **Save**, then wait 5 minutes (a key restriction can take a few minutes to apply) [Likely].
   6. On the emulator, with a debug build, sign out and sign in again. You should see Home.
   7. Ask one tester to sign out of the Play build and sign in again. They should see Home too.
   8. If either can't sign in, remove the restriction again and tell me. (In the same place, choosing **None** under Application restrictions and saving should do it [Likely].)

   This is the restriction the 8 Dec decision promised (`docs/ANDROID_DECISIONS.md` :11).

## O4 — App Check (stays "Monitoring")

1. Play Console › **Test and release › App integrity › Play Integrity API** [Likely] › **Link a Cloud project** › choose `project-planner-f986c`. You should see "Linked".
2. Firebase console › **App Check › Apps** [Likely] › the Android app › **Play Integrity** › **Register**. You should see Play Integrity listed as the provider (it uses the SHA-256 fingerprints from O3).
3. **Do not** click Enforce on Firestore, Storage or Authentication. Each should still say "Monitoring".
4. Debug tokens: **App Check › Apps** › ⋮ on the Android app › **Manage debug tokens** [Likely] › add the token Logcat prints on the emulator's first debug launch. The token is a secret: copy it from Logcat yourself.
5. **Do this in O6 step 5, a week after testers start.** **App Check › APIs › Cloud Firestore** [Likely] shows verified and unverified requests. Send me the percentages (not tokens) before any enforcement decision (Q123).

## O5 — Data safety form

The answers, with their evidence, are in `docs/release/PLAY_DATA_SAFETY.md`.

1. Play Console › **Policy and programs › App content › Data safety** [Likely] › **Start**.
2. Answer "Yes, collects data" and "Yes, encrypted in transit".
3. Account creation: "Username and password" (and "Other" for invitations).
4. Deletion URL: the page from P144. Until web builds it, use the privacy policy link. Play may refuse it; then we wait for P144 (Q122).
5. Tick the data types in `PLAY_DATA_SAFETY.md` section 2. For each one: collected, not shared, not processed ephemerally, required or optional as listed, purpose "App functionality". (For diagnostics you may add "Analytics"; I suggest "App functionality" only.)
6. Click **Save**. Check the preview matches `PLAY_DATA_SAFETY.md`.
7. Click **Submit**.

## Before the first internal build (checklist)

1. Slices 1 and 2 merged; the shrunk `releaseCheck` build run on the emulator (sign in, Home, a write, sign out, app lock, a push tap).
2. P1 synced (Q122).
3. Known issue #3: Android 10 on a real phone or a Play image. Known issue #5: one budget phone.
4. Known issue #6: the real launcher icon from you (and a 512 px store icon).
5. O1–O5 done, except O3 steps 3 and 5 (done in O6 step 5). Q119's reviewer account exists in the test organisation.

## O6 — Internal testing track (only when you say so: hard rule 5)

The step numbers are the plan's, so "O6 step 5" means the same thing everywhere. Steps with more than one command are split into parts.

1. Play Console › **Test and release › Testing › Internal testing** [Likely] › **Testers** › **Create email list** with the testers' Google account emails (at most 100, Q121). Click **Save**.
2. Build the signed bundle, in Terminal, in your Android checkout on `main` (with slices 1–2 merged and P1 synced):
   1. `./gradlew :app:signingReport`. Under "Variant: release" you should see your upload store (`…/upload.jks`, alias `upload`). If it says no signing config, **stop**: O2 step 7 is incomplete (slice 1 makes a half-filled setup fail the build).
   2. `./gradlew :app:bundleRelease`. This builds the signed bundle. You should see `BUILD SUCCESSFUL` and `app/build/outputs/bundle/release/app-release.aab`.
3. Upload it:
   1. Play Console › **Test and release › Testing › Internal testing › Create new release** [Likely]. Accept Play App Signing with a Google-generated key if asked (first time only).
   2. Upload `app-release.aab` and add short release notes.
   3. Click **Next › Save and publish** [Likely: older consoles say "Start rollout to Internal testing"].
4. **Testers** tab › copy the **opt-in link** and send it to the testers. They open it on their Android phone, accept, and install from Play.
5. Now, in this order:
   1. O3 step 3 (the Play signing fingerprints).
   2. O3 step 5 (the API-key restriction, with all three SHA-1s, and its sign-in checks).
   3. Check that a tester's phone signs in.
   4. A week later: O4 step 5.
6. Each later build: I raise `versionCode` by one in a PR; you repeat steps 2–4.

## O7 — Firebase-side steps that follow web PRs (after each web merge)

1. After P8 merges on web: run web's "Firebase rules deploy" workflow, after its rules bar (`docs/reports/WEB_BRIEFS_P1_P8_P10.md`, P8 step 5).
2. After P1 is synced and a fix must reach testers: Firebase console › **Firestore** › `platformConfig` › `app` [Likely] › add or edit `minimumAndroidBuild` (a number = the lowest `versionCode` allowed). Testers below it see "Update required".
