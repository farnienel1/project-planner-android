# What is not finished on Android (25 December 2026)

For the owner. It replaces `NOT_FINISHED_24DEC.md`. Part 1 is every difference a user would notice, page by page. Part 2 is the questions only
you can answer. Read from the code of the app (batch 23 with branch `leave-balance`), the website and the iPhone app; nothing here was tried on a phone.
"Waits for" is as of website version 1.178.0.

A number in brackets is the known issue in `docs/ANDROID_KNOWN_ISSUES.md`. Left out: small differences in looks, and faults only the iPhone or
the website has.

## The numbers

| | Screens |
|---|---|
| All screens on the list | 82 |
| ✅ Match the iPhone | **65** (79%) |
| 🟡 Partly done | **17** |

✅ means built, tested by the computer and compared with the iPhone. **You have not tried any of them on a real phone yet.**

**What the 17 wait for.** Ten of them are being built right now (25 December): their rules came with website version 1.178.0 this morning. Each
still has to be reviewed and tested after that.

| Waits for | How many | Which |
|---|---|---|
| Claude, now | 3 | My Schedule; Managers and Operatives; Qualifications |
| Claude, now; then an answer from you | 4 | My Timesheets; Payment runs; Variations; Site audits |
| Claude, now; then website version 1.179.0 | 1 | Manage users |
| Claude, now; then more website rules **and** an answer from you | 2 | Edit user; Review Timesheet |
| The website's rules only | 1 | Notifications |
| The website's rules **and** an answer from you | 5 | Tasks; Deadlines; Insurance and accreditations; Health & Safety; Company details |
| A step only you can do | 1 | Error reports (switch on Crashlytics in Firebase) |

Website version 1.179.0 is expected this morning too. It brings rules for Tasks, Deadlines, Materials, My Timesheets, Manage users and Edit user, but
the last one only for Manage users.

**In the tables below, "Waits for" says**
- **Claude, now**: the rule is there and the page is being built. **Claude**: nothing is in the way; it still has to be built here.
- **Website**: the rule must be on the website first. A version (1.179.0) means the website chat has it planned; a P number is a request without a version yet.
- **You, question 5**: your answer in part 2. **You, a step**: something only you can do. **You: the website chat asks**: the website and the iPhone
  differ, and that chat puts the question to you.
- **Nobody**: it is the rule, or it can't be done on Android. It is here so that nobody is surprised.

# Part 1. What a user would notice

## Read these first: the app lets you carry on and doesn't warn you

| Page | What is wrong | What to do meanwhile | Waits for |
|---|---|---|---|
| Edit user and Add user, pay rate | "1,250" is saved as £1.25, on the iPhone's Edit user too. A material's quantity is read the same way (150) | Type 1250 | Website, P778 |
| My Timesheets | Somebody who signs their own timesheet can still press Add, Edit and Delete on price work and expenses after it was exported. The save is refused, on the website too (643) | Press "Correct this timesheet" if it is there; if not, ask the office | Website, P661 |
| Review Timesheet | After a sign-off the person's other line managers are not told (152) | Tell them | Claude, now |
| New task | The task isn't yours unless you pick your own name (782) | Pick your own name | You, question 6 |
| Edit task | Somebody saving the same task on an iPhone can take off what you just added (154) | Look at the task again after they save | The iPhone app |
| New site audit | Every audit made on Android can be seen by the operatives on that job (695) | To hide one, make it on the iPhone or website | You, question 1 |
| Site audit PDF | A photo that could not be loaded is a grey box, with no warning (77) | Look through the PDF before you send it | Claude, now |
| Photos in the HEIC format on tasks, deadlines, variations, site audits, Health & Safety, and insurance and sub contractor documents | The place where the photo was taken stays inside the file (75, 76, 78, 669, 705) | Set the phone's camera to save JPEG | Website, P131 |
| Variation, adding a material | Picking a material from the catalogue doesn't change the unit (514) | Check the unit before you save | Claude, now |
| Leave approvals | Somebody whose approved leave is taken away gets a line in Notifications and no email (850) | Tell them yourself | You, question 11 |
| Delete user | The other admins are not told (381) | Tell them | Claude, now |
| Delete user | The question before it doesn't say how many bookings go with the person, as on the website (384, 460) | Look at their bookings first | You: the website chat asks |
| Delete user | Deleting somebody whose main company is yours deletes them in every company they work for. The question before it doesn't say so, on every app (877) | Ask them first whether they use another company | Website, 1.179.0 |
| Delete user | A staff record kept under another email stays on the Operatives or Managers list (380) | On the iPhone, swipe it away in the Operatives list; one on the Managers list has to wait | Claude, now |
| Manage users | Somebody whose main company is another one stays under Active after you deactivate them here (878) | Look on Edit user, which shows it right | Website, 1.179.0 |
| Insurance and accreditations | Two admins changing the same document: the last to save puts back what the other changed (810) | Look at the details again before you save | Website (no request written yet) |
| Quote or order sent | When a supplier's address is refused, the page says so, but the send history still lists that supplier (831) | Check the address and send it again | Website, P784 |

