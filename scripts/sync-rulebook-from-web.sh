#!/usr/bin/env bash
# Mirrors the published rulebook pack from project-planner-web into this repo, byte for byte.
# Adapted from project-planner-ios scripts/sync-rulebook-from-web.sh (same seven files, same checks).
#
#   scripts/sync-rulebook-from-web.sh              # from ../project-planner-web if present, else GitHub `main`
#   scripts/sync-rulebook-from-web.sh --github     # always from GitHub `main`
#   scripts/sync-rulebook-from-web.sh <branch>     # from GitHub <branch>
#   WEB_REPO=/path/to/web scripts/sync-rulebook-from-web.sh
#
# It only READS from web and only WRITES inside this repo. Never edit the mirrored files by hand.
# A rule change starts in web `lib/canonical`. Each sync is its own PR, "Sync rulebook x.y.z".
# Needs Node (it re-runs the time-zone probes through the new script to get the reference answers).
set -euo pipefail

ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
WEB_REPO="${WEB_REPO:-$ROOT/../project-planner-web}"
BRANCH="main"
FORCE_GITHUB=0
case "${1:-}" in
  --github) FORCE_GITHUB=1 ;;
  "") ;;
  *) BRANCH="$1"; FORCE_GITHUB=1 ;;
esac
RAW_BASE="https://raw.githubusercontent.com/farnienel1/project-planner-web/$BRANCH"

ASSETS="core/rulebook/src/main/assets/canonical"
TEST_ASSETS="core/rulebook/src/androidTest/assets"

# web path -> Android path
FILES=(
  "lib/canonical/dist/canonical-business.js|$ASSETS/canonical-business.js"
  "lib/canonical/dist/canonical-business.sha256|$ASSETS/canonical-business.js.sha256"
  "lib/canonical/dist/canonical-manifest.json|$ASSETS/canonical-manifest.json"
  "docs/RULEBOOK.md|docs/RULEBOOK.md"
  "lib/canonical/parity-fixture.json|$TEST_ASSETS/CanonicalParityFixture.json"
  "lib/canonical/cross-platform-contract.json|$TEST_ASSETS/CrossPlatformContract.json"
  "lib/canonical/data-parity-fixture.json|$TEST_ASSETS/DataParityFixture.json"
)

command -v node >/dev/null 2>&1 || { echo "Node is needed (to rebuild the time-zone probes). Install Node 20 or newer." >&2; exit 1; }

sha256_of() {
  if command -v shasum >/dev/null 2>&1; then shasum -a 256 "$1" | awk '{print $1}'
  else sha256sum "$1" | awk '{print $1}'; fi
}

json_string() { # json_string <file> <key>: first "key": "value" in a flat JSON file
  sed -n "s/.*\"$2\"[[:space:]]*:[[:space:]]*\"\([^\"]*\)\".*/\1/p" "$1" | head -n 1
}

STAGE="$(mktemp -d)"
trap 'rm -rf "$STAGE"' EXIT

if [ "$FORCE_GITHUB" = 0 ] && [ -d "$WEB_REPO/lib/canonical" ]; then
  SOURCE="local checkout $(cd "$WEB_REPO" && pwd)"
  if git -C "$WEB_REPO" rev-parse --short HEAD >/dev/null 2>&1; then
    web_branch="$(git -C "$WEB_REPO" rev-parse --abbrev-ref HEAD)"
    SOURCE="$SOURCE @ $web_branch $(git -C "$WEB_REPO" rev-parse --short HEAD)"
    if [ "$web_branch" != "main" ]; then
      echo "Warning: $WEB_REPO is on branch '$web_branch', not main. Use --github to take GitHub main instead." >&2
    fi
    if [ -n "$(git -C "$WEB_REPO" status --porcelain -- lib/canonical docs/RULEBOOK.md)" ]; then
      echo "Warning: $WEB_REPO has uncommitted changes to the rulebook. Use --github to take GitHub main instead." >&2
    fi
  fi
  for pair in "${FILES[@]}"; do
    src="${pair%%|*}"
    [ -f "$WEB_REPO/$src" ] || { echo "Missing $WEB_REPO/$src — run npm run build:canonical in the web repo, or use --github." >&2; exit 1; }
    mkdir -p "$STAGE/$(dirname "$src")"
    cp "$WEB_REPO/$src" "$STAGE/$src"
  done
