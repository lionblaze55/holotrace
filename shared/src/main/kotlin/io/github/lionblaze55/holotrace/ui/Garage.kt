/*
 * The garage: choose a chassis, shape the body, paint it, dress the rider, and
 * keep or share designs. The cycle turns on the pedestal to the left as you change it.
 */
package io.github.lionblaze55.holotrace.ui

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
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.lionblaze55.holotrace.core.data.Cycles
import io.github.lionblaze55.holotrace.core.data.Design
import io.github.lionblaze55.holotrace.core.data.DesignSchema
import io.github.lionblaze55.holotrace.core.data.Paints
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

/** Colours before each shuffle, so Undo can step back. */
private val shuffleUndo = ArrayList<Map<String, Any?>>()

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun GarageScreen(app: AppModel) {
    var tab by remember { mutableStateOf(garageTab) }
    var picking by remember { mutableStateOf<String?>(null) }
    val save = app.save
    val d = save.design
    fun set(k: String, v: Any?) { app.designChanged(d.with(k, v)) }
    ScreenFrame("Garage", { app.back() }) {
        Row(Modifier.fillMaxHeight()) {
            Spacer(Modifier.weight(0.9f))
            Panel(Modifier.weight(1.3f).fillMaxHeight()) {
                Tabs(listOf("cycle" to "Cycle", "body" to "Body", "paint" to "Paint", "rider" to "Rider", "designs" to "Designs"), tab) {
                    tab = it; garageTab = it; app.audio.synth.sfx.click()
                }
                Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    when (tab) {
                        "cycle" -> {
                            for (wheels in listOf(2, 3)) {
                                Text(if (wheels == 2) "TWO-WHEEL" else "THREE-WHEEL", style = Holo.label)
                                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                    for (c in Cycles.ALL.filter { it.wheels == wheels }) {
                                        Column(Modifier.width(180.dp).background(Holo.panel2)
                                            .border(if (d.chassis == c.id) 2.dp else 1.dp, if (d.chassis == c.id) Holo.cyan else Holo.line2)
                                            .clickable { set("chassis", c.id); app.audio.synth.sfx.click() }.padding(12.dp)) {
                                            Text(c.name.uppercase(), style = Holo.heading.copy(fontSize = 15.sp))
                                            Text(c.desc, style = Holo.hint)
                                            for (st in Cycles.STATS) { val l = st.name; val v = c[st.id]
                                                Row { Text(l, style = Holo.hint, modifier = Modifier.weight(1f)); Text("$v", style = Holo.hint.copy(color = Holo.text)) }
                                                Box(Modifier.fillMaxWidth().height(4.dp).background(Color(0x14FFFFFF))) {
                                                    Box(Modifier.fillMaxWidth(v / 10f).height(4.dp).background(holoGradient))
                                                }
                                            }
                                        }
                                    }
                                }
                            }
                            CycleSheet(Cycles.byId(d.chassis))
                            Text(
                                "Every cycle is yours to ride, and none is simply better: each is best at one thing and worst at another. Handling sets how tight you turn. Armor adds weight in a ram and lets you glance off walls at steeper angles and higher speeds; nothing survives hitting one head-on. Boost is how much the boost bar holds, and Recharge how fast it fills.",
                                style = Holo.hint,
                            )
                        }
                        "body" -> {
                            Text("Body parts are cosmetic and free. They fit every cycle.", style = Holo.hint)
                            for (g in DesignSchema.BODY_PARTS) Choice(g.label, g.options.map { it.id to it.name }, d.part(g.key)) { v ->
                                set(g.key, v); app.audio.synth.sfx.click()
                            }
                            Text("PROPORTIONS", style = Holo.label)
                            for (sl in DesignSchema.BODY_SLIDERS) LabeledSlider(
                                sl.label, d.slider(sl.key).toFloat(), sl.min.toFloat()..sl.max.toFloat(), "%.2f".format(d.slider(sl.key)),
                            ) { v -> set(sl.key, v.toDouble()) }
                            HoloButton("Reset body to stock", small = true) {
                                app.designChanged(d.with((DesignSchema.BODY_PARTS.map { it.key } + DesignSchema.BODY_SLIDERS.map { it.key }).associateWith { null }))
                            }
                        }
                        "paint" -> {
                            Text(
                                "These colours are worn by the cycle and the rider together: the rider's armor and helmet take the primary colour, the plates on top take the secondary colour, and the suit lights and visor take the light colour.",
                                style = Holo.hint,
                            )
                            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                HoloButton("Shuffle colours", small = true) {
                                    shuffleUndo += SHUFFLE_KEYS.associateWith { d[it] }; if (shuffleUndo.size > 30) shuffleUndo.removeAt(0)
                                    app.designChanged(d.with(randomColours())); app.audio.synth.sfx.click()
                                }
                                HoloButton("Undo", small = true, enabled = shuffleUndo.isNotEmpty()) { shuffleUndo.removeLastOrNull()?.let { app.designChanged(d.with(it)) } }
                            }
                            for ((key, label) in DesignSchema.COLOURS) PaintRow(app, d, key, label, { k, v -> set(k, v) }) { picking = key }
                            Text("WAKE STYLE", style = Holo.label)
                            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                for (st in DesignSchema.TRAIL_STYLES) {
                                    HoloButton(st.name, small = true, primary = d.trailStyle == st.id) { set("trailStyle", st.id) }
                                }
                            }
                        }
                        "rider" -> {
                            FieldLabel("Rider name")
                            TextBox(save.name, "Rider name", max = 14) { v -> app.store.update { it.copy(name = v.trim().ifBlank { "Rider" }) }; app.session?.myDesignChanged() }
                            Text("HELMET", style = Holo.label)
                            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                for (h in DesignSchema.HELMETS) {
                                    HoloButton(h.name, small = true, primary = d.helmet == h.id) { set("helmet", h.id) }
                                }
                            }
                            for (g in DesignSchema.RIDER_PARTS) Choice(g.label, g.options.map { it.id to it.name }, d.part(g.key)) { v ->
                                set(g.key, v); app.audio.synth.sfx.click()
                            }
                            Text("BUILD", style = Holo.label)
                            for (sl in DesignSchema.RIDER_SLIDERS) LabeledSlider(
                                sl.label, d.slider(sl.key).toFloat(), sl.min.toFloat()..sl.max.toFloat(), "%.2f".format(d.slider(sl.key)),
                            ) { v -> set(sl.key, v.toDouble()) }
                            Text("EMBLEM", style = Holo.label)
                            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                for (e in DesignSchema.EMBLEMS) HoloButton(e, small = true, primary = d.emblem == e) { set("emblem", e) }
                            }
                        }
                        else -> Designs(app, d, save)
                    }
                }
            }
        }
    }
    picking?.let { key -> ColourPicker(d[key] as? String) { hex -> picking = null; if (hex != null) app.designChanged(d.with(key, hex)) } }
}

