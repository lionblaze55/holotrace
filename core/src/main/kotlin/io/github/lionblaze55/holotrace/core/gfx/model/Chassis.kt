/*
 * Cycle bodies and wheels.
 *
 * One design language for every cycle: a dark shell slung between big bare wheels, its ends
 * sweeping up over the tyres so body and wheel read as one piece, the rider lying along the top,
 * and a line of light down each flank. The four chassis differ in profile, wheel sizes, wheel
 * count, the pattern of colour on the flanks ([Spec.panel]) and one signature part ([Spec.extra]):
 * the Razor's raised tail, the Glaive's runner blades, the Bastion's side plates.
 *
 * The Bastion, the one trike, carries its two front wheels well out from the body on suspension
 * arms. It doesn't lean into turns: those wheels steer instead, so they are separate meshes
 * ([ChassisModel.wheels]) that the renderer turns, each with the feet its arms join.
 *
 * Body parts from the garage (tail, sides ...) are placed from the hull's own stations, so they
 * fit every chassis.
 */
package io.github.lionblaze55.holotrace.core.gfx.model

import io.github.lionblaze55.holotrace.core.data.Design
import io.github.lionblaze55.holotrace.core.data.DesignSchema
import io.github.lionblaze55.holotrace.core.gfx.geom.Geo
import io.github.lionblaze55.holotrace.core.gfx.geom.Prims
import io.github.lionblaze55.holotrace.core.gfx.geom.tf
import kotlin.math.PI
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sign
import kotlin.math.sin
import kotlin.math.sqrt

private const val PIF = PI.toFloat()

// ------------------------------------------------------------------ wheels

private val wheelCache = Lru<String, Parts>()

/**
 * A holo wheel of radius [r] and half-width [w] in [style]: a body-coloured tyre around a pattern
 * of light. Nothing on it turns, so it reads as a steady hologram. Centred on the origin, axle along z.
 */
fun discWheel(r: Float, w: Float, style: String): Parts = wheelCache.get(style + "%.3f".format(r) + "|" + w) {
    val p = Parts(); val ri = r - min(0.13f, r * 0.2f)
    p.add("paint", lathe(listOf(ri to -w, (r - 0.03f) to -w, r to -w * 0.55f, r to w * 0.55f, (r - 0.03f) to w, ri to w), 24))
    if (style != "ring" && style != "halo") p.add("gun", rod(f(0, 0, -w * 0.95f), f(0, 0, w * 0.95f), 0.07f, 6))
    both { s ->
        val z = s * w * 0.62f
        val face = f(0, if (s > 0) 0 else PIF, 0)
        fun disc(kind: String, rad: Float, zz: Float) = p.add(kind, tf(Prims.circle(rad, 24), f(0, 0, zz), face))
        p.add("wglow", tf(Prims.torus(ri - 0.02f, if (style == "ring" || style == "halo") 0.05f else 0.03f, 4, 32), f(0, 0, s * w * 0.86f)))
        when (style) {
            "halo" -> {
                p.add("wglow", tf(Prims.torus(ri * 0.62f, 0.012f, 4, 28), f(0, 0, z)))
                p.add("wglow", tf(Prims.torus(ri * 0.3f, 0.009f, 4, 20), f(0, 0, z)))
                disc("holo", ri, z - s * 0.01f)
            }
            "ring" -> p.add("wglow", tf(Prims.torus(ri * 0.78f, 0.012f, 4, 24), f(0, 0, z)))
            "spoke" -> {
                for (i in 0 until 5) { val a = i / 5f * PIF * 2 + 0.3f; p.add("wglow", box(ri * 0.92f, 0.05f, 0.012f, f(cos(a) * ri * 0.5f, sin(a) * ri * 0.5f, z), f(0, 0, a))) }
                p.add("gun", tf(Prims.cylinder(ri * 0.2f, ri * 0.2f, 0.03f, 8), f(0, 0, z), f(PIF / 2, 0, 0)))
            }
            "solid" -> {
                disc("dark", ri, z)
                p.add("wglow", tf(Prims.torus(ri * 0.5f, 0.02f, 4, 20), f(0, 0, z + s * 0.012f)))
                disc("wglow", ri * 0.14f, z + s * 0.012f)
            }
            "tri" -> {
                for (i in 0 until 3) { val a = i / 3f * PIF * 2 + PIF / 2; p.add("wglow", box(ri * 1.5f, 0.03f, 0.012f, f(cos(a) * ri * 0.43f, sin(a) * ri * 0.43f, z), f(0, 0, a + PIF / 2))) }
                disc("holo", ri, z - s * 0.01f)
            }
            "turbine" -> {
                disc("dark", ri, z - s * 0.02f)
                for (i in 0 until 9) { val a = i / 9f * PIF * 2; p.add("gun", box(ri * 0.62f, 0.07f, 0.02f, f(cos(a) * ri * 0.58f, sin(a) * ri * 0.58f, z), f(0, 0, a + 0.7f))) }
                p.add("wglow", tf(Prims.torus(ri * 0.24f, 0.02f, 4, 12), f(0, 0, z + s * 0.012f)))
            }
            else -> { // "disc"
                p.add("wglow", tf(Prims.torus(ri * 0.66f, 0.011f, 4, 24), f(0, 0, z)))
                p.add("wglow", tf(Prims.torus(ri * 0.3f, 0.014f, 4, 6), f(0, 0, z)))
                for (i in 0 until 6) { val a = i / 6f * PIF * 2; p.add("wglow", box(ri * 0.26f, 0.016f, 0.01f, f(cos(a) * ri * 0.82f, sin(a) * ri * 0.82f, z), f(0, 0, a))) }
                disc("holo", ri, z - s * 0.01f)
            }
        }
    }
    p
}

