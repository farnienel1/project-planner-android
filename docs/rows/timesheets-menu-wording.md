# Rows from branch timesheets-menu-wording

## docs/ANDROID_KNOWN_ISSUES.md

| 410 | The Timesheets landing's people tile words differ from iOS (A65) | iOS says "Review, sign off and export company timesheets" / "Review, sign off and export your team's sheets" (`InvoicingView.swift` :500–501); Android says "Review company timesheets and change amounts" / "Review your team's sheets and change amounts", because Android cannot yet sign off (P232) or export (P235, A66) | The words are the iPhone's own, not the rulebook's. When sign-off and export are built on Android, the tile goes back to the iPhone's words in the same PR. |
