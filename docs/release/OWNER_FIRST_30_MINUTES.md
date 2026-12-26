# Your first 30 minutes

**To keep 1 January possible** (Google's help pages, read on 25 December 2026):

1. **Google's clock.** Its check takes "a few hours or up to seven days (or longer in exceptional cases)", and it advises at least a week [Certain]. A week before 1 January is 25 December, and nobody has tried the app on a phone yet.
2. **Your days.** 25 and 26 December: steps 1 to 19, then blocks E and G. The test build goes up **before** you submit step 19: Google checks a first test build too, up to seven days, unless the app isn't fully set up yet [Certain]. **By 27 December, after your yes and once the account is verified, the public app goes to Google.** That leaves five days, not seven: possible, not promised.
3. **No more code needed** for steps 1 to 16, step 19, E and G: words, answers and pictures are ready in the [listing page](PLAY_STORE_LISTING.md). Step 17 and sending the app wait for me.

**Nothing below sends the app to Google.** If you see something else, stop and tell me the step number. Google moves its menus: pick the nearest name [Likely]. **Keep to yourself** the key file and its password. **Never click** *Enforce*, *Google Analytics*, or a *production*, *open* or *closed* release until I give you its steps.

## 1. Now, at your Mac (about 25 minutes [Guessing])

**First of all: is the company's Play Console account verified?** Google takes no app for review from an account that is not [Certain]. An organisation account needs, says Google:

- the company's **D-U-N-S number** (free, from Dun & Bradstreet; a new one "can take up to 30 days"). Look for it first: an Apple developer account in the company's name was asked for the same number [Likely];
- a government ID, and an official document of the company;
- the company's website, phone number and email, each of which Google checks.

Start that at `https://play.google.com/console`. Steps 8 to 16 need no Play Console and can be done meanwhile. If the account comes too late for 1 January, internal testing lets up to 100 people you choose install the app without the public listing [Likely also before the account is verified; look in Play Console first]; it needs your yes.

Closes 4.2 and half of 4.3, and switches crash reports on. Is the app in Play Console already? Start at step 8.

| Step | Do this | You should see |
|---|---|---|
| 1 | Open `https://play.google.com/console` and sign in with the company's account | Play Console's home |
| 2 | Click **Create app** | A form [Certain] |
| 3 | App name: type `Project Planner` | The name in the box |
| 4 | Package name: type `us.projectplanner.android` | Spelt like that. It can never change |
| 5 | Fill in the rest: **English (United Kingdom)**, **App**, **Free**, your support email | Every box filled in |
| 6 | Read and tick each declaration | A tick beside each |
| 7 | Click **Create app** | The app's dashboard |
| 8 | In Terminal: `ls ~/Keys/project-planner` (looks for a key). If it shows `upload.jks`, go to step 11 | "No such file or directory" |
| 9 | In your password manager, save a new password as "Project Planner Android upload key": 16 or more **letters and numbers only** | It is in the list |
| 10 | `mkdir -p ~/Keys/project-planner && "/Applications/Android Studio.app/Contents/jbr/Contents/Home/bin/keytool" -genkeypair -v -keystore ~/Keys/project-planner/upload.jks -alias upload -keyalg RSA -keysize 2048 -validity 10000` (makes the key). Type the password twice, answer the questions, then `yes` | "Storing" and the file's name |
| 11 | `mkdir -p ~/.gradle && touch ~/.gradle/gradle.properties && open -e ~/.gradle/gradle.properties` (opens your own settings file) | TextEdit, perhaps with an empty page |
| 12 | Paste the four lines below at the end, if they aren't there | Four lines |
| 13 | Type the password after each of the last two `=`, then press Command-S | No line ends in `=` |
| 14 | In your Android project folder: `chmod 600 ~/.gradle/gradle.properties && ./gradlew :app:signingReport` (makes that file private and checks the key). An error under "Variant: release": do step 11 again | "Variant: release", `upload.jks`, `SHA1` |
| 15 | Open `https://console.firebase.google.com/project/project-planner-f986c/crashlytics`. If that isn't the page: **DevOps & Engagement**, **Crashlytics** | The Crashlytics page [Likely] |
| 16 | Choose the Android app. Click **Enable** if it is there | It waits for a first report [Likely] |

```text
PP_UPLOAD_STORE_FILE=~/Keys/project-planner/upload.jks
PP_UPLOAD_KEY_ALIAS=upload
PP_UPLOAD_STORE_PASSWORD=
PP_UPLOAD_KEY_PASSWORD=
```

## 2. Today or tomorrow (about 40 and 15 minutes [Guessing]). Closes 12 lines

| Step | Do this | You should see |
|---|---|---|
| 17 | Once I say the newest app is on `main` and green: "Before you start" and steps 1 to 35 of the [phone walkthrough](PHONE_WALKTHROUGH.md), in the **test organisation** only | It all works, and a real notification arrives. Closes 2.14 Q4, 6.3, 6.4, 7.1 to 7.6 |
| 18 | Tell me: **may a test build go to you and two or three people?** (4.11) | After a yes, you upload it: O6 in the [release guide](RELEASE_GUIDE.md) |
| 19 | The Data safety form: block F, steps 46 to 52, in [OWNER_MORNING.md](OWNER_MORNING.md), then **Save as draft**. Once testers have the build, do step 53 | A draft, then done. Closes 4.6 and 4.7 |

## What is left in OWNER_MORNING.md, and why it can wait

- **B, steps 12 and 13 (USB copy, fingerprints):** before the first upload, a lost key is simply made again. Copy it before then.
- **C, steps 20 to 26 (Firebase):** testers can sign in without it, because App Check only watches [Likely]. Do it with the first upload.
- **D (one real notification):** step 17 covers it. **E and G (Google's questions, the store page):** testers don't need them [Certain]; the launch does, by 26 December.

**One choice:** a first public app appears as soon as Google says yes, perhaps before 1 January [Certain]. To pick the day, Google advises a closed test first: one more check. Both ways are in [PUBLIC_RELEASE_STEPS.md](PUBLIC_RELEASE_STEPS.md). Tell me which.
