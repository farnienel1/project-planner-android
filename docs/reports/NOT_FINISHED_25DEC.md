# What is not finished on Android (25 December 2026, evening)

It comes from reading the Android app, the iPhone app and the website side by side, after batch 30. **Nothing here was tried on a phone.**

A number in brackets is for Claude, so you can skip it. Small differences in looks are left out, and so are faults only the iPhone or the website has.

## What needs you first

1. **Try the app on a real phone** with `docs/release/PHONE_WALKTHROUGH.md`. Nobody has done that yet, and most of what is left on the launch checklist waits for it.
2. **Switch on error reports:** step O8 in `docs/release/RELEASE_GUIDE.md`. Until then nobody is told when the app crashes.
3. **Publish one function in Firebase:** part B of `docs/reports/FIREBASE_CHECK_25DEC.md`. Until then a cancelled booking may not show on anybody's lock screen.
4. **If you have not yet: publish the website's security rules of version 1.183.0.** Without them the server may refuse a change to a saved site audit, or hiding one.
5. **Google Play**: `docs/release/OWNER_FIRST_30_MINUTES.md`, by about 27 December.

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

# Part 1. What a user would notice

## Read these first: the app lets you carry on and doesn't warn you

The worst come first: money, orders and things that can't be undone.

| Page | What is wrong | What to do meanwhile | Waits for |
|---|---|---|---|
| Quote or order sent | When a supplier's address is refused, the page says so, but the send history still lists that supplier (831) | Check the address and send it again | Website, P784 |
| Delete user | When two people share one email, the other one's record can go too, with their bookings from today on. It is the same on the website and the iPhone (1020) | Give each person their own email first | Website, P812, after launch: the claim on a shared email already stays with the other person |
| Delete user | Somebody whose main company is yours is deleted in every company they work for, and the question before it doesn't say so. It is the same on every app (877) | Ask them first whether they use another company | Nobody yet: taking somebody out of one company only is planned for later |
| Leave approvals | Somebody whose approved leave is taken away gets a line in Notifications and no email (850) | Tell them yourself | Nobody: as on the website |
| My Timesheets | After a timesheet was exported, somebody who signs their own can still press Add, Edit and Delete on price work and expenses. The save is then refused, on the website too (643) | Press "Correct this timesheet" if it is there; if not, ask the office | Website, P661 |
| Photos from a phone that saves HEIC, on tasks, deadlines, variations, personal site audits, Health & Safety, insurance and sub contractor documents | The place where the photo was taken stays inside the file (75, 76, 78, 669, 705) | Set the phone's camera to save JPEG | Website, P131 |
| Edit task | Somebody saving the same task on an iPhone can take off what you just added (154) | Look at the task again after they save | The iPhone app |
| Insurance and accreditations | When two admins change the same document, the last to save puts back what the other changed (810) | Look at the details again before you save | Website (no request written yet) |
| Manage users | Somebody whose main company is another one stays under Active after you deactivate them here (878) | Look on Edit user, which shows it right | You: the website chat asks, after launch |

## Home, menus and Notifications

| Page | What is missing or different | What to do meanwhile | Waits for |
|---|---|---|---|
| Booking cancelled | [Likely] It is in Notifications, but nothing shows on the lock screen until one website function is published | Open Notifications | You, a step: number 3 at the top |
| The app's icon | No number of unread notices when one arrives while the app is closed (81) | Open the app | Website, P5 |
| Home and menus | A manager who looks after operatives sees "Operatives" and "Add user"; the iPhone says "Manage operatives" and "Add operative" (205, 530) | Use "Operatives" | Website, P685 |

## My Schedule, bookings and Daily Overview

