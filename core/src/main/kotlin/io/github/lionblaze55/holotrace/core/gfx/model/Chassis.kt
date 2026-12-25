/*
 * Cycle bodies and wheels.
 *
 * One design language for every cycle: a dark shell slung between big bare wheels, its ends
 * sweeping up over the tyres so body and wheel read as one piece, the rider lying along the top,
 * and a line of light down each flank. The four chassis differ in profile, wheel sizes, wheel
 * count, the pattern of colour on the flanks ([Spec.panel]) and one signature part ([Spec.extra]):
 * the Razor's raised tail, the Glaive's runner blades, the Bastion's side plates.
 *
 * The Bastion, the one trike, has its two front wheels set wide. The body reaches out to each
 * of them and sweeps up over the tyre the same way, so the trike reads as one piece. It stays
 * flat in turns rather than leaning, and its wheels don't visibly steer.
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
import kotlin.math.sin
import kotlin.math.sqrt

private const val PIF = PI.toFloat()

// ------------------------------------------------------------------ wheels

private val wheelCache = Lru<String, Parts>()

/**
 * A holo wheel of radius [r] and half-width [w] in [style]: a body-coloured tyre around light.
 * Nothing on it turns, so it reads as a steady hologram. Centred on the origin, axle along z.
 *
 * Most styles line the inside of the tyre with an even glow between the two rim rings
 * (see [energyCore]); the middle of the wheel stays open. "ring" is left
 * hollow; "spoke", "solid" and "turbine" are mechanical, with an axle and no core.
 */
fun discWheel(r: Float, w: Float, style: String): Parts = wheelCache.get(style + "%.3f".format(r) + "|" + w) {
    val p = Parts(); val ri = r - min(0.13f, r * 0.2f)
    p.add("paint", lathe(listOf(ri to -w, (r - 0.03f) to -w, r to -w * 0.55f, r to w * 0.55f, (r - 0.03f) to w, ri to w), 24))
    val mechanical = style == "spoke" || style == "solid" || style == "turbine"
    if (mechanical) p.add("gun", rod(f(0, 0, -w * 0.95f), f(0, 0, w * 0.95f), 0.07f, 6)) else if (style != "ring") energyCore(p, ri, w)
    both { s ->
        val z = s * w * 0.62f
        val face = f(0, if (s > 0) 0 else PIF, 0)
        fun disc(kind: String, rad: Float, zz: Float) = p.add(kind, tf(Prims.circle(rad, 24), f(0, 0, zz), face))
        // the bright ring round each rim
        p.add("wglow", tf(Prims.torus(ri - 0.02f, if (mechanical) 0.03f else if (style == "ring") 0.05f else 0.045f, 4, 32), f(0, 0, s * w * 0.86f)))
        when (style) {
            "ring" -> p.add("wglow", tf(Prims.torus(ri * 0.78f, 0.012f, 4, 24), f(0, 0, s * w * 0.9f)))
            "spoke" -> {
                for (i in 0 until 5) { val a = i / 5f * PIF * 2 + 0.3f; p.add("wglow", box(ri * 0.92f, 0.05f, 0.012f, f(cos(a) * ri * 0.5f, sin(a) * ri * 0.5f, z), f(0, 0, a))) }
                p.add("gun", tf(Prims.cylinder(ri * 0.2f, ri * 0.2f, 0.03f, 8), f(0, 0, z), f(PIF / 2, 0, 0)))
            }
            "solid" -> {
                disc("dark", ri, z)
                p.add("wglow", tf(Prims.torus(ri * 0.5f, 0.02f, 4, 20), f(0, 0, z + s * 0.012f)))
                disc("wglow", ri * 0.14f, z + s * 0.012f)
            }
            "tri" -> for (i in 0 until 3) {
                val a = i / 3f * PIF * 2 + PIF / 2
                p.add("wglow", box(
                    ri * 1.5f, 0.03f, 0.012f, f(cos(a) * ri * 0.43f, sin(a) * ri * 0.43f, s * w * 0.9f), f(0, 0, a + PIF / 2),
                ))
            }
            "turbine" -> {
                disc("dark", ri, z - s * 0.02f)
                for (i in 0 until 9) { val a = i / 9f * PIF * 2; p.add("gun", box(ri * 0.62f, 0.07f, 0.02f, f(cos(a) * ri * 0.58f, sin(a) * ri * 0.58f, z), f(0, 0, a + 0.7f))) }
                p.add("wglow", tf(Prims.torus(ri * 0.24f, 0.02f, 4, 12), f(0, 0, z + s * 0.012f)))
            }
            "disc" -> for (i in 0 until 6) {
                val a = i / 6f * PIF * 2
                p.add("wglow", box(ri * 0.26f, 0.016f, 0.01f, f(cos(a) * ri * 0.82f, sin(a) * ri * 0.82f, s * w * 0.9f), f(0, 0, a)))
            }
        }
    }
    p
}

