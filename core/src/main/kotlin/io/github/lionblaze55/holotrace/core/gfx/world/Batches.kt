/*
 * Builders that pack static scenery into a few big meshes. Everything in an arena or on a track
 * that never moves and shares a look goes into one batch, so a whole venue is a handful of draw calls.
 */
package io.github.lionblaze55.holotrace.core.gfx.world

import io.github.lionblaze55.holotrace.core.gfx.geom.Geo
import kotlin.math.sqrt

/** A growable float array without boxing. */
class FloatList(cap: Int = 1024) {
    var a = FloatArray(cap); private set
    var size = 0; private set
    fun add(v: Float) { if (size == a.size) a = a.copyOf(a.size * 2); a[size++] = v }
    fun add(x: Float, y: Float, z: Float) { add(x); add(y); add(z) }
    fun toArray(): FloatArray = a.copyOf(size)
    fun clear() { size = 0 }
}

/** An RGB colour with channels from 0 to 1 (may exceed 1 for lights, as the web version did). */
data class Col(val r: Float, val g: Float, val b: Float) {
    operator fun times(k: Float) = Col(r * k, g * k, b * k)
    companion object {
        /** From 0xRRGGBB. */
        fun hex(rgb: Int) = Col(((rgb shr 16) and 255) / 255f, ((rgb shr 8) and 255) / 255f, (rgb and 255) / 255f)
        val BLACK = Col(0f, 0f, 0f)
    }
}

/**
 * Shaded scenery: position, normal, colour and glow (emissive) per vertex, lit by the toon
 * lighting. 12 floats a vertex.
 */
class LitBatch {
    val v = FloatList(4096)
    /** Adds [g] (already placed in the world) with surface colour [c] and glow [e]. */
    fun add(g: Geo, c: Col, e: Col = Col.BLACK) {
        val p = g.pos; val n = g.nrm
        for (i in 0 until g.count) {
            v.add(p[i * 3], p[i * 3 + 1], p[i * 3 + 2]); v.add(n[i * 3], n[i * 3 + 1], n[i * 3 + 2])
            v.add(c.r, c.g, c.b); v.add(e.r, e.g, e.b)
        }
    }
    val empty get() = v.size == 0
    companion object { const val STRIDE = 12 }
}

/**
 * Flat colour scenery that ignores light: position and RGBA per vertex, where A is how much fog
 * applies (1 or 0). 7 floats a vertex. Also used for line batches.
 */
class FlatBatch {
    val v = FloatList(2048)
    fun add(g: Geo, c: Col, fog: Boolean = true) = addPositions(g.pos, c, fog)
    fun addPositions(p: FloatArray, c: Col, fog: Boolean = true) {
        val f = if (fog) 1f else 0f
        for (i in 0 until p.size / 3) { v.add(p[i * 3], p[i * 3 + 1], p[i * 3 + 2]); v.add(c.r, c.g, c.b); v.add(f) }
    }
    /** Adds one line segment. */
    fun line(a: FloatArray, b: FloatArray, c: Col, fog: Boolean = true) {
        val f = if (fog) 1f else 0f
        v.add(a[0], a[1], a[2]); v.add(c.r, c.g, c.b); v.add(f)
        v.add(b[0], b[1], b[2]); v.add(c.r, c.g, c.b); v.add(f)
    }
    val empty get() = v.size == 0
    companion object { const val STRIDE = 7 }
}

/**
 * The visible edges of a shape, as three.js EdgesGeometry finds them: every edge where the two
 * faces meeting along it turn by more than [thresholdDeg], plus edges with only one face.
 * Returns line segment end points (6 floats per segment).
 */
