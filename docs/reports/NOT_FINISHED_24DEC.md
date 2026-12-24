# What is not finished on Android (24 December 2026, evening)

For the owner. What matters most to people on site comes first. It lists what is missing or different, not what still has to be tried on a
real phone. Differences only in looks or wording are left out. The number in brackets is the known issue in
`docs/ANDROID_KNOWN_ISSUES.md`.

**Written for batch 18, which is still in GitHub's tests.** These were on this list this morning and are built in that batch: the Weekly
report's payment-run dates, the material catalogue's three figures, the days left on My leave, Team and a person's leave, line managers told
of a leave decision, Change Super Admin, adding or renaming a qualification in the company's list, searching tasks, and a deadline's History
and "Knock-on effects". They are finished only once that batch is merged.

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
| Edit task | Two people changing the files of one task at once: the last to save wins, and what the other added comes off the task (669) | Look at the files again after saving | Web, P682 |
| Site audit PDF | A photo that could not be loaded is a grey box, with no warning (77) | Look through the PDF before you send it | Web, P130 |
| Photos on tasks, deadlines, site audits, sub contractor documents and Health & Safety | A photo in the HEIC format keeps the place where it was taken inside the file (76, 78, 669, 705) | Set the phone's camera to save JPEG | Web, P131 |
| Variation, adding a material | Picking a material from the catalogue doesn't change the unit (514) | Check the unit before you save | Web, P593 |
| Edit user, pay rate | "1,250" is saved as £1.25, on the iPhone too (150) | Type 1250 | Web, P778 |
| Review Timesheet | When a timesheet is signed off, the person's other line managers are not told (152) | Tell them, or sign off on the iPhone or web app | Web, P671 |
| Leave approvals | Deciding the leave of two people for the same dates tells the other line managers about the first person only, on the web app too (851) | They see both in the leave calendar | Web, P792 |
| Leave approvals | When approved leave is taken away, the person gets a line in Notifications; the iPhone sends an email too (850) | Tell them yourself | You |
| Manage users, Delete user | The other admins are not told (381) | Tell them | Web, P481 |
| Manage users, Delete user | It doesn't say how many bookings go with the person: the ones from today on are deleted, the earlier ones stay (384, 460) | Look at their bookings first | Web, P540 |
| Manage users, Delete user | A staff record kept under another email stays on the Operatives or Managers list (380) | Remove it from that list by hand | Web, P480 |
| Sending a quote or an order | When a supplier's address is refused, the page after sending names it, but the send history still lists that supplier (831) | Check the address and send it to them again | Web, P784 |

## Timesheets and pay

| Screen | What is missing | What to do instead | Waits for |
|---|---|---|---|
| My Timesheets | Making your own timesheet document (699) | Use the iPhone or web app; the page says so | Web, P764 and P765 |
| My Timesheets | An amount your line manager changed shows as you entered it until they sign the sheet off, on the iPhone too (777) | "Changed by your line manager" names the change | Web, P764 |
| My Timesheets | The "Line manager adjustments" list (401) | Once your line manager has signed, each changed line shows its old and new amount | Web, P759 |
| My Timesheets | Somebody who had another login before can see two saved timesheets for one pay run; the iPhone and web app show one (819) | Open both to see which one is right | Web, P781 |
| My Timesheets | Without a signal it may say "Loading bookings…"; the iPhone shows the last ones it had (401, 793) | Wait for a signal; they then load by themselves | Nobody: the rule. A clearer message: Android |
| Review Timesheet | Approving, declining or signing off without a signal; the iPhone keeps it and sends it later (152) | Wait for a signal | Nobody: the rule |
| Review Timesheet | A new amount typed as "£12" or "1,250" is refused (408) | Type 12 or 1250 | Web, P497 |
| Payment runs | The strip that shows every day of the month is covered, and the note that a changed payday is waiting for its first day (844) | The page still refuses runs that leave a day out | Web, P788 |

## Schedule and bookings

