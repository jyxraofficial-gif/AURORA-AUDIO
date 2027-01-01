plugins {
    id("com.android.application")
}

android {
    // This branch launches the original OpenWalkman NativeActivity. The legacy
    // Compose/Media3 implementation under com.aurora.audio is not the active UI
    // or playback owner; compiling it here creates a second, disconnected stack.
    // Keep the native OpenWalkman Java sources under app.wm.nativeplayer active.
    sourceSets.getByName("main").java {
        exclude("com/aurora/audio/**")
    }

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
