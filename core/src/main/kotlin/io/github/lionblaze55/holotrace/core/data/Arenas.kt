/*
 * Arenas: the decks for arena rounds and deathmatch.
 *
 * Each arena is laid out at a compact size and then opened out in both directions, so the floor
 * plans stay easy to read and edit here. Heights stay as they are; ramps, kickers and diamonds keep
 * their size, so they're as steep on every map; thin walls stay thin.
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
 * [DeckKind.CIRCLE] has radius [r], and with an inner radius [rIn] it's a ring. A
 * [DeckKind.RAMP] rises along x ([alongX]) or z, towards the side given by [dir] (+1 or -1), from
 * height [base] to [h]. A [DeckKind.DIAMOND] is a four-sided jump shaped like a diamond (its points
 * [hx] along x and [hz] along z), rising from [base] to [h], flat across the middle [top] of it,
 * with faces that steepen towards the top so riding over it at speed, from any side, throws you
 * into the air.
 *
 * Ramps are straight slopes, with sides that slope down too so you can ride over their foot from
 * the side. A plain ramp leads up to the next level; a kicker ([kick] true) is short and steep and
 * the floor ends at its lip: it's a jump.
 *
 * Most decks are solid down to the floor. One with a [slab] thickness is a bridge: a floating
 * slab from h - slab up to h that you can ride under. Ramps and diamonds that sit on a bridge set
 * [lift] to the bridge's height, so riders underneath pass beneath them too.
 */
