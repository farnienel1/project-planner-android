# Data check: the same records on Android, the iPhone and the website (24 December 2026)

For launch check 6.8. Every list was compared by **reading the code** of the three apps at rulebook 1.167.0. It was not compared on the
company's own records: step 48 of `docs/release/PHONE_WALKTHROUGH.md` does that, for jobs, people, bookings, leave, clients and tasks.
Numbers in brackets are known issues.

## Faults first: what Android leaves out or shows wrongly

| # | What | Who is affected | Where, and the smallest fix |
|---|---|---|---|
| 1 | **Fixed here.** An admin's own old timesheet, stored without a person id, was missing from My Timesheets (818) | An admin with timesheets from an old build | `PayData.kt` `myTimesheets`: it asked by person id only. It now also asks by the start of the document's id, as web and the iPhone. Tests: `OperativeSheetReadsTest`, `OperativeSheetReadsEmulatorTest` |
| 1a | **Fixed on branch `past-runs`.** My Timesheets listed only the pay runs with a stored timesheet, so a past run the person never opened could not be opened, checked or signed. This check first said "same"; that was wrong | Every self-employed person | `PayData.kt` `buildMine`: the runs now come from the rulebook (`selectableTimesheetPaymentRunPeriods`), as web and the iPhone. How far back they go still differs on the website, and the iPhone lists PAYE runs (836) |
| 2 | A material line with no day stored is on no day of the Materials page; the iPhone shows it on the day it was added (820) | [Likely] only very old lines | `MaterialsData.kt` `build`, `inWeek`. Needs a rulebook answer for the day, then one line |
| 3 | Two timesheets for one pay run, one under an older login: Android lists both, the other two only the newer login's (819) | Somebody whose login was replaced during a pay run | `PayData.kt` `buildMine`. Needs a rulebook answer for which one counts |
| 4 | Somebody the company knows only by an email claim or a staff row, whose own account does not name it, is not listed; the other two add them when they load everybody (594) | [Likely] few: it needs an account that names another company or none | `AnchoredPeople.kt` `unlistedPeople`. Needs a rulebook function (P622) |
| 5 | A company that has never opened Qualifications on the website or the iPhone sees an empty library; they fill it with 272 ready-made ones (659) | A new company on Android only | Needs the list in the rulebook (P751). Until then open Qualifications once on the website or the iPhone |

## Records that the apps treat differently, where Android is not at fault

- **The website leaves out** variations (638), material lines and orders (823) that an iPhone build from before rulebook 1.8.0 stored under
  the job's id in capitals. Android and the iPhone show them.
- **The website alone** reads its own second copy of a job's Health & Safety. Today it always saves both copies. A record in that copy alone
  would show on neither phone app (821). [Guessing] There may be none.
- **No app** reads a variation log or tracker filed under a job's old id (822). The rulebook says they should.
- Until it is sent, something changed **without a signal** shows on the phone that changed it, in each app's own way (53, 154).

## Every list

**When a read fails, everywhere on Android:** the rows already held stay, the page says it is offline or could not read, and the read is tried
again. Nothing read yet shows as loading, never as an empty list. No rulebook answer shows "Couldn't load the rules — try again". The phone's
own saved copy never removes a row the server gave (RULEBOOK §27). Only what differs from this is in the last columns.

"Shared plan" means that all three ask the rulebook which records to read, or read the whole collection, and use the same rulebook reader.

