# Web prompt: P812, a deleted person never takes a row that is linked to somebody else

Paste into a web session. Found on 25 Dec 2026 in the review of Android's take-up of `personRosterRowBelongs` (P480, rulebook 1.178.0). Read
in the code of all three apps, not tried.

**What happens today.** Deleting a person also deletes their rows in the Operatives and Managers lists, and the bookings from today on that
are filed under those Operatives rows (`userDeleteWrites`). `personRosterRowBelongs` (`lib/canonical/userDelete.ts`) says which rows are theirs. It keeps
a row linked to them on somebody else's email. In two cases it does the opposite and takes a row that is linked to somebody else:

1. **The row has the person's email and another person's link.** The first test, `if (email && rowEmail === email) return true`, does not
   look at the link. Example: Sam and Kim share `office@example.test`. Kim's row holds that email and `linkedUserId` Kim. Sam is deleted, and
   Kim's row and her bookings from today on go too.
2. **The row has no email and two links.** The last test takes a row when **any** of `linkedUserId`, `userId` and `uid` is the person. Example:
   a row once linked to Sam (`userId` Sam) was linked to Kim (`linkedUserId` Kim), and the old field stayed. Sam is deleted, and Kim's row goes
   with him. `personRosterRowLink` reads that same row as Kim's.

The website, the iPhone (`PersonRosterRows.belongs`) and Android do the same. Android read rows by email only until 1.178.0, so the second case
is new there.

**The rulebook already says the opposite elsewhere.** `linkedRosterRowFor` (`lib/canonical/linkedRosterRow.ts`), which copies a profile onto the
person's own row, never picks "a row whose stored link or email claim names another account".

**What is needed**

- `personRosterRowBelongs(row, { ids, email, accountIds })`, where `accountIds` are the ids of the company's other accounts (the list of users
  each app already has when it deletes). When `personRosterRowLink(row)` is one of them, and not one of the person's own `ids`, the row stays,
  whatever its email and its other links say. Without case, as the other ids.
- Everything else stays as it is: a link to nobody the company has (an old login, a deleted person) does not protect a row, and a call without
  `accountIds` answers as today, so no app changes before it passes them.
- `userDeleteWrites` matches the rows again, by id, link or email (`rowMatches`). The apps pass only the rows that belong, so it needs no change;
  please check that.
- Contract cases: the person's email with another account's link; no email, with another account's `linkedUserId` and the person's `userId`; the
  same two with a link to an id that is no account; the person's own link on their email; `accountIds` in other capitals.
- RULEBOOK §11: one sentence, "a row linked to another account of the company stays with that account".

**Then:** the website's `deleteUser` (`lib/stores/userStore.ts`), the iPhone's `UserStore.deleteUser` and Android's `UserDeleter` pass
`accountIds`. A row kept this way is not left without an owner: it is the other person's. When the two accounts on one email are
the same person twice (an old login beside the new one), the row stays with the account that is left.

**For the owner to know:** nothing changes for a company where everybody has an email of their own.
