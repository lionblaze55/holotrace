/*
 * Every sound effect. Each is a few layers built from the synthesiser's tone, noise and fm (see
 * Synth.kt): usually something pitched, a puff of filtered noise for texture, and a low thump
 * when it should have weight.
 *
 * Rules they all follow, so nothing grates over a long session:
 *   - Pitched parts use [n], notes from the key of whatever music is playing, so effects sound
 *     like part of the soundtrack instead of fighting it.
 *   - Sounds heard constantly (menu clicks, quick turns, scrapes) are short, soft and low, and
 *     vary a little each time.
 *   - Bright parts are bells (FM) or filtered saws, never bare square waves.
 *   - Louder, longer sounds are kept for moments that matter: go, a shatter, a win.
 *
 * Call these from any thread: each one queues its notes for the audio thread.
 */
package io.github.lionblaze55.holotrace.core.audio

import io.github.lionblaze55.holotrace.core.audio.Synth.Bus
import kotlin.random.Random

class Sfx internal constructor(private val s: Synth) {
    private val rnd = Random(5)
    /** Flips side each time it's read, for sounds that alternate left and right. */
    private var side = 1f
        get() { field = -field; return field }

    private fun q(f: () -> Unit) = s.queue(f)
    /** A note in the music's key (see [Synth.note]). */
    private fun n(deg: Int, oct: Int = 0) = s.note(deg, oct)
    /** A value within [spread] (as a fraction) of 1, so repeated sounds aren't identical. */
    private fun vary(spread: Float) = 1 + (rnd.nextFloat() - 0.5f) * 2 * spread
    /** A bell: [f] Hz, ringing for [dur]. */
    private fun bell(f: Float, dur: Float, peak: Float, whenS: Float = 0f, echo: Float = 0f, room: Float = 0f, pan: Float = 0f, bus: Bus = Bus.SFX) =
        s.fm(f, 2f, 1.1f, dur, peak = peak, whenS = whenS, bus = bus, echo = echo, room = room, pan = pan)
    /**
     * A low thump: a sine dropping from [f0] to [f1], with a softer knock two octaves up so it
     * still lands on a phone's small speaker, which can't play the low part.
     */
    private fun thump(f0: Float, f1: Float, dur: Float, peak: Float, whenS: Float = 0f) {
        s.tone(Wave.SINE, f0, dur, to = f1, peak = peak, whenS = whenS)
        s.tone(Wave.TRIANGLE, f0 * 4, dur * 0.6f, to = f1 * 4, peak = peak * 0.5f, whenS = whenS, cut = 2200f)
    }
    /** A rush of air: soft noise sweeping from [f0] to [f1]. */
    private fun air(dur: Float, peak: Float, f0: Float, f1: Float, whenS: Float = 0f, room: Float = 0f, a: Float = 0.02f) =
        s.noise(dur, peak, f0, f1, q = 0.9f, whenS = whenS, room = room, a = a)

    // ------------------------------------------------------------------ menus

    /** Any button or tab: a soft tick, a touch different each time. */
    fun click() = q {
        val f = n(5) * vary(0.02f)
        s.tone(Wave.SINE, f, 0.045f, to = f * 0.8f, peak = 0.07f, pan = side * 0.15f)
        s.noise(0.012f, 0.03f, 3600f, null, q = 1.2f)
    }
    /** Going back, or closing something: the click, falling. */
    fun back() = q { s.tone(Wave.SINE, n(3), 0.07f, to = n(0), peak = 0.07f); s.noise(0.012f, 0.025f, 2400f, null, q = 1.2f) }
    /** Something locked or not allowed: two low, muted notes. Not a buzzer. */
    fun deny() = q { for (i in 0..1) s.tone(Wave.TRIANGLE, n(0), 0.09f, peak = 0.11f, whenS = i * 0.11f, cut = 1100f) }
    /** Buying something in the garage: two bells and a sparkle. */
    fun buy() = q {
        bell(n(3, 1), 0.25f, 0.09f, echo = 0.25f); bell(n(5, 1), 0.5f, 0.1f, whenS = 0.09f, echo = 0.35f, room = 0.4f)
        for (i in 0 until 4) bell(n(5 + i, 1), 0.12f, 0.025f, whenS = 0.2f + i * 0.04f, echo = 0.4f, pan = side * 0.5f)
        thump(120f, 60f, 0.12f, 0.12f)
    }
    /** One hop of the map vote's tie spinner; [k] 0..1 rises as the spin slows, so it winds down in pitch. It bounces side to side. */
    fun hop(k: Float) = q {
        val f = 1150f - 480f * k
        s.tone(Wave.SINE, f, 0.035f, to = f * 0.7f, peak = 0.08f, pan = side * 0.5f); s.noise(0.008f, 0.025f, 2800f, null, q = 1.5f)
    }

