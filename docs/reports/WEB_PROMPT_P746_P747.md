# Web and iPhone prompt: P746 (the blank toolbox talk template) and P747 (the iPhone's words under Evidence)

## P746: one blank template for all three apps

**Question for the owner.** "Download blank template" on the toolbox talk Library gives a **PDF** on the iPhone (`ProjectHealthSafetyView.downloadBlankTalkTemplate`) and an **Excel file** on web. Android now gives the PDF, as the iPhone does. Which should all three give?

1. The PDF everywhere (recommended if the template is printed and filled in by hand).
2. The Excel file everywhere (recommended if it is filled in on a computer and uploaded again).

Once answered, paste into a web session:

```text
Task: P746. "Download blank template" gives the same file on web, iPhone and Android: <PDF or Excel>.
Put the template's words (title, reference, purpose line, three key control points, status) in lib/canonical as
TOOLBOX_TALK_BLANK_TEMPLATE, with a rulebook version bump, contract samples and the iOS hand-off. Web then uses it.
```

## P747: the iPhone's evidence words

Paste into a web session first, then an iPhone session:

```text
Task: P747. Add VARIATION_EVIDENCE_COPY to lib/canonical (rulebook version bump, contract samples, iOS hand-off):
the line under an empty Evidence card, the "n of 10 added" line, the limit line, "Only n more files fit", and the lines
after a save whose files did not all arrive. Build the limit from VARIATION_EVIDENCE_MAX_FILES and the kinds and the size
from UPLOAD_ALLOWED_TYPES.variation_evidence, so the words can never disagree with uploadAllowed.
iPhone: VariationEditorSheet.evidenceCard still says "photos, videos, or files" and "Each file must be 20 MB or smaller".
The rulebook has taken photos and PDFs up to 10 MB since 1.50.0, so a video or a 15 MB file is refused after it is picked.
Show the rulebook's words there.
```
