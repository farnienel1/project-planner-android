#!/usr/bin/env bash
# mirror-intact, part 1: the mirrored rulebook pack agrees with itself. No network. This alone can't catch a hand
# edit that was re-hashed into the .sha256 file and the manifest; scripts/check-mirror-matches-web.mjs (part 2)
# compares every file with what web published. scripts/sync-rulebook-from-web.sh is the only writer.
set -euo pipefail
ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
cd "$ROOT"
A=core/rulebook/src/main/assets/canonical
T=core/rulebook/src/androidTest/assets

sha256_of() {
  if command -v shasum >/dev/null 2>&1; then shasum -a 256 "$1" | awk '{print $1}'
  else sha256sum "$1" | awk '{print $1}'; fi
}
json_string() { sed -n "s/.*\"$2\"[[:space:]]*:[[:space:]]*\"\([^\"]*\)\".*/\1/p" "$1" | head -n 1; }

for f in "$A/canonical-business.js" "$A/canonical-business.js.sha256" "$A/canonical-manifest.json" docs/RULEBOOK.md \
         "$T/CanonicalParityFixture.json" "$T/CrossPlatformContract.json" "$T/DataParityFixture.json" "$T/TimeZoneProbes.json"; do
  [ -f "$f" ] || { echo "Missing mirrored file $f. Run scripts/sync-rulebook-from-web.sh." >&2; exit 1; }
done

M="$A/canonical-manifest.json"
fail=0
check() { [ "$2" = "$3" ] || { echo "$1: $2 ≠ $3" >&2; fail=1; }; }
check "canonical-business.js sha256 vs manifest bundleSha256" "$(sha256_of "$A/canonical-business.js")" "$(json_string "$M" bundleSha256)"
check ".js.sha256 file vs manifest bundleSha256" "$(awk '{print $1; exit}' "$A/canonical-business.js.sha256")" "$(json_string "$M" bundleSha256)"
check "docs/RULEBOOK.md sha256 vs manifest rulebookSha256" "$(sha256_of docs/RULEBOOK.md)" "$(json_string "$M" rulebookSha256)"
check "docs/RULEBOOK.md Version: vs manifest rulebookVersion" \
  "$(sed -n 's/^Version:[[:space:]]*\([^[:space:]]*\).*/\1/p' docs/RULEBOOK.md | head -n 1)" "$(json_string "$M" rulebookVersion)"
check "CrossPlatformContract.json sha256 vs manifest" "$(sha256_of "$T/CrossPlatformContract.json")" "$(json_string "$M" crossPlatformContractSha256)"
check "DataParityFixture.json sha256 vs manifest" "$(sha256_of "$T/DataParityFixture.json")" "$(json_string "$M" dataParityFixtureSha256)"
[ "$fail" = 0 ] || { echo "The rulebook mirror was changed by hand or half-synced. Run scripts/sync-rulebook-from-web.sh; never edit these files." >&2; exit 1; }
echo "Rulebook mirror intact: $(json_string "$M" rulebookVersion) ($(json_string "$M" bundleSha256))"
