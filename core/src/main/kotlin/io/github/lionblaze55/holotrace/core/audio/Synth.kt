/*
 * All of Holotrace's sound is made here, as numbers: an original dark-synth soundtrack, the
 * electric motor, and every effect. Nothing is a recording. Ported from the web version's
 * audio.js (which used the browser's Web Audio API) to plain Kotlin, so the same code runs on a
 * phone (fed to an AudioTrack by the app) and on a computer (tests can render it to a file).
 *
 * Threads: the game calls the sound methods ([click], [shatter], [motor], [music], ...) from any
 * thread; they only queue commands. The audio thread calls [render], which runs the queued
 * commands and mixes the next block of samples.
 *
 * Signal flow (mono):
 *   effects  -> sfx bus  ------------------\
 *   bit-crushed effects -> crusher -> sfx  |
 *   motor    -> engine bus -> sfx          +--> compressor -> master -> out
 *   music    -> (pump, ducked by the kick) -> music bus
 *   echo and room sends from any voice ----/
 */
package io.github.lionblaze55.holotrace.core.audio

import java.util.concurrent.ConcurrentLinkedQueue
import kotlin.math.max
import kotlin.math.pow
import kotlin.math.round
import kotlin.random.Random

class Synth(val rate: Int) {
    private val r = rate.toFloat()
    private val commands = ConcurrentLinkedQueue<() -> Unit>()
    private val rnd = Random(77)

    // ------------------------------------------------------------------ voices

    /** Where a voice's output goes. */
    private enum class Bus { SFX, DIGI, MUSIC, PUMP, ENGINE }

    /**
     * One sounding note: oscillators and/or noise, an optional filter, a gain envelope, and
     * sends to the echo and room. It starts [start] samples into the stream and ends at [end].
     */
    private inner class Voice(val start: Long, dur: Float, val bus: Bus, val gain: Curve, val oscs: List<Osc>, val noise: Noise? = null,
                              val filter: Biquad? = null, val echo: Float = 0f, val room: Float = 0f,
                              val fmOsc: Osc? = null, val fmDepth: Curve? = null) {
        val end = start + ((dur + 0.06f) * r).toLong()
        init { gain.prepare(rate); for (o in oscs) o.freq.prepare(rate); filter?.freq?.prepare(rate); fmOsc?.freq?.prepare(rate); fmDepth?.prepare(rate) }
        fun next(): Float {
            var x = 0f
            val fm = if (fmOsc != null) fmOsc.next(r) * fmDepth!!.next() else 0f
            for (o in oscs) x += o.next(r, fm)
            if (noise != null) x += noise.next()
            if (filter != null) x = filter.next(x, r)
            return x * gain.next()
        }
    }

    private val voices = ArrayList<Voice>(64)
    private var now = 0L

    /** Starts a voice [whenS] seconds from now. */
    private fun at(whenS: Float) = now + (whenS * r).toLong()

    /** The web version's env(): silent, up to [peak] in [a] seconds, then down over [d] seconds. */
    private fun env(a: Float, peak: Float, d: Float) = Curve(0.0001f).set(0f, 0.0001f).exp(a, max(0.0002f, peak)).exp(a + d, 0.0001f)

    /** A pitch that starts at [f0] and, if [to] is given, glides exponentially there over [dur]. */
    private fun pitch(f0: Float, to: Float?, dur: Float) = Curve(f0).set(0f, f0).also { if (to != null) it.exp(dur, to) }

    /** One oscillator note (the web version's tone()). */
    private fun tone(w: Wave, f0: Float, dur: Float, to: Float? = null, peak: Float = 0.2f, whenS: Float = 0f, bus: Bus = Bus.SFX, echo: Float = 0f, room: Float = 0f, a: Float = 0.004f) {
        voices += Voice(at(whenS), dur, bus, env(a, peak, dur), listOf(Osc(w, pitch(f0, to, dur))), echo = echo, room = room)
    }

