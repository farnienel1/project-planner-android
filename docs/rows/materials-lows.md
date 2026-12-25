# Rows from branch materials-lows

What TalkBack says for a text field whose label is not its own. Known issue #1000 has the branch's Materials fixes ([tester-materials.md](tester-materials.md)).

## docs/ANDROID_KNOWN_ISSUES.md

| 1070 | ~~Text fields that TalkBack may name without saying what is typed in them~~ **Fixed** (branches `materials-lows`, `task-refusals`) with one shared `Modifier.spokenField`, which says the label and then what stands in the field ("From, 08:00"): the weekend times of Organisation settings, Warnings; Edit user's name, mobile, rate and days per year; the note to the manager on a timesheet; the rates on Working hours; the variation tracker's number change; a variation's fields and its − + numbers; a subcontractor firm's and an operative's fields | [Likely, by reading; not heard on a phone] A label given as an editable field's description is read instead of the field's own text, so somebody using TalkBack may have heard "From" and not the time | Listen to one on a phone with TalkBack on |
