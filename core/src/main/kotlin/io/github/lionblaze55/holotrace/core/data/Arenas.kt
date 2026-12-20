/*
 * Arenas: the decks for arena rounds and deathmatch.
 *
 * Each arena is laid out at a compact size and then opened out in both directions, so the floor
 * plans stay easy to read and edit here. Heights stay as they are, ramps keep their steepness and
 * thin glass walls stay thin.
 *
 * Each arena is built at one size (small, medium or large, see [MapSize] and [Arenas.SIZES]),
 * which is how the lobby's map pools sort them. A couple also come as a variant at another size
 * ([Arenas.VARIANT_SIZES]); a variant's id adds the size's suffix ("basin@s"). [Arenas.byId]
 * finds both.
 */
package io.github.lionblaze55.holotrace.core.data

import io.github.lionblaze55.holotrace.core.util.P2
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

/**
 * A solid object on the deck that a cycle can't get over: a round pillar or a box (a wall).
 * No arena uses these any more (tall things blocked the view, and anything tall should be
 * reachable: use a raised [Deck] with a ramp or a launch pad instead); the game still handles
 * them if one is added.
 */
class Obstacle(val circle: Boolean, var x: Double, var z: Double, var r: Double = 0.0, var hx: Double = 0.0, var hz: Double = 0.0) {
    /** True if the point is inside this obstacle grown by margin [m]. */
    fun contains(px: Double, pz: Double, m: Double = 0.0): Boolean =
        if (circle) { val dx = px - x; val dz = pz - z; dx * dx + dz * dz < (r + m) * (r + m) }
        else Math.abs(px - x) < hx + m && Math.abs(pz - z) < hz + m
}

/** A launch pad: riding over it throws the cycle into the air. [y] is the height of the floor it sits on. */
class LaunchPad(var x: Double, var z: Double, var r: Double, val y: Double = 0.0)

/** The shape of a raised deck. */
enum class DeckKind { BOX, CIRCLE, RAMP, DIAMOND }

/**
 * A raised floor. A [DeckKind.BOX] is [hx] by [hz] (half sizes) and [h] high; a
 * [DeckKind.CIRCLE] has radius [r]. A [DeckKind.RAMP] rises along x ([alongX]) or z, towards
 * the side given by [dir] (+1 or -1), from height [base] to [h]. A [DeckKind.DIAMOND] is a low
 * mound shaped like a diamond (a rhombus with its points [hx] along x and [hz] along z): flat on
 * top across the middle [base] fraction of it, and sloping down to the floor all round, so riding
 * over it at speed throws you into the air.
 */
class Deck(
    val kind: DeckKind, var x: Double, var z: Double,
    var hx: Double = 0.0, var hz: Double = 0.0, var r: Double = 0.0,
    val h: Double, val alongX: Boolean = true, val dir: Int = 1, val base: Double = 0.0,
) {
    /** The height of this deck at a point, or -1 if the point is off it. */
    fun heightAt(px: Double, pz: Double): Double = when (kind) {
        DeckKind.CIRCLE -> { val dx = px - x; val dz = pz - z; if (dx * dx + dz * dz < r * r) h else -1.0 }
        DeckKind.DIAMOND -> {
            // 0 at the centre, 1 on the outline
            val s = Math.abs(px - x) / hx + Math.abs(pz - z) / hz
            if (s >= 1) -1.0 else h * ((1 - s) / (1 - base)).coerceAtMost(1.0)
        }
        else -> if (Math.abs(px - x) < hx && Math.abs(pz - z) < hz) {
            if (kind == DeckKind.RAMP) {
                val t = (((if (alongX) (px - x) / hx else (pz - z) / hz) * dir) + 1) / 2
                base + (h - base) * t
            } else h
        } else -1.0
    }
}

/**
 * An arena deck.
 * @property boundary the edge of the deck as a polygon; riding off it shatters you.
 * @property radius roughly how far the deck reaches from the centre (for cameras and spawns).
 * @property tint the colour of its grid lines and lights, as 0xRRGGBB.
 */
class Arena(
    id: String, val name: String, val desc: String,
    var boundary: List<P2>, var radius: Double, val tint: Int,
    val obstacles: List<Obstacle> = emptyList(), val pads: List<LaunchPad> = emptyList(), val decks: List<Deck> = emptyList(),
) {
    /** The arena's id: the plain name, or for a variant the name plus its size suffix ("basin@s"). */
    var id: String = id; internal set
    /** Which size this arena was built at. Set while the list is built. */
    var size: MapSize = MapSize.LARGE; internal set

    /** The floor height at a point: the tallest deck or ramp under it, or 0. */
    fun groundAt(x: Double, z: Double): Double {
        var g = 0.0
        for (d in decks) { val h = d.heightAt(x, z); if (h > g) g = h }
        return g
    }
}

