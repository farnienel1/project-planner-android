# Web prompt: P530 (Company details' logo, what 1.141.0 left in the apps)

Paste into a `project-planner-web` session. Android row A71, known issue #443.

Rulebook 1.141.0 (P111 b) moved the company logo's Storage path (`companyLogoStoragePath`) and its write
(`companyLogoWriteFields`) into `lib/canonical/companyLogo.ts`. Android now uses both, with `uploadAllowed('company_logo')`
and `uploadAllowedHint('company_logo')`. Four things about the logo are still decided in Swift on iOS and have no
rulebook export, so Android does not copy them:

1. **The logo's messages.** iOS `CompanyDetailsEditView` / `FirebaseBackend.uploadOrganizationLogo` say "Company logo is
   too large. It must be 5 MB or smaller.", "Failed to process logo image" and "Could not read that PDF.". Proposal:
   `COMPANY_LOGO_TOO_LARGE_MESSAGE`, `COMPANY_LOGO_PROCESS_FAILED_MESSAGE` and `COMPANY_LOGO_UNREADABLE_MESSAGE`, as
   `PROFILE_PHOTO_TOO_LARGE_MESSAGE` / `PROFILE_PHOTO_PROCESS_FAILED_MESSAGE` (§12).
2. **Is the stored logo a PDF?** iOS `CompanyLogoPreviewKind.isPDF` (the URL path ends `.pdf`, query ignored) shows
   "PDF logo"; a failed load shows "Couldn't load". Proposal: `companyLogoPreviewKind(url)` → `'image' | 'pdf' | 'none'`
   (after `safeExternalUrl`) and the two labels as constants.
3. **The redraw's numbers.** RULEBOOK §24 states the redraw (EXIF / GPS dropped, at most 2560 px on the long edge,
   about 2.5 MB, a JPEG stays JPEG and anything else becomes PNG), and Android now does it. It does not state the JPEG
   quality or the steps that bring a photo to about 2.5 MB; Android uses the profile photo's (iOS's Swift numbers,
   P263). iOS redraws a logo to 900 px wide at JPEG 0.75, which differs from §24. Proposal: those numbers as an export,
   e.g. `uploadRedrawPlan('company_logo', sourceContentType)` → `{ maxEdgePx, contentType, quality, targetBytes }`, so
   web, iOS and Android agree.
4. **The card's footer.** iOS: "Image or PDF, up to 5 MB. Shown on Home and Site Audit report header."; Android:
   `uploadAllowedHint('company_logo')` ("Photo (JPEG, PNG, HEIC or WebP) or PDF · up to 5 MB") then the second sentence.
   Proposal: `COMPANY_LOGO_FOOTER` (or `companyLogoFooter()` built on the hint).

A rulebook version bump with a changelog entry and cross-platform contract samples for each, then Android takes it with
`scripts/sync-rulebook-from-web.sh` in its own PR.

| Factor | Today |
|---|---|
| Web | path and write from the rulebook; its own messages and redraw (`lib/pdf/companyLogo.ts` for reading) |
| iOS | path and write built in Swift (same answer); messages, PDF preview and 900 px redraw in Swift |
| Android | path, write, upload check and hint from the rulebook; a photo redrawn as §24 states; known issue #443 |
| Shared rule | §24 "The company logo" (1.141.0, 1.142.0); proposal P530 adds the four items above |
