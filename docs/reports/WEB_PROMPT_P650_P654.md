# Web prompt: P650 to P654, exporting signed-off timesheets

Paste this into a web session (`project-planner-web`). Android changes nothing on web or the iPhone itself.

## P650: a sheet that changed between preparing the export and stamping it

**What happens today.** Web and the iPhone build every signed copy first, then stamp the sheets one by one. The stamp
reads the sheet again but asks only `timesheetExportStampDecision`: already exported, late extras waiting and, on the
iPhone, a later version. If a line manager's decision, a signature or an entry changed in between, nobody notices: the
older signed copy is written over the sheet and the older figures are emailed.

Android adds no rule of its own here. It hands the same rulebook functions the sheet as it is stored at that moment,
instead of writing the older signed copy over it: the copy they build from it is stamped, or the sheet is left out with
their reason.

**Please add to `lib/canonical`, with a rulebook version bump:**

1. Owner decision first: when a sheet changed meanwhile but may still be exported, is it exported as it now stands
   (Android today), or left out so the exporter can look at it first? Recommendation: exported as it now stands, because
   both signatures and every rule are checked again.
2. One function the transaction calls with the stored sheet, the person's live lines and the period, which answers either
   the reason to leave it out or the fields to write.
3. Contract samples: unchanged, a changed decision, a removed signature, an entry added, already exported, a later version.

Three things to settle in the same change:

- Web never looks for a later version when it stamps (the iPhone does).
- Web and the iPhone have no words for a sheet that is no longer signed or no longer there.
- **When the answer to a stamp is lost.** Firestore then runs the transaction again. On web and the iPhone the second run
  finds the export time the first one saved and answers "already exported", so the sheet is in Exported but its PDF was
  never emailed. Android knows its own stamp by its exact time (`documentInstantMs`) and still sends the PDF, once. When
  nobody can say whether a stamp was saved, Android says so instead of "not exported", and the next press finishes it. A
  shared answer to "is this my own stamp" would let all three do the same.

## P651: when an export email is tried again, and what counts as sent

**What happens today.** The iPhone tries once more, with the same request id, after any answer that is not a refusal (4xx).
Web tries again only on 429, through its own route. Neither has a rulebook answer for "the service did not confirm".
Android does what the iPhone does, and says the email was not confirmed.

**Please add:** a function that takes the answer (status, confirmed or not, which try) and says: sent, try once more with
the same request id, or not sent with its message. Contract samples: 200 with a count, 200 without one, 409, 429, 500, no
answer, no connection.

## P652: a person's name that the email refuses

**What happens today.** `timesheetExportFileName` puts the person's name into the file name as it is, and
`timesheetExportStoragePath` puts that into the backup copy's path. The `sendEmail` function refuses an attachment whose
name holds `/`, `\` or `"` ("Each attachment needs a plain file name", `functions/email/attachments.js`), and then the
whole email for that pay run, everyone's PDF included. By then the sheets are stamped, so they are in Exported and nobody
received them. All three apps have it. `timesheetGeneratedFileName` already cleans its name.

**Please change:** clean the name in `timesheetExportFileName` as `timesheetGeneratedFileName` does, and keep it within the
200 characters the function allows. Contract samples: a name with `/`, one with `"`, and a very long one.

## P653: tax ids that were asked for but could not be read

**What happens today.** All three apps print the PDF without the UTR and VAT number when they cannot be read (web
`loadTaxIds`, iPhone `InvoicePDFGenerationSupport.taxIdsForExport`), and say nothing. The person exporting cannot tell
"they have none" from "they could not be read".

**Owner decision first:** leave it as it is, or export the PDF without them and say whose are missing? Recommendation: say
whose are missing. If so, please add the sentence to `timesheetExportSummaryMessage`.

## P654: words that name a Retry button only web has

**What happens today.** `TIMESHEET_EXPORT_PAY_UNKNOWN_MESSAGE` and `timesheetExportPayRefusal` say "press Retry". Neither
phone has a Retry button on that page. The iPhone uses its own words ("pay details could not be loaded, so not exported.
Try again."), and Android has its own that follow them.

**Please change:** words that are true on all three ("… couldn't be loaded. Try again."), or an option for the page's own
action. The phones then use the rulebook's.