fun edges(g: Geo, thresholdDeg: Float = 1f): FloatArray {
    val p = g.pos
    val thr = kotlin.math.cos(Math.toRadians(thresholdDeg.toDouble())).toFloat()
    // a position key with three.js's precision (4 decimals)
    fun key(i: Int): Long {
        val x = Math.round(p[i * 3] * 1e4).toLong(); val y = Math.round(p[i * 3 + 1] * 1e4).toLong(); val z = Math.round(p[i * 3 + 2] * 1e4).toLong()
        return (x * 73856093L) xor (y * 19349663L) xor (z * 83492791L)
    }
    class E(val a: Int, val b: Int, val nx: Float, val ny: Float, val nz: Float) { var matched = false }
    val map = HashMap<Pair<Long, Long>, E>()
    val out = FloatList()
    val tris = g.count / 3
    for (t in 0 until tris) {
        val i0 = t * 3
        // face normal
        val ax = p[i0 * 3]; val ay = p[i0 * 3 + 1]; val az = p[i0 * 3 + 2]
        val ux = p[(i0 + 1) * 3] - ax; val uy = p[(i0 + 1) * 3 + 1] - ay; val uz = p[(i0 + 1) * 3 + 2] - az
        val wx = p[(i0 + 2) * 3] - ax; val wy = p[(i0 + 2) * 3 + 1] - ay; val wz = p[(i0 + 2) * 3 + 2] - az
        var nx = uy * wz - uz * wy; var ny = uz * wx - ux * wz; var nz = ux * wy - uy * wx
        val l = sqrt(nx * nx + ny * ny + nz * nz); if (l < 1e-12f) continue
        nx /= l; ny /= l; nz /= l
        for (k in 0 until 3) {
            val a = i0 + k; val b = i0 + (k + 1) % 3
            val ka = key(a); val kb = key(b)
            val rev = map[kb to ka]
            if (rev != null && !rev.matched) {
                rev.matched = true
                if (rev.nx * nx + rev.ny * ny + rev.nz * nz <= thr) {
                    out.add(p[rev.a * 3], p[rev.a * 3 + 1], p[rev.a * 3 + 2]); out.add(p[rev.b * 3], p[rev.b * 3 + 1], p[rev.b * 3 + 2])
                }
                map.remove(kb to ka)
            } else if (!map.containsKey(ka to kb)) map[ka to kb] = E(a, b, nx, ny, nz)
        }
    }
    for (e in map.values) if (!e.matched) { out.add(p[e.a * 3], p[e.a * 3 + 1], p[e.a * 3 + 2]); out.add(p[e.b * 3], p[e.b * 3 + 1], p[e.b * 3 + 2]) }
    return out.toArray()
}

/**
 * Textured scenery for special shaders: position and UV per vertex (5 floats). [Ribbon]s,
 * cylinders and quads below fill these.
 */
class UvBatch {
    val v = FloatList(2048)
    fun vert(x: Float, y: Float, z: Float, u: Float, w: Float) { v.add(x, y, z); v.add(u); v.add(w) }
    /** A quad from four corners (counter-clockwise) with matching UVs. */
    fun quad(a: FloatArray, b: FloatArray, c: FloatArray, d: FloatArray, ua: FloatArray, ub: FloatArray, uc: FloatArray, ud: FloatArray) {
        vert(a[0], a[1], a[2], ua[0], ua[1]); vert(b[0], b[1], b[2], ub[0], ub[1]); vert(c[0], c[1], c[2], uc[0], uc[1])
        vert(a[0], a[1], a[2], ua[0], ua[1]); vert(c[0], c[1], c[2], uc[0], uc[1]); vert(d[0], d[1], d[2], ud[0], ud[1])
    }
    /**
     * An open cylinder (no caps) with three.js UVs: u runs around, v from bottom (0) to top (1).
     * The shape is turned by [rx]/[rz] about its base and moved to ([x], [y], [z]); [y0] lifts it inside its own frame first.
     */
    fun cylinder(rt: Float, rb: Float, h: Float, seg: Int, x: Float = 0f, y: Float = 0f, z: Float = 0f, y0: Float = 0f, rx: Float = 0f, rz: Float = 0f) {
        val m = io.github.lionblaze55.holotrace.core.gfx.Mat4.compose(FloatArray(16), x, y, z, rx, 0f, rz, 1f, 1f, 1f)
        val tmp = FloatArray(3)
        fun pt(i: Int, top: Boolean): FloatArray {
            val th = i.toFloat() / seg * (Math.PI * 2).toFloat(); val r = if (top) rt else rb
            val yy = (if (top) h / 2 else -h / 2) + y0
            io.github.lionblaze55.holotrace.core.gfx.Mat4.transformPoint(m, r * kotlin.math.sin(th), yy, r * kotlin.math.cos(th), tmp)
            return tmp.copyOf()
        }
        for (i in 0 until seg) {
            val u0 = i.toFloat() / seg; val u1 = (i + 1).toFloat() / seg
            quad(pt(i, false), pt(i + 1, false), pt(i + 1, true), pt(i, true), floatArrayOf(u0, 0f), floatArrayOf(u1, 0f), floatArrayOf(u1, 1f), floatArrayOf(u0, 1f))
        }
    }
    val empty get() = v.size == 0
    companion object { const val STRIDE = 5 }
}

/** Turns a triangle list's winding over (for shapes seen from inside). */
fun flipWinding(p: FloatArray): FloatArray {
    val o = p.copyOf()
    for (t in 0 until p.size / 9) for (k in 0 until 3) { o[t * 9 + 3 + k] = p[t * 9 + 6 + k]; o[t * 9 + 6 + k] = p[t * 9 + 3 + k] }
    return o
}

