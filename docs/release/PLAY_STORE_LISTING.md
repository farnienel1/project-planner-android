# Google Play listing: the words (draft)

**DRAFT for the owner to approve.** Nothing here has been sent to Google Play. Written 24 Dec 2026 from the app as it is
on branch `finish-batch-10` (rulebook 1.167.0). It names only what the app does today; the table at the end says where
each claim comes from. Prices and the free trial are left out, because the app sells nothing and has no billing link
(your decision of 8 Dec). The word counts and pictures were checked on 25 Dec 2026 against Google's help pages, and the claims
against [NOT_FINISHED_27DEC.md](../reports/NOT_FINISHED_27DEC.md): one was too wide ("When the signal drops") and is put right.

The icon and the banner are in `docs/release/play/`. Phone screenshots: `docs/release/play/screenshots/` (six). They are
the app's own pages, drawn by our test tool with a made-up company and people, not taken on a phone. You may replace them
with ones from your phone; use the test company, never real people.

Paste each block as it stands into Play Console: **Grow users**, **Store presence**, **Store listings** [Likely: Google
renames its menus].

## App name (Play allows 30 characters)

```text
Project Planner
```

The same name as on the phone and on the website.

## Short description (Play allows 80 characters)

```text
Scheduling, timesheets, materials and health & safety for contractors
```

## Full description (Play allows 4000 characters)

```text
Project Planner keeps a contractor's jobs, people and paperwork in one place. Use it on site on your Android phone, with the same information your team sees on iPhone and on the web.

You need a Project Planner account from your company to sign in. Admins, managers and operatives each see what they need for their role.

SCHEDULING
• Book operatives, managers and sub contractors onto projects and small works
• Full day, morning, afternoon or your own hours, with overtime
• Told before you save if somebody is already booked or on leave
• See who is where today, and who has no work booked, on Daily Overview
• See your own week in My Schedule, and share it to your calendar

WARNINGS
• Double bookings, bookings that clash with annual leave, and unbooked people
• Qualifications that have run out or are about to
• Dismiss a warning, or approve a double booking for the weekly report

TIMESHEETS AND PAY
• Timesheets are filled in from your bookings
• Sign your own timesheet on your phone; your line manager checks it and signs it off
• Add price work and expenses, with photos or files as evidence
• Send overtime for approval, and approve or decline it
• Export signed timesheets by email, or share them as a PDF

MATERIALS
• Add what a job needs from your company's catalogue
• Send the list to a wholesaler as a quote or an order by email, or share it on WhatsApp
• Keep the history of what was sent for each job

HEALTH AND SAFETY
• More than 500 toolbox talks, and your company's own
• Issue a talk, sign it on your phone and see who still has to sign
• Keep RAMS and other safety documents with the job
• Do a site audit with photos and share it as a PDF

JOBS
• Projects and small works with their dates, progress, managers and location
• Tasks, with photos as proof of work
• Deadlines on a list or a six week timeline
• Variations, with an Excel export

PEOPLE AND LEAVE
• Ask for annual leave, and see your balance and the bank holidays
• Approve or decline your team's requests
• Keep qualifications, expiry dates and certificates for each person

REPORTS
• A weekly report as a PDF or an Excel file

WHEN THE SIGNAL DROPS
Bookings of your own people, leave requests, toolbox talk signatures and a job's new site audit are kept on your phone and sent when you are back online. Other changes, such as tasks or signing off a timesheet, need a connection, and the app tells you so.

ON YOUR PHONE
• Notifications about your bookings, leave and timesheets, which you can turn on or off
• Reminders for deadlines, qualifications and timesheets
• An app lock that uses your fingerprint, face or PIN
• Light and dark mode

You can delete your account in the app, under Settings.

Needs Android 10 or later.
```

## Alt text (one line for each picture, at most 140 characters)

