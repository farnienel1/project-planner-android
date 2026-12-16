# Web prompt: Android proposals P226–P228 (people, Edit user)

Written 16 Dec 2026 from the Android chat (PR #228, branch `edit-user`), against the packed rulebook 1.125.0, web `2e16412` and iOS as read the same day. Android's Edit user and Change user type are built and switched off (`PeopleFeatures.editUser = false`, known issue #150) until P226 ships.

## For you

1. Open a **web** chat in `project-planner-web` and paste **PART A**. It has no questions for you: where web and iOS differ, the iPhone's behaviour today is the answer.
2. Let it finish, get its independent review, and merge it when the checks are green.
3. When web reports the new rulebook version, type `rulebook <VERSION> merged` in the Android chat. Android takes it in its own "Sync rulebook <VERSION>" PR and then switches Edit user on.

---

## PART A — paste into the web chat

```text
Task: one rulebook release with three proposals from the Android chat (Edit user, parity A56 / A60): P226, P227, P228. Each is a rule the iPhone decides in Swift today and Android may not copy (no business rule in Kotlin, not even as a stopgap).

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
```
