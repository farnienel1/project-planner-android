# P789: a company's letters when it has no logo

A proposal for the owner's web session. Known issue #741 (3) in project-planner-android.

Organisation settings shows a company's logo, or letters when there is none. All three apps show the saved abbreviation (Company details) first.
With none saved, they differ (the iPhone and the website each use their own code):

| Company name | iPhone | Website | Android |
|---|---|---|---|
| Sarah James Electrical | SJE | SJ | SJ |
| Planner | PLA | PL | PL |
| No name | PP | OR | OR (it is called "Organisation") |

Sources: iPhone `OrganizationDocumentAbbreviation.display` (`Organization.swift`); website `orgInitials` and `orgBadgeText` (`lib/settings/orgHubUtils.ts`);
Android the rulebook's `nameInitials` of the company's name, since branch `ready-schedule-company` (`OrgSettingsScreens.kt`).

**For the owner to choose:** two letters or three, and what a company with no name shows.

**Proposal:** one function in `lib/canonical` that takes the saved abbreviation and the name, and answers the letters. All three apps then use it.
