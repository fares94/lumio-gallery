#!/usr/bin/env bash
set -euo pipefail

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
        target = node
        while target is not None and target.get("clickable") != "true":
            target = parents.get(target)
        bounds = (target if target is not None else node).get("bounds")
        x1, y1, x2, y2 = map(int, re.findall(r"[0-9]+", bounds))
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
grep -F "versionName=${BASELINE_VERSION:-0.7.6.4}" <<<"$baseline"
grep -F "versionCode=${BASELINE_CODE:-25} " <<<"$baseline"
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
  grep -F "versionName=${VERSION_NAME:-0.7.6.5}" <<<"$upgraded"
  grep -F "versionCode=${VERSION_CODE:-26} " <<<"$upgraded"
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
  adb shell input keyevent 4

  if [[ "$VERSION_NAME" == 1.1.0 ]]; then
    tap_setting More
    tap_setting 'Backup to USB device'
    read_setting 'Camera Backup' >/dev/null
    read_setting Connect >/dev/null
    adb shell input keyevent 4
    read_setting Pictures >/dev/null
    echo 'PASS: Pictures opens native Camera Backup and Back returns to Pictures'
  fi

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

# Exercise the storage lifecycle on a fresh emulator-only disk if the image supports it.
verify_virtual_volume() (
  local original_disks disk volume pid
  original_disks=$(adb shell sm list-disks | tr -d '\r' | sort -u)
  if ! adb shell sm set-virtual-disk true; then
    echo 'Virtual removable storage: NOT RUN (unsupported by emulator)'
    return
  fi
  trap 'adb shell sm set-virtual-disk false >/dev/null 2>&1 || true' EXIT
  disk=
  for attempt in {1..10}; do
    disk=$(comm -13 <(printf '%s\n' "$original_disks" | sed '/^$/d') \
      <(adb shell sm list-disks | tr -d '\r' | sort -u))
    [[ -n "$disk" ]] && break
    sleep 1
  done
  if [[ ! "$disk" =~ ^disk:[0-9]+,[0-9]+$ ]]; then
    echo 'Virtual removable storage: NOT RUN (no unique new virtual disk)'
    return
  fi
  pid=$(adb shell pidof com.lumio.gallery)
  if ! adb shell sm partition "$disk" public; then
    echo 'Virtual removable storage: NOT RUN (emulator could not partition its new disk)'
    return
  fi
  volume=
  for attempt in {1..15}; do
    volume=$(adb shell sm list-volumes public | tr -d '\r' | awk '$2 == "mounted" && $3 != "null" {print $3; exit}')
    [[ -n "$volume" ]] && break
    sleep 1
  done
  if [[ -z "$volume" ]]; then
    echo 'Virtual removable storage: NOT RUN (virtual disk did not mount)'
    return
  fi
  read_setting Menu >/dev/null
  test "$(adb shell pidof com.lumio.gallery)" = "$pid"
  echo 'PASS: app survived virtual removable-volume connection'
  adb shell am force-stop com.lumio.gallery
  adb shell am start -W -n com.lumio.gallery/.MainActivity
  read_setting Menu >/dev/null
  pid=$(adb shell pidof com.lumio.gallery)
  echo 'PASS: app started with a mounted virtual removable volume'
  adb shell sm set-virtual-disk false
  for attempt in {1..15}; do
    if ! adb shell sm list-volumes public | grep -F "$volume" >/dev/null; then break; fi
    sleep 1
  done
  if adb shell sm list-volumes public | grep -F "$volume" >/dev/null; then
    echo 'Virtual removal: NOT RUN (emulator volume did not detach)'
    return
  fi
  read_setting Menu >/dev/null
  test "$(adb shell pidof com.lumio.gallery)" = "$pid"
  echo 'PASS: app survived virtual removable-volume disconnection'
)
adb shell input keyevent 4
verify_virtual_volume
