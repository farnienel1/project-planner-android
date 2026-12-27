# What is not finished on Android (27 December 2026, afternoon)

It comes from the notes kept while the Android app was compared with the iPhone app and the website. **Nobody has tried any of it on a real phone yet.** It replaces the list of 25 December.

A number in brackets is for Claude, so you can skip it. Small differences in looks are left out, and so are faults only the iPhone or the website has.

## What needs you first

1. **Try the app on a real phone** with [PHONE_WALKTHROUGH.md](../release/PHONE_WALKTHROUGH.md). Nobody has done that yet, and most of what is left on the launch checklist waits for it.
2. **Switch on error reports:** step O8 in [RELEASE_GUIDE.md](../release/RELEASE_GUIDE.md). Until then nobody is told when the app crashes.
3. **Publish one function in Firebase:** part B of [FIREBASE_CHECK_25DEC.md](FIREBASE_CHECK_25DEC.md). Until then a cancelled booking may not show on anybody's lock screen.
4. **Google Play:** [OWNER_FIRST_30_MINUTES.md](../release/OWNER_FIRST_30_MINUTES.md), as soon as you can.

## The numbers

| | Screens |
|---|---|
| All screens on the list | 82 |
| ✅ Match the iPhone | **81** (99%) |
| 🟡 Partly done | **1**: error reports, which wait for step 2 above |

✅ means built, tested by the computer and compared with the iPhone. It does not mean tried on a phone.

**In the tables below, "Waits for" says**
- **Website**: the rule must be on the website first. A P number is a request.
- **You, a step**: something only you can do.
- **You: the website chat asks**: the website and the iPhone differ, and that chat puts the question to you. There is nothing to answer here.
- **Nobody**: it is the rule, or it can't be done on Android. It is here so that nobody is surprised.
- **Nobody yet**: small or rare, and not planned before the launch.

# Part 1. What a user would notice

## Read these first: the app lets you carry on and doesn't warn you

The worst come first: things that can't be undone.

| Page | What is wrong | What to do meanwhile | Waits for |
|---|---|---|---|
| Delete user | Somebody whose main company is yours is deleted in every company they work for, and the question before it doesn't say so. It is the same on every app (877) | Ask them first whether they use another company | Nobody yet: taking somebody out of one company only is planned for later |
| Delete user, by a manager | [Rare] When the signal is lost half way, the app can say that nobody was deleted although the account has gone. Their coming bookings then stay on the schedule. It is the same on every app (1276) | Look on Manage users. If they are gone, an admin takes the bookings off | Website, P831 |
| Delete user | [Rare] A staff entry without an email, once linked to the person you delete, can go too although it is somebody else's, with its bookings from today on. It is the same on every app (1020) | Give every staff entry its own email first | Website, P812 (the rest) |
| Edit task | Somebody saving the same task on an iPhone can take off what you just added (154, 669) | Look at the task again after they save | The iPhone app |
| Health & Safety | A talk or RAMS signed without a signal is not counted among the changes waiting to be sent, and Sign Out doesn't warn of it; the same on the iPhone (1222) | Open the app with a signal before you sign out | Nobody yet: both phones together |
| PAYE claims, personal site audits, the company logo | [Rare] If you close the app itself while a photo or file is still going up, that save is lost and nothing tells you (1708) | Wait until it says it is saved | Nobody yet |

## Home, menus and Notifications

| Page | What is missing or different | What to do meanwhile | Waits for |
|---|---|---|---|
| Booking cancelled | [Likely] It is in Notifications, but nothing shows on the lock screen until one website function is published | Open Notifications | You, a step: number 3 at the top |
| The app's icon | No number of unread notices when one arrives while the app is closed (81) | Open the app | Website, P5 |
| Home | An operative's number of projects and small works can be too low, as older bookings aren't counted (1647) | Open Projects: that list is whole | Nobody yet: the website counts recent bookings too |

## My Schedule, bookings and Daily Overview

