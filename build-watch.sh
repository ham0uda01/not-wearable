#!/usr/bin/env bash
# Tests and builds the watch app on a Mac, and saves it as NotWearable.apk in this folder.
# Signed with KEYSTORE_PATH if you set it, else with this Mac's Android debug key. Keep a copy of the
# key: an update signed with another one can't be installed over this app.
set -euo pipefail
cd -- "$(dirname -- "$0")"

export JAVA_HOME="${JAVA_HOME_FOR_BUILD:-/Applications/Android Studio.app/Contents/jbr/Contents/Home}"
export ANDROID_HOME="${ANDROID_HOME:-$HOME/Library/Android/sdk}"
[[ -x "$JAVA_HOME/bin/java" ]] || { echo 'Install Android Studio first.' >&2; exit 1; }

VERSION_NAME="$(sed -nE 's/.*MARKETING_VERSION: "(.+)".*/\1/p' ios/project.yml | tr -d '\r')"
IFS=. read -r major minor patch <<< "$VERSION_NAME"
export VERSION_NAME VERSION_CODE=$((major * 10000 + minor * 100 + patch))

if [[ -z "${KEYSTORE_PATH:-}" ]]; then
    export KEYSTORE_PATH="$HOME/.android/debug.keystore"
    export KEYSTORE_PASSWORD=android KEY_ALIAS=androiddebugkey KEY_PASSWORD=android
fi
[[ -f "$KEYSTORE_PATH" ]] || { echo "The signing key is missing: $KEYSTORE_PATH" >&2; exit 1; }

./gradlew testDebugUnitTest assembleRelease --console=plain
cp app/build/outputs/apk/release/app-release.apk NotWearable.apk
echo "Built NotWearable.apk $VERSION_NAME. Install it with ./install-watch.sh."
