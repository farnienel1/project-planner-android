# Web prompt: P824, the same firm booked twice on the same day and hours

Paste into a web session. Found on 25 Dec 2026 in the review of Android's Schedule subcontractor. Read in the code, not tried.

**A question for the owner first:** when a firm is booked again on the same job, the same day and the same hours, should the second booking be
skipped, as it is for a person?

**What happens today.** For people, every new booking goes through `bookingSavePlan` (`lib/canonical/bookingSavePlan.ts`), which skips a request
that repeats a stored booking exactly (`isSameBookingRequest`, its `skipSame`), and the outcome says "Nothing new to save. These people are already booked at these times."
A firm's booking has no plan: `subcontractorBookingCreateDocument` builds one document per day and each is saved as it is. So Confirm twice, or two managers
booking the same firm, makes two bookings for one visit, and the firm shows twice on that day. The iPhone (`ScheduleSubcontractorView.save`) does the same.
On Android this is easiest to meet on a slow connection: Confirm, Back, the page opened again and the same days confirmed. Android saves one after
the other, and has no rule to tell it that the second repeats the first.

**What is needed, if the owner says yes**

- A rule beside `bookingSavePlan`, for example `subcontractorBookingSavePlan({ existing, requests })`: `existing` are the firm's stored bookings on those
  days as `parseSubcontractorBookingDocument` reads them, `requests` the days about to be booked. It answers `create` (the days to save) and
  `skipSame` (the days that repeat a stored booking).
- What "the same" means, to be written in the rule and not in an app: the same firm, the same job (with its collection), the same organisation day, and the same
  hours as `isSameBookingRequest` compares them for people. Please say in the rule what a cancelled booking is: the suggestion is that it is no repeat.
- **The people of the firm** need a decision: firm-wide attendance already stored and two named people now, or the other way round, or other names. The
  suggestion: different people are not a repeat, so it is saved as today.
- With every day skipped, `bookingSaveOutcome` with no results says "Nothing new to save. These people are already booked at these times."
  Please check that those words read well for a firm.
- Contract cases: an exact repeat; the same day with other hours; the same day on another job; the same id in `projects` and `smallWorks`; the same day with
  other people; a cancelled booking; a booking late in the evening in a summer month (the organisation's day, never UTC's); two days, one of them a repeat.
- RULEBOOK §5: one sentence, "a firm's booking that repeats a stored one exactly is skipped, as a person's is".

**Then:** the website's and the iPhone's Schedule subcontractor and Android's `SubcontractorBookingSaver` ask it before they save, with the bookings
stored at that moment.

**For the owner to know:** nothing that is already stored changes. If the answer is no, nothing needs doing: a firm can go on being booked twice on
one day, and the row in Android's known issues is closed as "as decided".