/** Lines the inside of a wheel's tyre (inner radius [ri], half-width [w]) with one even tube of holo energy between the rim rings. */
private fun energyCore(p: Parts, ri: Float, w: Float) =
    p.add("holo", lathe(listOf((ri - 0.012f) to -w * 0.86f, (ri - 0.012f) to w * 0.86f), 32))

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
    /** Three wheels: a pair in front, so it stays flat in turns. */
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
        listOf(
            f(-0.8, 0.86, 0.62, 0.3, 0.1, 0.5, 0.6), f(-0.62, 0.98, 0.7, 0.2, 0.2, 0.45, 0.55),
            f(-0.36, 0.92, 0.7, 0.14, 0.25, 0.45, 0.5), f(-0.05, 1.04, 0.72, 0.12, 0.28, 0.4, 0.5),
            f(0.25, 1.14, 0.74, 0.14, 0.28, 0.34, 0.5), f(0.55, 1.1, 0.72, 0.2, 0.24, 0.36, 0.55),
            f(0.72, 0.98, 0.66, 0.28, 0.17, 0.42, 0.6), f(0.84, 0.84, 0.6, 0.34, 0.09, 0.5, 0.6),
        )) { p, l ->
        both { s -> p.add("glow", box(0.7f * l, 0.018f, 0.02f, f(0.05, 0.36, s * 0.262f), f(s * 0.2f, 0, 0.14))) }
    },
    // Razor: the small one. Short and narrow on little wheels, with a sharp tail that kicks up high over the rear tyre
    "skiff" to Spec(listOf(WheelSpec(-1, 0.46f, 0.25f), WheelSpec(1, 0.54f, 0.26f)), f(-0.34, 0.8), f(0.44, 1.0, 0.22), f(-0.52, 0.4, 0.25), screenAt(0.06f, 0.98f, 0.12f),
        listOf(
            f(-0.7, 0.8, 0.6, 0.32, 0.09, 0.5, 0.6), f(-0.55, 0.9, 0.66, 0.24, 0.16, 0.45, 0.55),
            f(-0.3, 0.84, 0.64, 0.18, 0.2, 0.45, 0.5), f(0, 0.96, 0.68, 0.16, 0.22, 0.4, 0.5),
            f(0.24, 1.06, 0.7, 0.18, 0.22, 0.32, 0.5), f(0.48, 1.0, 0.68, 0.24, 0.19, 0.36, 0.55),
            f(0.62, 0.88, 0.62, 0.3, 0.13, 0.42, 0.6), f(0.72, 0.76, 0.56, 0.34, 0.07, 0.5, 0.6),
        ), "rise") { p, l ->
        // the tail unit: rises from behind the seat to a point over the rear tyre, with a tail light
        p.addAll(facet(listOf(f(-1.04f * l, 1.28, 1.25, 1.2, 0.03), f(-0.9f * l, 1.22, 1.1, 0.92, 0.14, 0.45, 0.8),
            f(-0.7f * l, 1.08, 0.94, 0.72, 0.19, 0.5, 0.8), f(-0.5f * l, 0.92, 0.82, 0.6, 0.21, 0.55, 0.8))))
        p.add("glow", box(0.03f, 0.06f, 0.2f, f(-0.97f * l, 1.18, 0), f(0, 0, 0.6)))
        both { s ->
            p.add("glow", prism(listOf(
                f(-0.5f * l, 0.81, s * 0.212f, 0.01f, 0.01f), f(-0.9f * l, 1.09, s * 0.142f, 0.01f, 0.01f),
                f(-1.03f * l, 1.24, s * 0.035f, 0.01f, 0.01f),
            ), 4, 2f))
        }
    },
    // Glaive: the long one. Low, flat and wide on big wheels, with a runner blade swept out from each flank
    "glaive" to Spec(listOf(WheelSpec(-1, 0.68f, 0.33f), WheelSpec(1, 0.74f, 0.34f)), f(-0.5, 0.76), f(0.54, 0.92, 0.28), f(-0.74, 0.36, 0.33), screenAt(0.22f, 0.9f, 0.16f),
        listOf(
            f(-1.0, 0.78, 0.58, 0.3, 0.1, 0.5, 0.6), f(-0.8, 0.86, 0.62, 0.2, 0.22, 0.5, 0.55),
            f(-0.52, 0.78, 0.6, 0.13, 0.3, 0.55, 0.5), f(-0.1, 0.82, 0.6, 0.1, 0.34, 0.55, 0.5),
            f(0.3, 0.92, 0.64, 0.1, 0.34, 0.45, 0.5), f(0.66, 0.92, 0.66, 0.16, 0.28, 0.4, 0.55),
            f(0.9, 0.86, 0.62, 0.26, 0.17, 0.42, 0.6), f(1.04, 0.74, 0.56, 0.34, 0.09, 0.5, 0.6),
        ), "band") { p, l ->
        both { s ->
            // a blade from the nose sweeping out and back past the seat, edged with light
            val a = f(0.85f * l, 0.44, s * 0.3f); val b = f(-0.75f * l, 0.5, s * 0.58f)
            p.add("paint2", prism(listOf(
                f(a[0], a[1], a[2], 0.1f, 0.016f), f((a[0] + b[0]) / 2, 0.46, (a[2] + b[2]) / 2, 0.13f, 0.02f),
                f(b[0], b[1], b[2], 0.05f, 0.014f),
            ), 4, 4f))
            p.add("glow", prism(listOf(f(a[0], a[1] - 0.005f, a[2] + s * 0.1f, 0.01f, 0.01f), f(b[0], b[1] - 0.005f, b[2] + s * 0.05f, 0.01f, 0.01f)), 4, 2f))
            p.add("gun", rod(f(0.1f * l, 0.5, s * 0.3f), f(0.1f * l, 0.47, s * 0.44f), 0.02f, 4))
        }
    },
    // Bastion: two wheels in front far out on arms, one fat wheel behind, wide plated shell
    "trike" to Spec(listOf(WheelSpec(-1, 0.62f, 0.38f), WheelSpec(1, 0.64f, 0.29f, 1.0f)), f(-0.42, 0.94), f(0.5, 1.14, 0.3), f(-0.62, 0.42, 0.36), screenAt(0.1f, 1.12f, 0.2f),
        listOf(
            f(-0.86, 0.9, 0.64, 0.3, 0.16, 0.5, 0.6), f(-0.66, 1.04, 0.74, 0.2, 0.26, 0.5, 0.55),
            f(-0.38, 0.98, 0.74, 0.14, 0.32, 0.5, 0.5), f(-0.05, 1.08, 0.76, 0.12, 0.36, 0.44, 0.5),
            f(0.28, 1.18, 0.78, 0.14, 0.4, 0.36, 0.55), f(0.56, 1.12, 0.74, 0.2, 0.42, 0.34, 0.6),
            f(0.76, 0.98, 0.66, 0.28, 0.4, 0.4, 0.75), f(0.9, 0.82, 0.58, 0.34, 0.32, 0.5, 0.8),
        )) { p, l ->
        both { s ->
            p.add("gun", box(0.62f * l, 0.24f, 0.03f, f(-0.1f * l, 0.46, s * 0.365f), f(s * 0.16f, 0, 0)))
            p.add("paint2", box(0.62f * l, 0.03f, 0.035f, f(-0.1f * l, 0.585, s * 0.385f)))
        }
    },
)