| Page | What is missing or different | What to do meanwhile | Waits for |
|---|---|---|---|
| My Schedule and My leave | An operative who is on file twice with one email doesn't see what is kept under the second; the same on the iPhone (729) | An admin moves it to the login they use | Website: still being checked there, no version yet. You then publish its security rules |
| Schedule booking, sub contractors | The same firm confirmed twice for one day is booked twice; the same on the website and the iPhone | Look at that day before you confirm again | You: the website chat asks (P824) |
| Schedule booking, sub contractors | Can't be booked without a signal (147) | Wait for a signal | Nobody: the rule |
| Daily Overview | [Likely] Without a signal it can stay at "Loading…", for example when no manager has a booking (1290) | Wait for a signal | You: the website chat asks (P817) |
| My Schedule and Daily Overview | A booking made without a signal changes the day and its totals only once it is sent; a line says so until then (53). The iPhone changes them at once | Wait until it is sent | Nobody: the rule |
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
| Tasks | "Annual leave approvals" are in no clear order (843) | Look through all of them | Nobody: the same is missing on the website's rules (P790) |
| Tasks | "New task" only on a job's own Tasks page, as on the iPhone; the website has it on both (154) | Open the job | Nobody |
| New or Edit task | No box for a note under a checklist line; notes already there are shown (888) | Use the iPhone | Website (no request written yet) |
| Completing a task | No date and time printed on the proof photo; only the iPhone does that (888) | The task shows when it was completed | Website (no request written yet) |
| A task's files, and a site audit's photos | A few old ones can't be opened; the same on the iPhone (64) | Upload the file again | Nobody: old files |

## Deadlines

| Page | What is missing or different | What to do meanwhile | Waits for |
|---|---|---|---|
| New or Edit deadline | Somebody lent from another company can't be picked (600, 10) | Use the iPhone or website | Website, P18 |
| New or Edit deadline | A due date before the start date is refused; the iPhone takes it (600) | Put the dates right | Nobody: the rule, as on the website |
| Tasks, deadlines, variations and personal site audits | A photo over 10 MB is refused, not made smaller (669, 756, 78) | Use a smaller one | Website, P92 and P263. For a personal site audit, you: the website chat asks |
| Notifications of a deadline | After a deadline moves or is finished, a reminder already planned can still come on the old day; the same on the iPhone (852) | Look at the deadline itself | Nobody: the rule |

## Jobs, clients and the map

| Page | What is missing or different | What to do meanwhile | Waits for |
|---|---|---|---|
| Site map, and a job's Location | A job whose address has no postcode isn't on the map until it has a pin (689) | On the Site map press "See which", then "Set pin" | Nobody: the iPhone uses Apple's address search |
| New or Edit job | No "Create manager" inside the form (781) | Use Add user first, as on the website | Nobody |
| Job types | A deleted job type comes back while a job uses it, or when it is a standard one; the same everywhere (633) | Leave it | Nobody: the rule |

## Variations

| Page | What is missing or different | What to do meanwhile | Waits for |
|---|---|---|---|
| Variation Tracker | Moving or renumbering a very old variation can be refused (511) | Open the variation, save it once, then try again | Nobody |

## Site audits

| Page | What is missing or different | What to do meanwhile | Waits for |
|---|---|---|---|
| Personal site audit | Can't be saved without a signal, as on the iPhone (78) | Wait for a signal before you press Save | Nobody: the rule |

## Health & Safety

| Page | What is missing or different | What to do meanwhile | Waits for |
|---|---|---|---|
| RAMS, documents and talks | Word files are refused: only PDFs and photos up to 10 MB (705) | Save it as a PDF first | Nobody: the rule |

## Timesheets and pay

| Page | What is missing or different | What to do meanwhile | Waits for |
|---|---|---|---|
| My Timesheets | A timesheet signed in a second company can miss the days booked there under an old login, and doesn't say so; the same on the website (730) | An admin checks it for missing days | Nobody yet |
| My Timesheets | An operative who got a new login doesn't see a timesheet kept under the old one; the same on the iPhone (575, 760) | An admin checks before that pay run is signed again | Website, P750 |
| User timesheets, export | A line manager's list can miss a timesheet kept under a deleted login, and doesn't say so (697) | An admin checks the export | Nobody yet: the same everywhere |
| Review Timesheet | On an old exported timesheet nobody signed off, the total can differ from the website's (152) | Compare with the website | Nobody: the total stays as it was exported |
| Review Timesheet | No approving, declining or signing off without a signal (152) | Wait for a signal | Nobody: the rule |
| My Timesheets | No hours or total without a signal; the iPhone shows its totals (401) | Wait for a signal | Nobody: a total that is short looks like the pay |
| My Timesheets | The "Line manager adjustments" list leaves out a day your line manager changed or declined; price work and expenses are in it (401) | Each changed line shows its old and new amount | You: the website chat asks |
| My Timesheets | Pay runs from before the company joined are listed; the website leaves them out (836) | Ignore them | Website, P783 |
| My Timesheets | After the pay dates changed, two past pay runs that start on the same day open the same timesheet (838) | Look at the dates on it | Nobody: those are the days that were signed |
| User timesheets | A timesheet older than six pay runs that nobody exported shows its dates but no figures (766) | Open it | Nobody |
| Payment runs | A payday still to change reads "Changes to day 25 from 26 Nov.", as on the iPhone; the website says "Changes to the 25th from 26 Nov." (844) | Nothing: the day is the same | You: the website chat asks |

