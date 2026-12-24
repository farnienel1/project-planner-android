# Web prompt: P650 and P651, exporting signed-off timesheets

Paste this into a web session (`project-planner-web`). Android changes nothing on web or the iPhone itself.

## P650: a sheet that changed between preparing the export and stamping it

**What happens today.** Web and the iPhone build every signed copy first, then stamp the sheets one by one. The stamp
reads the sheet again but asks only `timesheetExportStampDecision`: already exported, late extras waiting and, on the
iPhone, a later version. If a line manager's decision, a signature or an entry changed in between, nobody notices: the
older signed copy is written over the sheet and the older figures are emailed.

Android asks every rule again of the sheet as it now stands and stamps the copy built from it, or leaves the sheet out
with the rulebook's reason.

**Please add to `lib/canonical`, with a rulebook version bump:**

1. Owner decision first: when a sheet changed meanwhile but may still be exported, is it exported as it now stands
   (Android today), or left out so the exporter can look at it first? Recommendation: exported as it now stands, because
   both signatures and every rule are checked again.
2. One function the transaction calls with the stored sheet, the person's live lines and the period, which answers either
   the reason to leave it out or the fields to write.
3. Contract samples: unchanged, a changed decision, a removed signature, an entry added, already exported, a later version.

Two differences to settle in the same change: web never looks for a later version when it stamps (the iPhone does), and
web and the iPhone have no words for a sheet that is no longer signed or no longer there.

## P651: when an export email is tried again, and what counts as sent

**What happens today.** The iPhone tries once more, with the same request id, after any answer that is not a refusal (4xx).
Web tries again only on 429, through its own route. Neither has a rulebook answer for "the service did not confirm".
Android does what the iPhone does, and says the email was not confirmed.

**Please add:** a function that takes the answer (status, confirmed or not, which try) and says: sent, try once more with
the same request id, or not sent with its message. Contract samples: 200 with a count, 200 without one, 409, 429, 500, no
answer, no connection.
