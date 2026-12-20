/*
 * Building blocks for the synthesiser: envelopes, oscillators, filters, and the shared effects.
 * They follow the Web Audio API the web version was written for, so the sounds came across as
 * they were: exponential ramps, RBJ biquads (with Web Audio's Q in dB for low- and high-pass),
 * band-limited saw and square waves.
 */
package io.github.lionblaze55.holotrace.core.audio

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.log10
import kotlin.math.max
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.random.Random

/**
 * A value that changes over time, like a Web Audio AudioParam with a list of automation events.
 * Build it with [set], [exp] and [lin] in time order (times in seconds from the voice's start),
 * then read it one sample at a time with [next].
 */
class Curve(start: Float) {
    private class Seg(val at: Int, val to: Float, val kind: Int)   // kind: 0 set, 1 exponential, 2 linear
    private val segs = ArrayList<Seg>(4)
    private var rate = 48000f
    var value = start; private set
    private var i = 0          // the next segment
    private var n = 0          // samples since the voice started
    private var mul = 1f; private var add = 0f; private var left = 0

    /** Jumps to [v] at [t] seconds. */
    fun set(t: Float, v: Float) = apply { segs += Seg((t * 1e6).toInt(), v, 0) }
    /** Glides exponentially to [v], arriving at [t] seconds. [v] must not be 0. */
    fun exp(t: Float, v: Float) = apply { segs += Seg((t * 1e6).toInt(), v, 1) }
    /** Glides in a straight line to [v], arriving at [t] seconds. */
    fun lin(t: Float, v: Float) = apply { segs += Seg((t * 1e6).toInt(), v, 2) }

    /** Fixes times to samples at [sampleRate]. Called once by the voice. */
    fun prepare(sampleRate: Int) {
        rate = sampleRate.toFloat()
        for (k in segs.indices) { val s = segs[k]; segs[k] = Seg((s.at / 1e6f * rate).roundToInt(), s.to, s.kind) }
    }

    /** The value for this sample, then moves on one sample. */
    fun next(): Float {
        if (left > 0) { value = value * mul + add; left--; n++; return value }
        while (i < segs.size && segs[i].at <= n) { val s = segs[i]; value = s.to; i++ }
        if (i < segs.size) {
            val s = segs[i]; val len = s.at - n
            when (s.kind) {
                0 -> { left = len; mul = 1f; add = 0f }
                1 -> { val v0 = if (abs(value) < 1e-6f) 1e-6f else value; mul = (s.to / v0).toDouble().pow(1.0 / len).toFloat(); add = 0f; left = len }
                else -> { mul = 1f; add = (s.to - value) / len; left = len }
            }
            if (s.kind == 0) left = len
        }
        n++
        return value
    }
}

/** Waveforms. */
enum class Wave { SINE, SQUARE, SAW, TRIANGLE }

/** One oscillator with a pitch [freq] curve, detuned by [cents]. Saw and square are band-limited (PolyBLEP). */
class Osc(val wave: Wave, val freq: Curve, cents: Float = 0f) {
    private val detune = 2.0.pow(cents / 1200.0).toFloat()
    private var phase = 0f

    /** The next sample at [rate] Hz, following the pitch curve, with [fm] Hz added (FM synthesis). */
    fun next(rate: Float, fm: Float = 0f): Float = at(freq.next() * detune + fm, rate)

    /** The next sample at frequency [hz], ignoring the pitch curve (for sounds steered live, like the motor). */
    fun at(hz: Float, rate: Float): Float {
        val f = hz.coerceIn(-rate * 0.45f, rate * 0.45f)
        val dt = abs(f) / rate
        val p = phase
        val out = when (wave) {
            Wave.SINE -> sin(p * 2 * PI.toFloat())
            Wave.SAW -> 2 * p - 1 - blep(p, dt)
            Wave.SQUARE -> (if (p < 0.5f) 1f else -1f) + blep(p, dt) - blep((p + 0.5f) % 1f, dt)
            Wave.TRIANGLE -> if (p < 0.5f) 4 * p - 1 else 3 - 4 * p
        }
        phase += f / rate; phase -= kotlin.math.floor(phase)
        return out
    }

    /** PolyBLEP: smooths the jump in a saw or square wave to cut aliasing. */
    private fun blep(t: Float, dt: Float): Float = when {
        dt <= 0f -> 0f
        t < dt -> { val x = t / dt; x + x - x * x - 1 }
        t > 1 - dt -> { val x = (t - 1) / dt; x * x + x + x + 1 }
        else -> 0f
    }

}

/** Biquad filter kinds. */
enum class FilterType { LOWPASS, HIGHPASS, BANDPASS }

/**
 * An RBJ biquad filter, as Web Audio's BiquadFilterNode. For low- and high-pass, [q] is in dB
 * (Web Audio's convention); for band-pass it's the plain Q. Coefficients are worked out again
 * every 16 samples while the frequency moves.
 */
