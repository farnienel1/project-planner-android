# Web prompt: the blockers that switch on Android features (17 Dec 2026)

Written 17 Dec 2026 from the Android chat, against Android `main` (rulebook mirror 1.125.0) and web `main` `2e16412` (rulebook 1.125.0).

**Why these:** Android has the first four features **built, tested and switched off** (invites and the wholesaler editor are on open PRs, not yet on `main`), because each needs one rule that only the iPhone works out today (Android may not write business rules itself). Once web ships the rule, Android needs only a rulebook sync and a switch: hours of work, not days.

| Proposal | Android feature it switches on | Switch |
|---|---|---|
| P222 (+ P223–P225) | Create project, Create small works, Edit job | `JobEditFlags.ENABLED` |
| P226 (+ P227, P228) | Edit user, Change user type | `PeopleFeatures.editUser` |
| P229 (+ P230, P231) | Add user by email (invites); ghosts are already on | `UserAdder.INVITES_ON` |
| P68 (a) + P71 + P255 + P256 | Wholesaler add / edit / delete | `WholesalerEditFlags.ENABLED` |
| P207 | Home's Quick actions tiles (the owner noticed they are missing) | not built yet: about a day of Android work once shipped |
| P132 / P133 + P247 / P248 | Variation Tracker drag, Change number, Reopen | not built yet; second release |

## For you

1. Open a **web** chat in `project-planner-web` and paste **PART A** below. It has no questions for you: where web and iOS differ, the iPhone's behaviour today is the answer.
2. Let it finish, get its independent review, and merge it when the checks are green.
3. In the Android chat, type `rulebook <VERSION> merged`. Android syncs it in its own "Sync rulebook <VERSION>" PR, then switches the features on.
4. Only if time allows before Saturday: paste **PART B** into a second web chat.

---

## PART A — paste into the web chat

