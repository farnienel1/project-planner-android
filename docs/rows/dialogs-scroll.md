# Rows from branch dialogs-scroll

## docs/ANDROID_KNOWN_ISSUES.md

| 982 | ~~**The words of a plain question do not scroll**~~ **Fixed** (branch `dialogs-scroll`): every question and notice of the app is now drawn by one box of our own (`ui/components/AlertDialog.kt`), 123 of them in 70 files. Its title and words scroll together and its buttons stay in sight | It was: on a phone on its side at the largest text, the end of a long sentence was cut off | `DialogsScrollTest` fails for a page that uses Material's own box, and for a box with a scroll of its own inside. The ones that already scrolled their words now leave that to the box. Not built and not tried on a phone. [Likely] iOS alerts scroll theirs. |
