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
# Keep Cargo's registry/index and target paths identical across fetch and test.
echo "Cargo environment for dependency fetch and offline test:"
printf 'CARGO_HOME=%s\n' "${CARGO_HOME:-<default: ~/.cargo>}"
printf 'CARGO_TARGET_DIR=%s\n' "${CARGO_TARGET_DIR:-<default: manifest target directory>}"
printf 'RUSTC=%s\n' "${RUSTC:-<rustup/default>}"
printf 'RUSTFLAGS=%s\n' "${RUSTFLAGS:-<unset>}"
printf 'CARGO_BUILD_TARGET=%s\n' "${CARGO_BUILD_TARGET:-<unset>}"
printf 'CARGO_TARGET_X86_64_LINUX_ANDROID_LINKER=%s\n' "$CARGO_TARGET_X86_64_LINUX_ANDROID_LINKER"
printf 'CARGO_TARGET_X86_64_LINUX_ANDROID_RUNNER=%s\n' "$CARGO_TARGET_X86_64_LINUX_ANDROID_RUNNER"
cargo -Vv

# Do not pass --target here: fetch the complete lockfile graph, including host,
# build, dev/test, and other target-specific packages/index entries. The test
# command below then resolves the Android test graph strictly from this cache.
echo "Fetching the complete Rust dependency graph before offline Android tests."
cargo fetch --manifest-path engine/openwalkman/native/Cargo.toml

echo "Running Android-target native tests from the populated Cargo cache; no Linux host wm-native test is scheduled."
cargo test --manifest-path engine/openwalkman/native/Cargo.toml --target x86_64-linux-android --lib --offline
