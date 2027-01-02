/*
 * Shows that tidying the code changed nothing about the game. It takes a fingerprint (a short number
 * that comes out different if anything at all does) of every match, map and cycle, and compares them
 * with ones recorded earlier. It only runs when asked:
 *
 *     ./gradlew :core:test --tests '*SameGame*' -Pholotrace.same=record     before you start
 *     ./gradlew :core:test --tests '*SameGame*' -Pholotrace.same=check      after each step
 *
 * If you meant to change something (a stat, a map), some of it should differ: check it's only what you
 * expected, then record again. Record and check on the same computer, since another one can round
 * numbers differently.
 */
package io.github.lionblaze55.holotrace.core

import io.github.lionblaze55.holotrace.core.data.Arenas
import io.github.lionblaze55.holotrace.core.data.Cycles
import io.github.lionblaze55.holotrace.core.data.Design
import io.github.lionblaze55.holotrace.core.data.DesignSchema
import io.github.lionblaze55.holotrace.core.data.Tracks
import io.github.lionblaze55.holotrace.core.gfx.Quality
import io.github.lionblaze55.holotrace.core.gfx.model.ModelMesh
import io.github.lionblaze55.holotrace.core.gfx.model.chassisModel
import io.github.lionblaze55.holotrace.core.gfx.model.riderModel
import io.github.lionblaze55.holotrace.core.gfx.world.Part
import io.github.lionblaze55.holotrace.core.gfx.world.VenueBuilder
import io.github.lionblaze55.holotrace.core.net.ClientWorld
import io.github.lionblaze55.holotrace.core.net.SnapshotFeed
import io.github.lionblaze55.holotrace.core.sim.Cycle
import io.github.lionblaze55.holotrace.core.sim.Game
import io.github.lionblaze55.holotrace.core.sim.GameEvent
import io.github.lionblaze55.holotrace.core.sim.Input
import io.github.lionblaze55.holotrace.core.sim.MatchConfig
import io.github.lionblaze55.holotrace.core.sim.Mode
import io.github.lionblaze55.holotrace.core.sim.Physics
import io.github.lionblaze55.holotrace.core.sim.PlayerSlot
import io.github.lionblaze55.holotrace.core.sim.Track
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File
import java.util.zip.CRC32

class SameGameTest {
    private val what = System.getProperty("holotrace.same")
    private val recording = File("build/same-game.txt")

    @Test fun nothingChanged() {
        assumeTrue("only runs with -Pholotrace.same=record or =check", what != null)
        val now = mapLooks() + cycleLooks() + matches()
        if (what == "record") {
            recording.writeText(now.entries.joinToString("\n") { "${it.key}: ${it.value}" })
            println("Recorded ${now.size} fingerprints")
            return
        }
        assertTrue("Nothing to compare with. Run with -Pholotrace.same=record before changing anything.", recording.exists())
        val before = recording.readLines().associate { it.substringBeforeLast(": ") to it.substringAfterLast(": ") }
        val changed = (before.keys + now.keys).filter { before[it] != now[it] }
        assertTrue(
            "${changed.size} of ${now.size} changed:\n" + changed.take(20).joinToString("\n") + (if (changed.size > 20) "\n..." else ""),
            changed.isEmpty(),
        )
    }

    // ------------------------------------------------------------------ what's compared

    /** Everything drawn for each arena, at each graphics setting, and each skyway. */
    private fun mapLooks(): Map<String, String> {
        val prints = LinkedHashMap<String, String>()
        for (arena in Arenas.ALL) for (quality in Quality.entries) {
            val venue = VenueBuilder.arena(arena, quality)
            prints["look of ${arena.id}, $quality"] = fingerprint { parts(venue.parts); add(venue.glows) }
        }
        for (def in Tracks.ALL) {
            val venue = VenueBuilder.track(Track(def))
            prints["look of ${def.id}"] = fingerprint { parts(venue.parts); add(venue.glows) }
        }
        return prints
    }

    /** Each cycle and its rider, plain and with every garage option on its own. */
    private fun cycleLooks(): Map<String, String> {
        val prints = LinkedHashMap<String, String>()
        for (cycle in Cycles.ALL) {
            val plain = Design.DEFAULT.with("chassis", cycle.id)
            val designs = linkedMapOf("plain" to plain)
            for (part in DesignSchema.BODY_PARTS + DesignSchema.RIDER_PARTS) {
                for (option in part.options) designs["${part.key} ${option.id}"] = plain.with(part.key, option.id)
            }
            for (slider in DesignSchema.BODY_SLIDERS + DesignSchema.RIDER_SLIDERS) {
                designs["${slider.key} lowest"] = plain.with(slider.key, slider.min)
                designs["${slider.key} highest"] = plain.with(slider.key, slider.max)
            }
            for (helmet in DesignSchema.HELMETS) designs["helmet ${helmet.id}"] = plain.with("helmet", helmet.id)
            for ((name, design) in designs) prints["look of ${cycle.id}, $name"] = fingerprint {
                val chassis = chassisModel(design)
                val rider = riderModel(chassis, design)
                for (mesh in listOf(chassis.mesh, rider.lower, rider.upper, rider.head)) add(mesh)
                for (point in listOf(chassis.seat, chassis.hands, chassis.feet, chassis.tail, chassis.rear, rider.headPos)) add(point)
            }
        }
        return prints
    }

