#!/usr/bin/env bash
# Builds and installs on a phone connected with USB (or adb over Wi-Fi).
# "adb install -r" replaces the installed app: jobs, settings and the Google sign-in are kept,
# because the package name and signing key never change and the version always goes up.
set -euo pipefail
ROOT="$(cd "$(dirname "$0")/.." && pwd)"
cd "$ROOT"
ADB="$(command -v adb || true)"
if [[ -z "$ADB" ]]; then
  SDK="$(sed -n 's/^sdk.dir=//p' local.properties 2>/dev/null)"
  ADB="${SDK:-$HOME/Android/Sdk}/platform-tools/adb"
fi
[[ -x "$ADB" ]] || { echo "adb not found. Install Android platform-tools." >&2; exit 1; }
"$ADB" get-state >/dev/null 2>&1 || { echo "No phone connected. Plug it in with USB debugging on, then run again." >&2; exit 1; }
# Default: the small, shrunk release build (~2 MB). "--debug" builds faster while developing.
# Both are signed with the same key, so either one updates the other.
if [[ "${1:-}" == "--debug" ]]; then
  ./gradlew --quiet assembleDebug
  APK=app/build/outputs/apk/debug/app-debug.apk
else
  ./gradlew --quiet assembleRelease
  APK=app/build/outputs/apk/release/app-release.apk
fi
"$ADB" install -r "$APK"
"$ADB" shell monkey -p com.abhivanya.bossguide -c android.intent.category.LAUNCHER 1 >/dev/null 2>&1 || true
echo "Updated Boss Guide on the phone."
