# Web prompt: P685, two Home tile titles for people who are not admins

Written 24 Dec 2026 from the Android chat (branch `rows-home-account`, parity A11 and A12, known issue #205). Paste the part below into a web session.

---

You are in `project-planner-web`. Read `CLAUDE.md` and `docs/RULEBOOK.md` §38 first.

**Problem.** The iPhone names two Home tiles by who is looking, in Swift only (`HomeView.displayTitleForQuickAction`): for somebody who
cannot manage users (`canManageUsers` is false) `staff-add-user` reads "Add operative" and `staff-manage-users` reads "Manage operatives". It also
writes the second word of every tile with a capital. `HOME_QUICK_ACTION_TILES` has one title per tile, so Android (and any other app that asks the
rulebook) says "Add user" and "Manage users" to everyone.

**Please**

1. Decide the words for a manager who may only add operatives, and whether the second word has a capital.
2. In `lib/canonical/homeQuickActions.ts` let the answers of `homeQuickActionLayout` and `homeQuickActionChoices` carry each tile's title for that viewer
   (they already get the viewer), so no app picks the words itself.
3. Add tests (an admin, a manager with the operatives permission, an operative), a line in RULEBOOK §38 and a version bump.

**After it ships:** iOS and Android show the title they are given. Android needs no other change.
