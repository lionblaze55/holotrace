/*
 * The synthesiser: every sound and every piece of music is audible, doesn't clip, renders faster
 * than real time, and it's silent when nothing is playing. It can also write previews to listen
 * to: run the tests with -Dholotrace.audio=<folder> and every piece and effect lands there as a
 * WAV file.
 */
package io.github.lionblaze55.holotrace.core.audio

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import kotlin.math.abs
import kotlin.math.sqrt

/** Renders the synth and checks it makes sound, stays in range and keeps up with real time. */
class SynthTest {
    /** [seconds] of stereo audio from [s]: left and right alternate. */
    private fun render(s: Synth, seconds: Float): FloatArray {
        val n = (seconds * s.rate).toInt(); val out = FloatArray(n * 2); val block = FloatArray(512)
        var i = 0
        while (i < n) {
            val m = minOf(256, n - i)
            s.render(block, m)
            block.copyInto(out, i * 2, 0, m * 2)
            i += m
        }
        return out
    }
    private fun rms(x: FloatArray) = sqrt(x.map { it * it }.average()).toFloat()

    @Test fun musicAndEffectsAreAudibleAndClean() {
        val s = Synth(48000)
        s.music("arena"); s.motor(true, 0.8f, true)
        s.sfx.go()
        s.sfx.shatter(1f)
        s.sfx.kill()
        s.sfx.pickup()
        s.sfx.use("aegis")
        s.sfx.win()
        val t0 = System.nanoTime()
        val x = render(s, 6f)
        val ms = (System.nanoTime() - t0) / 1e6
        assertTrue("no NaN", x.none { it.isNaN() })
        assertTrue("audible (${rms(x)})", rms(x) > 0.02f)
        assertTrue("not clipping", x.count { abs(it) >= 0.999f } < x.size / 1000)
        println("6 s of audio rendered in ${ms.toInt()} ms, rms ${rms(x)}")
        assertTrue("faster than real time", ms < 6000)
    }

    /** The busiest stretch of every piece (its first drop) must render several times faster than it plays, to leave a slow phone room. */
    @Test fun everyPieceIsWrittenRightAndCheapEnough() {
        for ((name, song) in Songs.ALL) {
            for (p in listOf(song.kick, song.clap, song.hat, song.stab, song.arp) + song.bass) assertEquals("$name: patterns are whole bars ($p)", 0, p.length % 16)
            for ((notes, _) in song.melodies) assertEquals("$name: melodies are whole bars", 0, notes.size % 16)
            for (sec in song.form) { assertTrue("$name: bass pattern exists", sec.bass < song.bass.size); assertTrue("$name: melody exists", sec.lead < song.melodies.size) }
            assertTrue("$name: goes round from a real section", song.loop in song.form.indices)
            val s = Synth(48000); s.music(name)
            val drop = song.starts[song.form.indexOfFirst { it.impact }.coerceAtLeast(0)] * 4 * 60f / song.bpm
            render(s, drop)
            val t0 = System.nanoTime(); val x = render(s, 8f); val ms = (System.nanoTime() - t0) / 1e6
            assertTrue("$name: no NaN", x.none { it.isNaN() })
            assertTrue("$name: audible (${rms(x)})", rms(x) > 0.02f)
            assertTrue("$name: not clipping", x.count { abs(it) >= 0.999f } < x.size / 1000)
            println("$name: 8 s of its drop rendered in ${ms.toInt()} ms, rms ${rms(x)}")
            assertTrue("$name: at least four times faster than real time ($ms ms)", ms < 2000)
        }
    }

    /** After playing through once a piece goes round from its loop point, so its opening isn't heard again. */
    @Test fun aPieceGoesRoundFromItsLoopPoint() {
        val song = Songs.ALL.getValue("arena"); val all = song.bars * 16; val from = song.starts[song.loop] * 16
        assertTrue("the arena piece has an opening to skip", from > 0)
        assertEquals(all - 1, song.place(all - 1))
        assertEquals(from, song.place(all))
        assertEquals(from, song.place(all + (all - from)))
        assertEquals(0, Songs.ALL.getValue("menu").let { it.place(it.bars * 16) })
    }

    /**
     * Once a match is under way its music never drops out: from the drop on, through the quieter stretches and
     * round the loop, no second of it is much quieter than the rest.
     */
    @Test fun matchMusicHoldsSteady() {
        for (name in listOf("arena", "arena2", "race", "race2")) {
            val s = Synth(48000)
            s.music(name)
            render(s, 2f)
            s.drop()
            render(s, 4f)
            val x = render(s, 150f); val second = s.rate * 2
            val levels = (0 until x.size / second).map { rms(x.copyOfRange(it * second, (it + 1) * second)) }
            val quietest = levels.min(); val typical = levels.sorted()[levels.size / 2]
            println("$name: quietest second ${"%.3f".format(quietest)}, typical ${"%.3f".format(typical)}")
            assertTrue("$name: the quietest second ($quietest) is within 8 dB of a typical one ($typical)", quietest > typical * 0.4f)
        }
    }

