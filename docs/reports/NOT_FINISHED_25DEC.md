# What is not finished on Android (25 December 2026)

For the owner. It replaces `NOT_FINISHED_24DEC.md`. Part 1 is every difference a user would notice, page by page. Part 2 is the questions only
you can answer. Read from the code of the app (batch 24), the website and the iPhone app; nothing here was tried on a phone.
"Waits for" is as of website version 1.179.0, which came this morning after batch 24 was built.

A number in brackets is the known issue in `docs/ANDROID_KNOWN_ISSUES.md`. Left out: small differences in looks, and faults only the iPhone or
the website has.

## The numbers

| | Screens |
|---|---|
| All screens on the list | 82 |
| ✅ Match the iPhone | **68** (83%) |
| 🟡 Partly done | **14** |

✅ means built, tested by the computer and compared with the iPhone. **You have not tried any of them on a real phone yet.**

**What the 14 wait for.** Website version 1.178.0 brought the rules for ten screens this morning (25 December). My Schedule, Payment runs, and
Managers and Operatives are finished with it; the other seven have everything it allows. That new work still has to go through its tests.

| Waits for | How many | Which |
|---|---|---|
| An answer from you | 1 | Qualifications |
| The website's rules only | 4 | Variations (version 1.181.0); Site audits (1.181.0 and a later version); Notifications; Manage users |
| The website's rules **and** an answer from you | 8 | My Timesheets; Edit user; Review Timesheet; Tasks; Deadlines; Insurance and accreditations; Health & Safety; Company details |
| A step only you can do | 1 | Error reports (switch on Crashlytics in Firebase) |

Two more website versions bring parts of these:
- **1.179.0** is on the website since this morning and is built here in the next batch: parts of Tasks, Deadlines, Materials, My Timesheets and Edit user.
- **1.181.0** is being made: nine of the eleven things you have answered, listed at the start of part 2. It should have the last rule
  Variations waits for, and one of the three Site audits waits for. The other two come with a later website version.

**In the tables below, "Waits for" says**
- **Claude**: nothing is in the way; it still has to be built here. "Claude, 1.179.0": the website has the rule since this morning, and the next batch
  brings it.
- **Website**: the rule must be on the website first. A version (1.181.0) means the website chat is making it; a P number is a request without a version yet.
  "A later version": you have answered it, and it comes after 1.181.0.
- **You, question 5**: your answer in part 2. **You, a step**: something only you can do. **You: the website chat asks**: the website and the iPhone
  differ, and that chat puts the question to you.
- **Nobody**: it is the rule, or it can't be done on Android. It is here so that nobody is surprised.

# Part 1. What a user would notice

## Read these first: the app lets you carry on and doesn't warn you

