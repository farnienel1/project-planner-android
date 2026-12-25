# Web prompt: P819, the sentence about photos missing from a site audit's PDF

Paste this into a web session (`project-planner-web`). Read in the code on 25 Dec 2026 at rulebook 1.178.0. Only words change:
which photos are counted, and when the sentence is said, stay as they are.

## What happens today

`siteAuditPhotosNotLoadedText({ photos, notLoaded })` (`lib/canonical/siteAuditPhotos.ts`) puts "The photo" or "All 6 photos" in
the middle of a sentence, and always says "grey boxes":

| Photos in the audit | Not loaded | Said today |
|---|---|---|
| 1 | 1 | The PDF was made, but **The** photo could not be loaded and is shown as grey **boxes**. Check the connection and try again. |
| 6 | 6 | The PDF was made, but **All** 6 photos could not be loaded and are shown as grey boxes. Check the connection and try again. |
| 6 | 1 | The PDF was made, but 1 of 6 photos could not be loaded and is shown as grey **boxes**. Check the connection and try again. |
| 6 | 4 | The PDF was made, but 4 of 6 photos could not be loaded and are shown as grey boxes. Check the connection and try again. |

| App | Where |
|---|---|
| Website | `lib/siteAudit/siteAuditPdfNotice.ts`: the rulebook's sentence, and a second one of its own for photos that could not be read, with the same "The photo" / "All 6 photos" and "grey boxes" |
| iPhone | `Views/SiteAudit/SiteAuditPDFBuilder.swift`, `photosNotDrawnNotice`: the same sentence, written in Swift |
| Android | the rulebook's sentence as it is |

## What is needed

| Photos | Not loaded | To say |
|---|---|---|
| 1 | 1 | The PDF was made, but the photo could not be loaded and is shown as a grey box. Check the connection and try again. |
| 6 | 6 | The PDF was made, but all 6 photos could not be loaded and are shown as grey boxes. Check the connection and try again. |
| 6 | 1 | The PDF was made, but 1 of 6 photos could not be loaded and is shown as a grey box. Check the connection and try again. |
| 6 | 4 | as today |

- Still `null` when nothing is missing.
- The website's second sentence gets the same small letters and "a grey box" for one.

**Contract samples:** the six there are now (0 of 3, 0 of 0, 1 of 1, 6 of 6, 1 of 6, 4 of 6), three of them with the new words.
`lib/canonical/androidLastRules.test.ts` compares the sentence with the iPhone's words of today, and
`lib/firebase/storageFilePath.test.ts` looks for "All 6 photos": both change with it.

## After it is on web main

Android shows the new words after its sync, with no other change. The iPhone takes them when `photosNotDrawnNotice` becomes
`siteAuditPhotosNotLoadedText` (already asked for with 1.178.0).
