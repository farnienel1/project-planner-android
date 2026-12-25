# What is not finished on Android (24 December 2026, evening)

For the owner. What matters most to people on site comes first. It lists what is missing or different, not what still has to be tried on a
real phone. Differences only in looks or wording are left out. The number in brackets is the known issue in
`docs/ANDROID_KNOWN_ISSUES.md`.

**Who it waits for**
- **Web**: the rule has to be written in the shared rulebook first. A "P" number is the request already written for it.
- **Android**: nothing is in the way; it still has to be built here.
- **You**: a decision only you can make, or something to try.
- **Nobody**: it is the rule, or all apps do the same. It is here so that nobody is surprised.

## Still visible but not working: read these first
The app lets you carry on here and doesn't warn you.

| Screen | What is wrong | What to do instead | Waits for |
|---|---|---|---|
| My Timesheets | Somebody who signs their own timesheet can still press Add, Edit and Delete on price work and expenses after it was exported. The save is refused, on the web app too (643) | Press "Correct this timesheet" if the page offers it; if not, ask the office | Web, P661 |
| New task | The task isn't yours unless you pick your own name; the iPhone puts you on it, the web app doesn't (782) | Pick your own name | You, then web, P767 |
| Edit task | Two people on one task now both keep what they changed, but somebody saving the same task on an iPhone can still take off what you just added (154, 669) | Look at the task again after they have saved | The iPhone app: the same rule |
| Edit task | It says "Untick one here if the work needs redoing" but has no tick boxes; the iPhone has neither the words nor the boxes, the web app has both (888) | Press Complete on the task (Reopen first if it is finished), untick it there, then press "Save progress" | Android |
| Site audit PDF | A photo that could not be loaded is a grey box, with no warning (77) | Look through the PDF before you send it | Web, P130 |
| Photos on tasks, deadlines, variations, site audits, insurance and sub contractor documents, and Health & Safety | A photo in the HEIC format keeps the place where it was taken inside the file (75, 76, 78, 669, 705) | Set the phone's camera to save JPEG | Web, P131 |
| Variation, adding a material | Picking a material from the catalogue doesn't change the unit (514) | Check the unit before you save | Web, P593 |
| Edit user, pay rate | "1,250" is saved as £1.25, on the iPhone too (150) | Type 1250 | Web, P778 |
| Review Timesheet | When a timesheet is signed off, the person's other line managers are not told (152) | Tell them, or sign off on the iPhone or web app | Web, P671 |
| Leave approvals | Deciding the leave of two people for the same dates tells the other line managers about the first person only, on the web app too (851) | They see both in the leave calendar | Web, P792 |
| Leave approvals | When approved leave is taken away, the person gets a line in Notifications; the iPhone sends an email too (850) | Tell them yourself | You, then web if the email stays |
| Manage users, Delete user | The other admins are not told (381) | Tell them | Web, P481 |
| Manage users, Delete user | It doesn't say how many bookings go with the person: the ones from today on are deleted, the earlier ones stay (384, 460) | Look at their bookings first | Web, P483 and P540 |
| Manage users, Delete user | Deleting somebody from their own company deletes them everywhere, a second company they work for too; the question before it does not say so, on every app (877) | Ask them first whether they use another company | You: whether that is right, then web, P796 |
| Manage users, Delete user | A staff record kept under another email stays on the Operatives or Managers list (380) | Android's lists have no Delete. On the iPhone, swipe it away in the Operatives list; one on the Managers list has to wait | Web, P480 |
| Sending a quote or an order | When a supplier's address is refused, the page after sending names it, but the send history still lists that supplier (831) | Check the address and send it to them again | Web, P784 |
| A person's qualifications | While private pay is off, a manager can add the first qualification for somebody with no staff record yet, but Save can be refused: always for the manager's own, and for others without the Operatives permission (864) | An admin saves the first one; after that the manager can change it | You, then web (no P number yet) |
| Insurance and accreditations | Two admins changing the same document: the last one to save puts back what the other changed (810) | Look at the details again before you save | Web (no P number yet) |
| Manage users | Somebody whose main company is another one stays under Active after you deactivate them here; Edit user shows it right (878) | Look on Edit user | Web, P796 |

