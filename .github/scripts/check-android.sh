#!/usr/bin/env bash
set -euo pipefail

adb install -g previous/app-release.apk
adb shell am start -W -n com.lumio.gallery/.MainActivity
baseline=$(adb shell dumpsys package com.lumio.gallery)
grep -F 'versionName=0.6.4' <<<"$baseline"
data_identity() {
  grep -E '^[[:space:]]+(userId|dataDir|firstInstallTime)=' <<<"$1"
}
before=$(data_identity "$baseline")
grep -Fq 'firstInstallTime=' <<<"$before"

if adb shell getprop ro.product.cpu.abilist | grep -qw 'arm64-v8a'; then
  adb logcat -c
  adb install -r current/app-release.apk
  adb shell am start -W -n com.lumio.gallery/.MainActivity
  upgraded=$(adb shell dumpsys package com.lumio.gallery)
  grep -F 'versionName=0.6.5' <<<"$upgraded"
  test "$before" = "$(data_identity "$upgraded")"
  sleep 5
  adb shell pidof com.lumio.gallery
  adb logcat -d -s AndroidRuntime > "$RUNNER_TEMP/lumio-android-runtime.log"
  if grep -A 2 'FATAL EXCEPTION' "$RUNNER_TEMP/lumio-android-runtime.log" | grep -Fq 'Process: com.lumio.gallery,'; then
    exit 1
  fi
  echo 'In-place upgrade with the published ARM64 build passed'
else
  echo 'The emulator lacks ARM64 support for the exact in-place upgrade test' >&2
  exit 1
fi

# Only the disposable emulator app is removed before installing the instrumented debug build.
adb uninstall com.lumio.gallery
adb install -g debug/app-debug.apk
adb install debug/app-debug-androidTest.apk

device_pin=$(shuf -i 100000-999999 -n 1)
adb shell locksettings set-pin "$device_pin" >/dev/null
run_tests() {
  local report
  report=$(adb shell am instrument -w "$@" com.lumio.gallery.test/androidx.test.runner.AndroidJUnitRunner)
  printf '%s\n' "$report"
  grep -Eq 'OK \([0-9]+ tests?\)' <<<"$report"
}
adb shell cmd overlay enable-exclusive --category com.android.internal.systemui.navbar.gestural
run_tests
adb shell cmd overlay enable-exclusive --category com.android.internal.systemui.navbar.threebutton
run_tests -e class com.lumio.gallery.CollageInsetsTest
adb shell cmd overlay enable-exclusive --category com.android.internal.systemui.navbar.gestural
adb shell locksettings clear --old "$device_pin" >/dev/null
unset device_pin
run_tests -e screenOffIndex yes -e class com.lumio.gallery.ChargingIndexTest

adb reboot
timeout 150 adb wait-for-device
for attempt in {1..60}; do
  if [[ $(adb shell getprop sys.boot_completed | tr -d '\r') == 1 ]]; then break; fi
  sleep 2
done
adb shell input keyevent 82
run_tests -e verifyReboot yes -e class 'com.lumio.gallery.LocalStorageTest#assertPersistentVault'