    /** Filtered noise (the web version's noise()). */
    private fun noise(dur: Float, peak: Float, f0: Float, f1: Float?, q: Float = 1f, type: FilterType = FilterType.BANDPASS, whenS: Float = 0f, room: Float = 0f, a: Float = 0.004f) {
        voices += Voice(at(whenS), dur, Bus.SFX, env(a, peak, dur), emptyList(), Noise(rnd.nextInt()), Biquad(type, q, pitch(f0, f1, dur)), room = room)
    }

    /** Two-operator FM, for metallic and glassy hits (the web version's fm()). */
    private fun fm(fc: Float, ratio: Float, index: Float, dur: Float, to: Float? = null, peak: Float = 0.2f, whenS: Float = 0f, echo: Float = 0f, room: Float = 0f) {
        val depth = Curve(fc * index).set(0f, fc * index).exp(dur, max(1f, fc * index * 0.05f))
        voices += Voice(at(whenS), dur, Bus.SFX, env(0.003f, peak, dur), listOf(Osc(Wave.SINE, pitch(fc, to, dur))), echo = echo, room = room,
            fmOsc = Osc(Wave.SINE, Curve(fc * ratio).set(0f, fc * ratio)), fmDepth = depth)
    }

    private fun queue(f: () -> Unit) { commands += f }

    // ------------------------------------------------------------------ sound effects

