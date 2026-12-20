/*
 * Every map in one place, with its size, for the lobby's map pools and the map vote.
 *
 * Each arena is built at one size (see Arenas.SIZES), and a couple also come as a variant at
 * another size. Skyways are sorted into sizes by the length of their lap: the shortest third are
 * small, the longest third large.
 *
 * Map pools are what the room leader picks in the lobby: one map, or a pool to vote from.
 * Pool names are the strings in [Maps.POOLS]; an empty pool means "just the one map".
 */
package io.github.lionblaze55.holotrace.core.data

import io.github.lionblaze55.holotrace.core.sim.Track
import kotlin.math.max
import kotlin.math.min
import kotlin.random.Random

/**
 * How big a map is.
 * @property label what the lobby and the vote cards call it.
 * @property suffix added to the id of an arena variant built at this size ("basin@s").
 * @property scale how far an arena's compact floor plan is opened out at this size (see Arenas.openOut).
 */
enum class MapSize(val label: String, val suffix: String, val scale: Double) {
    SMALL("Small", "@s", 1.2),
    MEDIUM("Medium", "@m", 1.5),
    LARGE("Large", "@l", 1.8);

    companion object {
        /** The size named [s] ("small", "medium", "large"), or null. */
        fun parse(s: String?): MapSize? = entries.firstOrNull { it.name.equals(s, ignoreCase = true) }
    }
}

/**
 * One map as the lobby and vote screen see it.
 * @property id what goes in the match setup ("halo", "basin@s", "sunfall").
 * @property tint the map's light colour as 0xRRGGBB, for its card.
 */
data class MapInfo(val id: String, val name: String, val desc: String, val size: MapSize, val race: Boolean, val tint: Int)

/**
 * A map drawn from above for its vote card, fitted into a 0..1 square (x right, y down).
 * @property outline the deck edge (arenas) or the road's centre line (skyways), as x,y pairs.
 * @property road the road width in the same units (0 for arenas).
 * @property shapes raised decks, ramps and obstacles: kind, centre x, centre y, width, height
 *   (5 floats each). Kinds: 1 round deck, 2 ramp, 3 box deck, 4 box wall, 5 round pillar,
 *   6 diamond mound (width and height are between its points).
 * @property pads launch pads (arenas) or boost and jump strips (skyways): x, y, radius, kind
 *   (0 launch or jump, 1 boost).
 * @property grid the spacing of a 24 m floor grid in these units. Every map fills its card, so
 *   the grid is what shows its size: a small deck has fewer, bigger squares.
 */
class MapPreview(val outline: FloatArray, val road: Float, val shapes: FloatArray, val pads: FloatArray, val grid: Float)

object Maps {
    /** The pool names the lobby offers, in order. "all" is every map for the mode. */
    val POOLS = listOf("all", "small", "medium", "large")

    /** What the lobby calls pool [p]. */
    fun poolLabel(p: String): String = if (p == "all") "All maps" else (MapSize.parse(p)?.label ?: p) + " maps"

    /** Track tints: the skyways alternate through the game's light colours. */
    private val TRACK_TINTS = intArrayOf(0x31d8ff, 0xff7a1a, 0x5effc1, 0xffb347, 0x3d8bff)

    /** Lap lengths, worked out once (building a [Track] samples the whole road). */
    private val lapLength: Map<String, Double> by lazy { Tracks.ALL.associate { it.id to Track(it).len } }

    /** Each skyway's size: thirds by lap length. */
    private val trackSize: Map<String, MapSize> by lazy {
        val sorted = Tracks.ALL.sortedBy { lapLength.getValue(it.id) }
        val n = sorted.size
        sorted.mapIndexed { i, t -> t.id to when { i < n / 3 -> MapSize.SMALL; i < n - n / 3 -> MapSize.MEDIUM; else -> MapSize.LARGE } }.toMap()
    }

    /** Every map for a mode: the arenas and their variants, or every skyway. Small first. */
    fun all(race: Boolean): List<MapInfo> =
        if (race) Tracks.ALL.mapIndexed { i, t -> MapInfo(t.id, t.name, t.desc, trackSize.getValue(t.id), true, TRACK_TINTS[i % TRACK_TINTS.size]) }.sortedBy { it.size.ordinal }
        else (Arenas.ALL + Arenas.VARIANTS).map { MapInfo(it.id, it.name, it.desc, it.size, false, it.tint) }.sortedBy { it.size.ordinal }

