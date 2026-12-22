/*
 * Builds the scenery for an arena or a skyway track: everything that doesn't move, packed into a
 * few batches by look. This is pure geometry (no GL), so it can be built off the render thread
 * and tested; [VenueGpu] uploads and draws it.
 *
 * Ported from buildArena, buildTrack, decorateTrack and cityTowers in the web version's render.js.
 */
package io.github.lionblaze55.holotrace.core.gfx.world

import io.github.lionblaze55.holotrace.core.data.Arena
import io.github.lionblaze55.holotrace.core.data.Deck
import io.github.lionblaze55.holotrace.core.data.DeckKind
import io.github.lionblaze55.holotrace.core.gfx.Blend
import io.github.lionblaze55.holotrace.core.gfx.Cull
import io.github.lionblaze55.holotrace.core.gfx.Mat4
import io.github.lionblaze55.holotrace.core.gfx.Quality
import io.github.lionblaze55.holotrace.core.gfx.State
import io.github.lionblaze55.holotrace.core.gfx.geom.Geo
import io.github.lionblaze55.holotrace.core.gfx.geom.Prims
import io.github.lionblaze55.holotrace.core.gfx.geom.tf
import io.github.lionblaze55.holotrace.core.gfx.geom.v
import io.github.lionblaze55.holotrace.core.sim.Station
import io.github.lionblaze55.holotrace.core.sim.Track
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt

/** Which shader draws a [Part]. */
enum class PartKind { LIT, FLAT, LINES, FLOOR, BARRIER, STADIUM, BEAM, LAUNCH, BOOST, ROAD, CITY }

/**
 * One batch of scenery: vertex [data] laid out for its [kind] (see the batch classes), drawn with
 * [state]. Transparent parts are drawn after everything solid. Within each group, lower [order] draws first.
 * [tint] is the colour the shader tints with; a [shrinks] part follows the arena's closing wall.
 */
class Part(val kind: PartKind, val data: FloatArray, val state: State, val order: Int = 0, val transparent: Boolean = false, val tint: Col = Col.BLACK, val shrinks: Boolean = false)

/** The area a venue covers, for overview cameras. */
class Bounds(val minx: Float, val maxx: Float, val minz: Float, val maxz: Float) {
    val cx get() = (minx + maxx) / 2
    val cz get() = (minz + maxz) / 2
    val size get() = max(maxx - minx, maxz - minz)
}

/**
 * A built venue. [glows] are soft lights, 8 floats each: x, y, z, size, r, g, b, strength.
 * [floorTint] and [radius] feed the arena floor shader; [roadLength] the road's start line.
 */
class Venue(val isArena: Boolean, val parts: List<Part>, val glows: FloatArray, val bounds: Bounds, val floorTint: Col, val radius: Float, val roadLength: Float)

/** Builds venues. */
object VenueBuilder {

    /** Sides on a pillar: enough that its faces sit within a few centimetres of the circle the game collides with. */
    private const val PILLAR_SIDES = 24

    private val CYAN = Col.hex(0x31d8ff)
    private val ORANGE = Col.hex(0xff7a1a)
    private val HORIZON = Col.hex(0x2b8cff)
    const val WALL_H = 1.6f

    /** Collects batches by look while building. */
    private class Kit {
        val lit = HashMap<State, LitBatch>()
        val flat = HashMap<State, FlatBatch>()
        val lines = FlatBatch()
        val glows = FloatList(256)
        val parts = ArrayList<Part>()
        fun lit(s: State = State.OPAQUE) = lit.getOrPut(s) { LitBatch() }
        fun flat(s: State = State.OPAQUE) = flat.getOrPut(s) { FlatBatch() }
        fun glow(x: Float, y: Float, z: Float, size: Float, c: Col, k: Float) { glows.add(x, y, z); glows.add(size); glows.add(c.r, c.g, c.b); glows.add(k) }
        fun finish(): List<Part> {
            val out = ArrayList(parts)
            for ((s, b) in lit) if (!b.empty) out += Part(PartKind.LIT, b.v.toArray(), s)
            for ((s, b) in flat) if (!b.empty) out += Part(PartKind.FLAT, b.v.toArray(), s)
            if (!lines.empty) out += Part(PartKind.LINES, lines.v.toArray(), State.OPAQUE)
            return out
        }
    }

    /** A vertical band along a closed outline, from height [y0] to [y1]; u is distance along it, v 0 at the foot and 1 on top. */
    private fun ribbon(poly: List<Pair<Float, Float>>, y0: Float, y1: Float, into: UvBatch, scale: Float = 1f, lift: ((Float, Float) -> Float)? = null) {
        var acc = 0f
        for (i in poly.indices) {
            val (ax0, az0) = poly[i]; val (bx0, bz0) = poly[(i + 1) % poly.size]
            val ax = ax0 * scale; val az = az0 * scale; val bx = bx0 * scale; val bz = bz0 * scale
            val l = hypot(bx - ax, bz - az)
            val la = lift?.invoke(ax, az) ?: 0f; val lb = lift?.invoke(bx, bz) ?: 0f
            into.quad(v(ax, y0 + la, az), v(bx, y0 + lb, bz), v(bx, y1 + lb, bz), v(ax, y1 + la, az), floatArrayOf(acc, 0f), floatArrayOf(acc + l, 0f), floatArrayOf(acc + l, 1f), floatArrayOf(acc, 1f))
            acc += l
        }
    }

    /** The same band as plain geometry with face normals. */
    private fun ribbonGeo(poly: List<Pair<Float, Float>>, y0: Float, y1: Float, scale: Float = 1f): Geo {
        val b = UvBatch(); ribbon(poly, y0, y1, b, scale)
        val d = b.v.toArray(); val p = FloatArray(d.size / 5 * 3)
        for (i in 0 until d.size / 5) { p[i * 3] = d[i * 5]; p[i * 3 + 1] = d[i * 5 + 1]; p[i * 3 + 2] = d[i * 5 + 2] }
        return Geo.flat(p)
    }

    /** Places [g] with the three.js Euler order XYZ, like setting position and rotation on an Object3D. */
    private fun at(g: Geo, x: Float, y: Float, z: Float, rx: Float = 0f, ry: Float = 0f, rz: Float = 0f) = tf(g, v(x, y, z), v(rx, ry, rz))

