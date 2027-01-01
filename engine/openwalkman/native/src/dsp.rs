//! Native Rust Walkman Sound Adjustment DSP engine.
//! State machine, preset curves, and mode taxonomy match Sony Sound Adjustment v3.0.2;
//! all signal-processing algorithms are clean, original real-time Rust implementations
//! with f64 filter states, zero-click live reconfiguration, and bit-exact Direct Source bypass.

pub const HZ: [u32; 10] = [31, 62, 125, 250, 500, 1000, 2000, 4000, 8000, 16000];
pub const GRAPHIC_HZ: [u32; 10] = HZ;

#[derive(Clone, Copy, Debug, Default, PartialEq, Eq)]
pub enum EqFilterType {
    #[default]
    Peaking,
    LowShelf,
    HighShelf,
    LowPass,
    HighPass,
    Notch,
    BandPass,
}

impl EqFilterType {
    pub const ALL: [Self; 7] = [
        Self::Peaking,
        Self::LowShelf,
        Self::HighShelf,
        Self::LowPass,
        Self::HighPass,
        Self::Notch,
        Self::BandPass,
    ];

    pub fn key(self) -> &'static str {
        match self {
            Self::Peaking => "peaking",
            Self::LowShelf => "low_shelf",
            Self::HighShelf => "high_shelf",
            Self::LowPass => "low_pass",
            Self::HighPass => "high_pass",
            Self::Notch => "notch",
            Self::BandPass => "band_pass",
        }
    }

    pub fn label(self) -> &'static str {
        match self {
            Self::Peaking => "Peak",
            Self::LowShelf => "Low shelf",
            Self::HighShelf => "High shelf",
            Self::LowPass => "Low-pass",
            Self::HighPass => "High-pass",
            Self::Notch => "Notch",
            Self::BandPass => "Band-pass",
        }
    }

    pub fn from_key(key: &str) -> Option<Self> {
        Self::ALL.into_iter().find(|filter| filter.key() == key)
    }
}

#[derive(Clone, Copy, Debug, PartialEq)]
pub struct ParametricBand {
    pub enabled: bool,
    pub filter: EqFilterType,
    pub frequency_hz: f32,
    pub q: f32,
    pub gain_db: f32,
}

impl Default for ParametricBand {
    fn default() -> Self {
        Self {
            enabled: false,
            filter: EqFilterType::Peaking,
            frequency_hz: 1000.0,
            q: 1.0,
            gain_db: 0.0,
        }
    }
}

impl ParametricBand {
    pub fn to_json(self) -> serde_json::Value {
        serde_json::json!({
            "enabled": self.enabled,
            "filter": self.filter.key(),
            "frequency_hz": self.frequency_hz,
            "q": self.q,
            "gain_db": self.gain_db,
        })
    }

    pub fn from_json(value: &serde_json::Value) -> Option<Self> {
        let number = |key: &str, default: f32, min: f32, max: f32| {
            let value = value
                .get(key)
                .and_then(serde_json::Value::as_f64)
                .unwrap_or(default as f64) as f32;
            Some(if value.is_finite() {
                value.clamp(min, max)
            } else {
                default
            })
        };
        let filter = value
            .get("filter")
            .and_then(serde_json::Value::as_str)
            .and_then(EqFilterType::from_key)
            .unwrap_or_default();
        Some(Self {
            enabled: value
                .get("enabled")
                .and_then(serde_json::Value::as_bool)
                .unwrap_or(false),
            filter,
            frequency_hz: number("frequency_hz", 1000.0, 10.0, 40_000.0)?,
            q: number("q", 1.0, 0.1, 18.0)?,
            gain_db: number("gain_db", 0.0, -24.0, 24.0)?,
        })
    }
}

#[derive(Clone, Copy, Debug, Default, PartialEq, Eq)]
pub enum ReplayGainMode {
    Track,
    Album,
    #[default]
    Off,
}

impl ReplayGainMode {
    pub fn key(self) -> &'static str {
        match self {
            Self::Track => "track",
            Self::Album => "album",
            Self::Off => "off",
        }
    }

    pub fn from_key(key: &str) -> Self {
        match key {
            "track" => Self::Track,
            "album" => Self::Album,
            _ => Self::Off,
        }
    }
}

#[derive(Clone, Copy, Debug, Default, PartialEq)]
pub struct ReplayGainTags {
    pub track_gain_db: Option<f32>,
    pub track_peak: Option<f32>,
    pub album_gain_db: Option<f32>,
    pub album_peak: Option<f32>,
}

impl ReplayGainTags {
    pub fn from_metadata(metadata: &serde_json::Value) -> Self {
        fn parse_number(value: &serde_json::Value, decibels: bool) -> Option<f32> {
            let parsed = if let Some(number) = value.as_f64() {
                number as f32
            } else {
                let text = value.as_str()?.trim();
                let text = if decibels {
                    text.strip_suffix("dB").unwrap_or(text).trim()
                } else {
                    text
                };
                text.parse::<f32>().ok()?
            };
            parsed.is_finite().then_some(parsed)
        }

        Self {
            track_gain_db: parse_number(&metadata["rg_track_gain"], true),
            track_peak: parse_number(&metadata["rg_track_peak"], false).filter(|peak| *peak > 0.0),
            album_gain_db: parse_number(&metadata["rg_album_gain"], true),
            album_peak: parse_number(&metadata["rg_album_peak"], false).filter(|peak| *peak > 0.0),
        }
    }
}

#[derive(Clone, Copy, Debug, PartialEq)]
pub struct ReplayGain {
    pub mode: ReplayGainMode,
    pub tags: ReplayGainTags,
    pub preamp_db: f32,
    pub prevent_clipping: bool,
}

impl Default for ReplayGain {
    fn default() -> Self {
        Self {
            mode: ReplayGainMode::Off,
            tags: ReplayGainTags::default(),
            preamp_db: 0.0,
            prevent_clipping: true,
        }
    }
}

