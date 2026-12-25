# Web prompt: P831, a delete of a person that stops half way

Paste this into a web session (`project-planner-web`). Everything below was read in the code on 25 Dec 2026 at rulebook
1.179.0; nobody has seen it happen. Two faults around `userDeleteWrites`, on the website and both phones.

## Part 1: somebody who is gone is told as "not deleted"

**What goes wrong.** An administrator's delete takes the account away in one batch: a refusal there changes nothing. A manager
with the Operatives permission runs the `account` step one write at a time (rulebook 1.31.0, `lib/canonical/userDelete.ts`): tax
ids, membership, email claim, then `users/{uid}`, and last `members.{uid}` of the organisation. When `users/{uid}` has gone and that
last write is refused, or the signal is lost, every app stops there and says the delete did not go ahead. The person has no
account any more, but their bookings after today, their row in `operatives` and their invitation stay, the jobs that name them are
not cleaned up, and the administrators are not told (`operative_deleted`). Delete cannot be pressed again on somebody who is gone.

| Where | A refusal after `users/{uid}` is gone |
|---|---|
| iPhone (`UserStore.deleteUser`) and Android (`UserDeleter`) | any `account` step: "not deleted", nothing after it is sent. A later step: "deleted, but …", with what was left |
| Website (`userStore.deleteUser`, `EditUserProfile.tsx`) | any step, bookings and roster rows too, and for an administrator too: "… was not deleted: …", and the jobs are left as they are |

**Please add**, so that no app works it out from the step's name:

1. In `userDeleteWrites`: the plan says from which step on the person is gone (for example `personGone: true` on every step after
   the one that deletes `users/{uid}`). For an Operatives manager the `members.{uid}` write is then a step of its own, `members`, and
   goes last, after the invitations, so that a refusal there leaves nothing else behind. Please check the security rules' test for
   it: the write is checked against `users/{uid}` being gone, which is still so.
2. `userDeleteStoppedText({ name, steps, refusedIndex, reason })`: null while the person is still there (the app says what it says
   now), else the sentence. Both phones have it written by hand today ("Sam Lee was deleted, but removing their future bookings and
   their row in the Operatives and Managers lists failed: … Check the schedule."), and the website has none. It needs words for
   the `members` step: "their entry in the company's list of people".
3. The website: after a refusal once the person is gone, the same as the phones: say that sentence, take them off the jobs
   (`removeFromManagedJobs`), tell the administrators, and go back to the list.

**Please decide one thing**, and say it in the RULEBOOK (§11 "Deleting a person"): whether the steps after a refused one are still
sent. Recommended: yes, each step once the person is gone, and the sentence names only what was refused. Today both phones stop at
the first refusal, so one refused booking also leaves the row and the invitation.

## Part 2: a job can keep naming a manager who was deleted

**What goes wrong.** `jobManagerRemovalWrites` takes the person out of a job by every id they go by. One of those is the id of their
row in `organizations/{orgId}/managers` (and its `stableManagerId`), which a job's `managerIds` and `managerId` may hold in place of
the account's. It finds that id only in the `managers` it is given, by email. After a delete, all three apps read `managers` again
from the server (`userStore.removeFromManagedJobs`, `UserStore.removeFromManagedJobs`, `UserEditor.removeFromJobs`), when the
`rosterRows` step has just deleted the row. So the id is not known, and the job keeps it: a job that names them by that id alone
is not changed at all, and one that names them by both keeps the row's id in `managerIds`.

**Please add**

1. To the RULEBOOK (§11, "Job managers on a level change") and to the function's comment: for a delete, `managers` are the rows as
   they were before it. The delete has already read them for its plan (`managerRows`).
2. The website: `deleteUser` gives back the `managers` rows it read, and `removeFromManagedJobs` takes them for a delete in place of
   its own read.

For an Operatives manager nothing changes: that delete leaves `managers` rows alone.

**Jobs that already name somebody who is gone** are not put right by this. If Data health can list them (a job's manager id that is
no account, and no row of `managers`), please say so in the answer; otherwise it is a question for the owner.

## Contract samples

- `userDeleteWrites`, Operatives manager, listed in `members`: the order of the steps, `members` last, and `personGone` on each.
- The same for somebody not listed in `members`: no `members` step. An administrator: one `account` step as now, then the others.
- `userDeleteStoppedText`: refused before the person is gone (null); at the bookings; at the invitations; at `members` alone; with no name.
- `jobManagerRemovalWrites`, `delete`: a job naming the row's id alone, its `stableManagerId`, and both the row's id and the account's,
  once with the row among `managers` (all removed) and once without it (as it answers today).

The iPhone and Android read it after their next rulebook sync, and drop their own sentences then.
