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
    val sc = RIDER_SCALE * o.slider("height").toFloat(); val seat = ch.seat
    // where the hands and feet go, from the seat, at the rider's own scale
    val hands = f((ch.hands[0] - seat[0]) / sc, (ch.hands[1] - seat[1]) / sc, ch.hands[2] / sc)
    val feet = f((ch.feet[0] - seat[0]) / sc, (ch.feet[1] - seat[1]) / sc, ch.feet[2] / sc)
    val body = RiderBody(o)
    body.pelvis()
    both { s -> body.leg(s, feet) }
    body.torso()
    both { s -> body.arm(s, hands) }
    body.back()
    val head = Parts(); buildHelmet(head, o)
    return RiderModel(key, sc,
        lower = body.lower.merged().scaled(sc, seat[0], seat[1]),
        upper = body.upper.merged().scaled(sc),
        head = head.merged().scaled(sc, size = 0.79f, tilt = 0.06f),
        headPos = f(body.head[0], body.head[1], 0))
}

/** This mesh made [size] times as big and tilted by [tilt] radians, then scaled by [sc] and moved to ([dx], [dy]). */
private fun ModelMesh.scaled(sc: Float, dx: Float = 0f, dy: Float = 0f, size: Float = 1f, tilt: Float = 0f): ModelMesh {
    fun fit(g: Geo) = g.apply {
        scale(size, size, size)
        if (tilt != 0f) rotateZ(tilt)
        scale(sc, sc, sc)
        translate(dx, dy, 0f)
    }
    fun fit(m: MeshData?) = m?.let { val g = fit(Geo(it.pos, it.nrm)); MeshData(g.pos, g.nrm, it.slot) }
    return ModelMesh(fit(lit), fit(unlit), fit(holo), outline?.let { val g = fit(Geo(it.pos, it.nrm)); IndexedGeo(g.pos, g.nrm, it.idx) })
}

/**
 * The rider's body for design [o], in metres from the hips: [lower] is fixed to the cycle, [upper] rocks a
 * little about the hips.
 */
private class RiderBody(private val o: Design) {
    val lower = Parts()
    val upper = Parts()
    /** How broad the rider is. */
    private val b = o.slider("bulk").toFloat()
    private val lines = o.part("lights") == "lines"
    private val dots = o.part("lights") == "dots"

    // the spine's angle and direction, and the outward normal of the back
    private val th = 0.44f
    private val tx = cos(th); private val ty = sin(th)
    private val nx = -ty; private val ny = tx

    /** A point [a] metres up the spine, [out] from the back, [z] to the side. */
    private fun tp(a: Float, out: Float = 0f, z: Float = 0f) = f(a * tx + out * nx, a * ty + out * ny, z)

    /** Where the head goes: on a neck craned up so the rider looks ahead. */
    val head = f(tp(0.5f)[0] + cos(th + 0.55f) * 0.19f, tp(0.5f)[1] + sin(th + 0.55f) * 0.19f)

    /** A dome that sits on a joint, its pole pointing along [ang]. */
    private fun cap(p: Parts, kind: String, at: FloatArray, ang: Float, r: Float, scale: FloatArray, tiltX: Float = 0f) =
        p.add(kind, tf(Prims.sphere(r, 6, 2, 0f, PIF * 2, 0f, PIF * 0.52f).flatten(), at, f(tiltX, 0, ang - PIF / 2), scale))

    /**
     * A plate lying on a limb, from [t0] to [t1] of the way along [a0] to [a1], lifted [lift] off it along [n].
     * Its half-width goes from [w0] to [w1], it's [th] thick, and [zo] shifts it sideways.
     */
    private fun plate(p: Parts, kind: String, a0: FloatArray, a1: FloatArray, t0: Float, t1: Float, n: FloatArray, lift: Float, w0: Float, w1: Float, th: Float, zo: Float = 0f) {
        val a = mid(a0, a1, t0); val c = mid(a0, a1, t1)
        fun end(q: FloatArray, w: Float) = f(q[0] + n[0] * lift, q[1] + n[1] * lift, q[2] + zo, w, th)
        p.add(kind, prism(listOf(end(a, w0), end(c, w1)), 6, 4f))
    }

