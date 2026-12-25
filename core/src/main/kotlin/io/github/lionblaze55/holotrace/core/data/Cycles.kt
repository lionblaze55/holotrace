/*
 * Cycles: the four chassis and the numbers the simulation drives with. Everything is available from
 * the start.
 */
package io.github.lionblaze55.holotrace.core.data

/**
 * A cycle chassis and its six stats, each a bar from 0 to 10 (see [Cycles.STATS]). Every cycle is
 * best at something and worst at something else. A bar is scaled so its length shows how much the
 * stat really differs on the track (see [Rules.computeStats]).
 * @property wheels 2 or 3.
 * @property half half its length in metres: from its middle to the back of the rear tyre, where its wake
 *   starts, and about as far to the front. (A test checks it against the model.)
 */
data class Chassis(
    val id: String, val name: String, val wheels: Int, val desc: String,
    val top: Int, val accel: Int, val handling: Int, val armor: Int, val boost: Int, val recharge: Int, val half: Double,
) {
    /** The bar for stat [id] (see [Cycles.STATS]). */
    operator fun get(id: String): Int = when (id) {
        "top" -> top
        "accel" -> accel
        "handling" -> handling
        "armor" -> armor
        "boost" -> boost
        "recharge" -> recharge
        else -> 0
    }
}

/** A stat, shown as a bar from 0 to 10. */
data class Stat(val id: String, val name: String)

/** The chassis list and the stats they're described by. */
object Cycles {
    /** The six stats, in pairs, in garage order. */
    val STATS = listOf(
        Stat("top", "Top speed"), Stat("accel", "Acceleration"),
        Stat("handling", "Handling"), Stat("armor", "Armor"),
        Stat("boost", "Boost"), Stat("recharge", "Recharge"),
    )

    /**
     * Every chassis. The two-wheel Dart is the default.
     *
     *            Top  Accel  Handling  Armor  Boost  Recharge
     *   Dart      5     5       5        5      5       5
     *   Razor     3     7       7        3      5       5
     *   Glaive    7     3       5        5      7       3
     *   Bastion   5     5       3        7      3       7
     *
     * Every stat is 7 on one cycle, 3 on another and 5 on the other two.
     */
    val ALL: List<Chassis> = listOf(
        Chassis("dart", "Dart", 2, "The all-rounder: even in everything.", 5, 5, 5, 5, 5, 5, half = 1.9),
        Chassis("skiff", "Razor", 2, "Featherweight. Quick off the line and turns inside anything, but slowest flat out and folds in a ram.", 3, 7, 7, 3, 5, 5, half = 1.54),
        Chassis("glaive", "Glaive", 2, "Long blade frame: the fastest flat out, with a huge capacitor, but slow to get there and slow to recharge.", 7, 3, 5, 5, 7, 3, half = 2.24),
        Chassis(
            "trike", "Bastion", 3,
            "Two wheels up front and heavy plating. Shrugs off walls it would kill others on and recharges fast, but turns wide.", 5, 5, 3,
            7, 3, 7, half = 2.0,
        ),
    )

    /** The chassis with [id], or the Dart. */
    fun byId(id: String?): Chassis = ALL.firstOrNull { it.id == id } ?: ALL[0]
}

/** A speed class for a match: every cycle's speed is multiplied by [mul]. */
data class SpeedClass(val id: String, val name: String, val mul: Double)

/** How long wakes last in an arena, in metres of wall. Races use a much shorter tail (see Game). */
data class TrailLength(val id: String, val name: String, val len: Double)

/**
 * The numbers the simulation drives a cycle with, worked out from its stat bars.
 * @property armor the armor bar: weight in a ram and how forgiving glancing is (see Physics.glanceLimit).
 * @property vmax top speed in m/s before boosting.
 * @property accel acceleration in m/s per second.
 * @property turn turning rate in radians per second at full lock.
 * @property boostCap how much charge the capacitor holds (the boost bar).
 * @property boostRefill how fast the boost bar refills, as a multiple of normal.
 * @property mass weight in a ram.
 * @property ref the middle top speed for the match's speed class (the Dart's). Turning is worked out
 *   from how fast a cycle goes compared with this (see Physics.turnRate).
 * @property cornerLoss the share of top speed that steering at full lock costs (from Handling).
 * @property snapLoss the share of its speed a sharp 90-degree turn costs (from Handling).
 * @property half half the cycle's length in metres (see [Chassis.half]).
 * @property scrapeLoss races: the share of its speed lost each tick it's pressed into a rail (from Armor).
 */
