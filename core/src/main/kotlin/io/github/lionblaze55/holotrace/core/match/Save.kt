/*
 * The player's saved progress and settings, and how they're stored as JSON.
 *
 * Everything is immutable: change something with copy() and hand the new value to the app's
 * save store, which writes it to disk. Reading is forgiving: missing or broken fields take their
 * defaults, so an old or hand-edited save always loads.
 */
package io.github.lionblaze55.holotrace.core.match

import io.github.lionblaze55.holotrace.core.data.Cycles
import io.github.lionblaze55.holotrace.core.data.Design
import io.github.lionblaze55.holotrace.core.data.DesignSchema
import io.github.lionblaze55.holotrace.core.data.Paints
import io.github.lionblaze55.holotrace.core.data.Tune
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put
import kotlin.random.Random

/**
 * Player settings.
 * @property control steering: "drag" (touch wheel), "stick" (joystick), "tilt" or "buttons".
 * @property speed "auto" (always flat out, hold to brake), "manual" (hold to accelerate) or "throttle".
 * @property quality graphics: "low", "med" or "high".
 * @property camDist chase camera distance multiplier.
 * @property autoUpdate check GitHub for a new version at start (at most every few hours).
 */
data class Settings(
    val control: String = "drag", val speed: String = "auto", val steerSens: Double = 1.0, val btnScale: Double = 1.0, val mirror: Boolean = false,
    val tiltSens: Double = 1.0, val tiltInvert: Boolean = false, val swipeTurn: Boolean = true, val campPickups: Boolean = true, val haptics: Boolean = true,
    val music: Double = 0.5, val sfx: Double = 0.8, val engine: Double = 0.4, val quality: String = "med", val showFps: Boolean = false,
    val camDist: Double = 1.0, val nameTags: Boolean = true, val autoUpdate: Boolean = true,
    val turnUrl: String = "", val turnUser: String = "", val turnPass: String = "",
)

/** A design kept in the garage's list, under a name. */
data class SavedDesign(val name: String, val design: Design)

/** What the player owns. */
data class Owned(val chassis: Set<String>, val helmets: Set<String>, val styles: Set<String>, val colours: Set<String>)

/** Lifetime numbers shown on the menu. */
data class Stats(val matches: Int = 0, val wins: Int = 0, val shatters: Int = 0)

/**
 * The whole save.
 * @property campaign best place in each cleared event, by mode ("arena"/"race") then event id.
 * @property rewards campaign tier rewards already given (see Campaign.REWARD_TEXT).
 */