    // ----- pelvis and legs -----

    fun pelvis() {
        lower.add("suit", prism(listOf(f(-0.1, 0.0, 0, 0.155f * b, 0.1), f(0.08, 0.035, 0, 0.15f * b, 0.1)), 8))
        lower.add("armor", prism(listOf(f(-0.07, 0.03, 0, 0.165f * b, 0.07), f(0.06, 0.06, 0, 0.16f * b, 0.07)), 8, 3f))   // belt
    }

    /** The leg on side [s], its foot on the peg at [ft]. */
    fun leg(s: Float, ft: FloatArray) {
        val p = lower
        val hip = f(0.02, -0.02, s * 0.1f * b); val target = f(ft[0], ft[1] + 0.09f, s * ft[2])
        val r = ik(hip, target, 0.43f, 0.42f, 1f)
        val kn = f(r.j[0], r.j[1], s * (max(0.1f * b, ft[2]) + 0.015f)); val an = f(r.e[0], r.e[1], target[2])
        p.add("suit", prism(listOf(join(hip, 0.085f * b, 0.088f * b), join(mid(hip, kn, 0.5f), 0.075f * b, 0.08f * b), join(kn, 0.056f, 0.06f)), 8))
        p.add("suit", prism(listOf(join(kn, 0.056f, 0.06f), join(mid(kn, an, 0.33f), 0.058f * b, 0.066f * b), join(an, 0.04f, 0.043f)), 8))
        // the fronts of the thigh and the shin
        val tn = perp(hip, kn, 1f); val sn = perp(kn, an, 1f)
        val armoured = o.part("legs") != "bare"
        if (armoured) legArmour(s, hip, kn, an, tn, sn, heavy = o.part("legs") == "heavy")
        // boot: cuff, heel and a foot angled onto the peg
        val tilt = f(0, 0, -0.42)
        p.add("boot", prism(listOf(join(mid(kn, an, 0.72f), 0.05f, 0.053f), join(an, 0.048f, 0.05f)), 8))
        p.add("boot", box(0.25f, 0.075f, 0.094f, f(an[0] + 0.07f, an[1] - 0.075f, an[2]), tilt))
        p.add("boot", box(0.07f, 0.07f, 0.09f, f(an[0] - 0.02f, an[1] - 0.05f, an[2]), tilt))
        if (armoured) p.add("armor", box(0.1f, 0.03f, 0.098f, f(an[0] + 0.125f, an[1] - 0.065f, an[2]), tilt))
        if (lines) {
            plate(p, "rglow", hip, kn, 0.2f, 0.85f, tn, 0.02f, 0.011f, 0.011f, 0.011f, s * (0.082f * b + 0.006f))
            plate(p, "rglow", kn, an, 0.15f, 0.85f, sn, 0.0f, 0.01f, 0.01f, 0.01f, s * 0.064f)
        }
        if (dots) {
            p.add("rglow", box(0.04f, 0.04f, 0.016f, f(kn[0], kn[1], kn[2] + s * 0.066f)))
            p.add("rglow", box(0.03f, 0.03f, 0.014f, f(an[0], an[1], an[2] + s * 0.052f)))
        }
    }

