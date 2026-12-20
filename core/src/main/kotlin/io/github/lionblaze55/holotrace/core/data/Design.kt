/*
 * A design: everything a player customises about their cycle and rider, in one value.
 *
 * Designs travel a lot: they are saved, sent to other riders in a lobby, exported and imported
 * as JSON, and given to bots. Wherever one comes from, it passes through [Design.normalize],
 * which turns anything (an old save, a file someone edited by hand, a network message) into a
 * complete, valid design: unknown values fall back to the defaults and sliders are kept in range.
 *
 * The JSON form is a flat object, for example
 *   { "chassis": "dart", "body": "jet", "body2": "pearl", "trail": "arc", "nose": "spear", "len": 1.05, ... }
 * Colours are paint ids or "#rrggbb". A colour that is missing or null means "Auto": it follows
 * another colour (see the renderer's palette).
 */
package io.github.lionblaze55.holotrace.core.data

import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlin.math.roundToLong

/** One choice in an option group: [id] is stored in designs, [name] is shown in the garage. */
data class Option(val id: String, val name: String)

/** A group of mutually exclusive options, such as the nose shapes. The first option is the default. */
data class OptionGroup(val key: String, val label: String, val options: List<Option>) {
    /** The default option's id. */
    val default: String get() = options[0].id
}

/** A proportion slider: [min]..[max] around 1.0. */
data class SliderDef(val key: String, val label: String, val min: Double, val max: Double)

/** Something sold or unlocked in the garage: a helmet or a wake style. */
data class Unlockable(val id: String, val name: String, val price: Int = 0, val reward: String? = null)

/** What can be customised, and how the garage labels it. */
object DesignSchema {
    private fun group(key: String, label: String, vararg o: Pair<String, String>) =
        OptionGroup(key, label, o.map { Option(it.first, it.second) })

    /**
     * Body parts that fit every cycle. (Earlier versions also listed nose shapes and a tail spike;
     * the current cycle shape has no room for them, so they were removed and are ignored in old designs.)
     */
    val BODY_PARTS = listOf(
        group("screen", "Windscreen", "stock" to "Stock", "low" to "Low", "tall" to "Tall", "framed" to "Framed", "none" to "None"),
        group("tail", "Tail", "stock" to "Stock", "fin" to "Fin", "twin" to "Twin fins", "wing" to "Wing", "boosters" to "Capacitors"),
        group("sides", "Sides", "stock" to "Stock", "intakes" to "Coolers", "blades" to "Blades", "tanks" to "Cells", "skirts" to "Skirts"),
        group("lines", "Light lines", "single" to "Single", "double" to "Double", "thick" to "Thick", "dashed" to "Dashed", "none" to "None"),
        group("wheel", "Wheels", "halo" to "Hubless holo", "disc" to "Holo disc", "ring" to "Hubless", "spoke" to "Spokes", "solid" to "Solid", "tri" to "Tri", "turbine" to "Rotor"),
        group("exhaust", "Emitters", "none" to "None", "twin" to "Light rails", "stack" to "Masts", "vents" to "Heat sinks"),
        group("livery", "Livery", "classic" to "Two-tone", "mono" to "Single", "inverse" to "Inverse", "stealth" to "Stealth", "bright" to "Bright"),
    )

    /** Cycle proportions. */
    val BODY_SLIDERS = listOf(SliderDef("len", "Length", 0.9, 1.15), SliderDef("wid", "Width", 0.88, 1.2), SliderDef("whl", "Wheel size", 0.85, 1.12))

    /** Rider armour and suit parts. */
    val RIDER_PARTS = listOf(
        group("visorShape", "Visor", "wide" to "Wide", "slit" to "Slit", "tee" to "T-visor", "eyes" to "Twin lens", "full" to "Full face"),
        group("shoulders", "Shoulders", "pads" to "Pads", "none" to "None", "spikes" to "Spikes", "heavy" to "Pauldrons", "fins" to "Fins"),
        group("back", "Back", "none" to "None", "pack" to "Power pack", "spines" to "Spines", "tanks" to "Cells", "antenna" to "Antenna"),
        group("chest", "Chest", "plate" to "Plate", "core" to "Core light", "vee" to "Chevron", "bare" to "Bare"),
        group("arms", "Arms", "guards" to "Guards", "bare" to "Bare", "gauntlets" to "Gauntlets"),
        group("legs", "Legs", "guards" to "Guards", "bare" to "Bare", "heavy" to "Heavy"),
        group("lights", "Suit lights", "none" to "None", "lines" to "Lines", "dots" to "Nodes"),
    )

