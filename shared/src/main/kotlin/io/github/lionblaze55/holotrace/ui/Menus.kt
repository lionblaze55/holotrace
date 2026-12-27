/*
 * The main menu, how to play, settings and the campaign. The garage pedestal or the menu backdrop
 * renders behind them (the game view is under the UI).
 */
package io.github.lionblaze55.holotrace.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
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
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.withStyle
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

/** First launch (a fresh save has no name): asks what to call the rider. Closing it any way keeps the name in the box. */
@Composable
private fun NamePrompt(app: AppModel) {
    val suggested = remember { SaveData.suggestedName() }
    var name by remember { mutableStateOf(suggested) }
    fun done() = app.store.update { it.copy(name = name.trim().ifBlank { suggested }) }
    Modal(::done) {
        Text("NAME YOUR RIDER", style = Holo.heading.copy(fontSize = 20.sp))
        Text("Other players see this in rooms. You can change it later in the Garage.", style = Holo.hint)
        TextBox(name, "Rider name", max = 14) { name = it }
        HoloButton("Done", Modifier.fillMaxWidth(), primary = true) { done() }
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

// ------------------------------------------------------------------ how to play

@Composable
fun HowTo(app: AppModel) {
    ScreenFrame("How to play", { app.go(Screen.MAIN) }) {
        Panel(Modifier.widthIn(max = 760.dp).verticalScroll(rememberScrollState())) {
            Rule(
                "Your cycle leaves a wall of light behind it.",
                "Anyone who drives into a wall shatters, including you. Steering is fully analog, so you can carve arcs, cut across, and box people in.",
            )
            Rule(
                "Glancing:",
                "clip a wall or wake at a shallow angle and you bounce off it in a shower of sparks instead of shattering. The angle you hit at sets the angle you leave at, and a harder hit costs more speed. The faster you go, the shallower it has to be, and over 70° always shatters you.",
            )
            Rule(
                "Rams:",
                "touching another cycle isn't like touching its wake. Brush against someone and you both bounce away, the lighter one further. Drive your nose hard into their side and they shatter: the faster, steeper and heavier you hit, the better. Head-on, the harder hit wins. In races you only shove each other.",
            )
            Rule("Arena:", "last rider standing wins the round. Win enough rounds to take the match. After 70 seconds the deck edge starts closing in.")
            Rule("Deathmatch:", "everyone respawns a couple of seconds after shattering. Whoever has the most shatters when the clock runs out wins.")
            Rule(
                "Race:",
                "laps around a skyway. Hitting a wake or a blockade shatters you, and so does riding into the rails too steeply; you respawn a moment later. Jump the low blockades and ride round the tall ones. Sit right behind another rider for a tow, hit the blue chevrons for a burst of speed and the orange ramps for big air.",
            )
            Rule(
                "Stats:",
                "every cycle has its own Top speed, Acceleration, Handling, Armor, Boost and Recharge. Armor makes you heavier in a ram and lets you glance off walls at steeper angles and higher speeds. Jump hops over walls, and you can jump again the moment you land. Your wake follows you through the air, so a jump leaves an arch other riders can pass under. Some decks have raised levels: ride up the ramps, or drop off an edge. Driving into the side of a raised level is a crash. Boost drains the bar, brake tightens your turn. Ram people from the side to shove them.",
            )
            PickupList()
            if (app.platform.touch) TouchControls() else DesktopControls()
            Rule(
                "Before each match",
                "the camera flies over the map and then settles behind your cycle. Offline, ${if (app.platform.touch) "tap the screen" else "press any key"} to skip it.",
            )
        }
    }
}

/** One rule: what it's about in bold, then the rest. */
@Composable
private fun Rule(about: String, text: String) = Text(
    buildAnnotatedString {
        withStyle(SpanStyle(fontWeight = FontWeight.Bold)) { append(about) }
        append(" ")
        append(text)
    },
    style = Holo.body.copy(lineHeight = 20.sp),
)

@Composable
private fun PickupList() = Text(buildAnnotatedString {
    withStyle(SpanStyle(fontWeight = FontWeight.Bold)) { append("Pickups: ") }
    Pickups.ALL.values.forEachIndexed { i, p ->
        if (i > 0) append(", ")
        withStyle(SpanStyle(color = rgb(Paints.rgb(p.hex)))) { append(p.name) }
        append(" (${p.desc.lowercase()})")
    }
    append(".")
}, style = Holo.body.copy(lineHeight = 20.sp))

@Composable
private fun TouchControls() {
    Rule(
        "Sharp turns:",
        "swipe sideways with your right hand (or press Q / E, or a controller's bumpers) for an instant 90° turn that leaves a square corner in your wake.",
    )
    Rule(
        "Touch:",
        "put your left thumb down anywhere on the left half and a joystick appears under it. Left and right steer. You ride at top speed by yourself: pull the stick back to slow down for a turn, or all the way back to brake. Holding a finger on the right side of the screen, or the BRAKE button, brakes too. In Settings you can switch to a touch wheel or to tilt steering. JUMP sits under your thumb in the corner (or turn on Shake to jump in Settings and give the phone a quick shake). Tap BOOST once to burn the charge bar for a kick past top speed; it lets go by itself.",
    )
    Rule(
        "Keyboard and controllers:",
        "A/D or arrows steer, Q/E sharp turn, W/Shift boost, S slow down (hold to brake), Space jump, F item, Esc pause. Controllers work too: pull the left stick back or squeeze the left trigger to slow down.",
    )
}

@Composable
private fun DesktopControls() {
    Rule("Riding:", "you go at top speed by yourself. A and D steer, S slows you down (hold it to brake), W or I boosts, Space jumps and K uses the item you're holding.")
    Rule("Sharp turns:", "J and L are instant 90° turns to the left and right, and leave a square corner in your wake.")
    Rule(
        "Controllers:",
        "plug one in and ride. The left stick steers, and pulling it back or squeezing the left trigger slows you down. B or the right trigger boosts, the bumpers are the sharp turns, A jumps, X or Y uses your item and Start pauses. In the menus the D-pad or left stick moves the highlight, A presses, B goes back and the right stick scrolls.",
    )
    Rule(
        "Menus by keyboard:",
        "the arrow keys move a highlight from button to button and Enter presses it. On a slider, left and right change it.",
    )
    Rule("Changing them:", "these are the keys and buttons you start with. Settings, then Keys and buttons, changes any of them.")
    Rule("Window:", "F11 fills the screen and Esc pauses.")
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
            val replay = app.save.cleared(mode, e.id)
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
                Text("“${rv.taunt}”", style = Holo.hint.copy(fontStyle = androidx.compose.ui.text.font.FontStyle.Italic))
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
fun Modal(onDismiss: () -> Unit, content: @Composable androidx.compose.foundation.layout.ColumnScope.() -> Unit) {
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