// ------------------------------------------------------------------ building a chassis

/** A wheel to place on the finished body. */
class WheelAt(val r: Float, val w: Float, val x: Float, val z: Float)

/** Where the rider goes and what the hull looks like, worked out while building the body. */
class Mount(var seat: FloatArray, var hands: FloatArray, var feet: FloatArray, val b: MutableList<FloatArray>, val screen: List<FloatArray>) {
    var tail = f(0, 0)
}

/**
 * A finished chassis: its body mesh and where the rider sits, holds on and rests their feet,
 * the tail point (for exhaust effects), the back wheel (its axle's place and its radius), and whether it's a [trike] (which doesn't lean).
 */
class ChassisModel(
    val key: String, val mesh: ModelMesh, val seat: FloatArray, val hands: FloatArray, val feet: FloatArray, val tail: FloatArray, val rear: FloatArray,
    val trike: Boolean,
)

/**
 * The trike's body reaching out to one of its front wheels, on side [s]: a hull of its own (a pod)
 * that sweeps up over the back of the tyre the way a bike's shell does, and an arm of hull joining
 * the pod to the side of the main shell behind the wheel. The wheel is at [cx], axle height [cy],
 * centre [wz], radius [rw], half-width [ww]; [b] is the main hull.
 */
private fun pod(p: Parts, b: List<FloatArray>, cx: Float, cy: Float, wz: Float, rw: Float, ww: Float, s: Float) {
    // where the pod starts, behind the tyre, and the sweep up over it (as in [slung])
    val jx = cx - rw * 1.12f
    val j = f(jx, cy + 0.16f, cy - 0.02f, cy - 0.26f, ww + 0.05f, 0.55f, 0.85f)
    val rt = rw - 0.02f; val u = 1.15f
    val xb = cx - rt * cos(u); val topb = cy + rt * sin(u)
    val st = ArrayList<FloatArray>()
    st += f(jx - 0.42f, cy + 0.06f, cy - 0.04f, cy - 0.16f, 0.06f, 0.5f, 0.8f)
    for (kk in 6 downTo 0) {
        val t = kk / 6f
        val e = t * t * (3 - 2 * t)
        val x = xb + (j[0] - xb) * t
        val dx = kotlin.math.abs(x - cx)
        val ct = if (dx < rw) cy + sqrt(rw * rw - dx * dx) - 0.03f else -9f
        val top = topb + (j[1] - topb) * e
        val bot = max(cy - 0.25f * rw + (j[3] - cy + 0.25f * rw) * e, ct)
        val sh = max(bot + 0.02f, top - 0.07f + (j[2] - top + 0.07f) * e)
        st += f(x, top, min(sh, top - 0.01f), min(bot, top - 0.03f), ww + 0.03f + (j[4] - ww - 0.03f) * e, 0.75f + (j[5] - 0.75f) * e, 0.9f + (j[6] - 0.9f) * e)
    }
    p.addAll(facet(st, z = wz))
    // the arm: a hull from inside the main shell out to the middle of the pod's tail, dipping a
    // little in the middle. Its sections face sideways (each is a slice at one distance out from
    // the centre line) and it sweeps forward as it goes out, but every slice stays behind the
    // tyre, so none of it can show through the wheel.
    val ax = jx - 0.3f; val h = hullAt(b, ax)
    val u0 = h.w * 0.4f; val u1 = kotlin.math.abs(wz)
    val y0 = h.ys + (h.yt - h.ys) * 0.3f
    val arm = listOf(
        f(u0, y0, h.ys - 0.04f, h.yb + 0.12f, 0.3f, 0.6f, 0.85f),
        f(u0 + (u1 - u0) * 0.55f, (y0 + j[1]) / 2 - 0.05f, (h.ys + j[2]) / 2 - 0.08f, (h.yb + j[3]) / 2 + 0.06f, 0.2f, 0.6f, 0.85f),
        f(u1, j[1], j[2], j[3], 0.19f, 0.6f, 0.85f))
    for ((kk, g) in facet(arm)) p.add(kk, sideways(g, s, u0, u1, ax, jx - 0.21f))
}

