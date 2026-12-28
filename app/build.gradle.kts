plugins {
    id("com.android.application")
}

android {
    namespace = "app.wm.nativeplayer"
    compileSdk = 36
    ndkVersion = "28.2.13676358"

    defaultConfig {
        // Keep the existing application ID so this migration can update the installed Velora app.
        applicationId = "com.aurora.audio"
        minSdk = 26
        targetSdk = 36
        versionCode = 1
        versionName = "1.0"
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}

val buildOpenWalkmanNative by tasks.registering(Exec::class) {
    group = "build"
    description = "Build the OpenWalkman Rust engine and Android ARM64 native library."
    workingDir(file("\${rootDir}/engine/openwalkman/native"))
    environment("CARGO_NDK_PLATFORM", "26")
    environment("RUSTFLAGS", "-C link-arg=-Wl,-z,max-page-size=16384")
    commandLine(
        "cargo", "ndk",
        "-t", "arm64-v8a",
        "-o", "\${projectDir}/src/main/jniLibs",
        "build"
    )
    inputs.files(fileTree("\${rootDir}/engine/openwalkman") { include("**/*.rs", "**/Cargo.toml") })
    outputs.dir("\${projectDir}/src/main/jniLibs")
}

tasks.named("preBuild").configure {
    dependsOn(buildOpenWalkmanNative)
}