// ------------------------------------------------------------------ chassis specifications

/**
 * One wheel position: [side] -1 is the rear, +1 the front; radius [r], half-width [w]; [z] is
 * nonzero for a pair of wheels side by side (the trike's front), at plus and minus z.
 */
class WheelSpec(val side: Int, val r: Float, val w: Float, val z: Float = 0f)

/**
 * A chassis: its wheels, where the rider sits ([seat] x, y), holds on ([hands] x, y, z) and rests
 * their feet ([feet] x, y, z), the windscreen stations, the hull stations [b] (see [facet]), the
 * flank [panel] pattern ("wedge", "rise" or "band") and a signature [extra] part, given the parts
 * to add to and the length slider. x runs from the rear (negative) to the front.
 */
class Spec(
    val wheels: List<WheelSpec>, val seat: FloatArray, val hands: FloatArray, val feet: FloatArray,
    val screen: List<FloatArray>, val b: List<FloatArray>, val panel: String = "wedge", val extra: (Parts, Float) -> Unit,
) {
    /** Three wheels: a steering pair in front, so it turns without leaning. */
    val trike get() = wheels.any { it.z != 0f }
}

/** Windscreen stations starting at [x0], at height [y], half-width [w]. */
private fun screenAt(x0: Float, y: Float, w: Float) = listOf(
    f(x0, y + 0.02f, y, y - 0.02f, 0.03f), f(x0 + 0.2f, y + 0.26f, y + 0.12f, y + 0.04f, w, 0.45f, 1f),
    f(x0 + 0.44f, y + 0.22f, y + 0.1f, y, w - 0.02f, 0.5f, 1f), f(x0 + 0.62f, y - 0.06f, y - 0.08f, y - 0.1f, 0.03f),
)