| Page | What is missing or different | What to do meanwhile | Waits for |
|---|---|---|---|
| My Schedule and My leave | An operative who is on file twice with one email doesn't see what is kept under the second; the same on the iPhone (729) | An admin moves it to the login they use | Website, P721 |
| Edit booking, on Daily Overview | A few bookings can't be moved to another job; the iPhone can't move any (1496) | Delete it and book it again on the other job | Nobody yet |
| Book labour, Schedule booking, Quick Add | A ✓ or Replace you gave also covers a colleague's booking for that person and day that comes in after it, before you save (1781) | Rare. Look at the day after booking over somebody | Website, P964 |
| Schedule booking, sub contractors | Can't be booked without a signal (147) | Wait for a signal | Nobody: the rule |
| Daily Overview | A booking changed without a signal stays where it was until it is sent, with a line that says what will change. A new one is only in the list of changes to send (53) | Wait until it is sent | Nobody: the rule |
| My Schedule | Your own booking made or changed without a signal shows at once, but the hours count it only once it is sent (53) | Wait until it is sent | Nobody: the rule |
| My Schedule | "Add this week to Calendar" may not offer Google Calendar, or may add only some bookings (610) | Check the week in your calendar | You, a step: try it on your phone |
| Book yourself in | When a search finds none of your own jobs it says "No projects or small works assigned to you.", as on the iPhone (270) | Clear the search box | You: the website chat asks |
| Book labour | No AM and PM buttons beside "Full day" (500) | Press "Advanced editor", or move the times | Nobody: the rule |
| Quick add | Full day, AM and PM can be grey without a reason, when the company's hours give no half days; the same on the iPhone (832) | Use Custom | Nobody: rare |
| A job's Scheduling | [Likely] A booking deleted or replaced without a signal may show again for a moment just after it is sent (847) | Wait a moment | Nobody |
| Any new booking | No finish at midnight, unless the booking already ends then (736) | Book it on the iPhone | Nobody: your decision of 24 December |

## Tasks

| Page | What is missing or different | What to do meanwhile | Waits for |
|---|---|---|---|
| Tasks | Nothing can be added or changed without a signal; the iPhone sends it later (154) | Wait for a signal | Nobody: the rule |
| New or Edit task | No box for a note under a checklist line; notes already there are shown (888) | Use the iPhone | Nobody: as on the website |
| A task's files, and a site audit's photos | A few old ones can't be opened; the same on the iPhone (64) | Upload the file again | Nobody: old files |

## Deadlines

| Page | What is missing or different | What to do meanwhile | Waits for |
|---|---|---|---|
| New or Edit deadline | A due date before the start date is refused; the iPhone takes it (600) | Put the dates right | Nobody: the rule, as on the website |
| Notifications of a deadline | After a line manager moves or finishes a deadline, a reminder already planned can still come on the old day. When an admin does it, the old one goes (852) | Look at the deadline itself | You: the website chat asks |

## Jobs, clients and the map

| Page | What is missing or different | What to do meanwhile | Waits for |
|---|---|---|---|
| Site map, and a job's Location | A job whose address has no postcode isn't on the map until it has a pin (689) | On the Site map press "See which", then "Set pin" | Nobody: the iPhone uses Apple's address search |
| New or Edit job | No "Create manager" inside the form (781) | Use Add user first, as on the website | Nobody |
| A job's page | [Rare] A job can go on naming a manager who was deleted; the same on every app (1277) | [Likely] Set the job's manager again | Website, P831 |

## Variations

| Page | What is missing or different | What to do meanwhile | Waits for |
|---|---|---|---|
| Variation Tracker | Moving or renumbering a very old variation can be refused (511) | Open the variation, save it once, then try again | Nobody |

## Health & Safety

| Page | What is missing or different | What to do meanwhile | Waits for |
|---|---|---|---|
| RAMS, documents and talks | Word files are refused: only PDFs and photos up to 10 MB (705) | Save it as a PDF first | Nobody: the rule |

## Timesheets and pay

