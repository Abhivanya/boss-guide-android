#!/usr/bin/env bash
# Builds the app and publishes it to the "apk" branch on GitHub, then prints the install link.
#
# Every APK it publishes UPDATES the app already on the phone (jobs, settings and sign-in kept):
#   - the package name is always com.abhivanya.bossguide (no ".debug" suffix),
#   - it is always signed with keystore/bossguide.keystore (checked below against the last APK),
#   - the version number always goes up (minutes since 2026-01-01).
#
# It also writes version.json next to the APK. The app's Settings -> Check for updates reads it,
# downloads the APK and opens Android's installer, which updates in place.
#
# Usage: scripts/publish-apk.sh            build, publish, push
#        scripts/publish-apk.sh --no-push  build and commit to the apk branch locally only
set -euo pipefail

ROOT="$(cd "$(dirname "$0")/.." && pwd)"
cd "$ROOT"
PUSH=1
[[ "${1:-}" == "--no-push" ]] && PUSH=0

KEYSTORE="$ROOT/keystore/bossguide.keystore"
APK_NAME="bossguide.apk"
BRANCH="apk"
REPO="$(sed -n 's/^UPDATE_REPO=//p' local.properties 2>/dev/null)"
REPO="${REPO:-Abhivanya/boss-guide-android}"
REPO_URL="https://github.com/$REPO"

git rev-parse --git-dir >/dev/null 2>&1 || { echo "This folder is not a git repository. Run: git init && git remote add origin git@github.com:$REPO.git" >&2; exit 1; }

SDK="$(sed -n 's/^sdk.dir=//p' local.properties)"
BUILD_TOOLS="$(ls -d "$SDK"/build-tools/* | sort -V | tail -1)"
APKSIGNER="$BUILD_TOOLS/apksigner"

# 1. The signing key. Created once from this computer's Android debug key if missing.
if [[ ! -f "$KEYSTORE" ]]; then
  for candidate in "${ANDROID_USER_HOME:-}/debug.keystore" "$HOME/.config/.android/debug.keystore" "$HOME/.android/debug.keystore"; do
    if [[ -f "$candidate" ]]; then
      mkdir -p "$(dirname "$KEYSTORE")"
      cp "$candidate" "$KEYSTORE"
      echo "Created $KEYSTORE from $candidate. Back this file up: without it, future builds can't update the installed app."
      break
    fi
  done
fi
[[ -f "$KEYSTORE" ]] || { echo "No signing key at $KEYSTORE and no Android debug key to copy." >&2; exit 1; }

# 2. Build.
./gradlew --quiet assembleRelease
APK="app/build/outputs/apk/release/app-release.apk"
META="app/build/outputs/apk/release/output-metadata.json"
VERSION="$(sed -n 's/.*"versionName": "\([^"]*\)".*/\1/p' "$META")"
CODE="$(sed -n 's/.*"versionCode": \([0-9]*\).*/\1/p' "$META")"
cert() { "$APKSIGNER" verify --print-certs "$1" | sed -n 's/^Signer #1 certificate SHA-256 digest: //p'; }
NEW_CERT="$(cert "$APK")"

# 3. Refuse to publish an APK that couldn't update the one already out there.
git fetch --quiet origin "$BRANCH" 2>/dev/null || true
PUBLISH_BRANCH="apk-publish-$$"
WORK="$(mktemp -d)"
trap 'git worktree remove --force "$WORK" 2>/dev/null || true; git branch -D "$PUBLISH_BRANCH" 2>/dev/null || true; rm -rf "$WORK"' EXIT
if git rev-parse --verify --quiet "origin/$BRANCH" >/dev/null; then
  git worktree add --quiet -B "$PUBLISH_BRANCH" "$WORK" "origin/$BRANCH"
  OLD_APK="$(ls "$WORK"/*.apk 2>/dev/null | head -1 || true)"
  if [[ -n "$OLD_APK" ]]; then
    OLD_CERT="$(cert "$OLD_APK")"
    if [[ "$OLD_CERT" != "$NEW_CERT" ]]; then
      echo "Signing key changed ($OLD_CERT -> $NEW_CERT)." >&2
      echo "Phones with the current app could not update; they'd have to uninstall it. Not publishing." >&2
      exit 1
    fi
  fi
else
  git worktree add --quiet --orphan -b "$PUBLISH_BRANCH" "$WORK"
fi

# 4. Publish under one fixed name, with the version file the in-app updater reads.
SOURCE="$(git rev-parse --abbrev-ref HEAD 2>/dev/null || echo local) @ $(git rev-parse --short HEAD 2>/dev/null || echo none)"
rm -f "$WORK"/*.apk
cp "$APK" "$WORK/$APK_NAME"
cat > "$WORK/version.json" <<JSON
{"versionCode": $CODE, "versionName": "$VERSION", "apk": "$APK_NAME", "publishedAt": "$(date -u +%Y-%m-%dT%H:%M:%SZ)"}
JSON
cat > "$WORK/README.md" <<MD
# Boss Guide Android builds

Download: [$APK_NAME]($APK_NAME), version $VERSION (built from $SOURCE).

Installing it over an earlier Boss Guide updates that app: jobs, settings and the Google sign-in are kept.
Inside the app: Settings -> About -> Check for updates.

The APK uses Google Play services authorization and contains no OAuth client secret.
MD
git -C "$WORK" add -A
git -C "$WORK" commit --quiet -m "Boss Guide $VERSION from $SOURCE"
if [[ $PUSH == 1 ]]; then
  git -C "$WORK" push --quiet origin "HEAD:refs/heads/$BRANCH"
else
  if [[ "$(git branch --show-current)" == "$BRANCH" ]]; then
    echo "Run the local-only publish from main/master so the apk branch can be updated." >&2
    exit 1
  fi
  git branch -f "$BRANCH" "$PUBLISH_BRANCH"
fi

echo
echo "Published Boss Guide $VERSION (signing key ${NEW_CERT:0:16}…)"
echo "Install link: $REPO_URL/raw/$BRANCH/$APK_NAME"
echo "Page:         $REPO_URL/tree/$BRANCH"
[[ $PUSH == 1 ]] || echo "(not pushed: run without --no-push to publish)"
