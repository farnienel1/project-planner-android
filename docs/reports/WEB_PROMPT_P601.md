# Web prompt: P601, a signature on a timesheet that changed meanwhile

Paste this into a web session (`project-planner-web`). Android changes nothing on web or the iPhone itself.

**What happens today.** A person opens their own timesheet, and the sheet is changed on another device (a price work
entry, a line manager's decision) before they press sign. Web, the iPhone and Android all save the signature on the
newer sheet. Nothing newer is lost, but the person has signed something they have not seen.

Android signs the sheet as it stands, like web and the iPhone, until this rule is in the rulebook. It has no refusal and
no words of its own for it.

**Please add to `lib/canonical`, with a rulebook version bump:**

1. Owner decision first: does a signature stand on a sheet that changed since the person saw it? Recommendation: no.
   A line manager's signature already does not (`TIMESHEET_COUNTER_SIGN_CHANGED_MESSAGE`).
2. A refusal of the person's signature in `timesheetSavePlan`, beside the line manager's, judged on the sheet read just
   before the write against the sheet the person was shown, with its own message constant. Which differences count (the
   entries, the decisions, the bookings signed, not `updatedAt`) belongs in the rule.
3. Contract samples: unchanged, a changed entry, a changed decision, a sheet first stored meanwhile.
4. If wanted in the same version: constants for the words beside the button while something loads, and for a sheet that
   is not waiting for the person's signature.

Android then passes the sheet it showed and shows the plan's refusal, as it does the others.
