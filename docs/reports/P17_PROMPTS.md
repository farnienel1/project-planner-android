# P17 prompts — which tabs and pages a person gets

Written 8 Dec 2026. Paste-ready prompts for the owner: first the web chat, then the iOS chat after the web PR merges. The brief behind them is `WEB_BRIEFS_P16_P17.md` (P17). The P16 (Daily Overview) prompts were given in chat on the same day.

Unlike P16, P17 is not a pure move: web and iOS disagree today for some people, so one side changes for those people once the owner picks the rule.

## Prompt 1 — web chat (`project-planner-web`)

```text
Task: move "which tabs/pages a person gets" into the shared rulebook (proposal P17 from the Android chat).

WHY
Which pages a person can open (Operatives, Managers, Wholesalers, Sub Contractors, Help) is decided in web APP code (lib/permissions.ts, lib/navigation/dashboardNavigation.ts, lib/navigation/menuPermissions.ts) and separately in iOS Swift (UserStore.swift, ContentView.swift). It is not in lib/canonical, so Android cannot show those tabs without a third copy, which the owner forbids. Goal: ONE rulebook function all three apps call.

THE TWO APPS DISAGREE TODAY. Root cause: web's "operative" is permissionLevelOf(user) === 'operative'; iOS's isOperativeMode is the raw permissions.operativeMode flag or role == .operative (admins never). So every "not operative" row below can differ, including Help.
| Page | Web | iOS |
| Operatives | not operative level; super admin, else isStaffAccount and the operatives toggle | not operative mode; super admin, else rulebook canManageOperatives |
| Managers | permissionLevelOf is admin | isRosterAdmin (Swift; may or may not match permissionLevelOf) |
| Wholesalers | super admin, else not operative level, staff and wholesalersOrderHistory | super admin, else not operative mode, staff by the RAW stored permissions.manager / adminAccess / role (not effectivePermissions) and wholesalersOrderHistory |
| Sub Contractors | canManageSubcontractors unless operative level; also shown while the profile loads and when there is no user | same, but only appears when Wholesalers does |
| Help | not operative level | not operative mode |
| Home, Projects, Small Works, Annual Leave, Settings | everyone | everyone |

RULES FOR THIS JOB
- Do not change the iOS repo. Write the iOS hand-off note instead (step 7).
- Own branch and PR, independent review, minor rulebook version bump, docs/RULEBOOK.md updated. Do not merge without the owner.
- Nobody may lose or gain a page by accident. Every change in who sees what must be one the owner approved in step 2.

STEPS
1. Lock today's web behaviour FIRST. Add tests recording which pages web shows today for: admin; super admin; manager with each toggle on and off (operatives, wholesalersOrderHistory, subcontractors); operative; a legacy user with no permission level; a user whose stored flags differ from effectivePermissions; profile still loading; no user. Commit them on their own, green.
2. STOP and ask the owner, in plain English, one question per disagreement in the table above, with what each choice means for real people. Give the Android chat's suggestion (follow the rulebook's own building blocks, permissionLevelOf and effectivePermissions, which is web's behaviour; iOS would then change for the people in the differing rows) as a suggestion only: each row is the owner's product choice. Ask also whether Sub Contractors should stay hidden until the profile has loaded. Do not continue until the owner answers.
3. Add ONE export to lib/canonical, e.g. navigationPages(userDocument, { profileLoading }), plain JSON in and out, returning the page keys in the iPhone's order: home, projects, smallWorks, operatives, annualLeave, managers, wholesalers, subContractors, settings, help. Build it from the rulebook's existing functions (such as permissionLevelOf, isStaffAccount, effectivePermissions, isSuperAdminAccount, canManageOperatives and canManageSubcontractors) and the owner's answers. No new copy of any of them.
4. Make lib/permissions.ts page checks, lib/navigation/dashboardNavigation.ts and lib/navigation/menuPermissions.ts call it, so web cannot drift. Route guards must use the same answer as the menu.
5. Prove it: the step-1 tests pass, changed ONLY where the owner approved a change (say which); all existing tests, typecheck, lint and build green; in the browser, sign in as an admin, a manager and an operative in the test organisation and list the menu each sees.
6. Add the step-1 cases as fixtures in cross-platform-contract.json. Add the export to the canonical manifest, bump the rulebook minor version, rebuild the packed canonical-business.js and its .sha256, and record the rule in docs/RULEBOOK.md.
7. Write the iOS hand-off in docs/ios-handoff/ (as you normally do): the Swift it replaces (UserStore.swift canViewOperatives / canViewManagers / canViewWholesalers / canViewSubcontractors / Help, and the tab lists in ContentView.swift, with line ranges), the CanonicalBusinessEngine wrapper to add, the fixtures, and exactly which people will see a different set of tabs on iPhone after the switch.

REPORT BACK
- the PR link and new rulebook version;
- the owner's answers to step 2;
- the export's name and input/output;
- the test list, and which expectations changed and why;
- the menus seen in the browser per person;
- the iOS hand-off file name.
```

## Prompt 2 — iOS chat (`project-planner-ios`), only after the web PR is merged

```text
Task: make the iPhone's tab list call the shared rulebook's navigationPages (web P17, rulebook <VERSION FROM WEB REPORT>).

Read first: the web hand-off note for P17 in project-planner-web docs/ios-handoff/, and docs/RULEBOOK.md (navigationPages).

RULES
- The only people who may see a different set of tabs are the ones the hand-off names (the owner approved those changes). Everyone else: no change.
- Keep the user's own tab order (drag-to-reorder in More) and the organisation's tab names working.
- Own branch and PR through this repo's normal process, independent review, no merge without the owner.

STEPS
1. Sync the rulebook with scripts/sync-rulebook-from-web.sh in its own "Sync rulebook x.y.z" PR. rulebook-guard must pass.
2. Add a CanonicalBusinessEngine wrapper for navigationPages, like the other wrappers.
3. Before deleting anything, run the old Swift checks (canViewOperatives, canViewManagers, canViewWholesalers, canViewSubcontractors, Help) and the engine on every P17 fixture in cross-platform-contract.json. List every difference. Each difference must be one the hand-off names; if any other differs, stop and report it.
4. Then switch ContentView.swift's tab lists and the UserStore checks to the engine's answer and delete the Swift copies. If the engine has no answer, show only the tabs everyone gets (Home, Projects, Small Works, Annual Leave, Settings), never a guess.
5. Prove it: build and tests green; contract fixtures pass; in the simulator, sign in to the test organisation as an admin, a manager and an operative, and screenshot the tab bar and More list before and after.

REPORT BACK
- PR links (sync and switch);
- the comparison result and every difference;
- the screenshots;
- anything unexpected.
```
