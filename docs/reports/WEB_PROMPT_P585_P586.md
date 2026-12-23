# Web prompt: two wordings Android found with no rulebook function (23 Dec 2026)

Written 23 Dec 2026 from the Android chat (branch `trade-payrun-logo-146`, review of #372), against the mirror at
rulebook 1.148.0. Under the owner's rule (23 Dec: "no rulebook function means stop and report"), these are reported,
not built in Kotlin. [Certain: read in the code named below]

| Proposal | What the page decides today | Web code | iOS code |
|---|---|---|---|
| P585 | **The notice when Edit user saved the person but not their own roster row** (§11 `linkedRosterRowFor` / `linkedRosterRowProfileFields`, actor staff). Web words it "{name}'s profile was saved, but updating their Operatives record failed: {reason} Open their profile and check it." Android shows its own line for now (known issue #505) | `lib/users/profileSaveNotice.ts` `profileSaveStepFailedMessage`, called from `components/users/EditUserProfile.tsx` (`afterProfile('syncLinkedOperative', …)`) | ignored (`syncStaffTradeFromUserToRoster`) |
| P586 | **The "At a glance" lines on the payment runs settings page**: one per date range ("Run 1: work from the 1st – 15th, paid on the 20th", "pay date not set"), or for a set period "Weekly in arrears: Monday to Sunday of the previous week" and "Paid every Friday" / "Paid on the 5th and the 20th" / "dates not set". The current run line is already `activePaymentRunSummary` | web's settings page (check) | `OrganisationInvoicingSettingsView.swift` `glanceLines` (:436–455) |

Asked of web: a rulebook function for each (words and inputs), or a decision that it is not a shared rule. Android then
calls it, or keeps the difference as a known issue.
