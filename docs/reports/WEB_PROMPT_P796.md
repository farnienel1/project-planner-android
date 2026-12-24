# Web prompt: P796, what one company may see and change of a person whose own company is another one

Paste this into a web session (`project-planner-web`). Android changes nothing on web or the iPhone itself. Everything below
was read in the code on 24 Dec 2026 at rulebook 1.174.0; nobody has tried it.

**What 1.174.0 settled.** A change made in company B must never change the person in company A. `homeCompanyEditRefusal`
refuses a toggle, the trade and the leave settings outside the person's own company. Name, line manager, user type and
Active are kept for each company. Seven things have no rule yet. **Android opens Edit user for such a person and leaves 1
to 4 out until this is answered**, and it does not offer Change Super Admin on your own page in a second company (7) (known
issue #877); web and the iPhone offer 1 to 4 today.

The example in each: Sam's own company is A. Company B lists Sam too, and an admin of B opens Sam there.

## 1. Pay

`homeCompanyEditRefusal` lets pay fields through on purpose: its comment says another company "already keeps its own" pay.
That is true only while `privatePay` is on for the open company. While it is off, `sharedDocumentPayWrite` returns the
write unchanged, so the pay fields (`payBasis`, `dayRate`, `hourlyRate`, `employmentType` and its two transition fields) go
onto `users/{uid}`, the one account, as well as onto this company's pay profile:

- web: `prepareSaveUser` in `lib/stores/userStore.ts` (`accountUpdateNeeded` is true for a pay field, then `batch.update`);
- iPhone: `updateUserDocumentWithPayProfile` in `Core/Rulebook+PayPrivacy.swift` and `commitProfileWithPayHistory` in
  `FirebaseBackend.swift`.

Sam is on 200 a day in A. An admin of A and B opens Sam in B, where `privatePay` is off, and sets 250. Sam's account now
says 250, which A reads as Sam's rate for as long as `privatePay` is off for A too. Please check that `firestore.rules`
allows the write to an admin of both companies, and refuses it to an admin of B alone.

**The security rules look at the other company's switch.** On `users/{uid}` they ask
`payStaysPrivate(rd.get('organizationId',''))` (`firestore.rules:846`): `privatePay` of the person's **own** company. The
apps ask the open company's. So with `privatePay` on in A and off in B, the app sends the pay to the account and the rules
refuse it, and everything else in that save with it.

Please say which:

1. while `privatePay` is off, pay is refused outside the person's own company like the other settings, with the same
   sentence (recommended: small, and nothing changes once `privatePay` is on); or
2. pay changed there goes only to this company's pay profile and never to the account. While `privatePay` is off nobody
   reads pay from there, so the change would not be seen.

For 1, `homeCompanyEditRefusal` could take `privatePay` and count the pay fields as the home company's while it is not
exactly `true`. If `privatePay` will be on for every company before launch, say so and this part needs no code.

## 2. Delete user

`userDeleteWrites` always deletes `users/{uid}` and `users/{uid}/private/taxIds`: Sam's whole account, A's too. `userDeleteRefusal`
is not told which company the account names, so it lets an admin of B go on. The security rules (`adminDeletesUser`) compare
the account's company with the admin's **own** company, so an admin of B alone is refused, but an admin who works in B and
whose own company is A deletes Sam everywhere.

Please say what "Delete user" means for such a person: refuse it with a sentence, or take them out of company B only
(their `members` entry, membership here, name, line manager, email claim, Operatives entry and bookings from today), with
their account left as it is. The second needs a plan of its own from `userDeleteWrites`.

## 3. VAT number and UTR

There is one document per person, `users/{uid}/private/taxIds`. `canViewSensitiveProfile` says any admin may see it, but
`firestore.rules` gives it only to the person and to admins of the company the account names. So an admin of B is refused
the read, and the save. Please have the rulebook answer who may see and change them for a person of another company.

## 4. Profile photo and mobile number

`profilePhotoWriteFields` writes `profilePhotoURL` on the one account, so a photo changed in B changes it in A.
`homeCompanyEditRefusal` does not count it. Please say whether it belongs to the person's own company like the toggles.

The mobile number is the same: `mobileNumber` is on the one account (RULEBOOK §11), and `homeCompanyEditRefusal` lets it
through. Web (`EditUserProfile.tsx`, `prepareSaveUser`) and the iPhone (`patchUserIdentity`) offer it. `firestore.rules` let
only the person themselves and their **own** company's admins and operative managers write there. So an admin of B alone who
types a new number for Sam is refused, with the rest of that save, and an admin of both companies changes it in A. Android
shows it to read only (since 24 Dec). Please say whether it is refused outside the person's own company with the same
sentence as the toggles, or stays one number that either company's admin may change; the second needs the security rules too.

## 5. What a save copies onto their Operatives entry here

After every save, `linkedRosterRowProfileFields` with actor `staff` copies the account onto this company's `operatives`
entry. For Sam in B that includes the account's `isActive`, which is A's, and with `privatePay` off the account's pay,
which is A's too. So saving Sam's name in B can turn Sam's entry there on or off. Android gives the function B's own
status (6) and no pay. Please have the rulebook say what is copied for a person of another company.

## 6. Active, as it is shown

Turning Sam off in B writes only Sam's membership (`userActiveWrites`: `accountActive`), but Edit user and the people lists
on web and the iPhone show the account's `isActive`, which is A's. So Sam still says Active in B after Deactivate, and
somebody turned off in A says Inactive in B. `organizationMemberActive` (1.12.0) has the right answer; Android's Edit user
asks it. Its input, `users/{uid}/orgMemberships/{orgId}`, may be read by admins since 1.152.0 (comments in `userStore.ts`
still say they cannot), but not by managers, and not as a list. Please say where the lists should take it from, for
example a map on the organisation beside `members`.

## 7. Change Super Admin

`superAdminTransferWrites` writes both people's one account, `users/{from}` and `users/{to}`, and never asks whose they are.

**The person passing it on.** `canChangeSuperAdmin` is true for a company's creator on their own page, also when their own
company is another one. Sam's own company is A, Sam made B and passes B on: the plan sets `role: 'admin'`,
`adminAccess: true` and `isSuperAdmin: false` on Sam's account. As we read `firestore.rules`, an admin may write that on
their own account, so a Sam who is A's Super Admin loses the mark there; a Sam who is no admin in A is refused, and the whole
change with it. Android's transfer goes by the accounts of the open company, so there it always ended in a refusal; the row
is now not shown.

**The person it is passed to.** `superAdminSuccessors` offers every admin on the roster, a visiting one too. Ann, the Super
Admin of B and at home there, passes it to Sam, an admin in B: `isSuperAdmin: true` goes onto Sam's account, and Sam reads as
Super Admin in A. As we read `firestore.rules` (`adminUpdateKeepsTopAccount`), that is refused unless Ann is A's Super Admin
too, so most of the time nothing is changed and the pass fails. Android offers a visiting admin as web does.

Please check both against the rules, and say whether the accounts of a person of another company are left as
they are (their membership here and the company's `creatorUserId` then say it alone), or whether such a person can neither
pass it on nor be chosen, with a sentence.

**Contract samples:** for 1, a day rate with `privatePay` off (refused); the same with it on (goes on); the employment type
only; the person's own company; an account that names no company. For 2 to 5, the same person asked for in their own company
and in the other one. For 7, the same for the person passing it on and for the one chosen.
