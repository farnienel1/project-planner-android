#!/bin/bash
# Every rulebook function or constant that Kotlin asks for by name is in the packed script (canonical-manifest.json).
# A name that is missing gives "Couldn't load the rules" on the phone, and the JVM tests cannot see it: their stand-in
# engine answers whatever the test gives it.
set -euo pipefail
cd "$(dirname "$0")/.."
python3 -I - <<'PY'
import json, pathlib, re, sys

exports = set(json.loads(pathlib.Path("core/rulebook/src/main/assets/canonical/canonical-manifest.json").read_text())["exports"])
# The helpers that take a rulebook name first (core/rulebook). A new helper belongs in this list.
helpers = """call callJSON callWithDates callWithMaps ask answer answers answerOf answersOf each eachOf eachText eachBool eachAnswer
readEach RuleCall constant constantText constantStrings textConstant keyLabelList optionalText optionalObject overtimeText
onboardingText payeClaimText clashCards recipientChoices peopleDocumentWrite entryPermission""".split()
asked = re.compile(r'\b(?:' + "|".join(helpers) + r')\s*\(\s*"([A-Za-z_][A-Za-z0-9_]*)"')
if asked.findall('answers("notThere", x); RuleCall(\n "alsoNot", y); text("aField")') != ["notThere", "alsoNot"]:
    sys.exit("check-rulebook-names: its own sample is not read as it should be")
not_a_name = {"paye"}  # a comment in PeopleScreens.kt speaks of an answer ("paye"); it is no call
missing, seen = [], set()
for root in ("core/rulebook/src/main", "core/data/src/main", "app/src/main"):
    for path in sorted(pathlib.Path(root).rglob("*.kt")):
        text = path.read_text()
        for found in asked.finditer(text):
            name = found.group(1)
            if name in not_a_name:
                continue
            seen.add(name)
            if name not in exports:
                missing.append(f"{path}:{text.count(chr(10), 0, found.start()) + 1}: {name}")
if len(seen) < 500:
    sys.exit(f"check-rulebook-names: only {len(seen)} names found; the calls are written another way now, so teach this script")
if missing:
    print("Not in the packed rulebook (canonical-manifest.json):")
    print("\n".join(missing))
    sys.exit(1)
print(f"check-rulebook-names: {len(seen)} names, all in the packed rulebook")
PY