## Home, menus and Notifications

| Page | What is missing or different | What to do meanwhile | Waits for |
|---|---|---|---|
| The app's icon | No number of unread notices when a push arrives while the app is closed (81) | Open the app | Website, P5 |
| Push "booking cancelled" | [Likely] It is in Notifications but no push comes until one website function is published | Open Notifications | You, a step: part B of `FIREBASE_CHECK_25DEC.md` |
| Home and menus | A manager who looks after operatives sees "Operatives" and "Add user"; the iPhone says "Manage operatives" and "Add operative" (205, 530) | Use "Operatives" | Website, P685 for the words; you, question 17, for the button |

## My Schedule, bookings and Daily Overview

| Page | What is missing or different | What to do meanwhile | Waits for |
|---|---|---|---|
| Book yourself in | A search box over the places (270) | Scroll the list | Claude, now |
| My Schedule and Daily Overview | A booking made or changed without a signal changes the day and its totals only once it is sent; until then a line says what will change (53) | Wait until it is sent | Nobody: the rule. The iPhone still changes them at once |
| My Schedule | "Add this week to Calendar" may not offer Google Calendar, or may add only some bookings (610) | Check the week in your calendar | You, a step: try it on your phone |
| My Schedule and My leave | An operative with two people records on one email doesn't see what is filed under the second; the same on the iPhone (729) | An admin moves it to the login they use | Website: still being checked there, no version yet; then you publish its Firestore rules |
| Schedule booking, sub contractors | Can't be booked without a signal (147) | Wait for a signal | Nobody: the rule |
| Book labour | No AM and PM buttons beside "Full day" (500) | Press "Advanced editor", or move the times | Nobody: the rule |
| Quick add | Full day, AM and PM can be grey with no reason beside them, when the company's hours give no half days; the same on the iPhone (832) | Use Custom | Nobody: rare |
| A job's Scheduling | [Likely] A booking deleted or replaced without a signal may show again for a moment just after it is sent (847) | Wait a moment | Nobody |
| Any new booking | No finish at midnight, unless the booking already ends then (736) | Book it on the iPhone | Nobody: your decision of 24 December |

## Tasks

| Page | What is missing or different | What to do meanwhile | Waits for |
|---|---|---|---|
| Tasks | An operative doesn't see their own "Qualification reminders" there (A42) | Look in My Qualifications | Website, 1.179.0 |
| Tasks | "Annual leave approvals" are in no clear order (843) | Look through all of them | You, question 6 |
| Tasks | A remembered filter for a job or person that is gone stays on, so the list can look empty (88) | Clear the filters | Website, 1.179.0 |
| Tasks | Nothing can be added or changed without a signal; the iPhone sends it later (154) | Wait for a signal | Nobody: the rule |
| Tasks | "New task" only on a job's own Tasks page, as on the iPhone; the website has it on both (154) | Open the job | Nobody |
| New or Edit task | No box for a note under a checklist line; notes already there are shown (888) | Use the iPhone | Website (no request written yet) |
| A task's files, and a site audit's photos | A few old ones can't be opened; the same on the iPhone (64) | Upload the file again | Nobody: old files |
| Completing a task | No date and time printed on the proof photo; only the iPhone does that (888) | The task shows when it was completed | Website (no request written yet) |

