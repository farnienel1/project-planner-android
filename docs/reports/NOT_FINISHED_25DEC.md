# What is not finished on Android (25 December 2026)

Part 1 is what you or your team would notice, page by page. Part 2 is the questions only you can answer.

It comes from reading the Android app, the iPhone app and the website side by side. Nothing here was tried on a phone.

A number in brackets is for Claude, so you can skip it. Small differences in looks are left out, and so are faults only the iPhone or the website has.

## What needs you first

1. **Try the app on a real phone** with `docs/release/PHONE_WALKTHROUGH.md`. Nobody has done that yet.
2. **Switch on error reports:** step O8 in `docs/release/RELEASE_GUIDE.md`. Until then nobody is told when the app crashes.
3. **Publish one function in Firebase:** part B of `docs/reports/FIREBASE_CHECK_25DEC.md`. Until then a cancelled booking may not show on anybody's lock screen.
4. **Answer the first group of questions in part 2.** Start with 8 and 27: one is about paying the right amount, the other about orders that never went.

## The numbers

| | Screens |
|---|---|
| All screens on the list | 82 |
| ✅ Match the iPhone | **69** (84%) |
| 🟡 Partly done | **13** |

✅ means built, tested by the computer and compared with the iPhone.

**What the 13 wait for.** The three apps share one set of rules, and a new rule is always written on the website's side first. Everything the
newest version allows (1.179.0, of this morning) is built here.

| Waits for | How many | Which |
|---|---|---|
| An answer from you | 1 | Qualifications |
| The website's rules only | 3 | Variations, Site audits, Notifications |
| The website's rules **and** an answer from you | 8 | My Timesheets, Edit user, Review Timesheet, Tasks, Deadlines, Insurance and accreditations, Health & Safety, Company details |
| A step only you can do | 1 | Error reports |

Three more website versions are planned for these. What is in them may still change.
- **1.181.0** is being made, with nine of the things you have answered. It should finish Variations and bring one of the three rules Site audits waits for.
- **The version after it** brings the other two for Site audits. You then publish its security rules in Firebase before it works.
- **The one after that** is for Insurance and accreditations, Health & Safety, Edit user and Company details. It needs your answers to 3, 4 and 5 first.

**In the tables below, "Waits for" says**
- **Claude**: nothing is in the way; it still has to be built here.
- **Website**: the rule must be on the website first. A version (1.181.0) means the website chat is making it; a P number is a request without a version yet.
- **Website, a later version**: you have answered it, and it comes after 1.181.0.
- **You, question 5**: your answer in part 2.
- **You, a step**: something only you can do.
- **You: the website chat asks**: the website and the iPhone differ, and that chat puts the question to you. There is nothing to answer here.
- **Nobody**: it is the rule, or it can't be done on Android. It is here so that nobody is surprised.

# Part 1. What a user would notice

## Read these first: the app lets you carry on and doesn't warn you

The worst come first: money, orders and things that can't be undone.

