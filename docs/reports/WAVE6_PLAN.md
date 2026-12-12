# Wave 6 — people and admin: plan (for the owner's go-ahead)

**Written:** 11 Dec 2026. **Rulebook:** 1.122.2 (the mirror on Android `main`).
**Read for this plan:** iOS `project-planner-ios` main e08f711 and web `project-planner-web` main d0cb6ea, including web's `firestore.rules`, `storage.rules`, `functions/index.js` and the `app/api` routes (read only; nothing written there).
**Status:** plan only. No code is in this PR. Nothing below is built until the owner says yes (questions at the end).
**Numbering:** the wave 5 plan is being written at the same time and uses proposals **P84–P94** (with P95–P99 reserved) and owner questions **Q28–Q39**. This plan skips past that range **on purpose**: its proposals are **P100–P115** (P116–P129 kept free) and its owner questions **Q40–Q53** (Q54–Q69 are used by `WEB_PROMPT_P84_P94.md`, and Q70–Q89 by the P100–P115 prompt). Known issues are named by their existing numbers only; this plan opens none.

## In plain English (for the owner)

Wave 6 is the admin side of the app: adding, changing and removing people, their roles, line managers, qualifications and pay details; sub contractors, clients and job types; creating and editing jobs; the insurance and accreditations page; and every Organisation settings page. On Android today all of these pages exist but are read only.

- **What can start without web** [Certain]: the Organisation settings pages except Warnings and leave defaults (company details without the logo and without moving the map centre, currency, working hours and overtime, schedule options, payment runs, and the cut-off switches); the Data health check; uploading, editing and removing insurance and accreditation documents and the zip download; sub contractor documents. For these, the rulebook has the rule that decides each step, none of them sends anyone a notice, and web's security rules accept them. Warnings settings stay read only until P26 item 38 (an Android save could overwrite settings Android cannot see yet). The 7-day share links wait for P110, and a person's own qualifications wait for P115 (both apps build that save in their own code).
- **Most of the people work waits on web** [Certain]. The iPhone builds the new person's records, the edit-user saves and the job record in its own Swift code: which fields, what dates, which defaults. Web does the same in its own app code. The rulebook checks them but does not build them. Android never writes its own copy (rule 3), so:
  1. **Add user** waits for one rulebook "invite plan" (P100). Adding a person writes four records and sends a real email.
  2. **Edit user** waits for one rulebook "save plan" and the rule for who may open it (P102). The iPhone does up to twelve separate saves and some carry the phone's clock.
  3. **Create and edit job** waits for the job record builder (P109). The iPhone stores the start and end dates with the phone's own calendar.
  4. **Notices.** Adding or deleting an operative, a new project, small works or client, and taking a manager off jobs all tell the admins. The words are in Swift (P101). Under your Q14 answer nothing ships without its notice, so those actions wait.
- **Already asked of web and still waiting** [Certain, the exports are not in 1.122.2]: the people lists' search, badges, email check and forced toggles (P21), the settings pages' small rules (P23), qualification documents and gates (P27), the leave report's first day (P29), the job View tick (P31), Getting started's team count (P35), and who may open Clients and Job types (P36). Wave 6 slices that need them say so.
- **Real emails and permanent changes.** Adding a person sends the invite email through web's existing email service (the iPhone does the same). Deleting a person and changing the Super Admin cannot be undone. Tests use only your test organisation and throwaway test people (Q44, Q49).
- **Everything in wave 6 is online only**, as on the iPhone; the rulebook's offline table already says so for Manage Users and the settings pages. The few it does not list yet are proposal P113. With no connection the buttons are greyed and say "Connect to the internet to change this".
- **Biggest risks:** deleting a person (permanent, and it removes their bookings); the Super Admin change; pay privacy (with the private-pay switch on, pay must never be written on the shared user record); an organisation settings save touching billing (the rules refuse it, so a wrong save fails rather than harms); two admins editing one insurance list or one firm's documents at once (handled with a transaction, as iOS).

## Scope

From the parity checklist, Part B "Wave 6": **A13** Getting started (Hide) and insurance reminder, **A25** Data health, **A40** create / edit job, assigned managers, map pin, **A41** hide job from operatives (Active users stays on P32), **A45** clients and job types, **A46** sub contractors (editors, documents), **A47** insurance & accreditations (writes, zip, share links), **A55** Manage Users row actions, **A56** Edit user and Change user type, **A57** Add user wizard and ghosts, **A58** Managers / Operatives tabs and the profile summary's "Edit profile", **A59** qualifications (editor, library, picker, My qualifications), **A60** line managers picker, sensitive fields, trade type section, **A64** annual leave report and entitlement editor, **A70–A76** Organisation settings (hub, company details, currency, working hours & overtime, leave defaults and schedule options, warnings, material cut-off, payment runs & timesheets).
Part D sections: D1 "Getting started card", "Data health"; D3 "View: hide job from operatives", "Create project", "Create small works", "Edit project / small work", "Assigned managers editor", "Map pin picker", "Clients", "New client", "Edit client", "Job types", "Sub contractors list", "Sub contractor documents", "Insurance & accreditations"; D5 "Manage Users page" to "Trade type section", "Annual leave report", "Organisation annual leave defaults", "Entitlement editor"; D6 "Organisation settings hub" to "Payment runs & timesheets"; D7 §3 Writes, §5 Notifications, §6 Integrations.

