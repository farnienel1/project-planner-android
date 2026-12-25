# Row files: how a PR changes the checklist and known issues

**Why:** on 21 Dec 2026 almost every merge put every other open PR into conflict, only because each PR edited rows of
the same two big tables (`docs/ANDROID_PARITY_CHECKLIST.md`, `docs/ANDROID_KNOWN_ISSUES.md`). Each conflict forced a
full CI run of about an hour. A new file never conflicts, so a PR now adds its rows here instead.

## What a PR does

1. It does **not** edit `docs/ANDROID_PARITY_CHECKLIST.md` or `docs/ANDROID_KNOWN_ISSUES.md`.
2. It adds one new file, `docs/rows/<branch>.md` (the branch name, with any `/` turned into `-`).
3. In it, under a heading naming the target file, it puts the **complete** new or changed rows, each on one line,
   exactly as they should read in the table. No table header and no `|---|` line.

```markdown
# Rows from branch hs-remind-pending

## docs/ANDROID_PARITY_CHECKLIST.md

| A54 | Health & Safety (hub, library, …) | 🟡 … the whole row as it should now read … | 7 | P28, P360 |
| P999 (new, A54 remind, known issue #999) | … | Health & Safety |

## docs/ANDROID_KNOWN_ISSUES.md

| 999 | … | … | … |
```

- A row **replaces** the row with the same first cell (`A54`, `999`). If the first cell is new text, it replaces the
  one row with the same id (`P29 (new, part 1)` and `P29 (new, part 2)` share the id P29: copy the full first cell then).
- A row with a **new id** is added to the table holding that kind of row (A, P or plain numbers), after the row with
  the next lower number.
- Copy the current row from `main` before changing it, and keep its other text. The file holds the whole row, so a
  later PR's file for the same row must start from the row as it reads after this one is applied.
- A row has **as many cells as the table's header**: GitHub drops what is over. A `|` that is text is written `\|`, also inside
  `code`, where GitHub would otherwise end the cell.
- Lines that are not rows (titles, notes) are ignored.

Check the file before pushing:

```bash
python3 scripts/apply-doc-rows.py --check
```

It says which rows it would replace or add, and fails on a missing heading, a target file that does not exist, a row
given twice, an id that matches two rows or the wrong number of cells. CI runs the same check (`build.yml`, "Docs row files").

## What the coordinator does

Every so often (when CI is quiet), one **batch docs PR** applies them all:

```bash
python3 scripts/apply-doc-rows.py --apply
```

It replaces and inserts the rows, prints every replaced row's old and new text, and deletes the applied files. Read
each OLD / NEW pair: the script cannot tell whether another PR changed the same row in between. Where two files
changed one row, merge the wording by hand (newest wording wins, checked against the merged code). Then commit the
tables and the deleted files together.

`docs/HANDOVER.md` and `docs/coordinator/STATUS.md` stay coordinator-only, as before. Other docs (reports, web prompt
files, `docs/ANDROID_DECISIONS.md`) are edited directly: they rarely clash.
