plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.plugin.compose")
}

android {
    namespace = "app.hashcheck"
    compileSdk {
        version = release(37) {
            minorApiLevel = 1
        }
    }

    defaultConfig {
        applicationId = "app.hashcheck"
        minSdk = 24
        targetSdk = 37
        versionCode = 3
        versionName = "0.3.0"

        ndk {
            // 32-bit ARM is still common on budget phones; x86_64 is for emulators.
            abiFilters += listOf("armeabi-v7a", "arm64-v8a", "x86_64")
        }
    }

    // Used by the release workflow. Without release.jks the release APK is unsigned.
    signingConfigs {
        val keystore = file("release.jks")
        if (keystore.exists()) {
            create("release") {
                storeFile = keystore
                storePassword = System.getenv("KEYSTORE_PASSWORD")
                keyAlias = System.getenv("KEY_ALIAS")
                keyPassword = System.getenv("KEY_PASSWORD")
            }
        }
    }

    buildTypes {
        release {
            signingConfig = signingConfigs.findByName("release")
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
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

kotlin {
    compilerOptions {
        jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17)
    }
}

dependencies {
    implementation(platform("androidx.compose:compose-bom:2026.12.00"))
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.foundation:foundation")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.material:material-icons-core")
    implementation("androidx.activity:activity-compose:1.9.3")
    implementation("androidx.lifecycle:lifecycle-viewmodel-compose:2.8.7")
    implementation("androidx.documentfile:documentfile:1.1.0")
}

// ---- Rust library ---------------------------------------------------------
// Builds crates/jni for every ABI into src/main/jniLibs before the app is built.
// Needs: rustup targets for the ABIs, `cargo install cargo-ndk`, and ANDROID_NDK_HOME
// (Android Studio's SDK Manager installs the NDK). Pass -PskipRust to reuse the
// libraries that are already in src/main/jniLibs.
val cargoNdk = tasks.register<Exec>("cargoNdk") {
    group = "build"
    description = "Builds the Rust JNI library for every Android ABI with cargo-ndk"
    workingDir = rootDir.parentFile // the repository root, where Cargo.toml lives
    commandLine(
        "cargo", "ndk",
        "-t", "armeabi-v7a", "-t", "arm64-v8a", "-t", "x86_64",
        "-o", file("src/main/jniLibs").absolutePath,
        "build", "--release", "-p", "hashcheck-jni",
    )
}

if (!project.hasProperty("skipRust")) {
    tasks.matching { it.name == "preBuild" }.configureEach { dependsOn(cargoNdk) }
}
