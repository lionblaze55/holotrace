/*
 * Collision geometry: line segment crossings, point-in-polygon, and the spatial grid that keeps
 * wake collision checks fast however long the wakes get.
 */
package io.github.lionblaze55.holotrace.core.sim

import io.github.lionblaze55.holotrace.core.util.P2
import kotlin.math.abs
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min

/**
 * Where segment A→B crosses segment C→D, as a fraction 0..1 along A→B, or -1 if they don't cross.
 * Used for "did this cycle's movement this tick pass through a wall of light?".
 */
fun segHit(ax: Double, az: Double, bx: Double, bz: Double, cx: Double, cz: Double, dx: Double, dz: Double): Double {
    val rx = bx - ax; val rz = bz - az
    val sx = dx - cx; val sz = dz - cz
    val den = rx * sz - rz * sx
    if (abs(den) < 1e-9) return -1.0
    val qx = cx - ax; val qz = cz - az
    val t = (qx * sz - qz * sx) / den
    val u = (qx * rz - qz * rx) / den
    return if (t in 0.0..1.0 && u in 0.0..1.0) t else -1.0
}

/** True if (x, z) is inside [poly] scaled by [s] about the origin (the shrinking arena edge uses [s] < 1). */
fun pointInPoly(x: Double, z: Double, poly: List<P2>, s: Double = 1.0): Boolean {
    var inside = false
    var j = poly.size - 1
    for (i in poly.indices) {
        val xi = poly[i].x * s; val zi = poly[i].z * s
        val xj = poly[j].x * s; val zj = poly[j].z * s
        if ((zi > z) != (zj > z) && x < (xj - xi) * (z - zi) / (zj - zi) + xi) inside = !inside
        j = i
    }
    return inside
}

/**
 * One straight piece of a wake, [SEG_LEN] metres or so, from A to B. Wakes are lists of these.
 * @property owner the id of the cycle that left it.
 * @property n its number in that cycle's wake (they count up from 0 each round).
 * @property dead true once it has expired or been shattered; the grid skips dead segments.
 */
class Seg(
    val ax: Double, val az: Double, val ay: Double,
    val bx: Double, val bz: Double, val by: Double,
    val owner: String, val n: Int, val len: Double,
) {
    var dead = false
    /** The last grid query that looked at this segment, so one query never reports it twice. */
    @PublishedApi internal var stamp = 0
}

/**
 * A uniform grid of [cell]-metre squares, each listing the wake segments that pass through it.
 * A collision check only looks at the few squares a cycle's movement touches.
 */
class SegGrid(private val cell: Double = 10.0) {
    private val map = HashMap<Long, ArrayList<Seg>>()
    private var stamp = 1

    private fun key(ix: Int, iz: Int): Long = (ix + 4096).toLong() * 8192 + (iz + 4096)

    /** Adds [s] to every square its bounding box touches. */
    fun add(s: Seg) {
        val x0 = floor(min(s.ax, s.bx) / cell).toInt(); val x1 = floor(max(s.ax, s.bx) / cell).toInt()
        val z0 = floor(min(s.az, s.bz) / cell).toInt(); val z1 = floor(max(s.az, s.bz) / cell).toInt()
        for (ix in x0..x1) for (iz in z0..z1) map.getOrPut(key(ix, iz)) { ArrayList(8) }.add(s)
    }

    /**
     * Calls [fn] for each live segment in the box (once each) until it returns true.
     * Returns true if [fn] did.
     */
    inline fun query(minx: Double, minz: Double, maxx: Double, maxz: Double, fn: (Seg) -> Boolean): Boolean {
        val st = nextStamp()
        val x0 = cellOf(minx); val x1 = cellOf(maxx)
        val z0 = cellOf(minz); val z1 = cellOf(maxz)
        for (ix in x0..x1) for (iz in z0..z1) {
            val a = bucket(ix, iz) ?: continue
            for (i in a.indices) {
                val s = a[i]
                if (s.dead || s.stamp == st) continue
                s.stamp = st
                if (fn(s)) return true
            }
        }
        return false
    }

    /** Used by [query]: a fresh query number. */
    fun nextStamp(): Int = ++stamp
    /** Used by [query]: the square a coordinate falls in. */
    fun cellOf(v: Double): Int = floor(v / cell).toInt()
    /** Used by [query]: the segments in square (ix, iz), if any. */
    fun bucket(ix: Int, iz: Int): List<Seg>? = map[key(ix, iz)]

    /** Drops dead segments from every square (called once a second). */
    fun clean() {
        val it = map.entries.iterator()
        while (it.hasNext()) { val e = it.next(); e.value.removeAll { s -> s.dead }; if (e.value.isEmpty()) it.remove() }
    }

    /** Empties the grid for a new round. */
    fun clear() = map.clear()
}
