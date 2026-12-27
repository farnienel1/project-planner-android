# Rows from branch records-98

Two people changing one record at once, a job's audits in their order and an order's names (rulebook 1.198.0).

## docs/ANDROID_KNOWN_ISSUES.md

| 1590 | ~~**Two people adding a line to one variation at the same time: the second save drops the first one's line**~~ (labour, material, custom and sub contractor lines; check of every record, 26 Dec 2026). [Certain, the rule was run] | **Fixed** (branch `sync-1.198.0`): the save reads the variation, asks `variationEditFields(opened, edited, stored)` and writes the variation, its copy under the job and the job's log together, so both people's lines stay. The same holds when the reply to a save was lost: a line added and then taken off again goes, somebody else's stays. Without a signal nothing is saved or queued, as before | — |
| 1593 | ~~**Two admins editing one company document: the later save puts the other's change back**~~ (Edit details; check of every record, 26 Dec 2026). [Certain] | **Fixed** (branch `sync-1.198.0`): Edit details and Replace file pass the document as the form opened it (`opened` of `orgComplianceUpdateWriteFields` and `orgComplianceReplaceWriteFields`), so only what the person changed is saved | — |
| 1596 | ~~**An order sent to a saved contact and a typed name greets both by the saved contact's name**~~ (check of every record, 26 Dec 2026). [Certain] | **Fixed** (branch `sync-1.198.0`): the email names each address (`recipientNames`), saved or typed. The iPhone does not send the names yet | — |
