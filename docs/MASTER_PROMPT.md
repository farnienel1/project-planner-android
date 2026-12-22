# Master prompt: finish the Android app

This is the one standing brief for every Android chat. `CLAUDE.md` loads it, so a new chat starts here without the
owner pasting anything. Hard rules are in `AGENTS.md` and still win over anything below.

## The goal

Android matches the iPhone app screen by screen. Every business answer comes from the shared rulebook. The work is
finished when every row in `docs/ANDROID_PARITY_CHECKLIST.md` is ✅ and the owner has tried the app on a real phone.

## What to read, and what never to change

| Source | Use | Change it? |
|---|---|---|
| `project-planner-ios` (attached to the session) | What each screen looks like, says and does: the Swift views are the design spec | **Never.** Read only |
| `project-planner-web` (attached to the session) | `lib/canonical` and `docs/RULEBOOK.md`: the rules. Web screens only as a second reference | **Never.** Read only |
| `docs/RULEBOOK.md`, `core/rulebook/src/main/assets/canonical/*` | The mirror Android runs | Only through `scripts/sync-rulebook-from-web.sh` |
| `docs/ANDROID_PARITY_CHECKLIST.md`, `docs/ANDROID_KNOWN_ISSUES.md` | The to-do list (one row per iPhone screen) and what is left | Not directly: a PR puts its new or changed rows in a new file `docs/rows/<branch>.md` (`docs/rows/README.md`); the coordinator applies them in a batch docs PR |
| `docs/ANDROID_PROGRESS.md`, `docs/HANDOVER.md` | Where things stand | Yes (`docs/HANDOVER.md`: only the coordinator, when one runs the builders) |

If the web or iOS repo is not in the session, say so in one line and carry on with what the Android repo has.
Never guess what the iPhone does.

## Definition of done for a screen (a ✅ row)

A row is ✅ only when all of these are true:

1. **Same as the iPhone.** Read the Swift view line by line and compare: every label, order, colour, empty state,
   error, sheet, button and who can see it. Each difference is either fixed or written as a known issue.
2. **Rules from the rulebook.** Every number, status, permission, date and wording that iOS gets from the rulebook
   comes from `RulebookEngine` here. Name the function and its iOS wrapper in the PR. If the engine has no answer, the
   screen says "Couldn't load the rules — try again".
3. **Automated tests.**
   - A JVM test of the screen's model, using the rulebook's fixture answers (JVM tests cannot run the real engine).
   - An emulator test (`connectedDebugAndroidTest`) of every new rulebook wrapper against the real engine.
   - A screen test covering what the owner would tap.
   - The phone conditions check (`showUnderEachCondition`: largest text, dark mode, small phone).
   - A fixed bug gets a test that failed before the fix.
4. **Green CI on the PR's last commit.** A failing test is fixed at its root cause. Never skip, weaken or `@Ignore` a
   test, and re-run a job at most once.
5. **An independent review**: a separate reviewer reads the diff against the iOS code, and every High or Medium
   finding is fixed.

Anything less is 🟡, with what is missing written in the row.

## How to work: one loop, no waiting

1. Start of a chat: read `docs/HANDOVER.md` (top section) and the latest status in `docs/ANDROID_PROGRESS.md`. Check
   whether web has a newer rulebook than the mirror; if so, sync it first in its own PR.
2. Pick the next 🟡 row: first the rows that block a tester build, then the rows most people use.
3. Read the iOS screen and list the differences. Build the whole screen in one branch and one PR.
4. Test, open a draft PR (the template's every heading, the 4-factor table), get the review, fix, go green.
5. **Merge your own PR once it is green and reviewed** (owner, 20 Dec 2026: "merge everything that's ready and green").
   A rulebook sync PR merges the same way once green.
6. In the same PR, put the screen's checklist row and its known issues, complete, in a new file
   `docs/rows/<branch>.md` (format in `docs/rows/README.md`; check it with `python3 scripts/apply-doc-rows.py --check`).
   Do not edit the two tables themselves: every PR editing them put the others into conflict. Update the top of
   `docs/HANDOVER.md` too, unless a coordinator runs the builders (then only the coordinator edits it). Then the next
   row, unless `docs/HANDOVER.md` says to stop (AGENTS.md hard rule 6).

Run several screens at once only when they touch different files. Each one still gets its own branch, PR and review.

## When to ask the owner, and when not to

Ask only for:
- a decision only the owner can make (how something should behave when iOS and web disagree, or neither says);
- anything in Firebase, the Play Console, billing or production data (give numbered steps, he does it);
- a release or tester upload.

Do not ask for:
- what a screen should look like (read iOS);
- what a rule is (read the rulebook);
- permission to merge a green, reviewed PR.

When the rulebook lacks a rule Android needs, don't stop. Write it as the next proposal (P-number) in a
known-issue row (in your `docs/rows/<branch>.md` file) and in a paste-ready web prompt file `docs/reports/WEB_PROMPT_Pxxx_Pyyy.md`, mark the row 🟡 "waiting on Pxxx", tell
the owner in one line and move to the next row.

## Reporting to the owner

The owner is not a developer. Use plain English and short numbered steps, and tag claims [Certain], [Likely] or
[Guessing]. End every message with `⏳ Waiting on … · Next … · Your move …`. Report a percentage only from the
checklist count (✅ rows ÷ all rows), never an estimate.
