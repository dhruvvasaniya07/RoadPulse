plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
}

android {
    namespace = "com.roadpulse.app"
    compileSdk {
        version = release(37)
    }

    val contact = providers.gradleProperty("roadpulsePrivacyEmail").orElse("").get().trim()
    require(contact.isEmpty() || contact.matches(Regex("[A-Za-z0-9._%+-]+@[A-Za-z0-9.-]+[.][A-Za-z]{2,}"))) {
        "Invalid roadpulsePrivacyEmail"
    }

    defaultConfig {
        buildConfigField("String", "PRIVACY_CONTACT", "\"$contact\"")
        applicationId = "com.roadpulse.app"
        minSdk = 26
        targetSdk = 37
        versionCode = 8
        versionName = "2.3"

        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }

    buildTypes {
        debug {
            applicationIdSuffix = ".preview"
        }
        release {
            // Keep WorkManager and Room initialization intact on fresh installs.
            optimization { enable = false }
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_11
        targetCompatibility = JavaVersion.VERSION_11
    }
    buildFeatures {
        compose = true
        buildConfig = true
    }
}

dependencies {
    implementation("com.microsoft.onnxruntime:onnxruntime-android:1.22.0")
    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.compose.material3)
    implementation(libs.androidx.compose.ui)
    implementation(libs.androidx.compose.ui.graphics)
    implementation(libs.androidx.compose.ui.tooling.preview)
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.lifecycle.runtime.ktx)
    testImplementation(libs.junit)
    androidTestImplementation(platform(libs.androidx.compose.bom))
    androidTestImplementation(libs.androidx.compose.ui.test.junit4)
    androidTestImplementation(libs.androidx.espresso.core)
    androidTestImplementation(libs.androidx.junit)
    debugImplementation(libs.androidx.compose.ui.test.manifest)
    debugImplementation(libs.androidx.compose.ui.tooling)

    // Camera: preview + video recording + the dashcam-style text stamp (OverlayEffect)
    implementation("androidx.camera:camera-core:1.5.2")
    implementation("androidx.camera:camera-camera2:1.5.2")
    implementation("androidx.camera:camera-lifecycle:1.5.2")
    implementation("androidx.camera:camera-video:1.5.2")
    implementation("androidx.camera:camera-view:1.5.2")
    implementation("androidx.camera:camera-effects:1.5.2")
    implementation("androidx.media3:media3-transformer:1.11.1")
    // GPS
    implementation("com.google.android.gms:play-services-location:21.3.0")
    // Talking to the server
    implementation("com.squareup.okhttp3:okhttp:4.12.0")
    // Recording keeps running as a foreground service; uploads are retried by WorkManager
    implementation("androidx.lifecycle:lifecycle-service:2.8.7")
    implementation("androidx.work:work-runtime-ktx:2.9.1")
    // Community map (OpenStreetMap tiles, no API key)
    implementation("org.osmdroid:osmdroid-android:6.1.20")
}
