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
import io.github.lionblaze55.holotrace.core.sim.BlockAt
import io.github.lionblaze55.holotrace.core.sim.Station
import io.github.lionblaze55.holotrace.core.sim.Track
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.sin
import kotlin.math.sqrt

/** Which shader draws a [Part]. */
enum class PartKind { LIT, FLAT, LINES, FLOOR, BARRIER, STADIUM, BEAM, LAUNCH, BOOST, ROAD, CITY }

/**
 * One batch of scenery: vertex [data] laid out for its [kind] (see the batch classes), drawn with
 * [state]. Transparent parts are drawn after everything solid. Within each group, lower [order] draws first.
 * [tint] is the colour the shader tints with; a [shrinks] part follows the arena's closing wall.
 */
class Part(
    val kind: PartKind, val data: FloatArray, val state: State, val order: Int = 0, val transparent: Boolean = false,
    val tint: Col = Col.BLACK, val shrinks: Boolean = false,
)

/** The area a venue covers, for overview cameras. */
class Bounds(val minx: Float, val maxx: Float, val minz: Float, val maxz: Float) {
    val cx get() = (minx + maxx) / 2
    val cz get() = (minz + maxz) / 2
    val size get() = max(maxx - minx, maxz - minz)
}

/**
 * A built venue. [glows] are soft lights, 8 floats each: x, y, z, size, r, g, b, strength.
 * [radius] feeds the arena floor shader; [roadLength] the road's start line.
 */
class Venue(val isArena: Boolean, val parts: List<Part>, val glows: FloatArray, val bounds: Bounds, val radius: Float, val roadLength: Float)

/** Builds venues. */
object VenueBuilder {

    /** Sides on a pillar: enough that its faces sit within a few centimetres of the circle the game collides with. */
    private const val PILLAR_SIDES = 24

    private val CYAN = Col.hex(0x31d8ff)
    private val ORANGE = Col.hex(0xff7a1a)
    private val HORIZON = Col.hex(0x2b8cff)
    private val KERB_WHITE = Col.hex(0xeef6ff)
    /** How far in from the edge of the road its kerbs reach, in metres. */
    private const val KERB_IN = 2.0
    /** How tall the rails beside a skyway are, and low blockades with them. */
    private const val RAIL_H = 2.2f
    /** How wide a blockade's glowing edges are. */
    private const val RAIL_W = 0.16f

    /** Collects batches by look while building. */
    private class Kit {
        val lit = HashMap<State, LitBatch>()
        val flat = HashMap<State, FlatBatch>()
        val lines = FlatBatch()
        val glows = FloatList(256)
        val parts = ArrayList<Part>()
        fun lit(s: State = State.OPAQUE) = lit.getOrPut(s) { LitBatch() }
        fun flat(s: State = State.OPAQUE) = flat.getOrPut(s) { FlatBatch() }
        fun glow(x: Float, y: Float, z: Float, size: Float, c: Col, k: Float) {
            glows.add(x, y, z)
            glows.add(size)
            glows.add(c.r, c.g, c.b)
            glows.add(k)
        }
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
            val ax = ax0 * scale; val az = az0 * scale
            val bx = bx0 * scale; val bz = bz0 * scale
            val l = hypot(bx - ax, bz - az)
            val la = lift?.invoke(ax, az) ?: 0f; val lb = lift?.invoke(bx, bz) ?: 0f
            into.quad(
                v(ax, y0 + la, az), v(bx, y0 + lb, bz), v(bx, y1 + lb, bz), v(ax, y1 + la, az), floatArrayOf(acc, 0f),
                floatArrayOf(acc + l, 0f), floatArrayOf(acc + l, 1f), floatArrayOf(acc, 1f),
            )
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
        val R = a.radius.toFloat()
        // everything with the floor's look (the deck and the tops of raised decks), drawn as one part
        val floor = FloatList()
        deck(k, a, q, floor, tint)
        obstacles(k, a, tint)
        for (d in a.decks) raisedDeck(k, d, floor, tint)
        // the deck is a translucent glowing grid, opaque below High, where nothing is reflected under it
        val floorState = if (q == Quality.HIGH) State(Blend.ALPHA) else State.OPAQUE
        k.parts += Part(PartKind.FLOOR, floor.toArray(), floorState, order = 1, transparent = q == Quality.HIGH, tint = tint)
        launchPads(k, a)
        stadium(k, R, tint)
        return Venue(true, k.finish(), k.glows.toArray(), Bounds(-R, R, -R, R), R, 0f)
    }