    fun click() = queue { tone(Wave.SQUARE, 1400f, 0.035f, peak = 0.07f, bus = Bus.DIGI); tone(Wave.SQUARE, 2100f, 0.03f, peak = 0.05f, whenS = 0.035f, bus = Bus.DIGI) }
    fun beep(hi: Boolean) = queue { tone(Wave.SQUARE, if (hi) 1320f else 660f, 0.13f, peak = 0.16f, bus = Bus.DIGI, echo = 0.3f); tone(Wave.SINE, if (hi) 2640f else 1320f, 0.1f, peak = 0.06f) }
    fun go() = queue {
        listOf(62, 69, 74, 81).forEachIndexed { i, m -> tone(Wave.SAW, midi(m), 0.5f, peak = 0.09f, whenS = i * 0.012f, echo = 0.3f, room = 0.4f) }
        tone(Wave.SINE, 110f, 0.4f, to = 38f, peak = 0.4f); noise(0.45f, 0.2f, 500f, 9000f, q = 0.8f, room = 0.4f)
    }
    fun snap() = queue { tone(Wave.SQUARE, 1800f, 0.05f, to = 600f, peak = 0.1f, bus = Bus.DIGI); noise(0.07f, 0.1f, 5000f, 1500f, q = 2f); tone(Wave.SINE, 220f, 0.08f, to = 110f, peak = 0.12f) }
    fun jump() = queue { tone(Wave.TRIANGLE, 260f, 0.16f, to = 1040f, peak = 0.16f); tone(Wave.SQUARE, 520f, 0.09f, to = 2080f, peak = 0.05f, bus = Bus.DIGI); noise(0.12f, 0.09f, 1200f, 6000f, q = 2f) }
    fun land() = queue { tone(Wave.SINE, 130f, 0.14f, to = 48f, peak = 0.34f); tone(Wave.SQUARE, 900f, 0.025f, peak = 0.06f, bus = Bus.DIGI); noise(0.07f, 0.1f, 1800f, 500f, q = 1f) }
    fun pickup() = queue {
        listOf(72, 76, 79, 84, 88).forEachIndexed { i, m -> tone(Wave.SQUARE, midi(m), 0.11f, peak = 0.1f, whenS = i * 0.045f, bus = Bus.DIGI, echo = 0.35f) }
        tone(Wave.SINE, midi(96), 0.3f, peak = 0.05f, whenS = 0.22f, room = 0.5f)
    }
    /** Using pickup [type]. */
    fun use(type: String) = queue {
        when (type) {
            "collapse" -> { tone(Wave.SAW, 700f, 0.6f, to = 40f, peak = 0.24f, bus = Bus.DIGI); noise(0.6f, 0.3f, 5000f, 150f, q = 0.7f, room = 0.4f); tone(Wave.SINE, 90f, 0.5f, to = 30f, peak = 0.4f) }
            "phase" -> { for (i in 0 until 6) tone(Wave.SINE, 400f + i * 260, 0.18f, peak = 0.07f, whenS = i * 0.04f, echo = 0.5f); noise(0.5f, 0.08f, 800f, 7000f, q = 3f) }
            "aegis" -> { fm(660f, 2.01f, 2.5f, 0.5f, peak = 0.14f, room = 0.5f); listOf(76, 83, 88).forEachIndexed { i, m -> tone(Wave.SINE, midi(m), 0.35f, peak = 0.08f, whenS = i * 0.05f, echo = 0.3f) } }
            "longwake" -> { tone(Wave.SAW, 220f, 0.45f, to = 880f, peak = 0.1f, bus = Bus.DIGI, echo = 0.3f); tone(Wave.SINE, 880f, 0.3f, peak = 0.07f, whenS = 0.2f, room = 0.4f) }
            else -> { noise(0.7f, 0.26f, 300f, 9000f, q = 1.2f, room = 0.3f); tone(Wave.SAW, 110f, 0.55f, to = 440f, peak = 0.13f, bus = Bus.DIGI); tone(Wave.SINE, 60f, 0.3f, peak = 0.3f) }
        }
    }
    /** A ram, [p] 0..1 hard. */
    fun ram(p: Float) = queue { tone(Wave.SINE, 150f, 0.16f, to = 45f, peak = 0.25f * p + 0.12f); tone(Wave.SQUARE, 200f, 0.09f, to = 70f, peak = 0.14f * p + 0.04f, bus = Bus.DIGI); noise(0.1f, 0.22f * p + 0.05f, 2400f, 400f, q = 1f) }
    /** Glancing off a wall or wake: a bright metallic zing and a crunch, both scaled by [p] 0..1. */
    fun glance(p: Float) = queue {
        noise(0.12f + p * 0.12f, 0.06f + p * 0.16f, 5200f, 1400f, q = 3f)
        tone(Wave.SQUARE, 2600f + p * 900f, 0.07f, to = 1200f, peak = 0.03f + p * 0.05f, bus = Bus.DIGI, echo = 0.25f)
        if (p > 0.4f) tone(Wave.SINE, 140f, 0.12f, to = 60f, peak = 0.2f * p)
    }
    fun scrape() = queue { noise(0.09f, 0.07f, 3000f, 2200f, q = 5f); tone(Wave.SQUARE, 3100f, 0.03f, peak = 0.02f, bus = Bus.DIGI) }
    fun shield() = queue { fm(1200f, 1.5f, 3f, 0.35f, to = 500f, peak = 0.16f, room = 0.4f) }
    fun armor() = queue {
        fm(320f, 2.76f, 5f, 0.4f, to = 150f, peak = 0.24f, room = 0.3f); tone(Wave.SQUARE, 1500f, 0.12f, to = 200f, peak = 0.1f, bus = Bus.DIGI)
        noise(0.15f, 0.22f, 3500f, 600f, q = 1f); tone(Wave.SINE, 100f, 0.2f, to = 40f, peak = 0.3f)
    }
    /**
     * A rider derezzing, [near] 0..1 for how close it was: no explosion, the signal just breaks up.
     * A stepped fall through the bit-crusher, a scatter of blips as the voxels drop, a soft thud.
     */
    fun shatter(near: Float) = queue {
        tone(Wave.SINE, 150f, 0.45f, to = 32f, peak = 0.36f * near); noise(0.22f, 0.2f * near, 6000f, 900f, q = 0.8f, room = 0.3f)
        for (i in 0 until 14) tone(Wave.SQUARE, 2400f * 0.84f.pow(i), 0.05f, peak = 0.085f * near, whenS = i * 0.034f, bus = Bus.DIGI, echo = 0.2f)
        for (i in 0 until 10) tone(Wave.SQUARE, 1200f + rnd.nextFloat() * 3400f, 0.03f, peak = 0.05f * near, whenS = 0.3f + i * 0.055f + rnd.nextFloat() * 0.03f, bus = Bus.DIGI, echo = 0.35f)
        tone(Wave.SAW, 700f, 0.5f, to = 45f, peak = 0.1f * near, bus = Bus.DIGI, room = 0.3f)
    }
    /** You shattered someone: bright, rising, a little sparkle. */
    fun kill() = queue {
        listOf(74, 78, 81, 86).forEachIndexed { i, m -> tone(Wave.SQUARE, midi(m), 0.14f, peak = 0.11f, whenS = i * 0.055f, bus = Bus.DIGI, echo = 0.4f); tone(Wave.SINE, midi(m + 12), 0.2f, peak = 0.05f, whenS = i * 0.055f, room = 0.4f) }
        tone(Wave.SINE, 82f, 0.25f, to = 41f, peak = 0.34f)
        listOf(0, 4, 7, 12, 16, 19).forEachIndexed { i, d -> tone(Wave.SINE, midi(86 + d), 0.12f, peak = 0.035f, whenS = 0.24f + i * 0.03f, echo = 0.5f) }
    }
    fun respawn() = queue {
        tone(Wave.SAW, 110f, 0.4f, to = 880f, peak = 0.1f, bus = Bus.DIGI); noise(0.4f, 0.14f, 400f, 8000f, q = 1.5f)
        fm(880f, 2f, 1.5f, 0.4f, peak = 0.12f, whenS = 0.36f, room = 0.6f, echo = 0.3f); tone(Wave.SINE, 55f, 0.2f, peak = 0.25f, whenS = 0.36f)
    }
    /**
     * The riders materialising at the end of the opening flyover (about [io.github.lionblaze55.holotrace.core.sim.MatchConfig.REZ_SECONDS] long):
     * a filtered hiss that opens up as the voxels gather, a rising scatter of blips, and a
     * soft locked-in chord when the cycles snap solid.
     */
    fun rezIn() = queue {
        noise(1.4f, 0.12f, 300f, 7000f, q = 1.2f, room = 0.4f)
        tone(Wave.SAW, 90f, 1.3f, to = 440f, peak = 0.06f, bus = Bus.DIGI, room = 0.3f)
        for (i in 0 until 18) tone(Wave.SQUARE, 600f + i * 160f + rnd.nextFloat() * 300f, 0.035f, peak = 0.045f, whenS = i * 0.07f, bus = Bus.DIGI, echo = 0.3f)
        for (m in listOf(62, 69, 74)) tone(Wave.SINE, midi(m), 0.9f, peak = 0.07f, whenS = 1.25f, room = 0.6f)
        tone(Wave.SINE, 55f, 0.3f, peak = 0.25f, whenS = 1.25f)
    }
    /** One hop of the map vote's tie spinner; [k] 0..1 rises as the spin slows, so it winds down in pitch. */
    fun hop(k: Float) = queue { tone(Wave.SQUARE, 1500f - 700f * k, 0.03f, peak = 0.06f, bus = Bus.DIGI, echo = 0.15f) }
    fun lap() = queue { listOf(79, 86).forEachIndexed { i, m -> tone(Wave.SQUARE, midi(m), 0.16f, peak = 0.11f, whenS = i * 0.08f, bus = Bus.DIGI, echo = 0.35f) } }
    fun pad() = queue { noise(0.45f, 0.2f, 500f, 8000f, q = 1.8f); tone(Wave.SAW, 180f, 0.35f, to = 720f, peak = 0.09f, bus = Bus.DIGI); tone(Wave.SINE, 70f, 0.2f, peak = 0.22f) }
    fun win() = queue {
        listOf(62, 66, 69, 74, 78, 81, 86).forEachIndexed { i, m -> tone(Wave.SQUARE, midi(m), 0.22f, peak = 0.1f, whenS = i * 0.075f, bus = Bus.DIGI, echo = 0.4f); tone(Wave.SAW, midi(m - 12), 0.3f, peak = 0.05f, whenS = i * 0.075f, room = 0.4f) }
        for (m in listOf(74, 78, 81)) tone(Wave.SAW, midi(m), 1.0f, peak = 0.06f, whenS = 0.56f, room = 0.6f)
        tone(Wave.SINE, 73f, 0.5f, peak = 0.3f, whenS = 0.56f)
    }
    fun lose() = queue {
        listOf(69, 65, 62, 57).forEachIndexed { i, m -> tone(Wave.SQUARE, midi(m), 0.3f, peak = 0.09f, whenS = i * 0.15f, bus = Bus.DIGI, echo = 0.3f, room = 0.3f) }
        tone(Wave.SINE, 110f, 0.9f, to = 36f, peak = 0.25f, whenS = 0.3f)
    }

