/*
 * The garage: choose and buy a chassis, shape the body, paint it, dress the rider, tune it, and
 * keep or share designs. The cycle turns on the pedestal to the left as you change it.
 */
package io.github.lionblaze55.holotrace.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.lionblaze55.holotrace.core.data.Cycles
import io.github.lionblaze55.holotrace.core.data.Design
import io.github.lionblaze55.holotrace.core.data.DesignSchema
import io.github.lionblaze55.holotrace.core.data.Paints
import io.github.lionblaze55.holotrace.core.data.Rules
import io.github.lionblaze55.holotrace.core.data.Tune
import io.github.lionblaze55.holotrace.core.match.SaveData
import io.github.lionblaze55.holotrace.core.match.SavedDesign
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlin.math.roundToInt
import kotlin.random.Random

private var garageTab = "cycle"

/**
 * A locked item being tried on: the design with it on, shown on the stand without being saved.
 * @property price credits to buy it (0 if it can't be bought).
 * @property reward the campaign tier that unlocks it instead, if any.
 * @property unlock adds it to what you own.
 */
private class TryOn(val design: Design, val label: String, val price: Int, val reward: String?, val unlock: (SaveData) -> SaveData)

/** "Clear the Circuit Decks", for the campaign tier with reward [id]. */
private fun rewardHint(id: String): String {
    for (mode in listOf("arena", "race")) {
        val c = io.github.lionblaze55.holotrace.core.data.Campaign.forMode(mode)
        c.tiers.firstOrNull { it.reward == id }?.let { return "Clear the ${it.name} in the ${c.name} to unlock it." }
    }
    return "A campaign reward."
}
/** Colours before each shuffle, so Undo can step back. */
private val shuffleUndo = ArrayList<Map<String, Any?>>()

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun GarageScreen(app: AppModel) {
    var tab by remember { mutableStateOf(garageTab) }
    var buying by remember { mutableStateOf<Triple<String, Int, () -> Unit>?>(null) }
    var picking by remember { mutableStateOf<String?>(null) }
    var trying by remember { mutableStateOf<TryOn?>(null) }
    val save = app.save
    val d = save.design
    /** What's on the stand: the design, or the one being tried on. */
    val shown = trying?.design ?: d
    // the stand shows what's being tried on; leaving the garage (or taking it off) puts yours back
    LaunchedEffect(trying) { val t = trying; app.engine.post { showroom(t?.design ?: app.save.design) } }
    DisposableEffect(Unit) { onDispose { app.engine.post { showroom(app.save.design) } } }
    fun set(k: String, v: Any?) { trying = null; app.designChanged(d.with(k, v)) }
    /** Puts a locked item on the stand to see it, with a way to buy it if it's for sale. */
    fun tryOn(k: String, v: Any?, label: String, price: Int, reward: String?, unlock: (SaveData) -> SaveData) {
        trying = TryOn((trying?.design ?: d).with(k, v), label, price, reward, unlock); app.audio.synth.sfx.click()
    }
    fun buy(label: String, price: Int, then: (SaveData) -> SaveData) {
        if (save.credits < price) { app.say("Not enough credits for $label"); app.audio.synth.sfx.deny(); return }
        buying = Triple(label, price) { app.store.update { then(it).copy(credits = it.credits - price) }; app.audio.synth.sfx.buy(); app.designChanged(app.save.design) }
    }
    ScreenFrame("Garage", { app.back() }, right = { Credits(save.credits) }) {
        Row(Modifier.fillMaxHeight()) {
            Spacer(Modifier.weight(0.9f))
            Panel(Modifier.weight(1.3f).fillMaxHeight()) {
                Tabs(listOf("cycle" to "Cycle", "body" to "Body", "paint" to "Paint", "rider" to "Rider", "tuning" to "Tuning", "designs" to "Designs"), tab) { tab = it; garageTab = it; app.audio.synth.sfx.click() }
                Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    when (tab) {
                        "cycle" -> {
                            for (wheels in listOf(2, 3)) {
                                Text(if (wheels == 2) "TWO-WHEEL" else "THREE-WHEEL", style = Holo.label)
                                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                    for (c in Cycles.ALL.filter { it.wheels == wheels }) {
                                        Column(Modifier.width(180.dp).background(Holo.panel2).border(if (d.chassis == c.id) 2.dp else 1.dp, if (d.chassis == c.id) Holo.cyan else Holo.line2)
                                            .clickable { set("chassis", c.id); app.audio.synth.sfx.click() }.padding(12.dp)) {
                                            Text(c.name.uppercase(), style = Holo.heading.copy(fontSize = 15.sp))
                                            Text(c.desc, style = Holo.hint)
                                            for ((l, v) in listOf("Speed" to c.speed, "Dexterity" to c.dex, "Armor" to c.armor)) {
                                                Row { Text(l, style = Holo.hint, modifier = Modifier.weight(1f)); Text("$v", style = Holo.hint.copy(color = Holo.text)) }
                                                Box(Modifier.fillMaxWidth().height(4.dp).background(Color(0x14FFFFFF))) { Box(Modifier.fillMaxWidth(v / 10f).height(4.dp).background(holoGradient)) }
                                            }
                                        }
                                    }
                                }
                            }
                            Text("Every cycle is yours to ride. Speed sets top speed and acceleration. Dexterity sets how tight you turn. Armor adds weight in a ram and lets you glance off walls at steeper angles and higher speeds; nothing survives hitting one head-on. Fine-tune any of them on the Tuning tab.", style = Holo.hint)
                        }
                        "body" -> {
                            Text("Body parts are cosmetic and free. They fit every cycle.", style = Holo.hint)
                            for (g in DesignSchema.BODY_PARTS) Choice(g.label, g.options.map { it.id to it.name }, d.part(g.key)) { v -> set(g.key, v); app.audio.synth.sfx.click() }
                            Text("PROPORTIONS", style = Holo.label)
                            for (sl in DesignSchema.BODY_SLIDERS) LabeledSlider(sl.label, d.slider(sl.key).toFloat(), sl.min.toFloat()..sl.max.toFloat(), "%.2f".format(d.slider(sl.key))) { v -> set(sl.key, v.toDouble()) }
                            HoloButton("Reset body to stock", small = true) { app.designChanged(d.with((DesignSchema.BODY_PARTS.map { it.key } + DesignSchema.BODY_SLIDERS.map { it.key }).associateWith { null })) }
                        }
                        "paint" -> {
                            Text("These colours are worn by the cycle and the rider together: the rider's armor and helmet take the primary colour, the plates on top take the secondary colour, and the suit lights and visor take the light colour.", style = Holo.hint)
                            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                HoloButton("Shuffle colours", small = true) {
                                    shuffleUndo += SHUFFLE_KEYS.associateWith { d[it] }; if (shuffleUndo.size > 30) shuffleUndo.removeAt(0)
                                    app.designChanged(d.with(randomColours())); app.audio.synth.sfx.click()
                                }
                                HoloButton("Undo", small = true, enabled = shuffleUndo.isNotEmpty()) { shuffleUndo.removeLastOrNull()?.let { app.designChanged(d.with(it)) } }
                            }
                            for ((key, label) in DesignSchema.COLOURS) PaintRow(app, shown, key, label, { k, v -> set(k, v) }, ::tryOn) { picking = key }
                            Text("WAKE STYLE", style = Holo.label)
                            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                for (st in DesignSchema.TRAIL_STYLES) {
                                    val owned = save.ownsStyle(st.id)
                                    HoloButton(st.name + if (owned) "" else " 🔒", small = true, primary = shown.trailStyle == st.id) {
                                        if (owned) set("trailStyle", st.id)
                                        else tryOn("trailStyle", st.id, "${st.name} wake", st.price, st.reward) { s -> s.copy(owned = s.owned.copy(styles = s.owned.styles + st.id)) }
                                    }
                                }
                            }
                        }
                        "rider" -> {
                            FieldLabel("Rider name")
                            TextBox(save.name, "Rider name", max = 14) { v -> app.store.update { it.copy(name = v.trim().ifBlank { "Rider" }) }; app.session?.myDesignChanged() }
                            Text("HELMET", style = Holo.label)
                            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                for (h in DesignSchema.HELMETS) {
                                    val owned = save.ownsHelmet(h.id)
                                    HoloButton(h.name + if (owned) "" else " 🔒", small = true, primary = shown.helmet == h.id) {
                                        if (owned) set("helmet", h.id)
                                        else tryOn("helmet", h.id, "${h.name} helmet", h.price, h.reward) { s -> s.copy(owned = s.owned.copy(helmets = s.owned.helmets + h.id)) }
                                    }
                                }
                            }
                            for (g in DesignSchema.RIDER_PARTS) Choice(g.label, g.options.map { it.id to it.name }, d.part(g.key)) { v -> set(g.key, v); app.audio.synth.sfx.click() }
                            Text("BUILD", style = Holo.label)
                            for (sl in DesignSchema.RIDER_SLIDERS) LabeledSlider(sl.label, d.slider(sl.key).toFloat(), sl.min.toFloat()..sl.max.toFloat(), "%.2f".format(d.slider(sl.key))) { v -> set(sl.key, v.toDouble()) }
                            Text("EMBLEM", style = Holo.label)
                            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) { for (e in DesignSchema.EMBLEMS) HoloButton(e, small = true, primary = d.emblem == e) { set("emblem", e) } }
                        }
                        "tuning" -> {
                            Text("Tuning is free and every setting is a tradeoff: nothing is just better. It applies in the campaign, quick play and any room that doesn't use stock cycles.", style = Holo.hint)
                            for (part in Tune.PARTS) {
                                val lv = save.tune[part.id]
                                Column(Modifier.fillMaxWidth().background(Holo.panel2).padding(horizontal = 12.dp, vertical = 8.dp)) {
                                    LabeledSlider(part.name, lv.toFloat(), Tune.MIN.toFloat()..Tune.MAX.toFloat(), if (lv == 0) "Balanced" else if (lv > 0) "+$lv" else "$lv", steps = Tune.MAX - Tune.MIN - 1) { v ->
                                        val n = v.roundToInt()
                                        if (n != lv) { app.store.update { it.copy(tune = it.tune.with(part.id, n)) }; app.audio.synth.sfx.click(); app.session?.myDesignChanged() }
                                    }
                                    Row { Text("◂ " + part.low, style = Holo.hint, modifier = Modifier.weight(1f)); Text(part.high + " ▸", style = Holo.hint) }
                                }
                            }
                            TuneSheet(d.chassis, save.tune)
                            HoloButton("Reset tuning", small = true, enabled = save.tune != Tune()) { app.store.update { it.copy(tune = Tune()) }; app.session?.myDesignChanged() }
                        }
                        else -> Designs(app, d, save)
                    }
                }
            }
        }
    }
    trying?.let { t ->
        // a bar over the stand: what's on, how to get it, and taking it off again
        Box(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing).padding(16.dp), contentAlignment = Alignment.BottomStart) {
            Panel(Modifier.widthIn(max = 380.dp)) {
                Text("TRYING ON", style = Holo.label)
                Text(t.label.uppercase(), style = Holo.heading.copy(fontSize = 17.sp))
                Text(if (t.reward != null) rewardHint(t.reward) else "◈ ${t.price} to keep it. You have ◈ ${save.credits}.", style = Holo.hint)
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    HoloButton("Take it off", Modifier.weight(1f), small = true) { trying = null }
                    if (t.reward == null && t.price > 0) HoloButton("Buy ◈ ${t.price}", Modifier.weight(1f), small = true, primary = true, enabled = save.credits >= t.price) {
                        app.store.update { t.unlock(it).copy(credits = it.credits - t.price, design = t.design) }
                        app.audio.synth.sfx.buy(); trying = null; app.designChanged(app.save.design)
                    }
                }
            }
        }
    }
    buying?.let { (label, price, ok) ->
        Modal({ buying = null }) {
            Text("Buy $label for ◈ $price?", style = Holo.heading.copy(fontSize = 18.sp))
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) { HoloButton("Cancel", Modifier.weight(1f)) { buying = null }; HoloButton("Buy", Modifier.weight(1f), primary = true) { ok(); buying = null } }
        }
    }
    picking?.let { key -> ColourPicker(d[key] as? String) { hex -> picking = null; if (hex != null) app.designChanged(d.with(key, hex)) } }
}

