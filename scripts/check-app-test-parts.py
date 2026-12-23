#!/usr/bin/env python3
"""Checks that the app's screen tests, split over several emulators (app-ui-tests.yml), all ran.

usage: check-app-test-parts.py PARTS_DIR TEST_SOURCE_DIR WORKFLOW_FILE

PARTS_DIR holds one folder per part (`app-ui-test-reports-<shard>`) with that part's JUnit XML files.
Fails when a part is missing or ran nothing, when the workflow's SHARDS is not its number of parts, when a test failed
or ran in two parts, or when a test class in TEST_SOURCE_DIR is in no part's results. Reads only.
"""
import collections
import pathlib
import re
import sys
import xml.etree.ElementTree as ET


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
    lines = []
    for shard in shards:
        cases = []
        for path in sorted((pathlib.Path(parts_dir) / f"app-ui-test-reports-{shard}").rglob("*.xml")):
            cases += list(ET.parse(path).iter("testcase"))
        lines.append(f"- part {shard}: {len(cases)} tests")
        if not cases:
            problems.append(f"part {shard} has no results")
        for case in cases:
            key = (case.get("classname"), case.get("name"))
            where[key].append(shard)
            if case.find("failure") is not None or case.find("error") is not None:
                failed.append(key)
    problems += [f"failed: {cls}.{name}" for cls, name in failed]
    problems += [f"ran in parts {parts}: {cls}.{name}" for (cls, name), parts in sorted(where.items()) if len(parts) > 1]
    ran = {cls for cls, _ in where}
    sources = source_classes(source_dir)
    if not sources:
        problems.append(f"no test class found in {source_dir}")
    problems += [f"no test ran from {path}" for path, classes in sources.items() if not classes & ran]
    lines.append(f"\nTotal: {len(where)} tests in {len(ran)} classes, from {len(shards)} parts; {len(sources)} test files in the source")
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