    /** The main deck: its [floor], its dark body with a coloured lip, and the energy barrier round the edge. */
    private fun deck(k: Kit, a: Arena, q: Quality, floor: FloatList, tint: Col) {
        val poly = a.boundary.map { it.x.toFloat() to it.z.toFloat() }
        val xs = DoubleArray(poly.size) { poly[it].first.toDouble() }; val zs = DoubleArray(poly.size) { poly[it].second.toDouble() }
        val base = FloatList()
        for (i in triangulate(xs, zs)) { floor.add(poly[i].first, 0f, poly[i].second); base.add(poly[i].first, -6f, poly[i].second) }

        k.lit().add(ribbonGeo(poly, -9f, -0.02f), Col.hex(0x070d1a))
        if (q == Quality.HIGH) k.flat().addPositions(base.toArray(), Col.hex(0x02040a))
        k.flat().add(ribbonGeo(poly, -0.9f, -0.05f, 1.002f), tint * 1.3f)
        k.glow(0f, -30f, 0f, a.radius.toFloat() * 3f, tint, 0.2f)

        // the barrier closes in when the arena shrinks. It stands on whatever deck runs along the edge (a raised rim lifts it)
        val wall = UvBatch()
        ribbon(poly, 0f, 5f, wall) { x, z -> a.groundAt(x * 0.995, z * 0.995).toFloat() }
        spill(poly, 9f, wall) { x, z -> a.groundAt(x * 0.995, z * 0.995).toFloat() }
        k.parts += Part(PartKind.BARRIER, wall.v.toArray(), State(Blend.ADD, depthWrite = false), order = 2, transparent = true, tint = tint, shrinks = true)
    }

    /**
     * The barrier's light on the floor: a band [width] metres wide lying just inside the closed outline [poly], whatever
     * its shape. Part of the barrier, so it closes in and changes colour with it. v runs from 0 at the wall to -1 inside.
     */
    private fun spill(poly: List<Pair<Float, Float>>, width: Float, into: UvBatch, ground: (Float, Float) -> Float) {
        val n = poly.size
        // each corner moved [width] in from both of its edges
        val inner = List(n) { i ->
            val (px, pz) = poly[i]; val (ax, az) = poly[(i + n - 1) % n]; val (bx, bz) = poly[(i + 1) % n]
            fun inward(dx: Float, dz: Float): Pair<Float, Float> {   // the edge's normal, pointing at the middle of the arena
                val l = hypot(dx, dz); val nx = -dz / l; val nz = dx / l
                return if (nx * -px + nz * -pz >= 0) nx to nz else -nx to -nz
            }
            val (n1x, n1z) = inward(px - ax, pz - az); val (n2x, n2z) = inward(bx - px, bz - pz)
            val mx = n1x + n2x; val mz = n1z + n2z; val ml = hypot(mx, mz)
            val reach = width / ((mx * n1x + mz * n1z) / ml)
            px + mx / ml * reach to pz + mz / ml * reach
        }
        var acc = 0f
        for (i in 0 until n) {
            val j = (i + 1) % n
            val (ax, az) = poly[i]; val (bx, bz) = poly[j]; val (cx, cz) = inner[j]; val (dx, dz) = inner[i]
            val l = hypot(bx - ax, bz - az)
            // a little above the floor so the two don't flicker against each other
            into.quad(
                v(ax, ground(ax, az) + 0.05f, az), v(bx, ground(bx, bz) + 0.05f, bz), v(cx, ground(cx, cz) + 0.05f, cz), v(dx, ground(dx, dz) + 0.05f, dz),
                floatArrayOf(acc, 0f), floatArrayOf(acc + l, 0f), floatArrayOf(acc + l, -1f), floatArrayOf(acc, -1f),
            )
            acc += l
        }
    }

    /**
     * Obstacles: dark glass monoliths with lit edges. A pillar's base is drawn with enough sides
     * to sit right on the circle the game collides with (Obstacle.contains), so there's no gap
     * between what you see and what you hit; it tapers above head height, where nothing hits it.
     */
    private fun obstacles(k: Kit, a: Arena, tint: Col) {
        for (o in a.obstacles) {
            val r = o.r.toFloat()
            val height = when { o.circle -> 10f + r * 0.9f; o.hx > 20 -> 3.4f; else -> 13f }
            val g = if (o.circle) Prims.cylinder(r * 0.82f, r / cos(PI.toFloat() / PILLAR_SIDES), height, PILLAR_SIDES, 1)
                else Prims.box(o.hx.toFloat() * 2, height, o.hz.toFloat() * 2)
            g.translate(o.x.toFloat(), height / 2, o.z.toFloat()).flatten()
            k.lit().add(g, Col.hex(0x0b1830), tint * 0.03f)
            k.lines.addPositions(edges(g), tint * 1.6f)
        }
    }

