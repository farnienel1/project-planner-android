# Web prompt: P692 and P693 (a job's materials: the draft banner, and how long lines are kept)

Paste into a web session. Found on rulebook 1.165.0 while finishing Android's Materials page (A48).

## P692: which lines does "Draft ready to send" send?

The iPhone shows the banner while any line of the job is a draft, on any day (`AdminManagerMaterialsView.swift:186`). A press collects every draft of the job, but that list is then never used: the Send list opens with the lines of the day on screen, all ticked, drafts or not (`materialsForSend`). So on a day with nothing it opens an empty list, and on a day already ordered it offers those lines again.

Android opens the Send list of the day on screen when it has a draft, else of the nearest day with one (`materialsNearestDayWithLines` over the drafts' days). With drafts on several days the banner stays until each is sent (known issue #684).

Please add one function to `lib/canonical`, for example `materialDraftSend(lines, { selectedDayKey })` → `{ show, dayKey, lineIds }`, and say:

1. Does the banner send one day's drafts, or every draft of the job in one send?
2. If every draft: which day does the send record carry as its `materialsDate`, and which delivery does an order start with?
3. Are lines already quoted or ordered on that day left out?

## P693: are material lines deleted after a year?

After a job's materials load, the iPhone tells staff once per job: "Material orders are kept in the app for about one year per job (by the date the material is needed). Older lines are removed automatically to keep lists manageable." (`MaterialsView.swift:85`).

Nothing was found that removes them: not in the iPhone app, the rulebook, or web's Cloud Functions. Android does not show the notice, because it would promise a deletion that does not seem to happen (known issue #90 (5)).

Please ask the owner which is true, then either:

1. add the period and the words to `lib/canonical` (and the clean-up that keeps the promise), so all three apps say the same; or
2. take the notice out of the iPhone app.
