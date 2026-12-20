/*
 * The rider.
 *
 * Modelled in metres with ordinary human proportions (thigh 0.43, shin 0.42, torso 0.52, upper
 * arm 0.30, forearm 0.27, helmet 0.27 across) and then scaled to the cycle. Knees and elbows are
 * placed by two-bone inverse kinematics from the seat, the foot pegs and the grips, so limbs always
 * keep their true length. Posture: back about 25 degrees above level, thighs sloping down, never
 * folded flat. The rider is built in three parts that animate separately: legs and pelvis (fixed
 * to the cycle), torso and arms (rock a little about the hips), and the head.
 */
package io.github.lionblaze55.holotrace.core.gfx.model

import io.github.lionblaze55.holotrace.core.data.Design
import io.github.lionblaze55.holotrace.core.data.DesignSchema
import io.github.lionblaze55.holotrace.core.gfx.geom.Geo
import io.github.lionblaze55.holotrace.core.gfx.geom.IndexedGeo
import io.github.lionblaze55.holotrace.core.gfx.geom.Prims
import io.github.lionblaze55.holotrace.core.gfx.geom.tf
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.acos
import kotlin.math.asin
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt

private const val PIF = PI.toFloat()

/** How much bigger than a person the rider is drawn, to suit the cycle's proportions. */
const val RIDER_SCALE = 1.45f

/** Every cycle and rider is drawn at this scale. */
const val MODEL_SCALE = 0.95f

/**
 * A finished rider: [lower] sits in the cycle's frame, [upper] turns about [upperPivot] (the
 * hips, which are at the seat), and [head] about [headPos] in the upper body's frame.
 * Positions are in cycle units; [sc] is the rider's overall scale.
 */
class RiderModel(val key: String, val sc: Float, val lower: ModelMesh, val upper: ModelMesh, val head: ModelMesh, val headPos: FloatArray)

private val riderCache = Lru<String, RiderModel>()
private val RIDER_OPT_KEYS = listOf("helmet") + DesignSchema.RIDER_PARTS.map { it.key } + DesignSchema.RIDER_SLIDERS.map { it.key }

/** The rider for design [d] on chassis [ch] (cached by shape). */
fun riderModel(ch: ChassisModel, d: Design): RiderModel {
    val key = ch.key + "#" + RIDER_OPT_KEYS.joinToString(",") { d[it].toString() }
    return riderCache.get(key) { buildRider(ch, d, key) }
}

/** The point [t] of the way from [p] to [q]. */
private fun mid(p: FloatArray, q: FloatArray, t: Float) = f(p[0] + (q[0] - p[0]) * t, p[1] + (q[1] - p[1]) * t, p[2] + (q[2] - p[2]) * t)
/** [a] with [rest] appended. */
private fun join(a: FloatArray, vararg rest: Float) = a + rest

/** The result of [ik]: the joint (knee or elbow) and where the limb ends. */
private class Ik(val j: FloatArray, val e: FloatArray)

/**
 * Two-bone inverse kinematics in the side view: a limb of lengths [l1], [l2] from [a] towards [c].
 * [bend] (+1 or -1) chooses which way the joint folds. If [c] is out of reach the limb stops short.
 */
private fun ik(a: FloatArray, c: FloatArray, l1: Float, l2: Float, bend: Float): Ik {
    var dx = c[0] - a[0]; var dy = c[1] - a[1]; val d = hypot(dx, dy)
    val dm = min(l1 + l2 - 0.012f, max(abs(l1 - l2) + 0.02f, d))
    dx *= dm / d; dy *= dm / d
    val ang = atan2(dy, dx) + bend * acos((l1 * l1 + dm * dm - l2 * l2) / (2 * l1 * dm))
    return Ik(f(a[0] + cos(ang) * l1, a[1] + sin(ang) * l1), f(a[0] + dx, a[1] + dy))
}

/** The unit perpendicular to p→q in the side view, on the side given by [sign]. */
private fun perp(p: FloatArray, q: FloatArray, sign: Float): FloatArray {
    val dx = q[0] - p[0]; val dy = q[1] - p[1]; val l = hypot(dx, dy).let { if (it == 0f) 1f else it }
    return f(-dy / l * sign, dx / l * sign)
}