class Biquad(val type: FilterType, val q: Float, val freq: Curve) {
    private var b0 = 1f; private var b1 = 0f; private var b2 = 0f; private var a1 = 0f; private var a2 = 0f
    private var x1 = 0f; private var x2 = 0f; private var y1 = 0f; private var y2 = 0f
    private var k = 0
    private var lastF = -1f

    fun next(x: Float, rate: Float): Float {
        val f = freq.next()
        if (k++ % 16 == 0 && f != lastF) { coeffs(f, rate); lastF = f }
        val y = b0 * x + b1 * x1 + b2 * x2 - a1 * y1 - a2 * y2
        x2 = x1; x1 = x; y2 = y1; y1 = if (abs(y) < 1e-20f) 0f else y
        return y
    }

    private fun coeffs(f: Float, rate: Float) {
        val w = 2 * PI * (f.coerceIn(10f, rate * 0.49f) / rate)
        val cw = cos(w); val sw = sin(w)
        val qq = if (type == FilterType.BANDPASS) max(q, 0.0001f).toDouble() else 10.0.pow(q / 20.0)
        val alpha = sw / (2 * qq)
        val a0: Double
        when (type) {
            FilterType.LOWPASS -> { b0 = ((1 - cw) / 2).toFloat(); b1 = (1 - cw).toFloat(); b2 = b0; a0 = 1 + alpha; a1 = (-2 * cw).toFloat(); a2 = (1 - alpha).toFloat() }
            FilterType.HIGHPASS -> { b0 = ((1 + cw) / 2).toFloat(); b1 = (-(1 + cw)).toFloat(); b2 = b0; a0 = 1 + alpha; a1 = (-2 * cw).toFloat(); a2 = (1 - alpha).toFloat() }
            FilterType.BANDPASS -> { b0 = alpha.toFloat(); b1 = 0f; b2 = (-alpha).toFloat(); a0 = 1 + alpha; a1 = (-2 * cw).toFloat(); a2 = (1 - alpha).toFloat() }
        }
        val inv = (1 / a0).toFloat()
        b0 *= inv; b1 *= inv; b2 *= inv; a1 *= inv; a2 *= inv
    }
}

/** A plain delay line of up to [maxSamples]. */
class DelayLine(maxSamples: Int) {
    private val buf = FloatArray(maxSamples)
    private var w = 0
    fun read(delay: Int): Float = buf[(w - delay + buf.size) % buf.size]
    fun write(x: Float) { buf[w] = x; w = (w + 1) % buf.size }
}

/**
 * A small room: four damped comb filters and two all-passes (Freeverb's layout, mono). It
 * replaces the web version's one-second noise convolution, which is far too costly for a phone.
 */
class Room(rate: Int) {
    private val combLen = intArrayOf(1116, 1188, 1277, 1356).map { (it * rate / 44100f).toInt() }
    private val combs = combLen.map { DelayLine(it + 1) }
    private val damp = FloatArray(4)
    private val apLen = intArrayOf(556, 441).map { (it * rate / 44100f).toInt() }
    private val aps = apLen.map { DelayLine(it + 1) }
    private val fb = 0.8f

    fun process(x: Float): Float {
        var out = 0f
        for (i in 0 until 4) {
            val y = combs[i].read(combLen[i])
            damp[i] = y * 0.6f + damp[i] * 0.4f
            combs[i].write(x * 0.25f + damp[i] * fb)
            out += y
        }
        for (i in 0 until 2) { val b = aps[i].read(apLen[i]); val v = out + b * 0.5f; aps[i].write(v); out = b - v * 0.5f }
        return out
    }
}

/**
 * A feed-forward compressor like Web Audio's DynamicsCompressorNode with the web version's
 * settings: threshold -16 dB, soft knee 12 dB, ratio 5, attack 4 ms, release 160 ms.
 */
class Compressor(rate: Int) {
    private val att = exp(-1.0 / (0.004 * rate)).toFloat()
    private val rel = exp(-1.0 / (0.16 * rate)).toFloat()
    private var env = 0f
    fun process(x: Float): Float {
        val a = abs(x)
        env = if (a > env) att * env + (1 - att) * a else rel * env + (1 - rel) * a
        val db = 20 * log10(max(env, 1e-6f))
        val over = db + 16f
        val red = when {
            over <= -6f -> 0f
            over >= 6f -> over * (1 - 1f / 5)
            else -> { val t = over + 6f; (1 - 1f / 5) * t * t / 24f }
        }
        return x * 10f.pow(-red / 20f)
    }
}

/** White noise. */
class Noise(seed: Int) { private val r = Random(seed); fun next(): Float = r.nextFloat() * 2 - 1 }

/** MIDI note number to Hz. */
fun midi(m: Int): Float = (440.0 * 2.0.pow((m - 69) / 12.0)).toFloat()