    // ------------------------------------------------------------------ motor

    /**
     * The motor: these are electric machines, so it's a clean whine that climbs with speed over a
     * quiet hum, with a thin inverter overtone under boost. No pistons, no exhaust note.
     */
    private inner class Motor {
        val o1 = Osc(Wave.SINE, Curve(150f)); val o2 = Osc(Wave.TRIANGLE, Curve(300f)); val o3 = Osc(Wave.SINE, Curve(75f)); val o4 = Osc(Wave.SINE, Curve(450f))
        val noise = Noise(9)
        // targets set by the game, and the smoothed values (Web Audio's setTargetAtTime)
        var on = false; var speed = 0f; var boost = false
        var base = 150f; var g4 = 0f; var fc = 700f; var g = 0f; var nf = 500f; var ng = 0f
        val lp = LowpassState(); val bp = BandState()
        fun next(): Float {
            val s = speed.coerceIn(0f, 1.5f)
            fun toward(cur: Float, target: Float, tc: Float) = cur + (target - cur) * (1 - kotlin.math.exp(-1f / (tc * r)))
            base = toward(base, 150 + s * 470 + (if (boost) 60 else 0), 0.12f)
            g4 = toward(g4, if (boost) 0.22f else 0f, 0.15f)
            fc = toward(fc, 700 + s * 1500 + (if (boost) 900 else 0), 0.2f)
            g = toward(g, if (on) 0.02f + s * 0.022f else 0f, 0.2f)
            nf = toward(nf, 500 + s * 900, 0.2f)
            ng = toward(ng, if (on) (if (boost) 0.03f else 0.004f + s * 0.012f) else 0f, 0.2f)
            if (g < 1e-5f && ng < 1e-5f) return 0f
            val x = o1.at(base, r) + 0.16f * o2.at(base * 2.01f, r) + 0.7f * o3.at(base / 2, r) + g4 * o4.at(base * 3.02f, r)
            return lp.process(x, fc, r) * g + bp.process(noise.next(), nf, r) * ng
        }
    }
    /** A one-coefficient-set lowpass whose cutoff can change every sample (cheap, for the motor). */
    private class LowpassState { var y = 0f; fun process(x: Float, f: Float, rate: Float): Float { val a = 1 - kotlin.math.exp(-2 * Math.PI.toFloat() * f / rate); y += (x - y) * a; return y } }
    /** A rough band-pass: the difference of two one-pole lowpasses an octave apart. */
    private class BandState { var a = 0f; var b = 0f; fun process(x: Float, f: Float, rate: Float): Float { val k1 = 1 - kotlin.math.exp(-2 * Math.PI.toFloat() * f * 1.5f / rate); val k2 = 1 - kotlin.math.exp(-2 * Math.PI.toFloat() * f / 1.5f / rate); a += (x - a) * k1; b += (x - b) * k2; return (a - b) * 2 } }
    private val motor = Motor()