    // ------------------------------------------------------------------ countdown and results

    /** A countdown beat (3, 2, 1, or time running out), or with [hi] a brighter chime (the vote landing). */
    fun beep(hi: Boolean) = q {
        val f = if (hi) n(5) else n(0)
        s.tone(Wave.TRIANGLE, f, 0.2f, peak = 0.16f, echo = 0.15f, a = 0.006f); s.tone(Wave.SINE, f * 2, 0.12f, peak = 0.045f)
        thump(95f, 55f, 0.12f, 0.16f)
        if (hi) { bell(n(8), 0.6f, 0.07f, whenS = 0.05f, echo = 0.3f, room = 0.4f); bell(n(10), 0.6f, 0.05f, whenS = 0.1f, echo = 0.3f, room = 0.4f) }
    }
    /** GO: a wide chord that opens up, a drop underneath and a rush of air. */
    fun go() = q {
        listOf(0, 3, 5, 8).forEachIndexed { i, d -> s.tone(Wave.SAW, n(d, -1), 0.9f, peak = 0.075f, whenS = i * 0.008f, echo = 0.25f, room = 0.4f, a = 0.01f, pan = (i - 1.5f) * 0.4f, cut = 5200f, cutTo = 700f) }
        bell(n(5, 1), 0.7f, 0.07f, echo = 0.35f, room = 0.5f)
        thump(120f, 38f, 0.5f, 0.42f)
        air(0.5f, 0.12f, 600f, 9000f, room = 0.4f)
        s.noise(0.8f, 0.06f, 6500f, null, q = 0f, type = FilterType.HIGHPASS, room = 0.4f)
    }
    /** A lap done: two bells, the second higher. */
    fun lap() = q { bell(n(3, 1), 0.25f, 0.1f, echo = 0.3f); bell(n(5, 1), 0.5f, 0.11f, whenS = 0.1f, echo = 0.35f, room = 0.3f) }
    /** A round or a match won: four rising brass chords and bells over the top, in the music's key. */
    fun win() = q {
        // home, up to the fourth and the seventh, then home an octave brighter
        val chords = listOf(listOf(0, 3, 5), listOf(2, 5, 7), listOf(4, 6, 8), listOf(5, 8, 10))
        for ((i, c) in chords.withIndex()) {
            val t = i * 0.26f; val last = i == chords.size - 1; val dur = if (last) 1.5f else 0.3f
            for ((k, d) in c.withIndex()) s.tone(Wave.SAW, n(d), dur, peak = if (last) 0.075f else 0.06f, whenS = t, echo = 0.2f, room = 0.45f, a = 0.012f, pan = (k - 1) * 0.5f, cut = 4200f, cutTo = if (last) 900f else 1500f)
            thump(110f, 50f, 0.2f, if (last) 0.34f else 0.2f, whenS = t)
            bell(n(c.last() + 5), if (last) 1.2f else 0.2f, 0.05f, whenS = t, echo = 0.35f, room = 0.4f, pan = side * 0.4f)
        }
        s.noise(1.2f, 0.06f, 6500f, null, q = 0f, type = FilterType.HIGHPASS, whenS = 0.78f, room = 0.5f)
        for (i in 0 until 6) bell(n(5 + i, 1), 0.15f, 0.025f, whenS = 0.9f + i * 0.06f, echo = 0.45f, pan = side * 0.6f)
    }
    /** Lost: three soft falling notes and a low sigh. Gentle, not a taunt. */
    fun lose() = q {
        listOf(3, 1, 0).forEachIndexed { i, d -> s.tone(Wave.SAW, n(d), 0.55f, peak = 0.12f, whenS = i * 0.22f, echo = 0.25f, room = 0.45f, a = 0.02f, cut = 2400f, cutTo = 700f) }
        thump(100f, 45f, 0.8f, 0.12f, whenS = 0.44f)
    }

    // ------------------------------------------------------------------ riding

