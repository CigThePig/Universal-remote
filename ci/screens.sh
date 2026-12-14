#!/usr/bin/env bash
set -euo pipefail
adb shell getprop ro.build.version.sdk
adb install -r app/build/outputs/apk/debug/app-debug.apk
adb install -r app/build/outputs/apk/androidTest/debug/app-debug-androidTest.apk
for density in 420 480; do
  dest="screens/${density}dpi"
  mkdir -p "$dest"
  adb shell wm density "$density"
  adb shell pm clear dev.ross.remote
  if [[ "$density" == 480 ]] && (( $(adb shell getprop ro.build.version.sdk | tr -d "\r") >= 37 )); then
    adb shell pm grant dev.ross.remote android.permission.ACCESS_LOCAL_NETWORK
  fi
  adb shell wm size | tee "$dest/display.txt"
  adb shell wm density | tee -a "$dest/display.txt"
  if [[ "$density" == 420 ]]; then
    adb shell screenrecord --time-limit 75 --bit-rate 2200000 /sdcard/remote.mp4 &
    recorder=$!
  fi
  adb shell am instrument -w dev.ross.remote.test/androidx.test.runner.AndroidJUnitRunner | tee "$dest/run.txt"
  adb pull /sdcard/Android/data/dev.ross.remote/files/screens/. "$dest/" || true
  if [[ "$density" == 420 ]]; then
    adb shell 'pkill -INT -x screenrecord' || true
    wait "$recorder" || true
    adb pull /sdcard/remote.mp4 screens/remote.mp4 || true
  fi
  grep -q 'OK (2 tests)' "$dest/run.txt"
done