| Page | What is wrong | What to do meanwhile | Waits for |
|---|---|---|---|
| Edit user and Add user, pay rate | "1,250" is saved as £1.25, on the iPhone's Edit user too. A material's quantity is read the same way (150) | Type 1250 | Website, 1.181.0 |
| Quote or order | If it fails after you have left the page, nothing tells you; the same on the iPhone and the website (1182) | Stay on the page until it says that it was sent | You, question 27 |
| Quote or order sent | When a supplier's address is refused, the page says so, but the send history still lists that supplier (831) | Check the address and send it again | Website, P784 |
| Delete user | When two people share one email, the other one's record can go too, with their bookings from today on. It is the same on the website and the iPhone (1020) | Give each person their own email first | Website, P812 |
| Delete user | Somebody whose main company is yours is deleted in every company they work for, and the question before it doesn't say so. It is the same on every app (877) | Ask them first whether they use another company | Nobody yet: taking somebody out of one company only is planned for later |
| Delete user | The question before it doesn't say how many bookings go with the person, as on the website (384, 460) | Look at their bookings first | Website, 1.181.0 |
| Leave approvals | Somebody whose approved leave is taken away gets a line in Notifications and no email (850) | Tell them yourself | You, question 11 |
| Review Timesheet | After you sign, the person's other line managers are not told (152) | Tell them | Website, 1.181.0 |
| My Timesheets | After a timesheet was exported, somebody who signs their own can still press Add, Edit and Delete on price work and expenses. The save is then refused, on the website too (643) | Press "Correct this timesheet" if it is there; if not, ask the office | Website, P661 |
| New site audit | Every audit made on Android can be seen by the operatives on that job (695) | To hide one, make it on the iPhone or website | Website, a later version |
| Photos from a phone that saves HEIC, on tasks, deadlines, variations, personal site audits, Health & Safety, insurance and sub contractor documents | The place where the photo was taken stays inside the file (75, 76, 78, 669, 705) | Set the phone's camera to save JPEG | Website, P131 |
| Edit task | Somebody saving the same task on an iPhone can take off what you just added (154) | Look at the task again after they save | The iPhone app |
| Insurance and accreditations | When two admins change the same document, the last to save puts back what the other changed (810) | Look at the details again before you save | Website (no request written yet) |
| New task | The task isn't yours unless you pick your own name (782) | Pick your own name | Website, 1.181.0 |
| Manage users | Somebody whose main company is another one stays under Active after you deactivate them here (878) | Look on Edit user, which shows it right | You: the website chat asks, after launch |

## Home, menus and Notifications

| Page | What is missing or different | What to do meanwhile | Waits for |
|---|---|---|---|
| Booking cancelled | [Likely] It is in Notifications, but nothing shows on the lock screen until one website function is published | Open Notifications | You, a step: number 3 at the top |
| "Line manager update" about somebody's leave | A tap opens the signed timesheets instead of Annual leave; the same on the iPhone (1320) | Open Annual leave yourself | Website, P830 |
| The app's icon | No number of unread notices when one arrives while the app is closed (81) | Open the app | Website, P5 |
| Home and menus | A manager who looks after operatives sees "Operatives" and "Add user"; the iPhone says "Manage operatives" and "Add operative" (205, 530) | Use "Operatives" | Website, P685 for the words; you, question 17, for the button |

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
| Tasks | "Annual leave approvals" are in no clear order (843) | Look through all of them | You, question 6 |
| Tasks | "New task" only on a job's own Tasks page, as on the iPhone; the website has it on both (154) | Open the job | Nobody |
| New or Edit task | No box for a note under a checklist line; notes already there are shown (888) | Use the iPhone | Website (no request written yet) |
| Completing a task | No date and time printed on the proof photo; only the iPhone does that (888) | The task shows when it was completed | Website (no request written yet) |
| A task's files, and a site audit's photos | A few old ones can't be opened; the same on the iPhone (64) | Upload the file again | Nobody: old files |

## Deadlines

| Page | What is missing or different | What to do meanwhile | Waits for |
|---|---|---|---|
| New or Edit deadline | People are one list by name; no "people on this job first" or "Select all live users" (600) | Search for the name | Website, 1.181.0 |
| New or Edit deadline | Somebody lent from another company can't be picked (600, 10) | Use the iPhone or website | Website, P18 |
| New or Edit deadline | A due date before the start date is refused; the iPhone takes it (600) | Put the dates right | You, question 7a |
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
| New or Edit variation | The "Half day" and "Day + 2" buttons (513) | Type the hours | Website, 1.181.0 |
| Variation Tracker | Moving or renumbering a very old variation can be refused (511) | Open the variation, save it once, then try again | Nobody |

## Site audits

| Page | What is missing or different | What to do meanwhile | Waits for |
|---|---|---|---|
| Site audit | A saved one can't be changed; only the iPhone can (694) | Use the iPhone | Website, a later version |
| Site audit | No date printed on the photo itself (693) | The audit and its PDF show the day | Website, 1.181.0 |
| Personal site audit | Can't be saved without a signal, as on the iPhone (78) | Wait for a signal before you press Save | Nobody: the rule |