    /** A UV-mapped flat rectangle w by h lying on the ground, centred at (x, y, z) and turned [ry] about the vertical. */
    private fun groundQuad(into: UvBatch, w: Float, h: Float, x: Float, y: Float, z: Float, ry: Float) {
        // three.js PlaneGeometry(w, h).rotateX(-PI/2): local +y becomes -z
        val m = Mat4.compose(FloatArray(16), x, y, z, 0f, ry, 0f, 1f, 1f, 1f)
        val tmp = FloatArray(3)
        fun p(lx: Float, ly: Float): FloatArray { Mat4.transformPoint(m, lx, 0f, -ly, tmp); return tmp.copyOf() }
        into.quad(p(-w / 2, -h / 2), p(w / 2, -h / 2), p(w / 2, h / 2), p(-w / 2, h / 2), floatArrayOf(0f, 0f), floatArrayOf(1f, 0f), floatArrayOf(1f, 1f), floatArrayOf(0f, 1f))
    }

    // ---------------------------------------------------------------- arenas

    /** Builds arena [a]. High quality adds a base plate deep below the deck for reflections to sit over. */
    fun arena(a: Arena, q: Quality): Venue {
        val k = Kit()
        val tint = Col.hex(a.tint)
        val poly = a.boundary.map { it.x.toFloat() to it.z.toFloat() }
        val R = a.radius.toFloat()

        // the deck: a translucent glowing grid (opaque below High, where nothing is reflected under it)
        val xs = DoubleArray(poly.size) { poly[it].first.toDouble() }; val zs = DoubleArray(poly.size) { poly[it].second.toDouble() }
        val tri = triangulate(xs, zs)
        val floor = FloatList(tri.size * 3)
        for (i in tri) floor.add(poly[i].first, 0f, poly[i].second)
        val floorState = if (q == Quality.HIGH) State(Blend.ALPHA) else State.OPAQUE
        val floorParts = ArrayList<FloatArray>(); floorParts += floor.toArray()

        // the deck's body: a dark skirt, a coloured lip, and on High a base plate further down
        k.lit().add(ribbonGeo(poly, -9f, -0.02f), Col.hex(0x070d1a))
        if (q == Quality.HIGH) { val base = FloatArray(floor.size); floor.toArray().copyInto(base); for (i in 0 until base.size / 3) base[i * 3 + 1] = -6f; k.flat().addPositions(base, Col.hex(0x02040a)) }
        k.flat().add(ribbonGeo(poly, -0.9f, -0.05f, 1.002f), tint * 1.3f)
        k.glow(0f, -30f, 0f, R * 3f, tint, 0.2f)

        // the energy barrier round the edge (closes in when the arena shrinks)
        // it stands on whatever deck runs along the edge (a raised rim lifts it)
        val wall = UvBatch(); ribbon(poly, 0f, 5f, wall) { x, z -> a.groundAt(x * 0.995, z * 0.995).toFloat() }
        k.parts += Part(PartKind.BARRIER, wall.v.toArray(), State(Blend.ADD, depthWrite = false), order = 2, transparent = true, tint = tint, shrinks = true)

        // obstacles: dark glass monoliths with lit edges. A pillar's base is drawn with enough sides
        // to sit right on the circle the game collides with (Obstacle.contains), so there's no gap
        // between what you see and what you hit; it tapers above head height, where nothing hits it.
        for (o in a.obstacles) {
            val g: Geo; val hgt: Float
            if (o.circle) { hgt = 10f + o.r.toFloat() * 0.9f; g = Prims.cylinder(o.r.toFloat() * 0.82f, o.r.toFloat() / cos(PI.toFloat() / PILLAR_SIDES), hgt, PILLAR_SIDES, 1) }
            else { hgt = if (o.hx > 20) 3.4f else 13f; g = Prims.box(o.hx.toFloat() * 2, hgt, o.hz.toFloat() * 2) }
            g.translate(o.x.toFloat(), hgt / 2, o.z.toFloat()).flatten()
            k.lit().add(g, Col.hex(0x0b1830), tint * 0.03f)
            k.lines.addPositions(edges(g), tint * 1.6f)
        }

        // raised decks, bridges, ramps and diamonds; their tops share the floor's look
        val deckC = Col.hex(0x0c1a34); val deckE = tint * 0.05f
        for (d in a.decks) {
            val dx = d.x.toFloat(); val dz = d.z.toFloat(); val h = d.h.toFloat()
            when (d.kind) {
                DeckKind.DIAMOND -> diamond(d, floorParts, k, deckC, tint)
                DeckKind.RAMP -> ramp(d, floorParts, k, deckC, deckE, tint)
                DeckKind.CIRCLE -> if (d.rIn > 0) ring(d, floorParts, k, deckC, deckE, tint) else {
                    val r = d.r.toFloat()
                    val g = Prims.cylinder(r, r, h, 40).translate(dx, h / 2, dz).flatten()
                    k.lit().add(g, deckC, deckE); k.lines.addPositions(edges(g, 20f), tint * 1.5f)
                    val top = Prims.circle(r, 40).rotateX((-PI / 2).toFloat()).translate(dx, h + 0.03f, dz)
                    floorParts += top.pos
                    rim(k, dx, dz, r, h, 64, tint * EDGE_GLOW)
                }
                DeckKind.BOX -> {
                    // solid to the floor, or for a bridge a slab you can ride under
                    val hx = d.hx.toFloat(); val hz = d.hz.toFloat(); val b = d.bottom.toFloat()
                    val g = Prims.box(hx * 2, h - b, hz * 2).translate(dx, (h + b) / 2, dz).flatten()
                    k.lit().add(g, deckC, if (d.slab > 0) tint * 0.12f else deckE); k.lines.addPositions(edges(g, 20f), tint * 1.5f)
                    floorParts += upQuad(dx - hx, dz - hz, dx + hx, dz + hz) { _, _ -> h + 0.03f }
                    // a glowing band round its top edge, and round a bridge's underside too
                    val cs = listOf(dx - hx to dz - hz, dx + hx to dz - hz, dx + hx to dz + hz, dx - hx to dz + hz)
                    for (i in 0 until 4) {
                        val (ax, az) = cs[i]; val (bx, bz) = cs[(i + 1) % 4]
                        band(k, v(ax, h, az), v(bx, h, bz), minOf(0.45f, h - b), tint * EDGE_GLOW)
                        if (d.slab > 0) band(k, v(ax, b, az), v(bx, b, bz), -0.35f, tint * EDGE_GLOW)
                    }
                }
            }
        }
        val allFloor = FloatList(); for (f in floorParts) for (x in f) allFloor.add(x)
        k.parts += Part(PartKind.FLOOR, allFloor.toArray(), floorState, order = 1, transparent = q == Quality.HIGH, tint = tint)

        // launch pads
        if (a.pads.isNotEmpty()) {
            val pb = UvBatch()
            for (p in a.pads) groundQuad(pb, p.r.toFloat() * 2, p.r.toFloat() * 2, p.x.toFloat(), p.y.toFloat() + 0.08f, p.z.toFloat(), 0f)
            k.parts += Part(PartKind.LAUNCH, pb.v.toArray(), State(Blend.ADD, depthWrite = false), order = 3, transparent = true)
        }

        // the stadium: tiered stands round the arena, a dark shell, lit rims, pylons with searchlights
        val Rs = R * 1.5f + 36f; val H = 64f
        val stands = UvBatch(); stands.cylinder(Rs * 1.2f, Rs, H, 96, y = H / 2 - 14)
        k.parts += Part(PartKind.STADIUM, stands.v.toArray(), State(cull = Cull.FRONT), tint = tint)
        k.flat(State.OPAQUE_BACK).add(Prims.cylinder(Rs * 1.22f, Rs * 1.02f, H + 4, 48, 1, openEnded = true).translate(0f, H / 2 - 15, 0f), Col.hex(0x03060e))
        k.flat().add(at(Prims.torus(Rs * 1.2f, 0.7f, 6, 120), 0f, H - 14, 0f, rx = (PI / 2).toFloat()), tint * 1.5f, fog = false)
        k.flat().add(at(Prims.torus(Rs, 0.5f, 6, 120), 0f, -14f, 0f, rx = (PI / 2).toFloat()), tint, fog = false)
        val beams = UvBatch()
        for (i in 0 until 10) {
            val ang = i / 10f * (PI * 2).toFloat() + 0.3f; val x = cos(ang) * Rs * 1.2f; val z = sin(ang) * Rs * 1.2f
            k.lit().add(Prims.cylinder(1.2f, 2.6f, 40f, 6).translate(x, H + 4, z), Col.hex(0x081120))
            k.glow(x, H + 26, z, 11f, tint, 0.7f)
            beams.cylinder(9f, 1.5f, 380f, 12, x = x, y = H + 24, z = z, y0 = 190f, rx = sin(ang) * 0.25f, rz = -cos(ang) * 0.25f)
        }
        k.parts += Part(PartKind.BEAM, beams.v.toArray(), State(Blend.ADD, depthWrite = false), order = 4, transparent = true, tint = tint)
        k.flat().add(at(Prims.torus(R * 0.8f, 0.5f, 6, 96), 0f, 95f, 0f, rx = (PI / 2).toFloat()), tint * 1.4f, fog = false)

        return Venue(true, k.finish(), k.glows.toArray(), Bounds(-R, R, -R, R), tint, R, 0f)
    }

