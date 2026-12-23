# Rows from branch timesheets-menu-wording

## docs/ANDROID_KNOWN_ISSUES.md

| 410 | The Timesheets landing's people tile and two notes differ from iOS (A65, A66, A67) | iOS says "Review, sign off and export company timesheets" / "Review, sign off and export your team's sheets" (`InvoicingView.swift` :500–501); Android says "Review company timesheets and change amounts" / "Review your team's sheets and change amounts", because Android cannot yet sign off (P232) or export (P235, A66). For the same reason the Signed tab's note says "Counter-signed and ready to export on the iPhone app or the website." (iOS: "Counter-signed and ready. Email and export sends timesheet PDFs to your email for filing.", :6571) and Review Timesheet's note says "… when the timesheet is signed off." (iOS: "… when you sign off.", :7409) | The words are the iPhone's own, not the rulebook's. When sign-off and export are built on Android, the tile and both notes go back to the iPhone's words in the same PR. |
