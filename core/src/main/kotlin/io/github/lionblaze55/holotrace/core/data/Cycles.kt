/*
 * Cycles: the six chassis, garage tuning and the numbers the simulation drives with. Every
 * chassis is free from the start; what's unlocked with credits or the campaign is cosmetic.
 */
package io.github.lionblaze55.holotrace.core.data

/**
 * A cycle chassis. [speed], [dex] and [armor] are the three stats, each 1 to 10:
 * speed sets top speed and acceleration, dex (dexterity) sets how tight it turns, and armor sets
 * its weight in a ram and how forgiving glancing off walls is (see Physics.glanceLimit).
 * @property wheels 2 or 3.
 * @property boostCap how much charge its capacitor holds (the boost bar).
 */
data class Chassis(
    val id: String, val name: String, val wheels: Int, val desc: String,
    val speed: Int, val dex: Int, val armor: Int, val boostCap: Double,
)

/** The chassis list, upgrades and stat formulas. */
object Cycles {
    /** Every chassis. The two-wheel Dart is the default. */
    val ALL: List<Chassis> = listOf(
        Chassis("dart", "Dart", 2, "The all-rounder. Balanced and forgiving.", 6, 6, 4, 100.0),
        Chassis("skiff", "Razor", 2, "Featherweight. Turns inside anything, but folds in a ram and has to glance gently.", 5, 9, 2, 90.0),
        Chassis("glaive", "Glaive", 2, "Long blade frame with a huge capacitor.", 7, 7, 5, 145.0),
        Chassis("trike", "Bastion", 3, "Two wheels up front and heavy plating. Shrugs off walls it would kill others on.", 4, 4, 9, 105.0),
        Chassis("mono", "Drift", 3, "Delta trike. Quick in a straight line, wide in the turns.", 8, 4, 5, 110.0),
        Chassis("comet", "Comet", 3, "Three-wheel dragster built for the skyways.", 9, 5, 6, 120.0),
    )

    /** The chassis with [id], or the Dart. */
    fun byId(id: String?): Chassis = ALL.firstOrNull { it.id == id } ?: ALL[0]
}

/**
 * Garage tuning: four settings, each from -2 to +2 and 0 by default, free to change. Every one is
 * a tradeoff; nothing is just better.
 *  - [engine] (Gearing): higher gears add top speed and cost acceleration.
 *  - [gyro] (Steering): quicker steering turns tighter and costs a little top speed.
 *  - [struts] (Plating): more plating adds armor (more weight in a ram, and you glance off walls
 *    at steeper angles and higher speeds) and costs acceleration and a little turning; less does
 *    the opposite.
 *  - [cap] (Capacitor): a bigger capacitor holds more boost and refills more slowly.
 * The field names are the old upgrade names, kept so saves and rooms still read them.
 */
data class Tune(val engine: Int = 0, val gyro: Int = 0, val struts: Int = 0, val cap: Int = 0) {
    /** The setting named [id] ("engine", "gyro", "struts" or "cap"). */
    operator fun get(id: String): Int = when (id) { "engine" -> engine; "gyro" -> gyro; "struts" -> struts; "cap" -> cap; else -> 0 }

    /** A copy with the setting named [id] at [level]. */
    fun with(id: String, level: Int): Tune = when (id) {
        "engine" -> copy(engine = level); "gyro" -> copy(gyro = level); "struts" -> copy(struts = level); "cap" -> copy(cap = level); else -> this
    }

    /** Every setting brought into -2..2 (for tunes from the network, and saves from before tuning had tradeoffs). */
    fun sanitized(): Tune = Tune(engine.coerceIn(-2, 2), gyro.coerceIn(-2, 2), struts.coerceIn(-2, 2), cap.coerceIn(-2, 2))

    /**
     * One tuning setting for the garage.
     * @property low what turning it down favours, and [high] what turning it up favours.
     */
    data class Part(val id: String, val name: String, val low: String, val high: String)

    companion object {
        /** The lowest and highest setting. */
        const val MIN = -2
        const val MAX = 2

        /** The four settings, in garage order. */
        val PARTS = listOf(
            Part("engine", "Gearing", "Acceleration", "Top speed"),
            Part("gyro", "Steering", "Top speed", "Tight turns"),
            Part("struts", "Plating", "Light and quick", "Heavy: glances off more"),
            Part("cap", "Capacitor", "Fast refill", "Big boost"),
        )
    }
}

/** A speed class for a match: every cycle's speed is multiplied by [mul]. */
data class SpeedClass(val id: String, val name: String, val mul: Double)

/** How long wakes last in an arena, in metres of wall. Races use a much shorter tail (see Game). */
data class TrailLength(val id: String, val name: String, val len: Double)

/**
 * The numbers the simulation drives a cycle with, worked out from its chassis and upgrades.
 * @property vmax top speed in m/s before boosting.
 * @property accel acceleration in m/s per second.
 * @property turn turning rate in radians per second at full lock.
 * @property plates how many hits on a wall its armor absorbs (0, 1 or 2).
 * @property boostRefill how fast the boost bar refills, as a multiple of normal.
 * @property mass weight in a ram.
 */
data class Stats(
    val speed: Int, val dex: Int, val armor: Int, val plates: Int,
    val vmax: Double, val accel: Double, val turn: Double, val boostCap: Double, val mass: Double,
    val boostRefill: Double = 1.0,
)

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

    /** Armor plates no longer absorb hits (armor makes glancing more forgiving instead); always 0. */
    @Suppress("UNUSED_PARAMETER") fun platesFor(armor: Int): Int = 0

    /**
     * A cycle's driving numbers.
     * @param stock true in "stock" lobbies, where garage tuning is ignored so everyone rides the same.
     * @param mul the match's speed class multiplier.
     */
    fun computeStats(chassisId: String, tune: Tune?, stock: Boolean, mul: Double = 1.0): Stats {
        val c = Cycles.byId(chassisId)
        val t = if (stock || tune == null) Tune() else tune.sanitized()
        val armor = (c.armor + t.struts).coerceIn(1, 10)
        return Stats(
            speed = c.speed, dex = c.dex, armor = armor, plates = platesFor(armor),
            // gearing trades acceleration for top speed; quick steering costs a little top speed
            vmax = (37 + c.speed * 1.5 + t.engine * 1.6 - t.gyro * 0.7) * mul,
            // plating is weight: it slows acceleration and turning a little
            accel = (22 + c.speed * 1.3 - t.engine * 2.4 - t.struts * 1.3) * mul,
            // faster classes turn a little quicker too, or nobody could make the corners
            turn = (1.62 + c.dex * 0.125 + t.gyro * 0.12 - t.struts * 0.035) * (1 + (mul - 1) * 0.45),
            boostCap = c.boostCap * (1 + 0.15 * t.cap),
            boostRefill = 1 - 0.13 * t.cap,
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

    /** Item ids in network order; index 0 means "no item". */
    val NET_ORDER = listOf(null, "surge", "phase", "aegis", "collapse", "longwake")
}