## Health & Safety

| Page | What is missing or different | What to do meanwhile | Waits for |
|---|---|---|---|
| RAMS | A new RAMS isn't sent out to be signed (706) | Add it on the iPhone | You, question 3a |
| RAMS and documents | A second one with the same title still says version 1; the website counts up (706) | Put the version in the title | Website, P709 |
| RAMS, documents and talks | Word files are refused: only PDFs and photos up to 10 MB (705) | Save it as a PDF first | Nobody: the rule |

## Timesheets and pay

| Page | What is missing or different | What to do meanwhile | Waits for |
|---|---|---|---|
| My Timesheets | A timesheet signed in a second company can miss the days booked there under an old login, and doesn't say so; the same on the website (730) | An admin checks it for missing days | Nobody yet |
| My Timesheets | Somebody moved from manager to operative during a pay run signs without the site bookings they had before; the same on the iPhone (733) | Have them sign before you change their level | Website, P721. You then publish its security rules |
| My Timesheets | An operative who got a new login doesn't see a timesheet kept under the old one; the same on the iPhone (575, 760) | An admin checks before that pay run is signed again | Website, P750 |
| User timesheets, export | A line manager's list can miss a timesheet kept under a deleted login, and doesn't say so (697) | An admin checks the export | Nobody yet: the same everywhere |
| Review Timesheet | On an old exported timesheet nobody signed off, the total can differ from the website's (152) | Compare with the website | You, question 9 |
| Review Timesheet | A new amount typed as "£12" or "1,250" is refused (408) | Type 12 or 1250 | Website, 1.181.0 |
| Review Timesheet | No approving, declining or signing off without a signal (152) | Wait for a signal | Nobody: the rule |
| My Timesheets | No hours or total without a signal; the iPhone shows its totals (401) | Wait for a signal | You, question 10 |
| My Timesheets | "Generate Timesheet" can be grey after something changed, with nothing under it to say why (699) | Read the card at the top: it says whose turn it is | Website, 1.181.0 |
| My Timesheets | The "Line manager adjustments" list leaves out a day your line manager changed or declined; price work and expenses are in it (401) | Each changed line shows its old and new amount | You: the website chat asks |
| My Timesheets | Pay runs from before the company joined are listed; the website leaves them out (836) | Ignore them | Website, P783 |
| My Timesheets | After the pay dates changed, two past pay runs that start on the same day open the same timesheet (838) | Look at the dates on it | Nobody: those are the days that were signed |
| User timesheets | A timesheet older than six pay runs that nobody exported shows its dates but no figures (766) | Open it | Nobody |
| Payment runs | A payday still to change reads "Changes to day 25 from 26 Nov.", as on the iPhone; the website says "Changes to the 25th from 26 Nov." (844) | Nothing: the day is the same | You: the website chat asks |

## Annual leave

| Page | What is missing or different | What to do meanwhile | Waits for |
|---|---|---|---|
| My leave, a person's leave, Team, and Edit user | When the pay record can't be read, the balance counts a whole year's leave and doesn't say so; the same on the iPhone and website. It can be wrong for somebody self-employed, or who changed type this year (30) | Open it again with a signal: it puts itself right | Nobody: the same everywhere |
| My profile, "Your figures" | The card is not shown when the app can't find out whether pay is private, as on a first start without a signal; the iPhone and website show it (97) | Open it again with a signal | Claude: do as they do, as the leave pages do now |

## People: Manage users, Operatives, Managers, Add user, Edit user