    // ---------------------------------------------------------------- garage

    /** The garage showroom: a pedestal with lit rings under the cycle. The turning arc is drawn separately. */
    fun showroom(): Venue {
        val k = Kit()
        val cyan = CYAN * 1.5f
        k.lit().add(Prims.cylinder(5.2f, 5.6f, 0.5f, 64).translate(0f, -0.25f, 0f), Col.hex(0x07101e))
        k.lit().add(Prims.cylinder(7.5f, 9f, 1.2f, 64).translate(0f, -1.1f, 0f), Col.hex(0x050b16))
        for ((r, t, yy) in listOf(Triple(5.22f, 0.05f, 0f), Triple(3.4f, 0.02f, 0.01f), Triple(7.55f, 0.06f, -0.5f)))
            k.flat().add(at(Prims.torus(r, t, 6, 96), 0f, yy, 0f, rx = (PI / 2).toFloat()), cyan)
        k.glow(0f, -3f, 0f, 20f, ORANGE, 0.12f)
        return Venue(true, k.finish(), k.glows.toArray(), Bounds(-10f, 10f, -10f, 10f), CYAN, 10f, 0f)
    }

    // ---------------------------------------------------------------- tracks

    /** A point on the road at station [q]: [side] is +1 or -1 for an edge, pulled in by [inset] and lifted by [up]; banking tilts it. */
    private fun edge(q: Station, side: Int, inset: Double = 0.0, up: Double = 0.0): FloatArray {
        val o = (q.hw - inset) * side
        return v(q.x + q.nx * o, q.y + o * q.bank + up, q.z + q.nz * o)
    }