data class Stats(val armor: Int, val vmax: Double, val accel: Double, val turn: Double, val boostCap: Double, val boostRefill: Double, val mass: Double, val ref: Double,
    val cornerLoss: Double, val snapLoss: Double, val scrapeLoss: Double, val half: Double)

/** Stat formulas and other match options. */
object Rules {
    /** Most riders in one match, players and bots together. */
    const val MAX_PLAYERS = 8

    /** Speed classes, slowest first. Circuit is the default. */
    val SPEED_CLASSES = listOf(
        SpeedClass("street", "Street", 0.85), SpeedClass("circuit", "Circuit", 1.0),
        SpeedClass("hyper", "Hyper", 1.25), SpeedClass("overdrive", "Overdrive", 1.5),
    )

    /** Preset wake lengths for arenas. */
    val TRAIL_LENGTHS = listOf(
        TrailLength("short", "Short", 200.0), TrailLength("medium", "Medium", 360.0),
        TrailLength("long", "Long", 640.0), TrailLength("endless", "Endless", 99999.0),
    )

    /**
     * A cycle's driving numbers, from its chassis's stat bars.
     * @param mul the match's speed class multiplier.
     */
    fun computeStats(chassisId: String, mul: Double = 1.0): Stats {
        val c = Cycles.byId(chassisId)
        // each bar's distance from the middle (5), -5..5; a bar of 5 is the Dart
        fun off(id: String) = (c[id] - 5).toDouble()
        return Stats(
            armor = c.armor,
            vmax = (46 + off("top") * 0.8) * mul,
            accel = (29.8 + off("accel") * 6.0) * mul,
            // faster classes turn a little quicker too, or nobody could make the corners
            turn = (2.37 + off("handling") * 0.2) * (1 + (mul - 1) * 0.45),
            boostCap = 100 + off("boost") * 5,
            boostRefill = 1 + off("recharge") * 0.2,
            mass = 0.65 + c.armor * 0.1,
            ref = 46 * mul,
            // Turning costs speed, less the better it handles. That's what makes acceleration worth
            // having: a quick cycle wins the speed back at once, the Glaive has to pick its turns.
            cornerLoss = 0.16 - off("handling") * 0.03,
            snapLoss = 0.12 - off("handling") * 0.025,
            // a heavy cycle can lean on a race track's rails and hardly slow down
            scrapeLoss = 0.06 - maxOf(0.0, off("armor")) * 0.0225,
            half = c.half,
        )
    }
}

/** A power-up lying on the deck or track. */
data class PickupKind(val id: String, val name: String, val hex: String, val desc: String)

/** The pickups and which modes they appear in. */
object Pickups {
    /** Every pickup by id. */
    val ALL: Map<String, PickupKind> = listOf(
        PickupKind("surge", "Surge", "#ffd24a", "Full boost and a burst of speed"),
        PickupKind("phase", "Phase", "#e6f2ff", "Pass through walls of light for 3s"),
        PickupKind("aegis", "Aegis", "#5ab8ff", "Absorbs one hit"),
        PickupKind("collapse", "Collapse", "#ff6b6b", "Shatters every wake near you"),
        PickupKind("longwake", "Long Wake", "#5effc1", "Your wake grows twice as long for 10s"),
    ).associateBy { it.id }

    /** What can appear in arenas. */
    val ARENA = listOf("surge", "phase", "aegis", "collapse", "longwake")

    /** What can appear on race tracks (surge twice, so it's the most common). */
    val RACE = listOf("surge", "phase", "aegis", "surge")

}