```text
Task: one rulebook release with the Android chat's highest-value proposals: P222–P231, P68 (a), P71 (wholesalers only), P255, P256, P207. Each is a rule the iPhone (and often web) decides in screen code today. Android has the screens built and switched off until these ship; it may not write business rules in Kotlin, not even as a stopgap. Deadline pressure: Android's target is Saturday 19 Dec 03:00 UK, so do P222, P226, P229, P68 (a) and P207 first; if time is short, ship those and list the rest as left over.

CONTEXT
- Android runs the packed rulebook (lib/canonical → dist/canonical-business.js) through RulebookEngine, the twin of iOS CanonicalBusinessEngine.swift. Android and iOS are read only from here; write the iOS hand-off with npm run rulebook:handoff as usual.
- Bump the rulebook's minor version and add a changelog entry in docs/RULEBOOK.md. Own branch, independent review, build:canonical, manifest updated, contract fixtures in cross-platform-contract.json, tests in canonical.test.ts.
- Keep behaviour identical to the iPhone today. Plain JSON in and out; days are YYYY-MM-DD; moments ISO-8601 UTC. Builders return Firestore-ready fields the way the existing create builders do (bookingCreateDocument, holidayRequestCreateDocument), with writeMetadataFields added by the caller.

P222 — the job document and the job form (Create project, Create small works, Edit job)
Today: web lib/firebase/projectPayload.ts buildProjectFirestorePayload (+ projectToSaveInput) and the iOS create / edit job views and FirebaseBackend job save each build the job document in app code; the form's required fields and defaults are screen code. The rulebook has the pieces (jobWriteFields, jobWriteWithoutManagerList, jobTypeStoredFields, jobManagerRequiredError, jobManagerUserIds, canCreateJob, canEditJob, the postcode and site address formatters) but no whole document and no form check.
Ask:
(a) jobCreateDocument(input, { organizationId, collection, nowIso, timeZone }) → { set } : the whole new job document exactly as web and iOS write it today — isLive, organizationId, hiddenOperativeUserIds (create default), the legacy `manager` label rule, the `client` map ({ id, name, email '', phone '' }), description '' vs null, siteAddress joined, which fields are trimmed, latitude / longitude when there is no pin (left out on create, removed on edit when switching to an address), usesMapPinForLocation, startDate / endDate as the organisation's day start (rulebook §21; say if iOS's phone-midnight is a bug to fix in the hand-off), createdAt / updatedAt, managerIds / managerId / managerUserIds as 1.31.0.
(b) jobSaveFields(stored, input, { nowIso, timeZone }) → the partial update for Edit job (only changed fields; null removes a stored field, as jobWriteFields).
(c) jobFormRequiredProgress(input, { collection }) → { missing: [field keys in screen order], firstError: text|null, complete: bool }: the 7 required fields, "Please select a client", and the default end day (start +30 days for projects, +7 for small works, as the iPhone) via jobFormDefaultEndDay(startDay, collection).
Also, if cheap in the same release: P223 jobCreatedNotices(job, { actorUserId, actorName, users, managers }) → notificationCreateDocument inputs for project_created / small_works_created (iOS builds them in Swift after a create); P224 jobDurationText(startDay, endDay) → "m months, d days" (iOS Edit job, Swift); P225 works.create and works.edit in OFFLINE_ACTIONS (online only, as iOS today).

P226 — editUserAccess: who may edit whom, and which Edit user sections show
Today: iOS UserStore.canOpenEditProfile (UserStore.swift L2266) and canEditTargetUserPermissions (L2276), plus the section conditions in ManageUsersView.swift EditUserView (Change user type L4012: canUseAdminAccountTools && canEditPermissionsMatrix && !ghost && !isOrganizationCreator(target); Deactivate / Reactivate L4033: (canUseAdminAccountTools || canManageThisOperative) && !isViewingSuperAdminProfile). The rules in force:
- The Super Admin, or the organisation's creator (organizations/{org}.creatorUserId), is edited only by themself. Nobody else may edit them, an admin included. The creator counts as the Super Admin even when isSuperAdmin is not stored on them.
- A viewer in operative mode edits nobody.
- An admin (adminAccess) edits anyone else.
- A manager with the Operatives permission (canManageOperatives) edits operatives only (target operativeMode or role operative).
- Everyone else: view only.
Ask: editUserAccess(viewer, target, { creatorUserId }) → {
  canEdit,                     // Edit profile (true) or View full profile + View only (false)
  sections: {
    lineManagers, allowance, sensitive, permissions,  // shown and editable
    changeUserType,            // admin tools, not a ghost, not the Super Admin or creator
    activeAction,              // Deactivate / Reactivate: admin tools or managing this operative, not the Super Admin or creator
    adminMembershipWrite       // the orgMemberships update on Active is sent (web setUserActive: admins only)
  }
}
Reuse what exists: permissionLevelOf, isSuperAdminAccount, canManageOperatives, memberNameWriterManagesOperative, userDeleteRefusal's { creatorUserId } option (the same creator rule). Fixtures: admin edits a manager (true); admin edits the creator without isSuperAdmin stored (false); the creator edits themself (true); Operatives manager edits an operative (true) and a manager (false); a viewer in operative mode (false); a ghost target (changeUserType false).

P227 — the staff trade list and its "complete" check
Today: iOS Models/StaffTradeType.swift (the presets, raw values and labels, displayLabel(presetRaw:custom:)) and Views/StaffTradeTypeFormSection.swift (isValid(presetRaw:customText:): "other" needs custom text). Edit user and Add user both use them; Add user requires a valid trade before Next (AddUserView.swift L1385).
Already in 1.125.0: staffTradeLabel(preset, custom) (P197). Still Swift: the list the picker offers and the check.
Ask: STAFF_TRADE_TYPES (the presets in the iPhone's order, each stored value and label) and staffTradeComplete(preset, custom) ("Other" needs custom text), with the stored field names (tradeTypePreset, tradeTypeCustom). Fixtures: the list; "Other" with and without custom text; no preset.

P228 — employmentEffectiveLabel with a day key
Today: employmentEffectiveLabel(user, now = new Date(), timeZone) takes a JavaScript Date for now. iOS builds the call as script text (CanonicalBusinessEngine.swift L1903, new Date(nowJSON)); Android's engine passes JSON only, so it cannot call it.
Ask: accept now as an ISO-8601 UTC string or a YYYY-MM-DD day key (keep the Date for web callers), or add employmentEffectiveLabelOnDay(user, todayKey, timeZone). Fixtures: before, on and after employmentTypeEffectiveAt, in Europe/London.

P229 — invitePlaceholderUserCreateFields: the whole placeholder users document of an invite
Today: the placeholder users/{userId} written with an invitation is put together in each app's own code around the rulebook's pieces (invitePlaceholderUserWriteFields: isActive, passwordSet, isSuperAdmin, policyAccepted). Web: lib/firebase/userPayload.ts buildInvitedUserPayload (L218-314). iOS: FirebaseBackend.swift L7982-8036 (AppUser(...) from the invitation's values). They differ:
- role: both work it out in code from the flags (adminAccess → admin, else manager → manager, else operativeMode → operative, else basic).
- line managers: web writes assignedManagerUserIds / assignedManagerUserId only for a manager or operative (applyLineManagerFields, L267); iOS writes assignedManagerUserIds for everyone and assignedManagerUserId for an admin too (L8000-8003, L8021-8023), nothing when hasNoLineManager.
- timesheetsEnabled: web only for a manager or operative, true only when asked (L285-287); iOS always, defaulting to AppUser.defaultTimesheetsEnabled(permissions, employmentType) (L7945, L8035).
- updatedAt: web writes createdAt and updatedAt (client time, L260-261); iOS writes createdAt from AppUser; Android would write createdAt as server time plus writeMetadataFields.
- pay: web picks payBasis / dayRate / hourlyRate from what was passed (L270-282); iOS stores the day rate by level (L8024: operative rate, else manager rate, else none).
- trade: iOS only for a manager or operative and only when not blank (L8025-8026); web when not blank (L283-284).
- leave: iOS clamps the days and months and falls back to the organisation's defaults (L7930-7934); web stores what it is given (L290-308).
Android may not put the document together in Kotlin, so its invite path is off until this exists.
Ask: invitePlaceholderUserCreateFields(invitation, { userId }) → the whole users/{userId} document to create (identity, role, flags, permissions map and flat flags, line managers, timesheetsEnabled, employment, pay, trade, leave, the placeholder flags), with serverTimeFields naming the time fields, so web, iOS and Android write the same document from the stored invitation. Keep sharedDocumentPayWrite / payProfileWriteFieldsFromProfileWrite as the pay split after it. Fixtures: an admin, a manager and an operative invitation; hasNoLineManager; a private-pay organisation; no rate; leave off.

P230 — the Add user details step's checks
Today: iOS AddUserView.swift L1395 (Next needs first name, surname, email, isValidEmail(email) and a valid trade) and isValidEmail (L1702: the regular expression [A-Z0-9a-z._%+-]+@[A-Za-z0-9.-]+\.[A-Za-z]{2,64}); ManageUsersView.swift L2145 has a second copy. Android's built invite path uses a Kotlin wrapper over the rulebook's selfEmailChangeAction (built for another screen), and checks the names in Kotlin.
Ask: inviteDetailsError(draft) → null or the message that blocks Next (names, email shape as the iPhone's expression, trade via staffTradeComplete from P227), plus INVITE_EMAIL_PATTERN or inviteEmailValid(email) so every app uses one check. Fixtures: blank names; "a@b" (refused); "a@b.co" (accepted); a valid address with spaces around it.

P231 — what iOS does around the save that Android has no rule for
Today, all Swift:
- the operative_created notice: iOS tells the organisation an operative was added, by invite (AddUserView.swift L1675-1686) and as a ghost (UserStore+Ghosts.swift L73), through NotificationService.notifyOperativeInvited (L701-708: title "Operative added", message "<name> was added as an operative.", dedupeKey "operativeInvited|<userId>", saveCompanyActivityNotice's recipients). 1.125.0 has notificationCreateDocument (P190) but no words or recipients for this notice, so Android sends none.
- the leave figure: AddUserView.swift parseAnnualLeaveDaysForInvite (L1029-1033): a blank or non-positive figure becomes the organisation's default days, and a typed one is clamped (AnnualLeavePolicy.clampDaysPerYear). iOS uses it for invites and ghosts (L159). Android's ghost sends only the number typed and lets ghostCreateWrites decide; its built invite path copies the iPhone.
- the default line manager: a manager adding an operative starts with themself as line manager (AddUserView.swift L331-336, managerAddingOperative, ghosts too). Android's ghost form starts with none; its built invite path copies the iPhone.
Ask: operativeCreatedNotice(person, { actorUserId, organizationId }) → the notificationCreateDocument input(s) (words, recipients, dedupe key); addUserLeaveDays(typed, orgDefaults) → the days to store; addUserDefaultLineManagers(viewer, { mode, ghost }) → the starting ids. Fixtures: an operative added by an admin and by an Operatives manager; leave "", "0", "40", "400" with defaults of 25; a manager adding an operative and an admin adding a manager.

P68 (a) — wholesalerFields(input, storedContacts)
Today: iOS FirebaseBackend.wholesalerPayload (about L10939; saveWholesaler about L10930) drops blank contacts (a contact needs a name and an email), chooses the primary and keeps the stored contact rows (ids, createdAt). Web lib/stores/wholesalerStore.ts builds its own. Ask: wholesalerFields(input, storedContacts) → { fields, error|null } fed to the existing wholesalerWriteFields; the form check and its words; the primary when none or several are ticked.
P71 (wholesalers part) — list wholesalers.save in OFFLINE_ACTIONS as onlineOnly (iOS treats it as online only today).
P255 — list wholesalers.delete in OFFLINE_ACTIONS as onlineOnly, and refuse an edit of a firm that was deleted on another device (RULEBOOK 1.9.0 edit-of-missing; web already refuses). Note for the iOS hand-off: iOS writeOperationsDocument re-creates it with setData today.
P256 — canManageWholesalers(role) → bool, matching firestore.rules isOrgManagerOrAdmin for the wholesalers collection (iOS and web gate the editor in screen code).

P207 — Home quick actions: which tiles a person gets, their default order, and the titles
Today: iOS Views/HomeQuickActionRegistry.swift (the registry, each tile's gate, the default orders) and HomeView.swift (titles through userStore.navigationLabel(key), the second word capitalised for display about L1034; the Add quick action sheet about L1977); web lib/home has its own. Registry (iOS ids and gates): op-projects / op-small / op-schedule / op-settings (operative mode); op-leave (operative + annual leave feature on); op-audit (operative + canViewSiteAudit); staff-weekly (canViewWeeklyReports); staff-daily (canViewDailyOverview); staff-tasks (not operative); staff-projects / staff-small / staff-schedule (canViewProjects); staff-leave (leave feature + admin or manager); staff-audit (canViewSiteAudit); staff-managers / staff-map / staff-job-types (hasAdminAccess); staff-operatives (canViewOperatives); staff-subs (canManageSubcontractors); staff-settings / staff-clients / staff-help (not operative); staff-create-project / staff-create-small (canManageWorkCatalogue projects / smallWorks); staff-qualifications (canAccessQualificationsHub); staff-my-qualifications (operative); staff-wholesalers (canAccessWholesalers); staff-material-catalogue (canManageMaterialCatalogue); staff-add-user / staff-manage-users ("Add operative" / "Manage operatives" for non-admins; canManageUsers, or manager + operatives permission); staff-invoicing "Timesheets" (canAccessTimesheetsSurface). Barred from Home: staff-holiday, staff-skills, staff-general-app, account reset, sign-out. Default order, operatives: projects, small, leave, audit, invoicing, schedule, settings. Staff: weekly, daily, tasks, projects, small, leave, schedule, audit, managers, operatives, subs, map, settings, invoicing.
Ask: homeQuickActions(viewer, { navigationLabels, features, chosenIds }) → { available: [{ id, title, pageKey }], shown: [ids in order, the stored choice cleaned, else the default], addable: [ids not shown] }, plus HOME_QUICK_ACTION_EMPTY_ADD_TITLE / _MESSAGE ("No more actions" / "All available quick actions are already on your home screen."). Use the existing gates and navigationPages where they already answer; say where web and iOS differ and follow the iPhone.

Report back: the new rulebook version, which proposals shipped, and any left over with the reason.
```

