# Web prompt: P110 and P111 (e), the insurance share links and the map centre

Written 25 Dec 2026 from the Android chat, against rulebook 1.179.0. It takes the two open parts out of
`WEB_PROMPT_P100_P115.md` (PART A2), so that nobody has to paste that long page again. They are all that is left of two
Android screens: Insurance & accreditations (A47) and Company details (A71).

## For you

1. **Two answers first.** The "I recommend" text is in the block already. Change it there if you want something else.
   - **Share links (Q83).** What does a link in the list say? Website: "3 documents · until 18 Dec 2026 · opened 2 times", in the
     computer's time zone. iPhone: "Expires 18 Dec 2026, 14:05 · Opened 2 times", in the company's. I recommend
     "3 documents · Expires 18 Dec 2026, 14:05 · Opened 2 times", in the company's.
   - **Map centre (Q84, Q85).** Where does the map open when the address can't be found, and how much of the address is looked up?
     Website: where it was; the first line, town and postcode. iPhone: London or the country's capital; all five lines. I recommend
     where it was, the capital only when there was none or the country was changed, and all five lines.
2. Open a **web** chat in `project-planner-web` and paste the block below.
3. Merge it when its checks are green and its review is done.
4. In the Android chat, type `rulebook <VERSION> merged`.

```text
Task: one small, additive rulebook release for Android proposals P110 and P111 (e). No server route, security rule, Cloud
Function or Firebase setting changes. The iPhone and Android repos are read only from here; write the iOS hand-off with
npm run rulebook:handoff. Minor version bump, changelog in docs/RULEBOOK.md, own branch, independent review, build:canonical,
manifest, contract cases, tests in canonical.test.ts.

P110: INSURANCE SHARE LINKS, WHAT AN APP SENDS AND READS (RULEBOOK §31)
Packed already: orgComplianceShareSelection, ORG_COMPLIANCE_SHARE_MESSAGES, ORG_COMPLIANCE_SHARE_MAX_DOCUMENTS,
orgComplianceShareLinkState. Not packed: the contract of the three live routes and the words around the list, which web
(lib/compliance/complianceShareClient.ts, complianceShareStatus.ts, InsuranceAccreditationsPanel.tsx) and the iPhone
(Core/OrgComplianceShareClient.swift, Views/InsuranceAccreditationsView.swift linksBlock, linkDetail, shareAndZipBar) each write
in their own code. As they are today:
- POST /api/compliance/share-links { organizationId, documents: ["section:id"] } -> { id, url, expiresAtMs, documentCount }
- GET /api/compliance/share-links?organizationId= -> { links: [{ id, documents, createdAtMs, expiresAtMs, openCount,
  lastOpenedAtMs, state, creatorStopped }] }
- POST /api/compliance/share-links/revoke { organizationId, id } -> { ok: true }
- any other status -> { error } with the words to show; none -> "That did not work. Try again."
Please export:
(a) ORG_COMPLIANCE_SHARE_ROUTES (method and path of each) and orgComplianceShareOutcome(route, status, body) ->
    { kind, message, link | links }, as accountDeletionOutcome does for deleting an account. A 200 whose body has no usable link
    is a failure, never an empty success.
(b) orgComplianceShareLinkRowText(link, timeZone) -> { title, detail, warning }: "3 documents", "Expires 18 Dec 2026, 14:05 ·
    Opened 2 times" in the organisation's zone, and "Stopped — creator is no longer an admin" when creatorStopped.
(c) ORG_COMPLIANCE_SHARE_COPY: the tick line with its share half, "Create share link", the card after a link is made ("Share link
    (works for 7 days, read only)", "Copy link", "Share", "Link copied."), "Active share links", "Turn off".
Contract cases: a link opened once and one opened never; one expiring in summer and one in winter time; a stopped creator; an older
server without creatorStopped; 400, 403, 404, 429 and 503 with and without { error }; a 200 with an empty body.

P111 (e): THE COMPANY'S MAP CENTRE (defaultLatitude / defaultLongitude)
Today web (components/settings/panels/CompanyDetailsPanel.tsx, officeCoordinate) looks up line 1, town and postcode, skips it when
they did not change, and leaves the stored centre alone on failure. The iPhone (Views/CompanyDetailsEditView.swift,
resolveMapCenter) looks up all five lines on every save and falls back to London for GB, else the country's capital
(Core/CountryCapitalDirectory.swift). companyDetailsWriteFields writes the pair when both are numbers. Looking an address up stays
in each app; please export which text is looked up and what is stored:
(a) companyMapCentreQuery(previous, next) -> string | null: all five lines, joined with ", "; null when there is no office address or
    when neither the address nor the country changed and a centre is stored.
(b) companyMapCentre({ found, stored, previousCountryCode, countryCode }) -> { latitude, longitude } | null: the place found; else the
    stored centre when the country is the same; else the country's capital (London for GB); null leaves the document alone.
    The capitals become rulebook data, one entry for each country launchCountryOptions offers.
(c) companyMapCentreNote(countryCode): the iPhone's line under a company with no office address ("Map default: ...").
Contract cases: found; not found with a stored centre; not found with none; a changed country; no office address; a country without a
capital in the list; 0, 0 is never a centre (as siteMapPlacement).
Say in RULEBOOK where both are written down, call them from web, and name the iPhone lines that can call them.
```

## What Android does until then

No share links (known issues #33, #75). Company details never writes the map centre, so after a move the map still opens on the old
place; with none stored it opens on London (known issues #73 (1), #689 (3)).