    /** Armour for the leg on side [s] with its joints at [hip], [kn] and [an]; [tn] and [sn] point out of the thigh and shin. */
    private fun legArmour(s: Float, hip: FloatArray, kn: FloatArray, an: FloatArray, tn: FloatArray, sn: FloatArray, heavy: Boolean) {
        val p = lower
        // thigh plate, on top and slightly outside, and a cuisse down the outside
        plate(p, "armor2", hip, kn, 0.18f, 0.82f, tn, 0.062f * b, 0.062f, 0.05f, if (heavy) 0.03f else 0.022f, s * 0.028f)
        plate(p, "armor", hip, kn, 0.2f, 0.86f, tn, 0.008f, 0.02f, 0.018f, if (heavy) 0.074f else 0.064f, s * (0.074f * b + 0.004f))
        // knee cap, pointing halfway between the thigh and the shin
        val ka = atan2((kn[1] - hip[1]) / 0.43f + (kn[1] - an[1]) / 0.42f, (kn[0] - hip[0]) / 0.43f + (kn[0] - an[0]) / 0.42f)
        cap(p, "armor2", f(kn[0] + cos(ka) * 0.012f, kn[1] + sin(ka) * 0.012f, kn[2]), ka, if (heavy) 0.082f else 0.068f, f(1, 0.8, 1.05))
        // shin guard on the front of the shin, and a greave down its side
        plate(p, "armor2", kn, an, 0.14f, 0.9f, sn, 0.04f, if (heavy) 0.056f else 0.046f, 0.034f, if (heavy) 0.03f else 0.022f)
        plate(p, "armor", kn, an, 0.12f, 0.8f, sn, 0.012f, 0.018f, 0.015f, if (heavy) 0.056f else 0.048f, s * 0.052f)
        if (heavy) plate(p, "gun", kn, an, 0.3f, 0.7f, sn, 0.062f, 0.014f, 0.012f, 0.012f)
    }

    // ----- torso and arms -----

    fun torso() {
        val p = upper
        p.add("suit", prism(listOf(
            join(tp(0.02f), 0.14f * b, 0.095f), join(tp(0.2f), 0.14f * b, 0.098f), join(tp(0.37f), 0.172f * b, 0.115f),
            join(tp(0.5f), 0.165f * b, 0.092f),
        ), 8))
        p.add("suit", prism(listOf(join(tp(0.49f, 0.01f), 0.058f, 0.058f), f(head[0] - 0.045f, head[1] - 0.06f, 0, 0.05f, 0.05f)), 8))   // neck
        p.add("armor", prism(listOf(join(tp(0.48f, 0.012f), 0.078f * b, 0.07f), join(tp(0.53f, 0.035f), 0.066f, 0.06f)), 8, 3f))         // collar
        if (o.part("chest") == "bare") return
        // cuirass: back and chest shell from the lower ribs to the shoulders, with a raised spine
        p.add("armor", prism(listOf(join(tp(0.2f, 0.006f), 0.128f * b, 0.104f), join(tp(0.36f, 0.008f), 0.184f * b, 0.126f), join(tp(0.5f, 0.006f), 0.178f * b, 0.1f)), 8, 3f))
        p.add("gun", prism(listOf(join(tp(0.2f, 0.108f), 0.03f, 0.012f), join(tp(0.47f, 0.118f), 0.04f, 0.014f)), 4, 4f))
        when (o.part("chest")) {
            "plate" -> p.add("rglow", prism(listOf(join(tp(0.24f, 0.124f), 0.012f, 0.008f), join(tp(0.44f, 0.134f), 0.012f, 0.008f)), 4))
            "core" -> p.add("rglow", tf(Prims.cylinder(0.04f, 0.04f, 0.016f, 8), tp(0.39f, 0.134f), f(0, 0, th)))
            "vee" -> both { s -> p.add("rglow", box(0.13f, 0.016f, 0.022f, tp(0.37f, 0.134f, s * 0.04f), f(0, s * 0.5f, th))) }
        }
    }

