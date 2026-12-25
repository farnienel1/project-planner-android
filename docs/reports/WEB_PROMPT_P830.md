# Web prompt: P830, a "Line manager update" about leave opens the timesheets on both phones

Paste this into a web session (`project-planner-web`). Read in the code on 25 Dec 2026 at rulebook 1.179.0 and iOS `ffb6a1c`. The
answers of `notificationDestination` below come from running web's TypeScript; nobody has tried the taps on a phone.

**What goes wrong.** A line manager approves somebody's leave. That person's other line managers get "Line manager update" in
their inbox. On the website a tap opens Annual leave. On the iPhone and on Android it opens User Timesheets, Signed.

`line_manager_peer_update` is one type for two things: a leave decision and a signed timesheet.

| The row | It carries | Website opens | iPhone opens | Android opens |
|---|---|---|---|---|
| A leave decision (every app writes it alike) | `relatedId` = the leave record, no `deepLinkUserId` | Annual leave | **User Timesheets, Signed, and the reader's own sheet** | **User Timesheets, Signed** |
| A timesheet signed on the website | `deepLinkUserId`, `deepLinkWeekStart` | that sheet | that sheet | that sheet |
| A timesheet signed on the iPhone | neither, and no `relatedId` | **Annual leave** | **User Timesheets, Signed, and the reader's own sheet** | User Timesheets, Signed |

Bold is wrong. The last row stops being written with P671 (1.181.0), once the iPhone has it too. Rows written before stay in the inbox.

## Which side the fault is on

1. **The notice is right.** A leave decision names the leave (`leaveDecisionPeerNotices`: `relatedId`). Do not add `deepLinkUserId` to
   it: the website would then open the timesheets as well.
2. **The shared function reads the wrong field.** `notificationDestination` (`lib/canonical/notificationPreferences.ts` :791) takes "no
   person and no day" to mean "about leave". The row says it plainly itself: `NOTIFICATION_RELATED_ID` has `holidayBookingOrNone` for this
   type, so a leave decision has a `relatedId` and a timesheet has none. The function does not look at it.
3. **Both phones pass the wrong person.** With no `deepLinkUserId` on the row they pass its `userId`, the person it was sent to
   (iPhone `Navigation/NotificationDeepLink.swift` :31; Android `AccountRules.kt` :352). The website does not
   (`lib/notifications/notificationHref.ts` :45), and nor does the rulebook's own reader (`parseNotificationDocument`, `destination`).

**Why Android has not simply stopped doing 3:** leave would open leave, but a timesheet signed on an iPhone would then open Annual
leave, as on the website. One fault for another. With 2 put right, both are right, in all three apps and for the rows already there.

## Please change (small)

In `notificationDestination`:

```ts
case 'line_manager_peer_update':
  // About leave: the row carries the leave record's id (NOTIFICATION_RELATED_ID). About a timesheet: none.
  if (relatedId) return { kind: 'annualLeave' }
  return { kind: 'timesheetTeamSigned', userId, dayKey }
```

In RULEBOOK §13:
- in "Reading inbox rows": **`deepLinkUserId` is the row's own, never its `userId`** (the person it was sent to);
- in "A line manager's signature on a timesheet": the last sentences ("it has no link and opens Annual leave on the website … with the
  owner") go; P671 answered them.

If P671's part of 1.181.0 is still open, this fits there, as it is the same paragraph. No Firestore rule and no stored row changes.

## Contract samples

Every one with the role `manager`. "Before" is the answer of 1.179.0.

| Type | `relatedId` | `deepLinkUserId` | `dayKey` | Before | After |
|---|---|---|---|---|---|
| `line_manager_peer_update` | `H-1` | none | none | `annualLeave` | `annualLeave` |
| the same | `H-1` | `mia` (what the phones send today) | none | `timesheetTeamSigned`, `mia` | **`annualLeave`** |
| the same | none | `sam` | none | `timesheetTeamSigned`, `sam` | the same |
| the same | none | `sam` | `2026-12-07` | `timesheetTeamSigned`, `sam`, that day | the same |
| the same | none | none | none | `annualLeave` | **`timesheetTeamSigned`**, nobody |
| `parseNotificationDocument` of a leave decision, role `manager` | `H-1` | none | none | `annualLeave` | `annualLeave` |
| `parseNotificationDocument` of a timesheet signed on the iPhone | none | none | none | `annualLeave` | **`timesheetTeamSigned`**, nobody |

Not known: whether very old rows about leave lack the `relatedId`. Such a row would open the signed timesheets.

## Afterwards, on the phones

With the sync alone, leave opens leave on both, with no code changed. Then each stops passing `userId`, in its own session:
- **Android:** `AccountRules.kt` :352, `?: row["userId"]` goes, with a test for each row of the first table.
- **iPhone (an iOS session):** `NotificationDeepLink.swift` :31, `?? notification.userId` goes. A timesheet that names nobody then shows the list,
  not the reader's own sheet.

No other type needs that `userId`. Of the 50 known types, five more look at the person: `timesheet_pending_manager_signoff`,
`timesheet_signed_by_manager`, `timesheet_bookings_changed`, `timesheet_revision_to_sign` and `overtime_request_submitted`. Every writer found
in the three apps and the Cloud Functions names the person on all five. Should a row name nobody, the first opens the list Awaiting, the next
three your own timesheets as now, and the last nothing instead of the reader's own overtime.
