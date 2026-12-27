/*
 * The player's saved progress and settings, and how they're stored as JSON.
 *
 * Everything is immutable: change something with copy() and hand the new value to the app's
 * save store, which writes it to disk. Reading is forgiving: missing or broken fields take their
 * defaults, so an old or hand-edited save always loads.
 */
package io.github.lionblaze55.holotrace.core.match

import io.github.lionblaze55.holotrace.core.data.Design
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put
import kotlin.random.Random

/**
 * Player settings.
 * @property control steering: "stick" (joystick), "drag" (touch wheel) or "tilt".
 * @property volume the master volume, over the music, effects and motor levels.
 * @property quality graphics: "low", "med" or "high".
 * @property camDist chase camera distance multiplier.
 * @property menuScale how big menus and text are, on a computer; 1 is the usual size.
 * @property autoUpdate check GitHub for a new version at start (at most every few hours).
 * @property shakeJump a quick shake of the phone jumps, whatever the controls.
 * @property highFps run at the screen's highest refresh rate (90, 120, 144 Hz...) instead of 60.
 * @property tiltInvert swaps tilt steering's direction. Saved as "tiltFlip": the old "tiltInvert"
 *   was set by players working round tilt being backwards (fixed in 2.8.3), so it's left behind.
 * @property binds changed keys and buttons: device, then action, then codes (see core/input/Binds.kt).
 *   A device that isn't in it uses its defaults.
 */
data class Settings(
    val control: String = "stick", val steerSens: Double = 1.0, val btnScale: Double = 1.0, val mirror: Boolean = false,
    val tiltSens: Double = 1.0, val tiltInvert: Boolean = false, val swipeTurn: Boolean = true, val shakeJump: Boolean = false,
    val campPickups: Boolean = true, val haptics: Boolean = true,
    val volume: Double = 1.0, val music: Double = 0.5, val sfx: Double = 0.8, val engine: Double = 0.4, val quality: String = "med", val showFps: Boolean = false, val highFps: Boolean = true,
    val camDist: Double = 1.0, val menuScale: Double = 1.0, val nameTags: Boolean = true, val autoUpdate: Boolean = true,
    val binds: Map<String, Map<String, List<Int>>> = emptyMap(),
)

/** A design kept in the garage's list, under a name. */
data class SavedDesign(val name: String, val design: Design)

/** Lifetime numbers shown on the menu. */
data class Stats(val matches: Int = 0, val wins: Int = 0, val shatters: Int = 0)

/**
 * The whole save.
 * @property campaign best place in each cleared event, by mode ("arena"/"race") then event id.
 * @property updateCheck when GitHub was last asked for a newer version (epoch ms), 0 if never.
 */
