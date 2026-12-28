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

**Integration status:** the crate now owns the decoder worker, AAudio output,
JNI open/play/pause/seek/close and playback position/end-of-stream telemetry.
The Gradle preBuild task packages Android ABIs, and the Kotlin
`WalkmanMedia3Player` exposes the backend to the Media3 session service.
Build and physical-device verification are still outstanding; do not treat
this integration as release-ready until CI and device playback pass.