/** The arena list. */
object Arenas {
    private fun circle(r: Double, n: Int = 64) = List(n) { val a = it.toDouble() / n * PI * 2; P2(cos(a) * r, sin(a) * r) }
    private fun capsule(r: Double, half: Double, n: Int = 32): List<P2> {
        val p = ArrayList<P2>()
        for (i in 0..n) { val a = -PI / 2 + i.toDouble() / n * PI; p += P2(half + cos(a) * r, sin(a) * r) }
        for (i in 0..n) { val a = PI / 2 + i.toDouble() / n * PI; p += P2(-half + cos(a) * r, sin(a) * r) }
        return p
    }
    private fun rect(hx: Double, hz: Double) = listOf(P2(-hx, -hz), P2(hx, -hz), P2(hx, hz), P2(-hx, hz))
    private fun hex(r: Double) = List(6) { val a = it / 6.0 * PI * 2 + PI / 6; P2(cos(a) * r, sin(a) * r) }
    private fun star(r1: Double, r2: Double, k: Int) = List(k * 2) { val a = it.toDouble() / (k * 2) * PI * 2; val r = if (it % 2 == 1) r2 else r1; P2(cos(a) * r, sin(a) * r) }
    private fun pad(x: Double, z: Double, r: Double, y: Double = 0.0) = LaunchPad(x, z, r, y)
    private fun ramp(x: Double, z: Double, hx: Double, hz: Double, alongX: Boolean, dir: Int, h: Double, base: Double = 0.0) =
        Deck(DeckKind.RAMP, x, z, hx, hz, h = h, alongX = alongX, dir = dir, base = base)
    private fun deckBox(x: Double, z: Double, hx: Double, hz: Double, h: Double) = Deck(DeckKind.BOX, x, z, hx, hz, h = h)
    private fun deckCircle(x: Double, z: Double, r: Double, h: Double) = Deck(DeckKind.CIRCLE, x, z, r = r, h = h)
    /** A diamond mound: points [hx] and [hz] from the centre, [h] high, flat across the middle [top] of it. */
    private fun diamond(x: Double, z: Double, hx: Double, hz: Double, h: Double, top: Double) = Deck(DeckKind.DIAMOND, x, z, hx, hz, h = h, base = top)
    private fun ellipse(rx: Double, rz: Double, n: Int = 72) = List(n) { val a = it.toDouble() / n * PI * 2; P2(cos(a) * rx, sin(a) * rz) }

    /**
     * The size each arena is built at. Bigger decks suit more riders and open riding; small ones
     * are close quarters.
     */
    val SIZES: Map<String, MapSize> = mapOf(
        "lens" to MapSize.SMALL, "narrows" to MapSize.SMALL, "fourfold" to MapSize.SMALL, "steps" to MapSize.SMALL,
        "halo" to MapSize.MEDIUM, "hive" to MapSize.MEDIUM, "starfall" to MapSize.MEDIUM, "terrace" to MapSize.MEDIUM, "oval" to MapSize.MEDIUM, "overpass" to MapSize.MEDIUM,
        "basin" to MapSize.LARGE, "causeway" to MapSize.LARGE, "ziggurat" to MapSize.LARGE, "citadel" to MapSize.LARGE, "spire" to MapSize.LARGE,
    )

    /** The few arenas that also come at a second size, and that size. */
    val VARIANT_SIZES: List<Pair<String, MapSize>> = listOf("basin" to MapSize.SMALL, "halo" to MapSize.LARGE)