| Screen | What is missing | What to do instead | Waits for |
|---|---|---|---|
| Daily Overview, My Schedule | A booking made or changed without a signal doesn't change the day, the hours or the totals until it is sent; a changed one says under it what will change. Scheduling, Book labour, Schedule booking and "Book yourself in" do count it at once (53) | Wait until it is sent | Nobody: the rule. The iPhone still changes them at once |
| Book labour | Replacing a booking that is itself still waiting to be sent can say only that it was not saved (53) | Wait until it has gone, then change it | Web, P60 |
| Schedule booking (sub contractors) | Booking a sub contractor without a signal (147) | Wait for a signal | Web, P188 |
| My Schedule | The overtime line in "Total hours" on a day with two bookings that both have overtime; the total is right (678) | Open each booking for its overtime | Android: web's part is done today (P688) |
| My Schedule | "Add this week to Calendar" may not offer Google Calendar, or may add only some of the bookings: nobody has tried it on a real phone (610) | Check the week in your calendar after adding it | You: try it |
| Book yourself in | A search box over the places (270) | Scroll the list | Web, P774 |
| Quick add | Full day, AM and PM can be grey with no reason beside them, when the company's hours give no half days, on the iPhone too (832) | Use Custom | You: whether it should give a reason |

## Site audits, the map and Health & Safety

| Screen | What is missing | What to do instead | Waits for |
|---|---|---|---|
| Site audit | Changing or deleting one that is already saved (694) | Use the iPhone or web app | Web, P702 |
| New site audit | Hiding it from operatives: every one made on Android can be seen by the operatives on that job (695) | Make it on the iPhone or web app | Web, P701 |
| Site audit | The date printed on the photo itself (693) | The audit and its PDF show the day | Web, P700 |
| Site audit | Photos go up full size, so on a weak signal an audit may not finish (693) | It stays on the phone: press "Retry upload" | Web, P92 |
| Site map, and a job's Location | A job whose address has no postcode isn't on the map until it has a pin (689) | On the Site map press "See which", then "Set pin" | Nobody: the iPhone uses Apple's address search |
| Health & Safety | Sending a new RAMS out to be signed (706) | Use the iPhone | You, then web, P710 |
| Health & Safety | Searching the RAMS and Other lists (757) | Scroll the list | Android: web's part is done today (P748) |

## Jobs, tasks and deadlines

| Screen | What is missing | What to do instead | Waits for |
|---|---|---|---|
| Tasks | Adding or changing a task without a signal; the iPhone keeps it and sends it later (154) | Wait for a signal | Nobody: the rule |
| Tasks | "New task" on the Tasks page itself, which only the web app has (154) | Open the job's own Tasks page, as on the iPhone | Nobody |
| Tasks, deadlines, variations, site audits | A photo over 10 MB is refused, not made smaller (669, 756, 78) | Use a smaller one | Web, P92 and P263 |
| Any page that opens a file | A few old files say "Server returned status 403." (64) | Open them on the iPhone or web app | Android: web's part is done today (P78) |
| New or Edit job | "Create manager" inside the form (781) | Use Add user; once they accept the invite they can be picked, as on the website | Nobody |
| Deadline | "Must finish first" under "Knock-on effects": what this deadline itself waits on (603) | See it on the iPhone | Web, not asked yet |
| New or Edit deadline | People are one list by name, without the people on the job first or "Select all live users" (600) | Search for the name | Web, P631 and P632 |
| New or Edit deadline | A due date before the start date is refused, as on the web app; the iPhone takes it (600) | Put the dates right | You: which one is right |
| Edit deadline | When somebody else changed it first, what you typed is not carried over (601) | Press Refresh and type it again | Android |

## Variations and materials

| Screen | What is missing | What to do instead | Waits for |
|---|---|---|---|
| Variation Tracker | Moving or renumbering a very old variation can be refused (511) | Open the variation, save it once, then do it again | Nobody |
| New or Edit variation | The "Half day" and "Day + 2" buttons beside the hours (513) | Type the hours | Web, P592 |
| New or Edit variation | The ready-made list of trades (512) | Type the trade | Web, P590 |
| New or Edit variation | Joining two lines of the same trade, and the warning that a trade is there already (517) | Use the iPhone or web app to join them | Web, P594 and P596 |
| New or Edit variation | A material with no quantity is refused; the iPhone saves 1 (518) | Type the 1 | Web, P595 |
| A job's Materials | A very old material saved without a day isn't listed, though it still counts as not sent (820) | Open the job's materials on the iPhone | Web, P782 |