## Deadlines

| Page | What is missing or different | What to do meanwhile | Waits for |
|---|---|---|---|
| New or Edit deadline | People are one list by name; no "people on this job first" or "Select all live users" (600) | Search for the name | You: the website chat asks |
| New or Edit deadline | Somebody lent from another company can't be picked (600, 10) | Use the iPhone or website | Website, P18 |
| New or Edit deadline | A due date before the start date is refused; the iPhone takes it (600) | Put the dates right | You, question 7 |
| Edit deadline | Two people putting a different file on one deadline: the last one stays, on the website too (601) | Look at the file after saving | Website, 1.179.0 |
| Tasks, deadlines, variations and site audits | A photo over 10 MB is refused, not made smaller (669, 756, 78) | Use a smaller one | A job's site audit: Claude, now. A personal one: you, the website chat asks. The others: website, P92 and P263 |
| Notifications of a deadline | After a deadline moves or is finished, a line already written can still come on the old day; the same on the iPhone (852) | Look at the deadline itself | Nobody: the rule |

## Jobs, clients and the map

| Page | What is missing or different | What to do meanwhile | Waits for |
|---|---|---|---|
| New or Edit job | No "Create manager" inside the form (781) | Use Add user first, as on the website | Nobody |
| Site map, and a job's Location | A job whose address has no postcode isn't on the map until it has a pin (689) | On the Site map press "See which", then "Set pin" | Nobody: the iPhone uses Apple's address search |
| Job types | A deleted job type comes back while a job uses it, or when it is a standard one; the same everywhere (633) | Leave it | Nobody: the rule |

## Materials

| Page | What is missing or different | What to do meanwhile | Waits for |
|---|---|---|---|
| A job's Materials | A very old material saved without a day isn't listed, though it counts as not sent (820) | Open the job's materials on the iPhone | Website, 1.179.0 |

## Variations

| Page | What is missing or different | What to do meanwhile | Waits for |
|---|---|---|---|
| New or Edit variation | The ready-made list of trades (512) | Type the trade | Claude, now |
| New or Edit variation | The question "Merge or add separate" for a trade that is already there (517) | Change the hours on the line that is there | Claude, now |
| New or Edit variation | A material with no quantity is refused; the others save 1 (518) | Type the 1 | Claude, now |
| New or Edit variation | The "Half day" and "Day + 2" buttons (513) | Type the hours | You, question 2 |
| Variation Tracker | Moving or renumbering a very old variation can be refused (511) | Open the variation, save it once, then try again | Nobody |

## Site audits

| Page | What is missing or different | What to do meanwhile | Waits for |
|---|---|---|---|
| Site audit | A saved one can't be changed; only the iPhone can (694) | Use the iPhone | You, question 1 |
| Site audit | No date printed on the photo itself (693) | The audit and its PDF show the day | You, question 1 |
| Site audit | Photos go up full size, so on a weak signal an audit may not finish (693) | It stays on the phone: press "Retry upload" | Claude, now |
| Personal site audit | Can't be saved without a signal, as on the iPhone (78) | Wait for a signal before you press Save | Nobody: the rule |

## Health & Safety

| Page | What is missing or different | What to do meanwhile | Waits for |
|---|---|---|---|
| RAMS | A new RAMS isn't sent out to be signed (706) | Add it on the iPhone | You, question 3 |
| RAMS and documents | A second one with the same title still says version 1; the website counts up (706) | Put the version in the title | Website, P709 |
| RAMS, documents and talks | Word files are refused: only PDFs and photos up to 10 MB (705) | Save it as a PDF first | Nobody: the rule |

## Timesheets and pay

