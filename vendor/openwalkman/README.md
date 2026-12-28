# OpenWalkman vendor snapshot and Velora compatibility boundary

- Upstream: https://github.com/ExelecAKL/OpenWalkman
- Snapshot: `cbe6d2b00ecd3d48089c2d7d3a9eb2deb99a33ae`
- License: MIT; see `upstream/LICENSE` and `upstream/NOTICE`.
- Vendored files retain their upstream relative paths under `upstream/`.

## Compatibility

OpenWalkman renders its UI with Rust + eframe/egui and its Android entry point extends
`android.app.NativeActivity`. Velora's app UI is Kotlin/Jetpack Compose. The upstream
Rust source files cannot be compiled as Kotlin resources or rendered by Compose directly.
The upstream `WmActivity` and manifest are preserved as reference only; they must not
be merged into Velora's manifest because they declare a second launcher Activity,
native library `wm_native`, and package `app.wm.nativeplayer`.

`app/src/main/java/com/aurora/audio/ui/openwalkman/OpenWalkmanUiBridge.kt` defines
an isolated, immutable UI-state / transport-action contract. It is not yet connected
to Velora's player and is not a renderer. A future Compose port can consume the
contract without changing the playback engine. No Rust/AAudio, JNI, Media3, or EQ/DSP
source is modified by this vendor snapshot.

## Asset and Android-entry audit

- Upstream has a launcher icon resource set and `@mipmap/ic_launcher` manifest entry.
- Upstream has `WmActivity.java` as its MAIN/LAUNCHER NativeActivity.
- No dedicated splash Activity, splash animation, or splash-specific drawable was
  found in the upstream tree at the pinned snapshot.
- UI visuals and palette/animation logic live in `native/src/draw.rs`, the other
  egui screen modules, and `native/assets-android/ui/`. Only the source files and
  launcher icon resources listed in this snapshot have been vendored so far; the full
  205-file Android UI asset directory is not yet mirrored.
- The upstream manifest, launcher resources and Java Activity are reference-only;
  Velora's existing manifest and launcher entry remain authoritative.