    /** Builds every arena at its compact size. Called again for each variant, so it gets objects of its own. */
    private fun build(): List<Arena> = listOf(
        Arena("basin", "Glass Basin", "A wide open disc with four launch pads.", circle(92.0), 92.0, 0x31d8ff,
            pads = listOf(pad(46.0, 0.0, 5.0), pad(-46.0, 0.0, 5.0), pad(0.0, 46.0, 5.0), pad(0.0, -46.0, 5.0))),
        Arena("fourfold", "Fourfold", "Square deck with four raised blocks. Ride up their ramps, or launch from the middle.", rect(84.0, 84.0), 118.0, 0xff7a1a,
            decks = listOf(deckBox(-34.0, -34.0, 9.0, 9.0, 3.5), deckBox(34.0, -34.0, 9.0, 9.0, 3.5), deckBox(-34.0, 34.0, 9.0, 9.0, 3.5), deckBox(34.0, 34.0, 9.0, 9.0, 3.5),
                // one ramp up onto each block, from the side facing the middle
                ramp(-34.0, -18.0, 6.0, 7.0, false, -1, 3.5), ramp(34.0, 18.0, 6.0, 7.0, false, 1, 3.5),
                ramp(-18.0, 34.0, 7.0, 6.0, true, -1, 3.5), ramp(18.0, -34.0, 7.0, 6.0, true, 1, 3.5)),
            pads = listOf(pad(0.0, 0.0, 6.0))),
        Arena("halo", "Halo", "A ring round a raised plateau. Launch pads throw you up onto it.", circle(102.0), 102.0, 0xdff1ff,
            decks = listOf(deckCircle(0.0, 0.0, 24.0, 3.0)),
            pads = listOf(pad(34.0, 0.0, 4.5), pad(-34.0, 0.0, 4.5), pad(0.0, 34.0, 4.5), pad(0.0, -34.0, 4.5))),
        Arena("lens", "Twin Lens", "Long capsule. Duels down the straights, with a low dais at each end.", capsule(58.0, 50.0), 108.0, 0x3d8bff,
            decks = listOf(deckCircle(-50.0, 0.0, 8.0, 1.6), deckCircle(50.0, 0.0, 8.0, 1.6)), pads = listOf(pad(0.0, 0.0, 6.0))),
        Arena("hive", "Hive", "Hexagonal deck scattered with low platforms to hop across.", hex(104.0), 104.0, 0xffb347,
            decks = listOf(deckCircle(0.0, 0.0, 7.0, 1.6), deckCircle(42.0, 0.0, 5.0, 1.2), deckCircle(-42.0, 0.0, 5.0, 1.2), deckCircle(21.0, 36.0, 5.0, 1.2),
                deckCircle(-21.0, 36.0, 5.0, 1.2), deckCircle(21.0, -36.0, 5.0, 1.2), deckCircle(-21.0, -36.0, 5.0, 1.2))),
        Arena("starfall", "Starfall", "Star-shaped deck. The points are traps.", star(112.0, 70.0, 5), 112.0, 0xff5a1f,
            pads = listOf(pad(0.0, 0.0, 7.0))),
        Arena("narrows", "The Narrows", "Three lanes split by low rails. Close quarters; jump the rails to switch lanes.", rect(96.0, 70.0), 120.0, 0x7fd4ff,
            decks = listOf(deckBox(0.0, -24.0, 44.0, 2.0, 1.3), deckBox(0.0, 24.0, 44.0, 2.0, 1.3)), pads = listOf(pad(72.0, 0.0, 5.0), pad(-72.0, 0.0, 5.0))),
        Arena("terrace", "Terraces", "A raised centre deck with a ramp on every side. Drop off the edge onto someone.", rect(92.0, 92.0), 128.0, 0x31d8ff,
            decks = listOf(deckBox(0.0, 0.0, 28.0, 28.0, 4.0), ramp(41.0, 0.0, 13.0, 9.0, true, -1, 4.0), ramp(-41.0, 0.0, 13.0, 9.0, true, 1, 4.0),
                ramp(0.0, 41.0, 9.0, 13.0, false, -1, 4.0), ramp(0.0, -41.0, 9.0, 13.0, false, 1, 4.0)),
            pads = listOf(pad(0.0, 0.0, 5.0, 4.0))),
        Arena("causeway", "Causeway", "A high road across the middle. Ride it, jump from it, or pass beside it.", rect(104.0, 74.0), 124.0, 0xff7a1a,
            decks = listOf(deckBox(0.0, 0.0, 62.0, 9.0, 4.0), ramp(76.0, 0.0, 14.0, 9.0, true, -1, 4.0), ramp(-76.0, 0.0, 14.0, 9.0, true, 1, 4.0),
                ramp(0.0, 21.0, 8.0, 12.0, false, -1, 4.0), ramp(0.0, -21.0, 8.0, 12.0, false, 1, 4.0),
                deckBox(0.0, 52.0, 20.0, 7.0, 2.2), ramp(29.0, 52.0, 9.0, 7.0, true, -1, 2.2), ramp(-29.0, 52.0, 9.0, 7.0, true, 1, 2.2),
                deckBox(0.0, -52.0, 20.0, 7.0, 2.2), ramp(29.0, -52.0, 9.0, 7.0, true, -1, 2.2), ramp(-29.0, -52.0, 9.0, 7.0, true, 1, 2.2))),
        Arena("ziggurat", "Ziggurat", "Two stacked tiers. The top is the place to be until someone comes up after you.", circle(106.0), 106.0, 0xdff1ff,
            decks = listOf(deckCircle(0.0, 0.0, 46.0, 3.0), deckCircle(0.0, 0.0, 20.0, 6.0),
                ramp(55.0, 0.0, 12.0, 9.0, true, -1, 3.0), ramp(-55.0, 0.0, 12.0, 9.0, true, 1, 3.0), ramp(0.0, 55.0, 9.0, 12.0, false, -1, 3.0), ramp(0.0, -55.0, 9.0, 12.0, false, 1, 3.0),
                // up from the lower tier onto the top
                ramp(28.0, 0.0, 8.0, 6.0, true, -1, 6.0, 3.0), ramp(-28.0, 0.0, 8.0, 6.0, true, 1, 6.0, 3.0), ramp(0.0, 28.0, 6.0, 8.0, false, -1, 6.0, 3.0), ramp(0.0, -28.0, 6.0, 8.0, false, 1, 6.0, 3.0))),
        // ---- multi-level decks and the oval
        Arena("oval", "The Oval", "A plain flat oval with a low diamond in the middle to jump off.", ellipse(110.0, 68.0), 110.0, 0x31d8ff,
            decks = listOf(diamond(0.0, 0.0, 30.0, 16.0, 2.2, 0.55))),
        Arena("overpass", "Overpass", "Two raised bridges joined by a higher crossing. Ramps up, pads up, and drops everywhere.", rect(100.0, 80.0), 128.0, 0xff7a1a,
            decks = listOf(
                // the bridges, 4 m up, with a ramp at each end
                deckBox(0.0, -26.0, 60.0, 8.0, 4.0), deckBox(0.0, 26.0, 60.0, 8.0, 4.0),
                ramp(72.0, -26.0, 12.0, 8.0, true, -1, 4.0), ramp(-72.0, -26.0, 12.0, 8.0, true, 1, 4.0),
                ramp(72.0, 26.0, 12.0, 8.0, true, -1, 4.0), ramp(-72.0, 26.0, 12.0, 8.0, true, 1, 4.0),
                // the crossing between them, 7 m up, ramped up from both bridges
                deckBox(0.0, 0.0, 8.0, 8.0, 7.0), ramp(0.0, -13.0, 8.0, 5.0, false, 1, 7.0, 4.0), ramp(0.0, 13.0, 8.0, 5.0, false, -1, 7.0, 4.0)),
            // pads between the bridges throw you up onto them, or onto the crossing
            pads = listOf(pad(-36.0, 0.0, 5.0), pad(36.0, 0.0, 5.0), pad(0.0, -56.0, 5.0), pad(0.0, 56.0, 5.0))),
        Arena("citadel", "Citadel", "A raised walkway round a sunken yard, and a keep in the middle you can only reach by ramp or pad.", rect(96.0, 96.0), 136.0, 0xdff1ff,
            decks = listOf(
                // the walkway, 3 m up, all the way round
                deckBox(0.0, -50.0, 58.0, 8.0, 3.0), deckBox(0.0, 50.0, 58.0, 8.0, 3.0), deckBox(50.0, 0.0, 8.0, 42.0, 3.0), deckBox(-50.0, 0.0, 8.0, 42.0, 3.0),
                // ramps up onto it from outside
                ramp(0.0, -70.0, 8.0, 12.0, false, 1, 3.0), ramp(0.0, 70.0, 8.0, 12.0, false, -1, 3.0), ramp(70.0, 0.0, 12.0, 8.0, true, -1, 3.0), ramp(-70.0, 0.0, 12.0, 8.0, true, 1, 3.0),
                // the keep, 6.5 m up, with a long ramp from the yard on two sides
                deckBox(0.0, 0.0, 14.0, 14.0, 6.5), ramp(0.0, 24.0, 7.0, 10.0, false, -1, 6.5), ramp(0.0, -24.0, 7.0, 10.0, false, 1, 6.5)),
            // pads in the yard's corners throw you up onto the walkway or the keep
            pads = listOf(pad(30.0, 30.0, 4.5), pad(-30.0, 30.0, 4.5), pad(30.0, -30.0, 4.5), pad(-30.0, -30.0, 4.5), pad(0.0, 0.0, 4.0, 6.5))),
        Arena("steps", "Steps", "A ridge of terraces up the middle: climb the ramps, drop off the edges, ride round the ends.", rect(90.0, 70.0), 114.0, 0x3d8bff,
            decks = listOf(
                deckBox(-22.0, 0.0, 12.0, 40.0, 2.0), deckBox(0.0, 0.0, 10.0, 40.0, 4.5), deckBox(22.0, 0.0, 12.0, 40.0, 2.0),
                // up from the floor onto the low terraces
                ramp(-41.0, -20.0, 7.0, 8.0, true, 1, 2.0), ramp(-41.0, 20.0, 7.0, 8.0, true, 1, 2.0), ramp(41.0, -20.0, 7.0, 8.0, true, -1, 2.0), ramp(41.0, 20.0, 7.0, 8.0, true, -1, 2.0),
                // and up from them onto the top
                ramp(-14.0, 0.0, 4.0, 8.0, true, 1, 4.5, 2.0), ramp(14.0, 0.0, 4.0, 8.0, true, -1, 4.5, 2.0)),
            pads = listOf(pad(-60.0, 0.0, 5.0), pad(60.0, 0.0, 5.0))),
        Arena("spire", "Spire", "A wide mid tier with a tall spire top you can only reach from the launch pads.", circle(104.0), 104.0, 0xff5a1f,
            decks = listOf(deckCircle(0.0, 0.0, 48.0, 3.0), deckCircle(0.0, 0.0, 16.0, 9.0),
                ramp(58.0, 0.0, 10.0, 9.0, true, -1, 3.0), ramp(-58.0, 0.0, 10.0, 9.0, true, 1, 3.0), ramp(0.0, 58.0, 9.0, 10.0, false, -1, 3.0), ramp(0.0, -58.0, 9.0, 10.0, false, 1, 3.0)),
            // pads on the mid tier launch you high enough to land on the spire top
            pads = listOf(pad(24.0, 24.0, 4.5, 3.0), pad(-24.0, 24.0, 4.5, 3.0), pad(24.0, -24.0, 4.5, 3.0), pad(-24.0, -24.0, 4.5, 3.0), pad(70.0, 50.0, 4.5), pad(-70.0, -50.0, 4.5))),
    )


