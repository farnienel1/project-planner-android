# Web prompt: P774, the search on the first page of "Book yourself in"

Paste this into a web session (`project-planner-web`). Android changes nothing on web or the iPhone itself.

**What happens today.** My Schedule's "Book yourself in" opens on a page of places. The iPhone has a search box there. Android
has none (known issue #270 (4), parity A27): the rulebook's `worksListSearch` looks through jobs, and there is no function for
the company's own places. The Projects and Small works lists behind the page can be searched on Android already.

**What the iPhone does** [Certain, read in the code, not run]: `Views/MyScheduleView.swift`,
`ManagerSelfBookingLocationPickerSheet` (about :2225–2400), written in Swift.

- The box says "Search office, project, small works...".
- What is typed is trimmed and compared in lower case. Nothing typed shows everything.
- A row stays when its **title** holds what was typed, anywhere in it, as one piece: "high street" finds "J-1 High Street",
  "street high" does not. Accents count.
- The line under the title is **not** searched, although it is shown: the client's name, or "Custom location".
- The order never changes. The rows looked at, in order:
  1. "Company locations": "Office", "Working from home" and "Site survey", each only when the company has it on, then the
     company's own places in their stored order;
  2. "My projects and small works": the person's own projects, then their own small works, titled job number and site name;
  3. "Jobs": "Projects" and "Small works", each with "N active". N is the number that match, and the list each one opens
     holds only those (it has no search box of its own).
- "Company locations" keeps its heading with nothing under it when no place matches.
- When none of the person's own jobs match, it says "No projects or small works assigned to you.", even to someone who has some.

**Questions for the owner.**

1. Should the client's name be found too? `worksListSearch` may already look at more than the title on the Projects and Small
   works lists: the same words should find the same job on both pages. Recommended: jobs as `worksListSearch` finds them, the
   company's places by their name.
2. What should it say when the person has jobs of their own but none match? Recommended: words of its own, such as "No
   matches", because the iPhone's sentence is not true then.

**What is asked for.** One function in `lib/canonical`, for example
`selfBookingPlaceSearch({ locations, managedProjects, managedSmallWorks, projects, smallWorks, query })`. It gives:

1. each list with only the rows that match, in the order it was given;
2. the two counts for "Projects" and "Small works";
3. the words for a part with nothing left, and whether its heading stays.

The placeholder text comes with it as a constant, so that both apps use one sentence. The iPhone then drops its Swift match,
and Android adds the box.

**Tests.** Nothing typed; spaces only; capitals; a part of a word; two words in the wrong order; an accent; a company place;
a place the company has off (never shown); an own job; a job that is in both "My projects" and "Projects"; a client's name (as
question 1 is answered); nothing matching, with and without jobs of their own.