| Page | What is wrong | What to do meanwhile | Waits for |
|---|---|---|---|
| Edit user and Add user, pay rate | "1,250" is saved as £1.25, on the iPhone's Edit user too. A material's quantity is read the same way (150) | Type 1250 | Website, 1.181.0 |
| My Timesheets | Somebody who signs their own timesheet can still press Add, Edit and Delete on price work and expenses after it was exported. The save is refused, on the website too (643) | Press "Correct this timesheet" if it is there; if not, ask the office | Website, P661 |
| Review Timesheet | After a sign-off the person's other line managers are not told (152) | Tell them | Website, 1.181.0 |
| New task | The task isn't yours unless you pick your own name (782) | Pick your own name | Website, 1.181.0 |
| Edit task | Somebody saving the same task on an iPhone can take off what you just added (154) | Look at the task again after they save | The iPhone app |
| New site audit | Every audit made on Android can be seen by the operatives on that job (695) | To hide one, make it on the iPhone or website | Website, a later version |
| Photos in the HEIC format on tasks, deadlines, variations, personal site audits, Health & Safety, and insurance and sub contractor documents | The place where the photo was taken stays inside the file (75, 76, 78, 669, 705) | Set the phone's camera to save JPEG | Website, P131 |
| Leave approvals | Somebody whose approved leave is taken away gets a line in Notifications and no email (850) | Tell them yourself | You, question 11 |
| Delete user | The question before it doesn't say how many bookings go with the person, as on the website (384, 460) | Look at their bookings first | Website, 1.181.0 |
| Delete user | When two people share one email, the other one's staff record can go too, with their bookings from today on; the same on the website and the iPhone (1020) | Give each person their own email first | Website, P812 |
| Delete user | Deleting somebody whose main company is yours deletes them in every company they work for. The question before it doesn't say so, on every app (877) | Ask them first whether they use another company | Nobody yet: taking somebody out of one company only is planned for later, on every app |
| Manage users | Somebody whose main company is another one stays under Active after you deactivate them here (878) | Look on Edit user, which shows it right | You: the website chat asks, after launch |
| Insurance and accreditations | Two admins changing the same document: the last to save puts back what the other changed (810) | Look at the details again before you save | Website (no request written yet) |
| Quote or order | If it fails after you have left the page, nothing tells you; the same on the iPhone and the website (1182) | Stay on the page until it says that it was sent | You, question 27 |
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
| Book yourself in | When a search finds none of your own jobs it says "No projects or small works assigned to you.", as on the iPhone (270) | Clear the search box | You: the website chat asks |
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
| Tasks | An operative doesn't see their own "Qualification reminders" there (A42) | Look in My Qualifications | Claude, 1.179.0 |
| Tasks | "Annual leave approvals" are in no clear order (843) | Look through all of them | You, question 6 |
| Tasks | A remembered filter for a job or person that is gone stays on, so the list can look empty (88) | Clear the filters | Claude, 1.179.0 |
| Tasks | Nothing can be added or changed without a signal; the iPhone sends it later (154) | Wait for a signal | Nobody: the rule |
| Tasks | "New task" only on a job's own Tasks page, as on the iPhone; the website has it on both (154) | Open the job | Nobody |
| New or Edit task | No box for a note under a checklist line; notes already there are shown (888) | Use the iPhone | Website (no request written yet) |
| A task's files, and a site audit's photos | A few old ones can't be opened; the same on the iPhone (64) | Upload the file again | Nobody: old files |
| Completing a task | No date and time printed on the proof photo; only the iPhone does that (888) | The task shows when it was completed | Website (no request written yet) |

## Deadlines

| Page | What is missing or different | What to do meanwhile | Waits for |
|---|---|---|---|
| New or Edit deadline | People are one list by name; no "people on this job first" or "Select all live users" (600) | Search for the name | Website, 1.181.0 |
| New or Edit deadline | Somebody lent from another company can't be picked (600, 10) | Use the iPhone or website | Website, P18 |
| New or Edit deadline | A due date before the start date is refused; the iPhone takes it (600) | Put the dates right | You, question 7 |
| Edit deadline | Two people putting a different file on one deadline: the last one stays without a word; the website says so first since 1.179.0 (601) | Look at the file after saving | Claude, 1.179.0 |
| Tasks, deadlines, variations and personal site audits | A photo over 10 MB is refused, not made smaller (669, 756, 78) | Use a smaller one | A personal site audit: you, the website chat asks. The others: website, P92 and P263 |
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
| A job's Materials | A very old material saved without a day isn't listed, though it counts as not sent (820) | Open the job's materials on the iPhone | Claude, 1.179.0 |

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
| RAMS | A new RAMS isn't sent out to be signed (706) | Add it on the iPhone | You, question 3 |
| RAMS and documents | A second one with the same title still says version 1; the website counts up (706) | Put the version in the title | Website, P709 |
| RAMS, documents and talks | Word files are refused: only PDFs and photos up to 10 MB (705) | Save it as a PDF first | Nobody: the rule |

## Timesheets and pay

