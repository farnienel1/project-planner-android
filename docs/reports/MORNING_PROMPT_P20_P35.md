# Morning prompt: rulebook release for the Swift-only rules (P12, P13, P18 rest, P20–P35)

Written 8–9 Dec 2026 from the Android chat. Checked against web `origin/main` (rulebook 1.122.2) and iOS `main` (rulebook 1.117.1).

## What you do (5 steps)

1. Open the **web** chat (`project-planner-web`). Paste everything in **PART A** (from "PART A" down to "END OF PART A").
2. Wait until it reports a PR link and a new rulebook version (for example 1.123.0). Let it get its independent review.
3. Merge that PR when it is green and reviewed.
4. Open the **iOS** chat (`project-planner-ios`). Paste everything in **PART B**, and put the version from step 2 where it says `<VERSION>`.
5. Open the **Android** chat and type: `rulebook <VERSION> merged`. It will sync with a "Sync rulebook <VERSION>" PR.

## Already done on web (left out of this prompt)

These are already in web's rulebook 1.122.2, so nothing is asked for them:

- **P14 / P16:** `dailyOverviewDay`, `dailyOverviewRowSubtitle`; who may book labour is `canScheduleOperatives` (#549).
- **P17:** `navigationPages`, `canOpenNavigationPage`, `NAVIGATION_PAGE_KEYS` (1.119.1).
- **P18, most of it:** day label without `Intl` (`englishDayKeyText`, `homeHeaderDayLabel`), bank holiday region filter (`bankHolidaysForRegion`, `bankHolidayDayKeysForRegion`, `nagerHolidayMatchesRegion`, `bankHolidayNagerCountry`), `dateMs` input to `dailyOverviewDay`, `formatOverviewHours` (1.121.x).
- **P19:** `worksCardProgress`, `worksCardDeadline`, `jobTypeSwatch`, `jobTypeDisplay`, `jobManagerDisplayName(s)`, `worksListSearch` (1.122.2).
- **P22, part:** agreed-manager suggestions (`agreedManagerSuggestions`).
- **P24, part:** the home metric values (`homeOverviewMetrics`); only the catalogue and default choice are still asked.

---

## PART A — paste into the web chat

```text
Task: one rulebook release that moves the iPhone's remaining Swift-only rules into lib/canonical (proposals P12, P13, P18 rest, P20, P21, P22, P23, P24, P25, P26, P27, P28, P29, P31, P32, P35 from the Android chat; items 57, 58 and 62 are questions for the owner, report them, don't build them).

WHY
Android may not write any business rule in Kotlin. Each item below is decided today only in iOS Swift (or in web app code), so Android cannot show it without a third copy. Goal: one rulebook function per rule, which web, iOS and Android all call.

RULES FOR THIS JOB
- Keep behaviour identical to the iPhone today. Where web already shows the same thing differently, STOP and ask the owner (plain English, one question per difference, with what each choice means for real people). Do not guess.
- Before adding a function, search lib/canonical for one that already does it. If one exists, reuse it and say so in the report instead of adding a second.
- Plain JSON in and out. Days as YYYY-MM-DD, moments as ISO-8601 UTC, the organisation's IANA zone (never the device's). No Intl / toLocale text: build words with englishText.ts.
- Do not change the iOS repo. Write the iOS hand-off with npm run rulebook:handoff as usual.
- Follow this repo's own rules: own branch, ONE PR, independent review, minor version bump with a changelog entry in docs/RULEBOOK.md, npm run build:canonical, manifest updated, contract fixtures in cross-platform-contract.json, tests in canonical.test.ts. Do not merge without the owner.
- Every item below carries a 4-factor table; copy it into the PR body (pr-body check).

THE ITEMS (iOS paths are under project-planner-ios/Project Planner/)

P12 — sign-in form messages
1. loginFormMessages({ email, password }) → string[] (empty = may submit); emailFormMessage(email) → string | null. Replaces Core/AuthFormValidation.swift (emailMessage L17, loginPasswordMessage L29, loginMessages L38, matchesEmailPattern L49), used by AuthenticationView.swift:379/388 and PasswordResetView.swift:100. Test: blank email gives "Please enter your email address."; every iOS message word for word.
| Web | iOS | Android | Shared rule |
| login and reset forms call it | AuthFormValidation calls the engine | Login screen calls it | new export + fixtures |

P13 — second-trial sign-in block
2. trialLoginBlockMessage({ organizationId, orgData, memberships }) → string | null, plus trialAccessBlocked(orgData) → { blocked, message }. Replaces Core/OrganizationMembershipSupport.swift:112 OrganizationTrialPolicy (isTrialOrganization L115, isAccessBlocked L122, blockedMessage L128, loginBlockMessage L143), called from Core/FirebaseBackend+OrganizationMembership.swift:366. Test: locked org blocked with its message; a second trial org for the same person blocked; a paid org never blocked.
| Web | iOS | Android | Shared rule |
| sign-in calls it if web has the rule; else owner question | OrganizationTrialPolicy calls the engine | session gate calls it | new export + fixtures |

P18 rest — roster fold and Daily Overview "may publish"
3. rosterFoldFromUserDocuments(rows from parseUserDocument) → { people: id[], userIdAliases: { id: keptId } }, making the admin and listed marks inside the rulebook. Replaces web lib/staff/userRosterUtils.ts rosterDocument (admin = super admin, adminAccess or role admin; listed = admin, manager or operativeMode) and iOS FirebaseBackend.swift:5370-5377 (listed = appearsOn{Admins,Managers,Operatives}List). The two "listed" definitions may differ: list any person they disagree on and ask the owner. Test: two same-email documents fold to the signed-in, listed one; aliases point at it.
4. dailyOverviewMayPublish({ bookingsLoading, bookingCount, managerLoading, managerBookingCount }) → boolean. Moves web lib/daily-overview/buildDailyOverview.ts:435 unchanged; iOS has no copy (adopts it). Test: loading and empty → false; loaded empty → true.
| Web | iOS | Android | Shared rule |
| userRosterUtils and Daily Overview call them | FirebaseBackend roster and Daily Overview call them | DailyOverviewData stops passing every document | 2 exports + fixtures |

P20 — annual leave display
5. leaveStatusText(record) → { text, tone } ("Cancellation requested" when cancellationRequestedAt, else "Pending approval" / "Approved" / "Rejected"; tone pending/approved/rejected). Replaces Views/HolidayView.swift:2384 statusText and :2393 statusColor.
6. upcomingLeave(records, todayKey) (not rejected, ends today or later) and leaveRequestsWaiting(records, todayKey) (pending, cancellation requested, or rejected ending today or later). Replaces HolidayView.swift:1396-1400 and the "Your requests" filter about L1428-1434.
7. leaveDisplaySpans(records, timeZone) → [{ ids, startKey, endKey, title, dayCount, status }]. Replaces Views/AnnualLeaveDashboardUI.swift:141 displaySpans, :111 bookingTitle, :96 dayCount, :102 singleDay, :186 canMerge.
8. teamLeaveAway({ people, records, todayKey, soonDays: 14 }) → { awayToday, awaySoon, daysBooked }. Replaces HolidayView.swift:1212 teamAwayTodayCount, :1217 teamAwaySoonCount, :1230 teamDaysBooked, :1239 teamAway.
9. leaveAlsoOff(request, records, people) → names. Replaces HolidayView.swift:2257 conflictingApprovedOperatives (matched on assignedApprover).
10. teamCalendarDayStyle({ entries, blockReason }) → "manyAway" | "pending" | "approvedFull" | "bankHoliday" | "weekend" | "none". Replaces HolidayView.swift:974-990 (two or more away = manyAway, owner request 25 Nov). Colours stay in each app.
11. parseHolidayDocument also returns cancellationRequestedAt (ISO or null) so leaveDecisionQueue sees old documents that have only the timestamp (lib/canonical/holidayDocument.ts:197).
Tests: a fixture month with pending, approved, rejected, cancellation and half days; spans merge exactly as iOS.
| Web | iOS | Android | Shared rule |
| leave pages call them where web shows the same thing | HolidayView / AnnualLeaveDashboardUI call the engine | Annual leave gets filters, spans, hero, calendar, Also off | 6 exports + reader field + fixtures |

P21 — people lists
12. operativeSearchRank(person, query) → number | null and sortByOperativeSearch(people, query). Replaces Views/ManageOperativesSearch.swift:10 (AND of tokens over first, surname, full name, email, mobile; rank 0-5; then name). Called at Views/OperativesView.swift:291/293/407/421.
13. rosterBadges(person, tab) → [{ kind, label, tone }]. Replaces ManageUserRowView in Views/ManageUsersView.swift (~L998). Colours stay in apps.
14. deleteUserBookingSummary({ person, managerBookings, labourBookings }) → { managerCount, labourCount, message }. Replaces ManageUsersView.swift:172-211 alert copy.
15. emailFormatValid(email) → boolean. Replaces Views/AddUserView.swift:1704 regex and Edit User step 7 (share with P12's pattern).
16. staffPermissionDefaults(user) → forced toggles. Replaces staffMaterialsAlwaysOn at Core/UserStore.swift:3555 and Views/ManageUsersView.swift:4546.
17. rosterListFilter(people, { text, segment }) for Managers and Operatives. Replaces Views/ManagersView.swift:39 filteredManagers and the advanced filter in OperativesView.swift:407-421.
18. qualificationNameTaken(name, existing) → boolean ("A qualification with this name already exists."). Replaces Views/QualificationsManagementView.swift:305 and :446.
| Web | iOS | Android | Shared rule |
| people pages call them where the same | ManageUsers / Operatives / Managers / AddUser call the engine | People screens use them | 7 exports + fixtures |

P22 — pay
19. timesheetsLandingIsAdmin(user) → boolean. Replaces Views/InvoicingView.swift:83 and :4922 (super admin, adminAccess or role admin). Check first whether an existing permission export already answers it.
20. jobNumberSuggestions(jobs, query) → up to 6 job numbers. Replaces InvoicingView.swift:8930-8942.
21. TIMESHEET_LOOKBACK_PERIODS = 24, used for previous pay periods. Replaces InvoicingView.swift:2345 and :2481.
22. timesheetRateChangeNotes(input) → string[] for the PDF. Replaces InvoicingView.swift:9734 rateChangeNotes; reuse timesheetPayRateChangeNotice if it already gives the same lines. Also timesheetPdfFileName and the PDF's ordered fields (meta labels, columns, total label) as data.
23. EMAIL_ATTACHMENT_LIMITS { maxFiles: 80, maxBytes: 10 MB } and emailExportRetry rule (one id reused on retry). Replaces Core/AppEmailClient.swift:28-30 and InvoicingView.swift:10872.
| Web | iOS | Android | Shared rule |
| timesheet pages / email call them | InvoicingView / AppEmailClient call the engine | Timesheets (wave 5) | exports + constants + fixtures |

P23 — organisation settings
24. organisationRoleCounts(users) → { admins, managers, operatives, text: "n admin · n managers · n ops" }. Replaces Views/OrganisationSettingsHubView.swift:60-74.
25. formatUkPostcode(text) and isUkPostcode(text). Replaces Core/UKPostcodeText.swift:26/31/38.
26. sanitizePayrollTimePolicy(policy) → policy with invalid times reset to defaults. Replaces Views/OrganisationWorkingHoursView.swift:1252.
27. materialCutOffOptions() → minutes 0…23:30 in 30-minute steps. Replaces Views/OrganisationMaterialCutOffSettingsView.swift:150.
28. weekendCoverageAutoFill(day, workingHours) → coverage day. Replaces the auto-fill in Views/OrganisationWarningsSettingsView.swift setCoverage (~L574); reuse resolveWeekendCoverageDay if it is already the rule.
29. parseLeaveDaysText(text) → number | null (comma as decimal point). Replaces Core/AnnualLeaveEntitlementDraft.swift:34 and Views/ManageUsersView.swift:2017.
| Web | iOS | Android | Shared rule |
| settings pages call them where the same | settings views call the engine | Settings (wave 6) | 6 exports + fixtures |

P24 — home, warnings, wholesalers
30. JOB_TASK_LIMIT = 500 and jobsAtTaskLimit(jobs, taskCounts). Replaces Views/HomeView.swift:1620-1624 and Core/ProjectTaskStore.swift:156.
31. HOME_METRIC_CATALOGUE (ids, long and short titles) and defaultHomeMetrics(user). Replaces Views/HomeOverviewCustomization.swift:9-40.
32. homeQuickActions(user) → allowed ids and default order. Replaces Views/HomeQuickActionRegistry.swift:74 and defaultOrderedIds :319.
33. formatMissingHours(hours) → text as iOS prints it today (%.1f, so 7.25 → "7.2"; ask the owner whether to keep that rounding). Replaces Views/WarningsDetailView.swift:998.
34. wholesalerSearch(list, query) and wholesalerStats(list). Replaces Views/WholesalersRevampViews.swift:54-56 and its stats.
| Web | iOS | Android | Shared rule |
| home / warnings / wholesalers call them | those views call the engine | Home, Warnings, Wholesalers | exports + constants + fixtures |

P25 — Android's remembered organisation
35. ANDROID_SESSION_ORGANIZATION_STORAGE_KEY (next to IOS_SESSION_ORGANIZATION_STORAGE_KEY and WEB_SESSION_ORGANIZATION_STORAGE_PREFIX), and chooseSessionOrganization accepts it. No iOS change.
| Web | iOS | Android | Shared rule |
| none | none | session start uses it | new constant + RULEBOOK.md |

P26 — jobs, deadlines and warning settings found while building Android screens
36. jobQueryPlan: for a non-staff viewer, also read the jobs of the viewer's tasks and deadlines (an input like { taskJobIds, deadlineJobKeys }), not only the booking project ids. Today lib/canonical jobQueryPlan reads booking ids only, and iOS does the same (Rulebook+JobAccess.swift:538, FirebaseBackend+ReadPlans.swift:148), so an operative never sees a job they reach only through a task or a deadline, even though visibleJobs would allow it. Ask the owner whether operatives should see those jobs (web, iOS and Android would all change). Test: operative with a task on job X and no booking on X gets X in the plan.
37. deadlinesForOperative(deadlines, viewer) → the deadlines an operative sees, and deadlineCreatedAt(history) → ISO or null for deadlineDisplay's pace. Replaces iOS's Swift assignee filter in the deadlines screen and the "created" history lookup. Test: an operative sees only deadlines assigned to them; a deadline with no start date gets a pace line from its created date.
38. Export resolveWarningDetectionRaw(topLevel, nested) (it exists in lib/canonical and only runs inside dailyOverviewSettings), so settings pages read warning settings stored under settings.warningDetection the same way.
| Web | iOS | Android | Shared rule |
| jobQueryPlan callers pass the new ids; deadlines page uses the filter | ReadPlans and the deadlines screen call the engine | Projects lists, Deadlines for operatives, Warnings settings | 2 exports + 1 export made public + fixtures |

P27 — materials, catalogue, wholesalers, qualifications
39. formatMaterialDeliveryRequired: add a variant that takes milliseconds (or ISO) instead of a JS Date, so it can be called with JSON. Same text as today.
40. materialsNearestDayWithLines(dayKeys, lines, todayKey) → dayKey. Replaces the iPhone's jump to the nearest day with lines on the Materials week.
41. materialCatalogueStats(items, todayKey) → { brands, categories, addedToday }. Replaces the catalogue header counts in Swift.
42. wholesalerOrderStats(wholesaler, sendRecords) → { totalOrders, lastOrderAt, recent } and the matching of sends to a wholesaler (Swift today). Wholesaler search and stats are item 34; the city and UK address use item 25.
43. parseQualificationDocument(id, data) → the library record including its id. iOS parses these in Swift.
44. canManageOrganisationQualifications(user), canAccessWholesalers(user) and the materials permission gates, if no existing export answers them (check effectivePermissions first).
45. Use item 15's emailFormatValid for the wholesaler mail button.
| Web | iOS | Android | Shared rule |
| materials / catalogue / wholesalers pages call them where the same | Materials, catalogue, wholesalers, qualifications views call the engine | those screens | exports + fixtures |

P28 — site audits, variations, health & safety, site map
46. siteAuditsForViewer(audits, viewer) and canViewSiteAudit(audit, viewer). Replaces iOS siteAuditsForCurrentUser / canViewSiteAudit (Swift). Android shows operatives "Couldn't load the rules" on job audits until this exists.
47. siteAuditListStats(audits) → type chips with counts and "Last submitted…".
48. healthSafetyHubStats(doc, viewer, todayKey) → scheduled / visible split, overdue, signed / total, the operative's own talks; plus the bundled toolbox library titles as data.
49. siteMapPlacement(jobs) (iOS SiteMapPlacementRules) and siteMapJobShown(job, { showCompleted }).
50. The legacy UUID spelling of the variation parent id in the variations query plan (iOS queries both spellings in Swift).
51. A day-and-time text in the organisation's zone ("8 Dec 2026, 14:05") for history and removed-evidence times, if no export already gives it.
| Web | iOS | Android | Shared rule |
| site pages call them where the same | site audit, H&S, site map and variations views call the engine | those screens | exports + fixtures |

P29 — menu, job cards and leave found while building Android
52. Web's menu (lib/navigation/dashboardNavigation.ts, getDashboardNavItems) passes the parsed User to navigationPages without organizationSuperAdmin, so an organisation's creator with no stored admin flag gets fewer pages on web than iOS will (the P17 hand-off says iOS passes it from isOrganizationSuperAdmin). Pass it on web too. Ask the owner if unsure.
53. worksCardsForList(jobs, nowMs, timeZone, roster) → one answer per job (status, progress, deadline, type display, manager name), so a whole list is one call and the roster is sent once. Today each job sends the roster again.
54. leaveReportFirstDayKey(person, operativeRows, leaveRecords) → the first day the annual leave report offers. Web uses the earliest of employmentStartDate and the earliest leave; iOS uses the operative row's start date, else createdAt (with a linkedUserId fallback). Ask the owner which is right, then one rule.
55. annualLeaveBalance also returns the allowance including adjustments (iOS adds allowanceBeforeAdjustments + adjustmentDays in Swift), and the taken-ring fraction.
56. iOS: gate the leave report with canViewAnnualLeaveAdjustments (as web does) instead of its Swift admin-only Edit User check. (iOS part only; no web change.)
P31–P36 — found later the same night (items 57, 58 and 62: report only)
57. Balance while the pay record can't be read: after iOS's 5 s wait, iOS passes payProfileRead false, the rulebook then has no employment type and iOS shows a whole-year figure. Android shows "not available" instead. Decide in the rulebook: should annualLeaveBalance (or a new annualLeaveBalanceReadiness) say "can't count yet" when privatePay is on and the pay record was not read? Owner decision; if yes, both apps follow it.
58. Bank holidays per country: Android and iOS fetch them from Nager.Date. For a country Nager has no data for, there are none. Propose a web-owned source (or a stored list per organisation) so all three apps agree. Report only; no change unless the owner approves.
59. Getting started card: export the team count onboardingChecklist needs (the organisation's people without the company's creator, plus pending invites), e.g. onboardingTeamCount(users, organization, invites). iOS GettingStartedHomeCard and web HomeScreen.tsx count it in their own code; without it Android can't show the card (Android known issue #35).
60. Job "View" page (hide a job from operatives): add jobHiddenFromOperative(job, userId) (or jobVisibilityRows) so all apps tick the same way. Today iOS ticks by exact id match in Swift; the rulebook's visibleJobs ignores case and a "user:" prefix (Android known issue #31).
61. Job "Active users": export jobActiveUsers and canViewJobActiveUsers. iOS works out the list and its gate in Swift; only the count is in the rulebook (Android known issue #32).
62. Question for the owner: permissionLevelOf ignores organizationSuperAdmin, so a company creator stored as a manager can't manage insurance (canManageOrganizationCompliance) on iOS or Android, though navigationPages treats them as Super Admin. Should the permission level read the flag? Report only unless the owner approves.
63. (P36) Who sees Clients and Job types: add the pages to navigationPages (NAVIGATION_PAGE_KEYS gets clients and jobTypes), or export canViewClients(viewer) and canViewJobTypes(viewer). iOS hides Clients in operative mode and shows Job types to admins only (MainMenuCatalog.swift lines 151 and 276), in Swift. Android keeps both pages closed until this rule exists (Android known issue #37).
| Web | iOS | Android | Shared rule |
| menu passes the flag; works lists call worksCardsForList | NavigationPages passes the flag; works lists, leave report, balance | Menu, Projects lists, leave report, balance | 3 exports + fixtures |

PROVE IT
- Every new export has a test and a contract fixture; npm test, typecheck, lint and build green.
- Where web now calls a moved rule, its screens show the same as before.

REPORT BACK
- PR link and the new rulebook version.
- Each export's name and input/output, and any item you reused instead of adding.
- Every owner question asked and the answer.
- The iOS hand-off file name.
```

END OF PART A

---

## PART B — paste into the iOS chat, only after PART A's PR is merged

```text
Task: make the iPhone call the shared rulebook for the rules web rulebook <VERSION> just added (P12, P13, P18 rest, P20–P24, P26–P29, P31, P32, P35). No behaviour change unless the web report names an owner-approved change (P26 item 36: operatives seeing task and deadline jobs).

Read first: web docs/ios-handoff/LATEST.md and docs/RULEBOOK.md for <VERSION>.

RULES
- Own branch and PR through this repo's normal process, independent review, no merge without the owner.
- Nothing the user sees changes, except where the web hand-off names an owner-approved change.
- If the engine has no answer, show "Couldn't load the rules — try again" or hide the item; never fall back to the old Swift.

STEPS
1. If earlier hand-offs (1.118.1 to 1.122.2: P16, P17, P18, P19) are not done yet, finish those first, as their own PRs.
2. Sync with scripts/sync-rulebook-from-web.sh in its own "Sync rulebook <VERSION>" PR. rulebook-guard must pass.
3. Add a CanonicalBusinessEngine wrapper for each new export, like the existing ones.
4. Before deleting any Swift, run the old Swift and the engine side by side on every new contract fixture and list each difference. Any difference the hand-off does not name: stop and report it.
5. Switch each caller to the engine and delete the Swift copy:
   - AuthFormValidation (AuthenticationView, PasswordResetView).
   - OrganizationTrialPolicy and FirebaseBackend+OrganizationMembership rejectTrialBlockedOrganizationIfNeeded.
   - FirebaseBackend roster admin/listed marks (about L5370); Daily Overview uses dailyOverviewMayPublish.
   - HolidayView statusText/statusColor choice, upcoming and "Your requests" filters, team away/soon/days booked, conflictingApprovedOperatives, team day style; AnnualLeaveDashboardUI displaySpans/bookingTitle/dayCount.
   - ManageOperativesSearch, ManageUserRowView badges, Delete User alert counts, AddUserView email check, staffMaterialsAlwaysOn, ManagersView/OperativesView filters, qualification duplicate name.
   - InvoicingView admin check, job-number suggestions, 24-period look-back, rateChangeNotes and PDF fields; AppEmailClient limits and retry id.
   - OrganisationSettingsHubView counts, UKPostcodeText, sanitizePolicy, cut-off options, weekend cover auto-fill, leave days text parsing.
   - Home task-limit banner, HomeOverviewCustomization catalogue and default, HomeQuickActionRegistry, WarningsDetailView formatMissingHours, Wholesalers search and stats.
   - P27 / P28: materials, catalogue, wholesalers, qualifications, site audits, H&S, site map and variations views call the new exports.
   - P29: the works lists use worksCardsForList; the leave report uses canViewAnnualLeaveAdjustments and leaveReportFirstDayKey; the balance shows the rulebook's allowance.
   - P26: ReadPlans passes task and deadline job ids to jobQueryPlan (only if the owner approved it); the deadlines screen uses deadlinesForOperative and deadlineCreatedAt; warning settings use resolveWarningDetectionRaw.
6. Prove it: build and all tests green; contract fixtures pass; in the simulator, signed in to the test organisation as an admin, a manager and an operative, screenshot Login, Annual leave (both tabs), Manage users, Timesheets, Organisation settings, Home and Wholesalers before and after. They must match.

REPORT BACK
- PR links (sync and switch).
- The side-by-side result and every difference.
- The before/after screenshots.
- Anything unexpected.
```

### 4-factor table for PART B

| Factor | Change |
|---|---|
| Web | None (done in PART A). |
| iOS | Each Swift copy above replaced by a `CanonicalBusinessEngine` call; Swift deleted. |
| Android | None in this PR. After "Sync rulebook <VERSION>", each screen calls the same exports through `RulebookEngine`. |
| Shared rule | No change; uses `<VERSION>`. |
