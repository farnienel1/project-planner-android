# Sending the public app to Google

Written 25 Dec 2026 from Google's help pages, all read that day (list at the end). **Do nothing here until you have said yes to a public release**: until then your rule is internal testing only (Q121). One step is one press or one command. Where it says **Stop, this needs your yes**, the next press is the one that counts.

What Google's pages say is [Certain]. Nobody here has seen these pages inside your Play Console, so button names are [Likely]: pick the nearest name, and if you see something else, stop and tell me the step number.

## Choose the way first

| | Way 1: straight to the public | Way 2: a closed test first |
|---|---|---|
| When it appears | By itself, as soon as Google approves it. A first public app can't be held | When you press **Publish changes** |
| Google's checks, each "a few hours or up to seven days (or longer in exceptional cases)" | One | Two: the closed test, then the public release [Likely] |
| For 1 January | Send it by 27 December. It may be public some days early | The day is yours, but two checks may not fit before 1 January |

If being public a few days early does no harm, way 1 gives 1 January the better chance [Likely]. People still need an account from their company to sign in.

**Look before you choose:** once the first test build is out, open **Publishing overview** and look for **Turn on managed publishing**. If Google lets you turn it on then, leave it off and tell me: the closed test may not be needed [Guessing].

## What must be true first

| | Who |
|---|---|
| The phone walkthrough is done, and what it found is fixed | You, then me |
| A test build came from Google Play and somebody signed in with it (release guide, O6 steps 1 to 5) | You |
| Blocks E, F and G in [OWNER_MORNING.md](OWNER_MORNING.md) are done | You |
| You have chosen the countries | You |
| The website's supplier list names Crashlytics ([PLAY_DATA_SAFETY.md](PLAY_DATA_SAFETY.md), section 5) | A website chat |
| **Stop, this needs your yes:** the version number is changed (last section), merged, and `main` is green | You say yes, I change it |

## Build the app (both ways)

In Terminal, in your Android project folder.

| Step | Do this | You should see |
|---|---|---|
| 1 | `git switch main && git pull` (fetches the newest app) | "Already up to date" or a list of files |
| 2 | `./gradlew :app:bundleRelease` (builds the signed app; some minutes) | `BUILD SUCCESSFUL`, and no line with "UNSIGNED" |
| 3 | `open app/build/outputs/bundle/release` (opens the folder) | `app-release.aab` |

## Way 1: straight to the public

| Step | Do this | You should see |
|---|---|---|
| 4 | In Play Console, open Project Planner, then **Test and release**, **Production** | A page with tabs |
| 5 | Click the **Countries / regions** tab | No countries yet |
| 6 | Click **Add countries / regions** | A list |
| 7 | Tick the countries you chose | A tick beside each |
| 8 | Click **Save** | Your countries in the tab |
| 9 | Click **Create new release**. If it is grey, open **Dashboard**: it lists what is missing | A page with an upload box |
| 10 | Drag `app-release.aab` into the box | The file, with its number and version |
| 11 | Under **Release notes**, paste the public text from [PLAY_STORE_LISTING.md](PLAY_STORE_LISTING.md), between the two language marks | The text between the marks |
| 12 | Click **Next** | A summary. A warning is fine. A red error isn't: send me its words |
| 13 | **Stop, this needs your yes: "send it to the public".** Not sure? Click **Save as draft**, if it is there, and leave | Nothing has gone to Google |
| 14 | Click **Save** (it may say **Start rollout to production**) | The release is saved, or already in review |
| 15 | Click **Publishing overview** | The release under "Changes not yet sent for review". If it says "in review", go to step 17 |
| 16 | Click **Send for review** | "Changes in review" |
| 17 | Now change **nothing** in Play Console. Google counts its time from your last change, so one more change can put you at the back of the queue | "In review", then an approval |
| 18 | After the approval, on an Android phone that is not in a test, open `https://play.google.com/store/apps/details?id=us.projectplanner.android` | The store page, with **Install** |

If it says **App rejected**: don't send it again. Send me Google's words.

## Way 2: a closed test first, then you choose the day

