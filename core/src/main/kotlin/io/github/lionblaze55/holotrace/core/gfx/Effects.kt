/*
 * Short-lived visual effects: sparks, the voxels a cycle breaks into when it derezzes, expanding
 * rings, impact stars, flashes, spawn beams and the speed streaks around the camera.
 * Ported from the Effects class in the web version's render.js.
 *
 * Everything of one kind is one instanced draw. Effects are cosmetic and use their own random
 * numbers, so they never affect the match.
 */
package io.github.lionblaze55.holotrace.core.gfx

import io.github.lionblaze55.holotrace.core.gfx.geom.Prims
import io.github.lionblaze55.holotrace.core.gfx.world.Col
import io.github.lionblaze55.holotrace.core.gfx.world.UvBatch
import kotlin.math.PI
import kotlin.math.atan2
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.random.Random

class Effects(private val gl: Gl) {
    private val rnd = Random(1234)

    // ---------------------------------------------------------------- shaders
    private val boxProg = Program(gl, "fxBox", BOX_VS, BOX_FS)
    private val ringProg = Program(gl, "fxRing", RING_VS, FLAT_FS)
    private val starProg = Program(gl, "fxStar", STAR_VS, STAR_FS)
    private val beamProg = Program(gl, "fxBeam", BEAM_VS, BEAM_FS)

    // ---------------------------------------------------------------- instanced cubes: sparks, voxels, streaks
    /** A pool of cubes drawn in one instanced call. Each instance: x, y, z, scale, r, g, b. */
    private inner class Cubes(val n: Int) {
        val mesh = GpuMesh(gl, listOf(Attr.POS to 3), Prims.box(1f, 1f, 1f).pos, null)
        val vbo = gl.genBuffer()
        val data = FloatArray(n * 7)
        val buf = Buffers.floats(n * 7)
        var live = 0
        init {
            gl.bindVertexArray(mesh.vao)
            gl.bindBuffer(Gl.ARRAY_BUFFER, vbo); gl.bufferData(Gl.ARRAY_BUFFER, n * 7 * 4, null, Gl.DYNAMIC_DRAW)
            gl.enableVertexAttribArray(Attr.INST); gl.vertexAttribPointer(Attr.INST, 4, Gl.FLOAT, false, 28, 0); gl.vertexAttribDivisor(Attr.INST, 1)
            gl.enableVertexAttribArray(Attr.INST2); gl.vertexAttribPointer(Attr.INST2, 3, Gl.FLOAT, false, 28, 16); gl.vertexAttribDivisor(Attr.INST2, 1)
            gl.bindVertexArray(0)
        }
        fun put(i: Int, x: Float, y: Float, z: Float, s: Float, c: Col) {
            val o = live * 7
            data[o] = x; data[o + 1] = y; data[o + 2] = z; data[o + 3] = s
            data[o + 4] = c.r; data[o + 5] = c.g
            data[o + 6] = c.b; live++
        }
        fun draw(f: FrameCtx, sc: StateCache, state: State, shape: FloatArray, rotY: Float, alpha: Float, fog: Boolean) {
            if (live == 0) return
            buf.clear(); buf.put(data, 0, live * 7); buf.flip()
            gl.bindBuffer(Gl.ARRAY_BUFFER, vbo); gl.bufferData(Gl.ARRAY_BUFFER, n * 7 * 4, null, Gl.DYNAMIC_DRAW); gl.bufferSubData(Gl.ARRAY_BUFFER, 0, live * 7 * 4, buf)
            sc.apply(state)
            boxProg.use()
            boxProg.m4("uViewProj", f.viewProj)
            boxProg.f3("uShape", shape[0], shape[1], shape[2]); boxProg.f1("uRotY", rotY)
            boxProg.f1("uAlpha", alpha); boxProg.f1("uFog", if (fog) 1f else 0f); boxProg.f3("uCam", f.cam[0], f.cam[1], f.cam[2])
            gl.bindVertexArray(mesh.vao); gl.drawArraysInstanced(Gl.TRIANGLES, 0, mesh.count, live)
        }
    }