## Annual leave

| Page | What is missing or different | What to do meanwhile | Waits for |
|---|---|---|---|
| My leave, a person's leave, Team, and Edit user | When the pay record can't be read, the balance counts a whole year's leave and doesn't say so; the same on the iPhone and website. It can be wrong for somebody self-employed, or who changed type this year (30) | Open it again with a signal: it puts itself right | Nobody: the same everywhere |

## People: Manage users, Operatives, Managers, Add user, Edit user

| Page | What is missing or different | What to do meanwhile | Waits for |
|---|---|---|---|
| Edit user | A manager can't set a person's start date (740) | An admin does it, or the website | Website, P734 |
| Edit user, for somebody whose main company is another one | The photo and mobile number can't be changed, and there is no Delete (877) | Their own company's admin does it | Nobody: the rule |
| Edit user, for somebody whose main company is another one | VAT and UTR are not there; the website and the iPhone show them, but refuse the save (877) | Their own company's admin does it | You: the website chat asks, after launch |


## Company settings

| Page | What is missing or different | What to do meanwhile | Waits for |
|---|---|---|---|
| Organisation settings | Two letters where the logo would be; the iPhone shows three (741) | Save the company's short name, or a logo | Nobody: as on the website |

## The phone itself

| Where | What is missing or different | What to do meanwhile | Waits for |
|---|---|---|---|
| Error reports | Nothing tells you when the app crashes (A78) | Ask your team to say so | You, a step: number 2 at the top |
| A phone with Android 10 | The app has never been tried on one (3) | Use Android 11 or later until then | You, a step: steps 57 and 64 to 70 in `docs/release/PHONE_WALKTHROUGH.md` |
| Camera and file picker | If the phone closes the app behind them, the form comes back as you left it. Not kept: VAT and UTR numbers, a day rate, an employment type, and a form that was being saved (810) | Enter them again. After a save that was cut off, look whether it is there | You, a step: try it on a phone |
| Reminders | They go by what the app knew when it was last opened, so one can come for a finished deadline; the same on the iPhone (666) | Open the app now and then | Nobody: the rule |
| Reminders | They may come a few minutes late (668) | Allow for it | Nobody: ringing on the minute needs one more permission from everybody |

# Part 2. Nothing is left to answer here

On 25 December you said: "You know the rulebook. Ios and web app setup. Follow this and crack on with all answers". So the open questions are settled from
the shared rules, the iPhone and the website, and are not asked again.

**Built since:** share links, "Send for signatures", the company map, qualifications of an old login, a first qualification by a manager, both starting days on
Edit user, and a message over the app when a quote or order fails after you left the page.

**Left as the iPhone or the website has it.** Say so if you want one of them different; it then changes on every app.

| What | How it is on Android |
|---|---|
| Somebody's approved leave is taken away | A line in Notifications, no email, as on the website |
| A form closed with something typed in it (1183) | New and Edit task ask "Discard changes?"; other forms close, as on the iPhone |
| The Weekly report's files (1172) | Share only, as on the iPhone |
| A leave request that can't be declined (1163) | The reason typed is gone, as on the iPhone |
| Add material with only the search box filled in (1184) | Save is grey without a reason, as on the iPhone |
| Sub contractors: search, dates, an empty day, a refused delete (1152) | As on the iPhone |
| Two clashing nights in one run of night work | One in the number at the top, two in the list |
| Somebody's photo | Only an admin can change it |
| "Manage operatives" on Home | Not there, as on the website |
| Moving a deadline | "Moved 4 days from 10 Dec", as on the iPhone |
| The most days of leave a year | 365, as on the website |
| Light or dark mode | Kept for the phone |
| Trades on a deadline | "General" and the company's own trades, as on the iPhone |
| The blank talk template | A PDF, as on the iPhone |
