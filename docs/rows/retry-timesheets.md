# Rows from branch retry-timesheets

The iPhone's Retry on the timesheet pages. #791 (in `retry-reasks.md`) says what changed; this file holds what is left.

## docs/ANDROID_KNOWN_ISSUES.md

| 793 | With no signal, a timesheet that says "Loading bookings…" has no Retry (My Timesheets' own sheet and Review Timesheet; branch `retry-timesheets`) | [Certain] iOS shows any message that holds the signature in `PayInputsFailureBanner`, with Retry, "Loading bookings…" too (`InvoicingView.swift` `payInputsBlockMessage`). Android shows the banner only once a read has failed (`sheetFailure`), and a read that waits for the signal has not failed. | The words are grey, with nothing to tap. [Likely] nothing is stuck: the bookings arrive by themselves when the signal is back, and a Retry has no failed read to ask for again (`ReadRetries`). | Show the banner there too when the page has no signal: `sheetFailure` must be told so first |

## docs/ANDROID_PARITY_CHECKLIST.md

| P777 (new, A65 and A67, branch `retry-timesheets`) | **Three sentences for a timesheet that could not be read, as constants in `lib/canonical`:** pay history failed, a signed sheet's bookings could not be checked, the sheet itself could not be read. Web and iOS each keep their own, and the first differs; Android copies the iPhone's into `strings_pay.xml` until then (`docs/reports/WEB_PROMPT_P777.md`) | Timesheets |