    private class Spark {
        var life = 0f
        var max = 1f
        var x = 0f; var y = 0f; var z = 0f
        var vx = 0f; var vy = 0f; var vz = 0f
        var s = 1f
        var c = Col.BLACK
    }
    private class Voxel {
        var life = 0f
        var hold = 0f
        var x = 0f; var y = 0f; var z = 0f
        var vx = 0f; var vy = 0f; var vz = 0f
        var g = 0f
        var s = 0f; var f = 0f; var c = Col.BLACK
    }
    private class Ring(val x: Float, val y: Float, val z: Float, val c: Col, val r1: Float, val dur: Float) { var t = 0f }
    private class Flash(val x: Float, val y: Float, val z: Float, val c: Col, val size: Float, val star: Boolean) { var t = 0f; var rot = 0f }
    private class Beam(val x: Float, val y: Float, val z: Float, val c: Col) { var t = 0f }
    private class Streak { var x = 0f; var y = -999f; var z = 0f }
    /** A voxel flying in to build a cycle: from (sx, sy, sz) to (tx, ty, tz), setting off after [delay]. */
    private class RezVoxel {
        var t = -1f
        var delay = 0f
        var fly = 0f
        var sx = 0f; var sy = 0f; var sz = 0f
        var tx = 0f; var ty = 0f; var tz = 0f
        var s = 0f; var f = 0f; var c = Col.BLACK
    }

    private val sparks = Array(320) { Spark() }
    private var sparkCur = 0
    private val voxels = Array(520) { Voxel() }
    private var voxCur = 0
    private val streaks = Array(40) { Streak() }
    private var streakAmt = 0f
    private var streakRot = 0f
    private val rings = ArrayList<Ring>()
    private val flashes = ArrayList<Flash>()
    private val beams = ArrayList<Beam>()

    private val sparkCubes = Cubes(sparks.size)
    private val voxelCubes = Cubes(voxels.size)
    private val streakCubes = Cubes(streaks.size)
    private val rezzes = Array(3200) { RezVoxel() }
    private var rezCur = 0
    private val rezCubes = Cubes(rezzes.size)

    // ---------------------------------------------------------------- rings and stars: instanced quads
    private val ringMesh: GpuMesh
    private val ringVbo = gl.genBuffer()
    private val ringBuf = Buffers.floats(64 * 8)
    private val starMesh = GpuMesh(gl, listOf(Attr.POS to 2), floatArrayOf(-1f, -1f, 1f, -1f, 1f, 1f, -1f, -1f, 1f, 1f, -1f, 1f), null)
    private val starVbo = gl.genBuffer()
    private val starBuf = Buffers.floats(64 * 9)
    private val starTex: Int
    private val beamMesh: GpuMesh

    init {
        // a flat ring from radius 0.9 to 1 lying on the ground
        val r = Prims.ring(0.9f, 1f, 48).rotateX((-PI / 2).toFloat())
        ringMesh = GpuMesh(gl, listOf(Attr.POS to 3), r.pos, null)
        gl.bindVertexArray(ringMesh.vao)
        gl.bindBuffer(Gl.ARRAY_BUFFER, ringVbo); gl.bufferData(Gl.ARRAY_BUFFER, 64 * 8 * 4, null, Gl.DYNAMIC_DRAW)
        gl.enableVertexAttribArray(Attr.INST); gl.vertexAttribPointer(Attr.INST, 4, Gl.FLOAT, false, 32, 0); gl.vertexAttribDivisor(Attr.INST, 1)
        gl.enableVertexAttribArray(Attr.INST2); gl.vertexAttribPointer(Attr.INST2, 4, Gl.FLOAT, false, 32, 16); gl.vertexAttribDivisor(Attr.INST2, 1)
        gl.bindVertexArray(starMesh.vao)
        gl.bindBuffer(Gl.ARRAY_BUFFER, starVbo); gl.bufferData(Gl.ARRAY_BUFFER, 64 * 9 * 4, null, Gl.DYNAMIC_DRAW)
        gl.enableVertexAttribArray(Attr.INST); gl.vertexAttribPointer(Attr.INST, 4, Gl.FLOAT, false, 36, 0); gl.vertexAttribDivisor(Attr.INST, 1)
        gl.enableVertexAttribArray(Attr.INST2); gl.vertexAttribPointer(Attr.INST2, 4, Gl.FLOAT, false, 36, 16); gl.vertexAttribDivisor(Attr.INST2, 1)
        gl.enableVertexAttribArray(Attr.UV); gl.vertexAttribPointer(Attr.UV, 1, Gl.FLOAT, false, 36, 32); gl.vertexAttribDivisor(Attr.UV, 1)
        gl.bindVertexArray(0)
        starTex = Tex.create(gl, 128, 128, starShape(128), channels = 1)
        val b = UvBatch(); b.cylinder(1.5f, 1.5f, 60f, 16, y0 = 30f)
        beamMesh = GpuMesh(gl, listOf(Attr.POS to 3, Attr.UV to 2), b.v.toArray(), null)
    }