| Page | What is missing or different | What to do meanwhile | Waits for |
|---|---|---|---|
| My Timesheets | Making your own timesheet document ("Generate Timesheet") (699) | Use the iPhone or website; the page says so | Claude, now |
| My Timesheets | The "Line manager adjustments" list (401) | Each changed line shows its old and new amount | Price work and expenses: Claude, now. Its lines for days: you, the website chat asks |
| My Timesheets | No hours or total without a signal; the iPhone shows its totals (401) | Wait for a signal | You, question 10 |
| My Timesheets | Somebody who had another login before can see two saved timesheets for one pay run (819) | Open both to see which is right | Website, 1.179.0 |
| My Timesheets | Pay runs from before the company joined are listed; the website leaves them out (836) | Ignore them | You, question 15 |
| My Timesheets | An operative whose sign-in was replaced doesn't see a timesheet kept under the old one; the same on the iPhone (575, 760) | An admin checks before that pay run is signed again | Website, P750 |
| My Timesheets | Somebody moved from manager to operative during a pay run signs without the site bookings they had before; the same on the iPhone (733) | Have them sign before you change their level | Website, P721; then you publish its Firestore rules |
| My Timesheets | A sheet signed in a second company can miss the days booked there under an old login, and doesn't say so; the same on the website (730) | An admin checks it for missing days | Nobody yet |
| My Timesheets | After the pay dates changed, two past runs that start on the same day open the same sheet (838) | Look at the dates on the sheet | Nobody: those are the days that were signed |
| Review Timesheet | No approving, declining or signing off without a signal (152) | Wait for a signal | Nobody: the rule |
| Review Timesheet | A new amount typed as "£12" or "1,250" is refused (408) | Type 12 or 1250 | Website, P497 |
| Review Timesheet | On an old exported sheet nobody signed off, the total can differ from the website's (152) | Compare with the website | You, question 9 |
| User timesheets | A sheet older than six pay runs that nobody exported shows its dates but no figures (766) | Open the sheet | Nobody |
| User timesheets, export | A line manager's list can miss a sheet kept under a deleted login, and doesn't say so; the same on the iPhone and website (697) | An admin checks the export | Nobody yet: the same everywhere |
| Payment runs | The strip that shows every day of the month is covered, and when a changed payday starts (844) | The page still refuses runs that leave a day out | Claude, now. The sentence about the changed payday: you, the website chat asks |

## Annual leave

| Page | What is missing or different | What to do meanwhile | Waits for |
|---|---|---|---|
| My leave, a person's leave, Team, and Edit user | When the pay record can't be read, the balance counts a whole year's leave and doesn't say so; the same on the iPhone and website. It can be wrong for somebody self-employed, or who changed type this year (30) | Open it again with a signal: it puts itself right | Nobody: the same everywhere |
| My profile, "Your figures" | The card is not shown when the app can't find out whether pay is private, as on a first start without a signal; the iPhone and website show it (97) | Open it again with a signal | Claude: do as they do, as the leave pages do now |

## People: Manage users, Operatives, Managers, Add user, Edit user

| Page | What is missing or different | What to do meanwhile | Waits for |
|---|---|---|---|
| Operatives, Managers, Manage users | No search or filter (251) | Scroll the list | Claude, now |
| Operatives | Nobody can be deleted from this list (910) | Use Manage users or Edit user | You, question 18 |
| Add user | The sign-up email can't be sent again later (685) | Use the iPhone or website | Claude, now |
| Edit user | Somebody's email can't be changed (150) | Use the iPhone or website | Website, P776 |
| Edit user | A new pay rate starts today when the employment type changes in the same save (150) | Save one, then the other | You, question 8 |
| Edit user | A manager can't set a person's start date (740) | An admin does it, or the website | You, question 14 |
| Edit user | Somebody whose main company is another one: pay, VAT and UTR, photo, mobile number and Delete are not there (877) | Their own company's admin does it | Website, 1.179.0 |

## Qualifications

| Page | What is missing or different | What to do meanwhile | Waits for |
|---|---|---|---|
| Organisation Qualifications | The ready-made list, for a company whose own list is empty (659) | Open Qualifications once on the iPhone or website | Claude, now |
| A person's qualifications | "Profile not linked" for somebody whose staff record is under an old login or another email; the iPhone opens it (658) | An admin opens it on the iPhone | You, question 13 |
| A person's qualifications | While private pay is off, a manager can add somebody's first qualification and then be refused at Save (864) | An admin saves the first one | You, question 12 |