data class SaveData(
    val name: String,
    val design: Design,
    val tune: Tune = Tune(),
    val credits: Int = 300,
    val owned: Owned = defaultOwned(),
    val designs: List<SavedDesign> = emptyList(),
    val campaign: Map<String, Map<String, Int>> = mapOf("arena" to emptyMap(), "race" to emptyMap()),
    val rewards: Set<String> = emptySet(),
    val settings: Settings = Settings(),
    val stats: Stats = Stats(),
) {
    /** True if [paint] can be used: free, bought, or unlocked by a campaign reward. */
    fun ownsColour(paint: String): Boolean = Paints.isHex(paint) || paint in owned.colours || Paints.byId(paint).reward?.let { it in rewards } == true
    fun ownsChassis(id: String): Boolean = id in owned.chassis || Cycles.ALL.firstOrNull { it.id == id }?.reward?.let { it in rewards } == true
    fun ownsHelmet(id: String): Boolean = id in owned.helmets || DesignSchema.HELMETS.firstOrNull { it.id == id }?.reward?.let { it in rewards } == true
    fun ownsStyle(id: String): Boolean = id in owned.styles || DesignSchema.TRAIL_STYLES.firstOrNull { it.id == id }?.reward?.let { it in rewards } == true

    /** Whether campaign event [id] in [mode] has been cleared. */
    fun cleared(mode: String, id: String): Boolean = campaign[mode]?.containsKey(id) == true

    fun toJson(): JsonObject = buildJsonObject {
        put("v", 5)
        put("name", name)
        put("design", design.toJson())
        put("tune", buildJsonObject { put("engine", tune.engine); put("gyro", tune.gyro); put("struts", tune.struts); put("cap", tune.cap) })
        put("credits", credits)
        put("owned", buildJsonObject {
            put("chassis", JsonArray(owned.chassis.map { JsonPrimitive(it) })); put("helmets", JsonArray(owned.helmets.map { JsonPrimitive(it) }))
            put("styles", JsonArray(owned.styles.map { JsonPrimitive(it) })); put("colours", JsonArray(owned.colours.map { JsonPrimitive(it) }))
        })
        put("designs", JsonArray(designs.map { buildJsonObject { put("name", it.name); put("design", it.design.toJson()) } }))
        put("campaign", JsonObject(campaign.mapValues { (_, m) -> JsonObject(m.mapValues { JsonPrimitive(it.value) }) }))
        put("rewards", JsonArray(rewards.map { JsonPrimitive(it) }))
        put("settings", settingsJson(settings))
        put("stats", buildJsonObject { put("matches", stats.matches); put("wins", stats.wins); put("shatters", stats.shatters) })
    }

    companion object {
        /** Everything with no price or reward is owned from the start. */
        fun defaultOwned() = Owned(
            chassis = Cycles.ALL.filter { it.price == 0 && it.reward == null }.map { it.id }.toSet(),
            helmets = DesignSchema.HELMETS.filter { it.price == 0 && it.reward == null }.map { it.id }.toSet(),
            styles = DesignSchema.TRAIL_STYLES.filter { it.price == 0 && it.reward == null }.map { it.id }.toSet(),
            colours = Paints.ALL.filter { it.price == 0 && it.reward == null }.map { it.id }.toSet(),
        )

        /** A fresh save with a random rider name and the stock black Dart. */
        fun fresh(rnd: Random = Random.Default): SaveData = SaveData(
            name = "Rider" + rnd.nextInt(100, 1000),
            design = Design.normalize(mapOf("chassis" to "dart", "body" to "jet", "body2" to "pearl", "trail" to "arc", "trailStyle" to "ribbon",
                "helmet" to "visor", "emblem" to "◆", "lights" to "lines", "chest" to "core", "visorShape" to "slit")),
        )

        private fun JsonObject.str(k: String) = (this[k] as? JsonPrimitive)?.takeIf { it.isString }?.content
        private fun JsonObject.int(k: String) = (this[k] as? JsonPrimitive)?.intOrNull
        private fun JsonObject.dbl(k: String) = (this[k] as? JsonPrimitive)?.doubleOrNull
        private fun JsonObject.bool(k: String) = (this[k] as? JsonPrimitive)?.booleanOrNull
        private fun JsonObject.strings(k: String): Set<String> = (this[k] as? JsonArray)?.mapNotNull { (it as? JsonPrimitive)?.content }?.toSet() ?: emptySet()

        private fun settingsJson(s: Settings) = buildJsonObject {
            put("control", s.control); put("speed", s.speed); put("steerSens", s.steerSens); put("btnScale", s.btnScale); put("mirror", s.mirror)
            put("tiltSens", s.tiltSens); put("tiltInvert", s.tiltInvert); put("swipeTurn", s.swipeTurn); put("campPickups", s.campPickups); put("haptics", s.haptics)
            put("music", s.music); put("sfx", s.sfx); put("engine", s.engine); put("quality", s.quality); put("showFps", s.showFps)
            put("camDist", s.camDist); put("nameTags", s.nameTags); put("autoUpdate", s.autoUpdate)
            put("turnUrl", s.turnUrl); put("turnUser", s.turnUser); put("turnPass", s.turnPass)
        }

        private fun settingsFrom(o: JsonObject?): Settings {
            val d = Settings(); if (o == null) return d
            fun pick(k: String, ok: List<String>, def: String) = o.str(k)?.takeIf { it in ok } ?: def
            return Settings(
                control = pick("control", listOf("drag", "stick", "tilt", "buttons"), d.control), speed = pick("speed", listOf("auto", "manual", "throttle"), d.speed),
                steerSens = (o.dbl("steerSens") ?: d.steerSens).coerceIn(0.4, 2.0), btnScale = (o.dbl("btnScale") ?: d.btnScale).coerceIn(0.7, 1.4), mirror = o.bool("mirror") ?: d.mirror,
                tiltSens = (o.dbl("tiltSens") ?: d.tiltSens).coerceIn(0.4, 2.5), tiltInvert = o.bool("tiltInvert") ?: d.tiltInvert, swipeTurn = o.bool("swipeTurn") ?: d.swipeTurn,
                campPickups = o.bool("campPickups") ?: d.campPickups, haptics = o.bool("haptics") ?: d.haptics,
                music = (o.dbl("music") ?: d.music).coerceIn(0.0, 1.0), sfx = (o.dbl("sfx") ?: d.sfx).coerceIn(0.0, 1.0), engine = (o.dbl("engine") ?: d.engine).coerceIn(0.0, 1.0),
                quality = pick("quality", listOf("low", "med", "high"), d.quality), showFps = o.bool("showFps") ?: d.showFps,
                camDist = (o.dbl("camDist") ?: d.camDist).coerceIn(0.7, 1.6), nameTags = o.bool("nameTags") ?: d.nameTags, autoUpdate = o.bool("autoUpdate") ?: d.autoUpdate,
                turnUrl = o.str("turnUrl") ?: "", turnUser = o.str("turnUser") ?: "", turnPass = o.str("turnPass") ?: "",
            )
        }

        /** Reads a save written by [toJson] (or anything close to it). Never throws. */
        fun fromJson(text: String?): SaveData {
            val o = try { text?.let { Json.parseToJsonElement(it).jsonObject } } catch (e: Exception) { null } ?: return fresh()
            val f = fresh()
            val t = o["tune"] as? JsonObject
            fun lvl(k: String) = (t?.int(k) ?: 0).coerceIn(0, 3)
            val ow = o["owned"] as? JsonObject
            val base = defaultOwned()
            return SaveData(
                name = o.str("name")?.take(16)?.ifBlank { null } ?: f.name,
                design = (o["design"] as? JsonObject)?.let { Design.fromJson(it) } ?: f.design,
                tune = Tune(lvl("engine"), lvl("gyro"), lvl("struts"), lvl("cap")),
                credits = (o.int("credits") ?: 300).coerceAtLeast(0),
                owned = Owned(base.chassis + (ow?.strings("chassis") ?: emptySet()), base.helmets + (ow?.strings("helmets") ?: emptySet()),
                    base.styles + (ow?.strings("styles") ?: emptySet()), base.colours + (ow?.strings("colours") ?: emptySet())),
                designs = (o["designs"] as? JsonArray)?.mapNotNull { e -> (e as? JsonObject)?.let { SavedDesign(it.str("name") ?: "Design", Design.fromJson(it["design"])) } } ?: emptyList(),
                campaign = listOf("arena", "race").associateWith { m -> ((o["campaign"] as? JsonObject)?.get(m) as? JsonObject)?.mapNotNull { (k, v) -> (v as? JsonPrimitive)?.intOrNull?.let { k to it } }?.toMap() ?: emptyMap() },
                rewards = o.strings("rewards"),
                settings = settingsFrom(o["settings"] as? JsonObject),
                stats = (o["stats"] as? JsonObject).let { s -> Stats(s?.int("matches") ?: 0, s?.int("wins") ?: 0, s?.int("shatters") ?: 0) },
            )
        }

    }
}