    /** Sets the motor: [on] while riding, [speed] as a fraction of top speed, [boosting]. */
    fun motor(on: Boolean, speed: Float, boosting: Boolean) = queue { motor.on = on; motor.speed = speed; motor.boost = boosting }

    // ------------------------------------------------------------------ music

    /** One of the three pieces: tempo, key, a four-chord loop (offset, major?), bass rhythm, lead line. */
    private class Song(val bpm: Int, val root: Int, val chords: List<Pair<Int, Boolean>>, val bass: String, val drums: Int, val arpStep: Int, val lead: List<Int?>, val half: Boolean = false)

    private val songs = mapOf(
        "menu" to Song(76, 38, listOf(0 to false, -4 to true, -7 to false, -5 to false), "x...............", 0, 2,
            listOf(4, null, null, null, null, null, null, null, 2, null, null, null, null, null, null, null, 3, null, null, null, null, null, null, null, 1, null, null, null, 0, null, null, null)),
        "arena" to Song(108, 38, listOf(0 to false, 0 to false, -4 to true, -5 to false), "x.x.x.x.x.x.x.xx", 1, 1,
            listOf(0, null, null, null, null, null, null, null, 2, null, null, null, 1, null, null, null, 4, null, null, null, null, null, null, null, 3, null, null, null, null, null, 2, null), half = true),
        "race" to Song(122, 36, listOf(0 to false, -4 to true, 3 to true, -2 to false), "x.xxx.x.x.xxx.x.", 2, 1,
            listOf(4, null, null, null, null, null, 5, null, 4, null, null, null, 2, null, null, null, 0, null, null, null, null, null, null, null, 2, null, null, null, 3, null, null, null)),
    )
    /** Which layers play in each eight-bar section: b bass, a arp, l lead, p pad, d drums, h hats only. */
    private val sections = listOf("bph", "bpad", "bpadl", "bad", "pa", "bpadl")
    private val minor = intArrayOf(0, 2, 3, 5, 7, 8, 10)

