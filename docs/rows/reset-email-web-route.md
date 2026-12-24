# Rows from branch reset-email-web-route

A10 and #89 are in `close-jobs-materials.md`, A3 in `rows-home-account.md`.

## docs/ANDROID_KNOWN_ISSUES.md

| 783 | Edit user (parity A56) has no **"Send password reset"** for somebody else, one of the account actions #150 (3) lists as left off. [Certain] The website has a route for it, `POST /api/users/send-password-reset` with the sender's ID token and `{ organizationId, userId }`: it checks that the sender may edit the person, reads their stored email, sends the app's own email (Firebase's when that fails) and answers with a sentence to show. The iPhone shows the button for a person whose `passwordSet` is true and who is not a ghost, to those who may edit them, and does not use the route yet | An admin asks the person to press "Forgot password?" themselves, or sends it from the website | Nothing is missing on the website: it is a new button on Android's Edit user with its own tests, to build with the other account actions of #150 (3), who sees it from `editUserAccess` |
