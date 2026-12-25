# Your first 30 minutes

Written 25 Dec 2026. The fewest steps before a test build can go out. **Nothing here sends the app to Google.** If you see something else, stop and tell me the step number. Google moves its menus: pick the nearest name [Likely].

**Keep to yourself** the key file and its password. **Never click** *Enforce*, *Google Analytics*, or a *production*, *open* or *closed* release.

## 1. Now, at your Mac (about 25 minutes [Guessing])

Closes 4.2 and half of 4.3, and switches crash reports on. Is the app in Play Console already? Start at step 8.

| Step | Do this | You should see |
|---|---|---|
| 1 | Open `https://play.google.com/console` and sign in with the company's account | Play Console's home |
| 2 | Click **Create app** | A form [Certain] |
| 3 | App name: type `Project Planner` | The name in the box |
| 4 | Package name: type `us.projectplanner.android` | Spelt just like that: it can never change [Certain] |
| 5 | Fill in the rest: **English (United Kingdom)**, **App**, **Free**, your support email | Every box filled in |
| 6 | Read and tick each declaration | A tick beside each |
| 7 | Click **Create app** | The app's dashboard |
| 8 | In Terminal: `ls ~/Keys/project-planner` (looks for a key) | "No such file or directory". If you see `upload.jks`, go to step 11 |
| 9 | In your password manager, save a new password as "Project Planner Android upload key": 16 or more **letters and numbers only** | It is in the list |
| 10 | `mkdir -p ~/Keys/project-planner && "/Applications/Android Studio.app/Contents/jbr/Contents/Home/bin/keytool" -genkeypair -v -keystore ~/Keys/project-planner/upload.jks -alias upload -keyalg RSA -keysize 2048 -validity 10000` (makes the key). Type the password twice, answer the questions, then `yes` | "Storing" and the file's name |
| 11 | `mkdir -p ~/.gradle && touch ~/.gradle/gradle.properties && open -e ~/.gradle/gradle.properties` (opens your own settings file) | TextEdit, with some text or an empty page |
| 12 | Paste the four lines below at the end, if they aren't there | Four lines |
| 13 | Type the password after each of the last two `=`, then press Command-S | No line ends in `=` |
| 14 | In your Android project folder: `chmod 600 ~/.gradle/gradle.properties && ./gradlew :app:signingReport` (makes that file private and checks the key) | "Variant: release" with `upload.jks` and a `SHA1` line. An error there: check the password, from step 11 |
| 15 | Open `https://console.firebase.google.com/project/project-planner-f986c/crashlytics` | Crashlytics. If not: **DevOps & Engagement**, **Crashlytics** [Likely] |
| 16 | Choose the Android app. Click **Enable** if it is there | It waits for a first report [Likely]. None comes before a test build |

```text
PP_UPLOAD_STORE_FILE=~/Keys/project-planner/upload.jks
PP_UPLOAD_KEY_ALIAS=upload
PP_UPLOAD_STORE_PASSWORD=
PP_UPLOAD_KEY_PASSWORD=
```

## 2. The next two sittings (about 40 and 15 minutes [Guessing]). Closes 12 lines

| Step | Do this | You should see |
|---|---|---|
| 17 | With your phone, once I say the newest app is on `main` and green: "Before you start" and steps 1 to 35 of the [phone walkthrough](PHONE_WALKTHROUGH.md), in the **test organisation** only | The core flows work and one real notification arrives. Closes 2.14 Q4, 6.3, 6.4 and 7.1 to 7.6 |
| 18 | Tell me: **may a test build go to you and two or three people?** (4.11) | After a yes, you upload it: O6 in the [release guide](RELEASE_GUIDE.md) |
| 19 | The Data safety form: block F, steps 46 to 53, in [OWNER_MORNING.md](OWNER_MORNING.md). Every answer is there | Data safety is done. Closes 4.6 and 4.7 |

## What is left in OWNER_MORNING.md, and why it can wait

- **B, steps 12 and 13 (USB copy, fingerprints):** until the first upload, a lost key is simply made again. Copy it before then.
- **C, steps 20 to 26 (Firebase):** App Check only watches, so testers can sign in without it [Likely]. Do it with the first upload.
- **D (one real notification):** nothing extra. Step 17 covers it.
- **E (Google's questions) and G (the store page):** testers don't need them [Certain]. **The launch does, and F too.** Google checks an app before it goes public: up to seven days for some accounts, sometimes longer [Certain: its help page, 25 Dec]. For 1 January, do them as soon as you can.