impl ReplayGain {
    pub fn linear_gain(self) -> f64 {
        if self.mode == ReplayGainMode::Off {
            return 1.0;
        }
        let (gain_db, peak) = match self.mode {
            ReplayGainMode::Track => (
                self.tags.track_gain_db.or(self.tags.album_gain_db),
                self.tags.track_peak.or(self.tags.album_peak),
            ),
            ReplayGainMode::Album => (
                self.tags.album_gain_db.or(self.tags.track_gain_db),
                self.tags.album_peak.or(self.tags.track_peak),
            ),
            ReplayGainMode::Off => return 1.0,
        };
        let preamp = if self.preamp_db.is_finite() {
            self.preamp_db.clamp(-24.0, 24.0)
        } else {
            0.0
        };
        let gain_db = gain_db.filter(|gain| gain.is_finite()).unwrap_or(0.0) + preamp;
        let mut gain = 10f64.powf((gain_db.clamp(-48.0, 24.0) as f64) / 20.0);
        if self.prevent_clipping {
            if let Some(peak) = peak.filter(|peak| peak.is_finite() && *peak > 0.0) {
                gain = gain.min(1.0 / peak as f64);
            }
        }
        gain
    }
}

/// Exact Sony Walkman NW-A300 10-band EQ presets (half-dB steps from MockAudioManagerAccess).
#[derive(Clone, Copy, Debug, Default, PartialEq, Eq)]
pub enum EqPreset {
    #[default]
    Off = 0,
    Bright = 1,
    Excited = 2,
    Mellow = 3,
    Relaxed = 4,
    Vocal = 5,
    Custom1 = 6,
    Custom2 = 7,
}

impl EqPreset {
    pub const ALL: [Self; 8] = [
        Self::Off,
        Self::Bright,
        Self::Excited,
        Self::Mellow,
        Self::Relaxed,
        Self::Vocal,
        Self::Custom1,
        Self::Custom2,
    ];
    pub fn from_index(idx: usize) -> Self {
        Self::ALL.get(idx).copied().unwrap_or(Self::Off)
    }
    pub fn index(self) -> usize {
        self as usize
    }
    pub fn label(self) -> &'static str {
        match self {
            Self::Off => "Flat",
            Self::Bright => "Bright",
            Self::Excited => "Excited",
            Self::Mellow => "Mellow",
            Self::Relaxed => "Relaxed",
            Self::Vocal => "Vocal",
            Self::Custom1 => "Custom 1",
            Self::Custom2 => "Custom 2",
        }
    }
    pub fn is_custom(self) -> bool {
        matches!(self, Self::Custom1 | Self::Custom2)
    }
    /// Factory Sony Walkman 10-band dB curve (None for Custom 1 / Custom 2).
    pub fn factory_bands(self) -> Option<[f32; 10]> {
        match self {
            Self::Off => Some([0.0; 10]),
            Self::Bright => Some([4.0, 4.0, 0.0, 0.0, 0.0, 2.0, 5.0, 3.0, 1.0, 0.0]),
            Self::Excited => Some([10.0, 10.0, 10.0, 6.0, -3.0, 0.0, 1.0, 4.0, 5.0, 9.0]),
            Self::Mellow => Some([0.0, 0.0, 0.0, 1.0, 1.0, 2.0, 0.0, 0.0, -1.0, 0.0]),
            Self::Relaxed => Some([2.0, 3.0, 1.0, -2.0, -2.0, 0.0, 1.5, 0.0, 0.0, 5.0]),
            Self::Vocal => Some([0.0, 0.0, 1.0, 1.0, 3.0, 3.0, 1.0, 1.0, 1.0, -2.0]),
            Self::Custom1 | Self::Custom2 => None,
        }
    }
}

/// All 6 Sony Walkman NW-A300 DC Phase Linearizer filter types (`dc_phase_linearizer_filter_type_array`).
#[derive(Clone, Copy, Debug, Default, PartialEq, Eq)]
pub enum DcPhaseType {
    ALow = 0,
    #[default]
    AStandard = 1,
    AHigh = 2,
    BLow = 3,
    BStandard = 4,
    BHigh = 5,
}

impl DcPhaseType {
    pub const ALL: [Self; 6] = [
        Self::ALow,
        Self::AStandard,
        Self::AHigh,
        Self::BLow,
        Self::BStandard,
        Self::BHigh,
    ];
    pub fn from_index(idx: usize) -> Self {
        Self::ALL.get(idx).copied().unwrap_or(Self::AStandard)
    }
    pub fn index(self) -> usize {
        self as usize
    }
    pub fn label(self) -> &'static str {
        match self {
            Self::ALow => "Type A LOW",
            Self::AStandard => "Type A STANDARD",
            Self::AHigh => "Type A HIGH",
            Self::BLow => "Type B LOW",
            Self::BStandard => "Type B STANDARD",
            Self::BHigh => "Type B HIGH",
        }
    }
    pub fn short_label(self) -> &'static str {
        match self {
            Self::ALow => "A · Low",
            Self::AStandard => "A · Std",
            Self::AHigh => "A · High",
            Self::BLow => "B · Low",
            Self::BStandard => "B · Std",
            Self::BHigh => "B · High",
        }
    }
    /// Corner frequency (Hz) and cascaded all-pass stages (1 = Type A, 2 = Type B).
    pub fn params(self) -> (f64, usize) {
        match self {
            Self::ALow => (32.0, 1),
            Self::AStandard => (64.0, 1),
            Self::AHigh => (108.0, 1),
            Self::BLow => (32.0, 2),
            Self::BStandard => (64.0, 2),
            Self::BHigh => (108.0, 2),
        }
    }
}

/// All 4 Sony Walkman NW-A300 Vinyl Processor modes (`vinyl_processor_type_array`).
#[derive(Clone, Copy, Debug, Default, PartialEq, Eq)]
pub enum VinylMode {
    #[default]
    Standard = 0,
    ArmResonance = 1,
    Turntable = 2,
    SurfaceNoise = 3,
}

impl VinylMode {
    pub const ALL: [Self; 4] = [
        Self::Standard,
        Self::ArmResonance,
        Self::Turntable,
        Self::SurfaceNoise,
    ];
    pub fn from_index(idx: usize) -> Self {
        Self::ALL.get(idx).copied().unwrap_or(Self::Standard)
    }
    pub fn index(self) -> usize {
        self as usize
    }
    pub fn label(self) -> &'static str {
        match self {
            Self::Standard => "Standard",
            Self::ArmResonance => "Arm resonance",
            Self::Turntable => "Turntable",
            Self::SurfaceNoise => "Surface noise",
        }
    }
}

