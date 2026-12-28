#!/bin/bash
# Every rulebook function or constant that Kotlin asks for by name is in the packed script (canonical-manifest.json).
# A name that is missing gives "Couldn't load the rules" on the phone, and the JVM tests cannot see it: their stand-in
# engine answers whatever the test gives it.
#
# The names are read where they are passed to a helper that asks the engine, so a small helper that only passes its text
# on hides every name given to it. Such a helper fails this check until it is in one of the lists below.
#
#   bash scripts/check-rulebook-names.sh [--root <folder>]     (self-test: scripts/test-check-rulebook-names.sh)
set -euo pipefail
root="$(dirname "$0")/.."
if [ "${1:-}" = --root ]; then root="$2"; fi
cd "$root"
python3 -I - <<'PY'
import json, pathlib, re, sys

exports = set(json.loads(pathlib.Path("core/rulebook/src/main/assets/canonical/canonical-manifest.json").read_text())["exports"])
# The helpers that take a rulebook name first, in whatever file they are called. A new helper belongs in this list.
helpers = """call callJSON callWithDates callWithMaps ask answer answers answerOf answersOf each eachOf eachText eachBool eachAnswer
readEach RuleCall constant constantText constantStrings textConstant keyLabelList optionalText optionalObject overtimeText
onboardingText payeClaimText clashCards recipientChoices peopleDocumentWrite entryPermission overtimeNoticeType""".split()
# Helpers of one file only: their names are too plain for the list above (`text("id")` reads a field everywhere else).
# {file: {helper: which of its texts are rulebook names, counted from 0}}
file_helpers = {
    "AddUserRules.kt": {"text": [0]},
    "BookingSaver.kt": {"refusedWith": [0]},
    "ClaimsController.kt": {"t": [0]},
    "CreateDocumentRules.kt": {"createDocument": [0]},
    "HealthSafetyUploadRules.kt": {"newHealthSafetyRow": [0]},
    "LeaveEntitlementRules.kt": {"month": [0]},
    "LinkedRosterRowRules.kt": {"textOrNull": [0]},
    "MainMenuRules.kt": {"labels": [0]},
    "ManagerBookingEditor.kt": {"refused": [0]},
    "OrganisationSettingsWriteRules.kt": {"message": [0]},
    "OtherCompanyPayRules.kt": {"flags": [0]},
    "OwnSheetChanges.kt": {"words": [0, 1, 2]},
    "OwnSheetEntries.kt": {"words": [0]},
    "SiteAuditRules.kt": {"photoSpec": [0]},
    "WarningsWaitRules.kt": {"seconds": [0]},
    "WeekendCountsAsRules.kt": {"onStep": [0]},
}
# They pass a text on to something with a listed name, but it is no rulebook name. {(file, function): why}
no_name = {
    ("OnlineOnly.kt", "onlineOnlyReason"): "an action's id, passed to the screen's own offline question (`ask`)",
}
not_a_name = {"paye"}  # a comment in PeopleScreens.kt speaks of an answer ("paye"); it is no call

LITERAL = re.compile(r'"([A-Za-z_][A-Za-z0-9_]*)"')
FUN = re.compile(r"\bfun\s+(?:<[^>]*>\s*)?(?:[\w<>?, ]+\.)?(\w+)\s*\(")
STRING = re.compile(r'"(?:\\.|[^"\\\n])*"')


def asks(names):
    return re.compile(r"\b(?:" + "|".join(sorted(names)) + r')\s*\(\s*"([A-Za-z_][A-Za-z0-9_]*)"')


def split_arguments(text, start):
    """The arguments (or parameters) from just after the opening bracket, and where the closing one ends."""
    depth, at, out, begin = 1, start, [], start
    while at < len(text):
        c = text[at]
        if c == '"':
            literal = STRING.match(text, at)
            at = literal.end() if literal else at + 1
            continue
        if c in "([{":
            depth += 1
        elif c in ")]}":
            depth -= 1
            if depth == 0:
                break
        elif c == "," and depth == 1:
            out.append(text[begin:at])
            begin = at + 1
        at += 1
    if text[begin:at].strip():
        out.append(text[begin:at])
    return out, at + 1


def names_of(argument):
    """The names an argument can be: "a", name = "a", or if (…) "a" else "b"."""
    argument = re.sub(r"^\s*\w+\s*=(?!=)\s*", "", argument).strip()
    choice = re.match(r"if\s*\(", argument)
    if choice:
        _, end = split_arguments(argument, choice.end())
        both = re.fullmatch(r'\s*("\w+")\s*else\s*(.+)', argument[end:], flags=re.S)
        return [LITERAL.fullmatch(both.group(1)).group(1)] + names_of(both.group(2)) if both and LITERAL.fullmatch(both.group(1)) else []
    whole = LITERAL.fullmatch(argument)
    return [whole.group(1)] if whole else []