/** The four chassis by id. The front wheel is always a little bigger than the rear. */
val SPECS: Map<String, Spec> = mapOf(
    // Dart: the all-rounder, and the reference for the rest
    "dart" to Spec(listOf(WheelSpec(-1, 0.6f, 0.31f), WheelSpec(1, 0.66f, 0.32f)), f(-0.42, 0.88), f(0.5, 1.08, 0.26), f(-0.62, 0.4, 0.3), screenAt(0.1f, 1.08f, 0.15f),
        listOf(f(-0.8, 0.86, 0.62, 0.3, 0.1, 0.5, 0.6), f(-0.62, 0.98, 0.7, 0.2, 0.2, 0.45, 0.55), f(-0.36, 0.92, 0.7, 0.14, 0.25, 0.45, 0.5), f(-0.05, 1.04, 0.72, 0.12, 0.28, 0.4, 0.5),
            f(0.25, 1.14, 0.74, 0.14, 0.28, 0.34, 0.5), f(0.55, 1.1, 0.72, 0.2, 0.24, 0.36, 0.55), f(0.72, 0.98, 0.66, 0.28, 0.17, 0.42, 0.6), f(0.84, 0.84, 0.6, 0.34, 0.09, 0.5, 0.6))) { p, l ->
        both { s -> p.add("glow", box(0.7f * l, 0.018f, 0.02f, f(0.05, 0.36, s * 0.262f), f(s * 0.2f, 0, 0.14))) }
    },
    // Razor: the small one. Short and narrow on little wheels, with a sharp tail that kicks up high over the rear tyre
    "skiff" to Spec(listOf(WheelSpec(-1, 0.46f, 0.25f), WheelSpec(1, 0.54f, 0.26f)), f(-0.34, 0.8), f(0.44, 1.0, 0.22), f(-0.52, 0.4, 0.25), screenAt(0.06f, 0.98f, 0.12f),
        listOf(f(-0.7, 0.8, 0.6, 0.32, 0.09, 0.5, 0.6), f(-0.55, 0.9, 0.66, 0.24, 0.16, 0.45, 0.55), f(-0.3, 0.84, 0.64, 0.18, 0.2, 0.45, 0.5), f(0, 0.96, 0.68, 0.16, 0.22, 0.4, 0.5),
            f(0.24, 1.06, 0.7, 0.18, 0.22, 0.32, 0.5), f(0.48, 1.0, 0.68, 0.24, 0.19, 0.36, 0.55), f(0.62, 0.88, 0.62, 0.3, 0.13, 0.42, 0.6), f(0.72, 0.76, 0.56, 0.34, 0.07, 0.5, 0.6)), "rise") { p, l ->
        // the tail unit: rises from behind the seat to a point over the rear tyre, with a tail light
        p.addAll(facet(listOf(f(-1.04f * l, 1.28, 1.25, 1.2, 0.03), f(-0.9f * l, 1.22, 1.1, 0.92, 0.14, 0.45, 0.8),
            f(-0.7f * l, 1.08, 0.94, 0.72, 0.19, 0.5, 0.8), f(-0.5f * l, 0.92, 0.82, 0.6, 0.21, 0.55, 0.8))))
        p.add("glow", box(0.03f, 0.06f, 0.2f, f(-0.97f * l, 1.18, 0), f(0, 0, 0.6)))
        both { s -> p.add("glow", prism(listOf(f(-0.5f * l, 0.81, s * 0.212f, 0.01f, 0.01f), f(-0.9f * l, 1.09, s * 0.142f, 0.01f, 0.01f), f(-1.03f * l, 1.24, s * 0.035f, 0.01f, 0.01f)), 4, 2f)) }
    },
    // Glaive: the long one. Low, flat and wide on big wheels, with a runner blade swept out from each flank
    "glaive" to Spec(listOf(WheelSpec(-1, 0.68f, 0.33f), WheelSpec(1, 0.74f, 0.34f)), f(-0.5, 0.76), f(0.54, 0.92, 0.28), f(-0.74, 0.36, 0.33), screenAt(0.22f, 0.9f, 0.16f),
        listOf(f(-1.0, 0.78, 0.58, 0.3, 0.1, 0.5, 0.6), f(-0.8, 0.86, 0.62, 0.2, 0.22, 0.5, 0.55), f(-0.52, 0.78, 0.6, 0.13, 0.3, 0.55, 0.5), f(-0.1, 0.82, 0.6, 0.1, 0.34, 0.55, 0.5),
            f(0.3, 0.92, 0.64, 0.1, 0.34, 0.45, 0.5), f(0.66, 0.92, 0.66, 0.16, 0.28, 0.4, 0.55), f(0.9, 0.86, 0.62, 0.26, 0.17, 0.42, 0.6), f(1.04, 0.74, 0.56, 0.34, 0.09, 0.5, 0.6)), "band") { p, l ->
        both { s ->
            // a blade from the nose sweeping out and back past the seat, edged with light
            val a = f(0.85f * l, 0.44, s * 0.3f); val b = f(-0.75f * l, 0.5, s * 0.58f)
            p.add("paint2", prism(listOf(f(a[0], a[1], a[2], 0.1f, 0.016f), f((a[0] + b[0]) / 2, 0.46, (a[2] + b[2]) / 2, 0.13f, 0.02f), f(b[0], b[1], b[2], 0.05f, 0.014f)), 4, 4f))
            p.add("glow", prism(listOf(f(a[0], a[1] - 0.005f, a[2] + s * 0.1f, 0.01f, 0.01f), f(b[0], b[1] - 0.005f, b[2] + s * 0.05f, 0.01f, 0.01f)), 4, 2f))
            p.add("gun", rod(f(0.1f * l, 0.5, s * 0.3f), f(0.1f * l, 0.47, s * 0.44f), 0.02f, 4))
        }
    },
    // Bastion: two wheels in front far out on arms, one fat wheel behind, wide plated shell
    "trike" to Spec(listOf(WheelSpec(-1, 0.62f, 0.38f), WheelSpec(1, 0.64f, 0.29f, 1.0f)), f(-0.42, 0.94), f(0.5, 1.14, 0.3), f(-0.62, 0.42, 0.36), screenAt(0.1f, 1.12f, 0.2f),
        listOf(f(-0.86, 0.9, 0.64, 0.3, 0.16, 0.5, 0.6), f(-0.66, 1.04, 0.74, 0.2, 0.26, 0.5, 0.55), f(-0.38, 0.98, 0.74, 0.14, 0.32, 0.5, 0.5), f(-0.05, 1.08, 0.76, 0.12, 0.36, 0.44, 0.5),
            f(0.28, 1.18, 0.78, 0.14, 0.4, 0.36, 0.55), f(0.56, 1.12, 0.74, 0.2, 0.42, 0.34, 0.6), f(0.76, 0.98, 0.66, 0.28, 0.4, 0.4, 0.75), f(0.9, 0.82, 0.58, 0.34, 0.32, 0.5, 0.8))) { p, l ->
        both { s -> p.add("gun", box(0.62f * l, 0.24f, 0.03f, f(-0.1f * l, 0.46, s * 0.365f), f(s * 0.16f, 0, 0))); p.add("paint2", box(0.62f * l, 0.03f, 0.035f, f(-0.1f * l, 0.585, s * 0.385f))) }
    },
)

// ------------------------------------------------------------------ building a chassis

/** A wheel to place on the finished body; [steer] wheels turn (the trike's front pair). */
class WheelAt(val r: Float, val w: Float, val x: Float, val z: Float, val steer: Boolean)

