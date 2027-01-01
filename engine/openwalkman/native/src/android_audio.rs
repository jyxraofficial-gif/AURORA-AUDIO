//! Android deep-buffer AAudio output backend and RT thread priority helpers.
//!
//! Why this exists instead of relying on `cpal`'s minimal AAudio wrapper:
//! - `cpal 0.16.0` opens AAudio with `AAUDIO_PERFORMANCE_MODE_NONE` and never calls
//!   `AAudioStream_setBufferSizeInFrames()`, leaving Android's active hardware FIFO at
//!   only ~2 bursts (~10–20 ms), which underruns instantly when opening Chrome tabs or apps.
//! - This backend opens AAudio with `AudioPerformanceMode::PowerSaving` (AudioFlinger's
//!   deep-buffer media playback path), requests a 250 ms capacity, expands the active FIFO
//!   via `set_buffer_size_in_frames(...)`, and drains our lock-free `PcmRing` with zero
//!   mutexes and zero heap allocations inside the real-time AAudio callback.

use crate::audio_ring::{PcmRing, RenderKernel};
use ndk::audio::{
    AudioCallbackResult, AudioDirection, AudioFormat, AudioPerformanceMode, AudioSharingMode,
    AudioStream, AudioStreamBuilder, AudioStreamState,
};
use std::{
    ffi::c_void,
    sync::{
        atomic::{AtomicBool, AtomicU32, AtomicU64, AtomicU8, Ordering},
        Arc,
    },
};

/// Promotes the current thread to `ANDROID_PRIORITY_AUDIO` (`nice = -16`) so foreground
/// app launches and browser tab loads cannot starve Walkman's audio decoder/DSP thread.
pub fn boost_audio_thread() {
    unsafe {
        // PRIO_PROCESS = 0, pid = 0 (current Linux TID on Android Bionic), nice = -16.
        let _ = libc::setpriority(libc::PRIO_PROCESS, 0, -16);
    }
}

static NEXT_STREAM_GENERATION: std::sync::atomic::AtomicU64 = std::sync::atomic::AtomicU64::new(1);

pub struct AndroidAudioStream {
    stream: Option<AudioStream>,
    pub ring: Arc<PcmRing>,
    pub count: Arc<AtomicU64>,
    pub failed: Arc<AtomicBool>,
    pub rate: u32,
    pub channels: u16,
    pub bits: u16,
    pub format: &'static str,
    #[cfg_attr(target_os = "android", allow(dead_code))]
    pub generation: u64,
    pub active_gen: Arc<std::sync::atomic::AtomicU64>,
}

impl Drop for AndroidAudioStream {
    fn drop(&mut self) {
        // The stream is !Send and is dropped on its owning audio worker. Wait briefly
        // for asynchronous transitions, request stop only from an active state, then
        // let ndk's close path perform the framework callback shutdown/join.
        self.active_gen
            .store(u64::MAX, std::sync::atomic::Ordering::Release);
        if let Some(stream) = self.stream.take() {
            settle_aaudio_stream(&stream);
            // ndk 0.9's AudioStream::drop wraps AAudioStream_close in unwrap(). Keep
            // that upstream panic from unwinding through Player teardown. The native
            // close path is still invoked exactly once; no callback context is copied
            // or retained separately from the stream wrapper.
            let _ = std::panic::catch_unwind(std::panic::AssertUnwindSafe(|| drop(stream)));
        }
    }
}

impl AndroidAudioStream {
    pub fn fence_callbacks(&self) {
        self.active_gen
            .store(u64::MAX, std::sync::atomic::Ordering::Release);
    }
}

const AAUDIO_TEARDOWN_BUDGET: std::time::Duration = std::time::Duration::from_millis(350);

fn settle_aaudio_stream(stream: &AudioStream) {
    use crate::app::aaudio_teardown::{next_action, Action};
    use std::time::Instant;

    let deadline = Instant::now() + AAUDIO_TEARDOWN_BUDGET;
    let mut state = stream.state();
    let mut stop_requested = false;

    loop {
        let timed_out = Instant::now() >= deadline;
        match next_action(map_aaudio_state(state), stop_requested, timed_out) {
            Action::Close => return,
            Action::RequestStop => {
                stop_requested = true;
                if stream.request_stop().is_err() {
                    return;
                }
                state = stream.state();
            }
            Action::Wait => {
                let remaining = deadline.saturating_duration_since(Instant::now());
                if remaining.is_zero() {
                    return;
                }
                let timeout_ns = remaining.as_nanos().min(i64::MAX as u128) as i64;
                match stream.wait_for_state_change(state, timeout_ns) {
                    Ok(next) => state = next,
                    Err(_) => return,
                }
            }
        }
    }
}

