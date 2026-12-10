#!/usr/bin/env bash
# The CI emulator is already running; retain visual diagnostics even after a failed assertion.
set +e
gradle -p apps/android connectedDebugAndroidTest --no-daemon
test_status=$?
mkdir -p apps/android/app/build/reports/emulator-screenshots
adb pull /sdcard/Android/data/com.fakeabid11.brotalk/files/screenshots/. apps/android/app/build/reports/emulator-screenshots/
exit "$test_status"
