# Web prompt: P370–P379 (scheduling and bookings, 20 Dec 2026)

Paste the block below into a web chat. Each proposal adds a rule to `lib/canonical` with a rulebook version bump; Android
then takes it with `scripts/sync-rulebook-from-web.sh` and calls it. Nothing here changes how web behaves today unless
the proposal says so.

```
P370 — My Schedule "Another booking this day" (Book yourself in)

iOS MyScheduleView.swift runBookingFlow (:1598–1611, secondBookingMessage :1443–1447) asks, before a manager or admin
books themself a second booking on a day that already holds one (and no orange clash row was found):
  title  "Another booking this day"
  message "You already have:\n• <slot label> — <place>\n…\n\nAdd: <new slot label>?"
  buttons "Add booking" / "Cancel"
The words, the slot labels and the place names are built in Swift. Android cannot ask it without guessing.

Please add to lib/canonical (with tests and a version bump):
  - SECOND_BOOKING_TITLE, SECOND_BOOKING_ADD_LABEL constants;
  - secondBookingPrompt({ existing, request, day, places }) -> { ask: boolean, title, message } | null,
    where `existing` are the person's own bookings on the day (labour and manager schedule, as bookingSavePlan's
    `existing`), `request` the booking being made (BookingSaveRequest shape), `day` the working-hours state, and
    `places` the job / location names. `ask` is false when the day holds nothing else or when bookingSavePlan already
    lists the day as an orange row.
Decide whether web's My Schedule self-booking asks the same (today it does not, as far as Android can tell); iOS and
Android then call it. Android known issue #270 (2).
```