| Picture | Paste this |
|---|---|
| `icon-512.png` | Project Planner app icon |
| `feature-1024x500.png` | The name Project Planner beside three rising bars and a tick |
| `1-home.png` | Home page with today's active projects, tasks due, people on site and warnings |
| `2-my-schedule.png` | My Schedule with one person's bookings for the week |
| `3-daily-overview.png` | Daily Overview showing who is booked on each job today |
| `4-job.png` | One project with its details and the pages that belong to it |
| `5-timesheet.png` | A timesheet with the job, hours and pay for each day |
| `6-warnings.png` | Warnings about double bookings, leave clashes and unbooked people |

## Every other box Google asks for

Checked on 25 Dec 2026 against Google's help pages. "Ready" means there is nothing left to write.

| Box | Paste or choose | State |
|---|---|---|
| Privacy policy | `https://projectplanner.us/privacy` | Ready |
| Category (**Grow users**, **Store presence**, **Store settings**) | **App**, **Business** | Ready |
| Tags (same page; at most five) | Pick only what plainly fits from the list Google suggests | Yours: the list is only in Play Console |
| Contact email (needed; everybody can see it) | A company address, not your own | Yours |
| Website (Google recommends one) | `https://projectplanner.us` | Ready |
| Phone number | Leave it empty: it isn't needed, and everybody could see it | Ready |
| Sign-in details: name, email, password | The reviewer's account. The password goes in that box and nowhere else | Yours |
| Sign-in details: any other instructions | The text below | Ready |
| Content rating: email | A company address. The rating body writes to it | Yours |
| Content rating: answers | The table below | Ready, but the wording of the questions is [Guessing] |
| Target audience, ads, advertising ID, news, government, financial, health | Block E of [OWNER_MORNING.md](OWNER_MORNING.md) | Ready |
| Data safety | Block F of [OWNER_MORNING.md](OWNER_MORNING.md) | Ready |
| Release notes (500 characters) | The two texts below | Ready |
| Countries, for the public release only | Which countries may install the app? | **Missing: your decision** |

**Sign-in details, any other instructions:**

```text
Project Planner is used inside companies. A company makes its people's accounts on our website, so the app has no sign-up. Tap Sign In and use the email and password given here. No code or second step is needed. If customer terms appear, tick the boxes and continue. If the app offers to lock itself with a fingerprint, tap Not now. The account is a manager in a test company with made-up people and jobs. Nothing is sold in the app.
```

Google checks through this account, so until the app is public: keep the password the same, keep the account, and **keep the test
organisation's subscription running**. If it lapses, the app shows only a message to renew, and Google can refuse an app it can't get into.
Google asks to see everything in the app, and a manager can't open the admin pages. You may add an admin of the test organisation as a
second set of details: Google takes up to five.

**Release notes, test build:**

```text
First test build of Project Planner for Android. Please use it as you would in a normal week, and tell us about anything that looks wrong or is hard to find.
```

**Release notes, public release:**

```text
The first version of Project Planner for Android: bookings and your own schedule, warnings, timesheets, annual leave, materials, toolbox talks and other safety paperwork, tasks and site audits.
```

## Content rating answers

The questions are only in Play Console, so the words here may differ [Guessing]. The facts about the app are [Certain]. If a question isn't
here, stop and send me its words. Choose the kind of app that is a tool for work: not a game, and not a social or messaging app.

| If it asks | Answer | Why |
|---|---|---|
| Violence, blood, fear, sex, nudity, gambling, strong language | **No** | None is shown |
| Does it mention drugs, alcohol or violence at all? | **Yes, if it asks about a mention.** No, if it asks whether the app shows, sells or encourages them | Two of the toolbox talks teach safety: "Drugs & Alcohol" and "Violence, Aggression & Respect for People" |
| Can people share words, photos or files with other people? | **Yes** | People in one company see each other's tasks, notes, photos and files. Google says this must be declared |
| With whom? | Only people in the same company, who were invited | Nobody can join by themselves |
| Can people report something? | **Yes, a file**: press and hold it, **Report a problem with this file** | It goes to the company's admins |
| Can people block somebody? Is it checked before others see it? | **No** to both | An admin can take away somebody's access instead |
| Does it show a person's place to other people? | **No** | The app never reads where the phone is. The map shows the jobs. A photo is sent without the place it was taken |
| Can people buy anything in the app? | **No** | Nothing is sold |
| Is it a web browser, a search engine or a news app? | **No** | |

