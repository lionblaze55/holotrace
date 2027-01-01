/*
 * Light walls (wakes). Each cycle's wall lives in a ring of fixed slots, one per wake segment
 * (slot = 1 + n % SLOTS), plus slot 0 for the live piece between the last segment and the cycle.
 * Each frame only the slots that changed are rewritten and uploaded.
 *
 * Every slot is the wall itself (6 vertices) and a hairline along its top (6 more). The hairline
 * keeps the same width on screen at any distance, so a wall seen end on (your own, from the chase
 * camera) still shows as a thin bright line.
 *
 * Walls are slightly see-through, and are drawn in no particular order. So that a far wall is never
 * painted over a near one, each wall hides what is drawn behind it afterwards (State.ALPHA_COVERING):
 * you see the deck, cycles and scenery through a wall, but not always another wall. Your own wall
 * is the exception. It fades out beside the camera, so it is drawn last and hides nothing.
 *
 * Ported from makeTrailMesh, trailMaterial and updateTrail in the web version's render.js.
 */
package io.github.lionblaze55.holotrace.core.gfx

import io.github.lionblaze55.holotrace.core.gfx.world.Col
import io.github.lionblaze55.holotrace.core.sim.Cycle
import java.util.Arrays
import kotlin.math.abs

/** How a wall is patterned, by the design's trail style. */
object TrailStyle {
    fun of(id: String?): Int = when (id) { "twin" -> 1; "lattice" -> 2; "ember" -> 3; else -> 0 }
}

/** Shared trail shader and the UV pattern every trail uses. */
class TrailKit(gl: Gl) {
    val prog = Program(gl, "trail", VS, FS)
    /** UVs for every slot: x picks the hairline's side, y is 0 at the foot, 1 on top, 2 on the hairline. */
    val uv: FloatArray = FloatArray((SLOTS + 1) * SLOT_V * 2).also { u ->
        var i = 0
        while (i < (SLOTS + 1) * SLOT_V) {
            u[(i + 2) * 2 + 1] = 1f; u[(i + 4) * 2 + 1] = 1f; u[(i + 5) * 2 + 1] = 1f
            for (k in 6 until 12) { u[(i + k) * 2 + 1] = 2f; u[(i + k) * 2] = if (k == 8 || k == 10 || k == 11) 1f else -1f }
            i += SLOT_V
        }
    }

