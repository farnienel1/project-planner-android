# Rows from branch signed-and-deleted-2

## docs/ANDROID_PARITY_CHECKLIST.md

| P812 (new, A55 / A56 Delete user, known issue #1020) | **A deleted person can take a row that is linked to somebody else.** `personRosterRowBelongs` takes a row on the person's email whoever it is linked to, and a row with no email when any of its links is the person, even an old one. Wanted: the ids of the company's other accounts passed in, and a row whose `personRosterRowLink` is one of them stays, as `linkedRosterRowFor` already has it. The same for the company's claim on a shared email, which `userDeleteWrites` deletes whoever it is for (`docs/reports/WEB_PROMPT_P812.md`) | Edit user, Manage users |

## docs/ANDROID_KNOWN_ISSUES.md

| 1020 | **Delete user (parity A55 / A56) can take an Operatives or Managers row that is linked to somebody else**, in two rare cases: two people share one email and the row is the other one's; or the row has no email, is linked to one person and still holds an old link to the person deleted. With a shared email the company's claim on it (`userEmails`) goes too, whoever it is for | The other person loses their row, and the bookings from today on that are filed under it when it is an Operatives row | [Certain, read in all three] It is the rule's own answer (`personRosterRowBelongs`, rulebook 1.178.0), the same on the website and the iPhone. The second case is new on Android since it reads rows by their links (#380). Web proposal **P812** (`docs/reports/WEB_PROMPT_P812.md`), comes in rulebook 1.183.0; Android passes the company's accounts once the rule takes them. |