Not in this plan: Timesheets and pay pages (wave 5; the Payment runs settings page here only saves the organisation's settings); a job's Active users (P32, known issue #32); local reminders the settings pages refresh on iOS (cut-off, qualification expiry, timesheet submission: wave 4 slice 10, P70); the legacy iOS screens Create Manager, Edit Operative, Finish Operative Setup (owner decision D3: not ported); Delete Organisation (the hub's alert only tells you to email; nothing to build).

## What exists today

- [Certain] Read-only pages for all of wave 6 are on `main` (PRs #20, #22, #27, #28, #30): Manage Users with its notices, Managers and Operatives tabs, a person's page, the organisation qualification library and My qualifications, Sub contractors and a firm's page, Clients and Job types (built, closed until P36, known issue #37), Insurance & accreditations (known issue #33), the job View page (known issues #31, #32), Organisation settings hub and its eight pages (known issues #20, #22), the leave report (known issue #28), Data health (known issue #36), Home's insurance reminder and Getting started (known issue #35).
- [Certain] The write layer: `FirestoreWriter` (`core/data/.../write/FirestoreWriter.kt`) has partial `update`, `setMerge`, `create`, `transaction`, `batch` and `batchInChunks`, the P51 `CreateGuard`, and `writeMetadataFields(uid, 'android')` on every write that allows it (waves 1, 3 and 4).
- [Certain] Wrappers already on `main` that wave 6 reuses (✅ below): roster lists and segments (`PeopleRules.kt`), qualifications reading (`QualificationsRules.kt`), compliance reading (`ComplianceRules.kt`), organisation settings reading (`OrganisationSettingsRules.kt`), data health panel (`DataHealthRules.kt`), Home cards (`HomeCardsRules.kt`), the leave report (`LeaveReportRules.kt`), own-account writes (`userProfileWriteFields`, `sensitiveProfileWriteFields`, `payProfilePath`), `offlineAvailability`, `notificationCreateFields`, the viewers (`safeExternalUrl`, `storedFileKind`).
- [Certain] **Firebase Storage uploads are not on `main`.** Android reads Storage links only (`StoredFileFetcher`). Wave 6 needs an upload helper for compliance documents, sub contractor documents, certificates and the company logo. It is built once, by whichever no-web slice is built first. That will be wave 5 slice 2 (PAYE evidence, `WAVE5_PLAN.md` line 34 and slice 2: "Storage upload helper"), and wave 6 slice 3 reuses it. If wave 6 slice 3 happens to go first, it builds the same helper.
- [Certain] Nothing on Android calls web's `sendEmail` HTTP function (`onRequest`, `functions/index.js` :290; not a callable) or the `app/api` routes except Delete my account (`POST /api/account/delete`, A22). Wave 6 adds `sendEmail` (`invite_setup`) and possibly `/api/users/send-password-reset` and `/api/compliance/share-links` (Q41, Q45).

## Firebase rules that decide whether an Android write is accepted (web `firestore.rules`, read only)

- [Certain] **Auth claims decide most people writes.** `callerHomeFlags()` (line 22) reads the token's `pp` claims, not the user document. The claims are recomputed on the server by `authClaimsOnUserWrite`, `authClaimsOnMembershipWrite` and `authClaimsOnOrganizationWrite` (web `functions/index.js` lines 349, 360, 368). Android deploys and calls nothing for this. [Likely] A person whose role changes keeps their old rights on their phone until their ID token refreshes; that is the same on every app.
- [Certain] `invitations/{id}` (620–682): admins of the organisation (`orgAdminEither`), or a manager with Operatives access writing an **operative-only** invitation for an email that is free (`invitationOpsManagerWrite` 640–651, `opsManagerEmailFree` 352). `privilegeCreateTyped` (89) checks the permission flags' types.
- [Certain] `users/{uid}` create (713–760): an admin of the organisation creating someone else's document (a Super Admin flag only by the Super Admin), or a manager with Operatives access creating an operative with no privilege flags, no `hasNoLineManager` and a free email. Every create and update also passes `payStaysPrivate` (241): with private pay on, `dayRate`, `hourlyRate`, `payBasis` and the employment fields must not be written on `users`.
- [Certain] `users/{uid}` update (762–848): the admin path (`userUpdateCallerAdmin` 850, `adminUpdateKeepsTopAccount` 596), or the Operatives-manager path limited to the keys listed at 802–806 (names, phone, trade, active, line managers, leave figures, employment, pay, metadata) on a plain operative, with `writeMetadataKeysValid` (471: `updatedFrom` may be `android`, `updatedAt` must be a timestamp).
- [Certain] `users/{uid}` delete (867–888): the Super Admin deletes anyone but the organisation's creator; an admin deletes non-admins (`adminDeletesUser` 874); an Operatives manager deletes operatives (`managerMayManageOperative` 384).
- [Certain] `users/{uid}/private/taxIds` (907–915): keys **exactly** `utrNumber, vatNumber, updatedByUserId, updatedAt`, each at most 20 characters, `updatedAt == request.time`. **No write metadata.** Android already writes this correctly for My Profile (wave 3).
- [Certain] `users/{uid}/orgMemberships/{orgId}` (928–977) and `organizations/{orgId}/userEmails/{email}` (980–1030): the membership and the one-user-per-email claim that Add user writes.
- [Certain] `organizations/{orgId}` update (1103–1130): admins only (`members[uid] == 'admin'` or the `H` claim), `billingUnchanged()` (261), the creator unchanged. Every Organisation settings page writes here.
- [Certain] `projects` / `smallWorks` (1147–1190): a create needs at least one manager id and a caller who sees every job of that kind (`jobCreateAllowed`); a manager's update may not touch the manager lists (`jobUpdateAllowed`); delete admins only.
- [Certain] `clients` (1192–1195): any member may create and update; delete admins only.
- [Certain] `operatives` (1210–1236): privilege flags typed; pay and link fields need admin or an Operatives manager; a person may change only their own qualifications (`qualifications`, `qualificationExpiryDates`, `qualificationCertificateURLs`), name, phone and trade (1226–1229) — this is what lets an operative edit My qualifications. **The own-row path matches by email only**: the row's stored `email` must equal the signed-in account's email (case ignored), not the user id. A row with no email or an old email is refused for the person themselves.
- [Certain] `qualifications` and `skills` (1677–1683): managers and admins.
- [Certain] `settings/{id}` (1685–1818): `jobTypes` and `tradeTypeInventory` need a manager or admin (1805, 1813).
- [Certain] `subcontractors` (1982–2009): any member may create or update the firm; the `documents` map passes `subDocsWrite` only (1995–1996: the caller has the admin claim `E`, or is a manager with the `subContractors` flag; one added, removed or expiry-changed entry at a time, at most 20 per kind, kinds `insurance` and `rams`, path `organizations/{org}/subcontractors/{id}/documents/{file}`, `uploadedBy` = you, `expiresOn` as `YYYY-MM-DD`); delete admins only.
- [Certain] `payProfiles/{id}` (2165–2236): the listed pay keys plus metadata; admins, or a manager who may change that person's pay. `operativeDayRateHistory` (2259–2295) follows `canWriteRateRow` (2267).
- [Certain] `deletedPeople` (2361–2392): the former-person record a delete may leave (`formerCreate` 2368).
- [Certain] `memberLineManagers/{uid}` (2394–2410): keys `assignedManagerUserIds, assignedManagerUserId, hasNoLineManager` plus metadata, admins only, never your own. `memberNames/{uid}` (2412–2430): `firstName, surname` plus metadata.
- [Certain] `orgCompliance/documents` (2472–2475): admins with the compliance claim (`c`), keys only `documents, updatedAt, updatedBy, updatedFrom`.
- [Certain] `storage.rules`: profile photo `organizations/{org}/userProfiles/{uid}/profile.jpg` (189), company logo `branding/company_logo/{file}` (201–208: admins, photo or PDF, at most 5 MB), certificates `operatives/{id}/qualifications/{qid}/certificates/{file}` (236), sub contractor documents (270: `staffLike` only, that is admins and managers not in operative mode; photos and PDFs, 10 MB), compliance files `compliance/{file}` (278).
- [Certain] No seat billing: adding a person changes nothing in billing (web has no per-seat code; `billingUnchanged()` guards the organisation's billing fields). Billing stays owner and web work.

---

## Item by item

Legend: ✅ Kotlin wrapper on `main` · ➕ to add (iOS twin named) · ⛔ no rulebook export (becomes a proposal). iOS files are under `Project Planner/`.

### A70–A76 — Organisation settings pages

**iPhone:** `OrganisationSettingsHubView.swift`, `CompanyDetailsEditView.swift`, `OrganisationCurrencyView.swift`, `OrganisationWorkingHoursView.swift`, `OrganisationAnnualLeaveDefaultsView.swift`, `OrganisationWarningsSettingsView.swift`, `OrganisationMaterialCutOffSettingsView.swift`, `OrganisationInvoicingSettingsView.swift`. Saves in `FirebaseBackend.swift`: warnings `updateOrganizationWarningDetectionSettings` (:5456, dotted `warningDetection.{key}` paths), working hours `updateOrganizationPayrollTimePolicy` (:5732), payment runs `updateOrganizationInvoicingSettings` (:5739, reads the server copy first, history from `paymentRunHistoryAfterChange` with `dayKeyInOrganizationZone`), leave defaults `updateOrganizationAnnualLeaveDefaults` / `updateOrganizationAnnualLeaveSettings` (:5849, :5900), currency (:5936), cut-off (:5965, `settings.materialCutOff`), schedule options (:5992, `settings.myScheduleOptions`), company details (:6076; the map centre `defaultLatitude` / `defaultLongitude` from geocoding the address, else a London or capital-city fallback **in Swift**, `CompanyDetailsEditView.swift` :573–617), logo URL (:3559).
**Offline:** online only. The rulebook lists `settings.company_details`, `settings.currency`, `settings.working_hours_overtime`, `settings.warnings`, `settings.payment_runs`, `settings.material_order_cut_off`, `settings.schedule_options`; it has **no id for leave defaults** (P113). [Certain]
**Notices:** none. The cut-off and payment-run saves refresh the iPhone's own local reminders (wave 4 slice 10, P70); Android has none yet. [Certain]

| Step | Rulebook export | Kotlin | iOS twin |
|---|---|---|---|
| Gate, hub | `isOrganizationSuperAdmin`, `permissionLevelOf`, `canManageOrganizationCompliance`, `orgComplianceHubSubtitle` | ✅ | `OrganisationSettingsHubView` |
| Hub role counts, owner row | ⛔ | — | **P23** item 24; "Since Mon 'YY" pill → **P111** |
| Company details | `parseCompanyDetails`, `companyDetailsValidationError`, `companyDetailsWriteFields`, `companyDetailsRegionPrompt`, `normalizeCompanyCountryCode`, `organizationNameWriteFields` | ✅ ➕ | `Rulebook+OrganisationSettings.swift` |
| Postcode, logo, map centre | ⛔ | — | postcode tidy **P23** item 25; logo and the map centre rule → **P111** |
| Currency | `CURRENCY_OPTIONS`, `currencyOption`, `resolveOrganizationCurrency`, `organizationCurrencyWriteFields`, `defaultCurrencyForCountry` | ➕ ✅ ✅ ➕ ➕ | same |
| Working hours | `payrollTimePolicyTimeline`, `validatePayrollTimePolicy`, `payrollTimePolicyApplyNowWriteFields`, `payrollTimePolicyScheduleWriteFields`, `payrollTimePolicyCancelScheduleWriteFields`, `payrollTimePolicySaveConflict`, `payrollTimePolicyScheduleDateError`, `PAYROLL_POLICY_LIMITS`, `payrollPolicyTimeOnStep`, `payrollBreakTimeOnStep`, `weekdayPaidHours`, `weekdayPaidDayPreview`, `weekendDayPreview`, `weekendCountsAs*`, `payrollPolicyHistoryRows`, `overtimeMultiplierWriteFields` | ✅ ➕ (previews ✅) | `Rulebook+OrganisationSettings.swift`, `Rulebook+PayeOvertime.swift` |
| Clamping on load | ⛔ | — | `sanitizePolicy` → **P23** item 26 |
| Leave defaults | `parseAnnualLeaveDefaults`, `validateAnnualLeaveDefaults`, `leaveYearEndMonth`, `leaveYearStartMonth`, `parseMaxCarryOverDays`, `SUGGESTED_MAX_CARRY_OVER_DAYS`, `bankHolidayRegionsForCountry`, `bankHolidayRegionLabel`, `normalizeBankHolidayRegionId`, `defaultBankHolidayRegionForCountry` | ✅ ➕ | `Rulebook+Release112.swift`, `Rulebook+AnnualLeave.swift` |
| Leave defaults write, days text | ⛔ | — | `defaults.firestoreMap` and the two region keys → **P111**; "25,5" parsing → **P23** item 29 |
| Schedule options | `enabledScheduleLocations`, `scheduleOptionsWriteFields` | ✅ ➕ | same |
| Warnings | `parseWarningDetection`, `DEFAULT_WARNING_DETECTION`, `warningDetectionToFirestore`, `parseWeekendCoverage`, `resolveWeekendCoverageDay`, `activePaymentRunSummary`, `formatMaterialCutOffClock` | ✅ ➕ ➕ ➕ ➕ ✅ ✅ | `CanonicalBusinessEngine` |
| Warnings: nested settings, weekend auto-fill | ⛔ | — | **P26** item 38 (known issue #20); **P23** item 28 |
| Material cut-off | `parseMaterialCutOff`, `resolveMaterialCutOffClock`, `materialCutOffClockMinutes`, `materialCutOffToFirestore`, `formatMaterialCutOffClock` | ➕ ✅ ➕ ➕ ✅ | `OrgMaterialCutOff` |
| Cut-off time choices | ⛔ | — | 30-minute list → **P23** item 27 |
| Payment runs | `parseInvoicing`, `validateInvoicingSettings`, `invoicingToFirestore`, `paymentRunHistoryAfterChange`, `paymentRunLabel`, `paymentRunPayDate`, `paymentRunShowsMonthCoverage`, `payePaydayWriteFields`, `lineManagerReminderWriteFields`, `parseLineManagerReminderDays`, `lineManagerReminderDaysValidationError`, `defaultTimesheetSubmissionFromPaymentDay`, `timesheetSubmissionNoticeCopy` | ✅ ➕ | `CanonicalBusinessEngine`, `Rulebook+SignOffReminder.swift` |

**Writes:** `organizations/{orgId}` partial updates only, field paths (`warningDetection.clashLookaheadMode`, `warningDetection.clashLookaheadDays`, `settings.materialCutOff`, `settings.myScheduleOptions`, `invoicing.{key}`, `annualLeaveDefaults`, …) with metadata; working hours through the rulebook's apply-now / schedule / cancel builders after reading the server copy (stale-save check `payrollTimePolicySaveConflict`); payment runs read the server copy first, as iOS. Company logo to Storage `branding/company_logo/{file}` (after P111).
**Payment runs: whole map or field paths.** iOS writes the whole `invoicing` map when the server has none, and `invoicing.{key}` paths when it has one (`FirebaseBackend.swift` :5778–5790). That choice is app code, not the builder's, so it is P111 (d). Until then Android saves payment runs only when the server copy has an `invoicing` map, using field paths. With no map, the page stays read only with "Couldn't load the rules — try again". [Certain: `invoicingToFirestore` returns the fields only.]
**Warnings: read only in wave 6.** Android reads only the top-level `warningDetection` (`OrganisationSettingsData.kt` :158–163, known issue #20). iOS and web read the merged value through `resolveWarningDetectionRaw`. An Android save could overwrite the nested settings or wipe the excluded-users list that really applies. So the Warnings page stays read only until P26 item 38. [Certain]
**Company details: the map centre.** Android saves name, address and country through `companyDetailsWriteFields` and **does not touch** `defaultLatitude` / `defaultLongitude` (no geocoding, no fallback: that rule is Swift, so it goes into P111 (e)). This is honest but not complete: after an address change on Android, the stored map centre stays at the old place until the address is saved again on the iPhone or web. Slice 1 adds a known issue for this when it is built (its number is given then).
**Gaps:** P23 (counts, postcode, clamp, cut-off list, weekend auto-fill, days text), P26 item 38 (#20; Warnings save waits for it), P111 (leave defaults write, logo, hub pill, payment-runs map or paths, map centre), P113 (leave defaults offline id). Known issue #22 shrinks once P23 lands.
**Risks:** the organisation document also holds billing and members; a write that names a billing key is refused (`billingUnchanged`), so every save is a field-path update of exactly the builder's keys. [Certain] The dotted keys must go through `update`, never `set(merge)` (a dotted key in a merge is a literal field name: iOS comment at :5937). [Certain]

### A25 — Data health (the data check)

**iPhone:** `Core/DataParityMonitor.swift` (:26, `run(trigger:)` :166): for each list in `DATA_PARITY_CHECKS` this device listens to, a server `count()` of the same query; a mismatch is looked at twice (`dataParityConfirm` after `DATA_PARITY_CONFIRM_DELAY_MS`); an operative's `or` lists are summed (`dataParitySumCounts`); the device keeps a short log (`dataParityLogAppend`); the panel shows `dataParitySummary`. Read only. Triggers `DATA_PARITY_TRIGGERS`, at most once per `DATA_PARITY_MIN_INTERVAL_MS` unless "Check now".

| Step | Rulebook export | Kotlin | iOS twin |
|---|---|---|---|
| Panel | `dataCheckPanelVisible`, `dataCheckPanelEnabled`, `dataParitySummary` | ✅ ➕ ✅ | `Rulebook+DataParity.swift` |
| Which lists, when | `DATA_PARITY_CHECKS`, `dataParityCheckDefinition`, `DATA_PARITY_TRIGGERS`, `dataParityCheckDue`, `DATA_PARITY_MIN_INTERVAL_MS`, `DATA_PARITY_SKIP_REASONS` | ➕ | same |
| Compare | `dataParityCheck`, `dataParityConfirm`, `DATA_PARITY_CONFIRM_DELAY_MS`, `dataParitySumCounts` | ➕ | same |
| Log | `dataParityLogEntry`, `dataParityLogAppend`, `DATA_PARITY_LOG_LIMIT` | ➕ | same |

**Writes:** none (a device-only log). **Gaps:** none found. [Likely] Each count must be the **same query** the Android page listens with (the read plans already come from the rulebook), so slice 2 checks each list against its listener. Fixes known issue #36.

### A13 — Getting started: Hide

**iPhone:** `Views/GettingStartedHomeCard.swift`; `Core/FirebaseBackend+Onboarding.swift` `dismissOnboardingChecklist` (:21) writes `onboardingDismissWriteFields(uid)` plus `onboardingDismissedAt: server time` on the organisation, **queued offline** (no wait).

| Step | Rulebook export | Kotlin | iOS twin |
|---|---|---|---|
| Card | `onboardingChecklist`, `onboardingCardVisible`, `onboardingDismissed`, `ONBOARDING_*` copy | ✅ ✅ ➕ ➕ | `Rulebook+Onboarding.swift` |
| Hide | `onboardingDismissWriteFields` (gives `onboardingDismissedBy` only) | ➕ | same |
| Team count | ⛔ | — | **P35** (known issue #35) |

**Gaps:** P35 (the card never shows on Android until then, so Hide cannot be pressed); `onboardingDismissedAt` server time is added by the app (P114); no offline id (P113). The insurance reminder card needs nothing new.

### A47 — Insurance & accreditations: add, edit, replace, remove, zip, share links

**iPhone:** `Views/InsuranceAccreditationsView.swift`; `Core/FirebaseBackend+OrgCompliance.swift` add (:114), replace (:136), remove (:161), zip (:176), update (:242), each a **transaction** on `orgCompliance/documents` (:41) with `updatedAt: server time` (:55); `Core/OrgComplianceShareClient.swift` create (:81), list (:87), revoke (:98) against web's `/api/compliance/share-links` with the ID token as a bearer.
**Offline:** online only (no id in the table; P113).

| Step | Rulebook export | Kotlin | iOS twin |
|---|---|---|---|
| Read and show | `parseOrgComplianceDocuments`, `orgComplianceCounts`, `orgComplianceSortedEntries`, `ORG_COMPLIANCE_SECTIONS`, `orgComplianceExpiryStatus`, `orgComplianceCoverText`, `orgComplianceTodayKey`, `ORG_COMPLIANCE_LABELS` | ✅ | `Rulebook+OrgCompliance.swift` |
| Form | `orgComplianceSection`, `orgComplianceDocTypeLabel`, `orgComplianceDetailsError`, `ORG_COMPLIANCE_FIELD_LIMITS`, `ORG_COMPLIANCE_MESSAGES` | ➕ | same |
| File | `orgComplianceStoragePath`, `orgComplianceFolder`, `orgComplianceFileName`, `orgCompliancePathBelongsTo`, `uploadAllowed`, `uploadAllowedHint`, `uploadRefusalMessage`, `detectUploadContentType` | ➕ (detect ✅) | `Rulebook+UploadPolicy.swift` |
| Writes | `orgComplianceAddWriteFields`, `orgComplianceUpdateWriteFields`, `orgComplianceReplaceWriteFields`, `orgComplianceRemoveWriteFields`, `orgComplianceMergePayload`, `orgCompliancePathLinked` | ➕ | `FirebaseBackend+OrgCompliance` |
| Zip | `orgComplianceZipEntryNames`, `orgComplianceZipFileName`, `ORG_COMPLIANCE_ZIP_MAX_BYTES`, `ORG_COMPLIANCE_ZIP_MAX_DOCUMENTS`, `ORG_COMPLIANCE_ZIP_TOO_LARGE_MESSAGE` | ➕ | `orgComplianceZip` |
| Share links | `orgComplianceShareSelection`, `ORG_COMPLIANCE_SHARE_MAX_DOCUMENTS`, `ORG_COMPLIANCE_SHARE_LINK_DAYS`, `parseOrgComplianceShareLink`, `orgComplianceShareLinkState`, `ORG_COMPLIANCE_SHARE_MESSAGES` | ➕ | `OrgComplianceShareClient` |
| Route answers, error words, row text | ⛔ | — | **P110** |

**Server:** web routes `POST /api/compliance/share-links`, `GET /api/compliance/share-links?organizationId=`, `POST /api/compliance/share-links/revoke` (live for iOS). Android deploys nothing. [Certain]
**Writes:** Storage object at `orgComplianceStoragePath` first, then one transaction on `organizations/{orgId}/orgCompliance/documents` (read, rulebook builder against the stored copy, `set(merge)` of `documents.{section}` + `updatedAt: server time` + metadata). A refused or failed write deletes the just-uploaded object only when `orgCompliancePathLinked` says it is not linked (as iOS).
**Gaps:** P110 (client contract), P113 (offline id). **Risks:** the section is one array; without the transaction two admins overwrite each other [Certain]. Replace keeps the old file when the rulebook says it is still linked.

### A46 — Sub contractors: firm and operative editors, documents

**iPhone:** `Views/SubcontractorsView.swift` (firm editor, operative editor), `Core/SubcontractorStore.swift` (:103), `FirebaseBackend.saveSubcontractor` (:11045: the firm and each contact **built in Swift**, contacts' `createdAt` the phone's time) and `mergeOrganizationTradeTypes` (:11097); `Views/SubcontractorDocumentsSection.swift` and `Core/FirebaseBackend+SubcontractorDocuments.swift` upload (:98), remove (:212), expiry (:251), each a transaction (:46) with `updatedAt: server time`.

| Step | Rulebook export | Kotlin | iOS twin |
|---|---|---|---|
| Gate | `canManageSubcontractors` | ✅ | same |
| Firm write | `subcontractorWriteFields(before, next)`, `subcontractorContactId` | ➕ | `writeChangedRosterRow` |
| Firm and contact shape | ⛔ | — | **P107** |
| Trades | `parseTradeTypeInventory`, `tradeTypeInventoryWriteFields` | ➕ ➕ | `Rulebook+OperationsDocuments.swift` |
| Trade suggestions (6 / 8) | ⛔ | — | **P106** |
| Documents | `SUBCONTRACTOR_DOCUMENT_KINDS`, `SUBCONTRACTOR_DOCUMENT_LABELS`, `SUBCONTRACTOR_DOCUMENTS_EMPTY_TEXT`, `SUBCONTRACTOR_DOCUMENTS_MAX_PER_KIND`, `SUBCONTRACTOR_DOCUMENTS_FULL_MESSAGE`, `parseSubcontractorDocuments`, `subcontractorDocumentExpiryState`, `subcontractorDocumentExpiryDateText`, `SUBCONTRACTOR_DOCUMENT_EXPIRY_LABEL`, `subcontractorDocumentExpiryError`, `normalizeSubcontractorDocumentExpiry` | ➕ | `Rulebook+SubcontractorDocuments.swift` |
| Document writes | `subcontractorDocumentStoragePath`, `subcontractorDocumentsFieldPath`, `subcontractorDocumentAddWriteFields`, `subcontractorDocumentExpiryWriteFields`, `subcontractorDocumentRemoveWriteFields`, `subcontractorDocumentPathBelongsTo`, `fileDeletePermission`, `FILE_KEPT_ON_REMOVE_COPY` | ➕ | same |

**Writes:** `subcontractors/{id}` create or partial update with metadata (after P107); `settings/tradeTypeInventory` merge; documents: Storage upload, then one transaction updating `documents.{kind}` + `updatedAt: server time` (one change per write, as `subDocsWrite` demands). [Certain]
**Gaps:** P106, P107, P113. Documents need none. **Risk:** a firm's contacts list is written whole; an edit built from a stale copy drops someone else's new contact. [Likely] Slice 4b reads the server copy first.

### A59 — Qualifications: editor, library, picker, My qualifications

**iPhone:** `Views/OperativeQualificationsEditorView.swift` (save :637), `Views/QualificationsManagementView.swift` (duplicate name in Swift :305, :446), `Views/AssignQualificationsPickerView.swift`, `Core/OperativeStore.swift` add / update / delete (:978–:998), `FirebaseBackend.patchOperativeQualificationMaps` (:3770, 20 s wait), `uploadQualificationDocument` (:3460, :3625, 180 s), `deleteQualification` (:4406); `Core/UserStore.ensureOperativeProfileForAppUser` (:646) creates the person's Operatives row **in Swift** when they have none (first name else the email's first part, start date today, day rate only if the viewer may change pay), decided by `Core/OperativeProfileLinkPolicy.swift` (:60).

| Step | Rulebook export | Kotlin | iOS twin |
|---|---|---|---|
| Library browse | `qualificationLibraryFilterChips`, `rankQualificationRecords`, `qualificationSearchRecordFromItem`, `parseSkillDocument` | ✅ ✅ ✅ ➕ | `QualificationLibraryBrowser` |
| Library writes | `skillsCatalogueWrites` | ➕ | `Rulebook+PeopleDocuments.swift` |
| Library gate, reader, duplicate name | ⛔ | — | **P27** items 43–44, **P21** item 18 (known issue #24) |
| A person's qualifications | `operativeRowsForPerson`, `personQualifications`, `assignedQualificationExpiries`, `qualificationExpiryDate`, `qualificationsMissingOwnExpiry` | ✅ ✅ ✅ ➕ ➕ | `Operative.rulebookAssignedQualificationExpiries` |
| Save (inner step) | `mergeOperativeQualificationWrite`, `assignedQualificationWriteFields` | ➕ | `OperativeQualificationPatch.swift` |
| Save plan: baseline / draft / live diff, per-key set or delete, stored shapes | ⛔ | — | **P115** |
| Expiry day → moment | `organizationDayStartMs` | ➕ | `OperativeQualificationsEditorView.swift` :676 |
| Certificate | `qualificationCertificateStoragePath`, `qualificationCertificateUrl`, `uploadAllowed`, `uploadAllowedHint`, `UPLOAD_KINDS` | ➕ | `FirebaseBackend.uploadQualificationDocument` |
| Row for an app user | ⛔ | — | **P105** |

**Writes:** `operatives/{id}` partial update of the qualification maps with metadata (an operative may write their own: rules ~1228); `skills/{id}` / `qualifications/{id}` (managers and admins); certificate to Storage (rules 236).
**Gaps:** P115 (the save itself), P21 item 18, P27 items 43–44, P105, P113; reminders refresh is P70.

### A41 — Hide job from operatives

**iPhone:** `Views/ProjectDetailView.swift` `ProjectVisibilitySettingsView` (:3302): ticks with an exact `!hiddenOperativeUserIds.contains(user.id)` (:3425), toggles the set (:3431) and saves with `projectStore.updateProject(editedFrom:)` → `jobWriteFields`.

| Step | Rulebook export | Kotlin | iOS twin |
|---|---|---|---|
| Who, list | `canCreateJob`, `listedRosterUsers`, `userRosterSegment`, `visibleJobs` | ✅ | `ProjectVisibilitySettingsView` |
| Ticked, toggle, search | ⛔ | — | **P31** (known issue #31) and **P109** (d) |
| Write | `jobWriteFields(before, next)` | ➕ | `saveJobDocument` |

**Gaps:** P31, P109. Active users: P32 (known issue #32), not in wave 6.

### A40 — Create project, create small works, edit job, assigned managers, map pin

**iPhone:** `Views/CreateProjectView.swift` (end = start + 30 days with `Calendar.current`, the **phone's** calendar, :27; small works maps to CAT A, the rest to `customJobType`, :763), `Views/CreateSmallWorksView.swift` (+7 days; "End date must be after start date." where projects say "on or after"), `Views/EditProjectView.swift`, `Views/ProjectAssignedManagersEditor.swift`, `Views/MapPinPickerView.swift`; `Core/ProjectStore.swift` add (:993, :1033), update (:1145); `FirebaseBackend.saveProject` (:2367) → `jobSaveFields` → `jobDocumentPayload` (:2439, **built in Swift**: `startDate` / `endDate` / `createdAt` / `updatedAt` as Timestamps of phone dates, `manager` label, `client` map); `Core/ProjectManagerPickerSupport.resolveManagersForSave` (:142).

| Step | Rulebook export | Kotlin | iOS twin |
|---|---|---|---|
| Gates | `canCreateJob`, `canEditJob`, `canChangeJobManagers`, `canEditWorkCatalogue` | ✅ ➕ ➕ ➕ | `Rulebook+JobAccess.swift` |
| Managers | `jobManagerCandidates`, `jobManagerRequiredError`, `JOB_MANAGER_REQUIRED_MESSAGE`, `JOB_MANAGER_NO_CANDIDATES_MESSAGE`, `JOB_MANAGER_FORMER_NOTES`, `jobManagerAssignments`, `jobManagerAssignmentsOnRoster`, `jobManagerUserIds`, `JOB_MANAGER_LEVEL_LABELS` | ➕ | `Rulebook+JobManagers.swift`, `Rulebook+PeopleAccess.swift` |
| Partial write | `jobWriteFields(before, next)` (groups `JOB_MANAGER_WRITE_GROUP`, `JOB_ADDRESS_WRITE_GROUP`, `JOB_PIN_WRITE_GROUP`), `jobWriteWithoutManagerList`, `JOB_MANAGER_LIST_FIELDS` | ➕ | `jobSaveFields` |
| Job types, clients | `parseJobTypesDocument`, `mergeJobTypeCatalogues`, `jobTypeStoredFields`, `canonicalJobTypeName`, `parseClientDocument`, `jobClientId` | ✅ ✅ ➕ ➕ ✅ ➕ | same |
| The job document, dates, defaults, validation words, required count | ⛔ | — | **P109** |
| Map pin, default centre, address or pin | ⛔ | — | **P110**-style owner decision Q47 and **P49** (known issue #44) |
| "New Project" / "New Small Works" notice | `companyActivityRecipients`; words and id ⛔ | ➕ | `notifyProjectCreated` (:731), `notifySmallWorksCreated` (:744) → **P101** |

**Writes:** `projects/{id}` or `smallWorks/{id}` create (whole, at least one manager) or partial update with metadata; a manager without the toggle sends no manager-list keys (`jobWriteWithoutManagerList`). Notices to admins.
**Gaps:** P109, P101, P49, P113; P51's date convention applies to `startDate` / `endDate`. **Risk:** a job date stored at the phone's midnight in another zone shows on the wrong day for everyone. [Certain, same cause as P51]

### A45 — Clients and job types

**iPhone:** `Views/ClientsView.swift`, `Views/CreateClientView.swift`, `Views/EditClientView.swift` (delete confirm :153), `Core/ProjectStore.swift` add / update / delete client (:1216, :1236, :1245), `FirebaseBackend.saveClient` (:2675, shape in Swift, written through `clientWriteFields`), `deleteClient` (:2774); `Views/JobTypesManagementView.swift` (exact-match duplicate "This job type already exists" in Swift, add :205), `ProjectStore.addJobType` / `removeJobType` (:1432, :1441, result not reported) → `jobTypesChangeWriteFields`.

| Step | Rulebook export | Kotlin | iOS twin |
|---|---|---|---|
| Who may open | ⛔ | — | **P36** (known issue #37) |
| Client write | `parseClientDocument`, `clientWriteFields(before, next)` | ✅ ➕ | `writeChangedRosterRow` |
| Client shape, words | ⛔ | — | **P108** |
| Job types | `parseJobTypesDocument`, `mergeJobTypeCatalogues`, `jobTypesWriteFields`, `jobTypesChangeWriteFields`, `canonicalJobTypeName`, `DEFAULT_JOB_TYPE_NAMES` | ✅ ✅ ➕ ➕ ➕ ➕ | `Rulebook+OperationsDocuments.swift` |
| Job type duplicate | ⛔ | — | **P108** |
| "New Client Created" notice | words and id ⛔ | — | `notifyClientCreated` (:721) → **P101** |

**Writes:** `clients/{id}` create / partial update / delete (admins); `settings/jobTypes` change. **Gaps:** P36, P101, P108, P113.

### A55, A58 — Manage Users row actions, profile summary, account status, Change Super Admin, Delete

**iPhone:** `Views/ManageUsersView.swift` (page :13, Delete alert and `deleteUser` :5064, sign-up email :1203 / :4963, verification :4855, Change Super Admin :4084), `Views/UserProfileSummaryView.swift`; `Core/UserStore.swift` `canOpenEditProfile` (:2266, **Swift**: `canEditTargetUserPermissions`), `canDeleteUser` (:2422, rulebook `userDeleteRefusal`), `deleteUser` (:2759: reads the person's labour and manager bookings by id chunks **in Swift**, decides the former-person record, then `userDeleteWrites` in batches), `transferSuperAdmin` (:2658 → `superAdminTransferWrites`), `updateUserActiveStatus` (:4472 → `userActiveWrites`, one batch); `Core/UserStore+PeopleAccess.swift` `removeFromManagedJobs` (`changeRemovesJobManager`, `jobManagerRemovalWrites`, then "taken off N jobs" to admins).

| Step | Rulebook export | Kotlin | iOS twin |
|---|---|---|---|
| Lists and notices | `rosterListFor`, `rosterSegment`, `usersMissingLevel`, `usersMissingLineManager`, `usersMissingPayRate`, `PAY_RATE_REQUIRED_MESSAGE`, `accountTypeSyncState`, `ACCOUNT_TYPE_OUT_OF_SYNC_MESSAGE`, `userLevelLabel`, `ghostBadgeLabel` | ✅ ✅ ✅ ✅ ➕ ➕ ➕ ➕ ✅ ✅ | `RulebookRosterLists`, `Rulebook+UsersPay.swift`, `Rulebook+PermissionLevels.swift` |
| Search, badges, filters | ⛔ | — | **P21** items 12, 13, 17 |
| Open Edit user | ⛔ | — | **P102** (a) |
| Deactivate / reactivate | `userActiveWrites` | ➕ | `Rulebook+PeopleAccess.swift` |
| Off their jobs | `changeRemovesJobManager`, `jobManagerRemovalWrites`, `jobManagerRemovedNoticeText`, `JOB_MANAGER_REMOVED_NOTICE_TYPE`, `companyActivityRecipients` | ➕ | `removeFromManagedJobs`; row id → **P101** |
| Delete | `canDeleteUser`, `userDeleteRefusal`, `USER_DELETE_REFUSAL_MESSAGES`, `userDeleteWrites`, `bookingsToRemoveOnOperativeDelete`, `formerPersonRecordFields` | ➕ | `UserStore.deleteUser` (`callJSON("userDeleteWrites")`) |
| Delete reads, counts, batches | ⛔ | — | **P103** (+ **P21** item 14) |
| "Operative deleted" notice | words and id ⛔ | — | `notifyOperativeDeleted` (:676) → **P101** |
| Change Super Admin | `superAdminTransferWrites`, `isOrganizationSuperAdmin` | ➕ ✅ | `transferSuperAdmin` |
| Super Admin candidates | ⛔ | — | **P103** |
| Password reset, resend sign-up, verification | `sendEmail` (`invite_setup`, `password_reset_link`); web route ⛔ contract | — | **P104** |

**Offline:** `users.inactive`, `users.role`, `users.invites` are online only in the table; delete and the Super Admin change have no id (P113).
**Writes:** batches (`userActiveWrites`, `userDeleteWrites`, `superAdminTransferWrites`, `jobManagerRemovalWrites`) through `FirestoreWriter.batchInChunks`, metadata where the rules allow; inbox rows to admins.
**Risks:** delete is permanent and removes the person's bookings; the Super Admin change moves the top account. Both are copied with the iPhone's confirmation words and tested only on throwaway test people (Q49).

### A56, A60, A64 — Edit user, Change user type, line managers picker, sensitive fields, trade, entitlement editor, leave report

**iPhone:** `Views/ManageUsersView.swift` `EditUserView` (:1555), save checks (`saveChanges` :4411) and up to twelve writes (`runPersistUserEdits` :4509); Change user type sheet (~:2795) → `UserStore.changeAccountType` (:3676, `accountTypeChangeWrites`); `UserStore` writes: permissions (:3524, Swift draft merge and `staffMaterialsAlwaysOn`), identity (:3032), leave entitlement (:3856 → `FirebaseBackend.updateAnnualLeaveEntitlement` :6860, **clamped in Swift** 0–366 days and months 1–12, `updatedAt` the **phone's** time), start date (:3923), leave on / off (:3941, phone time), employment type (:3968 → `applyEmploymentTypeChange`), Operatives-row fields and line managers (:4037 → `memberLineManagerWriteFields`), trade (:4316, phone time), day rate (:4377 → `payRateChangeWrites`), billing (:1984 → `sensitiveProfileWriteFields`); photo (:4290; P58). `Views/LineManagersMultiSelectSheet.swift`, `Views/SensitiveFieldRow.swift`, `Views/StaffTradeTypeFormSection.swift` (`Models/StaffTradeType.swift` presets **in Swift**), `Views/AnnualLeaveEntitlementEditor.swift`, `Views/HolidayReportView.swift`.

| Step | Rulebook export | Kotlin | iOS twin |
|---|---|---|---|
| Who may open, which sections | `canViewPersonPay`, `canChangePersonPay`, `canViewSensitiveProfile`, `canWriteMemberName`, `memberNameWriterManagesOperative`; the page gate ⛔ | ✅ ➕ ✅ ➕ ➕ | `UserStore.canOpenEditProfile`, `canEditName` → **P102** (a) |
| Name | `memberNameValidationError`, `memberNameWriteFields`, `memberNameEditTarget`, `MEMBER_NAME_*` | ➕ | `Rulebook+MemberNames.swift` |
| Email change | `selfEmailChangeAction`, `SELF_EMAIL_INVALID_MESSAGE` | ➕ | `updateUserIdentityProfile` |
| Permissions | `permissionToggleRows`, `PERMISSION_TOGGLE_CATALOGUE`, `lockedPermissionFields`, `keepStoredLockedPermissions`, `withoutLockedPermissionWrites`, `ADMIN_LOCKED_PERMISSION_MESSAGE`, `SUPER_ADMIN_SELF_MANAGE_MESSAGE`, `MANAGER_PERMISSION_TOGGLES`, `OPERATIVE_PERMISSION_TOGGLES` | ➕ | `Rulebook+PermissionLevels.swift` |
| Forced toggles | ⛔ | — | **P21** item 16 |
| Change user type | `accountTypePermissions`, `accountTypeWritePermissions`, `accountTypeChangeWrites`, `changeRemovesJobManager` | ➕ | `changeAccountType` |
| Line managers | `lineManagerCandidates`, `lineManagerOptions`, `lineManagerSelectedIds`, `lineManagerSelectionAfterLevelChange`, `lineManagerRequired`, `lineManagerRequiredError`, `canChangeLineManager`, `lineManagerChangeBlock`, `lineManagerChanged`, `hasActiveLineManager`, `lineManagerSummary`, `memberLineManagerWriteFields`, `orgLineManagerEditTarget` | ➕ (summary ✅) | `Rulebook+LineManagers.swift`, `Rulebook+OrgLineManagers.swift` |
| Pay | `payEditorStartingValues`, `payRateRequiredError`, `payRateChangeWrites`, `payRateHistoryWriteFields`, `applyEmploymentTypeChange`, `employmentTypeTransition`, `employmentEffectiveLabel`, `sharedDocumentPayWrite`, `payProfileWriteFieldsFromProfileWrite`, `payProfilePath` | ✅ ➕ ➕ ➕ ➕ ➕ ➕ ➕ ✅ ✅ | `Rulebook+UsersPay.swift`, `Rulebook+PayPrivacy.swift` |
| Sensitive fields | `canViewSensitiveProfile`, `resolveSensitiveProfile`, `maskSensitiveValue`, `SENSITIVE_VALUE_MAX`, `SENSITIVE_HELD_BY_ADMIN_COPY`, `sensitiveProfileWriteFields`, `sensitiveProfileDocPath` | ✅ (copy ➕) | `SensitiveFieldRow` |
| Trade | `parseTradeTypeInventory`; presets and "Other" ⛔ | ➕ | `StaffTradeType` → **P106** |
| Leave entitlement | `ANNUAL_LEAVE_ALLOWANCE_COPY`, `validateLeaveYearMonths`, `LEAVE_YEAR_MONTHS_MESSAGE`, `leaveYearEndMonth`, `leaveYearStartMonth`, `annualLeavePendingOmitFields`, `USER_ANNUAL_LEAVE_FIGURE_FIELDS`, `applyRemainingOverride`, `annualLeaveBalance` | ➕ (balance ✅) | `Rulebook+Release112.swift`, `AnnualLeaveEntitlementDraft` |
| Clamp, days text | ⛔ | — | **P102** (b), **P23** item 29 |
| The partial user write | `userProfileWriteFields(before, next)` (groups line managers, pay, employment, names; locked permissions kept) | ✅ | `FirebaseBackend` |
| What `next` is, order, server time, check order | ⛔ | — | **P102** (b), (c) |
| Leave report | `canViewAnnualLeaveAdjustments`, `leaveReportYears`, `leaveReportRows`, `annualLeaveReportYearMonths`, `annualLeaveEmploymentInput` | ✅ | `HolidayReportView`; first day **P29**, year pill title **P112** |

**Offline:** `users.role`, `users.line_manager`, `users.employment_status`, `users.pay_rate` are online only. [Certain]
**Writes:** `users/{uid}` partial updates (`userProfileWriteFields` diff, metadata, server `updatedAt`); `payProfiles/{uid}` with private pay on; `operativeDayRateHistory` rows; `memberLineManagers/{uid}`, `memberNames/{uid}`; `users/{uid}/private/taxIds` (server time, no metadata); a photo after P58.
**Gaps:** P102, P106, P21 items 15–16, P23 item 29, P29, P58, P112. **Risks:** the iPhone's save is up to twelve separate writes; one refused half-way leaves the earlier ones saved ("Could Not Save"). Web already saves the profile in one batch, but the type change goes first as its own batch and the tax ids last, one after another (`sequenceProfileSave`, `EditUserProfile.tsx` about L1148–1154; `userStore.ts` L437–475). Q50 asks whether to copy the iPhone or wait for one shared save. Pay privacy: with private pay on, a pay key on `users` is refused by the rules (`payStaysPrivate`); the rulebook's `sharedDocumentPayWrite` decides it. [Certain]

### A57 — Add user wizard (and ghosts)

**iPhone:** `Views/AddUserView.swift` (`createUser` :1556, ghost :1481, email regex in Swift, step checks); `Core/UserStore.inviteUser` (:2483) → `FirebaseBackend.createUserInvitation` (:7797): the invitation map **built in Swift** then checked by `invitationCreateFields` (`createdAt` the phone's time), leave defaults taken from the organisation and **clamped in Swift**, `timesheetsEnabled` from `AppUser.defaultTimesheetsEnabled`; then the `userEmails` claim, the placeholder user (`AppUser` built in Swift, `createdAt` the phone's time, role chosen in Swift) and the pay profile, **one after another** (web: one batch, `lib/orgSetup/inviteUserCore.ts` :251); tax ids; then `sendInvitationEmail` (called :8215, defined :8224 → `sendEmail` template `invite_setup` with `{ invitationId }`); `notifyOperativeInvited` (`NotificationService.swift` :701) for operatives. Ghosts: `Core/UserStore+Ghosts.swift` `createGhost` (:18 → `ghostCreateWrites`, which already returns the documents and `serverTimestampFields`), `giveGhostAppAccess` (:82 → `ghostUpgradeWrites`).

| Step | Rulebook export | Kotlin | iOS twin |
|---|---|---|---|
| Form rows | `ghostAddFormRows`, `ghostToggleVisible`, `ghostAccountsEnabled`, `canCreateGhost`, `GHOST_*` copy, `addUserPermissionDefaults`, `permissionToggleRows`, `permissionsWriteMap`, `defaultTimesheetsEnabled` | ➕ | `Rulebook+Ghosts.swift`, `AddUserPermissionSeeding` |
| Checks | `userMissingLevel`, `USER_MISSING_LEVEL_MESSAGE`, `payRateRequiredError`, `ghostCreateError`, `ghostRate`, `validateLeaveYearMonths`, `usersWithSameName`, `DUPLICATE_NAME_*`, `sameNamePersonContactLabel`, `inviteEmailOrgLookupConstraints`, `resolveInviteEmailClaim`, `inviteEmailHasLiveClaim`, `invitationIsOperativeOnly`, `userCreateRequiresAgeConfirmation` | ➕ (message ✅) | `Rulebook+DuplicateNames.swift`, `CanonicalBusinessEngine` |
| Email format | ⛔ | — | **P21** item 15 |
| Invitation | `invitationCreateFields` | ➕ | `Rulebook+CreateDocuments.swift` |
| Placeholder, claim, pay, order, dates, defaults | ⛔ (`invitePlaceholderUserWriteFields` gives only the flags) | — | **P100** |
| Ghost | `ghostCreateWrites`, `ghostUpgradeRefusal`, `canUpgradeGhost`, `ghostUpgradeWrites` | ➕ | `UserStore+Ghosts.swift` |
| "Operative added" notice | words and id ⛔ | — | `notifyOperativeInvited` → **P101** |
| Invite email | `sendEmail` `invite_setup`; answer words ⛔ | — | `AppEmailClient` → **P104** |

**Server:** `sendEmail` Cloud Function, an HTTP `onRequest` endpoint, not a callable (web `functions/index.js` :290), template `invite_setup` (the recipient must be the invitation's email); already live for iOS. Android deploys nothing. [Certain]
**Gaps:** P100, P101, P104, P21 item 15, P113 (`users.invites` exists; ghost create has no id). **Risks:** a real email goes to the address typed (Q44); a half-written invite (invitation without placeholder) is what web's one batch prevents (Q46).

---

## Swift-only and web-app-only logic found (gaps → proposals P100–P115)

- **P100 — Add user as one rulebook write plan.** `inviteUserWrites({ organizationId, invitedBy, draft, organizationDefaults, privatePay, decision, invitationId, userId, platform })` → `{ batch: [invitation, placeholder user, userEmails claim], then: [payProfile?, taxIds?], serverTimestampFields }`. Today: iOS builds the invitation map and the placeholder in Swift (`createUserInvitation` :7797; role from flags, leave defaults clamped with `AnnualLeavePolicy.clampDaysPerYear` / `clampMonth`, `createdAt` the phone's time) and writes them one after another; web builds the placeholder in app code (`buildInvitedUserPayload`) and writes one batch with `Timestamp.now()` (`inviteUserCore.ts` :188–256). `invitationCreateFields` passes `createdAt` through. Also the resend: iOS writes a fresh invitation and closes earlier ones in Swift (`InvitationLookup.closeEarlierInvitations` :190). Owner question Q46 (batch or sequence). Same timestamp convention as P51.
- **P101 — Wave 6 company-activity notices: words and row ids.** Swift in `Core/NotificationService.swift`: "Operative added" / "{name} was added as an operative." (:701, also for ghosts), "Operative deleted" / "{name} was deleted." (:676), "New Project" / "{by} added a new project: {number} · {site}" (:731), the small works one (:744), "New Client Created" (:721); `notifyJobManagerRemoved` (:688) takes its words from the rulebook but its dedupe key carries the **phone's** clock in seconds. Web has copies in `lib/stores/inviteStore.ts`, `lib/stores/userStore.ts`. Proposal: one `companyActivityNotice(kind, input) → { type, title, message, relatedId, dedupeKey }` (the P63 pattern) with the row id from P55's `notificationDocumentId`.
- **P102 — Edit user: the gate, the save plan and its checks.** (a) `userEditAccess(viewer, target, organization)` → `{ canOpen, readOnly, canEditName, sections }` replacing iOS `canOpenEditProfile` / `canEditTargetUserPermissions` / `mayChangeEmploymentAndLeaveFields` (`UserStore.swift` :2266–:2300, Swift). (b) `userEditSavePlan({ before, draft, viewer, organization, privatePay, effectiveDates, now })` → the writes iOS `runPersistUserEdits` makes (:4509), each with its builder's fields and `serverTimestampFields` (iOS writes the phone's time as `updatedAt` in `updateAnnualLeaveEntitlement` :6860, `updateAnnualLeaveEnabled` :6901, `updateUserEmploymentType`, `updateUserStaffTradeMetadata` :7026), the leave clamp (0–366 days, months 1–12) and the permission draft merge (`UserPermissionsDraftMerge`; P21 item 16 covers only the forced toggles). (c) The check order and words of `saveChanges` (:4411: line manager lock, line manager required, pay rate, leave year, self-book off, employment date, email, day-rate date). Whether one batch is possible is owner question Q50.
- **P103 — Delete user and Change Super Admin inputs.** (a) `userDeleteReadPlan(user, roster)` → the queries iOS runs in Swift before `userDeleteWrites` (labour bookings by `operativeId` in chunks, manager schedule bookings by `userId`, the rows to keep as former people; `UserStore.deleteUser` :2759–:2950) and the batch split; P21 item 14 already asks for the alert's booking counts. (b) `superAdminCandidates(roster, current)` (iOS: active admins with a password set, Swift, `ManageUsersView` near :4084).
- **P104 — Account actions through the server.** (a) "Send password reset" for another person: iOS writes a new invitation from the phone with permission defaults decided in Swift (`FirebaseBackend.resetPassword` :1157–:1240); web calls `POST /api/users/send-password-reset` (`lib/auth/adminPasswordReset.ts`, messages `ADMIN_RESET_NOT_ALLOWED_MESSAGE`, `ADMIN_RESET_NOT_SET_UP_MESSAGE`, `ADMIN_RESET_NO_LOGIN_MESSAGE`). Proposal: one contract (route, body, answers) in the rulebook as P77 did for Delete my account, and iOS moves to it. (b) A reader for `sendEmail`'s answers (`invite_setup`, `password_reset_link`) with the words the apps show (iOS `AppEmailClient.message(for:)`, Swift). Web does not use the `invite_setup` template for Add user: it calls its own route `/api/invites/send-setup-email`, which builds the email and sends it through `sendEmail` as `web_rendered` (see `WEB_PROMPT_P100_P115.md` Q77). Owner question Q45.
- **P105 — Operatives row for an app user.** `operativeRowForAccount({ subject, viewer, operatives, bookingIds, listFromServer, todayKey, canChangePay })` → `{ action: existing | create | refuse, rowId?, fields?, message? }` replacing `OperativeProfileLinkPolicy.decide` (:60) and the row built in `ensureOperativeProfileForAppUser` (`UserStore.swift` :646: first name else the email's first part, start date "today" in the organisation's calendar (`OrganizationRulebookContext.calendar`, `UserStore.swift` :674), day rate only when the viewer may change pay). Used by Edit user → Qualifications and My qualifications when no row exists.
- **P106 — Trade types.** The preset list and "Other" (`Models/StaffTradeType.swift`: `pickerCases`, `isComplete`), the suggestion chips (up to 6 for a person's "Other", up to 8 for a sub contractor operative, `Models/TradeTypeInventory.swift`) as rulebook data and one `tradeSuggestions(typed, inventory, limit)`. Used by Add / Edit user, the firm editor and the operative editor.
- **P107 — Sub contractor firm and contact document.** `subcontractorFields(input, stored)` → the firm document (`id`, `name`, `subcontractorType`, `website` / `address` or removed, `contacts[]` with `id`, `name`, `email`, `contactNumber`, `position`, `tradeType`, `createdAt`) as iOS `saveSubcontractor` builds it in Swift (:11045, contacts' `createdAt` the phone's time), plus which trades go to `tradeTypeInventoryWriteFields`.
- **P108 — Clients and job types.** `clientFields(input)` (iOS `saveClient` :2675 shape) with its required-name rule and the "Client Created" / delete confirmation words (`CreateClientView`, `EditClientView` :153); `jobTypeNameError(name, existing)` ("Job type name cannot be empty", "This job type already exists", exact match in Swift, `JobTypesManagementView`).
- **P109 — The job document.** (a) `jobFields(input)` → the whole document for a create and the `next` for `jobWriteFields` (iOS `jobDocumentPayload` :2439: CAT A mapping, `customJobType`, the `manager` label, the `client` map, `hiddenOperativeUserIds` sorted, `usesMapPinForLocation`, the pin pair), with `startDate` / `endDate` as Timestamps at the organisation's midnight of `YYYY-MM-DD` days (iOS uses the phone's calendar) and server `createdAt` / `updatedAt` (P51 convention). (b) The form's rules: default end (start + 30 days for projects, + 7 for small works), the "n of 7" required count, "Please select a client", the two different end-date sentences, the duration text ("n days" on Create, `CreateProjectView.swift` :95–98; "m months, d days" on Edit only, `EditProjectView.swift` :454–460). (c) `resolveManagersForSave` (`ProjectManagerPickerSupport.swift` :142). (d) The View page toggle `jobHiddenOperativesAfterToggle(job, userId)` beside P31's tick.
- **P110 — Compliance share-link client contract.** The three routes' request and answer shapes and the words the apps show ("That did not work. Try again.", iOS `OrgComplianceShareClient.swift`, Swift), the active-link row ("Expires d MMM yyyy, HH:mm · Opened n time(s)" in the organisation's zone) and the created-link card's words, as rulebook exports, so Android and iOS read the server the same way (the P77 pattern).
- **P111 — Organisation settings writes the rulebook does not build.** (a) `annualLeaveDefaultsWriteFields(defaults, regionId)` → `annualLeaveDefaults` (whole map, `maxCarryOverDays` included) plus `bankHolidayRegionId` and `settings.bankHolidayRegionId` (iOS writes both, :5869–:5935, Swift `firestoreMap`); (b) the company logo: Storage path under `branding/company_logo/` and the object name, the kind of file and its limit (the Storage rule accepts a photo or a PDF up to 5 MB, `storage.rules` 201–208; how iOS prepares the file is Swift in `CompanyDetailsEditView`); (c) the hub's "Since Mon 'YY" pill and owner row in the organisation's zone; (d) payment runs: write the whole `invoicing` map when the server has none, field paths when it has one (`FirebaseBackend.swift` :5778–5790, app code); (e) the company's map centre: `defaultLatitude` / `defaultLongitude` from the geocoded address, else a fallback by country (iOS: London or the capital, Swift, `CompanyDetailsEditView.swift` :573–617), so every app sets the same centre.
- **P112 — Annual leave report year pill.** "2026" when the leave year starts in January, else "2026/27" (iOS `HolidayReportView`, Swift), as `leaveReportYearLabel(year, startMonth)`. P29 (first day) and the iOS gate change are already asked.
- **P113 — Offline ids for wave 6.** List as `onlineOnly` in `OFFLINE_ACTIONS` so every app uses the same ids: `settings.annual_leave`, `users.delete`, `users.super_admin`, `users.ghost_create`, `users.edit_profile`, `qualifications.save`, `qualifications.library`, `subcontractors.save`, `subcontractors.documents`, `clients.save`, `job_types.save`, `jobs.save`, `jobs.visibility`, `compliance.save`, `compliance.share`, and `onboarding.dismiss` (iOS queues it offline today; online only or queued is owner question Q48).
- **P115 — Qualification save plan with stored shapes.** `mergeOperativeQualificationWrite` is only the inner step. Both apps wrap it in their own code:
  - a three-way diff of the baseline (what the editor opened with), the draft and the live row;
  - per-key `FieldPath` set or delete on `qualificationExpiryDates` and `qualificationCertificateURLs`;
  - renaming `createdAtIso` / `updatedAtIso` / `endDateIso` into Timestamp fields.

  Evidence: iOS `Core/OperativeQualificationPatch.swift` :11–80 and `FirebaseBackend.swift` :3770–3831; web `lib/qualifications/qualificationPatch.ts` :1–30, :117 and `lib/stores/operativeStore.ts` :355–385. Proposal: `operativeQualificationSavePlan({ baseline, draft, live, viewer, organizationTimeZone })` → `{ set: { path: value }, delete: [path], timestampFields, refusal? }` with stored shapes, so Android passes it to `update` unchanged.
- **P114 — Server time not listed by the builders.** `onboardingDismissWriteFields` gives no `onboardingDismissedAt` (iOS adds server time); the sub contractor document and compliance transactions add `updatedAt: server time` in app code; `invitationCreateFields` passes `createdAt` through. Proposal: each answer lists `serverTimestampFields`, as `ghostCreateWrites` already does. Until then Android writes the server's time there (owner answer Q13's convention), never the phone's.

- **P116 — Payment-run mode change (found while building slice 1).** On iOS the run mode and the pay-date mode are paired in Swift: date ranges ↔ specific dates, recurring timeframe ↔ recurring date (`OrganisationInvoicingSettingsView.swift` :236–244, :506–511); a change adds two default ranges (`ensureTwoDateRanges` :538) and rebuilds the timesheet deadline rows (`parseTimesheetSubmissionList` :684). `validateInvoicingSettings` accepts an unpaired result (recurring runs with `specific_dates` and empty deadline weekdays), data iOS can never write. Proposal: `paymentRunModeChange(settings, nextRunMode)` → the settings with the paired pay-date mode, the default ranges and the rebuilt `timesheetSubmission` rows (and `validateInvoicingSettings` refusing an unpaired pair). Until then Android shows both modes as stored and edits only within them (known issue #73).

- **P118 — Compliance zip offline id and words (found while building slice 3).** List `compliance.zip` as `onlineOnly` in `OFFLINE_ACTIONS`, and add `orgComplianceZipSelection(selected, maxDocuments)` giving the tick line ("Tick documents to download them as a zip." / "n selected") and the refusals "Choose up to N documents.", "X could not be downloaded." and "X could not be opened." (today web and iOS app text, `InsuranceAccreditationsView.swift`). Until then Android uses the id (the table answers online only for an unknown id) and those words as app strings (known issue #75).

Already asked and still needed by wave 6 (not repeated here): **P21** (people lists), **P23** (settings), **P26** item 38, **P27** items 43–45, **P29**, **P31**, **P35**, **P36**, **P49** (job location), **P51** (date convention), **P55** (`notificationDocumentId`), **P58** (profile photo), **P63** pattern, **P70** (reminders). [Certain: none of their exports is in rulebook 1.122.2; checked against `canonical-manifest.json`.]

## Dependencies on earlier waves

- **Wave 1:** `FirestoreWriter` and metadata; the offline awareness and "Connect to the internet" greying. [Certain]
- **Wave 3:** `create`, `transaction`, `CreateGuard` (known issue #49). The guard covers booking and leave collections only; wave 6 creates in `invitations`, `users`, `projects`, `smallWorks`, `clients`, `subcontractors`, which carry dates, so each create waits on its builder's timestamp list (P100, P107, P108, P109) or uses the server time (P114). [Certain] `notificationCreateFields` for inbox rows. [Certain]
- **Wave 4:** `batch` / `batchInChunks` (merged with the catalogue), the viewers (A24, merged) for View on compliance, sub contractor documents and certificates; Report this file on those files (P80). No Storage upload helper is built yet; see Wave 5 below. [Certain]
- **Wave 5 (pay, being planned in parallel):** wave 5 leaves Working hours & overtime, Payment runs & timesheets and PAYE payday to wave 6 (`WAVE5_PLAN.md` line 26), so wave 6 slice 1 builds them. [Certain] Wave 5 slice 2 builds the Storage upload helper (PAYE evidence). Wave 6 slices 3, 4a, 5 and the logo reuse it, and whichever no-web slice is built first builds it. [Certain]
- **Server-side (Android deploys nothing):** `sendEmail` (`invite_setup`, `password_reset_link`), the auth-claims functions, `orgComplianceExpiryReminders` (server emails; nothing on Android), web routes `/api/compliance/share-links*` and `/api/users/send-password-reset`. App Check: the same debug token Android already uses. [Certain]

## Risks

- **Permanent deletes.** [Certain] Deleting a person removes their account documents and bookings (`userDeleteWrites`). Copied confirmation words; tests on throwaway test people only (Q49).
- **Super Admin change.** [Certain] Moves the top account; only the current Super Admin may do it. Test on the test organisation with a second admin made for it.
- **Pay privacy.** [Certain] With private pay on, pay keys belong on `payProfiles`, never on `users` (`payStaysPrivate`, rules 241). Every people write goes through `sharedDocumentPayWrite` and is tested with the switch on and off.
- **Rules refusing Android writes.** [Certain] `taxIds` refuses metadata and a phone time; `orgCompliance` refuses any key besides `documents` and metadata; `subcontractors.documents` accepts one change at a time; a manager's job update with a manager-list key is refused; the organisation document refuses a billing key. Each is an emulator test against web's real rules (owner answer Q7).
- **Concurrent edits.** [Certain] Compliance sections and a firm's document lists are arrays; both use a transaction against the stored copy, as iOS. A firm's contacts list (P107) is read from the server first. [Likely]
- **Real emails.** [Certain] Add user and resend send to the typed address. Tests only to addresses you control (Q44).
- **Claims lag.** [Likely] After a role change the person's rights on their own phone follow their next token refresh; Android shows the rulebook's answer from the stored documents and the rules decide.
- **Wrong dates.** [Certain] Job dates and invitation / placeholder `createdAt` wait for P109 / P100 (or server time under P114); never the phone's zone (`check-no-device-zone.sh`).
- **Half-saved edits.** [Certain] Edit user's twelve writes; Q50.

## The slices (one branch and PR each, in this order)

Each slice: independent review, fast tests (`./gradlew testDebugUnitTest`), the emulator tests listed, green CI, then merge. Each PR carries the 4-factor table below it.

### Slice 1 — Organisation settings writes (A70–A76, most) — **no web wait** (Q40)

- Save on Company details (no logo; the map centre is left untouched, see A70–A76, and a known issue is added for it), Currency, Working hours & overtime (apply today, schedule, cancel scheduled; stored values shown as stored until P23 item 26, Q42), Schedule options (`settings.myScheduleOptions`), Material cut-off (switches; the time picker after P23 item 27, Q43), Payment runs & timesheets (validation, history, PAYE payday, line-manager reminder; field paths only when the server has an `invoicing` map, until P111 (d)).
- **Warnings stays read only** until P26 item 38 (known issue #20). An Android save could overwrite settings Android cannot read yet.
- Unsaved-changes guard, sticky Save bar, online only through the existing ids.
- Leave defaults page: **after P111 (a), P113** (it stays read only until then).
- Wrappers ➕: the settings rows of the A70–A76 table.

| Web | iOS | Android | Shared rule |
|---|---|---|---|
| No change (P23, P26, P111 proposed) | No change | Save organisation settings (not Warnings) | `companyDetailsWriteFields`, `payrollTimePolicyApplyNowWriteFields`, `invoicingToFirestore`, `scheduleOptionsWriteFields` |

### Slice 2 — Data health check (A25) — **no web wait**; Getting started Hide — **after P35**

- The data check on the listed triggers and "Check now"; the two-look confirm; the **heal step** (on a confirmed mismatch, iOS reloads the check's `reloadKeys` listeners and checks again, `DataParityMonitor.swift` :185–202, :333; `dataParityLogEntry` records `healed`); the device log; the panel's summary (fixes known issue #36).
- Inputs Android must supply to `dataParityCheck`: the listener's own count, the server count, `readerDroppedCount` (documents the reader dropped as unreadable), and the skip reasons `pendingWrites` (local writes not yet confirmed) and `awaitingServerSnapshot` (the listener has only cached data) from the snapshot's metadata.
- Hide on Getting started once P35 makes the card appear (server time for `onboardingDismissedAt`, P114; online only until P113, Q48).
- Wrappers ➕: the A25 table, `onboardingDismissWriteFields`, `onboardingDismissed`.

| Web | iOS | Android | Shared rule |
|---|---|---|---|
| No change (P35 sent, P113, P114 proposed) | No change | Data check, Hide Getting started | `dataParityCheck`, `dataParityConfirm`, `onboardingDismissWriteFields` |

### Slice 3 — Insurance & accreditations writes and zip (A47) — **no web wait**; share links **after P110** (Q41)

- Storage upload helper in `core/data` (progress, size and type from `uploadAllowed`, delete of an unlinked upload).
- Add, Edit details, Replace file, Remove (confirm), each one transaction, the stored value built by `orgComplianceMergePayload` (Kotlin never builds `{documents:{section:value}}` itself); the zip (built on the phone with the rulebook's names and limits, shared, then deleted). Fixes the write half of known issue #33.
- **After P110:** share links create / list / turn off through web's routes. The link list, the created-link card and the error words wait for P110, because today they are Swift and web app code.

| Web | iOS | Android | Shared rule |
|---|---|---|---|
| No change (P110 proposed) | No change | Manage insurance documents (share links after P110) | `orgComplianceAddWriteFields`, `orgComplianceShareSelection`, `orgComplianceZipEntryNames` |

### Slice 4 — Sub contractors (A46) — 4a documents **no web wait**; 4b firm and operative editors **after P106, P107, P113**

- 4a: Upload (one or many, expiry for all), Edit expiry, Remove, View; transactions; "Not uploaded — …" lines.
- 4b: New / Edit firm, operatives (names only), trade suggestions, Delete (admins).

| Web | iOS | Android | Shared rule |
|---|---|---|---|
| P106, P107 | Switch when synced | Sub contractor documents, then editors | `subcontractorDocumentAddWriteFields`, `subcontractorWriteFields` |

### Slice 5 — Qualifications (A59) — 5a own qualifications **after P115**; 5b library and manage mode **after P115, P21, P27, P105**

- 5a: My qualifications for a person whose Operatives row exists and carries their email (the rules match the own row by email only): tick, expiry No / Yes (the day turned into a moment with `organizationDayStartMs`, as iOS `OperativeQualificationsEditorView.swift` :676), certificate upload / view / remove, then Save through P115's plan (one partial update of their row). A person without a row sees the iPhone's "Profile not linked" until P105.
- 5b: organisation library add / rename / delete with the duplicate check, the Add qualifications picker, the editor from Edit user.

| Web | iOS | Android | Shared rule |
|---|---|---|---|
| P115, P21 item 18, P27, P105 | Switch when synced | Edit qualifications | P115, `mergeOperativeQualificationWrite`, `qualificationCertificateStoragePath`, `skillsCatalogueWrites` |

### Slice 6 — Account status, user type, Super Admin, Delete (A55, A56 part) — **after P101, P103**; password reset and resend **after P104** (Q45)

- Deactivate / Reactivate, Change user type (with taking a manager off their jobs and the admins' notice), Change Super Admin, Delete user with the booking counts, row key and envelope buttons.

| Web | iOS | Android | Shared rule |
|---|---|---|---|
| P101, P103, P104 | Switch when synced | Manage people's accounts | `userActiveWrites`, `accountTypeChangeWrites`, `superAdminTransferWrites`, `userDeleteWrites` |

### Slice 7 — Edit user (A56, A58 "Edit profile", A60, A64 entitlement) — **after P102, P106, P21, P23 item 29** (photo after P58)

- The whole Edit user page: details, role setup, line managers picker, day rate and history, trade, leave allowance and entitlement editor, start date, VAT / UTR, permissions, the save checks in the iPhone's order, the writes in the rulebook's plan; "Annual leave report" from Account actions (year pill after P112, first day after P29).

| Web | iOS | Android | Shared rule |
|---|---|---|---|
| P102, P106, P112, P21, P23, P29 | Switch when synced | Edit people | P102, `userProfileWriteFields`, `memberLineManagerWriteFields`, `payRateChangeWrites` |

### Slice 8 — Add user and ghosts (A57) — **after P100, P101, P104, P21 item 15**

- The four-step wizard, the ghost path (`ghostCreateWrites`), Give app access to a ghost, the invite email, the success page with the email problem line.

| Web | iOS | Android | Shared rule |
|---|---|---|---|
| P100, P101, P104, P21 | Switch to `inviteUserWrites` | Add people | P100, `invitationCreateFields`, `ghostCreateWrites`, `resolveInviteEmailClaim` |

### Slice 9 — Clients and job types (A45) — **after P36, P101, P108, P113**

| Web | iOS | Android | Shared rule |
|---|---|---|---|
| P36, P101, P108 | Switch when synced | Add and edit clients and job types | `clientWriteFields`, `jobTypesChangeWriteFields` |

### Slice 10 — Create and edit jobs, managers, hide from operatives (A40, A41) — **after P109, P101, P31, P113**; map pin **after Q47**

- Create project, Create small works, Edit job (address only until Q47), Assigned managers editor and picker, the View page's ticks.

| Web | iOS | Android | Shared rule |
|---|---|---|---|
| P109, P31, P101, P49 | Switch `jobDocumentPayload` to `jobFields` (dates in the organisation's zone) | Create and edit jobs | P109, `jobWriteFields`, `jobManagerCandidates`, `canChangeJobManagers` |

## Emulator tests the owner will run on the Mac (per slice)

The cloud session cannot start the emulator. One module per Gradle call:

1. `./gradlew :core:rulebook:connectedDebugAndroidTest` — every new wrapper answers from the real rulebook (all slices). You should see `BUILD SUCCESSFUL`.
2. `./gradlew :core:data:connectedDebugAndroidTest` with the Firebase emulator running web's real rules (read in place, Q7):
   - Slice 1: an admin's settings save accepted; a manager's refused; a save that names a billing key refused; working hours apply-now then a stale second save refused by `payrollTimePolicySaveConflict`.
   - Slice 2: the counts match on a seeded organisation; a planted extra document gives one mismatch only after the second look.
   - Slice 3: add / replace / remove by an admin accepted, by a manager refused; two writers in parallel both kept (transaction); a write with an extra key refused. **Share links cannot be emulator-tested**: the routes run on production web (`https://projectplanner.us`, never `www`, whose redirect drops the token; the ID token as a bearer, `lib/security/apiGuard.ts` :156–166). They are tested only on the test organisation, after P110.
   - Slice 4: a document added with someone else's `uploadedBy` refused; two documents changed in one write refused; 21st document refused; a manager **without** the `subContractors` flag refused and one with it accepted (rules 1995–1996); a Storage upload by an operative (or a manager in operative mode) refused (`staffLike`, storage.rules 270); firm delete refused for a manager.
   - Slice 5: an operative's own qualifications accepted when the row's email matches, refused when it does not; an operative changing their pay refused; library write by an operative refused.
   - Slice 6: deactivate by an admin accepted, by an Operatives manager only for an operative; delete of the creator refused; Super Admin change by a plain admin refused.
   - Slice 7: with private pay on, a `dayRate` on `users` refused and on `payProfiles` accepted; `taxIds` with metadata refused; an Operatives manager changing an operative's line manager after they have a login refused.
   - Slice 8: an Operatives manager's admin invitation refused; an invitation for a claimed email refused; the batch writes all three or none.
   - Slice 9: client create by an operative accepted (rules allow any member; the page gate stops them), client delete by a manager refused.
   - Slice 10: a job create with no manager refused; a manager's update touching `managerIds` refused; `startDate` stored as a timestamp at the organisation's midnight.
3. `./gradlew :app:connectedDebugAndroidTest` — the screens (Compose tests). You should see `BUILD SUCCESSFUL`.
4. Then, on your test organisation only: the same action on Android and on the iPhone, side by side, and the result checked on web. Slice 3's share link opened in a private browser window. Slice 8's invite only to an address you control (Q44).

## Questions for the owner

**Answered 11 Dec: all as recommended** (see `docs/HANDOVER.md`).

- **Q40 — go-ahead without web.** May I build these now?
  - Slice 1: settings saves, except Warnings (read only until P26 item 38), leave defaults (P111) and the cut-off time (P23). Company details does not move the map centre.
  - Slice 2: the data check.
  - Slice 3: insurance documents and the zip, without share links.
  - Slice 4a: sub contractor documents.

  None of these sends a notice. For each step the rulebook has the export that decides it, and what is not covered is left out as listed. Where a builder leaves out "the time the server saved it", Android writes the server's time, as agreed in Q13. Recommended: yes.
- **Q41 — share links wait for P110.** The iPhone calls web's share-link service on the live website. How the apps read its answers and the words they show are written in Swift and in web's app code. Those words cover the link list, the "link created" card and the error messages. Should Android's share links wait for web to put them in the rulebook (P110)? Note that this service runs only on the real website, so it cannot be tried on the emulator. It is tried only on your test organisation. Recommended: yes, wait. Saving documents and the zip go ahead without it.
- **Q42 — Working hours as stored.** The iPhone quietly tidies impossible times when the page opens (P23 item 26). Until web has that rule, Android shows the stored times as they are, and the rulebook still refuses a bad save. OK? Recommended: yes.
- **Q43 — Material cut-off time list.** The list of times (every 30 minutes) is iPhone code (P23 item 27). Until web adds it, Android saves the on / off and weekend switches but not the time. OK? Recommended: yes.
- **Q44 — invite emails.** Adding a person sends a real email. For testing, please give me (in a message to yourself, not in chat history I keep) two or three addresses you own, for example your own mailbox with "+test1" added before the @. Android adds people only to your test organisation. Recommended: yes.
- **Q45 — password reset for someone else.** The iPhone does it on the phone; web asks its server. Should Android use web's server route (my recommendation: the server checks everything and the phone cannot get it wrong), and web and the iPhone agree in P104?
- **Q46 — adding a person in one go.** Web saves the invitation, the new person and the email claim in one go (all or nothing); the iPhone saves them one after another. Which should every app do? Recommended: one go, as web.
- **Q47 — maps on Android.** Setting a job's map pin needs a map. Google Maps needs a key you create in your Google account (I would give you the steps; it never goes in chat or code). OpenStreetMap needs no key but looks different from the iPhone. Or: leave the map pin out for now and use the address only. Recommended: address only for now; decide maps later (it also unlocks the map preview, known issue #44).
- **Q48 — Hide Getting started offline.** The iPhone lets you hide the card offline and sends it later. Should that stay (queued) or be online only like everything else in wave 6? Recommended: online only (simpler, and the card is rarely hidden).
- **Q49 — throwaway test people.** Deleting a person, changing user type and the Super Admin change cannot be undone. Please make three throwaway people (one admin, one manager, one operative) on your test organisation for these tests only. Recommended: yes.
- **Q50 — Edit user saving partly.** The iPhone saves up to twelve pieces one after another; if one is refused, the earlier ones stay saved and you see "Could Not Save". The website saves the person's details in one go, but a change of user type goes first as its own step and the tax numbers last, one after another. Should Android wait for web to make it one all-or-nothing save (P102), or copy the iPhone? Recommended: wait for P102 (Edit user is slice 7 anyway).
- **Q51 — Data check reads.** "Check now" and the automatic check count documents on the server (a handful of small reads, at most once per interval the rulebook sets). OK? Recommended: yes.
- **Q52 — sending P100–P115 to web.** One web prompt with P100, P101, P102, P115, P114, P113, then P103–P112, then the iOS prompt, written as `docs/reports/WEB_PROMPT_P100_P115.md`, sent after the earlier prompts (P36–P59, P60–P74, P76–P77, P62–P71, P78–P83) and wave 5's. Recommended: yes.
- **Q53 — notices.** As you answered for wave 4 (Q14), actions that tell the admins (operative added or deleted, new project, small works or client, a manager taken off jobs) wait for their words from web (P101). Recommended: keep it that way.
- **Q10 (from wave 3) is still open:** the test job and operatives are also needed for slices 6, 7 and 10.

⏳ Waiting on your answers to Q40–Q53 · Next: slice 1 Organisation settings, then slices 2, 3 (without share links) and 4a if Q40 is yes · Your move: answer Q40 first (one word is enough), then Q44 and Q49 when convenient.