    /** Builds the skyway for [t]. */
    fun track(t: Track): Venue {
        val k = Kit()
        val S = t.s; val N = t.n
        fun hole(i: Int) = S[i % N].gap || S[(i + 1) % N].gap

        // the road surface: u across (0..1), v the distance along it in metres
        val road = UvBatch()
        for (i in 0 until N) {
            if (hole(i)) continue
            val a = S[i]; val b = S[(i + 1) % N]
            val va = (i * t.step).toFloat(); val vb = ((i + 1) * t.step).toFloat()
            road.quad(edge(a, 1), edge(b, 1), edge(b, -1), edge(a, -1), floatArrayOf(1f, va), floatArrayOf(1f, vb), floatArrayOf(0f, vb), floatArrayOf(0f, va))
        }
        k.parts += Part(PartKind.ROAD, road.v.toArray(), State.OPAQUE, tint = CYAN)

        // the keel underneath, tapering down
        val keel = FloatList()
        fun tri(a: FloatArray, b: FloatArray, c: FloatArray) { keel.add(a[0], a[1], a[2]); keel.add(b[0], b[1], b[2]); keel.add(c[0], c[1], c[2]) }
        for (i in 0 until N) {
            if (hole(i)) continue
            val q0 = S[i]; val q1 = S[(i + 1) % N]
            val a = listOf(edge(q0, 1, 0.0, -0.05), edge(q0, -1, 0.0, -0.05), edge(q0, 1, q0.hw * 0.4, -4.0), edge(q0, -1, q0.hw * 0.4, -4.0))
            val b = listOf(edge(q1, 1, 0.0, -0.05), edge(q1, -1, 0.0, -0.05), edge(q1, 1, q1.hw * 0.4, -4.0), edge(q1, -1, q1.hw * 0.4, -4.0))
            tri(a[0], a[2], b[0]); tri(b[0], a[2], b[2]); tri(a[1], b[1], a[3]); tri(a[3], b[1], b[3]); tri(a[2], a[3], b[2]); tri(b[2], a[3], b[3])
        }
        k.lit().add(Geo.flat(keel.toArray()), Col.hex(0x060d1a))

        // rails: walls of light along both edges, carried across the gaps
        val rails = UvBatch()
        for (side in intArrayOf(1, -1)) {
            var acc = 0f
            for (i in 0 until N) {
                val a = edge(S[i], side); val b = edge(S[(i + 1) % N], side); val l = hypot(b[0] - a[0], b[2] - a[2])
                rails.quad(a, b, v(b[0], b[1] + 2.2f, b[2]), v(a[0], a[1] + 2.2f, a[2]), floatArrayOf(acc, 0f), floatArrayOf(acc + l, 0f), floatArrayOf(acc + l, 1f), floatArrayOf(acc, 1f))
                acc += l
            }
        }
        k.parts += Part(PartKind.BARRIER, rails.v.toArray(), State(Blend.ADD, depthWrite = false), order = 2, transparent = true, tint = CYAN)

        // kerbs: orange and white blocks along both edges where the road bends hard
        val white = Col.hex(0xeef6ff)
        for (i in 0 until N) {
            if (abs(S[i].curv) < 0.011 || hole(i)) continue
            val c = if ((i / 2) % 2 == 1) ORANGE else white
            for (side in intArrayOf(1, -1)) {
                val q0 = S[i]; val q1 = S[(i + 1) % N]
                val a = edge(q0, side, 0.5, 0.04); val b = edge(q1, side, 0.5, 0.04); val a2 = edge(q0, side, 2.0, 0.04); val b2 = edge(q1, side, 2.0, 0.04)
                k.flat().addPositions(floatArrayOf(*a, *b, *b2, *a, *b2, *a2), c)
            }
        }

        // blocks on the road: dark slabs edged in orange light
        // blocks: spurs of the rail reaching into the road: a dark solid lined with glowing rails along
        // every edge, with a kerb round the foot like the bends have. Collision is a line across the
        // road at the block's station, from its tip out to the edge; the spur is 1.4 m thick at the
        // tip and flares to 4 m where it meets the rail, so it reads as part of the barrier.
        val rail = 0.16f; val glow = CYAN * EDGE_GLOW
        for (b in t.blocks) {
            // a tall one stands well above anything a jump reaches
            val spurH = if (b.tall) 7.5f else 2.2f
            val q = S[b.i]; val side = if (b.lat >= 0) 1 else -1
            val tip = b.lat - side * b.w / 2; val root = side * q.hw
            fun p(a: Double, l: Double) = v(q.x + q.tx * a + q.nx * l, q.y + l * q.bank, q.z + q.tz * a + q.nz * l)
            fun up(p0: FloatArray, h: Float) = v(p0[0], p0[1] + h, p0[2])
            // the outline in plan, going round from the rail on the near side to the rail on the far side
            val path = listOf(p(-2.0, root), p(-0.7, tip), p(0.7, tip), p(2.0, root))
            // the solid: three faces and a top, both sides wound so none is culled
            val cv = FloatList()
            fun quad(a: FloatArray, b2: FloatArray, c: FloatArray, d: FloatArray) { for (p3 in listOf(a, b2, c, a, c, d, a, c, b2, a, d, c)) cv.addP(p3) }
            for (e in 0 until path.size - 1) quad(path[e], path[e + 1], up(path[e + 1], spurH), up(path[e], spurH))
            quad(up(path[0], spurH), up(path[1], spurH), up(path[2], spurH), up(path[3], spurH))
            k.lit().add(Geo.flat(cv.toArray()), Col.hex(0x060d1a))
            // glowing rails: along the foot, along the top, and up every corner. Each sits
            // a few centimetres proud of its face so the dark solid never hides it.
            val mx = path.sumOf { it[0].toDouble() }.toFloat() / 4; val mz = path.sumOf { it[2].toDouble() }.toFloat() / 4
            for (e in 0 until path.size - 1) {
                val a0 = path[e]; val c0 = path[e + 1]
                val dx = c0[0] - a0[0]; val dz = c0[2] - a0[2]; val l = hypot(dx, dz)
                var ox = dz / l; var oz = -dx / l
                if (ox * ((a0[0] + c0[0]) / 2 - mx) + oz * ((a0[2] + c0[2]) / 2 - mz) < 0) { ox = -ox; oz = -oz }
                fun out(p0: FloatArray) = v(p0[0] + ox * 0.03f, p0[1], p0[2] + oz * 0.03f)
                val a = out(a0); val c = out(c0)
                for ((p0, p1) in listOf(a to c, c to a)) {
                    band(k, up(p0, 0.24f), up(p1, 0.24f), 0.22f, glow)
                    band(k, up(p0, spurH), up(p1, spurH), rail, glow)
                }
                // a strip up each end of this face
                val ux = dx / l * rail; val uz = dz / l * rail
                for ((p0, sx, sz) in listOf(Triple(a, ux, uz), Triple(c, -ux, -uz))) {
                    val p1 = v(p0[0] + sx, p0[1], p0[2] + sz)
                    band(k, up(p0, spurH), up(p1, spurH), spurH, glow); band(k, up(p1, spurH), up(p0, spurH), spurH, glow)
                }
            }
            // the top's edges, seen from above (the far camera and the jumps)
            for (e in 0 until path.size - 1) strip(k, up(path[e], spurH - 0.04f), up(path[e + 1], spurH - 0.04f), rail * 1.5f, glow)  // lies on the top, lifted by strip()
            // kerb: orange and white along the foot, just outside the spur
            val white = Col.hex(0xeef6ff)
            for (k2 in 0 until path.size - 1) {
                val a0 = path[k2]; val a1 = path[k2 + 1]
                val dx = a1[0] - a0[0]; val dz = a1[2] - a0[2]; val l = hypot(dx, dz); val n = maxOf(1, (l / 1.6f).toInt())
                var ox = dz / l; var oz = -dx / l
                val midx = (a0[0] + a1[0]) / 2 - mx; val midz = (a0[2] + a1[2]) / 2 - mz
                if (ox * midx + oz * midz < 0f) { ox = -ox; oz = -oz }
                for (j in 0 until n) {
                    val f0 = j / n.toFloat(); val f1 = (j + 1) / n.toFloat()
                    val s0 = v(a0[0] + dx * f0, a0[1] + (a1[1] - a0[1]) * f0 + 0.04f, a0[2] + dz * f0); val s1 = v(a0[0] + dx * f1, a0[1] + (a1[1] - a0[1]) * f1 + 0.04f, a0[2] + dz * f1)
                    val t0 = v(s0[0] + ox * 1.2f, s0[1], s0[2] + oz * 1.2f); val t1 = v(s1[0] + ox * 1.2f, s1[1], s1[2] + oz * 1.2f)
                    k.flat().addPositions(floatArrayOf(*s0, *t0, *t1, *s0, *t1, *s1, *s0, *t1, *t0, *s0, *s1, *t1), if (j % 2 == 0) ORANGE else white)
                }
            }
        }

        // pads: boost strips and jump ramps
        val boost = UvBatch()
        val rampC = Col.hex(0x0e1c36)
        for (p in t.pads) {
            val q = S[p.i]
            if (p.kind == "boost") {
                groundQuad(boost, 7f, 8f, (q.x + q.nx * p.off).toFloat(), (q.y + p.off * q.bank + 0.06).toFloat(), (q.z + q.nz * p.off).toFloat(), (-q.h + PI / 2).toFloat())
            } else {
                val wide = (q.hw * 2 - 1).toFloat()
                val g = wedge(8f, 1.6f, wide).translate(-8f, 0f, -wide / 2)
                val placed = at(g, q.x.toFloat(), q.y.toFloat(), q.z.toFloat(), ry = (-q.h).toFloat())
                k.lit().add(placed, rampC, ORANGE * 0.3f)
                k.lines.addPositions(edges(placed), ORANGE * 1.3f)
            }
        }
        if (!boost.empty) k.parts += Part(PartKind.BOOST, boost.v.toArray(), State(Blend.ADD, depthWrite = false), order = 3, transparent = true)

        // the start gate
        run {
            val s0 = S[0]; val hw = s0.hw.toFloat()
            val m = Mat4.compose(FloatArray(16), s0.x.toFloat(), s0.y.toFloat(), s0.z.toFloat(), 0f, (-s0.h).toFloat(), 0f, 1f, 1f, 1f)
            for (sd in intArrayOf(1, -1)) k.lit().add(Prims.box(1.4f, 12f, 1.4f).translate(0f, 6f, sd * (hw + 1.5f)).apply(m), Col.hex(0x0c1a34), CYAN * 0.12f)
            k.flat().add(Prims.box(1.2f, 1.6f, hw * 2 + 4.4f).translate(0f, 12f, 0f).apply(m), Col.hex(0xdff4ff) * 1.3f)
        }

        var minx = 1e9f; var maxx = -1e9f; var minz = 1e9f; var maxz = -1e9f
        for (q in S) { minx = min(minx, q.x.toFloat()); maxx = max(maxx, q.x.toFloat()); minz = min(minz, q.z.toFloat()); maxz = max(maxz, q.z.toFloat()) }
        val bounds = Bounds(minx - 20, maxx + 20, minz - 20, maxz + 20)
        decorate(t, k, bounds)
        return Venue(false, k.finish(), k.glows.toArray(), bounds, CYAN, 0f, t.len.toFloat())
    }

