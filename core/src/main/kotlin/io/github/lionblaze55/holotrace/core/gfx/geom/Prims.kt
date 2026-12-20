/*
 * Primitive shapes, made exactly as three.js makes them (same vertices, same triangle order,
 * same normals), so model code written against three.js gives the same result here.
 * Every function returns a separate-triangle [Geo] at the origin.
 */
package io.github.lionblaze55.holotrace.core.gfx.geom

import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.sin
import kotlin.math.sqrt

/** three.js-compatible primitives. */
object Prims {
    private const val TAU = (PI * 2).toFloat()

    /** Collects vertices with normals and an index list, then expands them. */
    private class Builder {
        val p = ArrayList<Float>(); val n = ArrayList<Float>(); val idx = ArrayList<Int>()
        fun vert(x: Float, y: Float, z: Float, nx: Float, ny: Float, nz: Float): Int { p += x; p += y; p += z; n += nx; n += ny; n += nz; return p.size / 3 - 1 }
        fun tri(a: Int, b: Int, c: Int) { idx += a; idx += b; idx += c }
        fun build(): Geo = Geo.expand(p.toFloatArray(), n.toFloatArray(), idx.toIntArray())
        fun buildIndexed(): Pair<FloatArray, IntArray> = p.toFloatArray() to idx.toIntArray()
    }

    /** A box [w] wide (x), [h] high (y) and [d] deep (z), centred on the origin. */
    fun box(w: Float, h: Float, d: Float): Geo {
        val b = Builder()
        // three.js BoxGeometry.buildPlane(u, v, w, udir, vdir, width, height, depth) for each face, one segment each
        fun plane(u: Int, vv: Int, ww: Int, udir: Float, vdir: Float, width: Float, height: Float, depth: Float) {
            val base = b.p.size / 3
            for (iy in 0..1) {
                val y = iy * height - height / 2
                for (ix in 0..1) {
                    val x = ix * width - width / 2
                    val c = FloatArray(3); c[u] = x * udir; c[vv] = y * vdir; c[ww] = depth / 2
                    val nn = FloatArray(3); nn[ww] = if (depth > 0) 1f else -1f
                    b.vert(c[0], c[1], c[2], nn[0], nn[1], nn[2])
                }
            }
            val a = base; val bb = base + 2; val cc = base + 3; val dd = base + 1
            b.tri(a, bb, dd); b.tri(bb, cc, dd)
        }
        plane(2, 1, 0, -1f, -1f, d, h, w)   // px
        plane(2, 1, 0, 1f, -1f, d, h, -w)   // nx
        plane(0, 2, 1, 1f, 1f, w, d, h)     // py
        plane(0, 2, 1, 1f, -1f, w, d, -h)   // ny
        plane(0, 1, 2, 1f, -1f, w, h, d)    // pz
        plane(0, 1, 2, -1f, -1f, w, h, -d)  // nz
        return b.build()
    }

    /**
     * A sphere of radius [r] with [ws] segments round and [hs] from top to bottom. The phi and
     * theta arguments cut out part of it, as in three.js (theta runs from the top pole down).
     */
    fun sphere(r: Float, ws: Int = 32, hs: Int = 16, phiStart: Float = 0f, phiLength: Float = TAU, thetaStart: Float = 0f, thetaLength: Float = PI.toFloat()): Geo {
        val b = Builder()
        val thetaEnd = minOf(thetaStart + thetaLength, PI.toFloat())
        val grid = ArrayList<IntArray>()
        for (iy in 0..hs) {
            val vv = iy.toFloat() / hs
            val row = IntArray(ws + 1)
            for (ix in 0..ws) {
                val u = ix.toFloat() / ws
                val x = -r * cos(phiStart + u * phiLength) * sin(thetaStart + vv * thetaLength)
                val y = r * cos(thetaStart + vv * thetaLength)
                val z = r * sin(phiStart + u * phiLength) * sin(thetaStart + vv * thetaLength)
                val l = sqrt(x * x + y * y + z * z).let { if (it == 0f) 1f else it }
                row[ix] = b.vert(x, y, z, x / l, y / l, z / l)
            }
            grid += row
        }
        for (iy in 0 until hs) for (ix in 0 until ws) {
            val a = grid[iy][ix + 1]; val bb = grid[iy][ix]; val c = grid[iy + 1][ix]; val d = grid[iy + 1][ix + 1]
            if (iy != 0 || thetaStart > 0) b.tri(a, bb, d)
            if (iy != hs - 1 || thetaEnd < PI.toFloat()) b.tri(bb, c, d)
        }
        return b.build()
    }