| Page | What is missing or different | What to do meanwhile | Waits for |
|---|---|---|---|
| My Timesheets | A timesheet signed in a second company can still miss days booked there under an old login, and doesn't say so; the same on the website (730) | An admin checks it for missing days | Nobody yet |
| My Timesheets | An operative who got a new login doesn't see a timesheet kept under the old one while that login still exists; the same on the website (575) | An admin checks before that pay run is signed again | Nobody yet |
| User timesheets, export | A line manager's list can miss a timesheet kept under a deleted login, and doesn't say so (697) | An admin checks the export | Nobody yet: the same everywhere |
| Review Timesheet | No approving, declining or signing off without a signal (152) | Wait for a signal | Nobody: the rule |
| My Timesheets | No hours or total without a signal; the iPhone shows its totals (401) | Wait for a signal | Nobody: a total that is short looks like the pay |
| My Timesheets | Pay runs from before the company joined are listed; the website leaves them out (836) | Ignore them | Website, P783 |
| My Timesheets | After the pay dates changed, two past pay runs that start on the same day open the same timesheet (838) | Look at the dates on it | Nobody: those are the days that were signed |
| User timesheets | A timesheet older than six pay runs that nobody exported shows its dates but no figures (766) | Open it | Nobody |

## Annual leave

| Page | What is missing or different | What to do meanwhile | Waits for |
|---|---|---|---|
| My leave, a person's leave, Team, and Edit user | When the pay record can't be read, the balance counts a whole year's leave and doesn't say so; the same on the iPhone and website. It can be wrong for somebody self-employed, or who changed type this year (30) | Open it again with a signal: it puts itself right | Nobody: the same everywhere |

## People: Manage users, Operatives, Managers, Add user, Edit user

| Page | What is missing or different | What to do meanwhile | Waits for |
|---|---|---|---|
| Edit user | A manager can't set a person's start date, as on the iPhone (740) | An admin does it, or the website | Website, P734 |
| Edit user | After somebody's email is changed, the old address can't be given to a new person at once (1430) | Use another address for the new person | You: the website chat asks |
| My Qualifications | An operative whose staff entry has another email than their login sees their qualifications but can't save a change; the same on every app (1488) | A manager or admin saves it for them | Website, after launch (no request written yet) |

## People who work for more than one company

All rare. Six questions about them wait for you in the website chat, and nothing of those is built.

| Page | What is missing or different | What to do meanwhile | Waits for |
|---|---|---|---|
| Edit user, for somebody whose main company is another one | "Not set" or "Rate not set" until you fill in their pay, mobile, trade and leave for your company. An iPhone that isn't updated shows some of the other company's (1530) | Fill them in once | Nobody: your decision of 26 December for pay, and the rule |
| Edit user, for the same person | No Delete, no VAT and UTR, and no Timesheets switch (877, 1530) | Deactivate them. Their own company's admin does the rest | Nobody: the rule; the website has the switch |
| Clients and Tasks | An admin whose main company is another one is offered Delete client and Delete task, and is then refused; the same on every app (1352) | An admin of your own company does it | Website (no request written yet) |
| Home | Somebody taken out of the company that is open sees their other company, and nothing says why (1393) | Tell them | Nobody: the same everywhere |
| Changes waiting to be sent | They don't say which company they belong to; the same on the iPhone (1395) | Look in the other company | Website (no request written yet) |
| A notice of the other company | Tapped without a signal it can't open, and there is only OK (1190) | Open it from that company's Notifications | Nobody yet: as on the iPhone |
| My profile, leave requests | When their staff entry in your company has another email than their login, My profile does not count their qualifications that run out, and a leave request's notice has the name on their account (1636). Their line manager's phone does remind of them | Look on the Qualifications page | Website (asked on 27 Dec) |

## Company settings

| Page | What is missing or different | What to do meanwhile | Waits for |
|---|---|---|---|
| Organisation settings | Two letters where the logo would be; the iPhone shows three (741) | Save the company's short name, or a logo | Nobody: as on the website |

## The phone itself

