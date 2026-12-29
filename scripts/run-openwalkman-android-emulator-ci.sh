#!/usr/bin/env bash
set -Eeuo pipefail

SDK_ROOT="${ANDROID_HOME:-${ANDROID_SDK_ROOT:-/usr/local/lib/android/sdk}}"
ADB="$SDK_ROOT/platform-tools/adb"
EMULATOR="$SDK_ROOT/emulator/emulator"
AVDMANAGER="$SDK_ROOT/cmdline-tools/latest/bin/avdmanager"
SERIAL="emulator-5554"
AVD_NAME="openwalkman-ci"
SYSTEM_IMAGE="system-images;android-35;default;x86_64"
BOOT_TIMEOUT_SECONDS=900
LOG_DIR="emulator-diagnostics"
EMULATOR_LOG="$LOG_DIR/emulator.log"
mkdir -p "$LOG_DIR"

for tool in "$ADB" "$EMULATOR" "$AVDMANAGER"; do
  if [[ ! -x "$tool" ]]; then
    echo "::error::Required Android tool is missing or not executable: $tool"
    exit 1
  fi
done

# Explicitly select software TCG on hosted Linux runners without /dev/kvm.
# This avoids depending on android-emulator-runner's ANDROID_I_WANT_MY_TCG
# wrapper behavior and lets this script own emulator startup and shutdown.
echo "Creating x86_64 API 35 AVD: $AVD_NAME"
printf 'no\n' | "$AVDMANAGER" create avd --force -n "$AVD_NAME" --package "$SYSTEM_IMAGE" --device pixel_2

"$ADB" start-server
"$ADB" -s "$SERIAL" emu kill >/dev/null 2>&1 || true
sleep 2

echo "Launching emulator with software TCG (no KVM dependency)."
"$EMULATOR" -avd "$AVD_NAME" -port 5554 -no-window -gpu swiftshader_indirect \
  -no-snapshot -noaudio -no-boot-anim -accel off >"$EMULATOR_LOG" 2>&1 &
EMULATOR_PID=$!

cleanup() {
  local result=$?
  trap - EXIT
  set +e
  echo "Stopping emulator (test/startup exit status: $result)."
  # adb emu kill can print a successful shutdown response but return 224
  # on this hosted TCG runner. Treat shutdown as best-effort only; never
  # replace the actual test result with an ADB teardown status.
  timeout 20 "$ADB" -s "$SERIAL" emu kill >/dev/null 2>&1
  local adb_kill_status=$?
  if [[ $adb_kill_status -ne 0 ]]; then
    echo "Emulator shutdown command returned $adb_kill_status; continuing cleanup."
  fi
  if [[ -n "${EMULATOR_PID:-}" ]] && kill -0 "$EMULATOR_PID" 2>/dev/null; then
    for _ in $(seq 1 20); do
      kill -0 "$EMULATOR_PID" 2>/dev/null || break
      sleep 1
    done
    kill "$EMULATOR_PID" 2>/dev/null || true
  fi
  wait "$EMULATOR_PID" 2>/dev/null || true
  echo "Emulator cleanup finished."
  exit "$result"
}
trap cleanup EXIT

echo "Waiting for Android device $SERIAL (timeout: ${BOOT_TIMEOUT_SECONDS}s)."
deadline=$((SECONDS + BOOT_TIMEOUT_SECONDS))
device_seen=0
booted=0
while (( SECONDS < deadline )); do
  if ! kill -0 "$EMULATOR_PID" 2>/dev/null; then
    echo "::error::Android emulator process exited before boot completed."
    tail -n 200 "$EMULATOR_LOG" || true
    exit 1
  fi
  if "$ADB" -s "$SERIAL" get-state >/dev/null 2>&1; then
    device_seen=1
    value=$("$ADB" -s "$SERIAL" shell getprop sys.boot_completed 2>/dev/null | tr -d '\r' || true)
    if [[ "$value" == "1" ]]; then
      booted=1
      break
    fi
  fi
  sleep 2
done

if [[ "$device_seen" -ne 1 || "$booted" -ne 1 ]]; then
  echo "::error::Android emulator did not complete boot within ${BOOT_TIMEOUT_SECONDS}s."
  tail -n 200 "$EMULATOR_LOG" || true
  exit 1
fi

echo "Android emulator boot completed."
export ANDROID_SERIAL="$SERIAL"
"$ADB" -s "$SERIAL" shell settings put global window_animation_scale 0 >/dev/null 2>&1 || true
"$ADB" -s "$SERIAL" shell settings put global transition_animation_scale 0 >/dev/null 2>&1 || true
"$ADB" -s "$SERIAL" shell settings put global animator_duration_scale 0 >/dev/null 2>&1 || true

echo "Starting Android x86_64 native unit tests."
set +e
sh scripts/run-openwalkman-android-tests.sh
test_status=$?
set -e
exit "$test_status"
