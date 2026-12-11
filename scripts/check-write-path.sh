#!/usr/bin/env bash
# Every Firestore write goes through the write layer (D7 §3, AGENTS.md Rule 0: "Writes use the rulebook's write
# builders plus writeMetadataFields(uid, 'android')"). The write layer is core/data/.../write/ (FirestoreWriter,
# FirestoreWriteSink): it adds the metadata, keeps writes partial and applies syncWriteAllowed and the bounded waits.
# A screen, view model or repository that writes to Firestore itself skips all of that.
#
# Keyed on Firestore, not on method names: only a Kotlin or Java file in app code (any module's src/main) that uses
# the Firestore SDK (an import of, or a fully qualified reference to, com.google.firebase.firestore) is looked at.
# Such a file fails if it also writes:
#   - write-only types: WriteBatch, Transaction, FieldValue, SetOptions;
#   - FirebaseFirestore.runTransaction / runBatch / batch();
#   - set / update / delete / add on a DocumentReference or CollectionReference: chained on document(…) or
#     collection(…), on a value declared as one of those types or assigned from document(…) / collection(…), or on
#     a snapshot's .reference.
# So File.delete(), a store's set(…), writer.update(…) or a HashSet's add(…) stay allowed, and a file that only reads
# Firestore (queries, listeners, snapshots) passes. Comment lines are skipped. Tests (src/test, src/androidTest) are
# not scanned.
#
# Limits [Certain]: a write through a scope function (with(ref) { set(…) }) or a reference passed in under another
# type is not seen. Review still matters; this catches the plain cases.
#
# iOS twin (nearest): RulebookBypassGuardTests, the ratchet that fails a file deciding a rule itself.
#
#   bash scripts/check-write-path.sh              check the repo
#   bash scripts/check-write-path.sh --self-test  prove each kind of write is caught and each non-write passes
set -euo pipefail
ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"

# The only place Firestore writes may live.
WRITE_LAYER='^core/data/src/main/(java|kotlin)/(.+/)?write/'

# Files outside the write layer that may write to Firestore, each with its reason ("path|reason"). Keep it short:
# a new entry needs a reason a reviewer can challenge and, unless it is test plumbing, a known-issues row.
ALLOW=(
)

# Prints "line<TAB>text" per statement: comment lines dropped, and a line that starts with "." or "?." joined to
# the one before, so a call chain split over lines reads as one.
statements() {
  awk '
    { line = $0 }
    line ~ /^[[:space:]]*(\/\/|\/\*|\*)/ { next }
    line ~ /^[[:space:]]*\??\./ && have { sub(/^[[:space:]]+/, "", line); text = text line; next }
    { if (have) print start "\t" text; start = NR; text = line; have = 1 }
    END { if (have) print start "\t" text }
  ' "$1"
}

# Prints "line: reason: code" for every Firestore write in one file; nothing if it has none.
writes_in() {
  local file="$1" stmts refs
  stmts="$(statements "$file")"
  grep -qE 'com\.google\.firebase\.firestore' <<<"$stmts" || return 0

  grep -E $'^[0-9]+\t.*\\b(WriteBatch|Transaction|FieldValue|SetOptions)\\b' <<<"$stmts" \
    | sed -E 's/^([0-9]+)[[:space:]]+/\1: write-only Firestore type: /' || true
  grep -E $'^[0-9]+\t.*(\\.[[:space:]]*(runTransaction|runBatch)\\b|\\.batch\\([[:space:]]*\\))' <<<"$stmts" \
    | sed -E 's/^([0-9]+)[[:space:]]+/\1: Firestore batch or transaction: /' || true

  local call='[[:space:]]*\??\.[[:space:]]*(set|update|delete|add)[[:space:]]*\('
  local args='\((([^()]|\([^()]*\))*)\)'
  local hits="\\b(document|collection)${args}${call}|\\.reference${call}"

  # Values that hold a reference: declared with the type (val, var or parameter), or assigned from document(…) or
  # collection(…).
  refs="$( { grep -oE '\b[A-Za-z_][A-Za-z0-9_]*[[:space:]]*:[[:space:]]*(com\.google\.firebase\.firestore\.)?(DocumentReference|CollectionReference)\b' <<<"$stmts" \
               | sed -E 's/[[:space:]]*:.*//'
             grep -oE '\b(val|var)[[:space:]]+[A-Za-z_][A-Za-z0-9_]*[[:space:]]*=[^=].*\b(document|collection)\(' <<<"$stmts" \
               | sed -E 's/^(val|var)[[:space:]]+([A-Za-z0-9_]+).*/\2/'
           } | sort -u | paste -sd'|' - )"
  [ -n "$refs" ] && hits="${hits}|\\b(${refs})${call}"

  grep -E $'^[0-9]+\t.*('"$hits"')' <<<"$stmts" \
    | sed -E 's/^([0-9]+)[[:space:]]+/\1: set, update, delete or add on a Firestore reference: /' || true
}

