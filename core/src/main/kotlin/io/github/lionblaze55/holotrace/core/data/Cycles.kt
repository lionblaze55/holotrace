/*
 * Cycles: the four chassis, garage tuning and the numbers the simulation drives with. Every
 * chassis is free from the start; what's unlocked with credits or the campaign is cosmetic.
 */
package io.github.lionblaze55.holotrace.core.data

/**
 * A cycle chassis. Its four stats are bars from 0 to 10 (see [Tune.STATS]). Every chassis has 20
 * points, and across the four chassis each stat is 7 on one, 3 on another and 5 on the other two,
 * so with full tuning (three steps) the best at a stat reaches 10 and the worst can go down to 0.
 * @property wheels 2 or 3.
 */
data class Chassis(
    val id: String, val name: String, val wheels: Int, val desc: String,
    val top: Int, val accel: Int, val handling: Int, val armor: Int,
) {
    /** The bar for stat [id] ("top", "accel", "handling" or "armor"). */
    operator fun get(id: String): Int = when (id) { "top" -> top; "accel" -> accel; "handling" -> handling; "armor" -> armor; else -> 0 }
}

/** The chassis list. */
object Cycles {
    /**
     * Every chassis. The two-wheel Dart is the default.
     *
     *            Top  Accel  Handling  Armor
     *   Dart      5     5       5        5
     *   Razor     3     7       7        3
     *   Glaive    7     3       5        5
     *   Bastion   5     5       3        7
     */
    val ALL: List<Chassis> = listOf(
        Chassis("dart", "Dart", 2, "The all-rounder: even in everything, and tunes any way you like.", 5, 5, 5, 5),
        Chassis("skiff", "Razor", 2, "Featherweight. Quick off the line and turns inside anything, but slow flat out and folds in a ram.", 3, 7, 7, 3),
        Chassis("glaive", "Glaive", 2, "Long blade frame: the fastest at the top end, but slow to get there.", 7, 3, 5, 5),
        Chassis("trike", "Bastion", 3, "Two wheels up front and heavy plating. Shrugs off walls it would kill others on, but turns wide.", 5, 5, 3, 7),
    )

    /** The chassis with [id], or the Dart. */
    fun byId(id: String?): Chassis = ALL.firstOrNull { it.id == id } ?: ALL[0]
}

/**
 * Garage tuning: how far each of the four stat bars is moved from the chassis, from -3 to +3.
 * Every stat is tied to one other: raising it lowers that one by the same step, and lowering it
 * gives the step back (see [Stat.costs]). So the moves always add up to zero and a tuned cycle has
 * the same 20 points as a stock one, spent differently. Tuning is free.
 */
data class Tune(val top: Int = 0, val accel: Int = 0, val handling: Int = 0, val armor: Int = 0) {
    /** How far stat [id] is moved. */
    operator fun get(id: String): Int = when (id) { "top" -> top; "accel" -> accel; "handling" -> handling; "armor" -> armor; else -> 0 }

    /** A copy with stat [id] moved by [level]. */
    fun with(id: String, level: Int): Tune = when (id) {
        "top" -> copy(top = level); "accel" -> copy(accel = level); "handling" -> copy(handling = level)
        "armor" -> copy(armor = level); else -> this
    }

    /** Stat [id]'s bar on [c] as tuned. */
    fun bar(c: Chassis, id: String): Int = c[id] + this[id]

    /** Whether every bar on [c] stays inside 0..10 (a tune made for another chassis may not). */
    fun fits(c: Chassis): Boolean = STATS.all { bar(c, it.id) in 0..10 }

    /** Whether stat [id] can move by [d] on [c]: within three steps of stock and inside 0..10. */
    private fun room(c: Chassis, id: String, d: Int): Boolean = (this[id] + d) in MIN..MAX && bar(c, id) + d in 0..10

    /** The stat that pays when [id] goes up by one on [c] (always the one it [Stat.costs]), or null if either can't move. */
    fun payer(c: Chassis, id: String): String? { val o = stat(id).costs; return o.takeIf { room(c, id, 1) && room(c, o, -1) } }

    /** The stat that gets the step back when [id] goes down by one on [c] (the same one), or null if either can't move. */
    fun taker(c: Chassis, id: String): String? { val o = stat(id).costs; return o.takeIf { room(c, id, -1) && room(c, o, 1) } }

    /** Stat [id] one step up on [c], paid for by [payer]; unchanged if it can't go up. */
    fun plus(c: Chassis, id: String): Tune { val p = payer(c, id) ?: return this; return with(id, this[id] + 1).let { it.with(p, it[p] - 1) } }

    /** Stat [id] one step down on [c], given to [taker]; unchanged if it can't go down. */
    fun minus(c: Chassis, id: String): Tune { val t = taker(c, id) ?: return this; return with(id, this[id] - 1).let { it.with(t, it[t] + 1) } }

    /** This tune if it's a fair one (every move within -3..3, adding up to zero), else stock. For tunes from saves and the network. */
    fun sanitized(): Tune = if (STATS.all { this[it.id] in MIN..MAX } && STATS.sumOf { this[it.id] } == 0) this else Tune()

    /**
     * One stat in the garage.
     * @property costs the one stat that pays for raising this one, and gets the step back when it's lowered.
     * @property why the reason, in a few words.
     */
    data class Stat(val id: String, val name: String, val costs: String, val why: String)

    companion object {
        /** The furthest a stat can move from the chassis, each way. */
        const val MIN = -3
        const val MAX = 3

        /**
         * The four stats, in garage order. Each is tied to exactly one other, and they go round in
         * a ring (top speed → acceleration → armor → handling → top speed), so every stat pays
         * for one and is paid for by another.
         */
        val STATS = listOf(
            Stat("top", "Top speed", "accel", "taller gearing"),
            Stat("accel", "Acceleration", "armor", "shed plating to get quicker"),
            Stat("handling", "Handling", "top", "twitchy at speed"),
            Stat("armor", "Armor", "handling", "heavy plating steers slower"),
        )

        /** The stat with [id]. */
        fun stat(id: String): Stat = STATS.first { it.id == id }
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
 * @property boostCap how much charge the capacitor holds (the boost bar); the same for every cycle.
 * @property mass weight in a ram.
 */
data class Stats(val armor: Int, val vmax: Double, val accel: Double, val turn: Double, val boostCap: Double, val mass: Double)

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
        val t = if (stock || tune == null) Tune() else tune.sanitized().takeIf { it.fits(c) } ?: Tune()
        // each bar's distance from the middle (5), -5..5
        fun off(id: String) = (t.bar(c, id) - 5).toDouble()
        val armor = t.bar(c, "armor")
        return Stats(
            armor = armor,
            vmax = (46 + off("top") * 1.6) * mul,
            accel = (29.8 + off("accel") * 1.4) * mul,
            // faster classes turn a little quicker too, or nobody could make the corners
            turn = (2.37 + off("handling") * 0.13) * (1 + (mul - 1) * 0.45),
            boostCap = 100.0,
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
