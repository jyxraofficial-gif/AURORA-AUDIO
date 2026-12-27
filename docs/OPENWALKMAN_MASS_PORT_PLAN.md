# Velora — OpenWalkman mass-port implementation map

**Reference:** https://github.com/ExelecAKL/OpenWalkman  
**Reference license:** MIT for original source code, subject to explicit NOTICE and third-party license exclusions.  
**Reference revision inspected:** main tree `cbe6d2b00ecd3d48089c2d7d3a9eb2deb99a33ae` (27 Dec 2026).  
**Velora target:** `feature/media-session-playback`; never merge to `main` without explicit approval.

This is a porting map, not a claim of feature parity. OpenWalkman is a Rust-native application with Android Java/JNI integration; Velora is Kotlin/Compose + Media3. Its Android service, AAudio callback, Rust decoder and JNI glue are not drop-in modules for Velora. Port algorithms and tested behavior selectively while retaining Media3 as the playback/session owner.

## Source review and safe adaptation

| OpenWalkman source | Observed responsibility | Velora adaptation |
|---|---|---|
| `native/android/WmMediaService.java` | Android MediaSession, notification, foreground lifetime, audio focus, saved metadata, widget refresh | Keep `AuroraPlaybackService` / Media3 MediaSessionService. Port lifecycle and state invariants only; do not introduce a second competing MediaSession. |
| `native/android/WmDsdAudioTrack.java` | Android AudioTrack-based DSD output bridge | Do not copy directly. Finish a Kotlin/Media3 streaming DSD-to-PCM extractor first; direct USB DoP is a separate capability-gated backend. |
| `native/android/WmCassetteWidget.java`, `WmStandardWidget.java` | Home-screen widget state and transport actions | Keep Velora RemoteViews widgets and service controller. Improve reel animation and artwork refresh without importing branded cassette art. |
| `native/src/android_audio.rs`, `audio_ring.rs` | AAudio callback, lock-free PCM ring, negotiated stream parameters | Use as a real-time allocation/underrun design reference only. Media3 AudioProcessor must remain allocation-light and never block on I/O. |
| `native/src/playback.rs` | Queue transitions, output route recovery, native DSD route, background playback | Implement and test gapless, true overlapping crossfade, route recovery and queue persistence independently in Media3. A single-stream fade is not crossfade. |
| `native/src/dsp.rs` | Stable biquad chain, presets, Direct Source bypass, phase/vinyl effects | Preserve Velora's 31-band EQ. Add bounded parametric filters and optional effects only with frequency-response, impulse, clipping and CPU tests. |
| `native/src/dsd_mod.rs` | DSD rate handling, sigma-delta remastering, DoP framing | Treat as algorithm research. Validate bit order, marker cadence, channel interleave, boundaries and measured output. Never infer native DSD or bit-perfect USB support from a helper or unit test. |
| `native/src/lyrics.rs` | LRC/Enhanced LRC/TTML parsing, encoding detection, word timing and sidecar matching | Extend Kotlin parsers with word timestamps, UTF BOM tests, sidecar candidate ranking and seek synchronization. |
| `native/src/library.rs` | File metadata, cover decoding/cache, library persistence | Keep MediaStore + SAF; add bounded disk artwork cache, metadata completeness and large-library profiling. |
| `native/src/android_bt.rs` | Android JNI Bluetooth permission, active route and device metadata | Do not port JNI wholesale. Use public Android APIs and expose codec/headset features only when the active device/API reports them. |
| `docs/verification.md` | Separates decoder fixture checks from hardware output measurements | Adopt this evidence standard in Velora CI and release notes. |

## Work staged in Velora

- Queue bookmarks have bounded JSON persistence and are exposed from the Queue screen: save current queue state, list/delete bookmarks, and restore queue/current index/position/shuffle/repeat.
- Library format filters expose Lossless, DSD and Compressed using the existing source-extension classifier. This intentionally does not label a file Hi-Res from extension alone.
- Existing Velora 31-band DSP, DSF/DFF parser/reader/decimator, ReplayGain, LRC/TTML parsers, SAF scanner, MediaSession service and cassette widgets remain Kotlin-native.

## Remaining mass implementation batches

### Playback/session
1. Verify Media3 gapless behavior with adjacent tracks and codec changes.
2. Implement optional true crossfade only if two independently decoded PCM sources can be mixed without violating Media3 service ownership; otherwise expose unsupported, not as a volume fade.
3. Add route-change recovery, focus/noisy-route, process-death restoration and rapid-switch stress tests.
4. Validate bookmark restore with deleted/revoked SAF grants and invalid URIs.

### Audio pipeline and diagnostics
1. Connect the existing DSD parser/reader/decimator to a streaming extractor with bounded buffers and cancellation.
2. Report decoder/source format separately from negotiated AudioTrack/output route information.
3. Add DSP frequency-response, impulse, DC, clipping, non-finite sample, channel-isolation and CPU/latency tests.
4. Add ReplayGain album/track tests and verify peak protection in the PCM processor path.

### Library, lyrics and widgets
1. Extend metadata extraction to genre, track/disc, year, composer, album artist and bit depth where Android exposes it.
2. Add genre/year collections, format-aware search, sort/filter options and large-library benchmarks.
3. Add Enhanced LRC word timing, embedded lyrics discovery and UTF-8/UTF-16 sidecar tests.
4. Add bounded disk artwork cache and cassette reel animation respecting Android widget update limits.

### Hardware-only validation
- USB DAC discovery and actual supported sample formats.
- DoP/native DSD output on a compatible DAC and Android version.
- Bluetooth route/codec/headset controls on real supported accessories.
- Long playback, CPU, memory, battery and thermal behavior on physical devices.

## Licensing guardrails

- Preserve OpenWalkman's MIT copyright and permission notice when copying or adapting substantial original code.
- Its `NOTICE` excludes Sony/Walkman marks, product names, branded device renders, Hi-Res Audio logo and non-OFL fonts from the MIT grant. Velora must use its own name, icon, cassette illustrations and UI assets.
- Audit `THIRD_PARTY_LICENSES.md` before importing dependencies/assets.
- No source or asset import should silently change Velora's Kotlin/Compose + Media3 architecture or add paid services.

## Evidence rules

A parser/decoder unit test proves only parser/decoder behavior. It does not prove output-device negotiation, DAC bit transparency, Bluetooth codec transmission, analogue sound quality or device compatibility. Keep CI, emulator and physical-device results separate.
