/*
 * The map vote before a match, when the room leader picked a map pool instead of one map.
 *
 * The host (or the phone, offline) draws a few maps from the pool and everyone in the room who is
 * a person gets a vote; bots don't vote. The vote ends when everyone has voted or the time runs
 * out. The map with the most votes wins. A tie (including nobody voting, which ties every map) is
 * settled by a spinner that bounces between the tied maps, slowing down until it lands. The host
 * picks where it lands and every phone plays the same spin, using [TieSpin].
 */
package io.github.lionblaze55.holotrace.core.match

import io.github.lionblaze55.holotrace.core.net.J.i
import io.github.lionblaze55.holotrace.core.net.J.s
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlin.random.Random

/**
 * A map vote.
 * @property cands the maps on offer, in card order.
 * @property voters the ids of the people who may vote.
 * @property votes each voter's pick so far.
 * @property seconds how long the vote runs.
 * @property winner set once the vote is over.
 * @property tied the maps that tied for the most votes (empty if one map won outright).
 */
data class MapVote(
    val race: Boolean,
    val cands: List<String>,
    val voters: List<String>,
    val votes: Map<String, String> = emptyMap(),
    val seconds: Int = SECONDS,
    val winner: String? = null,
    val tied: List<String> = emptyList(),
) {
    /** How many votes each map has, for every map on offer (zero included). */
    fun counts(): Map<String, Int> = cands.associateWith { c -> votes.values.count { it == c } }

    /** True when every voter has picked. */
    val allIn: Boolean get() = voters.isNotEmpty() && voters.all { it in votes }

    /** True once the result is in. */
    val over: Boolean get() = winner != null

    /** [voter] picks [map]. Ignored for someone who can't vote, a map not on offer, or after the vote. */
    fun cast(voter: String, map: String): MapVote =
        if (over || voter !in voters || map !in cands) this else copy(votes = votes + (voter to map))

    /** [voter] left the room: their vote goes with them. */
    fun without(voter: String): MapVote = copy(voters = voters - voter, votes = votes - voter)

    /**
     * Ends the vote: the map with the most votes wins. On a tie, one of the tied maps is picked at
     * random and [tied] lists them all, so the screen can spin between them.
     */
    fun resolve(rnd: Random = Random.Default): MapVote {
        if (over) return this
        val c = counts()
        val best = c.values.maxOrNull() ?: 0
        val top = cands.filter { c[it] == best }
        val w = top.random(rnd)
        return copy(winner = w, tied = if (top.size > 1) top else emptyList())
    }

    /** As JSON for the "vote" message. [leftMs] is how long is left, as the host's clock sees it. */
    fun toJson(leftMs: Long): JsonObject = buildJsonObject {
        put("race", race)
        put("c", buildJsonArray { cands.forEach { add(JsonPrimitive(it)) } })
        put("p", buildJsonArray { voters.forEach { add(JsonPrimitive(it)) } })
        put("v", buildJsonObject { votes.forEach { (k, v) -> put(k, v) } })
        put("sec", seconds)
        put("left", leftMs)
        winner?.let { put("w", it) }
        if (tied.isNotEmpty()) put("tie", buildJsonArray { tied.forEach { add(JsonPrimitive(it)) } })
    }

    companion object {
        /** How long a vote runs, in seconds (longer with lots of maps to look through, see [secondsFor]). */
        const val SECONDS = 15

        /** How long a vote with [maps] maps runs: 15 s, plus a second for every map past four, up to 30 s. */
        fun secondsFor(maps: Int): Int = (SECONDS + (maps - 4).coerceAtLeast(0)).coerceAtMost(30)

        /** Reads a "vote" message. */
        fun fromJson(o: JsonObject): MapVote {
            fun list(k: String) = (o[k] as? JsonArray)?.mapNotNull { (it as? JsonPrimitive)?.content } ?: emptyList()
            val v = (o["v"] as? JsonObject)?.mapNotNull { (k, e) -> (e as? JsonPrimitive)?.content?.let { k to it } }?.toMap() ?: emptyMap()
            return MapVote(o["race"]?.let { (it as? JsonPrimitive)?.content == "true" } ?: false, list("c"), list("p"), v, o.i("sec", SECONDS), o.s("w"), list("tie"))
        }

        /** How long is left in a "vote" message, in milliseconds. */
        fun leftMs(o: JsonObject): Long = ((o["left"] as? JsonPrimitive)?.content?.toLongOrNull() ?: (SECONDS * 1000L))
    }
}

/**
 * The tie-break spinner: the highlight hops between the tied cards, each hop a little slower,
 * and stops on the winner. Every phone works out the same hops from the same tie, so they all
 * show the same spin.
 */
object TieSpin {
    /** The first hop's length and how much longer each next hop is. */
    private const val FIRST_MS = 70.0
    private const val GROWTH = 1.13
    /** About how many hops a spin takes; more when more maps are tied. */
    private const val BASE_HOPS = 16

    /**
     * The spin for [count] tied maps landing on index [winner]: a list of (index lit, how long it
     * stays lit in ms). The last entry is the winner.
     */
    fun hops(count: Int, winner: Int): List<Pair<Int, Long>> {
        if (count <= 1) return listOf(winner to 0L)
        // a few more hops for a few more maps, but never so many it drags on
        val n = BASE_HOPS + minOf(count, 4)
        // start where walking n-1 hops round the cards ends exactly on the winner
        val start = ((winner - (n - 1)) % count + count) % count
        var d = FIRST_MS
        return List(n) { i ->
            val lit = (start + i) % count
            val ms = d.toLong()
            d *= GROWTH
            lit to ms
        }
    }

    /** How long the whole spin takes, in milliseconds. */
    fun totalMs(count: Int, winner: Int): Long = hops(count, winner).dropLast(1).sumOf { it.second }
}