    /** The arm on side [s], its hand on the grip at [hd]. */
    fun arm(s: Float, hd: FloatArray) {
        val p = upper
        val sh = tp(0.5f, 0.0f, s * 0.19f * b); val target = f(hd[0], hd[1], s * hd[2])
        val r = ik(sh, target, 0.3f, 0.27f, -1f)
        val el = f(r.j[0], r.j[1], s * (max(0.19f * b, hd[2]) + 0.055f)); val wr = f(r.e[0], r.e[1], target[2])
        p.add("suit", prism(listOf(join(sh, 0.056f * b, 0.056f * b), join(el, 0.042f, 0.043f)), 8))
        p.add("suit", prism(listOf(join(el, 0.042f, 0.043f), join(mid(el, wr, 0.35f), 0.044f * b, 0.046f * b), join(wr, 0.032f, 0.033f)), 8))
        val fd = f((wr[0] - el[0]) / 0.27f, (wr[1] - el[1]) / 0.27f)   // along the forearm
        p.add("boot", box(0.095f, 0.07f, 0.085f, f(wr[0] + fd[0] * 0.045f, wr[1] + fd[1] * 0.045f, wr[2]), f(0, 0, atan2(fd[1], fd[0]))))   // glove
        val pk = if (o.part("shoulders") == "heavy") 1.32f else 1f
        val pp = f(sh[0] - tx * 0.005f, sh[1] + 0.012f, sh[2] + s * 0.012f)
        shoulder(s, sh, el, pp, pk)
        forearm(s, el, wr, fd)
        if (lines) {
            plate(p, "rglow", sh, el, 0.2f, 0.9f, f(0, 0), 0f, 0.01f, 0.01f, 0.01f, s * (0.05f * b + 0.006f))
            plate(p, "rglow", el, wr, 0.1f, 0.85f, f(0, 0), 0f, 0.009f, 0.009f, 0.009f, s * 0.047f)
        }
        if (dots) {
            p.add("rglow", box(0.035f, 0.035f, 0.014f, f(el[0], el[1], el[2] + s * 0.05f)))
            p.add("rglow", box(0.04f, 0.014f, 0.04f, f(pp[0], pp[1] + 0.07f * pk, pp[2] + s * 0.03f), f(s * 0.5f, 0, th)))
        }
    }

    /** The pauldron on side [s]: a dome over the shoulder joint at [pp], [pk] times the usual size and tipped outward, and its trim. */
    private fun shoulder(s: Float, sh: FloatArray, el: FloatArray, pp: FloatArray, pk: Float) {
        val p = upper; val back = f(nx, ny)
        if (o.part("shoulders") != "none") {
            plate(p, "armor", sh, el, 0.22f, 0.6f, back, 0.01f, 0.016f, 0.014f, 0.046f, s * (0.05f * b + 0.004f))
            cap(p, "armor2", pp, th + PIF / 2 - 0.25f, 0.082f * pk * sqrt(b), f(1.2, 0.82, 1.08), s * 0.5f)
        }
        when (o.part("shoulders")) {
            "heavy" -> {
                plate(p, "armor2", sh, el, 0.3f, 0.62f, back, 0.05f, 0.05f, 0.044f, 0.02f, s * 0.03f)
                p.add("rglow", box(0.11f, 0.012f, 0.014f, f(pp[0], pp[1] + 0.03f, pp[2] + s * 0.092f), f(s * 0.5f, 0, th)))
            }
            "spikes" -> p.add("armor", tf(Prims.cone(0.026f, 0.12f, 4), f(pp[0] - 0.02f, pp[1] + 0.095f, pp[2] + s * 0.05f), f(s * 0.6f, 0, th - 0.1f)))
            "fins" -> p.add("armor", box(0.17f, 0.11f, 0.012f, f(pp[0] - 0.05f, pp[1] + 0.09f, pp[2] + s * 0.06f), f(s * 0.5f, 0, th)))
        }
    }

