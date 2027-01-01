/*
 * The main menu, settings and the campaign. The garage pedestal or the menu backdrop
 * renders behind them (the game view is under the UI).
 */
package io.github.lionblaze55.holotrace.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.BasicTextField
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
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.lionblaze55.holotrace.core.data.Arenas
import io.github.lionblaze55.holotrace.core.data.Campaign
import io.github.lionblaze55.holotrace.core.data.CampaignEvent
import io.github.lionblaze55.holotrace.core.data.Cycles
import io.github.lionblaze55.holotrace.core.data.Goal
import io.github.lionblaze55.holotrace.core.data.Paints
import io.github.lionblaze55.holotrace.core.data.Pickups
import io.github.lionblaze55.holotrace.core.data.Story
import io.github.lionblaze55.holotrace.core.data.Tracks
import io.github.lionblaze55.holotrace.core.match.SaveData
import io.github.lionblaze55.holotrace.core.match.Settings
import kotlin.math.PI
import kotlin.math.roundToInt

// ------------------------------------------------------------------ main menu

@Composable
fun MainMenu(app: AppModel) {
    val s = app.save
    MainMenuView(app.platform.version, emblemText(s.design.emblem, s.name), rgb(Paints.rgb(s.design.trail)), Cycles.byId(s.design.chassis).name,
        Modifier.turnsCycle(app).windowInsetsPadding(WindowInsets.safeDrawing)) {
        when (it) {
            MenuItem.MULTIPLAYER -> app.go(Screen.MULTI)
            MenuItem.CAMPAIGN -> app.go(Screen.CAMPAIGN)
            MenuItem.QUICK_PLAY -> app.quickPlay()
            MenuItem.GARAGE -> app.go(Screen.GARAGE)
            MenuItem.SETTINGS -> app.go(Screen.SETTINGS)
            MenuItem.TRAINING -> { app.audio.synth.sfx.click(); app.train() }
            MenuItem.HOW_TO -> app.go(Screen.HOWTO)
            MenuItem.QUIT -> { app.audio.synth.sfx.click(); app.quitting = true }
        }
    }
    if (app.quitting) Modal({ app.quitting = false }) {
        Text("QUIT HOLOTRACE?", style = Holo.heading.copy(fontSize = 20.sp))
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            HoloButton("Cancel", Modifier.weight(1f)) { app.quitting = false }
            HoloButton("Quit", Modifier.weight(1f), primary = true) { app.platform.quit() }
        }
    }
    if (s.name.isBlank()) NamePrompt(app)
}

/** First launch (a fresh save has no name): asks what to call the rider, and offers training. Closing it any way keeps the name in the box. */
@Composable
private fun NamePrompt(app: AppModel) {
    val suggested = remember { SaveData.suggestedName() }
    var name by remember { mutableStateOf(suggested) }
    fun done() = app.store.update { it.copy(name = name.trim().ifBlank { suggested }) }
    Modal(::done) {
        Text("NAME YOUR RIDER", style = Holo.heading.copy(fontSize = 20.sp))
        Text("Other players see this in rooms. You can change it later in the Garage.", style = Holo.hint)
        TextBox(name, "Rider name", max = 14) { name = it }
        Text("New here? Training takes about two minutes and teaches every move by doing it.", style = Holo.body)
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            HoloButton("Skip training", Modifier.weight(1f)) { done() }
            HoloButton("Start training", Modifier.weight(1f), primary = true) { done(); app.train() }
        }
    }
}

/** Lets a finger or the mouse drag the cycle on its stand round; dragging across the whole screen turns it once. */
private fun Modifier.turnsCycle(app: AppModel) = pointerInput(app) {
    fun release() = app.engine.post { showroomDrag(null) }
    detectHorizontalDragGestures(onDragEnd = { release() }, onDragCancel = { release() }) { _, dx ->
        val angle = dx / size.width * 2 * PI.toFloat()
        app.engine.post { showroomDrag(angle) }
    }
}

