# The last 14 screens: what still stands between each and ✅

Written 25 Dec 2026 on `sync-1179` (`efbb2d80`); the versions brought up to date the same day, after the website chat's news of 08:50 to 08:59.
Read, not tried: the newest rows and the open known issues on `join-24b`, web
`lib/canonical/*.ts` and app code at 1.179.0, and the Swift.

**When is a row ✅?** `docs/MASTER_PROMPT.md`: each difference from the iPhone is fixed **or written as a known issue**, the rules come from
the rulebook, there are tests, CI is green and somebody else reviewed it. So this page holds a row only for something a person can do on the
iPhone (or on the iPhone and the website) and not here. A try on a real phone is the goal of the whole work, not of one row.

**True for all 14, not repeated below:** the emulator tests of batches 24 and 25 green on GitHub, and the review of the branch that
finishes the row.

**Marks:** `[A]` Android alone · `[1.179]` to `[1.183]` the rule is in, or comes with, that rulebook · `[web]` a new web rule, no
version yet · `[owner]` only the owner can answer or do it. What a coming version brings is what the website chat said; it can still change.

## At a glance

| When | Rows | ✅ then |
|---|---|---|
| Now, by the definition | **A14, A78** | 70 of 82 |
| With the four 1.179.0 branches | **A55, A59** | 72 |
| With 1.181.0 (steps: `README.md` beside this page) | **A42, A43, A52, A65, A67** | 77 |
| With 1.182.0, once the owner has published its Firestore rules | **A53** | 78 |
| With 1.183.0 | **A47, A54, A56, A71** | 82 |

**What can still hold up the end:** 1.183.0 is to bring P110, P111 (e), P709 and P710, P776 and P812. The prompts are written, but three of
them need the owner's answer first: questions 1 to 3 at the foot. And 1.182.0 can only be used after he has published the rules.
**After launch:** P809, P819, P820 and P821. None of them holds a row.

---

## Now, by the definition

### A14 Notifications
Nothing to build and nothing to decide. The number on the app's icon with a push that arrives while the app is closed is known issue #81:
web's push function (`functions/index.js` :187) sends the number to iPhones only.
1. `[A]` Turn the row ✅ and let P5 stand as a follow-up in #81. No Android code changes when P5 comes: Firebase puts the number on the notice
   itself [Likely].

Does not hold it: #220, #745 (the iPhone's gap).

### A78 Error reporting, sounds, welcome chord
1. `[A]` **Done on this branch:** one difference was written nowhere. The iPhone also reports errors it caught; Android reports crashes only.
   It is known issue #1120 (`docs/rows/last-14.md`).
2. `[owner]` He switches Crashlytics on in Firebase (`OWNER_MORNING.md` step 27, two minutes). It need not hold the row: nothing arrives before
   the first signed build in any case, and the step stays on his list. If you want ✅ to mean "a report can arrive", it waits for this alone.

## With the four 1.179.0 branches

### A55 Manage Users
1. `[1.179]` No Delete for a person whose own company is another one (`userDeleteRefusal`, `userDeleteRefusalText`): `people-1179`.

Does not hold it: #878 (Active in the lists: the website and the iPhone show the same) and #1020 (P812: the rule's own answer, the same in all three).

### A59 Qualifications
1. `[1.179]` The first entry of a visiting person takes neither pay nor status (`qualificationRowCreateDocument` with
   `homeOrganizationId`): `people-1179`, written there already.

Two differences are left where the website and the iPhone do not agree. Both are written down and Android does as the website, so by the
definition they don't hold the row, and today's list for the owner has them under "hold up no screen" (questions 12 and 13). You had decided
that A59 stays 🟡; this is the reason to look at that again.
- #864: a manager who can't change pay presses Save on somebody's first qualification while private pay is off, and is refused. After his yes:
  `[A]`, small, as the iPhone: ask `canChangePersonPay` first and leave the pay out. Best on top of `people-1179`, which changes the same lines.
- #658: a staff record under an old login or another email says "Profile not linked". After his yes it needs a rule: `[web]`, no number yet.

## With 1.181.0