    /** One raised deck, bridge, ramp or diamond. Its top goes in [floor]. */
    private fun raisedDeck(k: Kit, d: Deck, floor: FloatList, tint: Col) {
        val body = Col.hex(0x0c1a34); val lit = tint * 0.05f
        when (d.kind) {
            DeckKind.DIAMOND -> diamond(d, floor, k, body, tint)
            DeckKind.RAMP -> ramp(d, floor, k, body, lit, tint)
            DeckKind.CIRCLE -> if (d.rIn > 0) ring(d, floor, k, body, lit, tint) else roundDeck(d, floor, k, body, lit, tint)
            DeckKind.BOX -> boxDeck(d, floor, k, body, lit, tint)
        }
    }

    /** A solid round deck. */
    private fun roundDeck(d: Deck, floor: FloatList, k: Kit, body: Col, lit: Col, tint: Col) {
        val x = d.x.toFloat(); val z = d.z.toFloat(); val h = d.h.toFloat(); val r = d.r.toFloat()
        val g = Prims.cylinder(r, r, h, 40).translate(x, h / 2, z).flatten()
        k.lit().add(g, body, lit); k.lines.addPositions(edges(g, 20f), tint * 1.5f)
        floor.addAll(Prims.circle(r, 40).rotateX((-PI / 2).toFloat()).translate(x, h + 0.03f, z).pos)
        rim(k, x, z, r, h, 64, tint * EDGE_GLOW)
    }

    /** A square-cornered deck: solid to the floor, or for a bridge a slab you can ride under. */
    private fun boxDeck(d: Deck, floor: FloatList, k: Kit, body: Col, lit: Col, tint: Col) {
        val x = d.x.toFloat(); val z = d.z.toFloat(); val h = d.h.toFloat()
        val hx = d.hx.toFloat(); val hz = d.hz.toFloat(); val b = d.bottom.toFloat()
        val g = Prims.box(hx * 2, h - b, hz * 2).translate(x, (h + b) / 2, z).flatten()
        k.lit().add(g, body, if (d.slab > 0) tint * 0.12f else lit); k.lines.addPositions(edges(g, 20f), tint * 1.5f)
        floor.addAll(upQuad(x - hx, z - hz, x + hx, z + hz) { _, _ -> h + 0.03f })
        // a glowing band round its top edge, and round a bridge's underside too
        val ox = hx + BAND_OUT; val oz = hz + BAND_OUT
        val cs = listOf(x - ox to z - oz, x + ox to z - oz, x + ox to z + oz, x - ox to z + oz)
        for (i in 0 until 4) {
            val (ax, az) = cs[i]; val (bx, bz) = cs[(i + 1) % 4]
            band(k, v(ax, h, az), v(bx, h, bz), minOf(0.45f, h - b), tint * EDGE_GLOW)
            if (d.slab > 0) band(k, v(ax, b, az), v(bx, b, bz), -0.35f, tint * EDGE_GLOW)
        }
    }

    /** The arena's launch pads. */
    private fun launchPads(k: Kit, a: Arena) {
        if (a.pads.isEmpty()) return
        val pb = UvBatch()
        for (p in a.pads) groundQuad(pb, p.r.toFloat() * 2, p.r.toFloat() * 2, p.x.toFloat(), p.y.toFloat() + 0.08f, p.z.toFloat(), 0f)
        k.parts += Part(PartKind.LAUNCH, pb.v.toArray(), State(Blend.ADD, depthWrite = false), order = 3, transparent = true)
    }

    /** The stadium round an arena of radius [R]: tiered stands, a dark shell, lit rims, and pylons with searchlights. */
    private fun stadium(k: Kit, R: Float, tint: Col) {
        val Rs = R * 1.5f + 36f; val H = 64f
        /** A lit ring lying flat, [y] up. */
        fun ring(r: Float, thick: Float, sides: Int, y: Float, c: Col) =
            k.flat().add(at(Prims.torus(r, thick, 6, sides), 0f, y, 0f, rx = (PI / 2).toFloat()), c, fog = false)

        val stands = UvBatch(); stands.cylinder(Rs * 1.2f, Rs, H, 96, y = H / 2 - 14)
        k.parts += Part(PartKind.STADIUM, stands.v.toArray(), State(cull = Cull.FRONT), tint = tint)
        val shell = Prims.cylinder(Rs * 1.22f, Rs * 1.02f, H + 4, 48, 1, openEnded = true).translate(0f, H / 2 - 15, 0f)
        k.flat(State.OPAQUE_BACK).add(shell, Col.hex(0x03060e))
        ring(Rs * 1.2f, 0.7f, 120, H - 14, tint * 1.5f)
        ring(Rs, 0.5f, 120, -14f, tint)

        val beams = UvBatch()
        for (i in 0 until 10) {
            val ang = i / 10f * (PI * 2).toFloat() + 0.3f; val x = cos(ang) * Rs * 1.2f; val z = sin(ang) * Rs * 1.2f
            k.lit().add(Prims.cylinder(1.2f, 2.6f, 40f, 6).translate(x, H + 4, z), Col.hex(0x081120))
            k.glow(x, H + 26, z, 11f, tint, 0.7f)
            beams.cylinder(9f, 1.5f, 380f, 12, x = x, y = H + 24, z = z, y0 = 190f, rx = sin(ang) * 0.25f, rz = -cos(ang) * 0.25f)
        }
        k.parts += Part(PartKind.BEAM, beams.v.toArray(), State(Blend.ADD, depthWrite = false), order = 4, transparent = true, tint = tint)
        ring(R * 0.8f, 0.5f, 96, 95f, tint * 1.4f)   // the halo overhead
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
        return Venue(true, k.finish(), k.glows.toArray(), Bounds(-10f, 10f, -10f, 10f), 10f, 0f)
    }

