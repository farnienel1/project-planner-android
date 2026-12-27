# Release guide for the owner: Google Play, upload key, Firebase

**Corrected:** 25 Dec 2026, against the app at batch 22 (0bb33936, rulebook 1.176.0) and Google's help pages of that day. **Short of time? [OWNER_FIRST_30_MINUTES.md](OWNER_FIRST_30_MINUTES.md) has the fewest steps before a test build can go out, and [OWNER_MORNING.md](OWNER_MORNING.md) is the one-page version of the rest**, in the order that unblocks the most. This page has the reasons and what comes after. It replaces the steps in `docs/reports/WAVE8_PLAN.md`: if they disagree, follow this page. The section numbers O1 to O7 are the same as before; O8 is new.

**Who does what.** You do every step here, in your own accounts, when you choose to. Claude never opens Play Console, never changes Firebase or Google Cloud settings, and never uploads a build.

**How to read a step.** One step is one click or one command, then what you should see. "Terminal" is the Terminal app on your Mac. If you don't see what the step says, stop and tell me what you see instead.

**Menu names.** Google renames its menus often, so every menu name here is [Likely]. If a name differs, pick the nearest one and tell me.

**Already done a section?** Look for what its last step says you should see. If it is there, skip the section.

## Before you start: five safety rules

1. **Secrets stay with you.** The upload key file, its password, the reviewer account's password and the App Check debug token never go into chat, the repo, a doc, a commit or GitHub's secrets. Nothing on GitHub needs the upload key: GitHub builds the app unsigned, and you sign it on your Mac.
2. **Internal testing only** until you say otherwise (Q121).
3. **A broken test build can now be switched off.** The forced update ("Update required") is in the app since rulebook 1.129.0 (P1 is done), so nothing waits for it any more (Q122). Use "Before raising `minimumAndroidBuild`" below, never on its own.
4. **The API-key restriction (O3 step 5) comes last.** Do it only when you have all three SHA-1 fingerprints. With one missing, builds stop signing in, testers' phones included. O3 step 5 says how to undo it.
5. **App Check stays on "Monitoring".** Never click Enforce. We look at a week of testers' numbers together first (Q123).

## Decisions already made for these steps

- **Your account is an organisation account**, confirmed 14 Dec, so no 14-day closed test is asked for (Q126).
- **Testers first** (14 Dec): you and two or three people from the test organisation, each on their own Android phone (Q121).
- **Reviewer account:** one account for Google's reviewers in your **test organisation**, with a manager role and made-up data. Never an account on the live organisation (Q119).
- **Target age:** "16–17" and "18 and over", nothing younger (Q120).
- **Data safety:** the answers are in `docs/release/PLAY_DATA_SAFETY.md` (Q118).
- **Upload key:** on your Mac, with the password in your password manager and one offline copy (Q117).
- **App Check:** stays on "Monitoring" while testers use the app (Q123).
- **API key:** limited to our app's id and fingerprints (8 Dec). O3 step 5 does it.
- **Crash reports:** Firebase Crashlytics (23 Dec). O8 switches it on.

## The order

| When | Steps |
|---|---|
| Now (nothing is uploaded) | O1, O2, O3 steps 1, 2 and 4, O4 steps 1 to 4, O5 up to its draft (step 14), O8 steps 1 to 4: all on one page in [OWNER_MORNING.md](OWNER_MORNING.md) |
| Any day before testers start | O7 step 1: one push function |
| Before the first test build | "Before the first internal build", below |
| The first test build, when you say yes | O6 steps 1 to 5 |
| Each later build | O6 step 6 |
| Only if a build on testers' phones is broken | "Before raising `minimumAndroidBuild`", then O7 step 2 |

## O1 — Play Console app (once; no upload yet)

