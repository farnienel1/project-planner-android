# Web prompt: P682, two people changing one task's files

Written 24 Dec 2026 from the Android chat (rulebook mirror 1.164.0). Not urgent: nothing breaks without it, but a file can come off a task without anybody meaning it.

## For you

1. Open a **web** chat in `project-planner-web` and paste the block below.
2. When it is merged, type `rulebook <VERSION> merged` in the Android chat.

```text
Task: one rulebook minor release with the Android proposal P682. Plain JSON in and out; contract samples, changelog, iOS hand-off as usual.

THE PROBLEM
RULEBOOK §34 saves a task's files as the form's list (taskAttachmentFields: attachedImageURLs, attachedFileURL, attachedFileName). Mia and Max both open Edit on one task. Mia adds a photo and saves. Max, whose form was opened before that, adds another photo and saves: his list has no photo of Mia's, so hers comes off the task and nobody is told. The same happens to the PDF. Every app writes the list this way.

P682 — taskAttachmentsOverNewer({ opened, form, newer }) -> { attachedImageURLs, attachedFileURL, attachedFileName, message }
- opened: the three fields when the form opened; form: what the form wants to save; newer: the three fields as stored now.
- Photos: newer's list, without those the form took off (in opened, not in form), then those the form added (in form, not in opened), in that order, each link once. A photo somebody else took off meanwhile stays off.
- PDF: the form's when the form changed it, else newer's. When both changed it, the form's, and message says that the other one was replaced.
- The limits of TASK_ATTACHMENT_RULES (10 files, one PDF) are checked on the result; over them, message is the taskAttachmentCheck words and nothing is saved.
- Say also what happens to attachedSiteAuditId and attachedSiteAuditTitle: the same rule as the PDF is the suggestion.
Where web and the iPhone differ, ask the owner; do not pick.
```