    private var song: Song? = null
    private var songKind: String? = null
    private var step = 0
    private var nextStep = 0L
    /** The kick ducks everything else in the music (sidechain): this is the music's gain, 0.35..1. */
    private var pump = Curve(1f)
    private var pumpStart = 0L

    /** Plays [kind] ("menu", "arena" or "race"), or stops the music with null. Does nothing if it's already playing. */
    fun music(kind: String?) = queue {
        if (kind == songKind) return@queue
        songKind = kind; song = kind?.let { songs[it] ?: songs["menu"] }; step = 0; nextStep = now + (0.12f * r).toLong()
        pump = Curve(1f); pumpStart = now
    }

    private fun sequence(until: Long) {
        val s = song ?: return
        val stepLen = 60f / s.bpm / 4
        while (nextStep < until) {
            val i = step; val s16 = i % 16; val bar = i / 16; val sec = sections[(bar / 8) % sections.size]
            val (off, major) = s.chords[bar % 4]; val root = s.root + off; val third = if (major) 4 else 3
            val t = (nextStep - now) / r
            fun has(c: Char) = c in sec
            if (has('b') && s.bass[s16] == 'x') bass(t, root + if (s16 == 14) 12 else 0, stepLen * if (s.drums == 2) 1.7f else 1.15f)
            if (has('p') && s16 == 0) padChord(t, listOf(root, root + 12, root + 12 + third, root + 19), stepLen * 16)
            if (has('a') && s16 % s.arpStep == 0) {
                val tones = intArrayOf(0, 7, 12, 12 + third, 19, 24); val k = i / s.arpStep; val n = tones[intArrayOf(0, 2, 3, 4, 2, 3, 5, 4)[k % 8]]
                arp(t, root + 12 + n, stepLen * 1.4f, 0.5f + 0.5f * kotlin.math.sin(i * 0.04f))
            }
            if (has('l')) s.lead[i % 32]?.let { d ->
                var len = 1; while (len < 8 && s.lead[(i + len) % 32] == null) len++
                lead(t, s.root + 24 + minor[d % 7] + 12 * (d / 7), stepLen * len * 0.95f)
            }
            if (s.drums > 0) {
                val full = has('d')
                if (full && (s16 % 4 == 0 || (s.drums == 2 && s16 == 14 && bar % 2 == 1))) kick(t)
                if (full && (if (s.half) s16 == 8 else (s16 == 4 || s16 == 12))) snare(t)
                if ((full || has('h')) && s16 % 2 == 0) hat(t, s16 % 4 == 2)
                if (full && s.drums == 2 && s16 % 2 == 1) hat(t, false)
                if (bar % 8 == 7 && s16 == 0) riser(t, stepLen * 16)
            }
            nextStep += (stepLen * r).toLong(); step++
        }
    }

