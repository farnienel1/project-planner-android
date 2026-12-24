# Web prompt: P718 (how many notifications the inbox reads)

Paste into a web session. Small, and nothing is broken today: all three apps read the same rows.

RULEBOOK §1 "Bounded downloads" says "The notification inbox loads the newest 150 rows for the signed-in user (`createdAt` descending)". `lib/canonical` exports nothing for it, so each app holds the number and the field names itself:

- web: `INBOX_LISTENER_LIMIT` in `lib/stores/notificationStore.ts`;
- iPhone: `limit(to: 150)` in `NotificationService.startNotificationsListenerIfNeeded`;
- Android: `INBOX_NEWEST` in `AccountData.kt`.

If one of them changes, the unread count on the bell differs between a person's phone and the website.

Please add one export to `lib/canonical`, in the shape the other read plans have, for example:

`notificationInboxQueryPlan(uid)` → `{ queries: [{ kind: 'own', collection: 'notifications', field: 'userId', op: '==', values: [uid], orderBy: 'createdAt', direction: 'desc', limit: 150 }] }`

with a contract sample, the RULEBOOK line naming it, and the rulebook version, and use it in `notificationStore`. What to do while the index is missing (listen to the same rows unordered) can stay in each app.
