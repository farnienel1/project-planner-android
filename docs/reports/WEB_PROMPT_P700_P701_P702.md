# Web prompt: P700 to P702 and P131 (a), (b), site audits

First written 24 Dec 2026; checked again the same day against rulebook 1.176.0, the website's code and the iPhone's
(Android branch `rows-settings`, parity A53, known issues #693 to #695). **Two facts are corrected here:** only the iPhone can
change a saved audit (the website cannot), and no app can delete one. P700 is the same ask as P131 (a), and the photo size
is P131 (b), both from `WEB_PROMPT_P130_P142.md`; they are repeated here so this is the only paste needed.

## For you

Three decisions first. Put the answers in the marked places.

1. **The date on a photo (P700).** The iPhone prints "24 Dec 2026 10:15:30" in a small box, the website "24 Dec 2026, 10:15"
   in a bar along the bottom. Which one, everywhere? Recommended: the website's words, in the company's time.
2. **Hiding an audit from operatives (P701).** The website lets everybody who adds an audit do it; the iPhone only admins and
   managers. Which? Recommended: admins and managers.
3. **Changing a saved audit (P702).** On the iPhone an admin, a manager or its author can. The website has no way to. Should
   the website and Android get it, for the same people? And should anybody be able to delete one? No app can today.

Then open a **web** chat in `project-planner-web`, paste the block, merge it when green and reviewed, and type
`rulebook <VERSION> merged` in the Android chat.

```text
Task: Android proposals P700 (= P131 a), P131 (b), P701 and P702, site audits. Android makes audits with
siteAuditWriteFields, siteAuditPhotoObjectPath and the other site audit functions. These have no function, so it leaves
them out. Checked against 1.176.0: none exists yet.

P700. The date printed on a site audit photo. iOS SiteAuditMediaProcessor.addTimestampWatermark: "dd MMM yyyy HH:mm:ss" in
the PHONE's zone, in a box at the bottom left. Web lib/siteAudit/prepareAuditPhoto.ts: "d MMM yyyy, HH:mm" in the
BROWSER's zone, in a bar across the bottom. THE OWNER'S ANSWER: <WORDS AND PLACE>. Export
siteAuditPhotoStampText(takenAtMs, timeZone) in the organisation's zone, and where it goes as data. claimEvidencePhotoStampText
is already "21 Dec 2026, 14:05" in the company's zone, but claimEvidence.ts says site audit photos are not changed by it: say
so if it may now be used for both. Samples: a summer and a winter moment, a zone that is not the UK's, no moment.

P131 (b). How large a site audit photo goes up. Both apps send the same today: 1280 px on the longer side, JPEG quality
0.72 (iOS SiteAuditMediaProcessor.uploadMaxPixelDimension and FirebaseBackend.uploadSiteAuditImage; web
prepareAuditPhoto.ts). Only move it: SITE_AUDIT_PHOTO_SPEC as data, next to CLAIM_EVIDENCE_PHOTO_SPEC. Android sends the
picture as it was taken, so an audit is slow to send on a weak signal. No owner question.

P701. Who may hide a site audit from operatives. Web shows everybody the tick box (SiteAuditCreateFlow.tsx). iOS
UserStore.canManageSiteAuditOperativeVisibility: a super admin, an admin or a manager, not in operative mode. THE OWNER'S
ANSWER: <EVERYBODY / ADMINS AND MANAGERS>. Export canSetSiteAuditVisibility(user). Samples: admin, manager, manager in
operative mode, operative with the Site audit permission.

P702. Changing a saved site audit. iOS canEditSiteAudit (SiteAuditView.swift): admin access, the manager permission, or the
person who made it. Web can neither change nor delete one. No app deletes one (iOS deletes only drafts and items).
Firestore lets any member update one and only an admin delete one. THE OWNER'S ANSWER: <WHO MAY CHANGE; WHETHER ANYBODY MAY
DELETE>. Export canEditSiteAudit(audit, viewer), canDeleteSiteAudit(audit, viewer) if the answer needs it
(siteAuditWriteFields already writes a change against the stored copy), and siteAuditValidationError(draft) for a job's audit (a job, a day, at least one photo, a title on
each, the field limits): Android asks personalSiteAuditValidationError about one item at a time today. Samples: author, manager,
admin, somebody else, an operative who is the author; each refusal with its words.

Add contract ruleCalls for each. Bump the rulebook version and note it in the changelog.
```
