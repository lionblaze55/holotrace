/*
 * Drawing cycles and riders: uploading each design's model once, animating the lean, pitch,
 * suspension and rider, and drawing with the design's palette.
 * Ported from buildBike, animateBike and the cycle part of renderFrame in the web version.
 */
package io.github.lionblaze55.holotrace.core.gfx

import io.github.lionblaze55.holotrace.core.data.Design
import io.github.lionblaze55.holotrace.core.gfx.geom.Prims
import io.github.lionblaze55.holotrace.core.gfx.model.CycleModel
import io.github.lionblaze55.holotrace.core.gfx.model.MODEL_SCALE
import io.github.lionblaze55.holotrace.core.gfx.model.MeshData
import io.github.lionblaze55.holotrace.core.gfx.model.ModelMesh
import io.github.lionblaze55.holotrace.core.gfx.model.cycleModel
import io.github.lionblaze55.holotrace.core.gfx.model.glowRgb
import io.github.lionblaze55.holotrace.core.gfx.model.palette
import io.github.lionblaze55.holotrace.core.gfx.world.Col
import kotlin.math.PI
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt

/** One part of a model (body, upper body or head) on the GPU. */
class PartGpu(gl: Gl, m: ModelMesh) {
    private fun up(gl: Gl, d: MeshData?) = d?.let {
        GpuMesh(gl, listOf(Attr.POS to 3, Attr.NRM to 3, Attr.COL to 1), GpuMesh.interleave(it.pos to 3, it.nrm to 3, it.slot to 1), null)
    }
    val lit = up(gl, m.lit)
    val unlit = up(gl, m.unlit)
    val holo = up(gl, m.holo)
    val ink = m.outline?.let { GpuMesh(gl, listOf(Attr.POS to 3, Attr.NRM to 3), GpuMesh.interleave(it.pos to 3, it.nrm to 3), it.idx) }
    fun delete() {
        lit?.delete()
        unlit?.delete()
        holo?.delete()
        ink?.delete()
    }
}

/** A whole [CycleModel] on the GPU. */
class CycleGpu(gl: Gl, val model: CycleModel) {
    val body = PartGpu(gl, model.body)
    val upper = PartGpu(gl, model.upper)
    val head = PartGpu(gl, model.head)
    fun delete() { body.delete(); upper.delete(); head.delete() }
}

/**
 * The springs that make a cycle feel alive: it rolls into turns, tips back under acceleration,
 * dives under braking, squats on landing; the rider tucks on boost and looks into turns.
 * A trike ([trike]) stays flat in turns; its rider leans in harder to hold it down.
 */
class CycleAnim(val trike: Boolean = false) {
    var roll = 0f; var rollV = 0f
    var pitch = 0f; var pitchV = 0f
    var sq = 0f; var sqV = 0f
    var pv = Float.NaN
    var acc = 0f
    var air = false
    var head = 0f
    /** Extra roll from the track's banking. */
    var bank = 0f
    // results, read when drawing
    var leanX = 0f; var leanZ = 0f; var leanY = 0f
    var upX = 0f; var upZ = 0f; var upY = 0f
    var headX = 0f; var headY = 0f; var headZ = 0f
    var boosting = false
    /** Flame flicker. */
    var pulse = 1f

    /** A spring toward [target] with stiffness [k] and damping [c]; returns the new value. */
    private inline fun spring(get: () -> Float, set: (Float) -> Unit, getV: () -> Float, setV: (Float) -> Unit, target: Float, k: Float, c: Float, dt: Float): Float {
        setV(getV() + ((target - get()) * k - getV() * c) * dt); set(get() + getV() * dt); return get()
    }

