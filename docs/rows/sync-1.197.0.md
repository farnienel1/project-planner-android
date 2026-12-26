# Rows from branch sync-1.197.0

## docs/ANDROID_KNOWN_ISSUES.md

| 1531 | **A job's Active users page closed the app when one booking id stands in both booking collections** (A44 job pages, 26 Dec 2026). [Certain] The day list used the booking id alone as its key; the rulebook's calendar export allows for one id in both. No such pair was found in what today's apps write. | **Fixed** 26 Dec 2026: the place in the list is part of the key. Test `JobActiveUsersContentTest.oneBookingIdInBothCollectionsIsTwoDays` closed the app before the fix | - |