private val SHUFFLE_KEYS = listOf("body", "body2", "trail")

/** One colour slot's swatches: Auto (where allowed), every paint, and a custom colour. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun PaintRow(
    app: AppModel, d: Design, key: String, label: String, set: (String, Any?) -> Unit, custom: () -> Unit,
) {
    val cur = d[key] as? String
    Text(label.uppercase(), style = Holo.label)
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        if (key !in DesignSchema.REQUIRED_COLOURS) Swatch(Holo.panel2, cur == null, label = "A") { set(key, null) }
        val list = Paints.ALL.filter { p -> if (key == "trail") !p.bodyOnly else p.special == null }
        for (p in list) {
            Swatch(rgb(Paints.rgb(p.id)), cur == p.id) { set(key, p.id); app.audio.synth.sfx.click() }
        }
        val isCustom = cur != null && Paints.isHex(cur)
        Swatch(if (isCustom) rgb(Paints.rgb(cur)) else Holo.panel2, isCustom, label = "+") { custom() }
    }
}

/** A random primary, secondary and wake colour, as custom colours, so any combination can be tried for free. */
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
    val dark = { h: Double -> hex(h, rnd(10.0, 45.0), rnd(6.0, 15.0)) }
    val light = { h: Double -> hex(h, rnd(5.0, 30.0), rnd(82.0, 94.0)) }
    val vivid = { h: Double -> hex(h, rnd(65.0, 95.0), rnd(38.0, 56.0)) }
    val h1 = rnd(0.0, 360.0); val x = r.nextDouble(); val kind = if (x < 0.45) 0 else if (x < 0.65) 1 else 2; val q = r.nextDouble()
    val h2 = h1 + listOf(0, 30, 150, 180, 210)[r.nextInt(5)]
    val body = listOf(dark, light, vivid)[kind](h1)
    val body2 = when (kind) {
        0 -> if (q < 0.5) light(h2) else vivid(h2); 1 -> if (q < 0.5) dark(h2) else vivid(h2)
        else -> if (q < 0.4) dark(h1) else if (q < 0.8) light(h1) else vivid(h1 + 180)
    }
    val trail = hex(if (r.nextBoolean()) h2 else rnd(0.0, 360.0), rnd(88.0, 100.0), rnd(55.0, 64.0))
    return mapOf("body" to body, "body2" to body2, "trail" to trail)
}

