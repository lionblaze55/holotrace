// The desktop preview: draws game scenes with the real renderer to PNG files, on a computer,
// using OpenGL ES through LWJGL. Run it with
//   ./gradlew :desktop:run --args="<shot> [<shot> ...]"   (PNGs land in desktop/out/)
// See docs/Desktop-preview.md for the scenes.
plugins {
    id("org.jetbrains.kotlin.jvm")
    application
}

java {
    sourceCompatibility = JavaVersion.VERSION_17
    targetCompatibility = JavaVersion.VERSION_17
}
kotlin {
    compilerOptions { jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17) }
}

val lwjgl = "3.3.4"
val natives = "natives-linux"

dependencies {
    implementation(project(":core"))
    implementation("org.lwjgl:lwjgl:$lwjgl")
    implementation("org.lwjgl:lwjgl-egl:$lwjgl")
    implementation("org.lwjgl:lwjgl-opengles:$lwjgl")
    runtimeOnly("org.lwjgl:lwjgl:$lwjgl:$natives")
    runtimeOnly("org.lwjgl:lwjgl-opengles:$lwjgl:$natives")
}

application {
    mainClass.set("io.github.lionblaze55.holotrace.desktop.PreviewKt")
}

// Mesa's EGL picks its platform from this: "surfaceless" draws without a window or display.
tasks.named<JavaExec>("run") {
    environment("EGL_PLATFORM", "surfaceless")
    workingDir = rootDir
}
