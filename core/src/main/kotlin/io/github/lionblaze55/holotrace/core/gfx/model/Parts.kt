/*
 * Building blocks for the cycle and rider models.
 *
 * Every piece of a model is tagged with a colour slot ("paint", "glow", ...). A finished part of a
 * model is three meshes (lit, unlit and holo) plus an ink outline, and a cycle's colours are
 * looked up from its slots when it is drawn (see the renderer's palette), so every cycle shares
 * the same handful of shaders and differently coloured cycles of the same shape share meshes.
 */
package io.github.lionblaze55.holotrace.core.gfx.model

import io.github.lionblaze55.holotrace.core.gfx.geom.Geo
import io.github.lionblaze55.holotrace.core.gfx.geom.IndexedGeo
import io.github.lionblaze55.holotrace.core.gfx.geom.Prims
import io.github.lionblaze55.holotrace.core.gfx.geom.tf
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.pow
import kotlin.math.sign
import kotlin.math.sin
import kotlin.math.sqrt

/** Colour slots. Lit slots are shaded with light and shadow; unlit slots glow at full brightness. */
object Slots {
    /** Shaded surfaces: body paints, dark underside, gunmetal, glass, suit, boots, armour, helmet. */
    val LIT = listOf("paint", "paint2", "dark", "gun", "glass", "suit", "boot", "armor", "helm", "armor2")
    /** Lights: light lines, wheel lights, visor, rider lights. */
    val UNLIT = listOf("glow", "wglow", "visor", "rglow")
    /** Every slot in palette order; "holo" is the energy filling a wheel (drawn glowing, added on top). */
    val ALL = LIT + UNLIT + listOf("holo")
    /** Slot name to palette index. */
    val INDEX: Map<String, Int> = ALL.withIndex().associate { it.value to it.index }
}

/** A mesh ready to upload: positions, normals and each corner's colour slot (index into [Slots.ALL]). */
class MeshData(val pos: FloatArray, val nrm: FloatArray, val slot: FloatArray) {
    val count: Int get() = pos.size / 3
}

/** A model part split by how it is drawn. Any of the meshes may be absent. */
class ModelMesh(val lit: MeshData?, val unlit: MeshData?, val holo: MeshData?, val outline: IndexedGeo?)

/** Collects slot-tagged shapes for one part of a model. */
class Parts {
    /** Shapes by slot. */
    val k = LinkedHashMap<String, MutableList<Geo>>()

    /** Adds [g] in colour slot [kind]. */
    fun add(kind: String, g: Geo): Parts { k.getOrPut(kind) { ArrayList() } += g; return this }

    /** Adds several shapes at once, keyed by slot (as [facet] returns them). */
    fun addAll(o: Map<String, Geo>): Parts { for ((kk, g) in o) add(kk, g); return this }

    /** Scales everything about the origin, then lifts it by [lift]. */
    fun scale(sx: Float, sy: Float, sz: Float, lift: Float = 0f): Parts {
        for (gs in k.values) for (g in gs) { g.scale(sx, sy, sz); if (lift != 0f) g.translate(0f, lift, 0f) }
        return this
    }

    /** Copies every shape of [o] into this, moved by (x, y, z). */
    fun take(o: Parts, x: Float, y: Float, z: Float): Parts {
        for ((kk, gs) in o.k) for (g in gs) add(kk, g.copy().translate(x, y, z))
        return this
    }

    /** Joins everything into the meshes the renderer draws, moved by -[off] if given. */
    fun merged(off: FloatArray? = null): ModelMesh {
        fun pack(kinds: List<String>): MeshData? {
            val gs = ArrayList<Geo>(); val slots = ArrayList<FloatArray>()
            for (kk in kinds) {
                val list = k[kk] ?: continue
                val g = Geo.merge(list)
                gs += g; slots += FloatArray(g.count) { Slots.INDEX.getValue(kk).toFloat() }
            }
            if (gs.isEmpty()) return null
            val m = Geo.merge(gs)
            if (off != null) m.translate(-off[0], -off[1], -off[2])
            val s = FloatArray(m.count); var o = 0
            for (a in slots) { a.copyInto(s, o); o += a.size }
            return MeshData(m.pos, m.nrm, s)
        }
        val lit = pack(Slots.LIT)
        val outline = lit?.let { l ->
            // the outline wraps the shaded body and the visor, welded so it can grow evenly along smooth normals
            val parts = arrayListOf(Geo(l.pos, l.nrm))
            k["visor"]?.let { vs -> parts += Geo.merge(vs).copy().also { g -> if (off != null) g.translate(-off[0], -off[1], -off[2]) } }
            IndexedGeo.weld(Geo.merge(parts), 2e-3f)
        }
        return ModelMesh(lit, pack(Slots.UNLIT), pack(listOf("holo")), outline)
    }
}

/** Runs [fn] for the right side (+1) then the left (-1). */
inline fun both(fn: (Float) -> Unit) { fn(1f); fn(-1f) }

/** sign(v) * |v|^p: shapes a circle into a rounder square (p < 1) or a pinched star (p > 1). */
fun sp(v: Float, p: Float): Float = sign(v) * abs(v).pow(p)