data class SaveData(
    val name: String,
    val design: Design,
    val designs: List<SavedDesign> = emptyList(),
    val campaign: Map<String, Map<String, Int>> = mapOf("arena" to emptyMap(), "race" to emptyMap()),
    val settings: Settings = Settings(),
    val stats: Stats = Stats(),
    val updateCheck: Long = 0,
) {
    /** Whether campaign event [id] in [mode] has been cleared. */
    fun cleared(mode: String, id: String): Boolean = campaign[mode]?.containsKey(id) == true

    fun toJson(): JsonObject = buildJsonObject {
        put("v", 6)
        put("name", name)
        put("design", design.toJson())
        put("designs", JsonArray(designs.map { buildJsonObject { put("name", it.name); put("design", it.design.toJson()) } }))
        put("campaign", JsonObject(campaign.mapValues { (_, m) -> JsonObject(m.mapValues { JsonPrimitive(it.value) }) }))
        put("settings", settingsJson(settings))
        put("stats", buildJsonObject { put("matches", stats.matches); put("wins", stats.wins); put("shatters", stats.shatters) })
        put("updateCheck", updateCheck)
    }

    companion object {
        /** A fresh save: the stock black Dart and no rider name yet. The main menu asks for one while it's blank. */
        fun fresh(): SaveData = SaveData(
            name = "",
            design = Design.normalize(mapOf("chassis" to "dart", "body" to "jet", "body2" to "pearl", "trail" to "arc", "trailStyle" to "ribbon",
                "helmet" to "visor", "emblem" to "◆", "lights" to "lines", "chest" to "core", "visorShape" to "slit")),
        )

        /** A name to offer a new player, like "Rider494". */
        fun suggestedName(rnd: Random = Random.Default) = "Rider" + rnd.nextInt(100, 1000)

        private fun JsonObject.str(k: String) = (this[k] as? JsonPrimitive)?.takeIf { it.isString }?.content
        private fun JsonObject.int(k: String) = (this[k] as? JsonPrimitive)?.intOrNull
        private fun JsonObject.dbl(k: String) = (this[k] as? JsonPrimitive)?.doubleOrNull
        private fun JsonObject.bool(k: String) = (this[k] as? JsonPrimitive)?.booleanOrNull

        private fun settingsJson(s: Settings) = buildJsonObject {
            put("control", s.control); put("steerSens", s.steerSens); put("btnScale", s.btnScale); put("mirror", s.mirror)
            put("tiltSens", s.tiltSens); put("tiltFlip", s.tiltInvert); put("swipeTurn", s.swipeTurn)
            put("shakeJump", s.shakeJump); put("campPickups", s.campPickups); put("haptics", s.haptics)
            put("volume", s.volume); put("music", s.music); put("sfx", s.sfx); put("engine", s.engine)
            put("quality", s.quality); put("showFps", s.showFps); put("highFps", s.highFps)
            put("camDist", s.camDist); put("menuScale", s.menuScale); put("nameTags", s.nameTags)
            put("autoUpdate", s.autoUpdate)
            put("binds", JsonObject(s.binds.mapValues { (_, acts) -> JsonObject(acts.mapValues { (_, codes) -> JsonArray(codes.map { JsonPrimitive(it) }) }) }))
        }

        private fun settingsFrom(o: JsonObject?): Settings {
            val d = Settings(); if (o == null) return d
            fun pick(k: String, ok: List<String>, def: String) = o.str(k)?.takeIf { it in ok } ?: def
            return Settings(
                control = pick("control", listOf("stick", "drag", "tilt"), d.control),
                steerSens = (o.dbl("steerSens") ?: d.steerSens).coerceIn(0.4, 2.0),
                btnScale = (o.dbl("btnScale") ?: d.btnScale).coerceIn(0.7, 1.4), mirror = o.bool("mirror") ?: d.mirror,
                tiltSens = (o.dbl("tiltSens") ?: d.tiltSens).coerceIn(0.4, 2.5), tiltInvert = o.bool("tiltFlip") ?: d.tiltInvert,
                swipeTurn = o.bool("swipeTurn") ?: d.swipeTurn, shakeJump = o.bool("shakeJump") ?: d.shakeJump,
                campPickups = o.bool("campPickups") ?: d.campPickups, haptics = o.bool("haptics") ?: d.haptics,
                volume = (o.dbl("volume") ?: d.volume).coerceIn(0.0, 1.0),
                music = (o.dbl("music") ?: d.music).coerceIn(0.0, 1.0), sfx = (o.dbl("sfx") ?: d.sfx).coerceIn(0.0, 1.0), engine = (o.dbl("engine") ?: d.engine).coerceIn(0.0, 1.0),
                quality = pick("quality", listOf("low", "med", "high"), d.quality), showFps = o.bool("showFps") ?: d.showFps, highFps = o.bool("highFps") ?: d.highFps,
                camDist = (o.dbl("camDist") ?: d.camDist).coerceIn(0.7, 1.6),
                menuScale = (o.dbl("menuScale") ?: d.menuScale).coerceIn(0.7, 1.6), nameTags = o.bool("nameTags") ?: d.nameTags,
                autoUpdate = o.bool("autoUpdate") ?: d.autoUpdate,
                binds = bindsFrom(o["binds"]),
            )
        }

        private fun bindsFrom(e: JsonElement?): Map<String, Map<String, List<Int>>> = (e as? JsonObject).orEmpty().mapValues { (_, acts) ->
            (acts as? JsonObject).orEmpty().mapValues { (_, codes) -> (codes as? JsonArray).orEmpty().mapNotNull { (it as? JsonPrimitive)?.intOrNull } }
        }

        /** Reads a save written by [toJson] (or anything close to it; older saves' credits and unlocks are ignored). Never throws. */
        fun fromJson(text: String?): SaveData {
            val o = try { text?.let { Json.parseToJsonElement(it).jsonObject } } catch (e: Exception) { null } ?: return fresh()
            val f = fresh()
            return SaveData(
                name = o.str("name")?.take(16)?.ifBlank { null } ?: f.name,
                design = (o["design"] as? JsonObject)?.let { Design.fromJson(it) } ?: f.design,
                designs = (o["designs"] as? JsonArray)?.mapNotNull { e ->
                    (e as? JsonObject)?.let { SavedDesign(it.str("name") ?: "Design", Design.fromJson(it["design"])) }
                } ?: emptyList(),
                campaign = listOf("arena", "race").associateWith { m ->
                    ((o["campaign"] as? JsonObject)?.get(m) as? JsonObject)
                        ?.mapNotNull { (k, v) -> (v as? JsonPrimitive)?.intOrNull?.let { k to it } }?.toMap() ?: emptyMap()
                },
                settings = settingsFrom(o["settings"] as? JsonObject),
                stats = (o["stats"] as? JsonObject).let { s -> Stats(s?.int("matches") ?: 0, s?.int("wins") ?: 0, s?.int("shatters") ?: 0) },
                updateCheck = (o["updateCheck"] as? JsonPrimitive)?.longOrNull ?: 0,
            )
        }

    }
}
