/*
 * All of Holotrace's sound is made here, as numbers: the soundtrack, the electric motor, and
 * every effect. Nothing is a recording. It's plain Kotlin, so the same code runs on a phone (fed
 * to an AudioTrack by the app) and on a computer (tests render it to a file).
 *
 * The parts:
 *   Synth.kt  (this file) the voices, the motor and the mixer
 *   Sfx.kt    every sound effect, built from this file's tone / noise / fm
 *   Music.kt  the sequencer and its instruments
 *   Songs.kt  the five pieces of music, as data
 *   Dsp.kt    oscillators, envelopes, filters, echo, reverb, compressor
 *
 * Threads: the game calls [sfx], [music] and [motor] from any thread; they only queue commands.
 * The audio thread calls [render], which runs the queued commands and mixes the next block.
 *
 * Signal flow (stereo):
 *   effects ---------------------------------> sfx ----\
 *   "digital" effects -> gentle bit-crusher --> sfx    |
 *   motor ------------------------------------> sfx    |
 *   drums ------------------------------------> music  +--> compressor -> soft clip -> out
 *   bass, chords, arps -> drive -> sweep filter        |
 *                      -> ducked by the kick --> music |
 *   leads -> ducked a little by the kick -----> music  |
 *   bed (deep undertow) -> barely ducked -----> music  |
 *   echo (ping-pong, in time with the music) and room -/
 */
package io.github.lionblaze55.holotrace.core.audio

import java.util.concurrent.ConcurrentLinkedQueue
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.max
import kotlin.math.min
import kotlin.math.round
import kotlin.math.sin
import kotlin.random.Random

class Synth(val rate: Int) {
    internal val r = rate.toFloat()
    private val commands = ConcurrentLinkedQueue<() -> Unit>()
    internal val rnd = Random(77)

    /** Every sound effect. Its methods can be called from any thread. */
    val sfx = Sfx(this)
    private val player = Music(this)

    /** Runs [f] on the audio thread before the next block is mixed. */
    internal fun queue(f: () -> Unit) { commands += f }

    // ------------------------------------------------------------------ voices

    /** Where a voice's output goes (see the signal flow above). */
    internal enum class Bus(val music: Boolean) { SFX(false), DIGI(false), DRUMS(true), PUMP(true), LEAD(true), BED(true) }

    /**
     * One sounding note: oscillators and/or noise, an optional filter, a gain envelope, a place
     * between the speakers ([pan], -1 left to 1 right), and sends to the echo and room. It starts
     * [start] samples into the stream and ends at [end].
     */
    internal inner class Voice(val start: Long, dur: Float, val bus: Bus, val gain: Curve, val oscs: List<Osc>, val noise: Noise? = null,
                               val filter: Biquad? = null, val echo: Float = 0f, val room: Float = 0f,
                               val fmOsc: Osc? = null, val fmDepth: Curve? = null, pan: Float = 0f) {
        val end = start + ((dur + 0.06f) * r).toLong()
        // equal-power panning
        private val gl = cos((pan.coerceIn(-1f, 1f) + 1) * 0.7853982f) * 1.4142f
        private val gr = sin((pan.coerceIn(-1f, 1f) + 1) * 0.7853982f) * 1.4142f
        init {
            gain.prepare(rate)
            for (o in oscs) o.freq.prepare(rate)
            filter?.freq?.prepare(rate)
            fmOsc?.freq?.prepare(rate)
            fmDepth?.prepare(rate)
        }

        /** Adds samples [from] until [to] of this block to the bus buffers; [send] scales the echo and room sends. */
        fun render(from: Int, to: Int, l: FloatArray, rr: FloatArray, echoBuf: FloatArray, roomBuf: FloatArray, send: Float) {
            val e = echo * send; val rm = room * send
            for (i in from until to) {
                var x = 0f
                val fm = if (fmOsc != null) fmOsc.next(r) * fmDepth!!.next() else 0f
                for (k in oscs.indices) { val o = oscs[k]; x += o.next(r, fm) * o.level }
                if (noise != null) x += noise.next()
                if (filter != null) x = filter.next(x, r)
                x *= gain.next()
                l[i] += x * gl; rr[i] += x * gr
                if (e > 0) echoBuf[i] += x * e
                if (rm > 0) roomBuf[i] += x * rm
            }
        }
    }

    private val voices = ArrayList<Voice>(96)
    /** Samples mixed so far: the audio clock. */
    internal var now = 0L; private set