private val SHUFFLE_KEYS = listOf("body", "body2", "trail", "glow", "wheelGlow")
private val LIGHT_KEYS = setOf("trail", "glow", "wheelGlow")

/** One colour slot's swatches: Auto (where allowed), every paint, and a custom colour. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun PaintRow(
    app: AppModel, d: Design, key: String, label: String, set: (String, Any?) -> Unit,
    tryOn: (String, Any?, String, Int, String?, (SaveData) -> SaveData) -> Unit, custom: () -> Unit,
) {
    val save = app.save
    val cur = d[key] as? String
    Text(label.uppercase(), style = Holo.label)
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        if (key !in DesignSchema.REQUIRED_COLOURS) Swatch(Holo.panel2, cur == null, label = "A") { set(key, null) }
        val list = Paints.ALL.filter { p -> if (key in LIGHT_KEYS) !p.bodyOnly && (key == "trail" || p.special == null) else p.special == null }
        for (p in list) {
            val owned = save.ownsColour(p.id)
            Swatch(rgb(Paints.rgb(p.id)), cur == p.id, locked = !owned) {
                if (owned) { set(key, p.id); app.audio.synth.sfx.click() }
                else tryOn(key, p.id, "${p.name} paint", p.price, p.reward) { s -> s.copy(owned = s.owned.copy(colours = s.owned.colours + p.id)) }
            }
        }
        val isCustom = cur != null && Paints.isHex(cur)
        Swatch(if (isCustom) rgb(Paints.rgb(cur)) else Holo.panel2, isCustom, label = "+") { custom() }
    }
}

/** A random primary, secondary and wake colour, as custom colours, so any combination can be tried for free. The light lines and wheel light follow the wake again. */
private fun randomColours(): Map<String, Any?> {
    val r = Random
    fun rnd(a: Double, b: Double) = a + r.nextDouble() * (b - a)
    fun hex(h0: Double, s0: Double, l0: Double): String {
        val h = ((h0 % 360) + 360) % 360; val sat = s0 / 100; val l = l0 / 100
        fun k(n: Int) = (n + h / 30) % 12
        val a = sat * minOf(l, 1 - l)
        fun f(n: Int) = (255 * (l - a * maxOf(-1.0, minOf(k(n) - 3, 9 - k(n), 1.0)))).roundToInt().coerceIn(0, 255)
        return "#%02x%02x%02x".format(f(0), f(8), f(4))
    }
    val dark = { h: Double -> hex(h, rnd(10.0, 45.0), rnd(6.0, 15.0)) }; val light = { h: Double -> hex(h, rnd(5.0, 30.0), rnd(82.0, 94.0)) }; val vivid = { h: Double -> hex(h, rnd(65.0, 95.0), rnd(38.0, 56.0)) }
    val h1 = rnd(0.0, 360.0); val x = r.nextDouble(); val kind = if (x < 0.45) 0 else if (x < 0.65) 1 else 2; val q = r.nextDouble()
    val h2 = h1 + listOf(0, 30, 150, 180, 210)[r.nextInt(5)]
    val body = listOf(dark, light, vivid)[kind](h1)
    val body2 = when (kind) { 0 -> if (q < 0.5) light(h2) else vivid(h2); 1 -> if (q < 0.5) dark(h2) else vivid(h2); else -> if (q < 0.4) dark(h1) else if (q < 0.8) light(h1) else vivid(h1 + 180) }
    val trail = hex(if (r.nextBoolean()) h2 else rnd(0.0, 360.0), rnd(88.0, 100.0), rnd(55.0, 64.0))
    return mapOf("body" to body, "body2" to body2, "trail" to trail, "glow" to null, "wheelGlow" to null)
}