    // ---------------------------------------------------------------- tracks

    /** A point on the road at station [q]: [side] is +1 or -1 for an edge, pulled in by [inset] and lifted by [up]; banking tilts it. */
    private fun edge(q: Station, side: Int, inset: Double = 0.0, up: Double = 0.0): FloatArray {
        val o = (q.hw - inset) * side
        return v(q.x + q.nx * o, q.y + o * q.bank + up, q.z + q.nz * o)
    }

    /** True if there's no road between station [i] of [t] and the next. */
    private fun hole(t: Track, i: Int) = t.s[i % t.n].gap || t.s[(i + 1) % t.n].gap

    /** Builds the skyway for [t]. */
    fun track(t: Track): Venue {
        val k = Kit()
        roadSurface(k, t)
        keel(k, t)
        roadRails(k, t)
        kerbs(k, t)
        for (b in t.blocks) Spur(k, t.s[b.i], b).build()
        roadPads(k, t)
        startGate(k, t.s[0])
        val bounds = Bounds(
            t.s.minOf { it.x.toFloat() } - 20, t.s.maxOf { it.x.toFloat() } + 20,
            t.s.minOf { it.z.toFloat() } - 20, t.s.maxOf { it.z.toFloat() } + 20,
        )
        decorate(t, k, bounds)
        return Venue(false, k.finish(), k.glows.toArray(), bounds, 0f, t.len.toFloat())
    }

    /**
     * The road itself: u across (0..1), v the distance along it in metres. A strip along each edge is
     * its own piece: where a bend climbs, one flat piece right across would poke up through the kerbs.
     */
    private fun roadSurface(k: Kit, t: Track) {
        val road = UvBatch()
        for (i in 0 until t.n) {
            if (hole(t, i)) continue
            val a = t.s[i]; val b = t.s[(i + 1) % t.n]
            val va = (i * t.step).toFloat(); val vb = ((i + 1) * t.step).toFloat()
            /** The piece from [right] to [left] metres in from the right-hand edge at a station of half width hw. */
            fun piece(right: (Station) -> Double, left: (Station) -> Double) {
                fun u(q: Station, d: Double) = (1 - d / (2 * q.hw)).toFloat()
                val ar = right(a); val br = right(b)
                val al = left(a); val bl = left(b)
                road.quad(
                    edge(a, 1, ar), edge(b, 1, br), edge(b, 1, bl), edge(a, 1, al),
                    floatArrayOf(u(a, ar), va), floatArrayOf(u(b, br), vb), floatArrayOf(u(b, bl), vb), floatArrayOf(u(a, al), va),
                )
            }
            piece({ 0.0 }, { KERB_IN }); piece({ KERB_IN }, { 2 * it.hw - KERB_IN }); piece({ 2 * it.hw - KERB_IN }, { 2 * it.hw })
        }
        k.parts += Part(PartKind.ROAD, road.v.toArray(), State.OPAQUE, tint = CYAN)
    }

    /** The dark keel underneath the road, tapering down. */
    private fun keel(k: Kit, t: Track) {
        val keel = FloatList()
        fun tri(a: FloatArray, b: FloatArray, c: FloatArray) { keel.addP(a); keel.addP(b); keel.addP(c) }
        /** The keel's four corners at station [q]: right and left at the road, then right and left at the bottom. */
        fun corners(q: Station) = listOf(edge(q, 1, 0.0, -0.05), edge(q, -1, 0.0, -0.05), edge(q, 1, q.hw * 0.4, -4.0), edge(q, -1, q.hw * 0.4, -4.0))
        for (i in 0 until t.n) {
            if (hole(t, i)) continue
            val a = corners(t.s[i]); val b = corners(t.s[(i + 1) % t.n])
            tri(a[0], a[2], b[0]); tri(b[0], a[2], b[2])   // right side
            tri(a[1], b[1], a[3]); tri(a[3], b[1], b[3])   // left side
            tri(a[2], a[3], b[2]); tri(b[2], a[3], b[3])   // bottom
        }
        k.lit().add(Geo.flat(keel.toArray()), Col.hex(0x060d1a))
    }

