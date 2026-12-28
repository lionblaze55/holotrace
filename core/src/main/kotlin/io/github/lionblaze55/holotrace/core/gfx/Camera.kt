/*
 * The match camera: the opening flyover, the sweep round your cycle during the countdown, the
 * chase camera, the orbit after you derez, and the overview when nobody is left.
 * Ported from updateCamera in the web version's render.js; the flyover is new in the port.
 */
package io.github.lionblaze55.holotrace.core.gfx

import io.github.lionblaze55.holotrace.core.gfx.world.Bounds
import io.github.lionblaze55.holotrace.core.sim.Cycle
import io.github.lionblaze55.holotrace.core.sim.MatchConfig
import io.github.lionblaze55.holotrace.core.sim.Phase
import io.github.lionblaze55.holotrace.core.sim.SceneState
import kotlin.math.PI
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sin
import kotlin.random.Random

/** Camera options from the player's settings. */
class CameraOpts {
    /** Chase distance multiplier (1 = normal, more = further back). */
    var dist = 1f
    /** Follow this cycle instead of the local one (spectating). */
    var follow: String? = null
}

class CameraRig {
    /** Where the camera is and what it looks at, after [update]. */
    val pos = floatArrayOf(0f, 30f, 60f)
    val look = floatArrayOf(0f, 0f, 0f)
    var fov = 68f
    var roll = 0f
    private var rollTarget = 0f
    private var shakeAmt = 0f
    private var orbit = 0f
    private var deathT = 0f
    private val deathPos = FloatArray(3)
    private var wasAlive = true
    private var spectate: String? = null
    private val rnd = Random(99)
    /** The shake applied this frame (not smoothed). */
    private val shakeOff = FloatArray(2)

    /** Shakes the camera by [a] metres, fading over a fraction of a second. */
    fun shake(a: Float) { shakeAmt = max(shakeAmt, a) }

    /** Puts the camera back to a neutral spot (before a match). */
    fun reset() {
        pos[0] = 0f; pos[1] = 40f; pos[2] = 90f
        roll = 0f
        rollTarget = 0f
        deathT = 0f
        wasAlive = true
        spectate = null
    }

    private fun lerpTo(p: FloatArray, x: Float, y: Float, z: Float, k: Float) {
        val t = min(1f, k)
        p[0] += (x - p[0]) * t; p[1] += (y - p[1]) * t; p[2] += (z - p[2]) * t
    }
    private fun set(p: FloatArray, x: Float, y: Float, z: Float) { p[0] = x; p[1] = y; p[2] = z }

