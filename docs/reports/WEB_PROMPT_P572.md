# Web prompt: one way to name a firm booking's people (P572)

Written 23 Dec 2026 from the Android chat, against the rulebook mirror 1.145.0. Android branch
`booking-rules-144` (parity A33, known issue #492) saves the people on a sub contractor booking exactly as
`subcontractorBookingPeopleWriteFields` gives them. Web's own form and the iPhone still differ in small ways.

## For you

1. Open a **web** chat in `project-planner-web` and paste the block below. It asks you one question (b).
2. Let it finish, get its independent review, and merge it when the checks are green.
3. In the Android chat, type `rulebook <VERSION> merged`. Android syncs it in its own "Sync rulebook <VERSION>" PR.

```text
Task: Android proposal P572 (RULEBOOK §37 "The people on a sub contractor booking", 1.144.0).

(a) lib/subcontractors/bookingPeople.ts pickedPeopleFields wraps the rulebook's function and changes its answer: a picked
    id names a contact only in the same letter case, and a firm that is not loaded saves an empty bookedOperativeNames.
    RULEBOOK §37 says letter case is ignored and a firm that is not loaded leaves the stored names alone. The code marks
    this "owner question". Proposal: call subcontractorBookingPeopleWriteFields as it is and delete the wrapper.
(b) Owner question: a booking names someone the firm no longer lists. When anyone else is ticked or unticked, the id
    stays in bookedContactIds but the name is dropped from bookedOperativeNames, so that person shows nowhere.
    Option 1: keep the stored name with the id. Option 2: take the id off as well. Put the answer in §37 and in the
    function, with a contract ruleCall for it. Bump the version and the changelog.

Also for the iPhone: SubcontractorBooking.bookedOperativeNames(subcontractor:) works the names out in Swift, in the order
of a Set, and writes them on every save. It should call subcontractorBookingPeopleWriteFields, only when the ticks
changed, and show names with resolveSubcontractorBookingPeople.
```
