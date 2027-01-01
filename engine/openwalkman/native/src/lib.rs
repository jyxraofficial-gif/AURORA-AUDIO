mod ambience;
mod analysis;
#[cfg(target_os = "android")]
mod android_audio;
#[cfg(target_os = "android")]
mod android_bt;
mod app;
mod artist_art;
mod artwork;
#[cfg(windows)]
mod asio;
mod audio_ring;
mod connect;
#[cfg(any(windows, target_os = "linux"))]
mod disc;
mod draw;
mod dsd_mod;
mod dsp;
#[cfg(windows)]
mod exclusive;
mod folders;
mod library;
mod lyrics;
mod media_wake;
mod peripheral;
mod persistence_sink;
mod playback;
mod sfx;
mod tape_sfx;
mod updater;
#[cfg(windows)]
mod win_gamepad;
#[cfg(windows)]
mod win_media;
#[cfg(windows)]
mod win_rt;
#[cfg(windows)]
mod win_taskbar;
#[cfg(target_os = "ios")]
#[no_mangle]
pub extern "C" fn wm_pause_ui_sounds() {
    sfx::foreground(false);
    ambience::stop_burst();
    ambience::interrupt_fast();
}
#[cfg(any(windows, target_os = "android"))]
mod xm;

use eframe::egui;
use std::path::PathBuf;

static CRASH_CONTEXT: std::sync::OnceLock<std::sync::Mutex<String>> = std::sync::OnceLock::new();
static LAST_COMMAND: std::sync::OnceLock<std::sync::Mutex<String>> = std::sync::OnceLock::new();
pub fn set_crash_context(context: impl Into<String>) {
    if let Ok(mut current) = CRASH_CONTEXT
        .get_or_init(|| std::sync::Mutex::new(String::new()))
        .lock()
    {
        *current = context.into();
    }
}
pub fn set_last_command(command: impl Into<String>) {
    if let Ok(mut current) = LAST_COMMAND
        .get_or_init(|| std::sync::Mutex::new("none".into()))
        .lock()
    {
        *current = command.into();
    }
}
#[allow(dead_code)]
fn crash_context() -> String {
    let state = CRASH_CONTEXT
        .get_or_init(|| std::sync::Mutex::new("state unavailable".into()))
        .lock()
        .map(|s| s.clone())
        .unwrap_or_else(|_| "state lock poisoned".into());
    let command = LAST_COMMAND
        .get_or_init(|| std::sync::Mutex::new("none".into()))
        .lock()
        .map(|s| s.clone())
        .unwrap_or_else(|_| "command lock poisoned".into());
    format!("{state}; last_command={command}")
}
#[allow(dead_code)]
fn append_bounded_crash_report(path: &std::path::Path, report: &[u8]) {
    use std::io::{Read, Write};
    const MAX: usize = 256 * 1024;
    let _ = std::fs::create_dir_all(path.parent().unwrap_or_else(|| std::path::Path::new(".")));
    let mut old = Vec::new();
    if let Ok(mut file) = std::fs::File::open(path) {
        let _ = file.read_to_end(&mut old);
    }
    let report = if report.len() > MAX {
        &report[report.len() - MAX..]
    } else {
        report
    };
    let keep = MAX.saturating_sub(report.len());
    if old.len() > keep {
        old.drain(..old.len() - keep);
    }
    if let Ok(mut file) = std::fs::OpenOptions::new()
        .create(true)
        .write(true)
        .truncate(true)
        .open(path)
    {
        let _ = file.write_all(&old);
        let _ = file.write_all(report);
        let _ = file.flush();
        let _ = file.sync_data();
    }
}

#[cfg(target_os = "linux")]
fn output_codec() -> Option<String> {
    let pactl = |args: &[&str]| {
        let out = std::process::Command::new("pactl")
            .args(args)
            .output()
            .ok()?;
        out.status
            .success()
            .then(|| String::from_utf8_lossy(&out.stdout).into_owned())
    };
    let name = pactl(&["get-default-sink"])?;
    let sinks: serde_json::Value =
        serde_json::from_str(&pactl(&["--format=json", "list", "sinks"])?).ok()?;
    let sink = sinks
        .as_array()?
        .iter()
        .find(|s| s["name"] == name.trim() && s["state"] == "RUNNING")?;
    let props = &sink["properties"];
    let codec = props["api.bluez5.codec"]
        .as_str()
        .or_else(|| props["bluetooth.codec"].as_str())?;
    Some(codec.to_uppercase())
}

