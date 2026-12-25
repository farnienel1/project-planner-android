# Qualifications (A59): plan for rulebook 1.178.0, the starter library (P751, known issue #659)

Written before the release, from web 1.176.0 (21437a7), iPhone main and this branch's lines. Names and shapes are P751's; **check them against the
released `docs/RULEBOOK.md` §11 and the contract first**. `R/` = `core/rulebook/src/main/java/us/projectplanner/android/rulebook/`,
`D/` = `core/data/src/main/java/us/projectplanner/android/data/`, `Q/` = `app/src/main/java/us/projectplanner/android/ui/qualifications/`.

## 1. Functions

| Function | In → Out | iPhone / web today |
|---|---|---|
| `starterQualificationWrites` | `{ existingDocumentIds, nowMs }` → `[{ id, fields, timestampFields }]`, the missing rows only | `FirebaseBackend.swift:4294` `seedStarterQualificationLibraryIfEmpty`; web `lib/qualifications/starterLibrary.ts` `seedStarterQualificationLibrary` |
| `STARTER_QUALIFICATION_LIBRARY` | 272 rows, `code` is the document id | `Resources/starter-qualification-library.json`; web `starter/starterQualificationLibrary.ts` |
| `STARTER_QUALIFICATION_LIBRARY_VERSION` | number | iPhone stamps `starterQualificationLibraryVersion` on the organisation; web only when a company is made |

Android calls **only the first**. The rows are for its test. **Android writes no version on the organisation**: web and the iPhone only ever write it, and nothing in either app, the functions or the security rules reads it.

## 2. Who writes it, and when

- **Who:** whoever `canManageOrganisationQualifications` allows. The server agrees (`firestore.rules:1677`, managers and admins). Nobody else's phone tries.
- **When:** each time that person opens the organisation's list, or a person's qualifications page with the picker, once per opening, after the
  library has been read **from the server** and `offlineAvailability('qualifications.library')` allows. Never at launch, on reconnect or on a listener's word alone.
- **As what:** not as a person's own save. RULEBOOK §1 "Never re-save what you didn't change" names "seeding a starter library that is missing" (`starterCollectionShouldSeed`,
  `missingStarterQualificationCodes`: "creates only documents that do not exist") as an exception, beside `lastSeenAt` and the push token. So `syncWriteAllowed` is **not** asked and `userAction` is **not** passed:
  nobody did anything. The write goes the way those two go in Android, through an entry of the writer that can do this and nothing else.
- **Not from a cached list:** a phone holding half the library would write rows somebody has renamed back to the starter's own words.
- **If it fails:** nothing is said and the page is as today, as on web and the iPhone. The next opening tries again.

## 3. Android files

| File and line (this branch) | Change |
|---|---|
| `R/QualificationsRules.kt:264`, after `qualificationLibraryWrite` | `starterQualificationWrites(existingIds, nowMs): List<QualificationLibraryWrite>?` (the class at :246 fits: id, set, timestampFields). Any row it cannot read: null, so nothing is written |
| `D/QualificationsData.kt:93`, beside `entries` | `serverIds: Flow<Set<String>?>`: every document id **as listened** (the nameless ones too, which `loaded` at :67 leaves out); null while the rows are the phone's own or a source failed. Keep `live.documents`' ids in `Loaded` |
| `D/write/FirestoreWriter.kt:502`, after `deviceOwnedTransaction` (:496) | `starterLibraryTransaction(uid, organizationId, body)`: the twin of `deviceOwnedTransaction`, which itself cannot be used (it reaches `users/{uid}` and `DEVICE_OWNED_FIELDS` only). The same account check (`deviceOwnedAccount`, :559), then the private `runTransaction` (:567), so no trigger. Its scope, `StarterLibraryWrites` beside `DeviceOwnedWrites` (:934), has one function, `createMissing(write)`: only `organizations/{orgId}/qualifications/{id}`, and only when the transaction's own read, always the server's, finds no document; any other path ends it with nothing written |
| `D/QualificationsEditor.kt:303`, after `saveLibraryEntry` (:280) | `fillStarterLibrary(session, existingIds): Boolean`: the gate, the builder, then `starterLibraryTransaction` in groups of 100, with the Timestamp tokens `saveLibraryEntry` uses (share that small piece). No loop in the page |
| `Q/QualificationsScreens.kt:186` (`QualificationLibraryViewModel.open`) | Where `allowed == true`: wait for the first `serverIds`, then `fillStarterLibrary` once. While it fills an **empty** library the page stays on its loading state, not "No Qualifications Added Yet" |
| `Q/QualificationsEditorViewModel.kt:189` (`open`) | The same one call for a keeper; web does it from Edit user too (`EditUserProfile.tsx:452`) |

No new page, setting, index or Firebase rule.

## 4. What the person sees

A manager or admin of a company that never opened Qualifications on the website or an iPhone sees 272 entries in their sections, a moment after opening the page. Everybody else's
phone changes nothing; they see the list once it is there.

## 5. Tests

- `core/rulebook` androidTest, `QualificationsRulesTest`: empty → one write for each code of `STARTER_QUALIFICATION_LIBRARY`, ids equal; all but two there → those two; all there → none; the contract's samples.
- `core/data` JVM, beside `FirestoreWriterDeviceOwnedTest`: a stored entry is left as it is, a missing one is made, any other collection or company writes nothing, another account writes nothing, `syncWriteAllowed` is never asked, and the organisation's document is never written.
- `core/data` JVM, `QualificationsEditorTest`: no answer and offline write nothing; an id that turns up inside the transaction is left alone; a refused write gives false. `serverIds` is null from cache and has a nameless entry's id.
- `core/data` emulator, `QualificationsRulesEmulatorTest`: an admin and a manager fill it, an operative cannot; an entry renamed before stays renamed; a second run writes nothing.
- `app` JVM: the view model fills once for a keeper, never for anybody else, never from the phone's own copy; loading while an empty library fills.
- Look at the time to start the rules engine before and after the sync: the rows are about 80 KB of the packed script.

## 6. Open

The web session answered on 25 Dec that no version is stamped and that this is §1's exception, not a person's save; both were read again in RULEBOOK §1 and in the code of web and the iPhone.

1. **A starter entry a manager deletes comes back** the next time somebody opens Qualifications, on web and the iPhone (both add every missing code). [Certain, read in both.] Android does as they do; the owner is told (known issue #932).
2. If the release puts "who and when" in a function, call it instead of section 2.