    /**
     * Advances by [dt] seconds. [steer] is -1..1, [v] the speed, [airborne] in a jump, [vy] the
     * vertical speed, [boost] boosting or surging. [time] drives the idle shake.
     */
    fun step(steer: Float, v: Float, airborne: Boolean, vy: Float, boost: Boolean, dt: Float, time: Float) {
        val d = min(dt, 0.033f)
        if (pv.isNaN()) pv = v
        acc += ((v - pv) / max(d, 0.001f) - acc) * min(1f, d * 6); pv = v
        var pt = (acc * 0.0035f).coerceIn(-0.07f, 0.09f) + (if (boost) 0.03f else 0f)
        if (airborne) pt = (vy * 0.03f).coerceIn(-0.4f, 0.36f)
        if (air && !airborne) { sqV = -2.2f; pitchV -= 1.4f }      // landing: compress and nod
        air = airborne
        val rollTo = if (trike) 0f else steer * (if (airborne) 0.25f else 0.58f)
        val r = spring({ roll }, { roll = it }, { rollV }, { rollV = it }, rollTo, 70f, 11f, d)
        leanX = r + bank
        leanZ = spring({ pitch }, { pitch = it }, { pitchV }, { pitchV = it }, pt, 60f, 10f, d)
        leanY = max(-0.16f, spring({ sq }, { sq = it }, { sqV }, { sqV = it }, 0f, 180f, 14f, d)) + (if (v < 4) sin(time * 46) * 0.006f else 0f)
        // rider: tuck on boost, sit up in the air and under braking, lean and look into the turn
        val tuck = if (boost) -0.1f else if (airborne) 0.14f else (-acc * 0.006f).coerceIn(-0.02f, 0.1f)
        upZ += (tuck - upZ) * min(1f, d * 7)
        upX += ((if (trike) steer * 0.3f else steer * 0.16f + roll * 0.18f) - upX) * min(1f, d * 7)
        upY = min(0f, sq) * 0.5f
        head += (steer - head) * min(1f, d * 5)
        headY = -head * 0.55f; headX = -head * 0.18f; headZ = -upZ * 0.8f + (if (boost) 0.06f else 0f)
        boosting = boost
        pulse = 1 + 0.08f * sin(time * 38)
    }
}

/** Matrices for one cycle in one frame. */
class CyclePose {
    val root = FloatArray(16)
    val lean = FloatArray(16)
    val upper = FloatArray(16)
    val head = FloatArray(16)
    private val t = FloatArray(16)
    private val t2 = FloatArray(16)

    /**
     * Works out the matrices for a cycle at (x, y, z) heading [h] radians, grown to [sc] (stretched
     * upward by [stretch] while it materialises), with animation [a] and model [m].
     */
    fun set(x: Float, y: Float, z: Float, h: Float, sc: Float, stretch: Float, a: CycleAnim, m: CycleModel) {
        Mat4.compose(root, x, y, z, 0f, -h, 0f, sc, sc * stretch, sc)
        // the model is built in its own units: scale it, then lean it about the ground point
        Mat4.compose(t, 0f, 0f, 0f, 0f, 0f, 0f, MODEL_SCALE, MODEL_SCALE, MODEL_SCALE)
        Mat4.mul(t2, root, t)
        Mat4.compose(t, 0f, a.leanY, 0f, a.leanX, 0f, a.leanZ, 1f, 1f, 1f)
        Mat4.mul(lean, t2, t)
        Mat4.compose(t, m.upperPos[0], m.upperPos[1] + a.upY, m.upperPos[2], a.upX, 0f, a.upZ, 1f, 1f, 1f)
        Mat4.mul(upper, lean, t)
        Mat4.compose(t, m.headPos[0], m.headPos[1], m.headPos[2], a.headX, a.headY, a.headZ, 1f, 1f, 1f)
        Mat4.mul(head, upper, t)
    }
}

/** Shader programs and shared meshes for drawing cycles and pickups. */
class CycleKit(private val gl: Gl) {
    val lit = Program(gl, "modelLit", Shaders.MODEL_VS, Shaders.MODEL_LIT_FS)
    val unlit = Program(gl, "modelUnlit", Shaders.MODEL_VS, Shaders.MODEL_UNLIT_FS)
    val ink = Program(gl, "ink", Shaders.INK_VS, Shaders.INK_FS)
    val solid = Program(gl, "solid", SOLID_VS, SOLID_FS)
    val shadow = Program(gl, "shadow", SHADOW_VS, SHADOW_FS)
    /** A unit quad lying flat on the ground, for shadows. */
    val quad = GpuMesh(gl, listOf(Attr.POS to 3, Attr.NRM to 3), Prims.plane(1f, 1f).rotateX((-PI / 2).toFloat()).let { GpuMesh.interleave(it.pos to 3, it.nrm to 3) }, null)
    /** The boost flame: an open cone pointing back. */
    val flame = mesh(Prims.cone(0.11f, 1.7f, 6, 1, openEnded = true).rotateZ((PI / 2).toFloat()).translate(-0.85f, 0f, 0f))
    /** The shield: a geodesic sphere drawn as lines. */
    val shield = GpuMesh(gl, listOf(Attr.POS to 3, Attr.NRM to 3), icoLines(2.8f), null)
    /** The slipstream bubble: a unit sphere, stretched round the cycle when drawn. */
    val bubble = mesh(Prims.sphere(1f, 28, 14))
    val bubbleProg = Program(gl, "bubble", BUBBLE_VS, BUBBLE_FS)
    /** Pickup crystal and its ring. */
    val crystal = mesh(Prims.octahedron(0.9f).flatten())
    val pickupRing = mesh(Prims.torus(1.5f, 0.06f, 4, 24))

