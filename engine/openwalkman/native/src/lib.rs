//! JNI bridge for the OpenWalkman decoder and Android AAudio output.
mod android_audio;
mod audio_ring;
mod dsp;

use android_audio::AndroidAudioStream;
use dsp::DspShared;
use jni::{objects::{JClass,JFloatArray}, sys::{jboolean,jfloat,jint,jlong,jstring}, JNIEnv};
use std::{
    collections::HashMap,
    fs::File,
    io::{Seek,SeekFrom},
    os::fd::FromRawFd,
    sync::{atomic::{AtomicBool,AtomicU32,Ordering},Arc,Mutex,OnceLock},
    thread::{self,JoinHandle},
    time::Duration,
};
use wm_player::audio::{SeekableMedia,Stream};

struct Player {
    decoder: Arc<Mutex<Stream>>,
    audio: AndroidAudioStream,
    stop: Arc<AtomicBool>,
    worker: Option<JoinHandle<()>>,
    ended: Arc<AtomicBool>,
    rate: u32,
    mix: Arc<AtomicU32>,
    metadata_json: String,
    dsp: Arc<DspShared>,
    producer_gate: Arc<Mutex<()>>,
    decode_generation: Arc<std::sync::atomic::AtomicU64>,
    decode_error: Arc<Mutex<Option<String>>>,
}
static PLAYERS: OnceLock<Mutex<HashMap<jlong,Player>>> = OnceLock::new();
static NEXT: std::sync::atomic::AtomicI64 = std::sync::atomic::AtomicI64::new(1);
fn players() -> &'static Mutex<HashMap<jlong,Player>> { PLAYERS.get_or_init(|| Mutex::new(HashMap::new())) }
fn fail(env: &mut JNIEnv, message: &str) { let _ = env.throw_new("java/lang/IllegalStateException", message); }

macro_rules! ffi_guard {
    ($env:expr, $fallback:expr, $body:block) => {{
        match std::panic::catch_unwind(std::panic::AssertUnwindSafe(|| $body)) {
            Ok(value) => value,
            Err(_) => {
                fail($env, "OpenWalkman native operation panicked");
                $fallback
            }
        }
    }};
}

#[no_mangle]
pub extern "system" fn Java_com_aurora_audio_engine_OpenWalkmanNative_nativeAbiVersion(mut env: JNIEnv, _: JClass) -> jint {
    ffi_guard!(&mut env, 0, { 2 
    })
}

#[no_mangle]
pub extern "system" fn Java_com_aurora_audio_engine_OpenWalkmanNative_nativeBackendName(mut env: JNIEnv, _: JClass) -> jstring {
    ffi_guard!(&mut env, std::ptr::null_mut(), {
    env.new_string("OpenWalkman wm-player / Android AAudio").unwrap().into_raw()

    })
}