    /** Rider proportions. */
    val RIDER_SLIDERS = listOf(SliderDef("height", "Height", 0.92, 1.1), SliderDef("bulk", "Bulk", 0.85, 1.2))

    /**
     * Colour channels, key to label. The rider has no colours of its own: it always wears the
     * cycle's primary, secondary and light colours.
     */
    val COLOURS = linkedMapOf(
        "body" to "Primary colour", "body2" to "Secondary colour", "trail" to "Wake",
        "glow" to "Light lines", "wheelGlow" to "Wheel light", "frame" to "Frame",
    )

    /** Colours that always have a value (the others may be Auto). */
    val REQUIRED_COLOURS = mapOf("trail" to "arc", "body" to "graphite")

    /** Helmets. */
    val HELMETS = listOf(
        Unlockable("dome", "Dome"), Unlockable("visor", "Fin Visor"), Unlockable("crest", "Crest", 300),
        Unlockable("hood", "Hood", 300), Unlockable("horns", "Twin Spines", 500), Unlockable("halo", "Halo", reward = "arena2"),
        Unlockable("blade", "Blade"), Unlockable("jaw", "Heavy Jaw"), Unlockable("wings", "Side Fins"),
        Unlockable("aerial", "Aerial"), Unlockable("sensor", "Sensor"),
    )

    /** Wake styles. */
    val TRAIL_STYLES = listOf(
        Unlockable("ribbon", "Ribbon"), Unlockable("twin", "Twin Strand", 350),
        Unlockable("lattice", "Lattice", 500), Unlockable("ember", "Ember", reward = "race2"),
    )

    /** Emblems shown beside a rider's name. */
    val EMBLEMS = listOf("◆", "✦", "▲", "●", "✚", "☾", "⚡", "✿", "♠", "★", "⬢", "✶")

    /** Keys that describe the cycle (stored in the save's "cycle" object). */
    val CYCLE_KEYS: List<String> = listOf("chassis", "trailStyle") + COLOURS.keys + BODY_PARTS.map { it.key } + BODY_SLIDERS.map { it.key }

    /** Keys that describe the rider (stored in the save's "rider" object). */
    val RIDER_KEYS: List<String> = listOf("helmet", "emblem") + RIDER_PARTS.map { it.key } + RIDER_SLIDERS.map { it.key }

    /** Every option group by key. */
    val GROUPS: Map<String, OptionGroup> = (BODY_PARTS + RIDER_PARTS).associateBy { it.key }

    /** Every slider by key. */
    val SLIDERS: Map<String, SliderDef> = (BODY_SLIDERS + RIDER_SLIDERS).associateBy { it.key }
}

/**
 * A complete, valid design. Make one with [Design.normalize] or [Design.fromJson]; change one
 * with [with], which returns a new design and never breaks the rules.
 *
 * Values are kept in a map so the garage and the JSON code can treat every field the same way;
 * the typed properties below are what the rest of the game reads.
 */
class Design private constructor(private val v: Map<String, Any?>) {
    /** The chassis id ("dart", "skiff", ...). */
    val chassis: String get() = v["chassis"] as String
    /** The wake style id. */
    val trailStyle: String get() = v["trailStyle"] as String
    /** The helmet id. */
    val helmet: String get() = v["helmet"] as String
    /** The emblem shown beside the rider's name. */
    val emblem: String get() = v["emblem"] as String
    /** Primary colour: the cycle's body and the rider's armour and helmet. */
    val body: String get() = v["body"] as String
    /** Secondary colour (null = Auto: the light colour). */
    val body2: String? get() = v["body2"] as String?
    /** Wake colour, which is also the default light colour. */
    val trail: String get() = v["trail"] as String
    /** Light-line colour (null = Auto: the wake colour). */
    val glow: String? get() = v["glow"] as String?
    /** Wheel light colour (null = Auto: the light-line colour). */
    val wheelGlow: String? get() = v["wheelGlow"] as String?
    /** Frame colour for footrests and fittings (null = Auto: gunmetal). */
    val frame: String? get() = v["frame"] as String?

    /** The chosen option in group [key] (see [DesignSchema.GROUPS]), such as part("nose"). */
    fun part(key: String): String = v[key] as String

    /** The value of slider [key] (see [DesignSchema.SLIDERS]), such as slider("len"). */
    fun slider(key: String): Double = v[key] as Double

