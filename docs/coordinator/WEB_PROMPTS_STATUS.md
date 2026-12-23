# Web prompts: what has been sent and what web has shipped (updated 22 Dec 2026)

**23 Dec: history.** Rulebooks 1.139.0 to 1.149.0 have shipped most of this. What is still coming is in `WEB_NEXT.md`; each
waiting row in `docs/ANDROID_KNOWN_ISSUES.md` names its proposal.

Checked against the rulebook mirror on Android `main` (1.133.0). Method: the proposal numbers that
`docs/RULEBOOK.md` cites, plus whether the export names each prompt asks for are in `canonical-manifest.json`.
A prompt can be done under other export names, so every "done" below is [Likely], not [Certain].

## Pasted by the owner on 21 Dec (web is working on them)

1. **The 20 Dec combined prompt** for **P330, P370, P380, P381, P410, P411** (the five 20 Dec files:
   `docs/reports/WEB_PROMPT_P330.md`, `_P370_P379.md`, `_P380.md`, `_P381.md`, `_P410_P411.md`). Rulebook 1.133.0
   cites none of these numbers yet. When web merges it, sync and switch on what it unlocks (Warnings High/Medium/Low
   counts A34, More sheet row details A10, "Another booking this day" A27, "Jobs couldn't be matched to you" A37,
   leave notices and Remove A63).
2. **The launch prompt** (`docs/reports/WEB_PROMPT_LAUNCH_21DEC.md`): asks web to finish the 20 Dec prompt first, then
   Release 1 (material Order emails: P400, P401, P440), Release 1b (website for the Play listing: P143–P145),
   Release 2 (P35, P111 b, P36, P301, P430), then timesheets and pay (P232–P236) and the rest in its order.
3. **The core flows addendum** (`docs/reports/WEB_ADDENDUM_21DEC_CORE.md`), after the owner set the 27 Dec scope to
   "core flows": timesheets **P232, P234, P233** come right after Release 1, before Release 1b and Release 2. Web is to
   say by **24 Dec** if it cannot do them, so Android can hide timesheet signing cleanly for launch.

When web reports a version, the owner types `rulebook <version> merged`: sync it with
`scripts/sync-rulebook-from-web.sh` in a "Sync rulebook x.y.z" PR.

## Given to the owner, to paste after the timesheet items

- **H&S, P470–P473** (`docs/reports/WEB_PROMPT_P470_P473.md`, on `main` since PR #317): issuing toolbox talks and
  the library (P470), the signed talk PDF (P471), Remind pending (P472), H&S uploads (P473). Sent to the owner on
  21 Dec, to paste once web has done the timesheet items. Not pasted yet as far as this chat knows.

## Written, not yet given to the owner

- **People search and qualifications, P350–P352** (`docs/reports/WEB_PROMPT_P350_P352.md`, 22 Dec): not
  launch-critical; after the H&S prompt.
- Items for the next web prompt, not yet in any file: **P450** (move the blocked / trial-blocked login messages and
  the login-block rule into `lib/canonical`), a multi-day slots export for Book yourself in (PR #303 review), and a
  rule for whether a day is bookable as leave (bank holidays, known issue #310 (g)).

## Older prompts

| File (date) | Status in 1.133.0 [Likely] |
|---|---|
| `WEB_PROMPT_P36_P59.md` (13 Dec) | Mostly done: P37–P59 are cited in the rulebook |
| `WEB_PROMPT_PRIORITY_17DEC.md` (17 Dec) | Mostly done (P1, P207, P222–P231, P255, P256, P264, P265 cited). Not seen: `homeQuickActions`, `wholesalerPayload`, `variationRenumberedNotices`, `hiddenOperativeUserIds` |
| `WEB_PROMPT_P226_P231.md` (17 Dec) | Done (P226–P231 cited) |
| `WEB_PROMPT_LEAVE_P272_P281.md` (17 Dec) | Done (P272, P274, P275, P280, P281 cited) |
| `WEB_PROMPT_P282_P285.md` (18 Dec) | Partly: P284 done in 1.132.0; `staffTradeSuggestions` / `inviteNeedsTrade` not seen (P283, P285 are in the launch prompt's lower-priority list) |
| `WEB_PROMPT_P62_P71.md` (13 Dec) | Partly: P68, P71 cited; the deadline, material reminder and warning-dismiss asks not seen |
| `WEB_PROMPT_P78_P83.md` (13 Dec) | Partly: P83 cited; catalogue CSV words, viewer download limit not seen |
| `WEB_PROMPT_P60_P74.md`, `_P76_P77.md`, `_P84_P94.md`, `_P100_P115.md`, `_P130_P142.md`, `_P143_P149.md`, `_P150_P166.md`, `_P169.md`, `_P172_P176.md` (13–14 Dec) | Not seen in the rulebook. Unknown whether they were ever pasted |

## The 13–14 Dec files

Done on 21 Dec: the launch prompt above is the triage of these files against 1.133.0 (only asks a launch screen still
needs). Do not ask the owner to paste the 13–14 Dec files as they are: they were written against rulebook ~1.120 and
parts are stale.
