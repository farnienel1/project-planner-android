#!/usr/bin/env bash
# Every Firestore write goes through the write layer (D7 §3, AGENTS.md Rule 0: "Writes use the rulebook's write
# builders plus writeMetadataFields(uid, 'android')"). The write layer is core/data/.../write/ (FirestoreWriter,
# FirestoreWriteSink): it adds the metadata, keeps writes partial and applies syncWriteAllowed and the bounded waits.
# A screen, view model or repository that writes to Firestore itself skips all of that.
#
# What is scanned: every Kotlin and Java file in every module's shipped source sets (src/main, src/debug,
# src/release, flavours …); src/test*, src/androidTest* and src/testFixtures* are not. Comments and string literals
# are blanked first, so a write mentioned in either doesn't count; a call split over lines reads as one.
#
# What counts as a write. Keyed on Firestore, not on method names alone:
#   In a file that uses the Firestore SDK (an import of, or a fully qualified reference to,
#   com.google.firebase.firestore):
#   - the write-only types WriteBatch, Transaction, FieldValue, SetOptions, and DocumentReference::set-style references;
#   - .runTransaction, .runBatch, .batch();
#   - set / update / delete / add on a snapshot's .reference.
#   In any file:
#   - set / update / delete / add (after ".", "?." or "!!.") on a reference: chained on document(…) or collection(…);
#     on a name declared with the type DocumentReference / CollectionReference (val, var, parameter, Java declaration);
#     on a val or var assigned from …document(…) / …collection(…) (with "=", "by lazy {" or "get() ="); or on a call
#     to a fun that returns that type or is "= …document(…)" / "= …collection(…)";
#   - the same reference handed to let / also / run / apply / takeIf / takeUnless, or with(…), whose block calls
#     set / update / delete / add on it.
# So File.delete(), a store's set(…), writer.update(…) or a HashSet's add(…) stay allowed, and a file that only reads
# Firestore (queries, listeners, snapshots) passes.
#
# Limits [Likely] (review still matters; this catches the common shapes, not every one):
#   - A reference whose type is only inferred and that comes from elsewhere (val ref = repo.docRef(id); ref.delete())
#     is not seen, in any file. A file with no Firestore import is only checked through the shapes above.
#   - Method references other than DocumentReference::set and the like (ref.let(::wipe)), references kept in
#     collections or passed as Any, and calls made inside a Kotlin string template are not seen.
#   - A runTransaction / batch called without a dot (inside with(db) { … }) is not seen.
#   - Nested parentheses and braces are matched to any depth, but a write must sit directly on the reference or in
#     the scope block's own receiver or parameter; a block that renames it again is not followed.
#   - False positives: an app type named Transaction, FieldValue, SetOptions or WriteBatch in a file that uses
#     Firestore; an app function named document(…) or collection(…) whose result has set / update / delete / add; a
#     " .set(" with a space before the dot inside run / apply / with on a reference. A char or string literal the
#     blanker misreads (a quote inside "${…}") can hide or expose code after it.
#   - Java is covered by the same chained and declared-type shapes only (no Java-specific idioms).
#
# iOS twin (nearest): RulebookBypassGuardTests, the ratchet that fails a file deciding a rule itself.
#
#   bash scripts/check-write-path.sh              check the repo
#   bash scripts/check-write-path.sh --self-test  prove each kind of write is caught and each non-write passes
set -euo pipefail
ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
if ! command -v perl >/dev/null 2>&1; then
  echo "check-write-path: perl is not installed, so no file can be checked. Install perl and run it again." >&2
  exit 2
fi

# The only place Firestore writes may live.
WRITE_LAYER='^core/data/src/main/(java|kotlin)/(.+/)?write/'

# Files outside the write layer that may write to Firestore, each with its reason ("path|reason"). Keep it short:
# a new entry needs a reason a reviewer can challenge and, unless it is test plumbing, a known-issues row.
ALLOW=(
)

# Prints "line: reason: code" for every Firestore write in one file; nothing if it has none.
read -r -d '' DETECT <<'PERL' || true
use strict; use warnings;
my $file = shift;
open my $fh, '<', $file or die "$file: $!";
my $src = do { local $/; <$fh> };
close $fh;
my @lines = split /\n/, $src, -1;
my $java = $file =~ /\.java$/;

