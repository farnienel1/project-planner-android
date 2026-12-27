# Web prompt: P966, four more reasons why something failed

Paste this into a web session (`project-planner-web`). Read in the code on 27 Dec 2026 at rulebook 1.200.0. Android has no words of its own for them until then.

**What happens now.** `serverErrorReason` (`lib/canonical/serverErrorReason.ts`, §36) answers null for these codes, so the page says only that it did not work. The
person can put each of them right, but isn't told how; trying again as it is fails every time.

**What is asked.** Four reasons more in `serverErrorReason`, in any app's spelling as the others. The words are the owner's to choose; for example:

| Code | Where it comes | Example of a reason |
|---|---|---|
| `email-already-in-use` | Changing the sign-in email, signing up | "This email address already has an account." |
| `invalid-email` | Signing in, the reset link, changing the sign-in email | "This is not an email address." |
| `weak-password` | Changing or setting a password | "This password is too easy to guess. Choose a longer one." |
| `resource-exhausted`, `storage/quota-exceeded` | A save or an upload when the service takes no more | "The service is busy. Wait a few minutes, then try again." |

Two things to decide with it: whether the sign-in and reset pages may say that an address has an account (other people could find out who uses the app), and whether a
file or a page that is too large needs a reason here too (today `uploadRefusalMessage` and the full Health & Safety page say it before the code is asked).

| Factor | What changes |
|---|---|
| Web | The answers come through `plainErrorMessage` by themselves |
| iOS | Nothing until it asks `serverErrorReason` |
| Android | Nothing to build: every page takes the reason already (known issue 1674) |
| Shared rule | `serverErrorReason`, a version bump, samples in the contract |