    // ---------------------------------------------------------------- spawning

    /** [n] sparks flying out from (x, y, z) at about [speed], carried along by (vx, vz). */
    fun burst(x: Float, y: Float, z: Float, c: Col, n: Int, speed: Float, scale: Float = 1f, vx: Float = 0f, vz: Float = 0f, life: Float = 1.2f) {
        for (i in 0 until n) {
            val p = sparks[sparkCur]; sparkCur = (sparkCur + 1) % sparks.size
            val a = rnd.nextFloat() * (PI * 2).toFloat(); val e = rnd.nextFloat() * 1.2f; val s = speed * (0.4f + rnd.nextFloat() * 0.8f)
            p.x = x; p.y = y + rnd.nextFloat(); p.z = z
            p.vx = cos(a) * cos(e) * s + vx; p.vy = sin(e) * s + 2; p.vz = sin(a) * cos(e) * s + vz
            p.life = life * (0.6f + rnd.nextFloat() * 0.6f); p.max = p.life; p.s = scale * (0.5f + rnd.nextFloat())
            val w = rnd.nextFloat() * 0.4f
            p.c = Col(c.r + (1 - c.r) * w, c.g + (1 - c.g) * w, c.b + (1 - c.b) * w)
        }
    }

    /**
     * [n] sparks thrown off a glancing hit at (x, y, z): mostly along (tx, tz), the way the cycle
     * slid off, at about [speed], fanned out [spread] radians and kicked up off the surface along
     * (nx, nz). Short-lived and small, like grinding metal.
     */
    fun spray(x: Float, y: Float, z: Float, c: Col, n: Int, tx: Float, tz: Float, nx: Float, nz: Float, speed: Float, spread: Float, scale: Float = 0.3f, life: Float = 0.45f) {
        val base = atan2(tz, tx)
        for (i in 0 until n) {
            val p = sparks[sparkCur]; sparkCur = (sparkCur + 1) % sparks.size
            val a = base + (rnd.nextFloat() - 0.5f) * 2 * spread
            val s = speed * (0.45f + rnd.nextFloat() * 0.8f); val out = speed * rnd.nextFloat() * 0.45f
            p.x = x; p.y = y + rnd.nextFloat() * 1.3f; p.z = z
            p.vx = cos(a) * s + nx * out; p.vy = 1.5f + rnd.nextFloat() * speed * 0.3f; p.vz = sin(a) * s + nz * out
            p.life = life * (0.5f + rnd.nextFloat() * 0.7f); p.max = p.life; p.s = scale * (0.5f + rnd.nextFloat())
            // hot sparks: most go white-hot, the rest keep the wall's colour
            val w = if (rnd.nextFloat() < 0.45f) 0.85f else rnd.nextFloat() * 0.3f
            p.c = Col(c.r + (1 - c.r) * w, c.g + (1 - c.g) * w, c.b + (1 - c.b) * w)
        }
    }

    /** An expanding ring on the ground that grows to [r1] times its size over [dur] seconds. */
    fun ring(x: Float, y: Float, z: Float, c: Col, r1: Float, dur: Float) { if (rings.size < 64) rings += Ring(x, y + 0.2f, z, c, r1, dur) }

    /** A flat anime impact star that snaps open and fades. */
    fun star(x: Float, y: Float, z: Float, c: Col, size: Float) { if (flashes.size < 64) flashes += Flash(x, y, z, c, size, true).also { it.rot = rnd.nextFloat() * 3 } }

    /** A soft flash of light that swells and fades. */
    fun flash(x: Float, y: Float, z: Float, c: Col, size: Float) { if (flashes.size < 64) flashes += Flash(x, y, z, c, size, false) }

    /** A column of light where a cycle materialises. */
    fun beam(x: Float, y: Float, z: Float, c: Col) { if (beams.size < 16) beams += Beam(x, y, z, c) }

