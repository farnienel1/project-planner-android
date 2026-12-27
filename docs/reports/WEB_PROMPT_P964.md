# Web prompt: P964, an answer to a clash counts only for the bookings it was given for

Paste this into a web session (`project-planner-web`). Read in the code on 27 Dec 2026 at rulebook 1.200.0. Android builds nothing of its own for it.

**What happens now.** On the booking pages the booker answers a clash with ✓ (keep both), Replace or ✕, per person and day. A colleague's booking that comes in after the
answer is covered by it: booked over without being asked about, and with Replace removed too. The website decides this in its own code since its pull request 668
(`carryDayDecisionsOverNewBookings`); Android and the iPhone have nothing for it.

**What is asked.** `bookingSavePlan` in `lib/canonical` takes with each decision the ids of the bookings it was given for (a decision without ids: as before).
1. ✓ stands while every booking that clashes now is among them. One that goes again changes nothing.
2. Replace stands only when the bookings it would remove are exactly those.
3. ✕ always stands.
4. An answer that does not stand comes back as not resolved, so every page asks again.

| Factor | What changes |
|---|---|
| Web | Its own function moves into `lib/canonical`; the pages pass the ids |
| iOS | Passes the ids |
| Android | Passes the ids in Book labour, Schedule booking and Quick Add (known issue 1781), and keeps the answers after a refused save |
| Shared rule | `bookingSavePlan`, a version bump, samples in the contract |

**P965, still open: 1.200.1 answered P964 above, not this.** `bookingSaveOutcome` names a lone refusal that has a `label` too ("Cal Dean: This booking could not be saved."): today it drops the label when one booking is refused and nothing was kept (known issue 1631).
