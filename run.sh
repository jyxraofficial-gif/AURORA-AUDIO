#!/usr/bin/env bash
# Velora: prepare native/Android build tools, build, test, record the result,
# and commit/push the build log even when a build or test command fails.
set -uo pipefail

BRANCH="work/velora-walkman-engine-foldman-ui"
LOG="build.log"
BUILD_STATUS=0
TEST_STATUS=0
TOOLS_STATUS=0

exec > >(tee "$LOG") 2>&1

echo "=== Velora build run: $(date -Is) ==="
echo "Expected branch: $BRANCH"

CURRENT_BRANCH="$(git branch --show-current 2>/dev/null || true)"
if [[ "$CURRENT_BRANCH" != "$BRANCH" ]]; then
  echo "FAIL: expected branch '$BRANCH', found '${CURRENT_BRANCH:-detached/unknown}'."
  echo "No checkout or branch switch was performed."
  exit 2
fi

if [[ ! -x ./gradlew ]]; then
  echo "FAIL: ./gradlew is missing or not executable."
  BUILD_STATUS=1
  TEST_STATUS=1
else
  # Java
  if ! command -v java >/dev/null 2>&1; then
    echo "Java missing; attempting to install OpenJDK 17."
    if command -v sudo >/dev/null 2>&1 && command -v apt-get >/dev/null 2>&1; then
      sudo apt-get update && sudo apt-get install -y openjdk-17-jdk
    else
      TOOLS_STATUS=1
    fi
  fi

  # Rust and cargo-ndk (required by the OpenWalkman native build task).
  if ! command -v cargo >/dev/null 2>&1; then
    echo "Rust missing; attempting rustup installation."
    if command -v curl >/dev/null 2>&1; then
      curl --proto '=https' --tlsv1.2 -sSf https://sh.rustup.rs | sh -s -- -y
      [[ -f "$HOME/.cargo/env" ]] && source "$HOME/.cargo/env"
    else
      TOOLS_STATUS=1
    fi
  fi
  if command -v cargo >/dev/null 2>&1 && ! command -v cargo-ndk >/dev/null 2>&1; then
    echo "cargo-ndk missing; installing."
    cargo install cargo-ndk
  fi

  # Android SDK: use existing Codespaces SDK first, then common locations.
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
    sdkmanager "platform-tools" "platforms;android-36" "build-tools;36.0.0" "ndk;28.2.13676358"
  fi

  if command -v rustup >/dev/null 2>&1; then
    rustup target add aarch64-linux-android armv7-linux-androideabi x86_64-linux-android
  fi

  if [[ "$TOOLS_STATUS" -ne 0 ]]; then
    echo "WARNING: one or more required tools could not be installed; build will still be attempted."
  fi

  echo "=== Environment ==="
  java -version 2>&1 || true
  cargo --version 2>&1 || true
  cargo ndk --version 2>&1 || true
  sdkmanager --version 2>&1 || true

  echo "=== Debug APK build ==="
  ./gradlew :app:assembleDebug --no-daemon
  BUILD_STATUS=$?
  echo "ASSEMBLE_DEBUG_EXIT=$BUILD_STATUS"

  echo "=== Unit tests ==="
  ./gradlew :app:testDebugUnitTest --no-daemon
  TEST_STATUS=$?
  echo "UNIT_TEST_EXIT=$TEST_STATUS"
fi

if [[ "$BUILD_STATUS" -eq 0 && "$TEST_STATUS" -eq 0 && "$TOOLS_STATUS" -eq 0 ]]; then
  echo "=== RESULT: PASS ==="
  RESULT=PASS
else
  echo "=== RESULT: FAIL (tools=$TOOLS_STATUS build=$BUILD_STATUS tests=$TEST_STATUS) ==="
  RESULT=FAIL
fi

echo "=== Git record ==="
git add -- run.sh
git add -f -- "$LOG"
git -c user.name="Velora Build Bot" -c user.email="velora-build@users.noreply.github.com" commit -m "[skip ci] Record Velora $RESULT build and tests"
COMMIT_STATUS=$?
echo "COMMIT_EXIT=$COMMIT_STATUS"

git push origin "$BRANCH"
PUSH_STATUS=$?
echo "PUSH_EXIT=$PUSH_STATUS"
echo "=== FINAL: $RESULT (build=$BUILD_STATUS tests=$TEST_STATUS tools=$TOOLS_STATUS commit=$COMMIT_STATUS push=$PUSH_STATUS) ==="

if [[ "$BUILD_STATUS" -ne 0 || "$TEST_STATUS" -ne 0 || "$TOOLS_STATUS" -ne 0 || "$COMMIT_STATUS" -ne 0 || "$PUSH_STATUS" -ne 0 ]]; then
  exit 1
fi
exit 0