pub fn run() {
    #[cfg(windows)]
    win_rt::disable_process_eco_qos();
    #[cfg(not(target_os = "ios"))]
    let folder = {
        let dir = directories::ProjectDirs::from("app", "OpenWalkman", "Walkman")
            .map(|d| d.data_local_dir().to_owned())
            .unwrap_or_else(std::env::temp_dir);
        // Seamlessly carry over settings, playlists & Sound Adjustment presets from legacy WM Music folder.
        if !dir.join("settings.json").exists() {
            if let Some(legacy) = directories::ProjectDirs::from("app", "WM", "WM Music")
                .map(|d| d.data_local_dir().to_owned())
            {
                if legacy.join("settings.json").exists() {
                    let _ = std::fs::create_dir_all(&dir);
                    for name in ["settings.json", "library.json", "favorites.json"] {
                        let src = legacy.join(name);
                        let dst = dir.join(name);
                        if src.is_file() && !dst.exists() {
                            let _ = std::fs::copy(&src, &dst);
                        }
                    }
                }
            }
        }
        dir
    };
    #[cfg(target_os = "ios")]
    let folder = std::env::var_os("HOME")
        .map(|p| PathBuf::from(p).join("Documents"))
        .unwrap_or_else(std::env::temp_dir);
    let log_dir = folder.clone();
    std::panic::set_hook(Box::new(move |info| {
        let report = format!(
            "Velora/OpenWalkman Rust panic\nthread: {:?}\n{info}\n{:?}\n",
            std::thread::current().name(),
            std::backtrace::Backtrace::force_capture()
        );
        // Keep panic details visible to Android logcat as well as the private crash log.
        eprintln!("{report}");
        let _ = std::fs::create_dir_all(&log_dir);
        if let Ok(mut file) = std::fs::OpenOptions::new()
            .create(true)
            .append(true)
            .open(log_dir.join("crash.log"))
        {
            use std::io::Write as _;
            let _ = file.write_all(report.as_bytes());
        }
    }));
    let base = std::env::current_exe()
        .ok()
        .and_then(|exe| exe.parent().map(|p| p.join("assets")))
        .unwrap_or_default();
    let assets = if base.join("ui").is_dir() || base.join("demo/0.flac").exists() {
        base
    } else {
        PathBuf::from(env!("CARGO_MANIFEST_DIR")).join("assets")
    };
    launch(Default::default(), assets, folder);
}
fn launch(mut opts: eframe::NativeOptions, assets: PathBuf, folder: PathBuf) {
    #[cfg(any(target_os = "android", target_os = "ios"))]
    let _ = std::fs::create_dir_all(folder.join("Music"));
    let icon = eframe::icon_data::from_png_bytes(include_bytes!("../assets/icon.png")).unwrap();
    opts.vsync = true;
    opts.multisampling = 0;
    opts.depth_buffer = 0;
    opts.stencil_buffer = 0;
    opts.viewport = egui::ViewportBuilder::default()
        .with_title("Walkman")
        .with_inner_size([1180., 760.])
        .with_min_inner_size([308., 490.])
        .with_icon(icon);
    opts.run_and_return = cfg!(target_os = "android");
    let preview = std::env::var("WM_PREVIEW").ok();
    if preview.as_deref() == Some("tablet") {
        opts.viewport = opts.viewport.with_inner_size([850., 682.]);
    } else if preview.as_deref().is_some_and(|p| p.starts_with("wide")) {
        opts.viewport = opts.viewport.with_inner_size([1100., 780.]);
    } else if preview.is_some() {
        opts.viewport = opts.viewport.with_inner_size([444., 750.]);
    } else {
        #[cfg(not(any(target_os = "android", target_os = "ios")))]
        {
            // Prevent stale eframe window geometry from overriding WMC-style desktop fullscreen,
            // and enter borderless fullscreen right after eframe's Frame-1 `set_visible(true)`
            // so Windows Explorer hides the taskbar and sizes the HWND to 100% of the monitor.
            opts.persist_window = false;
            opts.centered = true;
        }
    }
    let result = eframe::run_native(
        "Walkman",
        opts,
        Box::new(move |cc| {
            #[cfg(windows)]
            let hwnd = {
                use winit::raw_window_handle::{HasWindowHandle, RawWindowHandle};
                match cc.window_handle().map(|handle| handle.as_raw()) {
                    Ok(RawWindowHandle::Win32(handle)) => {
                        Some(windows::Win32::Foundation::HWND(handle.hwnd.get() as *mut _))
                    }
                    _ => None,
                }
            };
            Ok(Box::new(app::App::new(
                &cc.egui_ctx,
                assets,
                folder,
                #[cfg(windows)]
                hwnd,
            )))
        }),
    );
    if let Err(err) = result {
        eprintln!("{err}");
    }
}
#[cfg(target_os = "ios")]
#[no_mangle]
pub extern "C" fn wm_main() {
    run();
}