/** Where the rider goes and what the hull looks like, worked out while building the body. */
class Mount(var seat: FloatArray, var hands: FloatArray, var feet: FloatArray, val b: MutableList<FloatArray>, val screen: List<FloatArray>) {
    var tail = f(0, 0)
}

/**
 * A finished chassis: its body mesh and where the rider sits, holds on and rests their feet,
 * and the tail point (for exhaust effects). The trike also has its steering [wheels], each
 * centred on its axle, to draw at the matching pivot in [pivots] (x, y, z, side -1 or 1).
 */
class ChassisModel(
    val key: String, val mesh: ModelMesh, val seat: FloatArray, val hands: FloatArray, val feet: FloatArray, val tail: FloatArray,
    val trike: Boolean, val wheels: List<ModelMesh>, val pivots: List<FloatArray>,
)

/** Where a suspension arm meets a tyre of radius [rw]: the middle of its side wall, which runs from the holo face's edge out to 3 cm short of the tread. */
private fun wallMid(rw: Float) = rw - 0.03f - wallWidth(rw) / 2
private fun wallWidth(rw: Float) = min(0.13f, rw * 0.2f) - 0.03f

/**
 * The feet a steering wheel's arms end in: a narrow curved strip lying on the tyre's inner side
 * wall (at [side] z, -1 or 1) at its top and its bottom, following the wall's arc and tapering at
 * each end. They turn with the wheel, so they stay flush on the wall while it steers.
 */
private fun feet(rw: Float, w: Float, side: Float): Parts {
    val p = Parts(); val rm = wallMid(rw); val z = side * (w + 0.012f)
    for (mid in floatArrayOf(PIF / 2, -PIF / 2)) {
        val pts = (0..8).map { i ->
            val t = i / 8f; val a = mid + (t - 0.5f) * 0.9f; val k = 0.25f + 0.75f * sqrt(max(0f, sin(t * PIF)))
            f(cos(a) * rm, sin(a) * rm, z, 0.014f, 0.022f * k)
        }
        p.add("gun", tube(pts, 6, 2, 3f, false))
    }
    return p
}

/** A light line that follows a hull's flank: [fr] = 0 is the hard shoulder, 1 the edge of the top deck. */
private fun flankLine(st: List<FloatArray>, s: Float, fr: Float, r: Float, i0: Int, i1: Int): Geo =
    tube(st.subList(i0, i1 + 1).map { q -> f(q[0], q[2] + fr * (q[1] - q[2]), s * (q[4] * (1 + fr * (q.at(5, 0.5f) - 1)) + 0.004f), r, r) }, 4, 1, 2f, false)

/** The flank light lines in the design's style. */
private fun strip(p: Parts, d: Design, b: List<FloatArray>, s: Float, i0: Int, i1: Int) {
    val kind = d.part("lines")
    if (kind == "none") return
    if (kind == "dashed") { var i = i0; while (i < i1) { p.add("glow", flankLine(b, s, 0f, 0.02f, i, i + 1)); i += 2 }; return }
    p.add("glow", flankLine(b, s, 0f, if (kind == "thick") 0.032f else 0.017f, i0, i1))
    if (kind == "double" && i1 - i0 > 2) p.add("glow", flankLine(b, s, 0.55f, 0.011f, i0 + 1, i1 - 1))
}

/** The hull's measurements at position [x]. */
private class HullAt(val x: Float, val yt: Float, val ys: Float, val yb: Float, val w: Float, val ct: Float, val cb: Float)

private fun hullAt(b: List<FloatArray>, x: Float): HullAt {
    val n = b.size
    var i = 0; while (i < n - 2 && b[i + 1][0] < x) i++
    val a = b[i]; val c = b[i + 1]; val t = ((x - a[0]) / (c[0] - a[0])).coerceIn(0f, 1f)
    fun g(j: Int, dv: Float) = a.at(j, dv) + (c.at(j, dv) - a.at(j, dv)) * t
    return HullAt(x, g(1, 0f), g(2, 0f), g(3, 0f), g(4, 0f), g(5, 0.5f), g(6, 0.5f))
}

/**
 * The body: hull, flank panels, deck spine, lamps and footrests, with the rider's seat, grips
 * and foot pegs measured from the finished hull. Adds the wheels to [wheels].
 */