/** Builds the rider for design [o] sitting on chassis [ch]: suit, armour pieces, helmet and visor. [key] identifies it in the cache. */
private fun buildRider(ch: ChassisModel, o: Design, key: String): RiderModel {
    val b = o.slider("bulk").toFloat(); val sc = RIDER_SCALE * o.slider("height").toFloat()
    val s0 = ch.seat
    val hd = f((ch.hands[0] - s0[0]) / sc, (ch.hands[1] - s0[1]) / sc, ch.hands[2] / sc)
    val ft = f((ch.feet[0] - s0[0]) / sc, (ch.feet[1] - s0[1]) / sc, ch.feet[2] / sc)
    val lo = Parts(); val up = Parts(); val hp = Parts()
    val lines = o.part("lights") == "lines"; val dots = o.part("lights") == "dots"
    /** A dome that sits on a joint, its pole pointing along [ang]. */
    fun cap(p: Parts, kind: String, at: FloatArray, ang: Float, r: Float, scale: FloatArray = f(1, 1, 1), tiltX: Float = 0f) =
        p.add(kind, tf(Prims.sphere(r, 6, 2, 0f, PIF * 2, 0f, PIF * 0.52f).flatten(), at, f(tiltX, 0, ang - PIF / 2), scale))
    /** A plate lying on a limb between two points, lifted off it along [n]. */
    fun plate(p: Parts, kind: String, a0: FloatArray, a1: FloatArray, t0: Float, t1: Float, n: FloatArray, lift: Float, w0: Float, w1: Float, th: Float, zo: Float = 0f) {
        val a = mid(a0, a1, t0); val c = mid(a0, a1, t1)
        p.add(kind, prism(listOf(f(a[0] + n[0] * lift, a[1] + n[1] * lift, a[2] + zo, w0, th), f(c[0] + n[0] * lift, c[1] + n[1] * lift, c[2] + zo, w1, th)), 6, 4f))
    }

    // ----- pelvis and legs (fixed to the cycle) -----
    lo.add("suit", prism(listOf(f(-0.1, 0.0, 0, 0.155f * b, 0.1), f(0.08, 0.035, 0, 0.15f * b, 0.1)), 8))
    lo.add("armor", prism(listOf(f(-0.07, 0.03, 0, 0.165f * b, 0.07), f(0.06, 0.06, 0, 0.16f * b, 0.07)), 8, 3f))   // belt
    both { s ->
        val hip = f(0.02, -0.02, s * 0.1f * b); val target = f(ft[0], ft[1] + 0.09f, s * ft[2])
        val r = ik(hip, target, 0.43f, 0.42f, 1f)
        val kn = f(r.j[0], r.j[1], s * (max(0.1f * b, ft[2]) + 0.015f)); val an = f(r.e[0], r.e[1], target[2])
        lo.add("suit", prism(listOf(join(hip, 0.085f * b, 0.088f * b), join(mid(hip, kn, 0.5f), 0.075f * b, 0.08f * b), join(kn, 0.056f, 0.06f)), 8))
        lo.add("suit", prism(listOf(join(kn, 0.056f, 0.06f), join(mid(kn, an, 0.33f), 0.058f * b, 0.066f * b), join(an, 0.04f, 0.043f)), 8))
        val tn = perp(hip, kn, 1f); val sn = perp(kn, an, 1f); val heavy = o.part("legs") == "heavy"
        if (o.part("legs") != "bare") {
            plate(lo, "armor2", hip, kn, 0.18f, 0.82f, tn, 0.062f * b, 0.062f, 0.05f, if (heavy) 0.03f else 0.022f, s * 0.028f)            // thigh plate, on top and slightly outside
            plate(lo, "armor", hip, kn, 0.2f, 0.86f, tn, 0.008f, 0.02f, 0.018f, if (heavy) 0.074f else 0.064f, s * (0.074f * b + 0.004f))   // and a cuisse down the outside
            val ka = atan2((kn[1] - hip[1]) / 0.43f + (kn[1] - an[1]) / 0.42f, (kn[0] - hip[0]) / 0.43f + (kn[0] - an[0]) / 0.42f)
            cap(lo, "armor2", f(kn[0] + cos(ka) * 0.012f, kn[1] + sin(ka) * 0.012f, kn[2]), ka, if (heavy) 0.082f else 0.068f, f(1, 0.8, 1.05))
            plate(lo, "armor2", kn, an, 0.14f, 0.9f, sn, 0.04f, if (heavy) 0.056f else 0.046f, 0.034f, if (heavy) 0.03f else 0.022f)        // shin guard on the front of the shin
            plate(lo, "armor", kn, an, 0.12f, 0.8f, sn, 0.012f, 0.018f, 0.015f, if (heavy) 0.056f else 0.048f, s * 0.052f)                 // greave side
            if (heavy) plate(lo, "gun", kn, an, 0.3f, 0.7f, sn, 0.062f, 0.014f, 0.012f, 0.012f)
        }
        // boot: cuff, heel and a foot angled onto the peg
        lo.add("boot", prism(listOf(join(mid(kn, an, 0.72f), 0.05f, 0.053f), join(an, 0.048f, 0.05f)), 8))
        lo.add("boot", box(0.25f, 0.075f, 0.094f, f(an[0] + 0.07f, an[1] - 0.075f, an[2]), f(0, 0, -0.42)))
        lo.add("boot", box(0.07f, 0.07f, 0.09f, f(an[0] - 0.02f, an[1] - 0.05f, an[2]), f(0, 0, -0.42)))
        if (o.part("legs") != "bare") lo.add("armor", box(0.1f, 0.03f, 0.098f, f(an[0] + 0.125f, an[1] - 0.065f, an[2]), f(0, 0, -0.42)))
        if (lines) { plate(lo, "rglow", hip, kn, 0.2f, 0.85f, tn, 0.02f, 0.011f, 0.011f, 0.011f, s * (0.082f * b + 0.006f)); plate(lo, "rglow", kn, an, 0.15f, 0.85f, sn, 0.0f, 0.01f, 0.01f, 0.01f, s * 0.064f) }
        if (dots) { lo.add("rglow", box(0.04f, 0.04f, 0.016f, f(kn[0], kn[1], kn[2] + s * 0.066f))); lo.add("rglow", box(0.03f, 0.03f, 0.014f, f(an[0], an[1], an[2] + s * 0.052f))) }
    }

    // ----- torso and arms (these rock a little about the hips) -----
    val th = 0.44f; val tx = cos(th); val ty = sin(th); val nx = -ty; val ny = tx      // spine direction and the outward normal of the back
    /** A point [a] metres up the spine, [upOff] out from the back, [z] to the side. */
    fun tp(a: Float, upOff: Float = 0f, z: Float = 0f) = f(a * tx + upOff * nx, a * ty + upOff * ny, z)
    up.add("suit", prism(listOf(join(tp(0.02f), 0.14f * b, 0.095f), join(tp(0.2f), 0.14f * b, 0.098f), join(tp(0.37f), 0.172f * b, 0.115f), join(tp(0.5f), 0.165f * b, 0.092f)), 8))
    // head: neck craned up so the rider looks ahead
    val c = f(tp(0.5f)[0] + cos(th + 0.55f) * 0.19f, tp(0.5f)[1] + sin(th + 0.55f) * 0.19f)
    up.add("suit", prism(listOf(join(tp(0.49f, 0.01f), 0.058f, 0.058f), f(c[0] - 0.045f, c[1] - 0.06f, 0, 0.05f, 0.05f)), 8))
    up.add("armor", prism(listOf(join(tp(0.48f, 0.012f), 0.078f * b, 0.07f), join(tp(0.53f, 0.035f), 0.066f, 0.06f)), 8, 3f))   // collar
    if (o.part("chest") != "bare") {
        // cuirass: back and chest shell from the lower ribs to the shoulders, with a raised spine
        up.add("armor", prism(listOf(join(tp(0.2f, 0.006f), 0.128f * b, 0.104f), join(tp(0.36f, 0.008f), 0.184f * b, 0.126f), join(tp(0.5f, 0.006f), 0.178f * b, 0.1f)), 8, 3f))
        up.add("gun", prism(listOf(join(tp(0.2f, 0.108f), 0.03f, 0.012f), join(tp(0.47f, 0.118f), 0.04f, 0.014f)), 4, 4f))
        when (o.part("chest")) {
            "plate" -> up.add("rglow", prism(listOf(join(tp(0.24f, 0.124f), 0.012f, 0.008f), join(tp(0.44f, 0.134f), 0.012f, 0.008f)), 4))
            "core" -> up.add("rglow", tf(Prims.cylinder(0.04f, 0.04f, 0.016f, 8), tp(0.39f, 0.134f), f(0, 0, th)))
            "vee" -> both { s -> up.add("rglow", box(0.13f, 0.016f, 0.022f, tp(0.37f, 0.134f, s * 0.04f), f(0, s * 0.5f, th))) }
        }
    }
    both { s ->
        val sh = tp(0.5f, 0.0f, s * 0.19f * b); val wTarget = f(hd[0], hd[1], s * hd[2])
        val r = ik(sh, wTarget, 0.3f, 0.27f, -1f)
        val el = f(r.j[0], r.j[1], s * (max(0.19f * b, hd[2]) + 0.055f)); val wr = f(r.e[0], r.e[1], wTarget[2])
        up.add("suit", prism(listOf(join(sh, 0.056f * b, 0.056f * b), join(el, 0.042f, 0.043f)), 8))
        up.add("suit", prism(listOf(join(el, 0.042f, 0.043f), join(mid(el, wr, 0.35f), 0.044f * b, 0.046f * b), join(wr, 0.032f, 0.033f)), 8))
        val fd = f((wr[0] - el[0]) / 0.27f, (wr[1] - el[1]) / 0.27f); val an = perp(el, wr, 1f)
        up.add("boot", box(0.095f, 0.07f, 0.085f, f(wr[0] + fd[0] * 0.045f, wr[1] + fd[1] * 0.045f, wr[2]), f(0, 0, atan2(fd[1], fd[0]))))   // glove
        // pauldron: a dome over the shoulder joint, tipped outward
        val pk = if (o.part("shoulders") == "heavy") 1.32f else 1f
        val pp = f(sh[0] - tx * 0.005f, sh[1] + 0.012f, sh[2] + s * 0.012f)
        if (o.part("shoulders") != "none") {
            plate(up, "armor", sh, el, 0.22f, 0.6f, f(nx, ny), 0.01f, 0.016f, 0.014f, 0.046f, s * (0.05f * b + 0.004f))
            cap(up, "armor2", pp, th + PIF / 2 - 0.25f, 0.082f * pk * sqrt(b), f(1.2, 0.82, 1.08), s * 0.5f)
        }
        when (o.part("shoulders")) {
            "heavy" -> { plate(up, "armor2", sh, el, 0.3f, 0.62f, f(nx, ny), 0.05f, 0.05f, 0.044f, 0.02f, s * 0.03f); up.add("rglow", box(0.11f, 0.012f, 0.014f, f(pp[0], pp[1] + 0.03f, pp[2] + s * 0.092f), f(s * 0.5f, 0, th))) }
            "spikes" -> up.add("armor", tf(Prims.cone(0.026f, 0.12f, 4), f(pp[0] - 0.02f, pp[1] + 0.095f, pp[2] + s * 0.05f), f(s * 0.6f, 0, th - 0.1f)))
            "fins" -> up.add("armor", box(0.17f, 0.11f, 0.012f, f(pp[0] - 0.05f, pp[1] + 0.09f, pp[2] + s * 0.06f), f(s * 0.5f, 0, th)))
        }
        when (o.part("arms")) {
            "guards" -> {
                plate(up, "armor2", el, wr, 0.12f, 0.88f, an, 0.03f, 0.04f, 0.032f, 0.02f, s * 0.012f)
                plate(up, "armor", el, wr, 0.14f, 0.86f, an, 0.006f, 0.016f, 0.014f, 0.04f, s * 0.04f)
                cap(up, "armor2", f(el[0], el[1], el[2] + s * 0.012f), atan2(an[1], an[0]) + PIF, 0.05f, f(1, 0.7, 1))
            }
            "gauntlets" -> {
                up.add("armor", prism(listOf(join(mid(el, wr, 0.18f), 0.062f, 0.064f), join(mid(el, wr, 0.9f), 0.047f, 0.049f)), 8, 3f))
                up.add("rglow", prism(listOf(join(mid(el, wr, 0.6f), 0.056f, 0.058f), join(mid(el, wr, 0.66f), 0.054f, 0.056f)), 8, 3f))
                up.add("armor", box(0.07f, 0.03f, 0.09f, f(wr[0] + fd[0] * 0.05f + an[0] * 0.04f, wr[1] + fd[1] * 0.05f + an[1] * 0.04f, wr[2]), f(0, 0, atan2(fd[1], fd[0]))))
            }
        }
        if (lines) { plate(up, "rglow", sh, el, 0.2f, 0.9f, f(0, 0), 0f, 0.01f, 0.01f, 0.01f, s * (0.05f * b + 0.006f)); plate(up, "rglow", el, wr, 0.1f, 0.85f, f(0, 0), 0f, 0.009f, 0.009f, 0.009f, s * 0.047f) }
        if (dots) { up.add("rglow", box(0.035f, 0.035f, 0.014f, f(el[0], el[1], el[2] + s * 0.05f))); up.add("rglow", box(0.04f, 0.014f, 0.04f, f(pp[0], pp[1] + 0.07f * pk, pp[2] + s * 0.03f), f(s * 0.5f, 0, th))) }
    }
    when (o.part("back")) {
        "pack" -> { up.add("gun", box(0.2f, 0.07f, 0.17f * b, tp(0.36f, 0.158f), f(0, 0, th))); up.add("rglow", box(0.13f, 0.01f, 0.028f, tp(0.36f, 0.196f), f(0, 0, th))); both { s -> up.add("rglow", box(0.09f, 0.03f, 0.01f, tp(0.36f, 0.158f, s * 0.088f * b), f(0, 0, th))) } }
        "spines" -> for (i in 0 until 4) up.add("armor", tf(Prims.cone(0.024f, 0.1f - i * 0.01f, 4), tp(0.2f + i * 0.09f, 0.165f), f(0, 0, th + 0.45f)))
        "tanks" -> both { s -> up.add("gun", prism(listOf(join(tp(0.18f, 0.15f, s * 0.055f), 0.036f, 0.036f), join(tp(0.46f, 0.155f, s * 0.055f), 0.036f, 0.036f)), 8)); up.add("rglow", box(0.022f, 0.078f, 0.078f, tp(0.32f, 0.152f, s * 0.055f), f(0, 0, th))) }
        "antenna" -> { val p = tp(0.44f, 0.13f, 0.08f); up.add("gun", rod(p, f(p[0] - 0.16f, p[1] + 0.34f, 0.1f), 0.006f, 4)); up.add("rglow", box(0.022f, 0.022f, 0.022f, f(p[0] - 0.16f, p[1] + 0.35f, 0.1f))); up.add("gun", box(0.045f, 0.03f, 0.04f, p, f(0, 0, th))) }
    }
    buildHelmet(hp, o)

    val headPos = f(c[0], c[1], 0)
    fun scaled(m: ModelMesh, scale: Float, rotZ: Float, dx: Float, dy: Float): ModelMesh {
        fun tr(md: MeshData?): MeshData? = md?.let { val g = Geo(it.pos, it.nrm); g.scale(scale, scale, scale); if (rotZ != 0f) g.rotateZ(rotZ); g.scale(sc, sc, sc); g.translate(dx, dy, 0f); MeshData(g.pos, g.nrm, it.slot) }
        val ol = m.outline?.let { og -> val g = Geo(og.pos, og.nrm); g.scale(scale, scale, scale); if (rotZ != 0f) g.rotateZ(rotZ); g.scale(sc, sc, sc); g.translate(dx, dy, 0f); IndexedGeo(g.pos, g.nrm, og.idx) }
        return ModelMesh(tr(m.lit), tr(m.unlit), tr(m.holo), ol)
    }
    return RiderModel(key, sc,
        lower = scaled(lo.merged(), 1f, 0f, s0[0], s0[1]),
        upper = scaled(up.merged(), 1f, 0f, 0f, 0f),
        head = scaled(hp.merged(), 0.79f, 0.06f, 0f, 0f),
        headPos = headPos)
}

