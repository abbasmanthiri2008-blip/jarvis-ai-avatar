plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
}

// Build native llama.cpp JNI bridge automatically when the source checkout is present.
// When absent, the APK still compiles cleanly and exposes BuildConfig.HAS_NATIVE_LLAMA = false
// so the app honestly reports native model status instead of crashing with UnsatisfiedLinkError.
val llamaCppDir = file("src/main/cpp/llama.cpp")
val hasLlamaCppSource = file("${llamaCppDir.path}/CMakeLists.txt").exists()

android {
    namespace = "com.kvt.jarvis"
    compileSdk = 35
    ndkVersion = "27.3.13750724"

    defaultConfig {
        applicationId = "com.kvt.jarvis"
        minSdk = 29
        targetSdk = 35
        versionCode = 17
        versionName = "1.7.0-small-models-reply-fix"

        buildConfigField("boolean", "HAS_NATIVE_LLAMA", hasLlamaCppSource.toString())

        ndk {
            abiFilters += listOf("arm64-v8a")
        }

        if (hasLlamaCppSource) {
            externalNativeBuild {
                cmake {
                    arguments += listOf(
                        "-DANDROID_STL=c++_shared",
                        "-DCMAKE_C_FLAGS_DEBUG=-O3 -DNDEBUG",
                        "-DCMAKE_CXX_FLAGS_DEBUG=-O3 -DNDEBUG",
                        "-DCMAKE_SHARED_LINKER_FLAGS=-Wl,-z,max-page-size=16384"
                    )
                }
            }
        }

        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }

    buildFeatures {
        compose = true
        buildConfig = true
    }

    if (hasLlamaCppSource) {
        externalNativeBuild {
            cmake {
                path = file("src/main/cpp/CMakeLists.txt")
                version = "3.22.1"
            }
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    kotlinOptions {
        jvmTarget = "17"
    }

    androidResources {
        noCompress += listOf("task", "bin", "tflite")
    }

    packaging {
        jniLibs {
            useLegacyPackaging = true
        }
        resources {
            excludes += setOf(
                "/META-INF/{AL2.0,LGPL2.1}",
                "META-INF/LICENSE*",
                "META-INF/NOTICE*"
            )
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = false
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
        }
    }

    testOptions {
        unitTests.isReturnDefaultValues = true
    }
}

dependencies {
    implementation(platform("androidx.compose:compose-bom:2024.12.01"))
    implementation("androidx.activity:activity-compose:1.9.3")
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.ui:ui-graphics")
    implementation("androidx.compose.ui:ui-tooling-preview")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.material:material-icons-extended")
    implementation("androidx.lifecycle:lifecycle-runtime-ktx:2.8.7")
    implementation("androidx.lifecycle:lifecycle-viewmodel-compose:2.8.7")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.8.7")
    implementation("androidx.core:core-ktx:1.15.0")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.9.0")

    // On-device real 478-landmark 3D face mesh + 52 ARKit blendshapes (Mode A & user context, 16 KB aligned)
    implementation("com.google.mediapipe:tasks-vision:0.10.29")

    // Front camera live preview & visual context tracking (explicit user permission)
    implementation("androidx.camera:camera-core:1.4.1")
    implementation("androidx.camera:camera-camera2:1.4.1")
    implementation("androidx.camera:camera-lifecycle:1.4.1")
    implementation("androidx.camera:camera-view:1.4.1")

    // Secure optional Mode B cloud GPU client (HTTPS + WebSocket) & Keystore token storage
    implementation("com.squareup.okhttp3:okhttp:4.12.0")
    implementation("androidx.security:security-crypto:1.1.0-alpha06")

    // Real-time WebRTC Voice Agent transport via LiveKit
    implementation("io.livekit:livekit-android:2.23.0")

    // EXIF-safe portrait loading
    implementation("androidx.exifinterface:exifinterface:1.3.7")

    debugImplementation("androidx.compose.ui:ui-tooling")

    testImplementation("junit:junit:4.13.2")
    testImplementation("org.json:json:20240303")
}