private fun slung(p: Parts, wheels: MutableList<WheelAt>, d: Design, sp: Spec): Mount {
    val len = d.slider("len").toFloat(); val k = d.slider("whl").toFloat()
    val lift = (k - 1) * sp.wheels[0].r
    val b = sp.b.map { q -> q.copyOf().also { it[0] *= len } }.toMutableList()
    val n = b.size; val half = b[n - 1][0]; val back0 = b[0][0]
    // balance: the shell carries a little more height and width ahead of the rider than behind
    for (q in b) { val t = (q[0] / half).coerceIn(-1f, 1f); if (q[4] < 0.45f) q[4] *= 1 + 0.11f * t; q[1] += 0.035f * t; q[2] += 0.02f * t }
    val m = Mount(f(sp.seat[0] * len, sp.seat[1]), f(sp.hands[0] * len, sp.hands[1], sp.hands[2]), f(sp.feet[0] * len, sp.feet[1], sp.feet[2]), b,
        sp.screen.map { q -> q.copyOf().also { it[0] *= len } })
    // Where a single wheel sits on the centre line, the shell sweeps up out of the dip and runs over the top of the tyre,
    // so body and wheel are one surface. Each new station stays above the tyre, so the holo faces stay open.
    fun ease(t: Float) = t * t * (3 - 2 * t)
    for (w in sp.wheels) if (w.z == 0f) {
        val rw = w.r * k; val cy = rw - lift; val dir = if (w.side < 0) 1 else -1
        val cx = if (w.side < 0) back0 - rw else half + rw
        val rt = rw - 0.02f; val u = 1.15f
        val j = if (w.side < 0) b[2] else b[n - 3]
        val xb = cx + dir * rt * cos(u); val topb = cy + rt * sin(u)
        val st = ArrayList<FloatArray>()
        for (kk in 0..6) {
            val t = kk / 6f; val e = ease(t); val x = xb + (j[0] - xb) * t; val dx = kotlin.math.abs(x - cx)
            val ct = if (dx < rw) cy + sqrt(rw * rw - dx * dx) - 0.03f else -9f
            val top = topb + (j[1] - topb) * e
            val bot = max(cy - 0.25f * rw + (j[3] - cy + 0.25f * rw) * e, ct)
            val sh = max(bot + 0.02f, top - 0.07f + (j[2] - top + 0.07f) * e)
            st += f(x, top, min(sh, top - 0.01f), min(bot, top - 0.03f), w.w + 0.03f + (j[4] - w.w - 0.03f) * e,
                0.75f + (j.at(5, 0.5f) - 0.75f) * e, 0.9f + (j.at(6, 0.6f) - 0.9f) * e)
        }
        st.removeAt(st.size - 1)
        if (w.side < 0) { b.removeAt(0); b.removeAt(0); b.addAll(0, st) }
        else { b.removeAt(b.size - 1); b.removeAt(b.size - 1); b.addAll(st.reversed()) }
    }
    val nb = b.size
    p.addAll(facet(b))

    // a panel laid on one flank of the shell, between two lines across it (0 at the top of that flank, 1 at the bottom), standing off by `off`
    fun skin(kind: String, s: Float, x0: Float, x1: Float, fa: (Float) -> Float, fb: (Float) -> Float, off: Float = 0.008f, lower: Boolean = false, ns: Int = 8) {
        fun pt(x: Float, fr: Float): FloatArray {
            val a = hullAt(b, x)
            val y0 = if (lower) a.ys else a.yt; val z0 = if (lower) a.w else a.w * a.ct
            val y1 = if (lower) a.yb else a.ys; val z1 = if (lower) a.w * a.cb else a.w
            val dy = y1 - y0; val dz = z1 - z0; val l = hypot(dy, dz).let { if (it == 0f) 1f else it }
            return f(x, y0 + dy * fr + dz / l * off, s * (z0 + dz * fr - dy / l * off))
        }
        val pos = ArrayList<Float>()
        for (i in 0 until ns) {
            val t0 = i.toFloat() / ns; val t1 = (i + 1f) / ns
            val xa = x0 + (x1 - x0) * t0; val xc = x0 + (x1 - x0) * t1
            val a = pt(xa, fa(t0)); val bb = pt(xa, fb(t0)); val c = pt(xc, fa(t1)); val e = pt(xc, fb(t1))
            val order = if (s > 0) listOf(a, bb, c, c, bb, e) else listOf(a, c, bb, c, e, bb)
            for (q in order) { pos += q[0]; pos += q[1]; pos += q[2] }
        }
        p.add(kind, Geo.flat(pos.toFloatArray()))
    }
    fun tri(t: Float) = min(1f, t * 2.4f)
    fun ends(t: Float) = minOf(1f, t * 6, (1 - t) * 6)
    both { s ->
        strip(p, d, b, s, 0, nb - 1)
        val f1 = half - 0.05f
        when (sp.panel) {
            // a stripe in the second colour climbing from low at the nose to the top of the flank at the tail
            "rise" -> {
                val f0 = b[1][0] + 0.05f
                skin("paint2", s, f0, f1, { t -> 0.06f + 0.6f * t }, { t -> 0.3f + 0.62f * t }, 0.008f, false, 12)
                skin("glow", s, f0, f1, { t -> 0.33f + 0.62f * t }, { t -> 0.37f + 0.62f * t }, 0.011f, false, 12)
            }
            // a long level band low on the flank, slashed with light
            "band" -> {
                val f0 = b[2][0]
                skin("paint2", s, f0, f1, { t -> 0.5f - 0.12f * ends(t) }, { t -> 0.5f + 0.38f * ends(t) }, 0.008f, false, 12)
                for (i in 0 until 4) { val xa = f0 + (f1 - f0) * (0.5f + i * 0.1f); skin("glow", s, xa, xa + 0.1f * len, { t -> 0.86f - 0.42f * t }, { t -> 0.9f - 0.42f * t }, 0.013f, false, 2) }
            }
            // a wedge in the second colour that opens out toward the nose, with three intake slots cut into it
            else -> {
                val f0 = -0.14f * len
                skin("paint2", s, f0, f1, { t -> 0.52f - 0.36f * tri(t) }, { t -> 0.52f + 0.36f * tri(t) }, 0.008f, false, 10)
                for (i in 0 until 3) { val xa = f0 + (f1 - f0) * (0.58f + i * 0.1f); skin("dark", s, xa, xa + 0.045f * len, { 0.3f }, { 0.74f }, 0.013f, false, 1) }
            }
        }
        // power cell: a housing along the lower flank with a row of charge lights
        val c0 = -0.16f * len; val c1 = half - 0.1f
        skin("gun", s, c0, c1, { t -> 0.5f - 0.22f * ends(t) }, { t -> 0.5f + 0.26f * ends(t) }, 0.008f, true, 10)
        for (i in 0 until 5) { val xa = c0 + (c1 - c0) * (0.26f + i * 0.12f); skin("glow", s, xa, xa + 0.065f * len, { 0.45f }, { 0.6f }, 0.014f, true, 1) }
    }
    // a dark spine down the middle of the deck, ahead of the rider and behind
    fun run(x0: Float, x1: Float) {
        val pts = (0..6).map { i -> val x = x0 + (x1 - x0) * i / 6f; f(x, hullAt(b, x).yt + 0.004f, 0, 0.02f, 0.007f) }
        p.add("dark", prism(pts, 4, 4f))
    }
    run(b[1][0], sp.seat[0] * len - 0.34f); run(sp.seat[0] * len + 1.0f, b[nb - 2][0])
    // a lamp across each end of the shell, where it meets the tyre
    for ((q, r) in listOf(b[nb - 1] to b[nb - 2], b[0] to b[1])) {
        val a = atan2(r[1] - q[1], r[0] - q[0])
        p.add("glow", box(0.05f, 0.022f, q[4] * 1.5f, f(q[0] + cos(a) * 0.04f, q[1] + sin(a) * 0.04f + 0.006f, 0), f(0, 0, a)))
    }
    // the rider's seat, grips and pegs, measured from the finished hull
    fun topAt(x: Float): FloatArray { val a = hullAt(b, x); return f(a.yt, a.w) }
    run {
        val sxp = m.seat[0] + 0.03f; val hx = min(sxp + 1.16f, half - 0.1f); val fx = sxp + 0.08f
        val st = topAt(sxp); val ht = topAt(hx); val ftw = topAt(fx)
        m.seat = f(sxp, st[0] + 0.11f)
        m.hands = f(hx, ht[0] + 0.05f, min(0.24f, ht[1] * 0.8f))
        m.feet = f(fx, max(0.24f, m.seat[1] - 0.86f), ftw[1] + 0.05f)
    }
    both { s -> p.add("gun", box(0.2f, 0.05f, 0.14f, f(m.feet[0] + 0.08f, m.feet[1] - 0.07f, s * m.feet[2]))) }
    var back = 0f
    for (w in sp.wheels) {
        // a single wheel sits off the end of the shell; the trike's front pair sits out beside the nose
        val out = if (w.z != 0f) 0.3f else 1f
        val rw = w.r * k; val x = if (w.side < 0) back0 - rw * out else half + rw * out
        val steer = sp.trike && w.side > 0
        for (z in if (w.z != 0f) listOf(w.z, -w.z) else listOf(0f)) wheels += WheelAt(w.r, w.w, x, z, steer)
        if (w.side < 0) back = x - rw
        if (w.z != 0f) both { s ->
            // suspension: an upper and a lower arm sweep out from the end of the shell and curve in to
            // the tyre's inner side wall at its top and bottom, flaring along the wall into the curved
            // feet that lie on it (see [feet]). Those two points are on the steering axis, so the tyre turns
            // about them. A line of light runs along the upper arm and fades out before the tyre.
            val ax = x * 0.35f + b[nb - 2][0] * 0.65f
            val h = hullAt(b, ax); val cy = rw - lift
            val rm = wallMid(rw)
            val zt = s * (w.z - w.w - 0.01f); val zn = s * (w.z - w.w - 0.16f)
            fun arm(y0: Float, z0: Float, dir: Float): List<FloatArray> {
                val y1 = cy + dir * rm
                return listOf(f(ax, y0, z0, 0.03f, 0.07f), f(ax + (x - ax) * 0.45f, y0 + (y1 - y0) * 0.25f, z0 + (zn - z0) * 0.55f, 0.024f, 0.055f),
                    f(x, y1 - dir * 0.03f, zn, 0.02f, 0.06f), f(x, y1, zt, 0.018f, 0.055f))
            }
            val upper = arm(h.ys - 0.02f, s * h.w * 0.85f, 1f)
            p.add("gun", tube(upper, 6, 4, 3f, false))
            p.add("gun", tube(arm(h.yb + 0.09f, s * h.w * h.cb * 0.9f, -1f), 6, 4, 3f, false))
            p.add("glow", tube(upper.take(3).mapIndexed { k, q -> f(q[0], q[1] + 0.024f - k * 0.003f, q[2], 0.008f - k * 0.0035f, 0.008f - k * 0.0035f) }, 4, 4, 2f, false))
        }
    }
    m.tail = f(back - 0.1f, sp.wheels[0].r * 0.9f)
    p.add("dark", box(0.36f, 0.03f, topAt(m.seat[0])[1] * 1.2f, f(m.seat[0], m.seat[1] - 0.105f, 0)))
    return m
}