    /** Every arena at its own size, the one campaign events use. Glass Basin is the default. */
    val ALL: List<Arena> = build().onEach { a -> a.size = SIZES[a.id] ?: MapSize.MEDIUM; openOut(a, a.size.scale) }

    /** The extra-size variants, such as a small Glass Basin. */
    val VARIANTS: List<Arena> by lazy {
        VARIANT_SIZES.mapNotNull { (base, size) ->
            build().firstOrNull { it.id == base }?.also { a -> a.id = base + size.suffix; a.size = size; openOut(a, size.scale) }
        }
    }

    /** The arena id without a variant's size suffix: "basin@s" is "basin". */
    fun baseId(id: String?): String = id?.substringBefore('@') ?: ""

    /**
     * Grows an arena's floor plan by [k]. Pads grow a little, obstacles and decks move outwards
     * and grow (thin walls, under 4 m, keep their thickness), and each ramp keeps its top edge
     * against the deck it serves. A ramp up from the floor gets only 20% longer, so it still
     * launches the same way; a ramp between two raised decks grows with the plan, so it still
     * reaches all the way across the gap between them.
     */
    private fun openOut(a: Arena, k: Double) {
        a.boundary = a.boundary.map { P2(it.x * k, it.z * k) }
        a.radius *= k
        for (o in a.obstacles) {
            o.x *= k; o.z *= k; o.r *= k
            if (!o.circle) { if (o.hx >= 4) o.hx *= k; if (o.hz >= 4) o.hz *= k }
        }
        for (p in a.pads) { p.x *= k; p.z *= k; p.r *= 1.25 }
        for (d in a.decks) {
            if (d.kind != DeckKind.RAMP) { d.x *= k; d.z *= k; d.r *= k; d.hx *= k; d.hz *= k; continue }
            val len = if (d.alongX) d.hx else d.hz
            val top = ((if (d.alongX) d.x else d.z) + d.dir * len) * k
            val nl = if (d.base > 0) len * k else len * 1.2
            if (d.alongX) { d.x = top - d.dir * nl; d.hx = nl; d.z *= k; d.hz *= 1.35 }
            else { d.z = top - d.dir * nl; d.hz = nl; d.x *= k; d.hx *= 1.35 }
        }
    }

    /** The arena or variant with [id]; an unknown variant falls back to its arena, anything else to Glass Basin. */
    fun byId(id: String?): Arena =
        ALL.firstOrNull { it.id == id } ?: VARIANTS.firstOrNull { it.id == id } ?: ALL.firstOrNull { it.id == baseId(id) } ?: ALL[0]
}
