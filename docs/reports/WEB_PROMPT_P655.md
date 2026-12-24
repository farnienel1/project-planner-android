# Web prompt: P655 (job types that come back after they are deleted)

Paste into a web session. Android found it while building the Job types page on rulebook 1.158.0. Android known issue #633.

The Job types page lists `mergeJobTypeCatalogues(stored, recovered)`: the stored names, the names still on the company's jobs (`jobTypesRecoveredFromJobs`) and the five the rulebook always adds back (CAT A, CAT B, Decarbonisation, Maintenance, Small Works). `jobTypesChangeWriteFields` removes a name from the stored list only. So:

- **Delete on a default, or on a name a job still has, does nothing the person can see.** On the website and the iPhone the row goes and comes back, with no word why. Android leaves Delete off those rows, worked out from the two functions above, and does not say why either.
- **Typing a name that shows but is not stored.** `jobTypesChangeWriteFields` saves it, because it compares with the stored names. The iPhone compares with the names on the page and says "This job type already exists".

Please decide, and put it in the rulebook:

1. A function that says, for each name on the page, whether it can be removed and, when it cannot, why (a default, or on a job), for example `jobTypeRows(stored, recovered)`.
2. The words for a name that cannot be removed, and whether the page says them on the row or when somebody tries.
3. Typing a name that already shows: saved, or "This job type already exists"? And the words for it, so all three apps say the same.
4. The website asks `Delete "X"?` first; the iPhone and Android delete with no question. Should all three do the same?

For each: the function or words, the contract samples, and the rulebook version, so all three apps can take it together.
