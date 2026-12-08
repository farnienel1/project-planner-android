# Web briefs P16 and P17

Written 8 Dec 2026 in phase 4c. Each is a proposal for the owner, done in a web session.

## P16 — move the Daily Overview builder into the rulebook

Supersedes the Daily Overview half of P14. For a **web session** in `project-planner-web`, through web's own process (branch, PR, review, rulebook version bump). Android and iOS change nothing in this PR.

### Why

Android may not compute any business figure in Kotlin (hard rule 3). Today the Daily Overview — who is on which job, hours booked, overtime text, unbooked people, half-day leave cover, office / WFH / site survey groups, counts — is built by web **app code** (`lib/daily-overview/buildDailyOverview.ts`, 812 lines) and separately by iOS (`DailyOverviewView.swift`). The pieces it calls are mostly in `lib/canonical` already; the assembly is not. Until the assembly is one rulebook function, Android cannot show Daily Overview without writing a third copy.

### What to do

1. Add one export to `lib/canonical`, e.g. `dailyOverviewDay(input)`, that returns the same model `buildDailyOverview` returns today, with **plain JSON in and out**:
   - Days as `YYYY-MM-DD` keys, moments as ISO-8601 UTC, zone as the organisation's IANA zone. No `Date` objects in the input or the output (`day`, `today` → day keys).
   - Documents as the rulebook readers' parsed rows (`parseBookingDocument`, `parseManagerSiteBookingDocument`, `parseSubcontractorBookingDocument`, `parseJobDocument`, `parseOperativeDocument`, `parseUserDocument`, `parseHolidayDocuments`), so every app feeds it the same shapes.
   - Settings as today: payroll policy state, `warningDetection` fields, bank holiday day keys, viewer (`JobAccessViewer`) and `enforcedReads`.
   - Output: the `DailyOverviewModel` fields, with display text already made (`bookedText`, `overtimeText`, hours labels, initials, "Unknown person"), and rows referring to documents by id rather than embedding whole web objects.
2. Move into `lib/canonical` whatever web-only helpers it needs: `lib/daily-overview/bookingRowUser.ts`, `dailyOverviewToday.ts` (`dailyOverviewSettings`, `dailyOverviewInput`, `overviewPersonName`, `overviewHolidayName`), the roster lookups from `lib/staff/userRosterUtils`, `labourPersonFromUser` / `labourRosterOperative`, `orgDailyOverviewScope`, `leaveCoverageWarningsForDays`, the subcontractor booking people helpers, the holiday day-key helpers, and the `lib/scheduling/paidHours` functions it uses. `londonTime` helpers become zone-aware ones (the organisation's zone, never the device's).
3. Keep `buildDailyOverview` as a thin web wrapper over the new export so the web screen and the Home team panels do not change. `dailyOverviewToday.test.ts` must still pass unchanged — that is the proof no figure moved.
4. Add contract fixtures to `cross-platform-contract.json`: at least an admin day, a manager-scoped day, a day with overtime at two rates, a half-day leave cover row, a weekend day with weekend coverage on, and a deleted (anonymised) person.
5. Add `dailyOverviewDay` to the canonical manifest, bump the rulebook **minor** version, and update `docs/RULEBOOK.md` §6 to name it as the one Daily Overview builder.

### Done means

- One function, plain JSON in and out, exported in the packed `canonical-business.js`.
- Web's Daily Overview and Home panels show the same numbers as before (existing tests green).
- New fixtures pass under Node; Android and iOS can run them through their engines.

### 4-factor table

| Factor | Change |
|---|---|
| Web | `lib/canonical` gains `dailyOverviewDay`; `buildDailyOverview` wraps it. No screen change. |
| iOS | None in this PR. Later, through iOS's own process: `DailyOverviewView.swift` calls the export through `CanonicalBusinessEngine`. |
| Android | None in this PR. After a "Sync rulebook" PR, 4c-2b Daily Overview calls it through `RulebookEngine`. |
| Shared rule | New rulebook export + minor version bump + fixtures + RULEBOOK.md §6. |

### Also settle while there (owner decisions, from P14)

- Book-labour permission: web and iOS disagree on who may book labour from Daily Overview. Pick one and put it in the rulebook (`effectivePermissions`).

## P17 — which tabs and pages a person gets

For a **web session** in `project-planner-web`, through web's own process (branch, PR, review, rulebook version bump). Android and iOS change nothing in this PR.

### Why

Who sees which page is a "who sees what" rule, so Android may not decide it in Kotlin. Today it is app code on both sides, and they disagree in places. The root difference: web's "operative" is `permissionLevelOf(user) === 'operative'`; iOS's `isOperativeMode` is the raw `permissions.operativeMode` flag or `role == .operative` (admins never), so every "not operative" row below can differ.

| Page | Web (`lib/permissions.ts`) | iOS (`UserStore.swift`) |
|---|---|---|
| Operatives | not operative level; super admin, else `isStaffAccount` and the `operatives` toggle | not operative mode; super admin, else rulebook `canManageOperatives` |
| Managers | `permissionLevelOf` is admin | `isRosterAdmin` (Swift; may or may not match `permissionLevelOf`) |
| Wholesalers | super admin, else not operative level, staff and `wholesalersOrderHistory` | super admin, else not operative mode and staff by the raw `permissions.manager` / `adminAccess` / role (not the effective flags) and `wholesalersOrderHistory` — differs from web for a person whose stored and effective flags differ |
| Sub Contractors | `canManageSubcontractors` (rulebook) unless operative level; shown while the profile loads and when there is no user | the same, but the tab only appears when Wholesalers does |
| Help | not operative level | not operative mode |
| Home, Projects, Small Works, Annual Leave, Settings | everyone | everyone |

### What to do

1. Add one export to `lib/canonical`, e.g. `navigationPages(user, { profileLoading })`, returning the page keys the person may open, in the iPhone's order (`home`, `projects`, `smallWorks`, `operatives`, `annualLeave`, `managers`, `wholesalers`, `subContractors`, `settings`, `help`), built from `permissionLevelOf`, `isStaffAccount`, `effectivePermissions`, `isSuperAdminAccount`, `canManageOperatives` and `canManageSubcontractors`.
2. Settle the disagreements above (owner decision where it is a product choice), and record them in `docs/RULEBOOK.md`.
3. Make web's `lib/permissions.ts` page checks, `lib/navigation/dashboardNavigation.ts` and `lib/navigation/menuPermissions.ts` call it, so web cannot drift.
4. Fixtures in `cross-platform-contract.json`: admin, super admin, manager with and without each toggle, operative, a legacy user with no level flag, and the profile still loading.
5. Minor rulebook version bump; add it to the manifest.

### 4-factor table

| Factor | Change |
|---|---|
| Web | `lib/canonical` gains `navigationPages`; `lib/permissions.ts` and the dashboard menu call it. |
| iOS | None in this PR. Later, through iOS's own process: `ContentView.swift` tab lists call it through `CanonicalBusinessEngine`. |
| Android | None in this PR. After a "Sync rulebook" PR, the tab bar adds Operatives, Managers, Wholesalers, Sub Contractors and Help from its answer. |
| Shared rule | New rulebook export + minor version bump + fixtures + RULEBOOK.md. |