// ------------------------------------------------------------------ settings

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun SettingsScreen(app: AppModel) {
    val s = app.save.settings
    var confirmReset by remember { mutableStateOf(false) }
    ScreenFrame("Settings", { app.go(Screen.MAIN) }) {
        Panel(Modifier.widthIn(max = 720.dp).verticalScroll(rememberScrollState())) {
            if (app.platform.touch) TouchSettings(app, s)
            if (app.controls.rebindable.isNotEmpty()) HoloButton("Keys and buttons", small = true) { app.go(Screen.KEYS) }
            LabeledSwitch("Pickups in campaign events", s.campPickups) { v -> app.setSettings { it.copy(campPickups = v) } }
            LabeledSwitch("Name tags over riders", s.nameTags) { v -> app.setSettings { it.copy(nameTags = v) } }
            LabeledSwitch("Show frame rate", s.showFps) { v -> app.setSettings { it.copy(showFps = v) } }
            LabeledSlider("Volume", s.volume.toFloat(), 0f..1f, "${(s.volume * 100).roundToInt()}%") { v ->
                app.setSettings { it.copy(volume = v.toDouble()) }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                Box(Modifier.weight(1f)) {
                    LabeledSlider("Music", s.music.toFloat(), 0f..1f, "${(s.music * 100).roundToInt()}%") { v ->
                        app.setSettings { it.copy(music = v.toDouble()) }
                    }
                }
                Box(Modifier.weight(1f)) { LabeledSlider("Effects", s.sfx.toFloat(), 0f..1f, "${(s.sfx * 100).roundToInt()}%") { v -> app.setSettings { it.copy(sfx = v.toDouble()) } } }
                Box(Modifier.weight(1f)) {
                    LabeledSlider("Motor", s.engine.toFloat(), 0f..1f, "${(s.engine * 100).roundToInt()}%") { v ->
                        app.setSettings { it.copy(engine = v.toDouble()) }
                    }
                }
            }
            Choice("Graphics", listOf("low" to "Low", "med" to "Medium", "high" to "High"), s.quality) { v -> app.setSettings { it.copy(quality = v) } }
            Text(
                when (s.quality) { "low" -> "Fastest: lower resolution and no smoothing of edges. For older phones and laptops."; "med" -> "Recommended."; else -> "Full resolution and reflections in the arena deck. Needs a fast GPU." } + " The frame rate is kept steady by lowering the resolution a little when needed.",
                style = Holo.hint,
            )
            LabeledSlider("Camera distance", s.camDist.toFloat(), 0.75f..1.5f, "%.2f".format(s.camDist)) { v -> app.setSettings { it.copy(camDist = v.toDouble()) } }
            if (!app.platform.touch) Choice(
                "Menu and text size", listOf("0.8" to "Small", "1.0" to "Normal", "1.25" to "Large", "1.5" to "Huge"),
                s.menuScale.toString(),
            ) { v -> app.setSettings { it.copy(menuScale = v.toDouble()) } }
            if (app.platform.updateFile != null) {
                FieldLabel("Updates")
                LabeledSwitch("Check for updates when the app opens", s.autoUpdate, "Asks GitHub at most every few hours") { v -> app.setSettings { it.copy(autoUpdate = v) } }
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    HoloButton("Check for updates now", small = true) { app.checkUpdates(true) }
                    Text("Version ${app.platform.version}" + (if (app.save.updateCheck > 0) " · last checked ${ago(app.save.updateCheck)}" else ""), style = Holo.hint)
                }
            } else Text("Version ${app.platform.version}", style = Holo.hint)
            if (!confirmReset) HoloButton("Reset all progress", small = true) { confirmReset = true }
            else FlowRow(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Erase your campaign progress, stats and saved designs?", style = Holo.body.copy(color = Holo.bad), modifier = Modifier.align(Alignment.CenterVertically))
                HoloButton("Erase", small = true) {
                    app.store.update { SaveData.fresh().copy(settings = it.settings) }
                    confirmReset = false; app.say("Progress erased"); app.go(Screen.MAIN)
                }
                HoloButton("Keep", small = true, primary = true) { confirmReset = false }
            }
        }
    }
}

/** A one-line text field in the game's style. */
@Composable
fun TextBox(value: String, placeholder: String, modifier: Modifier = Modifier, max: Int = 200, big: Boolean = false, onChange: (String) -> Unit) {
    var text by remember(value) { mutableStateOf(value) }
    Box(modifier.fillMaxWidth().background(Color(0xCC02060E)).border(1.dp, Holo.line2).padding(horizontal = 12.dp, vertical = 10.dp)) {
        if (text.isEmpty()) Text(placeholder, style = Holo.body.copy(color = Holo.dim, fontSize = if (big) 22.sp else 14.sp))
        BasicTextField(
            text, { v -> text = v.take(max); onChange(text) }, singleLine = true,
            textStyle = Holo.body.copy(
                fontSize = if (big) 22.sp else 14.sp, fontWeight = if (big) FontWeight.Black else FontWeight.Normal,
                letterSpacing = if (big) 4.sp else 0.sp,
            ),
            cursorBrush = SolidColor(Holo.cyan), modifier = Modifier.fillMaxWidth(),
        )
    }
}