#[derive(Clone, Copy, Debug, PartialEq)]
pub struct Effects {
    pub eq_on: bool,
    pub dsee_ultimate: bool,
    pub dc_phase_on: bool,
    pub dc_phase_type: DcPhaseType,
    pub normalize: bool,
    pub vinyl_on: bool,
    pub vinyl_mode: VinylMode,
    pub clear_audio_plus: bool,
    pub dsd_remastering: bool,
    pub listening: usize,
}

impl Default for Effects {
    fn default() -> Self {
        Self {
            eq_on: false,
            dsee_ultimate: false,
            dc_phase_on: false,
            dc_phase_type: DcPhaseType::AStandard,
            normalize: false,
            vinyl_on: false,
            vinyl_mode: VinylMode::Standard,
            clear_audio_plus: false,
            dsd_remastering: false,
            listening: 0,
        }
    }
}

impl Effects {
    pub fn any_dsp_enabled(self, bands: [f32; 10]) -> bool {
        self.clear_audio_plus
            || self.dsd_remastering
            || self.dsee_ultimate
            || self.dc_phase_on
            || self.normalize
            || self.vinyl_on
            || self.listening != 0
            || (self.eq_on && bands.iter().any(|&b| b.abs() > 0.01))
    }
    pub fn active_mode_tag(self, direct: bool) -> &'static str {
        if direct {
            "Direct"
        } else if self.dsd_remastering {
            "DSD64 Remastering → PCM"
        } else if self.clear_audio_plus {
            "ClearAudio+"
        } else {
            "DSP"
        }
    }
}

/// Complete live-swappable Sound Adjustment configuration snapshot.
#[derive(Clone, Copy, Debug, PartialEq)]
pub struct LiveConfig {
    pub direct: bool,
    pub bands: [f32; 10],
    pub graphic_bands: [f32; 10],
    pub parametric_bands: [ParametricBand; 5],
    pub preamp_db: f32,
    pub replay_gain: ReplayGain,
    pub fx: Effects,
}

impl LiveConfig {
    pub fn has_effects(self) -> bool {
        !self.direct
            && (self.fx.any_dsp_enabled(self.graphic_bands)
                || self.preamp_db.abs() > 0.01
                || self.parametric_bands.iter().any(|band| band.enabled))
    }

    pub fn needs_processing(self) -> bool {
        self.has_effects() || self.replay_gain.mode != ReplayGainMode::Off
    }
}

impl Default for LiveConfig {
    fn default() -> Self {
        Self {
            direct: true,
            bands: [0.0; 10],
            graphic_bands: [0.0; 10],
            parametric_bands: [ParametricBand::default(); 5],
            preamp_db: 0.0,
            replay_gain: ReplayGain::default(),
            fx: Effects::default(),
        }
    }
}

/// Signature ClearAudio+ 10-band clarity curve (subtle V-balanced presence).
const CLEAR_AUDIO_EQ: [f32; 10] = [2.0, 1.5, 0.0, -0.5, 0.5, 1.5, 2.0, 2.5, 2.0, 1.5];

/// Transposed Direct Form II biquad in f64 for rock-solid precision up to 384 kHz.
#[derive(Clone, Copy, Debug, Default)]
struct Biquad {
    b0: f64,
    b1: f64,
    b2: f64,
    a1: f64,
    a2: f64,
    z1: [f64; 2],
    z2: [f64; 2],
    active: bool,
}

