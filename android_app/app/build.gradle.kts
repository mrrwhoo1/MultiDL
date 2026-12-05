plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
    id("com.chaquo.python")
}

android {
    namespace = "com.mrrwhoo1.multidl"
    compileSdk = 35

    defaultConfig {
        applicationId = "com.mrrwhoo1.multidl"
        minSdk = 24
        targetSdk = 35
        versionCode = 2
        versionName = "1.1"

        // Only 64-bit ARM phones (almost every real phone). Leaving out x86_64, which is
        // only used by emulators and Intel Chromebooks, removes about 50 MB from the APK.
        //NOTE: after running app size dropped to 41.5mb
        ndk {
            abiFilters += listOf("arm64-v8a")
        }
    }

    buildFeatures {
        compose = true
    }

    packaging {
        jniLibs {
            // Store the native libraries (FFmpeg, Python) compressed inside the APK. The
            // download gets much smaller. The cost: they are unpacked when the app is
            // installed, so the installed app uses a bit more storage than the download. (worth it.)
            useLegacyPackaging = true
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    kotlinOptions {
        jvmTarget = "17"
    }
}

chaquopy {
    defaultConfig {
        version = "3.13"

        pip {
            install("yt-dlp")
        }
    }
}

dependencies {
    implementation("dev.ffmpegkit-maintained:ffmpeg-kit-full:8.1.7")
    implementation("com.arthenica:smart-exception-java:0.2.1")
    val composeBom = platform("androidx.compose:compose-bom:2024.09.03")
    implementation(composeBom)

    // Extended Material icons, including Icons.Filled.Download.
    implementation("androidx.compose.material:material-icons-extended")

    implementation("androidx.core:core-ktx:1.15.0")
    implementation("androidx.activity:activity-compose:1.9.3")
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.ui:ui-graphics")
    implementation("androidx.compose.ui:ui-tooling-preview")
    implementation("androidx.compose.material3:material3")
    debugImplementation("androidx.compose.ui:ui-tooling")
}