| Page | What is missing or different | What to do meanwhile | Waits for |
|---|---|---|---|
| My Timesheets | When something changed after you signed, nothing under the grey "Generate Timesheet" says why it is grey (699) | Read the card at the top: it says whose turn it is | Website, 1.181.0 |
| My Timesheets | The "Line manager adjustments" list is not there when your line manager changed or declined a day; for price work and expenses it is (401) | Each changed line shows its old and new amount | You: the website chat asks |
| My Timesheets | No hours or total without a signal; the iPhone shows its totals (401) | Wait for a signal | You, question 10 |
| My Timesheets | Pay runs from before the company joined are listed; the website leaves them out (836) | Ignore them | You, question 15 |
| My Timesheets | An operative whose sign-in was replaced doesn't see a timesheet kept under the old one; the same on the iPhone (575, 760) | An admin checks before that pay run is signed again | Website, P750 |
| My Timesheets | Somebody moved from manager to operative during a pay run signs without the site bookings they had before; the same on the iPhone (733) | Have them sign before you change their level | Website, P721; then you publish its Firestore rules |
| My Timesheets | A sheet signed in a second company can miss the days booked there under an old login, and doesn't say so; the same on the website (730) | An admin checks it for missing days | Nobody yet |
| My Timesheets | After the pay dates changed, two past runs that start on the same day open the same sheet (838) | Look at the dates on the sheet | Nobody: those are the days that were signed |
| Review Timesheet | No approving, declining or signing off without a signal (152) | Wait for a signal | Nobody: the rule |
| Review Timesheet | A new amount typed as "£12" or "1,250" is refused (408) | Type 12 or 1250 | Website, 1.181.0 |
| Review Timesheet | On an old exported sheet nobody signed off, the total can differ from the website's (152) | Compare with the website | You, question 9 |
| User timesheets | A sheet older than six pay runs that nobody exported shows its dates but no figures (766) | Open the sheet | Nobody |
| User timesheets, export | A line manager's list can miss a sheet kept under a deleted login, and doesn't say so; the same on the iPhone and website (697) | An admin checks the export | Nobody yet: the same everywhere |
| Payment runs | A payday still to change reads "Changes to day 25 from 26 Nov.", as on the iPhone; the website says "Changes to the 25th from 26 Nov." (844) | Nothing: the day is the same | You: the website chat asks |

## Annual leave

| Page | What is missing or different | What to do meanwhile | Waits for |
|---|---|---|---|
| My leave, a person's leave, Team, and Edit user | When the pay record can't be read, the balance counts a whole year's leave and doesn't say so; the same on the iPhone and website. It can be wrong for somebody self-employed, or who changed type this year (30) | Open it again with a signal: it puts itself right | Nobody: the same everywhere |
| My profile, "Your figures" | The card is not shown when the app can't find out whether pay is private, as on a first start without a signal; the iPhone and website show it (97) | Open it again with a signal | Claude: do as they do, as the leave pages do now |

## People: Manage users, Operatives, Managers, Add user, Edit user

| Page | What is missing or different | What to do meanwhile | Waits for |
|---|---|---|---|
| Edit user | Somebody's email can't be changed (150) | Use the iPhone or website | Website, P776 |
| Edit user | A new pay rate starts today when the employment type changes in the same save (150) | Save one, then the other | You, question 8 |
| Edit user | A manager can't set a person's start date (740) | An admin does it, or the website | You, question 14 |
| Edit user | Somebody whose main company is another one: pay can't be changed here (877) | Their own company's admin does it | Claude, 1.179.0, for a company with private pay on; with it off, nobody: the rule |
| Edit user | Somebody whose main company is another one: the photo and mobile number can't be changed, there is no Delete, and nothing says why (877) | Their own company's admin does it | Nobody: the rule since 1.179.0. Its words ("Change this in Sam's own company."): Claude, 1.179.0 |
| Edit user | Somebody whose main company is another one: VAT and UTR are not there; on the website and the iPhone they are, but the server refuses them (877) | Their own company's admin does it | You: the website chat asks, after launch |

## Qualifications

| Page | What is missing or different | What to do meanwhile | Waits for |
|---|---|---|---|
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

## You have answered these: nine come with 1.181.0, two with a later website version

Nothing to do for you. The website gets the rule first, then Claude builds it here. Until then Android stays as in the last column.

