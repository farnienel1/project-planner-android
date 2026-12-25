# Web prompt: P822, a password that starts or ends with a space

Paste this into a web session (`project-planner-web`). Everything below was read in the code on 25 Dec 2026 at rulebook
1.178.0; nobody has tried it.

**What goes wrong.** A person may choose a password that starts or ends with a space (one typed by mistake, or pasted with it).
The website keeps it and signs in with it as typed. Both phone apps cut spaces off the password before they sign in, so on a
phone that person is told their password is wrong, every time, while the same password works on the website.

| Where | The password |
|---|---|
| Web sign-in (`LoginBrandScreen.tsx`, `completeEmailSignIn`) | sent as typed |
| Web, a new password (`/setup-password`, `/reset-password`, Settings) | saved as typed |
| iPhone and Android, Change password | saved as typed |
| iPhone sign-in (`AuthenticationView.swift`, `trimmedPassword`) | spaces cut off |
| Android sign-in (`AuthRepository.signIn`) | spaces cut off, as the iPhone |

**Please add** the check to `passwordPolicyError` (`lib/canonical/passwordPolicy.ts`): a password that starts or ends with a space
(anything `trim()` removes) is refused with a sentence of its own, for example "Password cannot start or end with a space." The
length is checked first, as now. Web's sign-up, `/setup-password` and Settings already ask it, and so does Change password on both
phones. Only web's `/reset-password` (`CompletePasswordResetScreen.tsx`) checks the length by itself (`minPasswordLengthForEmail`):
please move it onto `passwordPolicyError`, with the account's email. Then no such password can be made any more.

**Please decide one thing**, and say it in the RULEBOOK (§14): what the phones do for somebody who already has such a
password. Recommended: nothing; "Forgot password?" gives them a new one, which the check above then holds to the rule. The other
way is that no app cuts spaces off at sign-in; then a password pasted with a space after it stops working on the phones, which is
why they cut it.

**Contract samples:** a good password; a space at the start; a space at the end; a space in the middle (allowed); a tab or a new
line at the end; too short and with a space (the length's sentence); only spaces.

The iPhone and Android read it after their next rulebook sync.