impl Biquad {
    fn identity() -> Self {
        Self {
            b0: 1.0,
            ..Default::default()
        }
    }
    fn set_peaking(&mut self, hz: f64, rate: f64, db: f64, q: f64) {
        if db.abs() < 0.01 || hz >= rate * 0.48 || hz <= 1.0 {
            self.active = false;
            self.b0 = 1.0;
            self.b1 = 0.0;
            self.b2 = 0.0;
            self.a1 = 0.0;
            self.a2 = 0.0;
            return;
        }
        let a = 10f64.powf(db / 40.0);
        let w = std::f64::consts::TAU * hz / rate;
        let alpha = w.sin() / (2.0 * q);
        let cos_w = w.cos();
        let norm = 1.0 + alpha / a;
        self.b0 = (1.0 + alpha * a) / norm;
        self.b1 = (-2.0 * cos_w) / norm;
        self.b2 = (1.0 - alpha * a) / norm;
        self.a1 = (-2.0 * cos_w) / norm;
        self.a2 = (1.0 - alpha / a) / norm;
        self.active = true;
    }
    fn set_parametric(&mut self, band: ParametricBand, rate: f64) {
        if !band.enabled {
            self.active = false;
            self.b0 = 1.0;
            self.b1 = 0.0;
            self.b2 = 0.0;
            self.a1 = 0.0;
            self.a2 = 0.0;
            return;
        }
        let hz = if band.frequency_hz.is_finite() {
            (band.frequency_hz as f64).clamp(10.0, rate * 0.45)
        } else {
            1000.0f64.min(rate * 0.45)
        };
        let q = if band.q.is_finite() {
            (band.q as f64).clamp(0.1, 18.0)
        } else {
            1.0
        };
        let gain = if band.gain_db.is_finite() {
            (band.gain_db as f64).clamp(-24.0, 24.0)
        } else {
            0.0
        };
        match band.filter {
            EqFilterType::Peaking => self.set_peaking(hz, rate, gain, q),
            EqFilterType::LowShelf => self.set_shelf(hz, rate, gain, q, true),
            EqFilterType::HighShelf => self.set_shelf(hz, rate, gain, q, false),
            EqFilterType::LowPass => self.set_lowpass(hz, rate, q),
            EqFilterType::HighPass => self.set_highpass(hz, rate, q),
            EqFilterType::Notch => self.set_notch(hz, rate, q),
            EqFilterType::BandPass => self.set_bandpass(hz, rate, q),
        }
    }
    fn set_shelf(&mut self, hz: f64, rate: f64, db: f64, slope: f64, low: bool) {
        if db.abs() < 0.01 {
            self.active = false;
            self.b0 = 1.0;
            self.b1 = 0.0;
            self.b2 = 0.0;
            self.a1 = 0.0;
            self.a2 = 0.0;
            return;
        }
        let a = 10f64.powf(db / 40.0);
        let w = std::f64::consts::TAU * hz / rate;
        let cos_w = w.cos();
        let sin_w = w.sin();
        let s = slope.clamp(0.1, 4.0);
        let alpha = sin_w * 0.5 * (((a + 1.0 / a) * (1.0 / s - 1.0) + 2.0).max(0.0)).sqrt();
        let beta = 2.0 * a.sqrt() * alpha;
        let (b0, b1, b2, a0, a1, a2) = if low {
            (
                a * ((a + 1.0) - (a - 1.0) * cos_w + beta),
                2.0 * a * ((a - 1.0) - (a + 1.0) * cos_w),
                a * ((a + 1.0) - (a - 1.0) * cos_w - beta),
                (a + 1.0) + (a - 1.0) * cos_w + beta,
                -2.0 * ((a - 1.0) + (a + 1.0) * cos_w),
                (a + 1.0) + (a - 1.0) * cos_w - beta,
            )
        } else {
            (
                a * ((a + 1.0) + (a - 1.0) * cos_w + beta),
                -2.0 * a * ((a - 1.0) + (a + 1.0) * cos_w),
                a * ((a + 1.0) + (a - 1.0) * cos_w - beta),
                (a + 1.0) - (a - 1.0) * cos_w + beta,
                2.0 * ((a - 1.0) - (a + 1.0) * cos_w),
                (a + 1.0) - (a - 1.0) * cos_w - beta,
            )
        };
        self.b0 = b0 / a0;
        self.b1 = b1 / a0;
        self.b2 = b2 / a0;
        self.a1 = a1 / a0;
        self.a2 = a2 / a0;
        self.active = true;
    }
    fn set_notch(&mut self, hz: f64, rate: f64, q: f64) {
        let w = std::f64::consts::TAU * hz / rate;
        let alpha = w.sin() / (2.0 * q);
        let cos_w = w.cos();
        let norm = 1.0 + alpha;
        self.b0 = 1.0 / norm;
        self.b1 = -2.0 * cos_w / norm;
        self.b2 = 1.0 / norm;
        self.a1 = self.b1;
        self.a2 = (1.0 - alpha) / norm;
        self.active = true;
    }
    fn set_bandpass(&mut self, hz: f64, rate: f64, q: f64) {
        let w = std::f64::consts::TAU * hz / rate;
        let alpha = w.sin() / (2.0 * q);
        let cos_w = w.cos();
        let norm = 1.0 + alpha;
        self.b0 = alpha / norm;
        self.b1 = 0.0;
        self.b2 = -alpha / norm;
        self.a1 = -2.0 * cos_w / norm;
        self.a2 = (1.0 - alpha) / norm;
        self.active = true;
    }
    fn set_highpass(&mut self, hz: f64, rate: f64, q: f64) {
        let f = hz.clamp(10.0, rate * 0.45);
        let w = std::f64::consts::TAU * f / rate;
        let alpha = w.sin() / (2.0 * q);
        let cos_w = w.cos();
        let norm = 1.0 + alpha;
        self.b0 = ((1.0 + cos_w) * 0.5) / norm;
        self.b1 = -(1.0 + cos_w) / norm;
        self.b2 = ((1.0 + cos_w) * 0.5) / norm;
        self.a1 = (-2.0 * cos_w) / norm;
        self.a2 = (1.0 - alpha) / norm;
        self.active = true;
    }
    #[allow(dead_code)]
    fn set_lowpass(&mut self, hz: f64, rate: f64, q: f64) {
        let f = hz.clamp(10.0, rate * 0.46);
        let w = std::f64::consts::TAU * f / rate;
        let alpha = w.sin() / (2.0 * q);
        let cos_w = w.cos();
        let norm = 1.0 + alpha;
        self.b0 = ((1.0 - cos_w) * 0.5) / norm;
        self.b1 = (1.0 - cos_w) / norm;
        self.b2 = ((1.0 - cos_w) * 0.5) / norm;
        self.a1 = (-2.0 * cos_w) / norm;
        self.a2 = (1.0 - alpha) / norm;
        self.active = true;
    }
    #[inline]
    fn tick(&mut self, ch: usize, x: f64) -> f64 {
        if !self.active {
            return x;
        }
        let y = self.b0 * x + self.z1[ch];
        self.z1[ch] = self.b1 * x - self.a1 * y + self.z2[ch];
        self.z2[ch] = self.b2 * x - self.a2 * y;
        y
    }
}

pub struct Chain {
    rate: u32,
    cfg: LiveConfig,
    /// Smooth 10ms crossfade between bypassed dry and processed wet audio (eliminates toggle pops).
    wet_mix: f32,
    mix_slew: f32,

    // Walkman presets and the graphic EQ share one 10-band filter bank.
    eq: [Biquad; 10],
    parametric_eq: [Biquad; 5],
    eq_headroom: f64,

    // DSEE Ultimate adaptive HF harmonic & transient restorer
    dsee_hp_in: Biquad,
    dsee_hp_air: Biquad,
    dsee_env_fast: f64,
    dsee_env_slow: f64,
    dsee_fast_c: f64,
    dsee_slow_c: f64,

    // DC Phase Linearizer (up to 2 cascaded 1st-order all-pass stages in f64)
    ap_a: f64,
    ap_stages: usize,
    ap_state: [[f64; 2]; 2],

    // Dynamic Normalizer
    mean: f64,
    norm_gain: f64,
    env_c: f64,
    attack_c: f64,
    release_c: f64,

    // Vinyl Processor
    bass: [f64; 2],
    slow: [f64; 2],
    lp_c: f64,
    sub_c: f64,
    vinyl_gate: f64,
    pink: [f64; 3],
    noise: u32,

    // ClearAudio+ VPT Studio stage side high-pass
    vpt_side_hp: Biquad,

