#!/usr/bin/env python3
"""Apply the row files in docs/rows/ to the big docs tables.

Why: when every PR edited rows of docs/ANDROID_PARITY_CHECKLIST.md and docs/ANDROID_KNOWN_ISSUES.md, each merge put
the other open PRs into conflict and cost a full CI run (21 Dec 2026). A PR now adds its rows in a new file,
docs/rows/<branch>.md, and the coordinator applies every file in one batch docs PR. docs/rows/README.md has the format.

  python3 scripts/apply-doc-rows.py --check            # validate every docs/rows/*.md, write nothing
  python3 scripts/apply-doc-rows.py --apply            # apply them, print each replaced row old and new, delete the files
  python3 scripts/apply-doc-rows.py --check --root DIR # another checkout (used by the self-test)

A row's key is its first cell. A row replaces the target row with the same first cell; failing that, the one row
with the same id (the first cell's leading `A41`, `P400`, `220` ...). Two target rows with that id and neither the
same first cell is an error: copy the full first cell. A row with a new id is inserted after the row with the
highest lower number of the same kind (A, P, plain number) in the table that holds most rows of that kind.

A row must have as many cells as the header of the table it goes into: GitHub drops what is over and leaves the rest
empty, without a word. An escaped `\\|` is text. A bare `|` inside `code` ends the cell on GitHub all the same, so it is
refused too: write it as `\\|`, which GitHub shows as `|`.

Every replaced row is printed old and new: a person checks it, because the script cannot tell whether a later PR
changed the row after the row file was written. Exit code 1 on any problem; nothing is written then.
"""
import argparse
import glob
import os
import re
import sys

ID_RE = re.compile(r"^(?:~~)?([A-Z]{0,2})(\d+)\b")
HEADING_RE = re.compile(r"^##\s+(\S+\.md)\s*$")


def first_cell(line):
    """The first cell of a markdown table row, trimmed; None when the line is not a table row."""
    if not line.startswith("|"):
        return None
    parts = line.split("|")
    if len(parts) < 3:
        return None
    return parts[1].strip()


def cells(line, code_is_text=False):
    """The cells of a table row as GitHub splits it: at each `|` with no backslash before it, inside `code` too.
    With code_is_text, a `|` inside `code` is read as text instead."""
    line = line.strip()
    if code_is_text:
        line = re.sub(r"(?<!`)(`+)(?!`)(.+?)(?<!`)\1(?!`)", lambda m: m.group(0).replace("|", " "), line)
    parts = re.split(r"\|", re.sub(r"\\.", "  ", line))
    return parts[1:-1] if len(parts) > 1 and not parts[-1].strip() else parts[1:]


def cell_problem(row, table_row):
    """What is wrong with the number of cells of a row for the table that table_row (its header) belongs to, or None."""
    want, have = len(cells(table_row)), len(cells(row))
    if have == want:
        return None
    if len(cells(row, code_is_text=True)) == want:
        return "a '|' inside `code` ends the cell on GitHub, and the last cells are lost; write it as \\|"
    return f"the row has {have} cells and its table {want} (a '|' that is text is written as \\|)"


def row_id(cell):
    """('A', 41) for 'A41', ('P', 400) for 'P400 (new, ...)', ('', 220) for '220'; None for anything else."""
    m = ID_RE.match(cell or "")
    if not m:
        return None
    return (m.group(1), int(m.group(2)))


def is_separator(line):
    return bool(re.match(r"^\|[\s:|-]+\|\s*$", line))


