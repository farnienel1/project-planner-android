# Rows from branch batch-31

## docs/ANDROID_KNOWN_ISSUES.md

| 1487 | ~~Delete user: a delete that was saved, with only its answer lost, was told as failed~~ **Fixed** (branch `batch-31`; A55, A56). Firestore sends a batch again when its answer was lost, and the security rules refuse the second one, as the account is gone. `UserDeleter` now looks at the server after a refusal: what stands there as the step leaves it was saved, and the delete goes on. An account the rules will not show is no proof by itself: the company's `members` must have lost the person too. Seen twice on GitHub's emulator on 25 Dec 2026 (`UserDeleterRulesEmulatorTest`) [Certain] | None left on Android. Whether another page's write tells a saved change as refused in the same way was not looked at, nor whether the iPhone or the website does it here | Try it on a phone with a weak signal |