    // ------------------------------------------------------------------ decks

    /** Adds triangle (a, b, c) to [out], wound so it faces [ox], [oy], [oz] (roughly), with its normal to [n]. */
    private fun face(out: FloatList, n: FloatList, a: FloatArray, b: FloatArray, c: FloatArray, ox: Float, oy: Float, oz: Float) {
        val ux = b[0] - a[0]; val uy = b[1] - a[1]; val uz = b[2] - a[2]; val vx = c[0] - a[0]; val vy = c[1] - a[1]; val vz = c[2] - a[2]
        var nx = uy * vz - uz * vy; var ny = uz * vx - ux * vz; var nz = ux * vy - uy * vx
        val flip = nx * ox + ny * oy + nz * oz < 0
        if (flip) { nx = -nx; ny = -ny; nz = -nz }
        val l = sqrt(nx * nx + ny * ny + nz * nz); if (l < 1e-9f) return
        nx /= l; ny /= l; nz /= l
        val q = if (flip) arrayOf(a, c, b) else arrayOf(a, b, c)
        for (p in q) { out.add(p[0], p[1], p[2]); n.add(nx, ny, nz) }
    }

    /** The colour of the thick outlines along anything you can hit, against the arena's tint: the same as its edge lines. */
    private const val EDGE_GLOW = 1.5f

    /** A thick line: a band hanging [hgt] down from the edge a to b (a negative [hgt] stands up from it), along a face you can hit. */
    private fun band(k: Kit, a: FloatArray, b: FloatArray, hgt: Float, c: Col) {
        k.flat().addPositions(floatArrayOf(a[0], a[1], a[2], b[0], b[1], b[2], b[0], b[1] - hgt, b[2], a[0], a[1], a[2], b[0], b[1] - hgt, b[2], a[0], a[1] - hgt, a[2]), c)
    }

    /** A thick line: a strip [w] wide lying along a to b, just above the surface, outlining a ramp or a jump. */
    private fun strip(k: Kit, a: FloatArray, b: FloatArray, w: Float, c: Col) {
        val dx = b[0] - a[0]; val dz = b[2] - a[2]; val l = sqrt(dx * dx + dz * dz); if (l < 1e-4f) return
        val nx = -dz / l * w / 2; val nz = dx / l * w / 2; val ya = a[1] + 0.06f; val yb = b[1] + 0.06f
        k.flat().addPositions(floatArrayOf(a[0] - nx, ya, a[2] - nz, b[0] - nx, yb, b[2] - nz, b[0] + nx, yb, b[2] + nz, a[0] - nx, ya, a[2] - nz, b[0] + nx, yb, b[2] + nz, a[0] + nx, ya, a[2] + nz), c)
    }

    /** A floor-look quad from (x0, z0) to (x1, z1), its height from [y], wound to face up. */
    private fun upQuad(x0: Float, z0: Float, x1: Float, z1: Float, y: (Float, Float) -> Float): FloatArray {
        fun p(x: Float, z: Float) = floatArrayOf(x, y(x, z), z)
        val a = p(x0, z0); val b = p(x1, z0); val c = p(x1, z1); val d = p(x0, z1)
        return floatArrayOf(*a, *c, *b, *a, *d, *c)
    }

