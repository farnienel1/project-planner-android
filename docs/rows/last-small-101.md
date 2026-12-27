# Rows from branch last-small-101

## docs/ANDROID_KNOWN_ISSUES.md

| 1673 | **Android's three buttons on a full-screen window of its own** (27 Dec 2026; found by reading, not tried on a phone). [Likely] The app made those buttons dark on its pale pages in its own window only, so a form in a window of its own (a claim, an insurance document, a personal site audit, issuing a talk, the file viewer and more, 16 in all) could show white buttons on a pale page. **Fixed** (branch `last-small-101`): all of them are one `WholePageDialog`, which asks for the colour the app's own window has, in light and in dark mode | Nothing known | A look on a phone with three buttons |