/** A custom colour from hue, saturation and brightness sliders. Calls [done] with "#rrggbb", or null to cancel. */
@Composable
private fun ColourPicker(current: String?, done: (String?) -> Unit) {
    val start = remember { if (current != null && Paints.isHex(current)) toHsv(Paints.rgb(current)) else floatArrayOf(200f, 0.8f, 1f) }
    var h by remember { mutableStateOf(start[0]) }; var s by remember { mutableStateOf(start[1]) }; var v by remember { mutableStateOf(start[2]) }
    val c = Color.hsv(h, s, v).toArgb()
    Modal({ done(null) }) {
        Text("CUSTOM COLOUR", style = Holo.label)
        Box(Modifier.fillMaxWidth().height(46.dp).background(Color(c)))
        LabeledSlider("Hue", h, 0f..360f, "${h.roundToInt()}°") { h = it }
        LabeledSlider("Saturation", s, 0f..1f, "${(s * 100).roundToInt()}%") { s = it }
        LabeledSlider("Brightness", v, 0.05f..1f, "${(v * 100).roundToInt()}%") { v = it }
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            HoloButton("Cancel", Modifier.weight(1f)) { done(null) }
            HoloButton("Use colour", Modifier.weight(1f), primary = true) { done("#%06x".format(c and 0xffffff)) }
        }
    }
}
/** 0xrrggbb as hue (0 to 360), saturation and brightness (0 to 1). */
private fun toHsv(rgb: Int): FloatArray {
    val r = (rgb shr 16 and 255) / 255f; val g = (rgb shr 8 and 255) / 255f; val b = (rgb and 255) / 255f
    val top = maxOf(r, g, b); val range = top - minOf(r, g, b)
    val hue = when { range == 0f -> 0f; top == r -> (g - b) / range; top == g -> 2 + (b - r) / range; else -> 4 + (r - g) / range } * 60
    return floatArrayOf((hue + 360) % 360, if (top == 0f) 0f else range / top, top)
}

/** A design as JSON for sharing. */
private fun designJson(name: String, d: Design) = Json { prettyPrint = true }.encodeToString(
    JsonObject.serializer(),
    buildJsonObject { put("app", "holotrace"); put("kind", "design"); put("v", 1); put("name", name); put("design", d.toJson()) },
)

/** Reads pasted JSON: one design, or a list of them. */
private fun import(app: AppModel, text: String) {
    val o = runCatching { Json.parseToJsonElement(text) }.getOrNull() as? JsonObject ?: return app.say("That text isn't a design")
    fun looks(e: Any?) = e is JsonObject && listOf("chassis", "body", "trail", "helmet").any { it in e }
    val list = o["designs"] as? JsonArray
    if (list != null) {
        val add = list.mapNotNull { e ->
            (e as? JsonObject)?.takeIf { looks(it["design"]) }?.let {
                SavedDesign(((it["name"] as? JsonPrimitive)?.content ?: "Imported").take(20), Design.fromJson(it["design"]))
            }
        }
        app.store.update { it.copy(designs = (it.designs + add).take(60)) }
        return app.say(if (add.isEmpty()) "No designs found in that text" else "${add.size} design${if (add.size == 1) "" else "s"} added to your saved list")
    }
    val d = if (looks(o["design"])) o["design"] else o
    if (!looks(d)) return app.say("No Holotrace design found in that text")
    app.designChanged(Design.fromJson(d))
    app.say("Design applied")
}

@Composable
private fun Designs(app: AppModel, d: Design, save: SaveData) {
    var name by remember { mutableStateOf("") }
    Text("A design is everything in the Cycle, Body, Paint and Rider tabs. Share it as JSON, or keep a few here.", style = Holo.hint)
    Text("THIS DESIGN", style = Holo.label)
    val json = designJson(save.name, d)
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        HoloButton("Copy", small = true) { app.platform.clipboard = json; app.say("Design copied") }
        app.platform.share?.let { share -> HoloButton("Share", small = true) { share(json) } }
        HoloButton("Paste and apply", small = true, primary = true) {
            val t = app.platform.clipboard; if (t.isNullOrBlank()) app.say("Copy a design first, then tap Paste") else import(app, t)
        }
    }
    Text("SAVED DESIGNS", style = Holo.label)
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.weight(1f)) { TextBox(name, "Name for this design", max = 20) { name = it } }
        HoloButton("Save", small = true) {
            if (save.designs.size >= 60) app.say("The saved list is full") else {
                app.store.update { it.copy(designs = it.designs + SavedDesign(name.trim().ifBlank { "Design ${it.designs.size + 1}" }, d)) }
                name = ""
            }
        }
    }
    save.designs.forEachIndexed { i, sd ->
        Row(Modifier.fillMaxWidth().background(Holo.panel2).padding(10.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Dot(rgb(Paints.rgb(sd.design.trail)))
            Column(Modifier.weight(1f)) {
                Text(sd.name, style = Holo.body.copy(fontWeight = FontWeight.Bold))
                Text("${Cycles.byId(sd.design.chassis).name} · ${Paints.byId(sd.design.trail).name} wake", style = Holo.hint)
            }
            HoloButton("Use", small = true) { app.designChanged(sd.design) }
            HoloButton("Copy", small = true) { app.platform.clipboard = designJson(sd.name, sd.design); app.say("${sd.name} copied") }
            HoloButton("✕", small = true) { app.store.update { it.copy(designs = it.designs.filterIndexed { k, _ -> k != i }) } }
        }
    }
    if (save.designs.isNotEmpty()) HoloButton("Copy all", small = true) {
        val all = buildJsonObject {
            put("app", "holotrace"); put("kind", "designs"); put("v", 1)
            put("designs", JsonArray(save.designs.map { buildJsonObject { put("name", it.name); put("design", it.design.toJson()) } }))
        }
        app.platform.clipboard = all.toString(); app.say("All designs copied")
    }
}

