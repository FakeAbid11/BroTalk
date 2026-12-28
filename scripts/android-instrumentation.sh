#!/usr/bin/env bash
# The CI emulator is already running; retain visual diagnostics even after a failed assertion.
set +e
adb shell input keyevent KEYCODE_WAKEUP
adb shell wm dismiss-keyguard
adb shell input keyevent 82
adb shell svc power stayon true
adb shell settings put secure show_ime_with_hard_keyboard 1
if [[ "${ANDROID_TEST_API:-}" == 35 ]]; then
  # The Pixel 2 has a 1080 px display. Exercise a 360 dp wide phone on API 35.
  adb shell wm density 480 || exit 1
fi
adb shell mkdir -p /sdcard/Download/brotalk-ci
gradle -p apps/android connectedDebugAndroidTest --no-daemon
test_status=$?
screens=apps/android/app/build/reports/emulator-screenshots
mkdir -p "$screens"
adb pull /sdcard/Download/brotalk-ci/. "$screens/"
if (( test_status != 0 )); then exit "$test_status"; fi
for name in login registration friends conversation incoming call-noise-suppression share-options call-minimized settings-audio \
    call-landscape password-error-landscape-large-text failed-messages-landscape-large-text video-fit video-fill video-sharing; do
  if [[ ! -s "$screens/$name.png" ]]; then
    echo "::error::Missing Android preview $name.png"
    exit 1
  fi
done
