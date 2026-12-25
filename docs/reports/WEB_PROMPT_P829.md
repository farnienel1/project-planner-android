# Web prompt: P829, changes made without a signal when the app signs somebody out, and a personal site audit without a signal

Paste this into a web session (`project-planner-web`). Read in the code on 25 Dec 2026 at rulebook 1.179.0; nobody has tried it on
a phone. Both points are about what a person on a building site loses, and both need the owner's answer before anything is built.

## (a) Signed out by the app: what happens to what was waiting to be sent

**What happens today, on both phones.** Bookings and leave made without a signal wait on the phone. When the app opens again and the
company is locked, or a second trial company is refused (`trialLoginBlockMessage`), the person is signed out and the sign-in page says
why. Everything that waited is deleted at that moment, and nobody is told: not how many, not that there were any.

| | Bookings, leave and other waiting changes | Site audit drafts |
|---|---|---|
| Sign Out, chosen by the person | asked first, with the number and "Sync now" (`signOutConfirmationText`), then deleted | asked first, then deleted |
| Signed out by the app, iPhone (`clearDeviceQueuesOnSignOut`) | **deleted without a word** | kept for that person |
| Signed out by the app, Android (`signOutBlocked`) | **deleted without a word** | kept for that person |

RULEBOOK §29 has the rule for the drafts only: "a forced sign-out keeps them, shown only to that person when they sign back in; a
copy older than 30 days, or the person's copy for an organisation they no longer belong to, is removed". It says nothing of the
other waiting changes.

**Question for the owner:** when the app signs somebody out itself, should their waiting changes

1. be kept on the phone for that person and that company, exactly as the drafts are, and be sent when they are back in it
   (suggested: a locked company is often opened again, and the work was done), or
2. be deleted as today, but with a sentence on the sign-in page under the reason, for example "3 changes you made without a signal
   were not sent.", or
3. stay as today?

**Needed for 1:** the sentence in §2 and §29 (whose they are, the 30 days, a company left), and that they are sent through the same
checks as any other waiting change, so one that is out of date is refused and listed under "Not synced". The next person who signs in
on that phone must never see, count or send them. **Needed for 1 and 2:** one text from the rulebook with the number in it, for
example `forcedSignOutText({ pendingCount, kept })`, null for 0, so that both phones say the same.

**Contract samples:** 0, 1 and 3 changes, kept and not kept.

## (b) May a personal site audit wait for a signal?

The rulebook gives two answers:

| Where | What it says or does |
|---|---|
| The note in `lib/canonical/offlinePolicy.ts` over `site_audit.submit` (allowed offline) | "submitting a site audit (**project or personal**) is kept on the device with its photos and sent when the connection returns" |
| Web's own page (`SiteAuditCreateFlow`, `personalSiteAuditOutboxRecord`) | a personal audit is kept in the browser as "Not sent", as a job's is |
| `offlineAvailability('personal_site_audits.save')`, which Android asks | not on the list, so online only |
| iPhone (`PersonalSiteAuditCreateView.submit`) | asks nothing and keeps nothing: the photos are uploaded at once, and without a signal the form shows an error |
| Android | says "Connect to the internet to change this" at the top of the form and holds Save |

So somebody in a basement can save a job's audit with thirty photos, and not a personal one.

**Question for the owner:** should a personal site audit wait on the phone like a job's (suggested, as web already does it), or is it
online only on the phones?

**Needed:** the answer in words in §2 and §26. If it may wait: say that both kinds are the one action `site_audit.submit`, so nobody
asks under another name. If not: `personal_site_audits.save` on the list as online only, and the note over `site_audit.submit` without
"or personal".

**Contract samples:** `offlineAvailability` for the id that is meant.

## After it is on web main

Android takes (a) in `OfflineSyncControl.clearOnSignOut` and the sign-in page, and (b) by sending a personal audit through the queue a
job's audit already uses (`SiteAuditSender`), or by leaving it as it is. The iPhone needs (a) in `clearDeviceQueuesOnSignOut` and, if
the answer to (b) is yes, `SiteAuditOfflineStore` for personal audits. Known issues 1223 and 1224.