## Timesheets and pay

| Screen | What is missing | What to do instead | Waits for |
|---|---|---|---|
| My Timesheets | Making your own timesheet document (699) | Use the iPhone or web app; the page says so | Web, P765 |
| My Timesheets | The "Line manager adjustments" list (401) | Each line your line manager changed shows its old and new amount | Web, P759 |
| My Timesheets | Somebody who had another login before can see two saved timesheets for one pay run; the iPhone and web app show one (819) | Open both to see which one is right | Web, P781 |
| My Timesheets | Without a signal it shows the bookings the phone has, under "you may be offline", but no hours or total; the iPhone shows its totals too (401, 793) | Wait for a signal for the totals | You: whether that is right. A total from half the bookings would be wrong |
| Review Timesheet | Approving, declining or signing off without a signal; the iPhone keeps it and sends it later (152) | Wait for a signal | Nobody: the rule |
| Review Timesheet | A new amount typed as "£12" or "1,250" is refused (408) | Type 12 or 1250 | Web, P497 |
| Payment runs | The strip that shows every day of the month is covered, and the note that a changed payday is waiting for its first day (844) | The page still refuses runs that leave a day out | Web, P788 |
| User timesheets | A sheet older than six pay runs that nobody exported shows its dates but no figures (766) | Open the sheet | Nobody |

## Schedule and bookings

| Screen | What is missing | What to do instead | Waits for |
|---|---|---|---|
| Daily Overview, My Schedule | A booking made or changed without a signal doesn't change the day, the hours or the totals until it is sent; a changed one says under it what will change. Scheduling, Book labour, Schedule booking and "Book yourself in" do count it at once (53) | Wait until it is sent | Nobody: the rule. The iPhone still changes them at once |
| Schedule booking (sub contractors) | Booking a sub contractor without a signal (147) | Wait for a signal | Nobody: the rule. The iPhone doesn't stop you yet |
| My Schedule | "Add this week to Calendar" may not offer Google Calendar, or may add only some of the bookings: nobody has tried it on a real phone (610) | Check the week in your calendar after adding it | You: try it |
| Book yourself in | A search box over the places (270) | Scroll the list | Web, P774 |
| Quick add | Full day, AM and PM can be grey with no reason beside them, when the company's hours give no half days, on the iPhone too (832) | Use Custom | You: whether it should give a reason |
| Book labour | The AM and PM buttons beside Full day (500) | Press "Advanced editor", or move the times | Nobody: the rule. The iPhone changes |
| Any new booking | A finish at midnight (24:00), unless the booking opens on it (736) | Book it on the iPhone | Nobody: your decision of 24 December |

## Site audits, the map and Health & Safety

| Screen | What is missing | What to do instead | Waits for |
|---|---|---|---|
| Site audit | Changing one that is already saved (694). The website can't either, and no app can delete one | Use the iPhone | You, then web, P702 |
| New site audit | Hiding it from operatives: every one made on Android can be seen by the operatives on that job (695) | Make it on the iPhone or web app | You, then web, P701 |
| Site audit | The date printed on the photo itself (693) | The audit and its PDF show the day | You, then web, P700 |
| Site audit | Photos go up full size, so on a weak signal an audit may not finish (693) | It stays on the phone: press "Retry upload" | Web, P131 (b) |
| Site map, and a job's Location | A job whose address has no postcode isn't on the map until it has a pin (689) | On the Site map press "See which", then "Set pin" | Nobody: the iPhone uses Apple's address search |
| Health & Safety | Sending a new RAMS out to be signed (706) | Use the iPhone | You, then web, P710 |
| Health & Safety | Word files are refused for RAMS, documents and talks: only PDFs and photos up to 10 MB (705) | Save it as a PDF first | Nobody: the rule |
| Health & Safety | A second RAMS or document with the same title still says version 1; the web app counts up (706) | Put the version in the title | Web, P709 |

