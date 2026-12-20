/*
 * Small maths helpers shared by the simulation, the models and the renderer.
 *
 * The game world is a flat plane: x runs east, z runs south, y is up. Headings are angles in
 * radians measured from +x towards +z, so a heading of 0 points along +x and pi/2 along +z.
 */
package io.github.lionblaze55.holotrace.core.util

import kotlin.math.PI
import kotlin.math.abs

/** A full turn in radians. */
const val TAU = PI * 2

/** [v] limited to the range [lo]..[hi]. */
fun clamp(v: Double, lo: Double, hi: Double): Double = if (v < lo) lo else if (v > hi) hi else v

/** [v] limited to the range [lo]..[hi]. */
fun clamp(v: Float, lo: Float, hi: Float): Float = if (v < lo) lo else if (v > hi) hi else v

/** [v] limited to the range [lo]..[hi]. */
fun clamp(v: Int, lo: Int, hi: Int): Int = if (v < lo) lo else if (v > hi) hi else v

/** Angle [a] brought into the range -pi..pi, so the difference of two headings is the short way round. */
fun wrapAng(a: Double): Double {
    var r = a
    while (r > PI) r -= TAU
    while (r < -PI) r += TAU
    return r
}

/** Linear blend from [a] to [b] by [t] (0 gives a, 1 gives b). */
fun lerp(a: Double, b: Double, t: Double): Double = a + (b - a) * t

/** Linear blend from [a] to [b] by [t] (0 gives a, 1 gives b). */
fun lerp(a: Float, b: Float, t: Float): Float = a + (b - a) * t

/** The smooth 0..1 ramp used for easing: flat at both ends, steepest in the middle. */
fun smooth01(t: Double): Double { val c = clamp(t, 0.0, 1.0); return c * c * (3 - 2 * c) }

/** Sign of [v] as -1, 0 or 1. */
fun sgn(v: Double): Double = if (v > 0) 1.0 else if (v < 0) -1.0 else 0.0

/** True if [a] and [b] differ by less than [eps]. */
fun near(a: Double, b: Double, eps: Double = 1e-9): Boolean = abs(a - b) < eps

/** A point on the ground plane. */
data class P2(val x: Double, val z: Double)

/** A point in the world: [x] east, [z] south and [y] up. */
data class P3(val x: Double, val z: Double, val y: Double)

/**
 * A small fast random number generator (mulberry32). The simulation uses it with a seed so a host
 * and the riders who join it can agree on things like pickup positions.
 */
class Rng(seed: Long) {
    private var s = seed.toInt()

    /** The next number in 0 until 1. */
    fun next(): Double {
        s += 0x6D2B79F5
        var t = s
        t = (t xor (t ushr 15)) * (t or 1)
        t = (t + (t xor (t ushr 7)) * (t or 61)) xor t
        return ((t xor (t ushr 14)).toLong() and 0xffffffffL).toDouble() / 4294967296.0
    }

    /** A whole number in 0 until [n]. */
    fun int(n: Int): Int = (next() * n).toInt().coerceIn(0, n - 1)
}
