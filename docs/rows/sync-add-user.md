# Rows from branch sync-add-user

## docs/ANDROID_KNOWN_ISSUES.md

| 2011 | **The key on a person's row in Manage users sends the password reset email at one touch, without a question** (31 Dec 2026; read in the code, as on the iPhone, where one went out while Add user was being opened). The key stands inside the row, whose own touch opens the person. Pages change in one step, so a page that is left cannot be touched any more, but the page that opens takes touches at once: the second tap of a double tap on whatever opened Manage users can land on a key (not tried on a phone). The envelope "Resend sign-up email" on the row and both rows on Edit user send at one touch too. | Somebody can get an email nobody meant to send. Their password stays as it is until they use the link | Waiting for the owner: one question before the email goes, the same in all three apps. Nothing is changed until then (`PeopleScreens.kt`, `ManageUsersResetController.kt`, `AccountActions.kt`) |