## Jobs, tasks and deadlines

| Screen | What is missing | What to do instead | Waits for |
|---|---|---|---|
| Tasks | Adding or changing a task without a signal; the iPhone keeps it and sends it later (154) | Wait for a signal | Nobody: the rule |
| Tasks | "New task" on the Tasks page itself, which only the web app has (154) | Open the job's own Tasks page, as on the iPhone | Nobody |
| Tasks, deadlines, variations, site audits | A photo over 10 MB is refused, not made smaller (669, 756, 78) | Use a smaller one | Web, P92, P131 (b) and P263 |
| New or Edit job | "Create manager" inside the form (781) | Use Add user; once they accept the invite they can be picked, as on the website | Nobody |
| New or Edit deadline | People are one list by name, without the people on the job first or "Select all live users" (600) | Search for the name | Web, P631 and P632 |
| Edit deadline | Two people putting a different file on one deadline: the last one stays, on the web app too (601) | Look at the file after saving | Web, P793 |
| New or Edit deadline | A due date before the start date is refused, as on the web app; the iPhone takes it (600) | Put the dates right | You: which one is right |
| New or Edit deadline | Somebody lent from another company can't be picked (600, 10) | Use the iPhone or web app | Web, P18 |
| New or Edit task | Writing a note under a checklist line; notes already there are shown (888) | Use the iPhone; the web app can't either | Web first (no P number yet) |
| Completing a task | The date and time printed on the proof photo, which only the iPhone does (888) | The task shows when it was completed | Web first (no P number yet) |

## Variations and materials

| Screen | What is missing | What to do instead | Waits for |
|---|---|---|---|
| Variation Tracker | Moving or renumbering a very old variation can be refused (511) | Open the variation, save it once, then do it again | Nobody |
| New or Edit variation | The "Half day" and "Day + 2" buttons beside the hours (513) | Type the hours | You, then web, P592 |
| New or Edit variation | The ready-made list of trades (512) | Type the trade | Web, P590 |
| New or Edit variation | Joining two lines of the same trade, and the warning that a trade is there already (517) | Use the iPhone or web app to join them | Web, P594 and P596 |
| New or Edit variation | A material with no quantity is refused; the iPhone and the web app save 1 (518) | Type the 1 | Web, P595 |
| A job's Materials | A very old material saved without a day isn't listed, though it still counts as not sent (820) | Open the job's materials on the iPhone | Web, P782 |

## Managing people

| Screen | What is missing | What to do instead | Waits for |
|---|---|---|---|
| Edit user | Changing somebody's email (150) | Use the iPhone or web app | Web, P776 |
| Edit user | Changing the employment type and the pay rate in one go: Android asks when the new type starts, and the new rate starts today, as on the iPhone (150) | To choose the rate's day too, save one first, then the other | You: whether every app should ask for both days |
| Edit user | Somebody whose main company is another one: their pay, VAT and UTR, photo, mobile number and Delete can't be changed from here (877) | Their own company's admin does it | Web, P796 |
| Operatives, Managers, Manage users | Searching or filtering the list (251) | Scroll the list, or use the iPhone or web app | Web, P350 |
| Add user | Sending the sign-up email again after you have left the last page (685) | Use the iPhone or web app | Web, P694 |
| A person's qualifications | Somebody whose staff record is kept under an old login or another email reads "Profile not linked", as on the website; the iPhone opens it (658) | An admin opens it on the iPhone | You: whether it should open everywhere |
| Organisation Qualifications | The ready-made list, for a company whose own list is still empty (659) | Open Qualifications once on the iPhone or web app | Web, P751 |
| Annual leave | The balance is hidden, with a notice, when the server hasn't answered in 5 seconds; the iPhone may still show one (30) | Open it again with a signal | You, then web |

