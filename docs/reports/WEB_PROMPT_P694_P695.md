# Web prompt: P694 and P695 (two account actions on Edit user)

Paste into a web session. Android found both while building Edit user's account actions on rulebook 1.164.0. Until they are answered Android shows neither button.

## P694: sending a sign-up email again

Web and the iPhone do different things for somebody who has not set a password yet:

- **Web** sends the email of the invitation that is still open: `pickOpenInvitation`, in web's own code, not in the packed script.
- **The iPhone** writes a new invitation and sends that one's email.

Please decide which is right, and put it in the rulebook for all three apps:

1. Which invitation the email is for, given the organisation's invitations for that person: the open one, or a new one. If a new one, what happens to the old one and to the `userEmails` claim.
2. Who may do it, and when the button shows (a person with no password, not a ghost).
3. The words when there is no open invitation.

## P695: who may become Super Admin

The writes are packed (`superAdminTransferWrites`). Who may be chosen is not: web has `superAdminSuccessors` in `lib/staff/superAdminTransfer.ts`, and the iPhone works it out in Swift.

Please move it to `lib/canonical`: from the roster, the organisation and the signed-in person, the people who may be chosen in the order shown, who may open the page, and the words when nobody can be chosen.

For each: the function or words, the contract samples, and the rulebook version, so all three apps can take it together.
