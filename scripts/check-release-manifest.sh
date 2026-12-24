#!/usr/bin/env bash
# Release manifest check (wave 8 slice 1). Run after `./gradlew assembleRelease`.
#
# Reads the app's merged release manifest (the app's own manifest plus every library's) and fails when:
#   - it asks for a permission that is not on the approved list below,
#   - it holds com.google.android.gms.permission.AD_ID (the Play Data safety answer is "no advertising ID", owner step O1),
#   - android:allowBackup is not "false", android:dataExtractionRules is missing, or android:fullBackupContent is set
#     to anything but an XML rules file (backups and device transfer are off: PLAY_DATA_SAFETY.md section 3),
#   - android:usesCleartextTraffic="true" or android:debuggable="true" is set,
#   - crash reports (firebase_crashlytics_collection_enabled) are not on.
#
# A new permission is added to APPROVED only in the PR that needs it, with its reason, and to the list in
# docs/release/RELEASE_GUIDE.md, section "Release checks in CI"
# (it changes the Play Data safety answers).
#
# Usage: bash scripts/check-release-manifest.sh [path/to/merged/AndroidManifest.xml]
set -euo pipefail

cd "$(dirname "$0")/.."

APP_ID="us.projectplanner.android"

# Permission → why it is there. Keep in step with docs/release/RELEASE_GUIDE.md, section "Release checks in CI".
APPROVED=(
  "android.permission.POST_NOTIFICATIONS"   # app: showing pushes on Android 13+ (wave 1 slice 6)
  "android.permission.RECEIVE_BOOT_COMPLETED" # app: the phone's own reminders are set again after a restart (A77); no prompt
  "android.permission.ACCESS_NETWORK_STATE" # core/data: the offline banner; also Firebase
  "android.permission.INTERNET"             # Firebase (Auth, Firestore, Storage, Messaging, App Check)
  "android.permission.WAKE_LOCK"            # Firebase Messaging: receiving a push while the phone sleeps
  "com.google.android.c2dm.permission.RECEIVE" # Firebase Messaging: receiving pushes
  "android.permission.USE_BIOMETRIC"        # androidx.biometric: app lock (A6)
  "android.permission.USE_FINGERPRINT"      # androidx.biometric: app lock on older phones (A6)
  "${APP_ID}.DYNAMIC_RECEIVER_NOT_EXPORTED_PERMISSION" # androidx.core: the app's own receivers, not other apps
  # Firebase Auth's reCAPTCHA library (com.google.android.recaptcha, pulled in by firebase-auth): its sign-in bot
  # check reads Google services settings. Kept rather than removed so sign-in behaves as Firebase ships it. Not a
  # runtime prompt and no user data (known issue #80).
  "com.google.android.providers.gsf.permission.READ_GSERVICES"
)
FORBIDDEN_AD_ID="com.google.android.gms.permission.AD_ID"

manifest="${1:-}"
if [[ -z "$manifest" ]]; then
  manifest="$(find app/build/intermediates -type f -name AndroidManifest.xml -path '*/merged_manifest/release/*' 2>/dev/null | sort | head -n 1 || true)"
fi
if [[ -z "$manifest" || ! -f "$manifest" ]]; then
  echo "check-release-manifest: no merged release manifest found. Run ./gradlew :app:assembleRelease first." >&2
  exit 1
fi
echo "Checking $manifest"
# The manifest merger's report says which library added each line (written by the same release build).
report="$(find app/build/outputs/logs -type f -name 'manifest-merger-release-report.txt' 2>/dev/null | head -n 1 || true)"
# Prints the library that added a permission, from the merger report, when there is one.
source_of() {
  [[ -n "$report" ]] || return 0
  grep -F -A2 "uses-permission#$1" "$report" | grep -E 'ADDED from|MERGED from' | sed 's/^/      /' | head -n 4 || true
}

# One line, so attributes split over several lines are still read together.
flat="$(tr '\n\r\t' '   ' < "$manifest")"

failed=0
fail() { echo "FAIL: $*" >&2; failed=1; }

permissions="$(grep -o '<uses-permission[^>]*>' <<<"$flat" | sed -n 's/.*android:name="\([^"]*\)".*/\1/p' | sort -u || true)"
echo "Permissions in the merged release manifest:"
if [[ -z "$permissions" ]]; then echo "  (none)"; fi
while IFS= read -r perm; do
  [[ -z "$perm" ]] && continue
  if [[ "$perm" == "$FORBIDDEN_AD_ID" ]]; then
    echo "  $perm  <- forbidden"
    source_of "$perm"
    fail "$perm is in the manifest. The Data safety answer says the app uses no advertising ID. Find the library that adds it and remove it (tools:node=\"remove\") or drop the library."
    continue
  fi
  ok=0
  for allowed in "${APPROVED[@]}"; do [[ "$perm" == "$allowed" ]] && ok=1; done
  if [[ $ok -eq 1 ]]; then
    echo "  $perm"
  else
    echo "  $perm  <- not approved"
    source_of "$perm"
    fail "$perm is not on the approved list in scripts/check-release-manifest.sh. Add it there (with its reason) only if the feature needs it, and update the release guide."
  fi
done <<<"$permissions"

application="$(grep -o '<application[^>]*>' <<<"$flat" | head -n 1 || true)"
if [[ -z "$application" ]]; then
  fail "no <application> element found."
else
  grep -q 'android:allowBackup="false"' <<<"$application" || fail 'android:allowBackup must be "false".'
  # Android 12+ ignores allowBackup for device transfer; these rules files exclude every domain from it.
  grep -q 'android:dataExtractionRules="@xml/' <<<"$application" \
    || fail "android:dataExtractionRules must name the rules file (res/xml/data_extraction_rules.xml) that excludes device transfer."
  if grep -q 'android:fullBackupContent=' <<<"$application" && ! grep -q 'android:fullBackupContent="@xml/' <<<"$application"; then
    fail "android:fullBackupContent must name a rules file (res/xml/backup_rules.xml), not true or false."
  fi
  if grep -q 'android:usesCleartextTraffic="true"' <<<"$application"; then fail "android:usesCleartextTraffic is true."; fi
  if grep -q 'android:debuggable="true"' <<<"$application"; then fail "android:debuggable is true in a release build."; fi
fi
# Crash reports are on in the release build (owner's request of 23 Dec 2026; PLAY_DATA_SAFETY.md "Crash logs").
if ! grep -qE 'android:name="firebase_crashlytics_collection_enabled"[[:space:]]+android:value="true"' <<<"$flat"; then
  fail "crash reports (firebase_crashlytics_collection_enabled) are not on in the release build."
fi

if [[ $failed -ne 0 ]]; then
  echo "check-release-manifest: failed." >&2
  exit 1
fi
echo "check-release-manifest: OK."
