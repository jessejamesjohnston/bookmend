#!/usr/bin/env bash
# Copy the README's screenshots from the screenshot tests into docs/images.
#
#   scripts/readme-images.sh
#
# The images are rendered by the JVM tests (ScreensTest, WriteScreensTest, LargeScreenTest,
# FirstScreenFitsTest, SettingsTest) in the app's own colors, with models named as in Google's
# public catalog and invented drives, so they carry no device name, account or notification. Run the tests first, then this script, whenever a visible string or layout
# changes.
set -euo pipefail
REPO="$(cd "$(dirname "$0")/.." && pwd)"
FROM="$REPO/android/app/build/outputs/roborazzi"
TO="$REPO/docs/images"
[[ -d "$FROM" ]] || { echo "no renders in $FROM: run ./gradlew testDebugUnitTest in android/ first" >&2; exit 1; }
# published name : rendered name
for pair in welcome:welcome versions:versions confirm:confirm flashing:flashing ready:ready \
            drives:drives welcome-dark:welcome-dark about:about wide:wide-models laptop:fit-1280x800; do
    src="$FROM/${pair#*:}.png"
    [[ -f "$src" ]] || { echo "missing render $src" >&2; exit 1; }
    cp "$src" "$TO/${pair%%:*}.png"
done
echo "copied $(ls "$TO" | wc -l | tr -d ' ') images into docs/images"