    private fun bass(t: Float, m: Int, dur: Float) {
        val g = Curve(0.0001f).set(0f, 0.0001f).exp(0.008f, 0.3f).exp(dur, 0.0001f)
        voices += Voice(at(t), dur, Bus.PUMP, g, listOf(Osc(Wave.SAW, Curve(midi(m))), Osc(Wave.SQUARE, Curve(midi(m - 12)))), filter = Biquad(FilterType.LOWPASS, 7f, Curve(1400f).set(0f, 1400f).exp(dur, 180f)))
    }
    private fun arp(t: Float, m: Int, dur: Float, bright: Float) {
        val g = Curve(0.0001f).set(0f, 0.0001f).exp(0.004f, 0.085f).exp(dur, 0.0001f)
        voices += Voice(at(t), dur, Bus.MUSIC, g, listOf(Osc(Wave.SQUARE, Curve(midi(m)))), filter = Biquad(FilterType.BANDPASS, 2f, Curve(900 + bright * 2200)), echo = 0.45f)
    }
    private fun lead(t: Float, m: Int, dur: Float) {
        val g = Curve(0.0001f).set(0f, 0.0001f).exp(0.015f, 0.075f).set(dur * 0.6f, 0.075f).exp(dur, 0.0001f)
        voices += Voice(at(t), dur, Bus.MUSIC, g, listOf(Osc(Wave.SAW, Curve(midi(m)), -9f), Osc(Wave.SAW, Curve(midi(m)), 9f)),
            filter = Biquad(FilterType.LOWPASS, 3f, Curve(3600f).set(0f, 3600f).exp(dur, 1100f)), echo = 0.5f, room = 0.35f)
    }
    private fun padChord(t: Float, ms: List<Int>, dur: Float) {
        val g = Curve(0.0001f).set(0f, 0.0001f).exp(0.5f, 0.045f).set(dur - 0.3f, 0.045f).exp(dur, 0.0001f)
        val f = Curve(500f).set(0f, 500f).lin(dur * 0.6f, 1300f).lin(dur, 500f)
        voices += Voice(at(t), dur, Bus.PUMP, g, ms.map { Osc(Wave.SAW, Curve(midi(it)), (rnd.nextFloat() - 0.5f) * 14f) }, filter = Biquad(FilterType.LOWPASS, 0f, f), room = 0.5f)
    }
    private fun kick(t: Float) {
        voices += Voice(at(t), 0.2f, Bus.MUSIC, Curve(0.6f).set(0f, 0.6f).exp(0.2f, 0.0001f), listOf(Osc(Wave.SINE, Curve(160f).set(0f, 160f).exp(0.11f, 42f))))
        // sidechain: duck the rest of the music, recovering over 0.2 s
        pump = Curve(1f).set(t, 0.35f).lin(t + 0.2f, 1f); pump.prepare(rate); pumpStart = now
    }
    private fun snare(t: Float) {
        voices += Voice(at(t), 0.17f, Bus.MUSIC, Curve(0.26f).set(0f, 0.26f).exp(0.17f, 0.0001f), emptyList(), Noise(rnd.nextInt()), Biquad(FilterType.BANDPASS, 0.8f, Curve(1900f)), room = 0.3f)
        voices += Voice(at(t), 0.1f, Bus.MUSIC, Curve(0.16f).set(0f, 0.16f).exp(0.1f, 0.0001f), listOf(Osc(Wave.TRIANGLE, Curve(240f).set(0f, 240f).exp(0.08f, 140f))))
    }
    private fun hat(t: Float, open: Boolean) {
        val d = if (open) 0.16f else 0.035f; val p = if (open) 0.09f else 0.06f
        voices += Voice(at(t), d, Bus.MUSIC, Curve(p).set(0f, p).exp(d, 0.0001f), emptyList(), Noise(rnd.nextInt()), Biquad(FilterType.HIGHPASS, 0f, Curve(7800f)))
    }
    private fun riser(t: Float, dur: Float) {
        val g = Curve(0.0001f).set(0f, 0.0001f).exp(dur, 0.1f).exp(dur + 0.05f, 0.0001f)
        voices += Voice(at(t), dur + 0.05f, Bus.MUSIC, g, emptyList(), Noise(rnd.nextInt()), Biquad(FilterType.BANDPASS, 2.5f, Curve(300f).set(0f, 300f).exp(dur, 8000f)))
    }