    /** Armour for the forearm from [el] to [wr] on side [s]; [fd] points along it. */
    private fun forearm(s: Float, el: FloatArray, wr: FloatArray, fd: FloatArray) {
        val p = upper; val an = perp(el, wr, 1f)
        when (o.part("arms")) {
            "guards" -> {
                plate(p, "armor2", el, wr, 0.12f, 0.88f, an, 0.03f, 0.04f, 0.032f, 0.02f, s * 0.012f)
                plate(p, "armor", el, wr, 0.14f, 0.86f, an, 0.006f, 0.016f, 0.014f, 0.04f, s * 0.04f)
                cap(p, "armor2", f(el[0], el[1], el[2] + s * 0.012f), atan2(an[1], an[0]) + PIF, 0.05f, f(1, 0.7, 1))
            }
            "gauntlets" -> {
                p.add("armor", prism(listOf(join(mid(el, wr, 0.18f), 0.062f, 0.064f), join(mid(el, wr, 0.9f), 0.047f, 0.049f)), 8, 3f))
                p.add("rglow", prism(listOf(join(mid(el, wr, 0.6f), 0.056f, 0.058f), join(mid(el, wr, 0.66f), 0.054f, 0.056f)), 8, 3f))
                val hand = f(wr[0] + fd[0] * 0.05f + an[0] * 0.04f, wr[1] + fd[1] * 0.05f + an[1] * 0.04f, wr[2])
                p.add("armor", box(0.07f, 0.03f, 0.09f, hand, f(0, 0, atan2(fd[1], fd[0]))))
            }
        }
    }

    /** What the rider wears on their back. */
    fun back() {
        val p = upper; val along = f(0, 0, th)
        when (o.part("back")) {
            "pack" -> {
                p.add("gun", box(0.2f, 0.07f, 0.17f * b, tp(0.36f, 0.158f), along))
                p.add("rglow", box(0.13f, 0.01f, 0.028f, tp(0.36f, 0.196f), along))
                both { s -> p.add("rglow", box(0.09f, 0.03f, 0.01f, tp(0.36f, 0.158f, s * 0.088f * b), along)) }
            }
            "spines" -> for (i in 0 until 4) p.add("armor", tf(Prims.cone(0.024f, 0.1f - i * 0.01f, 4), tp(0.2f + i * 0.09f, 0.165f), f(0, 0, th + 0.45f)))
            "tanks" -> both { s ->
                p.add("gun", prism(listOf(join(tp(0.18f, 0.15f, s * 0.055f), 0.036f, 0.036f), join(tp(0.46f, 0.155f, s * 0.055f), 0.036f, 0.036f)), 8))
                p.add("rglow", box(0.022f, 0.078f, 0.078f, tp(0.32f, 0.152f, s * 0.055f), along))
            }
            "antenna" -> {
                val base = tp(0.44f, 0.13f, 0.08f)
                p.add("gun", rod(base, f(base[0] - 0.16f, base[1] + 0.34f, 0.1f), 0.006f, 4))
                p.add("rglow", box(0.022f, 0.022f, 0.022f, f(base[0] - 0.16f, base[1] + 0.35f, 0.1f)))
                p.add("gun", box(0.045f, 0.03f, 0.04f, base, along))
            }
        }
    }
}

/**
 * The helmet's shell: one smooth, sleek full-face shape, a little longer and taller than it is wide. Panels
 * and bands are laid on it by place: u runs back to front (0 to 1), and an angle goes round the section there
 * (0 at the side, half pi on top).
 */
private class HelmetShell(private val p: Parts) {
    /** Stations back to front: x, centre y, half-width, height above centre, depth below centre. */
    private val st = listOf(
        f(-0.186, 0.004, 0.006, 0.006, 0.006), f(-0.18, 0.004, 0.062, 0.08, 0.074), f(-0.152, 0.003, 0.11, 0.126, 0.11),
        f(-0.09, 0.0, 0.137, 0.158, 0.135), f(0.0, 0.0, 0.146, 0.17, 0.148), f(0.08, -0.002, 0.142, 0.158, 0.15),
        f(0.135, -0.008, 0.126, 0.128, 0.146), f(0.171, -0.02, 0.1, 0.082, 0.132), f(0.191, -0.042, 0.064, 0.036, 0.104),
        f(0.198, -0.06, 0.005, 0.005, 0.006),
    )
    private val n = st.size - 1
    /** How square the section is (1 is an ellipse). */
    private val pw = 2 / 2.25f

