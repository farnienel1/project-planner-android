# Rows from branch after-476

## docs/ANDROID_KNOWN_ISSUES.md

| 1684 | ~~**Settings, Warnings, Excluded users can still say "Removed user" of a colleague from another company whose account has not been read**~~ (27 Dec 2026, review of #1683). **Fixed** (branch `after-476`): while somebody is still being read, or this phone never saved them and has no signal, a stored person who is not among those read says "Not loaded yet". The iPhone shows no such row until its people are read | Only when the read of that one account fails for another reason than a refusal: it then still says "Removed user" until the next try | No |
