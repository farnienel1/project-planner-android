# Launch check 3.7: Firestore rules, indexes and Cloud Functions (25 December 2026)

Done by reading the code: Android on `batch-22` (0bb33936), the website on its `main` (21437a7, rulebook 1.176.0). Nothing was run,
opened in Firebase or deployed. **The code shows what should be live, not what is live.** Only the Firebase console or the publish
button's own list of runs shows that; this chat could open neither.

## Answer

- **Indexes: none is missing. Nothing to deploy.** [Certain] for the website's file. Android has only two lists that need a made index and both are in it.
- **Android changes needed: none.** [Certain] Every list Android asks for is one the rules allow that role, or one Android expects may be refused.
- **One deploy on the website's side is not confirmed:** the push function (row 3, steps B). Only the owner deploys functions. The Storage
  rules of 1.168.0 are live, says the web chat (published 24 Dec, 22:46 UTC). So 3.7 can be ticked once the push function is done or confirmed,
  and after rulebook 1.177.0's Firestore rules are published.

## The table (what needs something first)

"Automatic" means Firestore makes that index itself. "Staff" means admins and managers.

| # | What Android uses | Who | What the website's code has | Result |
|---|---|---|---|---|
| 1 | **Missing indexes** | - | - | **None: nothing to deploy** |
| 2 | **Storage: a manager opening the timesheet PDF they have just exported** (`timesheetExports/`) | Managers | `storage.rules`, changed in 1.168.0 (24 Dec). Before it, a manager with every permission stored was refused | **Live**, says the web chat: published from main with the workflow on 24 Dec, 22:46 UTC (steps A show where to see it). Until then that manager's export email goes without the link to the PDF |
| 3 | **Push "booking cancelled"** (function `sendDevicePushOnNotificationCreate`, us-central1) | Whoever booked it, the job's managers | The type was added to the push list in 1.138.1; the function carries its own copy of the list | **DEPLOY OR CONFIRM: one function** (steps B). Until then the notice is in the inbox, with no push |
| 4 | Push: unread number on the app icon while the app is closed | Everyone | Not built: the function sends nothing special for Android | Known: waits on P5 (checklist row A14). When web builds it, the function in row 3 is deployed again |
| 5 | `bookings`: `operativeId in` (up to 4) and `date >=` | Operatives, own bookings | Made index `bookings` (`operativeId` up, `date` up) | There. If it were not live, the phone asks again without the date |
| 6 | `notifications`: `userId ==`, newest first by `createdAt`, 150 at most | Everyone, own inbox | Made index `notifications` (`userId` up, `createdAt` down) | There. If it were not live, the phone asks again without the order |
| 7 | `bookings`, `managerSiteBookings`: whole, `date >=` | Staff | Automatic; rules: staff read all | OK |
| 8 | `subcontractorBookings`: whole | Staff | Automatic; rules: staff read all | OK. Operatives are never sent this list |
| 9 | `bookings` `operativeId ==`; `managerSiteBookings` `userId ==` (timesheets, export) | The person, their reviewer | Automatic; rules: staff, or the person's own `bookings` | OK. See "Open on the website" for somebody moved from manager to operative |
| 10 | `projects`, `smallWorks`: whole for staff, by document id for operatives | All | Automatic; rules: only staff may list | OK |
| 11 | `holidayBookings`: whole for staff; `userId in` **or** `operativeId in` for an operative | All | Automatic; rules: staff, or the person's own | OK |
| 12 | `settings` (timesheets, variation items): `userId ==`, `userId in`, `weekStartKey ==`, `exportedAt !=`, `recordType ==`, or by the start of the document's id | Own, reviewers, admins | Automatic; rules: own, the reviewer's people, admins; variation items staff only | OK. Where one person's sheets are refused, only those are left out |
| 13 | `overtimeRequests`, `overtimeReviews`, `overtimeReports`: `userId ==`; whole for Payrun Snapshot | Own, line manager; whole: admins | Automatic; rules the same | OK |
| 14 | `priceWorkItems`, `expenseItems`, `payeClaimReviews`: `userId ==`, `personUserId ==`; `payeClaimReports`: `userId ==`; whole for Payrun Snapshot | Own, line manager; whole: admins | Automatic; rules the same | OK |
| 15 | `annualLeaveAdjustments`: `userId ==` | Own, line manager, admins | Automatic; rules the same | OK |
| 16 | `payProfiles`: whole for admins, by document id for others | All | Automatic; rules: only admins may list | OK. The rulebook's `payProfileReadPlan` chooses |
| 17 | `operativeDayRateHistory`: whole, `userId ==`, `operativeId ==` | Whole: admins; else own and own people | Automatic; rules the same once private pay is on | OK. The rulebook's `rateHistoryQueryPlan` chooses |
| 18 | `variations`: `parentId in` | Staff | Automatic; rules: staff | OK |
| 19 | `materials`, `siteAudits`: `projectId in`; `siteAudits`: `createdByUserId in` | All members | Automatic; rules: any member | OK |
| 20 | `materialSendRecords`: whole, `projectId in` | Staff | Automatic; rules: staff | OK. Hidden for operatives (`canViewMaterialOrderHistory`) |
| 21 | `personalSiteAudits`: `ownerUserId ==` | Own only | Automatic; rules: own only | OK |
| 22 | `deletedPeople`: whole | Staff | Automatic; rules: staff | OK. If refused, old rows only lose the name |
| 23 | Whole lists: `userEmails`, `clients`, `operatives`, `managers`, `subcontractors`, `tasks`, `materialCatalogue`, `wholesalers`, `qualifications`, `warningResolutions`, `acceptedBookingClashes`, `dismissedWarnings`, `memberNames` | All members | Automatic; rules: any member | OK |
| 24 | Deleting a person: `email in`, or a person's id `in` (some stop at the first one found) | Admins, managers with Operatives | Automatic | OK |
| 25 | `users`: `organizationId ==` | All members | Automatic; rules: own company | OK |
| 26 | `users/{id}/orgMemberships`: whole | Own only | Automatic; rules: own only | OK |
| 27 | `organizations`: `members.{id} !=` empty; `creatorUserId ==` | Own companies | Automatic; the rules name these two questions | OK |
| 28 | `invitations`: equals only (company, email, sender) | Admins; managers with Operatives, those they sent | Automatic; rules the same | OK. A refused one is skipped |
| 29 | "All collections of one name" questions | - | Android asks none | OK. The website's one index of that kind (`orgMemberships`) is not for Android |
| 30 | Storage: save, delete, get a link. Android never lists a folder | By folder | A rule for every folder used: profile photo, company logo, timesheet exports, certificates, health & safety files, variations, sub contractor documents, insurance, site audits, personal site audits, tasks, price work and expense evidence | OK, apart from row 2 |
| 31 | Function `sendEmail`, us-central1, with templates `invite_setup`, `material_request`, `timesheet_export` | Signed-in people | There, same region, all three templates | OK. Deployed 18 to 19 Nov. The website's notes of 22 Dec call one more deploy of it optional; Android's emails do not wait for it |
| 32 | `https://projectplanner.us/api/auth/password-reset` | Not signed in | There (`app/api/auth/password-reset`) | OK. Goes live with the website |
| 33 | `https://projectplanner.us/api/account/delete` | Signed in, with password | There (`app/api/account/delete`) | OK. Goes live with the website |
| 34 | Pages `/login`, `/privacy`, `/terms` | Everyone | There | OK |
| 35 | Functions Android relies on but never calls: sign-in rights (`authClaims...`, 3), one phone per login (`pushTokenSingleOwner`), timesheet, pay and expiry notices, deleted-company clean-up | - | There, all us-central1; their own code has not changed since 1.157.0 | OK in the code. [Likely] live: on 22 Dec (1.137.0) the website's notes said "Nothing to deploy" but the optional email one, and since then only rows 2 and 3 were added |

