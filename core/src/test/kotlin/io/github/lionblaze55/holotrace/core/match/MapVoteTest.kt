/*
 * Map sizes, pools and the map vote: every size has maps, variants resolve, the vote offers the
 * whole pool, votes count and tie, and the tie spin lands on the winner.
 */
package io.github.lionblaze55.holotrace.core.match

import io.github.lionblaze55.holotrace.core.data.Arenas
import io.github.lionblaze55.holotrace.core.data.MapSize
import io.github.lionblaze55.holotrace.core.data.Maps
import io.github.lionblaze55.holotrace.core.data.Tracks
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.random.Random

class MapVoteTest {
    @Test
    fun everySizeHasMapsForEveryMode() {
        for (race in listOf(false, true)) for (size in MapSize.entries) {
            val pool = Maps.pool(race, size.name.lowercase())
            assertTrue("${if (race) "race" else "arena"} $size has ${pool.size} maps", pool.size >= 3)
            assertTrue(pool.all { it.size == size })
        }
        // most arenas are built at one size; variants are the exception
        assertTrue(Arenas.VARIANTS.size < Arenas.ALL.size / 3)
        assertEquals(Arenas.ALL.size + Arenas.VARIANTS.size, Maps.all(false).size)
        assertEquals(Tracks.ALL.size, Maps.all(true).size)
    }

    @Test
    fun variantsResolveAndDiffer() {
        for (v in Arenas.VARIANTS) {
            assertEquals(v, Arenas.byId(v.id))
            val base = Arenas.byId(Arenas.baseId(v.id))
            assertTrue(base !== v && base.size != v.size)
            assertTrue(Math.abs(base.radius - v.radius) > 1)
        }
    }

    @Test
    fun theVoteOffersTheWholePool() {
        for (race in listOf(false, true)) for (p in Maps.POOLS) assertEquals(Maps.pool(race, p).size, Maps.candidates(race, p).size)
        for (race in listOf(false, true)) for (m in Maps.all(race)) assertNotNull(Maps.preview(m.id, race))
    }

    @Test
    fun voteCountsAndTies() {
        val v0 = MapVote(false, listOf("a", "b", "c"), listOf("me", "p1", "p2"))
        val v1 = v0.cast("me", "a").cast("p1", "b").cast("bot", "c").cast("p2", "zzz")
        assertEquals(mapOf("a" to 1, "b" to 1, "c" to 0), v1.counts())
        val r = v1.resolve(Random(3))
        assertTrue(r.winner in listOf("a", "b")); assertEquals(listOf("a", "b"), r.tied)
        val clear = v1.cast("p2", "b").resolve()
        assertEquals("b", clear.winner); assertTrue(clear.tied.isEmpty())
        assertTrue(v1.cast("p2", "a").allIn)
        assertTrue(v1.without("p2").allIn)
        // nobody voted: every map ties
        assertEquals(3, v0.resolve().tied.size)
        // the message round-trips
        assertEquals(r, MapVote.fromJson(r.toJson(1000)))
    }

    @Test
    fun spinLandsOnTheWinnerAndSlowsDown() {
        for (n in 2..17) for (w in 0 until n) {
            val hops = TieSpin.hops(n, w)
            assertEquals(w, hops.last().first)
            assertTrue(hops.zipWithNext().all { (a, b) -> b.second >= a.second && a.first != b.first })
            assertTrue(TieSpin.totalMs(n, w) in 2500..6000)
        }
    }
}
