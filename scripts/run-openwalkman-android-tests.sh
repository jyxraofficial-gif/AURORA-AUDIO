#!/bin/sh
set -eu
set -x

NDK_BIN="$ANDROID_NDK_HOME/toolchains/llvm/prebuilt/linux-x86_64/bin"
NDK_CLANG="$NDK_BIN/clang"
if [ ! -x "$NDK_CLANG" ]; then
  echo "FAIL: expected NDK linker is not executable: $NDK_CLANG" >&2
  echo "Preceding environment: ANDROID_NDK_HOME=$ANDROID_NDK_HOME" >&2
  ls -la "$NDK_BIN" >&2 || true
  exit 1
fi

LINKER="$RUNNER_TEMP/x86_64-linux-android-linker"
cat > "$LINKER" <<EOF
#!/bin/sh
exec "$NDK_CLANG" --target=x86_64-linux-android35 "\$@"
EOF
chmod +x "$LINKER"

RUNNER="$RUNNER_TEMP/wm-android-test-runner"
cat > "$RUNNER" <<'EOF'
#!/bin/sh
set -eu
binary="$1"
shift
remote="/data/local/tmp/wm-native-tests"
adb push "$binary" "$remote" >/dev/null
adb shell chmod 755 "$remote"
adb shell "$remote" "$@"
EOF
chmod +x "$RUNNER"

export CARGO_TARGET_X86_64_LINUX_ANDROID_LINKER="$LINKER"
export CARGO_TARGET_X86_64_LINUX_ANDROID_RUNNER="$RUNNER"
echo "Fetching Android x86_64 Rust dependencies from crates.io before offline tests."
cargo fetch --manifest-path engine/openwalkman/native/Cargo.toml --target x86_64-linux-android

echo "Running Android-target native tests from the populated Cargo cache; no Linux host wm-native test is scheduled."
cargo test --manifest-path engine/openwalkman/native/Cargo.toml --target x86_64-linux-android --lib --offline
