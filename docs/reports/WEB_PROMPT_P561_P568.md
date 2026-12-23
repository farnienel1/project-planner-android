# Web prompt: what Clients and Job types still decide in each app (P561–P568)

Written 23 Dec 2026 from the Android chat, against the rulebook mirror 1.143.0. Android branch `clients-job-types-143`
(parity A45, known issue #560) now asks `canOpenClients` and `canOpenJobTypes` (1.141.0, P36) before either page reads
anything. Both pages stay closed for testers, because each still needs a decision that web and the iPhone make in
their own code, and the owner's rule is that Android never copies one. Where web and the iPhone disagree, the owner
decides first (marked **Owner**).

## For you

1. Answer the four **Owner** questions below (one line each is enough).
2. Open a **web** chat in `project-planner-web` and paste the block at the end, with your answers.
3. Let it finish, get its independent review, and merge it when the checks are green.
4. In the Android chat, type `rulebook <VERSION> merged`. Android syncs it in its own "Sync rulebook <VERSION>" PR, then
   builds New client, Edit client, Delete client and Job types' add and remove on the new exports, and opens the pages.

## What each app does today

| P | Decision | Web | iPhone |
|---|---|---|---|
| P561 | Which jobs a client's page lists | Projects whose `client.id` equals the client's id, then `visibleWorks`; **small works never listed** (the page reads `projects` only) | Projects **and small works** whose `client.id` equals the client's id, then `WorkAccess.visibleWorks` |
| P562 | The new client document | a new UUID as its id (`newUuid()`); trimmed fields, empty ones stored as `""` (`serializeClient`); `createdAt` **and `updatedAt`** | a new UUID as its id (`client.documentId`); empty fields stored as `""`; `createdAt`, **no `updatedAt`** (`FirebaseBackend.clientDocumentPayload`) |
| P563 | What an edit hands `clientWriteFields` | name, email, phone, contactPerson, address (`""` when empty) and `updatedAt` now | the same fields with `""`, **no `updatedAt`** |
| P564 | The "New Client Created" notices | title "New Client Created", "{createdBy} added a new client: {name}", `companyActivity` recipients, built in `lib/firebase/notifyInbox.ts` | the same words, built in Swift (`NotificationService.notifyClientCreated`), row id from `clientCreated\|{id}` |
| P565 | Who sees Delete client | Admins only (`hasAdminAccess`) | Everyone who can open Edit client (the server then refuses anyone who is not an admin) |
| P566 | Job type names recovered from jobs (the `recovered` input of `mergeJobTypeCatalogues`) | `jobType`, `type`, `worksType`, `projectWorksType` and `customJobType` / `worksType` of every project and small works document, canonicalised, legacy placeholders skipped (`lib/jobTypes/jobTypesStorage.ts`) | `customJobType` and `jobType` of every job it holds (`ProjectStore.jobTypesRecoveredFromWorks`) |
| P567 | Job types offline | (no offline mode) | Online only, as organisation settings (`OfflinePolicy`); `OFFLINE_ACTIONS` has no id for it (an unlisted id already reads online only) |
| P568 | Order of the Clients list | By name, ignoring case (`ClientsScreen.tsx` `orderedClients`) | As the listener gives them (no sort) |

**Owner** questions:

1. P568: should the Clients list be in name order (web) or stored order (iPhone)?
2. P561: should a client's page list their small works too (iPhone) or projects only (web)?
3. P562 / P563: should a new or edited client get `updatedAt` (web) or not (iPhone)? (Both store a cleared field as
   `""`; say if it should be removed instead.)
4. P565: should Delete client show to admins only (web) or to everyone who can edit (iPhone)?

```text
Task: Android proposals P561–P568 (RULEBOOK §1, §13, §35, Clients and Job types). Keep every other answer as it is.
Owner answers: P568 <name order / stored order>; P561 <projects and small works / projects only>;
P562/P563 <updatedAt on create and edit: yes / no>, <cleared field: "" / removed>; P565 <admins only / everyone who can edit>.

Today the Clients and Job types pages decide these in each app's own code (web ClientsScreen.tsx,
lib/stores/projectStore.ts createClient / updateClient, lib/firebase/notifyInbox.ts notifyClientCreated,
lib/jobTypes/jobTypesStorage.ts jobTypesFromWorkRecords / jobTypeFieldsFromRecord; iOS ClientsView.swift,
EditClientView.swift, FirebaseBackend.clientDocumentPayload, NotificationService.notifyClientCreated,
ProjectStore.jobTypesRecoveredFromWorks). Move each into lib/canonical, as the owner answered:

- P561 clientJobs(client, jobs, viewer, context): the jobs a client's page lists (which kinds, matched by the job's
  client id as parseJobDocument gives it, jobClientId for a job with a client name but no id), then visibleJobs.
- P562 clientCreateDocument(form, { organizationId, nowIso }): the new client's document id and fields (trimmed;
  the owner's answer for empty fields; createdAt / updatedAt), for every app to write with writeMetadataFields.
- P563 clientEditFields(stored, form, nowIso): the edit's { set, remove } through clientWriteFields (the owner's answer
  for empty fields and updatedAt).
- P564 clientCreatedNotices(client, context): the "New Client Created" rows, as jobCreatedNotices does for jobs
  (companyActivityRecipients, never the actor; title, message, relatedId the client, notificationDocumentId of
  clientCreated|{id}|{recipient} so a retry never writes two).
- P565 canDeleteClient(user): who sees Delete client (the owner's answer; the security rules stay as they are).
- P566 jobTypesRecoveredFromJobs(jobs): the names recovered from jobs for mergeJobTypeCatalogues, over
  parseJobDocument rows (say which stored fields count; legacy placeholder documents skipped).
- P567 name "settings.job_types" (online only) in OFFLINE_ACTIONS.
- P568 clientsListOrder(clients): the Clients list order, over parseClientDocument rows.

Add contract ruleCalls for each (a client with and without email, phone and address; a project and a small works
job of the client and one of another client; an admin and a manager for canDeleteClient; a legacy worksType job for
the recovered names). Web calls the new exports in place of its own code. No Firestore rules, index or Functions
change. Bump the rulebook version and note it in the changelog.
```
