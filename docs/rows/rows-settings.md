# Rows from branch rows-settings

## docs/ANDROID_PARITY_CHECKLIST.md


## docs/ANDROID_KNOWN_ISSUES.md

| 519 | **A person with neither a name nor an email can't add a variation or change its status** (parity A52). [Certain] ~~a person with no name~~ **Fixed** (branch `hs-pdfs-rams`): a new variation and a status change store `personSignatureName`, the person's first name and surname, else their email, as web does and as the iPhone does in Swift. For somebody with neither, web stores "Someone" and the iPhone "Unknown", and no rule says which, so Android saves nothing and says "Your profile has no name, and your name is saved with the variation. Add your name first, then try again." An edit, a new order, a new number and files store only their id and still work | [Likely] nobody: everybody signs in with an email | Nothing to do: P596 (b) is answered by `personSignatureName` |
