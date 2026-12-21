/*
 * A race track built from its definition (data/Tracks.kt).
 *
 * The control points are joined by a smooth Catmull-Rom curve, then resampled every [Track.step]
 * metres into "stations". Each station knows its position, direction, curvature, road width,
 * banking, and whether it is over a gap. The simulation finds a cycle's nearest station to keep it
 * on the road and count laps; the renderer builds the road surface from the same stations.
 */
package io.github.lionblaze55.holotrace.core.sim

import io.github.lionblaze55.holotrace.core.data.TrackDef
import io.github.lionblaze55.holotrace.core.util.clamp
import io.github.lionblaze55.holotrace.core.util.wrapAng
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.roundToInt

/**
 * One sample along the road.
 * @property d distance from the start line in metres.
 * @property tx direction of travel (unit vector, x part); [tz] the z part.
 * @property nx the road's sideways direction to the left of travel (unit vector); [nz] the z part.
 * @property h heading of travel in radians.
 * @property curv how fast the road turns here, in radians per metre (positive turns towards +h).
 * @property hw half the road width.
 * @property bank how much the road surface tilts across (height change per metre sideways).
 * @property gap true over a hole in the road.
 * @property noSpawn true just before a gap, so nobody respawns on the launch ramp.
 */
class Station(val x: Double, val z: Double, val y: Double, val d: Double) {
    var tx = 0.0; var tz = 0.0; var nx = 0.0; var nz = 0.0; var h = 0.0
    var curv = 0.0; var hw = 0.0; var bank = 0.0
    var gap = false; var noSpawn = false
}

/** A boost or jump strip at station [i], [off] metres to the side. */
class PadAt(val i: Int, val off: Double, val kind: String)

/** A hole in the road covering stations [i0] until [i0] + [n]. */
class GapAt(val i0: Int, val n: Int)

/** A tunnel covering stations [i0] until [i0] + [n]. */
class TunnelAt(val i0: Int, val n: Int)

/** A block on the road at station [i], centred [lat] metres from the middle, [w] metres wide. */
class BlockAt(val i: Int, val lat: Double, val w: Double)

/** A track ready to race on. */
class Track(val def: TrackDef) {
    /** Half the nominal road width. */
    val hw = def.width / 2
    /** Distance between stations in metres. */
    val step = 2.0
    /** The stations, in order round the lap. */
    val s: List<Station>
    /** Number of stations. */
    val n: Int
    /** Lap length in metres. */
    val len: Double
    val gaps: List<GapAt>
    val pads: List<PadAt>
    val tunnels: List<TunnelAt>
    /** Stations where rows of race pickups sit. */
    val pickupRows: List<Int>
    /** Stations with a wall of light right across the road. */
    val walls: List<Int>
    /** Blocks on the road, and for each station the blocks within a few metres of it. */
    val blocks: List<BlockAt>
    val blockNear: Array<List<BlockAt>>