    /** The master volume scales the finished mix and nothing else: half is every sample halved. */
    @Test fun theMasterVolumeScalesTheWholeMix() {
        fun mix(master: Float): FloatArray {
            val s = Synth(48000); s.setVolumes(0.5f, 0.8f, 0.4f, master)
            s.music("arena")
            s.drop()
            s.motor(true, 1f, false)
            s.sfx.pickup()
            return render(s, 1f)
        }
        val full = mix(1f); val half = mix(0.5f); val off = mix(0f)
        assertTrue("the mix should make sound", full.any { abs(it) > 0.05f })
        for (i in full.indices) assertEquals(full[i] * 0.5f, half[i], 1e-5f)
        assertTrue(off.all { it == 0f })
    }

    @Test fun silenceWhenIdle() {
        val s = Synth(48000)
        val x = render(s, 1f)
        assertTrue(x.all { abs(it) < 1e-3f })
    }

    /** With -Dholotrace.audio=<folder>: writes each piece (two minutes) and each effect to a WAV file there. */
    @Test fun writePreviews() {
        val dir = File(System.getProperty("holotrace.audio") ?: return).apply { mkdirs() }
        for (name in Songs.ALL.keys) { val s = Synth(48000); s.music(name); writeWav(File(dir, "music-$name.wav"), render(s, 150f), s.rate) }
        val effects: Map<String, (Sfx) -> Unit> = linkedMapOf(
            "click" to { it.click() }, "back" to { it.back() }, "hop" to { it.hop(0.5f) },
            "beep" to { it.beep(false) }, "beep-high" to { it.beep(true) }, "go" to { it.go() }, "lap" to { it.lap() }, "win" to { it.win() }, "lose" to { it.lose() },
            "snap" to { it.snap() }, "jump" to { it.jump() }, "land" to { it.land() }, "boost" to { it.boost() }, "pad" to { it.pad() }, "scrape" to { it.scrape() },
            "glance-soft" to { it.glance(0.2f) }, "glance-hard" to { it.glance(1f) }, "ram" to { it.ram(1f) }, "shield" to { it.shield() }, "pickup" to { it.pickup() },
            "use-surge" to { it.use("surge") }, "use-collapse" to { it.use("collapse") }, "use-phase" to { it.use("phase") },
            "use-aegis" to { it.use("aegis") }, "use-longwake" to { it.use("longwake") },
            "shatter" to { it.shatter(1f) }, "kill" to { it.kill() }, "respawn" to { it.respawn() }, "rez-in" to { it.rezIn() },
        )
        for ((name, play) in effects) { val s = Synth(48000); play(s.sfx); writeWav(File(dir, "sfx-$name.wav"), render(s, 3.2f), s.rate) }
        // the motor: pulling away, cruising, a boost, slowing
        val s = Synth(48000); val parts = ArrayList<FloatArray>()
        for (k in 0 until 80) {
            val t = k / 10f
            s.motor(
                true, when { t < 3 -> t / 3; t < 5 -> 1f; t < 6.5f -> 1.25f; else -> 1 - (t - 6.5f) / 3 }.coerceIn(0f, 1.3f), t in 5f..6.5f,
            )
            parts += render(s, 0.1f)
        }
        writeWav(File(dir, "motor.wav"), parts.reduce { a, b -> a + b }, s.rate)
        // the start of a match as the game plays it: the build-up, the countdown, GO and the drop, then some riding
        val m = Synth(48000); val mix = ArrayList<FloatArray>(); m.music("arena")
        val cues: List<Pair<Float, (Synth) -> Unit>> = listOf(
            5f to { it.sfx.rezIn() }, 7f to { it.sfx.beep(false) }, 8f to { it.sfx.beep(false) }, 9f to { it.sfx.beep(false) },
            10f to { it.sfx.go(); it.drop(); it.motor(true, 1f, false) }, 12f to { it.sfx.snap() }, 13f to { it.sfx.jump() }, 13.6f to { it.sfx.land() },
            15f to { it.sfx.glance(0.5f) }, 16.5f to { it.sfx.pickup() }, 18f to { it.sfx.use("surge"); it.motor(true, 1.2f, true) }, 20f to { it.motor(true, 1f, false) },
            21f to { it.sfx.shatter(0.9f); it.sfx.kill() }, 24f to { it.sfx.ram(0.8f) }, 26f to { it.sfx.shatter(1f); it.motor(false, 0f, false) }, 28.4f to { it.sfx.respawn() },
        )
        var k = 0
        for (step in 0 until 340) { val t = step / 10f; while (k < cues.size && cues[k].first <= t) cues[k++].second(m); mix += render(m, 0.1f) }
        writeWav(File(dir, "demo-match.wav"), mix.reduce { a, b -> a + b }, m.rate)
    }

    private fun writeWav(f: File, x: FloatArray, rate: Int) {
        val b = java.io.ByteArrayOutputStream()
        fun i32(v: Int) {
            b.write(v and 255); b.write((v shr 8) and 255)
            b.write((v shr 16) and 255); b.write((v shr 24) and 255)
        }
        fun i16(v: Int) { b.write(v and 255); b.write((v shr 8) and 255) }
        b.write("RIFF".toByteArray())
        i32(36 + x.size * 2)
        b.write("WAVEfmt ".toByteArray())
        i32(16); i16(1); i16(2); i32(rate)
        i32(rate * 4); i16(4); i16(16)
        b.write("data".toByteArray()); i32(x.size * 2); for (v in x) i16((v * 32767).toInt())
        f.writeBytes(b.toByteArray())
    }
}