    /** A bot match on every map: how it plays out, what the host sends, and what a rider who joined makes of that. */
    private fun matches(): Map<String, String> {
        val prints = LinkedHashMap<String, String>()
        fun play(name: String, mode: Mode, map: String, deathmatch: Boolean, seconds: Int) {
            val riders = List(6) {
                PlayerSlot("b$it", "Bot$it", Design.DEFAULT.with("chassis", Cycles.ALL[it % Cycles.ALL.size].id), isBot = true, skill = 0.4 + it * 0.1)
            }
            val game = Game(MatchConfig(mode, map, riders, seed = 11, laps = 2, target = 3, introSeconds = 0.0, dm = deathmatch))
            val joined = ClientWorld(game.cfg, "nobody")
            val host = Fingerprint(); val sent = Fingerprint(); val seen = Fingerprint()
            val feed = SnapshotFeed(game)
            val events = ArrayList<GameEvent>()
            for (tick in 1..seconds * 60) {
                game.step(Physics.TICK)
                events += game.drainEvents()
                for (c in game.cycles) host.add(c)
                val time = tick * Physics.TICK
                if (tick % 3 == 0) {
                    feed.add(events); val snapshot = feed.next("p").toString(); feed.got("p", game.tick)
                    events.clear()
                    sent.add(snapshot)
                    seen.add(joined.applySnapshot(Json.parseToJsonElement(snapshot).jsonObject, time).size)
                }
                joined.predict(Physics.TICK, Input())
                joined.prepareRender(time)
                for (c in joined.cycles) seen.add(c)
            }
            prints["$name on $map"] = host.toString()
            prints["$name on $map, as sent"] = sent.toString()
            prints["$name on $map, for a rider who joined"] = seen.toString()
        }
        for (arena in Arenas.ALL) {
            play("deathmatch", Mode.ARENA, arena.id, deathmatch = true, seconds = 40)
            play("rounds", Mode.ARENA, arena.id, deathmatch = false, seconds = 40)
        }
        for (track in Tracks.ALL) play("race", Mode.RACE, track.id, deathmatch = false, seconds = 60)
        return prints
    }

    // ------------------------------------------------------------------ fingerprints

    private fun fingerprint(of: Fingerprint.() -> Unit) = Fingerprint().apply(of).toString()

    private class Fingerprint {
        private val crc = CRC32()
        override fun toString() = "%08x".format(crc.value)

        fun add(v: Int) = repeat(4) { crc.update(v shr (it * 8)) }
        fun add(v: Double) { val bits = v.toRawBits(); add(bits.toInt()); add((bits shr 32).toInt()) }
        fun add(v: String) = crc.update(v.toByteArray())
        fun add(v: FloatArray?) { add(v?.size ?: -1); v?.forEach { add(it.toRawBits()) } }

        fun add(mesh: ModelMesh) {
            for (piece in listOf(mesh.lit, mesh.unlit, mesh.holo)) { add(piece?.pos); add(piece?.nrm); add(piece?.slot) }
            add(mesh.outline?.pos); add(mesh.outline?.nrm)
            mesh.outline?.idx?.forEach { add(it) }
        }

        /** The pieces of a map, in any order: which one is built first makes no difference to the picture. */
        fun parts(parts: List<Part>) = parts.map { p ->
            Fingerprint().apply {
                add(p.data); add(p.kind.ordinal); add(p.order)
                add("${p.transparent} ${p.shrinks}"); add(floatArrayOf(p.tint.r, p.tint.g, p.tint.b))
            }.toString()
        }.sorted().forEach { add(it) }

        fun add(c: Cycle) {
            for (v in listOf(c.x, c.y, c.z, c.h, c.v, c.vy, c.kx, c.kz, c.lpx, c.lpy, c.lpz)) add(v)
            for (v in listOf(c.boost, c.steer, c.dist, c.jumpT, c.phaseT, c.invulnT, c.surgeT, c.longT, c.finishT)) add(v)
            for (v in listOf(c.segN, c.segs.size, c.lap, c.place, c.roundWins, c.kills, c.deaths)) add(v)
            add("${c.alive} ${c.emitting} ${c.boosting} ${c.shield} ${c.finished} ${c.dissolve} ${c.air} ${c.item}")
        }
    }
}