## The files against Google's limits (measured 25 Dec 2026)

| File | What Google allows | Ours | |
|---|---|---|---|
| App name | 30 characters | 15 | Fits |
| Short description | 80 characters; no full stop after a single sentence | 69 | Fits |
| Full description | 4000 characters | About 2720 | Fits |
| `icon-512.png` | 512 x 512, 32-bit PNG, at most 1024 KB | 512 x 512, 32-bit PNG, 20 KB | Fits |
| `feature-1024x500.png` | 1024 x 500, JPEG or 24-bit PNG with no see-through parts | 1024 x 500, 24-bit PNG, 49 KB | Fits |
| Six screenshots | 2 to 8; JPEG or 24-bit PNG with no see-through parts; each side 320 to 3840; at most 8 MB; 9:16 or 16:9 shapes | 1236 x 2472 (1:2), 24-bit PNG, 197 to 402 KB | Fits, apart from the shape: see below |

One thing our pictures don't do: Google shows an app in its large "recommended" rows only when it has four or more pictures of
exactly 9:16 (1080 x 1920 or larger). Ours are 1:2. That matters only after the public launch, and can wait.

**Can you use the six pictures now? Yes.** They were drawn from the app's own pages on 24 December. Some sizes and corners have changed a
little since [Likely], and you can change a picture at any time, so don't wait for new ones.

**The shape:** Google's page asks for 9:16 or 16:9, and ours are a little taller (1:2). Its limit is 2.3 times as tall as wide, so ours (2 times) fit [Certain].
If Play Console refuses them, stop and tell me: I draw them again at 1080 x 1920.

## Questions for the owner

1. Are the name and the words right? Change anything you like.
2. "Export signed timesheets by email", overtime and the weekly report are for managers and admins only. The text says
   once that each role sees what it needs. Is that enough?

## Left out, because the app does not do it yet

| Not named | Why |
|---|---|
| A map of all jobs | Built since this page was written (A44), not tried on a real phone yet. Add it to the text after that trial |
| Share links for insurance documents | Built since this page was written, not tried on a real phone yet. Add them to the text after that trial |
| Making an account in the app | Accounts start from the company's invitation, on the website |
| A number on the app's icon for new notices | Needs a Cloud Function change (A14, P5) |

## Where each claim comes from

Rows of `docs/ANDROID_PARITY_CHECKLIST.md`, with the newest text in `docs/rows/`. "Built" means in the app and tested
by its own tests. Most rows have not been tried on a real phone yet, so check this page again after that trial.

| Section | Rows |
|---|---|
| Scheduling | A26 to A33 |
| Warnings | A34 |
| Timesheets and pay | A65 to A69 |
| Materials | A48 to A51 |
| Health and safety | A53, A54; the number of talks is 568 (web `lib/canonical/toolboxTalkLibrary.test.ts` :27) |
| Jobs | A37, A39, A40, A42, A43, A52 |
| People and leave | A56, A59, A61, A62 |
| Reports | A35 |
| When the signal drops | A81; the rulebook's `OFFLINE_ACTIONS` (`booking.create`, `annual_leave.request`, `health_safety.sign_toolbox_talk`, `site_audit.submit`) |
| On your phone | A15, A19, A77, A6, A20 |
| Delete your account | A22; the public page is `/account/delete` on the website |
| Your calendar | A27; known issue 610: nobody has tried it on a phone. Step 7 of the phone walkthrough does. If it fails, take ", and share it to your calendar" out |
| Android 10 | `app/build.gradle.kts`, `minSdk = 29` |
