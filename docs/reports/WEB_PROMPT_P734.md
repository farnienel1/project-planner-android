# Web prompt: Edit user's leave entitlement, two answers (P734)

Written 24 Dec 2026 from the Android chat, against rulebook 1.165.0 (Android's mirror). Edit user's leave entitlement
works on Android without them; each removes something every app still decides in its own code (known issue #740).

| Part | What it gives |
|---|---|
| (a) | One check and one sentence for a person's "Days per year" |
| (b) | One answer for who may set a person's start date |

## For you

1. Open a **web** chat in `project-planner-web` and paste the box below. It may ask you one question: may an admin set
   their own start date?
2. When it is reviewed and merged, type `rulebook <VERSION> merged` in the Android chat.

```text
Task: one small rulebook release with one Android proposal in two parts. Additive only: no existing answer changes. Give
each part a contract case in the cross-platform fixture and name the iOS lines that can call it afterwards.

P734 (a). A person's "Days per year" on Edit user. The iPhone refuses anything that is not a number above zero with
"Enter a valid annual leave allowance (a positive number of days)." (Views/ManageUsersView.swift L4702), written in
Swift. Android reads the typed text with `addUserLeaveDays(typed, 0)` and shows the same sentence as its own text.
`validateLeaveYearMonths` answers for the two months only. Please export one check for the typed text, for example
`leaveDaysPerYearError(typed) -> string | null`, that takes "22,5" as 22.5 as `addUserLeaveDays` does. If P678 (the
organisation's leave defaults, docs/reports/WEB_PROMPT_P676_P678.md in the Android repo) is done first, use the same
function for both.

P734 (b). Who may set a person's start date (`users/{uid}.employmentStartDate`). RULEBOOK §4.4 says "set on Manage Users
by whoever manages their leave; never the person". The iPhone offers it to admins only (UserStore.swift L3924); web's
components/users/EditUserProfile.tsx (the "Start date" field) offers it to whoever may edit the person. All three apps let
an admin set their own, which "never the person" does not allow: keep the rulebook's words, or ask the owner, but do not
leave the two apart. Please export the rule, for example `canSetEmploymentStartDate(viewer, person) -> boolean`, taking the
viewer and person as `canViewAnnualLeaveAdjustments` does, and use it in web. Android follows the iPhone (admins only)
until then.
```
