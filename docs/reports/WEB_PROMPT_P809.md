# Web prompt: P809, how many people have signed one toolbox talk

Paste this into a web session (`project-planner-web`). Everything below was read in the code on 25 Dec 2026 at rulebook
1.176.0; nobody has tried it.

**What is missing.** Each talk or RAMS on a manager's Tracking list says how many people have signed it: "3 of 5 operatives
signed" on the phones, "3/5 signed" on web. The rulebook gives that only for a person's own talks (`toolboxTalksToSign`,
`signedCount` and `recipientCount` on each row) and for the whole job (`healthSafetyHubStats`). For one talk on the
manager's list each app counts by itself, and they do not count the same:

| App | Out of how many | Where |
|---|---|---|
| Web | the larger of the signature rows and the people on the talk (`recipientUserIds`) | `signedPercent`, `lib/healthSafety/hsTracking.ts` |
| iPhone | the signature rows | `signatures(for:)`, `ProjectHealthSafetyView.swift` |
| Android | the signature rows | `HsSignatureCounts.perIssue`, `HealthSafetyData.kt` |

So a talk sent to 5 people with only 4 signature rows stored, 3 of them signed, reads "3/5" on web and "3 of 4" on the
phones.

**Please add** to `lib/canonical/toolboxTalkSigning.ts`, exported through `index.ts` and `bundleEntry.ts`:

```ts
toolboxIssueSignOffProgress({ issues, signatures }): { issueId: string; signedCount: number; recipientCount: number }[]
```

- one row for each issue, in the order given, also for an issue without signature rows and for a scheduled one;
- `issues` are `{ id, recipientUserIds? }` and `signatures` the rows `healthSafetyHubStats` takes; ids are compared as
  there (`normalizeDocumentId`);
- signed is `normalizeHSSignatureStatus(status) === 'signed'`.

**Please decide two things**, and say them in the RULEBOOK (§39, and §21 for the job's totals):

1. **Out of how many.** Recommended: the signature rows, as `toolboxTalksToSign`, the job's own totals and both phones do.
   Then web's list changes, and `recipientUserIds` is not needed. The other way is web's larger of the two; then
   `toolboxTalksToSign` and `healthSafetyHubStats` need it as well, or the same talk shows two figures.
2. **Someone with two rows on one talk**, signed under one of their ids and not under the other. Today
   `awaitingSignatures` does not wait for them, but `signedCount` and `signatureCount` count both rows, so everyone has
   signed and the page still says "4 of 5". Recommended: count such a person once, as signed, here and in
   `toolboxTalkSignOffTotals`. It needs the `roster`, as `toolboxTalkAwaitingCount` already takes. If you would rather leave
   it, count the rows as they are and nothing else changes.

**Contract samples:** some signed; none signed; everyone signed; an issue without rows; a scheduled issue; ids in another
letter case; a status in another spelling; and whichever way is chosen, a person missing a row and a person with two.

Then please move web's `HsTrackingIssueCard` (the Tracking list) and `HsSignedProgress` (a talk's page) onto it, both in
`components/projects/features/hsTalkScreens.tsx`. The iPhone and Android read it after their next rulebook sync.
