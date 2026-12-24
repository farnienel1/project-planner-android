# Web prompt: P691 (the material catalogue's three figures)

Paste into a web session. Found on rulebook 1.165.0 while finishing Android's Material catalogue page.

The top of the catalogue shows Brands, Categories and Added today. The rulebook has no function for them, so each app counts in its own code, and the counts differ:

| Figure | iPhone (`MaterialCatalogStore.brandCount` / `categoryCount` / `countAddedToday`) | Website (`MaterialCatalogueScreen.tsx`) |
|---|---|---|
| Brands | The stored brand (`materialBrandStored`), capitals and spaces ignored | The stored brand as typed, so "Wago" and "WAGO" are two |
| Categories | As typed, and never fewer than the groups the page shows | As typed, with "Other" for items that have none |
| Added today | Today on the phone's clock | Today on the computer's clock |

Android leaves the three figures out rather than add a third way (known issue #681).

Please add one function to `lib/canonical`, for example `materialCatalogueCounts(items, { nowMs, timeZone })` → `{ brands, categories, addedToday }`, and say:

1. Is a brand or a category that differs only in capitals or spaces one or two?
2. Do items with no category count as a category (the page shows them in a group of their own)?
3. Is "today" the organisation's day (`organizationTimeZone`), as everywhere else?

With the contract samples and the rulebook version, so all three apps can take it together.
