/*
 * What the shared game needs from the device it runs on. Everything in shared/ is built into both
 * the Android app and the Linux version, so it can't use anything that only one of them has; it
 * goes through these instead. The Android side is app/.../platform/AndroidPlatform.kt, the Linux
 * side is pc/.../PcPlatform.kt.
 */
package io.github.lionblaze55.holotrace.platform

import io.github.lionblaze55.holotrace.core.audio.Synth
import io.github.lionblaze55.holotrace.core.match.Settings
import io.github.lionblaze55.holotrace.core.sim.Input
import io.github.lionblaze55.holotrace.net.ClientEvents
import io.github.lionblaze55.holotrace.net.ClientTransport
import io.github.lionblaze55.holotrace.net.HostEvents
import io.github.lionblaze55.holotrace.net.HostTransport
import kotlinx.coroutines.CoroutineDispatcher

/** Milliseconds on a clock that only ever goes forward, for timing things (it isn't the time of day). */
fun clockMs(): Long = System.nanoTime() / 1_000_000

/** A newer version on GitHub. [url] is the download, [page] the release's page. */
data class Release(val version: String, val notes: String, val url: String, val page: String, val size: Long)

/** Your own TURN relay for online rooms (Settings), or blanks. */
data class Turn(val url: String, val user: String, val pass: String)

/** The device: its UI thread, clipboard, network and updates. */
interface Platform {
    /** Runs coroutines on the UI thread. */
    val ui: CoroutineDispatcher
    /** Runs [f] on the UI thread soon, or after [delayMs]. Any thread. */
    fun post(delayMs: Long = 0, f: () -> Unit)

    /** Played by touch: show the on-screen controls' settings and help. False for a keyboard and mouse. */
    val touch: Boolean
    /** Asks the screen for its highest refresh rate, or for 60 Hz. */
    fun refreshRate(high: Boolean) {}

    /** The clipboard's text, or null if it has none. */
    var clipboard: String?
    /** Offers [text] to other apps, on devices that can; null where they can't. */
    val share: ((text: String) -> Unit)? get() = null

    /** Lets broadcasts from other devices on the network through until closed (phones filter them out to save power). */
    fun hearBroadcasts(): AutoCloseable = AutoCloseable { }

    /** Room codes over the internet work here. */
    val online: Boolean get() = false
    /** Opens an online room with [code]. */
    fun hostOnline(code: String, turn: Turn, ev: HostEvents): HostTransport = error("no online rooms here")
    /** Joins the online room [code]. */
    fun joinOnline(code: String, turn: Turn, ev: ClientEvents): ClientTransport = error("no online rooms here")

    /** The installed version, like "2.9.1". */
    val version: String
    /** The game can update itself here. */
    val updates: Boolean get() = false
    /** When GitHub was last asked for a newer version, in words ("3 hours ago"), or null if never. */
    val lastUpdateCheck: String? get() = null
    /** The newer release on GitHub, or null if this is the latest. Throws if GitHub can't be reached. */
    suspend fun newerRelease(): Release? = null
    /** Downloads and installs [r], calling [progress] with 0 to 1 as it goes. */
    suspend fun update(r: Release, progress: (Float) -> Unit) {}
}

/** Plays the synthesiser out loud. */
interface Sound {
    /** Its sound methods can be called from any thread. */
    val synth: Synth
}

/** Short vibrations, on devices that have them. */
interface Buzzer {
    /** Vibration is on in Settings. */
    var enabled: Boolean
    /** Vibrates for [ms] milliseconds, at [strength] 0 to 1 where it can vary (negative: the usual strength). */
    fun buzz(ms: Int, strength: Float = -1f)
}

/** Where the player's controls come from, and what they show. */
interface PlayerControls {
    var settings: Settings
    /** Takes a new reading. Called once per frame by the game. */
    fun poll(dt: Double): Input
    /** A match is being played, so the controls are live (and shown, if they're on screen). */
    var active: Boolean
    /** Lets go of everything (between matches). */
    fun reset()
    /** Makes the phone's current tilt "straight ahead". */
    fun calibrateTilt() {}
    /** What the controls show: boost [charge] 0 to 1, whether a jump is ready, and the held item's name and colour. UI thread. */
    fun show(charge: Float, jumpReady: Boolean, item: Pair<String, Int>?)
}