    companion object {
        const val SLOTS = 1024
        const val SLOT_V = 12
        /** Floats per slot: 12 vertices of x, y, z, distance-along. */
        const val QUAD = SLOT_V * 4
        /** Wall height in metres, the same for everyone: about as tall as a back wheel. Hits don't use it (see Walls.kt). */
        const val WALL_H = 1.15f
        /** The hairline is this many pixels wide on screen. */
        const val CAP_PX = 2f

        const val VS = """
layout(location = 0) in vec3 aPos;
layout(location = 2) in float aAlong;
layout(location = 3) in vec2 aUv;
uniform mat4 uViewProj; uniform float uHead, uPxw, uLift; uniform vec3 uTyre;
out vec2 vUv; out float vAlong, vH; out vec3 vW;
void main() {
  vUv = aUv; vAlong = aAlong;
  vec3 p = aPos;
  // the wall runs level into the back tyre; behind a smaller tyre it slopes down to it, too gently to notice
  float drop = max(0.0, $WALL_H - 2.0 * uTyre.z) * (1.0 - smoothstep(0.0, 10.0, uHead - aAlong));
  p.y += uLift * (1.0 - smoothstep(0.0, 6.0, uHead - aAlong));   // in a jump, up or down to where the tyre is
  p.y -= drop * step(0.5, aUv.y);
  vH = step(0.5, aUv.y) * ($WALL_H - drop);   // height above the deck
  vW = p;
  gl_Position = uViewProj * vec4(p, 1.0);
  if (aUv.y > 1.5) gl_Position.x += aUv.x * uPxw * gl_Position.w;
}"""

        const val FS = """
in vec2 vUv; in float vAlong, vH; in vec3 vW;
uniform vec3 uColor, uCam, uTyre; uniform float uTime, uStyle, uSpecial, uAlpha, uDerez, uOwn, uTail;
vec3 hue(float h) { return clamp(abs(mod(h * 6.0 + vec3(0, 4, 2), 6.0) - 3.0) - 1.0, 0.0, 1.0); }
void main() {
  // the wall starts at the back of the rear tyre and follows its curve (uTyre: the axle's and the tyre's
  // back edge's distance along, and the tyre's radius)
  float up = vH / uTyre.z - 1.0;
  if (vAlong > mix(uTyre.x, uTyre.y, sqrt(max(0.0, 1.0 - up * up)))) discard;
  float v = vUv.y;
  float top = step(0.88, v), bot = step(v, 0.07);
  float body = 0.8;
  if (uStyle > 0.5 && uStyle < 1.5) { body = 0.44 + 0.46 * step(abs(v - 0.5), 0.14); }
  else if (uStyle > 1.5 && uStyle < 2.5) {
    float g = abs(fract(vAlong * 0.45 + v * 0.9) - 0.5);
    float g2 = abs(fract(vAlong * 0.45 - v * 0.9) - 0.5);
    body = 0.44 + 0.46 * max(step(g, 0.07), step(g2, 0.07));
  }
  else if (uStyle > 2.5) { body = 0.44 + 0.46 * step(v, 0.35 + 0.3 * abs(fract(vAlong * 0.35 - uTime * 0.8) - 0.5) * 2.0); }
  vec3 c = uColor;
  if (uSpecial > 0.5 && uSpecial < 1.5) c = hue(floor(fract(vAlong * 0.01 + uTime * 0.08) * 8.0) / 8.0) * 0.8 + 0.25;
  else if (uSpecial > 1.5) c = mix(vec3(1.0, 0.55, 0.15), vec3(1.0, 0.92, 0.55), step(0.5, fract(vAlong * 0.08 - uTime * 0.6)));
  float a = clamp(body + top + bot, 0.0, 1.0) * uAlpha;
  vec3 outc = mix(c * 1.1, vec3(1.0), max(top, bot * 0.45)) * (1.0 + top * 0.25);   // white along the top edge, a paler line along the foot
  float ink = step(0.8, v) * (1.0 - top); outc = mix(outc, c * 0.3, ink); a = max(a, ink * uAlpha);
  float cap = step(1.5, v); if (cap > 0.5) { outc = mix(c, vec3(1.0), 0.55) * 1.2; a = uAlpha; v = 0.95; }   // the hairline along the top
  // The oldest end of the wall sizzles away: over its last few metres the wall breaks into blocks
  // that wink out, with a bright fizzing line of blocks just about to go, so you can see at a
  // glance where a wall ends.
  float tk = clamp((vAlong - uTail) / 7.0, 0.0, 1.0);
  if (tk < 1.0) {
    vec2 tc = floor(vec2(vAlong * 2.4, v * 6.0)); float tr = fract(sin(dot(tc, vec2(41.3, 289.1))) * 43758.5453);
    float th = tk * 1.15 - 0.1 + 0.07 * sin(uTime * 9.0 + tr * 20.0);
    float keep = step(tr, th);
    float fizz = step(tr, th + 0.14) - keep;
    a = a * keep + fizz * uAlpha * (0.55 + 0.45 * sin(uTime * 31.0 + tr * 50.0));
    outc = mix(outc, mix(c, vec3(1.0), 0.6) * 1.35, fizz);
  }
  // a dead rider's wall breaks up into flickering blocks while it derezzes
  if (uDerez > 0.5) {
    vec2 cell = floor(vec2(vAlong * 1.6, v * 5.0));
    float r = fract(sin(dot(cell, vec2(12.9898, 78.233))) * 43758.5453);
    a *= step(0.5 + 0.35 * sin(uTime * 11.0 + r * 30.0), r + 0.2);
    outc = mix(outc, vec3(1.0), 0.3 * step(0.8, r));
  }
  // the rider's own wall thins out right beside the camera, so it frames the view without covering it
  if (uOwn > 0.5 && cap < 0.5) a *= 0.24 + 0.76 * smoothstep(2.0, 9.0, distance(vW, uCam));
  if (a < 0.02) discard;   // gaps hide nothing behind them
  fragColor = vec4(outc, a);
}"""
    }
}

/**
 * A wake colour that reads against the dark blue deck: deep colours (blues, purples, reds) carry
 * little brightness however saturated they are, so they are lifted toward white until they are
 * bright enough. The hue stays recognisable.
 */
fun wakeColour(c: Col): Col {
    val l = 0.2126f * c.r + 0.7152f * c.g + 0.0722f * c.b; val want = 0.56f
    if (l >= want) return c
    val t = (want - l) / (1 - l)
    return Col(c.r + (1 - c.r) * t, c.g + (1 - c.g) * t, c.b + (1 - c.b) * t)
}

