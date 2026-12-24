# Web prompt: P610, what a repeated Issue came to

Paste into a web session (`project-planner-web`). Found while building "Issue toolbox talk" on Android (rulebook 1.162.0, RULEBOOK §39).

**Today:** when `toolboxTalkIssueWrite` is called again with an `issueId` already stored, it answers `action: "none"` with the notices for the stored people. It does not say whether the people picked now are on the stored issue, or whether the talk picked now is the stored one. Android compares the talk by document id itself, then calls `toolboxTalkAddRecipientsWrite` for the added people, and words the result itself.

**Please add, in `lib/canonical/toolboxTalkIssuing.ts`, with a version bump:**

1. On `none`, two more answers: `sameTalk` (the picked talk is the stored issue's, by id or reference in any letter case) and `notOnIssueUserIds` (people picked now, the issuer included when ticked, whom the stored issue does not hold under any of their ids).
2. Words in `TOOLBOX_ISSUE_COPY` for: the talk had already been sent; it had already been sent and the newly picked people now have it; everyone picked already has it; the talk is saved but N people could not be notified.
3. Contract samples for a repeat with the same people, with more people, and with another talk.

Nothing stored changes. No rules, index or function change.