/// Takes ownership of a detached ParcelFileDescriptor fd. Kotlin must call detachFd().
#[no_mangle]
pub extern "system" fn Java_com_aurora_audio_engine_OpenWalkmanNative_nativeOpen(
    mut env: JNIEnv, _: JClass, fd: jint, length: jlong
) -> jlong {
    ffi_guard!(&mut env, 0, {
    if fd < 0 { fail(&mut env,"Invalid audio file descriptor"); return 0; }
    let mut file = unsafe { File::from_raw_fd(fd) };
    // Read embedded tags once at open so ReplayGain can be applied by the active native
    // renderer. The duplicate shares the file offset, so rewind the decoder descriptor.
    let metadata_json = file.try_clone().ok().and_then(|mut copy| {
        let mut art = Vec::new();
        wm_player::tags::inspect(&mut copy, &mut art)
    }).and_then(|value| serde_json::to_string(&value).ok())
      .unwrap_or_else(|| "{}".to_owned());
    let _ = file.seek(SeekFrom::Start(0));
    let source = SeekableMedia::new(Box::new(file), (length >= 0).then_some(length as u64));
    let (stream, _) = match Stream::new(source,0.0) { Ok(v)=>v, Err(e)=>{fail(&mut env,&e);return 0;} };
    let rate = stream.rate();
    let channels = stream.channels();
    let decoder = Arc::new(Mutex::new(stream));
    let stop = Arc::new(AtomicBool::new(false));
    let ended = Arc::new(AtomicBool::new(false));
    let paused = Arc::new(AtomicBool::new(true));
    let volume = Arc::new(std::sync::atomic::AtomicU8::new(120));
    let mix = Arc::new(AtomicU32::new(1.0f32.to_bits()));
    let dsp = Arc::new(DspShared::new());
    let audio = match AndroidAudioStream::open(rate,true,volume,Some(mix.clone()),None,paused.clone(),dsp.clone()) {
        Ok(v)=>v, Err(e)=>{fail(&mut env,&e);return 0;}
    };
    if channels == 0 || channels > 2 { fail(&mut env,"Unsupported channel layout"); return 0; }
    let ring = audio.ring.clone();
    let decoder_thread = decoder.clone();
    let stop_thread = stop.clone();
    let ended_thread = ended.clone();
    let decode_error = Arc::new(Mutex::new(None::<String>));
    let worker_error = decode_error.clone();
    // Serialize the producer's final generation check/write with seek+flush. Decoding itself
    // remains outside this gate, so a seek never waits for ring-buffer backpressure.
    let producer_gate = Arc::new(Mutex::new(()));
    let decode_generation = Arc::new(std::sync::atomic::AtomicU64::new(0));
    let worker_gate = producer_gate.clone();
    let worker_generation = decode_generation.clone();
    let worker = thread::Builder::new().name("Velora-Walkman-Decode".into()).spawn(move || {
        let outcome = std::panic::catch_unwind(std::panic::AssertUnwindSafe(|| {
            super_boost_audio_thread();
            let mut decoded = Vec::<f32>::with_capacity(8192);
            let mut stereo = Vec::<f32>::with_capacity(16384);
            while !stop_thread.load(Ordering::Acquire) {
                if ended_thread.load(Ordering::Acquire) || ring.available_write() < 4096 {
                    thread::sleep(Duration::from_millis(4));
                    continue;
                }
                let generation = worker_generation.load(Ordering::Acquire);
                decoded.clear();
                let result = decoder_thread.lock()
                    .map_err(|_| "Decoder lock poisoned".to_string())
                    .and_then(|mut stream| stream.decode_frames(&mut decoded, 2048));
                if let Err(error) = result {
                    // Preserve the distinction between clean EOF (Ok + empty) and a real
                    // decoder failure. The JNI player reports the latter as an error state.
                    if let Ok(mut slot) = worker_error.lock() { *slot = Some(error); }
                    ended_thread.store(true, Ordering::Release);
                    continue;
                }
                if decoded.is_empty() {
                    ended_thread.store(true, Ordering::Release);
                    continue;
                }
                let samples = if channels == 1 {
                    stereo.clear();
                    for sample in decoded.iter().copied() {
                        stereo.push(sample);
                        stereo.push(sample);
                    }
                    &stereo[..]
                } else {
                    &decoded[..]
                };
                let mut offset = 0usize;
                while offset < samples.len() && !stop_thread.load(Ordering::Acquire) {
                    let gate = match worker_gate.lock() {
                        Ok(value) => value,
                        Err(_) => {
                            ended_thread.store(true, Ordering::Release);
                            break;
                        }
                    };
                    if worker_generation.load(Ordering::Acquire) != generation {
                        break; // A seek superseded this decoded block.
                    }
                    let written = ring.push_slice(&samples[offset..]);
                    offset += written;
                    drop(gate);
                    if written == 0 {
                        thread::sleep(Duration::from_millis(2));
                    }
                }
            }
        }));
        if outcome.is_err() {
            ended_thread.store(true, Ordering::Release);
        }
    }).map_err(|e|e.to_string());
    let worker = match worker { Ok(v)=>v, Err(e)=>{fail(&mut env,&e);return 0;} };
    let handle = NEXT.fetch_add(1,Ordering::Relaxed) as jlong;
    let player=Player{decoder,audio,stop,worker:Some(worker),ended,rate,mix,metadata_json,dsp,producer_gate,decode_generation,decode_error};
    if let Ok(mut map)=players().lock(){map.insert(handle,player);} else {fail(&mut env,"Player registry unavailable");return 0;}
    handle

    })
}
fn super_boost_audio_thread(){ android_audio::boost_audio_thread(); }