    /** A quick quarter turn: a soft "fwip". Heard often, so it stays small. */
    fun snap() = q {
        val v = vary(0.06f)
        s.noise(0.06f, 0.05f, 2600f * v, 900f, q = 1.5f, pan = side * 0.2f); s.tone(Wave.SINE, 330f * v, 0.05f, to = 210f, peak = 0.06f)
    }
    /** Leaving the ground: a rising lift with a breath of air. */
    fun jump() = q {
        s.tone(Wave.SINE, n(0, -1), 0.2f, to = n(5, -1) * 1.5f, peak = 0.14f, a = 0.01f); s.tone(Wave.TRIANGLE, n(0), 0.14f, to = n(5) * 1.5f, peak = 0.035f, a = 0.01f)
        air(0.16f, 0.06f, 900f, 4200f)
    }
    /** Touching down: a thud and a short scuff. */
    fun land() = q { thump(125f, 45f, 0.17f, 0.3f); s.noise(0.12f, 0.3f, 1000f, 350f, q = 1.2f) }
    /** Hitting boost: the motor kicks, air rushes past. */
    fun boost() = q {
        air(0.5f, 0.12f, 400f, 5200f); s.tone(Wave.SAW, n(0, -2), 0.4f, to = n(0, -1), peak = 0.09f, a = 0.02f, cut = 600f, cutTo = 2400f)
        thump(85f, 55f, 0.16f, 0.22f)
    }
    /** Riding over a boost pad: the same kick, brighter, with a ping. */
    fun pad() = q {
        air(0.45f, 0.14f, 500f, 7500f); s.tone(Wave.SAW, n(0, -1), 0.35f, to = n(5, -1), peak = 0.08f, a = 0.015f, cut = 900f, cutTo = 3200f)
        thump(80f, 55f, 0.18f, 0.24f); bell(n(5, 1), 0.3f, 0.06f, whenS = 0.08f, echo = 0.3f)
    }
    /** Grinding along a wall: a grain of noise each time, a little different, never loud. */
    fun scrape() = q { s.noise(0.07f, 0.13f, 2500f * vary(0.25f), 1700f, q = 3f, pan = side * 0.3f) }
    /** Glancing off a wall or wake, [p] 0..1 hard: a spray of sparks, a ping, and a thump on the harder ones. */
    fun glance(p: Float) = q {
        s.noise(0.1f + p * 0.1f, 0.12f + p * 0.2f, 5200f, 2200f, q = 3.5f, pan = side * 0.3f)
        s.fm((1700f + p * 500f) * vary(0.05f), 2.7f, 1.4f, 0.14f, peak = 0.025f + p * 0.045f, echo = 0.2f)
        if (p > 0.4f) thump(140f, 55f, 0.13f, 0.22f * p)
    }
    /** Two cycles colliding, [p] 0..1 hard: a heavy thump, a clank of metal, a crunch. */
    fun ram(p: Float) = q {
        thump(145f, 42f, 0.2f, 0.18f + 0.2f * p)
        s.fm(310f, 1.41f, 2.4f, 0.18f, peak = 0.1f + 0.16f * p, room = 0.2f)
        s.noise(0.11f, 0.1f + 0.26f * p, 1900f, 450f, q = 1f)
    }
    /** A shield soaking up a hit: a glassy ring. */
    fun shield() = q { bell(n(5, 1), 0.45f, 0.12f, room = 0.5f, echo = 0.2f); bell(n(8, 1), 0.4f, 0.07f, whenS = 0.02f, room = 0.5f); thump(160f, 80f, 0.1f, 0.14f) }

    // ------------------------------------------------------------------ pickups

    /** Collecting a pickup: bells running up the scale and a shimmer. */
    fun pickup() = q {
        listOf(0, 2, 3, 5).forEachIndexed { i, d -> bell(n(d, 1), 0.16f, 0.085f, whenS = i * 0.05f, echo = 0.3f, pan = (i - 1.5f) * 0.3f) }
        bell(n(8, 1), 0.5f, 0.05f, whenS = 0.2f, echo = 0.35f, room = 0.5f)
    }
    /** Using pickup [type]. Each has its own character; an unknown type gets the surge's. */
    fun use(type: String) = q {
        when (type) {
            // collapse: everything falls inward and lands
            "collapse" -> {
                s.tone(Wave.SAW, 620f, 0.6f, to = 60f, peak = 0.2f, cut = 3200f, cutTo = 300f, room = 0.3f); s.noise(0.6f, 0.3f, 4200f, 200f, q = 0.7f, room = 0.4f)
                thump(95f, 32f, 0.55f, 0.3f); thump(75f, 38f, 0.25f, 0.26f, whenS = 0.55f)
            }
            // phase: a ghostly rising shimmer
            "phase" -> {
                for (i in 0 until 6) s.tone(Wave.SINE, n(i, 0), 0.22f, to = n(i + 1, 0), peak = 0.06f, whenS = i * 0.045f, echo = 0.5f, room = 0.3f, a = 0.02f, pan = side * 0.6f)
                air(0.55f, 0.05f, 1500f, 7000f, room = 0.3f)
            }
            // aegis: a shield snapping on, glass and a low hum
            "aegis" -> {
                listOf(0, 3, 5).forEachIndexed { i, d -> bell(n(d, 1), 0.55f, 0.09f, whenS = i * 0.04f, echo = 0.25f, room = 0.5f, pan = (i - 1) * 0.4f) }
                s.tone(Wave.SINE, n(0, -1), 0.4f, peak = 0.12f, a = 0.03f)
            }
            // long wake: a line stretching out
            "longwake" -> {
                s.tone(Wave.SAW, n(0, -1), 0.5f, to = n(5, -1), peak = 0.09f, echo = 0.3f, a = 0.02f, cut = 1200f, cutTo = 3000f)
                bell(n(5, 1), 0.35f, 0.06f, whenS = 0.3f, echo = 0.35f, room = 0.4f)
            }
            // surge: a turbo kick
            else -> {
                air(0.7f, 0.18f, 300f, 8000f, room = 0.3f); s.tone(Wave.SAW, n(0, -2), 0.6f, to = n(0, 0), peak = 0.11f, a = 0.02f, cut = 500f, cutTo = 3600f)
                thump(70f, 50f, 0.3f, 0.32f); bell(n(5, 1), 0.3f, 0.06f, whenS = 0.45f, echo = 0.3f)
            }
        }
    }