    /**
     * A cycle and rider breaking into the voxels they are made of. [points] are sample positions on the
     * model in world space (3 floats each) with their colours ([cols], 3 each) and whether they're lights
     * ([lights]). The front goes first: each block hangs for an instant, flickers, then drops,
     * skitters across the deck in grid steps and blinks out.
     */
    fun derez(points: FloatArray, cols: FloatArray, lights: BooleanArray, cx: Float, cz: Float, hx: Float, hz: Float, speed: Float, ground: Float, light: Col) {
        for (i in 0 until points.size / 3) {
            val p = voxels[voxCur]; voxCur = (voxCur + 1) % voxels.size
            val x = points[i * 3]; val y = points[i * 3 + 1]; val z = points[i * 3 + 2]
            val along = (x - cx) * hx + (z - cz) * hz; val r = rnd.nextFloat()
            p.x = x; p.y = max(ground + 0.1f, y); p.z = z
            p.hold = max(0.02f, 0.05f + (1.6f - along) * 0.075f + rnd.nextFloat() * 0.06f)
            p.vx = hx * speed * (0.25f + r * 0.5f) + (x - cx) * 2.2f + (rnd.nextFloat() - 0.5f) * 5
            p.vz = hz * speed * (0.25f + r * 0.5f) + (z - cz) * 2.2f + (rnd.nextFloat() - 0.5f) * 5
            p.vy = 1 + rnd.nextFloat() * 7
            p.life = 0.7f + rnd.nextFloat() * 0.9f
            p.g = ground
            p.s = 0.1f + rnd.nextFloat() * 0.16f
            p.f = rnd.nextFloat() * 10
            val c = Col(cols[i * 3], cols[i * 3 + 1], cols[i * 3 + 2])
            p.c = if (lights[i] || r > 0.72f) { val w = if (r > 0.9f) 0.7f else 0.15f; Col(light.r + (1 - light.r) * w, light.g + (1 - light.g) * w, light.b + (1 - light.b) * w) }
                  else Col(c.r + (light.r - c.r) * 0.18f, c.g + (light.g - c.g) * 0.18f, c.b + (light.b - c.b) * 0.18f)
        }
    }

    /**
     * The opposite of [derez]: a cycle building itself out of voxels. Each block starts scattered
     * around and above its place, flickers as it flies in (the lowest ones first, so the machine
     * assembles from the ground up), snaps into place, glows there for a moment and goes out as
     * the solid cycle appears. [points] and [cols] are as for [derez]; [dur] is the whole build.
     */
    fun rezIn(points: FloatArray, cols: FloatArray, cx: Float, cz: Float, ground: Float, light: Col, dur: Float) {
        var minY = Float.MAX_VALUE; var maxY = -Float.MAX_VALUE
        for (i in 0 until points.size / 3) { minY = min(minY, points[i * 3 + 1]); maxY = max(maxY, points[i * 3 + 1]) }
        val span = max(0.01f, maxY - minY)
        for (i in 0 until points.size / 3) {
            val p = rezzes[rezCur]; rezCur = (rezCur + 1) % rezzes.size
            p.tx = points[i * 3]; p.ty = points[i * 3 + 1]; p.tz = points[i * 3 + 2]
            val a = rnd.nextFloat() * (PI * 2).toFloat(); val r = 2.5f + rnd.nextFloat() * 4.5f
            p.sx = p.tx + (p.tx - cx) * 1.5f + cos(a) * r; p.sz = p.tz + (p.tz - cz) * 1.5f + sin(a) * r; p.sy = max(ground + 0.2f, p.ty + rnd.nextFloat() * 5f - 0.5f)
            p.delay = (p.ty - minY) / span * dur * 0.25f + rnd.nextFloat() * dur * 0.12f
            p.fly = dur * 0.45f
            p.t = 0f; p.s = 0.13f + rnd.nextFloat() * 0.13f; p.f = rnd.nextFloat() * 10
            val w = rnd.nextFloat() * 0.5f
            val c = Col(cols[i * 3], cols[i * 3 + 1], cols[i * 3 + 2])
            // mostly the cycle's light colour with a little of each block's own, so the shape reads as light
            p.c = Col(
                (light.r * 0.7f + c.r * 0.3f) + (1 - light.r) * w * 0.4f, (light.g * 0.7f + c.g * 0.3f) + (1 - light.g) * w * 0.4f,
                (light.b * 0.7f + c.b * 0.3f) + (1 - light.b) * w * 0.4f,
            )
        }
        rezLen = dur
    }
    private var rezLen = 1.8f

