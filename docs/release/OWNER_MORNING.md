# One morning: the launch steps only you can do

Written 25 Dec 2026 and checked again that day for the app at batch 24. **Nothing here sends the app to Google.** About 1 hour 45 minutes [Guessing]; stop after any block.

**Only half an hour? Do [OWNER_FIRST_30_MINUTES.md](OWNER_FIRST_30_MINUTES.md) instead.** If you have done all of it, skip blocks A, D and F, steps 8 to 11 and 14 to 18 in B, and step 27 in C.

- **One step is one click or one command.** If you see something else, stop, note the step number and tell me. Google renames its menus often: pick the nearest name [Likely].
- **Keep to yourself:** the key file, its password, the reviewer's password and the debug token. Never put them in chat, email, GitHub or a document. I never need them. Fingerprints (SHA-1, SHA-256) are not secret.
- **Never click:** *Enforce* (App Check), *Google Analytics*, or a *production*, *open* or *closed* release.
- "Terminal" is the Terminal app on your Mac. The reasons, and what to do if a step fails, are in [RELEASE_GUIDE.md](RELEASE_GUIDE.md) (O1 to O8).

## A. Make the app in Google Play (10 minutes). Closes 4.2. Blocks C, E, F and G need it

| Step | Do this | You should see |
|---|---|---|
| 1 | Open `https://play.google.com/console` and sign in with the company's account | Play Console's home |
| 2 | Click **Create app** | A form |
| 3 | App name: type `Project Planner` | The name in the box |
| 4 | Package name: type `us.projectplanner.android`. It can't be changed later. (No such box? Go on) | The same words, all small letters |
| 5 | Choose **English (United Kingdom)**, **App** and **Free**, and type your support email | Every box filled in |
| 6 | Read and tick each declaration | A tick beside each |
| 7 | Click **Create app** | The app's dashboard |

## B. Make the upload key on your Mac (15 minutes). Closes the first half of 4.3. No test build can go out without it

Think of a password first: **16 or more letters and numbers only**. A `£`, a `\`, a space or an accent can break the build.

| Step | Do this | You should see |
|---|---|---|
| 8 | In Terminal: `ls ~/Keys/project-planner` | "No such file or directory". If you see `upload.jks`, you have the key: go to step 13 |
| 9 | `mkdir -p ~/Keys/project-planner` (makes a folder) | Nothing |
| 10 | `"/Applications/Android Studio.app/Contents/jbr/Contents/Home/bin/keytool" -genkeypair -v -keystore ~/Keys/project-planner/upload.jks -alias upload -keyalg RSA -keysize 2048 -validity 10000` (makes the key). Type the password twice, answer the questions, then `yes` | "Storing" and the file's name |
| 11 | Save the password in your password manager as "Project Planner Android upload key" | It is in the list |
| 12 | Copy `upload.jks` to an encrypted USB stick | The file on the stick |
| 13 | `"/Applications/Android Studio.app/Contents/jbr/Contents/Home/bin/keytool" -list -v -keystore ~/Keys/project-planner/upload.jks -alias upload` (reads the fingerprints) | Lines starting `SHA1:` and `SHA256:`. Copy both into a note |
| 14 | `mkdir -p ~/.gradle && touch ~/.gradle/gradle.properties` (makes your settings file) | Nothing |
| 15 | `open -e ~/.gradle/gradle.properties` (opens it) | TextEdit, with some text or an empty page |
| 16 | Paste the four lines below at the end. Type the password after the last two `=` | Four lines, none ending in `=` |
| 17 | Press Command-S, then close the window | Nothing asks you to save |
| 18 | `chmod 600 ~/.gradle/gradle.properties` (only you can read it) | Nothing |
| 19 | In your Android project folder: `./gradlew :app:signingReport` (checks it all) | "Variant: release" with `upload.jks`, and "Variant: debug". Copy the debug `SHA1` and `SHA-256` into your note |

```text
PP_UPLOAD_STORE_FILE=~/Keys/project-planner/upload.jks
PP_UPLOAD_KEY_ALIAS=upload
PP_UPLOAD_STORE_PASSWORD=
PP_UPLOAD_KEY_PASSWORD=
```

## C. Firebase (15 minutes). Closes 3.2, 3.5 and 3.8, and switches crash reports on

| Step | Do this | You should see |
|---|---|---|
| 20 | Open `https://console.firebase.google.com` and click **project-planner-f986c** | The project's overview |
| 21 | Click the gear, **Project settings**, and scroll to the Android app | "SHA certificate fingerprints" |
| 22 | Click **Add fingerprint**, paste one from your note, click **Save**. Repeat until all four are there | Four fingerprints or more. Don't download any file it offers |
| 23 | In Play Console: **Protected with Play** (or **Test and release**, **App integrity**), **Play Integrity API**, **Link Cloud project**, `project-planner-f986c` | The project named as linked |
| 24 | In Firebase: **Security**, **App Check**, **Apps**, the Android app | **Play Integrity** registered. If not, click **Register** |
| 25 | Click the **APIs** tab | "Monitoring" on Firestore, Storage and Authentication. Leave it so |
| 26 | Only if you use the emulator: **Apps**, the three dots, **Manage debug tokens** | Your emulator's token. If it isn't there, add it (guide, O4 step 4) |
| 27 | Click **DevOps & Engagement** (or **Run**), **Crashlytics**, the Android app, then **Enable** if it asks | It waits for the first report. That is right until the first test build |