/**
 * Turns a hull built along x from [u0] to [u1] into one that runs out sideways on side [s]
 * (1 or -1) from that far off the centre line, its middle moving from [x0] to [x1] as it goes.
 */
private fun sideways(g: Geo, s: Float, u0: Float, u1: Float, x0: Float, x1: Float): Geo {
    val q = g.pos.copyOf()
    var i = 0
    while (i < q.size) {
        val u = q[i]
        val across = q[i + 2]
        q[i] = x0 + (x1 - x0) * ((u - u0) / (u1 - u0)) - s * across
        q[i + 2] = s * u
        i += 3
    }
    return Geo.flat(q)
}

/** A light line that follows a hull's flank: [fr] = 0 is the hard shoulder, 1 the edge of the top deck. */
private fun flankLine(st: List<FloatArray>, s: Float, fr: Float, r: Float, i0: Int, i1: Int): Geo =
    tube(st.subList(i0, i1 + 1).map { q -> f(q[0], q[2] + fr * (q[1] - q[2]), s * (q[4] * (1 + fr * (q.at(5, 0.5f) - 1)) + 0.004f), r, r) }, 4, 1, 2f, false)

/** The flank light lines in the design's style. */
private fun strip(p: Parts, d: Design, b: List<FloatArray>, s: Float, i0: Int, i1: Int) {
    val kind = d.part("lines")
    if (kind == "none") return
    if (kind == "dashed") {
        var i = i0
        while (i < i1) { p.add("glow", flankLine(b, s, 0f, 0.02f, i, i + 1)); i += 2 }
        return
    }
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
 * Builds one cycle's body: design [d] on frame [sp], into [p], its wheels into [wheels]. The body is slung between the
 * wheels: a shell that runs from tyre to tyre, with panels, a power cell and lamps laid on it. The rider's seat, grips
 * and foot pegs are measured from the finished shell.
 */
private class SlungBody(private val p: Parts, private val wheels: MutableList<WheelAt>, private val d: Design, private val sp: Spec) {
    private val len = d.slider("len").toFloat()
    /** The wheel size slider, and how far bigger wheels lift the body off the axles' line. */
    private val k = d.slider("whl").toFloat()
    private val lift = (k - 1) * sp.wheels[0].r
    /** The shell's stations, back to front (see [facet]). */
    private val b = sp.b.map { q -> q.copyOf().also { it[0] *= len } }.toMutableList()
    /** Where the frame's own shell starts and ends, before it's run over the wheels. */
    private val half = b.last()[0]
    private val back0 = b[0][0]

    fun build(): Mount {
        balance()
        val m = Mount(
            f(sp.seat[0] * len, sp.seat[1]), f(sp.hands[0] * len, sp.hands[1], sp.hands[2]), f(sp.feet[0] * len, sp.feet[1], sp.feet[2]),
            b, sp.screen.map { q -> q.copyOf().also { it[0] *= len } },
        )
        for (w in sp.wheels) if (w.z == 0f) runOverWheel(w)
        p.addAll(facet(b))
        both { s ->
            strip(p, d, b, s, 0, b.size - 1)
            sidePanel(s)
            powerCell(s)
        }
        spine(b[1][0], sp.seat[0] * len - 0.34f)
        spine(sp.seat[0] * len + 1.0f, b[b.size - 2][0])
        endLamp(b[b.size - 1], b[b.size - 2])
        endLamp(b[0], b[1])
        placeRider(m)
        both { s -> p.add("gun", box(0.2f, 0.05f, 0.14f, f(m.feet[0] + 0.08f, m.feet[1] - 0.07f, s * m.feet[2]))) }   // footrests
        m.tail = f(placeWheels() - 0.1f, sp.wheels[0].r * 0.9f)
        p.add("dark", box(0.36f, 0.03f, topAt(m.seat[0])[1] * 1.2f, f(m.seat[0], m.seat[1] - 0.105f, 0)))              // seat pad
        return m
    }

    /** The shell carries a little more height and width ahead of the rider than behind. */
    private fun balance() {
        for (q in b) {
            val t = (q[0] / half).coerceIn(-1f, 1f)
            if (q[4] < 0.45f) q[4] *= 1 + 0.11f * t
            q[1] += 0.035f * t; q[2] += 0.02f * t
        }
    }

    /**
     * Where a single wheel [w] sits on the centre line, the shell sweeps up out of the dip and runs over the top of the tyre,
     * so body and wheel are one surface. Each new station stays above the tyre, so the holo faces stay open.
     */
    private fun runOverWheel(w: WheelSpec) {
        fun ease(t: Float) = t * t * (3 - 2 * t)
        val rear = w.side < 0
        val rw = w.r * k; val cy = rw - lift; val dir = if (rear) 1 else -1
        val cx = if (rear) back0 - rw else half + rw
        // the shell joins the tyre [u] radians round from the axle's level, just inside its tread
        val rt = rw - 0.02f; val u = 1.15f
        val xb = cx + dir * rt * cos(u); val topb = cy + rt * sin(u)
        // And meets the frame's own shell here. The rear wheel is done first and adds stations, so for the front one
        // this is a point back by the seat, not the third from the nose. That gives the long blade up to the front
        // tyre, and it's kept on purpose: b[b.size - 3] was tried and its shorter, rounder front looked worse.
        val j = if (rear) b[2] else b[sp.b.size - 3]
        val st = ArrayList<FloatArray>()
        for (i in 0 until 6) {
            val t = i / 6f; val e = ease(t)
            val x = xb + (j[0] - xb) * t; val dx = kotlin.math.abs(x - cx)
            val tyre = if (dx < rw) cy + sqrt(rw * rw - dx * dx) - 0.03f else -9f
            val top = topb + (j[1] - topb) * e
            val bot = max(cy - 0.25f * rw + (j[3] - cy + 0.25f * rw) * e, tyre)
            val shoulder = max(bot + 0.02f, top - 0.07f + (j[2] - top + 0.07f) * e)
            st += f(x, top, min(shoulder, top - 0.01f), min(bot, top - 0.03f), w.w + 0.03f + (j[4] - w.w - 0.03f) * e,
                0.75f + (j.at(5, 0.5f) - 0.75f) * e, 0.9f + (j.at(6, 0.6f) - 0.9f) * e)
        }
        if (rear) { b.removeAt(0); b.removeAt(0); b.addAll(0, st) }
        else { b.removeAt(b.size - 1); b.removeAt(b.size - 1); b.addAll(st.reversed()) }
    }

    /**
     * A panel laid on side [s] of the shell from [x0] to [x1], in [ns] pieces, between the lines [fa] and [fb] across it.
     * On the upper flank (or the [lower] one) those are 0 at the top and 1 at the bottom, and depend on how far along
     * the panel you are, 0 to 1. It stands [off] metres off the shell.
     */
    private fun skin(kind: String, s: Float, x0: Float, x1: Float, fa: (Float) -> Float, fb: (Float) -> Float, off: Float, lower: Boolean, ns: Int) {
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

    /** Widens a panel in from a point at its ends: 0 there, 1 along the middle. */
    private fun ends(t: Float) = minOf(1f, t * 6, (1 - t) * 6)

    /** The frame's own panel in the second colour, on side [s]. */
    private fun sidePanel(s: Float) {
        val f1 = half - 0.05f
        when (sp.panel) {
            // a stripe climbing from low at the nose to the top of the flank at the tail
            "rise" -> {
                val f0 = b[1][0] + 0.05f
                skin("paint2", s, f0, f1, { t -> 0.06f + 0.6f * t }, { t -> 0.3f + 0.62f * t }, 0.008f, false, 12)
                skin("glow", s, f0, f1, { t -> 0.33f + 0.62f * t }, { t -> 0.37f + 0.62f * t }, 0.011f, false, 12)
            }
            // a long level band low on the flank, slashed with light
            "band" -> {
                val f0 = b[2][0]
                skin("paint2", s, f0, f1, { t -> 0.5f - 0.12f * ends(t) }, { t -> 0.5f + 0.38f * ends(t) }, 0.008f, false, 12)
                for (i in 0 until 4) {
                    val xa = f0 + (f1 - f0) * (0.5f + i * 0.1f)
                    skin("glow", s, xa, xa + 0.1f * len, { t -> 0.86f - 0.42f * t }, { t -> 0.9f - 0.42f * t }, 0.013f, false, 2)
                }
            }
            // a wedge that opens out toward the nose, with three intake slots cut into it
            else -> {
                fun open(t: Float) = min(1f, t * 2.4f)
                val f0 = -0.14f * len
                skin("paint2", s, f0, f1, { t -> 0.52f - 0.36f * open(t) }, { t -> 0.52f + 0.36f * open(t) }, 0.008f, false, 10)
                for (i in 0 until 3) {
                    val xa = f0 + (f1 - f0) * (0.58f + i * 0.1f)
                    skin("dark", s, xa, xa + 0.045f * len, { 0.3f }, { 0.74f }, 0.013f, false, 1)
                }
            }
        }
    }

    /** The power cell: a housing along the lower flank on side [s] with a row of charge lights. */
    private fun powerCell(s: Float) {
        val c0 = -0.16f * len; val c1 = half - 0.1f
        skin("gun", s, c0, c1, { t -> 0.5f - 0.22f * ends(t) }, { t -> 0.5f + 0.26f * ends(t) }, 0.008f, true, 10)
        for (i in 0 until 5) {
            val xa = c0 + (c1 - c0) * (0.26f + i * 0.12f)
            skin("glow", s, xa, xa + 0.065f * len, { 0.45f }, { 0.6f }, 0.014f, true, 1)
        }
    }

    /** A dark spine down the middle of the deck from [x0] to [x1]. */
    private fun spine(x0: Float, x1: Float) {
        val pts = (0..6).map { i -> val x = x0 + (x1 - x0) * i / 6f; f(x, hullAt(b, x).yt + 0.004f, 0, 0.02f, 0.007f) }
        p.add("dark", prism(pts, 4, 4f))
    }

    /** A lamp across the shell's end station [q], where it meets the tyre; [r] is the next station in. */
    private fun endLamp(q: FloatArray, r: FloatArray) {
        val a = atan2(r[1] - q[1], r[0] - q[0])
        p.add("glow", box(0.05f, 0.022f, q[4] * 1.5f, f(q[0] + cos(a) * 0.04f, q[1] + sin(a) * 0.04f + 0.006f, 0), f(0, 0, a)))
    }

    /** The finished shell's height and half-width at [x]. */
    private fun topAt(x: Float): FloatArray { val a = hullAt(b, x); return f(a.yt, a.w) }

    /** The rider's seat, grips and pegs, measured from the finished shell. */
    private fun placeRider(m: Mount) {
        val seatX = m.seat[0] + 0.03f; val handX = min(seatX + 1.16f, half - 0.1f); val footX = seatX + 0.08f
        val hand = topAt(handX)
        m.seat = f(seatX, topAt(seatX)[0] + 0.11f)
        m.hands = f(handX, hand[0] + 0.05f, min(0.24f, hand[1] * 0.8f))
        m.feet = f(footX, max(0.24f, m.seat[1] - 0.86f), topAt(footX)[1] + 0.05f)
    }

    /** Puts the wheels on: a single one off the end of the shell, the trike's front pair out beside the nose. Returns where the back tyre ends. */
    private fun placeWheels(): Float {
        var back = 0f
        for (w in sp.wheels) {
            val pair = w.z != 0f; val out = if (pair) 0.3f else 1f
            val rw = w.r * k; val x = if (w.side < 0) back0 - rw * out else half + rw * out
            for (z in if (pair) listOf(w.z, -w.z) else listOf(0f)) wheels += WheelAt(w.r, w.w, x, z)
            if (w.side < 0) back = x - rw
            if (pair) both { s -> pod(p, b, x, rw - lift, s * w.z, rw, w.w, s) }
        }
        return back
    }
}

/** Garage body parts, placed from the hull's own stations so they fit every chassis. */
private fun addons(p: Parts, m: Mount, d: Design) {
    // the nose options don't fit a shell slung between wheels, so every cycle keeps the stock nose
    val deck = hullAt(m.b, m.b[0][0] + 0.5f)
    tailPart(p, deck, d.part("tail"))
    sideParts(p, hullAt(m.b, 0.15f), d.part("sides"))
    exhaust(p, deck, m.b[0], d.part("exhaust"))
    windscreen(p, m.screen, d.part("screen"))
}

/** Fins, a wing or boosters on the rear deck [dk]. */
private fun tailPart(p: Parts, dk: HullAt, kind: String) {
    fun fin(z: Float, k: Float) = p.addAll(facet(listOf(
        f(dk.x - 0.42f, dk.yt + 0.34f * k, dk.yt + 0.3f * k, dk.yt + 0.26f * k, 0.008f),
        f(dk.x - 0.25f, dk.yt + 0.52f * k, dk.yt + 0.25f * k, dk.yt - 0.02f, 0.022f, 0.3f, 0.5f),
        f(dk.x + 0.2f, dk.yt + 0.4f * k, dk.yt + 0.2f * k, dk.yt - 0.04f, 0.028f, 0.3f, 0.5f),
        f(dk.x + 0.7f, dk.yt + 0.05f, dk.yt + 0.02f, dk.yt - 0.03f, 0.01f)), mapOf("top" to "glow", "upper" to "paint", "lower" to "paint", "bottom" to "dark"), z))
    when (kind) {
        "fin" -> fin(0f, 1f)
        "twin" -> both { s -> fin(s * max(0.1f, dk.w * dk.ct * 0.85f), 0.72f) }
        "wing" -> {
            both { s ->
                p.add("gun", prism(listOf(
                    f(dk.x + 0.2f, dk.yt - 0.03f, s * dk.w * 0.55f, 0.02f, 0.04f),
                    f(dk.x - 0.1f, dk.yt + 0.37f, s * (dk.w * 0.8f + 0.1f), 0.016f, 0.035f),
                ), 4, 6f))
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
}

/** What's on both sides of the hull at [q]. */
private fun sideParts(p: Parts, q: HullAt, kind: String) {
    when (kind) {
        "intakes" -> both { s ->
            p.add("gun", box(0.52f, 0.16f, 0.08f, f(q.x + 0.25f, q.ys - 0.12f, s * (q.w + 0.02f))))
            p.add("dark", box(0.03f, 0.12f, 0.065f, f(q.x + 0.51f, q.ys - 0.12f, s * (q.w + 0.03f))))
            p.add("glow", box(0.4f, 0.014f, 0.02f, f(q.x + 0.22f, q.ys - 0.03f, s * (q.w + 0.062f))))
        }
        "blades" -> both { s ->
            for (i in 0 until 3) p.add("paint2", box(
                0.52f - 0.1f * i, 0.018f, 0.17f, f(q.x + 0.3f - i * 0.3f, q.ys - 0.03f - i * 0.06f, s * (q.w + 0.07f)), f(s * 0.25f, 0, 0),
            ))
        }
        "tanks" -> both { s ->
            p.add("gun", prism(listOf(
                f(q.x - 0.45f, q.yb + 0.16f, s * (q.w * 0.78f + 0.03f), 0.075f, 0.075f),
                f(q.x + 0.45f, q.yb + 0.18f, s * (q.w * 0.84f + 0.03f), 0.075f, 0.075f),
            ), 6, 2f))
            for (dx in floatArrayOf(-0.3f, 0.3f)) p.add("glow", box(0.025f, 0.162f, 0.162f, f(q.x + dx, q.yb + 0.17f, s * (q.w * 0.81f + 0.03f))))
        }
        "skirts" -> both { s ->
            p.add("paint", box(1.3f, (q.ys - q.yb) * 0.8f, 0.025f, f(q.x, (q.ys + q.yb) / 2 - 0.04f, s * q.w * 0.9f), f(s * -0.2f, 0, 0)))
            p.add("glow", box(1.1f, 0.014f, 0.02f, f(q.x, q.yb + (q.ys - q.yb) * 0.1f, s * q.w * 0.83f)))
        }
    }
}

/** Pipes or vents from the rear deck [dk] back to the hull's end, [t0]. */
private fun exhaust(p: Parts, dk: HullAt, t0: FloatArray, kind: String) {
    when (kind) {
        "twin" -> both { s ->
            p.add("glow", rod(f(dk.x + 0.7f, dk.ys - 0.06f, s * (dk.w + 0.05f)), f(t0[0] + 0.1f, t0[2] + 0.02f, s * 0.16f), 0.016f, 4))
            for (t in floatArrayOf(0.15f, 0.6f)) p.add("gun", box(0.07f, 0.05f, 0.05f, f(
                dk.x + 0.7f + (t0[0] + 0.1f - dk.x - 0.7f) * t, dk.ys - 0.06f + (t0[2] + 0.08f - dk.ys) * t,
                s * (dk.w + 0.05f + (0.11f - dk.w) * t),
            )))
        }
        "stack" -> both { s ->
            p.add("gun", prism(listOf(
                f(dk.x + 0.5f, dk.yt - 0.04f, s * dk.w * dk.ct * 0.8f, 0.02f, 0.02f),
                f(dk.x + 0.2f, dk.yt + 0.5f, s * dk.w * dk.ct * 0.9f, 0.008f, 0.008f),
            ), 4, 2f))
            p.add("glow", box(0.04f, 0.04f, 0.04f, f(dk.x + 0.2f, dk.yt + 0.51f, s * dk.w * dk.ct * 0.9f)))
        }
        "vents" -> for (i in 0 until 3) both { s -> p.add("glow", box(0.035f, 0.012f, dk.w * dk.ct * 0.7f, f(dk.x + 0.15f + i * 0.13f, dk.yt + 0.006f, s * dk.w * dk.ct * 0.5f))) }
    }
}

/** The windscreen, [shape] being the stock one. */
private fun windscreen(p: Parts, shape: List<FloatArray>, kind: String) {
    if (kind == "none") return
    val k = when (kind) { "low" -> 0.45f; "tall" -> 1.6f; else -> 1f }
    val s2 = shape.map { t -> t.copyOf().also { c -> c[1] = t[3] + (t[1] - t[3]) * k; c[2] = t[3] + (t[2] - t[3]) * k } }
    p.addAll(facet(s2, mapOf("top" to "glass", "upper" to "glass", "lower" to "glass", "bottom" to "glass")))
    if (kind == "framed") {
        p.add("gun", prism(s2.subList(1, 3).map { t -> f(t[0], t[1] + 0.012f, 0, t[4] * t.at(5, 0.5f) + 0.012f, 0.014f) }, 4, 6f))
        both { s -> p.add("gun", prism(s2.map { t -> f(t[0], t[2], s * (t[4] + 0.004f), 0.012f, 0.016f) }, 4, 6f)) }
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
        val m = SlungBody(p, wheels, d, sp).build()
        sp.extra(p, len)
        addons(p, m, d)
        // proportions: widen the body, then fit round wheels of the chosen size at the stretched positions
        val sz = d.slider("wid").toFloat(); val k = d.slider("whl").toFloat()
        val lift = (k - 1) * (wheels.firstOrNull()?.r ?: 0.6f)
        p.scale(1f, 1f, sz, lift)
        for (w in wheels) p.take(discWheel(w.r * k, w.w, d.part("wheel")), w.x, w.r * k, w.z * sz)
        ChassisModel(key, p.merged(), f(m.seat[0], m.seat[1] + lift), f(m.hands[0], m.hands[1] + lift, m.hands[2] * sz),
            f(m.feet[0], m.feet[1] + lift, m.feet[2] * sz), f(m.tail[0], m.tail[1] + lift),
            wheels.minBy { it.x }.let { f(it.x, it.r * k) }, sp.trike)
    }
}
