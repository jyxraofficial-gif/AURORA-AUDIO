# Velora OpenWalkman Android native layer

This crate is Velora's Android-specific adaptation boundary. It deliberately does
not import OpenWalkman's eframe/winit NativeActivity application: Velora retains
its Kotlin/Compose Activity and AndroidX MediaSession service.

Vendored Android output components are sourced from OpenWalkman commit
`cbe6d2b00ecd3d48089c2d7d3a9eb2deb99a33ae`:

- `src/android_audio.rs`: AAudio shared/deep-buffer output stream and callback.
- `src/audio_ring.rs`: lock-free SPSC PCM ring and real-time render kernel.

The decoder crate remains at `../wm-player` and is the upstream Symphonia/DSD
implementation. Upstream MIT terms are in `../../licenses/OpenWalkman-MIT.txt`.

**Migration status:** this crate currently establishes the Android-native
compilation boundary and ABI probe only. The decoder worker, AAudio lifecycle,
JNI transport controls, Gradle NDK packaging, and Kotlin MediaSession player
adapter are not yet connected. It is not yet the active playback engine.