/** A custom colour from hue, saturation and brightness sliders. Calls [done] with "#rrggbb", or null to cancel. */
@Composable
private fun ColourPicker(current: String?, done: (String?) -> Unit) {
    val start = remember { if (current != null && Paints.isHex(current)) toHsv(Paints.rgb(current)) else floatArrayOf(200f, 0.8f, 1f) }
    var h by remember { mutableStateOf(start[0]) }; var s by remember { mutableStateOf(start[1]) }; var v by remember { mutableStateOf(start[2]) }
    val c = android.graphics.Color.HSVToColor(floatArrayOf(h, s, v))
    Modal({ done(null) }) {
        Text("CUSTOM COLOUR", style = Holo.label)
        Box(Modifier.fillMaxWidth().height(46.dp).background(Color(c)))
        LabeledSlider("Hue", h, 0f..360f, "${h.roundToInt()}°") { h = it }
        LabeledSlider("Saturation", s, 0f..1f, "${(s * 100).roundToInt()}%") { s = it }
        LabeledSlider("Brightness", v, 0.05f..1f, "${(v * 100).roundToInt()}%") { v = it }
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) { HoloButton("Cancel", Modifier.weight(1f)) { done(null) }; HoloButton("Use colour", Modifier.weight(1f), primary = true) { done("#%06x".format(c and 0xffffff)) } }
    }
}
private fun toHsv(rgb: Int) = FloatArray(3).also { android.graphics.Color.colorToHSV(rgb or 0xff000000.toInt(), it) }

