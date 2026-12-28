# Rows from branch sync-reader-scroll

## docs/ANDROID_KNOWN_ISSUES.md

| 2008 | ~~**A screen reader's scroll past the top of a page left the refresh circle over its title, and the next scroll down moved nothing**~~ (28 Dec 2026; seen in the pictures of the whole-app walk on Annual leave, then repeated on a small page). **Fixed** (branch `sync-reader-scroll`): Material keeps a pull until the finger lets go, and TalkBack, Switch Access and a keyboard scroll without one. What such a scroll has left over at the top now ends there; a finger pulls as before. It is every page with pull to refresh: Home, Projects, Small Works, Tasks, Notifications, Annual leave, the people lists, Edit user, Timesheets, Materials and Switch organisation | [Certain, on the page test: it moved 0 of a whole screen] Not tried with TalkBack on a real phone | `PPRefresh.kt`; `PullToRefreshContentTest` |