#[cfg(target_os = "android")]
#[no_mangle]
fn android_main(app: winit::platform::android::activity::AndroidApp) {
    use std::{ffi::CString, fs};

    // NativeActivity enters android_main directly; run() is not called on Android.
    // Install the same durable panic diagnostics here so startup panics are not silent.
    let crash_dir = app.internal_data_path().unwrap_or_else(std::env::temp_dir);
    let panic_log_path = crash_dir.join("velora_crash.txt");
    let previous_panic_hook = std::panic::take_hook();
    std::panic::set_hook(Box::new(move |info| {
        let timestamp = std::time::SystemTime::now()
            .duration_since(std::time::UNIX_EPOCH)
            .unwrap_or_default()
            .as_secs();
        let location = info
            .location()
            .map(|l| format!("{}:{}:{}", l.file(), l.line(), l.column()))
            .unwrap_or_else(|| "unknown".into());
        let payload = info
            .payload()
            .downcast_ref::<&str>()
            .copied()
            .or_else(|| info.payload().downcast_ref::<String>().map(String::as_str))
            .unwrap_or("non-string panic payload");
        let report = format!(
            "\n===== RUST PANIC @ unix:{timestamp} =====\nmessage: {payload}\nlocation: {location}\nthread: {:?}\nrecent_app_state: {}\nbacktrace:\n{:?}\n",
            std::thread::current().name(), crash_context(), std::backtrace::Backtrace::force_capture()
        );
        eprintln!("{report}");
        append_bounded_crash_report(&panic_log_path, report.as_bytes());
        previous_panic_hook(info);
    }));

    struct ActivityGuard;
    impl Drop for ActivityGuard {
        fn drop(&mut self) {
            app::clear_android_ui_ctx();
            android_bt::clear_insets_cache();
            peripheral::clear_activity();
        }
    }

    android_bt::init_process_jni(&app);
    peripheral::set_activity(app.clone());
    android_bt::clear_insets_cache();
    let _activity_guard = ActivityGuard;
    let root = crash_dir;
    let assets = root.join("assets");
    let _ = fs::remove_dir_all(assets.join("demo"));
    let _ = fs::remove_dir_all(assets.join("art"));
    let folder = app.external_data_path().unwrap_or(root);
    let manager = app.asset_manager();
    for name in include!(concat!(env!("OUT_DIR"), "/assets.rs")) {
        let path = assets.join(name);
        let ok = path.metadata().map(|m| m.len() > 0).unwrap_or(false);
        if !ok {
            if let Ok(c_name) = CString::new(name) {
                if let Some(mut asset) = manager.open(&c_name) {
                    let parent = path.parent().unwrap_or_else(|| std::path::Path::new("."));
                    let _ = fs::create_dir_all(parent);
                    let tmp = path.with_extension("tmp");
                    if let Ok(mut out) = fs::File::create(&tmp) {
                        if std::io::copy(&mut asset, &mut out).is_ok() {
                            let _ = fs::rename(&tmp, &path);
                        } else {
                            let _ = fs::remove_file(&tmp);
                        }
                    }
                }
            }
        }
    }
    launch(
        eframe::NativeOptions {
            android_app: Some(app),
            ..Default::default()
        },
        assets,
        folder,
    );
}
