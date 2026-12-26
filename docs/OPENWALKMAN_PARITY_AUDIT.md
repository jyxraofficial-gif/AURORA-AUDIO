# Velora — OpenWalkman parity audit

**Baseline:** `feature/media-session-playback` at `0c0d8dedde4937ff893719bdca250a0aa279488b` (audit snapshot)  
**Reference:** [ExelecAKL/OpenWalkman](https://github.com/ExelecAKL/OpenWalkman) (MIT; inspect current source and notices before each reuse)

This document is an engineering gap register, not a claim of feature parity. A feature is only marked complete after implementation and the relevant automated plus physical-device verification.

## Current Velora baseline

- Kotlin, Jetpack Compose, Media3 ExoPlayer and MediaSessionService.
- Service-owned playback, Android media notification/session, queue persistence and recovery from source/decoder errors.
- Custom Media3 audio renderer with a Kotlin PCM processor supporting 31 peaking-EQ bands, preamp and a soft limiter for PCM 16-bit/float.
- Existing album/library/artist/playlist browsing, queue UI, cassette fallback artwork, player timeline and custom launcher identity.
- DSF/DFF container inspection, raw DSD bit reader, FIR DSD-to-PCM decimator and DoP packing helpers exist as groundwork. They are not connected to the playback pipeline; Velora must not advertise DSD playback or DoP output yet.
- CI currently verifies Kotlin compilation, unit tests, lint, debug APK packaging and playback-manifest instrumentation. It does not establish DAC output fidelity, bit-perfect routing, device compatibility, battery use or perceptual audio quality.

## Reference findings

OpenWalkman is now more than a desktop UI reference: its repository includes Android-specific Java components such as `WmMediaService`, `WmDsdAudioTrack`, widgets and Android audio integration, alongside a Rust native audio core. Its README describes a broad format, DSP, output and metadata feature set. Treat README claims as implementation leads, not proof of hardware-level behavior.

Useful source areas to study:
- Android: `native/android/WmMediaService.java`, `WmDsdAudioTrack.java`, `WmActivity.java`, widgets and manifest.
- Native audio: `native/src/android_audio.rs`, `audio_ring.rs`, `dsp.rs`, `dsd_mod.rs`, `analysis.rs`, `browse.rs`, `app.rs`.
- Verification: `docs/verification.md` distinguishes decoder fixture tests from actual endpoint/device measurements.
- UI/design: `docs/reference.md`, Android assets and cassette/control artwork.

OpenWalkman verification notes explicitly distinguish sample-accurate decoder tests from DAC, Bluetooth and analogue-output measurements. Velora must preserve that distinction.

## Parity matrix

| Capability | Velora baseline | Work required |
|---|---|---|
| Walkman-inspired player and cassette presentation | Present, Compose-native | Compare screen hierarchy, interaction states, responsive behavior and motion against reference; refine without copying trademarks or licensed assets without review |
| Library, folders and collections | Basic local library and collection screens | Audit SAF folder import, nested folders, metadata coverage, filters, sort modes, large-library scan speed and duplicate handling |
| Queue and playlists | Queue persistence and editing foundation | Verify drag reorder, play-next, multiple queues, playlist editing, restart recovery and edge cases |
| Playback service | Media3 service and session | Stress-test lifecycle, audio focus, noisy-route pause, Bluetooth controls, route changes, process death and resume policy |
| PCM decoding and output | Media3-supported formats and Android output | Inventory actual decoder support; inspect input/output formats; test sample-rate changes and output routes on physical devices |
| DSP | 31-band peaking EQ, preamp, soft limiter | Add configurable parametric filters and presets only after measuring current CPU/latency; validate clipping, stability and channel isolation |
| ReplayGain / loudness | Not verified | Parse tags, implement album/track modes and test gain staging/peak handling |
| Gapless / crossfade | Not verified as parity feature | Implement and verify separately; never regress queue or MediaSession behavior |
| DSD | Parser/reader/decimator/DoP helpers only | Build a tested streaming extractor/decoder path first; DoP requires a compatible direct USB output path and hardware validation |
| Audio information / analysis | Not verified | Expose source metadata accurately; distinguish decoded input format from negotiated output format |
| Lyrics / bookmarks / widgets / Auto | Not established as parity | Prioritise from user value and Android integration cost |
| Performance and reliability | Basic CI coverage | Profile scan, scrolling, allocations, DSP CPU, playback latency, battery and long-session stability on real devices |

## Implementation sequence

### Phase 0 — Protect the working player
1. Keep all work on `feature/media-session-playback`; never merge to `main` without explicit approval.
2. Preserve `applicationId com.aurora.audio`, existing preferences, queue serialization and MediaSession behavior.
3. Establish repeatable baseline tests and record the exact current build/artifact before audio-engine changes.
4. Add regression tests before modifying the playback pipeline.

### Phase 1 — Audio-engine correctness and observability
1. Audit Media3 decoder and AudioSink behavior for each supported format.
2. Add a source/output diagnostics model that never labels a decoder input format as a DAC output format.
3. Test PCM 16-bit/float, channel layouts, sample-rate changes, clipping, non-finite samples, DSP bypass and limiter behavior.
4. Add objective DSP tests (frequency response, gain, headroom, impulse response, channel isolation and CPU/latency budget).
5. Implement persistent, user-selectable DSP presets and robust reset/bypass semantics.

### Phase 2 — Audio features
1. Parametric EQ with validated frequency/Q/gain bounds and stable biquad implementations.
2. ReplayGain and album/track loudness handling with safe peak management.
3. Verified gapless playback, then optional crossfade.
4. Accurate track information and supported-format reporting.
5. DSD streaming integration only after a design review of decoder, resampler, output format negotiation and USB route requirements.

### Phase 3 — Library and Walkman interaction parity
1. Audit folder/SAF import and metadata fields.
2. Add robust sorting/filtering and deep track information.
3. Improve queue operations and playlist workflows.
4. Compare cassette/player interactions and collection navigation against Android reference assets.
5. Keep Compose UI state separate from service-owned playback state.

### Phase 4 — Device verification
- Test local files on multiple Android versions/devices.
- Test wired, Bluetooth and USB DAC routes separately.
- Capture actual negotiated output information where Android exposes it.
- Compare decoded PCM samples before output; do not infer DAC bit-perfect behavior from a decoder test.
- Measure CPU, memory, battery and playback interruptions over long sessions.

## Reuse and licensing rules

- OpenWalkman's original source is MIT; preserve its copyright and license notice when copying or adapting code.
- Inspect `NOTICE` and `THIRD_PARTY_LICENSES.md` before reusing assets, fonts, dependencies or bundled components. A repository-level MIT license does not automatically relicense third-party material.
- Translate desktop egui/Rust UI patterns into Compose rather than embedding desktop UI code.
- Prefer small, independently testable Kotlin implementations when they fit Android better.
- Do not import a second complete playback engine or replace Media3 without a measured technical reason and a migration plan.
- Do not claim native DSD, DoP, bit-perfect output, hi-res output or superior sound until the exact path is implemented and tested on compatible hardware.

## Definition of parity

A row is not complete because a screen exists or a setting is visible. Completion requires:
1. Working end-to-end behavior.
2. Automated tests for edge cases and regression.
3. Verified physical-device behavior when output hardware, routing, Bluetooth, lifecycle or performance is involved.
4. Accurate user-facing capability labels and documentation.


## v1.6.4f source audit update (2026-12-26)

The current reference baseline is OpenWalkman commit `cbe6d2b00ecd3d48089c2d7d3a9eb2deb99a33ae` (v1.6.4f). Its Android JNI lifecycle fix is not applicable to Velora's Kotlin/Compose + Media3 service architecture; do not port its `RegisterNatives` or `NativeActivity` integration.

### Reuse/adaptation completed in Velora
- Cassette-deck transient synthesis: independent Kotlin implementation with generated local WAV samples and optional SoundPool playback; Media3 remains the music path.
- 31-band EQ, shelf filters, five-band parametric EQ, limiter and block-level DSP diagnostics: Compose/Kotlin implementations, not a port of the Rust real-time engine.
- Optional phase linearizer: Kotlin per-channel all-pass stages based on the reference's six corner/stage configurations. Disabled by default.
- Optional vinyl character: Kotlin per-channel tonal/noise processing with four modes. Disabled by default; surface noise is gated during digital silence.
- Library artwork sizing/cropping and seek timeline are Compose-native adaptations; no egui UI or Rust playback engine is embedded.

### Deliberately not ported / not yet verified
- Rust SPSC ring buffer and AAudio callback backend: incompatible with the current Media3 AudioProcessor ownership and would create a second playback engine.
- Native DSD/DoP USB output: Velora's DSD parser/decimator helpers are not wired into playback; no DoP/bit-perfect claim until a dedicated route and physical DAC tests exist.
- DSEE Ultimate, ClearAudio+, DSD remastering and Sony-branded sound modes: not represented as equivalent features in Velora. Their algorithms/branding require separate review and objective validation.
- ReplayGain, crossfade, comprehensive folder/SAF scanning, lyrics, bookmarks and Android Auto: remain parity gaps or unverified; do not mark complete from README claims.
- Output fidelity, negotiated DAC format, Bluetooth codec and battery/performance measurements require physical-device testing.

### Verification rule
All new optional effects remain off by default. Validate silence preservation, bounded output, per-channel state isolation, bypass behaviour and sample-rate changes in automated tests; then test listening quality and device stability on physical hardware before recommending settings.


## Bulk foundation update — metadata and DSD pipeline

- Added a Kotlin-native LRC/Enhanced LRC parser for repeated line timestamps, embedded and caller-supplied offsets, fractional timestamps, and word-level timing. It is an offline parser; lyric-source discovery and player-screen integration remain separate work.
- Added a ReplayGain metadata parser and track/album gain calculation with measured-peak protection. It is ready for a tag-reader integration; it does not claim that ReplayGain is currently extracted from every decoder or automatically applied during playback.
- Added caller-owned interleaved block APIs to the DSD reader and FIR decimator, avoiding per-frame output-array allocation in streaming callers. Existing allocating convenience methods remain available.
- Added unit tests for timing offsets, Enhanced LRC word timing, malformed metadata, ReplayGain fallback/peak protection, DSD block reading, and equivalence between block and frame decimation.

These foundations do not add native DSD output, DoP USB playback, bit-perfect output, automatic embedded-lyrics extraction or automatic ReplayGain application. Those require separate Android integration and hardware/decoder verification.


## Android asset-pack adaptation — 2026-12-26

Inspected `native/assets-android/` at the OpenWalkman reference. The Android `ui/` directory contains cassette shell/reel artwork and animation frames, transport/favourite controls, library-category symbols, equalizer illustrations and notification controls. The `devices/` directory is largely product/device imagery.

The repository `NOTICE` explicitly excludes third-party branded visual assets, Sony marks, Sony product renders and non-OFL fonts from the MIT grant. Velora therefore does not bundle those PNG/JPEG assets. The Android asset pack is used as a layout, mechanical-animation and interaction reference only; Velora's cassette-deck artwork is drawn natively in Compose with original shapes and its own typography/branding.

The first UI adaptation adds a user-selectable cassette-deck presentation alongside album artwork. Its two reels animate while Media3 reports playback active and hold still while paused. It does not alter audio samples, queue state, notification controls or output routing. Additional library/notification icon refinements remain separate work and must use original or permissively licensed assets.


## Direct Source integration update — 2026-12-26

- Exposed the existing DSP master bypass as the reference-style **Direct Source** control.
- Direct Source disables the full Velora PCM DSP chain (preamp/output gain, graphic and parametric EQ, shelf filters, phase/vinyl processing and limiter) while retaining the user's settings for when bypass is turned off.
- It also disables Velora-created Android session Equalizer, BassBoost and Virtualizer effects while active; their saved preferences remain intact and their controls are disabled until Direct Source is off.
- Added a regression test enabling every internal DSP stage while Direct Source is active and asserting unchanged finite float samples.
- This is a software bypass, not a claim of bit-perfect DAC output: Android/OEM audio processing, system volume, resampling and the physical output route remain outside Velora's control.


## Ultra-update implementation log

### TTML lyrics parsing foundation
- Added an offline TTML parser for timed paragraph cues, nested timed spans, clock and offset time expressions, frame/tick timing, sorting, and caller-provided lyric offset.
- XML parsing disables external entity/DTD access where supported by the Android XML provider; malformed or unsupported documents return an empty result instead of crashing playback.
- This is parser-level support only. Sidecar discovery, automatic metadata extraction, synchronized lyrics UI, tap-to-seek and device verification remain outstanding and are not marked complete.


## Complete Android parity inventory — OpenWalkman v1.6.4f

This inventory is intentionally exhaustive across OpenWalkman's Android-facing README, Android Java layer, native audio modules, and verification notes. Each row must be implemented or explicitly classified as not applicable / blocked by Android or hardware. A checkbox is not evidence of completion.

### Playback, session and output
- [ ] Supported PCM/container/codec matrix: FLAC, WAV, AIFF, ALAC, MP3, AAC, Ogg Vorbis; confirm actual Media3 decoder availability per Android version.
- [ ] DSF and DFF metadata/container handling; malformed/truncated-file behavior.
- [ ] Gapless transitions with measured boundary behavior.
- [ ] Optional configurable crossfade and interaction with gapless, seek, shuffle and repeat.
- [ ] Queue traversal, repeat off/all/one, shuffle, drag reorder, Play Next, append, persistent playlists and bookmarks.
- [ ] Process-death/session restoration policy, exact position restore, fresh-launch idle behavior.
- [ ] Foreground service, lock-screen/notification artwork, progress, seek, shuffle/repeat and transport controls.
- [ ] Stop-and-close, notification tap-to-open, audio focus, noisy-route handling and interruption recovery.
- [ ] Bluetooth, wired and USB route-change recovery without stale player state or audio bursts.
- [ ] Accurate decoder/source format versus negotiated Android output format reporting.
- [ ] Sample-rate/encoding/channel reporting and explicit unknown/unavailable states.
- [ ] Direct Source software bypass; no bit-perfect claim unless output path and device verify it.

### DSD and high-resolution output
- [ ] DSF/DFF parsing, tags/artwork, seek and invalid-file tests.
- [ ] Streaming DSD-to-PCM decimator path with bounded buffers, no unbounded allocations, measured CPU and latency.
- [ ] Supported DSD64/128/256/512 input rates; unsupported rates must fail safely and be labelled.
- [ ] Near-DSD/resampling fallback only if objectively validated and not marketed as native DSD.
- [ ] USB DAC discovery and capability negotiation using Android-supported APIs.
- [ ] DoP framing, channel packing, marker validation and stream continuity tests.
- [ ] Native DSD/DoP only on compatible Android versions, USB stacks and DACs; otherwise PCM fallback.
- [ ] Output sample-rate negotiation, exclusive/bit-perfect availability reporting, and no false-positive labels.
- [ ] Physical DAC tests for supported rates, channel count, interruptions, disconnect/reconnect and sustained playback.

### DSP and sound adjustment
- [ ] Preserve Velora's existing 31-band EQ and its preset/settings compatibility.
- [ ] Parametric EQ, filter stability, frequency/Q/gain bounds and persistent user presets.
- [ ] Preamp, headroom, limiter/peak protection, clipping and non-finite sample handling.
- [ ] Track/album ReplayGain extraction, selection, preamp and peak protection in the active playback path.
- [ ] Dynamic loudness normalisation and mode interactions.
- [ ] DC phase and vinyl-character controls with honest original Velora naming and off-by-default behavior.
- [ ] DSD remastering feasibility study and objective validation before implementation.
- [ ] Direct Source bypass across every internal and Android-created effect, preserving saved preferences.
- [ ] Frequency response, impulse, channel isolation, silence, clipping, CPU, allocation and latency tests.
- [ ] No Sony proprietary algorithm or trademark-equivalence claim without rights and reproducible evidence.

### Library, folders and metadata
- [ ] SAF single/multiple folder grants, persisted permissions and revoked-grant recovery.
- [ ] Recursive traversal, nested folders, refresh/rescan and inaccessible-file handling.
- [ ] Large-library scan/index performance, cancellation and incremental updates.
- [ ] Songs, albums, artists, genres, favorites, playlists, Hi-Res, lossless and DSD collections.
- [ ] Multi-token search over title, artist, album, genre, year and format.
- [ ] Sort directions/modes, filter combinations and empty/error states.
- [ ] Duplicate detection that does not delete or overwrite user files.
- [ ] Metadata: title, artist, album artist, album, composer, genre, year/date, label, ISRC, track/disc, encoder, duration, bitrate, channels, sample rate, bit depth, file size and artwork details where source exposes them.
- [ ] Embedded artwork extraction/cache, orientation, corrupt art and memory bounds.
- [ ] M3U/playlist import/export, missing-file recovery and playlist editing.
- [ ] Track details and song action sheet: play next, queue, favorite, playlist, metadata.

### Lyrics and analysis
- [ ] LRC and Enhanced LRC parsing, repeated timestamps and offsets.
- [ ] TTML timed paragraphs/spans, frame/tick timing and safe XML handling.
- [ ] Embedded metadata and sidecar .lrc/.elrc/.ttml discovery.
- [ ] Synchronized lyrics view, active-line/word highlight, tap-to-seek and per-track offset.
- [ ] Malformed/large lyrics input limits and encoding fallback.
- [ ] FFT/spectrum, peak meter and bandwidth analysis with sampling/CPU limits.
- [ ] Effective bit-depth only where mathematically measurable; otherwise show unknown.
- [ ] Keep source-decoder measurements separate from DAC/analogue/Bluetooth measurements.

### Cassette, widgets and controls
- [ ] Compose-native original cassette deck, reel animation and pause/seek state synchronization.
- [ ] Original cassette skins, labels, transport affordances and accessibility.
- [ ] Standard home-screen widget and cassette widget: artwork/title/artist/progress/play-pause/next/previous.
- [ ] Widget update throttling, process restart, multiple instances, resize and launcher compatibility.
- [ ] Hardware volume-rocker deck shortcuts only when user-enabled and platform-safe.
- [ ] FF/REW, hold/chord/HOT LINE/eject interactions only where Android permits and with accessible alternatives.
- [ ] Home/Library/Queue/Favorites/Sound/Device/Lyrics/Info navigation and gesture parity translated to Android.

### Bluetooth, headphones and platform integrations
- [ ] Bluetooth device/route state, reconnect and media-button behavior.
- [ ] Codec display only from reliable Android route/device APIs; do not infer unsupported codec.
- [ ] Sony headset model/battery/left-right/case telemetry only where publicly exposed and permission-compliant.
- [ ] Noise-cancelling/ambient controls only for supported devices and accessible protocols; no fake controls.
- [ ] Restore previous headphone state after temporary ambient/HOT LINE action where supported.
- [ ] Android Auto media browsing/session compatibility investigation and tests.
- [ ] Free GitHub release check, APK update prompt, signature/version compatibility and user-confirmed install flow.

### UI, accessibility, legal and delivery
- [ ] Now Playing, album carousel, cassette mode, Library, Queue, Favorites, Sound Adjustment, Device, Lyrics and Track Details parity review.
- [ ] Responsive layout, gestures, motion, typography, contrast, touch targets and accessibility labels.
- [ ] Original Velora icon, artwork, cassette assets and notification graphics.
- [ ] No Sony/Walkman marks, Sony product renders, excluded fonts or third-party assets outside their licences.
- [ ] Preserve MIT notices for any adapted OpenWalkman source; separately audit dependencies and bundled assets.
- [ ] CI: unit tests, lint, debug APK, emulator/service/manifest tests, artifact checksum.
- [ ] Physical test matrix: Android versions, wired, Bluetooth, USB DAC, widgets, background/lock screen, long playback and rapid switching.
- [ ] CPU, memory, battery, thermal and audio-glitch profiling; record device/model/OS and test conditions.
- [ ] Final known-limitations document; no feature marked complete solely because a setting or parser exists.

### Android non-applicability register
OpenWalkman's Windows-only WASAPI Exclusive, ASIO, Windows SMTC/taskbar thumbnails, Windows installer/shortcuts, desktop keyboard/right-click behavior and desktop GPU rendering are not Android features. Map only to genuine Android equivalents; do not port or advertise them as working on Android.

### Batch implementation gates
1. Repair and pass the existing CI baseline before adding broad changes.
2. Integrate lyrics end-to-end and ReplayGain into the actual metadata/playback path.
3. Complete library/SAF and queue/playlist workflows with regression coverage.
4. Verify Media3 gapless/crossfade and service lifecycle before changing the audio backend.
5. Integrate DSD-to-PCM streaming; separately prototype DoP/USB only behind capability checks and physical DAC tests.
6. Complete widgets, headphone/route integration and Android Auto feasibility.
7. Finish UI/accessibility/legal review, then run the full CI and physical-device matrix.

No phase is to be reported complete until its implementation and verification evidence are recorded. This is a complete work register, not a statement that all listed features are already implemented.
