# Web prompt: P793, two people attach a file to the same deadline and the first file goes without a word

Paste into a web session. Found on 24 Dec 2026 in the review of Android's deadline form; read in the code, not tried.

A deadline has one file (`fileName`, `fileURL`). When somebody else changed it while the New / Edit form was open, `deadlineFormOverNewer`
(`lib/canonical/deadlineFormOverNewer.ts`, 1.169.0) lays what was typed over their copy and names in `both` what each side changed. The file is
not one of its values (`DeadlineFormValues`), so it is never named. If they attached a file and the person at the form picked one too, saving
again runs `deadlineFileAttached` on their copy and puts the picked file in place of theirs, with nothing said. The website and Android both do
this. The first file stays in Storage and as a "file attached" line in the history, but the deadline no longer opens it.

**What is needed:** the rulebook to know about the file. For example `deadlineFormOverNewer` takes the name of the file picked on the form
(`pickedFileName`, null when none) and, when `newer` has another file than `opened` and one is picked, adds "file" to `both`, so the message
reads "You both changed: file. Yours is shown, and saving again replaces theirs." Without the new input it answers as today. Tests: both
attached; only they did (theirs stays); only the person at the form did (no clash). The website and Android then pass the picked file's name; the
iPhone keeps nothing over a newer copy yet.
