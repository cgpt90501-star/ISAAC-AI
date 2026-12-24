import java.net.URL

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
}

val releaseKeystorePath = System.getenv("MIAI_RELEASE_KEYSTORE_PATH")

android {
    namespace = "com.mutebi.isaacai"
    compileSdk = 34

    defaultConfig {
        // Release the verified ISAAC application under its established package ID.
        applicationId = "com.mutebi.isaacai"
        minSdk = 26
        targetSdk = 34
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
        versionCode = 11
        versionName = "1.4.4-diagnostic"

    }

    signingConfigs {
        create("miaiRelease") {
            if (!releaseKeystorePath.isNullOrBlank()) {
                storeFile = file(releaseKeystorePath)
                storePassword = System.getenv("MIAI_RELEASE_KEYSTORE_PASSWORD")
                keyAlias = System.getenv("MIAI_RELEASE_KEY_ALIAS")
                keyPassword = System.getenv("MIAI_RELEASE_KEY_PASSWORD")
            }
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = false
            signingConfig = signingConfigs.getByName("miaiRelease")
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    kotlinOptions {
        jvmTarget = "17"
    }

    buildFeatures {
        compose = true
        buildConfig = true
    }
}

dependencies {
    testImplementation("junit:junit:4.13.2")
    // Provide a real JSON implementation in local JVM tests; Android SDK JSON stubs throw RuntimeException.
    testImplementation("org.json:json:20240303")

    androidTestImplementation("androidx.test:runner:1.6.2")
    androidTestImplementation("androidx.test.ext:junit:1.2.1")
    androidTestImplementation("androidx.test:core:1.6.1")
    androidTestImplementation(platform("androidx.compose:compose-bom:2025.02.00"))
    androidTestImplementation("androidx.compose.ui:ui-test-junit4")
    debugImplementation("androidx.compose.ui:ui-test-manifest")

    implementation("androidx.core:core-splashscreen:1.0.1")
    implementation("androidx.camera:camera-core:1.3.4")
    implementation("androidx.camera:camera-camera2:1.3.4")
    implementation("androidx.camera:camera-lifecycle:1.3.4")
    implementation("androidx.camera:camera-view:1.3.4")
    implementation("androidx.lifecycle:lifecycle-service:2.8.7")
    implementation("com.google.mediapipe:tasks-vision:0.10.14")
    implementation("androidx.core:core:1.13.1")
    implementation("androidx.core:core-ktx:1.13.1")
    implementation("androidx.security:security-crypto:1.1.0-alpha06")
    implementation("androidx.appcompat:appcompat:1.7.0")
    implementation("androidx.activity:activity:1.8.2")
    implementation("androidx.activity:activity-ktx:1.8.2")
    implementation("androidx.activity:activity-compose:1.8.2")

    implementation("com.squareup.okhttp3:okhttp:4.12.0")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.8.1")

    implementation(platform("androidx.compose:compose-bom:2025.02.00"))
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.ui:ui-graphics")
    implementation("androidx.compose.ui:ui-tooling-preview")
    implementation("androidx.compose.material3:material3")

    debugImplementation("androidx.compose.ui:ui-tooling")
}


// Fetch the official MediaPipe Hand Landmarker model into app assets before Android compilation.
val handLandmarkerModel = layout.projectDirectory.file("src/main/assets/hand_landmarker.task")
tasks.register("downloadHandLandmarkerModel") {
    outputs.file(handLandmarkerModel)
    doLast {
        val model = handLandmarkerModel.asFile
        if (!model.exists() || model.length() < 1_000_000L) {
            model.parentFile.mkdirs()
            val source = URL("https://storage.googleapis.com/mediapipe-models/hand_landmarker/hand_landmarker/float16/1/hand_landmarker.task")
            source.openStream().use { input -> model.outputStream().use { output -> input.copyTo(output) } }
        }
        check(model.exists() && model.length() > 1_000_000L) { "MediaPipe hand_landmarker.task download failed." }
    }
}
tasks.named("preBuild").configure { dependsOn("downloadHandLandmarkerModel") }
