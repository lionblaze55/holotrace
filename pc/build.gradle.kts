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
    testImplementation(kotlin("test"))
}

compose.desktop.application {
    mainClass = "io.github.lionblaze55.holotrace.pc.MainKt"
    nativeDistributions {
        packageName = "holotrace"
        // the same version as the Android app
        packageVersion = Regex("versionName = \"(.+)\"").find(rootProject.file("app/build.gradle.kts").readText())!!.groupValues[1]
        modules("java.desktop", "jdk.unsupported")   // Java's sound and clipboard; memory access for LWJGL
    }
}