else
  SOURCE="$RAW_BASE"
  for pair in "${FILES[@]}"; do
    src="${pair%%|*}"
    mkdir -p "$STAGE/$(dirname "$src")"
    curl -fsSL "$RAW_BASE/$src" -o "$STAGE/$src" || { echo "Could not download $RAW_BASE/$src" >&2; exit 1; }
  done
fi

MANIFEST="$STAGE/lib/canonical/dist/canonical-manifest.json"
want_bundle="$(json_string "$MANIFEST" bundleSha256)"
want_rulebook="$(json_string "$MANIFEST" rulebookSha256)"
version="$(json_string "$MANIFEST" rulebookVersion)"
got_bundle="$(sha256_of "$STAGE/lib/canonical/dist/canonical-business.js")"
got_rulebook="$(sha256_of "$STAGE/docs/RULEBOOK.md")"
sha_file="$(awk '{print $1; exit}' "$STAGE/lib/canonical/dist/canonical-business.sha256")"
want_contract="$(json_string "$MANIFEST" crossPlatformContractSha256)"
got_contract="$(sha256_of "$STAGE/lib/canonical/cross-platform-contract.json")"
want_data_fixture="$(json_string "$MANIFEST" dataParityFixtureSha256)"
got_data_fixture="$(sha256_of "$STAGE/lib/canonical/data-parity-fixture.json")"
rulebook_version="$(sed -n 's/^Version:[[:space:]]*\([^[:space:]]*\).*/\1/p' "$STAGE/docs/RULEBOOK.md" | head -n 1)"

fail=0
[ "$got_bundle" = "$want_bundle" ] || { echo "canonical-business.js sha256 $got_bundle ≠ manifest bundleSha256 $want_bundle" >&2; fail=1; }
[ "$sha_file" = "$want_bundle" ] || { echo "canonical-business.sha256 ($sha_file) ≠ manifest bundleSha256 $want_bundle" >&2; fail=1; }
[ "$got_rulebook" = "$want_rulebook" ] || { echo "RULEBOOK.md sha256 $got_rulebook ≠ manifest rulebookSha256 $want_rulebook" >&2; fail=1; }
[ "$rulebook_version" = "$version" ] || { echo "RULEBOOK.md Version: $rulebook_version ≠ manifest rulebookVersion $version" >&2; fail=1; }
[ "$got_contract" = "$want_contract" ] || { echo "cross-platform-contract.json sha256 $got_contract ≠ manifest crossPlatformContractSha256 ${want_contract:-(missing)}" >&2; fail=1; }
[ "$got_data_fixture" = "$want_data_fixture" ] || { echo "data-parity-fixture.json sha256 $got_data_fixture ≠ manifest dataParityFixtureSha256 ${want_data_fixture:-(missing)}" >&2; fail=1; }
# The manifest carries no sha for the parity fixture, so at least prove it is the fixture: valid JSON with cases.
node -e 'const f=JSON.parse(require("fs").readFileSync(process.argv[1],"utf8")); if(!Array.isArray(f.cases)||f.cases.length===0) process.exit(1)' \
  "$STAGE/lib/canonical/parity-fixture.json" || { echo "parity-fixture.json is not a fixture with cases" >&2; fail=1; }
[ "$fail" = 0 ] || { echo "Web pack is inconsistent; nothing copied. Rebuild it in the web repo (npm run build:canonical)." >&2; exit 1; }

# Reference answers for the time-zone suite: the same new script, run in Node (V8 with full ICU).
node "$ROOT/scripts/make-tz-probes.mjs" "$STAGE/lib/canonical/dist/canonical-business.js" "$STAGE/TimeZoneProbes.json"

for pair in "${FILES[@]}"; do
  src="${pair%%|*}"; dst="${pair#*|}"
  mkdir -p "$ROOT/$(dirname "$dst")"
  cp "$STAGE/$src" "$ROOT/$dst"
done
cp "$STAGE/TimeZoneProbes.json" "$ROOT/$TEST_ASSETS/TimeZoneProbes.json"

echo "Rulebook $version mirrored from $SOURCE"
echo "  packed script sha256  $got_bundle"
echo "  rulebook sha256       $got_rulebook"
echo "  contract sha256       $got_contract"
echo "  data fixture sha256   $got_data_fixture"
echo "Next: ./gradlew :core:rulebook:testDebugUnitTest :core:rulebook:connectedDebugAndroidTest (emulator running),"
echo "then open a PR titled \"Sync rulebook $version\" and follow web docs/android-handoff/LATEST.md once it exists."
