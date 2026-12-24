# Web prompt: P775, export the account role that web and iOS build themselves

**24 Dec 2026: step 1's export shipped in rulebook 1.172.0 and Android uses it for Delete user. Step 2 is still open** (the function says `isManager: false` for the role "operative" with the Manager toggle on), and so is the second half of step 1: `lib/permissions.ts` still builds its own.

Paste into a web session. A rulebook function is missing; nothing changes on the website or the iPhone. Found on rulebook 1.167.0 (Android known issue #462).

## What happens today

`userDeleteRefusal`, `canSendMaterialOrders`, `canSeeVariationCosts`, `seesEveryUserTimesheet` and other functions take a role: `{ isSuperAdmin, isAdmin, isManager, isOperativeMode }`.

- **Website** builds it in `lib/permissions.ts` `staffAccountRole(user)`: `isManager` is the Manager toggle or the role "manager", `isOperativeMode` is `isOperativeMode(user)`. Both can be true.
- **iPhone** builds the same four in Swift, `UserStore.staffAccountRole(for:)`.
- **Rulebook** has the same as `staffAccountRoleOf(user)`, not exported. It exports only `taskViewerRole(user)`, which gives one level. A manager who works as an operative comes out as `{ isManager: false, isOperativeMode: true }`.
- **Android** may not write the four itself, so it passes `taskViewerRole`.

Checked by running the packed script. Mia is a manager with the Operatives permission, Max a manager who works as an operative:

| Role passed for Max | `userDeleteRefusal` |
|---|---|
| `staffAccountRole` (website, iPhone) | `operatives_only` |
| `taskViewerRole` (Android) | null: Mia may delete him, which `firestore.rules` `manageableOperative` then refuses |

Android now also asks `editUserAccess(...).canEdit`, which is false for Max, so its answer is right today.

## What is needed

`lib/canonical/navigationPages.ts` already has this function as `staffAccountRoleOf(user)`; only `index.ts` does not export it.

1. Export `staffAccountRoleOf(user)` from `lib/canonical`, and have `lib/permissions.ts` `staffAccountRole` call it, so there is one.
2. First settle the one case where the two differ. For a person with the role "operative" and the Manager toggle still on, `staffAccountRole` (website) says `isManager: true`; `staffAccountRoleOf` says false, because `effectivePermissions` clears an operative's toggles. `editUserAccess` and `firestore.rules` `manageableOperative` both read the stored toggle, so true is the answer that agrees with them: read `userPermissionFlag(user, 'manager')`, as `editUserAccess` does.
3. A test for both people who work as an operative (role "manager", and role "operative" with the Manager toggle on): `isManager` and `isOperativeMode` are both true, and `userDeleteRefusal` gives `operatives_only`.

**Android then:** passes `staffAccountRoleOf` wherever web and iOS pass their own. The iPhone can call it in place of its Swift copy.
