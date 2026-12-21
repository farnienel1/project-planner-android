# Web prompt: P430–P431 (My Schedule calendar export, 21 Dec 2026)

Paste the block below into a web chat. Each proposal adds a rule to `lib/canonical` with a rulebook version bump; Android
then takes it with `scripts/sync-rulebook-from-web.sh` and calls it. Android known issue #331, parity row A27.

```
P430 — My Schedule "Add this week to Calendar": the events, as one rule

Today three apps build the calendar events of a person's week three different ways, none in the rulebook:
  - iOS (MyScheduleView.swift weekExportEvents :2170–2193 manager view, :3235–3258 operative week;
    Models/OperativeBookingInterval.swift and ManagerScheduleInterval.swift calendarBlock / scheduleLabel):
    start / end = the booking's `slotInterval` minutes as wall-clock times on the booking's organisation day in the
    organisation zone (a finish past 24:00 on the next day); no interval -> midnight to 08:00 (manager AM / PM:
    midnight to 04:00), a Swift fallback. Title "<place> – <scheduleLabel>", where scheduleLabel is
    "HH:mm–HH:mm" for AM / PM from slotInterval, else the stored clocks plus " · no break" when the break is removed,
    else the slot's Swift display name. Place: "<jobNumber> <siteName>" for jobs, the location's display name, the
    custom name, else "Site". A labour booking whose job is not loaded is left out.
  - web (lib/scheduling/bookingCalendarExport.ts, components/schedule/AddWeekToCalendarButton.tsx): its own slot table
    (clashIntervalMinutes, "EVENING" / "OVERTIME" windows), date-fns startOfDay + addMinutes in the BROWSER's zone
    (not the organisation's), its own labels ("Full day", "Custom hours"), and an .ics with floating local times.
  - Android: none yet (it may not write its own, AGENTS.md hard rule 3).

Please add to lib/canonical (with tests, contract fixtures and a version bump):
  - scheduleCalendarEvents({ labour, managerSchedule, places, policyState, timeZone }) ->
      [{ id, collection, dayKey, title, startIso, endIso, startLocal: "YYYY-MM-DDTHH:mm", endLocal, timeZone }]
    over the reader rows the person's My Schedule week already shows (labour and manager schedule), each priced on its
    own day under the working hours in effect that day (`slotInterval`), wall-clock times in the organisation zone
    (right on the clock-change Sundays), an overnight finish on the next organisation day, the title words decided
    once (the place, and the time words: say whether " · no break" and the slot names stay), and what happens with
    no interval (iOS invents midnight–08:00; better: leave the booking out, or the whole day).
  - scheduleCalendarIcs(events, calendarName) -> the .ics text, with TZID (or UTC) times so any phone shows the
    organisation's times, UID per booking ("pp-booking-<id>@projectplanner" as web), CRLF lines, escaping.
  - the words as constants: "Add this week to Calendar", "No bookings this week to add.", the destination
    picker's title / subtitle ("Add this week", "Choose which calendar to add this week's bookings to."), and the
    result messages iOS and web show (they differ today).
Then web, iOS and Android all call it. Also note for iOS: ScheduleCalendarExport.swift packs a week into one Google /
Outlook event with DateFormatter in the PHONE's zone (:180 `ctz` TimeZone.current, :220, :281, packedEvent :288);
the packed title and details could come from the same rule (scheduleCalendarPackedEvent(events)).

P431 — which calendar destinations each phone offers (owner decision, no rule needed)

iOS offers Apple Calendar (EventKit write), Google Calendar and Outlook (EventKit write into a matching account, else
the app's URL scheme or web compose link). Android has no Apple Calendar and no EventKit. Proposed for Android, once
P430 is in: "Calendar on this phone" (hand the .ics from scheduleCalendarIcs to the phone's calendar app, or insert
the events after the calendar permission is granted), "Google Calendar" and "Outlook" (their web compose links, one
event per booking or P430's packed event). Owner to choose: share an .ics (no new permission) or write events
directly (adds the READ/WRITE_CALENDAR permission to the Play listing).
```