| Step | Do this | You should see |
|---|---|---|
| 19 | In Play Console: **Test and release**, **Testing**, **Closed testing** | One track that is there already |
| 20 | Click **Manage track** | A page with tabs |
| 21 | Click **Countries / regions**, and add your countries as in steps 6 to 8 | Your countries |
| 22 | Click the **Testers** tab | Your lists of testers |
| 23 | Tick your list | It stays ticked |
| 24 | Type a company email for the testers' feedback | The address |
| 25 | Click **Save changes** | No red message |
| 26 | Click the **Releases** tab, then **Create new release** | A page with an upload box |
| 27 | Drag `app-release.aab` into the box. If this very file was a test build already, click **Add from library** and pick it | The file, with its number and version |
| 28 | Under **Release notes**, paste the test build text from [PLAY_STORE_LISTING.md](PLAY_STORE_LISTING.md), between the two language marks | The text between the marks |
| 29 | Click **Next** | A summary with no red error |
| 30 | **Stop, this needs your yes: "a closed test".** It is more than the internal testing you agreed to | Nothing has gone to Google |
| 31 | Click **Save** (or **Start rollout**) | The release is saved |
| 32 | Click **Publishing overview** | The release under "Changes not yet sent for review" |
| 33 | Click **Send for review** | "Changes in review" |
| 34 | Wait, and change nothing | The closed test is available |
| 35 | In **Publishing overview**, under "Managed publishing status", click **Turn on managed publishing** | A question or a switch |
| 36 | Click **Save** | A green tick and "Managed publishing is turned on". **Without that, stop and tell me: the app would not wait for you** |
| 37 | Do steps 4 to 17, yes included. In step 10 click **Add from library** and pick the build from the closed test | "In review", then the release under "Changes ready to publish". It is not public yet |
| 38 | **Stop, this needs your yes: "make it public now".** Go on only on the day you choose | The release still waits |
| 39 | In **Publishing overview**, click **Publish changes** | A question |
| 40 | Confirm it | Public "within a few minutes", says Google. Check it with step 18 |

- **Testers from the internal test get only the internal build**, not the closed test or the public app, until they leave the internal test. They open the link they joined with and leave there [Likely], then install again.
- The rule of 12 testers for 14 days is for personal accounts made after 13 November 2023. Yours is an organisation account.

## The version number (not changed yet)

**Stop, this needs your yes:** it goes with your yes to the public release.

- **28 Dec: the iPhone is to go out as version 1.1**, build 29 (its own pull request, not merged that day). Look again on the day. Before that:
- **The iPhone app says 1.0** [Certain]: `MARKETING_VERSION = 1.0` and `CURRENT_PROJECT_VERSION = 1`, in all six places of `Project Planner.xcodeproj/project.pbxproj` (`project-planner-ios` at cd9b924, 23 Dec). I can't see what the App Store itself shows.
- **The rule** ([RELEASE_GUIDE.md](RELEASE_GUIDE.md), "Version numbers", Q115): the name takes the iPhone's version at public launch. The number goes up by one before every later upload and is never used twice.

Two lines change, both in `app/build.gradle.kts`:

| Line | Now | For the public release |
|---|---|---|
| 71 | `versionCode = 1` | `versionCode = 2` |
| 73 | `versionName = "0.1.0"` | the iPhone's version that day: `versionName = "1.1"` if it went out as 1.1 (planned 28 Dec) |

- The 2 is right if one test build has gone up. After two it is 3, and so on. If none has, line 71 stays 1.
- The same pull request puts right the two lines under "Version numbers" in RELEASE_GUIDE.md that name today's values, and the note above line 71 of `app/build.gradle.kts`.
- People see it at the foot of the sign-in page, **Settings** and **More**: "v1.1". No test has the old number written in it.

## Google's pages used here (all read 25 Dec 2026)

| Page in Play Console Help | Used for |
|---|---|
| [Prepare and roll out a release](https://support.google.com/googleplay/android-developer/answer/9859348) | Steps 4, 9 to 14, 26 to 31 |
| [Distribute app releases to specific countries and regions](https://support.google.com/googleplay/android-developer/answer/7550024) | Steps 5 to 8, 21 |
| [Control when app changes are reviewed and published](https://support.google.com/googleplay/android-developer/answer/9859654) | How long a check takes, "can't be held", steps 15 to 17 and 32 to 40; that a first test build is checked too |
| [Set up an open, closed, or internal test](https://support.google.com/googleplay/android-developer/answer/9845334) | Steps 19 to 25, who gets which build |
| [Publish your app](https://support.google.com/googleplay/android-developer/answer/9859751) | What "In review" and "App rejected" mean |