    /**
     * A cylinder along y, [h] tall, radius [rt] at the top and [rb] at the bottom, with [rs]
     * segments round. Caps are added at ends with a radius over zero unless [openEnded].
     */
    fun cylinder(rt: Float, rb: Float, h: Float, rs: Int = 32, hs: Int = 1, openEnded: Boolean = false, thetaStart: Float = 0f, thetaLength: Float = TAU): Geo {
        val b = Builder()
        val half = h / 2
        val slope = (rb - rt) / h
        val rows = ArrayList<IntArray>()
        for (y in 0..hs) {
            val vv = y.toFloat() / hs
            val radius = vv * (rb - rt) + rt
            val row = IntArray(rs + 1)
            for (x in 0..rs) {
                val u = x.toFloat() / rs
                val theta = u * thetaLength + thetaStart
                val st = sin(theta); val ct = cos(theta)
                val l = sqrt(st * st + slope * slope + ct * ct)
                row[x] = b.vert(radius * st, -vv * h + half, radius * ct, st / l, slope / l, ct / l)
            }
            rows += row
        }
        for (x in 0 until rs) for (y in 0 until hs) {
            val a = rows[y][x]; val bb = rows[y + 1][x]; val c = rows[y + 1][x + 1]; val d = rows[y][x + 1]
            b.tri(a, bb, d); b.tri(bb, c, d)
        }
        fun cap(top: Boolean) {
            val radius = if (top) rt else rb
            val sign = if (top) 1f else -1f
            val centerStart = b.p.size / 3
            for (x in 1..rs) b.vert(0f, half * sign, 0f, 0f, sign, 0f)
            val centerEnd = b.p.size / 3
            for (x in 0..rs) {
                val u = x.toFloat() / rs
                val theta = u * thetaLength + thetaStart
                b.vert(radius * sin(theta), half * sign, radius * cos(theta), 0f, sign, 0f)
            }
            for (x in 0 until rs) {
                val c = centerStart + x; val i = centerEnd + x
                if (top) b.tri(i, i + 1, c) else b.tri(i + 1, i, c)
            }
        }
        if (!openEnded) { if (rt > 0) cap(true); if (rb > 0) cap(false) }
        return b.build()
    }

    /** A cone along y with its point at the top: three.js ConeGeometry. */
    fun cone(r: Float, h: Float, rs: Int = 32, hs: Int = 1, openEnded: Boolean = false): Geo = cylinder(0f, r, h, rs, hs, openEnded)

    /** A ring-shaped tube in the xy plane: [radius] to the middle of the tube, tube radius [tube]. */
    fun torus(radius: Float, tube: Float, radialSegments: Int = 12, tubularSegments: Int = 48, arc: Float = TAU): Geo {
        val b = Builder()
        for (j in 0..radialSegments) for (i in 0..tubularSegments) {
            val u = i.toFloat() / tubularSegments * arc
            val vv = j.toFloat() / radialSegments * TAU
            val x = (radius + tube * cos(vv)) * cos(u)
            val y = (radius + tube * cos(vv)) * sin(u)
            val z = tube * sin(vv)
            var nx = x - radius * cos(u); var ny = y - radius * sin(u); var nz = z
            val l = sqrt(nx * nx + ny * ny + nz * nz); if (l > 0) { nx /= l; ny /= l; nz /= l }
            b.vert(x, y, z, nx, ny, nz)
        }
        for (j in 1..radialSegments) for (i in 1..tubularSegments) {
            val a = (tubularSegments + 1) * j + i - 1
            val bb = (tubularSegments + 1) * (j - 1) + i - 1
            val c = (tubularSegments + 1) * (j - 1) + i
            val d = (tubularSegments + 1) * j + i
            b.tri(a, bb, d); b.tri(bb, c, d)
        }
        return b.build()
    }

    /** A flat disc in the xy plane facing +z. */
    fun circle(r: Float, segments: Int = 32, thetaStart: Float = 0f, thetaLength: Float = TAU): Geo {
        val b = Builder()
        b.vert(0f, 0f, 0f, 0f, 0f, 1f)
        for (s in 0..segments) {
            val seg = thetaStart + s.toFloat() / segments * thetaLength
            b.vert(r * cos(seg), r * sin(seg), 0f, 0f, 0f, 1f)
        }
        for (i in 1..segments) b.tri(i, i + 1, 0)
        return b.build()
    }

    /** A flat ring in the xy plane facing +z, from radius [inner] to [outer]. */
    fun ring(inner: Float, outer: Float, thetaSegments: Int = 32, phiSegments: Int = 1, thetaStart: Float = 0f, thetaLength: Float = TAU): Geo {
        val b = Builder()
        var radius = inner
        val step = (outer - inner) / phiSegments
        for (j in 0..phiSegments) {
            for (i in 0..thetaSegments) {
                val seg = thetaStart + i.toFloat() / thetaSegments * thetaLength
                b.vert(radius * cos(seg), radius * sin(seg), 0f, 0f, 0f, 1f)
            }
            radius += step
        }
        for (j in 0 until phiSegments) {
            val seg = j * (thetaSegments + 1)
            for (i in 0 until thetaSegments) {
                val s = i + seg
                val a = s; val bb = s + thetaSegments + 1; val c = s + thetaSegments + 2; val d = s + 1
                b.tri(a, bb, d); b.tri(bb, c, d)
            }
        }
        return b.build()
    }

