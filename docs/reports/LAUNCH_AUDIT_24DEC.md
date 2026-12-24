# Launch checks 7.7 and 5.4 (24 December 2026)

Done by reading the code on branch `launch-audit`. Nothing was tapped on a phone. The new tests have not been run yet,
and no release build of this branch has been made.

| Check | Finished? | Why |
|---|---|---|
| 7.7 Everything waiting on web is hidden cleanly: no dead buttons, no "coming later" | **No** | The dead taps found are fixed, but two things below still show |
| 5.4 No debug logs, test accounts or debug App Check in the release build | **No, not yet** | The code is clean after one fix. The release build must be made again and pass its check |

## 7.7: what was checked

Every tap on Home, Schedule, a job and its tiles, Warnings, Health & Safety, Annual leave, Timesheets, Materials and
Settings: does it do something, and does a greyed-out button say why. Who sees which page was checked against the
written rulebook, not by running it: one command that read the packed rules was refused, and was not tried again.

**Fixed**
1. On a phone with no mail app or browser, these did nothing when tapped. They now say so: the email button on a
   wholesaler's contact, the privacy and terms links on the sign-in page, the same links in the app, and a site audit's
   photo.
2. A deadline's pencil looked ready while offline but did nothing. It is now greyed out, with the reason below it.

**Why the answer is still No**
1. Home's Maintenance card says "Soon" and "Coming in a future update", as on the iPhone (798). You decide: keep or hide.
2. After sign-off, a person's timesheet says "Next: generate your timesheet", then "Use the iPhone or web app for this."
   It waits on a rule (699).

**Also found**
- Quick Add can grey out Full day, AM and PM without a reason. It is rare, and the iPhone does the same (832).
- If the email service refused one address on a materials order, the app still said it went to everybody. It now names
  the address to the sender, as the website does. The saved send record still lists everybody, as on the iPhone, until
  the rulebook has a rule for it (P784). The iPhone doesn't tell the sender; that needs an iOS session (831).
- Other sentences that send people to the iPhone or web app are true, and the page has no button for it: setting a
  job's pin, adding a qualification to the library, and signing off a timesheet whose hours can't be shown.

**What `NoDeadEndsTest` can see:** words that promise something later, routes with no page, and now also empty buttons,
Home tiles with no page, links opened without a message, and photo, file or camera buttons that would stop the app on a
phone with no app for them (there are none).
**What it can't see:** a button whose action was left out by mistake, a greyed-out button with no reason, the
rulebook's own words, and a page that turns away the person who opened it. Those were read by hand. Step 48 of
`docs/release/PHONE_WALKTHROUGH.md` is still to be done on a phone.

## 5.4: what was checked

| What | Clean? |
|---|---|
| Debug App Check in the release build | Yes: Play Integrity only; the debug one is in debug builds only |
| Test accounts or passwords | Yes: none |
| Test servers, developer checks, debug printing | Yes: none |
| Marked as debuggable | Yes: it isn't |
| Personal data in the phone's log | **It wasn't.** Email addresses that were refused were written there. Fixed (830) |
| Personal data in crash reports | Yes: error messages are removed, and no name or id is added |
| Parts other apps can open | Yes: the app's own start page only, plus the Google sign-in and push parts that need it |
| Unencrypted traffic | Yes: not allowed |
| Backups | Yes: off, for the cloud and for a new phone |

The release build's own check (`check-release-manifest`) last passed on the batch before this one, `finish-batch-11`.

## Left to do
1. Run the tests named in the hand-back, then make the release build and let its check pass.
2. Decide on Home's Maintenance card (798).
3. Do step 48 on a phone.
