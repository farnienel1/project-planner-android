# Web prompt: P700 to P702, site audits

Paste this into a web session (`project-planner-web`). Android changes nothing on web or the iPhone itself.

Android now makes site audits on jobs with `canOpenSiteAudit`, `siteAuditWriteFields`, `siteAuditPhotoObjectPath` and the
other site audit functions. Three things have no function, so Android leaves them out.

## P700: the date printed on a site audit photo

**What happens today.** The iPhone (`SiteAuditMediaProcessor.addTimestampWatermark`) draws "24 Dec 2026 10:15:30" in the
phone's zone, in a small box at the bottom left. Web (`lib/siteAudit/prepareAuditPhoto.ts`) draws its own lines in a bar
across the bottom. The same photo reads differently depending on where it was added.

**Please add to `lib/canonical`, with a rulebook version bump:** `siteAuditPhotoStampLines(takenAtMs, timeZone, …)`, which
answers the lines to print, in the organisation's zone. Contract samples: a summer and a winter moment, a zone that is not
the UK's, no moment. Owner decision first: does the stamp show the time as well as the day, and seconds?

## P701: who may hide a site audit from operatives

**What happens today.** An audit starts as "Visible to operatives". Web shows everybody the tick box
(`SiteAuditCreateFlow.tsx`). The iPhone shows the switch only to some people, decided in Swift
(`canManageVisibility`, `SiteAuditRevampViews.swift`). Android stores the starting value and offers no switch.

**Please add:** `canSetSiteAuditVisibility(user)`. Owner decision first: everybody who may add an audit, or only managers
and admins? Contract samples: admin, manager, operative with the Site audit permission, operative without it.

## P702: who may edit or delete a site audit, and the checks before it is saved

**What happens today.**

- Who may edit is Swift only (`canEditSiteAudit` in `SiteAuditView.swift`: admins, people with the manager permission, and
  the author). Firestore lets any member update one and only an admin delete one.
- `personalSiteAuditValidationError` checks a personal audit. There is no function named for a job's audit. Android asks the
  personal one about one item at a time with a placeholder job name, and then `siteAuditFieldLimitError`, so the personal
  cap on photos never applies to a job's audit.

**Please add:** `canEditSiteAudit(audit, viewer)`, `canDeleteSiteAudit(audit, viewer)` and
`siteAuditValidationError(draft)` for a job's audit (a job, a day, at least one photo, a title on each, the field limits).
Contract samples: author, manager, admin, somebody else, an operative who is the author; and each refusal with its words.