    // ------------------------------------------------------------------ shattering and returning

    /**
     * A rider derezzing, [near] 0..1 for how close it was. No explosion: the signal breaks up. A
     * bright crack, glass running down the scale through the bit-crusher, a few stray pings as
     * the pieces scatter, and a drop underneath.
     */
    fun shatter(near: Float) = q {
        s.noise(0.24f, 0.15f * near, 4800f, 600f, q = 0.8f, room = 0.3f)
        for (i in 0 until 8) bell(n(12 - i), 0.08f, 0.075f * near, whenS = i * 0.028f, echo = 0.25f, pan = side * 0.4f, bus = Bus.DIGI)
        for (i in 0 until 6) bell(n(6 + rnd.nextInt(7)), 0.06f, 0.035f * near, whenS = 0.26f + i * 0.05f + rnd.nextFloat() * 0.03f, echo = 0.4f, pan = (rnd.nextFloat() - 0.5f) * 1.6f)
        thump(150f, 34f, 0.42f, 0.34f * near)
    }
    /** You shattered someone: a quick rising run of bells, a punch of brass and a sparkle. */
    fun kill() = q {
        listOf(0, 2, 3, 5).forEachIndexed { i, d -> bell(n(d, 1), 0.18f, 0.09f, whenS = i * 0.05f, echo = 0.35f, room = 0.3f, pan = (i - 1.5f) * 0.3f) }
        for ((k, d) in listOf(0, 3, 5).withIndex()) s.tone(Wave.SAW, n(d), 0.35f, peak = 0.05f, whenS = 0.15f, room = 0.4f, a = 0.008f, pan = (k - 1) * 0.5f, cut = 4000f, cutTo = 1000f)
        thump(90f, 42f, 0.26f, 0.34f)
        for (i in 0 until 5) bell(n(5 + i, 1), 0.12f, 0.028f, whenS = 0.26f + i * 0.035f, echo = 0.45f, pan = side * 0.6f)
    }
    /** Coming back after a shatter: a swell, then a chord locking in. */
    fun respawn() = q {
        air(0.4f, 0.1f, 400f, 7000f); s.tone(Wave.SAW, n(0, -2), 0.4f, to = n(0, 0), peak = 0.08f, a = 0.03f, cut = 500f, cutTo = 3000f)
        listOf(0, 3, 5).forEachIndexed { i, d -> bell(n(d, 1), 0.45f, 0.08f, whenS = 0.36f, echo = 0.3f, room = 0.55f, pan = (i - 1) * 0.4f) }
        thump(80f, 50f, 0.2f, 0.26f, whenS = 0.36f)
    }
    /**
     * The riders materialising at the end of the opening flyover (about
     * [io.github.lionblaze55.holotrace.core.sim.MatchConfig.REZ_SECONDS] long): air that opens up
     * as the voxels gather, bells climbing the scale faster and faster, and a chord when the
     * cycles snap solid.
     */
    fun rezIn() = q {
        air(1.4f, 0.09f, 300f, 7000f, room = 0.4f, a = 0.3f)
        s.tone(Wave.SAW, n(0, -2), 1.3f, to = n(0, 0), peak = 0.05f, room = 0.3f, a = 0.3f, cut = 400f, cutTo = 2600f)
        // sixteen bells over 1.2 seconds, bunching toward the end
        for (i in 0 until 16) { val u = i / 15f; bell(n(i, 0), 0.07f, 0.02f + 0.03f * u, whenS = 1.2f * (1 - (1 - u) * (1 - u)) * 0.95f, echo = 0.3f, pan = side * 0.6f, bus = Bus.DIGI) }
        listOf(0, 3, 5, 7).forEachIndexed { i, d -> bell(n(d, 0), 1.0f, 0.07f, whenS = 1.25f, echo = 0.2f, room = 0.6f, pan = (i - 1.5f) * 0.4f) }
        thump(85f, 45f, 0.3f, 0.28f, whenS = 1.25f)
    }
}
