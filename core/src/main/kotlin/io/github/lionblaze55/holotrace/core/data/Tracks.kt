/*
 * Race tracks: closed loops of road through the sky, drawn as smooth curves through a list of
 * control points. See core/sim/Track.kt for how a definition becomes a road.
 */
package io.github.lionblaze55.holotrace.core.data

import io.github.lionblaze55.holotrace.core.util.P3
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin

/** A strip on the road: [kind] "boost" speeds you up, "jump" launches you. [at] is 0..1 round the lap, [off] metres sideways. */
data class TrackPad(val at: Double, val off: Double, val kind: String)

/** A hole in the road, [len] metres long at [at] (0..1 round the lap). A launch ramp is added in front of it. */
data class TrackGap(val at: Double, val len: Double)

/** A covered stretch, [len] metres long starting at [at]. */
data class TrackTunnel(val at: Double, val len: Double)

/**
 * A block of light on the road at [at] (0..1 round the lap) plus [afterM] metres, centred [off] of
 * the way from the middle to an edge (-1..1), [w] metres wide. Ride round it, jump it, or (heavy
 * plating) smash it.
 */
data class TrackBlock(val at: Double, val off: Double, val w: Double, val afterM: Double = 0.0)

/**
 * A race track definition.
 * @property width road width in metres before [widths] adjust it.
 * @property laps the default number of laps.
 * @property pts control points [x, z, y] that the road passes through, in order. The loop closes itself.
 * @property widths pairs of (position 0..1, width multiplier); the road narrows and widens smoothly between them.
 * Walls are moved along to the nearest stretch clear of gaps, ramps, pads and the start.
 */
data class TrackDef(
    val id: String, val name: String, val desc: String, val width: Double, val laps: Int,
    val pts: List<P3>, val pads: List<TrackPad> = emptyList(), val widths: List<Pair<Double, Double>> = emptyList(),
    val gaps: List<TrackGap> = emptyList(), val tunnels: List<TrackTunnel> = emptyList(),
    /** Walls of light right across the road at these positions (0..1): jump them or shatter. */
    val walls: List<Double> = emptyList(),
    /** Blocks on the road to weave round (see [Tracks.slalom] and [Tracks.gate]). */
    val blocks: List<TrackBlock> = emptyList(),
)

/** The track list. */
object Tracks {
    private fun pts(vararg v: Int): List<P3> = v.toList().chunked(3).map { P3(it[0].toDouble(), it[1].toDouble(), it[2].toDouble()) }
    private fun r1(v: Double) = (v * 10).roundToInt() / 10.0

    /** A road that spirals up two turns of a tower. */
    private fun spiral() = (0..16).map { k -> val t = k / 16.0 * PI * 4 - PI / 2; val r = 170 - 80.0 * k / 16; P3(Math.round(r * cos(t)).toDouble(), Math.round(r * sin(t)).toDouble(), r1(30.0 * k / 16)) }

    /** A figure of eight that bridges over itself. */
    private fun eight() = (0 until 16).map { k -> val t = PI / 2 + k / 16.0 * PI * 2; P3(Math.round(250 * sin(t)).toDouble(), Math.round(150 * sin(2 * t)).toDouble(), r1(6 + 6 * cos(t))) }

    /** Three outer lobes, each with a tighter turn the other way between them. */
    private fun trefoil() = (0 until 24).map { k -> val t = k / 24.0 * PI * 2 - PI / 2; val r = 232 + 68 * cos(3 * t + PI / 2); P3(Math.round(r * cos(t)).toDouble(), Math.round(r * sin(t)).toDouble(), r1(8 + 8 * sin(2 * t))) }

    private fun w(vararg v: Double) = v.toList().chunked(2).map { it[0] to it[1] }

    /** [n] blocks from [at], [gap] of the lap apart (about 40 m works), alternating sides: weave through. */
    fun slalom(at: Double, n: Int, gap: Double, w: Double = 9.0) = (0 until n).map { TrackBlock(at + it * gap, if (it % 2 == 0) 0.45 else -0.45, w) }

    /**
     * A chicane: three long blocks [gapM] metres apart, from the left edge, the right, then the
     * left again, leaving a lane down one side each time. Too tight to take flat out: brake for
     * it, or swipe through.
     */
    fun chicane(at: Double, gapM: Double = 26.0) = (0 until 3).map { TrackBlock(at, if (it % 2 == 0) 0.5 else -0.5, 12.0, it * gapM) }

    /** Two blocks at [at] leaving a gap in the middle (or off to one side with [shift]). */
    fun gate(at: Double, shift: Double = 0.0) = listOf(TrackBlock(at, -0.66 + shift, 6.0), TrackBlock(at, 0.66 + shift, 6.0))

