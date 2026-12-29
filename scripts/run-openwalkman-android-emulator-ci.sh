#!/usr/bin/env bash
set -Eeuo pipefail

SDK_ROOT="${ANDROID_HOME:-${ANDROID_SDK_ROOT:-/usr/local/lib/android/sdk}}"
ADB="$SDK_ROOT/platform-tools/adb"
EMULATOR="$SDK_ROOT/emulator/emulator"
AVDMANAGER="$(find "$SDK_ROOT/cmdline-tools" -type f -name avdmanager -perm -u+x 2>/dev/null | sort -V | tail -n 1)"
SERIAL="emulator-5554"
AVD_NAME="openwalkman-ci"
SYSTEM_IMAGE="system-images;android-35;default;x86_64"
BOOT_TIMEOUT_SECONDS=900
LOG_DIR="emulator-diagnostics"
EMULATOR_LOG="$LOG_DIR/emulator.log"
EXIT_CODE_FILE="$LOG_DIR/emulator.exit-code"

mkdir -p "$LOG_DIR"
: > "$EMULATOR_LOG"
rm -f "$EXIT_CODE_FILE"

# avdmanager and emulator must use exactly the same AVD home. Android SDK
# environment variables can otherwise make the two tools search different
# directories on hosted runners.
export ANDROID_USER_HOME="${ANDROID_USER_HOME:-$HOME/.android}"
export ANDROID_AVD_HOME="${ANDROID_AVD_HOME:-$ANDROID_USER_HOME/avd}"
mkdir -p "$ANDROID_AVD_HOME"
AVD_INI="$ANDROID_AVD_HOME/$AVD_NAME.ini"
AVD_DIR="$ANDROID_AVD_HOME/$AVD_NAME.avd"

for tool in "$ADB" "$EMULATOR"; do
  if [[ ! -x "$tool" ]]; then
    echo "::error::Required Android tool is missing or not executable: $tool"
    exit 1
  fi
done
if [[ -z "$AVDMANAGER" || ! -x "$AVDMANAGER" ]]; then
  echo "::error::avdmanager was not found under $SDK_ROOT/cmdline-tools"
  find "$SDK_ROOT/cmdline-tools" -maxdepth 5 -type f -name avdmanager -print 2>/dev/null || true
  exit 1
fi

echo "Android SDK root: $SDK_ROOT"
echo "Android emulator: $("$EMULATOR" -version 2>&1 | head -n 2)"
echo "AVD manager: $AVDMANAGER"
echo "ANDROID_USER_HOME: $ANDROID_USER_HOME"
echo "ANDROID_AVD_HOME: $ANDROID_AVD_HOME"
echo "System image: $SYSTEM_IMAGE"
echo "Host resources before AVD creation:"
free -h || true
df -h "$HOME" "$SDK_ROOT" || true
echo "Installed API 35 x86_64 system image:"
if [[ -d "$SDK_ROOT/system-images/android-35/default/x86_64" ]]; then
  ls -lah "$SDK_ROOT/system-images/android-35/default/x86_64"
else
  echo "::error::Expected API 35 x86_64 system image directory is missing."
  exit 1
fi

# Explicitly create the AVD in the same directory the emulator will search.
echo "Creating x86_64 API 35 AVD: $AVD_NAME"
printf 'no\n' | "$AVDMANAGER" create avd --force -n "$AVD_NAME" \
  --package "$SYSTEM_IMAGE" --device pixel_2 --path "$AVD_DIR"

if [[ ! -s "$AVD_INI" || ! -d "$AVD_DIR" ]]; then
  echo "::error::AVD creation did not produce the expected AVD files."
  echo "Expected ini: $AVD_INI"
  echo "Expected directory: $AVD_DIR"
  "$AVDMANAGER" list avd || true
  find "$ANDROID_USER_HOME" -maxdepth 4 -type f -name "$AVD_NAME.ini" -o -type d -name "$AVD_NAME.avd" 2>/dev/null || true
  exit 1
fi
echo "Verified AVD registration:"
cat "$AVD_INI"
"$AVDMANAGER" list avd

"$ADB" start-server
"$ADB" -s "$SERIAL" emu kill >/dev/null 2>&1 || true
sleep 2

export ANDROID_I_WANT_MY_TCG=yes

echo "Launching emulator with forced software TCG (ANDROID_I_WANT_MY_TCG=yes; no KVM dependency)."
echo "Flags: -avd $AVD_NAME -port 5554 -no-window -gpu off -no-snapshot-load -no-snapshot-save -no-audio -no-boot-anim -accel off -memory 2048 -cores 2 -no-metrics"
(
  set +e
  "$EMULATOR" -avd "$AVD_NAME" -port 5554 -no-window -gpu off \
    -no-snapshot-load -no-snapshot-save -no-audio -no-boot-anim -accel off -memory 2048 -cores 2 -no-metrics \
    >"$EMULATOR_LOG" 2>&1
  emulator_status=$?
  printf '%s\n' "$emulator_status" > "$EXIT_CODE_FILE"
  exit "$emulator_status"
) &
EMULATOR_PID=$!

report_emulator_failure() {
  local reason="$1"
  local emulator_status="not-reaped"
  set +e
  if [[ -f "$EXIT_CODE_FILE" ]]; then
    emulator_status="$(cat "$EXIT_CODE_FILE")"
  elif kill -0 "$EMULATOR_PID" 2>/dev/null; then
    echo "Emulator is still running at boot timeout; terminating it to collect the final exit status."
    kill "$EMULATOR_PID" 2>/dev/null || true
    wait "$EMULATOR_PID"
    emulator_status=$?
  else
    wait "$EMULATOR_PID"
    emulator_status=$?
  fi
  set -e
  echo "::error::$reason"
  echo "Emulator PID: $EMULATOR_PID"
  echo "Emulator exit code: $emulator_status"
  if [[ -f "$EXIT_CODE_FILE" ]]; then
    echo "Recorded emulator exit code: $(cat "$EXIT_CODE_FILE")"
  fi
  echo "----- FULL emulator stdout/stderr ($EMULATOR_LOG) -----"
  cat "$EMULATOR_LOG" || true
  echo "----- AVD registration and files -----"
  "$AVDMANAGER" list avd || true
  ls -lah "$ANDROID_AVD_HOME" "$AVD_DIR" 2>&1 || true
  echo "----- Host memory and disk -----"
  free -h || true
  df -h "$HOME" "$SDK_ROOT" || true
  echo "----- Emulator process state -----"
  ps -p "$EMULATOR_PID" -o pid,ppid,stat,etime,args 2>&1 || true
}

cleanup() {
  local result=$?
  trap - EXIT
  set +e
  echo "Stopping emulator (test/startup exit status: $result)."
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
  if [[ -f "$EXIT_CODE_FILE" ]] || ! kill -0 "$EMULATOR_PID" 2>/dev/null; then
    report_emulator_failure "Android emulator process exited before boot completed."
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
  report_emulator_failure "Android emulator did not complete boot within ${BOOT_TIMEOUT_SECONDS}s."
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
