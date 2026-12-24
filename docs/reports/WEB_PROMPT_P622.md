# Web prompt: P622 (people whose users document names another company)

Paste into a web session. Android found it while adding RULEBOOK §1's "Anchored people" to the Weekly report and the Payrun Snapshot, on rulebook 1.163.0. It matters only for somebody in two companies who opened the other one last.

`rosterMembersForOrganization` says who is on the roster and gives each person's level here. It says nothing about the rest of their users document, which holds the other company's pay, toggles and active flag. Each app fills that in itself:

- **Pay.** While private pay is on, the website lays this company's pay profile over the stored document (`overlayRosterPay`). With no profile here, or with private pay off, the other company's rate stays and is used in this company's Weekly report. The iPhone also reads the stored document as it is (`FirebaseBackend.swift`, `parseAppUserDocument`).
- **Active.** The website and the iPhone keep the other company's `isActive`, so somebody deactivated there reads as deactivated here.
- **Membership.** §1 says their level here is their membership's, else the `members` role. Neither app passes the membership.

§14 already has the answer for the signed-in person: `organizationSessionUser` leaves out `HOME_COMPANY_ONLY_USER_FIELDS` and gives this company's level, toggles and active flag. Android uses that function for these people too, without the membership (as web and iPhone). So Android never uses the other company's rate: with no pay profile here the person has no rate.

Please decide, and put it in the rulebook:

1. Is `organizationSessionUser` right for everyone on the roster, not only the signed-in person? If so, please say so in §1 and use it in `siteAuditStore.ts`, or have `rosterMembersForOrganization` return each person that way.
2. Must the apps read each such person's membership, and what happens when that read is refused?
3. A failed read of one of these people: Android stops the report with `WEEKLY_REPORT_GENERATE_FAILED_MESSAGE`. Should `reportReadsCheck` have an input for it, with its own words?

For each: the function or words, the contract samples, and the rulebook version, so Android can take it with its next sync.
