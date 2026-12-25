/*
 * Ear-clipping triangulation for the simple polygons arena floors are made of.
 */
package io.github.lionblaze55.holotrace.core.gfx.world

/**
 * Splits a simple polygon (no holes, no self-crossings, either winding) given as x/z pairs into
 * triangles. Returns corner indices, three per triangle, wound counter-clockwise seen from above
 * (+y), so the triangles face up.
 */
fun triangulate(xs: DoubleArray, zs: DoubleArray): IntArray {
    val n = xs.size
    if (n < 3) return IntArray(0)
    // signed area in the x/z plane: positive means counter-clockwise when looking down -y... we normalise below
    var area = 0.0
    for (i in 0 until n) { val j = (i + 1) % n; area += xs[i] * zs[j] - xs[j] * zs[i] }
    val ring = ArrayList<Int>(n)
    for (i in 0 until n) ring += if (area > 0) i else n - 1 - i     // ring now has positive area (x->z turning)
    fun cross(a: Int, b: Int, c: Int) = (xs[b] - xs[a]) * (zs[c] - zs[a]) - (zs[b] - zs[a]) * (xs[c] - xs[a])
    fun inside(p: Int, a: Int, b: Int, c: Int): Boolean = cross(a, b, p) >= 0 && cross(b, c, p) >= 0 && cross(c, a, p) >= 0
    val out = ArrayList<Int>((n - 2) * 3)
    var guard = 0
    var i = 0
    while (ring.size > 3 && guard < n * n) {
        guard++
        val m = ring.size
        val a = ring[(i + m - 1) % m]; val b = ring[i % m]; val c = ring[(i + 1) % m]
        var ear = cross(a, b, c) > 1e-12
        if (ear) for (p in ring) { if (p == a || p == b || p == c) continue; if (inside(p, a, b, c)) { ear = false; break } }
        if (ear) {
            out += a; out += b; out += c
            ring.removeAt(i % m)
            i = 0
        } else i++
        if (i >= ring.size) i = 0
    }
    if (ring.size == 3) { out += ring[0]; out += ring[1]; out += ring[2] }
    // Positive x->z area means the corners turn from +x toward +z, which is clockwise seen from above;
    // swap two corners of every triangle so they face up.
    val r = out.toIntArray()
    for (t in 0 until r.size / 3) { val tmp = r[t * 3 + 1]; r[t * 3 + 1] = r[t * 3 + 2]; r[t * 3 + 2] = tmp }
    return r
}
