#!/usr/bin/env python3
"""The table of one part of the whole-app walk, from the progress files the phone wrote (WalkBook.kt).

usage: whole-app-walk-table.py WALK_DIR

Writes WALK_DIR/table.md, prints it (and adds it to the run's summary page), and fails when a step found something
wrong, when the part did not get to its end, or when it wrote nothing.
"""
import os
import pathlib
import sys

root = pathlib.Path(sys.argv[1])
parts = sorted(root.glob("*/progress.tsv"))
out, bad = [], 0
for path in parts:
    started, done = {}, {}
    for row in path.read_text(encoding="utf-8").splitlines():
        cells = row.split("\t")
        if cells[0] == "start":
            started[cells[1]] = cells[2:4]
        elif cells[0] == "done":
            done[cells[1]] = (cells + [""] * 6)[2:6]
    for step in started:
        if step not in done:
            done[step] = started[step] + ["The app stopped (or hung) during this step", "CRASH"]
    # "BLOCKED HERE": right as far as it can be seen, but a part was not: it is on the internet, which the walk may not reach,
    # or the virtual phone could not do it.
    blocked = sum(1 for d in done.values() if d[3] == "BLOCKED HERE")
    wrong = sum(1 for d in done.values() if d[3] not in ("OK", "BY HAND", "BLOCKED HERE"))
    ended = (path.parent / "finished").exists()
    bad += wrong + (0 if ended else 1)
    out += [f"### {path.parent.name}: {len(done)} steps, {wrong} with something wrong" + (f", {blocked} blocked here in part" if blocked else "") + ("" if ended else ", NOT finished"), "",
            "| Step | Person | Done | Seen | Result |", "|---|---|---|---|---|"]
    out += ["| " + " | ".join(c.replace("|", "/") for c in (step, d[0], d[1], d[2], d[3])) + " |" for step, d in done.items()] + [""]
if not parts:
    out, bad = ["The walk wrote nothing: the app never started, or nobody could sign in."], 1
text = "\n".join(out)
(root / "table.md").write_text(text + "\n", encoding="utf-8")
print(text)
if os.environ.get("GITHUB_STEP_SUMMARY"):
    with open(os.environ["GITHUB_STEP_SUMMARY"], "a", encoding="utf-8") as summary:
        summary.write(text + "\n")
sys.exit(1 if bad else 0)
