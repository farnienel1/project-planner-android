# Web prompt: P769, two texts of the overtime pages

Paste this into a web session (`project-planner-web`).

---

Please add two functions to `lib/canonical`, with tests and a rulebook version bump, and use them on the web pages that write these texts now.
They change no rule: web and the iPhone each write the words in their own code today, and Android cannot show them until the rulebook does
(Android parity row A68, known issue #72).

| Function | Answers | Written now in |
|---|---|---|
| `overtimeLineDetailText(line)` (a line of `payeOvertimeLines`) | `Tue 8 Dec · 07:00–16:00`, then ` (asked 07:00–18:00)` when its request line is an `edit` with both proposed times, then ` · day 07:30–16:00` when the line's figures have a `dayWindow`. The booking's `timeSlot` when it has no times | web `components/overtime/OvertimeScreen.tsx` (the "(asked" line); iPhone `OvertimeViews.swift` `lineDetail` |
| `overtimeRequestLineText(line)` (a line of an overtime request) | What the person asks, for whoever answers it: see below | web `OvertimeScreen.tsx` `describe`; iPhone `OvertimeViews.swift` `describe` |

`overtimeRequestLineText` today:

- `cancel`: "Not worked — asks to remove the booking"
- `edit`: "Changed to 07:00–18:00 at ×1.5: 1h → 2.5h" (" at ×1.5" only with a proposed rate)
- `strike`: "Not worked — trim to 07:30–16:00: 2h → 0h"
- otherwise: "Confirmed as booked: 2h"

**Two differences to settle:**

1. The iPhone puts the day in front ("Tue 8 Dec · Changed to …", `formatPayePayrunDay`); web shows the day apart. Leaving the day out of the
   function lets both keep what they have.
2. For a booking with no times web words its slot (`namedSlotLabel`), while the iPhone shows the stored slot as it is. Please use web's.

| Platform | Then |
|---|---|
| Web | Uses the two functions in place of its own words |
| iOS | The same, in an iOS session |
| Android | Shows both, and A68 closes |
| Shared rule | Two texts, no change to a rule |
