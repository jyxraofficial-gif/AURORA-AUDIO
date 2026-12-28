//! Lock-free DSP coefficient publication for the Android AAudio render callback.
//! Coefficients are calculated on the JNI/control thread; the callback only copies atomics
//! when the generation changes and performs fixed-size biquad math.
use std::sync::atomic::{AtomicU32, AtomicU64, Ordering};

pub const FILTERS: usize = 38; // 31 graphic + 2 shelves + 5 parametric
const COEFFS: usize = FILTERS * 5;
const FREQUENCIES: [f32; 31] = [
    20.0,25.0,31.5,40.0,50.0,63.0,80.0,100.0,125.0,160.0,200.0,250.0,315.0,400.0,500.0,
    630.0,800.0,1000.0,1250.0,1600.0,2000.0,2500.0,3150.0,4000.0,5000.0,6300.0,8000.0,
    10000.0,12500.0,16000.0,20000.0
];

#[derive(Clone, Copy, Default)]
pub struct BiquadCoeffs { pub b0:f32, pub b1:f32, pub b2:f32, pub a1:f32, pub a2:f32 }
#[derive(Clone, Copy, Default)]
pub struct BiquadState { x1:f32, x2:f32, y1:f32, y2:f32 }
impl BiquadState {
    #[inline] pub fn process(&mut self, x:f32, c:BiquadCoeffs)->f32 {
        let y=c.b0*x+c.b1*self.x1+c.b2*self.x2-c.a1*self.y1-c.a2*self.y2;
        if !y.is_finite() { *self=Self::default(); return 0.0; }
        self.x2=self.x1; self.x1=x; self.y2=self.y1; self.y1=y; y
    }
}
pub struct DspShared {
    coeffs: [AtomicU32; COEFFS],
    flags: AtomicU32,
    gain: AtomicU32,
    generation: AtomicU64,
    phase_a: AtomicU32,
    phase_stages: AtomicU32,
    vinyl_mode: AtomicU32,
    lowpass: AtomicU32,
    sub: AtomicU32,
}
impl DspShared {
    pub fn new()->Self {
        let identity=BiquadCoeffs{b0:1.0,..BiquadCoeffs::default()};
        let mut values=[0u32;COEFFS];
        for i in 0..FILTERS { values[i*5]=identity.b0.to_bits(); }
        Self { coeffs:std::array::from_fn(|i|AtomicU32::new(values[i])), flags:AtomicU32::new(1|8), gain:AtomicU32::new(1.0f32.to_bits()), generation:AtomicU64::new(0), phase_a:AtomicU32::new(0.0f32.to_bits()), phase_stages:AtomicU32::new(1), vinyl_mode:AtomicU32::new(0), lowpass:AtomicU32::new(0.0f32.to_bits()), sub:AtomicU32::new(0.0f32.to_bits()) }
    }
    /// Called only from JNI/control threads. All expensive coefficient math happens here.
    #[allow(clippy::too_many_arguments)]
    pub fn publish(&self, rate:u32, enabled:bool, graphic:bool, parametric:bool, limiter:bool,
        preamp:f32, output:f32, bands:&[f32], low:f32, high:f32, peq:&[f32],
        phase_enabled:bool, phase_type:u32, vinyl_enabled:bool, vinyl_mode:u32) {
        let sr=rate.max(8000) as f32;
        let mut all=[BiquadCoeffs::default();FILTERS];
        for i in 0..31 { all[i]=biquad(sr,FREQUENCIES[i],if graphic {bands.get(i).copied().unwrap_or(0.0)} else {0.0},4.318,0); }
        all[31]=biquad(sr,120.0,if graphic {low}else{0.0},0.707,1);
        all[32]=biquad(sr,10000.0,if graphic {high}else{0.0},0.707,2);
        for i in 0..5 {
            let base=i*4;
            let on=peq.get(base).copied().unwrap_or(0.0)>0.5;
            let hz=peq.get(base+1).copied().unwrap_or(1000.0);
            let db=if parametric && on {peq.get(base+2).copied().unwrap_or(0.0)} else {0.0};
            let q=peq.get(base+3).copied().unwrap_or(1.0);
            all[33+i]=biquad(sr,hz,db,q,0);
        }
        for (i,c) in all.iter().enumerate() {
            let vals=[c.b0,c.b1,c.b2,c.a1,c.a2];
            for (j,v) in vals.iter().enumerate() { self.coeffs[i*5+j].store(v.to_bits(),Ordering::Relaxed); }
        }
        let safe_pre=if preamp.is_finite(){preamp.clamp(-24.0,12.0)}else{0.0};
        let safe_out=if output.is_finite(){output.clamp(0.0,6.0)}else{0.0};
        let gain=10.0f32.powf((safe_pre+safe_out)/20.0);
        self.gain.store(gain.to_bits(),Ordering::Relaxed);
        let flags=(if enabled {1}else{0})|(if graphic {2}else{0})|(if parametric {4}else{0})|(if limiter {8}else{0})
            |(if phase_enabled {16}else{0})|(if vinyl_enabled {32}else{0});
        let (corner,stages)=match phase_type { 0=>(32.0,1), 1=>(64.0,1), 2=>(108.0,1), 3=>(32.0,2), 4=>(64.0,2), _=>(108.0,2) };
        let k=(std::f32::consts::PI*corner/sr).tan();
        self.phase_a.store(((1.0-k)/(1.0+k)).to_bits(),Ordering::Relaxed);
        self.phase_stages.store(stages,Ordering::Relaxed);
        self.vinyl_mode.store(vinyl_mode.min(3),Ordering::Relaxed);
        self.lowpass.store((1.0-(-2.0*std::f32::consts::PI*130.0/sr).exp()).to_bits(),Ordering::Relaxed);
        self.sub.store((1.0-(-2.0*std::f32::consts::PI*38.0/sr).exp()).to_bits(),Ordering::Relaxed);
        self.flags.store(flags,Ordering::Relaxed);
        self.generation.fetch_add(1,Ordering::Release);
    }
    pub fn generation(&self)->u64 { self.generation.load(Ordering::Acquire) }
    pub fn snapshot(&self, coeffs:&mut [BiquadCoeffs;FILTERS])->(u32,f32,f32,usize,u32,f32,f32) {
        for (i,c) in coeffs.iter_mut().enumerate() {
            let b=i*5;
            c.b0=f32::from_bits(self.coeffs[b].load(Ordering::Relaxed));
            c.b1=f32::from_bits(self.coeffs[b+1].load(Ordering::Relaxed));
            c.b2=f32::from_bits(self.coeffs[b+2].load(Ordering::Relaxed));
            c.a1=f32::from_bits(self.coeffs[b+3].load(Ordering::Relaxed));
            c.a2=f32::from_bits(self.coeffs[b+4].load(Ordering::Relaxed));
        }
        (self.flags.load(Ordering::Relaxed),f32::from_bits(self.gain.load(Ordering::Relaxed)),f32::from_bits(self.phase_a.load(Ordering::Relaxed)),self.phase_stages.load(Ordering::Relaxed) as usize,self.vinyl_mode.load(Ordering::Relaxed),f32::from_bits(self.lowpass.load(Ordering::Relaxed)),f32::from_bits(self.sub.load(Ordering::Relaxed)))
    }
}
impl Default for DspShared { fn default()->Self{Self::new()} }