| Page | What is missing or different | What to do meanwhile | Waits for |
|---|---|---|---|
| Edit user | When the employment type changes in the same save, a new pay rate starts today (150) | Save one, then the other | You, question 8 |
| Edit user | Somebody's email can't be changed (150) | Use the iPhone or website | Website, P776 |
| Edit user | A manager can't set a person's start date (740) | An admin does it, or the website | Website, P734 |
| Edit user, for somebody whose main company is another one | Their pay isn't shown and can't be changed here (877) | Use the website or iPhone while private pay is on; with it off, their own company's admin does it | Website, 1.181.0. Changing it with private pay off, nobody: the rule |
| Edit user, for somebody whose main company is another one | The photo and mobile number can't be changed, and there is no Delete (877) | Their own company's admin does it | Nobody: the rule |
| Edit user, for somebody whose main company is another one | VAT and UTR are not there; the website and the iPhone show them, but refuse the save (877) | Their own company's admin does it | You: the website chat asks, after launch |

## Qualifications

| Page | What is missing or different | What to do meanwhile | Waits for |
|---|---|---|---|
| A person's qualifications | "Profile not linked" for somebody whose record is under an old login or another email; the iPhone opens it (658) | An admin opens it on the iPhone | You, question 13 |
| A person's qualifications | While private pay is off, a manager can fill in somebody's first qualification and then be refused at Save (864) | An admin saves the first one | You, question 12 |

## Company settings

| Page | What is missing or different | What to do meanwhile | Waits for |
|---|---|---|---|
| Insurance and accreditations | Share links (33) | Use the iPhone or website | You, question 4, then website, P110 |
| Company details | After a change of country or address the map still opens at the old place (73) | Make that change on the iPhone or website | You, question 5, then website, P111 |
| Organisation settings | Two letters where the logo would be; the iPhone shows three (741) | Save the company's short name, or a logo | You, question 16 |

## The phone itself

| Where | What is missing or different | What to do meanwhile | Waits for |
|---|---|---|---|
| Error reports | Nothing tells you when the app crashes (A78) | Ask your team to say so | You, a step: number 2 at the top |
| A phone with Android 10 | The app has never been tried on one (3) | Use Android 11 or later until then | You, a step: steps 57 and 64 to 70 in `docs/release/PHONE_WALKTHROUGH.md` |
| Camera and file picker | If the phone closes the app behind them, the form comes back as you left it. Not kept: VAT and UTR numbers, a day rate, an employment type, and a form that was being saved (810) | Enter them again. After a save that was cut off, look whether it is there | You, a step: try it on a phone |
| Reminders | They go by what the app knew when it was last opened, so one can come for a finished deadline; the same on the iPhone (666) | Open the app now and then | Nobody: the rule |
| Reminders | They may come a few minutes late (668) | Allow for it | You, question 21 |

# Part 2. Questions only you can answer

**How to answer:** give the number and "yes" to take the recommendation, or say what you want instead. Until then Android stays as under "Android now".

After an answer the rule goes to the website, and then Android and the iPhone follow it. Some numbers are missing because those questions are closed; the
others keep their number, so an answer always means the same question.

## Answer these first

Question 8 can pay somebody the wrong amount, and 27 can hide that an order never went. Each of the others holds up a screen: 12 and 13 are all that
Qualifications waits for.