/** Catmull-Rom interpolation between b and c (a and d are the neighbours), at t in 0..1. */
fun cr(a: Float, b: Float, c: Float, d: Float, t: Float): Float =
    0.5f * ((2 * b) + (-a + c) * t + (2 * a - 5 * b + 4 * c - d) * t * t + (-a + 3 * b - 3 * c + d) * t * t * t)

/** Adds [sub] smooth steps between each pair of stations (every value is interpolated). */
fun resample(st: List<FloatArray>, sub: Int): List<FloatArray> {
    val out = ArrayList<FloatArray>(); val n = st.size
    for (i in 0 until n - 1) {
        val a = st[max(0, i - 1)]; val b = st[i]; val c = st[i + 1]; val d = st[minOf(n - 1, i + 2)]
        for (kk in 0 until sub) { val t = kk.toFloat() / sub; out += FloatArray(b.size) { j -> cr(a[j], b[j], c[j], d[j], t) } }
    }
    out += st[n - 1].copyOf()
    return out
}

/**
 * Joins rings of points into a closed tube, with a fan over each end. Smooth shaded.
 * @param flip reverses the winding (so faces point outwards for rings made by [tube]).
 */
fun ringGeo(rings: List<List<FloatArray>>, seg: Int, flip: Boolean): Geo {
    val pos = ArrayList<Float>(); val idx = ArrayList<Int>(); val n = rings.size
    for (r in rings) for (p in r) { pos += p[0]; pos += p[1]; pos += p[2] }
    for (i in 0 until n - 1) for (j in 0 until seg) {
        val a = i * seg + j; val b = (i + 1) * seg + j
        val c = i * seg + (j + 1) % seg; val d = (i + 1) * seg + (j + 1) % seg
        if (flip) {
            idx += a; idx += c; idx += b
            idx += b; idx += c; idx += d
        } else {
            idx += a; idx += b; idx += c
            idx += b; idx += d; idx += c
        }
    }
    for ((ri, first) in listOf(0 to true, (n - 1) to false)) {
        val r = rings[ri]; val ci = pos.size / 3
        var cx = 0f; var cy = 0f; var cz = 0f
        for (p in r) { cx += p[0] / seg; cy += p[1] / seg; cz += p[2] / seg }
        pos += cx; pos += cy; pos += cz
        for (j in 0 until seg) {
            val a = ri * seg + j; val b = ri * seg + (j + 1) % seg
            if (first != flip) {
                idx += ci; idx += b; idx += a
            } else {
                idx += ci; idx += a; idx += b
            }
        }
    }
    return Geo.smooth(pos.toFloatArray(), idx.toIntArray())
}

/**
 * A tube lofted through [pts], each [x, y, z, sideways radius, depth radius]. The path is
 * smoothed with [sub] steps between points; sections are superellipses ([e] = 2 is an ellipse,
 * higher is squarer) with [seg] sides. With [cap], each end gets a rounded nose.
 */
fun tube(pts: List<FloatArray>, seg: Int = 10, sub: Int = 3, e: Float = 2f, cap: Boolean = true): Geo {
    val st = resample(pts, sub); val n = st.size
    class Frame(val px: Float, val py: Float, val pz: Float, val tx: Float, val ty: Float, val tz: Float, val rw: Float, val rd: Float)
    val fr = ArrayList<Frame>()
    for (i in 0 until n) {
        val a = st[max(0, i - 1)]; val b = st[minOf(n - 1, i + 1)]
        var tx = b[0] - a[0]; var ty = b[1] - a[1]; var tz = b[2] - a[2]
        val l = sqrt(tx * tx + ty * ty + tz * tz).let { if (it == 0f) 1f else it }
        tx /= l; ty /= l; tz /= l
        fr += Frame(st[i][0], st[i][1], st[i][2], tx, ty, tz, max(0.002f, st[i][3]), max(0.002f, st[i][4]))
    }
    if (cap) {
        val f = fr[0]; val l = fr[n - 1]
        fun along(q: Frame, d: Float, k: Float) = Frame(q.px + q.tx * d, q.py + q.ty * d, q.pz + q.tz * d, q.tx, q.ty, q.tz, q.rw * k, q.rd * k)
        fr.add(0, along(f, -f.rd * 0.45f, 0.78f)); fr.add(0, along(f, -f.rd * 0.8f, 0.3f))
        fr.add(along(l, l.rd * 0.45f, 0.78f)); fr.add(along(l, l.rd * 0.8f, 0.3f))
    }
    val pw = 2 / e
    val rings = fr.map { f ->
        // a1 is "across" the tube (towards +z where possible), a2 completes the frame
        var ax = 0f - f.tx * f.tz; var ay = 0f - f.ty * f.tz; var az = 1f - f.tz * f.tz
        if (ax * ax + ay * ay + az * az < 0.04f) { ax = 0f - f.tx * f.ty; ay = 1f - f.ty * f.ty; az = 0f - f.tz * f.ty }
        val al = sqrt(ax * ax + ay * ay + az * az)
        ax /= al; ay /= al; az /= al
        val bx = f.ty * az - f.tz * ay; val by = f.tz * ax - f.tx * az; val bz = f.tx * ay - f.ty * ax
        List(seg) { j ->
            val ang = j.toFloat() / seg * PI.toFloat() * 2
            val c = sp(cos(ang), pw) * f.rw; val s = sp(sin(ang), pw) * f.rd
            floatArrayOf(f.px + ax * c + bx * s, f.py + ay * c + by * s, f.pz + az * c + bz * s)
        }
    }
    return ringGeo(rings, seg, true)
}