    /** Any field by key, as stored. */
    operator fun get(key: String): Any? = v[key]

    /** A copy with [key] set to [value], cleaned up by [normalize]. */
    fun with(key: String, value: Any?): Design = normalize(v + (key to value))

    /** A copy with several fields changed at once. */
    fun with(changes: Map<String, Any?>): Design = normalize(v + changes)

    /** The design as a flat JSON object (see the file comment for the format). */
    fun toJson(): JsonObject = JsonObject(v.mapValues { (_, x) ->
        when (x) { null -> JsonNull; is String -> JsonPrimitive(x); is Double -> JsonPrimitive(x); is Boolean -> JsonPrimitive(x); else -> JsonPrimitive(x.toString()) }
    })

    /** The cycle half of the design (see [DesignSchema.CYCLE_KEYS]). */
    fun cyclePart(): Map<String, Any?> = DesignSchema.CYCLE_KEYS.associateWith { v[it] }

    /** The rider half of the design (see [DesignSchema.RIDER_KEYS]). */
    fun riderPart(): Map<String, Any?> = DesignSchema.RIDER_KEYS.associateWith { v[it] }

    override fun equals(other: Any?): Boolean = other is Design && other.v == v
    override fun hashCode(): Int = v.hashCode()
    override fun toString(): String = toJson().toString()

    companion object {
        /** The stock design: a black Dart with an Arc wake. */
        val DEFAULT: Design = normalize(emptyMap())

        /**
         * Turns any map of fields into a complete, valid design. Unknown chassis, parts, helmets
         * and colours fall back to the defaults, sliders are clamped to their range and rounded
         * to two decimals, very dark custom wakes are brightened, and an animated paint can't be
         * a body colour.
         */
        fun normalize(src: Map<String, Any?>): Design {
            val out = LinkedHashMap<String, Any?>()
            fun pick(value: Any?, ids: List<String>, def: String): String = (value as? String)?.takeIf { it in ids } ?: def
            fun colour(value: Any?, def: String?): String? {
                val s = value as? String ?: return def
                return if (Paints.isHex(s)) s.lowercase() else if (Paints.ALL.any { it.id == s }) s else def
            }
            out["chassis"] = pick(src["chassis"], Cycles.ALL.map { it.id }, "dart")
            out["trailStyle"] = pick(src["trailStyle"], DesignSchema.TRAIL_STYLES.map { it.id }, "ribbon")
            out["helmet"] = pick(src["helmet"], DesignSchema.HELMETS.map { it.id }, "dome")
            out["emblem"] = pick(src["emblem"], DesignSchema.EMBLEMS, "◆")
            for (k in DesignSchema.COLOURS.keys) out[k] = colour(src[k], DesignSchema.REQUIRED_COLOURS[k])
            val trail = out["trail"] as String
            if (Paints.isHex(trail)) out["trail"] = Paints.brighten(trail)
            if (Paints.byId(out["body"] as String).special != null) out["body"] = "graphite"
            for (g in DesignSchema.BODY_PARTS + DesignSchema.RIDER_PARTS) out[g.key] = pick(src[g.key], g.options.map { it.id }, g.default)
            // old saves had a "build" of slim/standard/broad instead of the bulk slider
            val legacyBulk = when (src["build"]) { "slim" -> 0.9; "broad" -> 1.14; else -> 1.0 }
            for (s in DesignSchema.BODY_SLIDERS + DesignSchema.RIDER_SLIDERS) {
                val raw = (src[s.key] as? Number)?.toDouble()?.takeIf { it.isFinite() } ?: if (s.key == "bulk") legacyBulk else 1.0
                out[s.key] = (raw.coerceIn(s.min, s.max) * 100).roundToLong() / 100.0
            }
            return Design(out)
        }

        /** A design from a JSON object (anything else gives the default design). */
        fun fromJson(e: JsonElement?): Design = normalize(jsonToMap(e as? JsonObject ?: JsonObject(emptyMap())))

        /** A flat JSON object as plain Kotlin values: strings, numbers, booleans and nulls. */
        fun jsonToMap(o: JsonObject): Map<String, Any?> = o.mapValues { (_, x) ->
            when {
                x is JsonNull -> null
                x is JsonPrimitive && x.isString -> x.content
                x is JsonPrimitive -> x.booleanOrNull ?: x.doubleOrNull
                else -> null
            }
        }
    }
}
