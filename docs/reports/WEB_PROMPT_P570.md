# Web prompt: what a break-only change writes in Edit booking (P570)

Written 23 Dec 2026 from the Android chat, against the rulebook mirror 1.145.0. Android branch `booking-edit-slots-144`
(parity A32, known issue #490) shows Edit booking's slot chips from `editSlotChoices` and saves them with `editSlotSave`.
One case differs between the apps.

## For you

1. Open a **web** chat in `project-planner-web` and paste the block below.
2. Let it finish, get its independent review, and merge it when the checks are green.
3. In the Android chat, type `rulebook <VERSION> merged`. Android syncs it in its own "Sync rulebook <VERSION>" PR.

```text
Task: Android proposal P570 (RULEBOOK §4.3 editSlotSave, §1 "never re-save what you didn't change").

Someone opens Edit booking and moves only the "Unpaid break" switch; the slot and the times stay as they opened.
(a) A stored Evening or Overtime booking: web counts the break as a times change, so editSlotSave turns the booking into
    CUSTOM_HOURS. iOS and Android keep the word and write only isBreakRemoved.
(b) A stored FULL DAY with its own clock times (07:00-15:00): editSlotSave with timesChanged false removes the two times,
    so the day is then paid as the standard day. iOS and Android keep them and write only isBreakRemoved.

Proposal: editSlotSave takes breakChanged apart from timesChanged, and when only the break moved it answers the stored
timeSlot, workStartTime and workEndTime with the new isBreakRemoved. If the owner prefers web's behaviour, say so in
RULEBOOK §4.3 instead and Android follows it. Add contract ruleCalls for (a) and (b). Bump the version and the changelog.

Also for the iPhone: call editSlotChoices and editSlotSave in place of slotOffered and validateAndSave's own rules.
```