// ------------------------------------------------------------------ campaign

/** What a campaign event asks, in words. */
fun goalText(mode: String, e: CampaignEvent): String = when {
    e.dm -> if (e.target == 1) "Goal: win a ${e.time / 60}-minute deathmatch" else "Goal: top ${e.target} in a ${e.time / 60}-minute deathmatch"
    e.goal == Goal.WIN -> "Goal: win the match (first to ${e.target})"
    mode == "race" -> if (e.target == 1) "Goal: win the race (${e.laps} laps)" else "Goal: finish top ${e.target} (${e.laps} laps)"
    else -> if (e.target == 1) "Goal: win the match" else "Goal: finish top ${e.target}"
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun CampaignScreen(app: AppModel) {
    val mode = app.campaignMode
    val c = Campaign.forMode(if (mode == "cast") "arena" else mode)
    var open by remember { mutableStateOf<Pair<Int, CampaignEvent>?>(null) }
    ScreenFrame("Campaign", { app.go(Screen.MAIN) }) {
        Tabs(listOf("arena" to Campaign.ARENA.name, "race" to Campaign.RACE.name, "cast" to "Cast"), mode) { app.campaignMode = it; app.audio.synth.sfx.click() }
        Gap(h = 12.dp)
        if (mode == "cast") { Column(Modifier.verticalScroll(rememberScrollState())) { CastList(app.save) }; return@ScreenFrame }
        Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(14.dp)) {
            c.tiers.forEachIndexed { ti, t ->
                Text(t.name.uppercase() + if (t.cleared(app.save, mode)) "  ✓" else "", style = Holo.label)
                Story.CHAPTERS[t.id]?.let { Text(it, style = Holo.body.copy(color = Holo.dim, fontSize = 13.sp)) }
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    for (e in t.events) {
                        val done = app.save.cleared(mode, e.id)
                        val map = if (mode == "arena") Arenas.byId(e.map).name else Tracks.byId(e.map).name
                        Column(Modifier.width(200.dp).background(if (done) Color(0xD60E2A2A) else Holo.panel2)
                            .border(1.dp, if (e.rival != null) Holo.orange.copy(alpha = 0.6f) else Holo.line2)
                            .press { app.audio.synth.sfx.click(); open = ti to e }.padding(12.dp)) {
                            Text(e.title.uppercase() + if (done) "  ✓" else "", style = Holo.heading.copy(fontSize = 14.sp, color = Holo.text))
                            Text("$map · ${e.bots + 1} riders" + if (e.rival != null) " · Rival" else "", style = Holo.hint)
                            Text(goalText(mode, e), style = Holo.hint)
                        }
                    }
                }
            }
        }
    }
    open?.let { (ti, e) ->
        val rv = e.rival?.let { Campaign.RIVALS[it] }
        Modal(onDismiss = { open = null }) {
            Text(e.title.uppercase(), style = Holo.heading.copy(fontSize = 22.sp))
            val map = if (mode == "arena") Arenas.byId(e.map).name else Tracks.byId(e.map).name
            Text("$map · ${goalText(mode, e)} · ${listOf("Street", "Circuit", "Circuit", "Hyper").getOrElse(ti) { "Circuit" }} class", style = Holo.hint)
            Text(e.blurb, style = Holo.body)
            Story.BEFORE[e.id]?.let { Dialogue(it, app.save.name) }
            Story.ALLY_RIDES[e.id]?.let { a ->
                Story.character(a)?.let {
                    Text("${it.name} rides with you in this one.", style = Holo.body.copy(color = Holo.good, fontWeight = FontWeight.Bold))
                }
            }
            if (rv != null) Column(Modifier.fillMaxWidth().background(Holo.panel2).padding(12.dp)) {
                Text(emblemText(rv.emblem, rv.name), style = Holo.heading.copy(color = rgb(Paints.rgb(rv.trail)), fontSize = 15.sp))
                Text(rv.intro, style = Holo.body, modifier = Modifier.padding(vertical = 6.dp))
                Text("“${rv.taunt}”", style = Holo.hint.copy(fontStyle = FontStyle.Italic))
            }
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                HoloButton("Not yet", Modifier.weight(1f)) { open = null }
                HoloButton("Ride", Modifier.weight(1f), primary = true) { open = null; app.playCampaign(mode, ti, e) }
            }
        }
    }
}

