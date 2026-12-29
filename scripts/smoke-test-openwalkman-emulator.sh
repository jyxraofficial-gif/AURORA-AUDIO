#!/bin/sh
set -eu
set -x
DIAG="$GITHUB_WORKSPACE/emulator-diagnostics"
mkdir -p "$DIAG"
collect_diagnostics() {
  adb logcat -d -b all -v threadtime > "$DIAG/logcat.txt" 2>&1 || true
  adb root > "$DIAG/adb-root.txt" 2>&1 || true
  adb shell ls -la /data/tombstones > "$DIAG/tombstones-list.txt" 2>&1 || true
  mkdir -p "$DIAG/tombstones"
  adb pull /data/tombstones "$DIAG/tombstones" > "$DIAG/tombstones-pull.txt" 2>&1 || true
  adb shell ls -la /data/anr > "$DIAG/anr-list.txt" 2>&1 || true
  mkdir -p "$DIAG/native-crash"
  grep -E -i "FATAL EXCEPTION|Fatal signal|SIGSEGV|SIGABRT|AndroidRuntime|UnsatisfiedLinkError|libwm_native|ecolor|assertion failed|panic|Abort message" "$DIAG/logcat.txt" > "$DIAG/native-crash/native-crash-logcat.txt" || true
  grep -E -i "REASON_CRASH_NATIVE|native crash|tombstone|debuggerd|SIGABRT|SIGSEGV" "$DIAG/logcat.txt" > "$DIAG/native-crash/native-crash-signatures.txt" || true
  adb shell dumpsys activity exit-info com.aurora.audio > "$DIAG/native-crash/exit-info.txt" 2>&1 || true
  PID="$(adb shell pidof com.aurora.audio 2>/dev/null | tr -d '\r' || true)"
  if [ -n "$PID" ]; then adb shell debuggerd -b "$PID" > "$DIAG/native-crash/debuggerd.txt" 2>&1 || true; fi
  find "$GITHUB_WORKSPACE" -type f \( -name '*.so' -o -name '*.sym' -o -name '*.map' -o -name '*.mapping' \) -print > "$DIAG/native-crash/symbol-mapping-files.txt" 2>&1 || true
  echo "Match tombstone BuildId to the unstripped native library; debug R8 mapping may not exist." > "$DIAG/native-crash/symbol-mapping-notes.txt"
  if [ -f app/build/outputs/mapping/debug/mapping.txt ]; then cp app/build/outputs/mapping/debug/mapping.txt "$DIAG/native-crash/"; fi
}
trap collect_diagnostics 0
adb devices -l > "$DIAG/adb-devices-before.txt" 2>&1
APK="$(find "$GITHUB_WORKSPACE/app/build/outputs/apk/debug" -type f -name '*.apk' -print -quit)"
if [ -z "$APK" ]; then
  echo "APK not found under app/build/outputs/apk/debug" > "$DIAG/apk-path-error.txt"
  find "$GITHUB_WORKSPACE/app/build/outputs" -maxdepth 6 -type f -name '*.apk' -print > "$DIAG/apk-files.txt" 2>&1 || true
  exit 1
fi
adb wait-for-device
adb shell getprop ro.build.fingerprint > "$DIAG/device-fingerprint.txt"
adb shell getprop > "$DIAG/device-properties.txt" 2>&1 || true
adb logcat -c
adb install -r "$APK" > "$DIAG/install.txt" 2>&1
adb shell am force-stop com.aurora.audio
adb shell am start -W -n com.aurora.audio/app.wm.nativeplayer.WmActivity > "$DIAG/activity-start.txt" 2>&1
sleep 25
adb shell pidof com.aurora.audio > "$DIAG/process-id.txt"
adb shell dumpsys activity activities > "$DIAG/activities.txt" 2>&1
if [ ! -s "$DIAG/process-id.txt" ]; then
  echo "FAIL: WmActivity did not remain running after emulator startup."
  exit 1
fi
collect_diagnostics
if grep -E -i "assertion failed: 0\\.0 <= factor|ecolor.*gamma_multiply.*panicked|gamma_multiply.*ecolor.*panicked" "$DIAG/logcat.txt"; then
  echo "::error::ecolor gamma_multiply panic found in emulator logcat."
  exit 1
fi
echo "PASS: WmActivity remained alive for 25 seconds; no ecolor gamma_multiply panic in logcat."