/**
 * The helmet: one smooth, sleek full-face shell, a little longer and taller than it is wide, with
 * the face shield set flush into it, plus the chosen helmet's crest, fins or other detail.
 */
private fun buildHelmet(hp: Parts, o: Design) {
    // stations back to front: [x, centre y, half-width, height above centre, depth below centre]
    val hr = listOf(f(-0.186, 0.004, 0.006, 0.006, 0.006), f(-0.18, 0.004, 0.062, 0.08, 0.074), f(-0.152, 0.003, 0.11, 0.126, 0.11), f(-0.09, 0.0, 0.137, 0.158, 0.135), f(0.0, 0.0, 0.146, 0.17, 0.148),
        f(0.08, -0.002, 0.142, 0.158, 0.15), f(0.135, -0.008, 0.126, 0.128, 0.146), f(0.171, -0.02, 0.1, 0.082, 0.132), f(0.191, -0.042, 0.064, 0.036, 0.104), f(0.198, -0.06, 0.005, 0.005, 0.006))
    val hn = hr.size - 1; val hpw = 2 / 2.25f
    // x runs straight between stations; the section sizes follow a smooth curve through them
    fun hring(u: Float): FloatArray {
        val fi = u.coerceIn(0f, 1f) * hn; val i = min(hn - 1, floor(fi).toInt()); val t = fi - i; val a = hr[i]; val b = hr[i + 1]
        if (i < 2 || i > hn - 3) return FloatArray(5) { k -> a[k] + (b[k] - a[k]) * t }
        val z = hr[i - 1]; val c = hr[i + 2]; val t2 = t * t; val t3 = t2 * t
        return FloatArray(5) { k -> if (k == 0) a[k] + (b[k] - a[k]) * t else 0.5f * (2 * a[k] + (b[k] - z[k]) * t + (2 * z[k] - 5 * a[k] + 4 * b[k] - c[k]) * t2 + (3 * a[k] - z[k] - 3 * b[k] + c[k]) * t3) }
    }
    fun uAt(x: Float): Float { for (i in 0 until hn) if (x <= hr[i + 1][0]) return (i + (x - hr[i][0]) / (hr[i + 1][0] - hr[i][0])) / hn; return 1f }
    // a point on the shell: u runs back to front, a is the angle round the section (0 at the side, half pi on top)
    fun hp0(u: Float, a: Float): FloatArray { val r = hring(u); val cc = cos(a); val sn = sin(a); return f(r[0], r[1] + sp(sn, hpw) * (if (sn > 0) r[3] else r[4]), sp(cc, hpw) * r[2]) }
    // the same, lifted [e] off the surface along its normal, on side [sd]
    fun hpt(u: Float, a: Float, sd: Float = 1f, e: Float = 0f): FloatArray {
        val q = hp0(u, a)
        if (e != 0f) {
            val p1 = hp0(min(1f, u + 0.02f), a); val p2 = hp0(max(0f, u - 0.02f), a); val p3 = hp0(u, a + 0.06f); val p4 = hp0(u, a - 0.06f)
            val dux = p1[0] - p2[0]; val duy = p1[1] - p2[1]; val duz = p1[2] - p2[2]
            val dax = p3[0] - p4[0]; val day = p3[1] - p4[1]; val daz = p3[2] - p4[2]
            var nxx = duy * daz - duz * day; var nyy = duz * dax - dux * daz; var nzz = dux * day - duy * dax
            val l2 = nxx * nxx + nyy * nyy + nzz * nzz
            if (l2 > 1e-12f) {
                val l = sqrt(l2); nxx /= l; nyy /= l; nzz /= l
                if (nxx * q[0] + nyy * q[1] + nzz * q[2] < 0) { nxx = -nxx; nyy = -nyy; nzz = -nzz }
                q[0] += nxx * e; q[1] += nyy * e; q[2] += nzz * e
            }
        }
        return f(q[0], q[1], sd * q[2])
    }
    // the angle at which a section reaches height y; sections that stop short of it give the top, so bands close over the face
    fun aAt(u: Float, y: Float): Float {
        val r = hring(u); val d = y - r[1]
        return if (d >= 0) (if (d >= r[3]) PIF / 2 else asin((d / r[3]).pow(1 / hpw))) else (if (-d >= r[4]) -PIF / 2 else -asin((-d / r[4]).pow(1 / hpw)))
    }
    fun grid(rows: List<List<FloatArray>>, flip: Boolean): Geo {
        val pos = ArrayList<Float>(); val idx = ArrayList<Int>(); val n = rows[0].size
        for (r in rows) for (q in r) { pos += q[0]; pos += q[1]; pos += q[2] }
        for (i in 0 until rows.size - 1) for (j in 0 until n - 1) {
            val a = i * n + j; val bb = a + n; val cc = a + 1; val d = bb + 1
            if (flip) { idx += a; idx += cc; idx += bb; idx += bb; idx += cc; idx += d } else { idx += a; idx += bb; idx += cc; idx += bb; idx += d; idx += cc }
        }
        // weld seam vertices so the shell shades smoothly all the way round
        val flat = Geo.expand(pos.toFloatArray(), FloatArray(pos.size), idx.toIntArray())
        val w = IndexedGeo.weld(flat, 1e-5f)
        return Geo.expand(w.pos, w.nrm, w.idx)
    }
    // a panel on the shell between two lines round the section, from x0 to x1, on one side (sd) or across the middle (0)
    fun panel(kind: String, x0: Float, x1: Float, lo: (Float) -> Float, hi: (Float) -> Float, e: Float, sd: Float = 0f, nu: Int = 7, na: Int = 4) {
        val rows = (0..nu).map { i ->
            val u = uAt(x0 + (x1 - x0) * i / nu); val a0 = lo(u); val a1 = hi(u)
            (0..na).map { j -> hpt(u, a0 + (a1 - a0) * j / na, if (sd == 0f) 1f else sd, e) }
        }
        hp.add(kind, grid(rows, sd < 0))
    }
    fun sm(t: Float): Float { val c = t.coerceIn(0f, 1f); return c * c * (3 - 2 * c) }
    // a band between two heights (fixed, or depending on x), wrapping both sides and closing across the face
    fun band(kind: String, x0: Float, x1: Float, y0: (Float) -> Float, y1: (Float) -> Float, e: Float) =
        both { s -> panel(kind, x0, x1, { u -> aAt(u, y0(hring(u)[0])) }, { u -> aAt(u, y1(hring(u)[0])) }, e, s, 12, 5) }
    fun band(kind: String, x0: Float, x1: Float, y0: Float, y1: Float, e: Float) = band(kind, x0, x1, { y0 }, { y1 }, e)
    fun stripH(kind: String, x0: Float, x1: Float, hw: Float, e: Float) = panel(kind, x0, x1, { PIF / 2 - hw }, { PIF / 2 + hw }, e, 0f, 8, 2)

    run {
        val na = 20; val nu = hn * 4
        hp.add("helm", grid((0..nu).map { i -> (0..na).map { j -> hpt(i.toFloat() / nu, j.toFloat() / na * PIF * 2) } }, false))
    }
    hp.add("suit", tf(Prims.cylinder(0.09f, 0.082f, 0.07f, 12), f(-0.03, -0.158, 0), f(0, 0, 0.1), f(1.15, 1, 0.95)))   // neck seal
    band("suit", -0.17f, 0.197f, -0.2f, -0.118f, 0.002f)                                                                 // dark rim round the base of the shell
    // the face shield, flush with the shell: full height across the face, sweeping back to a point at each temple
    val full = o.part("visorShape") == "full"; val gx = -0.085f
    val g0 = { x: Float -> 0.024f + ((if (full) -0.112f else -0.064f) - 0.024f) * sm((x - gx) / 0.19f) }
    val g1 = { x: Float -> 0.046f + (0.092f - 0.046f) * sm((x - gx) / 0.14f) }
    band("glass", gx, 0.197f, g0, g1, 0.003f)
    when (o.part("visorShape")) {
        "slit" -> band("visor", gx + 0.03f, 0.197f, 0.028f, 0.042f, 0.006f)
        "tee" -> { band("visor", gx + 0.03f, 0.197f, 0.028f, 0.042f, 0.006f); stripH("visor", 0.176f, 0.196f, 0.26f, 0.007f) }
        "eyes" -> band("visor", 0.07f, 0.152f, 0.004f, 0.04f, 0.006f)
        else -> band("visor", gx + 0.035f, 0.197f, { x -> g0(x) + 0.016f }, { x -> g1(x) - 0.014f }, 0.006f)
    }
    both { s -> panel("rglow", -0.168f, -0.05f, { u -> aAt(u, -0.036f) }, { u -> aAt(u, -0.024f) }, 0.005f, s, 5, 1) }   // a line of light low behind each temple
    when (o.helmet) {
        "visor" -> hp.add("armor2", prism(listOf(f(0.1, 0.146, 0, 0.004, 0.004), f(0.01, 0.184, 0, 0.009, 0.014), f(-0.1, 0.176, 0, 0.009, 0.02), f(-0.2, 0.09, 0, 0.004, 0.005)), 4, 4f))   // a low blade over the crown
        "crest" -> for (i in 0 until 3) hp.add("armor2", prism(listOf(f(0.02f - i * 0.085f, 0.13, 0, 0.012, 0.03), f(-0.035f - i * 0.085f, 0.215f - i * 0.02f, 0, 0.01, 0.022), f(-0.1f - i * 0.085f, 0.16f - i * 0.03f, 0, 0.006, 0.008)), 4, 4f))
        "hood" -> { band("suit", -0.186f, 0.02f, -0.2f, 0.3f, 0.012f); hp.add("suit", prism(listOf(f(-0.13, 0.03, 0, 0.1, 0.11), f(-0.27, -0.04, 0, 0.012, 0.016)), 6, 3f)) }
        "horns" -> both { s -> hp.add("armor2", prism(listOf(f(0.03, 0.085, s * 0.118f, 0.026, 0.03), f(-0.1, 0.165, s * 0.15f, 0.018, 0.02), f(-0.25, 0.2, s * 0.165f, 0.004, 0.004)), 4, 4f)) }
        "halo" -> hp.add("rglow", tf(Prims.torus(0.135f, 0.011f, 4, 8), f(-0.07, 0.215, 0), f(PIF / 2, 0.12, 0)))
        "blade" -> { hp.add("armor2", prism(listOf(f(0.08, 0.15, 0, 0.01, 0.02), f(-0.05, 0.205, 0, 0.01, 0.036), f(-0.18, 0.15, 0, 0.008, 0.03)), 4, 4f)); hp.add("rglow", prism(listOf(f(0.05, 0.19, 0, 0.012, 0.006), f(-0.05, 0.243, 0, 0.012, 0.006), f(-0.17, 0.185, 0, 0.01, 0.005)), 4, 4f)) }
        "jaw" -> band("armor2", -0.02f, 0.191f, -0.2f, -0.045f, 0.02f)
        "wings" -> both { s ->
            hp.add("armor2", prism(listOf(f(0.0, 0.03, s * 0.148f, 0.012, 0.04), f(-0.14, 0.085, s * 0.175f, 0.01, 0.04), f(-0.3, 0.15, s * 0.19f, 0.006, 0.01)), 4, 4f))
            hp.add("rglow", prism(listOf(f(-0.02, 0.07, s * 0.158f, 0.012, 0.007), f(-0.14, 0.126, s * 0.183f, 0.01, 0.007), f(-0.27, 0.165, s * 0.194f, 0.006, 0.005)), 4, 4f))
        }
        "aerial" -> { hp.add("gun", rod(f(-0.06, 0.05, 0.14), f(-0.15, 0.4, 0.16), 0.007f, 4)); hp.add("rglow", box(0.028f, 0.028f, 0.028f, f(-0.15, 0.41, 0.16))) }
        "sensor" -> { hp.add("gun", tf(Prims.cylinder(0.045f, 0.058f, 0.03f, 6), f(-0.05, 0.168, 0))); hp.add("rglow", tf(Prims.cylinder(0.03f, 0.03f, 0.014f, 6), f(-0.05, 0.186, 0))) }
    }
}
