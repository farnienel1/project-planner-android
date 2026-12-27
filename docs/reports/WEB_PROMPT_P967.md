# Web prompt: P967, which refused id was a former login

Paste this into a web session (`project-planner-web`). Read in the code on 27 Dec 2026 at rulebook 1.200.0. Android builds nothing of its own for it.

| Number | What is missing | What is asked | Known issue |
|---|---|---|---|
| P967 | A person's price work and expenses are read under every id they have had. The server can refuse a former login, and items added under it are then missing from the total. The website says so ("Items added under another login could not be read, so the total may be too small.") for a refused id that was a login, not for the id an invitation had before it was accepted. That test is in website code only: `wasALogin` in `lib/payeClaims/payeClaimsData.ts`, by `isUuidString` in `lib/ios-parity/uuid.ts` | One function in `lib/canonical`: the refused ids in, the sentence or nothing out, so that the test and the words are the same everywhere. With samples in the parity fixtures: no refused id, an invitation's id, a former login, both | 1782 |

| Factor | What changes |
|---|---|
| Web | `payeClaimsData.ts` and `PayeClaimsScreen.tsx` ask the rulebook instead of their own test and words |
| iOS | Can say the same sentence on its claims page |
| Android | `PayData.claims` passes the refused ids, and the claims page shows the sentence by the total |
| Shared rule | One new function and a version bump |
