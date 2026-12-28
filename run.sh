#!/usr/bin/env bash
# Velora: prepare native/Android build tools, build, and run unit tests.
# Output is sanitized and retained only in /tmp; this script never commits or pushes.
set -uo pipefail

BRANCH="work/velora-walkman-engine-foldman-ui"
LOG="$(mktemp /tmp/velora-build.XXXXXX.log)"
BUILD_STATUS=0
TEST_STATUS=0
TOOLS_STATUS=0

# Remove environment-variable dump lines and redact common token formats before
# either terminal display or log storage. Raw command output is never tee'd.
exec > >(sed -E \
  -e '/^[[:space:]]*(export[[:space:]]+)?[A-Z_][A-Z0-9_]*=.*/d' \
  -e '/^[[:space:]]*declare[[:space:]]+-x[[:space:]]+[A-Z_][A-Z0-9_]*=.*/d' \
  -e 's/(gh[pousr]_[A-Za-z0-9]{20,}|github_pat_[A-Za-z0-9_]{20,})/[REDACTED]/g' \
  -e 's/(Bearer[[:space:]]+)[A-Za-z0-9._~+\/-]{20,}/\1[REDACTED]/Ig' \
  -e 's/((VELORA_BRIDGE_TOKEN|GITHUB_TOKEN|GH_TOKEN|TOKEN|SECRET|PASSWORD|API_KEY)[[:space:]]*[:=][[:space:]]*)[^[:space:],;]+/\1[REDACTED]/Ig' \
  | tee "$LOG") 2>&1

echo "=== Velora build run: $(date -Is) ==="
echo "Expected branch: $BRANCH"
echo "Sanitized log: $LOG"

CURRENT_BRANCH="$(git branch --show-current 2>/dev/null || true)"
if [[ "$CURRENT_BRANCH" != "$BRANCH" ]]; then
  echo "FAIL: expected branch '$BRANCH', found '${CURRENT_BRANCH:-detached/unknown}'."
  echo "No checkout or branch switch was performed."
  exit 2
fi

# Refuse to build stale or divergent local code. In particular, do not let a
# failed "git pull" silently continue into a build against an older Gradle file.
if ! git fetch --quiet origin "$BRANCH"; then
  echo "FAIL: could not fetch origin/$BRANCH; refusing to build unverified source."
  exit 2
fi
REMOTE_HEAD="$(git rev-parse FETCH_HEAD 2>/dev/null || true)"
if [[ -z "$REMOTE_HEAD" ]] || ! git merge-base --is-ancestor "$REMOTE_HEAD" HEAD; then
  echo "FAIL: local HEAD does not include the latest origin/$BRANCH commit."
  echo "Preserve local work, reconcile the branch, then rerun bash run.sh."
  exit 2
fi

if [[ ! -x ./gradlew ]]; then
  echo "FAIL: ./gradlew is missing or not executable."
  BUILD_STATUS=1
  TEST_STATUS=1
else
  if ! command -v java >/dev/null 2>&1; then
    echo "Java missing; attempting to install OpenJDK 17."
    if command -v sudo >/dev/null 2>&1 && command -v apt-get >/dev/null 2>&1; then
      sudo apt-get update && sudo apt-get install -y openjdk-17-jdk || TOOLS_STATUS=1
    else
      TOOLS_STATUS=1
    fi
  fi

  if ! command -v cargo >/dev/null 2>&1; then
    echo "Rust missing; attempting rustup installation."
    if command -v curl >/dev/null 2>&1; then
      curl --proto '=https' --tlsv1.2 -sSf https://sh.rustup.rs | sh -s -- -y || TOOLS_STATUS=1
      [[ -f "$HOME/.cargo/env" ]] && source "$HOME/.cargo/env"
    else
      TOOLS_STATUS=1
    fi
  fi
  if command -v cargo >/dev/null 2>&1 && ! command -v cargo-ndk >/dev/null 2>&1; then
    echo "cargo-ndk missing; installing."
    cargo install cargo-ndk --version 4.1.2 --locked || TOOLS_STATUS=1
  fi

  if [[ -z "${ANDROID_HOME:-}" ]]; then
    for sdk in "$HOME/android-sdk" "$HOME/Android/Sdk" "/opt/android-sdk"; do
      if [[ -d "$sdk" ]]; then ANDROID_HOME="$sdk"; break; fi
    done
  fi
  if [[ -n "${ANDROID_HOME:-}" ]]; then
    export ANDROID_HOME ANDROID_SDK_ROOT="$ANDROID_HOME"
    export PATH="$ANDROID_HOME/cmdline-tools/latest/bin:$ANDROID_HOME/platform-tools:$ANDROID_HOME/build-tools/36.0.0:$PATH"
  fi

  if ! command -v sdkmanager >/dev/null 2>&1; then
    echo "Android sdkmanager missing."
    TOOLS_STATUS=1
  else
    yes | sdkmanager --licenses || true
    sdkmanager "platform-tools" "platforms;android-36" "build-tools;36.0.0" "ndk;28.2.13676358" || TOOLS_STATUS=1
  fi

  if command -v rustup >/dev/null 2>&1; then
    rustup target add aarch64-linux-android armv7-linux-androideabi x86_64-linux-android || TOOLS_STATUS=1
  fi

  if [[ "$TOOLS_STATUS" -ne 0 ]]; then
    echo "WARNING: one or more required tools could not be installed; build will still be attempted."
  fi

  echo "=== Environment versions (no environment dump) ==="
  java -version 2>&1 || true
  cargo --version 2>&1 || true
  cargo ndk --version 2>&1 || true
  sdkmanager --version 2>&1 || true

  echo "=== Debug APK build ==="
  ./gradlew :app:assembleDebug --no-daemon
  BUILD_STATUS=$?
  echo "Debug APK build exit: $BUILD_STATUS"

  echo "=== Unit tests ==="
  ./gradlew :app:testDebugUnitTest --no-daemon
  TEST_STATUS=$?
  echo "Unit test exit: $TEST_STATUS"
fi

if [[ "$BUILD_STATUS" -eq 0 && "$TEST_STATUS" -eq 0 && "$TOOLS_STATUS" -eq 0 ]]; then
  echo "=== RESULT: PASS ==="
else
  echo "=== RESULT: FAIL (tools=$TOOLS_STATUS build=$BUILD_STATUS tests=$TEST_STATUS) ==="
fi

echo "Sanitized build log retained only at: $LOG"
if [[ "$BUILD_STATUS" -ne 0 || "$TEST_STATUS" -ne 0 || "$TOOLS_STATUS" -ne 0 ]]; then
  exit 1
fi
exit 0