    /** The map with [id], or null if there isn't one for this mode. */
    fun info(id: String?, race: Boolean): MapInfo? = all(race).firstOrNull { it.id == id }

    /** The maps in pool [pool] for a mode. An unknown pool is "all". */
    fun pool(race: Boolean, pool: String): List<MapInfo> {
        val size = MapSize.parse(pool) ?: return all(race)
        return all(race).filter { it.size == size }
    }

    /**
     * Up to [n] maps from [pool] to put to the vote. An arena and its variant are never both on
     * offer, so every card is a different place.
     */
    fun candidates(race: Boolean, pool: String, n: Int = 4, rnd: Random = Random.Default): List<String> {
        val out = ArrayList<MapInfo>()
        for (m in pool(race, pool).shuffled(rnd)) {
            if (out.size >= n) break
            if (!race && out.any { Arenas.baseId(it.id) == Arenas.baseId(m.id) }) continue
            out += m
        }
        return out.map { it.id }
    }

    /** The map drawn from above for its card. */
    fun preview(id: String, race: Boolean): MapPreview = if (race) trackPreview(Tracks.byId(id)) else arenaPreview(Arenas.byId(id))

    private fun arenaPreview(a: Arena): MapPreview {
        // each deck fills its card; the grid squares (24 m whatever the size) show how big it is
        val k = 0.5 / (a.radius * 1.02)
        fun x(v: Double) = (v * k + 0.5).toFloat()
        val outline = FloatArray(a.boundary.size * 2) { i -> val p = a.boundary[i / 2]; x(if (i % 2 == 0) p.x else p.z) }
        val shapes = ArrayList<Float>()
        fun put(kind: Int, cx: Double, cz: Double, w: Double, h: Double) { shapes += kind.toFloat(); shapes += x(cx); shapes += x(cz); shapes += (w * k).toFloat(); shapes += (h * k).toFloat() }
        for (d in a.decks) when (d.kind) {
            DeckKind.CIRCLE -> put(1, d.x, d.z, d.r * 2, d.r * 2)
            DeckKind.RAMP -> put(2, d.x, d.z, d.hx * 2, d.hz * 2)
            DeckKind.BOX -> put(3, d.x, d.z, d.hx * 2, d.hz * 2)
            DeckKind.DIAMOND -> put(6, d.x, d.z, d.hx * 2, d.hz * 2)
        }
        for (o in a.obstacles) if (o.circle) put(5, o.x, o.z, o.r * 2, o.r * 2) else put(4, o.x, o.z, o.hx * 2, o.hz * 2)
        val pads = ArrayList<Float>()
        for (p in a.pads) { pads += x(p.x); pads += x(p.z); pads += (p.r * k).toFloat(); pads += 0f }
        return MapPreview(outline, 0f, shapes.toFloatArray(), pads.toFloatArray(), (24 * k).toFloat())
    }

    private fun trackPreview(def: TrackDef): MapPreview {
        val t = Track(def)
        var minx = 1e9; var maxx = -1e9; var minz = 1e9; var maxz = -1e9
        for (q in t.s) { minx = min(minx, q.x); maxx = max(maxx, q.x); minz = min(minz, q.z); maxz = max(maxz, q.z) }
        val ox = (minx + maxx) / 2; val oz = (minz + maxz) / 2
        val k = 0.82 / max(maxx - minx, maxz - minz)
        // every 4th station is plenty for a card
        val step = 4
        val m = t.n / step
        val outline = FloatArray(m * 2) { i -> val q = t.s[(i / 2) * step]; ((if (i % 2 == 0) q.x - ox else q.z - oz) * k + 0.5).toFloat() }
        val pads = ArrayList<Float>()
        for (p in def.pads) {
            val q = t.s[((p.at * t.n).toInt()).coerceIn(0, t.n - 1)]
            pads += ((q.x - ox) * k + 0.5).toFloat(); pads += ((q.z - oz) * k + 0.5).toFloat(); pads += (t.hw * k * 0.8).toFloat(); pads += if (p.kind == "boost") 1f else 0f
        }
        return MapPreview(outline, (t.hw * 2 * k).toFloat(), FloatArray(0), pads.toFloatArray(), (24 * k).toFloat())
    }
}