    /** Up-facing triangles for the floor batch, wound like [upQuad]. */
    private fun upTri(out: FloatList, a: FloatArray, b: FloatArray, c: FloatArray) {
        val nx = (b[1] - a[1]) * (c[2] - a[2]) - (b[2] - a[2]) * (c[1] - a[1])
        val ny = (b[2] - a[2]) * (c[0] - a[0]) - (b[0] - a[0]) * (c[2] - a[2])
        if (ny > 0 || (ny == 0f && nx == 0f)) { out.add(a[0], a[1], a[2]); out.add(b[0], b[1], b[2]); out.add(c[0], c[1], c[2]) }
        else { out.add(a[0], a[1], a[2]); out.add(c[0], c[1], c[2]); out.add(b[0], b[1], b[2]) }
    }

    /**
     * A ramp as the game shapes it (Deck.heightAt): its straight top and its sloping sides, with the floor's look; solid below. One on a bridge is a slab under its
     * surface; a kicker's lip is lit orange.
     */
    private fun ramp(d: Deck, floorParts: ArrayList<FloatArray>, k: Kit, c: Col, e: Col, tint: Col) {
        val n = 2; val L = (if (d.alongX) d.hx else d.hz).toFloat(); val W = (if (d.alongX) d.hz else d.hx).toFloat()
        val dir = d.dir.toFloat(); val base = d.base.toFloat(); val h = d.h.toFloat(); val F = minOf(Deck.FLARE.toFloat(), W * 0.45f)
        // a point at (along, across) in world space, the along axis pointing up the ramp
        fun w(a: Float, b: Float, y: Float): FloatArray = if (d.alongX) floatArrayOf(d.x.toFloat() + a * dir, y, d.z.toFloat() + b) else floatArrayOf(d.x.toFloat() + b, y, d.z.toFloat() + a * dir)
        fun yAt(t: Float, b: Float) = base + (h - base) * d.profile(t.toDouble()).toFloat() * d.flare(((W - abs(b)) / Deck.FLARE).toDouble()).toFloat()
        fun bot(t: Float) = if (d.lift > 0) base + (h - base) * d.profile(t.toDouble()).toFloat() - 1.4f else 0f
        // across: the left side, a few steps up its flare, the middle, and down the right flare
        val bs = floatArrayOf(-W, -W + F, W - F, W)
        val top = FloatList(); val tris = FloatList(); val nrm = FloatList()
        val ux = if (d.alongX) dir else 0f; val uz = if (d.alongX) 0f else dir
        for (i in 0 until n) {
            val t0 = i / n.toFloat(); val t1 = (i + 1) / n.toFloat(); val a0 = -L + 2 * L * t0; val a1 = -L + 2 * L * t1
            for (j in 0 until bs.size - 1) {
                val b0 = bs[j]; val b1 = bs[j + 1]
                upTri(top, w(a0, b0, yAt(t0, b0) + 0.03f), w(a1, b0, yAt(t1, b0) + 0.03f), w(a1, b1, yAt(t1, b1) + 0.03f))
                upTri(top, w(a0, b0, yAt(t0, b0) + 0.03f), w(a1, b1, yAt(t1, b1) + 0.03f), w(a0, b1, yAt(t0, b1) + 0.03f))
            }
            // the sides, from the level it starts on down to what's under it
            for (sd in floatArrayOf(-W, W)) {
                val ox = if (d.alongX) 0f else sd; val oz = if (d.alongX) sd else 0f
                val q0 = w(a0, sd, yAt(t0, sd)); val q1 = w(a1, sd, yAt(t1, sd)); val b0 = w(a0, sd, bot(t0)); val b1 = w(a1, sd, bot(t1))
                if (q0[1] - b0[1] > 0.02f || q1[1] - b1[1] > 0.02f) { face(tris, nrm, b0, q0, q1, ox, 0f, oz); face(tris, nrm, b0, q1, b1, ox, 0f, oz) }
            }
            // underneath, for a ramp on a bridge
            if (d.lift > 0) { val b00 = w(a0, -W, bot(t0)); val b01 = w(a0, W, bot(t0)); val b10 = w(a1, -W, bot(t1)); val b11 = w(a1, W, bot(t1)); face(tris, nrm, b00, b10, b11, 0f, -1f, 0f); face(tris, nrm, b00, b11, b01, 0f, -1f, 0f) }
        }
        // the high end (a kicker's drop, or hidden against the deck it climbs to) and the low end, following the flared top
        for ((t, sgn) in listOf(1f to 1f, 0f to -1f)) {
            val a = -L + 2 * L * t
            for (j in 0 until bs.size - 1) {
                val p0 = w(a, bs[j], bot(t)); val p1 = w(a, bs[j + 1], bot(t)); val p2 = w(a, bs[j + 1], yAt(t, bs[j + 1])); val p3 = w(a, bs[j], yAt(t, bs[j]))
                if (p2[1] - p1[1] < 0.05f && p3[1] - p0[1] < 0.05f) continue
                face(tris, nrm, p0, p1, p2, ux * sgn, 0f, uz * sgn); face(tris, nrm, p0, p2, p3, ux * sgn, 0f, uz * sgn)
            }
        }
        floorParts += top.toArray()
        if (tris.size > 0) k.lit().add(Geo(tris.toArray(), nrm.toArray()), c, e)
        // a glowing outline: round its foot, along both sides, and where the sloping sides meet the middle
        val glow = tint * EDGE_GLOW
        for (sd in floatArrayOf(-W, -W + F, W - F, W)) strip(k, w(-L, sd, yAt(0f, sd)), w(L, sd, yAt(1f, sd)), if (abs(sd) == W) 0.5f else 0.3f, glow)
        strip(k, w(-L, -W, yAt(0f, -W)), w(-L, W, yAt(0f, W)), 0.5f, glow)
        // the top edge: a kicker's lip is a drop, lit orange with a band down its face
        if (d.kick) { strip(k, w(L, -W + F, h), w(L, W - F, h), 0.5f, ORANGE * 1.6f); band(k, w(L, -W + F, h), w(L, W - F, h), minOf(0.5f, h - bot(1f)), ORANGE * 1.6f) }
        // where a side stands up as a wall (a ramp on a deck or a bridge), a band along its top
        if (base > bot(0f) + 0.3f || d.lift > 0) for (sd in floatArrayOf(-W, W)) band(k, w(-L, sd, yAt(0f, sd)), w(L, sd, yAt(1f, sd)), 0.35f, glow)
        // chevrons show which way is up
        for (t in floatArrayOf(0.25f, 0.5f, 0.75f)) {
            val a = -L + 2 * L * t
            val st = Prims.box(if (d.alongX) 0.35f else (W - F) * 1.6f, 0.05f, if (d.alongX) (W - F) * 1.6f else 0.35f)
            val p = w(a, 0f, yAt(t, 0f) + 0.08f)
            k.flat().add(st.translate(p[0], p[1], p[2]), ORANGE * 1.2f)
        }
    }