    /** The sample [whenS] seconds from now. */
    internal fun at(whenS: Float) = now + (whenS * r).toLong()

    /** Adds a voice (the instruments in Music.kt build their own). */
    internal fun add(v: Voice) { voices += v }

    /** An envelope: silent, up to [peak] in [a] seconds, then fading out over [d] seconds. */
    internal fun env(a: Float, peak: Float, d: Float) = Curve(0.0001f).set(0f, 0.0001f).exp(a, max(0.0002f, peak)).exp(a + d, 0.0001f)

    /** An envelope that rises to [peak] in [a] seconds, holds for [hold], then fades over [rel]. */
    internal fun held(a: Float, peak: Float, hold: Float, rel: Float) = Curve(0.0001f).set(0f, 0.0001f).exp(a, peak).set(a + hold, peak).exp(a + hold + rel, 0.0001f)

    /** A value that starts at [f0] and, if [to] is given, glides exponentially there over [dur]. */
    internal fun glide(f0: Float, to: Float?, dur: Float) = Curve(f0).set(0f, f0).also { if (to != null) it.exp(dur, to) }

    /**
     * One oscillator note. [to] glides the pitch; [cut] (and [cutTo]) put a low-pass filter on it,
     * which takes the edge off saws and squares.
     */
    internal fun tone(w: Wave, f0: Float, dur: Float, to: Float? = null, peak: Float = 0.2f, whenS: Float = 0f, bus: Bus = Bus.SFX, echo: Float = 0f, room: Float = 0f,
                      a: Float = 0.004f, pan: Float = 0f, cut: Float? = null, cutTo: Float? = null) {
        voices += Voice(at(whenS), dur, bus, env(a, peak, dur), listOf(Osc(w, glide(f0, to, dur))),
            filter = cut?.let { Biquad(FilterType.LOWPASS, 2f, glide(it, cutTo, dur)) }, echo = echo, room = room, pan = pan)
    }

    /** Filtered noise: the filter sweeps from [f0] to [f1] if that is given. */
    internal fun noise(dur: Float, peak: Float, f0: Float, f1: Float?, q: Float = 1f, type: FilterType = FilterType.BANDPASS, whenS: Float = 0f, echo: Float = 0f, room: Float = 0f,
                       a: Float = 0.004f, pan: Float = 0f) {
        voices += Voice(at(whenS), dur, Bus.SFX, env(a, peak, dur), emptyList(), Noise(rnd.nextInt()), Biquad(type, q, glide(f0, f1, dur)), echo = echo, room = room, pan = pan)
    }

    /**
     * Two-operator FM: a sine at [fc] bent by another at [fc] x [ratio]. The bend ([index]) fades
     * with the note, so it starts bright and ends pure: bells with a whole-number ratio, metal
     * with an uneven one.
     */
    internal fun fm(
        fc: Float, ratio: Float, index: Float, dur: Float, to: Float? = null, peak: Float = 0.2f, whenS: Float = 0f, bus: Bus = Bus.SFX,
        echo: Float = 0f, room: Float = 0f, pan: Float = 0f,
    ) {
        val depth = Curve(fc * index).set(0f, fc * index).exp(dur, max(1f, fc * index * 0.05f))
        voices += Voice(at(whenS), dur, bus, env(0.003f, peak, dur), listOf(Osc(Wave.SINE, glide(fc, to, dur))), echo = echo, room = room,
            fmOsc = Osc(Wave.SINE, Curve(fc * ratio).set(0f, fc * ratio)), fmDepth = depth, pan = pan)
    }

    /** The key the music is in (the MIDI note of its home note), so effects can be tuned to it. */
    internal val key: Int get() = player.key

    /**
     * A note that fits whatever music is playing: step [deg] of the five-note minor scale in the
     * music's key (0 is the home note, 5 the one an octave up), [oct] octaves above the middle of
     * the keyboard. Effects built from these never clash with the soundtrack.
     */
    internal fun note(deg: Int, oct: Int = 0): Float = midi(60 + key % 12 + FIVE[Math.floorMod(deg, 5)] + 12 * (Math.floorDiv(deg, 5) + oct))

    // ------------------------------------------------------------------ motor