    // Universal 1-bit DSD64 Remastering engine (lazily allocated when enabled: 5th-order 1-bit ΔΣ + Kaiser FIR).
    dsd_remaster: Option<Box<crate::dsd_mod::UniversalDsdRemaster>>,
}

pub(crate) fn sanitize_audio_samples(samples: &mut [f32]) {
    for sample in samples {
        if !sample.is_finite() {
            *sample = 0.0;
        }
    }
}

impl Chain {
    pub fn new(rate: u32, cfg: LiveConfig) -> Self {
        let f = rate.max(8000) as f64;
        let coeff = |hz: f64| 1.0 - (-std::f64::consts::TAU * hz / f).exp();
        let initial_wet = if !cfg.has_effects() { 0.0 } else { 1.0 };
        let mut s = Self {
            rate: rate.max(8000),
            cfg,
            wet_mix: initial_wet,
            mix_slew: (1.0 / (0.012 * f as f32)).min(1.0),

            eq: [Biquad::identity(); 10],
            parametric_eq: [Biquad::identity(); 5],
            eq_headroom: 1.0,

            dsee_hp_in: Biquad::identity(),
            dsee_hp_air: Biquad::identity(),
            dsee_env_fast: 0.0,
            dsee_env_slow: 0.0,
            dsee_fast_c: coeff(45.0),
            dsee_slow_c: coeff(3.5),

            ap_a: 0.0,
            ap_stages: 1,
            ap_state: [[0.0; 2]; 2],

            mean: 0.015,
            norm_gain: 1.0,
            env_c: coeff(0.85),
            attack_c: coeff(6.5),
            release_c: coeff(0.22),

            bass: [0.0; 2],
            slow: [0.0; 2],
            lp_c: coeff(130.0),
            sub_c: coeff(38.0),
            vinyl_gate: 0.0,
            pink: [0.0; 3],
            noise: 8753,

            vpt_side_hp: Biquad::identity(),

            dsd_remaster: if !cfg.direct && cfg.fx.dsd_remastering {
                Some(Box::new(crate::dsd_mod::UniversalDsdRemaster::new(
                    rate.max(8000),
                )))
            } else {
                None
            },
        };
        s.dsee_hp_in.set_highpass(4200.0, f, 0.707);
        s.dsee_hp_air.set_highpass(9500.0, f, 0.707);
        s.vpt_side_hp.set_highpass(180.0, f, 0.707);
        s.apply_coefficients();
        s
    }

    /// Smoothly reconfigure live DSP parameters without dropping filter histories or restarting playback.
    pub fn reconfigure(&mut self, cfg: LiveConfig) {
        if self.cfg == cfg {
            return;
        }
        let reset_dsd = !self.cfg.fx.dsd_remastering && cfg.fx.dsd_remastering;
        self.cfg = cfg;
        if reset_dsd {
            if let Some(eng) = &mut self.dsd_remaster {
                eng.reset();
            } else {
                self.dsd_remaster = Some(Box::new(crate::dsd_mod::UniversalDsdRemaster::new(
                    self.rate,
                )));
            }
        }
        self.apply_coefficients();
    }

    fn apply_coefficients(&mut self) {
        let f = self.rate as f64;
        let (active_bands, eq_enabled) = if self.cfg.fx.clear_audio_plus {
            (CLEAR_AUDIO_EQ, true)
        } else {
            (self.cfg.graphic_bands, self.cfg.fx.eq_on)
        };
        let mut max_boost = 0.0f32;
        for (i, &hz) in HZ.iter().enumerate() {
            let db = if eq_enabled && active_bands[i].is_finite() {
                active_bands[i].clamp(-10.0, 10.0)
            } else {
                0.0
            };
            max_boost = max_boost.max(db);
            self.eq[i].set_peaking(hz as f64, f, db as f64, 1.41);
        }
        for (filter, band) in self.parametric_eq.iter_mut().zip(self.cfg.parametric_bands) {
            let enabled = band.enabled && !self.cfg.fx.clear_audio_plus;
            if enabled {
                max_boost = max_boost.max(band.gain_db.clamp(0.0, 24.0));
            }
            filter.set_parametric(ParametricBand { enabled, ..band }, f);
        }
        // Gentle automatic headroom protection when large positive EQ boosts are dialed in.
        let preamp = if self.cfg.preamp_db.is_finite() {
            self.cfg.preamp_db.clamp(-24.0, 12.0)
        } else {
            0.0
        };
        let cut_db = ((max_boost + preamp - 2.0).max(0.0) * 0.42) as f64;
        self.eq_headroom = 10f64.powf(-cut_db / 20.0);

        let (corner, stages) = self.cfg.fx.dc_phase_type.params();
        let k = (std::f64::consts::PI * corner / f).tan();
        self.ap_a = (1.0 - k) / (1.0 + k);
        self.ap_stages = stages;
    }

