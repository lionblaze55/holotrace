/*
 * Triangle meshes built in code.
 *
 * The cycle, rider and arena models were first written against three.js, so this file keeps the
 * same building blocks with the same results: [Geo] is a list of triangles with a normal per
 * corner (three.js "non-indexed BufferGeometry"), and Prims.kt makes the same primitive shapes
 * three.js makes, vertex for vertex. That way the shapes in the model files look the same here as
 * they did there, and the numbers in them still mean what they did.
 */
package io.github.lionblaze55.holotrace.core.gfx.geom

import io.github.lionblaze55.holotrace.core.gfx.Mat4
import kotlin.math.abs
import kotlin.math.roundToLong
import kotlin.math.sqrt

/**
 * A triangle mesh: [pos] holds x, y, z for each corner, three corners per triangle, and [nrm]
 * the normal at each corner. Shapes are built at the origin and moved into place with [tf].
 */
class Geo(var pos: FloatArray, var nrm: FloatArray) {
    /** Number of corners (three per triangle). */
    val count: Int get() = pos.size / 3

    /** A copy. */
    fun copy(): Geo = Geo(pos.copyOf(), nrm.copyOf())

    /** Applies matrix [m] to every corner and its normal (normals use the inverse-transpose and are renormalised). */
    fun apply(m: FloatArray): Geo {
        val nm = normalMatrix(m)
        for (i in 0 until count) {
            val x = pos[i * 3]; val y = pos[i * 3 + 1]; val z = pos[i * 3 + 2]
            pos[i * 3] = m[0] * x + m[4] * y + m[8] * z + m[12]
            pos[i * 3 + 1] = m[1] * x + m[5] * y + m[9] * z + m[13]
            pos[i * 3 + 2] = m[2] * x + m[6] * y + m[10] * z + m[14]
            val a = nrm[i * 3]; val b = nrm[i * 3 + 1]; val c = nrm[i * 3 + 2]
            var nx = nm[0] * a + nm[3] * b + nm[6] * c
            var ny = nm[1] * a + nm[4] * b + nm[7] * c
            var nz = nm[2] * a + nm[5] * b + nm[8] * c
            val l = sqrt(nx * nx + ny * ny + nz * nz)
            if (l > 0) { nx /= l; ny /= l; nz /= l }
            nrm[i * 3] = nx; nrm[i * 3 + 1] = ny; nrm[i * 3 + 2] = nz
        }
        return this
    }

    /** Moves every corner. */
    fun translate(x: Float, y: Float, z: Float): Geo {
        for (i in 0 until count) { pos[i * 3] += x; pos[i * 3 + 1] += y; pos[i * 3 + 2] += z }
        return this
    }

    /** Scales about the origin (normals are corrected for uneven scaling). */
    fun scale(x: Float, y: Float, z: Float): Geo = if (x == 1f && y == 1f && z == 1f) this else apply(Mat4.compose(FloatArray(16), 0f, 0f, 0f, 0f, 0f, 0f, x, y, z))

    /** Rotates about the x axis by [a] radians. */
    fun rotateX(a: Float): Geo = apply(Mat4.compose(FloatArray(16), 0f, 0f, 0f, a, 0f, 0f, 1f, 1f, 1f))

    /** Rotates about the y axis by [a] radians. */
    fun rotateY(a: Float): Geo = apply(Mat4.compose(FloatArray(16), 0f, 0f, 0f, 0f, a, 0f, 1f, 1f, 1f))

    /** Rotates about the z axis by [a] radians. */
    fun rotateZ(a: Float): Geo = apply(Mat4.compose(FloatArray(16), 0f, 0f, 0f, 0f, 0f, a, 1f, 1f, 1f))

    /** Replaces every normal with its triangle's face normal, for a faceted look. */
    fun flatten(): Geo { nrm = faceNormals(pos); return this }

