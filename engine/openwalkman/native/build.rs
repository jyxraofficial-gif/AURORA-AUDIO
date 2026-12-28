fn collect_assets(root: &std::path::Path, dir: &str, paths: &mut Vec<String>) {
    let current = root.join(dir);
    let Ok(entries) = std::fs::read_dir(current) else {
        return;
    };
    let mut entries: Vec<_> = entries.flatten().collect();
    entries.sort_by_key(|entry| entry.file_name());
    for entry in entries {
        let path = entry.path();
        let relative = format!("{dir}/{}", entry.file_name().to_string_lossy());
        if path.is_dir() {
            collect_assets(root, &relative, paths);
        } else if path.is_file() {
            paths.push(relative);
        }
    }
}

fn main() {
    let target = std::env::var("TARGET").unwrap_or_default();
    if target.contains("windows") {
        let out = std::path::PathBuf::from(std::env::var_os("OUT_DIR").unwrap());
        let rc = out.join("wm-icon.rc");
        std::fs::write(&rc, "1 ICON \"assets/icon.ico\"\n").unwrap();
        let (mut command, resource) = if target.ends_with("-gnu") {
            let file = out.join("wm-icon.o");
            let mut c = std::process::Command::new("windres");
            c.arg("-i").arg(&rc).args(["-O", "coff", "-o"]).arg(&file);
            (c, file)
        } else {
            let file = out.join("wm-icon.res");
            let mut c = std::process::Command::new("rc.exe");
            c.arg("/nologo")
                .arg(format!("/fo{}", file.display()))
                .arg(rc);
            (c, file)
        };
        assert!(command
            .status()
            .expect("Windows SDK rc.exe or MinGW windres is required")
            .success());
        println!("cargo:rustc-link-arg-bin=wm-native={}", resource.display());
    }
    if target.ends_with("windows-gnu") {
        println!("cargo:rustc-cdylib-link-arg=-Wl,--exclude-all-symbols");
    }
    use std::path::PathBuf;
    println!("cargo:rerun-if-changed=assets");
    println!("cargo:rerun-if-changed=assets-android");
    let root = PathBuf::from("assets");
    let dirs: &[&str] = if target.contains("android") {
        // Android APK excludes bundled demo tracks/art (and SST fonts are statically embedded).
        &["ui", "devices"]
    } else {
        &["art", "demo", "ui", "fonts", "devices"]
    };
    let mut paths = Vec::new();
    for dir in dirs {
        collect_assets(&root, dir, &mut paths);
    }
    paths.sort();
    std::fs::write(
        PathBuf::from(std::env::var("OUT_DIR").unwrap()).join("assets.rs"),
        format!("{paths:?}"),
    )
    .unwrap();
}