/** A straight tube without rounded ends, through [pts] (see [tube]). */
fun prism(pts: List<FloatArray>, seg: Int = 6, e: Float = 2f): Geo = tube(pts, seg, 1, e, false)

/** A box [sx] by [sy] by [sz] centred at [p], rotated by Euler angles [r]. */
fun box(sx: Float, sy: Float, sz: Float, p: FloatArray, r: FloatArray? = null): Geo = tf(Prims.box(sx, sy, sz), p, r ?: floatArrayOf(0f, 0f, 0f))

/** A round rod from [a] to [b] of radius [r]. */
fun rod(a: FloatArray, b: FloatArray, r: Float, seg: Int = 8): Geo = tube(listOf(floatArrayOf(a[0], a[1], a[2], r, r), floatArrayOf(b[0], b[1], b[2], r, r)), seg, 1)

/** A shape spun about the z axis from (radius, z) points (a lathe turned to face sideways). */
fun lathe(pts: List<Pair<Float, Float>>, n: Int = 40): Geo = Prims.lathe(pts.map { max(0.0005f, it.first) to it.second }, n).rotateX(PI.toFloat() / 2)

/** One point of [pts] as a FloatArray (shorthand for model data). */
fun f(vararg x: Number): FloatArray = FloatArray(x.size) { x[it].toFloat() }

/** Element [i] of a station, or [d] if the station is shorter. */
fun FloatArray.at(i: Int, d: Float): Float = if (i < size) this[i] else d

/** The six corners of a faceted hull section [x, yTop, yShoulder, yBottom, halfWidth, topWidthFrac, bottomWidthFrac]. */
private fun facetRing(s: FloatArray): List<FloatArray> {
    val x = s[0]
    val yt = s[1]; val ys = s[2]; val yb = s[3]
    val w = s[4]
    val ct = s.at(5, 0.5f); val cb = s.at(6, 0.5f)
    return listOf(f(x, yt, w * ct), f(x, ys, w), f(x, yb, w * cb), f(x, yb, -w * cb), f(x, ys, -w), f(x, yt, -w * ct))
}

/** Default colours for [facet]'s four bands. */
val HULL = mapOf("top" to "paint2", "upper" to "paint", "lower" to "dark", "bottom" to "dark")

/**
 * A faceted hull through stations [x, yTop, yShoulder, yBottom, halfWidth, topWidthFrac,
 * bottomWidthFrac]: six flat sides with a hard shoulder line down each flank, closed at both
 * ends. Returns the top deck, upper flanks, lower flanks and belly in the slots [map] gives them.
 */
fun facet(st: List<FloatArray>, map: Map<String, String> = HULL, z: Float = 0f): Map<String, Geo> {
    val rings = st.map(::facetRing)
    val names = listOf("upper", "lower", "bottom", "lower", "upper", "top")
    val bands = LinkedHashMap<String, ArrayList<Float>>()
    fun tri(kk: String, a: FloatArray, b: FloatArray, c: FloatArray) {
        val l = bands.getOrPut(map.getValue(kk)) { ArrayList() }
        l += a[0]; l += a[1]; l += a[2] + z
        l += b[0]; l += b[1]; l += b[2] + z
        l += c[0]; l += c[1]; l += c[2] + z
    }
    for (i in 0 until rings.size - 1) for (j in 0 until 6) {
        val a = rings[i][j]; val b = rings[i + 1][j]
        val c = rings[i][(j + 1) % 6]; val d = rings[i + 1][(j + 1) % 6]
        tri(names[j], a, c, b); tri(names[j], b, c, d)
    }
    for ((r, first) in listOf(rings[0] to true, rings[rings.size - 1] to false)) {
        val c = FloatArray(3) { d -> r.sumOf { it[d].toDouble() }.toFloat() / r.size }
        for (j in 0 until 6) { val a = r[j]; val b = r[(j + 1) % 6]; if (first) tri("upper", c, a, b) else tri("upper", c, b, a) }
    }
    return bands.mapValues { Geo.flat(it.value.toFloatArray()) }
}

/** A small least-recently-used cache, so models aren't rebuilt for every cycle that shares a shape. */
class Lru<K, V>(private val cap: Int = 48) {
    private val map = LinkedHashMap<K, V>(16, 0.75f, true)
    /** The cached value for [key], made by [make] if missing. */
    @Synchronized fun get(key: K, make: () -> V): V {
        map[key]?.let { return it }
        val v = make(); map[key] = v
        if (map.size > cap) map.remove(map.keys.first())
        return v
    }
}