/** One cycle's wall on the GPU. */
class TrailGpu(private val gl: Gl, private val kit: TrailKit, val color: Col, val style: Int, val special: Int, val own: Boolean) {
    private val vao = gl.genVertexArray()
    private val vbo = gl.genBuffer()
    private val uvbo = gl.genBuffer()
    private val nv = (TrailKit.SLOTS + 1) * TrailKit.SLOT_V
    private val d = FloatArray(nv * 4)
    private val buf = Buffers.floats(nv * 4)
    private var head = 0
    private var tail = 0
    /** One past the highest slot in use: how much to draw. */
    private var hi = 1
    /** What [hi] was before a rebuild: the old wall fills the buffer that far, and has to be wiped. */
    private var wipe = 0
    private var epoch = -1
    private var live = false
    /** Slots changed since the last upload. */
    private val dirty = BooleanArray(TrailKit.SLOTS + 1)
    private var dirtyN = 0
    private var full = true
    /** The wall's oldest end, distance along in metres, eased between segment steps. */
    private var tailSmooth = 0f
    /** Where the wall starts: the back wheel's axle and its back edge, as distances along. */
    private var axle = 1e9f
    private var edge = 1e9f

    private var tyre = 0.6f
    /** In a jump, how far the back tyre is above the path the cycle's middle took there (it tilts as it flies). */
    private var lift = 0f

    init {
        gl.bindVertexArray(vao)
        gl.bindBuffer(Gl.ARRAY_BUFFER, vbo); gl.bufferData(Gl.ARRAY_BUFFER, nv * 16, null, Gl.DYNAMIC_DRAW)
        gl.enableVertexAttribArray(Attr.POS); gl.vertexAttribPointer(Attr.POS, 3, Gl.FLOAT, false, 16, 0)
        gl.enableVertexAttribArray(Attr.COL); gl.vertexAttribPointer(Attr.COL, 1, Gl.FLOAT, false, 16, 12)
        gl.bindBuffer(Gl.ARRAY_BUFFER, uvbo); gl.bufferData(Gl.ARRAY_BUFFER, nv * 8, Buffers.floats(kit.uv), Gl.STATIC_DRAW)
        gl.enableVertexAttribArray(Attr.UV); gl.vertexAttribPointer(Attr.UV, 2, Gl.FLOAT, false, 8, 0)
        gl.bindVertexArray(0)
    }

    private fun clearSlot(slot: Int) { d.fill(0f, slot * TrailKit.QUAD, slot * TrailKit.QUAD + TrailKit.QUAD); mark(slot) }
    private fun mark(slot: Int) { if (!dirty[slot]) { dirty[slot] = true; dirtyN++ } }

    /** Writes the wall from (ax, ay, az) to (bx, by, bz) into [slot]; [la] is the distance along at its start. */
    private fun quad(slot: Int, ax: Float, ay: Float, az: Float, bx: Float, by: Float, bz: Float, la: Float) {
        val o = slot * TrailKit.QUAD; val lb = la + 1.6f; val h = TrailKit.WALL_H
        fun p(i: Int, x: Float, y: Float, z: Float, l: Float) {
            val q = o + i * 4
            d[q] = x; d[q + 1] = y; d[q + 2] = z; d[q + 3] = l
        }
        p(0, ax, ay, az, la); p(1, bx, by, bz, lb); p(2, bx, by + h, bz, lb)
        p(3, ax, ay, az, la); p(4, bx, by + h, bz, lb); p(5, ax, ay + h, az, la)
        val ya = ay + h + 0.012f; val yb = by + h + 0.012f
        p(6, ax, ya, az, la); p(7, bx, yb, bz, lb); p(8, bx, yb, bz, lb)
        p(9, ax, ya, az, la); p(10, bx, yb, bz, lb); p(11, ax, ya, az, la)
        if (slot >= hi) hi = slot + 1
        mark(slot)
    }