## Steps for the owner

**A. Storage rules (row 2): done.** The web chat published them on 24 Dec at 22:46 UTC. To see it:

1. On GitHub open **project-planner-web**, then **Actions**, then **Firebase rules deploy**. This lists every publish.
2. Look for a green run after 24 Dec 21:20 (UTC) whose target was `storage-rules` or `all-rules`. If there is one, it is done: stop here.
3. If there is none, press **Run workflow**, leave the branch on **main**, choose `storage-rules`, type `publish`, press **Run workflow**. A green run means the live rules match.

**B. The push function (row 3).** Skip this if you know you did it after 22 December. Doing it twice does no harm.

1. In Terminal, in the `project-planner-web` folder: `git checkout main` (moves to the main version).
2. `git pull` (gets the newest files).
3. `firebase deploy --only functions:inbox-push:sendDevicePushOnNotificationCreate --project project-planner-f986c` (updates this one function). You should see `Deploy complete!`.

**C. To see the two made indexes are live (rows 5 and 6), 1 minute.** The website's notes say the indexes were published on 16 November. The only later index was for the owner's own Errors page (1.84.0), not for Android.

1. Firebase console, **Firestore Database**, **Indexes**, **Composite**.
2. Look for these two, both **Enabled**:
   - `bookings`: `operativeId` Ascending, `date` Ascending
   - `notifications`: `userId` Ascending, `createdAt` Descending
3. If one is not there: steps A again with the target `indexes`.

## Open on the website (not Android's to change)

Its list of 24 Dec has faults that change the security rules and are not built yet: a person always reading their own manager
bookings (row 9: today somebody moved from manager to operative during a pay run has those days missing, on every app,
where the `enforcedReads` switch is on), and only staff changing a job's deadlines. When they are merged the Firestore rules are published again. No
index is needed for either as Android asks today.