    /** Every track. Sunfall Loop is the default. */
    val ALL: List<TrackDef> = listOf(
        TrackDef("sunfall", "Sunfall Loop", "A sweeping banked loop over the cloud sea, with one S-bend down the back. Learn it here.", 24.0, 3,
            pts(0, -160, 0, 120, -150, 6, 210, -80, 14, 228, 30, 10, 185, 130, 4, 75, 182, 0, -55, 132, -4, -180, 166, 0, -244, 60, 8, -216, -72, 12, -120, -150, 4),
            listOf(TrackPad(0.12, -5.0, "boost"), TrackPad(0.55, 5.0, "boost"), TrackPad(0.8, 0.0, "jump")),
            w(0.0, 1.1, 0.3, 0.9, 0.5, 1.15, 0.8, 0.9), tunnels = listOf(TrackTunnel(0.38, 90.0)),
            walls = listOf(0.5),
            blocks = gate(0.62)),
        TrackDef("switchback", "Cirrus Switchback", "Tight hairpins that punish greed, and one hole in the road.", 22.0, 3,
            pts(0, -170, 0, 140, -170, 4, 200, -110, 10, 140, -50, 16, 40, -40, 18, 20, 20, 14, 110, 60, 8, 200, 90, 4, 190, 170, 0, 60, 190, -2, -80, 180, 2, -120, 100, 8, -60, 40, 12, -110, -20, 10, -200, -40, 6, -210, -130, 2, -120, -175, 0),
            listOf(TrackPad(0.05, 0.0, "boost"), TrackPad(0.47, -4.0, "boost"), TrackPad(0.9, 0.0, "boost")),
            w(0.0, 1.15, 0.2, 0.92, 0.6, 1.1, 0.75, 0.92), listOf(TrackGap(0.655, 16.0)), listOf(TrackTunnel(0.3, 70.0)),
            walls = listOf(0.82)),
        TrackDef("glasswater", "Glasswater Run", "Long fast straights, a cut back through the middle, a tunnel and two flying gaps.", 26.0, 3,
            pts(0, -220, 0, 160, -220, 0, 300, -180, 10, 345, -60, 24, 300, 60, 30, 185, 95, 24, 110, 10, 18, 10, -40, 12, -80, 30, 8, -70, 140, 6, -160, 225, 0, -300, 195, -6, -345, 60, 0, -300, -80, 6, -180, -200, 2),
            listOf(TrackPad(0.08, 0.0, "boost"), TrackPad(0.6, -6.0, "boost"), TrackPad(0.62, 6.0, "boost")),
            w(0.0, 1.1, 0.25, 0.85, 0.45, 1.1, 0.7, 0.9), listOf(TrackGap(0.11, 20.0), TrackGap(0.87, 18.0)), listOf(TrackTunnel(0.6, 110.0)),
            walls = listOf(0.5),
            blocks = slalom(0.03, 4, 0.02) + gate(0.22) + slalom(0.4, 6, 0.02) + gate(0.68, -0.2) + slalom(0.8, 3, 0.02) + chicane(0.13) + chicane(0.58)),
        TrackDef("ember", "Ember Coil", "A technical knot of esses and climbs.", 21.0, 3,
            pts(0, -150, 0, 100, -160, 6, 170, -110, 14, 150, -40, 20, 80, -20, 22, 60, 50, 18, 130, 100, 12, 110, 170, 6, 20, 180, 2, -50, 130, 4, -30, 60, 8, -100, 20, 12, -170, 60, 10, -200, -20, 6, -160, -100, 2, -80, -150, 0),
            listOf(TrackPad(0.18, 0.0, "boost"), TrackPad(0.5, 0.0, "jump"), TrackPad(0.78, -3.0, "boost")),
            w(0.0, 1.15, 0.3, 0.9, 0.55, 1.05, 0.8, 0.9), tunnels = listOf(TrackTunnel(0.62, 60.0), TrackTunnel(0.9, 60.0)),
            walls = listOf(0.92),
            blocks = gate(0.08) + slalom(0.34, 4, 0.03) + gate(0.72, 0.25)),
        TrackDef("lattice", "Lattice Eight", "A figure of eight. The bridge crosses right over the road you were just on.", 23.0, 3, eight(),
            listOf(TrackPad(0.02, 0.0, "boost"), TrackPad(0.36, 4.0, "boost"), TrackPad(0.52, 0.0, "boost"), TrackPad(0.86, -4.0, "boost")),
            w(0.0, 1.1, 0.25, 0.95, 0.5, 1.1, 0.75, 0.95), listOf(TrackGap(0.62, 16.0)), listOf(TrackTunnel(0.12, 70.0)),
            walls = listOf(0.45)),
        TrackDef("updraft", "Updraft", "Two tightening turns up the spire, a bridge out over the coils, then a weaving run back down.", 22.0, 2,
            spiral() + pts(150, -100, 30, 300, -60, 28, 400, 40, 24, 385, 180, 18, 255, 285, 13, 95, 235, 9, -70, 335, 6, -235, 265, 3, -345, 150, 1, -308, 10, 0, -326, -120, 0, -200, -200, 0),
            listOf(TrackPad(0.03, 0.0, "boost"), TrackPad(0.5, 0.0, "boost"), TrackPad(0.86, 5.0, "boost"), TrackPad(0.88, -5.0, "boost")),
            w(0.0, 1.1, 0.3, 0.9, 0.55, 1.1, 0.8, 1.0), listOf(TrackGap(0.74, 18.0)), listOf(TrackTunnel(0.6, 80.0)),
            walls = listOf(0.25, 0.7),
            blocks = chicane(0.8)),
        TrackDef("breaker", "Breaker", "Flat out. Three holes in the road and nowhere to lift.", 25.0, 3,
            pts(0, -200, 0, 200, -200, 0, 330, -120, 6, 340, 40, 10, 240, 120, 6, 120, 80, 2, 20, 140, 0, -80, 220, 4, -240, 230, 10, -340, 130, 12, -330, -20, 8, -230, -90, 4, -150, -170, 0),
            listOf(TrackPad(0.04, 0.0, "boost"), TrackPad(0.3, 5.0, "boost"), TrackPad(0.58, -5.0, "boost"), TrackPad(0.82, 0.0, "boost")),
            w(0.0, 1.1, 0.2, 0.9, 0.45, 1.1, 0.7, 0.88, 0.9, 1.05), listOf(TrackGap(0.1, 18.0), TrackGap(0.49, 16.0), TrackGap(0.72, 20.0)), listOf(TrackTunnel(0.2, 80.0)),
            walls = listOf(0.9),
            blocks = slalom(0.18, 5, 0.022) + gate(0.42) + slalom(0.52, 4, 0.022) + gate(0.66, 0.2) + gate(0.8, -0.2) + chicane(0.3) + chicane(0.92)),
        TrackDef("meridian", "Meridian", "The championship skyway. Everything at once.", 23.0, 3,
            pts(0, -240, 0, 180, -250, 8, 320, -190, 18, 360, -60, 26, 280, 20, 30, 200, -20, 24, 130, 40, 16, 190, 130, 10, 300, 170, 6, 260, 260, 2, 100, 280, 0, -60, 250, 4, -140, 160, 12, -260, 200, 8, -350, 110, 2, -330, -40, 6, -230, -90, 12, -170, -180, 6, -90, -240, 2),
            listOf(TrackPad(0.06, 0.0, "boost"), TrackPad(0.44, 5.0, "boost"), TrackPad(0.63, -5.0, "boost"), TrackPad(0.93, 0.0, "boost")),
            w(0.0, 1.12, 0.15, 0.9, 0.4, 1.1, 0.6, 0.88, 0.85, 1.05), listOf(TrackGap(0.205, 18.0), TrackGap(0.805, 18.0)), listOf(TrackTunnel(0.3, 90.0), TrackTunnel(0.68, 70.0)),
            walls = listOf(0.36, 0.7),
            blocks = slalom(0.07, 3, 0.017) + gate(0.26) + slalom(0.42, 4, 0.017) + gate(0.56, 0.25) + slalom(0.74, 4, 0.017) + gate(0.95) + chicane(0.34)),
        TrackDef("serpent", "Serpentine", "Four long rows joined by sweeping switchbacks. Left, right, left, right, all the way down.", 23.0, 2,
            pts(0, -260, 0, 150, -262, 2, 262, -200, 6, 255, -105, 10, 150, -55, 12, 40, -92, 12, -70, -42, 12, -185, -62, 10, -250, 25, 8, -170, 105, 6, -40, 82, 5, 80, 128, 4, 195, 122, 2,
                262, 205, 0, 180, 292, 0, -40, 302, 2, -240, 285, 4, -348, 195, 6, -362, 40, 6, -345, -120, 4, -262, -232, 2, -120, -265, 0),
            listOf(TrackPad(0.03, 0.0, "boost"), TrackPad(0.34, 0.0, "boost"), TrackPad(0.63, 0.0, "boost"), TrackPad(0.86, 0.0, "boost")),
            w(0.0, 1.1, 0.2, 0.92, 0.5, 1.08, 0.75, 0.92), tunnels = listOf(TrackTunnel(0.8, 80.0)),
            walls = listOf(0.4, 0.9),
            blocks = gate(0.3) + gate(0.65, 0.2) + chicane(0.12) + chicane(0.85)),
        TrackDef("trefoil", "Trefoil", "Three fast outer sweepers with a tighter turn the other way between each.", 23.0, 3, trefoil(),
            listOf(TrackPad(0.02, 0.0, "boost"), TrackPad(0.35, 0.0, "boost"), TrackPad(0.68, 0.0, "boost")),
            w(0.0, 1.12, 0.17, 0.9, 0.33, 1.12, 0.5, 0.9, 0.67, 1.12, 0.83, 0.9), listOf(TrackGap(0.335, 16.0)), listOf(TrackTunnel(0.66, 70.0)),
            walls = listOf(0.65)),
    )

    /** The track with [id], or Sunfall Loop. */
    fun byId(id: String?): TrackDef = ALL.firstOrNull { it.id == id } ?: ALL[0]
}
