# Rows from branch reset-email-web-route

A10 and #89 are in `close-jobs-materials.md`, A3 in `rows-home-account.md`.

## docs/ANDROID_KNOWN_ISSUES.md

| 783 | Edit user's **"Send password reset"** (parity A56, #150 (3)) sends Firebase's own plain email, not the app's. [Certain] The button is there for a person who has a login and a password, for whoever `editUserAccess` lets edit them. The website has a route for the app's own email, `POST /api/users/send-password-reset` with the sender's ID token and `{ organizationId, userId }`: it checks that the sender may edit the person, reads their stored email, sends the app's own email (Firebase's when that fails) and answers with a sentence to show. The iPhone does not use the route yet either. Also: when the website cannot send at all, "Forgot password?" falls back to Firebase's email, as on the website; then Firebase's own answer could say that an address has no account, if its protection against that is switched off | The person gets a working reset email with Firebase's plain wording | Nothing is missing on the website: use the route from Edit user, as sign-in's "Forgot password?" now does |
