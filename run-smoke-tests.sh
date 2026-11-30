#!/usr/bin/env bash
#
# Runs instrumented tests on the ADB-connected physical device.
#
# Gradle's connectedAndroidTest is deliberately not used here: on AGP 9.4.1 the
# UTP runner reports "There were failing tests" even when every test case passes
# (the XML reports 0 failures), so its exit status cannot be trusted. Driving
# `adb shell am instrument` directly gives the real pass/fail result.
#
# Usage:
#   ./run-smoke-tests.sh [--module music|shared] [test-class[,test-class]]
#
#   --module music  (default) builds and installs the app plus its androidTest
#                   APK, then runs the launch-path smoke suite and the player
#                   dismiss regression test (comma-separated classes).
#   --module shared builds the shared module's self-instrumenting test APK and
#                   runs it (default class: AlphabetIndexInstrumentedTest)
#                   without touching the installed app.
#
# Requires JAVA_HOME to point at a JDK 21 runtime (any 17+ works for Gradle, but
# the project compiles to 21).

set -euo pipefail

cd "$(dirname "$0")"

MODULE=music
TEST_CLASS=""
while [ $# -gt 0 ]; do
    case "$1" in
        --module | -m)
            MODULE="${2:?--module needs a value}"
            shift 2
            ;;
        *)
            TEST_CLASS="$1"
            shift
            ;;
    esac
done

case "$MODULE" in
    music)
        TEST_CLASS="${TEST_CLASS:-app.simple.felicity.MainActivitySmokeTest,app.simple.felicity.PlayerDismissRegressionTest}"
        GRADLE_TASKS=(":music:assembleFossDebug" ":music:assembleFossDebugAndroidTest")
        APP_APK=music/build/outputs/apk/foss/debug/music-foss-debug.apk
        TEST_APK=music/build/outputs/apk/androidTest/foss/debug/music-foss-debug-androidTest.apk
        TEST_PACKAGE=app.simple.felicity.test
        INSTALL_APP=1
        ;;
    shared)
        TEST_CLASS="${TEST_CLASS:-app.simple.felicity.shared.utils.AlphabetIndexInstrumentedTest}"
        GRADLE_TASKS=(":shared:assembleDebugAndroidTest")
        APP_APK=""
        TEST_APK=shared/build/outputs/apk/androidTest/debug/shared-debug-androidTest.apk
        TEST_PACKAGE=app.simple.felicity.shared.test
        INSTALL_APP=0
        ;;
    *)
        echo "Unsupported module: $MODULE (expected music|shared)." >&2
        exit 1
        ;;
esac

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

./gradlew "${GRADLE_TASKS[@]}" --init-script "$INIT_SCRIPT" --no-configuration-cache -q

if [ "$INSTALL_APP" = 1 ]; then
    adb install -r -t -g "$APP_APK" >/dev/null
fi
adb install -r -t -g "$TEST_APK" >/dev/null

if [ "$INSTALL_APP" = 1 ]; then
    # A previous crash leaves a saved crash timestamp in preferences; on next launch
    # CrashReporter launches CrashReporterActivity on top, which stops every activity
    # the tests try to launch (ActivityScenario then times out waiting for RESUMED).
    # Force-stop the app and drop the crash record so each run starts clean.
    adb shell am force-stop app.simple.felicity >/dev/null 2>&1 || true
    MSYS2_ARG_CONV_EXCL='*' adb shell run-as app.simple.felicity \
        rm -f shared_prefs/Preferences.xml shared_prefs/Preferences.xml.bak >/dev/null 2>&1 || true
fi

# MSYS2_ARG_CONV_EXCL stops Git Bash from rewriting /sdcard paths; ignored elsewhere.
OUTPUT="$(MSYS2_ARG_CONV_EXCL='*' adb shell am instrument -w -r \
    -e class "$TEST_CLASS" \
    "$TEST_PACKAGE/androidx.test.runner.AndroidJUnitRunner")"
echo "$OUTPUT"

if echo "$OUTPUT" | grep -q "^OK ("; then
    exit 0
fi
exit 1