def parse_rows_file(path):
    """{target path: [row line, ...]} and a list of problems."""
    targets, problems, current = {}, [], None
    with open(path, encoding="utf-8") as f:
        lines = f.read().split("\n")
    for n, line in enumerate(lines, 1):
        m = HEADING_RE.match(line)
        if m:
            current = m.group(1)
            targets.setdefault(current, [])
            continue
        if not line.startswith("|"):
            continue
        if current is None:
            problems.append(f"{path}:{n}: a row before any '## docs/<file>.md' heading")
            continue
        if is_separator(line):
            problems.append(f"{path}:{n}: a table header separator; give rows only, no header")
            continue
        cell = first_cell(line)
        if not cell or row_id(cell) is None:
            problems.append(f"{path}:{n}: the first cell {cell!r} has no id such as A41, P400 or 220")
            continue
        if not line.rstrip().endswith("|"):
            problems.append(f"{path}:{n}: the row does not end with '|' (one row must be one line)")
            continue
        targets[current].append((n, line.rstrip()))
    if not any(targets.values()):
        problems.append(f"{path}: no rows found")
    return targets, problems


def tables(lines):
    """[(start, end)] index ranges (end exclusive) of each run of consecutive table lines."""
    out, start = [], None
    for i, line in enumerate(lines + [""]):
        if line.startswith("|"):
            if start is None:
                start = i
        elif start is not None:
            out.append((start, i))
            start = None
    return out


def find_match(lines, cell, rid):
    exact = [i for i, l in enumerate(lines) if first_cell(l) == cell and not is_separator(l)]
    if len(exact) == 1:
        return exact[0], None
    if len(exact) > 1:
        return None, f"{len(exact)} rows have the first cell {cell!r}"
    same_id = [i for i, l in enumerate(lines) if not is_separator(l) and row_id(first_cell(l)) == rid]
    if len(same_id) == 1:
        return same_id[0], None
    if len(same_id) > 1:
        return None, (f"{len(same_id)} rows have the id {rid[0]}{rid[1]} (lines "
                      f"{', '.join(str(i + 1) for i in same_id)}); copy the full first cell of the one to replace")
    return None, None


def header_of(lines, i):
    """The header row of the table that line i belongs to, or that a row put in at i joins."""
    if i == len(lines) or not lines[i].startswith("|"):
        i -= 1
    while i > 0 and lines[i - 1].startswith("|"):
        i -= 1
    return lines[i]


def insert_at(lines, rid):
    """Index to insert a new row with id rid, or None when no table holds that kind of id."""
    best = None
    for start, end in tables(lines):
        kinds = [row_id(first_cell(lines[i])) for i in range(start, end)]
        count = sum(1 for k in kinds if k and k[0] == rid[0])
        if count and (best is None or count > best[0]):
            best = (count, start, end)
    if best is None:
        return None
    _, start, end = best
    lower = [(row_id(first_cell(lines[i]))[1], i) for i in range(start, end)
             if row_id(first_cell(lines[i])) and row_id(first_cell(lines[i]))[0] == rid[0]
             and row_id(first_cell(lines[i]))[1] < rid[1]]
    if lower:
        return max(lower)[1] + 1
    first = next(i for i in range(start, end) if row_id(first_cell(lines[i])) and row_id(first_cell(lines[i]))[0] == rid[0])
    return first


