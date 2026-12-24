# Web prompt: P709 and P710, a new RAMS, H&S document or toolbox talk (24 Dec 2026)

Written 24 Dec 2026 from the Android chat, against rulebook 1.165.0.

**Why:** Android can now upload all three. The rulebook gives the storage path (`healthSafetyFileStoragePath`) and the
safe save (`healthSafetyDocumentWriteFields`), but not what a new row says. The iPhone stores a new RAMS as version 1 and
"live"; web counts the version up when the title was used before and stores "Active". Android may not choose, so it
leaves the version, reference and status out and the rulebook's reader fills them in (known issue #706).

## For you

1. **One decision first (P710).** When somebody uploads a new RAMS, should everybody booked on the job be asked to sign
   it at once? The iPhone does that. The website and Android only save it. Answer "yes, on every app" or "no, only when
   somebody presses Send".
2. Open a **web** chat in `project-planner-web` and paste the block below, with your answer in the marked place.
3. Merge it when its checks are green and its review is done.
4. In the Android chat, type `rulebook <VERSION> merged`; Android syncs it and uses both.

```text
Task: P709 and P710 — what a new RAMS, H&S document or company toolbox talk stores, and whether a new RAMS is sent out.

CONTEXT
- Android runs the packed rulebook through RulebookEngine (twin of iOS CanonicalBusinessEngine.swift); it may not decide
  business rules in Kotlin. Android and iOS are read only from here; write the iOS hand-off with npm run rulebook:handoff.
- Bump the rulebook's minor version, changelog in docs/RULEBOOK.md, own branch, independent review, build:canonical,
  manifest, contract fixtures, tests in canonical.test.ts.
- Today: web lib/healthSafety/hsTalks.ts nextRamsVersion, healthSafetySave.ts withRamsDocument / withOtherDocument, and
  the serializers; iOS ProjectHealthSafetyView.swift addRams (version 1, status "live"), addOtherDocument,
  createCustomTalk (its own reference). Neither is packed.

ASK
P709 — three pure builders in lib/canonical, each given the stored H&S document, what the person typed, the caller's row
id, the moment (ISO-8601 UTC) and the uploaded file's URL and name, and returning the row to send to
healthSafetyDocumentWriteFields with options.keepStoredRows:
(a) a RAMS: title, trade, reviewDate, uploadedAt, version (nextRamsVersion on the stored list, both stored copies read as
    one), and one status word for every app. Say which of "Active" and "live" it is, and that the reader takes both.
(b) an H&S document: title, trade, category ('trade' or 'site_wide'), issuableToClient, uploadedAt, status.
(c) a company talk: title, category, trade, purpose, reference, source 'uploaded', status, and its times.
Each answers "already stored" when the row id is there, so a save pressed again writes nothing.

P710 — sending a RAMS to be signed. THE OWNER'S ANSWER: <yes, on every app / no, only when somebody presses Send>
(a) the packed write for it, the RAMS form of toolboxTalkIssueWrite: the issue row with ramsDocumentId, one pending
    signature a person, and the notices with their words. Replaces iOS issueRams.
(b) who gets it: toolboxTalkRecipientChoices' live people, unless the answer says otherwise.
(c) if the answer is yes, the write in P709 (a) and this one are one update.
Say in the hand-off where web's H&S page and the iPhone's differ.
```