## D. One real notification on a real phone (15 minutes). Closes 2.14 Q4, the one thing no test of ours can try

First wait until I say the newest app is on `main` and green. Use the **test organisation** only.

| Step | Do this | You should see |
|---|---|---|
| 28 | On the phone, turn on developer options and USB debugging, and plug it into the Mac | "Allow USB debugging?": tap *Allow* |
| 29 | In your Android project folder: `git switch main && git pull` (fetches the app) | "Already up to date" or a list of files |
| 30 | Close the emulator, then `./gradlew :app:installDebug` (puts it on the phone) | "Installed on 1 device" |
| 31 | Open the app, sign in as an operative, and tap *Allow* for notifications | Home |
| 32 | Swipe the app away and lock the phone | A dark phone |
| 33 | On the website, as a manager, book that person for tomorrow | **You've Been Booked** on the phone within a minute or two [Likely] |
| 34 | Tap it | My Schedule, with the new booking |

## E. Google's questions about the app (25 minutes). Closes 4.5, 4.8, 4.9 and 4.10

Testers don't need blocks E, F and G [Certain]. The public launch does, and Google then checks the app first: "a few hours or up to seven days (or longer in exceptional cases)" [Certain: its help page, 25 Dec]. None of the three waits for any code, so for 1 January do them today or tomorrow. **Leave one press for later: step 53.** Google also checks a first test build, up to seven days, unless the app isn't fully set up yet [Certain]. With this form still a draft, the build should go straight to your testers [Likely]. The texts to paste are in [PLAY_STORE_LISTING.md](PLAY_STORE_LISTING.md).

First, on the website, invite one account for Google's reviewers to the **test organisation** as a manager. Sign in as it once, and accept anything it asks.

| Step | Do this | You should see |
|---|---|---|
| 35 | In Play Console: **Monitor and improve**, **Policy and programs**, **App content** | A list of forms. Save each one, and it shows as done |
| 36 | **Privacy policy**: `https://projectplanner.us/privacy` | Done |
| 37 | **Ads**: **No** | Done |
| 38 | **Sign-in details** (or App access): restricted, then the reviewer's email and password, and the text from "Every other box Google asks for" in the listing page. That password goes nowhere else | Done |
| 39 | **Content rating**: a tool for work. The answers are in "Content rating answers" in the listing page | A rating |
| 40 | **Target audience**: **16–17** and **18 and over** only | Done |
| 41 | **Advertising ID**: **No** | Done |
| 42 | **News**: **No** | Done |
| 43 | **Government**: **No** | Done |
| 44 | **Financial features**: "My app doesn't provide any financial features" | Done |
| 45 | **Health**: no health features. Ours is site paperwork | Done |

