# Web prompt: P721, which ids a person's own bookings may be asked for under

Paste this into a web session (`project-planner-web`). Android changes nothing on web or the iPhone itself.

**What happens today.** With `enforcedReads` on, `firestore.rules` `callerOwnsBookingId` lets an operative read bookings
filed under:

- their login;
- an id their own users document lists in `formerUserIds` or `sameEmailUserIds`;
- an Operatives row whose email is theirs, compared without case but with any space beside it.

`bookingQueryPlan` asks for the ids it is given, which come from `bookingIdsForAccount`. The apps give it different ids:

| | A second people record on the same email, not listed on their own | An Operatives row whose email has a space beside it |
|---|---|---|
| Web (`lib/access/readPlan.ts` `ownBookingIdsFor`) | left out: bookings filed under it are missing, and nothing says so | asked for, refused |
| iPhone (`Rulebook+JobAccess.swift` `updateOwnAccount`) | asked for, refused | asked for, refused |
| Android (`OrganizationData.buildViewer`) | asked for, refused | asked for, refused |

One refused id refuses the whole query (`operativeId in [...]`), so that person sees none of their bookings and can't sign
their timesheet. Checked on the Firestore emulator with web's rules: `in [login, older login, Operatives row]` is answered,
`in [login, second record]` is refused.

**Please decide and change, one answer for all three apps:**

1. Owner decision first: should bookings filed under a second record be the person's to read? Recommendation: yes, by
   keeping `sameEmailUserIds` on the person's users document up to date, written where only an admin or the server can, so the rules allow what the apps ask for and no booking is left out of a signed timesheet.
2. Until a record is listed, `bookingQueryPlan` (or a function beside it) should leave out the ids the rules will refuse and
   say that it did, so an app can tell the person that some bookings could not be read instead of loading none or
   silently leaving some out.
3. The rules and `bookingIdsForAccount` should compare emails the same way (trimmed, without case).

Contract samples: an account with a second record listed and not listed, and an Operatives row whose email has a space.