    /**
     * Speed streaks: thin lines of light rushing past the camera when riding fast. [amt] is how
     * strong (0..1); (fx, fz) is the riding direction and [y] the rider's height.
     */
    fun streaks(camX: Float, camZ: Float, fx: Float, fz: Float, y: Float, amt: Float, dt: Float) {
        streakAmt += (min(1f, amt) - streakAmt) * min(1f, dt * 4)
        if (streakAmt < 0.02f) return
        streakRot = atan2(-fz, fx)
        for (s in streaks) {
            val ax = (s.x - camX) * fx + (s.z - camZ) * fz
            if (s.y < -900 || ax < -4 || ax > 130) {
                val f = 30 + rnd.nextFloat() * 90; val l = (if (rnd.nextBoolean()) -1 else 1) * (2.5f + rnd.nextFloat() * 16)
                s.x = camX + fx * f - fz * l; s.z = camZ + fz * f + fx * l; s.y = y + 0.2f + rnd.nextFloat() * 7
            }
        }
    }

    /** Drops every effect (on leaving a match or at a new round). */
    fun clear() {
        for (p in sparks) p.life = 0f
        for (p in voxels) p.life = 0f
        for (p in rezzes) p.t = -1f
        rings.clear(); flashes.clear(); beams.clear()
        streakAmt = 0f
        for (s in streaks) s.y = -999f
    }

    // ---------------------------------------------------------------- update and draw

    /** Moves everything on by [dt] seconds and adds flashes to [glows]. */
    fun update(dt: Float, glows: Glows) {
        sparkCubes.live = 0
        for (p in sparks) {
            if (p.life <= 0) continue
            p.life -= dt
            p.vy -= 14 * dt
            p.x += p.vx * dt; p.y += p.vy * dt; p.z += p.vz * dt
            p.vx *= 0.985f; p.vz *= 0.985f
            val s = p.s * ceil(max(0f, p.life / p.max) * 4) / 4
            if (s > 0) sparkCubes.put(0, p.x, p.y, p.z, s, p.c)
        }
        voxelCubes.live = 0
        val q = 0.14f
        for (p in voxels) {
            if (p.life <= 0) continue
            p.f += dt * 30
            var s = p.s
            if (p.hold > 0) { p.hold -= dt; if (sin(p.f * 2.3f) > 0.55f) s = 0f }
            else {
                p.life -= dt
                p.vy -= 24 * dt
                p.x += p.vx * dt; p.y += p.vy * dt; p.z += p.vz * dt
                if (p.y < p.g + p.s * 0.5f && p.vy < 0) {
                    p.y = p.g + p.s * 0.5f
                    p.vy *= -0.38f; p.vx *= 0.72f; p.vz *= 0.72f
                }
                s = p.s * ceil(min(1f, p.life / 0.45f) * 3) / 3; if (p.life < 0.3f && sin(p.f) > 0.2f) s = 0f
            }
            if (s > 0 && p.life > 0) voxelCubes.put(0, (p.x / q).roundToInt() * q, (p.y / q).roundToInt() * q, (p.z / q).roundToInt() * q, s, p.c)
        }
        rezCubes.live = 0
        val q2 = 0.14f
        for (p in rezzes) {
            if (p.t < 0f) continue
            p.t += dt; p.f += dt * 30
            val k = ((p.t - p.delay) / p.fly).coerceIn(0f, 1f)
            if (p.t > rezLen + 0.15f) { p.t = -1f; continue }
            if (p.t < p.delay) continue
            val e = 1 - (1 - k) * (1 - k) * (1 - k)     // fast start, settling into place
            var sc = p.s
            if (k < 1f && sin(p.f * 2.1f) > 0.6f) sc = 0f              // flicker in flight
            val endFade = ((rezLen + 0.1f - p.t) / 0.45f).coerceIn(0f, 1f) // go out as the solid cycle appears
            sc *= ceil(endFade * 3) / 3
            if (sc <= 0f) continue
            val x = p.sx + (p.tx - p.sx) * e; val y = p.sy + (p.ty - p.sy) * e; val z = p.sz + (p.tz - p.sz) * e
            // in flight they move in grid steps, like the derez voxels; in place they sit exactly
            if (k < 1f) rezCubes.put(0, (x / q2).roundToInt() * q2, (y / q2).roundToInt() * q2, (z / q2).roundToInt() * q2, sc, p.c) else rezCubes.put(0, x, y, z, sc * 0.8f, p.c)
        }
        streakCubes.live = 0
        if (streakAmt >= 0.02f) for (s in streaks) streakCubes.put(0, s.x, s.y, s.z, 1f, Col(1f, 1f, 1f))
        rings.removeAll { it.t += dt; it.t >= it.dur }
        beams.removeAll { it.t += dt; it.t >= 0.7f }
        flashes.removeAll { it.t += dt; it.rot += dt * 2; it.t >= (if (it.star) 0.32f else 0.5f) }
        for (fl in flashes) if (!fl.star) { val k = fl.t / 0.5f; glows.add(fl.x, fl.y, fl.z, fl.size * (1 + k), fl.c, 1 - k) }
    }

