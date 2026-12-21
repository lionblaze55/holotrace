// Screen shots on a computer: draws some of the app's Compose screens to PNG files with Compose
// for Desktop, sharing the app's own UI files (only ones with no Android parts). Run it with
//   ./gradlew :shots:run
// The PNGs land in shots/out/. See docs/Desktop-preview.md.
plugins {
    id("org.jetbrains.kotlin.jvm")
    id("org.jetbrains.kotlin.plugin.compose")
    id("org.jetbrains.compose")
    application
}

java {
    sourceCompatibility = JavaVersion.VERSION_17
    targetCompatibility = JavaVersion.VERSION_17
}

kotlin {
    compilerOptions { jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17) }
    sourceSets["main"].kotlin {
        // the app's UI files that run anywhere, plus this module's own code
        srcDir("../app/src/main/kotlin")
        include("**/ui/Theme.kt", "**/ui/Widgets.kt", "**/ui/MapVote.kt", "**/ui/MainMenuView.kt", "**/ui/CycleSheet.kt", "**/shots/**")
    }
}

dependencies {
    implementation(project(":core"))
    implementation(compose.desktop.currentOs)
    implementation(compose.material3)
}

application {
    mainClass.set("io.github.lionblaze55.holotrace.shots.ShotsKt")
}

tasks.named<JavaExec>("run") { workingDir = rootDir }
