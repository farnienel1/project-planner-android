# Rows from branch flaw-12

## docs/ANDROID_KNOWN_ISSUES.md

| 1950 | ~~**On a full phone a first sign-in, another person's sign-in or a switch of company could close the app, and again at each start; a damaged file of what the phone remembers closed it at every start**~~ (27 Dec 2026; found by reading, not seen happening). **Fixed** (branch `flaw-12`): the app opens without that file. What a full phone cannot keep (the company last opened and whose it was) is remembered while the app is open, a file that cannot be read remembers nothing, and a damaged one starts again empty (`SessionStore`; `SessionStoreTest`) | [Certain, from the code and its tests] Only the person's phone was concerned, never the company's data. Still so on a full phone: closed and opened again, the app opens the company it could last keep, or else that of the person's account, not the one they had just switched to | Try it on a real phone with its storage full, with #1727 |
