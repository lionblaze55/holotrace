/*
 * Race tracks: closed loops of road through the sky, drawn as smooth curves through a list of
 * control points. See core/sim/Track.kt for how a definition becomes a road.
 */
package io.github.lionblaze55.holotrace.core.data

import io.github.lionblaze55.holotrace.core.util.P3

/** A strip on the road: [kind] "boost" speeds you up, "jump" launches you. [at] is 0..1 round the lap, [off] metres sideways. */
data class TrackPad(val at: Double, val off: Double, val kind: String)

/** A hole in the road, [len] metres long at [at] (0..1 round the lap). A launch ramp is added in front of it. */
data class TrackGap(val at: Double, val len: Double)

/** A covered stretch, [len] metres long starting at [at]. */
data class TrackTunnel(val at: Double, val len: Double)

/**
 * A blockade at [at] (0..1 round the lap) plus [afterM] metres: it grows out of the rail on [side]
 * (1 the left, -1 the right) and reaches [reach] of the way across the road. Ride round it or jump
 * it; a [tall] one is too high to jump, so you have to ride round.
 */
data class TrackBlock(val at: Double, val side: Int, val reach: Double, val afterM: Double = 0.0, val tall: Boolean = false)

/**
 * A race track definition.
 * @property width road width in metres before [widths] adjust it.
 * @property laps the default number of laps.
 * @property pts control points [x, z, y] that the road passes through, in order. The loop closes itself.
 * @property widths pairs of (position 0..1, width multiplier); the road narrows and widens smoothly between them.
 * @property blocks blockades growing out of the rails (see [Tracks.gate] and [Tracks.chicane]). One too
 *   close to a gap, a pad or the start is left out; TrackLayoutTest fails if that happens.
 */
data class TrackDef(
    val id: String, val name: String, val desc: String, val width: Double, val laps: Int,
    val pts: List<P3>, val pads: List<TrackPad> = emptyList(), val widths: List<Pair<Double, Double>> = emptyList(),
    val gaps: List<TrackGap> = emptyList(), val tunnels: List<TrackTunnel> = emptyList(),
    val blocks: List<TrackBlock> = emptyList(),
)

/** The track list. */
object Tracks {
    /** Width multipliers at points round the lap: the road narrows and widens smoothly between them. */
    private fun w(vararg v: Pair<Double, Double>) = v.map { (((it.first % 1) + 1) % 1) to it.second }

    /** A blockade from the left rail (side 1) or the right (-1) at [at], reaching [reach] of the way across. */
    private fun block(at: Double, side: Int, reach: Double = 0.5, tall: Boolean = false, afterM: Double = 0.0) = TrackBlock(at, side, reach, afterM, tall)

    /** Two low blockades facing each other at [at], leaving a gap down the middle. */
    fun gate(at: Double, reach: Double = 0.3) = listOf(block(at, 1, reach), block(at, -1, reach))

    /**
     * A chicane: [n] blockades [gapM] metres apart, from alternate sides starting with [first],
     * each reaching just past the middle, so you weave from one lane to the other. [tall] ones
     * can't be jumped.
     */
    fun chicane(at: Double, n: Int = 3, gapM: Double = 40.0, tall: Boolean = false, first: Int = 1, reach: Double = 0.56) =
        (0 until n).map { block(at, if (it % 2 == 0) first else -first, reach, tall, it * gapM) }

    /** Every track. Sunfall Loop is the default. */
    val ALL: List<TrackDef> = listOf(sunfall(), switchback(), glasswater(), ember(), lattice(), updraft(), breaker(), meridian(), serpent(), trefoil())

    /** The learner: broad sweepers, an S-bend and one pair of hairpins to brake for. */
    private fun sunfall(): TrackDef {
        val c = Course(-150.0, -170.0).straight(260.0).mark("gate").left(90.0, 48.0, 4.0).straight(100.0, 4.0).left(55.0, 36.0).mark("s").right(55.0, 36.0)
            .straight(70.0).left(90.0, 40.0, 4.0).mark("tun").straight(130.0).mark("hp").left(180.0, 14.0).mark("hpx").straight(110.0).right(180.0, 14.0, -4.0)
            .mark("back").straight(190.0, -4.0).left(90.0, 40.0, -4.0).close(40.0)
        return TrackDef("sunfall", "Sunfall Loop", "Broad sweepers over the cloud sea, an S-bend and one pair of hairpins to brake for. Learn it here.", 24.0, 3, c.pts,
            listOf(TrackPad(c.at("gate", -150.0), -5.0, "boost"), TrackPad(c.at("tun", 40.0), 5.0, "boost")),
            w(c.at("hp", -110.0) to 1.0, c.at("hp", -50.0) to 0.62, c.at("back", 30.0) to 0.62, c.at("back", 90.0) to 1.0),
            tunnels = listOf(TrackTunnel(c.at("tun"), 90.0)),
            blocks = gate(c.at("gate", -40.0)) + chicane(c.at("hpx", 30.0), n = 2, gapM = 40.0, first = -1))
    }

