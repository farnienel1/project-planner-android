# Web and iPhone prompt: Clients and Job types (P561–P568)

Written 23 Dec 2026 from the Android chat, checked against web `main` (rulebook 1.148.0) and the iPhone's `main`
(rulebook 1.138.1). The owner answered the four questions the same day; his answers are at the top of the block.

Android (parity A45, known issue #560) asks `canOpenClients` and `canOpenJobTypes` before either page reads anything.
Both pages stay closed for testers until the version with these exports is merged on web `main` and synced here.

A correction to this file's first version: the iPhone does save `updatedAt` when a client is added or edited
(`WriteMetadata.stamped`).

## For you

1. Paste the block below into the web / iPhone chat.
2. When it says the rulebook version is merged, Android syncs it in its own "Sync rulebook" PR, builds New, Edit and
   Delete client and Job types' add and remove on the new exports, and opens both pages.

```text
TASK: Clients and Job types, the same on web, iPhone and Android, with every rule in the rulebook.
Android proposals P561–P568. Do this after Releases B, C and D, or beside them on its own branch if a builder is free. It must not delay them.

MY DECISIONS (owner, 23 Dec 2026)
1. The Clients list is in name order, ignoring capitals.
2. A client's page lists their projects AND their small works.
3. "Last changed" (updatedAt) is saved when a client is added and when one is edited. An emptied field stays stored as "" as now.
4. Only admins see Delete client.

STEP 1: RULEBOOK (project-planner-web, lib/canonical + docs/RULEBOOK.md)
Bump to the next free version. Add these exports. Reuse what exists, no second copy of anything.
- P568 clientsListOrder(clients): parseClientDocument rows by name without case or accents, then by id. Same comparison as the booking wizard's people list.
- P561 clientJobs(client, jobs, viewer, context): jobs of both kinds whose client id (from parseJobDocument) is this client's, projects first, then small works, through visibleJobs. A person never sees a job they could not see before.
- P562 clientCreateDocument(form, ...): the §1 "Create documents" shape ({ ok, documentId, set, timestampFields, serverTimeFields, withWriteMetadata }). Trimmed, empty = "", createdAt and updatedAt both set, a blank name refused, id in NEW_DOCUMENT_ID_FORM.
- P563 clientEditFields(stored, form): { set, remove } through clientWriteFields, only what changed, contactPerson left alone. updatedAt is the server time, with writeMetadataFields. Nothing changed = no write.
- P564 clientCreatedNotices(client, context): built like jobCreatedNotices. "New Client Created", "{name} added a new client: {client}", companyActivityRecipients, never the person who did it, name from noticePersonName, row id notificationDocumentId("clientCreated|{clientId}|{recipient}").
- P565 canDeleteClient(user): admin level only (permissionLevelOf).
- P566 jobTypesRecoveredFromJobs(documents): the names for mergeJobTypeCatalogues, from stored project and small works documents. Keep web's answer: jobType, type, worksType, projectWorksType, customJobType; canonicalJobTypeName; legacy placeholders skipped. Take the stored documents, not parseJobDocument rows, which drop the three older fields. No default for a job with no type stored.
- P567 "settings.job_types", and the client writes (save and delete): onlineOnly in OFFLINE_ACTIONS, as the iPhone treats them today.
Update RULEBOOK §1, §13, §21, §35 and the changelog. Add contract ruleCalls for each: mixed-case names; a project, a small works job and another client's job; an admin, a manager and an operative; a blank and an emptied field; nothing changed; a retry giving the same notice id; an old worksType job.

STEP 2: WEB (call the new exports, delete web's own versions)
- ClientsScreen.tsx: clientsListOrder; clientJobs, and load small works too (today it reads projects only); canDeleteClient on the button and in handleDelete.
- projectStore.ts: createClient uses clientCreateDocument and adds writeMetadataFields (missing today); updateClient uses clientEditFields.
- notifyInbox.ts notifyClientCreated: clientCreatedNotices, saved under its ids (today each row gets a random id, so a retry writes a second notice).
- jobTypesStorage.ts: jobTypesRecoveredFromJobs in place of jobTypesFromWorkRecords / jobTypeFieldsFromRecord.

STEP 3: IPHONE (project-planner-ios, after step 1 is on web main)
Take the rulebook with scripts/sync-rulebook-from-web.sh. The iPhone is on 1.138.1, so do the follow-on work of the versions in between as well, and list anything left out.
Call everything through CanonicalBusinessEngine:
- ClientsView.swift: clientsListOrder (not sorted today) and clientJobs (it already shows both kinds). Same order in the client pickers of the project and small works forms; do not change which client is picked first.
- EditClientView.swift: show Delete Client only when canDeleteClient. Today everyone sees it: the client disappears from the list, the app says saved, and the server refuses it. Guard ProjectStore.deleteClient too.
- FirebaseBackend saveClient / clientDocumentPayload: clientCreateDocument and clientEditFields. updatedAt is already added by WriteMetadata.stamped: keep it, never write it twice.
- NotificationService.notifyClientCreated: clientCreatedNotices.
- ProjectStore.jobTypesRecoveredFromWorks: jobTypesRecoveredFromJobs, so older jobs' type names are found as on web.

STEP 4: ANDROID
Nothing to build in this chat. When step 1 is on web main, message the Android chat with the version. It syncs it and opens the Clients and Job types pages.

4-FACTOR TABLE (put it in both PRs)
| Factor | Web | iOS | Android | Shared rule |
| List order | clientsListOrder | clientsListOrder | clientsListOrder | P568 |
| Jobs on a client's page | clientJobs, now with small works | clientJobs | clientJobs | P561 |
| Add and edit | clientCreateDocument, clientEditFields | same | same | P562, P563 |
| New client notice | clientCreatedNotices | same | same | P564 |
| Delete client | canDeleteClient | canDeleteClient, new check | canDeleteClient | P565 |
| Job types from jobs | jobTypesRecoveredFromJobs | same | same | P566 |
| Job types offline | no offline mode | online only | online only | P567 |

LIMITS
- No Firestore rules, index, Cloud Functions or stored data change. The rules already let only admins delete a client.
- Every other answer stays as it is.
- One PR for steps 1 and 2, one for step 3. Tests, green checks and an independent review on each.
- If something here is wrong in the code, tell me before choosing.
```