/** A design as JSON for sharing. */
private fun designJson(name: String, d: Design) = Json { prettyPrint = true }.encodeToString(JsonObject.serializer(), buildJsonObject { put("app", "holotrace"); put("kind", "design"); put("v", 1); put("name", name); put("design", d.toJson()) })

/**
 * Applies an imported design, keeping your own choice wherever the import uses something you
 * don't own yet. Returns what was kept.
 */
private fun applyDesign(app: AppModel, n: Design): List<String> {
    val save = app.save; val cur = save.design; var d = n; val skipped = ArrayList<String>()
    for (k in DesignSchema.COLOURS.keys) { val c = d[k] as? String ?: continue; if (!Paints.isHex(c) && !save.ownsColour(c)) { skipped += Paints.byId(c).name; d = d.with(k, cur[k]) } }
    if (!save.ownsHelmet(d.helmet)) { skipped += DesignSchema.HELMETS.first { it.id == d.helmet }.name; d = d.with("helmet", cur.helmet) }
    if (!save.ownsStyle(d.trailStyle)) { skipped += DesignSchema.TRAIL_STYLES.first { it.id == d.trailStyle }.name + " wake"; d = d.with("trailStyle", cur.trailStyle) }
    app.designChanged(d)
    return skipped.distinct()
}

