# OpenWalkman playback core (vendored source)

This directory vendors the complete upstream `wm-player` Rust crate from
ExelecAKL/OpenWalkman at commit `cbe6d2b00ecd3d48089c2d7d3a9eb2deb99a33ae`.

It contains the original Symphonia-backed audio decoder, DSF/DFF DSD stream
handling, seekable stream abstraction, queue helpers, and tag handling.

Upstream license: MIT (see LICENSE).

Velora now adapts this decoder through the `engine/openwalkman/native` JNI
cdylib and the Kotlin `WalkmanMedia3Player`, which implements Media3's
`SimpleBasePlayer` contract. `AuroraPlaybackService` supplies that player to
Media3 `MediaSession`, retaining Android notification and controller handling.

The Gradle preBuild task invokes cargo-ndk to package arm64-v8a, armeabi-v7a,
and x86_64 libraries. This migration is still awaiting a successful Android
build and device-level playback verification. Keep the ExoPlayer dependency
until those checks pass; it is retained for the existing renderer source and
rollback safety, not selected as the service player.
