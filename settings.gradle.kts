// Holotrace is three Gradle modules:
//   :core     the game itself in plain Kotlin: rules, bots, models, renderer, sound synthesis.
//             No Android code, so it builds and tests on any computer.
//   :app      the Android app: game view, touch controls, menus, multiplayer, updater.
//   :desktop  a preview tool that draws game scenes to PNG files on a computer (see docs/Desktop-preview.md).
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
include(":core", ":app", ":desktop")