    companion object {
        /** An empty mesh. */
        fun empty() = Geo(FloatArray(0), FloatArray(0))

        /** A mesh from triangle corners, shaded flat (one normal per triangle, as three.js computeVertexNormals does without an index). */
        fun flat(pos: FloatArray): Geo = Geo(pos, faceNormals(pos))

        /**
         * A mesh from shared vertices and an index list, shaded smooth: each vertex normal is the
         * area-weighted average of the faces around it (three.js computeVertexNormals), then the
         * triangles are expanded so every corner has its own copy (three.js toNonIndexed).
         */
        fun smooth(vpos: FloatArray, idx: IntArray): Geo = expand(vpos, smoothNormals(vpos, idx), idx)

        /** Expands an indexed mesh with given vertex normals into separate triangles. */
        fun expand(vpos: FloatArray, vnrm: FloatArray, idx: IntArray): Geo {
            val p = FloatArray(idx.size * 3); val n = FloatArray(idx.size * 3)
            for ((k, i) in idx.withIndex()) {
                p[k * 3] = vpos[i * 3]; p[k * 3 + 1] = vpos[i * 3 + 1]; p[k * 3 + 2] = vpos[i * 3 + 2]
                n[k * 3] = vnrm[i * 3]; n[k * 3 + 1] = vnrm[i * 3 + 1]; n[k * 3 + 2] = vnrm[i * 3 + 2]
            }
            return Geo(p, n)
        }

        /** Face normals for a triangle list: (C - B) x (A - B), the same direction three.js uses. */
        fun faceNormals(pos: FloatArray): FloatArray {
            val n = FloatArray(pos.size)
            var i = 0
            while (i + 8 < pos.size) {
                val ax = pos[i]; val ay = pos[i + 1]; val az = pos[i + 2]
                val bx = pos[i + 3]; val by = pos[i + 4]; val bz = pos[i + 5]
                val cx = pos[i + 6]; val cy = pos[i + 7]; val cz = pos[i + 8]
                val ux = cx - bx; val uy = cy - by; val uz = cz - bz
                val vx = ax - bx; val vy = ay - by; val vz = az - bz
                var nx = uy * vz - uz * vy; var ny = uz * vx - ux * vz; var nz = ux * vy - uy * vx
                val l = sqrt(nx * nx + ny * ny + nz * nz)
                if (l > 0) { nx /= l; ny /= l; nz /= l }
                for (k in 0 until 3) { n[i + k * 3] = nx; n[i + k * 3 + 1] = ny; n[i + k * 3 + 2] = nz }
                i += 9
            }
            return n
        }

        /** Area-weighted vertex normals for an indexed mesh. */
        fun smoothNormals(vpos: FloatArray, idx: IntArray): FloatArray {
            val n = FloatArray(vpos.size)
            var t = 0
            while (t + 2 < idx.size) {
                val a = idx[t]; val b = idx[t + 1]; val c = idx[t + 2]
                val ux = vpos[c * 3] - vpos[b * 3]; val uy = vpos[c * 3 + 1] - vpos[b * 3 + 1]; val uz = vpos[c * 3 + 2] - vpos[b * 3 + 2]
                val vx = vpos[a * 3] - vpos[b * 3]; val vy = vpos[a * 3 + 1] - vpos[b * 3 + 1]; val vz = vpos[a * 3 + 2] - vpos[b * 3 + 2]
                val nx = uy * vz - uz * vy; val ny = uz * vx - ux * vz; val nz = ux * vy - uy * vx
                for (v in intArrayOf(a, b, c)) { n[v * 3] += nx; n[v * 3 + 1] += ny; n[v * 3 + 2] += nz }
                t += 3
            }
            for (v in 0 until n.size / 3) {
                val l = sqrt(n[v * 3] * n[v * 3] + n[v * 3 + 1] * n[v * 3 + 1] + n[v * 3 + 2] * n[v * 3 + 2])
                if (l > 0) { n[v * 3] /= l; n[v * 3 + 1] /= l; n[v * 3 + 2] /= l }
            }
            return n
        }

        /** Joins meshes into one. */
        fun merge(gs: List<Geo>): Geo {
            val total = gs.sumOf { it.pos.size }
            val p = FloatArray(total); val n = FloatArray(total)
            var o = 0
            for (g in gs) { g.pos.copyInto(p, o); g.nrm.copyInto(n, o); o += g.pos.size }
            return Geo(p, n)
        }

        /** The 3x3 normal matrix (inverse-transpose of the upper 3x3 of [m]), column-major. */
        fun normalMatrix(m: FloatArray): FloatArray {
            val a = m[0]; val b = m[4]; val c = m[8]
            val d = m[1]; val e = m[5]; val f = m[9]
            val g = m[2]; val h = m[6]; val i = m[10]
            val det = a * (e * i - f * h) - b * (d * i - f * g) + c * (d * h - e * g)
            val id = if (abs(det) < 1e-12f) 0f else 1f / det
            // The inverse written row by row is, read column by column, its transpose: exactly the
            // column-major inverse-transpose wanted here.
            return floatArrayOf(
                (e * i - f * h) * id, (c * h - b * i) * id, (b * f - c * e) * id,
                (f * g - d * i) * id, (a * i - c * g) * id, (c * d - a * f) * id,
                (d * h - e * g) * id, (b * g - a * h) * id, (a * e - b * d) * id,
            )
        }
    }
}

/**
 * Moves a shape into place: scale by [s], rotate by the XYZ Euler angles [r] (radians), then
 * translate to [p]. The same as the model code's three.js `tf(g, p, r, s)` helper.
 */
fun tf(g: Geo, p: FloatArray = Z3, r: FloatArray = Z3, s: FloatArray = ONE3): Geo =
    g.apply(Mat4.compose(FloatArray(16), p[0], p[1], p[2], r[0], r[1], r[2], s[0], s[1], s[2]))

/** (0, 0, 0). */
val Z3 = floatArrayOf(0f, 0f, 0f)
/** (1, 1, 1). */
val ONE3 = floatArrayOf(1f, 1f, 1f)

/** Shorthand for a FloatArray of three: v(x, y, z). */
fun v(x: Number, y: Number, z: Number) = floatArrayOf(x.toFloat(), y.toFloat(), z.toFloat())

/**
 * An indexed mesh: shared vertices with smooth normals and an index list. Used for the ink
 * outlines, which need one normal per position so the outline grows evenly.
 */
class IndexedGeo(val pos: FloatArray, val nrm: FloatArray, val idx: IntArray) {
    companion object {
        /**
         * Welds corners that sit at the same position (within [tolerance]) into shared vertices and
         * gives them smooth normals: three.js mergeVertices followed by computeVertexNormals.
         */
        fun weld(g: Geo, tolerance: Float): IndexedGeo {
            val map = HashMap<Triple<Long, Long, Long>, Int>()
            val vp = ArrayList<Float>(); val idx = IntArray(g.count)
            for (i in 0 until g.count) {
                val x = g.pos[i * 3]; val y = g.pos[i * 3 + 1]; val z = g.pos[i * 3 + 2]
                val key = Triple((x / tolerance).roundToLong(), (y / tolerance).roundToLong(), (z / tolerance).roundToLong())
                idx[i] = map.getOrPut(key) { vp.add(x); vp.add(y); vp.add(z); vp.size / 3 - 1 }
            }
            val pos = vp.toFloatArray()
            return IndexedGeo(pos, Geo.smoothNormals(pos, idx), idx)
        }
    }
}
