// Holotrace's Gradle modules:
//   :core     the game itself in plain Kotlin: rules, bots, models, renderer, sound synthesis.
//             No Android code, so it builds and tests on any computer.
//   :app      the Android app: game view, touch controls, online rooms, updater.
//   :pc       the Linux version: window, keyboard and mouse, sound.
//   :desktop  a preview tool that draws game scenes to PNG files on a computer (see docs/Desktop-preview.md).
//   :shots    draws some of the game's screens to PNG files on a computer, with Compose for Desktop.
// :app, :pc and :shots also build the code in shared/ (screens, match loop, networking), each against
// its own Compose.
pluginManagement {
    repositories {
        google()
        mavenCentral()
        gradlePluginPortal()
    }
}
dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    repositories {
        google()
        mavenCentral()
    }
}
rootProject.name = "Holotrace"
include(":core", ":app", ":desktop", ":shots", ":pc")
