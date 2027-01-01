package io.github.lionblaze55.holotrace.core.match

import io.github.lionblaze55.holotrace.core.data.Cycles
import io.github.lionblaze55.holotrace.core.data.Design
import io.github.lionblaze55.holotrace.core.sim.Cycle
import io.github.lionblaze55.holotrace.core.sim.Game
import io.github.lionblaze55.holotrace.core.sim.Phase
import io.github.lionblaze55.holotrace.core.sim.Physics
import io.github.lionblaze55.holotrace.core.sim.PlayerSlot
import io.github.lionblaze55.holotrace.core.util.wrapAng
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.sin

class TrainingTest {
    /** A training ride, with a pilot that does what each lesson asks in the plainest way. */
    private class Ride(chassis: String = "dart", lessons: List<Lesson> = Lesson.entries) {
        val g = Game(Training.config(PlayerSlot("me", "Me", Design.DEFAULT.with("chassis", chassis))))
        val t = Training(g, lessons)
        val me: Cycle get() = g.cycles[0]
        private var n = 0

        /** One tick, with [fly] setting the controls. */
        fun step(fly: Ride.() -> Unit = {}) {
            me.input.steer = 0.0; me.input.thr = 1.0
            me.input.brake = false; me.input.boost = false
            n++
            fly()
            g.step(Physics.TICK)
            t.tick(g.drainEvents(), Physics.TICK)
        }

        fun steerTo(x: Double, z: Double) { me.input.steer = (wrapAng(atan2(z - me.z, x - me.x) - me.h) * 3).coerceIn(-1.0, 1.0) }

        fun pilot() {
            when (t.lesson) {
                Lesson.STEER -> me.input.steer = if (n / 60 % 2 == 0) 1.0 else -1.0
                Lesson.SLOW -> me.input.thr = -1.0
                Lesson.SHARP -> if (n % 70 == 0) me.input.snapR++
                Lesson.BOOST -> me.input.boost = true
                Lesson.JUMP -> if (t.now && n % 5 == 0) me.input.jump++
                Lesson.ITEM -> if (n % 30 == 0) me.input.item++
                Lesson.RIVAL -> g.cycles[1].let { steerTo(it.x + cos(it.h) * 12, it.z + sin(it.h) * 12) }   // across their nose
                else -> {}
            }
        }
    }

    @Test fun everyLessonCanBeDoneOnEveryCycle() {
        for (c in Cycles.ALL) {
            val r = Ride(c.id)
            val took = ArrayList<String>()
            for (l in Lesson.entries) {
                var ticks = 0
                while (r.t.lesson == l) { r.step { pilot() }; assertTrue("${c.id} is stuck on $l (${r.t.progress})", ticks++ < 60 * 180) }
                took += "$l ${ticks / 60}s"
            }
            println("${c.id}: $took, shattered ${r.me.deaths} times")
            assertNull(r.t.lesson)
        }
    }

    @Test fun ridingIntoTheWallInsteadOfJumpingBringsAnother() {
        val r = Ride(lessons = listOf(Lesson.JUMP))
        var walls = 0; var was = false
        repeat(60 * 40) {
            r.step()
            val up = r.t.now
            if (up && !was) walls++
            was = up
        }
        assertEquals("never jumped, so it's not done", Lesson.JUMP, r.t.lesson)
        assertTrue("the walls shatter you", r.me.deaths > 1)
        assertTrue("and keep coming ($walls)", walls > 2)
    }

    @Test fun lettingGoToReadNeverTakesYouOffTheEdge() {
        for (c in Cycles.ALL) {
            val r = Ride(c.id, listOf(Lesson.BOOST))
            repeat(60 * 120) { r.step() }
            assertEquals(c.id, 0, r.me.deaths)
        }
    }

    @Test fun ridingStraightOnAlwaysGlancesOffTheWall() {
        for (c in Cycles.ALL) for (wait in 0..20) {
            val r = Ride(c.id, listOf(Lesson.BOOST, Lesson.GLANCE))
            var n = 0
            while (r.t.lesson == Lesson.BOOST) r.step { me.input.boost = n++ > 300 + wait * 37 }
            n = 0
            while (r.t.lesson != null) { r.step(); assertTrue("${c.id} $wait takes too long", n++ < 60 * 60) }
            assertEquals("${c.id} $wait shattered", 0, r.me.deaths)
        }
    }

    @Test fun nothingCountsBeforeTheStart() {
        val r = Ride(lessons = listOf(Lesson.BOOST))
        while (r.g.phase != Phase.PLAY) { r.step { me.input.boost = true }; assertEquals(0.0, r.t.progress, 0.0) }
    }

    @Test fun skippingGoesThroughThemAll() {
        val r = Ride()
        for (l in Lesson.entries) { assertEquals(l, r.t.lesson); r.step(); r.t.skip() }
        assertNull(r.t.lesson)
        assertFalse("the trainer has gone home", r.g.cycles[1].alive)
    }
}
