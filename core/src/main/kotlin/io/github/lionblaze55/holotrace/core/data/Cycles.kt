/*
 * Cycles: the four chassis, garage tuning and the numbers the simulation drives with. Every
 * chassis is free from the start; what's unlocked with credits or the campaign is cosmetic.
 */
package io.github.lionblaze55.holotrace.core.data

/**
 * A cycle chassis and its six stats, each a bar from 0 to 10. The stats come in three pairs (top
 * speed and acceleration, handling and armor, boost and recharge), and each pair adds up to 10.
 * Across the four chassis every stat is 7 on one, 3 on another and 5 on the other two, so with the
 * right tuning preset the best at a stat reaches 10 and the worst can go down to 0. A 0 is the
 * slowest or weakest a cycle can be, not nothing: see [Rules.computeStats].
 * @property wheels 2 or 3.
 */
data class Chassis(
    val id: String, val name: String, val wheels: Int, val desc: String,
    val top: Int, val accel: Int, val handling: Int, val armor: Int, val boost: Int, val recharge: Int,
) {
    /** The bar for stat [id] (see [Tune.STATS]). */
    operator fun get(id: String): Int = when (id) {
        "top" -> top; "accel" -> accel; "handling" -> handling; "armor" -> armor; "boost" -> boost; "recharge" -> recharge; else -> 0
    }
}

/** The chassis list. */
object Cycles {
    /**
     * Every chassis. The two-wheel Dart is the default.
     *
     *            Top  Accel | Handling  Armor | Boost  Recharge
     *   Dart      5     5   |    5        5   |   5       5
     *   Razor     3     7   |    7        3   |   5       5
     *   Glaive    7     3   |    5        5   |   7       3
     *   Bastion   5     5   |    3        7   |   3       7
     */
    val ALL: List<Chassis> = listOf(
        Chassis("dart", "Dart", 2, "The all-rounder: even in everything, and tunes any way you like.", 5, 5, 5, 5, 5, 5),
        Chassis("skiff", "Razor", 2, "Featherweight. Quick off the line and turns inside anything, but slow flat out and folds in a ram.", 3, 7, 7, 3, 5, 5),
        Chassis("glaive", "Glaive", 2, "Long blade frame: the fastest at the top end with a huge capacitor, but slow to get going and slow to recharge.", 7, 3, 5, 5, 7, 3),
        Chassis("trike", "Bastion", 3, "Two wheels up front and heavy plating. Shrugs off walls it would kill others on and recharges fast, but turns wide.", 5, 5, 3, 7, 3, 7),
    )

    /** The chassis with [id], or the Dart. */
    fun byId(id: String?): Chassis = ALL.firstOrNull { it.id == id } ?: ALL[0]
}

/**
 * Garage tuning: one preset, by id (see [PRESETS]). A preset is a whole-cycle setup: one stat up
 * three steps and the stat most in its way down three, with a step either way on the others it
 * touches, always adding up to zero. So a tuned cycle has the same total as a stock one, spent
 * differently. Tuning is free.
 */
data class Tune(val presetId: String = "stock") {
    /** The preset (stock if the id is unknown). */
    val preset: Preset get() = PRESETS.firstOrNull { it.id == presetId } ?: PRESETS[0]

    /** How far this tune moves stat [id]. */
    operator fun get(id: String): Int = preset.moves[id] ?: 0

    /** Stat [id]'s bar on [c] as tuned. */
    fun bar(c: Chassis, id: String): Int = (c[id] + this[id]).coerceIn(0, 10)

    /** This tune if its preset exists, else stock (for tunes from saves and the network). */
    fun sanitized(): Tune = if (PRESETS.any { it.id == presetId }) this else Tune()

    /** A stat, shown as a bar from 0 to 10. */
    data class Stat(val id: String, val name: String)