    /** A diamond jump: four faces curving up (Deck.heightAt) to a flat top, with lit ridges. */
    private fun diamond(d: Deck, floorParts: ArrayList<FloatArray>, k: Kit, c: Col, tint: Col) {
        val cx = d.x.toFloat(); val cz = d.z.toFloat(); val hx = d.hx.toFloat(); val hz = d.hz.toFloat()
        val base = d.base.toFloat(); val h = d.h.toFloat(); val top = d.top.toFloat()
        val m = 8
        // the four points, then rings in from the outline to the top
        val spokes = arrayOf(floatArrayOf(hx, 0f), floatArrayOf(0f, hz), floatArrayOf(-hx, 0f), floatArrayOf(0f, -hz))
        fun at(i: Int, j: Int, lift: Float = 0.03f): FloatArray {
            val u = j / m.toFloat(); val s = 1 - u * (1 - top)
            return floatArrayOf(cx + spokes[i][0] * s, base + (h - base) * u * (0.5f + 0.5f * u) + lift, cz + spokes[i][1] * s)
        }
        val tris = FloatList(); val solid = FloatList(); val nrm = FloatList()
        for (i in 0 until 4) {
            val i2 = (i + 1) % 4
            for (j in 0 until m) {
                upTri(tris, at(i, j), at(i2, j), at(i2, j + 1)); upTri(tris, at(i, j), at(i2, j + 1), at(i, j + 1))
                // a solid, lit face just under the floor-look one, so the jump reads as a shape
                face(solid, nrm, at(i, j, 0f), at(i2, j, 0f), at(i2, j + 1, 0f), 0f, 1f, 0f); face(solid, nrm, at(i, j, 0f), at(i2, j + 1, 0f), at(i, j + 1, 0f), 0f, 1f, 0f)
            }
        }
        upTri(tris, at(0, m), at(1, m), at(2, m)); upTri(tris, at(0, m), at(2, m), at(3, m))
        face(solid, nrm, at(0, m, 0f), at(1, m, 0f), at(2, m, 0f), 0f, 1f, 0f); face(solid, nrm, at(0, m, 0f), at(2, m, 0f), at(3, m, 0f), 0f, 1f, 0f)
        floorParts += tris.toArray()
        k.lit().add(Geo(solid.toArray(), nrm.toArray()), c * 1.4f, tint * 0.12f)
        // a glowing outline up each ridge, round the flat top and round its foot
        val glow = tint * EDGE_GLOW
        for (i in 0 until 4) {
            val i2 = (i + 1) % 4
            for (j in 0 until m) strip(k, at(i, j), at(i, j + 1), 0.35f, glow)
            strip(k, at(i, m), at(i2, m), 0.35f, glow)
            strip(k, at(i, 0), at(i2, 0), 0.5f, glow)
        }
    }

    /** A glowing band round the top edge of a round deck of radius [r], [h] high. */
    private fun rim(k: Kit, cx: Float, cz: Float, r: Float, h: Float, n: Int, c: Col) {
        for (i in 0 until n) {
            val a0 = i * 2 * PI.toFloat() / n; val a1 = (i + 1) * 2 * PI.toFloat() / n
            band(k, v(cx + cos(a0) * r, h, cz + sin(a0) * r), v(cx + cos(a1) * r, h, cz + sin(a1) * r), minOf(0.45f, h), c)
        }
    }

    /** A ring-shaped deck: outer and inner walls and a flat top. */
    private fun ring(d: Deck, floorParts: ArrayList<FloatArray>, k: Kit, c: Col, e: Col, tint: Col) {
        val n = 96; val r = d.r.toFloat(); val ri = d.rIn.toFloat(); val h = d.h.toFloat(); val cx = d.x.toFloat(); val cz = d.z.toFloat()
        val tris = FloatList(); val nrm = FloatList(); val top = FloatList(); val ln = FloatList()
        for (i in 0 until n) {
            val a0 = i * 2 * PI.toFloat() / n; val a1 = (i + 1) * 2 * PI.toFloat() / n
            val c0 = cos(a0); val s0 = sin(a0); val c1 = cos(a1); val s1 = sin(a1)
            fun p(rr: Float, cc: Float, ss: Float, y: Float) = floatArrayOf(cx + cc * rr, y, cz + ss * rr)
            face(tris, nrm, p(r, c0, s0, 0f), p(r, c1, s1, 0f), p(r, c1, s1, h), (c0 + c1), 0f, (s0 + s1)); face(tris, nrm, p(r, c0, s0, 0f), p(r, c1, s1, h), p(r, c0, s0, h), (c0 + c1), 0f, (s0 + s1))
            face(tris, nrm, p(ri, c0, s0, 0f), p(ri, c1, s1, 0f), p(ri, c1, s1, h), -(c0 + c1), 0f, -(s0 + s1)); face(tris, nrm, p(ri, c0, s0, 0f), p(ri, c1, s1, h), p(ri, c0, s0, h), -(c0 + c1), 0f, -(s0 + s1))
            upTri(top, p(ri, c0, s0, h + 0.03f), p(r, c0, s0, h + 0.03f), p(r, c1, s1, h + 0.03f)); upTri(top, p(ri, c0, s0, h + 0.03f), p(r, c1, s1, h + 0.03f), p(ri, c1, s1, h + 0.03f))
            for (rr in floatArrayOf(r, ri)) { ln.addP(p(rr, c0, s0, h + 0.04f)); ln.addP(p(rr, c1, s1, h + 0.04f)) }
        }
        k.lit().add(Geo(tris.toArray(), nrm.toArray()), c, e)
        floorParts += top.toArray()
        k.lines.addPositions(ln.toArray(), tint * 1.5f)
        rim(k, cx, cz, r, h, n, tint * EDGE_GLOW); rim(k, cx, cz, ri, h, n, tint * EDGE_GLOW)
    }

