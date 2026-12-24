# Web prompt P600: the expired qualification's note leaves Android out

Paste into a web session. Wording only; nothing is counted or saved differently.

`warningCard` ends an expired qualification's card with:

> Dismissing hides this on web and iOS until a new expiry date is saved.

Android shows the same card too (its Dismiss button came on 24 December), and a dismissal there hides it on every app,
so the sentence is wrong for a person reading it on an Android phone.

1. In `lib/canonical/warningCards.ts`, change the note to words that name no app, for example:
   "Dismissing hides this for everyone until a new expiry date is saved."
2. Update the contract samples that hold the old words, and RULEBOOK §5 if it quotes them.
3. Bump the rulebook version (wording only).

Android needs no change: it shows the note as the rulebook gives it.