    /** Walls of light along both edges of the road, carried across the gaps. */
    private fun roadRails(k: Kit, t: Track) {
        val rails = UvBatch()
        for (side in intArrayOf(1, -1)) {
            var acc = 0f
            for (i in 0 until t.n) {
                val a = edge(t.s[i], side); val b = edge(t.s[(i + 1) % t.n], side); val l = hypot(b[0] - a[0], b[2] - a[2])
                rails.quad(
                    a, b, up(b, RAIL_H), up(a, RAIL_H),
                    floatArrayOf(acc, 0f), floatArrayOf(acc + l, 0f), floatArrayOf(acc + l, 1f), floatArrayOf(acc, 1f),
                )
                acc += l
            }
        }
        k.parts += Part(PartKind.BARRIER, rails.v.toArray(), State(Blend.ADD, depthWrite = false), order = 2, transparent = true, tint = CYAN)
    }

    /** Kerbs: orange and white blocks along both edges where the road bends hard. */
    private fun kerbs(k: Kit, t: Track) {
        for (i in 0 until t.n) {
            if (abs(t.s[i].curv) < 0.011 || hole(t, i)) continue
            val c = if ((i / 2) % 2 == 1) ORANGE else KERB_WHITE
            for (side in intArrayOf(1, -1)) {
                val q0 = t.s[i]; val q1 = t.s[(i + 1) % t.n]
                val a = edge(q0, side, 0.5, 0.04); val b = edge(q1, side, 0.5, 0.04)
                val a2 = edge(q0, side, KERB_IN, 0.04); val b2 = edge(q1, side, KERB_IN, 0.04)
                k.flat().addPositions(floatArrayOf(*a, *b, *b2, *a, *b2, *a2), c)
            }
        }
    }

    /** Boost strips and jump ramps. */
    private fun roadPads(k: Kit, t: Track) {
        val boost = UvBatch()
        for (p in t.pads) {
            val q = t.s[p.i]
            if (p.kind == "boost") {
                val x = q.x + q.nx * p.off; val y = q.y + p.off * q.bank + 0.06; val z = q.z + q.nz * p.off
                groundQuad(boost, 7f, 8f, x.toFloat(), y.toFloat(), z.toFloat(), (-q.h + PI / 2).toFloat())
            } else {
                val wide = (q.hw * 2 - 1).toFloat()
                val ramp = at(wedge(8f, 1.6f, wide).translate(-8f, 0f, -wide / 2), q.x.toFloat(), q.y.toFloat(), q.z.toFloat(), ry = (-q.h).toFloat())
                k.lit().add(ramp, Col.hex(0x0e1c36), ORANGE * 0.3f)
                k.lines.addPositions(edges(ramp), ORANGE * 1.3f)
            }
        }
        if (!boost.empty) k.parts += Part(PartKind.BOOST, boost.v.toArray(), State(Blend.ADD, depthWrite = false), order = 3, transparent = true)
    }

    /** The gate over the start line, at station [q]: two posts and a lit beam. */
    private fun startGate(k: Kit, q: Station) {
        val hw = q.hw.toFloat()
        val m = Mat4.compose(FloatArray(16), q.x.toFloat(), q.y.toFloat(), q.z.toFloat(), 0f, (-q.h).toFloat(), 0f, 1f, 1f, 1f)
        for (sd in intArrayOf(1, -1)) k.lit().add(Prims.box(1.4f, 12f, 1.4f).translate(0f, 6f, sd * (hw + 1.5f)).apply(m), Col.hex(0x0c1a34), CYAN * 0.12f)
        k.flat().add(Prims.box(1.2f, 1.6f, hw * 2 + 4.4f).translate(0f, 12f, 0f).apply(m), Col.hex(0xdff4ff) * 1.3f)
    }

    // ------------------------------------------------------------------ blockades

    /** [p] raised by [h]. */
    private fun up(p: FloatArray, h: Float) = v(p[0], p[1] + h, p[2])

    /**
     * Blockade [b] on the road at station [q]: a spur of the rail reaching into the road, a dark solid
     * lined with glowing rails along every edge, with a kerb round the foot like the bends have. Collision
     * is a line across the road at the station, from the spur's tip out to the edge; the spur is 1.4 m thick
     * at the tip and flares to 4 m where it meets the rail, so it reads as part of the barrier.
     */
    private class Spur(private val k: Kit, private val q: Station, b: BlockAt) {
        /** A tall one stands well above anything a jump reaches. */
        private val height = if (b.tall) 7.5f else RAIL_H
        private val glow = CYAN * EDGE_GLOW