fn biquad(rate:f32, frequency:f32, gain_db:f32, q:f32, kind:u8)->BiquadCoeffs {
    if !frequency.is_finite() || frequency>=rate*0.475 || !gain_db.is_finite() || gain_db.abs()<0.00001 {
        return BiquadCoeffs{b0:1.0,..BiquadCoeffs::default()};
    }
    let hz=frequency.max(10.0);
    let q=q.clamp(0.3,6.0);
    let a=10.0f32.powf(gain_db.clamp(-12.0,12.0)/40.0);
    let w=2.0*std::f32::consts::PI*hz/rate;
    let cw=w.cos(); let sw=w.sin(); let alpha=sw/(2.0*q); let beta=2.0*a.sqrt()*alpha;
    let (b0,b1,b2,a0,a1,a2)=match kind {
        1=>(a*((a+1.0)-(a-1.0)*cw+beta),2.0*a*((a-1.0)-(a+1.0)*cw),a*((a+1.0)-(a-1.0)*cw-beta),(a+1.0)+(a-1.0)*cw+beta,-2.0*((a-1.0)+(a+1.0)*cw),(a+1.0)+(a-1.0)*cw-beta),
        2=>(a*((a+1.0)+(a-1.0)*cw+beta),-2.0*a*((a-1.0)+(a+1.0)*cw),a*((a+1.0)+(a-1.0)*cw-beta),(a+1.0)-(a-1.0)*cw+beta,2.0*((a-1.0)-(a+1.0)*cw),(a+1.0)-(a-1.0)*cw-beta),
        _=>(1.0+alpha*a,-2.0*cw,1.0-alpha*a,1.0+alpha/a,-2.0*cw,1.0-alpha/a),
    };
    if !a0.is_finite() || a0.abs()<1e-12 { return BiquadCoeffs{b0:1.0,..BiquadCoeffs::default()}; }
    BiquadCoeffs{b0:b0/a0,b1:b1/a0,b2:b2/a0,a1:a1/a0,a2:a2/a0}
}

#[cfg(test)]
mod tests {
    use super::*;
    #[test] fn flat_and_disabled_configs_publish_identity_and_safe_gain() {
        let dsp=DspShared::new();
        dsp.publish(48000,true,false,false,true,0.0,0.0,&[0.0;31],0.0,0.0,&[0.0;20],false,1,false,0);
        let mut c=[BiquadCoeffs::default();FILTERS];
        let (flags,gain)=dsp.snapshot(&mut c);
        assert_eq!(flags,1|8); assert!((gain-1.0).abs()<1e-6);
        assert!(c.iter().all(|x|(x.b0-1.0).abs()<1e-6 && x.b1.abs()<1e-6));
    }
    #[test] fn boosted_band_produces_finite_non_identity_coefficients() {
        let dsp=DspShared::new(); let mut bands=[0.0;31]; bands[14]=6.0;
        dsp.publish(48000,true,true,false,true,0.0,0.0,&bands,0.0,0.0,&[0.0;20],false,1,false,0);
        let mut c=[BiquadCoeffs::default();FILTERS]; dsp.snapshot(&mut c);
        assert!(c[14].b0.is_finite()); assert!((c[14].b0-1.0).abs()>1e-4);
    }
}
