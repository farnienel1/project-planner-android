# Web prompt: Android proposals P226–P231 (people: Edit user, Add user)

Written 16 Dec 2026 from the Android chat (PR #228, branch `edit-user`; PR #231, branch `add-user-wizard`), against the packed rulebook 1.125.0, web `2e16412` and iOS as read the same day. Android's Edit user and Change user type are built and switched off (`PeopleFeatures.editUser = false`, known issue #150) until P226 ships. Android's Add user adds ghosts; adding someone by email is built and switched off (`UserAdder.INVITES_ON = false`, known issue #151) until P229 ships.

## For you

1. Open a **web** chat in `project-planner-web` and paste **PART A**. It has no questions for you: where web and iOS differ, the iPhone's behaviour today is the answer.
2. Let it finish, get its independent review, and merge it when the checks are green.
3. When web reports the new rulebook version, type `rulebook <VERSION> merged` in the Android chat. Android takes it in its own "Sync rulebook <VERSION>" PR and then switches Edit user and Add user by email on.

---

## PART A — paste into the web chat

```text
Task: one rulebook release with six proposals from the Android chat (Edit user, parity A56 / A60; Add user, parity A57): P226 to P231. Each is a rule the iPhone decides in Swift today and Android may not copy (no business rule in Kotlin, not even as a stopgap).

CONTEXT
- Android runs the packed rulebook (lib/canonical → dist/canonical-business.js) through RulebookEngine, the twin of iOS CanonicalBusinessEngine.swift. Android and iOS are read only from here; write the iOS hand-off with npm run rulebook:handoff as usual.
- Bump the rulebook's minor version and add a changelog entry in docs/RULEBOOK.md. Own branch, independent review, build:canonical, manifest updated, contract fixtures in cross-platform-contract.json, tests in canonical.test.ts.
- Keep behaviour identical to the iPhone today. Plain JSON in and out; days are YYYY-MM-DD.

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
Today: iOS AddUserView.swift L1395 (Next needs first name, surname, email, isValidEmail(email) and a valid trade) and isValidEmail (L1702: the regular expression [A-Z0-9a-z._%+-]+@[A-Za-z0-9.-]+\.[A-Za-z]{2,64}); ManageUsersView.swift L2145 has a second copy. Android's built invite path asks emailHasValidShape, which is the rulebook's check for another screen, and checks the names in Kotlin.
Ask: inviteDetailsError(draft) → null or the message that blocks Next (names, email shape as the iPhone's expression, trade via staffTradeComplete from P227), plus INVITE_EMAIL_PATTERN or inviteEmailValid(email) so every app uses one check. Fixtures: blank names; "a@b" (refused); "a@b.co" (accepted); a valid address with spaces around it.

P231 — what iOS does around the save that Android has no rule for
Today, all Swift:
- the operative_created notice: iOS tells the organisation an operative was added, by invite (AddUserView.swift L1675-1686) and as a ghost (UserStore+Ghosts.swift L73), through NotificationService.notifyOperativeInvited (L701-708: title "Operative added", message "<name> was added as an operative.", dedupeKey "operativeInvited|<userId>", saveCompanyActivityNotice's recipients). 1.125.0 has notificationCreateDocument (P190) but no words or recipients for this notice, so Android sends none.
- the leave figure: AddUserView.swift parseAnnualLeaveDaysForInvite (L1029-1033): a blank or non-positive figure becomes the organisation's default days, and a typed one is clamped (AnnualLeavePolicy.clampDaysPerYear). iOS uses it for invites and ghosts (L159). Android's ghost sends only the number typed and lets ghostCreateWrites decide; its built invite path copies the iPhone.
- the default line manager: a manager adding an operative starts with themself as line manager (AddUserView.swift L331-336, managerAddingOperative, ghosts too). Android's ghost form starts with none; its built invite path copies the iPhone.
Ask: operativeCreatedNotice(person, { actorUserId, organizationId }) → the notificationCreateDocument input(s) (words, recipients, dedupe key); addUserLeaveDays(typed, orgDefaults) → the days to store; addUserDefaultLineManagers(viewer, { mode, ghost }) → the starting ids. Fixtures: an operative added by an admin and by an Operatives manager; leave "", "0", "40", "400" with defaults of 25; a manager adding an operative and an admin adding a manager.
```
