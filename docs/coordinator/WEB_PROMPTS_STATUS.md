# Web prompts: what has been sent and what web has shipped (21 Dec 2026)

Checked on 21 Dec against the rulebook mirror on Android `main` (1.132.0). Method: the proposal numbers that
`docs/RULEBOOK.md` cites, plus whether the export names each prompt asks for are in `canonical-manifest.json`.
A prompt can be done under other export names, so every row below is [Likely], not [Certain].

## Pasted by the owner on 21 Dec (web is working on it)

One combined prompt for **P330, P370, P380, P381, P410, P411** (the five 20 Dec files:
`docs/reports/WEB_PROMPT_P330.md`, `_P370_P379.md`, `_P380.md`, `_P381.md`, `_P410_P411.md`).
When web merges it, the owner types `rulebook <version> merged`: sync it with `scripts/sync-rulebook-from-web.sh`
in a "Sync rulebook x.y.z" PR, then switch on what it unlocks (Warnings High/Medium/Low counts A34, More sheet row
details A10, "Another booking this day" A27, "Jobs couldn't be matched to you" A37, leave notices and Remove A63).

## Older prompts

| File (date) | Status in 1.132.0 [Likely] |
|---|---|
| `WEB_PROMPT_P36_P59.md` (13 Dec) | Mostly done: P37–P59 are cited in the rulebook |
| `WEB_PROMPT_PRIORITY_17DEC.md` (17 Dec) | Mostly done (P1, P207, P222–P231, P255, P256, P264, P265 cited). Not seen: `homeQuickActions`, `wholesalerPayload`, `variationRenumberedNotices`, `hiddenOperativeUserIds` |
| `WEB_PROMPT_P226_P231.md` (17 Dec) | Done (P226–P231 cited) |
| `WEB_PROMPT_LEAVE_P272_P281.md` (17 Dec) | Done (P272, P274, P275, P280, P281 cited) |
| `WEB_PROMPT_P282_P285.md` (18 Dec) | Partly: P284 done in 1.132.0; `staffTradeSuggestions` / `inviteNeedsTrade` not seen |
| `WEB_PROMPT_P62_P71.md` (13 Dec) | Partly: P68, P71 cited; the deadline, material reminder and warning-dismiss asks not seen |
| `WEB_PROMPT_P78_P83.md` (13 Dec) | Partly: P83 cited; catalogue CSV words, viewer download limit not seen |
| `WEB_PROMPT_P60_P74.md`, `_P76_P77.md`, `_P84_P94.md`, `_P100_P115.md`, `_P130_P142.md`, `_P143_P149.md`, `_P150_P166.md`, `_P169.md`, `_P172_P176.md` (13–14 Dec) | Not seen in the rulebook. Unknown whether they were ever pasted |

## Job for the coordinator chat

Do not ask the owner to paste the 13–14 Dec files as they are: they were written against rulebook ~1.120 and parts
are stale. Triage them against 1.132.0 (or the next sync): keep only asks that a launch screen still needs, check each
against the manifest and web's `docs/RULEBOOK.md` changelog (read only), and give the owner **one** fresh combined
prompt in chat, with numbered steps.