## Company settings

| Page | What is missing or different | What to do meanwhile | Waits for |
|---|---|---|---|
| Insurance and accreditations | Share links (33) | Use the iPhone or website | Website, P110, and you, question 4 |
| Company details | After a change of country or address the map still opens at the old place (73) | Make that change on the iPhone or website | You, question 5, then website, P111 |
| Organisation settings | Two letters where the logo would be; the iPhone shows three (741) | Save the company's short name, or a logo | You, question 16 |

## The phone itself

| Where | What is missing or different | What to do meanwhile | Waits for |
|---|---|---|---|
| Reminders | They go by what the app knew when it was last opened, so one can come for a finished deadline; the same on the iPhone (666) | Open the app now and then | Nobody: the rule |
| Reminders | They may come a few minutes late (668) | Allow for it | You, question 21 |
| Camera and file picker | If the phone closes the app behind them, forms come back as you left them, except: VAT and UTR numbers, a day rate or an employment type (kept off the phone on purpose; the page says which to enter again), and a form that was being saved (810) | Enter them again; after a save that was cut off, look whether it is there | You, a step: try it on a phone |
| A phone with Android 10 | The app has never been tried on one, and the computer can't test the shared rules there (3) | Use Android 11 or later until then | You, a step: steps 57 and 64 to 70 in `docs/release/PHONE_WALKTHROUGH.md` |
| Error reports | None reach you when the app crashes (A78) | Nothing for the team to do | You, a step: switch Crashlytics on, O8 in `docs/release/RELEASE_GUIDE.md` |

# Part 2. Questions only you can answer

Sorted by how much each answer finishes. Answer with the number and "yes" to take the recommendation, or say what you want instead. After an
answer the rule goes to the website, and then Android and the iPhone follow it. Until then Android stays as in the fifth column.

**Not asked, because the website and the iPhone already do the same:** the "Maintenance: Soon" card on Home; ready-made qualifications and job
types that come back after they were deleted; deleting somebody in every company; who may write a deadline. **Asked
by the website chat, so not here:** who comes first in the list of people on a deadline; which days "Line manager adjustments" lists; the sentence
about a changed payday; what is asked before a person is deleted; how small a personal audit's photos are made. **Answered
already:** leave booked back to back stays one row for each booking (you, 23 December).

### Each of these holds up a screen

Your answers to questions 1 and 2 finish their screens, once the website has the rule for them and Claude has built it. The others also need website
rules that have no version yet.

| # | Question | Website | iPhone | Android now | I recommend |
|---|---|---|---|---|---|
| 1 | **Site audits,** three answers: (a) who may hide one from operatives, (b) may a saved one be changed, (c) what is printed on the photo? | (a) everybody who adds one; (b) no; (c) "24 Dec 2026, 10:15" in a bar | (a) admins and managers; (b) yes: admins, managers and its author; (c) "24 Dec 2026 10:15:30" in a box | (a) nobody can hide one; (b) no; (c) nothing | (a) admins and managers; (b) yes, the same people as on the iPhone; (c) the website's words, in the company's time |
| 2 | **Variations.** What do "Half day", "Full day" and "Day + 2" stand for? | Always 4, 8 and 10 hours | The company's paid day: 7.5 hours gives 3.75, 7.5 and 9.5 | Only "Full day", the company's paid day | The company's paid day |
| 3 | **Health & Safety,** two answers: (a) does a new RAMS go at once to everybody booked on the job to be signed, (b) is the blank talk template a PDF or an Excel file? | (a) no, it is only saved; (b) Excel | (a) yes; (b) PDF | (a) no; (b) PDF | (a) only when somebody presses "Send", so a wrong file doesn't go to everybody; (b) PDF |
| 4 | **Insurance share links.** What does a link in the list say? | "3 documents · until 18 Dec 2026 · opened 2 times", the computer's time | "Expires 18 Dec 2026, 14:05 · Opened 2 times", the company's time | No links yet | "3 documents · Expires 18 Dec 2026, 14:05 · Opened 2 times", in the company's time |
| 5 | **Company details,** two answers: (a) where is the map centred when the address can't be found, (b) how much of the address is looked up? | (a) where it was; (b) first line, town and postcode | (a) London, or the country's capital; (b) all five lines | It never moves the centre | (a) where it was, and the capital only when there was none; (b) the whole address |
| 6 | **Tasks,** two answers: (a) does a new task start with you on it, (b) in what order do leave requests stand on the Tasks page? | (a) no, you press "Me"; (b) latest first day of leave first | (a) yes, until you switch "Myself" off; (b) newest request first | (a) no, and there is no "Me" button; (b) no clear order | (a) yes, with a button to take yourself off; (b) newest request first |
| 7 | **Deadlines,** two answers: (a) may the due date be before the start date, (b) which trades are offered? | (a) no; (b) its own fixed list | (a) yes; (b) "General" and the company's own trades | (a) no; (b) as the iPhone | (a) no; (b) as the iPhone |
| 8 | **Edit user.** When the pay rate and the employment type change in one save, is the starting day asked for both? | Yes | No: only for the type; the rate starts today | As the iPhone | Yes, both: a rate that starts on the wrong day pays the wrong amount |
| 9 | **Review Timesheet.** An old exported sheet nobody signed off, with a declined £40 expense: does the total leave the £40 out? | Yes | No | No | No: keep the total as it was exported |