    /** Three hairpins stacked up the hill punish greed; then a hole in the road on the way down. */
    private fun switchback(): TrackDef {
        val c = Course(-100.0, -190.0).straight(220.0, 2.0).mark("h1").left(180.0, 14.0, 2.0).straight(200.0, 4.0).mark("h2").right(180.0, 14.0, 2.0)
            .straight(200.0, 4.0).mark("h3").left(180.0, 14.0, 2.0).mark("top").straight(150.0, -2.0).mark("gap").straight(120.0, -8.0)
            .left(90.0, 30.0, -4.0).straight(30.0, -2.0).close(30.0)
        return TrackDef("switchback", "Cirrus Switchback", "Three hairpins stacked up the hill punish greed. Then a hole in the road on the way down.", 22.0, 3, c.pts,
            listOf(TrackPad(c.at("h1", -170.0), 0.0, "boost")),
            w(c.at("h1", -30.0) to 1.0, c.at("h1") to 0.62, c.at("top", 30.0) to 0.62, c.at("top", 80.0) to 1.0),
            listOf(TrackGap(c.at("gap", 10.0), 16.0)), listOf(TrackTunnel(c.at("h1", 70.0), 80.0)),
            blocks = listOf(block(c.at("h2", -100.0), -1, 0.5, tall = true), block(c.at("h3", -100.0), 1, 0.5, tall = true)))
    }

    /** Long fast straights and two flying gaps, cut up by chicanes and a stadium pair of hairpins. */
    private fun glasswater(): TrackDef {
        val c = Course(-100.0, -230.0).straight(330.0).mark("ch1").left(90.0, 60.0).straight(240.0).mark("g1").left(90.0, 30.0, 4.0).straight(300.0, 8.0)
            .mark("hp").left(180.0, 14.0).straight(140.0).right(180.0, 14.0).mark("hpx").straight(230.0).left(90.0, 40.0, -6.0).mark("g2").straight(120.0, -6.0)
            .close(40.0)
        return TrackDef("glasswater", "Glasswater Run", "Long fast straights and two flying gaps, cut up by chicanes and a stadium pair of hairpins.", 26.0, 3, c.pts,
            listOf(TrackPad(c.at("ch1", -30.0), 0.0, "boost"), TrackPad(c.at("hp", -40.0), -6.0, "boost"), TrackPad(c.at("hpx", 40.0), 6.0, "boost")),
            w(c.at("hp", -200.0) to 1.0, c.at("hp", -155.0) to 0.62, c.at("hpx", 150.0) to 0.62, c.at("hpx", 200.0) to 1.0),
            listOf(TrackGap(c.at("g1", -100.0), 20.0), TrackGap(c.at("hpx", 130.0), 18.0)), listOf(TrackTunnel(c.at("hp", -120.0), 70.0)),
            blocks = gate(c.at("ch1", -200.0)) + chicane(c.at("hp", -250.0), n = 2, gapM = 44.0, tall = true, first = -1) + gate(c.at("hp", 120.0), 0.25))
    }

    /** A technical knot of esses and climbs: never straight for long. */
    private fun ember(): TrackDef {
        val c = Course(-60.0, -150.0).straight(140.0).mark("e1").left(80.0, 22.0, 3.0).right(110.0, 20.0, 3.0).left(130.0, 21.0, 4.0).straight(60.0, 4.0)
            .mark("e2").left(60.0, 24.0).right(150.0, 14.0, 3.0).left(120.0, 24.0).straight(70.0).mark("e3").left(150.0, 14.0, -4.0).right(60.0, 22.0, -4.0)
            .straight(60.0, -6.0).mark("e4").left(40.0, 26.0).right(80.0, 22.0, -3.0).left(40.0, 26.0).close(24.0)
        return TrackDef("ember", "Ember Coil", "A technical knot of esses and climbs. Never straight for long.", 21.0, 3, c.pts,
            listOf(TrackPad(c.at("e1", -110.0), 0.0, "boost")),
            w(c.at("e2", -20.0) to 1.0, c.at("e2", 20.0) to 0.85, c.at("e3", 20.0) to 0.85, c.at("e4") to 1.0),
            tunnels = listOf(TrackTunnel(c.at("e2", -70.0), 60.0)),
            blocks = gate(c.at("e1", -70.0)) + listOf(block(c.at("e2", -20.0), 1, 0.45, tall = true), block(c.at("e4", -30.0), -1, 0.5)))
    }