    pub fn process(&mut self, block: &mut [f32]) {
        sanitize_audio_samples(block);
        let want_wet = if self.cfg.has_effects() {
            1.0f32
        } else {
            0.0f32
        };
        let replay_gain = self.cfg.replay_gain.linear_gain();
        // Bit-exact zero-cost bypass when Direct Source is ON and crossfade has settled.
        if !self.cfg.needs_processing() && self.wet_mix <= 0.0001 {
            self.wet_mix = 0.0;
            return;
        }

        let fx = self.cfg.fx;
        for frame in block.chunks_exact_mut(2) {
            let source = [frame[0], frame[1]];
            let dry = if replay_gain == 1.0 {
                source
            } else {
                [
                    soft_limit(source[0] as f64 * replay_gain) as f32,
                    soft_limit(source[1] as f64 * replay_gain) as f32,
                ]
            };
            let preamp = if self.cfg.direct || !self.cfg.preamp_db.is_finite() {
                1.0
            } else {
                10f64.powf(self.cfg.preamp_db.clamp(-24.0, 12.0) as f64 / 20.0)
            };
            let mut l = source[0] as f64 * replay_gain * preamp;
            let mut r = source[1] as f64 * replay_gain * preamp;

            if !self.cfg.direct && fx.dsd_remastering {
                // Universal 1-bit DSD64 Remastering Engine:
                // Genuine 5th-order 1-bit ΔΣ modulator + 2-stage Kaiser FIR PCM reconstruction (< -115 dBFS).
                let rate = self.rate;
                let eng = self.dsd_remaster.get_or_insert_with(|| {
                    Box::new(crate::dsd_mod::UniversalDsdRemaster::new(rate))
                });
                let outs = eng.tick_stereo(l, r);
                l = outs[0];
                r = outs[1];
            } else if !self.cfg.direct && fx.clear_audio_plus {
                // Exclusive ClearAudio+ Engine: Sony signature clarity EQ + VPT Studio acoustic stage.
                l *= self.eq_headroom;
                r *= self.eq_headroom;
                for bq in &mut self.eq {
                    l = bq.tick(0, l);
                    r = bq.tick(1, r);
                }
                let mid = (l + r) * 0.5;
                let side = (l - r) * 0.5;
                let side_hi = self.vpt_side_hp.tick(0, side);
                let side_lo = side - side_hi;
                // Keep sub-180 Hz bass tight/centered while gently widening studio air.
                let wide_side = side_lo * 0.96 + side_hi * 1.18;
                l = 0.96 * mid + wide_side;
                r = 0.96 * mid - wide_side;
            } else if !self.cfg.direct {
                // Normal Walkman Sound Adjustment stack:
                // 1) 10-Band Equalizer
                if fx.eq_on {
                    l *= self.eq_headroom;
                    r *= self.eq_headroom;
                    for bq in &mut self.eq {
                        l = bq.tick(0, l);
                        r = bq.tick(1, r);
                    }
                }
                for bq in &mut self.parametric_eq {
                    l = bq.tick(0, l);
                    r = bq.tick(1, r);
                }

                // 2) DSEE Ultimate: adaptive upper-band harmonic restoration + transient micro-dynamics
                if fx.dsee_ultimate {
                    let abs_sig = l.abs().max(r.abs());
                    self.dsee_env_fast += self.dsee_fast_c * (abs_sig - self.dsee_env_fast);
                    self.dsee_env_slow += self.dsee_slow_c * (abs_sig - self.dsee_env_slow);
                    // Noise-floor gate: strictly 0 during digital silence.
                    let gate = ((self.dsee_env_slow - 0.0005) / 0.008).clamp(0.0, 1.0);
                    if gate > 0.0 {
                        let transient = ((self.dsee_env_fast - self.dsee_env_slow) * 3.5)
                            .clamp(0.0, 0.14)
                            * gate;
                        let mut chs = [l, r];
                        for (ch, s) in chs.iter_mut().enumerate() {
                            let hi = self.dsee_hp_in.tick(ch, *s);
                            // Musical odd+even soft harmonic synthesis above 8–10 kHz
                            let sat = (hi * 2.1 + 0.35 * hi * hi).tanh() * 0.48 - hi;
                            let air = self.dsee_hp_air.tick(ch, sat);
                            *s = *s * (1.0 + transient * 0.45) + air * (0.28 * gate);
                        }
                        l = chs[0];
                        r = chs[1];
                    }
                }

                // 3) DC Phase Linearizer (Type A: 1-stage / Type B: 2-stage all-pass)
                if fx.dc_phase_on {
                    let mut chs = [l, r];
                    for (ch, s) in chs.iter_mut().enumerate() {
                        let mut x = *s;
                        for st in 0..self.ap_stages {
                            let y = self.ap_a * x + self.ap_state[st][ch];
                            self.ap_state[st][ch] = self.ap_a * y - x;
                            x = y;
                        }
                        *s = x;
                    }
                    l = chs[0];
                    r = chs[1];
                }

                // 4) Dynamic Normalizer (smooth RMS loudness riding with silence return)
                if fx.normalize {
                    let power = (l * l + r * r) * 0.5;
                    self.mean += self.env_c * (power - self.mean);
                    let goal = if self.mean < 1e-6 {
                        1.0
                    } else {
                        (0.125 / (self.mean + 1e-6).sqrt()).clamp(0.30, 2.2)
                    };
                    let rate_c = if goal < self.norm_gain {
                        self.attack_c
                    } else {
                        self.release_c
                    };
                    self.norm_gain += (goal - self.norm_gain) * rate_c;
                    l *= self.norm_gain;
                    r *= self.norm_gain;
                }

                // 5) Vinyl Processor (Standard / Arm resonance / Turntable / Surface noise)
                if fx.vinyl_on {
                    let level = l.abs().max(r.abs());
                    let target_gate = if level > 0.0008 { 1.0 } else { 0.0 };
                    self.vinyl_gate += self.sub_c * (target_gate - self.vinyl_gate);
                    let mut chs = [l, r];
                    for (ch, s) in chs.iter_mut().enumerate() {
                        let mut x = *s;
                        self.bass[ch] += self.lp_c * (x - self.bass[ch]);
                        self.slow[ch] += self.sub_c * (x - self.slow[ch]);
                        x = match fx.vinyl_mode {
                            VinylMode::Standard => 0.975 * x + 0.055 * self.bass[ch],
                            VinylMode::ArmResonance => x + 0.18 * self.slow[ch],
                            VinylMode::Turntable => x + 0.12 * (self.bass[ch] - self.slow[ch]),
                            VinylMode::SurfaceNoise => {
                                self.noise =
                                    self.noise.wrapping_mul(1664525).wrapping_add(1013904223);
                                let white = (self.noise as i32 as f64) / (i32::MAX as f64);
                                // 3-pole Paul Kellet warm pink filter
                                self.pink[0] = 0.997 * self.pink[0] + white * 0.029;
                                self.pink[1] = 0.985 * self.pink[1] + white * 0.032;
                                self.pink[2] = 0.950 * self.pink[2] + white * 0.048;
                                let pink = self.pink[0] + self.pink[1] + self.pink[2];
                                // Subtle warm vinyl floor gated cleanly during true silence
                                0.98 * x + 0.04 * self.bass[ch] + 0.0014 * pink * self.vinyl_gate
                            }
                        };
                        // Gentle triode / moving-magnet cartridge saturation
                        *s = x / (1.0 + 0.042 * x * x);
                    }
                    // Subtle analog turntable acoustic cohesion
                    if matches!(fx.vinyl_mode, VinylMode::Standard | VinylMode::Turntable) {
                        let (a, b) = (chs[0], chs[1]);
                        chs[0] = a * 0.975 + b * 0.025;
                        chs[1] = b * 0.975 + a * 0.025;
                    }
                    l = chs[0];
                    r = chs[1];
                }

                // 6) Listening Mode (Standard / Background / Cinema)
                if fx.listening != 0 {
                    let mid = (l + r) * 0.5;
                    let side = (l - r) * 0.5;
                    let (m, s) = if fx.listening == 1 {
                        (0.63, 0.32)
                    } else {
                        (0.79, 1.0)
                    };
                    l = m * mid + s * side;
                    r = m * mid - s * side;
                }
            }

            (l, r) = (soft_limit(l), soft_limit(r));

            // Smooth crossfade between dry and wet on live toggle
            self.wet_mix += (want_wet - self.wet_mix).clamp(-self.mix_slew, self.mix_slew);
            let w = self.wet_mix;
            let d = 1.0 - w;
            frame[0] = (dry[0] * d + (l as f32) * w).clamp(-1.0, 1.0);
            frame[1] = (dry[1] * d + (r as f32) * w).clamp(-1.0, 1.0);
        }

        fn soft_limit(value: f64) -> f64 {
            let peak = value.abs();
            if peak <= 0.96 {
                value
            } else {
                let over = peak - 0.96;
                let limited = 0.96 + 0.039 * (over / (over + 0.039));
                value * (limited / peak)
            }
        }
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn direct_source_is_bit_exact_bypass() {
        let mut a = [-1.0f32, 1.0, 0.23456789, -0.4, 0.0, 0.777123];
        let b = a;
        let cfg = LiveConfig {
            direct: true,
            bands: EqPreset::Excited.factory_bands().unwrap(),
            fx: Effects {
                eq_on: true,
                dsee_ultimate: true,
                dc_phase_on: true,
                dc_phase_type: DcPhaseType::BHigh,
                normalize: true,
                vinyl_on: true,
                vinyl_mode: VinylMode::SurfaceNoise,
                clear_audio_plus: false,
                dsd_remastering: false,
                listening: 2,
            },
            ..LiveConfig::default()
        };
        Chain::new(192000, cfg).process(&mut a);
        assert_eq!(a, b);
    }

    #[test]
    fn ten_band_graphic_and_parametric_equalizers_process_their_band_sets() {
        let mut graphic = [0.0; 10];
        graphic[GRAPHIC_HZ.iter().position(|&hz| hz == 1000).unwrap()] = 8.0;
        let cfg = LiveConfig {
            direct: false,
            graphic_bands: graphic,
            fx: Effects {
                eq_on: true,
                ..Default::default()
            },
            ..Default::default()
        };
        let mut signal = vec![0.0; 4096];
        for frame in 0..signal.len() / 2 {
            let sample = (std::f32::consts::TAU * 1000.0 * frame as f32 / 44_100.0).sin() * 0.2;
            signal[frame * 2] = sample;
            signal[frame * 2 + 1] = sample;
        }
        let original = signal.clone();
        Chain::new(44_100, cfg).process(&mut signal);
        assert!(signal
            .iter()
            .all(|sample| sample.is_finite() && sample.abs() <= 1.0));
        assert!(signal
            .iter()
            .zip(original)
            .any(|(processed, source)| (processed - source).abs() > 0.001));

        let cfg = LiveConfig {
            direct: false,
            parametric_bands: [
                ParametricBand {
                    enabled: true,
                    filter: EqFilterType::HighShelf,
                    frequency_hz: 6000.0,
                    q: 0.8,
                    gain_db: 6.0,
                },
                ParametricBand {
                    enabled: true,
                    filter: EqFilterType::Notch,
                    frequency_hz: 1200.0,
                    q: 2.0,
                    gain_db: 0.0,
                },
                ParametricBand::default(),
                ParametricBand::default(),
                ParametricBand::default(),
            ],
            fx: Effects {
                eq_on: true,
                ..Default::default()
            },
            ..Default::default()
        };
        let mut signal = original.clone();
        Chain::new(44_100, cfg).process(&mut signal);
        assert!(signal
            .iter()
            .all(|sample| sample.is_finite() && sample.abs() <= 1.0));
        assert!(signal
            .iter()
            .zip(original)
            .any(|(processed, source)| (processed - source).abs() > 0.001));
    }

    #[test]
    fn direct_source_silences_non_finite_samples() {
        let cfg = LiveConfig {
            direct: true,
            ..Default::default()
        };
        let mut chain = Chain::new(44_100, cfg);
        let mut samples = [f32::NAN, f32::INFINITY, f32::NEG_INFINITY, 0.25];

        chain.process(&mut samples);

        assert_eq!(samples, [0.0, 0.0, 0.0, 0.25]);
    }

    #[test]
    fn non_finite_eq_settings_do_not_corrupt_filter_coefficients() {
        let mut cfg = LiveConfig::default();
        cfg.fx.eq_on = true;
        cfg.bands[0] = f32::NAN;
        cfg.graphic_bands[0] = f32::INFINITY;
        let mut chain = Chain::new(44_100, cfg);
        let mut samples = [0.25, -0.5];

        chain.process(&mut samples);

        assert!(samples.iter().all(|sample| sample.is_finite()));
    }

    #[test]
    fn replaygain_applies_fallback_preamp_and_peak_protection() {
        let tags = ReplayGainTags {
            track_gain_db: Some(6.0),
            track_peak: Some(0.5),
            album_gain_db: Some(-6.0),
            album_peak: Some(0.8),
        };
        let track = ReplayGain {
            mode: ReplayGainMode::Track,
            tags,
            preamp_db: 0.0,
            prevent_clipping: true,
        };
        assert!((track.linear_gain() - 2.0).abs() < 0.001);

        let missing_track = ReplayGain {
            tags: ReplayGainTags {
                album_gain_db: Some(-6.0),
                album_peak: Some(0.8),
                ..Default::default()
            },
            ..track
        };
        assert!((missing_track.linear_gain() - 10f64.powf(-6.0 / 20.0)).abs() < 0.001);

        let off = ReplayGain {
            mode: ReplayGainMode::Off,
            preamp_db: 12.0,
            ..track
        };
        assert_eq!(off.linear_gain(), 1.0);

        let parsed = ReplayGainTags::from_metadata(&serde_json::json!({
            "rg_track_gain": "-4.25 dB",
            "rg_track_peak": "0.75",
            "rg_album_gain": "-5.00 dB",
            "rg_album_peak": 0.9
        }));
        assert_eq!(parsed.track_gain_db, Some(-4.25));
        assert_eq!(parsed.track_peak, Some(0.75));
        assert_eq!(parsed.album_gain_db, Some(-5.0));
        assert_eq!(parsed.album_peak, Some(0.9));
    }

    #[test]
    fn direct_source_keeps_effects_bypassed_but_honors_explicit_replaygain() {
        let mut sample = [0.25f32, -0.25];
        let cfg = LiveConfig {
            direct: true,
            replay_gain: ReplayGain {
                mode: ReplayGainMode::Track,
                tags: ReplayGainTags {
                    track_gain_db: Some(6.0),
                    ..Default::default()
                },
                prevent_clipping: false,
                ..Default::default()
            },
            fx: Effects {
                eq_on: true,
                ..Default::default()
            },
            ..Default::default()
        };
        Chain::new(44_100, cfg).process(&mut sample);
        assert!((sample[0] - 0.4988).abs() < 0.002);
        assert!((sample[1] + 0.4988).abs() < 0.002);
    }

    #[test]
    fn sony_factory_eq_presets_match_sound_adjustment_apk() {
        assert_eq!(EqPreset::Off.factory_bands().unwrap(), [0.0; 10]);
        assert_eq!(
            EqPreset::Bright.factory_bands().unwrap(),
            [4.0, 4.0, 0.0, 0.0, 0.0, 2.0, 5.0, 3.0, 1.0, 0.0]
        );
        assert_eq!(
            EqPreset::Excited.factory_bands().unwrap(),
            [10.0, 10.0, 10.0, 6.0, -3.0, 0.0, 1.0, 4.0, 5.0, 9.0]
        );
        assert_eq!(
            EqPreset::Mellow.factory_bands().unwrap(),
            [0.0, 0.0, 0.0, 1.0, 1.0, 2.0, 0.0, 0.0, -1.0, 0.0]
        );
        assert_eq!(
            EqPreset::Relaxed.factory_bands().unwrap(),
            [2.0, 3.0, 1.0, -2.0, -2.0, 0.0, 1.5, 0.0, 0.0, 5.0]
        );
        assert_eq!(
            EqPreset::Vocal.factory_bands().unwrap(),
            [0.0, 0.0, 1.0, 1.0, 3.0, 3.0, 1.0, 1.0, 1.0, -2.0]
        );
        assert!(EqPreset::Custom1.factory_bands().is_none());
        assert!(EqPreset::Custom2.factory_bands().is_none());
    }

    #[test]
    fn dsee_ultimate_stays_silent_on_digital_silence_and_adds_harmonics_on_signal() {
        let cfg = LiveConfig {
            direct: false,
            bands: [0.0; 10],
            fx: Effects {
                dsee_ultimate: true,
                ..Default::default()
            },
            ..LiveConfig::default()
        };
        let mut silence = vec![0.0f32; 4096];
        Chain::new(44100, cfg).process(&mut silence);
        assert!(silence.iter().all(|&x| x == 0.0));

        // Feed a 6 kHz tone and verify DSEE Ultimate generates bounded modified output
        let mut tone = vec![0.0f32; 4096];
        for i in 0..2048 {
            let v = (std::f32::consts::TAU * 6000.0 * i as f32 / 44100.0).sin() * 0.4;
            tone[i * 2] = v;
            tone[i * 2 + 1] = v;
        }
        let orig = tone.clone();
        Chain::new(44100, cfg).process(&mut tone);
        assert!(tone.iter().all(|x| x.is_finite() && x.abs() <= 1.0));
        let diff: f32 = tone.iter().zip(&orig).map(|(a, b)| (a - b).abs()).sum();
        assert!(
            diff > 0.5,
            "DSEE Ultimate should audibly restore HF content"
        );
    }

    #[test]
    fn all_dc_phase_types_vinyl_clear_audio_and_dsd_stay_bounded() {
        for &rate in &[44100u32, 96000, 192000] {
            for dc_type in DcPhaseType::ALL {
                for vinyl_mode in VinylMode::ALL {
                    let cfg = LiveConfig {
                        direct: false,
                        bands: EqPreset::Excited.factory_bands().unwrap(),
                        fx: Effects {
                            eq_on: true,
                            dsee_ultimate: true,
                            dc_phase_on: true,
                            dc_phase_type: dc_type,
                            normalize: true,
                            vinyl_on: true,
                            vinyl_mode,
                            clear_audio_plus: false,
                            dsd_remastering: false,
                            listening: 2,
                        },
                        ..LiveConfig::default()
                    };
                    let mut chain = Chain::new(rate, cfg);
                    let mut data = [0.95f32, -0.9].repeat(1024);
                    chain.process(&mut data);
                    assert!(data.iter().all(|x| x.is_finite() && x.abs() <= 1.0));
                }
            }
            // ClearAudio+ and DSD Remastering exclusive modes + live reconfigure
            let mut chain = Chain::new(
                rate,
                LiveConfig {
                    direct: false,
                    bands: [0.0; 10],
                    fx: Effects {
                        clear_audio_plus: true,
                        ..Default::default()
                    },
                    ..LiveConfig::default()
                },
            );
            let mut buf = [0.6f32, -0.55].repeat(2048);
            chain.process(&mut buf);
            assert!(buf.iter().all(|x| x.is_finite() && x.abs() <= 1.0));

            chain.reconfigure(LiveConfig {
                direct: false,
                bands: [0.0; 10],
                fx: Effects {
                    dsd_remastering: true,
                    ..Default::default()
                },
                ..LiveConfig::default()
            });
            let mut buf2 = [0.5f32, -0.45].repeat(2048);
            chain.process(&mut buf2);
            assert!(buf2.iter().all(|x| x.is_finite() && x.abs() <= 1.0));
        }
    }
}
