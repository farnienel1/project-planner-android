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
| Web (`lib/access/readPlan.ts` `ownBookingIdsFor`) | left out, and also left out when it is listed in `sameEmailUserIds`, because web passes `formerUserIds` only: bookings filed under it are missing, and nothing says so | asked for, refused |
| iPhone (`Rulebook+JobAccess.swift` `updateOwnAccount`) | left out, as web: bookings filed under it are missing, and nothing says so | asked for, refused |
| Android (`OrganizationData.buildViewer`) | left out, as web (asked for until 24 Dec 2026): bookings filed under it are missing, and nothing says so | asked for, refused |

One refused id refuses the whole query (`operativeId in [...]`): somebody whose row has the space sees none of their
bookings and can't sign their timesheet. Somebody with a second record signs a timesheet that lacks its days. Checked on the Firestore emulator with web's rules: `in [login, older login, Operatives row]` is answered,
`in [login, second record]` is refused.

**Please decide and change, one answer for all three apps:**

1. Owner decision first: should bookings filed under a second record be the person's to read? Recommendation: yes, by
   keeping `sameEmailUserIds` on the person's users document up to date, written where only an admin or the server can, so the rules allow what the apps ask for. That alone does not fix web: `ownBookingIdsFor` must also pass the users
   document's `sameEmailUserIds` to `bookingIdsForAccount` (`aliasIds`), or web still leaves those bookings out of a signed
   timesheet.
2. Until a record is listed, `bookingQueryPlan` (or a function beside it) should leave out the ids the rules will refuse and
   say that it did, so an app can tell the person that some bookings could not be read instead of silently leaving
   them out.
3. The rules and `bookingIdsForAccount` should compare emails the same way (trimmed, without case).

## The same question: a manager moved to operative during a pay run

A manager's days are `managerSiteBookings`. Once the person is an operative, `bookingQueryPlan` lists only `bookings`, and with
`enforcedReads` on the rules refuse the other collection. The site bookings they had earlier in the pay run are left out of
the timesheet they sign, and nothing says so. The iPhone and Android both do this today.

4. Owner decision: should those days be on the timesheet? Recommendation: yes. The plan would then also ask for the person's
   own site bookings (`managerSiteBookings` where `userId` is theirs), and `bookingReadAllowed` would allow a person their own.
   Publish the rules before any app asks, or the read is refused and nobody at that level can sign.

Contract samples: a person at the operative level with a site booking of their own; an account with a second record listed and not listed, and an Operatives row whose email has a space.
