#!/bin/bash
# Once per container: installs the Android tools a build needs, from Google's own servers. Safe to run again.
# Changes nothing in the repository. Folders: ANDROID_HOME (default /opt/android-sdk).
set -euo pipefail
export ANDROID_HOME="${ANDROID_HOME:-/opt/android-sdk}"
SM="$ANDROID_HOME/cmdline-tools/latest/bin/sdkmanager"
if [ ! -x "$SM" ]; then
  tmp=$(mktemp -d)
  curl -sSfL --retry 4 -o "$tmp/tools.zip" https://dl.google.com/android/repository/commandlinetools-linux-11076708_latest.zip
  echo "2d2d50857e4eb553af5a6dc3ad507a17adf43d115264b1afc116f95c92e5e258  $tmp/tools.zip" | sha256sum -c - >/dev/null
  unzip -q "$tmp/tools.zip" -d "$tmp"
  mkdir -p "$ANDROID_HOME/cmdline-tools"
  mv "$tmp/cmdline-tools" "$ANDROID_HOME/cmdline-tools/latest"
  rm -rf "$tmp"
fi
yes 2>/dev/null | "$SM" --licenses >/dev/null 2>&1 || true
"$SM" --install "platforms;android-37.2" "build-tools;37.0.0" "build-tools;36.0.0" "platform-tools" >/dev/null
ls "$ANDROID_HOME/platforms" "$ANDROID_HOME/build-tools"
echo "setup: done"
