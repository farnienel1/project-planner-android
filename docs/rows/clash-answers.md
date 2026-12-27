# Rows from branch clash-answers

## docs/ANDROID_KNOWN_ISSUES.md

| 1781 | ~~**An answer given to a clash covers a booking that comes in later**~~ **Fixed** (branch `clash-answers`, rulebook 1.200.1, P964). Book labour, Schedule booking and Quick Add keep each ✓, Replace and ✕ with the bookings its row showed when it was pressed, and `bookingSavePlan` says whether it still holds: a row shows as chosen only what the plan gives back. "Check these days" in Book labour is now asked again when the bookings change while it is open, and closes with the rulebook's words when somebody of several has been booked meanwhile. After a refused save Book labour keeps the answers (RULEBOOK §37), until Cancel, another place or other hours | A colleague's booking that comes in after the answer is asked about, also when it comes in at the press of Book, Confirm or Save. One that goes again asks nothing; ✕ stays | Nothing. Edit booking's own question about leave is not part of this |