---

## PART B — second web chat, only if time allows (Variation Tracker)

Paste the open proposals **P132** and **P133** as already sent (`docs/reports/WEB_PROMPT_P130_P142.md`, PART A1: the P132 and P133 paragraphs only), with these two addenda:

```text
P247 (addendum to P132): a renumber-copies answer. applyVariationOrder and changeVariationNumber rewrite each changed variation's settings/variationItem_{id} copy and its entry in settings/variations_{parentId} after the main write (iOS FirebaseBackend+Variations.swift :545–565, :678). Ask for one answer listing those copy writes for a plan's changes, built on P132 (a).
P248 (addendum to P133): the builder's signature. variationRenumberedNotices({ parentId, parentName, isSmallWorks, actorName, actorUid, users, managers, jobManagerIds }) returns the inbox rows: "Variation numbers updated" / "Variation numbers updated on {job} by {name}", with "this job" when there is no name. Recipients come from receivesJobNotification, without the actor (iOS NotificationService.notifyVariationRenumbered :812–851).
```

## Not in this prompt, on purpose

- **P41 push tokens:** already shipped (`nextStoredPushTokens`, RULEBOOK §13). Android builds the token save now, with no web work.
- Leave and booking builders (P51–P57): already shipped in 1.123.0–1.125.0.
- **P1 `minimumAndroidBuild`** (forced-update gate, read from `platformConfig/app`): sent to the web chat separately, with P264 and P265. It comes first of everything: no tester upload until P1 is synced (Q122). Brief: `docs/reports/WEB_BRIEFS_P1_P8_P10.md`.