    private val cache = LinkedHashMap<String, CycleGpu>()

    private fun mesh(g: io.github.lionblaze55.holotrace.core.gfx.geom.Geo) = GpuMesh(gl, listOf(Attr.POS to 3, Attr.NRM to 3), GpuMesh.interleave(g.pos to 3, g.nrm to 3), null)

    /** The GPU model for design [d], uploaded on first use. */
    fun gpuFor(d: Design): CycleGpu {
        val m = cycleModel(d)
        return cache.getOrPut(m.key) { CycleGpu(gl, m) }
    }

    private val keep = HashSet<String>()
    /** How many models are cached; [trim] only needs calling past a dozen. */
    val cached get() = cache.size

    /** Frees models no longer used by any of [inUse] (once more than a dozen are cached). */
    fun trim(inUse: Collection<CycleGpu>) {
        keep.clear(); for (g in inUse) keep += g.model.key
        val it = cache.entries.iterator()
        while (it.hasNext()) { val e = it.next(); if (e.key !in keep && cache.size > 12) { e.value.delete(); it.remove() } }
    }

    /** Sets up [solid] for a mesh drawn with model matrix [m] in colour [c]: [lit] shades it, [e] adds glow. */
    fun solid(f: FrameCtx, m: FloatArray, c: Col, alpha: Float, lit: Boolean, e: Col = Col.BLACK, mirror: Boolean = false) {
        solid.use()
        solid.m4("uViewProj", if (mirror) f.mirrorViewProj else f.viewProj); solid.m4("uModel", m)
        solid.f4("uColor", c.r, c.g, c.b, alpha); solid.f3("uEmissive", e.r, e.g, e.b); solid.f1("uLit", if (lit) 1f else 0f)
        solid.f3("uCam", f.cam[0], f.cam[1], f.cam[2])
    }

    /**
     * Draws a posed cycle. [pal] is its palette; [ghost] draws it see-through (phasing or just
     * respawned) at [ghostAlpha]; [ink] adds the outline (close cycles only).
     */
    fun drawCycle(
        f: FrameCtx, sc: StateCache, g: CycleGpu, pose: CyclePose, pal: FloatArray, pass: CyclePass, ghost: Boolean, ghostAlpha: Float,
        ink: Boolean, mirror: Boolean = false,
    ) {
        val vp = if (mirror) f.mirrorViewProj else f.viewProj
        fun part(p: Program, mesh: GpuMesh?, m: FloatArray, alpha: Float) {
            if (mesh == null) return
            p.m4("uModel", m); p.f1("uAlpha", alpha); mesh.draw()
        }
        fun begin(p: Program) {
            p.use()
            p.m4("uViewProj", vp)
            p.f3("uCam", f.cam[0], f.cam[1], f.cam[2])
            p.v3(gl, "uPal", pal)
        }
        when (pass) {
            CyclePass.SOLID -> if (!ghost) {
                sc.apply(State.OPAQUE, mirror)
                begin(lit)
                part(lit, g.body.lit, pose.lean, 1f)
                part(lit, g.upper.lit, pose.upper, 1f)
                part(lit, g.head.lit, pose.head, 1f)
                begin(unlit)
                part(unlit, g.body.unlit, pose.lean, 1f)
                part(unlit, g.upper.unlit, pose.upper, 1f)
                part(unlit, g.head.unlit, pose.head, 1f)
                if (ink && !mirror) {
                    sc.apply(INK_STATE)
                    this.ink.use()
                    this.ink.m4("uView", f.view); this.ink.m4("uProj", f.proj)
                    this.ink.f1("uAlpha", 1f)
                    g.body.ink?.let { this.ink.m4("uModel", pose.lean); it.draw() }
                    g.upper.ink?.let { this.ink.m4("uModel", pose.upper); it.draw() }
                    g.head.ink?.let { this.ink.m4("uModel", pose.head); it.draw() }
                }
            }
            CyclePass.SEE_THROUGH -> {
                sc.apply(State.ALPHA, mirror)
                if (ghost) {
                    begin(lit)
                    part(lit, g.body.lit, pose.lean, ghostAlpha)
                    part(lit, g.upper.lit, pose.upper, ghostAlpha)
                    part(lit, g.head.lit, pose.head, ghostAlpha)
                    begin(unlit); part(unlit, g.body.unlit, pose.lean, ghostAlpha + 0.15f)
                    part(unlit, g.upper.unlit, pose.upper, ghostAlpha + 0.15f)
                    part(unlit, g.head.unlit, pose.head, ghostAlpha + 0.15f)
                }
                // the energy lining the wheels, added on top so it glows
                sc.apply(State.ADD, mirror); begin(unlit)
                part(unlit, g.body.holo, pose.lean, if (ghost) 0.2f else 0.6f)
            }
        }
    }