#[no_mangle]
pub extern "system" fn Java_com_aurora_audio_engine_OpenWalkmanNative_nativePlay(mut env: JNIEnv,_:JClass,h:jlong)->jint {
    ffi_guard!(&mut env, -1, {
    let mut map=match players().lock(){Ok(v)=>v,Err(_)=>{fail(&mut env,"Player registry unavailable");return -1;}};
    match map.get_mut(&h){Some(p)=>match p.audio.play(){Ok(())=>0,Err(e)=>{fail(&mut env,&e);-1}},None=>{fail(&mut env,"Unknown player handle");-1}}

    })
}
#[no_mangle]
pub extern "system" fn Java_com_aurora_audio_engine_OpenWalkmanNative_nativePause(mut env: JNIEnv,_:JClass,h:jlong)->jint {
    ffi_guard!(&mut env, -1, {
    let map=match players().lock(){Ok(v)=>v,Err(_)=>{fail(&mut env,"Player registry unavailable");return -1;}};
    match map.get(&h){Some(p)=>{p.audio.pause();0},None=>{fail(&mut env,"Unknown player handle");-1}}

    })
}
#[no_mangle]
pub extern "system" fn Java_com_aurora_audio_engine_OpenWalkmanNative_nativeSeek(mut env: JNIEnv,_:JClass,h:jlong,seconds:jlong)->jint {
    ffi_guard!(&mut env, -1, {
    let map=match players().lock(){Ok(v)=>v,Err(_)=>{fail(&mut env,"Player registry unavailable");return -1;}};
    match map.get(&h){Some(p)=>{
        let _gate=match p.producer_gate.lock(){Ok(v)=>v,Err(_)=>{fail(&mut env,"Audio producer gate poisoned");return -1;}};
        p.decode_generation.fetch_add(1,Ordering::AcqRel);
        match p.decoder.lock().map_err(|_|"Decoder lock poisoned".to_string()).and_then(|mut s|s.seek(seconds.max(0) as f64/1000.0)){
            Ok(())=>{p.audio.ring.request_flush();p.audio.count.store((seconds.max(0) as u64).saturating_mul(p.rate as u64)/1000,Ordering::Release);p.ended.store(false,Ordering::Release);0},
            Err(e)=>{fail(&mut env,&e);-1}
        }
    },None=>{fail(&mut env,"Unknown player handle");-1}}

    })
}

#[no_mangle]
pub extern "system" fn Java_com_aurora_audio_engine_OpenWalkmanNative_nativePositionMs(mut env: JNIEnv,_:JClass,h:jlong)->jlong {
    ffi_guard!(&mut env, 0, {
    let map=match players().lock(){Ok(v)=>v,Err(_)=>{fail(&mut env,"Player registry unavailable");return 0;}};
    match map.get(&h){Some(p)=>((p.audio.count.load(Ordering::Relaxed) as u128 * 1000u128) / p.rate.max(1) as u128).min(i64::MAX as u128) as jlong,None=>{fail(&mut env,"Unknown player handle");0}}

    })
}

#[no_mangle]
pub extern "system" fn Java_com_aurora_audio_engine_OpenWalkmanNative_nativeIsEnded(mut env: JNIEnv,_:JClass,h:jlong)->jboolean {
    ffi_guard!(&mut env, 0, {
    let map=match players().lock(){Ok(v)=>v,Err(_)=>{fail(&mut env,"Player registry unavailable");return 0;}};
    match map.get(&h){Some(p)=>if p.ended.load(Ordering::Acquire) && p.audio.ring.len() == 0 {1}else{0},None=>{fail(&mut env,"Unknown player handle");0}}

    })
}
#[no_mangle]
pub extern "system" fn Java_com_aurora_audio_engine_OpenWalkmanNative_nativeSetGain(
    mut env: JNIEnv, _: JClass, h: jlong, gain: jfloat
) -> jint {
    ffi_guard!(&mut env, -1, {
    let map=match players().lock(){Ok(v)=>v,Err(_)=>{fail(&mut env,"Player registry unavailable");return -1;}};
    match map.get(&h) {
        Some(p) => {
            let safe = if gain.is_finite() { gain.clamp(0.0,16.0) } else { 1.0 };
            p.mix.store(safe.to_bits(),Ordering::Release);
            0
        }
        None => { fail(&mut env,"Unknown player handle"); -1 }
    }

    })
}

