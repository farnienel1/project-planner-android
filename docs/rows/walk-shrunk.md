# Rows from branch walk-shrunk

## docs/ANDROID_KNOWN_ISSUES.md

| 1690 | ~~**A company renamed on another device kept its old name on what this phone printed or sent**, until the app was opened again~~ **Fixed** (branch `walk-shrunk`): the open session takes the new name over in place, as it does a person's own (`SessionAccessWatch`), so the weekly report, a site audit, the variations PDF, the WhatsApp message and the calendar carry it. ~~A company moved to another country kept its old time zone until then too~~ **Fixed**: the pages start again in the new one | [Certain, from the code and its tests] A page that was already open when the name changed may still have the old name on a file made from it | None |