        /** The outline in plan, going round from the rail on the near side to the rail on the far side. */
        private val path: List<FloatArray>
        init {
            val side = if (b.lat >= 0) 1 else -1
            val tip = b.lat - side * b.w / 2; val root = side * q.hw
            path = listOf(at(-2.0, root), at(-0.7, tip), at(0.7, tip), at(2.0, root))
        }
        private val midX = path.sumOf { it[0].toDouble() }.toFloat() / 4
        private val midZ = path.sumOf { it[2].toDouble() }.toFloat() / 4

        /** The point on the road [along] metres on from the station and [lat] across it. */
        private fun at(along: Double, lat: Double) = v(q.x + q.tx * along + q.nx * lat, q.y + lat * q.bank, q.z + q.tz * along + q.nz * lat)

        /** One side of the outline, from [a] to [c], [len] metres long in plan, with ([ox], [oz]) pointing away from the spur. */
        private inner class Side(val a: FloatArray, val c: FloatArray) {
            val dx = c[0] - a[0]; val dz = c[2] - a[2]; val len = hypot(dx, dz)
            var ox = dz / len; var oz = -dx / len
            init { if (ox * ((a[0] + c[0]) / 2 - midX) + oz * ((a[2] + c[2]) / 2 - midZ) < 0) { ox = -ox; oz = -oz } }
        }

        fun build() {
            solid()
            val sides = path.zipWithNext { a, c -> Side(a, c) }
            for (s in sides) lightRails(s)
            // the top's edges, seen from above (the far camera and the jumps); strip() lifts them off the top
            for (s in sides) strip(k, up(s.a, height - 0.04f), up(s.c, height - 0.04f), RAIL_W * 1.5f, glow)
            for (s in sides) kerb(s)
        }

        /** Three faces and a top, both sides wound so none is culled. */
        private fun solid() {
            val out = FloatList()
            fun quad(a: FloatArray, b: FloatArray, c: FloatArray, d: FloatArray) { for (p in listOf(a, b, c, a, c, d, a, c, b, a, d, c)) out.addP(p) }
            for ((a, c) in path.zipWithNext()) quad(a, c, up(c, height), up(a, height))
            val (a, b, c, d) = path.map { up(it, height) }
            quad(a, b, c, d)
            k.lit().add(Geo.flat(out.toArray()), Col.hex(0x060d1a))
        }

        /** Glowing rails along the foot and top of side [s] and up both its ends, a few centimetres proud of the face so the dark solid never hides them. */
        private fun lightRails(s: Side) {
            fun out(p: FloatArray) = v(p[0] + s.ox * 0.03f, p[1], p[2] + s.oz * 0.03f)
            val a = out(s.a); val c = out(s.c)
            for ((p0, p1) in listOf(a to c, c to a)) {
                band(k, up(p0, 0.24f), up(p1, 0.24f), 0.22f, glow)
                band(k, up(p0, height), up(p1, height), RAIL_W, glow)
            }
            val ux = s.dx / s.len * RAIL_W; val uz = s.dz / s.len * RAIL_W
            for ((p0, sx, sz) in listOf(Triple(a, ux, uz), Triple(c, -ux, -uz))) {
                val p1 = v(p0[0] + sx, p0[1], p0[2] + sz)
                band(k, up(p0, height), up(p1, height), height, glow); band(k, up(p1, height), up(p0, height), height, glow)
            }
        }

        /** Orange and white along the foot of side [s], just outside the spur. */
        private fun kerb(s: Side) {
            val n = maxOf(1, (s.len / 1.6f).toInt())
            fun foot(f: Float) = v(s.a[0] + s.dx * f, s.a[1] + (s.c[1] - s.a[1]) * f + 0.04f, s.a[2] + s.dz * f)
            fun outer(p: FloatArray) = v(p[0] + s.ox * 1.2f, p[1], p[2] + s.oz * 1.2f)
            for (j in 0 until n) {
                val s0 = foot(j / n.toFloat()); val s1 = foot((j + 1) / n.toFloat())
                val t0 = outer(s0); val t1 = outer(s1)
                k.flat().addPositions(floatArrayOf(*s0, *t0, *t1, *s0, *t1, *s1, *s0, *t1, *t0, *s0, *s1, *t1), if (j % 2 == 0) ORANGE else KERB_WHITE)
            }
        }
    }

    // ------------------------------------------------------------------ decks

