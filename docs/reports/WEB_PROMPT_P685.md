# Web prompt: P685, the "Add user" Home tile's title for an Operatives manager

Written 24 Dec 2026 from the Android chat (branch `rows-home-account`, corrected on `close-shell`; parity A11 and A12, known issue #205). Paste the part below into a web session.

---

You are in `project-planner-web`. Read `CLAUDE.md` and `docs/RULEBOOK.md` §38 first.

**Problem.** The iPhone names one Home tile by who is looking, in Swift only (`HomeView.displayTitleForQuickAction`): for an Operatives manager
(`canManageUsers` is false) `staff-add-user` reads "Add operative". The website's own Add user page says the same (`getAddUserLabel` in
`lib/permissions.ts`), but `HOME_QUICK_ACTION_TILES` has one title per tile, so Android (and any other app that asks the rulebook) says "Add user" to
them. The iPhone also writes the second word of every tile with a capital ("Add User", "Site Map"); the rulebook does not.

`staff-manage-users` is **not** part of this for the website or Android: `homeQuickActionEligible` offers it to admins only, so its title "Manage users" is
right for everyone who sees it. The iPhone's Swift still offers that tile to an Operatives manager, as "Manage operatives".

**Please**

1. Decide whether the second word of a tile has a capital.
2. In `lib/canonical/homeQuickActions.ts` let the answers of `homeQuickActionLayout` and `homeQuickActionChoices` carry each tile's title for that viewer
   (they already get the viewer): "Add operative" on `staff-add-user` for an Operatives manager, "Add user" for an admin, so no app picks the words itself.
3. Add tests (an admin, an Operatives manager), a line in RULEBOOK §38 and a version bump.
4. In the iPhone hand-off, say that `staff-manage-users` is for admins only, so its Swift stops offering "Manage operatives".

**After it ships:** iOS and Android show the title they are given. Android needs no other change.