    /** A figure of eight: the second diagonal bridges over the first, and each end is a tight stadium turn. */
    private fun lattice(): TrackDef {
        val a = Math.toRadians(18.0)
        val r = 30.0; val x = 60.0
        val d = (2 * r * kotlin.math.cos(a) + x) / (2 * kotlin.math.sin(a))
        val c = Course(-d * kotlin.math.cos(a), -d * kotlin.math.sin(a), 0.0, a).straight(2 * d).mark("x1")
            .right(108.0, r, 5.0).straight(x, 2.0).right(108.0, r, 5.0).mark("xb").straight(d).straight(d, -3.0).mark("x2")
            .left(108.0, r, -4.5).straight(x, -4.5).left(108.0, r).close(40.0)
        return TrackDef("lattice", "Lattice Eight", "A figure of eight. The bridge crosses right over the road you were just on.", 23.0, 3, c.pts,
            listOf(TrackPad(c.at("xb", 40.0), 0.0, "boost")),
            w(c.at("x1", -10.0) to 1.0, c.at("x1", 20.0) to 0.85, c.at("xb", -10.0) to 0.85, c.at("xb", 20.0) to 1.0,
                c.at("x2", -10.0) to 1.0, c.at("x2", 20.0) to 0.85, c.at("x2", 170.0) to 0.85, c.at("x2", 200.0) to 1.0),
            listOf(TrackGap(c.at("x1", -120.0), 16.0)), listOf(TrackTunnel(c.at("x2", 30.0), 70.0)),
            blocks = chicane(c.at("x2", -160.0), tall = true, gapM = 44.0))
    }

    /** Two tight turns up a helix, a bridge out over it, then hairpins all the way down. */
    private fun updraft(): TrackDef {
        val c = Course(-60.0, -230.0).straight(160.0).mark("up").left(720.0, 46.0, 30.0).mark("top").straight(220.0, -2.0).right(90.0, 30.0, -3.0)
            .straight(130.0, -4.0).mark("d1").right(180.0, 14.0, -4.0).straight(100.0, -3.0).mark("d2").left(180.0, 14.0, -4.0).straight(140.0, -5.0)
            .right(90.0, 30.0, -3.0).mark("low").straight(160.0, -2.0).close(34.0)
        return TrackDef("updraft", "Updraft", "Two tight turns up the helix, a bridge out over it, then hairpins all the way down.", 22.0, 2, c.pts,
            listOf(TrackPad(c.at("up", -100.0), 0.0, "boost"), TrackPad(c.at("top", 160.0), 0.0, "boost")),
            w(c.at("d1", -30.0) to 1.0, c.at("d1") to 0.62, c.at("d2", 160.0) to 0.62, c.at("d2", 200.0) to 1.0),
            listOf(TrackGap(c.at("low", 60.0), 18.0)), listOf(TrackTunnel(c.at("d1", 70.0), 80.0)),
            blocks = chicane(c.at("top", 80.0), n = 2, gapM = 44.0, tall = true) + listOf(block(c.at("d2", -70.0), 1, 0.5)))
    }

    /** Flat out with three holes in the road, and every hole lands you into a corner. */
    private fun breaker(): TrackDef {
        val c = Course(-220.0, -200.0).straight(260.0).mark("g1").left(90.0, 30.0).straight(210.0).mark("g2").right(60.0, 28.0).left(150.0, 22.0, 6.0)
            .straight(290.0, -6.0).mark("g3").left(90.0, 30.0).straight(140.0).mark("ch").close(30.0)
        return TrackDef("breaker", "Breaker", "Flat out with three holes in the road, and every hole lands you into a corner.", 25.0, 3, c.pts,
            listOf(TrackPad(c.at("g1", -220.0), 0.0, "boost"), TrackPad(c.at("g3", -225.0), 0.0, "boost")),
            w(c.at("g2", 10.0) to 1.0, c.at("g2", 40.0) to 0.82, c.at("g2", 100.0) to 0.82, c.at("g2", 140.0) to 1.0),
            listOf(TrackGap(c.at("g1", -70.0), 18.0), TrackGap(c.at("g2", -70.0), 16.0), TrackGap(c.at("g3", -70.0), 20.0)), listOf(TrackTunnel(c.at("g2", -190.0), 70.0)),
            blocks = chicane(c.at("ch", -110.0), n = 2, tall = true, gapM = 44.0) + gate(c.at("g3", -270.0)))
    }

