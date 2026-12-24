/*
 * Which key or button does what, and how the player changes it.
 *
 * Every action has a fixed number of keys, so changing one never leaves an action without any: a key
 * that was free takes the old one's place, and a key that was in use swaps with it.
 */
package io.github.lionblaze55.holotrace.core.input

/** Everything a key or a controller button can do while riding. The names are what saves use. */
enum class Act(val label: String) {
    LEFT("Steer left"), RIGHT("Steer right"), SLOW("Slow down"), BOOST("Boost"),
    SHARP_LEFT("Sharp turn left"), SHARP_RIGHT("Sharp turn right"), JUMP("Jump"), ITEM("Use item"),
}

/** One device's keys: for each action, the [codes] (the device's own numbers for its keys) that do it. */
data class Binds(val codes: Map<Act, List<Int>>) {
    private val byCode = codes.entries.flatMap { (act, list) -> list.map { it to act } }.toMap()

    /** What [code] does, or null for nothing. */
    fun act(code: Int): Act? = byCode[code]

    /** These with [act]'s key number [slot] changed to [code]. If [code] already does something, that gets the old key. */
    fun change(act: Act, slot: Int, code: Int): Binds {
        val old = codes.getValue(act)[slot]
        return Binds(codes.mapValues { (_, list) -> list.map { if (it == code) old else if (it == old) code else it } })
    }

    /** As saved: action name to codes. */
    fun saved(): Map<String, List<Int>> = codes.entries.associate { (act, list) -> act.name to list }

    companion object {
        /**
         * The keys in [saved], or [defaults] if nothing's saved or it doesn't fit: every action needs as
         * many keys as it has by default, and no key can do two things.
         */
        fun from(saved: Map<String, List<Int>>?, defaults: Binds): Binds {
            val b = Binds(Act.entries.associateWith { saved?.get(it.name) ?: return defaults })
            val fits = Act.entries.all { b.codes.getValue(it).size == defaults.codes.getValue(it).size }
            return if (fits && b.byCode.size == b.codes.values.sumOf { it.size }) b else defaults
        }
    }
}