    /** Adds triangle (a, b, c) to [out], wound so it faces [ox], [oy], [oz] (roughly), with its normal to [n]. */
    private fun face(out: FloatList, n: FloatList, a: FloatArray, b: FloatArray, c: FloatArray, ox: Float, oy: Float, oz: Float) {
        val ux = b[0] - a[0]; val uy = b[1] - a[1]; val uz = b[2] - a[2]
        val vx = c[0] - a[0]; val vy = c[1] - a[1]; val vz = c[2] - a[2]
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
    /** How far a thick outline stands off the wall it runs along, in metres, so the wall can't show through it. */
    private const val BAND_OUT = 0.03f

    /** A thick line: a band hanging [hgt] down from the edge a to b (a negative [hgt] stands up from it), along a face you can hit. */
    private fun band(k: Kit, a: FloatArray, b: FloatArray, hgt: Float, c: Col) {
        k.flat().addPositions(floatArrayOf(a[0], a[1], a[2], b[0], b[1], b[2], b[0], b[1] - hgt, b[2], a[0], a[1], a[2], b[0], b[1] - hgt, b[2], a[0], a[1] - hgt, a[2]), c)
    }

    /** A thick line: a strip [w] wide lying along a to b, just above the surface, outlining a ramp or a jump. */
    private fun strip(k: Kit, a: FloatArray, b: FloatArray, w: Float, c: Col) {
        val dx = b[0] - a[0]; val dz = b[2] - a[2]
        val l = sqrt(dx * dx + dz * dz)
        if (l < 1e-4f) return
        val nx = -dz / l * w / 2; val nz = dx / l * w / 2
        val ya = a[1] + 0.06f; val yb = b[1] + 0.06f
        k.flat().addPositions(floatArrayOf(
            a[0] - nx, ya, a[2] - nz, b[0] - nx, yb, b[2] - nz, b[0] + nx, yb, b[2] + nz, a[0] - nx, ya, a[2] - nz, b[0] + nx, yb, b[2] + nz,
            a[0] + nx, ya, a[2] + nz,
        ), c)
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
    private fun ramp(d: Deck, floor: FloatList, k: Kit, c: Col, e: Col, tint: Col) {
        val n = 2; val L = (if (d.alongX) d.hx else d.hz).toFloat(); val W = (if (d.alongX) d.hz else d.hx).toFloat()
        val dir = d.dir.toFloat()
        val base = d.base.toFloat()
        val h = d.h.toFloat()
        val F = minOf(Deck.FLARE.toFloat(), W * 0.45f)
        // a point at (along, across) in world space, the along axis pointing up the ramp
        fun w(a: Float, b: Float, y: Float): FloatArray = if (d.alongX) floatArrayOf(d.x.toFloat() + a * dir, y, d.z.toFloat() + b)
            else floatArrayOf(d.x.toFloat() + b, y, d.z.toFloat() + a * dir)
        fun yAt(t: Float, b: Float) = base + (h - base) * d.profile(t.toDouble()).toFloat() * d.flare(((W - abs(b)) / Deck.FLARE).toDouble()).toFloat()
        fun bot(t: Float) = if (d.lift > 0) base + (h - base) * d.profile(t.toDouble()).toFloat() - 1.4f else 0f
        // across: the left side, a few steps up its flare, the middle, and down the right flare
        val bs = floatArrayOf(-W, -W + F, W - F, W)
        val top = FloatList(); val tris = FloatList(); val nrm = FloatList()
        val ux = if (d.alongX) dir else 0f; val uz = if (d.alongX) 0f else dir
        for (i in 0 until n) {
            val t0 = i / n.toFloat(); val t1 = (i + 1) / n.toFloat()
            val a0 = -L + 2 * L * t0; val a1 = -L + 2 * L * t1
            for (j in 0 until bs.size - 1) {
                val b0 = bs[j]; val b1 = bs[j + 1]
                upTri(top, w(a0, b0, yAt(t0, b0) + 0.03f), w(a1, b0, yAt(t1, b0) + 0.03f), w(a1, b1, yAt(t1, b1) + 0.03f))
                upTri(top, w(a0, b0, yAt(t0, b0) + 0.03f), w(a1, b1, yAt(t1, b1) + 0.03f), w(a0, b1, yAt(t0, b1) + 0.03f))
            }
            // the sides, from the level it starts on down to what's under it
            for (sd in floatArrayOf(-W, W)) {
                val ox = if (d.alongX) 0f else sd; val oz = if (d.alongX) sd else 0f
                val q0 = w(a0, sd, yAt(t0, sd)); val q1 = w(a1, sd, yAt(t1, sd))
                val b0 = w(a0, sd, bot(t0)); val b1 = w(a1, sd, bot(t1))
                if (q0[1] - b0[1] > 0.02f || q1[1] - b1[1] > 0.02f) { face(tris, nrm, b0, q0, q1, ox, 0f, oz); face(tris, nrm, b0, q1, b1, ox, 0f, oz) }
            }
            // underneath, for a ramp on a bridge
            if (d.lift > 0) {
                val b00 = w(a0, -W, bot(t0)); val b01 = w(a0, W, bot(t0)); val b10 = w(a1, -W, bot(t1))
                val b11 = w(a1, W, bot(t1)); face(tris, nrm, b00, b10, b11, 0f, -1f, 0f)
                face(tris, nrm, b00, b11, b01, 0f, -1f, 0f)
            }
        }
        // the high end (a kicker's drop, or hidden against the deck it climbs to) and the low end, following the flared top
        for ((t, sgn) in listOf(1f to 1f, 0f to -1f)) {
            val a = -L + 2 * L * t
            for (j in 0 until bs.size - 1) {
                val p0 = w(a, bs[j], bot(t)); val p1 = w(a, bs[j + 1], bot(t))
                val p2 = w(a, bs[j + 1], yAt(t, bs[j + 1])); val p3 = w(a, bs[j], yAt(t, bs[j]))
                if (p2[1] - p1[1] < 0.05f && p3[1] - p0[1] < 0.05f) continue
                face(tris, nrm, p0, p1, p2, ux * sgn, 0f, uz * sgn); face(tris, nrm, p0, p2, p3, ux * sgn, 0f, uz * sgn)
            }
        }
        floor.addAll(top.toArray())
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
    private fun diamond(d: Deck, floor: FloatList, k: Kit, c: Col, tint: Col) {
        val cx = d.x.toFloat(); val cz = d.z.toFloat()
        val hx = d.hx.toFloat(); val hz = d.hz.toFloat()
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
        floor.addAll(tris.toArray())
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

    /** A glowing band round the top edge of a round deck of radius [r], [h] high, or round the hole in a ring ([inner]). */
    private fun rim(k: Kit, cx: Float, cz: Float, r: Float, h: Float, n: Int, c: Col, inner: Boolean = false) {
        // (on the outside, far enough that the middles of its flat pieces clear the wall too)
        val out = if (inner) r - BAND_OUT else r / cos(PI.toFloat() / n) + BAND_OUT
        for (i in 0 until n) {
            val a0 = i * 2 * PI.toFloat() / n; val a1 = (i + 1) * 2 * PI.toFloat() / n
            band(k, v(cx + cos(a0) * out, h, cz + sin(a0) * out), v(cx + cos(a1) * out, h, cz + sin(a1) * out), minOf(0.45f, h), c)
        }
    }

    /** A ring-shaped deck: outer and inner walls and a flat top. */
    private fun ring(d: Deck, floor: FloatList, k: Kit, c: Col, e: Col, tint: Col) {
        val n = 96
        val cx = d.x.toFloat(); val cz = d.z.toFloat(); val h = d.h.toFloat()
        val r = d.r.toFloat(); val ri = d.rIn.toFloat()
        val tris = FloatList()
        val nrm = FloatList()
        val top = FloatList()
        val ln = FloatList()
        for (i in 0 until n) {
            val a0 = i * 2 * PI.toFloat() / n; val a1 = (i + 1) * 2 * PI.toFloat() / n
            val c0 = cos(a0); val s0 = sin(a0)
            val c1 = cos(a1); val s1 = sin(a1)
            fun p(rr: Float, cc: Float, ss: Float, y: Float) = floatArrayOf(cx + cc * rr, y, cz + ss * rr)
            face(tris, nrm, p(r, c0, s0, 0f), p(r, c1, s1, 0f), p(r, c1, s1, h), (c0 + c1), 0f, (s0 + s1))
            face(tris, nrm, p(r, c0, s0, 0f), p(r, c1, s1, h), p(r, c0, s0, h), (c0 + c1), 0f, (s0 + s1))
            face(tris, nrm, p(ri, c0, s0, 0f), p(ri, c1, s1, 0f), p(ri, c1, s1, h), -(c0 + c1), 0f, -(s0 + s1))
            face(tris, nrm, p(ri, c0, s0, 0f), p(ri, c1, s1, h), p(ri, c0, s0, h), -(c0 + c1), 0f, -(s0 + s1))
            upTri(top, p(ri, c0, s0, h + 0.03f), p(r, c0, s0, h + 0.03f), p(r, c1, s1, h + 0.03f))
            upTri(top, p(ri, c0, s0, h + 0.03f), p(r, c1, s1, h + 0.03f), p(ri, c1, s1, h + 0.03f))
            for (rr in floatArrayOf(r, ri)) { ln.addP(p(rr, c0, s0, h + 0.04f)); ln.addP(p(rr, c1, s1, h + 0.04f)) }
        }
        k.lit().add(Geo(tris.toArray(), nrm.toArray()), c, e)
        floor.addAll(top.toArray())
        k.lines.addPositions(ln.toArray(), tint * 1.5f)
        rim(k, cx, cz, r, h, n, tint * EDGE_GLOW); rim(k, cx, cz, ri, h, n, tint * EDGE_GLOW, inner = true)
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