1. Open `https://play.google.com/console` and sign in with the Google account that will own the app. You should see the Play Console home, or "Create a developer account" if it isn't open yet: choose **An organisation**. That form asks for the company's D-U-N-S number.
2. Click **Create app**. You should see a form asking for the app's name, package name, language, type and price.
3. Fill in the form, one box at a time:
   1. App name: type **Project Planner**.
   2. Package name: type **us.projectplanner.android**, exactly like that. It can never be changed after the first upload. (If the form doesn't ask, go on: the first upload sets it.)
   3. Default language: choose **English (United Kingdom)**.
   4. App or game: choose **App**.
   5. Free or paid: choose **Free**.
   6. Contact email: type the address people may write to for support. It is shown in the store. You should see every box filled in and the declarations below them.
4. Finish creating it:
   1. Tick each declaration after reading it (Google's programme policies, US export laws, Play App Signing). You should see a tick beside each.
   2. Click **Create app**. You should see the app's dashboard.
5. Click **Monitor and improve**, **Policy and programs**, then **App content**. You should see a list of forms, each with a **Start** (or **Start declaration**) button. Do them one at a time. After each one, click **Save** and go back to the list: it should show the form as done.
   1. **Privacy policy:** paste `https://projectplanner.us/privacy`.
   2. **Ads:** choose **No**.
   3. **App access** (Google also calls it "Sign-in details"): choose "All or some functionality is restricted", then type the reviewer account's email and password. The password goes into this form only. If the account doesn't exist yet, invite it to the test organisation as a manager first, on the website.
   4. **Content rating:** answer the questions for a business app that people use inside their own company. You should see a rating at the end.
   5. **Target audience:** tick **16–17** and **18 and over** only.
   6. **Advertising ID:** choose **No**. (The check this waited for is in place: every pull request fails if the app gains an advertising ID.)
   7. **News app:** choose **No**.
   8. **Government app:** choose **No**.
   9. **Financial features:** choose "My app doesn't provide any financial features".
   10. **Health:** choose that the app has no health features. "Health & Safety" in our app is site paperwork.
   11. **Data safety:** do O5, but **leave it as a draft** until testers have the first test build (O5 says why).
6. Fill in the store page. Internal testing doesn't need it, so it can wait:
   1. Click **Grow users**, **Store presence**, then **Store listings**, and open the main one. You should see boxes for the name and two descriptions.
   2. Copy each text from `docs/release/PLAY_STORE_LISTING.md` into its box, once you have approved the words. You should see each count stay under its limit.
   3. Drag `docs/release/play/icon-512.png` into the **App icon** box. You should see the iPhone app's icon.
   4. Drag `docs/release/play/feature-1024x500.png` into the **Feature graphic** box. You should see the banner. It is a draft: replace it if you want another.
   5. Drag the six pictures in `docs/release/play/screenshots/` into the **Phone screenshots** box. You should see them in a row, 1 to 6. (Google asks for 2 to 8.)
   6. If a picture has an **Alt text** box, paste its line from `PLAY_STORE_LISTING.md`, "Alt text". It is read out to people who can't see the picture.
   7. Click **Save**. You should see no red message.
   8. In **Store settings** (it may be on the same page), choose the category **Business** and check the contact email. You should see both filled in.
7. Stop here. Don't create a production, open or closed release.

## O2 — Upload key (on your Mac; never in the repo, chat, docs or commits)

**Make this key only once.** Step 1 checks whether you already have it.

1. In Terminal, run `ls ~/Keys/project-planner`. "No such file or directory" means there is no key yet: go on. If you see `upload.jks`, you have it already: skip to step 5.
2. Make the key. **Choose a password of 16 or more letters and numbers only**: no `£`, no `\`, no spaces, no accents. The build reads it from a plain text file, where those are misread and the build then says the password is wrong.
   1. In Terminal, run `mkdir -p ~/Keys/project-planner`. This makes a folder outside every repo. You see nothing.
   2. In Terminal, run `"/Applications/Android Studio.app/Contents/jbr/Contents/Home/bin/keytool" -genkeypair -v -keystore ~/Keys/project-planner/upload.jks -alias upload -keyalg RSA -keysize 2048 -validity 10000`. This makes the key. It asks for a new password twice, then your name and company, then "Is … correct?": type `yes`. You should see "Storing" and the file's name.
3. Save the password in your password manager as "Project Planner Android upload key". You should see it listed there.
4. Copy `upload.jks` to an encrypted USB stick. That is your offline copy. Don't put the file in the password manager: the key and its password stay apart. You should see the file on the stick.
5. Read the key's fingerprints. In Terminal, run `"/Applications/Android Studio.app/Contents/jbr/Contents/Home/bin/keytool" -list -v -keystore ~/Keys/project-planner/upload.jks -alias upload`. This asks for the password and shows the key's fingerprints. You should see a line starting `SHA1:` and one starting `SHA256:`. Copy both into a note. They are not secret.
6. In Terminal, run `mkdir -p ~/.gradle && touch ~/.gradle/gradle.properties`. This makes sure your own settings file exists. You see nothing.
7. Tell the build where the key is:
   1. In Terminal, run `open -e ~/.gradle/gradle.properties`. This opens the file in TextEdit. You should see its text, or an empty page.
   2. Paste these four lines at the end, exactly as they are:

      ```text
      PP_UPLOAD_STORE_FILE=~/Keys/project-planner/upload.jks
      PP_UPLOAD_KEY_ALIAS=upload
      PP_UPLOAD_STORE_PASSWORD=
      PP_UPLOAD_KEY_PASSWORD=
      ```

   3. Type the password straight after the `=` on each of the last two lines. It is the same password on both.
   4. Press Command-S to save. The dot in the red button should go away.
8. In Terminal, run `chmod 600 ~/.gradle/gradle.properties`. This lets only you read the file. You see nothing.
9. In Terminal, in your Android project folder, run `./gradlew :app:signingReport`. This checks the set-up and shows the fingerprints. You should see "Variant: release" with `upload.jks` under it, and "Variant: debug" with its own `SHA1` and `SHA-256`. Copy the two debug ones into your note. If it says "The upload key setup is incomplete", a line from step 7 is missing.

## O3 — Firebase Android app fingerprints (you change it, Claude never does)

1. Open the app's settings:
   1. Open `https://console.firebase.google.com`. You should see your projects.
   2. Click **project-planner-f986c**. You should see its overview.
   3. Click the gear at the top left, then **Project settings**. You should see a **General** tab.
   4. Scroll down to **Your apps** and click the Android app, `us.projectplanner.android`. You should see "SHA certificate fingerprints". The debug SHA-256 may be there already, from your steps on 8 Dec.
2. Add the four fingerprints from your note (debug SHA-1, debug SHA-256, upload SHA-1, upload SHA-256). For each one that is not listed yet:
   1. Click **Add fingerprint**. You should see an empty box.
   2. Paste the fingerprint and click **Save**. You should see it in the list.
3. **Wait: O6 step 5 sends you back here.** Phones that install from Google Play need Google's own key added too:
   1. In Play Console, open the app signing page: **Protected with Play**, **Play Store protection**, then **Manage Play app signing** (older menus: **Test and release**, **App integrity**, **App signing**). You should see "App signing key certificate" with a SHA-1 and a SHA-256.
   2. Copy the SHA-1 and add it in Firebase, as in step 2. You should see it in the list.
   3. Copy the SHA-256 and add it the same way. You should now see at least six fingerprints.
4. If the page offers a new `google-services.json`, don't download it. Tell me, and I change it in its own pull request.
5. **The API-key restriction. Wait: O6 step 5 sends you back here.** You need all three SHA-1 fingerprints: debug, upload and Google's.

   > **Warning:** if one SHA-1 is missing here, every build signed with that key can no longer sign in or read data, including testers' installs from Google Play.

   1. Open `https://console.cloud.google.com/apis/credentials?project=project-planner-f986c`. You should see a list of API keys.
   2. Click the one named "Android key (auto created by Firebase)". You should see its settings.
   3. Check that its first and last four characters match `current_key` in `app/google-services.json`. If they don't, stop and tell me.
   4. Under **Application restrictions**, choose **Android apps**. You should see an **Add** button.
   5. Click **Add**, type `us.projectplanner.android`, paste the debug SHA-1 and click **Done**. You should see one row.
   6. Do the same with the upload SHA-1. You should see two rows.
   7. Do the same with Google's SHA-1. You should see three rows.
   8. Click **Save**, then wait 5 minutes. Don't touch the web or iPhone keys.
   9. On the emulator, sign out of the app and sign in again. You should see Home.
   10. Ask one tester to do the same on their phone. They should see Home.
   11. If either can't sign in: open the key again, choose **None** under Application restrictions, click **Save**, and tell me.

## O4 — App Check (stays "Monitoring")

You did part of this on 8 Dec, so some of it may be there already.

1. Link Google Play to the project:
   1. In Play Console, open **Play Integrity API**: it is under **Protected with Play** (older menus: **Test and release**, **App integrity**). You should see "Link Cloud project". It works only from the Google account that owns the Firebase project.
   2. Click it and choose `project-planner-f986c`. You should see it named as linked.
2. Check App Check knows the app:
   1. In the Firebase console, click **Security**, **App Check**, then **Apps**. You should see the Android app.
   2. Click the Android app. You should see **Play Integrity** as registered. If not, click it, then **Register** or **Save**. It needs a SHA-256 fingerprint, so do O3 step 2 first.
3. Click the **APIs** tab. You should see "Monitoring" beside Firestore, Storage and Authentication. **Don't** click Enforce on any of them.
4. For your emulator only, if you have not done it before:
   1. In **App Check**, **Apps**, click the three dots beside the Android app, then **Manage debug tokens**. You should see your emulator's token if it was added on 8 Dec. If so, stop here.
   2. Click **Add debug token** and paste the token that Android Studio's Logcat prints when the debug app first opens: type `debug secret` in Logcat's search box, and it is the long code at the end of the line "Enter this debug secret into the allow list". It is a secret: don't send it to me. You should see it listed by the name you gave it.
5. **A week after testers start:** in **App Check**, **APIs**, click **Cloud Firestore**. You should see how many requests are verified and unverified. Send me the two percentages.
6. **When you no longer test on the emulator, and always before anybody clicks Enforce:** in **App Check**, **Apps**, three dots, **Manage debug tokens**, delete every token. You should see an empty list. Such a token lets any copy of the app in without a check.

## O5 — Data safety form

**Fill it in now, but submit it only after the first test build is out.** The page Google asks for is live: `https://projectplanner.us/account/delete`. Google doesn't ask for this form while the app is on internal testing only. It must be done before any wider release.

**Why wait with the last press:** Google says a **first** test build "must be reviewed before it can be published", which takes "a few hours or up to seven days (or longer in exceptional cases)". It says this doesn't apply to an app that is "not fully configured" [Certain: [its help page](https://support.google.com/googleplay/android-developer/answer/9859654), read 25 Dec 2026]. A form that is still a draft should count as that [Likely].

Have `docs/release/PLAY_DATA_SAFETY.md` open beside it.

1. In Play Console, click **Monitor and improve**, **Policy and programs**, then **App content**. You should see **Data safety** in the list.
2. Click **Start** beside **Data safety**, then **Next**. You should see "Data collection and security".
3. "Does your app collect or share any of the required user data types?": choose **Yes**. You should see more questions appear.
4. "Is all of the user data encrypted in transit?": choose **Yes**.
5. Account creation: choose the answer that says people **can't create an account in the app**. If it then asks whether people can sign in with accounts made outside the app, choose **Yes**.
6. If you see a box for a delete account link, paste `https://projectplanner.us/account/delete`. You should see no error under it.
7. "Can people ask for some of their data to be deleted without deleting their account?": choose **No**. If the question doesn't mention keeping the account, choose **Yes** and paste the same link.
8. Click **Next**. You should see the list of data types.
9. Tick every type marked **Collected** in `PLAY_DATA_SAFETY.md` section 2. It is in the same order as the form. Tick nothing else. You should see these 15 ticked: Name, Email address, User IDs, Address, Phone number, Other info, Other financial info, Emails, Photos, Files and docs, App interactions, Other user-generated content, Crash logs, Diagnostics, Device or other IDs.
10. Click **Next**. You should see each type with a **Start** link.
11. Click **Start** beside the first type and answer: **Collected** (not Shared); **No**, not processed ephemerally; required or optional as listed below; **App functionality** (and **Account management** for Name, Email address and User IDs, if it is offered). Four are different: for **Crash logs** and **Diagnostics** tick **Analytics** only; for **App interactions** and **Device or other IDs** tick **App functionality** and **Analytics**. Click **Save**. You should see that type marked as done.
    - **Required:** Name, Email address, User IDs, Other info, App interactions, Other user-generated content, Crash logs, Diagnostics, Device or other IDs.
    - **Optional** ("users can choose"): Address, Phone number, Other financial info, Emails, Photos, Files and docs.
12. Do step 11 for each of the others. You should see all of them marked as done.
13. Click **Next**. You should see a preview. Compare it with `PLAY_DATA_SAFETY.md`.
14. Before the first test build: click **Save as draft** and stop. You should see the form as not finished in the App content list.
15. After testers have the first test build: open it again and click **Submit** (or **Save**). You should see it as done.

## Before the first internal build (checklist)

Done already: the release build and its checks run on every pull request, the forced update is in the app, and the deletion page is live.

Still to do, in this order:

1. Wait until I tell you that the newest app is on `main` and every check is green.
2. Run "Emulator check of the shrunk build", at the end of this page. The build you upload is made smaller than the one you use every day. On 27 December a virtual phone went through the app signed in as an operative, a manager and an administrator: 367 of 376 steps passed, 6 went as far as they can without the real Firebase project, 3 need a hand or a real phone, and none found a fault (known issue #80). That was with test data, so yours is a short last look with the real one.
3. Try the app on a real Android phone, with a real notification:
   1. On the phone, turn on developer options and USB debugging, then plug it into your Mac. The phone should ask "Allow USB debugging?": tap **Allow**.
   2. In Terminal, in your Android project folder, run `git switch main && git pull`. This fetches the newest app. You should see "Already up to date" or a list of files.
   3. In Terminal, run `./gradlew :app:installDebug`. This puts the app on the phone. You should see "Installed on 1 device". (Close the emulator first, or it installs on both.)
   4. On the phone, open Project Planner and sign in as an operative of the **test organisation**. When the phone asks about notifications, tap **Allow**.
   5. Lock the phone.
   6. On the website, signed in to the test organisation as a manager, book that person for tomorrow. A notification should appear on the phone within a minute or so [Likely].
   7. Tap the notification. Project Planner should open on the page it is about, not just on Home.
   8. Try each thing you would do in a normal week, and the app lock. The list is `docs/release/PHONE_WALKTHROUGH.md` (70 steps; the three steps above are its steps 1, 4 and 5). Tell me anything that looks wrong.
4. Do the walkthrough's steps 57 and 64 to 70 on the oldest phone you can borrow with Android 10, and steps 58 to 60 on a cheap one: neither has been tried (known issues #3 and #5). Home should open within a few seconds.
5. Look at the app's icon on the phone. It is the iPhone's icon now (known issue #6). Send me another only if you want to change it.
6. Sign in once as the reviewer account from O1 step 5, on the phone, and accept anything it asks. You should see Home. Google's reviewer must land there too, with no other code or email to wait for.
7. Tell me you are ready to upload. You do the upload yourself, in O6, and nothing goes to Google before that.

## O6 — Internal testing (only when you say so)

1. Make the list of testers:
   1. In Play Console, click **Test and release**, **Testing**, then **Internal testing**. You should see three tabs.
   2. Click the **Testers** tab, then **Create email list**. You should see a box for a name and one for addresses.
   3. Type a name for the list and the testers' Google account emails, with commas between them (at most 100), then click **Save changes** and **Create**. You should see the list with the number of people in it.
   4. Tick the list, then click **Save changes**. You should see it stay ticked.
2. Build the app, in Terminal, in your Android project folder:
   1. Run `git switch main && git pull`. This fetches the newest app. You should see "Already up to date" or a list of files.
   2. Run `./gradlew :app:signingReport`. This checks the key. You should see "Variant: release" with `upload.jks` under it. If it has no key, **stop**: go back to O2 step 7.
   3. Run `./gradlew :app:bundleRelease`. This builds the signed app and sends Crashlytics the file it needs to read crash reports. It can take several minutes. You should see `BUILD SUCCESSFUL` and no line saying "UNSIGNED".
   4. Run `open app/build/outputs/bundle/release`. This opens the folder. You should see `app-release.aab`.
3. Upload it. **The first time, look at App content first:** Data safety should still be a draft (O5 step 14). If every form is finished, Google may check this first build before testers get it, for up to seven days.
   1. In **Internal testing**, click **Create new release**. You should see a page with an upload box. If the button is grey, finish what the Dashboard still asks for.
   2. If it asks about Play App Signing, accept the key that Google makes (first time only).
   3. Drag `app-release.aab` into the upload box. You should see it listed with its version number: 1 the first time.
   4. Type a short line under **Release notes**.
   5. Click **Next**. You should see a summary. A warning is fine. A red error is not: stop and send me its words.
   6. Click **Save and publish** (it may say **Publish** or **Start rollout**). You should see the release as available to internal testers. If it says **In review**, Google is checking it: wait, change nothing, and tell me.
4. Invite the testers:
   1. Click the **Testers** tab, then **Copy link**. If there is no link yet, wait until the release shows as published. The first link can take several hours to work.
   2. **On any phone that got the app from your Mac, yours included, remove that copy first** (press on its icon, then **Uninstall**). It is signed with another key, so Google Play can't replace it and says the app can't be installed.
   3. Send the link to the testers, with the text in [TESTER_WELCOME.md](TESTER_WELCOME.md). On their Android phone they open it, tap **Accept**, then install from Google Play. They should see Project Planner on their phone.
5. After the first upload only, in this order:
   1. Do O3 step 3 (Google's fingerprints).
   2. Ask one tester to sign in. They should see Home.
   3. Do O3 step 5 (the API-key restriction).
   4. Do O8 step 5 (the crash report check).
   5. A week later, do O4 step 5.
6. Each later build: I raise the version number by one in a pull request, and you repeat steps 2 to 4.

## O7 — Firebase steps that follow web changes

1. **Publish one push function, unless you know you did it after 22 December** (checklist line 3.7). Until it is published, a cancelled booking is in Notifications but sends no push. Doing it twice does no harm. In Terminal, in your `project-planner-web` folder:
   1. Run `git checkout main`. This moves to the main version. You should see "Already on 'main'" or "Switched to branch 'main'".
   2. Run `git pull`. This fetches the newest files. You should see "Already up to date" or a list of files.
   3. Run `firebase deploy --only functions:inbox-push:sendDevicePushOnNotificationCreate --project project-planner-f986c`. This updates that one function. You should see `Deploy complete!`.

   If you think it was done, tell me the day and I tick it off. What was checked, and why nothing else needs publishing today, is in [FIREBASE_CHECK_25DEC.md](../reports/FIREBASE_CHECK_25DEC.md) (these are its steps B). New Firestore rules come later, with their own steps.
2. To make testers update, **only after every step of "Before raising `minimumAndroidBuild`"**:
   1. In the Firebase console, click **Firestore Database**. You should see a list of collections.
   2. Click `platformConfig`, then `app`. You should see its fields.
   3. If `minimumAndroidBuild` is there, click the pencil beside it. If not, click **Add field**, type `minimumAndroidBuild` and choose the type **number**.
   4. Type the version number from the section below and click **Update** (or **Add**). You should see the new number. Testers on an older build then see "Update required" with a button to Google Play.

## Before raising `minimumAndroidBuild`

The fixed build must be on testers' phones **before** the number goes up.

1. Release the fixed build (O6 steps 2 to 4). You should see it as the track's current release.
2. In Play Console, click **Test and release**, then **Latest releases and bundles** (it may say **App bundle explorer**). You should see the build's version code. Note that number.
3. Ask one tester to update from Google Play and open the app. It should open as normal.
4. Only then, do O7 step 2 with that number. Never use a number higher than a build that is live on Google Play: everyone would see "Update required" with nothing to update to.

## O8 — Crash reports (Crashlytics)

The app is built to send crash reports from the signed release build only. This is where you read them.

1. Open `https://console.firebase.google.com` and click **project-planner-f986c**. You should see its overview.
2. In the menu on the left, click **DevOps & Engagement** (it may say **Run**), then **Crashlytics**. You should see a page with a list of apps at the top.
3. Choose the Android app, `us.projectplanner.android`. If you see **Enable Crashlytics**, click it. You should see that it is waiting for the app's first crash report. That is right: nothing arrives before the first signed build.
4. If it offers **Google Analytics**, don't turn it on. Our Data safety answers say the app has no analytics.
5. **After the first test build:** open the same page a day after testers start. You should see the Android app with a version to choose and a share of users without crashes, or still the waiting page if nothing has crashed.
6. Nothing more to do on the website: its list of suppliers (`https://projectplanner.us/processors`) names Crashlytics since 26 Dec.

## What is settled (moved here from `docs/ANDROID_RELEASE_GUIDE.md`)

- **Version code** (`versionCode` in `app/build.gradle.kts`) is the build number. Web's `minimumAndroidBuild` (P1, rulebook §18) is compared with it to force an update. It goes up by one for every build sent to testers or Play.
- **Play App Signing** holds the release key. The upload keystore and its passwords never go into git, chat or docs (`*.jks` and `*.keystore` are in `.gitignore`).
- **Release builds** are shrunk with R8 (`isMinifyEnabled = true`); keep rules live in `app/proguard-rules.pro`, each with a reason. The only ones keep file names, line numbers and error names readable in crash reports.
- **Tracks:** internal testing only, until the owner approves more.
- **Approved permission list:** below, under "Release checks in CI".

## Version numbers (Q115, wave 8 slice 1)

- `versionCode` is set **by hand** in `app/build.gradle.kts` (today 1, which the first upload uses). I raise it by one, in its own PR, before every later build uploaded to Play (internal testing included). It is never reused or lowered: Play refuses a code it has seen, and web's `minimumAndroidBuild` (P1) compares with it.
- `versionName` stays "0.x" (today "0.1.0") while Android is behind the iPhone. At public launch it takes the iPhone's marketing version.
- Nothing in CI sets either number.

## Signing (wave 8 slice 1, read by O2 step 7 and O6 step 2)

- Gradle reads four values from your own `~/.gradle/gradle.properties` or from environment variables, never from a file in the repo: `PP_UPLOAD_STORE_FILE` (where `upload.jks` is; it may start with `~/`), `PP_UPLOAD_STORE_PASSWORD`, `PP_UPLOAD_KEY_ALIAS`, `PP_UPLOAD_KEY_PASSWORD`.
- **All four set:** `release` is signed with the upload key; `./gradlew :app:signingReport` shows it under "Variant: release".
- **None set:** `release` comes out unsigned (`app-release-unsigned.apk`). This is what CI builds, so CI holds no signing secret. On your Mac, `assembleRelease` and `bundleRelease` then end with "WARNING: UNSIGNED — not uploadable to Play" (a warning; the build still succeeds).
- **Some set:** every Gradle command stops with "The upload key setup is incomplete. Missing: …", naming the missing ones (never a value). A store file path that doesn't exist, or any of the four written into the repo's own `gradle.properties`, stops the build too.
- `releaseCheck` is the release build (R8 on, Play Integrity App Check) signed with the **debug** key, only for your emulator check (Q116). It is never uploaded; Play refuses a debug-signed build.

## Release checks in CI (wave 8 slice 1)

The `release-build` job in `.github/workflows/build.yml` runs on every PR, beside the debug build (it is the slowest job, about 15 minutes): `assembleRelease` (unsigned), `lintRelease`, `:app:assembleReleaseCheck`, then `scripts/check-release-manifest.sh`. The script reads the merged release manifest and fails on any permission not on this list (naming the library that added it), on `com.google.android.gms.permission.AD_ID` (the Advertising ID answer is "No", O1 step 5), on `allowBackup` not "false", on a missing `dataExtractionRules` or a `fullBackupContent` that is not a rules file (so "nothing leaves through backup or device transfer" in `PLAY_DATA_SAFETY.md` stays true), on `usesCleartextTraffic` or `debuggable` set to true, and on crash reports not being switched on. A new permission goes on the list in the PR that needs it, with its reason, and is checked against `PLAY_DATA_SAFETY.md`.

The "Release smoke test" workflow (`.github/workflows/release-smoke.yml`, on every PR that changes the app and on `main`) starts the shrunk `releaseCheck` build on a phone emulator with the network switched off, because the app holds the real Firebase project. It fails if the sign-in page doesn't show, if the rule engine doesn't start or doesn't answer the reset page's question, if the app fails when turned on its side or opened again from the background, or if the phone's log has a crash. It never signs in: the whole-app walk does that when it is asked for (`whole-app-walk.yml` with `app` set to `shrunk`, about two hours), with test data. Run it again before each build that goes to Google. Your own emulator check below is the last look with the real Firebase project.

| Permission | From | Why |
|---|---|---|
| `POST_NOTIFICATIONS` | `app/src/main/AndroidManifest.xml` | Showing pushes on Android 13 and later (wave 1 slice 6) |
| `RECEIVE_BOOT_COMPLETED` | `app/src/main/AndroidManifest.xml` | The phone's own reminders (material cut-off, qualifications, deadlines) are set again after a restart (A77). Given at install, never asked; the reminders use an inexact alarm, so no exact-alarm permission |
| `ACCESS_NETWORK_STATE` | `core/data` manifest; Firebase | The offline banner and queue (wave 1 slice 2) |
| `INTERNET` | Firebase libraries | Every network call |
| `WAKE_LOCK` | Firebase Messaging | Receiving a push while the phone sleeps |
| `com.google.android.c2dm.permission.RECEIVE` | Firebase Messaging | Receiving pushes |
| `USE_BIOMETRIC`, `USE_FINGERPRINT` | androidx.biometric | App lock (A6) |
| `us.projectplanner.android.DYNAMIC_RECEIVER_NOT_EXPORTED_PERMISSION` | androidx.core | The app's own broadcast receivers only (not a permission other apps can use) |
| `com.google.android.providers.gsf.permission.READ_GSERVICES` | Firebase Auth's reCAPTCHA library (`com.google.android.recaptcha:recaptcha` 18.6.1) | Firebase sign-in's bot check reads Google services settings. Kept so sign-in behaves as Firebase ships it (known issue #80) |

## Emulator check of the shrunk build (Q116; checklist item 2 above)

With the emulator running, in Terminal, in your Android checkout on the branch to test:

1. `./gradlew :app:installReleaseCheck`. This builds the shrunk app, signs it with your debug key and installs it over the debug app. You should see `BUILD SUCCESSFUL` and "Installed on 1 device".
2. On the emulator, open Project Planner, sign in to the test organisation and open Home. You should see the same Home as the debug build.
3. Edit your own profile and save; lock the app and unlock it; tap a push if one is there; sign out. You should see no crash. If it crashes, send me the Logcat lines that start `FATAL EXCEPTION` (they hold no password).
4. `./gradlew :app:installDebug`. This puts the debug app back for everyday testing. You should see "Installed on 1 device".

App Check may report that Play Integrity failed on the emulator [Likely]: it is in monitoring mode, so nothing is refused.
