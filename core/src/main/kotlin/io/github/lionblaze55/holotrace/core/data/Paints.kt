/*
 * Paints: every colour a player can pick for a cycle, its wake and its lights.
 *
 * A colour in a design is either the id of one of these paints ("arc", "flare" ...) or any custom
 * colour written as "#rrggbb". Every paint is free to use.
 */
package io.github.lionblaze55.holotrace.core.data

/**
 * One paint.
 * @property hex the colour as "#rrggbb".
 * @property bodyOnly a dark or neutral body paint: it can't be used for lights or the wake.
 * @property special an animated wake: "prism" cycles through hues, "solar" pulses gold.
 * @property custom true for a "#rrggbb" colour the player mixed themselves.
 */
data class Paint(
    val id: String,
    val name: String,
    val hex: String,
    val bodyOnly: Boolean = false,
    val special: String? = null,
    val custom: Boolean = false,
) {
    /** The colour as 0xRRGGBB. */
    val rgb: Int get() = hex.substring(1).toInt(16)
}

/** The paint list and colour helpers. */
object Paints {
    /** Every paint, in the order the garage shows them. */
    val ALL: List<Paint> = listOf(
        Paint("arc", "Arc", "#31d8ff"),
        Paint("cobalt", "Cobalt", "#2f7bff"),
        Paint("flare", "Flare", "#ff6a13"),
        Paint("frost", "Frost", "#eef6ff"),
        Paint("amber", "Amber", "#ffb347"),
        Paint("teal", "Teal", "#2fe0d0"),
        Paint("coral", "Coral", "#ff6b6b"),
        Paint("violet", "Violet", "#b38cff"),
        Paint("lime", "Lime", "#c6ff4a"),
        Paint("azure", "Azure", "#5ab8ff"),
        Paint("rose", "Rose", "#ff5fa2"),
        Paint("mint", "Mint", "#5effc1"),
        Paint("gold", "Gold", "#ffd24a"),
        Paint("ivory", "Ivory", "#fff1cf"),
        Paint("crimson", "Crimson", "#ff2d4b"),
        Paint("ice", "Glacier", "#bfe8ff"),
        Paint("tangerine", "Tangerine", "#ff8a1f"),
        Paint("orchid", "Orchid", "#e07bff"),
        Paint("jade", "Jade", "#22c38e"),
        Paint("obsidian", "Obsidian", "#5b5f7a", bodyOnly = true),
        Paint("chalk", "Chalk", "#e9e6df", bodyOnly = true),
        Paint("graphite", "Graphite", "#2a2d3a", bodyOnly = true),
        Paint("jet", "Jet", "#10131b", bodyOnly = true),
        Paint("navy", "Navy", "#16284f", bodyOnly = true),
        Paint("steel", "Steel", "#8d9db3", bodyOnly = true),
        Paint("pearl", "Pearl", "#dfe9f5", bodyOnly = true),
        Paint("sand", "Sand", "#c9a978", bodyOnly = true),
        Paint("oxide", "Oxide", "#a2452c", bodyOnly = true),
        Paint("prism", "Prism", "#ffffff", special = "prism"),
        Paint("solar", "Solar", "#ffcf6e", special = "solar"),
    )

    private val HEX = Regex("^#[0-9a-fA-F]{6}$")

    /** True if [s] is a custom colour like "#33bbff". */
    fun isHex(s: String?): Boolean = s != null && HEX.matches(s)

    /** The paint for [id]. A "#rrggbb" value becomes a custom paint; anything unknown becomes Arc. */
    fun byId(id: String?): Paint {
        if (id != null && isHex(id)) return Paint(id.lowercase(), "Custom", id.lowercase(), custom = true)
        return ALL.firstOrNull { it.id == id } ?: ALL[0]
    }

    /** The colour of [id] as 0xRRGGBB. */
    fun rgb(id: String?): Int = byId(id).rgb

    /**
     * A wake has to stay visible to the other riders, so a very dark custom wake colour is lifted
     * until its brightest channel reaches 150 of 255.
     */
    fun brighten(hex: String): String {
        val c = intArrayOf(hex.substring(1, 3).toInt(16), hex.substring(3, 5).toInt(16), hex.substring(5, 7).toInt(16))
        val m = c.max()
        if (m >= 150) return hex
        val k = 150.0 / maxOf(m, 1)
        val add = if (m < 20) 110 else 0
        return "#" + c.joinToString("") { minOf(255, Math.round(it * k + add).toInt()).toString(16).padStart(2, '0') }
    }
}