/** A dialog over a dimmed screen. */
@Composable
fun Modal(onDismiss: () -> Unit, content: @Composable ColumnScope.() -> Unit) {
    Box(Modifier.fillMaxSize().background(Color(0xD601050C)).tapped { onDismiss() }, contentAlignment = Alignment.Center) {
        Panel(Modifier.widthIn(max = 520.dp).padding(16.dp).tapped().verticalScroll(rememberScrollState()).focusArea(dialog = true), content = content)
    }
}

/** The settings only a phone has: on-screen controls, tilt, shake, vibration and the screen's refresh rate. */
@Composable
private fun TouchSettings(app: AppModel, s: Settings) {
    Choice("Steering", listOf("stick" to "Joystick", "drag" to "Touch wheel", "tilt" to "Tilt"), s.control) { v ->
        app.setSettings { it.copy(control = v) }; if (v == "tilt") app.controls.calibrateTilt()
    }
    Text(
        when (s.control) {
            "stick" -> "A joystick appears under your thumb: left/right steers, pull back to slow down, all the way back to brake."
            "drag" -> "Drag left and right anywhere on the left half. Hold the open side of the screen to brake."
            else -> "Hold the phone like a steering wheel. Touch the screen to brake."
        },
        style = Holo.hint,
    )
    Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
        Box(Modifier.weight(1f)) {
            LabeledSlider("Steering sensitivity", s.steerSens.toFloat(), 0.6f..1.6f, "%.2f".format(s.steerSens)) { v ->
                app.setSettings { it.copy(steerSens = v.toDouble()) }
            }
        }
        Box(Modifier.weight(1f)) {
            LabeledSlider("Button size", s.btnScale.toFloat(), 0.8f..1.3f, "%.2f".format(s.btnScale)) { v ->
                app.setSettings { it.copy(btnScale = v.toDouble()) }
            }
        }
    }
    LabeledSwitch("Left-handed layout", s.mirror, "Steer with the right thumb, buttons on the left") { v -> app.setSettings { it.copy(mirror = v) } }
    Row(horizontalArrangement = Arrangement.spacedBy(16.dp), verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.weight(1f)) {
            LabeledSlider("Tilt sensitivity", s.tiltSens.toFloat(), 0.5f..2f, "%.2f".format(s.tiltSens)) { v ->
                app.setSettings { it.copy(tiltSens = v.toDouble()) }
            }
        }
        HoloButton("Calibrate tilt", small = true) { app.controls.calibrateTilt(); app.say("Tilt centred. Hold the phone how you'll play.") }
    }
    LabeledSwitch("Invert tilt", s.tiltInvert) { v -> app.setSettings { it.copy(tiltInvert = v) } }
    LabeledSwitch("Swipe to turn", s.swipeTurn, "A quick sideways swipe with your right hand is an instant 90° turn") { v -> app.setSettings { it.copy(swipeTurn = v) } }
    LabeledSwitch("Shake to jump", s.shakeJump, "Give the phone a quick shake to jump, whatever controls you use") { v -> app.setSettings { it.copy(shakeJump = v) } }
    LabeledSwitch("Vibration", s.haptics) { v -> app.setSettings { it.copy(haptics = v) } }
    LabeledSwitch(
        "High refresh rate", s.highFps,
        "Run at your screen's top refresh rate (90, 120 or 144 Hz) if it has one. Smoother, but uses more battery",
    ) { v -> app.setSettings { it.copy(highFps = v) } }
}

/** How long ago [time] (epoch ms) was, in words. */
private fun ago(time: Long): String {
    fun of(n: Long, unit: String) = "$n $unit${if (n == 1L) "" else "s"} ago"
    val min = (System.currentTimeMillis() - time) / 60_000
    return when { min < 1 -> "just now"; min < 60 -> of(min, "minute"); min < 48 * 60 -> of(min / 60, "hour"); else -> of(min / (24 * 60), "day") }
}
