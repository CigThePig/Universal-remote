#!/usr/bin/env bash
set -euo pipefail
adb shell getprop ro.build.version.sdk
adb install -r package/UniversalRemote-0.1.0-rc5.2.apk
pkg=dev.ross.remote
if [[ "${SIDE_BY_SIDE:-}" == true ]]; then pkg+=.rc52; fi
adb shell am start -W -n "$pkg/dev.ross.remote.MainActivity" | tee screens-startup.txt
sleep 2
adb shell dumpsys meminfo "$pkg" | grep 'TOTAL PSS' || true
grep -q "Status: ok" screens-startup.txt
adb uninstall "$pkg"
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
    # Start on the real discovery screen, skipping system boot and instrument setup.
    adb shell 'for i in $(seq 1 85); do
      if [ -s /sdcard/Android/data/dev.ross.remote/files/screens/02-search.png ]; then
        exec screenrecord --time-limit 130 --bit-rate 3400000 /sdcard/remote.mp4
      fi
      sleep 1
    done' &
    recorder=$!
  fi
  adb shell am instrument -w -e class dev.ross.remote.RemoteUiTest dev.ross.remote.test/androidx.test.runner.AndroidJUnitRunner | tee "$dest/run.txt"
  adb pull /sdcard/Android/data/dev.ross.remote/files/screens/. "$dest/" || true
  if [[ "$density" == 420 ]]; then
    adb shell 'pkill -INT -x screenrecord' || true
    wait "$recorder" || true
    adb pull /sdcard/remote.mp4 screens/remote.mp4 || true
  fi
  grep -q 'OK (2 tests)' "$dest/run.txt"
done

# This PIN belongs only to the ephemeral CI emulator, which is discarded after this job.
if [[ "${GITHUB_ACTIONS:-}" == true && "$(adb shell getprop ro.product.model | tr -d '\r')" != "" && "$(adb get-serialno)" == emulator-* ]]; then
  adb shell pm grant dev.ross.remote android.permission.POST_NOTIFICATIONS
  adb shell locksettings set-pin 4286
  adb shell settings put secure lock_screen_show_notifications 1
  adb shell settings put secure lock_screen_show_silent_notifications 1
  adb shell settings put secure lock_screen_allow_private_notifications 1
  adb shell settings put secure lock_screen_lock_after_timeout 0
  adb shell screenrecord --time-limit 165 --bit-rate 2200000 /sdcard/quick.mp4 &
  quick=$!
  timeout 155 adb shell am instrument -w -e secureEmulator yes -e class 'dev.ross.remote.QuickAndroidTest#secureShortcuts' dev.ross.remote.test/androidx.test.runner.AndroidJUnitRunner | tee screens/secure.txt || echo "PIN test interrupted"
  adb shell "pkill -INT -x screenrecord" || true
  wait "$quick" || true
  adb pull /sdcard/quick.mp4 screens/quick.mp4 || true
  adb pull /sdcard/Android/data/dev.ross.remote/files/screens/. screens/480dpi/ || true
  grep -q 'OK (1 test)' screens/secure.txt
  adb shell am force-stop dev.ross.remote
  timeout 55 adb shell am instrument -w -e coldEmulator yes -e class 'dev.ross.remote.QuickAndroidTest#freshProcess' dev.ross.remote.test/androidx.test.runner.AndroidJUnitRunner | tee screens/cold.txt
  adb pull /sdcard/Android/data/dev.ross.remote/files/screens/interactions.txt screens/480dpi/
  grep -q 'OK (1 test)' screens/cold.txt
else
  echo 'Expected a disposable CI emulator' >&2
  exit 1
fi