    /** The station at [u]. x runs straight between stations; the section sizes follow a smooth curve through them. */
    private fun ring(u: Float): FloatArray {
        val fi = u.coerceIn(0f, 1f) * n
        val i = min(n - 1, floor(fi).toInt())
        val t = fi - i
        val a = st[i]; val b = st[i + 1]
        if (i < 2 || i > n - 3) return FloatArray(5) { k -> a[k] + (b[k] - a[k]) * t }
        val z = st[i - 1]; val c = st[i + 2]
        val t2 = t * t; val t3 = t2 * t
        return FloatArray(5) { k ->
            if (k == 0) a[k] + (b[k] - a[k]) * t
            else 0.5f * (2 * a[k] + (b[k] - z[k]) * t + (2 * z[k] - 5 * a[k] + 4 * b[k] - c[k]) * t2 + (3 * a[k] - z[k] - 3 * b[k] + c[k]) * t3)
        }
    }

    /** The place (u) at [x]. */
    private fun uAt(x: Float): Float {
        for (i in 0 until n) if (x <= st[i + 1][0]) return (i + (x - st[i][0]) / (st[i + 1][0] - st[i][0])) / n
        return 1f
    }

    /** The point on the shell at [u] and angle [a]. */
    private fun on(u: Float, a: Float): FloatArray {
        val r = ring(u); val cc = cos(a); val sn = sin(a)
        return f(r[0], r[1] + sp(sn, pw) * (if (sn > 0) r[3] else r[4]), sp(cc, pw) * r[2])
    }

    /** The same point lifted [e] off the shell along its normal, on side [side]. */
    private fun over(u: Float, a: Float, side: Float = 1f, e: Float = 0f): FloatArray {
        val q = on(u, a)
        if (e != 0f) {
            // the normal, from the shell's slope along and round it
            val p1 = on(min(1f, u + 0.02f), a); val p2 = on(max(0f, u - 0.02f), a)
            val p3 = on(u, a + 0.06f); val p4 = on(u, a - 0.06f)
            val dux = p1[0] - p2[0]; val duy = p1[1] - p2[1]; val duz = p1[2] - p2[2]
            val dax = p3[0] - p4[0]; val day = p3[1] - p4[1]; val daz = p3[2] - p4[2]
            var nx = duy * daz - duz * day; var ny = duz * dax - dux * daz; var nz = dux * day - duy * dax
            val l2 = nx * nx + ny * ny + nz * nz
            if (l2 > 1e-12f) {
                val l = sqrt(l2)
                nx /= l; ny /= l; nz /= l
                if (nx * q[0] + ny * q[1] + nz * q[2] < 0) { nx = -nx; ny = -ny; nz = -nz }
                q[0] += nx * e; q[1] += ny * e; q[2] += nz * e
            }
        }
        return f(q[0], q[1], side * q[2])
    }

    /** The angle at which the section at [u] reaches height [y]. Sections that stop short of it give the top, so bands close over the face. */
    fun angleAt(u: Float, y: Float): Float {
        val r = ring(u); val d = y - r[1]
        return if (d >= 0) (if (d >= r[3]) PIF / 2 else asin((d / r[3]).pow(1 / pw)))
            else (if (-d >= r[4]) -PIF / 2 else -asin((-d / r[4]).pow(1 / pw)))
    }

    /** A sheet through a grid of points, [flip]ped to face the other way. */
    private fun sheet(rows: List<List<FloatArray>>, flip: Boolean): Geo {
        val pos = ArrayList<Float>(); val idx = ArrayList<Int>(); val n = rows[0].size
        for (r in rows) for (q in r) { pos += q[0]; pos += q[1]; pos += q[2] }
        for (i in 0 until rows.size - 1) for (j in 0 until n - 1) {
            val a = i * n + j; val b = a + n; val c = a + 1; val d = b + 1
            idx += if (flip) listOf(a, c, b, b, c, d) else listOf(a, b, c, b, d, c)
        }
        // weld seam vertices so the shell shades smoothly all the way round
        val flat = Geo.expand(pos.toFloatArray(), FloatArray(pos.size), idx.toIntArray())
        val w = IndexedGeo.weld(flat, 1e-5f)
        return Geo.expand(w.pos, w.nrm, w.idx)
    }

