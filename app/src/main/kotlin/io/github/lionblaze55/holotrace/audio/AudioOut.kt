/*
 * Plays the synthesiser (core/.../audio/Synth.kt) through a stereo AudioTrack on its own thread.
 */
package io.github.lionblaze55.holotrace.audio

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioTrack
import android.os.Process
import io.github.lionblaze55.holotrace.core.audio.Synth

class AudioOut(ctx: Context) {
    private val rate: Int = (ctx.getSystemService(Context.AUDIO_SERVICE) as AudioManager)
        .getProperty(AudioManager.PROPERTY_OUTPUT_SAMPLE_RATE)?.toIntOrNull()?.takeIf { it in 22050..96000 } ?: 48000
    /** The synthesiser. Its sound methods can be called from any thread. */
    val synth = Synth(rate)
    @Volatile private var running = false
    @Volatile private var paused = false
    private var thread: Thread? = null

    /** Starts the audio thread (if it isn't running). */
    fun start() {
        if (running) { paused = false; return }
        running = true; paused = false
        thread = Thread({ loop() }, "holotrace-audio").also { it.start() }
    }

    /** Pauses output (the app went to the background). */
    fun pause() { paused = true }

    /** Stops the thread for good. */
    fun stop() { running = false; thread?.join(500); thread = null }

    private fun loop() {
        Process.setThreadPriority(Process.THREAD_PRIORITY_URGENT_AUDIO)
        val min = AudioTrack.getMinBufferSize(rate, AudioFormat.CHANNEL_OUT_STEREO, AudioFormat.ENCODING_PCM_FLOAT)
        val track = AudioTrack.Builder()
            .setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_GAME).setContentType(AudioAttributes.CONTENT_TYPE_MUSIC).build())
            .setAudioFormat(AudioFormat.Builder().setEncoding(AudioFormat.ENCODING_PCM_FLOAT).setSampleRate(rate).setChannelMask(AudioFormat.CHANNEL_OUT_STEREO).build())
            .setBufferSizeInBytes(maxOf(min, 4096 * 8))
            .setPerformanceMode(AudioTrack.PERFORMANCE_MODE_LOW_LATENCY)
            .setTransferMode(AudioTrack.MODE_STREAM)
            .build()
        // 256 frames at a time: left and right alternate, so the block holds twice that
        val frames = 256
        val block = FloatArray(frames * 2)
        track.play()
        try {
            while (running) {
                if (paused) { if (track.playState == AudioTrack.PLAYSTATE_PLAYING) track.pause(); Thread.sleep(50); continue }
                if (track.playState != AudioTrack.PLAYSTATE_PLAYING) track.play()
                synth.render(block, frames)
                track.write(block, 0, block.size, AudioTrack.WRITE_BLOCKING)
            }
        } catch (e: InterruptedException) {
        } finally {
            track.stop(); track.release()
        }
    }
}