# Blank comments and string / char literals, keeping every newline so offsets give line numbers.
(my $s = $src) =~ s{(//[^\n]*|/\*.*?\*/|"""(?:.|\n)*?"""|"(?:\\.|[^"\\\n])*"|'(?:\\.|[^'\\\n])*')}{
  my $m = $1; $m =~ s/[^\n]/ /g; $m }gse;
my $fs = $s =~ /com\.google\.firebase\.firestore/;

my $DEF = '(?(DEFINE)(?<p>\((?:[^()]++|(?&p))*\))(?<b>\{(?:[^{}]++|(?&b))*\}))';
my $CALL = '\s*(?:\?|!!)?\.\s*(?:set|update|delete|add)\s*\(';
my $TYPE = '(?:com\.google\.firebase\.firestore\.)?(?:DocumentReference|CollectionReference)\b';
my $RECV = '(?:[\w?!.\s]|(?&p))*?\b(?:document|collection)\s*\(';

my (%names, %funs);
$names{$1} = 1 while $s =~ /\b(\w+)\s*:\s*$TYPE/g;
$names{$1} = 1 while $s =~ /\b(?:val|var)\s+(\w+)\s*(?::[^=\n{]*)?(?:=|\bby\s+lazy\s*\{|\bget\s*\(\s*\)\s*=)\s*$RECV$DEF/g;
$funs{$1} = 1 while $s =~ /\bfun\s+(?:<[^>]*>\s*)?(?:\w+\.)*(\w+)\s*(?&p)\s*(?::\s*$TYPE|(?::[^=\n{]*)?=\s*$RECV)$DEF/g;
if ($java) { while ($s =~ /\b(?:DocumentReference|CollectionReference)[ \t]+(\w+)\b/g) { $names{$1} = 1; $funs{$1} = 1 } }
my $N = join '|', sort keys %names;
my $F = join '|', sort keys %funs;

my @ref = ('\b(?:document|collection)\s*(?&p)');
push @ref, '\.\s*reference\b' if $fs;
push @ref, "\\b(?:$N)\\b(?!\\s*\\()" if $N ne '';
push @ref, "\\b(?:$F)\\s*(?&p)" if $F ne '';
my $REF = '(?:' . join('|', @ref) . ')';

my %seen;
sub report {
  my ($at, $why) = @_;
  my $line = (substr($s, 0, $at) =~ tr/\n//) + 1;
  return if $seen{"$line $why"}++;
  (my $code = $lines[$line - 1]) =~ s/^\s+|\s+$//g;
  print "$line: $why: $code\n";
}
sub each_match { my ($re, $why) = @_; while ($s =~ /$re/g) { report($-[0], $why) } }

if ($fs) {
  each_match(qr/\b(?:WriteBatch|Transaction|FieldValue|SetOptions)\b/, 'write-only Firestore type');
  each_match(qr/\b(?:DocumentReference|CollectionReference)\s*::\s*(?:set|update|delete|add)\b/, 'write-only Firestore type');
  each_match(qr/\.\s*(?:runTransaction|runBatch)\b|\.\s*batch\s*\(\s*\)/, 'Firestore batch or transaction');
}
each_match(qr/$REF$CALL$DEF/, 'set, update, delete or add on a Firestore reference');

# A reference handed to a scope function whose block writes to it.
my $WRITE = '(?:set|update|delete|add)\s*\(';
while ($s =~ /$REF\s*(?:\?|!!)?\.\s*(let|also|run|apply|takeIf|takeUnless)\s*((?&b))$DEF/g) {
  my ($at, $kind, $block) = ($-[0], $1, $2);
  my $param = $block =~ /^\{\s*(\w+)\s*->/ ? $1 : 'it';
  my $hit = $kind =~ /^(?:run|apply)$/
    ? $block =~ /(?:(?<![\w.])|\bthis\s*(?:\?|!!)?\.\s*)$WRITE/
    : $block =~ /\b$param\s*(?:\?|!!)?\.\s*$WRITE/;
  report($at, 'set, update, delete or add on a Firestore reference') if $hit;
}
while ($s =~ /\bwith\s*\(\s*(?:[\w?!.]|(?&p))*?$REF\s*\)\s*((?&b))$DEF/g) {
  my ($at, $block) = ($-[0], $1);
  report($at, 'set, update, delete or add on a Firestore reference')
    if $block =~ /(?:(?<![\w.])|\bthis\s*(?:\?|!!)?\.\s*)$WRITE/;
}
PERL

writes_in() { perl -e "$DETECT" "$1"; }

# Checks every shipped source file under $1; prints the offenders and returns 1 if there are any. $2… are
# allowlist entries ("path|reason").
scan() {
  local root="$1"; shift
  local allowed=$'\n' entry
  for entry in "$@"; do allowed+="${entry%%|*}"$'\n'; done
  local failed=0 rel set found
  while IFS= read -r rel; do
    rel="${rel#./}"
    set="${rel#*/src/}"; set="${set%%/*}"
    case "$set" in test*|androidTest*|testFixtures*) continue ;; esac
    [[ "$rel" =~ $WRITE_LAYER ]] && continue
    [[ "$allowed" == *$'\n'"$rel"$'\n'* ]] && continue
    found="$(writes_in "$root/$rel")" || { echo "$rel: couldn't check this file (perl failed); not passing it." >&2; failed=1; continue; }
    if [ -n "$found" ]; then
      failed=1
      sed "s|^|$rel:|" <<<"$found" >&2
    fi
  done < <(cd "$root" && find . \( -name build -o -name .git -o -name .gradle -o -name node_modules \) -prune -o \
             -type f \( -name '*.kt' -o -name '*.java' \) -path '*/src/*' -print | sort)
  return "$failed"
}

self_test() {
  local tmp; tmp="$(mktemp -d)"
  trap 'rm -rf "$tmp"' RETURN
  local pkg='src/main/java/us/projectplanner/android' fails=0 n=0
  local head=$'package x\n\nimport com.google.firebase.firestore.FirebaseFirestore\n\nclass C(private val db: FirebaseFirestore) {\n'

  # Each case is its own tree: "expect|kind|path|body". kind "fs": the body goes inside a class that imports
  # Firestore; "raw": the body is the whole file.
  local cases=(
    "fail|fs|app/$pkg/ui/Chained.kt|fun f(id: String) { db.collection(\"people\").document(id).set(mapOf(\"a\" to 1)) }"
    "fail|fs|app/$pkg/ui/Added.kt|fun f() { db.collection(\"people\").add(mapOf(\"a\" to 1)) }"
    "fail|fs|app/$pkg/ui/Split.kt|fun f(id: String) {
    db.collection(\"people\")
        .document(id)
        .update(\"a\", 1)
}"
    "fail|fs|app/$pkg/ui/SplitArgs.kt|fun f(p: String) {
    db.document(
        p
    ).set(mapOf(\"a\" to 1))
}"
    "fail|fs|app/$pkg/ui/Nested.kt|fun f(a: String) { db.document(path(a(b(a)))).set(mapOf(\"a\" to 1)) }"
    "fail|fs|core/data/$pkg/data/Assigned.kt|fun f(path: String) {
    val ref = db.document(path)
    ref.delete()
}"
    "fail|fs|core/data/$pkg/data/Bang.kt|fun f(path: String) {
    var ref: com.google.firebase.firestore.DocumentReference? = null
    ref!!.set(mapOf(\"a\" to 1))
}"
    "fail|fs|core/data/$pkg/data/Typed.kt|fun f(target: com.google.firebase.firestore.DocumentReference) { target?.update(\"a\", 1) }"
    "fail|fs|app/$pkg/ui/Lazy.kt|private val people by lazy {
    db.collection(\"people\")
}
fun f() { people.add(mapOf(\"a\" to 1)) }"
    "fail|fs|app/$pkg/ui/Getter.kt|private val people
    get() = db.collection(\"people\")
fun f() { people.add(mapOf(\"a\" to 1)) }"
    "fail|fs|app/$pkg/ui/Fun.kt|private fun person(id: String) = db.collection(\"people\").document(id)
fun f(id: String) { person(id).set(mapOf(\"a\" to 1)) }"
    "fail|fs|app/$pkg/ui/Let.kt|fun f(id: String) { db.document(id).let { it.delete() } }"
    "fail|fs|app/$pkg/ui/LetNamed.kt|fun f(id: String) { db.document(id).also { doc -> doc.update(\"a\", 1) } }"
    "fail|fs|app/$pkg/ui/Apply.kt|fun f(id: String) { db.document(id).apply { set(mapOf(\"a\" to 1)) } }"
    "fail|fs|app/$pkg/ui/With.kt|fun f(id: String) { with(db.document(id)) { delete() } }"
    "fail|fs|app/$pkg/ui/Snapshot.kt|fun f(s: com.google.firebase.firestore.DocumentSnapshot) { s.reference.update(\"a\", 1) }"
    "fail|fs|app/$pkg/ui/Batch.kt|fun f() { val b = db.batch(); b.commit() }"
    "fail|fs|app/$pkg/ui/Tx.kt|fun f() { db.runTransaction { } }"
    "fail|fs|app/$pkg/ui/Stamp.kt|val at = com.google.firebase.firestore.FieldValue.serverTimestamp()"
    "fail|fs|core/rulebook/$pkg/rulebook/Merge.kt|fun f(p: String) { db.document(p).set(mapOf<String, Any>(), com.google.firebase.firestore.SetOptions.merge()) }"
    "fail|fs|core/data/src/main/java/us/projectplanner/android/data/writer/NotTheLayer.kt|fun f(p: String) { db.document(p).delete() }"
    "fail|fs|app/src/release/java/us/projectplanner/android/ReleaseOnly.kt|fun f(p: String) { db.document(p).delete() }"
    "fail|raw|app/$pkg/ui/NoImportChain.kt|package x
class C(private val db: Db) { fun f(id: String) { db.collection(\"people\").document(id).delete() } }"
    "fail|raw|app/$pkg/ui/NoImportAssigned.kt|package x
class C(private val repo: Repo) { fun f(id: String) { val ref = repo.firestore.document(id); ref.delete() } }"
    "fail|raw|app/$pkg/ui/JavaWrite.java|package x;
import com.google.firebase.firestore.DocumentReference;
class C { void f(DocumentReference ref) { ref.delete(); } }"
    "pass|fs|app/$pkg/ui/Reads.kt|fun f(id: String) {
    val seen = HashSet<String>()
    db.collection(\"people\").document(id).get().addOnSuccessListener { seen.add(it.id) }
    db.collection(\"people\").addSnapshotListener { _, _ -> }
    java.io.File(id).delete(); store.set(id, 1); writer.update(id, mapOf(\"a\" to 1)); cache.document(id)
    db.document(id).let { it.get() }.addOnSuccessListener { seen.add(it.id) }
}"
    "pass|raw|app/$pkg/ui/NotFirestore.kt|package x
fun f(file: java.io.File, store: MutableMap<String, Int>, writer: W) { file.delete(); store.set(\"a\", 1); writer.update(\"a\", 1) }"
    "pass|fs|app/$pkg/ui/Commented.kt|// db.document(p).set(x) is how a writer would do it; FieldValue too
/* db.runTransaction { } */
val hint = \"db.document(p).delete() and a Transaction\"
fun f() = Unit"
    "pass|fs|core/data/$pkg/data/write/Sink.kt|fun f(p: String) { db.document(p).set(mapOf(\"a\" to 1)); db.runTransaction { } }"
    "pass|fs|app/src/test/java/us/projectplanner/android/ui/WritesInATest.kt|fun f(p: String) { db.document(p).delete() }"
    "pass|fs|app/src/androidTestDebug/java/us/projectplanner/android/ui/WritesInATest.kt|fun f(p: String) { db.document(p).delete() }"
    "pass|fs|core/data/$pkg/data/Allowed.kt|fun f(p: String) { db.document(p).delete() }"
  )
  local c expect kind path body dir got
  for c in "${cases[@]}"; do
    n=$((n + 1))
    expect="${c%%|*}"; c="${c#*|}"; kind="${c%%|*}"; c="${c#*|}"; path="${c%%|*}"; body="${c#*|}"
    dir="$tmp/$n"; mkdir -p "$dir/$(dirname "$path")"
    if [ "$kind" = raw ]; then printf '%s\n' "$body" >"$dir/$path"
    else printf '%s%s\n}\n' "$head" "$body" >"$dir/$path"; fi
    if scan "$dir" "core/data/$pkg/data/Allowed.kt|self-test entry" 2>/dev/null; then got=pass; else got=fail; fi
    if [ "$got" != "$expect" ]; then
      echo "self-test: $path should $expect but did $got" >&2
      fails=1
    fi
  done
  # A file the matcher can't check must fail the run, never pass it.
  n=$((n + 1))
  dir="$tmp/$n"; mkdir -p "$dir/app/$pkg"; printf 'package x\n' >"$dir/app/$pkg/Fine.kt"
  if ( writes_in() { return 2; }; scan "$dir" ) 2>/dev/null; then
    echo "self-test: a file perl couldn't check passed" >&2
    fails=1
  fi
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
