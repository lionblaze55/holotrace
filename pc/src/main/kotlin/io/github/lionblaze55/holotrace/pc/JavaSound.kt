/*
 * Plays the synthesiser (core/.../audio/Synth.kt) through Java's own sound output on its own
 * thread, which on Linux reaches PipeWire, PulseAudio or ALSA. With no sound device the game runs
 * silently.
 */
package io.github.lionblaze55.holotrace.pc

import io.github.lionblaze55.holotrace.core.audio.Synth
import io.github.lionblaze55.holotrace.platform.Sound
import javax.sound.sampled.AudioFormat
import javax.sound.sampled.AudioSystem
import javax.sound.sampled.SourceDataLine
import kotlin.concurrent.thread

class JavaSound : Sound {
    private val rate = 48000
    override val synth = Synth(rate)
    @Volatile private var running = false
    private var player: Thread? = null

    /** Opens the sound output and starts playing. */
    fun start() {
        val format = AudioFormat(rate.toFloat(), 16, 2, true, false)
        val line = try { AudioSystem.getSourceDataLine(format).apply { open(format, BUFFER * 4); start() } }
            catch (e: Exception) { System.err.println("No sound: ${e.message}"); return }
        running = true
        player = thread(name = "holotrace-audio", isDaemon = true, priority = Thread.MAX_PRIORITY) { play(line) }
    }

    /** Stops for good. */
    fun stop() { running = false; player?.join(500) }

    private fun play(line: SourceDataLine) {
        val floats = FloatArray(BLOCK * 2); val bytes = ByteArray(BLOCK * 4)
        while (running) {
            synth.render(floats, BLOCK)
            for (i in floats.indices) {
                val v = (floats[i].coerceIn(-1f, 1f) * 32767).toInt()
                bytes[i * 2] = v.toByte(); bytes[i * 2 + 1] = (v shr 8).toByte()
            }
            line.write(bytes, 0, bytes.size)
        }
        line.close()
    }

    private companion object {
        /** Frames made at a time. */
        const val BLOCK = 256
        /** Frames queued ahead: about 40 ms, short enough that sounds land with what you see. */
        const val BUFFER = 2048
    }
}
