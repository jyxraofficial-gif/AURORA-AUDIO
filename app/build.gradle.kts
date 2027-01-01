plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.plugin.compose")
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
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }

    buildTypes {
        getByName("debug") { isDebuggable = true }
        getByName("release") {
            isDebuggable = false
            isMinifyEnabled = false
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    buildFeatures {
        compose = true
    }
}

dependencies {
    implementation(platform("androidx.compose:compose-bom:2025.08.00"))
    implementation("androidx.compose.animation:animation")
    implementation("androidx.compose.foundation:foundation")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.runtime:runtime")
    implementation("androidx.compose.ui:ui")
    implementation("androidx.activity:activity-compose:1.10.1")

    implementation("androidx.media3:media3-common:1.8.0")
    implementation("androidx.media3:media3-exoplayer:1.8.0")
    implementation("androidx.media3:media3-session:1.8.0")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.10.2")

    testImplementation("junit:junit:4.13.2")
    testImplementation("org.json:json:20240303")
    androidTestImplementation("androidx.test:runner:1.6.2")
    androidTestImplementation("androidx.test.ext:junit:1.2.1")
    androidTestImplementation("androidx.test:core-ktx:1.6.1")
}

val buildOpenWalkmanNative by tasks.registering(Exec::class) {
    group = "build"
    description = "Build the OpenWalkman Rust engine for Android ARM64 and x86_64."
    workingDir(file("${rootDir}/engine/openwalkman/native"))
    environment("CARGO_NDK_PLATFORM", "26")
    environment("RUSTFLAGS", "-C link-arg=-Wl,-z,max-page-size=16384")
    commandLine(
        "cargo", "ndk",
        "-t", "arm64-v8a",
        "-t", "x86_64",
        "-o", "${projectDir}/src/main/jniLibs",
        "build"
    )
    inputs.files(fileTree("${rootDir}/engine/openwalkman") { include("**/*.rs", "**/Cargo.toml") })
    outputs.dir("${projectDir}/src/main/jniLibs")
}

// Register the copied upstream UI/device files through AGP's Variant API.
// The generated-source API wires the staging task into Android asset merging.
val stageOpenWalkmanAssets by tasks.registering(StageOpenWalkmanAssets::class) {
    group = "build"
    description = "Stage the upstream OpenWalkman Android UI and device assets."
    sourceDirectory.set(layout.projectDirectory.dir("../engine/openwalkman/native/assets"))
}

androidComponents {
    onVariants(selector().all()) { variant ->
        variant.sources.assets?.addGeneratedSourceDirectory(
            stageOpenWalkmanAssets,
            StageOpenWalkmanAssets::outputDirectory
        )
    }
}

tasks.named("preBuild").configure {
    dependsOn(buildOpenWalkmanNative)
}

abstract class StageOpenWalkmanAssets : org.gradle.api.DefaultTask() {
    @get:org.gradle.api.tasks.InputDirectory
    abstract val sourceDirectory: org.gradle.api.file.DirectoryProperty

    @get:org.gradle.api.tasks.OutputDirectory
    abstract val outputDirectory: org.gradle.api.file.DirectoryProperty

    @org.gradle.api.tasks.TaskAction
    fun stageAssets() {
        project.copy {
            from(sourceDirectory.get().asFile)
            include("ui/**", "devices/**")
            into(outputDirectory.get().asFile)
        }
    }
}