    /**
     * Moves the camera on by [dt] seconds for match [s], seen by local player [localId] (null for
     * a spectator). [bounds] is the venue's extent; [fx] receives speed streaks.
     */
    fun update(s: SceneState, localId: String?, dt: Float, o: CameraOpts, bounds: Bounds, fx: Effects?) {
        var c: Cycle? = s.cycles.firstOrNull { it.id == (o.follow ?: localId) }
        if (c == null || !c.alive) {
            val alt = s.cycles.firstOrNull { it.alive && it.id == spectate } ?: s.cycles.firstOrNull { it.alive }
            if (alt != null) { spectate = alt.id; c = alt }
        }
        rollTarget = 0f
        val me = s.cycles.firstOrNull { it.id == localId }
        if (me != null) {
            if (wasAlive && !me.alive) {
                deathT = 1.8f; set(deathPos, me.rx.toFloat(), me.ry.toFloat(), me.rz.toFloat())
                orbit = atan2(pos[2] - deathPos[2], pos[0] - deathPos[0])
            }
            wasAlive = me.alive; if (me.alive) deathT = 0f
        }
        val cd = o.dist
        if (s.phase == Phase.INTRO && c != null) {
            intro(s, c, cd, bounds, s.cfg.introSeconds.toFloat())
        } else if (deathT > 0) {
            deathT -= dt; orbit += dt * 0.7f
            lerpTo(pos, deathPos[0] + cos(orbit) * 11, deathPos[1] + 5.5f, deathPos[2] + sin(orbit) * 11, dt * 2.5f)
            lerpTo(look, deathPos[0], deathPos[1] + 0.8f, deathPos[2], dt * 6)
            fov += (56 - fov) * min(1f, dt * 3)
        } else if (c != null && (c.alive || s.phase != Phase.MATCH_END)) {
            val x = c.rx.toFloat(); val z = c.rz.toFloat(); val y = c.ry.toFloat(); val h = c.rh.toFloat()
            val sp = (c.v / c.stats.vmax).toFloat()
            if (s.phase == Phase.COUNTDOWN) {
                // sweep around the rider and settle in behind as the lights count down
                val k = (s.phaseT.toFloat() / 3f).coerceIn(0f, 1f).pow(1.5f)
                val a = h + PI.toFloat() + k * 2.6f; val dist = cd * (6.4f + k * 9)
                lerpTo(pos, x + cos(a) * dist, y + cd * 2.6f + k * 4.5f, z + sin(a) * dist, dt * 6)
                lerpTo(look, x + cos(h) * 6 * (1 - k), y + 1.1f, z + sin(h) * 6 * (1 - k), dt * 8)
                fov += (58 - fov) * min(1f, dt * 3)
            } else {
                val dist = cd * (5.7f + sp * 1.7f)
                val ht = cd * 2.7f + 0.5f
                val fx_ = cos(h)
                val fz = sin(h)
                val sw = c.steer.toFloat() * 1.6f   // swing a little to the outside and look into the turn
                lerpTo(pos, x - fx_ * dist + fz * sw, y + ht, z - fz * dist - fx_ * sw, dt * 7.5f)
                lerpTo(look, x + fx_ * 8 - fz * sw * 2.2f, y + 0.9f, z + fz * 8 + fx_ * sw * 2.2f, dt * 12)
                val boosting = c.boosting || c.surgeT > 0
                fov += (66 + sp * 10 + (if (boosting) 8 else 0) - fov) * min(1f, dt * 3)
                rollTarget = c.steer.toFloat() * 0.075f
                fx?.streaks(pos[0], pos[2], fx_, fz, y, max(0f, (sp - 0.72f) * 2.2f) + (if (boosting) 0.6f else 0f), dt)
            }
        } else {
            orbit += dt * 0.15f
            val R = bounds.size * 0.55f
            lerpTo(pos, cos(orbit) * R, R * 0.4f, sin(orbit) * R, dt * 1.5f)
            lerpTo(look, bounds.cx, 0f, bounds.cz, dt * 2)
        }
        shakeOff[0] = 0f; shakeOff[1] = 0f
        if (shakeAmt > 0) { shakeAmt = max(0f, shakeAmt - dt * 2.5f); shakeOff[0] = (rnd.nextFloat() - 0.5f) * shakeAmt; shakeOff[1] = (rnd.nextFloat() - 0.5f) * shakeAmt }
        roll += (rollTarget - roll) * min(1f, dt * 5)
    }

