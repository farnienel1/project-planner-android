# Web prompt: P622 (people whose users document names another company)

Paste into a web session. Android found it while adding RULEBOOK §1's "Anchored people" to the Weekly report and the Payrun Snapshot, on rulebook 1.163.0. It matters only for somebody in two companies who opened the other one last. All three apps now use such a person in the same way (owner, 24 Dec), so this is one question for all three.

`rosterMembersForOrganization` says who is on the roster and gives each person's level here. The rest of their users document stays as stored, and it holds the other company's values:

- **Pay.** While private pay is on, this company's pay profile is laid over the document (`overlayRosterPay`). With no profile here, or with private pay off, the other company's rate stays, and this company's Weekly report uses it.
- **Active.** The document's `isActive` is the other company's, so somebody deactivated there reads as deactivated here, and the reverse.
- **Membership.** §1 says their level here is their membership's, else the `members` role. No app passes the membership, so it is always the `members` role.
- **A refused read.** `firestore.rules` `anchoredInCallerCompany` looks only at the caller's home company. An admin, creator or Super Admin working in another of their companies is refused `users/{id}` for a member whose document names a company the admin is not in, and for a `members` key whose document is gone. The website's roster and Android's two pages then go on without that person and say nothing, so their timesheets and pay are missing from the report. §1 says a denied read never removes them, and `rosterMembersForOrganization` says to keep their last known row or a placeholder.

For the signed-in person §14 already leaves the other company's pay out: `organizationSessionUser`, `HOME_COMPANY_ONLY_USER_FIELDS`.

Please decide, and put it in the rulebook:

1. May this company's report use the other company's rate and active flag? If not, is `organizationSessionUser` right for everyone on the roster, or should `rosterMembersForOrganization` return each person as this company sees them?
2. Must the apps read each such person's membership, and what happens when that read is refused?
3. A refused read of one of these people: should the security rules allow it, or should the report name who is missing?
4. Any other failed read of one of them: Android stops the report with `WEEKLY_REPORT_GENERATE_FAILED_MESSAGE`. Should `reportReadsCheck` have an input for it, with its own words?
5. A users document with no `organizationId` at all: web (`missingOrganizationIdPatch`) and the iPhone (`fieldMissing`) treat it as this company's and keep its own flags; Android gives it the `members` level, as §1 reads word for word. Which is right?

For each: the function or words, the contract samples, and the rulebook version, so all three apps can take it together.
