# Web prompt: P811, whose rate Edit user starts from for somebody of another company

Paste into a web session. **A question for the owner first, then a small rule.** Read in the code of all three apps on 25 Dec 2026 at
rulebook 1.179.0 (iPhone at 1.138.1); not tried. It is the Edit user part of the question that already stands in `docs/OWNER_DECISIONS.md` (24 Dec, "To
ask: somebody in two companies is paid by this company's rate only in the Weekly report; their timesheet, invoice, Payrun Snapshot and
Manage Users can still show the other company's rate"). New since then: 1.179.0 lets the pay of such a person be saved here, and that
first save also stores the other company's rate here (2 below).

## What happens today

Sam's own company is A. Sam also works for B, and private pay is on in B. B has no pay record for Sam yet. Sam's rate at A, £250, is on
Sam's account (it is there while private pay is off in A, or where the old values were never taken off).

**1. An admin of B opens Edit user and sees £250**, in the box where B's own rate is typed. The page starts from
`payEditorStartingValues(person, profile, { privatePay })` (`lib/canonical/payProfile.ts`): "With no readable pay profile the person's
document is used." It is not told whose account it is.

| App | Where | Shows |
|---|---|---|
| Website | `userStore.getUser(…, { payEditor: true })` → `payEditorRecord` (`lib/pay/payProfileOverlay.ts`: "A refused or missing read keeps `data`") → `PayBasisFields` in `EditUserProfile.tsx` | £250 |
| iPhone | `UserStore.payEditorRecord` (`Core/Rulebook+PayPrivacy.swift`: "a refused or missing read keeps the stored document") → `formatPayrollRateText` → `ManageUserDayRateEditRow` in `ManageUsersView.swift` | £250 |
| Android | `EditUserData.kt`: the page has no pay at all for such a person, until this is answered | nothing |

On the website and the iPhone, nothing of it is stored by opening the page, or by a save that leaves the rate alone.

**2. When the admin types B's own rate, £200, two rows go into B's rate history**, not one. `payRateChangeWrites` puts a row of the
"previous" rate first when the history is empty: £250, from the day Sam's account was made. Website: `previous: { rate: originalDayRate … }`
and `seedEffective: toSave.createdAt`; iPhone: `previousPay` and `seedEffective: user.createdAt`. From then on
B's Weekly report pays Sam's days before the change at £250, A's rate, because `payRateOnDay` reads the history first. Before the save those
days said "Rate not set". That undoes "only this company's rate in the Weekly report" (1.176.0). Before 1.179.0 the server refused this save
on the website, so probably no such row is stored yet.

**3. Nobody is told that B has no rate for Sam.** `payRateRequiredError` and the Manage Users pay-rate notice count A's £250 as B's.

**4. A record here with no rate in it does not help.** Changing only the employment type in B makes B's pay record without a rate, and
`overlayPayProfile` then keeps the account's £250.

## For the owner

1. **May B's admins see what Sam earns at A?** We suggest no: a rate of another company is never shown and never a starting value. The box is
   empty until B gives Sam a rate, as the Weekly report already does ("Rate not set").
2. **The same while private pay is off in B?** There the rate is only to read, with "Change this in Sam's own company." We suggest the same: no
   rate shown, only the sentence.

## If the answer is yes

- `payEditorStartingValues(person, profile, { privatePay, organizationId, homeOrganizationId })`. When `ownCompanyIsAnother` says the account is another
  company's, it starts from `organizationPayPerson`'s answer: every pay field of the account is left out, and this company's own pay
  record is laid over what is left. A call without the two ids answers as today, so no app changes before it passes them.
- Then the "previous" rate of the first save is none, so `payRateChangeWrites` writes one row, and `payRateRequiredError` asks for a rate. No
  change in either.
- Please say what the page does with the employment type, which `organizationPayPerson` leaves out too: what it shows while B has none
  stored, and whether a save of something else (their line manager) must then ask for a rate first.
- Please give the Manage Users pay-rate notice and the pay on the person's page the same answer, so the two pages agree.
- Contract cases, for a person whose account says £250: another company and no record here; another company and a record of £200;
  another company and a record with only an employment type; the same three with private pay off; their own company; an account that names no
  company; the company stored as a path and in other capitals; no ids given (as today). And one `payRateChangeWrites` with no previous
  rate and an empty history: one row.
- RULEBOOK §8, "Somebody in two companies": add Edit user to where `organizationPayPerson` counts.

## After it is on web main

The website and the iPhone pass the two ids. Android does too after its sync: one call in `editPay` and one for the person's page.

**Until then** Android leaves the pay of such a person off Edit user, with private pay on or off, so another company's rate is neither seen
there nor stored here. What the save needs is built and stays: `homeCompanyEditRefusal` with `privatePay` and `isSelf`, only this company's
records written, and the sentence beside a read only rate. To show the pay again, `EditUserData.kt` drops `takeUnless { people.visiting }` and `ProfilePay.Hidden`,
and `aVisitorsPageShowsNoPayWithPrivatePayOnOrOff` (`PeopleDataTest`) makes way for this test, taken out meanwhile, with two more: no
record here, and a record without a rate.

```kotlin
/** While private pay is on here, what this company pays Vi is its own record: hers to change here. */
@Test fun withPrivatePayAVisitorsPayIsThisCompanysToChange() = runTest(timeout = 120.seconds) {
    val theirs = "organizations/orgA/payProfiles/vi" to listOf(doc("vi", "userId" to "vi", "payBasis" to "hourly", "hourlyRate" to 25))
    val vi = visitorsPage("ada", config = privatePay, docs = mapOf(theirs))
    assertEquals(ProfilePay.Shown("self_employed", "hourly", "£25.00"), vi.summary.pay)
    assertEquals(true to null, vi.pay!!.let { it.canChange to it.elsewhereMessage })
    assertEquals(true, vi.linkedRow!!.privatePay)
}
```
