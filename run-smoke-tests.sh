#!/usr/bin/env bash
#
# Runs the instrumented smoke tests on the ADB-connected physical device.
#
# Gradle's connectedAndroidTest is deliberately not used here: on AGP 9.4.1 the
# UTP runner reports "There were failing tests" even when every test case passes
# (the XML reports 0 failures), so its exit status cannot be trusted. Driving
# `adb shell am instrument` directly gives the real pass/fail result.
#
# Usage:
#   ./run-smoke-tests.sh [test-class]
#
# Defaults to the launch-path smoke suite. Requires JAVA_HOME to point at a
# JDK 21 runtime (any 17+ works for Gradle, but the project compiles to 21).

set -euo pipefail

cd "$(dirname "$0")"

CLASS="${1:-app.simple.felicity.MainActivitySmokeTest}"

JAVA_BIN="${JAVA_HOME:+$JAVA_HOME/bin/}java"
JAVA_MAJOR="$("$JAVA_BIN" -version 2>&1 | sed -n 's/.*version "\([0-9]*\).*/\1/p' | head -1)"
if [ -z "$JAVA_MAJOR" ] || [ "$JAVA_MAJOR" -lt 17 ]; then
    echo "Gradle needs JDK 17+; point JAVA_HOME at a modern JDK." >&2
    exit 1
fi

if ! adb get-state >/dev/null 2>&1; then
    echo "No ADB device connected." >&2
    exit 1
fi

# A locked screen stops the activity under test and ActivityScenario then times out
# waiting for RESUMED, which is how this suite silently failed when the device locked
# mid-run. Wake it and keep the screen on; restore the timeout on exit.
ORIGINAL_TIMEOUT="$(adb shell settings get system screen_off_timeout | tr -d '\r')"
restore_screen() {
    if echo "$ORIGINAL_TIMEOUT" | grep -qE '^[0-9]+$'; then
        adb shell settings put system screen_off_timeout "$ORIGINAL_TIMEOUT" >/dev/null 2>&1 || true
    fi
    adb shell svc power stayon false >/dev/null 2>&1 || true
}
trap restore_screen EXIT

adb shell input keyevent KEYCODE_WAKEUP >/dev/null 2>&1 || true
adb shell wm dismiss-keyguard >/dev/null 2>&1 || true
adb shell svc power stayon true >/dev/null 2>&1 || true
adb shell settings put system screen_off_timeout 1800000 >/dev/null 2>&1 || true

ABI="$(adb shell getprop ro.product.cpu.abi | tr -d '\r')"
case "$ABI" in
    arm64-v8a) INIT_SCRIPT=.github/init-scripts/abi-arm64-v8a.gradle ;;
    x86_64) INIT_SCRIPT=.github/init-scripts/abi-x86_64.gradle ;;
    *) echo "Unsupported device ABI: $ABI (foss builds ship arm64-v8a and x86_64 only)." >&2; exit 1 ;;
esac

APP_APK=music/build/outputs/apk/foss/debug/music-foss-debug.apk
TEST_APK=music/build/outputs/apk/androidTest/foss/debug/music-foss-debug-androidTest.apk

./gradlew :music:assembleFossDebug :music:assembleFossDebugAndroidTest \
    --init-script "$INIT_SCRIPT" --no-configuration-cache -q

adb install -r -t -g "$APP_APK" >/dev/null
adb install -r -t -g "$TEST_APK" >/dev/null

# A previous crash leaves a saved crash timestamp in preferences; on next launch
# CrashReporter launches CrashReporterActivity on top, which stops every activity
# the tests try to launch (ActivityScenario then times out waiting for RESUMED).
# Force-stop the app and drop the crash record so each run starts clean.
adb shell am force-stop app.simple.felicity >/dev/null 2>&1 || true
MSYS2_ARG_CONV_EXCL='*' adb shell run-as app.simple.felicity \
    rm -f shared_prefs/Preferences.xml shared_prefs/Preferences.xml.bak >/dev/null 2>&1 || true

# MSYS2_ARG_CONV_EXCL stops Git Bash from rewriting /sdcard paths; ignored elsewhere.
OUTPUT="$(MSYS2_ARG_CONV_EXCL='*' adb shell am instrument -w -r \
    -e class "$CLASS" \
    app.simple.felicity.test/androidx.test.runner.AndroidJUnitRunner)"
echo "$OUTPUT"

if echo "$OUTPUT" | grep -q "^OK ("; then
    exit 0
fi
exit 1
