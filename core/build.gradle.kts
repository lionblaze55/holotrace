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
    testLogging {
        showStandardStreams = true
        events("passed", "failed")
        exceptionFormat = org.gradle.api.tasks.testing.logging.TestExceptionFormat.FULL
    }
    // -Pholotrace.audio=<folder> makes SynthTest write every piece of music and effect there as WAV files
    (findProperty("holotrace.audio") as String?)?.let { systemProperty("holotrace.audio", it); outputs.upToDateWhen { false } }
    // -Pholotrace.balance=<matches> makes BalanceTest play that many bot matches per mode and print how each cycle does
    (findProperty("holotrace.balance") as String?)?.let { systemProperty("holotrace.balance", it); outputs.upToDateWhen { false } }
    // -Pholotrace.net=1 makes NetSimTest play every mode over every simulated connection and print what riders would see
    // (=arena or =race for one mode, =dm for deathmatch, or a map name); -Pholotrace.netdebug=1 prints each odd moment,
    // -Pholotrace.netbad=1 keeps =dm to the bad connection
    (findProperty("holotrace.net") as String?)?.let { systemProperty("holotrace.net", it); outputs.upToDateWhen { false } }
    (findProperty("holotrace.netdebug") as String?)?.let { systemProperty("holotrace.netdebug", it); outputs.upToDateWhen { false } }
    (findProperty("holotrace.netbad") as String?)?.let { systemProperty("holotrace.netbad", it); outputs.upToDateWhen { false } }
    // -Pholotrace.same=record, then =check after a change, makes SameGameTest show whether anything about the game changed
    (findProperty("holotrace.same") as String?)?.let { systemProperty("holotrace.same", it); outputs.upToDateWhen { false } }
    // -Pholotrace.perf=1 makes PerfTest print how long each frame's CPU work takes
    (findProperty("holotrace.perf") as String?)?.let { systemProperty("holotrace.perf", it); outputs.upToDateWhen { false } }
    // -Pholotrace.trackdump=<folder> makes TrackLayoutTest write each track's centre line and obstacles there as JSON, for plotting
    (findProperty("holotrace.trackdump") as String?)?.let { systemProperty("holotrace.trackdump", it); outputs.upToDateWhen { false } }
    // -Pholotrace.arenadiag=<matches per deck> makes ArenaDiagTest print how each cycle does in the arena
    (findProperty("holotrace.arenadiag") as String?)?.let { systemProperty("holotrace.arenadiag", it); outputs.upToDateWhen { false } }
    // -Pholotrace.racediag=all (or track ids) makes RaceDiagTest print where bots crash on each track
    (findProperty("holotrace.racediag") as String?)?.let { systemProperty("holotrace.racediag", it); outputs.upToDateWhen { false } }
    (findProperty("holotrace.racediag.n") as String?)?.let { systemProperty("holotrace.racediag.n", it) }
    // -Pholotrace.balance.races=1 skips the arena matches
    (findProperty("holotrace.balance.races") as String?)?.let { systemProperty("holotrace.balance.races", it) }
}
