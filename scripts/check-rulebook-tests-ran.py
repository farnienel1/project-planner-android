#!/usr/bin/env python3
"""Lists how many tests of each class ran on the emulator in rulebook.yml, and checks that core/rulebook's all did.

usage: check-rulebook-tests-ran.py [ROOT]     (ROOT: the repository, "." when left out)

Reads the JUnit XML files under core/*/build/outputs/androidTest-results/connected. Fails when a test class of
core/rulebook/src/androidTest ran nothing (left out, or all its tests skipped: it checked nothing), when no such class
is found or when a result file cannot be read. core/data's classes are only listed: its *EmulatorTest classes need the
Firebase emulators, skip here by design and are required in firebase-rules-tests.yml. Reads only.
"""
import collections
import pathlib
import re
import sys
import xml.etree.ElementTree as ET

RESULTS = "core/*/build/outputs/androidTest-results/connected/**/*.xml"
SOURCE = "core/rulebook/src/androidTest"


def test_classes(root):
    """{class with a @Test in it: its file} for the Kotlin files under root."""
    out = {}
    for path in sorted(pathlib.Path(root).rglob("*.kt")):
        package = name = ""
        for line in path.read_text(encoding="utf-8").splitlines():
            if found := re.match(r"package\s+([\w.]+)", line):
                package = found.group(1) + "."
            elif found := re.match(r"(?:\w+\s+)*class\s+(\w+)", line):
                name = found.group(1)
            elif name and re.match(r"\s*(?:@\w+(?:\([^)]*\))?\s+)*@Test\b", line):
                out[package + name] = str(path)
    return out


def main():
    root = pathlib.Path(sys.argv[1] if len(sys.argv) > 1 else ".")
    ran, skipped, problems = collections.Counter(), collections.Counter(), []
    files = sorted(root.glob(RESULTS))
    for path in files:
        try:
            cases = list(ET.parse(path).iter("testcase"))
        except ET.ParseError as error:
            problems.append(f"unreadable result file (the run was probably stopped before it finished): {path} ({error})")
            continue
        for case in cases:
            (ran if case.find("skipped") is None else skipped)[case.get("classname")] += 1
    print("Tests run per class (connected, all devices; skipped tests counted apart):\n")
    for name in sorted(set(ran) | set(skipped)):
        print(f"- {name}: {ran[name]} run, {skipped[name]} skipped")
    expected = test_classes(root / SOURCE)
    print(f"\nTotal: {sum(ran.values())} run, {sum(skipped.values())} skipped, in {len(set(ran) | set(skipped))} classes, "
          f"from {len(files)} result file(s); {len(expected)} test classes in {SOURCE}")
    if not files:
        problems.append("no result file was written: the run never started, or was stopped (see the emulator step's log)")
    if not expected:
        problems.append(f"no test class found in {SOURCE}")
    if files:
        problems += [f"{name} ran no test ({skipped[name]} skipped)" for name in sorted(expected) if not ran[name]]
    for problem in problems:
        print(f"\n**{problem}**")
    return 1 if problems else 0


if __name__ == "__main__":
    sys.exit(main())
