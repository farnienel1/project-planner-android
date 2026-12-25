# "Book yourself in": the search box on its first page (P774, row A27) — plan

Plan only: nothing here is built. Line numbers are this branch's (`ready-schedule-company`).
RULES = `core/rulebook/src/main/java/us/projectplanner/android/rulebook`, DATA = `core/data/src/main/java/us/projectplanner/android/data`,
UI = `app/src/main/java/us/projectplanner/android/ui/booklabour`. It is the last thing left on A27 (#270 (4)).

## 1. What rulebook 1.178.0 brings

`selfBookingPlaceSearch`, `SELF_BOOKING_SEARCH_PLACEHOLDER` and `SELF_BOOKING_NO_OWN_JOBS_MESSAGE`. **First read the published function, its RULEBOOK
text and its test cases:** what is sent and answered below is what the proposal asked for (`docs/reports/WEB_PROMPT_P774.md`), not what was published.
Take the rulebook in its own "Sync rulebook 1.178.0" pull request before this one.

- Sent: the company's places, the person's own projects and small works, all projects and small works, and what was typed.
- Answered: each list with the rows that match, in the same order; the two counts; the words for a part with nothing left.
- The placeholder: the grey words in the empty box. The message: what "My projects and small works" says to somebody who has none.

## 2. Where each goes

1. **Wrapper**, `RULES/WorksCardRules.kt`, after `worksListSearch` (:61): `selfBookingPlaceSearch(...)`, and the two constants with `constant(...)`, as
   `secondBookingAddLabel` (`SecondBookingRules.kt`:74). Send small rows (id, job number, site name, client) and put the answer back on the stored jobs by
   id. A project and a small work can share an id, so keep the lists apart. No answer is null, never "everything".
2. **Data**, `DATA/BookLabourData.kt`: `BookLabourSource` (:157) gets `placeSearch(snapshot, query)` beside `search` (:185), made beside :517. The two
   constants can be read once with the page.
3. **Model**, `UI/BookLabourModel.kt`:
   - `Draft` (:293) gets `placeSearch = ""`, its own text and not the job lists' `search` (:302). `Ready` gets it too, with the placeholder and the words.
   - Under `if (selfBooking && step == BookLabourStep.Destination)` (:433) ask the rule. From its answer: `managedJobs` (:436; keep the `managed` check),
     `locations` (:481, still only when `otherAllowed`), `projectsCount` (:492), `smallWorksCount` (:493). No answer: `return unavailable`.
   - `openJobs` (:588) opens the list with the same text: `search = d.placeSearch`. The iPhone's list holds only what matched. The list then asks
     `worksListSearch` (:421): **check that it keeps the same jobs as the count said**. If the two rules differ, use the ids of `selfBookingPlaceSearch`.
   - A new `placeSearch(text)` beside `search` (:593). Back from a list (:792) keeps the first page's text; closing the page forgets it.
4. **Screen**, `UI/BookLabourScreen.kt`: `BookLabourActions` gets `onPlaceSearch` beside `onSearch` (:128, :203). In `selfPickerItems` (:580) the box goes
   under the day (:582), drawn as the lists' (:802), tag `bookYourself.search`, no capitals and no autocorrect, as the iPhone. At :588 the rule's message
   replaces `book_yourself_no_my_jobs` (`strings_book_labour.xml`:89, then delete it); with text typed, the rule's words for "nothing matches".
   "Company locations" keeps its heading with nothing under it, as the iPhone, unless the rule says otherwise.

No calculation in Kotlin goes or comes: nothing is trimmed, lower-cased or compared here.

## 3. Tests

- **Real engine** (`core/rulebook/src/androidTest/.../BookLabourRulesTest.kt`, on the emulator): nothing typed; spaces only; capitals; part of a word; two
  words in the wrong order; an accent; a company's own place; an own job, and one that is in both lists; a client's name; nothing matching, with and
  without own jobs; both constants. Take the expected answers from web's cases.
- **Model** (`BookLabourModelTest.kt`, from :1124; `Source` at :216 needs the new function; :1466 delegates to it): `searchKeepsMatchingPlacesAndJobs`,
  `theCountsAreTheMatches`, `theJobListOpensWithTheSameText`, `backFromAListKeepsTheText`, `noMatchIsNotNoJobs`, `noAnswerSaysTheRulesCouldNotBeLoaded`.
- **Screen** (`BookLabourContentTest.kt`, `selfReady` :398): the box and its grey words; typing calls `onPlaceSearch`; nothing found; add the box to
  `bookYourselfUnderEachCondition` (:447). `bookYourselfWithNoJobsOfMyOwnSaysSo` (:424) then gets its words from the page's state.

## 4. Then

Copy A27 and #270 from `docs/rows/ready-schedule-company.md` if that file is still there, else from the two tables: A27 becomes ✅ once GitHub's run is green
and a reviewer has read it, #270 (4) is fixed. Known before starting: the website has three boxes, one for each column, and says "No locations match that search."
[Certain, read in web's code for the older plan]; the iPhone has one box and searches the title only. Follow the rule where they differ, and write it in #270.