fn map_aaudio_state(state: AudioStreamState) -> crate::app::aaudio_teardown::State {
    use crate::app::aaudio_teardown::State as S;
    match state {
        AudioStreamState::Starting => S::Starting,
        AudioStreamState::Started => S::Started,
        AudioStreamState::Pausing => S::Pausing,
        AudioStreamState::Paused => S::Paused,
        AudioStreamState::Flushing => S::Flushing,
        AudioStreamState::Flushed => S::Flushed,
        AudioStreamState::Stopping => S::Stopping,
        AudioStreamState::Stopped => S::Stopped,
        AudioStreamState::Disconnected => S::Disconnected,
        AudioStreamState::Closing => S::Closing,
        AudioStreamState::Closed => S::Closed,
        AudioStreamState::Open => S::Open,
        AudioStreamState::Uninitialized => S::Uninitialized,
        AudioStreamState::Unknown => S::Unknown,
        _ => S::Unknown,
    }
}

impl AndroidAudioStream {
    /// Opens a deep-buffer Android AAudio output stream backed by a lock-free `PcmRing`.
    /// Tries `PCM_Float` first (lossless 32-bit float into AudioFlinger), then falls back to
    /// `PCM_I16` if the device rejects float output.
    pub fn open(
        requested_rate: u32,
        strict: bool,
        volume: Arc<AtomicU8>,
        mix: Option<Arc<AtomicU32>>,
        fade_from: Option<(Arc<AtomicU32>, f64)>,
        paused: Arc<AtomicBool>,
    ) -> Result<Self, String> {
        if requested_rate > i32::MAX as u32 {
            return Err("Requested AAudio sample rate is out of range".into());
        }
        // Try native requested rate in float first, then system-negotiated rate (0 = unspecified),
        // then PCM_I16 as universal fallback.
        let attempts: &[(i32, AudioFormat)] = if strict {
            &[
                (requested_rate as i32, AudioFormat::PCM_Float),
                (requested_rate as i32, AudioFormat::PCM_I16),
            ]
        } else {
            &[
                (requested_rate as i32, AudioFormat::PCM_Float),
                (0, AudioFormat::PCM_Float),
                (requested_rate as i32, AudioFormat::PCM_I16),
                (0, AudioFormat::PCM_I16),
            ]
        };

        let mut last_err = String::from("Unable to open Android AAudio stream");
        for &(rate_req, fmt) in attempts {
            match Self::try_open_one(
                rate_req,
                requested_rate,
                fmt,
                strict,
                volume.clone(),
                mix.clone(),
                fade_from.clone(),
                paused.clone(),
            ) {
                Ok(out) => return Ok(out),
                Err(e) => last_err = e,
            }
        }
        Err(last_err)
    }