## Company settings

| Screen | What is missing | What to do instead | Waits for |
|---|---|---|---|
| Insurance and accreditations | Share links (33, 75) | Use the iPhone or web app | Web, P110, and your answer to Q83 (you have answered Q41) |
| Organisation settings | The letters shown where the logo would be, when the company saved no short name: the iPhone shows three, the website and Android two (741) | Save the company's short name, or a logo | You: two or three letters (P789) |
| Company details | After a change of country or address, the site map still opens at the old place (73) | Make that change on the iPhone or web app | Web, P111 (e), and your answers to Q84 and Q85 |

## The phone itself

| Where | What is missing | What to do instead | Waits for |
|---|---|---|---|
| Reminders | They start once each person has opened the app, and go by what it knew when it was last opened, so one can come for a deadline that is already finished (666) | Open the app now and then | You: whether the server should send them |
| Reminders | They may come a few minutes late (668) | Allow for it | You: whether to ask people for the "exact alarms" permission |
| The app's icon | The number of unread notices when a push arrives while the app is closed (81) | Open the app | Web, P5 |
| Camera and file picker | If the phone closes the app behind them, forms come back as you left them, apart from private details: a VAT or UTR number on My profile or Edit user, and a day rate or employment type on Edit user. They are never kept on the phone, and the page says which to enter again. A photo or file that is gone from the phone by then is also said. A form that was still being saved when the app closed is not brought back (810) | Enter them again when the page says so; after a save that was cut off, look whether it is there, and do it again if not | Android |
| Parts of a page | A whole page that says "Couldn't load the rules — try again" now has a Try again button; the same words on a part of a page (a list in a form, leave figures) have none (792) | Go back and open the page again | Android: rare |
| Error reports | None reach you yet when the app crashes (parity row A78) | Nothing for the team to do | You: switch Crashlytics on in Firebase (O8 in `docs/release/RELEASE_GUIDE.md`) |

## The same on the iPhone

| Screen | What happens | What to do | Waits for |
|---|---|---|---|
| A task's attachment or completion proof, a site audit's photo | A few old ones can't be opened: their saved link has lost its key (64) | Upload the file again | Nobody: rare, old files |
| Home | The "Maintenance" card says "Soon" and "Coming in a future update", and can't be pressed (798) | Nothing; it isn't built on any app | You: keep it, or hide it on both |
| My Schedule, My leave | An operative with two people records on one email doesn't see what is filed under the second one (729) | An admin moves it to the login they use, and checks the timesheet for missing days | Web, P721 |
| My Timesheets | A timesheet signed in a second company can be short of the days booked there under an old login, and the page does not say so; the web app does the same (730) | An admin checks it for missing days | Web, P721 |
| My Timesheets | Somebody moved from manager to operative during a pay run signs without the site bookings they had before (733) | Have them sign before you change their level | Web, P721 |
| My Timesheets | An operative whose sign-in was replaced (a new invite) doesn't see a timesheet kept under the old one (575), and with private pay on can't open it (760). It can also be missing from their line manager's lists and export (697) | An admin checks before anybody signs that pay run again | Web, P750 |
| Job types | A job type deleted while a job still uses it, or one of the five standard ones, comes back in the list and nothing says why; the same on every app (633) | Leave it | You: whether the apps should say why |
| Edit user | A manager can't set a person's start date (740) | An admin does it, or the web app | Web, P734 |
| Personal site audit | It can't be saved without a signal; the web app keeps it on the computer (78) | Wait for a signal before you press Save | Nobody: the rule |
| Notifications | When a deadline is moved or finished, a line already written can still come on the old day, and the new day adds none (852) | Look at the deadline itself | You: whether the server should clear them |