    init {
        // 1. a dense smooth curve through the control points (40 samples between each pair)
        val p = def.pts; val np = p.size
        val dense = ArrayList<DoubleArray>(np * 40)
        for (i in 0 until np) {
            val p0 = p[(i - 1 + np) % np]; val p1 = p[i]; val p2 = p[(i + 1) % np]; val p3 = p[(i + 2) % np]
            for (k in 0 until 40) {
                val t = k / 40.0; val t2 = t * t; val t3 = t2 * t
                fun f(a: Double, b: Double, c: Double, d: Double) = 0.5 * ((2 * b) + (-a + c) * t + (2 * a - 5 * b + 4 * c - d) * t2 + (-a + 3 * b - 3 * c + d) * t3)
                dense += doubleArrayOf(f(p0.x, p1.x, p2.x, p3.x), f(p0.z, p1.z, p2.z, p3.z), f(p0.y, p1.y, p2.y, p3.y))
            }
        }
        // 2. resample it by distance travelled, one station every `step` metres
        val cum = DoubleArray(dense.size + 1)
        for (i in 1..dense.size) { val a = dense[i - 1]; val b = dense[i % dense.size]; cum[i] = cum[i - 1] + hypot(b[0] - a[0], b[1] - a[1]) }
        val total = cum[dense.size]
        n = (total / step).toInt()
        len = n * step
        val st = ArrayList<Station>(n)
        var j = 0
        for (i in 0 until n) {
            val d = i * total / n
            while (cum[j + 1] < d) j++
            val a = dense[j]; val b = dense[(j + 1) % dense.size]
            val span = cum[j + 1] - cum[j]
            val t = (d - cum[j]) / (if (span == 0.0) 1.0 else span)
            st += Station(a[0] + (b[0] - a[0]) * t, a[1] + (b[1] - a[1]) * t, a[2] + (b[2] - a[2]) * t, i * step)
        }
        s = st
        // 3. direction, sideways and heading at each station, then curvature over +-4 stations
        for (i in 0 until n) {
            val a = s[(i - 1 + n) % n]; val b = s[(i + 1) % n]
            var tx = b.x - a.x; var tz = b.z - a.z; val l = hypot(tx, tz); tx /= l; tz /= l
            s[i].tx = tx; s[i].tz = tz; s[i].nx = -tz; s[i].nz = tx; s[i].h = atan2(tz, tx)
        }
        for (i in 0 until n) { val a = s[(i - 4 + n) % n]; val b = s[(i + 4) % n]; s[i].curv = wrapAng(b.h - a.h) / 16 }
        fun at(f: Double): Int = (((f * n).roundToInt() % n) + n) % n
        // 4. width: the road narrows and widens smoothly between the (position, multiplier) pairs
        for (q in s) q.hw = hw
        if (def.widths.size > 1) {
            val w = def.widths.sortedBy { it.first }; val nw = w.size
            for (i in 0 until n) {
                val f = i.toDouble() / n
                var k = nw - 1
                for (jj in 0 until nw) if (w[jj].first <= f) k = jj
                if (f < w[0].first) k = nw - 1
                val a = w[k]; val b = w[(k + 1) % nw]
                val spanW = ((b.first - a.first) + 1) % 1
                var t = (((f - a.first) + 1) % 1) / (if (spanW == 0.0) 1.0 else spanW)
                t = t * t * (3 - 2 * t)
                s[i].hw = hw * (a.second + (b.second - a.second) * t)
            }
        }
        // 5. banking: the outside of a corner is lifted in proportion to how tight it is, smoothed over 13 stations
        val raw = DoubleArray(n) { clamp(-s[it].curv * 11, -0.3, 0.3) }
        for (i in 0 until n) { var a = 0.0; for (k in -6..6) a += raw[(i + k + n) % n]; s[i].bank = a / 13 }
        // 6. gaps: each is slid to the straightest stretch nearby, so the ramp, the flight and the landing are in a line
        gaps = def.gaps.map { g ->
            val gn = max(4, (g.len / step).roundToInt()); val c0 = at(g.at)
            var best = c0; var bc = 1e9
            var o = -40
            while (o <= 40) {
                var m = 0.0
                for (k in -18 until gn + 28) m = max(m, abs(s[(c0 + o + k + n * 2) % n].curv))
                m += abs(o) * 1e-5
                if (m < bc) { bc = m; best = (c0 + o + n) % n }
                o += 2
            }
            GapAt(best, gn)
        }
        val padList = def.pads.map { PadAt((it.at * n).toInt(), it.off, it.kind) }.toMutableList()
        for (g in gaps) {
            for (k in 0 until g.n) s[(g.i0 + k) % n].gap = true
            for (k in -30 until g.n + 10) { val q = s[(g.i0 + k + n * 2) % n]; if (k < 0) q.noSpawn = true; if (k > -12) q.bank = 0.0 }
            // the launch ramp in front of every gap
            padList += PadAt((g.i0 - 4 + n) % n, 0.0, "jump")
        }
        pads = padList
        tunnels = def.tunnels.map { TunnelAt(at(it.at), (it.len / step).roundToInt()) }
        pickupRows = listOf(0.15, 0.4, 0.65, 0.9).map { f -> var i = (f * n).toInt(); while (s[i].gap || s[i].noSpawn) i = (i + 1) % n; i }
        // walls: moved along until they're clear of gaps and their ramps, pads, the start and each
        // other, so there's room to see one coming and land after jumping it
        val taken = ArrayList<Int>()
        fun clear(i: Int): Boolean {
            fun far(j: Int, m: Int) = minOf((i - j + n) % n, (j - i + n) % n) > m
            if (!far(0, 30)) return false
            for (k in -25..25) { val q = s[(i + k + n) % n]; if (q.gap || q.noSpawn) return false }
            return pads.all { far(it.i, 20) } && pickupRows.all { far(it, 12) } && taken.all { far(it, 40) }
        }
        fun place(f: Double): Int { var i = at(f); var k = 0; while (!clear(i) && k++ < n) i = (i + 1) % n; taken += i; return i }
        walls = def.walls.map { place(it) }
        // blocks sit where they're put, unless that's near a gap or its ramp, on a pad, at the start or by a wall
        blocks = def.blocks.mapNotNull { b ->
            val i = (at(b.at) + (b.afterM / step).roundToInt()) % n
            fun far(j: Int, m: Int) = minOf((i - j + n) % n, (j - i + n) % n) > m
            // well clear of gaps: you need full speed for the ramp and somewhere to land
            val ok = far(0, 20) && (-45..45).none { k -> s[(i + k + n) % n].let { it.gap || it.noSpawn } } && pads.all { far(it.i, 10) } && walls.all { far(it, 12) }
            if (ok) BlockAt(i, b.off * s[i].hw, b.w) else null
        }
        val near = Array(n) { ArrayList<BlockAt>() }
        for (b in blocks) for (k in -2..2) near[(b.i + k + n) % n] += b
        blockNear = Array(n) { near[it] }
    }