/** Reads pasted JSON: one design, or a list of them. */
private fun import(app: AppModel, text: String) {
    val o = runCatching { Json.parseToJsonElement(text) }.getOrNull() as? JsonObject ?: return app.say("That text isn't a design")
    fun looks(e: Any?) = e is JsonObject && listOf("chassis", "body", "trail", "helmet").any { it in e }
    val list = o["designs"] as? JsonArray
    if (list != null) {
        val add = list.mapNotNull { e -> (e as? JsonObject)?.takeIf { looks(it["design"]) }?.let { SavedDesign(((it["name"] as? JsonPrimitive)?.content ?: "Imported").take(20), Design.fromJson(it["design"])) } }
        app.store.update { it.copy(designs = (it.designs + add).take(60)) }
        return app.say(if (add.isEmpty()) "No designs found in that text" else "${add.size} design${if (add.size == 1) "" else "s"} added to your saved list")
    }
    val d = if (looks(o["design"])) o["design"] else o
    if (!looks(d)) return app.say("No Holotrace design found in that text")
    val sk = applyDesign(app, Design.fromJson(d))
    app.say(if (sk.isEmpty()) "Design applied" else "Applied. Still locked, so yours were kept: " + sk.joinToString(", "), if (sk.isEmpty()) 2200 else 4500)
}