# Checks every app source file under $1; prints the offenders and returns 1 if there are any. $2… are allowlist
# entries ("path|reason").
scan() {
  local root="$1"; shift
  local allowed=$'\n' entry
  for entry in "$@"; do allowed+="${entry%%|*}"$'\n'; done
  local failed=0 rel found
  while IFS= read -r rel; do
    rel="${rel#./}"
    [[ "$rel" =~ $WRITE_LAYER ]] && continue
    [[ "$allowed" == *$'\n'"$rel"$'\n'* ]] && continue
    found="$(writes_in "$root/$rel")"
    if [ -n "$found" ]; then
      failed=1
      sed "s|^|$rel:|" <<<"$found" >&2
    fi
  done < <(cd "$root" && find . \( -name build -o -name .git -o -name .gradle -o -name node_modules \) -prune -o \
             -type f \( -name '*.kt' -o -name '*.java' \) -path '*/src/main/*' -print | sort)
  return "$failed"
}

self_test() {
  local tmp; tmp="$(mktemp -d)"
  trap 'rm -rf "$tmp"' RETURN
  local pkg='src/main/java/us/projectplanner/android' fails=0 n=0
  local head=$'package x\n\nimport com.google.firebase.firestore.FirebaseFirestore\n\nclass C(private val db: FirebaseFirestore) {\n'

  # Each case is its own tree: "expect|path|body".
  local cases=(
    "fail|app/$pkg/ui/Chained.kt|fun f(id: String) { db.collection(\"people\").document(id).set(mapOf(\"a\" to 1)) }"
    "fail|app/$pkg/ui/Added.kt|fun f() { db.collection(\"people\").add(mapOf(\"a\" to 1)) }"
    "fail|app/$pkg/ui/Split.kt|fun f(id: String) {
    db.collection(\"people\")
        .document(id)
        .update(\"a\", 1)
}"
    "fail|core/data/$pkg/data/Assigned.kt|fun f(path: String) {
    val ref = db.document(path)
    ref.delete()
}"
    "fail|core/data/$pkg/data/Typed.kt|fun f(target: com.google.firebase.firestore.DocumentReference) { target?.update(\"a\", 1) }"
    "fail|app/$pkg/ui/Snapshot.kt|fun f(s: com.google.firebase.firestore.DocumentSnapshot) { s.reference.update(\"a\", 1) }"
    "fail|app/$pkg/ui/Batch.kt|fun f() { val b = db.batch(); b.commit() }"
    "fail|app/$pkg/ui/Tx.kt|fun f() { db.runTransaction { } }"
    "fail|app/$pkg/ui/Stamp.kt|val at = com.google.firebase.firestore.FieldValue.serverTimestamp()"
    "fail|core/rulebook/$pkg/rulebook/Merge.kt|fun f(p: String) { db.document(p).set(mapOf<String, Any>(), com.google.firebase.firestore.SetOptions.merge()) }"
    "fail|core/data/src/main/java/us/projectplanner/android/data/writer/NotTheLayer.kt|fun f(p: String) { db.document(p).delete() }"
    "pass|app/$pkg/ui/Reads.kt|fun f(id: String) {
    val seen = HashSet<String>()
    db.collection(\"people\").document(id).get().addOnSuccessListener { seen.add(it.id) }
    db.collection(\"people\").addSnapshotListener { _, _ -> }
    java.io.File(id).delete(); store.set(id, 1); writer.update(id, mapOf(\"a\" to 1)); cache.document(id)
}"
    "pass|app/$pkg/ui/NotFirestore.kt|fun f(file: java.io.File, store: MutableMap<String, Int>, writer: W) { file.delete(); store.set(\"a\", 1); writer.update(\"a\", 1) }"
    "pass|app/$pkg/ui/Commented.kt|// db.document(p).set(x) is how a writer would do it; FieldValue too
fun f() = Unit"
    "pass|core/data/$pkg/data/write/Sink.kt|fun f(p: String) { db.document(p).set(mapOf(\"a\" to 1)); db.runTransaction { } }"
    "pass|app/src/test/java/us/projectplanner/android/ui/WritesInATest.kt|fun f(p: String) { db.document(p).delete() }"
    "pass|core/data/$pkg/data/Allowed.kt|fun f(p: String) { db.document(p).delete() }"
  )
  local c expect path body dir
  for c in "${cases[@]}"; do
    n=$((n + 1))
    expect="${c%%|*}"; c="${c#*|}"; path="${c%%|*}"; body="${c#*|}"
    dir="$tmp/$n"; mkdir -p "$dir/$(dirname "$path")"
    if [[ "$path" == */NotFirestore.kt ]]; then printf 'package x\n\n%s\n' "$body" >"$dir/$path"
    else printf '%s%s\n}\n' "$head" "$body" >"$dir/$path"; fi
    if scan "$dir" "core/data/$pkg/data/Allowed.kt|self-test entry" 2>/dev/null; then got=pass; else got=fail; fi
    if [ "$got" != "$expect" ]; then
      echo "self-test: $path should $expect but did $got" >&2
      fails=1
    fi
  done
  if [ "$fails" -ne 0 ]; then echo "check-write-path self-test failed." >&2; return 1; fi
  echo "check-write-path self-test: $n cases behave as expected."
}

if [ "${1:-}" = "--self-test" ]; then
  self_test
  exit $?
fi

if ! scan "$ROOT" ${ALLOW[@]+"${ALLOW[@]}"}; then
  echo "These files write to Firestore outside core/data/.../write/. Build the fields with the rulebook's write" >&2
  echo "builders and send them through FirestoreWriter (it adds writeMetadataFields(uid, 'android'))." >&2
  echo "A justified exception goes on ALLOW in scripts/check-write-path.sh with its reason." >&2
  exit 1
fi
echo "Firestore writes stay in core/data/.../write/."