    /** The championship skyway: everything at once. */
    private fun meridian(): TrackDef {
        val c = Course(-150.0, -250.0).straight(240.0).mark("a").left(90.0, 40.0, 6.0).straight(120.0, 6.0).mark("sw").left(180.0, 14.0, 4.0).straight(80.0, 2.0)
            .right(180.0, 14.0, 4.0).mark("swx").straight(200.0).mark("g1").left(90.0, 30.0).straight(60.0).right(45.0, 26.0).left(45.0, 26.0).straight(100.0)
            .mark("hp").left(90.0, 30.0, -4.0).straight(60.0, -4.0).left(180.0, 14.0, -4.0).straight(60.0, -3.0).right(180.0, 14.0, -3.0).mark("hpx")
            .straight(120.0, -4.0).close(40.0)
        return TrackDef("meridian", "Meridian", "The championship skyway. Everything at once.", 23.0, 3, c.pts,
            listOf(TrackPad(c.at("a", -100.0), 0.0, "boost"), TrackPad(c.at("swx", 40.0), -5.0, "boost")),
            w(c.at("sw", -30.0) to 1.0, c.at("sw") to 0.62, c.at("swx", 20.0) to 0.62, c.at("swx", 70.0) to 1.0,
                c.at("hp", 30.0) to 1.0, c.at("hp", 60.0) to 0.62, c.at("hpx", 20.0) to 0.62, c.at("hpx", 70.0) to 1.0),
            listOf(TrackGap(c.at("g1", -70.0), 18.0)), listOf(TrackTunnel(c.at("g1", 50.0), 70.0)),
            blocks = gate(c.at("a", -60.0)) + gate(c.at("hp", -50.0), 0.28) + chicane(c.at("hpx", 30.0), n = 2, gapM = 44.0, tall = true, first = -1))
    }

    /** Four rows joined by tight switchbacks: three on the way down, and the last climbs back up to the line. */
    private fun serpent(): TrackDef {
        val c = Course(-150.0, -230.0).straight(260.0).mark("r1").left(180.0, 14.0, -3.0).straight(240.0, -2.0).mark("r2").right(180.0, 14.0, -3.0)
            .straight(240.0, -2.0).mark("r3").left(180.0, 14.0, -3.0).straight(240.0, 13.0).mark("r4").straight(20.0).mark("back")
            .left(90.0, 24.0).straight(36.0).left(90.0, 24.0).close(24.0)
        return TrackDef("serpent", "Serpentine", "Four rows joined by tight switchbacks. Three on the way down, then the last climbs back up.", 23.0, 2, c.pts,
            listOf(TrackPad(c.at("r1", -225.0), 0.0, "boost"), TrackPad(c.at("r2", -40.0), 0.0, "boost")),
            w(c.at("r1", -30.0) to 1.0, c.at("r1") to 0.68, c.at("back") to 0.68, c.at("back", 40.0) to 1.0),
            tunnels = listOf(TrackTunnel(c.at("r3", -230.0), 80.0)),
            blocks = chicane(c.at("r2", -170.0), n = 2, gapM = 44.0, tall = true) + chicane(c.at("r3", -130.0), n = 3, first = -1) +
                chicane(c.at("r4", -170.0), n = 2, gapM = 44.0, tall = true, first = -1))
    }

    /** Three fast lobes, each cut by a hairpin the other way. */
    private fun trefoil(): TrackDef {
        val c = Course(0.0, -260.0)
        // two lobes climb, the third comes back down and is level by the line
        for (k in 0 until 2) c.straight(150.0).mark("s$k").left(100.0, 40.0, if (k == 1) 8.0 else 4.0).mark("h$k").right(160.0, 14.0).left(180.0, 34.0, -2.0)
        c.straight(150.0).mark("s2").left(100.0, 40.0, -2.0).mark("h2").right(160.0, 14.0, -2.0).left(110.0, 34.0, -4.0).left(70.0, 34.0)
        val b = c.close(34.0)
        return TrackDef("trefoil", "Trefoil", "Three fast lobes, each cut by a hairpin the other way.", 23.0, 3, b.pts,
            listOf(TrackPad(b.at("s0", -140.0), 0.0, "boost"), TrackPad(b.at("s2", -140.0), 0.0, "boost")),
            w(*(0 until 3).flatMap { listOf(b.at("h$it", -20.0) to 1.0, b.at("h$it") to 0.62, b.at("h$it", 60.0) to 0.62, b.at("h$it", 100.0) to 1.0) }.toTypedArray()),
            listOf(TrackGap(b.at("s1", -80.0), 16.0)), listOf(TrackTunnel(b.at("s2", -60.0), 60.0)),
            blocks = gate(b.at("s0", -60.0)) + chicane(b.at("s2", -115.0), n = 2, gapM = 44.0, tall = true, first = -1))
    }

    /** The track with [id], or Sunfall Loop. */
    fun byId(id: String?): TrackDef = ALL.firstOrNull { it.id == id } ?: ALL[0]
}
