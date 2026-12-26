# Rows from branch signatures-98

## docs/ANDROID_KNOWN_ISSUES.md

| 1595 | ~~A person on a toolbox talk or RAMS under two ids (an old and a new login) signs one of their two rows, so the talk stays unfinished~~ **Fixed** (branch `sync-1.198.0`; check of every record, 26 Dec 2026). [Certain, the rule was run] The website and the iPhone sign every row of theirs. | Every row of theirs on that talk or RAMS is signed in one save (`ToolboxSigner`; ids compared by `normalizeDocumentIds`). The picture is small and is no longer repeated in the list of signatures (rulebook 1.198.0, `healthSafetySignatureWriteFields`, `healthSafetySignatureImageSpec`); one stored as a document of its own is read when it is shown or printed (`healthSafetySignaturePicture`) | Fixed |