## Managing people

| Screen | What is missing | What to do instead | Waits for |
|---|---|---|---|
| Operatives | The "+" the iPhone has on this page (867) | Use Add user in the menu | Android |
| Edit user | Changing somebody's email or mobile (150) | Use the iPhone or web app | Web, P776 |
| Edit user | Changing the employment type and the pay rate in one go: Android asks when the new type starts, and the new rate starts today, as on the iPhone (150) | To choose the rate's day too, save one first, then the other | You: whether every app should ask for both days |
| Edit user | Somebody whose main company is another one can't be opened (734) | Use the iPhone or web app | Web, P730 |
| Operatives, Managers, Manage users | Searching or filtering the list (251) | Scroll the list, or use the iPhone or web app | Web, P350 |
| Add user | Sending the sign-up email again after you have left the last page (685) | Use the iPhone or web app | Web, P694 |
| Qualifications, picking one for a person | "Add" inside the picker (657) | Add it in Organisation Qualifications, then pick it | Android: being built |
| Organisation Qualifications | The ready-made list, for a company whose own list is still empty (659) | Open Qualifications once on the iPhone or web app | Web, P751 |
| A person's qualifications | Somebody with no staff profile yet (658) | Open that person's once on the iPhone or web app | Web, P674 |

## Company settings

| Screen | What is missing | What to do instead | Waits for |
|---|---|---|---|
| Insurance and accreditations | Share links (33, 75) | Use the iPhone or web app | Web, P110, and your answers to Q41 and Q83 |
| Organisation settings | How many admins, managers and operatives there are (741) | See Manage users | Android: web's part is done today |
| Company details | After a change of country or address, the site map still opens at the old place (73) | Make that change on the iPhone or web app | Web, P111 |

## The phone itself

| Where | What is missing | What to do instead | Waits for |
|---|---|---|---|
| Reminders | They start once each person has opened the app, and go by what it knew when it was last opened, so one can come for a deadline that is already finished (666) | Open the app now and then | You: whether the server should send them |
| Reminders | They may come a few minutes late (668) | Allow for it | You: whether to ask people for the "exact alarms" permission |
| Notifications | A deadline's reminder isn't listed there (667) | The alert itself still comes | Android: web's part is done today (P679) |
| The app's icon | The number of unread notices when a push arrives while the app is closed (81) | Open the app | Web, P5 |
| Camera and file picker | If the phone closes the app behind them, some forms start again: a deadline, a variation, or a file for qualifications, insurance, sub contractors, Health & Safety, your photo, the logo or the catalogue (810) | Type it or pick it again; nothing wrong is saved | Android |
| Any page | "Couldn't load the rules — try again" can come with nothing to tap (792) | Go back and open the page again | Nobody: rare |

## The same on the iPhone

| Screen | What happens | What to do | Waits for |
|---|---|---|---|
| Home | The "Maintenance" card says "Soon" and "Coming in a future update", and can't be pressed (798) | Nothing; it isn't built on any app | You: keep it, or hide it on both |
| My Schedule, My leave | An operative with two people records on one email doesn't see what is filed under the second one (729) | An admin moves it to the login they use, and checks the timesheet for missing days | Web, P721 |
| My Timesheets | Somebody moved from manager to operative during a pay run signs without the site bookings they had before (733) | Have them sign before you change their level | Web, P721 |
| My Timesheets | An operative whose sign-in was replaced (a new invite) doesn't see a timesheet kept under the old one (575), and with private pay on can't open it (760). It can also be missing from their line manager's lists and export (697) | An admin checks before anybody signs that pay run again | Web, P750 and P703 |
| My Schedule, My leave | Somebody with an old login who works in a second company will see no bookings or leave there once the website's new security switches are on (730) | Settle this before those switches are turned on | Web, P727 |
| Job types | A job type deleted while a job still uses it, or one of the five standard ones, comes back in the list (633) | Leave it | Web, P655 |
| Edit user | A manager can't set a person's start date (740) | An admin does it, or the web app | Web, P734 |
| Review Timesheet | An expense or price work approved, then declined after "Make changes", stays at £0 after "Cancel changes", on the web app too (840) | Set the full amount again and sign the timesheet off again | Web, P785 |
