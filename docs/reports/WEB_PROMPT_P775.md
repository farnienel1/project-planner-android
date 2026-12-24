# Web prompt: P775, the account role that web and iOS build themselves

Paste into a web session. A rulebook function is missing; nothing changes on the website or the iPhone. Found on rulebook 1.167.0 (Android known issue #462).

## What happens today

`userDeleteRefusal`, `canSendMaterialOrders`, `canSeeVariationCosts`, `seesEveryUserTimesheet` and other functions take a role: `{ isSuperAdmin, isAdmin, isManager, isOperativeMode }`.

- **Website** builds it in `lib/permissions.ts` `staffAccountRole(user)`: `isManager` is the Manager toggle or the role "manager", `isOperativeMode` is `isOperativeMode(user)`. Both can be true.
- **iPhone** builds the same four in Swift, `UserStore.staffAccountRole(for:)`.
- **Rulebook** exports only `taskViewerRole(user)`, which gives one level. A manager who works as an operative comes out as `{ isManager: false, isOperativeMode: true }`.
- **Android** may not write the four itself, so it passes `taskViewerRole`.

Checked by running the packed script. Mia is a manager with the Operatives permission, Max a manager who works as an operative:

| Role passed for Max | `userDeleteRefusal` |
|---|---|
| `staffAccountRole` (website, iPhone) | `operatives_only` |
| `taskViewerRole` (Android) | null: Mia may delete him, which `firestore.rules` `manageableOperative` then refuses |

Android now also asks `editUserAccess(...).canEdit`, which is false for Max, so its answer is right today.

## What is needed

1. Move `staffAccountRole(user)` from `lib/permissions.ts` to `lib/canonical`, exported, with the same answers; `lib/permissions.ts` calls it.
2. A test with a manager who works as an operative: both flags true, and `userDeleteRefusal` gives `operatives_only`.

**Android then:** passes `staffAccountRole` wherever web and iOS do. The iPhone can call it in place of its Swift copy.