    companion object {
        /** The outline pass draws back faces only. */
        private val INK_STATE = State(cull = Cull.FRONT)
        /** Line segments (with dummy normals) of a radius-[r] icosahedron subdivided once, like three.js IcosahedronGeometry(r, 1) in wireframe. */
        fun icoLines(r: Float): FloatArray {
            val t = ((1 + sqrt(5.0)) / 2).toFloat()
            val v = floatArrayOf(-1f, t, 0f, 1f, t, 0f, -1f, -t, 0f, 1f, -t, 0f, 0f, -1f, t, 0f, 1f, t, 0f, -1f, -t, 0f, 1f, -t, t, 0f, -1f, t, 0f, 1f, -t, 0f, -1f, -t, 0f, 1f)
            val idx = intArrayOf(
                0, 11, 5, 0, 5, 1, 0, 1, 7, 0, 7, 10, 0, 10, 11, 1, 5, 9, 5, 11, 4, 11, 10, 2, 10, 7, 6, 7, 1, 8, 3, 9, 4, 3, 4, 2, 3, 2, 6,
                3, 6, 8, 3, 8, 9, 4, 9, 5, 2, 4, 11, 6, 2, 10, 8, 6, 7, 9, 8, 1,
            )
            fun p(i: Int) = floatArrayOf(v[i * 3], v[i * 3 + 1], v[i * 3 + 2])
            fun norm(a: FloatArray): FloatArray { val l = sqrt(a[0] * a[0] + a[1] * a[1] + a[2] * a[2]); return floatArrayOf(a[0] / l * r, a[1] / l * r, a[2] / l * r) }
            fun mid(a: FloatArray, b: FloatArray) = norm(floatArrayOf((a[0] + b[0]) / 2, (a[1] + b[1]) / 2, (a[2] + b[2]) / 2))
            val out = ArrayList<Float>()
            fun line(a: FloatArray, b: FloatArray) {
                for (q in arrayOf(a, b)) {
                    out += q[0]; out += q[1]; out += q[2]
                    out += 0f; out += 1f; out += 0f
                }
            }
            for (f in 0 until 20) {
                val a = norm(p(idx[f * 3])); val b = norm(p(idx[f * 3 + 1])); val c = norm(p(idx[f * 3 + 2]))
                val ab = mid(a, b); val bc = mid(b, c); val ca = mid(c, a)
                for (tri in arrayOf(arrayOf(a, ab, ca), arrayOf(ab, b, bc), arrayOf(ca, bc, c), arrayOf(ab, bc, ca))) {
                    line(tri[0], tri[1]); line(tri[1], tri[2]); line(tri[2], tri[0])
                }
            }
            return out.toFloatArray()
        }

        /** One colour, optionally toon-lit, with a model matrix. Used for pickups, the flame and the shield. */
        const val SOLID_VS = """
layout(location = 0) in vec3 aPos;
layout(location = 1) in vec3 aNrm;
uniform mat4 uModel, uViewProj;
out vec3 vW; out vec3 vN;
void main() { vec4 w = uModel * vec4(aPos, 1.0); vW = w.xyz; vN = mat3(uModel) * aNrm; gl_Position = uViewProj * w; }"""
        const val SOLID_FS = Shaders.LIGHT + """
in vec3 vW; in vec3 vN;
uniform vec4 uColor; uniform vec3 uEmissive, uCam; uniform float uLit;
void main() {
  vec3 c = uColor.rgb;
  if (uLit > 0.5) { vec3 n = normalize(vN) * (gl_FrontFacing ? 1.0 : -1.0); c = toon(c, n) + uEmissive; }
  fragColor = vec4(fog(c, length(uCam - vW)), uColor.a);
}"""
        /** The slipstream bubble. Passes the sphere's own position on, for the streams of air. */
        const val BUBBLE_VS = """
layout(location = 0) in vec3 aPos;
layout(location = 1) in vec3 aNrm;
uniform mat4 uModel, uViewProj;
out vec3 vW; out vec3 vN; out vec3 vL;
void main() { vec4 w = uModel * vec4(aPos, 1.0); vW = w.xyz; vN = mat3(uModel) * aNrm; vL = aPos; gl_Position = uViewProj * w; }"""
        /**
         * A see-through halo: bright at its edges, faint across its face, with streams of air sliding
         * back over it. Brightest at the nose. Drawn added on top.
         */
        const val BUBBLE_FS = Shaders.LIGHT + """
in vec3 vW; in vec3 vN; in vec3 vL;
uniform vec4 uColor; uniform vec3 uCam; uniform float uTime;
void main() {
  vec3 v = normalize(uCam - vW); vec3 n = normalize(vN);
  float rim = pow(1.0 - abs(dot(n, v)), 2.2);
  float flow = smoothstep(0.55, 1.0, 0.5 + 0.5 * sin(vL.x * 7.0 + uTime * 16.0 + sin(atan(vL.z, vL.y) * 5.0) * 0.8));
  float nose = 0.5 + 0.5 * smoothstep(-1.0, 1.0, vL.x);
  float e = (rim * 1.1 + 0.05 + flow * 0.35 * (0.3 + rim)) * nose;
  fragColor = vec4(fog(uColor.rgb * e, length(uCam - vW)), uColor.a);
}"""
        /** A soft dark oval under a cycle. */
        const val SHADOW_VS = """
layout(location = 0) in vec3 aPos;
uniform mat4 uModel, uViewProj;
out vec2 vP;
void main() { vP = aPos.xz * 2.0; gl_Position = uViewProj * uModel * vec4(aPos, 1.0); }"""
        const val SHADOW_FS = """
in vec2 vP;
uniform vec3 uColor; uniform float uAlpha;
void main() { float r = length(vP);
  float a = r < 0.25 ? mix(1.0, 0.55, r / 0.25) : mix(0.55, 0.0, clamp((r - 0.25) / 0.75, 0.0, 1.0));
  fragColor = vec4(uColor, a * uAlpha); }"""
    }
}

/** Colours derived from a design, worked out once per design. */
class CycleLook(d: Design) {
    val palette: FloatArray = palette(d)
    /** The light colour: exhaust, underglow, effects. */
    val light: Col = Col.hex(glowRgb(d))
    /** The wake colour, lifted to read against the deck. */
    val wake: Col = wakeColour(Col.hex(io.github.lionblaze55.holotrace.core.data.Paints.rgb(d.trail)))
    val special: Int = when (io.github.lionblaze55.holotrace.core.data.Paints.byId(d.trail).special) { "prism" -> 1; "solar" -> 2; else -> 0 }
    val style: Int = TrailStyle.of(d.trailStyle)
    /** The flame colour: the light colour, paler. */
    val flame: Col = Col(light.r + (1 - light.r) * 0.35f, light.g + (1 - light.g) * 0.35f, light.b + (1 - light.b) * 0.35f)
}

/** Which part of a cycle to draw: the solid pass comes first, see-through parts after all solid things. */
enum class CyclePass { SOLID, SEE_THROUGH }