### A42 Tasks
1. `[1.179]` Forget a remembered filter for a job or person that is gone (`pruneTaskFilters`, P154, #88): `tasks-1179`.
2. `[1.179]` "Qualification reminders" on the hub (`ownQualificationReminders`, P791): `tasks-1179`.
3. `[1.181]` A new task starts with its maker (P767, #782): part 3 of `README.md`.

Does not hold it: the order of the leave requests (#843, P790: the two others differ), the six words and small rules of the iPhone's own (#888,
P683), a task changed without a signal (#154, the rule).

### A43 Deadlines
1. `[1.179]` What is said when two people attach a file (P793, #601): built on `deadlines-1179`.
2. `[1.181]` People on this job first, with "Select all live users" (P631, P632, #600 (3)): part 7.

Does not hold it: a due date before the start (#600 (1)), the trades offered (#600 (2), P633: Android has the iPhone's), #606, #930.

### A52 Variations
1. `[1.181]` "Half day" and "Day + 2" (P592, #513): part 2.

Does not hold it: when a typed trade is saved (#512) and "at 8 hrs each" (#517), both as the iPhone; #756, #901, #1050.

### A65 Own timesheet
1. `[1.179]` One sheet for each pay run (`ownTimesheetPerPeriod`, P781, #819): built on `own-sheets-1179`.
2. `[1.181]` The line under a grey "Generate Timesheet" after a change (P765, #699): part 10b.

Does not hold it, each written down:
- #401, the days a line manager changed in the "Line manager adjustments" card (P759): the website and the iPhone list different days, so
  Android leaves the card out on such a sheet. Each changed day still has its old amount struck through on the page. The nearest thing here to
  a missing part: question 5 at the foot.
- #643, Add and Edit on an exported self-signed sheet (P661): the rule's answer, and all three apps ask the same function.
- #401, no total without a signal; #836, pay runs from before the company joined (as the iPhone); #574, #778, #779.

### A67 Review Timesheet
1. `[1.181]` The person's other line managers are told (P671, #152 (4)): part 10a.
2. `[1.181]` A typed amount in the ⚙ box (P778, P497, #408): part 1.

Does not hold it: P795, the total of an old exported sheet (as the iPhone); P498 (#409, as the website); P670 (#152 (8): the same rule put together
in each app); #858, #859 (P794), #990.

## With 1.182.0

The owner publishes the Firestore rules first; then the sync.

### A53 Site audits
1. `[1.181]` The date on the photo (P700, #693): part 4, built with 1.181.0.
2. `[1.182]` Hiding an audit from operatives (P701, #695): part 5.
3. `[1.182]` Changing a saved audit (P702, #694): part 6, the longest of all.

Does not hold it: #77, #78, #696, #900, P819 (after launch).

## With 1.183.0

### A56 Edit user
1. `[1.179]` For a person whose own company is another one (P796, #877): pay can be changed while private pay is on, mobile and photo stay to read
   only (on your own page they can be changed, in any company), Delete is refused with the rule's words, and who can be the next Super Admin
   goes by this company: `people-1179`.
2. `[1.181]` "1,250" as a rate (P778, #150 (7a)): part 1. Whose rate the page starts from, for a person whose own company is another one
   (P811, #877): part 11.
3. `[1.183]` **Another person's email (P776).** The iPhone and the website change it, Android shows it to read only. Which records and claims
   change with it is in web's and the iPhone's own code. Prompt ready: `WEB_PROMPT_P776.md`. Its point 3 (your own address there) needs no
   question: the iPhone's way, confirm the new address first, is packed already (`selfEmailChangeAction`).
4. `[A]` after 3: the box on Edit user, and the save.

Does not hold it: the starting day of a rate changed together with the employment type (#150 (7b), as the iPhone), who may change a photo (P779:
Android shows the camera to those the server lets), VAT and UTR of a visiting person (with the owner, after launch), P730 (most of it came
with P796), #911, #1020.

### A47 Insurance & accreditations
1. `[owner]` The words of a link in the list: question 1.
2. `[1.183]` (P110) What the website's service is sent and answers, and the words. **New prompt on this branch, only for this and A71:**
   `docs/reports/WEB_PROMPT_P110_P111E.md`. Until now it stood inside `WEB_PROMPT_P100_P115.md`, whose other parts are mostly done.
3. `[A]` after 2: "Create share link" with the ticks that are there, the card with Copy link and Share, "Active share links" with Turn off, online
   only (`ui/compliance/ComplianceController.kt`, DATA`/ComplianceData.kt`). The call to the website is made as for the password reset
   (`PasswordResetSender.kt`): signed in, and never through an address that redirects.

**Could Android build it without P110?** Yes [Likely], should 1.183.0 come without it. Which documents may go in a link, the limit, whether it is live and every refusal come from
the rulebook or the server already; what is left is the iPhone's words in its own code. The owner chose to wait for P110 (Q41), so only he can
change that. P110 is on the list for 1.183.0, so keep to it, and ask him again only if it is taken off.

### A54 Health & Safety
1. `[owner]` Does a new RAMS go out at once? Question 2.
2. `[1.183]` (P710) The write that sends a RAMS to be signed. Needed **whatever he answers**: the iPhone also has "Send for signatures" on a RAMS's page
   (`HSHealthSafetyDocuments.swift` :174), Android has no way at all, and `toolboxTalkIssueWrite` sends talks only. Prompt ready:
   `WEB_PROMPT_P709_P710.md`, with a place in it for his answer. More people later need no new rule: `toolboxTalkAddRecipientsWrite` takes
   whatever was sent.
3. `[A]` after 2: "Send for signatures" with the list of people that a talk has already. Signing a RAMS and following it up work on Android today.

Does not hold it: version and status of a new RAMS (P709, #706 (1); same prompt, so take it along), the layout of the signed PDF and the blank
template (P471, P746, #755: as the iPhone), the count in Tracking (P809, #964, after launch), #931 (1) and (2).

### A71 Company details
1. `[owner]` Where the map opens, and how much of the address is looked up: question 3.
2. `[1.183]` (P111 (e)) The text to look up, what is stored when it isn't found, and the capitals. Same new prompt as A47.
3. `[A]` after 2: look the address up at Save and send the place to `companyDetailsWriteFields`, which takes it already. **Android has no address
   search today**, so this is the longer half. Two ways: the phone's own `Geocoder` (free, as the iPhone uses Apple's), or the website's
   `/api/geocode` (the same answer as the website, but each look-up is one at Google on the website's account). I would take the phone's.
   Then the line "Map default: …" for a company with no office address.

Does not hold it: the logo's words (P530, #443), #73 (9), #845, #942.

---

## For the owner: five plain questions

The first three finish screens, the last two don't. The numbers in brackets are those of his list of today (`NOT_FINISHED_25DEC.md`).

| # | Question | Website today | iPhone today | I recommend |
|---|---|---|---|---|
| 1 (4) | What does an insurance share link say in the list? | "3 documents · until 18 Dec 2026 · opened 2 times", the computer's time | "Expires 18 Dec 2026, 14:05 · Opened 2 times", the company's time | "3 documents · Expires 18 Dec 2026, 14:05 · Opened 2 times", the company's time |
| 2 (3a) | When somebody adds a new RAMS, is everybody booked on the job asked to sign it at once? | No, it is only saved | Yes, at once | No: only when somebody presses "Send for signatures", so a wrong file doesn't go to everybody |
| 3 (5) | Where does the map open when the company's address can't be found, and how much of the address is looked up? | Where it was; first line, town and postcode | London, or the country's capital; all five lines | Where it was; the capital only when there was none or the country changed; all five lines |
| 4 (12) | While private pay is off, may a manager who can't change pay add somebody's first qualification? | [Likely] No: refused at Save | Yes; the pay is left out | Yes, with the pay left out |
| 5 (not on the list) | A line manager changed a day, and that day's booking changed again later. Is the day still in "Line manager adjustments"? | Yes, with "New amount £200.00" | No; the other days say "£255.00 → £200.00" | No, and the old and the new amount: the card then says what counts now |

## Checked, and what is not known
- Built under "Android alone": #1120 and the web prompt. No other step here is Android's alone: each waits for a rule or for a branch somebody
  has open now.
- `tasks-1179` and `people-1179` were not committed yet when this was read. That each finishes its lines above is what their open files show, not a review.
- The names of 1.181.0's functions are in `README.md` as the website chat gave them; they can still change until it is on web `main`.