| What you answered | Page | Android until then |
|---|---|---|
| How a typed "1,250" or "£12" is read (P778, P497) | Add user, Edit user, Review Timesheet | "1,250" is saved as £1.25 on Add user and Edit user, and refused on Review Timesheet |
| What "Half day", "Full day" and "Day + 2" stand for (P592) | New and Edit variation | Only "Full day", the company's paid day |
| Whether a new task starts with you on it (P767) | New task | It doesn't, and there is no "Me" button |
| What is printed on a site audit photo (P700) | Site audits | Nothing |
| Who may hide a site audit from operatives (P701): with a later website version | Site audits | Nobody |
| Who may change a saved site audit (P702): with a later website version | Site audits | Nobody |
| Who comes first in the list of people, and "Select all live users" (P631, P632) | New and Edit deadline | One list by name |
| What "Resend sign-up email" sends (P694) | Edit user, Manage users | The same invitation again, as the website |
| What is asked before a person is deleted (P483) | Edit user, Manage users, Operatives | The website's question, with nothing about bookings |
| Whether the notice to a person's other line managers opens the timesheet (P671) | Review Timesheet | They get no notice from Android |
| What stands under a grey "Generate Timesheet" after a change (P765) | My Timesheets | Nothing |

## Still to answer

Sorted by how much each answer finishes. Answer with the number and "yes" to take the recommendation, or say what you want instead. After an
answer the rule goes to the website, and then Android and the iPhone follow it. Until then Android stays as in the fifth column.

**Not asked, because the website and the iPhone already do the same:** the "Maintenance: Soon" card on Home; ready-made qualifications and job
types that come back after they were deleted; deleting somebody in every company; who may write a deadline. **Asked
by the website chat, so not here:** which days "Line manager adjustments" lists; the sentence about a changed payday; how small a personal audit's
photos are made; what Book yourself in says when a search finds none of your jobs; which remembered filters go by themselves on Tasks; and after
launch, how somebody who works for two companies shows on Manage users. **Answered
already:** questions 1 and 2 and the first half of question 6, with the others in the table above; leave booked back to back stays one row for each
booking (you, 23 December); a manager booked twice for exactly the same time and place stays booked twice until a person deletes one (you, 24 December).
The iPhone used to delete the older one by itself; since 25 December its code shows both and deletes neither, as the website and Android do, and
people get that with the next iPhone version [Likely]. Question 18 is gone: the rulebook lets somebody be deleted from the Operatives list, so
Android has it there now, with a long press and a question first.
Question 26 is gone: when bank holidays can't be loaded, My Schedule and a person's leave pages say nothing of it: done as the website and the iPhone.

### Each of these holds up a screen

After your answer each of these still needs a website rule, and none of those has a version yet.

| # | Question | Website | iPhone | Android now | I recommend |
|---|---|---|---|---|---|
| 3 | **Health & Safety,** two answers: (a) does a new RAMS go at once to everybody booked on the job to be signed, (b) is the blank talk template a PDF or an Excel file? | (a) no, it is only saved; (b) Excel | (a) yes; (b) PDF | (a) no; (b) PDF | (a) only when somebody presses "Send", so a wrong file doesn't go to everybody; (b) PDF |
| 4 | **Insurance share links.** What does a link in the list say? | "3 documents · until 18 Dec 2026 · opened 2 times", the computer's time | "Expires 18 Dec 2026, 14:05 · Opened 2 times", the company's time | No links yet | "3 documents · Expires 18 Dec 2026, 14:05 · Opened 2 times", in the company's time |
| 5 | **Company details,** two answers: (a) where is the map centred when the address can't be found, (b) how much of the address is looked up? | (a) where it was; (b) first line, town and postcode | (a) London, or the country's capital; (b) all five lines | It never moves the centre | (a) where it was, and the capital only when there was none; (b) the whole address |
| 6 | **Tasks.** In what order do leave requests stand on the Tasks page? | Latest first day of leave first | Newest request first | No clear order | Newest request first |
| 7 | **Deadlines,** two answers: (a) may the due date be before the start date, (b) which trades are offered? | (a) no; (b) its own fixed list | (a) yes; (b) "General" and the company's own trades | (a) no; (b) as the iPhone | (a) no; (b) as the iPhone |
| 8 | **Edit user.** When the pay rate and the employment type change in one save, is the starting day asked for both? | Yes | No: only for the type; the rate starts today | As the iPhone | Yes, both: a rate that starts on the wrong day pays the wrong amount |
| 9 | **Review Timesheet.** An old exported sheet nobody signed off, with a declined £40 expense: does the total leave the £40 out? | Yes | No | No | No: keep the total as it was exported |

