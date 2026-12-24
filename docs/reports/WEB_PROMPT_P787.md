# P787: whose managers may change a booking on a job stored twice

A proposal for the owner's web session. Known issue #842 in project-planner-android.

Some older jobs are stored in both `projects` and `smallWorks` under one id. Who may change a booking on one has several answers today:

- **The rulebook and the security rules** (§16 "Booking kind"; `firestore.rules` `managerMayWriteBookingData`) go by the job the booking names
  (`jobCollection`). When it names none, the security rules take the managers of either.
- **The website disagrees with itself.** My Schedule takes the small work (`app/dashboard/my-schedule/page.tsx:249`: the last of the two in
  the list wins). Warnings (`app/dashboard/warnings/page.tsx:726`) and the offer to replace a booking (`lib/scheduling/bookingReplaceOffer.ts`,
  `jobFor`) take the first of the two, the project. None of them looks at `jobCollection`.
- **The iPhone** goes by the project's managers (`JobAccessContext.jobFieldsById`), except that on a job's own Schedule page Edit booking opens by the
  managers of that page's job (`ProjectDetailView.swift:1641`); the bin there (`:1998`) and the save (`BookingStore.swift:473`) go by the project's.
- **Android** goes by the job the booking names, and by the project when it names none (a queued delete is then left to the security rules); a job's own Schedule page goes by that page's job.
- `canWriteBooking` and `bookingRemoveAction` are given one job, so each app chooses which.

**Proposal:** one function in `lib/canonical` that takes the booking and the stored jobs with its id, and answers whose managers may change it,
the booking that names none included. All three apps then use it.