    /**
     * The motor: these are electric machines, so it's a low electric buzz, not an engine. Three parts:
     *
     * The buzz is what you mostly hear: two saw waves a hair out of tune (so the buzz shimmers), through a
     * filter that keeps it dark. It sits a fifth above the hum's lowest note, around 70 to 130 Hz, and its
     * overtones reach up into the range every speaker plays.
     *
     * The hum is the weight under it: pure sine tones (a very low note, its octave and a touch of the fifth
     * above) with a twin of their own. Its bottom end swells and falls in a slow wave, and the buzz breathes
     * with the same wave.
     *
     * The air is a faint band of noise that only comes forward under boost.
     *
     * The note, the wave, the buzz's brightness and the air all climb with speed, lift under boost and sink
     * as you brake. The pitch moves smoothly and not far, which is what keeps it from sounding like an engine
     * revving.
     */
    private inner class Motor {
        val o1 = Osc(Wave.SINE, Curve(46f)); val o1b = Osc(Wave.SINE, Curve(46f))
        val o2 = Osc(Wave.SINE, Curve(92f)); val o3 = Osc(Wave.SINE, Curve(138f))
        val z1 = Osc(Wave.SAW, Curve(69f)); val z2 = Osc(Wave.SAW, Curve(69f))
        val dark = Svf(); val airBand = Svf()
        val noise = Noise(9)
        // targets set by the game, and the values that glide toward them
        var on = false; var speed = 0f; var boost = false
        var tick = 0
        var base = 46f
        var rate = 1.5f
        var ph = 0f
        var g = 0f
        var bg = 0f
        var cut = BUZZ_DARK
        var ag = 0f
        // how far each value glides toward its target per sample, for glide times of 0.15–0.25 s
        val k15 = 1 - exp(-1f / (0.15f * r)); val k16 = 1 - exp(-1f / (0.16f * r))
        val k20 = 1 - exp(-1f / (0.2f * r)); val k25 = 1 - exp(-1f / (0.25f * r))
        fun toward(cur: Float, target: Float, k: Float) = cur + (target - cur) * k
        fun next(): Float {
            val s = speed.coerceIn(0f, 1.5f)
            base = toward(base, 46 + s * 42 + (if (boost) 14 else 0), k16)
            // waves a second: slow when crawling, quicker at speed, quicker still boosting
            rate = toward(rate, 1.5f + s * 2.5f + (if (boost) 2 else 0), k25)
            g = toward(g, if (on) 0.05f + s * 0.02f else 0f, k15)
            bg = toward(bg, if (on) BUZZ * (0.5f + 0.5f * s + (if (boost) 0.25f else 0f)) else 0f, k15)
            ag = toward(ag, if (on) (if (boost) 0.05f else 0.004f + s * 0.008f) else 0f, k20)
            // the filters move in steps every 16 samples, so they aren't worked out again every sample
            if (tick++ and 15 == 0) {
                cut = toward(cut, BUZZ_DARK + s * BUZZ_OPENS + (if (boost) 350 else 0), k20 * 16)
                dark.set(cut, 0.8f, r); airBand.set(cut * 1.6f, 1.2f, r)
            }
            if (g < 1e-5f && bg < 1e-5f) return 0f
            ph += rate / r; if (ph >= 1f) ph -= 1f
            val wave = 0.75f + 0.25f * kotlin.math.cos(6.2831855f * ph)
            // the bottom end swells and falls in a slow wave; the tones above it stay steady
            val deep = (0.6f * o1.at(base, r) + 0.4f * o1b.at(base * 1.004f, r)) * (0.45f + 0.75f * wave)
            val hum = deep + 0.45f * o2.at(base * 2, r) + 0.16f * o3.at(base * 3, r)
            val buzz = dark.low(0.6f * z1.at(base * BUZZ_NOTE, r) + 0.4f * z2.at(base * BUZZ_NOTE * 1.006f, r))
            return hum * g + buzz * bg * (0.8f + 0.2f * wave) + airBand.band(noise.next()) * ag
        }
    }
    /** A one-pole low-pass whose cutoff can change every sample (cheap, for the echo and the crusher). */
    private class OnePole {
        var y = 0f; private var lastF = -1f; private var k = 0f
        fun process(x: Float, f: Float, rate: Float): Float {
            if (f != lastF) { lastF = f; k = 1 - exp(-6.2831855f * f / rate) }   // only when the cutoff moves
            y += (x - y) * k; return y
        }
    }
    private val motor = Motor()

    /** Sets the motor: [on] while riding, [speed] as a fraction of top speed, [boosting]. */
    fun motor(on: Boolean, speed: Float, boosting: Boolean) = queue { motor.on = on; motor.speed = speed; motor.boost = boosting }

    // ------------------------------------------------------------------ music