### These hold up no screen, but a user would notice

| # | Question | Website | iPhone | Android now | I recommend |
|---|---|---|---|---|---|
| 10 | Without a signal, may My Timesheets show a total that could be missing bookings? | Needs a connection | Yes | No: it shows the bookings, no total | No: a total that is short looks like the pay |
| 11 | Does somebody get an email when a manager takes their approved leave away? | No, only a line in Notifications | Yes, both | No, only the line | Yes, but not when they asked for it to be cancelled themselves |
| 12 | While private pay is off, may a manager who can't change pay add somebody's first qualification? | [Likely] No: refused at Save | Yes; the pay is left out | No: refused at Save | Yes, with the pay left out |
| 13 | Should a staff record under an old login or another email open its qualifications? | No | Yes | No | Yes |
| 14 | May a manager who looks after somebody's leave set that person's start date? | Yes, whoever may edit the person | No, admins only | No, admins only | Yes, as the rulebook already says, but never their own |
| 15 | Should pay runs from before the company joined be left out of My Timesheets? | Yes (its code names your answer of 17 November) | No | No | Yes, everywhere |
| 16 | A company with no short name and no logo, say Sarah James Electrical: two letters or three? | Two ("SJ") | Three ("SJE") | Two | Two |
| 17 | Does a manager who looks after operatives get a "Manage operatives" button on Home? | No, the Operatives page | Yes | No, the Operatives page | No |
| 18 | Can somebody be deleted from the Operatives list itself? | No, on Edit user | Yes, by a swipe | No, on Manage users and Edit user | No: a slip of the finger can't delete anybody |
| 19 | The most days of leave a company may give a year? | 365 | 366 | 365 | 365 |
| 20 | What does moving a deadline say? | "Pushing back 4 days" | "Moved 4 days from 10 Dec" | As the iPhone | The iPhone's: it gives the old day |
| 21 | May the app ask people for the "exact alarms" permission, so reminders ring on the minute? | Not checked | Not needed there | Doesn't ask; they can be a few minutes late | No: one more question to everybody for a few minutes |
| 22 | May a manager who looks after an operative change that person's photo? | Nobody can change another person's | It offers it, but the server refuses it | Admins only | Admins only, and the iPhone hides the button |
| 23 | Book labour on a day that is all paid at a higher rate: does it start with the unpaid break taken off? | Not checked | No: it starts with "No break" | Yes, as the rulebook has it | As the rulebook |
| 24 | Two clashing nights in one run of night work: one warning or two? | Two | One | One in the number at the top, two in the list | One |
| 25 | Is light or dark mode kept for the phone, or for each person and company? | For the browser | For each person and company | For the phone | For the phone |
| 26 | When bank holidays can't be loaded, does a leave page say so? | Not checked | No, it counts without them | Yes, with a notice | Yes |
