/*
 * What the shared game needs from the device it runs on. Everything in shared/ is built into both
 * the Android app and the Linux version, so it can't use anything that only one of them has; it
 * goes through these instead. The Android side is app/.../platform/AndroidPlatform.kt, the Linux
 * side is pc/.../PcPlatform.kt.
 */
package io.github.lionblaze55.holotrace.platform

import androidx.compose.ui.text.font.FontFamily
import io.github.lionblaze55.holotrace.core.audio.Synth
import io.github.lionblaze55.holotrace.core.input.Act
import io.github.lionblaze55.holotrace.core.input.Binds
import io.github.lionblaze55.holotrace.core.match.Settings
import io.github.lionblaze55.holotrace.core.sim.Input
import io.github.lionblaze55.holotrace.net.Rtc
import kotlinx.coroutines.CoroutineDispatcher

/** Milliseconds on a clock that only ever goes forward, for timing things (it isn't the time of day). */
fun clockMs(): Long = System.nanoTime() / 1_000_000

/** A newer version on GitHub. [url] is the download for this kind of device, [size] bytes long. */
data class Release(val version: String, val notes: String, val url: String, val size: Long)

/** The device: its UI thread, clipboard, network and updates. */
interface Platform {
    /** Runs coroutines on the UI thread. */
    val ui: CoroutineDispatcher
    /** Runs [f] on the UI thread soon, or after [delayMs]. Any thread. */
    fun post(delayMs: Long = 0, f: () -> Unit)

    /** Closes the game. */
    fun quit()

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

    /**
     * Keeps Wi-Fi awake until closed. Phones nap between messages to save power, which holds messages up for
     * a tenth of a second or more at a time.
     */
    fun quickWifi(): AutoCloseable = AutoCloseable { }

    /** The game's own font for rider emblems (shared/src/main/assets/emblems.ttf), so they look the same on every device. */
    val emblemFont: FontFamily

    /** WebRTC, for rooms over the internet. */
    val rtc: Rtc

    /** The installed version, like "2.9.1". */
    val version: String
    /** What the name of this device's download on a release ends in, or null if the game can't update itself here. */
    val updateFile: String? get() = null
    /** Downloads and installs [r], calling [progress] with 0 to 1 as it goes. Throws if that fails. */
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

/** A keyboard or controller whose keys the player can change. */
interface Rebindable {
    /** What its keys are saved under in Settings.binds. */
    val id: String
    val label: String
    val defaults: Binds
    /** What's written on the key with this [code]. */
    fun name(code: Int): String
    /** Waits for the next press and gives [heard] its code, or null if the player backed out. Nothing else reacts to that press. */
    fun listen(heard: (Int?) -> Unit)
    /** Stops waiting. */
    fun stopListening()
}

/** Where the player's controls come from, and what they show. */
interface PlayerControls {
    var settings: Settings
    /** Devices whose keys can be changed. None on phones, where they're fixed. */
    val rebindable: List<Rebindable> get() = emptyList()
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
    /** The control to point out on screen, in training; null for none. Only on-screen controls have anything to show. UI thread. */
    var pointAt: Act?
        get() = null
        set(_) {}
}
