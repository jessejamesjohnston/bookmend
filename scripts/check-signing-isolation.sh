#!/usr/bin/env bash
# Checks that only a release build that signs opens the keystore properties file. It points the
# build at a decoy file nobody may read (mode 000): debug builds, a unit test run, lint and a
# debug-signed release build must succeed without opening it, and a signing release build must
# try to open it and fail.
#
#   scripts/check-signing-isolation.sh
set -euo pipefail
REPO="$(cd "$(dirname "$0")/.." && pwd)"
WORK="$(mktemp -d)"
trap 'chmod 600 "$WORK/decoy.properties" 2>/dev/null; rm -rf "$WORK"' EXIT
printf 'storeFile=/nonexistent\n' > "$WORK/decoy.properties"
chmod 000 "$WORK/decoy.properties"
DECOY="-PbookmendKeystoreProperties=$WORK/decoy.properties"
cd "$REPO/android"
gradle() { env -u BOOKMEND_KEYSTORE_PATH ./gradlew --no-daemon -q "$DECOY" "$@"; }
for tasks in "assembleDebug" "testDebugUnitTest --tests *StringStyleTest*" "lintDebug" "assembleRelease -PdebugSignRelease"; do
    # shellcheck disable=SC2086
    gradle $tasks >/dev/null 2>&1 || { echo "FAIL: '$tasks' failed: it opened the keystore properties file" >&2; exit 1; }
    echo "ok: $tasks did not open it"
done
if gradle assembleRelease >/dev/null 2>&1; then
    echo "FAIL: a signing release build did not open the keystore properties file" >&2; exit 1
fi
echo "ok: a signing release build opens it"
