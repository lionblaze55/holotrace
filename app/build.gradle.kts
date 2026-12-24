// The Android app: the game view, touch controls, menus, sound output, multiplayer and the updater.
// The game itself (rules, bots, models, renderer, synth) is in :core.
plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
}

/** True when screenshot tests were asked for: ./gradlew testDebugUnitTest -Pscreens */
val screens = project.hasProperty("screens")

android {
    namespace = "io.github.lionblaze55.holotrace"
    compileSdk = 35

    defaultConfig {
        applicationId = "io.github.lionblaze55.holotrace"
        minSdk = 26
        targetSdk = 35
        versionCode = 29
        versionName = "2.10.0"
        // phones are arm; the WebRTC library ships native code for each of these
        ndk { abiFilters += listOf("arm64-v8a", "armeabi-v7a") }
    }

    // Release signing. The keystore comes through environment variables (locally from
    // tools/drop-release.sh, in CI from repo secrets); without them, release builds fall back to
    // the debug key so they still install. See docs/Releasing.md.
    val ksFile = System.getenv("HOLOTRACE_KEYSTORE")?.let { file(it) }?.takeIf { it.exists() }
    signingConfigs {
        if (ksFile != null) create("release") {
            storeFile = ksFile
            storePassword = System.getenv("HOLOTRACE_KEYSTORE_PASSWORD")
            keyAlias = System.getenv("HOLOTRACE_KEY_ALIAS")
            keyPassword = System.getenv("HOLOTRACE_KEY_PASSWORD")
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            signingConfig = signingConfigs.findByName("release") ?: signingConfigs.getByName("debug")
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions { jvmTarget = "17" }
    // the screens, match loop and networking, which the Linux version is built from too
    sourceSets["main"].kotlin.srcDir("../shared/src/main/kotlin")
    buildFeatures { compose = true; buildConfig = true }
    packaging { resources.excludes += "/META-INF/{AL2.0,LGPL2.1}" }
    testOptions {
        unitTests.isIncludeAndroidResources = true
        unitTests.isReturnDefaultValues = true
        unitTests.all { it.systemProperty("robolectric.pixelCopyRenderMode", "hardware"); it.maxHeapSize = "3g" }
    }
    if (screens) {
        sourceSets["test"].java.srcDir("src/screens/java")
        sourceSets["test"].resources.srcDir("src/screens/resources")
    }
}

dependencies {
    implementation(project(":core"))
    val composeBom = platform("androidx.compose:compose-bom:2024.12.01")
    implementation(composeBom)
    implementation("androidx.core:core-ktx:1.15.0")
    implementation("androidx.activity:activity-compose:1.9.3")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.8.7")
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.foundation:foundation")
    implementation("androidx.compose.material3:material3")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.9.0")
    // Room codes over the internet: WebRTC data channels, with PeerJS's public server to find each other
    implementation("io.getstream:stream-webrtc-android:1.3.8")
    implementation("com.squareup.okhttp3:okhttp:4.12.0")
    testImplementation("junit:junit:4.13.2")
    // Screenshot tests (src/screens/) render the menus with Robolectric over a still from the
    // desktop preview. They need large downloads, so they only run with -Pscreens.
    if (screens) {
        testImplementation("org.robolectric:robolectric:4.17")
        testImplementation("org.robolectric:nativeruntime-dist-compat:1.0.17")
        testImplementation("androidx.compose.ui:ui-test-junit4")
        testImplementation("androidx.test:core:1.6.1")
    }
    debugImplementation("androidx.compose.ui:ui-test-manifest")
}
