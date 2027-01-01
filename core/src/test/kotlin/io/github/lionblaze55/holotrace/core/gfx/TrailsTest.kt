package io.github.lionblaze55.holotrace.core.gfx

import io.github.lionblaze55.holotrace.core.data.Design
import io.github.lionblaze55.holotrace.core.gfx.world.Col
import io.github.lionblaze55.holotrace.core.sim.Game
import io.github.lionblaze55.holotrace.core.sim.GameEvent
import io.github.lionblaze55.holotrace.core.sim.MatchConfig
import io.github.lionblaze55.holotrace.core.sim.Mode
import io.github.lionblaze55.holotrace.core.sim.Physics
import io.github.lionblaze55.holotrace.core.sim.PlayerSlot
import org.junit.Assert.assertTrue
import org.junit.Test
import java.lang.reflect.Proxy
import java.nio.FloatBuffer

class TrailsTest {
    /** What the graphics chip's buffers hold, by buffer. */
    private val buffers = HashMap<Int, FloatArray>()
    private var bound = 0
    private var names = 0
    /** How many vertices the last draw used. */
    private var drawn = 0

    /** An OpenGL that draws nothing but remembers what it was given. */
    private val gl = Proxy.newProxyInstance(Gl::class.java.classLoader, arrayOf(Gl::class.java)) { _, call, args ->
        fun put(at: Int, from: FloatBuffer) { val b = from.duplicate(); b.get(buffers.getValue(bound), at, b.remaining()) }
        when (call.name) {
            "bindBuffer" -> bound = args[1] as Int
            "bufferData" -> { buffers[bound] = FloatArray(args[1] as Int / 4); (args[2] as? FloatBuffer)?.let { put(0, it) } }
            "bufferSubData" -> put(args[1] as Int / 4, args[3] as FloatBuffer)
            "drawArrays" -> drawn = args[2] as Int
        }
        when (call.returnType) { Int::class.java -> ++names; Boolean::class.java -> true; String::class.java -> ""; else -> null }
    } as Gl

    /** Wakes from an earlier round used to come back in pieces, because only part of the buffer was wiped. */
    @Test fun nothingOfAnOldWakeIsEverDrawn() {
        val riders = (0..3).map { PlayerSlot("b$it", "B$it", Design.DEFAULT, isBot = true, skill = 0.3, aggr = 0.6) }
        val g = Game(MatchConfig(Mode.ARENA, "basin", riders, introSeconds = 0.0))
        val kit = TrailKit(gl)
        val frame = FrameCtx(); val states = StateCache(gl)
        class Wall { val trail = TrailGpu(gl, kit, Col(1f, 1f, 0f), 0, 0, false); val buffer = names - 1 }
        val walls = g.cycles.map { Wall() }
        var epoch = 0
        while (g.round < 4) {
            g.step(Physics.TICK)
            if (g.drainEvents().any { it is GameEvent.Round || it is GameEvent.Collapse }) epoch++
            for ((c, w) in g.cycles.zip(walls)) {
                w.trail.update(c, 0.9f, 0.6f, 0f, 0f, epoch)
                w.trail.draw(frame, states, c.alive)
                val standing = c.segs.mapTo(HashSet()) { 1 + it.n % TrailKit.SLOTS }.also { it += 0 }
                val data = buffers.getValue(w.buffer)
                for (slot in 0 until drawn / TrailKit.SLOT_V) if (slot !in standing)
                    assertTrue("round ${g.round}, ${c.id}: an old piece in slot $slot", (slot * TrailKit.QUAD until (slot + 1) * TrailKit.QUAD).all { data[it] == 0f })
            }
        }
    }
}