    // ------------------------------------------------------------------ mixing

    @Volatile private var volMusic = 0.5f
    @Volatile private var volSfx = 0.8f
    @Volatile private var volEngine = 0.4f

    /** Sets the three volumes, 0..1. */
    fun setVolumes(music: Float, sfx: Float, engine: Float) { volMusic = music; volSfx = sfx; volEngine = engine }

    private val echoLine = DelayLine((0.5f * r).toInt())
    private val echoDelay = (0.23f * r).toInt()
    private val echoFilter = Biquad(FilterType.LOWPASS, 0f, Curve(3200f))
    private val room = Room(rate)
    private val comp = Compressor(rate)

    /** The bit-crusher: a stair-step curve gives effects their hard digital edge. */
    private fun crush(x: Float): Float = round(x.coerceIn(-1f, 1f) * 9f) / 9f

    /** Mixes [frames] samples into [out] (mono, -1..1). Call from the audio thread only. */
    fun render(out: FloatArray, frames: Int) {
        while (true) { val c = commands.poll() ?: break; c() }
        sequence(now + frames)
        val mv = volMusic * 0.55f; val sv = volSfx; val ev = volEngine
        for (i in 0 until frames) {
            var sfx = 0f; var digi = 0f; var mus = 0f; var pumped = 0f; var echoIn = 0f; var roomIn = 0f
            val t = now + i
            var k = 0
            while (k < voices.size) {
                val v = voices[k]
                if (t >= v.start) {
                    val x = v.next()
                    when (v.bus) { Bus.SFX -> sfx += x; Bus.DIGI -> digi += x; Bus.MUSIC -> mus += x; Bus.PUMP -> pumped += x; Bus.ENGINE -> sfx += x }
                    if (v.echo > 0) echoIn += x * v.echo
                    if (v.room > 0) roomIn += x * v.room
                }
                k++
            }
            val pg = if (t >= pumpStart) pump.next() else 1f
            mus += pumped * pg
            sfx += crush(digi) + motor.next() * ev
            val e = echoFilter.next(echoLine.read(echoDelay), r)
            echoLine.write(echoIn + e * 0.36f)
            var mix = sfx * sv + mus * mv + e * 0.5f + room.process(roomIn) * 0.32f
            mix = comp.process(mix) * 0.9f
            out[i] = mix.coerceIn(-1f, 1f)
        }
        now += frames
        voices.removeAll { it.end <= now }
    }

}