    /** The whole shell. */
    fun shell() {
        val round = 20; val long = n * 4
        p.add("helm", sheet((0..long).map { i -> (0..round).map { j -> over(i.toFloat() / long, j.toFloat() / round * PIF * 2) } }, false))
    }

    /**
     * A panel from [x0] to [x1] between the angles [lo] and [hi], [e] off the shell, on one [side] or
     * across the middle (0), in [nu] by [na] pieces.
     */
    fun panel(kind: String, x0: Float, x1: Float, lo: (Float) -> Float, hi: (Float) -> Float, e: Float, side: Float, nu: Int, na: Int) {
        val rows = (0..nu).map { i ->
            val u = uAt(x0 + (x1 - x0) * i / nu); val a0 = lo(u); val a1 = hi(u)
            (0..na).map { j -> over(u, a0 + (a1 - a0) * j / na, if (side == 0f) 1f else side, e) }
        }
        p.add(kind, sheet(rows, side < 0))
    }

    /** A band between two heights that depend on x, wrapping both sides and closing across the face. */
    fun band(kind: String, x0: Float, x1: Float, y0: (Float) -> Float, y1: (Float) -> Float, e: Float) =
        both { s -> panel(kind, x0, x1, { u -> angleAt(u, y0(ring(u)[0])) }, { u -> angleAt(u, y1(ring(u)[0])) }, e, s, 12, 5) }

    /** A band between two fixed heights. */
    fun band(kind: String, x0: Float, x1: Float, y0: Float, y1: Float, e: Float) = band(kind, x0, x1, { y0 }, { y1 }, e)

    /** A strip along the middle, [hw] radians to each side. */
    fun middleStrip(kind: String, x0: Float, x1: Float, hw: Float, e: Float) = panel(kind, x0, x1, { PIF / 2 - hw }, { PIF / 2 + hw }, e, 0f, 8, 2)
}

/** Builds the helmet for design [o] into [p]: the shell, the face shield set flush into it, and the chosen helmet's crest, fins or other detail. */
private fun buildHelmet(p: Parts, o: Design) {
    val h = HelmetShell(p)
    h.shell()
    p.add("suit", tf(Prims.cylinder(0.09f, 0.082f, 0.07f, 12), f(-0.03, -0.158, 0), f(0, 0, 0.1), f(1.15, 1, 0.95)))   // neck seal
    h.band("suit", -0.17f, 0.197f, -0.2f, -0.118f, 0.002f)                                                               // dark rim round the base of the shell
    visor(h, o.part("visorShape"))
    both { s -> h.panel("rglow", -0.168f, -0.05f, { u -> h.angleAt(u, -0.036f) }, { u -> h.angleAt(u, -0.024f) }, 0.005f, s, 5, 1) }   // a line of light low behind each temple
    helmetTrim(p, h, o.helmet)
}

/** The face shield, flush with the shell: full height across the face, sweeping back to a point at each temple. The lit visor on it takes [shape]. */
private fun visor(h: HelmetShell, shape: String) {
    fun ease(t: Float): Float { val c = t.coerceIn(0f, 1f); return c * c * (3 - 2 * c) }
    // the temple, and the shield's lower and upper edges
    val back = -0.085f; val front = 0.197f
    val low = { x: Float -> 0.024f + ((if (shape == "full") -0.112f else -0.064f) - 0.024f) * ease((x - back) / 0.19f) }
    val high = { x: Float -> 0.046f + (0.092f - 0.046f) * ease((x - back) / 0.14f) }
    h.band("glass", back, front, low, high, 0.003f)
    when (shape) {
        "slit" -> h.band("visor", back + 0.03f, front, 0.028f, 0.042f, 0.006f)
        "tee" -> { h.band("visor", back + 0.03f, front, 0.028f, 0.042f, 0.006f); h.middleStrip("visor", 0.176f, 0.196f, 0.26f, 0.007f) }
        "eyes" -> h.band("visor", 0.07f, 0.152f, 0.004f, 0.04f, 0.006f)
        else -> h.band("visor", back + 0.035f, front, { x -> low(x) + 0.016f }, { x -> high(x) - 0.014f }, 0.006f)
    }
}

