# Web prompt: P796, the pay of a person whose own company is another one

Paste this into a web session (`project-planner-web`). Android changes nothing on web or the iPhone itself. Everything below
was read in the code on 24 Dec 2026 at rulebook 1.174.0; nobody has tried it.

**What 1.174.0 settled.** A change made in company B must never change the person in company A. `homeCompanyEditRefusal`
refuses a toggle, the trade and the leave settings outside the person's own company. It lets pay fields through on purpose:
its comment says another company "already keeps its own" pay.

**What is left.** That is true only while `privatePay` is on for the open company. While it is off, `sharedDocumentPayWrite`
returns the write unchanged, so the pay fields (`payBasis`, `dayRate`, `hourlyRate`, `employmentType` and its two transition
fields) go onto `users/{uid}`, the one account, as well as onto this company's pay profile:

- web: `prepareSaveUser` in `lib/stores/userStore.ts` (`accountUpdateNeeded` is true for a pay field, then `batch.update`);
- iPhone: `updateUserDocumentWithPayProfile` and `commitProfileWithPayHistory` in `FirebaseBackend.swift`;
- Android: `UserEditor.kt`, the same rule. Edit user does not open for such a member there yet (known issue #734).

**Example.** Sam's own company is A, on 200 a day. An admin of A and B opens Sam in B, where `privatePay` is off, and sets
250. Sam's account now says 250, which A reads as Sam's rate for as long as `privatePay` is off for A too. Please check
that `firestore.rules` allows the write to an admin of both companies, and refuses it to an admin of B alone.

**Please say which, in the rulebook:**

1. while `privatePay` is off, pay is refused outside the person's own company like the other settings, with the same
   sentence (recommended: small, and nothing changes once `privatePay` is on); or
2. pay changed there goes only to this company's pay profile and never to the account. While `privatePay` is off nobody
   reads pay from there, so the change would not be seen.

For 1, `homeCompanyEditRefusal` could take `privatePay` and count the pay fields as the home company's while it is not
exactly `true`. If `privatePay` will be on for every company before launch, say so and this needs no code.

**Contract samples:** a day rate with `privatePay` off (refused); the same with it on (goes on); the employment type only;
the person's own company; an account that names no company.
