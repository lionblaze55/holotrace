/*
 * The synthesiser: every sound and the music are audible, don't clip, render faster than real
 * time, and it's silent when nothing is playing.
 */
package io.github.lionblaze55.holotrace.core.audio

import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import kotlin.math.abs
import kotlin.math.sqrt

/** Renders the synth and checks it makes sound, stays in range and keeps up with real time. */
class SynthTest {
    private fun render(s: Synth, seconds: Float): FloatArray {
        val n = (seconds * s.rate).toInt(); val out = FloatArray(n); val block = FloatArray(256)
        var i = 0
        while (i < n) { val m = minOf(256, n - i); s.render(block, m); block.copyInto(out, i, 0, m); i += m }
        return out
    }

    @Test fun musicAndEffectsAreAudibleAndClean() {
        val s = Synth(48000)
        s.music("arena"); s.motor(true, 0.8f, true)
        s.go(); s.shatter(1f); s.kill(); s.pickup(); s.use("aegis"); s.win()
        val t0 = System.nanoTime()
        val x = render(s, 6f)
        val ms = (System.nanoTime() - t0) / 1e6
        assertTrue("no NaN", x.none { it.isNaN() })
        val rms = sqrt(x.map { it * it }.average()).toFloat()
        assertTrue("audible ($rms)", rms > 0.02f)
        assertTrue("not clipping all the time", x.count { abs(it) >= 0.999f } < x.size / 100)
        println("6 s of audio rendered in ${ms.toInt()} ms, rms $rms")
        assertTrue("faster than real time", ms < 6000)
        System.getProperty("holotrace.wav")?.let { writeWav(File(it), x, s.rate) }
    }

    @Test fun silenceWhenIdle() {
        val s = Synth(48000)
        val x = render(s, 1f)
        assertTrue(x.all { abs(it) < 1e-3f })
    }

    private fun writeWav(f: File, x: FloatArray, rate: Int) {
        val b = java.io.ByteArrayOutputStream()
        fun i32(v: Int) { b.write(v and 255); b.write((v shr 8) and 255); b.write((v shr 16) and 255); b.write((v shr 24) and 255) }
        fun i16(v: Int) { b.write(v and 255); b.write((v shr 8) and 255) }
        b.write("RIFF".toByteArray()); i32(36 + x.size * 2); b.write("WAVEfmt ".toByteArray()); i32(16); i16(1); i16(1); i32(rate); i32(rate * 2); i16(2); i16(16)
        b.write("data".toByteArray()); i32(x.size * 2); for (v in x) i16((v * 32767).toInt())
        f.writeBytes(b.toByteArray())
    }
}
