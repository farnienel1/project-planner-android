# Rows from branch materials-lows

What TalkBack says for a text field whose label is not its own. Known issue #1000 has the branch's Materials fixes ([tester-materials.md](tester-materials.md)).

## docs/ANDROID_KNOWN_ISSUES.md

| 1070 | Text fields that TalkBack may name without saying what is typed in them (branch `materials-lows`). [Likely, by reading; not heard on a phone] A label given as an editable field's description is read instead of the field's own text. **Fixed** with one shared `Modifier.spokenField` ("From, 08:00") on the weekend times of Organisation settings, Warnings, and on Edit user's name, mobile, rate and days per year. **Still so** on: the timesheet note (`OwnNoteParts.kt`), the overtime rate (`WorkingHoursPage.kt`), the variation tracker's number change (`VariationTrackerScreen.kt`), a variation's fields and material rows (`VariationEditorScreens.kt`, two places) and a subcontractor firm's fields (`SubcontractorFirmEditScreens.kt`) | Somebody who uses TalkBack may hear "From" and not the time | Use `spokenField` on those six too, then listen to one on a phone |
