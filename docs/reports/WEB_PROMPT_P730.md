# Web prompt: P730, editing a member whose own account names another company

Paste this into a web session (`project-planner-web`). Android changes nothing on web or the iPhone itself.

**What happens today.** Somebody in two companies has one account, and it names the company they are at home in. In the
other company an admin sees them on Manage Users at that company's level (`organizationLevelFor`). The rulebook says where
a change made there goes for the line manager (`orgLineManagerEditTarget`), the name (`memberNameEditPlan`), Active
(`userActiveWrites`) and the user type (`accountTypeChangeWrites`). It has no answer for the permission toggles, the trade
and "Annual leave" on or off: those are written with `userProfileWriteFields` to `users/{uid}`, whichever company is open.

`firestore.rules` refuses that write to an admin of the open company alone. It allows it to an admin of both, and then the
toggles of the level here are written over the toggles of their level at home. Please check on web and the iPhone whether
that can happen there today; Android has only read the code.

Android does not open Edit user for such a member until this is answered (known issue #734).

**Owner decision first.** For a member at home in another company, is a change of toggles, trade or "Annual leave" made here:

1. kept for this company only (recommended, as the line manager is since 1.88.0), or
2. refused, with words saying their home company changes it?

**Please add to `lib/canonical`, with a rulebook version bump:** one function that takes the open company, the person's home
company and the field group, and answers `users`, this company's own record (with its path and fields), or refused with its
message. `firestore.rules` must allow the same.

**A small second one:** somebody whose users document stores no company is treated as at home wherever they are listed, by web
(`fetchOrganisationRoster`) and the iPhone (`fieldMissing`) each in its own code, while `isHomeOrganization` answers no.
Android asks `organizationLineManagerFields` (source `users`), the only export that says so. Please export one answer to
"whose document is this here" for the roster, the level and the line manager.

**Contract samples:** at home; away with an admin of this company only; away with an admin of both; no home company stored.

**A question about the level (found in review).** RULEBOOK §1 gives somebody with no company stored the level in the
company's `members` list. Web, the iPhone and Android all keep the flags on their own account instead. Please say which one
is meant, and make the one export above give it. `firestore.rules` (`userUpdateAllowed`) also refuses an admin's save on an
account with no `organizationId`: should an admin be able to save it?
