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

/** A solid object on the deck that a cycle shatters against: a round pillar or a box (a wall). */
class Obstacle(val circle: Boolean, var x: Double, var z: Double, var r: Double = 0.0, var hx: Double = 0.0, var hz: Double = 0.0) {
    /** True if the point is inside this obstacle grown by margin [m]. */
    fun contains(px: Double, pz: Double, m: Double = 0.0): Boolean =
        if (circle) { val dx = px - x; val dz = pz - z; dx * dx + dz * dz < (r + m) * (r + m) }
        else Math.abs(px - x) < hx + m && Math.abs(pz - z) < hz + m
}

/** A launch pad: riding over it throws the cycle into the air. [y] is the height of the floor it sits on. */
class LaunchPad(var x: Double, var z: Double, var r: Double, val y: Double = 0.0)

/** The shape of a raised deck. */
enum class DeckKind { BOX, CIRCLE, RAMP }

/**
 * A raised floor. A [DeckKind.BOX] is [hx] by [hz] (half sizes) and [h] high; a
 * [DeckKind.CIRCLE] has radius [r]. A [DeckKind.RAMP] rises along x ([alongX]) or z, towards
 * the side given by [dir] (+1 or -1), from height [base] to [h].
 */
class Deck(
    val kind: DeckKind, var x: Double, var z: Double,
    var hx: Double = 0.0, var hz: Double = 0.0, var r: Double = 0.0,
    val h: Double, val alongX: Boolean = true, val dir: Int = 1, val base: Double = 0.0,
) {
    /** The height of this deck at a point, or -1 if the point is off it. */
    fun heightAt(px: Double, pz: Double): Double = when (kind) {
        DeckKind.CIRCLE -> { val dx = px - x; val dz = pz - z; if (dx * dx + dz * dz < r * r) h else -1.0 }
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
    private fun circ(x: Double, z: Double, r: Double) = Obstacle(true, x, z, r = r)
    private fun box(x: Double, z: Double, hx: Double, hz: Double) = Obstacle(false, x, z, hx = hx, hz = hz)
    private fun pad(x: Double, z: Double, r: Double, y: Double = 0.0) = LaunchPad(x, z, r, y)
    private fun ramp(x: Double, z: Double, hx: Double, hz: Double, alongX: Boolean, dir: Int, h: Double, base: Double = 0.0) =
        Deck(DeckKind.RAMP, x, z, hx, hz, h = h, alongX = alongX, dir = dir, base = base)
    private fun deckBox(x: Double, z: Double, hx: Double, hz: Double, h: Double) = Deck(DeckKind.BOX, x, z, hx, hz, h = h)
    private fun deckCircle(x: Double, z: Double, r: Double, h: Double) = Deck(DeckKind.CIRCLE, x, z, r = r, h = h)

    /**
     * The size each arena is built at. Bigger decks suit more riders and open riding; small ones
     * are close quarters.
     */
    val SIZES: Map<String, MapSize> = mapOf(
        "lens" to MapSize.SMALL, "narrows" to MapSize.SMALL, "fourfold" to MapSize.SMALL,
        "halo" to MapSize.MEDIUM, "hive" to MapSize.MEDIUM, "starfall" to MapSize.MEDIUM, "terrace" to MapSize.MEDIUM,
        "basin" to MapSize.LARGE, "causeway" to MapSize.LARGE, "ziggurat" to MapSize.LARGE,
    )

    /** The few arenas that also come at a second size, and that size. */
    val VARIANT_SIZES: List<Pair<String, MapSize>> = listOf("basin" to MapSize.SMALL, "halo" to MapSize.LARGE)

    /** Builds every arena at its compact size. Called again for each variant, so it gets objects of its own. */
    private fun build(): List<Arena> = listOf(
        Arena("basin", "Glass Basin", "A wide open disc with four launch pads.", circle(92.0), 92.0, 0x31d8ff,
            pads = listOf(pad(46.0, 0.0, 5.0), pad(-46.0, 0.0, 5.0), pad(0.0, 46.0, 5.0), pad(0.0, -46.0, 5.0))),
        Arena("fourfold", "Fourfold", "Square deck with four crystal monoliths.", rect(84.0, 84.0), 118.0, 0xff7a1a,
            obstacles = listOf(box(-34.0, -34.0, 6.0, 6.0), box(34.0, -34.0, 6.0, 6.0), box(-34.0, 34.0, 6.0, 6.0), box(34.0, 34.0, 6.0, 6.0)),
            pads = listOf(pad(0.0, 0.0, 6.0))),
        Arena("halo", "Halo", "A ring around a crystal core. Keep circling.", circle(102.0), 102.0, 0xdff1ff,
            obstacles = listOf(circ(0.0, 0.0, 24.0))),
        Arena("lens", "Twin Lens", "Long capsule. Duels down the straights.", capsule(58.0, 50.0), 108.0, 0x3d8bff,
            obstacles = listOf(circ(-50.0, 0.0, 8.0), circ(50.0, 0.0, 8.0)), pads = listOf(pad(0.0, 0.0, 6.0))),
        Arena("hive", "Hive", "Hexagonal deck scattered with shards.", hex(104.0), 104.0, 0xffb347,
            obstacles = listOf(circ(0.0, 0.0, 7.0), circ(42.0, 0.0, 5.0), circ(-42.0, 0.0, 5.0), circ(21.0, 36.0, 5.0), circ(-21.0, 36.0, 5.0), circ(21.0, -36.0, 5.0), circ(-21.0, -36.0, 5.0))),
        Arena("starfall", "Starfall", "Star-shaped deck. The points are traps.", star(112.0, 70.0, 5), 112.0, 0xff5a1f,
            pads = listOf(pad(0.0, 0.0, 7.0))),
        Arena("narrows", "The Narrows", "Three lanes split by glass walls. Close quarters.", rect(96.0, 70.0), 120.0, 0x7fd4ff,
            obstacles = listOf(box(0.0, -24.0, 44.0, 2.5), box(0.0, 24.0, 44.0, 2.5)), pads = listOf(pad(72.0, 0.0, 5.0), pad(-72.0, 0.0, 5.0))),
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
                ramp(20.0, 20.0, 8.0, 7.0, true, -1, 6.0, 3.0), ramp(-20.0, -20.0, 8.0, 7.0, true, 1, 6.0, 3.0), ramp(-20.0, 20.0, 7.0, 8.0, false, -1, 6.0, 3.0), ramp(20.0, -20.0, 7.0, 8.0, false, 1, 6.0, 3.0))),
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
     * against the deck it serves and gets only 20% longer, so it still launches the same way.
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
            val nl = len * 1.2
            if (d.alongX) { d.x = top - d.dir * nl; d.hx = nl; d.z *= k; d.hz *= 1.35 }
            else { d.z = top - d.dir * nl; d.hz = nl; d.x *= k; d.hx *= 1.35 }
        }
    }

    /** The arena or variant with [id]; an unknown variant falls back to its arena, anything else to Glass Basin. */
    fun byId(id: String?): Arena =
        ALL.firstOrNull { it.id == id } ?: VARIANTS.firstOrNull { it.id == id } ?: ALL.firstOrNull { it.id == baseId(id) } ?: ALL[0]
}
