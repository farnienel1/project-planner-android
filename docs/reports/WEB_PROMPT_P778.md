# Web prompt: P778, reading a typed amount ("1,250")

Paste into a web session. A pay rate typed as "1,250" is stored as 1.25 on the iPhone's and Android's Edit user and Add user, because a comma counts as a decimal point there. Nothing on the page shows 1.25 before Save. How a typed amount is read is decided in each app's own code, not in `lib/canonical`.

Where each app decides it today:

- **iPhone, Edit user and Add user:** `parseDayRate` in `Views/ManageUsersView.swift` and `Views/AddUserView.swift`: a comma becomes a full stop, so "1,250" is 1.25 and "1,250.00" is no amount at all.
- **iPhone, Operatives page:** `parseOrganisationAmount` in `Views/OperativesView.swift`: commas are dropped, so "1,250" is 1250.
- **Web:** `components/users/PayBasisFields.tsx`: a number box, so what a typed comma does is up to the browser; then `parseBoundedNumber` (`lib/security/boundedValue.ts`, up to `MONEY_SAVE_MAX`), which also reads a comma as a full stop.
- **Android:** as the iPhone's Edit user; "1,250.00" cannot be typed.

Please put one answer in `lib/canonical`, for every field where money is typed:

1. **What the text means.** From the typed text: the amount, "nothing typed", or "not an amount" with the words to show. The cases to settle: "1,250", "1,250.00", "12,50" (a comma as decimal point, as typed in some countries), "1.250,00", "£1,250", spaces, a second full stop, a minus sign, and an amount above `MONEY_SAVE_MAX`.
2. **If "1,250" cannot be told from "1.25" safely:** refuse it, with the words, rather than guess.

Needed: the function, contract samples for each case above, and the rulebook version.

Until then Android reads a typed rate as the iPhone's Edit user does.