| List | What is read | Left out afterwards | Limit or dates | Verdict |
|---|---|---|---|---|
| Jobs, small works | Shared plan (`jobQueryPlan`; an operative: the jobs they are booked on, one by one) | `worksListMembership`, `visibleJobs` (hidden jobs), `worksInTab` | None | Same |
| Bookings by day and week: labour, manager, subcontractor | Shared plan (`bookingQueryPlan`) | Nobody else's for an operative | From `bookingLoadStart`; an earlier day is loaded when opened | Same. A job's Active users: Android and web read the whole history, the iPhone what it has downloaded (491) |
| People | `users` of the company, plus the members and creator it names, read by id (`rosterMembersForOrganization`) | `rosterListFor` (admins, managers, operatives; claimed invitations) | None | Same, apart from fault 4 |
| Operatives and managers rows, former people | Whole collections; former people for staff only, as the security rules | None | None | Same |
| Clients | Whole `clients` | Nothing | None | Same |
| Firms | Whole `subcontractors` | Only by the search and trade chosen (`subcontractorFirmList`) | None | Same |
| Tasks | Whole `tasks` | `visibleTasksForViewer`, then the filters (`filterTasks`) | None | Same |
| Materials of a job | `materials` by every id form of the job (`jobIdQueryValues`); web by one | Lines of other days | The week shown | Same as the iPhone, apart from fault 2; web leaves some out (823) |
| Quote and order history (job, wholesaler) | `materialSendRecords`, as materials; a wholesaler's: the whole collection | People who may not see it (`canViewMaterialOrderHistory`) | None | Same as the iPhone; web's job page leaves some out (823) |
| Material catalogue | Whole `materialCatalogue` | Nothing | None | Same |
| Wholesalers | Whole `wholesalers` (`wholesalerList`) | Nothing | None | Same |
| Warnings | Worked out by the rulebook from the lists above, with whole `warningResolutions`, `acceptedBookingClashes` and `dismissedWarnings` | Dismissed and approved ones; other people's (`warningScopeFor`) | The company's look-ahead days | Same. A check that can't run is named on the page, never shown as "all clear" |
| Leave: mine, team, calendar | Shared plan (`leaveQueryPlan`) | Other people's, by role | None | Same records; the iPhone groups or orders some rows in its own way (481, 483, 661) |
| My timesheets | `settings` by each id the person goes by; an admin also by document id. Every pay run before this one is listed with them, with a sheet or without (`selectableTimesheetPaymentRunPeriods`) | Not timesheets, and older versions (`timesheetVersionsForPeriod`) | Stored sheets: none (web 400, iPhone 200 newest). Runs: 120 back in each schedule | Same runs as the iPhone once branch `past-runs` is in (faults 1 and 1a), apart from fault 3. Runs where the person was PAYE throughout are left out here and on the website, as the rulebook says; the iPhone still lists them (836). The website also leaves out runs from before the company was created (836) |
| User timesheets: awaiting, signed off | `settings` by every id of the people listed; an admin also by the last six pay runs | A person the rules refuse, one at a time | None by person; six runs for oddly stored ones | Same (698, 766) |
| User timesheets: exported | The same, and every exported sheet of the company | As above; people who have left stay listed for an admin | None | Same |
| Overtime: requests, decisions, saved reports | `overtimeRequests`, `overtimeReviews`, `overtimeReports` by the person's id | People whose overtime the viewer may not see (`overtimeUserSubjects`) | The range chosen | Same |
| Price work and expense claims, saved claim reports | `userId` for each id they go by, and `personUserId` for a line manager; reports by the person's id | `canViewPayeClaims`; outside the range (`payeClaimsInRange`) | The range chosen | Same. A self-employed person's come from their timesheets, as the iPhone |
| Toolbox talks: to sign, issued, tracking | The job's Health & Safety documents (`healthSafetyDocumentIds`, merged) | A scheduled talk until its time; an operative sees their own (`toolboxTalksToSign`) | None | Same as the iPhone; web reads one copy more (821) |
| Toolbox talk library | The rulebook's own talks and the platform's first library with talks (`TOOLBOX_PLATFORM_LIBRARY_DOC_IDS`) | Nothing | None | Same as the iPhone |
| RAMS and other Health & Safety files | As the talks | Nothing | None | Same as the iPhone (821) |
| Site audits | `siteAudits` by every id form of the job (web: all, then the job's) | Ones an operative may not see (`siteAuditsVisibleToViewer`) | None | Same |
| Personal site audits | `personalSiteAudits` of the signed-in person | Everybody else's: nobody can read them | None | Same |
| Variations | `variations` and the older copies by every id form (`variationParentIdForms`), merged (`mergeVariationSources`) | Removed ones; people who may not see them | None | Same as the iPhone; web leaves some out (638); see 822 |
| Deadlines | The job's `settings` document (`deadlinesDocumentId`) | An operative sees their own | None | Same |
| Qualifications: the library | Whole `qualifications` | A row with no name | None | Same, apart from fault 5 |
| A person's qualifications | Their `operatives` row (`operativeRowsForPerson`, `personQualifications`) | Nothing | None | Same. With no such row Android says "Profile not linked"; the others make one (658) |
| Inbox | `notifications` of the signed-in person | `inboxNotificationVisibleToUser` | Newest 150 | Same |
| Company documents | `orgCompliance/documents` | Admins only (`canManageOrganizationCompliance`) | None | Same |

## Not checked

- Nothing was compared on real records, and nothing here was run on a phone.
- A stored record with a missing or odd field, list by list (812).
- What the new timesheet read does on Firebase: `OperativeSheetReadsEmulatorTest` runs with the pull request.