    /**
     * A ready-made setup.
     * @property moves how far it moves each stat, by up to three steps; the moves add up to zero.
     */
    data class Preset(val id: String, val name: String, val desc: String, val moves: Map<String, Int>)

    companion object {
        /** The furthest a preset moves a stat. */
        const val MAX = 3

        /** The six stats, in garage order. */
        val STATS = listOf(
            Stat("top", "Top speed"), Stat("accel", "Acceleration"),
            Stat("handling", "Handling"), Stat("armor", "Armor"),
            Stat("boost", "Boost"), Stat("recharge", "Recharge"),
        )

        /** The stat with [id]. */
        fun stat(id: String): Stat = STATS.first { it.id == id }

        private fun moves(top: Int = 0, accel: Int = 0, handling: Int = 0, armor: Int = 0, boost: Int = 0, recharge: Int = 0) =
            mapOf("top" to top, "accel" to accel, "handling" to handling, "armor" to armor, "boost" to boost, "recharge" to recharge)

        /**
         * The presets. Each one is a way to ride: it pushes one stat up three steps and the stat
         * that most gets in its way down three, plus a step either way on the one or two others it
         * touches. The moves add up to zero, and every stat is +3 in one preset and −3 in another,
         * so the best cycle at any stat can reach 10 and the worst can reach 0.
         */
        val PRESETS = listOf(
            Preset("stock", "Stock", "As it left the factory.", moves()),
            Preset("overdrive", "Overdrive", "Flat out on the straights, with boost to spare. Takes corners wide.", moves(top = 3, boost = 1, handling = -3, accel = -1)),
            Preset("ignition", "Ignition", "Explodes out of every turn and hop. Tops out early.", moves(accel = 3, handling = 1, top = -3, armor = -1)),
            Preset("razorline", "Razorline", "Steering so sharp it cuts boxes around rivals. Shatters easily.", moves(handling = 3, accel = 1, armor = -3, top = -1)),
            Preset("bulwark", "Bulwark", "Heavy plating: wins rams and glances off steep walls. Slow to get going.", moves(armor = 3, top = 1, accel = -3, handling = -1)),
            Preset("afterburner", "Afterburner", "One huge boost to save for the right moment. Slow to fill again.", moves(boost = 3, top = 1, recharge = -3, accel = -1)),
            Preset("pulse", "Pulse", "A small capacitor that's always full: boost in short, constant bursts.", moves(recharge = 3, accel = 1, boost = -3, top = -1)),
        )

        /** A tune from a saved or sent preset id; anything else (such as tunes from before 2.7.4) is stock. */
        fun read(id: String?): Tune = Tune(id ?: "stock").sanitized()
    }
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
 */
data class Stats(val armor: Int, val vmax: Double, val accel: Double, val turn: Double, val boostCap: Double, val boostRefill: Double, val mass: Double)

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
     * A cycle's driving numbers.
     * @param stock true in "stock" lobbies, where garage tuning is ignored so everyone rides the same.
     * @param mul the match's speed class multiplier.
     */
    fun computeStats(chassisId: String, tune: Tune?, stock: Boolean, mul: Double = 1.0): Stats {
        val c = Cycles.byId(chassisId)
        val t = if (stock || tune == null) Tune() else tune.sanitized()
        // each bar's distance from the middle (5), -5..5; a bar of 5 is today's Dart
        fun off(id: String) = (t.bar(c, id) - 5).toDouble()
        val armor = t.bar(c, "armor")
        return Stats(
            armor = armor,
            vmax = (46 + off("top") * 1.6) * mul,
            accel = (29.8 + off("accel") * 1.4) * mul,
            // faster classes turn a little quicker too, or nobody could make the corners
            turn = (2.37 + off("handling") * 0.13) * (1 + (mul - 1) * 0.45),
            boostCap = 100 + off("boost") * 12,
            boostRefill = 1 + off("recharge") * 0.1,
            mass = 0.65 + armor * 0.1,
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
