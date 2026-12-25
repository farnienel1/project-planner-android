# Web prompt: P776, changing somebody else's email on Edit user, and which records a name or mobile goes to

Paste into a web session. Android's Edit user changes a person's name, mobile number, pay and employment type through the rulebook (1.176.0). It leaves their email read only, because what else changes with it is decided in web's and the iPhone's own code, not in `lib/canonical`.

Where each app decides it today:

- **Web:** `lib/stores/userStore.ts` (`prepareSaveUser`: the same-email copies, the `userEmails` claim, the Operatives and Managers rows and the `operativeProfiles` copy).
- **iPhone:** `Core/UserStore.swift` (`updateUserIdentityProfile`, `updateGhostIdentity`).

Please move the decision into `lib/canonical`, so all three apps make the same writes:

1. **What a change writes.** From the person, the new name, email and mobile, the organisation's roster, its `userEmails` claims and its Operatives and Managers rows: every document that changes and its fields (their own record, other accounts with the same email, the old and the new email claim, their Operatives and Managers rows). `linkedRosterRowFor` already covers their own Operatives row.
2. **What refuses it, with the words:** no email, an address that is not one, an address somebody else in the organisation already has, and an email typed for a person with no app login (the iPhone says "A ghost has no email. Use “Give app access” to invite them.").
3. **Changing your own email there.** The iPhone sends the "confirm your new address" email first and keeps the old address until then (`selfEmailChangeAction` is packed). Should Edit user on your own page do the same on web and Android?
4. **`timesheetsEnabled` when the employment type changes.** The iPhone also writes it (on for self-employed, off for PAYE, by the type in force that day). Web's employment change leaves it alone. Which is right? If the iPhone's, please give the fields from one function (`applyEmploymentTypeChange` could answer them).

Needed: the functions, contract samples for each case above, and the rulebook version.

Until then Android shows the email as it is. A new name goes on the person's record, this company's own entry for them and their Operatives row only; a new mobile on the person's record and their Operatives row only, as the website does.

**The mobile on a Managers row.** RULEBOOK §11 already names `managers/{id}.mobileNumber` as a place a mobile is kept. Neither the website (`syncLinkedOperative` reads `operatives` only) nor Android writes it there; the iPhone does, in its own code, on the row with the same email (`updateUserIdentityProfile`, `updateManagerIdentityInPlace`). The rulebook already has it: `linkedRosterRowFor` takes the organisation's `managers` rows as well, and `linkedRosterRowProfileFields` with `kind: 'managers'` answers the fields; no app calls it with that kind. Please have the website copy a saved mobile there too and the iPhone go through these two functions, or say that the Managers row is not kept in step after all; Android then does the same. The iPhone also puts the mobile on other accounts with the same email, which §11 does not name: please say whether that is right.