    /**
     * Brings the wall up to date with cycle [c], whose back wheel has its axle [back] metres behind its
     * middle and a [radius] metre tyre. In a jump, [flying] is 1 and [tyreY] is how high that tyre is;
     * [flying] eases to 0 on the ground. [epochNow] changes when every wall must be rebuilt (new round,
     * arena collapse).
     */
    fun update(c: Cycle, back: Float, radius: Float, tyreY: Float, flying: Float, epochNow: Int) {
        tyre = radius
        // (a shattered rider's wall stays as it was)
        if (c.alive) { axle = c.wakeAt(back.toDouble(), c.rx, c.rz).toFloat() * 1.6f; edge = c.wakeAt((back + radius).toDouble(), c.rx, c.rz).toFloat() * 1.6f }
        lift = if (c.alive) (tyreY - c.wakeY(edge / 1.6)).toFloat() * flying else 0f
        val segs = c.segs; val M = TrailKit.SLOTS
        val first = if (segs.isNotEmpty()) segs.first().n else c.segN
        val last = if (segs.isNotEmpty()) segs.last().n else first - 1
        fun put(i: Int) {
            val s = segs[i]; val slot = 1 + s.n % M
            if (s.dead) clearSlot(slot)
                else quad(slot, s.ax.toFloat(), s.ay.toFloat(), s.az.toFloat(), s.bx.toFloat(), s.by.toFloat(), s.bz.toFloat(), s.n * 1.6f)
        }
        val rebuild = epoch != epochNow || last + 1 < head || first < tail || last - head >= M
        if (rebuild) {
            d.fill(0f)
            wipe = maxOf(wipe, hi)
            hi = 1
            epoch = epochNow
            full = true
            for (i in maxOf(0, segs.size - M) until segs.size) put(i)
        } else {
            // slots whose segment has expired (unless a newer segment already took the slot)
            val e = minOf(first, tail + M)
            for (n in tail until e) if (n + M >= head) clearSlot(1 + n % M)
            var i = segs.size; while (i > 0 && segs[i - 1].n >= head) i--
            while (i < segs.size) { put(i); i++ }
        }
        tail = first; head = last + 1
        // where the oldest end of the wall is (distance along), smoothed so the sizzle glides
        val target = first * 1.6f
        tailSmooth = if (abs(target - tailSmooth) > 20f) target else tailSmooth + (target - tailSmooth) * 0.12f
        val isLive = c.alive && c.emitting
        if (isLive) quad(0, c.lpx.toFloat(), c.lpy.toFloat(), c.lpz.toFloat(), c.rx.toFloat(), c.ry.toFloat(), c.rz.toFloat(), c.segN * 1.6f)
        else if (live) clearSlot(0)
        live = isLive
        upload()
    }

    private fun upload() {
        if (!full && dirtyN == 0) return
        gl.bindBuffer(Gl.ARRAY_BUFFER, vbo)
        if (full || dirtyN > 48) {
            val n = maxOf(hi, wipe) * TrailKit.QUAD
            buf.clear(); buf.put(d, 0, n); buf.flip()
            gl.bufferSubData(Gl.ARRAY_BUFFER, 0, n * 4, buf)
            wipe = 0
        } else {
            for (slot in 0 until hi) if (dirty[slot]) {
                val o = slot * TrailKit.QUAD
                buf.clear(); buf.put(d, o, TrailKit.QUAD); buf.flip()
                gl.bufferSubData(Gl.ARRAY_BUFFER, o * 4, TrailKit.QUAD * 4, buf)
            }
        }
        Arrays.fill(dirty, false); dirtyN = 0; full = false
    }

    /**
     * Draws the wall. [alive] picks the derez flicker for a dead rider's wall; [alpha] fades it (0.55 for
     * reflections).
     */
    fun draw(f: FrameCtx, sc: StateCache, alive: Boolean, alpha: Float = 1f, mirror: Boolean = false) {
        sc.apply(if (own || mirror) State.ALPHA else State.ALPHA_COVERING, mirror)
        val p = kit.prog
        p.use()
        p.m4("uViewProj", if (mirror) f.mirrorViewProj else f.viewProj)
        p.f3("uColor", color.r, color.g, color.b); p.f3("uCam", f.cam[0], f.cam[1], f.cam[2])
        p.f1("uTime", f.time); p.f1("uStyle", style.toFloat()); p.f1("uSpecial", special.toFloat())
        p.f1("uAlpha", alpha); p.f1("uDerez", if (alive) 0f else 1f); p.f1("uOwn", if (own && !mirror) 1f else 0f)
        p.f1("uHead", if (alive) edge else 1e9f)
        p.f3("uTyre", axle, edge, tyre); p.f1("uLift", lift)
        p.f1("uPxw", TrailKit.CAP_PX / f.width)
        p.f1("uTail", tailSmooth)
        gl.bindVertexArray(vao)
        gl.drawArrays(Gl.TRIANGLES, 0, hi * TrailKit.SLOT_V)
    }

    fun delete() { gl.deleteVertexArray(vao); gl.deleteBuffer(vbo); gl.deleteBuffer(uvbo) }
}