class Deck(
    val kind: DeckKind, var x: Double, var z: Double,
    var hx: Double = 0.0, var hz: Double = 0.0, var r: Double = 0.0,
    val h: Double, val alongX: Boolean = true, val dir: Int = 1, val base: Double = 0.0,
    val top: Double = 0.0, val kick: Boolean = false, var rIn: Double = 0.0,
    val slab: Double = 0.0, val lift: Double = 0.0,
) {
    /** The underside of a bridge ([slab] > 0), or 0 for a deck that's solid to the floor. */
    val bottom: Double get() = if (slab > 0) h - slab else 0.0
    /** The height a rider has to be at (or above) to ride on this deck rather than under it: 0 for solid decks. */
    val layer: Double get() = when { slab > 0 -> h; lift > 0 -> lift; else -> 0.0 }

    /** True if (px, pz) is inside this deck's outline. */
    fun covers(px: Double, pz: Double): Boolean = when (kind) {
        DeckKind.CIRCLE -> { val dx = px - x; val dz = pz - z; val d2 = dx * dx + dz * dz; d2 < r * r && d2 >= rIn * rIn }
        DeckKind.DIAMOND -> Math.abs(px - x) / hx + Math.abs(pz - z) / hz < 1
        else -> Math.abs(px - x) < hx && Math.abs(pz - z) < hz
    }

    /** The height of this deck at a point, or -1 if the point is off it. */
    fun heightAt(px: Double, pz: Double): Double {
        if (!covers(px, pz)) return -1.0
        return when (kind) {
            DeckKind.DIAMOND -> {
                // u is 0 on the outline and 1 where the flat top begins; the faces curve up, steepest at the top
                val s = Math.abs(px - x) / hx + Math.abs(pz - z) / hz
                val u = ((1 - s) / (1 - top)).coerceAtMost(1.0)
                base + (h - base) * u * (0.5 + 0.5 * u)
            }
            DeckKind.RAMP -> {
                val t = (((if (alongX) (px - x) / hx else (pz - z) / hz) * dir) + 1) / 2
                // the sides fall away to the level it starts from, so cutting across its foot rides over a curb
                val edge = (if (alongX) hz - Math.abs(pz - z) else hx - Math.abs(px - x)) / FLARE
                base + (h - base) * profile(t) * flare(edge)
            }
            else -> h
        }
    }

    /** How far up a ramp is at [t] (0 at the bottom, 1 at the top): a straight slope. */
    fun profile(t: Double): Double = t

    /** How much of its height a ramp keeps [e] flares in from its side (0 at the side, 1 from one flare in): straight too. */
    fun flare(e: Double): Double = e.coerceIn(0.0, 1.0)

    companion object {
        /** How wide a ramp's sloping sides are, metres. */
        const val FLARE = 2.5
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
    /** How far out riders start, round a circle; 0 means half the [radius]. */
    var spawnR: Double = 0.0
    /** The bridges, for the checks that only they need. */
    val slabs: List<Deck> by lazy { decks.filter { it.slab > 0 } }

    /**
     * The floor height at a point for a rider at height [y]: the tallest deck or ramp under it, or
     * 0. Bridges (and what sits on them) only count for riders up on them, so riders below pass
     * underneath. Leave [y] out to get the very top surface.
     */
    fun groundAt(x: Double, z: Double, y: Double = Double.POSITIVE_INFINITY): Double {
        var g = 0.0
        for (d in decks) {
            if (d.layer > 0 && y < d.layer - REACH) continue
            val h = d.heightAt(x, z); if (h > g) g = h
        }
        return g
    }

    /**
     * The bridge a rider at (x, z) and height [y] is inside, if any: below its top but with their
     * head in its underside. Whether that's riding into its side or jumping into it from below
     * depends on where they just were (see Game).
     */
    fun slabAt(x: Double, z: Double, y: Double): Deck? {
        for (d in slabs) if (y < d.h - REACH && y + CLEAR > d.bottom && d.covers(x, z)) return d
        return null
    }

    /**
     * If (x, z) is on a ramp's sloping side, for a rider at height [y] heading [heading]: how steep
     * the ground is the way they're going (rise over run; negative going down or away from it).
     * Not on a ramp's side: NaN.
     *
     * The side carries on for [OVERRUN] metres past the top of the ramp, for a rider who is still
     * below the top. Riding up a side you arrive lower than the deck the ramp leads to, and this has
     * the bank throw you up onto it instead of leaving you to run into its edge.
     */
    fun bankSlope(x: Double, z: Double, y: Double, heading: Double): Double {
        for (d in decks) {
            if (d.kind != DeckKind.RAMP) continue
            if (d.layer > 0 && y < d.layer - REACH) continue
            val across = if (d.alongX) z - d.z else x - d.x
            val inFromSide = (if (d.alongX) d.hz else d.hx) - Math.abs(across)
            if (inFromSide <= 0 || inFromSide >= Deck.FLARE) continue
            val len = if (d.alongX) d.hx else d.hz
            val t = (((if (d.alongX) x - d.x else z - d.z) / len * d.dir) + 1) / 2
            val pastTheTop = t >= 1 && t <= 1 + OVERRUN / (2 * len) && y < d.h - TOP_MARGIN
            if (!(t > 0 && t < 1) && !pastTheTop) continue
            // how high the middle of the ramp is here, above where its side starts
            val rise = (d.h - d.base) * d.profile(t.coerceAtMost(1.0))
            // which way the rider is going: in across the side, and up along the ramp
            val hx = Math.cos(heading); val hz = Math.sin(heading)
            val inward = -Math.signum(across) * (if (d.alongX) hz else hx)
            val up = d.dir * (if (d.alongX) hx else hz)
            return rise / Deck.FLARE * inward + (d.h - d.base) / (2 * len) * up
        }
        return Double.NaN
    }

    /** True if (x, z) is on a slope (a ramp or a diamond), where nobody should be put down. */
    fun onSlope(x: Double, z: Double): Boolean = decks.any { (it.kind == DeckKind.RAMP || it.kind == DeckKind.DIAMOND) && it.covers(x, z) }

    companion object {
        /** How far below a bridge's top a rider can be and still count as on it (they land on it, or step up onto it). */
        const val REACH = 1.0
        /**
         * How far past the top of a ramp its sloping side still counts (see [bankSlope]), metres: far enough to
         * reach a round deck, whose edge curves away from the ramp's straight top, at any speed.
         */
        const val OVERRUN = 3.5
        /** How far below the top of a ramp a rider must be to count as having come up its side. */
        const val TOP_MARGIN = 0.3
        /** A rider and cycle are this tall: under a bridge, their head meets its underside here. */
        const val CLEAR = 1.8
    }
}

/**
 * The shapes an arena's map draws, as groups of five floats in unit-square coordinates: kind,
 * centre x, centre y, width, height. Kinds: 1 circle, 2 ramp, 3 box, 4 wall block, 5 pillar,
 * 6 diamond, 7 ring (width is the outer diameter, height the inner), 8 bridge. [k] scales metres to
 * the unit square and ([ox], [oz]) is the point that lands in the middle.
 */
fun Arena.mapShapes(k: Double, ox: Double = 0.0, oz: Double = 0.0): FloatArray {
    val out = ArrayList<Float>()
    fun put(kind: Int, x: Double, z: Double, w: Double, h: Double) {
        out += kind.toFloat(); out += ((x - ox) * k + 0.5).toFloat(); out += ((z - oz) * k + 0.5).toFloat()
        out += (w * k).toFloat(); out += (h * k).toFloat()
    }
    for (d in decks) when (d.kind) {
        DeckKind.CIRCLE -> if (d.rIn > 0) put(7, d.x, d.z, d.r * 2, d.rIn * 2) else put(1, d.x, d.z, d.r * 2, d.r * 2)
        DeckKind.RAMP -> put(2, d.x, d.z, d.hx * 2, d.hz * 2)
        DeckKind.BOX -> put(if (d.slab > 0) 8 else 3, d.x, d.z, d.hx * 2, d.hz * 2)
        DeckKind.DIAMOND -> put(6, d.x, d.z, d.hx * 2, d.hz * 2)
    }
    for (o in obstacles) if (o.circle) put(5, o.x, o.z, o.r * 2, o.r * 2) else put(4, o.x, o.z, o.hx * 2, o.hz * 2)
    return out.toFloatArray()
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
    private fun ellipse(rx: Double, rz: Double, n: Int = 72) = List(n) { val a = it.toDouble() / n * PI * 2; P2(cos(a) * rx, sin(a) * rz) }
    private fun pad(x: Double, z: Double, r: Double, y: Double = 0.0) = LaunchPad(x, z, r, y)
    private fun deckBox(x: Double, z: Double, hx: Double, hz: Double, h: Double) = Deck(DeckKind.BOX, x, z, hx, hz, h = h)
    private fun deckCircle(x: Double, z: Double, r: Double, h: Double) = Deck(DeckKind.CIRCLE, x, z, r = r, h = h)
    /** A bridge: a [slab]-thick deck [h] up that you can ride under. */
    private fun bridge(x: Double, z: Double, hx: Double, hz: Double, h: Double, slab: Double = 1.5) = Deck(DeckKind.BOX, x, z, hx, hz, h = h, slab = slab)

    /** How steep a ramp between levels is: rise over run (about 21°). */
    private const val RAMP_SLOPE = 0.38

    /**
     * A ramp up to a deck. ([ex], [ez]) is the middle of its top edge, where it meets the deck;
     * it runs along x ([alongX]) or z and rises towards [dir], from [base] to [h], [w] wide either
     * side. Its length comes from the height it climbs ([RAMP_SLOPE]) and stays that length
     * whatever the arena's size; [lift] puts it on a bridge.
     */
    private fun up(ex: Double, ez: Double, alongX: Boolean, dir: Int, w: Double, h: Double, base: Double = 0.0, lift: Double = 0.0): Deck {
        val len = (h - base) / (2 * RAMP_SLOPE)
        return if (alongX) Deck(DeckKind.RAMP, ex - dir * len, ez, len, w, h = h, alongX = true, dir = dir, base = base, lift = lift)
        else Deck(DeckKind.RAMP, ex, ez - dir * len, w, len, h = h, alongX = false, dir = dir, base = base, lift = lift)
    }

    /** A kicker: a short, steep ramp up to a lip at ([ex], [ez]), [len] long, rising [rise] above [base]. Same arguments as [up]. */
    private fun kicker(ex: Double, ez: Double, alongX: Boolean, dir: Int, w: Double, rise: Double, base: Double = 0.0, len: Double = 9.0): Deck {
        val hl = len / 2
        return if (alongX) Deck(DeckKind.RAMP, ex - dir * hl, ez, hl, w, h = base + rise, alongX = true, dir = dir, base = base, kick = true)
        else Deck(DeckKind.RAMP, ex, ez - dir * hl, w, hl, h = base + rise, alongX = false, dir = dir, base = base, kick = true)
    }

    /**
     * A diamond jump: points [hx] along x and [hz] along z (metres, whatever the arena's size), [h]
     * high, flat across the middle [top] of it. Ride over it from any side and it throws you; ride
     * across a face and you bank off it. [base] and [lift] sit it on a raised deck or a bridge.
     */
    private fun diamond(x: Double, z: Double, hx: Double, hz: Double, h: Double, top: Double = 0.14, base: Double = 0.0, lift: Double = 0.0) =
        Deck(DeckKind.DIAMOND, x, z, hx, hz, h = base + h, base = base, top = top, lift = lift)

    /** A ring-shaped deck from radius [rIn] out to [r], [h] high. */
    private fun ring(rIn: Double, r: Double, h: Double) = Deck(DeckKind.CIRCLE, 0.0, 0.0, r = r, h = h, rIn = rIn)

    /**
     * The size each arena is built at. Bigger decks suit more riders and open riding; small ones
     * are close quarters.
     */
    val SIZES: Map<String, MapSize> = mapOf(
        "lens" to MapSize.SMALL, "narrows" to MapSize.SMALL, "fourfold" to MapSize.SMALL, "steps" to MapSize.SMALL,
        "halo" to MapSize.MEDIUM, "hive" to MapSize.MEDIUM, "starfall" to MapSize.MEDIUM, "terrace" to MapSize.MEDIUM, "oval" to MapSize.MEDIUM, "overpass" to MapSize.MEDIUM,
        "basin" to MapSize.LARGE, "causeway" to MapSize.LARGE, "ziggurat" to MapSize.LARGE, "citadel" to MapSize.LARGE, "spire" to MapSize.LARGE, "undercroft" to MapSize.LARGE,
    )

    /** The few arenas that also come at a second size, and that size. */
    val VARIANT_SIZES: List<Pair<String, MapSize>> = listOf("basin" to MapSize.SMALL, "halo" to MapSize.LARGE)

    /**
     * Builds every arena at its compact size. Called again for each variant, so it gets objects of its own.
     *
     * Positions and deck sizes here are compact: the arena's size multiplies them (1.2 small, 1.5
     * medium, 2.3 large). Ramps, kickers and diamonds keep their real size in metres, so they're as
     * steep on every map; a ramp's top edge stays against the deck it climbs to. Three heights
     * recur: about 4.5 m (low decks), 8 m and 12–15 m.
     */
    private fun build(): List<Arena> = listOf(
        // ---- large
        Arena("basin", "Glass Basin", "A huge open disc with four launch pads. Nowhere to hide.", circle(92.0), 92.0, 0x31d8ff,
            pads = listOf(pad(46.0, 0.0, 5.0), pad(-46.0, 0.0, 5.0), pad(0.0, 46.0, 5.0), pad(0.0, -46.0, 5.0))),
        Arena("causeway", "Causeway", "A high road across the middle on a bridge you can ride under, with diamond jumps beneath it and low decks either side.", rect(104.0, 74.0), 124.0, 0xff7a1a,
            decks = listOf(
                bridge(0.0, 0.0, 66.0, 9.0, 15.0, slab = 1.4),
                up(66.0, 0.0, true, -1, 9.0, 15.0), up(-66.0, 0.0, true, 1, 9.0, 15.0),
                // jumps underneath the high road, low enough that nobody hits its underside
                diamond(-34.0, 0.0, 15.4, 15.4, 4.0), diamond(0.0, 0.0, 16.8, 16.8, 4.0), diamond(34.0, 0.0, 15.4, 15.4, 4.0),
                // the low decks either side, ramped at both ends
                deckBox(0.0, 50.0, 30.0, 8.0, 4.5), up(30.0, 50.0, true, -1, 8.0, 4.5), up(-30.0, 50.0, true, 1, 8.0, 4.5),
                deckBox(0.0, -50.0, 30.0, 8.0, 4.5), up(30.0, -50.0, true, -1, 8.0, 4.5), up(-30.0, -50.0, true, 1, 8.0, 4.5),
                diamond(-72.0, 48.0, 15.4, 15.4, 5.0), diamond(72.0, -48.0, 15.4, 15.4, 5.0))),
        Arena("ziggurat", "Ziggurat", "Two stacked tiers with steep ramps all round, and a diamond on the very top. Hold the top until someone comes up after you.", circle(106.0), 106.0, 0xdff1ff,
            decks = listOf(deckCircle(0.0, 0.0, 44.0, 5.0), deckCircle(0.0, 0.0, 18.0, 10.0),
                up(44.0, 0.0, true, -1, 9.0, 5.0), up(-44.0, 0.0, true, 1, 9.0, 5.0), up(0.0, 44.0, false, -1, 9.0, 5.0), up(0.0, -44.0, false, 1, 9.0, 5.0),
                // up from the lower tier onto the top, set between the ramps below
                up(18.0, 0.0, true, -1, 5.0, 10.0, 5.0), up(-18.0, 0.0, true, 1, 5.0, 10.0, 5.0), up(0.0, 18.0, false, -1, 5.0, 10.0, 5.0),
                up(0.0, -18.0, false, 1, 5.0, 10.0, 5.0),
                diamond(0.0, 0.0, 16.8, 16.8, 4.4, base = 10.0),
                diamond(64.0, 64.0, 16.8, 16.8, 5.6), diamond(-64.0, 64.0, 16.8, 16.8, 5.6), diamond(64.0, -64.0, 16.8, 16.8, 5.6), diamond(-64.0, -64.0, 16.8, 16.8, 5.6))),
        Arena("citadel", "Citadel", "A high walkway round a sunken yard full of jumps, and a tall keep in the middle reached by long ramps.", rect(96.0, 96.0), 136.0, 0xdff1ff,
            decks = listOf(
                // the walkway, 8 m up, all the way round
                deckBox(0.0, -54.0, 62.0, 8.0, 8.0), deckBox(0.0, 54.0, 62.0, 8.0, 8.0), deckBox(54.0, 0.0, 8.0, 46.0, 8.0), deckBox(-54.0, 0.0, 8.0, 46.0, 8.0),
                // ramps up onto it from outside, and from the yard
                up(0.0, -62.0, false, 1, 8.0, 8.0), up(0.0, 62.0, false, -1, 8.0, 8.0), up(62.0, 0.0, true, -1, 8.0, 8.0), up(-62.0, 0.0, true, 1, 8.0, 8.0),
                up(30.0, -46.0, false, -1, 7.0, 8.0), up(-30.0, 46.0, false, 1, 7.0, 8.0),
                // the keep, 13 m up, with a long ramp from the yard on two sides
                deckBox(0.0, 0.0, 12.0, 12.0, 13.0), up(0.0, 12.0, false, -1, 7.0, 13.0), up(0.0, -12.0, false, 1, 7.0, 13.0),
                // jumps in the yard
                diamond(28.0, 28.0, 15.4, 15.4, 5.0), diamond(-28.0, 28.0, 15.4, 15.4, 5.0), diamond(28.0, -28.0, 15.4, 15.4, 5.0), diamond(-28.0, -28.0, 15.4, 15.4, 5.0)),
            // pads in the yard throw you up onto the walkway
            pads = listOf(pad(32.0, 0.0, 4.5), pad(-32.0, 0.0, 4.5))),
        Arena("spire", "Spire", "A wide mid tier with a tall spire top you can only reach from the launch pads, and diamonds out on the floor.", circle(104.0), 104.0, 0xff5a1f,
            decks = listOf(deckCircle(0.0, 0.0, 46.0, 6.0), deckCircle(0.0, 0.0, 15.0, 15.0),
                up(46.0, 0.0, true, -1, 9.0, 6.0), up(-46.0, 0.0, true, 1, 9.0, 6.0), up(0.0, 46.0, false, -1, 9.0, 6.0), up(0.0, -46.0, false, 1, 9.0, 6.0),
                diamond(-56.0, 56.0, 16.8, 16.8, 5.6), diamond(56.0, -56.0, 16.8, 16.8, 5.6)),
            // pads on the mid tier launch you high enough to land on the spire top; two more on the floor throw you onto the mid tier
            pads = listOf(pad(17.0, 17.0, 4.5, 6.0), pad(-17.0, 17.0, 4.5, 6.0), pad(17.0, -17.0, 4.5, 6.0), pad(-17.0, -17.0, 4.5, 6.0),
                pad(64.0, 50.0, 4.5), pad(-64.0, -50.0, 4.5))),
        Arena("undercroft", "Undercroft", "A high square rim round a sunken bowl, crossed by a great bridge. Diamonds and ramps down in the bowl and under the bridge, long drops from above.", rect(112.0, 112.0), 158.0, 0xff7a1a,
            decks = listOf(
                // the rim, 15 m up: four wide sides round the bowl
                deckBox(0.0, 92.0, 112.0, 20.0, 15.0), deckBox(0.0, -92.0, 112.0, 20.0, 15.0), deckBox(92.0, 0.0, 20.0, 72.0, 15.0), deckBox(-92.0, 0.0, 20.0, 72.0, 15.0),
                // the bridge across the bowl, level with the rim
                bridge(0.0, 0.0, 72.0, 11.0, 15.0, slab = 1.4),
                // ramps up out of the bowl: two on each side, clear of the bridge
                up(-38.0, 72.0, false, 1, 9.0, 15.0), up(38.0, 72.0, false, 1, 9.0, 15.0), up(-38.0, -72.0, false, -1, 9.0, 15.0), up(38.0, -72.0, false, -1, 9.0, 15.0),
                up(72.0, 44.0, true, 1, 8.0, 15.0), up(72.0, -44.0, true, 1, 8.0, 15.0), up(-72.0, 44.0, true, -1, 8.0, 15.0), up(-72.0, -44.0, true, -1, 8.0, 15.0),
                // kickers on the rim's edge throw you out over the bowl
                kicker(0.0, 72.0, false, -1, 6.0, 3.0, base = 15.0, len = 7.0), kicker(0.0, -72.0, false, 1, 6.0, 3.0, base = 15.0, len = 7.0),
                // jumps under the bridge, low enough that nobody hits its underside
                diamond(0.0, 0.0, 18.2, 18.2, 4.0), diamond(-40.0, 0.0, 15.4, 15.4, 4.0), diamond(40.0, 0.0, 15.4, 15.4, 4.0),
                // and out in the open bowl
                diamond(0.0, 44.0, 18.2, 18.2, 5.6), diamond(0.0, -44.0, 18.2, 18.2, 5.6),
                diamond(-42.0, 40.0, 15.4, 15.4, 4.4), diamond(42.0, 40.0, 15.4, 15.4, 4.4), diamond(-42.0, -40.0, 15.4, 15.4, 4.4), diamond(42.0, -40.0, 15.4, 15.4, 4.4)),
            // pads on the rim's corners: big air
            pads = listOf(pad(92.0, 92.0, 5.0, 15.0), pad(-92.0, 92.0, 5.0, 15.0), pad(92.0, -92.0, 5.0, 15.0), pad(-92.0, -92.0, 5.0, 15.0))).also { it.spawnR = 52.0 },

        // ---- medium
        Arena("halo", "Halo", "A ring round a high plateau with a diamond on top. Launch pads and two steep ramps take you up; four diamonds round the outside.", circle(102.0), 102.0, 0xdff1ff,
            decks = listOf(deckCircle(0.0, 0.0, 26.0, 8.0), up(26.0, 0.0, true, -1, 7.0, 8.0), up(-26.0, 0.0, true, 1, 7.0, 8.0),
                diamond(0.0, 0.0, 13.2, 13.2, 3.9, base = 8.0),
                diamond(50.0, 50.0, 12.0, 12.0, 3.9), diamond(-50.0, 50.0, 12.0, 12.0, 3.9), diamond(50.0, -50.0, 12.0, 12.0, 3.9), diamond(-50.0, -50.0, 12.0, 12.0, 3.9)),
            pads = listOf(pad(0.0, 36.0, 4.5), pad(0.0, -36.0, 4.5))),
        Arena("hive", "Hive", "A hexagonal deck covered in diamond jumps. Bank off them, fly over them, never ride straight.", hex(104.0), 104.0, 0xffb347,
            decks = listOf(diamond(0.0, 0.0, 15.6, 15.6, 5.0)) + List(6) { k -> val a = k * PI / 3; diamond(cos(a) * 44, sin(a) * 44, 12.0, 12.0, 3.9) } +
                List(6) { k -> val a = k * PI / 3 + PI / 6; diamond(cos(a) * 74, sin(a) * 74, 9.6, 9.6, 3.1) }),
        Arena("starfall", "Starfall", "Star-shaped deck. A big diamond in the middle, and five more that throw you out into the points, which are traps.", star(112.0, 70.0, 5), 112.0, 0xff5a1f,
            decks = listOf(diamond(0.0, 0.0, 18.0, 18.0, 5.5)) + List(5) { k -> val a = k * 2 * PI / 5; diamond(cos(a) * 46, sin(a) * 46, 10.8, 10.8, 3.9) }),
        Arena("terrace", "Terraces", "A high centre deck with a steep ramp on every side and a diamond on top. Drop off the edge onto someone.", rect(92.0, 92.0), 128.0, 0x31d8ff,
            decks = listOf(deckBox(0.0, 0.0, 26.0, 26.0, 8.0),
                up(26.0, 0.0, true, -1, 8.0, 8.0), up(-26.0, 0.0, true, 1, 8.0, 8.0), up(0.0, 26.0, false, -1, 8.0, 8.0), up(0.0, -26.0, false, 1, 8.0, 8.0),
                diamond(0.0, 0.0, 14.4, 14.4, 3.9, base = 8.0),
                diamond(60.0, 60.0, 12.0, 12.0, 3.9), diamond(-60.0, 60.0, 12.0, 12.0, 3.9), diamond(60.0, -60.0, 12.0, 12.0, 3.9), diamond(-60.0, -60.0, 12.0, 12.0, 3.9))),
        Arena("oval", "The Oval", "A flat oval with three diamonds down the middle to jump and bank off.", ellipse(110.0, 68.0), 110.0, 0x31d8ff,
            decks = listOf(diamond(0.0, 0.0, 18.0, 14.4, 5.0), diamond(-56.0, 0.0, 13.2, 13.2, 3.9), diamond(56.0, 0.0, 13.2, 13.2, 3.9))),
        Arena("overpass", "Overpass", "Two bridges you can ride over or under, joined by a higher crossing. Ramps up, pads up, drops everywhere.", rect(100.0, 80.0), 128.0, 0xff7a1a,
            decks = listOf(
                // the bridges, 8 m up, with a ramp at each end
                bridge(0.0, -30.0, 56.0, 8.0, 8.0), bridge(0.0, 30.0, 56.0, 8.0, 8.0),
                up(56.0, -30.0, true, -1, 8.0, 8.0), up(-56.0, -30.0, true, 1, 8.0, 8.0), up(56.0, 30.0, true, -1, 8.0, 8.0), up(-56.0, 30.0, true, 1, 8.0, 8.0),
                // the crossing between them, 12 m up, ramped up from both bridges
                bridge(0.0, 0.0, 9.0, 15.0, 12.0), up(0.0, -15.0, false, 1, 9.0, 12.0, 8.0, lift = 8.0), up(0.0, 15.0, false, -1, 9.0, 12.0, 8.0, lift = 8.0),
                diamond(-42.0, 0.0, 12.0, 12.0, 3.9), diamond(42.0, 0.0, 12.0, 12.0, 3.9)),
            // pads outside the bridges throw you up onto them
            pads = listOf(pad(-30.0, -62.0, 5.0), pad(30.0, 62.0, 5.0))),

        // ---- small
        Arena("fourfold", "Fourfold", "Square deck with four high blocks, each with a steep ramp from the middle, and a diamond between them.", rect(84.0, 84.0), 118.0, 0xff7a1a,
            decks = listOf(deckBox(-36.0, -36.0, 11.0, 11.0, 8.0), deckBox(36.0, -36.0, 11.0, 11.0, 8.0),
                deckBox(-36.0, 36.0, 11.0, 11.0, 8.0), deckBox(36.0, 36.0, 11.0, 11.0, 8.0),
                // one ramp up onto each block, from the side facing the middle
                up(-36.0, -25.0, false, -1, 7.0, 8.0), up(36.0, 25.0, false, 1, 7.0, 8.0), up(-25.0, 36.0, true, -1, 7.0, 8.0), up(25.0, -36.0, true, 1, 7.0, 8.0),
                diamond(0.0, 0.0, 12.0, 12.0, 4.0))),
        Arena("lens", "Twin Lens", "Long capsule for duels, with three diamond jumps down the middle.", capsule(58.0, 50.0), 108.0, 0x3d8bff,
            decks = listOf(diamond(0.0, 0.0, 13.0, 13.0, 4.5), diamond(-56.0, 0.0, 10.0, 10.0, 3.5), diamond(56.0, 0.0, 10.0, 10.0, 3.5))),
        Arena("narrows", "The Narrows", "Three lanes split by low rails. Jump the rails to switch lanes; diamonds in every lane.", rect(96.0, 70.0), 120.0, 0x7fd4ff,
            decks = listOf(deckBox(0.0, -24.0, 44.0, 2.0, 1.3), deckBox(0.0, 24.0, 44.0, 2.0, 1.3),
                diamond(-34.0, 0.0, 10.0, 9.0, 3.5), diamond(34.0, 0.0, 10.0, 9.0, 3.5), diamond(0.0, 48.0, 10.0, 9.0, 3.5), diamond(0.0, -48.0, 10.0, 9.0, 3.5)),
            pads = listOf(pad(72.0, 0.0, 5.0), pad(-72.0, 0.0, 5.0))),
        Arena("steps", "Steps", "A ridge of terraces up the middle: climb the steep ramps, drop off the edges, ride round the ends.", rect(90.0, 70.0), 114.0, 0x3d8bff,
            decks = listOf(
                deckBox(-22.0, 0.0, 12.0, 40.0, 4.5), deckBox(0.0, 0.0, 10.0, 40.0, 9.0), deckBox(22.0, 0.0, 12.0, 40.0, 4.5),
                // up from the floor onto the low terraces
                up(-34.0, -20.0, true, 1, 7.0, 4.5), up(-34.0, 20.0, true, 1, 7.0, 4.5), up(34.0, -20.0, true, -1, 7.0, 4.5), up(34.0, 20.0, true, -1, 7.0, 4.5),
                // and up from them onto the top
                up(-10.0, 0.0, true, 1, 7.0, 9.0, 4.5), up(10.0, 0.0, true, -1, 7.0, 9.0, 4.5))),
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
     * Grows an arena's floor plan by [k]. Positions, deck sizes and the spawn circle grow; pads
     * grow a little; thin walls (under 4 m) keep their thickness. Ramps, kickers and diamonds keep
     * their length and height so they're as steep on every map: each ramp's top edge stays against
     * the deck it climbs to, and its width grows with the plan.
     */
    private fun openOut(a: Arena, k: Double) {
        a.boundary = a.boundary.map { P2(it.x * k, it.z * k) }
        a.radius *= k; a.spawnR *= k
        for (o in a.obstacles) {
            o.x *= k; o.z *= k; o.r *= k
            if (!o.circle) { if (o.hx >= 4) o.hx *= k; if (o.hz >= 4) o.hz *= k }
        }
        for (p in a.pads) { p.x *= k; p.z *= k; p.r *= 1.25 }
        for (d in a.decks) when (d.kind) {
            DeckKind.DIAMOND -> { d.x *= k; d.z *= k }
            DeckKind.RAMP -> {
                val len = if (d.alongX) d.hx else d.hz
                val top = ((if (d.alongX) d.x else d.z) + d.dir * len) * k
                if (d.alongX) { d.x = top - d.dir * len; d.z *= k; d.hz *= k }
                else { d.z = top - d.dir * len; d.x *= k; d.hx *= k }
            }
            else -> { d.x *= k; d.z *= k; d.r *= k; d.rIn *= k; if (d.hx >= 4) d.hx *= k; if (d.hz >= 4) d.hz *= k }
        }
    }

    /** The arena or variant with [id]; an unknown variant falls back to its arena, anything else to Glass Basin. */
    fun byId(id: String?): Arena =
        ALL.firstOrNull { it.id == id } ?: VARIANTS.firstOrNull { it.id == id } ?: ALL.firstOrNull { it.id == baseId(id) } ?: ALL[0]
}
