//! Streaming linear PCM sample-rate converter used between decoder and AAudio ring.
//! It runs on the decoder worker (never the real-time callback), preserves fractional phase
//! and one-frame history across decode chunks, and supports mono/stereo interleaved f32.

pub struct PcmResampler {
    source_rate: u32, output_rate: u32, channels: usize, phase: f64, pending: Vec<f32>,
}
impl PcmResampler {
    pub fn new(source_rate: u32, output_rate: u32, channels: usize) -> Result<Self, &'static str> {
        if !(8_000..=384_000).contains(&source_rate) || !(8_000..=384_000).contains(&output_rate) || !(1..=2).contains(&channels) {
            return Err("Unsupported PCM resampler format");
        }
        Ok(Self { source_rate, output_rate, channels, phase: 0.0, pending: Vec::with_capacity(16_384) })
    }
    /// Appends converted interleaved samples to output; caller owns/reuses its output buffer.
    pub fn process(&mut self, input: &[f32], output: &mut Vec<f32>) {
        output.clear();
        let aligned = input.len() - (input.len() % self.channels);
        self.pending.extend_from_slice(&input[..aligned]);
        let frames = self.pending.len() / self.channels;
        if frames < 2 { return; }
        let step = self.source_rate as f64 / self.output_rate as f64;
        while self.phase + 1.0 < frames as f64 {
            let index = self.phase.floor() as usize;
            let fraction = (self.phase - index as f64) as f32;
            let a = index * self.channels; let b = a + self.channels;
            for channel in 0..self.channels {
                let x0 = self.pending[a + channel]; let x1 = self.pending[b + channel];
                output.push(x0 + (x1 - x0) * fraction);
            }
            self.phase += step;
        }
        let consumed = (self.phase.floor() as usize).min(frames - 1);
        if consumed > 0 { self.pending.drain(..consumed * self.channels); self.phase -= consumed as f64; }
    }
    #[cfg(test)] fn pending_frames(&self) -> usize { self.pending.len() / self.channels }
}
#[cfg(test)] mod tests {
    use super::*;
    #[test] fn preserves_dc_and_converts_44100_to_48000_across_chunk_boundaries() {
        let mut r = PcmResampler::new(44_100, 48_000, 2).unwrap(); let mut out = Vec::new(); let mut total = 0;
        for _ in 0..10 { r.process(&vec![0.25; 441 * 2], &mut out); assert!(out.iter().all(|v| (*v - 0.25).abs() < 1e-6)); total += out.len()/2; }
        assert!((total as isize - 4_800).abs() <= 2, "got {total} frames"); assert!(r.pending_frames() >= 1);
    }
    #[test] fn downsampling_preserves_stereo_channels_and_expected_frame_count() {
        let mut r = PcmResampler::new(96_000, 48_000, 2).unwrap();
        let input: Vec<f32> = (0..960).flat_map(|i| [i as f32, -(i as f32)]).collect(); let mut out = Vec::new(); r.process(&input, &mut out);
        assert!((out.len()/2) as isize - 479 <= 1); assert!(out.chunks_exact(2).all(|p| (p[0]+p[1]).abs() < 1e-5));
    }
    #[test] fn rejects_invalid_rates_and_channel_layouts() { assert!(PcmResampler::new(0,48_000,2).is_err()); assert!(PcmResampler::new(44_100,48_000,6).is_err()); }
}