    /** Plays the piece called [kind] (see Songs.kt), or stops the music with null. Does nothing if it's already playing. */
    fun music(kind: String?) = queue { player.play(kind) }

    /** Jumps the music to its first drop if it's still building up to it. Call it as a match starts. */
    fun drop() = queue { player.drop() }

    /** The kick ducks the rest of the music at these sample times (sidechain), set by the sequencer. */
    private val pumpTimes = ArrayDeque<Long>()
    internal fun pumpAt(whenS: Float) { pumpTimes += at(whenS) }
    private var pump = 1f; private var pumpHold = 0
    private val pumpAttack = 1 - exp(-1f / (0.004f * r)); private val pumpRelease = 1 - exp(-1f / (0.11f * r))

    /**
     * The sweep filters over the bass, chords and arps: everything below [lpGoal] Hz and above
     * [hpGoal] Hz gets through. The sequencer moves these through a section for build-ups.
     */
    @Volatile internal var lpGoal = OPEN; @Volatile internal var hpGoal = SHUT
    private var lpNow = OPEN; private var hpNow = SHUT
    private val lpL = Svf(); private val lpR = Svf()
    private val hpL = Svf(); private val hpR = Svf()

    /** The echo's delay in samples: the sequencer sets it to three sixteenth-notes of the music. */
    internal var echoDelay = (0.23f * r).toInt()
        set(v) { field = v.coerceIn(64, echoL.size - 1) }

    // ------------------------------------------------------------------ mixing

    @Volatile private var volMusic = 0.5f
    @Volatile private var volSfx = 0.8f
    @Volatile private var volEngine = 0.4f
    @Volatile private var volMaster = 1f

    /**
     * Sets the volumes, 0..1. [music], [sfx] and [engine] set the balance going into the mix; [master] turns
     * the finished mix up or down, after the compressor, so the balance sounds the same at any level.
     */
    fun setVolumes(music: Float, sfx: Float, engine: Float, master: Float = 1f) {
        volMusic = music
        volSfx = sfx
        volEngine = engine
        volMaster = master
    }

    private val echoL = DelayLine((0.6f * r).toInt()); private val echoR = DelayLine((0.6f * r).toInt())
    private val echoDamp = OnePole()
    private val roomL = Room(rate); private val roomR = Room(rate, 23)
    private val comp = Compressor(rate)
    private val crushL = OnePole(); private val crushR = OnePole()

    // one pair of buffers per bus, plus the echo and room sends
    private var bufL = Array(Bus.entries.size) { FloatArray(0) }; private var bufR = Array(Bus.entries.size) { FloatArray(0) }
    private var echoIn = FloatArray(0); private var roomIn = FloatArray(0)

    /** The gentle bit-crusher on the "digital" effects: a staircase, then a filter to round it off. */
    private fun crush(x: Float): Float = round(x.coerceIn(-1f, 1f) * 20f) / 20f

    /** Squashes peaks smoothly instead of chopping them flat. */
    private fun soft(x: Float): Float { val a = abs(x); return if (a < 0.6f) x else (if (x > 0) 1 else -1) * (0.6f + (a - 0.6f) / (1 + (a - 0.6f) * 2.5f)) }