#[no_mangle]
pub extern "system" fn Java_com_aurora_audio_engine_OpenWalkmanNative_nativeSetDspConfig(
    mut env: JNIEnv, _: JClass, h: jlong, enabled: jboolean, graphic: jboolean,
    parametric: jboolean, limiter: jboolean, preamp: jfloat, output: jfloat,
    low: jfloat, high: jfloat, phase_enabled: jboolean, phase_type: jint,
    vinyl_enabled: jboolean, vinyl_mode: jint, bands: JFloatArray, peq: JFloatArray
) -> jint {
    ffi_guard!(&mut env, -1, {
    let mut band_values = [0.0f32; 31];
    let mut peq_values = [0.0f32; 20];
    if env.get_array_length(&bands).unwrap_or(-1) != 31 || env.get_array_length(&peq).unwrap_or(-1) != 20 {
        fail(&mut env, "Invalid native DSP parameter array length");
        return -1;
    }
    if env.get_float_array_region(&bands, 0, &mut band_values).is_err()
        || env.get_float_array_region(&peq, 0, &mut peq_values).is_err() {
        fail(&mut env, "Unable to read native DSP parameters");
        return -1;
    }
    let map = match players().lock() {
        Ok(v) => v,
        Err(_) => { fail(&mut env, "Player registry unavailable"); return -1; }
    };
    match map.get(&h) {
        Some(p) => {
            p.dsp.publish(p.rate, enabled != 0, graphic != 0, parametric != 0,
                limiter != 0, preamp, output, &band_values, low, high, &peq_values,
                phase_enabled != 0, phase_type.max(0) as u32, vinyl_enabled != 0, vinyl_mode.max(0) as u32);
            0
        }
        None => { fail(&mut env, "Unknown player handle"); -1 }
    }

    })
}

#[no_mangle]
pub extern "system" fn Java_com_aurora_audio_engine_OpenWalkmanNative_nativeMetadataJson(
    mut env: JNIEnv, _: JClass, h: jlong
) -> jstring {
    ffi_guard!(&mut env, std::ptr::null_mut(), {
    let map=match players().lock(){Ok(v)=>v,Err(_)=>{fail(&mut env,"Player registry unavailable");return std::ptr::null_mut();}};
    match map.get(&h) {
        Some(p) => match env.new_string(p.metadata_json.as_str()) {
            Ok(value) => value.into_raw(),
            Err(_) => std::ptr::null_mut()
        },
        None => { fail(&mut env,"Unknown player handle"); std::ptr::null_mut() }
    }

    })
}

#[no_mangle]
pub extern "system" fn Java_com_aurora_audio_engine_OpenWalkmanNative_nativeDecodeError(mut env: JNIEnv,_:JClass,h:jlong)->jstring {
    ffi_guard!(&mut env, std::ptr::null_mut(), {
        let map=match players().lock(){Ok(v)=>v,Err(_)=>{fail(&mut env,"Player registry unavailable");return std::ptr::null_mut();}};
        match map.get(&h) {
            Some(p) => {
                let message = p.decode_error.lock().ok().and_then(|value| value.clone());
                match message { Some(value) => env.new_string(value).map(|v|v.into_raw()).unwrap_or(std::ptr::null_mut()), None => std::ptr::null_mut() }
            }
            None => { fail(&mut env,"Unknown player handle"); std::ptr::null_mut() }
        }
    })
}

#[no_mangle]
pub extern "system" fn Java_com_aurora_audio_engine_OpenWalkmanNative_nativeClose(mut env: JNIEnv,_:JClass,h:jlong)->jint {
    ffi_guard!(&mut env, -1, {
    let mut map=match players().lock(){Ok(v)=>v,Err(_)=>{fail(&mut env,"Player registry unavailable");return -1;}};
    if let Some(mut p)=map.remove(&h){p.stop.store(true,Ordering::Release);drop(map);if let Some(w)=p.worker.take(){let _=w.join();}0}else{fail(&mut env,"Unknown player handle");-1}

    })
}
