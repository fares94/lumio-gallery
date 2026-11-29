#!/usr/bin/env bash
set -euo pipefail

run_tests() {
  local report
  report=$(adb shell am instrument -w -e class "$1" com.lumio.gallery.test/androidx.test.runner.AndroidJUnitRunner)
  printf '%s\n' "$report"
  grep -Eq 'OK \([0-9]+ tests?\)' <<<"$report"
}

if [[ "$(adb shell getprop ro.build.version.sdk | tr -d '\r')" == 30 ]]; then
  adb install -g debug/app-debug.apk
  adb install debug/app-debug-androidTest.apk
  run_tests com.lumio.gallery.MenuSettingsTest
  exit
fi

dump_ui() {
  adb shell uiautomator dump /sdcard/lumio-test-ui.xml >/dev/null
  adb exec-out cat /sdcard/lumio-test-ui.xml
}

find_setting() {
  python3 -c '
import re, sys, xml.etree.ElementTree as ET
label, attribute = sys.argv[1:]
root = ET.fromstring(sys.stdin.read())
parents = {node: parent for parent in root.iter() for node in parent}
for node in root.iter("node"):
    labels = (node.get("text", "") + "\n" + node.get("content-desc", "")).splitlines()
    if label not in labels:
        continue
    if attribute:
        while node is not None and node.get("checkable") != "true":
            node = parents.get(node)
        if node is not None:
            print(node.get(attribute))
            break
    else:
        while node.get("clickable") != "true" and parents.get(node) is not None:
            node = parents[node]
        x1, y1, x2, y2 = map(int, re.findall(r"[0-9]+", node.get("bounds")))
        print((x1+x2)//2, (y1+y2)//2)
        break
else:
    sys.exit(1)
' "$1" "${2:-}"
}

read_setting() {
  local output
  for attempt in {1..5}; do
    if output=$(dump_ui | find_setting "$@"); then
      printf '%s\n' "$output"
      return
    fi
    sleep 1
  done
  echo "Could not find UI control: $1" >&2
  return 1
}

tap_setting() {
  local x y
  read -r x y <<<"$(read_setting "$1")"
  adb shell input tap "$x" "$y"
}

open_settings() {
  tap_setting Menu
  tap_setting Settings
}

adb install -g previous/app-release.apk
adb shell am start -W -n com.lumio.gallery/.MainActivity
baseline=$(adb shell dumpsys package com.lumio.gallery)
grep -F 'versionName=0.7.6.2' <<<"$baseline"
grep -F 'versionCode=23 ' <<<"$baseline"
open_settings
test "$(read_setting 'Start videos muted' checked)" = true
tap_setting 'Start videos muted'
test "$(read_setting 'Start videos muted' checked)" = false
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
  grep -F 'versionName=0.7.6.3' <<<"$upgraded"
  grep -F 'versionCode=24 ' <<<"$upgraded"
  test "$before" = "$(data_identity "$upgraded")"
  sleep 5
  adb shell pidof com.lumio.gallery
  adb logcat -d -s AndroidRuntime > "$RUNNER_TEMP/lumio-android-runtime.log"
  if grep -A 2 'FATAL EXCEPTION' "$RUNNER_TEMP/lumio-android-runtime.log" | grep -Fq 'Process: com.lumio.gallery,'; then
    exit 1
  fi
  open_settings
  test "$(read_setting 'Start videos muted' checked)" = false
  echo 'In-place ARM64 upgrade retained app data and the saved video preference'
  read_setting 'Blue' >/dev/null
  tap_setting 'Theme Color'
  tap_setting 'Purple'
  read_setting 'Start videos muted' checked >/dev/null
  read_setting 'Purple' >/dev/null
  adb shell am force-stop com.lumio.gallery
  adb shell am start -W -n com.lumio.gallery/.MainActivity
  open_settings
  read_setting 'Purple' >/dev/null
  echo 'Selected theme color persisted after process restart'
  adb shell input keyevent 4

  # Import a fresh image after the upgrade so the signed R8 APK must run JNI inference.
  fixture="$RUNNER_TEMP/lumio-r8-smoke.png"
  python3 - "$fixture" <<'PYIMAGE'
import struct, sys, zlib
def chunk(kind, data):
    return struct.pack(">I", len(data)) + kind + data + struct.pack(">I", zlib.crc32(kind + data))
side = 96
pixels = b"".join(bytes([0]) + bytes((x + y) % 256 for x in range(side * 3)) for y in range(side))
with open(sys.argv[1], "wb") as image:
    image.write(b"\x89PNG\r\n\x1a\n" + chunk(b"IHDR", struct.pack(">IIBBBBB", side, side, 8, 2, 0, 0, 0))
                + chunk(b"IDAT", zlib.compress(pixels)) + chunk(b"IEND", b""))
PYIMAGE
  camera=/sdcard/DCIM/Camera/lumio-r8-smoke.png
  adb shell mkdir -p /sdcard/DCIM/Camera
  adb push "$fixture" "$camera"
  adb shell content call --uri content://media --method scan_file --arg "$camera"
  adb shell dumpsys battery set ac 1
  tap_setting Search
  indexed=
  for attempt in {1..24}; do
    if dump_ui | grep -F 'Indexed 1 / 1 · Completed' >/dev/null; then
      indexed=yes
      break
    fi
    sleep 2
  done
  adb shell dumpsys battery reset
  adb shell rm -f "$camera" /sdcard/lumio-test-ui.xml
  if [[ "$indexed" != yes ]]; then
    adb logcat -d -s AndroidRuntime WM-WorkerWrapper WM-WorkerFactory | tail -100
    exit 1
  fi
  echo 'Signed minified APK indexed a new Camera image through WorkManager and ONNX Runtime'
else
  echo 'The emulator lacks ARM64 support for the exact in-place upgrade test' >&2
  exit 1
fi

# Only the disposable emulator app is removed before installing the instrumented debug build.
adb uninstall com.lumio.gallery
adb install -g debug/app-debug.apk
adb install debug/app-debug-androidTest.apk

adb shell cmd overlay enable-exclusive --category com.android.internal.systemui.navbar.gestural
run_tests com.lumio.gallery.MenuSettingsTest,com.lumio.gallery.PhotoEditorToolsTest,com.lumio.gallery.PhotoShapeTest,com.lumio.gallery.ViewportAndHeaderTest,com.lumio.gallery.CollageInsetsTest,com.lumio.gallery.CollageExportTest,com.lumio.gallery.PhotoTextAndActionsTest,com.lumio.gallery.MediaBatchRequestsTest