    #[allow(clippy::too_many_arguments)]
    fn try_open_one(
        rate_req: i32,
        requested_rate: u32,
        fmt: AudioFormat,
        strict: bool,
        volume: Arc<AtomicU8>,
        mix: Option<Arc<AtomicU32>>,
        fade_from: Option<(Arc<AtomicU32>, f64)>,
        paused: Arc<AtomicBool>,
    ) -> Result<Self, String> {
        let est_rate = if rate_req > 0 {
            rate_req as u32
        } else {
            requested_rate.max(48_000)
        };
        let ring = Arc::new(PcmRing::for_stereo_rate(est_rate));
        let count = Arc::new(AtomicU64::new(0));
        let failed = Arc::new(AtomicBool::new(false));

        // Request ~250 ms capacity so AudioFlinger allocates a deep media buffer.
        let desired_cap = ((est_rate as i32) / 4).clamp(4_096, 96_000);

        let mut builder = AudioStreamBuilder::new()
            .map_err(|e| format!("AAudio builder error: {e:?}"))?
            .direction(AudioDirection::Output)
            .sharing_mode(AudioSharingMode::Shared)
            .performance_mode(AudioPerformanceMode::PowerSaving)
            .channel_count(2)
            .format(fmt)
            .buffer_capacity_in_frames(desired_cap);

        if rate_req > 0 {
            builder = builder.sample_rate(rate_req);
        }
        let (output_bits, output_format) = match fmt {
            AudioFormat::PCM_Float => (32, "PCM float"),
            _ => (16, "PCM signed 16-bit"),
        };

        // Lazy-initialize RenderKernel on the first callback using the stream's ACTUAL
        // negotiated sample rate and channel count (zero allocations on subsequent callbacks).
        let cb_ring = ring.clone();
        let cb_count = count.clone();
        let mut kernel: Option<RenderKernel> = None;

        let stream_gen = NEXT_STREAM_GENERATION.fetch_add(1, Ordering::AcqRel);
        let active_gen = std::sync::Arc::new(std::sync::atomic::AtomicU64::new(stream_gen));
        let cb_gen = active_gen.clone();
        let err_gen = active_gen.clone();
        let callback_failed = failed.clone();
        let err_flag = failed.clone();
        let stream = builder
            .data_callback(Box::new(
                move |stream, data: *mut c_void, num_frames: i32| {
                    let rendered = std::panic::catch_unwind(std::panic::AssertUnwindSafe(|| {
                        if num_frames <= 0 {
                            return true;
                        }
                        if data.is_null() {
                            callback_failed.store(true, Ordering::Release);
                            return false;
                        }
                        let channels = stream.channel_count();
                        if channels <= 0 {
                            callback_failed.store(true, Ordering::Release);
                            return false;
                        }
                        let ch = channels as usize;
                        let Some(sample_count) = (num_frames as usize).checked_mul(ch) else {
                            callback_failed.store(true, Ordering::Release);
                            return false;
                        };
                        let active = cb_gen.load(Ordering::Acquire) == stream_gen;
                        let sample_rate = stream.sample_rate();
                        match fmt {
                            AudioFormat::PCM_Float => {
                                let out = unsafe {
                                    std::slice::from_raw_parts_mut(data.cast::<f32>(), sample_count)
                                };
                                out.fill(0.0);
                                if !active {
                                    return false;
                                }
                                if sample_rate <= 0 {
                                    callback_failed.store(true, Ordering::Release);
                                    return false;
                                }
                                let k = kernel.get_or_insert_with(|| {
                                    RenderKernel::new(
                                        cb_ring.clone(),
                                        cb_count.clone(),
                                        sample_rate as u32,
                                        ch,
                                        volume.clone(),
                                        mix.clone(),
                                        fade_from.clone(),
                                        paused.clone(),
                                    )
                                });
                                k.render_into(out, 0.0f32, |x| x);
                            }
                            _ => {
                                let out = unsafe {
                                    std::slice::from_raw_parts_mut(data.cast::<i16>(), sample_count)
                                };
                                out.fill(0);
                                if !active {
                                    return false;
                                }
                                if sample_rate <= 0 {
                                    callback_failed.store(true, Ordering::Release);
                                    return false;
                                }
                                let k = kernel.get_or_insert_with(|| {
                                    RenderKernel::new(
                                        cb_ring.clone(),
                                        cb_count.clone(),
                                        sample_rate as u32,
                                        ch,
                                        volume.clone(),
                                        mix.clone(),
                                        fade_from.clone(),
                                        paused.clone(),
                                    )
                                });
                                k.render_into(out, 0i16, |x| {
                                    (x.clamp(-1.0, 1.0) * 32767.0).round() as i16
                                });
                            }
                        }
                        true
                    }));
                    match rendered {
                        Ok(true) => AudioCallbackResult::Continue,
                        Ok(false) => AudioCallbackResult::Stop,
                        Err(_) => {
                            // Never unwind through AAudio's C callback trampoline.
                            callback_failed.store(true, Ordering::Release);
                            AudioCallbackResult::Stop
                        }
                    }
                },
            ))
            .error_callback(Box::new(move |_stream, _err| {
                if err_gen.load(Ordering::Acquire) == stream_gen {
                    err_flag.store(true, Ordering::Release);
                }
            }))
            .open_stream()
            .map_err(|e| format!("AAudio open error: {e:?}"))?;

        let negotiated_rate = stream.sample_rate();
        let negotiated_channels = stream.channel_count();
        if negotiated_rate <= 0 || !(1..=u16::MAX as i32).contains(&negotiated_channels) {
            active_gen.store(u64::MAX, Ordering::Release);
            settle_aaudio_stream(&stream);
            let _ = std::panic::catch_unwind(std::panic::AssertUnwindSafe(|| drop(stream)));
            return Err("AAudio returned an invalid output format".into());
        }
        let actual_rate = negotiated_rate as u32;
        let actual_channels = negotiated_channels as u16;
        if strict && actual_rate != requested_rate {
            active_gen.store(u64::MAX, Ordering::Release);
            settle_aaudio_stream(&stream);
            let _ = std::panic::catch_unwind(std::panic::AssertUnwindSafe(|| drop(stream)));
            return Err(
                "Output format mismatch. Choose another device or disable strict matching.".into(),
            );
        }

        // CRITICAL: AAudio defaults active bufferSizeInFrames to only ~2 bursts (10–20 ms),
        // even when bufferCapacityInFrames is large! Expand active FIFO up to ~250 ms (capped
        // cleanly to the stream's actual capacity) so app launches / Chrome tabs never underrun.
        let cap = stream.buffer_capacity_in_frames();
        if cap > 0 {
            let target = ((actual_rate as i32) / 4).min(cap).max(1);
            let _ = stream.set_buffer_size_in_frames(target);
        }

        Ok(Self {
            stream: Some(stream),
            ring,
            count,
            failed,
            rate: actual_rate,
            channels: actual_channels,
            bits: output_bits,
            format: output_format,
            generation: stream_gen,
            active_gen: active_gen.clone(),
        })
    }

    pub fn play(&self) -> Result<(), String> {
        self.stream
            .as_ref()
            .ok_or_else(|| "AAudio stream is already closing".to_owned())?
            .request_start()
            .map_err(|e| format!("AAudio start error: {e:?}"))
    }

    pub fn pause(&self) {
        if let Some(stream) = self.stream.as_ref() {
            let _ = stream.request_pause();
        }
    }

    #[cfg_attr(target_os = "android", allow(dead_code))]
    pub fn can_reuse_for_rate(&self, requested_rate: u32) -> bool {
        self.stream.is_some()
            && self.rate == requested_rate
            && !self.failed.load(std::sync::atomic::Ordering::Acquire)
    }
}

pub fn fence_android_audio_stream(stream: &AndroidAudioStream) {
    stream.fence_callbacks();
}