| # | Question | Website | iPhone | Android now | I recommend |
|---|---|---|---|---|---|
| 8 | **Edit user.** When the pay rate and the employment type change in one save, is the starting day asked for both? | Yes | No: only for the type; the rate starts today | As the iPhone | Yes, both |
| 27 | **Quote or order.** It fails after you have left the page: does the app still tell you? (1182) | No, though its button says "Sending…" | [Likely] No; the buttons only go grey | No; the buttons only go grey | Yes: "Sending…" on the button, and a message with the job's name on whatever page is open |
| 12 | **Qualifications.** While private pay is off, may a manager who can't change pay add somebody's first one? | [Likely] No: refused at Save | Yes; the pay is left out | No: refused at Save | Yes, with the pay left out |
| 13 | **Qualifications.** Should they open for somebody whose record is under an old login or another email? | No | Yes | No | Yes |
| 10 | **My Timesheets.** Without a signal, may it show a total that could be missing bookings? | Needs a connection | Yes | No: it shows the bookings, no total | No: a total that is short looks like the pay |
| 9 | **Review Timesheet.** An old exported timesheet nobody signed off has a declined £40 expense: does the total leave the £40 out? | Yes | No | No | No: keep the total as it was exported |
| 3a | **Health & Safety.** Does a new RAMS go at once to everybody booked on the job to be signed? | No, it is only saved | Yes | No | Only when somebody presses "Send", so a wrong file doesn't go to everybody |
| 3b | **Health & Safety.** Is the blank talk template a PDF or an Excel file? | Excel | PDF | PDF | PDF |
| 4 | **Insurance share links.** What does a link in the list say? | "3 documents · until 18 Dec 2026 · opened 2 times", the computer's time | "Expires 18 Dec 2026, 14:05 · Opened 2 times", the company's time | No links yet | "3 documents · Expires 18 Dec 2026, 14:05 · Opened 2 times", in the company's time |
| 5a | **Company details.** Where is the map centred when the address can't be found? | Where it was | London, or the country's capital | It never moves | Where it was, and the capital only when there was none |
| 5b | **Company details.** How much of the address is looked up? | First line, town and postcode | All five lines | Nothing | The whole address |
| 6 | **Tasks.** In what order do leave requests stand on the Tasks page? | Latest first day of leave first | Newest request first | No clear order | Newest request first |
| 7a | **Deadlines.** May the due date be before the start date? | No | Yes | No | No |
| 7b | **Deadlines.** Which trades are offered? | Its own fixed list | "General" and the company's own trades | As the iPhone | As the iPhone |

The rules for 3, 4 and 5 are planned together, two website versions after 1.181.0. The others have no version yet.

## These hold up no screen

| # | Question | Website | iPhone | Android now | I recommend |
|---|---|---|---|---|---|
| 11 | Does somebody get an email when a manager takes their approved leave away? | No, only a line in Notifications | Yes, both | No, only the line | Yes, but not when they asked for it to be cancelled themselves |
| 23 | **Book labour** on a day that is all paid at a higher rate: does it start with the unpaid break taken off? | Not checked | No: it starts with "No break" | Yes, as the shared rule has it | Yes |
| 28 | Does a form ask "Discard changes?" before it closes with something typed in it? (1183) | For a task, for completing one and for a site audit; not for deadlines or materials | Not for tasks, deadlines or materials | For New and Edit task only | Yes: completing a task first, because its photos are lost, then deadlines and materials |
| 30 | **Weekly report.** Do its Excel and PDF get an "Open" button beside Share? (1172) | It downloads them, so they open | Share only, but its share list can also show or save the file | Share only, and only to send it on | Yes, on Android: today you must send the report to yourself to look at it |
| 29 | A leave request can't be declined, say without a signal: does the reason you typed stay? (1163) | No | No | No | Yes: the box closes only once the decline is saved |
| 32 | **Add material.** Only the search box is filled in and Save is grey: does a line say why? (1184) | It has a box for the name, and says when that is empty | No | No | Yes: "Pick an item or use it as a custom item" |
| 31a | **Sub contractors.** What does a search that finds nothing say? (1152) | "No sub contractors yet" | The same | The same | "No matches" |
| 31b | **Sub contractors.** Do the dates stay when you pick the firm after them? | Yes | No, only today is left | As the iPhone | Yes |
| 31c | **Sub contractors.** What does an empty day in a firm's row open? | Nothing | The booking page, without that firm or day | As the iPhone | The booking page with that firm and day |
| 31d | **Sub contractors.** Is a refused delete of a firm's booking said in words? | Yes | No, only a buzz | As the iPhone | Yes |
| 24 | Two clashing nights in one run of night work: one warning or two? | Two | One | One in the number at the top, two in the list | One |
| 22 | May a manager who looks after an operative change that person's photo? | Nobody can change another person's | It offers it, but the save is refused | Admins only | Admins only, and the iPhone hides the button |
| 17 | Does a manager who looks after operatives get a "Manage operatives" button on Home? | No, the Operatives page | Yes | No, the Operatives page | No |
| 20 | What does moving a deadline say? | "Pushing back 4 days" | "Moved 4 days from 10 Dec" | As the iPhone | The iPhone's: it gives the old day |
| 19 | The most days of leave a company may give a year? | 365 | 366 | 365 | 365 |
| 21 | May the app ask people for one more permission, so that reminders ring on the minute? | Not checked | Not needed there | Doesn't ask; they can be a few minutes late | No: one more question to everybody for a few minutes |
| 16 | A company with no short name and no logo, say Sarah James Electrical: two letters or three? | Two ("SJ") | Three ("SJE") | Two | Two |
| 25 | Is light or dark mode kept for the phone, or for each person and company? | For the browser | For each person and company | For the phone | For the phone |