    /**
     * Mixes the next [frames] samples into [out], stereo: left and right alternate, so [out] must
     * hold twice [frames] values (-1..1). Call from the audio thread only.
     */
    fun render(out: FloatArray, frames: Int) {
        while (true) { val c = commands.poll() ?: break; c() }
        player.sequence(now + frames)
        if (echoIn.size < frames) {
            bufL = Array(Bus.entries.size) { FloatArray(frames) }
            bufR = Array(Bus.entries.size) { FloatArray(frames) }
            echoIn = FloatArray(frames); roomIn = FloatArray(frames)
        }
        for (b in bufL) b.fill(0f, 0, frames); for (b in bufR) b.fill(0f, 0, frames)
        echoIn.fill(0f, 0, frames); roomIn.fill(0f, 0, frames)
        val mv = volMusic * 0.6f
        val sv = volSfx
        val ev = volEngine
        val master = volMaster

        // every voice adds its part of this block to its bus
        for (k in voices.indices) {
            val v = voices[k]
            val from = max(0L, v.start - now).toInt()
            if (from < frames) v.render(from, min(frames.toLong(), v.end - now).toInt(), bufL[v.bus.ordinal], bufR[v.bus.ordinal], echoIn, roomIn, if (v.bus.music) mv else sv * SFX_SPACE)
        }

        val sfxL = bufL[Bus.SFX.ordinal]; val sfxR = bufR[Bus.SFX.ordinal]
        val digL = bufL[Bus.DIGI.ordinal]; val digR = bufR[Bus.DIGI.ordinal]
        val drmL = bufL[Bus.DRUMS.ordinal]; val drmR = bufR[Bus.DRUMS.ordinal]
        val pmpL = bufL[Bus.PUMP.ordinal]; val pmpR = bufR[Bus.PUMP.ordinal]
        val ledL = bufL[Bus.LEAD.ordinal]; val ledR = bufR[Bus.LEAD.ordinal]
        val bedL = bufL[Bus.BED.ordinal]; val bedR = bufR[Bus.BED.ordinal]
        val glideK = 1 - exp(-1f / (0.03f * r))
        for (i in 0 until frames) {
            val t = now + i
            // the kick's duck
            if (pumpTimes.isNotEmpty() && t >= pumpTimes.first()) { pumpTimes.removeFirst(); pumpHold = (0.03f * r).toInt() }
            val goal = if (pumpHold > 0) { pumpHold--; player.duck } else 1f
            pump += (goal - pump) * (if (goal < pump) pumpAttack else pumpRelease)

            // bass, chords and arps: a little drive, the sweep filters, then the duck
            var pl = pmpL[i] * 1.5f; var pr = pmpR[i] * 1.5f
            pl = pl / (1 + abs(pl)) * 0.9f; pr = pr / (1 + abs(pr)) * 0.9f
            lpNow += (lpGoal - lpNow) * glideK; hpNow += (hpGoal - hpNow) * glideK
            if (lpNow < OPEN * 0.9f || hpNow > SHUT * 1.5f) {
                if (i and 15 == 0) {
                    lpL.set(lpNow, 1.3f, r)
                    lpR.like(lpL)
                    hpL.set(hpNow, 0.9f, r)
                    hpR.like(hpL)
                }
                pl = hpL.high(lpL.low(pl)); pr = hpR.high(lpR.low(pr))
            }
            // the bed skips the sweep filters and all but a touch of the duck, so the bottom of the music holds steady
            val musL = drmL[i] + pl * pump + ledL[i] * (0.6f + 0.4f * pump) + bedL[i] * (0.85f + 0.15f * pump)
            val musR = drmR[i] + pr * pump + ledR[i] * (0.6f + 0.4f * pump) + bedR[i] * (0.85f + 0.15f * pump)

            val m = motor.next() * ev
            val fxL = sfxL[i] + crushL.process(crush(digL[i]), 6500f, r) + m
            val fxR = sfxR[i] + crushR.process(crush(digR[i]), 6500f, r) + m

            // ping-pong echo: the first repeat on the left, the next on the right, and so on
            val eL = echoL.read(echoDelay); val eR = echoR.read(echoDelay)
            echoL.write(echoIn[i] + echoDamp.process(eR, 3200f, r) * 0.4f); echoR.write(eL)
            val rin = roomIn[i]

            var l = fxL * sv + musL * mv + eL * 0.5f + roomL.process(rin) * 0.3f
            var rr = fxR * sv + musR * mv + eR * 0.5f + roomR.process(rin) * 0.3f
            val g = comp.gain(max(abs(l), abs(rr))) * 0.95f
            l = soft(l * g) * master; rr = soft(rr * g) * master
            out[2 * i] = l.coerceIn(-1f, 1f); out[2 * i + 1] = rr.coerceIn(-1f, 1f)
        }
        now += frames
        voices.removeAll { it.end <= now }
    }

    internal companion object {
        /** The sweep filters wide open: a low-pass up here and a high-pass down there change nothing. */
        const val OPEN = 16000f
        const val SHUT = 20f
        /** The motor's buzz: how loud it is, and where its filter sits at a standstill (Hz) and how far it opens by top speed. */
        const val BUZZ = 0.16f
        /** The buzz's note next to the hum's lowest: a fifth above it, so about 70 Hz crawling and 130 Hz flat out. */
        const val BUZZ_NOTE = 1.5f
        const val BUZZ_DARK = 520f
        const val BUZZ_OPENS = 480f
        /**
         * How much of the echo and room each effect asks for it actually gets. Effects are written with
         * generous sends; this one number turns the space around all of them up or down (1 is as written).
         */
        const val SFX_SPACE = 0.35f
        /** The five-note minor scale, in semitones: the notes effects are tuned from. */
        val FIVE = intArrayOf(0, 3, 5, 7, 10)
    }
}