def main():
    ap = argparse.ArgumentParser(description=__doc__.split("\n")[0])
    mode = ap.add_mutually_exclusive_group(required=True)
    mode.add_argument("--check", action="store_true", help="validate only; write nothing")
    mode.add_argument("--apply", action="store_true", help="apply the rows and delete the applied files")
    ap.add_argument("--root", default=os.path.join(os.path.dirname(os.path.abspath(__file__)), ".."))
    args = ap.parse_args()
    root = os.path.abspath(args.root)

    files = sorted(p for p in glob.glob(os.path.join(root, "docs", "rows", "*.md"))
                   if os.path.basename(p) != "README.md")
    if not files:
        print("apply-doc-rows: no row files in docs/rows/")
        return 0

    problems, docs, seen, report = [], {}, {}, []
    written = {}  # target -> {line index: "file:line"} of rows this run has already written
    for path in files:
        rel = os.path.relpath(path, root)
        targets, file_problems = parse_rows_file(path)
        problems += [p.replace(path, rel) for p in file_problems]
        for target, rows in targets.items():
            tpath = os.path.join(root, target)
            norm = os.path.normpath(target)
            if (os.path.isabs(target) or norm.startswith("..") or not norm.startswith("docs" + os.sep)
                    or norm.startswith(os.path.join("docs", "rows") + os.sep)
                    or norm.lower() == os.path.join("docs", "rulebook.md")):
                problems.append(f"{rel}: target {target} is not allowed (a docs/ table file only; never the rulebook mirror)")
                continue
            # One key per file however the heading spells it (`docs//KI.md`, `./docs/KI.md`), or two copies of
            # one file would each be written back in full and one's changes lost.
            target = norm.replace(os.sep, "/")
            tpath = os.path.join(root, norm)
            if not os.path.isfile(tpath):
                problems.append(f"{rel}: target {target} does not exist")
                continue
            if target not in docs:
                with open(tpath, encoding="utf-8") as f:
                    docs[target] = f.read().split("\n")
            lines = docs[target]
            done = written.setdefault(target, {})
            for n, row in rows:
                cell = first_cell(row)
                rid = row_id(cell)
                key = (target, cell)
                if key in seen:
                    problems.append(f"{rel}:{n}: {cell!r} is also given in {seen[key]}")
                    continue
                seen[key] = f"{rel}:{n}"
                i, err = find_match(lines, cell, rid)
                if err:
                    problems.append(f"{rel}:{n}: {target}: {err}")
                elif i is not None and i in done:
                    # Two row lines with different first cells (e.g. `220` and `~~220~~`) landed on one table row:
                    # the second would silently overwrite the first. A person picks the wording.
                    problems.append(f"{rel}:{n}: {target}:{i + 1} ({cell}) was already written from {done[i]}; "
                                    f"merge the two rows into one")
                elif i is not None and cell_problem(row, header_of(lines, i)):
                    problems.append(f"{rel}:{n}: {cell!r}: {cell_problem(row, header_of(lines, i))}")
                elif i is not None:
                    done[i] = f"{rel}:{n}"
                    if lines[i] != row:
                        report.append(f"REPLACE {target}:{i + 1} ({cell}) from {rel}\n  OLD {lines[i]}\n  NEW {row}")
                        lines[i] = row
                    else:
                        report.append(f"SAME    {target}:{i + 1} ({cell}) from {rel}")
                else:
                    at = insert_at(lines, rid)
                    if at is None:
                        problems.append(f"{rel}:{n}: {target} has no table with {rid[0] or 'numbered'} rows to put {cell!r} in")
                        continue
                    wrong = cell_problem(row, header_of(lines, at))
                    if wrong:
                        problems.append(f"{rel}:{n}: {cell!r}: {wrong}")
                        continue
                    report.append(f"INSERT  {target}:{at + 1} ({cell}) from {rel}\n  NEW {row}")
                    lines.insert(at, row)
                    shifted = {(k + 1 if k >= at else k): v for k, v in done.items()}
                    done.clear()
                    done.update(shifted)
                    done[at] = f"{rel}:{n}"

    for line in report:
        print(line)
    if problems:
        print("\napply-doc-rows: problems (nothing written):", file=sys.stderr)
        for p in problems:
            print("  " + p, file=sys.stderr)
        return 1
    if args.check:
        print(f"apply-doc-rows --check: {len(files)} file(s), {len(report)} row(s) OK")
        return 0
    for target, lines in docs.items():
        with open(os.path.join(root, target), "w", encoding="utf-8") as f:
            f.write("\n".join(lines))
    for path in files:
        os.remove(path)
        print(f"deleted {os.path.relpath(path, root)}")
    print("apply-doc-rows --apply: done. Read every OLD / NEW pair above before committing.")
    return 0


if __name__ == "__main__":
    sys.exit(main())