### A user would notice these too

Two screens stay "partly done" until these are answered, because Android doesn't do there what the iPhone does: Qualifications (12 and 13)
and My Timesheets (10). The others hold up no screen.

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
| 19 | The most days of leave a company may give a year? | 365 | 366 | 365 | 365 |
| 20 | What does moving a deadline say? | "Pushing back 4 days" | "Moved 4 days from 10 Dec" | As the iPhone | The iPhone's: it gives the old day |
| 21 | May the app ask people for the "exact alarms" permission, so reminders ring on the minute? | Not checked | Not needed there | Doesn't ask; they can be a few minutes late | No: one more question to everybody for a few minutes |
| 22 | May a manager who looks after an operative change that person's photo? | Nobody can change another person's | It offers it, but the server refuses it | Admins only | Admins only, and the iPhone hides the button |
| 23 | Book labour on a day that is all paid at a higher rate: does it start with the unpaid break taken off? | Not checked | No: it starts with "No break" | Yes, as the rulebook has it | As the rulebook |
| 24 | Two clashing nights in one run of night work: one warning or two? | Two | One | One in the number at the top, two in the list | One |
| 25 | Is light or dark mode kept for the phone, or for each person and company? | For the browser | For each person and company | For the phone | For the phone |

### New on 25 December, from reading each page the way a first tester would use it

None of these holds up a screen. Question 27 matters most. The iPhone's side is from its newest code of 25 December.

| # | Question | Website | iPhone | Android now | I recommend |
|---|---|---|---|---|---|
| 27 | **Quote or order.** It fails after you have left the page: does the app still tell you? (1182) | No, though its button says "Sending…" | [Likely] No; the buttons only go grey | No; the buttons only go grey | Yes: "Sending…" on the button, and a message with the job's name on whatever page is open. Today somebody can believe an order went when it didn't |
| 28 | Does a form ask "Discard changes?" before it closes with something typed in it? (1183) | For a task, for completing one and for a site audit; not for deadlines or materials | Not for tasks, deadlines or materials | For New and Edit task only | Yes: completing a task first, because its photos are lost, then deadlines and materials |
| 29 | A leave request can't be declined, say without a signal: does the reason you typed stay? (1163) | No | No | No | Yes: the box closes only once the decline is saved |
| 30 | **Weekly report.** Do its Excel and PDF get an "Open" button beside Share? (1172) | It downloads them, so they open | Share only, but its share list can also show or save the file | Share only, and only to send it on | Yes, on Android: today you must send the report to yourself to look at it |
| 31 | **Sub contractors,** four answers: (a) what does a search that finds nothing say, (b) do the dates stay when you pick the firm after them, (c) what does an empty day in a firm's row open, (d) is a refused delete of a firm's booking said in words? (1152) | (a) "No sub contractors yet"; (b) yes; (c) nothing; (d) yes | (a) the same; (b) no, only today is left; (c) the booking page, without that firm or day; (d) no, only a buzz | As the iPhone | (a) "No matches"; (b) yes; (c) the booking page with that firm and day; (d) yes |
| 32 | **Add material.** Only the search box is filled in and Save is grey: does a line say why? (1184) | It has a box for the name, and says when that is empty | No | No | Yes: "Pick an item or use it as a custom item" |
| 33 | How are 12.25 days of leave and £22.125 shown? (1141) | 12.3 and £22.13 | 12.2 on the leave pages; £22.12 in two boxes where an amount is changed | 12.3 and £22.13 | 12.3 and £22.13, as the rulebook: only the iPhone changes |
