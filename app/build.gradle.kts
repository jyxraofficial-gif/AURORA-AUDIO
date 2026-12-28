plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.plugin.compose")
}

android {
    namespace = "com.aurora.audio"
    compileSdk = 36
    ndkVersion = "28.2.13676358"

    defaultConfig {
        applicationId = "com.aurora.audio"
        minSdk = 26
        targetSdk = 36
        versionCode = 1
        versionName = "1.0"
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }

    buildFeatures {
        compose = true
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}

val buildOpenWalkmanNative by tasks.registering(Exec::class) {
    group = "build"
    description = "Build the OpenWalkman decoder and AAudio JNI libraries for Android ABIs."
    // cargo-ndk runs cargo metadata before forwarding Cargo arguments, so its
    // working directory must contain the native crate's Cargo.toml.
    workingDir(file("${rootDir}/engine/openwalkman/native"))
    // Use cargo-ndk's documented environment setting instead of the short platform flag.
    // This avoids -P/-p ambiguity in stale local build scripts.
    environment("CARGO_NDK_PLATFORM", "26")
    environment("RUSTFLAGS", "-C link-arg=-Wl,-z,max-page-size=16384")
    commandLine(
        "cargo", "ndk",
        "-t", "arm64-v8a",
        "-o", "${projectDir}/src/main/jniLibs",
        "build"
    )
    inputs.files(fileTree("${rootDir}/engine/openwalkman") { include("**/*.rs", "**/Cargo.toml") })
    outputs.dir("${projectDir}/src/main/jniLibs")
}

tasks.named("preBuild").configure {
    dependsOn(buildOpenWalkmanNative)
}

dependencies {
    testImplementation("junit:junit:4.13.2")
    testImplementation("org.json:json:20250517")
    androidTestImplementation("androidx.test:runner:1.6.2")
    androidTestImplementation("androidx.test.ext:junit:1.2.1")
    androidTestImplementation("androidx.test.espresso:espresso-core:3.6.1")
    implementation("androidx.media3:media3-exoplayer:1.11.2")
    implementation("androidx.media3:media3-session:1.11.2")
    implementation("androidx.media3:media3-extractor:1.11.2")

    implementation("androidx.activity:activity-compose:1.12.2")
    implementation("androidx.compose.material3:material3:1.4.0")
}