    /** A flat rectangle in the xy plane facing +z, [w] by [h], split into [ws] by [hs] squares. */
    fun plane(w: Float, h: Float, ws: Int = 1, hs: Int = 1): Geo {
        val b = Builder()
        for (iy in 0..hs) {
            val y = iy * (h / hs) - h / 2
            for (ix in 0..ws) b.vert(ix * (w / ws) - w / 2, -y, 0f, 0f, 0f, 1f)
        }
        for (iy in 0 until hs) for (ix in 0 until ws) {
            val a = ix + (ws + 1) * iy; val bb = ix + (ws + 1) * (iy + 1); val c = ix + 1 + (ws + 1) * (iy + 1); val d = ix + 1 + (ws + 1) * iy
            b.tri(a, bb, d); b.tri(bb, c, d)
        }
        return b.build()
    }

    /**
     * A shape of revolution about y: [pts] are (radius, height) pairs in order, swept round in
     * [segments] steps (three.js LatheGeometry, including its normals).
     */
    fun lathe(pts: List<Pair<Float, Float>>, segments: Int = 12): Geo {
        val b = Builder()
        val np = pts.size
        // normals of the first meridian, from the outline's own slope
        val init = FloatArray(np * 3)
        var prevX = 0f; var prevY = 0f; var prevZ = 0f
        for (j in 0 until np) {
            when (j) {
                0 -> {
                    val dx = pts[1].first - pts[0].first; val dy = pts[1].second - pts[0].second
                    var nx = dy; var ny = -dx; val nz = 0f
                    prevX = nx; prevY = ny; prevZ = nz
                    val l = sqrt(nx * nx + ny * ny).let { if (it == 0f) 1f else it }; nx /= l; ny /= l
                    init[0] = nx; init[1] = ny; init[2] = nz
                }
                np - 1 -> { init[j * 3] = prevX; init[j * 3 + 1] = prevY; init[j * 3 + 2] = prevZ }
                else -> {
                    val dx = pts[j + 1].first - pts[j].first; val dy = pts[j + 1].second - pts[j].second
                    val cx = dy; val cy = -dx
                    var nx = cx + prevX; var ny = cy + prevY; val nz = prevZ
                    val l = sqrt(nx * nx + ny * ny + nz * nz).let { if (it == 0f) 1f else it }; nx /= l; ny /= l
                    init[j * 3] = nx; init[j * 3 + 1] = ny; init[j * 3 + 2] = nz / l
                    prevX = cx; prevY = cy; prevZ = 0f
                }
            }
        }
        for (i in 0..segments) {
            val phi = i.toFloat() / segments * TAU
            val s = sin(phi); val c = cos(phi)
            for (j in 0 until np) {
                var nx = init[j * 3] * s; val ny = init[j * 3 + 1]; var nz = init[j * 3] * c
                val l = sqrt(nx * nx + ny * ny + nz * nz).let { if (it == 0f) 1f else it }
                b.vert(pts[j].first * s, pts[j].second, pts[j].first * c, nx / l, ny / l, nz / l)
            }
        }
        for (i in 0 until segments) for (j in 0 until np - 1) {
            val base = j + i * np
            val a = base; val bb = base + np; val c = base + np + 1; val d = base + 1
            b.tri(a, bb, d); b.tri(c, d, bb)
        }
        return b.build()
    }

    /** A regular octahedron of radius [r] (three.js OctahedronGeometry with detail 0, flat shaded). */
    fun octahedron(r: Float): Geo {
        val v = floatArrayOf(1f, 0f, 0f, -1f, 0f, 0f, 0f, 1f, 0f, 0f, -1f, 0f, 0f, 0f, 1f, 0f, 0f, -1f)
        val idx = intArrayOf(0, 2, 4, 0, 4, 3, 0, 3, 5, 0, 5, 2, 1, 2, 5, 1, 5, 3, 1, 3, 4, 1, 4, 2)
        val p = FloatArray(idx.size * 3)
        for ((k, i) in idx.withIndex()) { p[k * 3] = v[i * 3] * r; p[k * 3 + 1] = v[i * 3 + 1] * r; p[k * 3 + 2] = v[i * 3 + 2] * r }
        return Geo.flat(p)
    }

    /** Never less than [min]: guards radii that must stay above zero. */
    fun atLeast(v: Float, min: Float) = max(v, min)
}
