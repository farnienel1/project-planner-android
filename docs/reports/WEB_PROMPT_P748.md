# Web prompt: P748, search on a job's RAMS and Other H&S documents (24 Dec 2026)

Written 24 Dec 2026 from the Android chat, against rulebook 1.167.0.

**Why:** the iPhone has a search box over the RAMS list and the Other list of a job's Health & Safety. It matches in Swift.
Web has no search there, and the rulebook has no function for it, so Android leaves the box out (known issue #757). It is
the last thing a person can see on the iPhone's two lists and not on Android's.

## For you

1. Open a **web** chat in `project-planner-web` and paste the block below.
2. Merge it when its checks are green and its review is done.
3. In the Android chat, type `rulebook <VERSION> merged`; Android syncs it and adds the search box.

```text
Task: P748 — one search for a job's RAMS and Other H&S documents, for web, iPhone and Android.

CONTEXT
- Android runs the packed rulebook through RulebookEngine (twin of iOS CanonicalBusinessEngine.swift); it may not decide
  business rules in Kotlin. Android and iOS are read only from here; write the iOS hand-off with npm run rulebook:handoff.
- iOS today, ProjectHealthSafetyView.swift: filteredRamsDocuments matches the title, trade, status and file name;
  filteredOtherDocuments the title, trade, category and file name. Any case, the search text trimmed, an empty search
  shows everything. The stored category is matched ("site_wide"), so typing "site wide", as the row reads, finds nothing.

WHAT TO ADD (lib/canonical, with a rulebook version bump and contract samples)
1. healthSafetyDocumentSearch({ kind: 'rams' | 'other', documents, search }) -> the ids that match, in the list's order.
   documents are parseHealthSafetyDocument's rows. Match the category as it is read on the row too.
2. HEALTH_SAFETY_DOCUMENT_SEARCH_COPY: the box's hint for each list ("Search RAMS…", "Search other documents…") and the
   words when nothing matches ("No matching RAMS" / "Try a different title, trade, or file name.", and the Other list's).
3. Web: the same box on its two lists, through the function.
4. iPhone hand-off: both Swift filters replaced by the function.

TESTS: each field on its own, upper and lower case, spaces round the search, no match, an empty search, a document with
no trade and no file name.
```
