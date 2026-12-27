//! Velora's Android JNI boundary for the OpenWalkman playback core.
//! The Compose application and Android MediaSession remain Kotlin-owned;
//! decoding and the low-latency Android output backend are native-owned.

mod android_audio;
mod audio_ring;

use jni::objects::{JClass, JString};
use jni::sys::{jint, jlong, jstring};
use jni::JNIEnv;
use std::sync::atomic::{AtomicU64, Ordering};

static NEXT_HANDLE: AtomicU64 = AtomicU64::new(1);

/// ABI/version handshake. Kotlin must fail closed if the packaged native library
/// does not expose the expected OpenWalkman-backed bridge.
#[no_mangle]
pub extern "system" fn Java_com_aurora_audio_engine_OpenWalkmanNative_nativeAbiVersion(
    _env: JNIEnv,
    _class: JClass,
) -> jint {
    1
}

/// Temporary capability probe used during migration. The active player is enabled
/// only after the service-side queue/session adapter is wired to this ABI.
#[no_mangle]
pub extern "system" fn Java_com_aurora_audio_engine_OpenWalkmanNative_nativeCreateHandle(
    _env: JNIEnv,
    _class: JClass,
) -> jlong {
    NEXT_HANDLE.fetch_add(1, Ordering::Relaxed) as jlong
}

/// Returns a native diagnostic string without exposing internal Rust pointers.
#[no_mangle]
pub extern "system" fn Java_com_aurora_audio_engine_OpenWalkmanNative_nativeBackendName(
    mut env: JNIEnv,
    _class: JClass,
) -> jstring {
    env.new_string("OpenWalkman wm-player / Android AAudio").unwrap().into_raw()
}