def names_asked(text, places):
    """{(where the call starts, name)} for each name given to the helpers of [places] ({helper: positions})."""
    out = {(m.start(), m.group(1)) for m in asks([h for h, at in places.items() if 0 in at]).finditer(text)}
    for call in re.finditer(r"\b(" + "|".join(sorted(places)) + r")\s*\(", text):
        if re.search(r"\bfun\b[^\n(]*$", text[max(0, call.start() - 200):call.start()]):
            continue
        given, _ = split_arguments(text, call.end())
        for at in places[call.group(1)]:
            if at < len(given):
                out |= {(call.start(), name) for name in names_of(given[at])}
    return out


def passed_on(text, known):
    """{(function, position): (line, the helper it passes that text to)} for the functions that only pass a name on."""
    out = {}
    funs = list(FUN.finditer(text))
    for n, fun in enumerate(funs):
        params, after = split_arguments(text, fun.end())
        opening = re.compile(r"\s*(?::[^={\n]+)?\{").match(text, after)
        if opening:
            _, end = split_arguments(text, opening.end())
        else:
            end = funs[n + 1].start() if n + 1 < len(funs) else len(text)
        for at, param in enumerate(params):
            named = re.match(r"\s*(\w+)\s*:\s*String\s*(?:=|$)", param)
            if not named:
                continue
            to = re.search(r"\b(" + "|".join(sorted(known)) + r")\s*\(\s*(?:\w+\s*=\s*)?" + named.group(1) + r"\s*[,)]", text[after:end])
            if to:
                out[(fun.group(1), at)] = (text.count("\n", 0, fun.start()) + 1, to.group(1))
    return out


if asks(helpers).findall('answers("notThere", x); RuleCall(\n "alsoNot", y); text("aField")') != ["notThere", "alsoNot"]:
    sys.exit("check-rulebook-names: its own sample is not read as it should be")

missing, unlisted, gone, seen, files = [], [], [], set(), set()
for root in ("core/rulebook/src/main", "core/data/src/main", "app/src/main"):
    for path in sorted(pathlib.Path(root).rglob("*.kt")):
        text = path.read_text()
        files.add(path.name)
        mine = file_helpers.get(path.name, {})
        for start, name in sorted(names_asked(text, {**{h: [0] for h in helpers}, **mine})):
            if name in not_a_name:
                continue
            seen.add(name)
            if name not in exports:
                missing.append(f"{path}:{text.count(chr(10), 0, start) + 1}: {name}")
        # Once more for each helper found, as a helper can pass its text on to another new one.
        known, found = set(helpers) | set(mine), {}
        while True:
            now = {k: v for k, v in passed_on(text, known).items() if (path.name, k[0]) not in no_name}
            if set(now) == set(found):
                break
            found = now
            known |= {function for function, _ in found}
        for (function, at), (line, to) in found.items():
            if at not in mine.get(function, [0] if function in helpers else []):
                unlisted.append(f"{path}:{line}: {function} (its text {at + 1} goes to {to})")
        gone += [f"{path.name}: {h}, text {at + 1}" for h, places in mine.items() for at in places if (h, at) not in found]
        gone += [f"{name}: {f}" for name, f in no_name if name == path.name and not re.search(rf"\bfun\s+{f}\s*\(", text)]
gone += [f"{name}: no such file" for name in sorted((set(file_helpers) | {f for f, _ in no_name}) - files)]
if len(seen) < 500:
    sys.exit(f"check-rulebook-names: only {len(seen)} names found; the calls are written another way now, so teach this script")
if missing:
    print("Not in the packed rulebook (canonical-manifest.json):")
    print("\n".join(missing))
if unlisted:
    print("A helper that passes its text on as a rulebook name, and is not in this script's lists, so nothing checks the names given to it:")
    print("\n".join(unlisted))
    print("Add it to `helpers` (or to `file_helpers` when its name is a plain word), or to `no_name` with the reason if the text is no rulebook name.")
if gone:
    print("In this script's lists, but no longer a helper there (take it out):")
    print("\n".join(gone))
if missing or unlisted or gone:
    sys.exit(1)
print(f"check-rulebook-names: {len(seen)} names, all in the packed rulebook")
PY
