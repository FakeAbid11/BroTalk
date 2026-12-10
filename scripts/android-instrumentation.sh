#!/usr/bin/env bash
# The CI emulator is already running; retain visual diagnostics even after a failed assertion.
set +e
adb shell input keyevent KEYCODE_WAKEUP
adb shell wm dismiss-keyguard
adb shell input keyevent 82
adb shell svc power stayon true
adb shell mkdir -p /sdcard/Download/brotalk-ci
gradle -p apps/android connectedDebugAndroidTest --no-daemon
test_status=$?
mkdir -p apps/android/app/build/reports/emulator-screenshots
adb pull /sdcard/Download/brotalk-ci/. apps/android/app/build/reports/emulator-screenshots/
exit "$test_status"