    /** Draws the solid effects (the voxels). */
    fun drawSolid(f: FrameCtx, sc: StateCache) {
        voxelCubes.draw(f, sc, State.OPAQUE, floatArrayOf(1f, 1f, 1f), 0f, 1f, fog = true)
    }

    /** Draws the glowing, see-through effects. */
    fun drawTransparent(f: FrameCtx, sc: StateCache) {
        sparkCubes.draw(f, sc, State.ADD, floatArrayOf(0.32f, 0.32f, 0.32f), 0f, 0.95f, fog = true)
        rezCubes.draw(f, sc, State.ADD, floatArrayOf(1f, 1f, 1f), 0f, 0.6f, fog = true)
        streakCubes.draw(f, sc, State.ADD, floatArrayOf(5f, 0.025f, 0.025f), streakRot, streakAmt * 0.3f, fog = false)
        // rings
        if (rings.isNotEmpty()) {
            ringBuf.clear()
            for (r in rings) { val k = r.t / r.dur; ringBuf.put(r.x).put(r.y).put(r.z).put(1 + k * r.r1).put(r.c.r).put(r.c.g).put(r.c.b).put(1 - k) }
            ringBuf.flip()
            gl.bindBuffer(Gl.ARRAY_BUFFER, ringVbo); gl.bufferSubData(Gl.ARRAY_BUFFER, 0, rings.size * 32, ringBuf)
            sc.apply(State.ADD)
            ringProg.use(); ringProg.m4("uViewProj", f.viewProj); ringProg.f3("uCam", f.cam[0], f.cam[1], f.cam[2])
            gl.bindVertexArray(ringMesh.vao); gl.drawArraysInstanced(Gl.TRIANGLES, 0, ringMesh.count, rings.size)
        }
        // stars
        val starCount = flashes.count { it.star }
        if (starCount > 0) {
            starBuf.clear()
            for (s in flashes) {
                if (!s.star) continue
                val k = s.t / 0.32f; val e = 1 - (1 - min(1f, k * 2.2f)).pow(3)
                starBuf.put(s.x).put(s.y).put(s.z).put(s.size * e).put(s.c.r).put(s.c.g).put(s.c.b).put(if (k < 0.45f) 1f else 1 - (k - 0.45f) / 0.55f).put(s.rot)
            }
            starBuf.flip()
            gl.bindBuffer(Gl.ARRAY_BUFFER, starVbo); gl.bufferSubData(Gl.ARRAY_BUFFER, 0, starCount * 36, starBuf)
            sc.apply(State.ALPHA)
            starProg.use(); starProg.m4("uView", f.view); starProg.m4("uProj", f.proj)
            gl.activeTexture(Gl.TEXTURE0); gl.bindTexture(Gl.TEXTURE_2D, starTex); starProg.i1("uTex", 0)
            gl.bindVertexArray(starMesh.vao); gl.drawArraysInstanced(Gl.TRIANGLES, 0, 6, starCount)
        }
        // spawn beams
        if (beams.isNotEmpty()) {
            sc.apply(State.ADD)
            beamProg.use(); beamProg.m4("uViewProj", f.viewProj)
            for (b in beams) {
                val k = max(0f, 1 - b.t / 0.7f)
                beamProg.f4("uPos", b.x, b.y, b.z, 0.3f + k); beamProg.f3("uC", b.c.r, b.c.g, b.c.b); beamProg.f1("uK", k)
                beamMesh.draw()
            }
        }
    }