/** Garage body parts, placed from the hull's own stations so they fit every chassis. */
private fun addons(p: Parts, m: Mount, d: Design) {
    val b = m.b; val t0 = b[0]
    val dk = hullAt(b, t0[0] + 0.5f)
    fun fin(z: Float, k: Float) = p.addAll(facet(listOf(
        f(dk.x - 0.42f, dk.yt + 0.34f * k, dk.yt + 0.3f * k, dk.yt + 0.26f * k, 0.008f),
        f(dk.x - 0.25f, dk.yt + 0.52f * k, dk.yt + 0.25f * k, dk.yt - 0.02f, 0.022f, 0.3f, 0.5f),
        f(dk.x + 0.2f, dk.yt + 0.4f * k, dk.yt + 0.2f * k, dk.yt - 0.04f, 0.028f, 0.3f, 0.5f),
        f(dk.x + 0.7f, dk.yt + 0.05f, dk.yt + 0.02f, dk.yt - 0.03f, 0.01f)), mapOf("top" to "glow", "upper" to "paint", "lower" to "paint", "bottom" to "dark"), z))
    // the nose options don't fit a shell slung between wheels, so every cycle keeps the stock nose
    when (d.part("tail")) {
        "fin" -> fin(0f, 1f)
        "twin" -> both { s -> fin(s * max(0.1f, dk.w * dk.ct * 0.85f), 0.72f) }
        "wing" -> {
            both { s ->
                p.add("gun", prism(listOf(f(dk.x + 0.2f, dk.yt - 0.03f, s * dk.w * 0.55f, 0.02f, 0.04f), f(dk.x - 0.1f, dk.yt + 0.37f, s * (dk.w * 0.8f + 0.1f), 0.016f, 0.035f)), 4, 6f))
                p.add("paint", box(0.44f, 0.17f, 0.03f, f(dk.x - 0.12f, dk.yt + 0.36f, s * (dk.w + 0.36f))))
            }
            p.add("paint2", box(0.38f, 0.035f, dk.w * 2 + 0.7f, f(dk.x - 0.12f, dk.yt + 0.39f, 0), f(0, 0, 0.08)))
            p.add("glow", box(0.025f, 0.03f, dk.w * 2 + 0.68f, f(dk.x - 0.32f, dk.yt + 0.375f, 0)))
        }
        "boosters" -> both { s ->
            p.add("gun", prism(listOf(f(dk.x + 0.4f, dk.ys, s * (dk.w + 0.06f), 0.06f, 0.06f), f(dk.x - 0.36f, dk.ys + 0.02f, s * (dk.w + 0.09f), 0.085f, 0.085f)), 6, 2f))
            p.add("glow", box(0.02f, 0.11f, 0.11f, f(dk.x - 0.365f, dk.ys + 0.02f, s * (dk.w + 0.09f))))
            p.add("paint2", box(0.3f, 0.03f, 0.12f, f(dk.x + 0.05f, dk.ys + 0.09f, s * (dk.w + 0.08f))))
        }
        // "spike" points backwards off the hull, which a slung shell doesn't have: it stays stock
    }
    val q = hullAt(b, 0.15f)
    when (d.part("sides")) {
        "intakes" -> both { s ->
            p.add("gun", box(0.52f, 0.16f, 0.08f, f(q.x + 0.25f, q.ys - 0.12f, s * (q.w + 0.02f))))
            p.add("dark", box(0.03f, 0.12f, 0.065f, f(q.x + 0.51f, q.ys - 0.12f, s * (q.w + 0.03f))))
            p.add("glow", box(0.4f, 0.014f, 0.02f, f(q.x + 0.22f, q.ys - 0.03f, s * (q.w + 0.062f))))
        }
        "blades" -> both { s -> for (i in 0 until 3) p.add("paint2", box(0.52f - 0.1f * i, 0.018f, 0.17f, f(q.x + 0.3f - i * 0.3f, q.ys - 0.03f - i * 0.06f, s * (q.w + 0.07f)), f(s * 0.25f, 0, 0))) }
        "tanks" -> both { s ->
            p.add("gun", prism(listOf(f(q.x - 0.45f, q.yb + 0.16f, s * (q.w * 0.78f + 0.03f), 0.075f, 0.075f), f(q.x + 0.45f, q.yb + 0.18f, s * (q.w * 0.84f + 0.03f), 0.075f, 0.075f)), 6, 2f))
            for (dx in floatArrayOf(-0.3f, 0.3f)) p.add("glow", box(0.025f, 0.162f, 0.162f, f(q.x + dx, q.yb + 0.17f, s * (q.w * 0.81f + 0.03f))))
        }
        "skirts" -> both { s ->
            p.add("paint", box(1.3f, (q.ys - q.yb) * 0.8f, 0.025f, f(q.x, (q.ys + q.yb) / 2 - 0.04f, s * q.w * 0.9f), f(s * -0.2f, 0, 0)))
            p.add("glow", box(1.1f, 0.014f, 0.02f, f(q.x, q.yb + (q.ys - q.yb) * 0.1f, s * q.w * 0.83f)))
        }
    }
    when (d.part("exhaust")) {
        "twin" -> both { s ->
            p.add("glow", rod(f(dk.x + 0.7f, dk.ys - 0.06f, s * (dk.w + 0.05f)), f(t0[0] + 0.1f, t0[2] + 0.02f, s * 0.16f), 0.016f, 4))
            for (t in floatArrayOf(0.15f, 0.6f)) p.add("gun", box(0.07f, 0.05f, 0.05f, f(dk.x + 0.7f + (t0[0] + 0.1f - dk.x - 0.7f) * t, dk.ys - 0.06f + (t0[2] + 0.08f - dk.ys) * t, s * (dk.w + 0.05f + (0.11f - dk.w) * t))))
        }
        "stack" -> both { s ->
            p.add("gun", prism(listOf(f(dk.x + 0.5f, dk.yt - 0.04f, s * dk.w * dk.ct * 0.8f, 0.02f, 0.02f), f(dk.x + 0.2f, dk.yt + 0.5f, s * dk.w * dk.ct * 0.9f, 0.008f, 0.008f)), 4, 2f))
            p.add("glow", box(0.04f, 0.04f, 0.04f, f(dk.x + 0.2f, dk.yt + 0.51f, s * dk.w * dk.ct * 0.9f)))
        }
        "vents" -> for (i in 0 until 3) both { s -> p.add("glow", box(0.035f, 0.012f, dk.w * dk.ct * 0.7f, f(dk.x + 0.15f + i * 0.13f, dk.yt + 0.006f, s * dk.w * dk.ct * 0.5f))) }
    }
    val scr = d.part("screen")
    if (scr != "none") {
        val k = when (scr) { "low" -> 0.45f; "tall" -> 1.6f; else -> 1f }
        val s2 = m.screen.map { t -> t.copyOf().also { c -> c[1] = t[3] + (t[1] - t[3]) * k; c[2] = t[3] + (t[2] - t[3]) * k } }
        p.addAll(facet(s2, mapOf("top" to "glass", "upper" to "glass", "lower" to "glass", "bottom" to "glass")))
        if (scr == "framed") {
            p.add("gun", prism(s2.subList(1, 3).map { t -> f(t[0], t[1] + 0.012f, 0, t[4] * t.at(5, 0.5f) + 0.012f, 0.014f) }, 4, 6f))
            both { s -> p.add("gun", prism(s2.map { t -> f(t[0], t[2], s * (t[4] + 0.004f), 0.012f, 0.016f) }, 4, 6f)) }
        }
    }
}