    /**
     * The station nearest (x, z). With a [hint] (the last known station) it only searches nearby.
     * Without one it searches the whole track; pass the height [y] too where roads cross over each
     * other (a bridge above a road), or it may pick the road underneath.
     */
    fun nearest(x: Double, z: Double, hint: Int = -1, y: Double = Double.NaN): Int {
        var best = if (hint < 0) 0 else hint; var bd = 1e18
        if (hint < 0) {
            val dy = if (y.isNaN()) 0.0 else 1.0
            for (i in 0 until n) { val d = (s[i].x - x).let { it * it } + (s[i].z - z).let { it * it } + dy * (s[i].y - y).let { it * it }; if (d < bd) { bd = d; best = i } }
            return best
        }
        for (k in -14..14) { val i = (hint + k + n) % n; val d = (s[i].x - x).let { it * it } + (s[i].z - z).let { it * it }; if (d < bd) { bd = d; best = i } }
        return best
    }

    /** Sideways offset (left positive) of (x, z) from station [i]. */
    fun lat(x: Double, z: Double, i: Int): Double { val q = s[i]; return (x - q.x) * q.nx + (z - q.z) * q.nz }

    /** Distance of (x, z) ahead of station [i] along the road. */
    fun along(x: Double, z: Double, i: Int): Double { val q = s[i]; return (x - q.x) * q.tx + (z - q.z) * q.tz }

    /** Road height at station [i], [along] metres ahead, before banking. */
    fun heightAt(i: Int, along: Double): Double {
        val a = s[i]; val b = s[(i + (if (along >= 0) 1 else n - 1)) % n]
        val t = clamp(abs(along) / step, 0.0, 1.0)
        return a.y + (b.y - a.y) * t
    }

    /** Road surface height near station [i]: [along] metres ahead and [lat] to the side, with banking. */
    fun groundAt(i: Int, along: Double, lat: Double): Double = heightAt(i, along) + lat * s[i].bank
}