## F. The Data safety form (15 minutes). Closes 4.6 and 4.7

| Step | Do this | You should see |
|---|---|---|
| 46 | In the same list, **Data safety**, **Start**, **Next** | "Data collection and security" |
| 47 | Collects data: **Yes**. Encrypted in transit: **Yes** | More questions |
| 48 | Making an account: people **can't** do it in the app. Signing in with one made elsewhere: **Yes** | The next question |
| 49 | Link to delete an account: `https://projectplanner.us/account/delete` | No error |
| 50 | Deleting only some data, **keeping the account**: **No**. If the question doesn't mention keeping the account: **Yes**, with the same link. Then **Next** | The list of data types |
| 51 | Tick the 15 types below, and nothing else. Then **Next** | 15 types, each with **Start** |
| 52 | In each: **Collected**, not shared; not ephemeral; Required or Optional as below; **App functionality** (also **Account management** for the first three). Four are different: **Crash logs** and **Diagnostics**: **Analytics** only. **App interactions** and **Device or other IDs**: **App functionality** and **Analytics** | Each marked as done |
| 53 | **Next**, read the preview, then **Save as draft**. Press **Submit** only once testers have the first test build | A draft, then Data safety is done |

- **Required (9):** Name, Email address, User IDs, Other info, App interactions, Other user-generated content, Crash logs, Diagnostics, Device or other IDs.
- **Optional (6):** Address, Phone number, Other financial info, Emails, Photos, Files and docs.

## G. The store page (10 minutes). Closes 4.4

| Step | Do this | You should see |
|---|---|---|
| 54 | Read [PLAY_STORE_LISTING.md](PLAY_STORE_LISTING.md) and change any words you like | Words you are happy with |
| 55 | In Play Console: **Grow users**, **Store presence**, **Store listings**. Paste the name and both descriptions | Each count under its limit |
| 56 | Drag in `play/icon-512.png`, `play/feature-1024x500.png` and the six files in `play/screenshots/` (all in `docs/release/`) | The icon, the banner and six pictures, with no size error |
| 57 | Click **Save** | No red message |
| 58 | In **Store settings** (same menu): category **Business**, a company email, website `https://projectplanner.us`, then **Save**. Everybody can see that email | All three filled in |

## Then tell me, in one message

1. "Done up to step …", and any step that looked different.
2. **May a test build go to you and two or three people?** Yes or no (closes 4.11). I recommend yes, after steps 1 to 35 of the [phone walkthrough](PHONE_WALKTHROUGH.md) (about 40 minutes with getting ready; D is its steps 1, 4 and 5). They close 2.14 Q4, 6.3, 6.4 and 7.1 to 7.6. Lines 5.3, 5.8 and 5.9 need its steps 57 to 60 and 64 to 70, partly on an older and a cheap phone: another day.

## Not this morning

| Checklist line | When |
|---|---|
| 3.7 | Any day: one function to publish, unless you did it after 22 December. Until then a cancelled booking is in Notifications but sends no push. Three commands: steps B in [FIREBASE_CHECK_25DEC.md](../reports/FIREBASE_CHECK_25DEC.md). New Firestore rules come later, with their own steps. Q144 stays open, and "later" is a fine answer |
| 4.3 (second half), 3.3, then 3.4, and 5.5 | With the first test build, after your yes (guide, O6). Never do 3.4 earlier: it can stop people signing in |
| 3.9 | A week after testers start: two percentages (guide, O4 step 5) |
| 3.6 | When you stop testing on the emulator (guide, O4 step 6) |
| 3.10 | Only if a test build is broken (guide, O7 step 2) |
| 5.6 | The public launch, after your yes: [PUBLIC_RELEASE_STEPS.md](PUBLIC_RELEASE_STEPS.md). Google's check comes first (see E) |