    /**
     * The opening flyover, worked out from the time left so it can be scrubbed. Three shots:
     * a slow high orbit of the whole venue, a low pass across it (along the road on a track), then
     * a wide shot that swoops down to your spawn point and holds there while the cycles materialise,
     * ending exactly where the countdown sweep starts.
     */
    private fun intro(s: SceneState, c: Cycle, cd: Float, b: Bounds, total: Float) {
        val t = (total - s.phaseT.toFloat()).coerceIn(0f, total)
        val x = c.x.toFloat(); val y = c.y.toFloat(); val z = c.z.toFloat(); val h = c.h.toFloat()
        val R = b.size * 0.5f
        // the swoop ends as the cycles start to materialise; the camera then holds still while they do
        val swoopEnd = total - MatchConfig.REZ_SECONDS.toFloat()
        val shot1 = swoopEnd * 0.3f; val shot2 = swoopEnd * 0.6f
        fov = 58f
        when {
            t < shot1 -> {
                // a slow, high orbit of the whole venue
                val k = t / shot1
                val a = 0.9f + k * 0.45f
                set(pos, b.cx + cos(a) * R * 1.05f, R * 0.5f + 25f, b.cz + sin(a) * R * 1.05f)
                set(look, b.cx, 0f, b.cz)
            }
            t < shot2 -> {
                val k = (t - shot1) / (shot2 - shot1)
                val track = s.track
                if (track != null) {
                    // ride the road a third of the way round, a little above it, looking ahead
                    val n = track.n
                    val f = n / 3 + (k * 45).toInt()
                    val fr = k * 45 - (k * 45).toInt()
                    val q0 = track.s[f % n]; val q1 = track.s[(f + 1) % n]
                    val qx = q0.x + (q1.x - q0.x) * fr; val qz = q0.z + (q1.z - q0.z) * fr; val qy = q0.y + (q1.y - q0.y) * fr
                    set(pos, qx.toFloat() - q0.nx.toFloat() * 6f, qy.toFloat() + 9f, qz.toFloat() - q0.nz.toFloat() * 6f)
                    val ahead = track.s[(f + 18) % n]
                    set(look, ahead.x.toFloat(), ahead.y.toFloat() + 2f, ahead.z.toFloat())
                } else {
                    // a low pass across the arena deck
                    val a = 2.4f
                    val sx = b.cx + cos(a) * R * 0.75f; val sz = b.cz + sin(a) * R * 0.75f
                    val ex = b.cx + cos(a + 1.3f) * R * 0.55f; val ez = b.cz + sin(a + 1.3f) * R * 0.55f
                    set(pos, sx + (ex - sx) * k, 9f + 3f * k, sz + (ez - sz) * k)
                    set(look, b.cx + cos(a + 2.6f) * R * 0.3f, 2f, b.cz + sin(a + 2.6f) * R * 0.3f)
                }
            }
            else -> {
                // a wide shot that swoops down to your cycle; it lands on the countdown's first pose
                val k = ((t - shot2) / (swoopEnd - shot2)).coerceIn(0f, 1f)
                val e = k * k * (3 - 2 * k)
                val a = h + PI.toFloat() + 2.6f; val dist = cd * 15.4f
                val endX = x + cos(a) * dist; val endY = y + cd * 2.6f + 4.5f; val endZ = z + sin(a) * dist
                val startX = x + cos(a - 0.9f) * R * 0.6f; val startY = y + R * 0.35f + 30f; val startZ = z + sin(a - 0.9f) * R * 0.6f
                // arc in plan view so it reads as a pan, not a straight drop
                val ang0 = atan2(startZ - z, startX - x); val ang1 = atan2(endZ - z, endX - x)
                var da = ang1 - ang0; while (da > PI) da -= (2 * PI).toFloat(); while (da < -PI) da += (2 * PI).toFloat()
                val ang = ang0 + da * e
                val r0 = hypot(startX - x, startZ - z); val r1 = hypot(endX - x, endZ - z)
                val r = r0 + (r1 - r0) * e
                set(pos, x + cos(ang) * r, startY + (endY - startY) * e, z + sin(ang) * r)
                val lx = b.cx + (x - b.cx) * e; val lz = b.cz + (z - b.cz) * e
                set(look, lx, (y + 1.1f) * e, lz)
            }
        }
    }

    /** The garage showroom: a slow bob in front of the pedestal. [side] shifts the cycle over to make room for a panel. */
    fun showroom(time: Float, narrow: Boolean, side: Float) {
        val shift = if (narrow) 0f else -side * 3f
        set(pos, shift * 0.8f, 2f + sin(time * 0.3f) * 0.12f, if (narrow) 11.5f else 6.9f)
        set(look, shift * 0.8f, 0.95f, 0f)
        fov = 46f; roll = 0f; rollTarget = 0f
    }

    /** Fills [f]'s matrices from the camera, for a [w] by [h] pixel view. */
    fun apply(f: FrameCtx, w: Int, h: Int) {
        f.width = w; f.height = h; f.fov = fov
        val ex = pos[0] + shakeOff[0]; val ey = pos[1] + shakeOff[1]; val ez = pos[2]
        f.cam[0] = ex; f.cam[1] = ey; f.cam[2] = ez
        Mat4.lookAt(f.view, ex, ey, ez, look[0], look[1], look[2], -roll)
        Mat4.perspective(f.proj, fov, w.toFloat() / max(1, h), 0.3f, 6000f)
        Mat4.mul(f.viewProj, f.proj, f.view)
        val mirror = Mat4.compose(FloatArray(16), 0f, 0f, 0f, 0f, 0f, 0f, 1f, -1f, 1f)
        Mat4.mul(f.mirrorViewProj, f.viewProj, mirror)
    }
}
