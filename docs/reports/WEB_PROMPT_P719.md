# Web and iPhone prompt: P719 (billing details that could not be read)

Paste into a web session, then an iPhone session. It can lose a person's VAT number or UTR.

`users/{uid}/private/taxIds` is written whole: every save sends both numbers. When the read of that document fails (offline with no copy on the device, or refused), these pages show both fields as blank and let them be edited:

- **web, Edit user**: `components/users/EditUserProfile.tsx`, the `.catch` of `loadTaxIds` sets `{ utrNumber: '', vatNumber: '', source: 'none' }`;
- **iPhone, My Profile**: `SettingsProfileDetailView.loadBillingDetails` (`profile?.vatNumber ?? ""`; `UserStore.loadSensitiveProfile` gives nil after an error);
- **iPhone, Edit user**: `ManageUsersView.loadTaxIds`, the same.

Somebody who then types a VAT number and saves sends a blank UTR with it, which erases the stored one. The save also removes the old copies on `users/{uid}`, so nothing is left.

Web's My Profile is right already (`SettingsScreen.tsx`): `taxIdsState` is `failed`, the page says "Billing details could not be loaded. Try again later." in place of the fields, and Save leaves the numbers alone. Android now does the same on both pages.

Please:

1. Do the same on the three pages above. "The document does not exist" is still an answer and opens the fields, but on the phones only when the server said it: a missing document read from the phone's own cache is not an answer.
2. Say it in RULEBOOK §12 beside `resolveSensitiveProfile`: numbers that could not be read are never shown as blank, and never saved.