    companion object {
        /** The impact star's shape: a 16-point star, as single-channel coverage. */
        fun starShape(size: Int): java.nio.ByteBuffer {
            val px = FloatArray(16); val pz = FloatArray(16)
            for (i in 0 until 16) {
                val a = i / 16f * (PI * 2).toFloat(); val r = if (i % 2 == 1) 14f else if (i % 4 != 0) 40f else 62f
                px[i] = cos(a) * r * size / 128f; pz[i] = sin(a) * r * size / 128f
            }
            val out = Buffers.bytes(size * size)
            for (y in 0 until size) for (x in 0 until size) {
                // 2x2 samples per pixel for smooth edges
                var cov = 0
                for (sy in 0 until 2) for (sx in 0 until 2) {
                    val qx = x + 0.25f + sx * 0.5f - size / 2f; val qy = y + 0.25f + sy * 0.5f - size / 2f
                    var inside = false; var j = 15
                    for (i in 0 until 16) { if ((pz[i] > qy) != (pz[j] > qy) && qx < (px[j] - px[i]) * (qy - pz[i]) / (pz[j] - pz[i]) + px[i]) inside = !inside; j = i }
                    if (inside) cov++
                }
                out.put((cov * 255 / 4).toByte())
            }
            out.flip(); return out
        }

        const val BOX_VS = """
layout(location = 0) in vec3 aPos;
layout(location = 4) in vec4 aInst;   // centre, scale
layout(location = 5) in vec3 aCol;
uniform mat4 uViewProj; uniform vec3 uShape; uniform float uRotY;
out vec3 vC; out vec3 vW;
void main() {
  vec3 p = aPos * uShape * aInst.w;
  float c = cos(uRotY), s = sin(uRotY);
  p = vec3(c * p.x + s * p.z, p.y, -s * p.x + c * p.z);
  vW = aInst.xyz + p; vC = aCol;
  gl_Position = uViewProj * vec4(vW, 1.0);
}"""
        const val BOX_FS = Shaders.LIGHT + """
in vec3 vC; in vec3 vW;
uniform float uAlpha, uFog; uniform vec3 uCam;
void main() { vec3 c = vC; if (uFog > 0.5) c = fog(c, length(uCam - vW)); fragColor = vec4(c, uAlpha); }"""

        const val RING_VS = """
layout(location = 0) in vec3 aPos;
layout(location = 4) in vec4 aInst;   // centre, scale
layout(location = 5) in vec4 aCol;    // colour, opacity
uniform mat4 uViewProj;
out vec4 vC; out vec3 vW;
void main() { vW = aInst.xyz + vec3(aPos.x * aInst.w, aPos.y, aPos.z * aInst.w); vC = aCol; gl_Position = uViewProj * vec4(vW, 1.0); }"""
        const val FLAT_FS = Shaders.LIGHT + """
in vec4 vC; in vec3 vW;
uniform vec3 uCam;
void main() { fragColor = vec4(fog(vC.rgb, length(uCam - vW)), vC.a); }"""

        const val STAR_VS = """
layout(location = 0) in vec2 aCorner;
layout(location = 4) in vec4 aInst;   // centre, size
layout(location = 5) in vec4 aCol;    // colour, opacity
layout(location = 3) in float aRot;
uniform mat4 uView, uProj;
out vec2 vUv; out vec4 vC;
void main() {
  float c = cos(aRot), s = sin(aRot);
  vec2 q = vec2(c * aCorner.x - s * aCorner.y, s * aCorner.x + c * aCorner.y);
  vec4 mv = uView * vec4(aInst.xyz, 1.0); mv.xy += q * aInst.w * 0.5;
  vUv = aCorner * 0.5 + 0.5; vC = aCol; gl_Position = uProj * mv;
}"""
        const val STAR_FS = """
in vec2 vUv; in vec4 vC;
uniform sampler2D uTex;
void main() { fragColor = vec4(vC.rgb, vC.a * texture(uTex, vUv).r); }"""

        const val BEAM_VS = """
layout(location = 0) in vec3 aPos;
layout(location = 3) in vec2 aUv;
uniform mat4 uViewProj; uniform vec4 uPos;   // base, width scale
out vec2 vUv;
void main() { vUv = aUv; gl_Position = uViewProj * vec4(uPos.xyz + vec3(aPos.x * uPos.w, aPos.y, aPos.z * uPos.w), 1.0); }"""
        const val BEAM_FS = """
in vec2 vUv;
uniform vec3 uC; uniform float uK;
void main() { fragColor = vec4(uC * pow(1.0 - vUv.y, 3.0) * uK * 0.9, 1.0); }"""
    }
}
