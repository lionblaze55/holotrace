/*
 * Builds a race track's centre line the way you'd describe it out loud: a straight, a left
 * hairpin, a right sweeper. Each piece is a straight or a circular arc with a climb or drop spread
 * along it, and [Course.close] finds the shortest turn-straight-turn back to the start line so the
 * loop always meets itself, facing the right way.
 *
 * Headings: 0 is +x; a left turn increases the heading, towards +z, which is a rider's left
 * (see Station.nx in core/sim/Track.kt).
 */
package io.github.lionblaze55.holotrace.core.data

import io.github.lionblaze55.holotrace.core.util.P3
import kotlin.math.PI
import kotlin.math.asin
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt

class Course(private var x: Double = 0.0, private var z: Double = 0.0, private var y: Double = 0.0, private var h: Double = 0.0) {
    private val x0 = x; private val z0 = z; private val y0 = y; private val h0 = h
    private val out = ArrayList<P3>().apply { add(P3(x, z, y)) }
    private var dist = 0.0
    private val marks = HashMap<String, Double>()

    /** Points are laid this far apart; the track's spline through them follows the arcs closely. */
    private val every = 6.0

    /** A straight [len] metres long, climbing [rise] metres (negative drops). */
    fun straight(len: Double, rise: Double = 0.0) = apply { piece(len, 0.0, rise) }

    /** A left turn of [deg] degrees on a [radius] metre arc. */
    fun left(deg: Double, radius: Double, rise: Double = 0.0) = apply { piece(Math.toRadians(deg) * radius, 1 / radius, rise) }

    /** A right turn of [deg] degrees on a [radius] metre arc. */
    fun right(deg: Double, radius: Double, rise: Double = 0.0) = apply { piece(Math.toRadians(deg) * radius, -1 / radius, rise) }

    /** Remembers how far round the lap this point is, for placing gaps, blocks and walls by name. */
    fun mark(name: String) = apply { marks[name] = dist }

    private fun piece(len: Double, curv: Double, rise: Double) {
        val n = max(1, (len / every).roundToInt()); val dl = len / n
        repeat(n) {
            if (curv == 0.0) { x += cos(h) * dl; z += sin(h) * dl }
            else {
                // along the arc: chord of the step's angle
                val dh = curv * dl; val c = 2 / curv * sin(dh / 2)
                x += cos(h + dh / 2) * c; z += sin(h + dh / 2) * c; h += dh
            }
            y += rise / n; dist += dl
            out += P3(x, z, y)
        }
    }

    /**
     * Closes the loop: the shortest of turn, straight, turn (each turn on a [radius] metre arc,
     * either way) from here back to the start, arriving facing the start's way. The road returns
     * to the start's height along it. That can be a very short way, so bring the road back to about
     * that height first: whatever is left over is climbed or dropped here, right at the start line.
     */
    fun close(radius: Double): Built {
        val best = dubins(radius) ?: error("can't close this course with radius $radius")
        val (a, s, b, signs) = best
        val total = (a + b) * radius + s
        val dy = y0 - y
        if (a > 1e-6) piece(a * radius, signs.first / radius, dy * a * radius / total)
        if (s > 1e-6) piece(s, 0.0, dy * s / total)
        if (b > 1e-6) piece(b * radius, signs.second / radius, dy * b * radius / total)
        // the last point is the start again: drop it, the loop joins itself
        out.removeAt(out.size - 1)
        return Built(out.toList(), dist, marks.toMap())
    }

    private data class Path(val a: Double, val s: Double, val b: Double, val signs: Pair<Double, Double>)

    /** Turn-straight-turn paths from here to the start (LSL, RSR, LSR, RSL); null if none. */
    private fun dubins(r: Double): Path? {
        var best: Path? = null; var bestLen = Double.MAX_VALUE
        for (s1 in doubleArrayOf(1.0, -1.0)) for (s2 in doubleArrayOf(1.0, -1.0)) {
            // turn centres: to the left (+1) or right (-1) of each heading
            val c1x = x - s1 * r * sin(h); val c1z = z + s1 * r * cos(h)
            val c2x = x0 - s2 * r * sin(h0); val c2z = z0 + s2 * r * cos(h0)
            val dx = c2x - c1x; val dz = c2z - c1z; val d = hypot(dx, dz)
            val phi = atan2(dz, dx)
            // the straight's heading hs and length: tangent points are C + s*r*(sin hs, -cos hs)
            val hs: Double; val straight: Double
            if (s1 == s2) { hs = phi; straight = d }
            else {
                val k = s2 - s1
                if (d < 2 * r) continue
                hs = phi - asin(k * r / d); straight = sqrt(d * d - 4 * r * r)
            }
            fun turn(from: Double, to: Double, sgn: Double): Double {
                var t = (to - from) * sgn
                t %= 2 * PI
                if (t < 0) t += 2 * PI
                return if (t > 2 * PI - 1e-6) 0.0 else t
            }
            val a = turn(h, hs, s1); val b = turn(hs, h0, s2)
            val len = (a + b) * r + straight
            if (len < bestLen) { bestLen = len; best = Path(a, straight, b, s1 to s2) }
        }
        return best
    }

    /** A finished course: the points the road passes through, its length, and where the marks fell. */
    class Built(val pts: List<P3>, val len: Double, private val marks: Map<String, Double>) {
        /** How far round the lap (0..1) mark [name] is, plus [plusM] metres. */
        fun at(name: String, plusM: Double = 0.0): Double = (((marks[name] ?: error("no mark $name")) + plusM) / len).let { ((it % 1) + 1) % 1 }
    }
}