| Where | What is missing or different | What to do meanwhile | Waits for |
|---|---|---|---|
| Error reports | Nothing tells you when the app crashes (A78) | Ask your team to say so | You, a step: number 2 at the top |
| A phone with Android 10 | The app has never been tried on one (3) | Use Android 11 or later until then | You, a step: steps 57 and 64 to 70 in [PHONE_WALKTHROUGH.md](../release/PHONE_WALKTHROUGH.md) |
| Camera and file picker | If the phone closes the app behind them, the form comes back as you left it. Not kept: VAT and UTR numbers, a day rate, an employment type, and a form that was being saved (810) | Enter them again. After a save that was cut off, look whether it is there | You, a step: try it on a phone |
| What you did without a signal | It is sent only while the app is open; the same on the iPhone (1225) | Open the app once when the signal is back | Nobody |
| Opening the app on a very weak signal | [Likely] "Opening your organisation…" can stay for about twenty seconds; the same on the iPhone (1225) | Wait | Nobody |
| Any page, when a save or sign-in is refused | The message can be in technical words, such as the database's own; the same on the iPhone (1674) | Try again. If it says the same, send a picture of it to support | Website, P963 |
| Reminders | They go by what the app knew when it was last opened, so one can come for a finished deadline; the same on the iPhone (666) | Open the app now and then | Nobody: the rule |
| Reminders | They may come a few minutes late (668) | Allow for it | Nobody: ringing on the minute needs one more permission from everybody |

## After the launch: found by the code audit of 27 December

None of these gives a wrong figure. They were found by reading the code; nobody has met them yet.

| Page | What is wrong | What to do meanwhile | Waits for |
|---|---|---|---|
| Book labour, Schedule a sub contractor and other booking pages | If Android closes the app in the background, what was picked and not yet saved is gone (1726) | Press Save before leaving the app | Nobody yet |
| Long lists to tick, in a company with more than about 100 people or jobs | Every tick draws the whole list again, so a cheap phone can feel slow (1738) | Type a name in the search first | Nobody yet |
| New client, wholesaler, catalogue item, material line, sub contractor's firm and a few more forms | They don't come back after Android closed the app (1742) | Save before leaving the app | Nobody yet |
| The whole app, right after Android updates its web engine | [Rare] "Couldn't load the rules" can stand over the open app (1761) | Close the app and open it again | Nobody yet |

# Part 2. Nothing is left to answer here

These are settled from the shared rules, the iPhone and the website, as you asked on 25 December, and are not asked again.

**Left as the iPhone or the website has it.** Say so if you want one of them different; it then changes on every app.

| What | How it is on Android |
|---|---|
| Somebody's approved leave is taken away (850) | A line in Notifications, no email: your decision of 26 December for every app |
| A form closed with something typed in it (1183, 1200, 1275) | New and Edit task, My Profile and qualifications ask first; most other forms close, as on the iPhone |
| A notice of your other company, tapped while you type (1392) | That company opens at once and what you typed is gone, as on the iPhone |
| Somebody is off sick (1315) | There is no way to say so, as on the iPhone |
| The photo of a qualification card (1274) | Chosen from the phone's files, not taken in the app, as on the iPhone |
| After you invite somebody (1275) | Manage users stays on Active; the new person is under Pending, as on the iPhone |
| Help & support (1302) | The iPhone's words, some of them out of date |
| The terms page, for somebody who runs two companies (1394) | "I confirm that I am authorised…" stays ticked when the other company is opened from it, as on the iPhone |
| Taking a RAMS back | It goes at once, signed or not, as on the iPhone; a toolbox talk asks first, as on the website |
| The author of a saved site audit (1460) | Can't be typed over, as on the website |
| A labour line of almost no hours on a variation (1050) | Saved as 0 hours, as on the website |
| "Book people" and "Book a sub" on a job (797) | Not there for somebody who may not book, as on the website |
| Leave requests waiting for you (843) | The latest first day of leave on top, as on the website |
| A leave request that can't be declined (1163) | The reason typed is gone, as on the iPhone |
| Add material with only the search box filled in (1184) | Save is grey without a reason, as on the iPhone |
| Sub contractors: search, dates, an empty day, a refused delete (1152) | As on the iPhone |
| Two clashing nights in one run of night work (466) | One in the number at the top, two in the list |
| Somebody's photo | Only an admin can change it |
| "Manage operatives" on Home (205) | Not there, as on the website |
| Moving a deadline (606) | "Moved 4 days from 10 Dec", as on the iPhone |
| The most days of leave a year (879) | 365, as on the website |
| Light or dark mode (83) | Kept for the phone |