/** What sets helmet [id] apart, added to [p]; [h] is its shell. */
private fun helmetTrim(p: Parts, h: HelmetShell, id: String) {
    when (id) {
        // a low blade over the crown
        "visor" -> p.add("armor2", prism(listOf(
            f(0.1, 0.146, 0, 0.004, 0.004), f(0.01, 0.184, 0, 0.009, 0.014), f(-0.1, 0.176, 0, 0.009, 0.02), f(-0.2, 0.09, 0, 0.004, 0.005),
        ), 4, 4f))
        "crest" -> for (i in 0 until 3) p.add("armor2", prism(listOf(
            f(0.02f - i * 0.085f, 0.13, 0, 0.012, 0.03), f(-0.035f - i * 0.085f, 0.215f - i * 0.02f, 0, 0.01, 0.022),
            f(-0.1f - i * 0.085f, 0.16f - i * 0.03f, 0, 0.006, 0.008)), 4, 4f))
        "hood" -> {
            h.band("suit", -0.186f, 0.02f, -0.2f, 0.3f, 0.012f)
            p.add("suit", prism(listOf(f(-0.13, 0.03, 0, 0.1, 0.11), f(-0.27, -0.04, 0, 0.012, 0.016)), 6, 3f))
        }
        "horns" -> both { s -> p.add("armor2", prism(listOf(
            f(0.03, 0.085, s * 0.118f, 0.026, 0.03), f(-0.1, 0.165, s * 0.15f, 0.018, 0.02), f(-0.25, 0.2, s * 0.165f, 0.004, 0.004)), 4, 4f)) }
        "halo" -> p.add("rglow", tf(Prims.torus(0.135f, 0.011f, 4, 8), f(-0.07, 0.215, 0), f(PIF / 2, 0.12, 0)))
        "blade" -> {
            p.add("armor2", prism(listOf(f(0.08, 0.15, 0, 0.01, 0.02), f(-0.05, 0.205, 0, 0.01, 0.036), f(-0.18, 0.15, 0, 0.008, 0.03)), 4, 4f))
            p.add("rglow", prism(listOf(f(0.05, 0.19, 0, 0.012, 0.006), f(-0.05, 0.243, 0, 0.012, 0.006), f(-0.17, 0.185, 0, 0.01, 0.005)), 4, 4f))
        }
        "jaw" -> h.band("armor2", -0.02f, 0.191f, -0.2f, -0.045f, 0.02f)
        "wings" -> both { s ->
            p.add("armor2", prism(listOf(f(0.0, 0.03, s * 0.148f, 0.012, 0.04), f(-0.14, 0.085, s * 0.175f, 0.01, 0.04), f(-0.3, 0.15, s * 0.19f, 0.006, 0.01)), 4, 4f))
            p.add("rglow", prism(listOf(f(-0.02, 0.07, s * 0.158f, 0.012, 0.007), f(-0.14, 0.126, s * 0.183f, 0.01, 0.007), f(-0.27, 0.165, s * 0.194f, 0.006, 0.005)), 4, 4f))
        }
        "aerial" -> {
            p.add("gun", rod(f(-0.06, 0.05, 0.14), f(-0.15, 0.4, 0.16), 0.007f, 4))
            p.add("rglow", box(0.028f, 0.028f, 0.028f, f(-0.15, 0.41, 0.16)))
        }
        "sensor" -> {
            p.add("gun", tf(Prims.cylinder(0.045f, 0.058f, 0.03f, 6), f(-0.05, 0.168, 0)))
            p.add("rglow", tf(Prims.cylinder(0.03f, 0.03f, 0.014f, 6), f(-0.05, 0.186, 0)))
        }
    }
}