## The website chat asks you these itself

Nothing to answer here.
- What Daily Overview shows without a signal.
- Whether a firm booked twice for the same day and hours is booked once.
- Whose record counts when two accounts share one email.
- Which days "Line manager adjustments" lists.
- How a changed payday is written.
- How small a personal site audit's photos are made.
- What Book yourself in says when a search finds none of your jobs.
- Which remembered filters go by themselves on Tasks.
- Whether an admin may set their own start date.
- After launch: how somebody who works for two companies shows on Manage users.

## You have answered these

Nothing to do for you. The website gets the rule first, then Claude builds it here.

| What you answered | Page | Android until then | Comes with |
|---|---|---|---|
| How a typed "1,250" or "£12" is read (P778, P497) | Add user, Edit user, Review Timesheet | "1,250" is saved as £1.25 on Add user and Edit user, and refused on Review Timesheet | 1.181.0 |
| What is asked before a person is deleted (P483) | Edit user, Manage users, Operatives | The website's question, with nothing about bookings | 1.181.0 |
| Whether the notice to a person's other line managers opens the timesheet (P671) | Review Timesheet | They get no notice from Android | 1.181.0 |
| What stands under a grey "Generate Timesheet" after a change (P765) | My Timesheets | Nothing | 1.181.0 |
| What "Half day", "Full day" and "Day + 2" stand for (P592) | New and Edit variation | Only "Full day", the company's paid day | 1.181.0 |
| Whether a new task starts with you on it (P767) | New task | It doesn't, and there is no "Me" button | 1.181.0 |
| Who comes first in the list of people, and "Select all live users" (P631, P632) | New and Edit deadline | One list by name | 1.181.0 |
| What "Resend sign-up email" sends (P694) | Edit user, Manage users | The same invitation again, as the website | 1.181.0 |
| What is printed on a site audit photo (P700) | Site audits | Nothing | 1.181.0 |
| Who may hide a site audit from operatives (P701) | Site audits | Nobody | A later version |
| Who may change a saved site audit (P702) | Site audits | Nobody | A later version |
| Pay runs from before the company joined are left out (P783). The website notes it as your request of 17 November | My Timesheets | They are listed | No version yet |
| Who sets a person's start date: whoever manages their leave, never the person (P734) | Edit user | Admins only | No version yet |

## Closed, so not asked

- Questions 1, 2, 14 and 15 are answered: they are in the table above.
- Question 18 is done: somebody can be deleted from the Operatives list, with a long press and a question first.
- Question 26 is done: when bank holidays can't be loaded, the leave pages say nothing of it, as on the website and the iPhone.
- Question 33 needs no answer: 12.25 days of leave reads 12.3 on Android and the website, which is right. Only the iPhone changes (1141).
- The website and the iPhone already agree on these: the "Maintenance: Soon" card on Home, standard qualifications and job types that come back after they were deleted, and who may write a deadline.
- Your answer of 23 December stands: leave booked back to back stays one row for each booking.
- Your answer of 24 December stands: a manager booked twice for the same time and place stays booked twice until a person deletes one.
