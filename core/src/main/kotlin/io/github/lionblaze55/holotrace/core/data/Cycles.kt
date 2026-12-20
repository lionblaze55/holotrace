/*
 * Cycles: the six chassis, the garage upgrades and the numbers the simulation drives with.
 */
package io.github.lionblaze55.holotrace.core.data

/**
 * A cycle chassis. [speed], [dex] and [armor] are the three stats, each 1 to 10:
 * speed sets top speed and acceleration, dex (dexterity) sets how tight it turns, and armor sets
 * its weight in a ram and, at 5 and 8, adds a plate that absorbs one hit on a wall of light.
 * @property wheels 2 or 3.
 * @property boostCap how much charge its capacitor holds (the boost bar).
 * @property price credits in the garage; 0 is free.
 * @property reward the campaign reward that unlocks it, if it isn't sold.
 */
data class Chassis(
    val id: String, val name: String, val wheels: Int, val desc: String,
    val speed: Int, val dex: Int, val armor: Int, val boostCap: Double,
    val price: Int = 0, val reward: String? = null,
)

/** The chassis list, upgrades and stat formulas. */
object Cycles {
    /** Every chassis. The two-wheel Dart is the default. */
    val ALL: List<Chassis> = listOf(
        Chassis("dart", "Dart", 2, "The all-rounder. Balanced and forgiving.", 6, 6, 4, 100.0),
        Chassis("skiff", "Razor", 2, "Featherweight. Turns inside anything, folds in a ram.", 5, 9, 2, 90.0, price = 900),
        Chassis("glaive", "Glaive", 2, "Long blade frame with a huge capacitor. Champion's ride.", 7, 7, 5, 145.0, reward = "arena4"),
        Chassis("trike", "Bastion", 3, "Two wheels up front and heavy plating. Takes two hits.", 4, 4, 9, 105.0),
        Chassis("mono", "Drift", 3, "Delta trike. Quick in a straight line, wide in the turns.", 8, 4, 5, 110.0, price = 900),
        Chassis("comet", "Comet", 3, "Three-wheel dragster built for the skyways.", 9, 5, 6, 120.0, reward = "race4"),
    )

    /** The chassis with [id], or the Dart. */
    fun byId(id: String?): Chassis = ALL.firstOrNull { it.id == id } ?: ALL[0]
}

/**
 * Garage upgrades, each 0 to 3 levels. [engine] (Motor) adds speed, [gyro] dexterity, [struts]
 * (Plating) armor, and [cap] (Capacitor) 8% more boost charge per level.
 */
data class Tune(val engine: Int = 0, val gyro: Int = 0, val struts: Int = 0, val cap: Int = 0) {
    /** The level of the part named [id] ("engine", "gyro", "struts" or "cap"). */
    operator fun get(id: String): Int = when (id) { "engine" -> engine; "gyro" -> gyro; "struts" -> struts; "cap" -> cap; else -> 0 }

    /** A copy with the part named [id] set to [level]. */
    fun with(id: String, level: Int): Tune = when (id) {
        "engine" -> copy(engine = level); "gyro" -> copy(gyro = level); "struts" -> copy(struts = level); "cap" -> copy(cap = level); else -> this
    }

    /** Every level brought into 0..3, for tunes that arrive over the network. */
    fun sanitized(): Tune = Tune(engine.coerceIn(0, 3), gyro.coerceIn(0, 3), struts.coerceIn(0, 3), cap.coerceIn(0, 3))

    companion object {
        /** The four upgrade parts as id, name and what a level does, in garage order. */
        val PARTS = listOf(
            Triple("engine", "Motor", "Speed +1 per level"),
            Triple("gyro", "Gyro", "Dexterity +1 per level"),
            Triple("struts", "Plating", "Armor +1 per level"),
            Triple("cap", "Capacitor", "Kick charge +8% per level"),
        )

        /** What levels 1, 2 and 3 cost. */
        val PRICES = intArrayOf(400, 900, 1600)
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
 * @property mass weight in a ram.
 */
data class Stats(
    val speed: Int, val dex: Int, val armor: Int, val plates: Int,
    val vmax: Double, val accel: Double, val turn: Double, val boostCap: Double, val mass: Double,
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

    /** Armor plates for an armor stat: one at 5, two at 8. */
    fun platesFor(armor: Int): Int = if (armor >= 8) 2 else if (armor >= 5) 1 else 0

    /**
     * A cycle's driving numbers.
     * @param stock true in "stock" lobbies, where garage upgrades are ignored so everyone is equal.
     * @param mul the match's speed class multiplier.
     */
    fun computeStats(chassisId: String, tune: Tune?, stock: Boolean, mul: Double = 1.0): Stats {
        val c = Cycles.byId(chassisId)
        val t = if (stock || tune == null) Tune() else tune
        val speed = c.speed + t.engine
        val dex = c.dex + t.gyro
        val armor = c.armor + t.struts
        return Stats(
            speed = speed, dex = dex, armor = armor, plates = platesFor(armor),
            vmax = (37 + speed * 1.5) * mul,
            accel = (22 + speed * 1.3) * mul,
            // faster classes turn a little quicker too, or nobody could make the corners
            turn = (1.62 + dex * 0.125) * (1 + (mul - 1) * 0.45),
            boostCap = c.boostCap * (1 + 0.08 * t.cap),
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
