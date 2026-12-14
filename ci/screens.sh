#!/usr/bin/env bash
set -euo pipefail
adb install -r app/build/outputs/apk/debug/app-debug.apk
adb install -r app/build/outputs/apk/androidTest/debug/app-debug-androidTest.apk
for size in 1080x2400 960x1704; do
  dest="screens/$size"
  mkdir -p "$dest"
  adb shell wm size "$size"
  adb shell wm density 420
  adb shell pm clear dev.ross.remote
  adb shell am instrument -w -r dev.ross.remote.test/androidx.test.runner.AndroidJUnitRunner | tee "$dest/run.txt"
  adb pull /sdcard/Android/data/dev.ross.remote/files/screens/. "$dest/" || true
  grep -q 'OK (2 tests)' "$dest/run.txt"
done
