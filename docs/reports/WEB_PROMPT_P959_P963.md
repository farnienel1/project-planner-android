# Web prompt: P959 to P963, five small rules Android waits for

Paste this into a web session (`project-planner-web`). Read in the code on 27 Dec 2026 at rulebook 1.199.0. Android builds nothing of its own for them.
**27 Dec 2026: P959 is settled (rulebook 1.198.0, the open company decides). P963 is settled too (rulebook 1.200.0, `serverErrorReason` and `failureMessage`); P960, P961 and P962 can wait until after the launch.**

| Number | What is missing | What is asked | Known issue |
|---|---|---|---|
| P959 | Somebody with one level in their own company and a higher one in a second company is offered Approve and Decline there, and it isn't taken. The website and the iPhone ask the same rules | The owner's answer first: should they approve in the second company? Then `canDecideLeave`, `leaveDecisionQueue` and the timesheet rules answer as decided | 1353 |
| P960 | "Delete client" and "Delete task" are offered to an administrator whose own company is another one, and it isn't taken | The owner's answer first. Then `canDeleteClient` and `taskAccess` answer as decided | 1352 |
| P961 | Somebody whose staff entry is on another email than their login sees their qualifications but can't save them | A rule that says before Save whether they may, with its words | 1488 |
| P962 | What waits to be sent does not name its company when that is not the open one | The company's name in the rulebook's line for "Not synced" and "Change not saved" | 1395 |
| P963 | A refused save or sign-in can show the database's own technical sentence. The website has plain words in `lib/errors/plainError.ts` | Those words in `lib/canonical` as one function: the error's code in, a plain sentence out, with its samples in the parity fixtures | 1674 |

| Factor | What changes |
|---|---|
| Web | P963 moves into `lib/canonical`; the others as decided |
| iOS | Reads the same answers |
| Android | P963 in `FirestoreWriter.kt` (two places) and `AuthRepository.kt` (two places); the others follow from the functions it already calls |
| Shared rule | One new function (P963), changed answers (P959, P960), a version bump |
