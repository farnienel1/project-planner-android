# What is not finished on Android (24 December 2026)

For the owner. **Nothing in this list works on Android yet.** Each part is hidden, can only be read, or says on the screen where to do
it. The few that are none of these are in the section "Still visible but not working" at the end.

The number in brackets is the known issue in `docs/ANDROID_KNOWN_ISSUES.md`. Differences that are only about looks are left out.

## Home and the menus
- Home's "Open full map" card: use the iPhone app; Android has a list of sites under Site map (25, 630).

## Schedule and bookings
- Changing a whole group booking in one go: change it on the iPhone, or change each booking on Android (92, 139).
- Choosing people by trade when you book: search for the trade instead, or use the iPhone (139).
- The figures for the week at the top of My Schedule (bookings, hours, days booked): see them on the iPhone (330).
- A booking changed without a signal says what will change under its old details; the iPhone moves the booking at once. Its hours and totals change once it is sent (53).

## Warnings
- Deleting a clashing booking straight from the warning: delete it from the schedule (67).
- The shortcut buttons on the cards ("Book labour for this day", "Book the PM", "Annual leave", "Open operative"): open the page
  from the menu (571).
- The drawing of the day on a double-booking card: see it on the iPhone (395).
- Changing the warnings settings of a company whose settings are saved in the old place: use the iPhone or web app (20, 210).

## Annual leave
- Searching the team, sorting it, and filtering by trade: use the iPhone or web app (482).
- "Remaining after" on a request, and "Days booked" for the team: see them on the iPhone (482).
- Changing the company's leave defaults: use the iPhone or web app (73).

## Timesheets and pay
- The line manager's sign-off: use the iPhone or web app (152).
- Seeing, approving, declining or changing the hours on somebody else's timesheet: use the iPhone or web app; the total shows once it is signed
  off (152).
- Writing the note to your line manager on your own timesheet: use the iPhone or web app (642).
- Changing an amount after sign-off, or on a late extra: use the iPhone or web app (409).
- Signing an update to a timesheet already exported, and making your own timesheet document: use the iPhone or web app (699).
- An admin or manager approving or changing their own overtime directly: use the iPhone or web app (72).
- An operative who has two people records on one email does not see the bookings and leave filed under the second one, on any of the
  apps: an admin should move them to the login they use, and check the timesheet for missing days (722, 729).
- Somebody moved from manager to operative during a pay run signs without the site bookings they had before, on the iPhone too:
  have them sign before you change their level (733).
- Shrinking a big photo on a price work or expense claim: choose a smaller photo, or use the iPhone (71).
- The company logo on the Weekly report PDF: use the iPhone if you need it (592).

## Health & Safety
- Downloading a Library talk or the blank template as a PDF: use the iPhone or web app (650).
- A signed talk as a PDF: use the iPhone or web app (371).
- Sending a new RAMS out to be signed: use the iPhone (706).

## Site audits and the map
- Setting a job's pin on the map: use the iPhone or web app; Android shows whether a pin is set (148).
- Changing or deleting a site audit that is already saved: use the iPhone or web app (694).
- Hiding a site audit from operatives: every one made on Android can be seen by the operatives on that job; make it on the
  iPhone or web app to hide it (695).
- The date printed on the photo itself: Android shows the day each photo was taken in the audit and its PDF (693).
- The map itself, with a pin for each job: use the iPhone or web app; Android shows a list (25).
- The small map on a job's Location page: use the Maps button there (171).

## Jobs and tasks
- "Create manager" inside the job form: use the iPhone or web app first (149).
- Search on a job's View page, where you choose who sees it: scroll, or use the iPhone or web app (31).
- Searching tasks: use the iPhone or web app (87).
- Attaching a site audit to a task, for operatives: a manager attaches it (670).
- Adding or changing a task without a signal: wait for a signal (154).
- New task from the Tasks page itself, which only the web app has: open the job's own Tasks page, as on the iPhone (154).

## Deadlines
- A photo over 10 MB is refused, not made smaller: use a smaller one (669).
- History, "Knock-on effects" and how many deadlines depend on one you move: read them on the iPhone or web app (603).
- The people on the job first, and "Select all live users", when you choose who works on a deadline: pick them from the one list (600).
- When somebody else changed the same deadline first, what you typed is not carried over: type it again after Refresh (601).

## Materials and wholesalers
- The catalogue's three figures (brands, categories, added today): the list itself is complete; see them on the iPhone or web app (681).

## Variations
- Adding or removing photos and files: use the iPhone or web app (510).
- Editing a very old variation that is saved only in the old place: save it once on the iPhone or web app (511).
- The ready-made list of trades, and joining two lines of the same trade: type the trade; use the iPhone or web app to join (512, 517).

## People, qualifications and sub contractors
- Searching or filtering people: use the iPhone or web app (251).
- Adding or renaming an entry in the organisation's qualification library: use the iPhone or web app (657). Assigning qualifications, expiry dates and certificates now works on Android, except for a person with no staff profile yet (658).
- The ready-made list of qualifications, for a company whose library is still empty: open Qualifications once on the iPhone or web app (659).
- Sending a failed set-up email again: use the iPhone or web app (151).
- Edit user for somebody whose main company is another one: use the iPhone or web app (734).
- A manager setting a person's start date: an admin does it (740).

## Company settings
- The time of the material cut-off: use the iPhone or web app (73).
- Your own timesheet deadlines, line by line: use the iPhone or web app (73).
- Share links for insurance and accreditations: use the iPhone or web app (33, 75).
- Company details: the map keeps its old centre after a change of country or address: make that change on the iPhone or web app (73).
- Working hours: "Same as Monday–Friday" for what a weekend counts as: use the iPhone or web app (742).

## The phone itself
- The reminder to submit your timesheet: only the iPhone app sends it (156). The material cut-off, a qualification about to run
  out and deadlines now remind on an Android phone too, once each person has opened the app there; they may come a few minutes
  late, and a deadline's reminder is not listed in Notifications (665, 666, 667, 668).
- The number of unread notices on the app's icon when a push arrives while the app is closed: open the app (81).
- The app's real icon is still to come from you, before testers get the build (6).

## Still visible but not working
**On the screen, and nothing explains it**
1. Deleted people on old bookings: some pages show "Unknown person" instead of their name (572).

**Works, but somebody is not told, and the screen doesn't say so**
2. A decision on leave: the person is told, their other line managers are not; the website has to add the words first (203).
3. A person deleted: their line managers get no notice, and the question before it doesn't say how many bookings go too (381, 384, 460).
