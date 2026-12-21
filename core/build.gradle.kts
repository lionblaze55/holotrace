// :core is plain Kotlin for the JVM. The Android app and the desktop preview both use it.
plugins {
    `java-library`
    id("org.jetbrains.kotlin.jvm")
}

java {
    sourceCompatibility = JavaVersion.VERSION_17
    targetCompatibility = JavaVersion.VERSION_17
}
kotlin {
    compilerOptions { jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17) }
}

dependencies {
    // Only the JSON tree (no code generation): saves, design files and lobby messages.
    api("org.jetbrains.kotlinx:kotlinx-serialization-json:1.7.3")
    testImplementation("junit:junit:4.13.2")
}

tasks.test {
    // The simulation tests play whole matches at full speed; show what they print.
    testLogging { showStandardStreams = true; events("passed", "failed") }
    // -Pholotrace.audio=<folder> makes SynthTest write every piece of music and effect there as WAV files
    (findProperty("holotrace.audio") as String?)?.let { systemProperty("holotrace.audio", it); outputs.upToDateWhen { false } }
    // -Pholotrace.balance=<matches> makes BalanceTest play that many bot matches per mode and print how each cycle does
    (findProperty("holotrace.balance") as String?)?.let { systemProperty("holotrace.balance", it); outputs.upToDateWhen { false } }
    // -Pholotrace.balance.races=1 skips the arena matches
    (findProperty("holotrace.balance.races") as String?)?.let { systemProperty("holotrace.balance.races", it) }
}