private val chassisCache = Lru<String, ChassisModel>()
private val BODY_KEYS = DesignSchema.BODY_PARTS.map { it.key }.filter { it != "livery" } + DesignSchema.BODY_SLIDERS.map { it.key }

/** The body for [d]'s chassis and body parts (cached; the livery only changes colours). */
fun chassisModel(d: Design): ChassisModel {
    val key = d.chassis + "|" + BODY_KEYS.joinToString(",") { d[it].toString() }
    return chassisCache.get(key) {
        val p = Parts(); val wheels = ArrayList<WheelAt>()
        val sp = SPECS[d.chassis] ?: SPECS.getValue("dart")
        val len = d.slider("len").toFloat()
        val m = slung(p, wheels, d, sp)
        sp.extra(p, len)
        addons(p, m, d)
        // proportions: widen the body, then fit round wheels of the chosen size at the stretched positions
        val sz = d.slider("wid").toFloat(); val k = d.slider("whl").toFloat()
        val lift = (k - 1) * (wheels.firstOrNull()?.r ?: 0.6f)
        p.scale(1f, 1f, sz, lift)
        // fixed wheels go into the body; the trike's steering wheels are one mesh drawn at each pivot
        for (w in wheels) if (!w.steer) p.take(discWheel(w.r * k, w.w, d.part("wheel")), w.x, w.r * k, w.z * sz)
        val steered = wheels.filter { it.steer }
        val wheelMeshes = steered.map { w -> Parts().take(discWheel(w.r * k, w.w, d.part("wheel")), 0f, 0f, 0f).take(feet(w.r * k, w.w, -sign(w.z)), 0f, 0f, 0f).merged() }
        ChassisModel(key, p.merged(), f(m.seat[0], m.seat[1] + lift), f(m.hands[0], m.hands[1] + lift, m.hands[2] * sz),
            f(m.feet[0], m.feet[1] + lift, m.feet[2] * sz), f(m.tail[0], m.tail[1] + lift),
            sp.trike, wheelMeshes, steered.map { f(it.x, it.r * k, it.z * sz, sign(it.z)) })
    }
}