@Composable
private fun Designs(app: AppModel, d: Design, save: SaveData) {
    val clip = app.ctx.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
    var name by remember { mutableStateOf("") }
    Text("A design is everything in the Cycle, Body, Paint and Rider tabs. Share it as JSON, or keep a few here.", style = Holo.hint)
    Text("THIS DESIGN", style = Holo.label)
    val json = designJson(save.name, d)
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        HoloButton("Copy", small = true) { clip.setPrimaryClip(ClipData.newPlainText("Holotrace design", json)); app.say("Design copied") }
        HoloButton("Share", small = true) { app.ctx.startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, json), "Share design").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
        HoloButton("Paste and apply", small = true, primary = true) { val t = clip.primaryClip?.getItemAt(0)?.coerceToText(app.ctx)?.toString(); if (t.isNullOrBlank()) app.say("Copy a design first, then tap Paste") else import(app, t) }
    }
    Text("SAVED DESIGNS", style = Holo.label)
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.weight(1f)) { TextBox(name, "Name for this design", max = 20) { name = it } }
        HoloButton("Save", small = true) { if (save.designs.size >= 60) app.say("The saved list is full") else { app.store.update { it.copy(designs = it.designs + SavedDesign(name.trim().ifBlank { "Design ${it.designs.size + 1}" }, d)) }; name = "" } }
    }
    save.designs.forEachIndexed { i, sd ->
        Row(Modifier.fillMaxWidth().background(Holo.panel2).padding(10.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Dot(rgb(Paints.rgb(sd.design.trail)))
            Column(Modifier.weight(1f)) { Text(sd.name, style = Holo.body.copy(fontWeight = FontWeight.Bold)); Text("${Cycles.byId(sd.design.chassis).name} · ${Paints.byId(sd.design.trail).name} wake", style = Holo.hint) }
            HoloButton("Use", small = true) { val sk = applyDesign(app, sd.design); if (sk.isNotEmpty()) app.say("Still locked, so yours were kept: " + sk.joinToString(", "), 4000) }
            HoloButton("Copy", small = true) { clip.setPrimaryClip(ClipData.newPlainText("Holotrace design", designJson(sd.name, sd.design))); app.say("${sd.name} copied") }
            HoloButton("✕", small = true) { app.store.update { it.copy(designs = it.designs.filterIndexed { k, _ -> k != i }) } }
        }
    }
    if (save.designs.isNotEmpty()) HoloButton("Copy all", small = true) {
        val all = buildJsonObject { put("app", "holotrace"); put("kind", "designs"); put("v", 1); put("designs", JsonArray(save.designs.map { buildJsonObject { put("name", it.name); put("design", it.design.toJson()) } })) }
        clip.setPrimaryClip(ClipData.newPlainText("Holotrace designs", all.toString())); app.say("All designs copied")
    }
}

/**
 * What tuning does to cycle [chassis]: each number as it is now, with how far tuning has moved it
 * from the untuned cycle (green where it helps, orange where it costs).
 */
@Composable
private fun TuneSheet(chassis: String, tune: Tune) {
    val base = Rules.computeStats(chassis, Tune(), false)
    val now = Rules.computeStats(chassis, tune, false)
    @Composable fun line(label: String, v: Double, b: Double, fmt: (Double) -> String, higherIsBetter: Boolean = true) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text(label, style = Holo.hint, modifier = Modifier.weight(1f))
            val diff = v - b
            if (kotlin.math.abs(diff) > 1e-6) {
                val good = (diff > 0) == higherIsBetter
                Text((if (diff > 0) "+" else "−") + fmt(kotlin.math.abs(diff)) + "  ", style = Holo.hint.copy(color = if (good) Holo.good else Holo.orange, fontSize = 11.sp))
            }
            Text(fmt(v), style = Holo.body.copy(fontWeight = FontWeight.Bold))
        }
    }
    Column(Modifier.fillMaxWidth().background(Holo.panel2).padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(Cycles.byId(chassis).name.uppercase() + " AS TUNED", style = Holo.label)
        line("Top speed", now.vmax * 3.6, base.vmax * 3.6, { "${it.roundToInt()} km/h" })
        line("Acceleration", now.accel, base.accel, { "%.1f".format(it) })
        line("Turning", Math.toDegrees(now.turn), Math.toDegrees(base.turn), { "${it.roundToInt()}°/s" })
        line("Armor", now.armor.toDouble(), base.armor.toDouble(), { "${it.roundToInt()}" })
        // the steepest wall you can glance off at full speed, which armor widens
        line("Glance at top speed", Math.toDegrees(io.github.lionblaze55.holotrace.core.sim.Physics.glanceLimit(1.0, now.armor)), Math.toDegrees(io.github.lionblaze55.holotrace.core.sim.Physics.glanceLimit(1.0, base.armor)), { "${it.roundToInt()}°" })
        line("Weight in a ram", now.mass, base.mass, { "%.2f".format(it) })
        line("Boost charge", now.boostCap, base.boostCap, { "${it.roundToInt()}" })
        line("Boost refill", now.boostRefill * 100, base.boostRefill * 100, { "${it.roundToInt()}%" })
    }
}
