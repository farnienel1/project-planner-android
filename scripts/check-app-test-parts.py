#!/usr/bin/env python3
"""Checks that the app's screen tests, split over several emulators (app-ui-tests.yml), all ran.

usage: check-app-test-parts.py PARTS_DIR TEST_SOURCE_DIR WORKFLOW_FILE

PARTS_DIR holds one folder per part (`app-ui-test-reports-<shard>`) with that part's JUnit XML files.
Fails when a part is missing or ran nothing, when the workflow's SHARDS is not its number of parts, when a test failed
or ran in two parts, when a test was skipped that is not in MAY_SKIP, or when a test class in TEST_SOURCE_DIR ran no
test. A skipped test checked nothing, so it is counted apart and never as one that ran. Reads only.
"""
import collections
import pathlib
import re
import sys
import xml.etree.ElementTree as ET

# The only tests a run may skip, each with why. A name that ends in "." is a whole package.
MAY_SKIP = {
    "us.projectplanner.android.walk.":
        "the whole-app walk runs only in whole-app-walk.yml, with its own runner and the Firebase emulators",
    "us.projectplanner.android.ui.auth.SignInContentTest.withTheKeyboardOpenSignInScrollsAboveItAndCanBeTapped":
        "some emulator runs bring up no keyboard, and nothing then covers the page (known issue #134)",
}


def may_skip(test):
    return any(test.startswith(name) if name.endswith(".") else test == name for name in MAY_SKIP)


def source_classes(root):
    """{file: the classes it declares} for each Kotlin file with a JUnit test in it."""
    out = {}
    for path in sorted(pathlib.Path(root).rglob("*.kt")):
        text = path.read_text(encoding="utf-8")
        code = re.sub(r"/\*.*?\*/|//[^\n]*", "", text, flags=re.S)
        if not re.search(r"^\s*(@\w+(\([^)]*\))?\s+)*@Test\b", code, flags=re.M):
            continue
        package = re.search(r"^package\s+([\w.]+)", code, flags=re.M)
        prefix = package.group(1) + "." if package else ""
        out[str(path)] = {prefix + name for name in re.findall(r"\bclass\s+(\w+)", code)}
    return out


def check(parts_dir, source_dir, workflow_file):
    problems = []
    workflow = pathlib.Path(workflow_file).read_text(encoding="utf-8")
    shards = [int(n) for n in re.search(r"^\s*shard:\s*\[([\d,\s]+)\]", workflow, flags=re.M).group(1).split(",")]
    declared = int(re.search(r"^\s*SHARDS:\s*(\d+)", workflow, flags=re.M).group(1))
    if shards != list(range(declared)):
        problems.append(f"SHARDS is {declared} but the parts are {shards}")
    where = collections.defaultdict(list)
    failed = []
    skipped = {}
    lines = []
    for shard in shards:
        cases = []
        for path in sorted((pathlib.Path(parts_dir) / f"app-ui-test-reports-{shard}").rglob("*.xml")):
            cases += list(ET.parse(path).iter("testcase"))
        not_run = [case for case in cases if case.find("skipped") is not None]
        lines.append(f"- part {shard}: {len(cases) - len(not_run)} tests run, {len(not_run)} skipped")
        if not cases:
            problems.append(f"part {shard} has no results")
        elif len(not_run) == len(cases):
            problems.append(f"part {shard} ran no test: all {len(cases)} were skipped")
        for case in cases:
            key = (case.get("classname"), case.get("name"))
            where[key].append(shard)
            if case.find("failure") is not None or case.find("error") is not None:
                failed.append(key)
        for case in not_run:
            skip = case.find("skipped")
            why = (skip.get("message") or skip.text or "").strip().splitlines()
            skipped[(case.get("classname"), case.get("name"))] = why[0][:300] if why else "no reason given"
    problems += [f"failed: {cls}.{name}" for cls, name in failed]
    problems += [f"ran in parts {parts}: {cls}.{name}" for (cls, name), parts in sorted(where.items()) if len(parts) > 1]
    problems += [f"skipped: {cls}.{name} ({why})" for (cls, name), why in sorted(skipped.items()) if not may_skip(f"{cls}.{name}")]
    ran = {cls for cls, name in where if (cls, name) not in skipped}
    allowed = {cls for cls, name in skipped if may_skip(f"{cls}.{name}")}
    sources = source_classes(source_dir)
    if not sources:
        problems.append(f"no test class found in {source_dir}")
    problems += [f"no test ran from {path}" for path, classes in sources.items() if not classes & (ran | allowed)]
    lines += [f"- skipped, as it may be: {cls}.{name}" for cls, name in sorted(skipped) if may_skip(f"{cls}.{name}")]
    lines.append(f"\nTotal: {len(where) - len(skipped)} tests run in {len(ran)} classes, {len(skipped)} skipped, from {len(shards)} parts; {len(sources)} test files in the source")
    return lines, problems


def main():
    if len(sys.argv) != 4:
        print(__doc__)
        return 64
    lines, problems = check(*sys.argv[1:])
    print("\n".join(lines))
    for problem in problems:
        print(f"\n**{problem}**")
    return 1 if problems else 0


if __name__ == "__main__":
    sys.exit(main())
