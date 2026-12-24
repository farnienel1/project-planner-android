# Web prompt P658, P659: two variations of one job can get the same number

Paste into a web session. Both let web save a number that another variation of the job already has.

## P658: two people adding at once

**What happens.** `createVariation` (`lib/variations/variationStorage.ts`) works out the number and the place with
`newVariationRow` from the rows the screen holds (`existingRows`), or from a list read just before, then writes the new
document. Nothing looks again. Two people who both have "New variation" open see the same next number, and both saves go
through: two VO-004 with the same `sequence`. RULEBOOK §22 says an issued number is never reused.

**What Android does now.** Its Add runs one transaction that reads the job's log `settings/variations_{parentId}`, calls
`newVariationRow` again with the screen's rows plus the log's (`parseVariationLogDocument`), and only then writes the
variation, its `settings/variationItem_{id}` copy and the log. A transaction touched by someone else's save runs again, so
the second person reads "VO-004 is already used on this job. Pick another number." and nothing is written.

**What to change on web.**

1. In `createVariation`, do the same: read the log inside the transaction that creates `variations/{id}`, call
   `newVariationRow` with `existing` = the screen's rows plus the log's rows, and write the log in that same transaction.
   Web writes the log afterwards today; it has to be in the transaction, or two saves do not see each other.
2. If the transaction runs again after its own save went through, keep that save: never refuse it for its own number.
3. Add a test with two adds from the same `existingRows`: the second is refused with `variationNumberTakenMessage`.
4. Say in RULEBOOK §22 "Saving a variation" that every app checks the number inside the save's transaction, and that the log
   is written in it. No answer of any function changes.
5. The iPhone has the same gap, for an iOS session: `VariationEditorSheet.swift` (line 2040) checks only the screen's rows
   with `newVariationNumberChoice`, and `saveVariation` never looks again.

Android protects its own saves. Until web and the iPhone do this too, one of them can still save a number Android has just
given out.

## P659: web does not see variations stored under a job's old id

iPhone builds before rulebook 1.8.0 stored a job's id in capitals (a derived id for one that is not a UUID) in a
variation's `parentId`. RULEBOOK §1 "Job keys" and `variationParentIdForms` (packed) list both forms, and the iPhone and
Android read both. Web reads one: `where('parentId', '==', parentId)` in `readCollectionVariations`, in the live listener
and in the renumber's own read (`lib/variations/variationStorage.ts`). Those old variations are missing from web's list and
totals, and web can give their numbers out again.

1. In those three reads, ask `where('parentId', 'in', variationParentIdForms(parentId))`.
2. Keep a `settings` item copy when its `parentId` is any of those forms, as the iPhone does.
3. Add a test with a variation stored under the capital form: it is listed, and its number is refused for a new one.

Writes stay as they are: a new variation stores the job's own id, and an old one keeps the id it has (the security rules
refuse a changed `parentId`). No rule, index or stored data changes.
