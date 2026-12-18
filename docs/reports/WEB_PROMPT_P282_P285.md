# Web prompt: Android proposals P282–P285 (people, after rulebook 1.128.0)

Written 18 Dec 2026 from the Android chat (PR #263, branch `people-p226-p231`), against the packed rulebook 1.128.0, web `010bc2e` and iOS `9ca3b11`. Android's Edit user and Add user by email are on (known issues #150, #151). These four proposals cover what still differs from the iPhone because a rule is decided in Swift or is missing from the rulebook.

## For you

1. Open a **web** chat in `project-planner-web` and paste **PART A**. P284 is answered (18 Dec 2026: copy the iPhone), so the web chat does not need to ask you.
2. Let it finish, get its independent review, and merge it when the checks are green.
3. When web reports the new rulebook version, type `rulebook <VERSION> merged` in the Android chat.

---

## PART A — paste into the web chat

```text
Task: one rulebook release with four proposals from the Android chat (people: Edit user, Add user): P282 to P285. Bump the minor version, changelog in docs/RULEBOOK.md, own branch, independent review, build:canonical, manifest, fixtures in cross-platform-contract.json, tests in canonical.test.ts, iOS hand-off with npm run rulebook:handoff.

P282 — editUserAccess says whether the target shows as the Super Admin
Today: iOS EditUserView shows the Super Admin card (no line manager row, locked permissions) for the Super Admin or the organisation's creator (isOrganizationCreator), even when isSuperAdmin is not stored. editUserAccess (1.128.0) already counts the creator for what may be edited, but answers no display flag, so Android shows the creator's own page with ordinary wording (it can read only isSuperAdminAccount(target), which does not count the creator).
Ask: add targetIsSuperAdmin to editUserAccess's answer (isSuperAdminAccount(target) or target is creatorUserId). Fixtures: the creator without isSuperAdmin stored (true); an admin (false).

P283 — suggestions under "Other"
Today: iOS Models/TradeTypeInventory.swift offers suggestions as the custom trade is typed (StaffTradeTypeFormSection L31): a seeded list of 24 trades plus every trade typed before on that phone (UserDefaults "tradeTypeInventory.v1", register on save L105), unique and sorted. Android offers none. The list lives on each phone, so web, iOS and Android each have their own.
Ask: decide whether the suggestions are a shared rule. If they are: STAFF_TRADE_SUGGESTIONS (the seeded list) and staffTradeSuggestions(query, extra) (the matching rule), with the apps passing the trades they know (for example the roster's tradeTypeCustom values). If they are not, say so and Android closes this. Fixtures: an empty query; a partial match; duplicates differing in case.

P284 — the starting line manager when an admin adds an operative (owner question)
Today: iOS AddUserView.swift L331-336 seeds the adder as line manager whenever Add user opens in managerAddingOperative mode (Operatives "+"), whoever the adder is, an admin included. addUserDefaultLineManagers (1.128.0) gives the viewer only when the viewer's level is manager, so an admin adding an operative on Android starts with none.
Owner answer (18 Dec 2026): copy iOS. The rulebook changes: an admin who opens Add user for an operative from Operatives "+" starts as that operative's line manager, as on the iPhone. iOS does not change. Android switches it on after the sync. Original question: should the rulebook copy iOS (an admin opening Add user for an operative starts as its line manager), or should iOS copy the rulebook (only a manager starts as line manager)? Change whichever side loses; if the rulebook changes, take the opening mode as an option (e.g. { level, ghost, mode: "operativeOnly" }). Fixtures: an admin adding an operative from Operatives; an admin adding a manager; a manager adding an operative and a ghost.

P285 — inviteNeedsTrade(level)
Today: inviteDetailsError (1.128.0) refuses a blank trade for any level but admin, and the iPhone shows StaffTradeTypeFormSection when the invited type is operative or manager (AddUserView.swift L922, L1381). There is no export that says which levels need a trade, so Android asks inviteDetailsError with a filled-in draft and a blank trade and compares the answer with INVITE_TRADE_REQUIRED_MESSAGE to decide whether the picker shows.
Ask: inviteNeedsTrade(level) → boolean, used by inviteDetailsError itself. Fixtures: admin (false), manager (true), operative (true), an unknown level.
```
