# Web prompt: P727, old logins in a second company

Paste into a web session.

**What happens.** An operative whose home company is A also works in company B. Their users document lists a login they
had before (`formerUserIds`). In company B, with `enforcedReads` and `operativeOwnLeave` on, their bookings and annual
leave are refused, so My Schedule, their jobs and their leave are empty.

**Why.** Web (`ownBookingIdsFor`), the iPhone (`JobAccessContext.updateOwnAccount`) and Android (`OrganizationData`) pass
the old login to `bookingQueryPlan` and `leaveQueryPlan` in every company. `callerOwnsBookingId` in `firestore.rules`
accepts it only where `homeOrgIs(home, orgId)`. One id the rules refuse refuses the whole query. In Android's
`OwnReadsRulesEmulatorTest`, against the current rules: `operativeId in [uid]` is answered, `operativeId in [uid, old login]` is refused.

**Proposal.** Let the rulebook decide which stored ids count in the open company: `bookingIdsForAccount` also takes the
person's home company and the open one, and leaves out `formerIds` and `aliasIds` when they differ. The three apps pass
both. Add a fixture for each case and a rules test of both plans for a guest with an old login. No rules change is needed.
