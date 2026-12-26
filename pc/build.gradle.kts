// The Linux version: a window, keyboard and mouse, sound and a save folder around the same game
// (:core) and the same screens (shared/) as the Android app. Run it with
//   ./gradlew :pc:run
// and make a build to hand out, with Java inside it, with
//   ./gradlew :pc:createDistributable      (lands in pc/build/compose/binaries/main/app/)
plugins {
    id("org.jetbrains.kotlin.jvm")
    id("org.jetbrains.kotlin.plugin.compose")
    id("org.jetbrains.compose")
}

java {
    sourceCompatibility = JavaVersion.VERSION_17
    targetCompatibility = JavaVersion.VERSION_17
}

kotlin {
    compilerOptions { jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17) }
    // the screens, match loop and networking, which the Android app is built from too
    sourceSets["main"].kotlin.srcDir("../shared/src/main/kotlin")
}
// files both versions ship (the emblem font)
sourceSets["main"].resources.srcDir("../shared/src/main/assets")

dependencies {
    implementation(project(":core"))
    implementation(project(":desktop"))   // for LwjglGl, the renderer's OpenGL calls
    implementation(compose.desktop.currentOs)
    implementation(compose.material3)
    val lwjgl = "3.3.4"
    for (m in listOf("lwjgl", "lwjgl-glfw", "lwjgl-opengles")) {
        implementation("org.lwjgl:$m:$lwjgl")
        runtimeOnly("org.lwjgl:$m:$lwjgl:natives-linux")
    }
    // Room codes over the internet: a web socket to PeerJS's public server to find each other, then WebRTC
    implementation("com.squareup.okhttp3:okhttp:4.12.0")
    implementation("dev.onvoid.webrtc:webrtc-java:1.0.2")
    runtimeOnly("dev.onvoid.webrtc:webrtc-java:1.0.2:linux-x86_64")
    testImplementation(kotlin("test"))
    testImplementation("com.squareup.okhttp3:mockwebserver:4.12.0")
}

compose.desktop.application {
    mainClass = "io.github.lionblaze55.holotrace.pc.MainKt"
    // Java's usual garbage collector stops the game for 3 to 18 ms every few seconds, which is a dropped
    // frame or two on a fast screen. This one never stops it. (Java 17 doesn't know the second option.)
    jvmArgs("-XX:+UseZGC", "-XX:+IgnoreUnrecognizedVMOptions", "-XX:+ZGenerational", "-Xmx512m")
    nativeDistributions {
        packageName = "holotrace"
        // the same version as the Android app
        packageVersion = Regex("versionName = \"(.+)\"").find(rootProject.file("app/build.gradle.kts").readText())!!.groupValues[1]
        modules("java.desktop", "jdk.unsupported")   // Java's sound and clipboard; memory access for LWJGL
    }
}