    /** A jump ramp: a right-triangle profile ([len] long, rising to [h]) extruded [depth] along +z, like three.js ExtrudeGeometry. */
    private fun wedge(len: Float, h: Float, depth: Float): Geo {
        val a = v(0, 0, 0); val b = v(len, 0, 0); val c = v(len, h, 0)
        val a2 = v(0, 0, depth); val b2 = v(len, 0, depth); val c2 = v(len, h, depth)
        val p = floatArrayOf(
            *a, *c, *b,  *a2, *b2, *c2,          // the two triangular ends
            *a, *b, *b2, *a, *b2, *a2,           // bottom
            *b, *c, *c2, *b, *c2, *b2,           // the tall back face
            *c, *a, *a2, *c, *a2, *c2,           // the slope
        )
        return Geo.flat(p)
    }

    /** Posts, gantries, tunnels, gap markers, supports and the city below a track. */
    private fun decorate(t: Track, k: Kit, b: Bounds) {
        val S = t.s; val N = t.n
        val dark = Col.hex(0x081120)
        // marker posts along both edges
        for (i in 0 until N step 9) for (sd in intArrayOf(1, -1)) {
            val q = S[i]; val o = (q.hw + 0.6) * sd
            k.flat().add(Prims.box(0.12f, 1.5f, 0.12f).translate((q.x + q.nx * o).toFloat(), (q.y + o * q.bank).toFloat() + 2.4f, (q.z + q.nz * o).toFloat()), CYAN)
        }
        // a frame across the road: two posts, a beam and a bar of light
        fun frame(q: Station, h: Float, light: Col, legs: Col?) {
            val w = (q.hw + 1.4).toFloat(); val y0 = (-abs(q.bank) * q.hw).toFloat()
            val m = Mat4.compose(FloatArray(16), q.x.toFloat(), q.y.toFloat(), q.z.toFloat(), 0f, (-q.h).toFloat(), 0f, 1f, 1f, 1f)
            for (sd in intArrayOf(1, -1)) {
                k.lit().add(Prims.box(0.8f, h - y0, 0.8f).translate(0f, (h + y0) / 2, sd * w).apply(m), dark)
                if (legs != null) k.flat().add(Prims.box(0.2f, h * 0.7f, 0.2f).translate(-0.42f, h * 0.5f, sd * (w - 0.42f)).apply(m), legs)
            }
            k.lit().add(Prims.box(0.9f, 0.9f, w * 2 + 0.8f).translate(0f, h, 0f).apply(m), dark)
            k.flat().add(Prims.box(0.3f, 0.25f, w * 2 - 1.6f).translate(-0.3f, h - 0.62f, 0f).apply(m), light * 1.4f)
        }
        fun inTunnel(i: Int) = t.tunnels.any { ((i - it.i0 + N) % N) < it.n }
        for (a in 1 until 9) { val i = (a / 9.0 * N).toInt(); val q = S[i]; if (!q.gap && !inTunnel(i)) frame(q, 9.5f, if (a % 2 == 1) ORANGE else CYAN, null) }
        for (tn in t.tunnels) for (j in 0 until tn.n step 4) { val q = S[(tn.i0 + j) % N]; if (!q.gap) frame(q, 6.6f, CYAN, if (j % 8 != 0) null else ORANGE) }
        // gaps: bright lips on both edges of the hole
        for (gp in t.gaps) for (i in intArrayOf((gp.i0 - 1 + N) % N, (gp.i0 + gp.n) % N)) {
            val q = S[i]
            k.flat().add(at(Prims.box(0.5f, 0.3f, (q.hw * 2).toFloat()), q.x.toFloat(), q.y.toFloat() + 0.1f, q.z.toFloat(), ry = (-q.h).toFloat()), ORANGE * 1.4f)
        }
        // supports, left out where another stretch of road passes underneath
        val step = max(1, N / 22)
        for (i in 0 until N step step) {
            val q = S[i]; if (q.gap) continue
            var blocked = false
            var j = 0
            while (j < N && !blocked) { val o = S[j]; if (o.y < q.y - 4 && abs(o.x - q.x) < o.hw + 5 && abs(o.z - q.z) < o.hw + 5) blocked = true; j += 4 }
            if (blocked) continue
            k.lit().add(Prims.cylinder(1.4f, 3.5f, 160f, 6).translate(q.x.toFloat(), q.y.toFloat() - 3.5f - 80f, q.z.toFloat()), dark)
        }
        city(t, k, b)
    }

    /** Dark towers with lit windows rising out of the cloud under the skyway: one mesh for all of them. */
    private fun city(t: Track, k: Kit, b: Bounds) {
        val S = t.s
        var sd = 7L
        fun rnd(): Float { sd = (sd * 16807L) % 2147483647L; return sd / 2147483647f }
        var top = -1e9; for (q in S) top = max(top, q.y)
        val towers = FloatList(); val nrm = FloatList()
        var made = 0; var tries = 0
        while (tries < 400 && made < 70) {
            tries++
            val x = b.minx - 220 + rnd() * (b.maxx - b.minx + 440); val z = b.minz - 220 + rnd() * (b.maxz - b.minz + 440)
            val w = 16 + rnd() * 26; val d = 16 + rnd() * 26
            var clear = true
            var i = 0
            while (i < t.n && clear) { val q = S[i]; if (abs(q.x - x) < q.hw + 26 + w / 2 && abs(q.z - z) < q.hw + 26 + d / 2) clear = false; i += 5 }
            if (!clear) continue
            val y1 = -70 + rnd() * rnd() * (top.toFloat() + 150); val y0 = -112f
            val g = Prims.box(w, y1 - y0, d).translate(x, (y0 + y1) / 2, z)
            for (j in 0 until g.count) { towers.add(g.pos[j * 3], g.pos[j * 3 + 1], g.pos[j * 3 + 2]); nrm.add(g.nrm[j * 3], g.nrm[j * 3 + 1], g.nrm[j * 3 + 2]) }
            // a lit rim round the roof
            val c = CYAN * 0.7f; val yy = y1 + 0.2f
            val pts = listOf(v(x - w / 2, yy, z - d / 2), v(x + w / 2, yy, z - d / 2), v(x + w / 2, yy, z + d / 2), v(x - w / 2, yy, z + d / 2))
            for (e in 0 until 4) k.lines.line(pts[e], pts[(e + 1) % 4], c)
            made++
        }
        if (made == 0) return
        val p = towers.toArray(); val n = nrm.toArray()
        val inter = FloatArray(p.size * 2)
        for (i in 0 until p.size / 3) { for (j in 0 until 3) { inter[i * 6 + j] = p[i * 3 + j]; inter[i * 6 + 3 + j] = n[i * 3 + j] } }
        k.parts += Part(PartKind.CITY, inter, State.OPAQUE)
    }

}
