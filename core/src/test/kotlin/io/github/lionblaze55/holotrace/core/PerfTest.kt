package io.github.lionblaze55.holotrace.core

import io.github.lionblaze55.holotrace.core.audio.Synth
import io.github.lionblaze55.holotrace.core.data.Design
import io.github.lionblaze55.holotrace.core.net.ClientWorld
import io.github.lionblaze55.holotrace.core.net.Codec
import io.github.lionblaze55.holotrace.core.net.Snapshots
import io.github.lionblaze55.holotrace.core.sim.Game
import io.github.lionblaze55.holotrace.core.sim.GameEvent
import io.github.lionblaze55.holotrace.core.sim.Input
import io.github.lionblaze55.holotrace.core.sim.MatchConfig
import io.github.lionblaze55.holotrace.core.sim.Mode
import io.github.lionblaze55.holotrace.core.sim.Phase
import io.github.lionblaze55.holotrace.core.sim.Physics
import io.github.lionblaze55.holotrace.core.sim.PlayerSlot
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import org.junit.Test

/**
 * Rough timings of the work done every frame on the CPU, to find cheap speed-ups. Opt-in: run with
 * -Pholotrace.perf=1. Numbers are for this machine; a phone is several times slower, so what
 * matters is how they compare with each other and with their frame budget.
 */
class PerfTest {
    private fun time(label: String, reps: Int, warm: Int = reps / 4, body: () -> Unit) {
        repeat(warm) { body() }
        val t0 = System.nanoTime(); repeat(reps) { body() }
        val us = (System.nanoTime() - t0) / 1e3 / reps
        println("%-44s %9.1f µs each".format(label, us))
    }

    private fun match(mode: Mode, map: String): Game {
        val slots = (0 until 8).map { PlayerSlot("b$it", "Bot$it", Design.DEFAULT.with("chassis", listOf("dart", "skiff", "glaive", "trike")[it % 4]), isBot = true, skill = 0.7) }
        return Game(MatchConfig(mode, map, slots, seed = 3, laps = 3, target = 3, introSeconds = 0.0))
    }

    @Test fun timings() {
        if (System.getProperty("holotrace.perf") == null) return
        for ((mode, map) in listOf(Mode.ARENA to "basin", Mode.ARENA to "citadel", Mode.RACE to "glasswater")) {
            val g = match(mode, map)
            // ride into the match so the wakes are long
            var n = 0
            while (g.phase != Phase.PLAY && n < 2000) { g.step(Physics.TICK); g.drainEvents(); n++ }
            repeat(60 * 25) { g.step(Physics.TICK); g.drainEvents() }
            time("$map: one sim tick (8 bots)", 2000) { g.step(Physics.TICK); g.drainEvents() }
            val sent = HashMap<String, Int>()
            val events = ArrayList<GameEvent>()
            time("$map: encode a snapshot to text", 500) { Snapshots.encode(g, sent, events).toString() }
            // with every wake whole, as a rider gets it once at the start; the 20 a second after that are about 1.5 KB
            val text = Snapshots.encode(g, HashMap(), events).toString()
            println("%-44s %9d bytes".format("$map: full snapshot size", text.length))
            val json = Json { ignoreUnknownKeys = true }
            val w = ClientWorld(g.cfg, "b0")
            var tt = 0.0
            time("$map: parse + apply the full snapshot", 500) { tt += 0.05; w.applySnapshot(json.parseToJsonElement(text).jsonObject, tt) }
            val inp = Input()
            time("$map: client predict + prepareRender", 2000) { w.predict(Physics.TICK, inp); w.prepareRender(tt) }
            Codec.input(inp, 1.0)
        }
        // one second of audio is 48000 frames, rendered 256 at a time
        val block = FloatArray(512)
        // twice through: the first pass warms the JIT up, the second is the one to read
        for (pass in 1..2) for ((label, setup) in listOf<Pair<String, (Synth) -> Unit>>(
            "silence (mixer only)" to { },
            "motor only" to { it.motor(true, 0.8f, false) },
            "music only" to { it.music("arena"); it.drop() },
            "music + motor" to { it.music("arena"); it.drop(); it.motor(true, 0.8f, true) },
        )) {
            val s = Synth(48000); setup(s)
            repeat(48000 * 20 / 256) { s.render(block, 256) }   // into the piece
            time("synth: one second, $label" + (if (pass == 1) " (warm-up)" else ""), 20, warm = 3) { repeat(48000 / 256) { s.render(block, 256) } }
        }
    }
}
