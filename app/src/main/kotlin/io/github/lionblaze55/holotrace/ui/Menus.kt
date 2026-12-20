/*
 * The main menu, how to play, settings and the campaign. The garage pedestal or the menu backdrop
 * renders behind them (the game view is under the UI).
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
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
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
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.lionblaze55.holotrace.BuildConfig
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
import io.github.lionblaze55.holotrace.update.AppUpdater

// ------------------------------------------------------------------ main menu

@Composable
fun MainMenu(app: AppModel) {
    val s = app.save
    Row(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing).padding(horizontal = 22.dp, vertical = 16.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.widthIn(260.dp, 440.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Logo()
            HoloButton("Multiplayer", Modifier.fillMaxWidth(), primary = true, big = true, sub = "Online room codes and LAN, bots fill empty seats") { app.go(Screen.MULTI) }
            HoloButton("Campaign", Modifier.fillMaxWidth(), big = true, sub = "Arena League and Skyway Circuit") { app.go(Screen.CAMPAIGN) }
            HoloButton("Quick Play", Modifier.fillMaxWidth(), big = true, sub = "Deathmatch, arena or race against bots") { app.quickPlay() }
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                HoloButton("Garage", Modifier.weight(1f), sub = "Rider, cycle, paint, tuning") { app.go(Screen.GARAGE) }
                HoloButton("Settings", Modifier.weight(1f), sub = "Controls, tilt, audio") { app.go(Screen.SETTINGS) }
            }
            HoloButton("How to play", small = true) { app.go(Screen.HOWTO) }
            Text(buildAnnotatedString {
                append("v${BuildConfig.VERSION_NAME} · ")
                withStyle(SpanStyle(color = rgb(Paints.rgb(s.design.trail)))) { append("${s.design.emblem} ${s.name}") }
                append(" on a ${Cycles.byId(s.design.chassis).name}")
            }, style = Holo.hint)
        }
    }
}

/** HOLOTRACE in two colours over a slanted rule. */
@Composable
fun Logo() {
    Column(Modifier.background(Brush.horizontalGradient(listOf(Color(0xF2030814), Color(0xE6030814), Color(0x00030814)))).padding(start = 0.dp, end = 70.dp, top = 10.dp, bottom = 9.dp)) {
        Text(buildAnnotatedString {
            withStyle(SpanStyle(color = Color(0xFFF4F9FF))) { append("HOLO") }
            withStyle(SpanStyle(color = Holo.cyan)) { append("TRACE") }
        }, style = Holo.heading.copy(fontSize = 46.sp, fontWeight = FontWeight.Black, letterSpacing = 2.sp))
        Box(Modifier.padding(vertical = 8.dp).width(300.dp).height(3.dp).background(Brush.horizontalGradient(0f to Color(0xFFF4F9FF), 0.3f to Color(0xFFF4F9FF), 0.42f to Holo.cyan, 1f to Color.Transparent)))
        Text("GRID COMBAT RACING", style = Holo.hint.copy(letterSpacing = 6.sp, fontSize = 12.sp))
    }
}

// ------------------------------------------------------------------ how to play

@Composable
fun HowTo(app: AppModel) {
    ScreenFrame("How to play", { app.go(Screen.MAIN) }) {
        Panel(Modifier.widthIn(max = 760.dp).verticalScroll(rememberScrollState())) {
            @Composable fun P(bold: String, rest: String) = Text(buildAnnotatedString { withStyle(SpanStyle(fontWeight = FontWeight.Bold)) { append(bold) }; append(" "); append(rest) }, style = Holo.body.copy(lineHeight = 20.sp))
            P("Your cycle leaves a wall of light behind it.", "Anyone who drives into a wall shatters, including you. Steering is fully analog, so you can carve arcs, cut across, and box people in.")
            P("Glancing:", "clip a wall or wake at a shallow angle and you bounce off it in a shower of sparks instead of shattering. The angle you hit at sets the angle you leave at, and a harder hit costs more speed. The faster you go, the shallower it has to be, and over 60° always shatters you.")
            P("Arena:", "last rider standing wins the round. Win enough rounds to take the match. After 70 seconds the deck edge starts closing in.")
            P("Deathmatch:", "everyone respawns a couple of seconds after shattering. Whoever has the most shatters when the clock runs out wins.")
            P("Race:", "laps around a skyway. Hitting a wake shatters you and you respawn a moment later. Bump rivals into walls, hit the blue chevrons for a burst of speed and the orange ramps for big air.")
            P("Stats:", "every cycle has Speed, Dexterity and Armor. Armor makes you heavier in a ram and lets you glance off walls at steeper angles and higher speeds. Jump hops over walls, and you can jump again the moment you land. Your wake follows you through the air, so a jump leaves an arch other riders can pass under. Some decks have raised levels: ride up the ramps, or drop off an edge. Driving into the side of a raised level is a crash. Boost drains the bar, brake tightens your turn. Ram people from the side to shove them.")
            Text(buildAnnotatedString {
                withStyle(SpanStyle(fontWeight = FontWeight.Bold)) { append("Pickups: ") }
                Pickups.ALL.values.forEachIndexed { i, p -> if (i > 0) append(", "); withStyle(SpanStyle(color = rgb(Paints.rgb(p.hex)))) { append(p.name) }; append(" (${p.desc.lowercase()})") }
                append(".")
            }, style = Holo.body.copy(lineHeight = 20.sp))
            P("Sharp turns:", "swipe sideways with your right hand (or press Q / E, or a controller's bumpers) for an instant 90° turn that leaves a square corner in your wake.")
            P("Touch:", "drag left or right anywhere on the left half to steer (like a wheel), or switch to tilt steering in Settings and hold the phone like a steering wheel. You ride at top speed by yourself. Hold a finger on the right side of the screen, or the BRAKE button, to slow down for a tight turn. JUMP sits under your thumb in the corner. Tap BOOST once to burn the charge bar for a kick past top speed; it lets go by itself. Settings has manual speed controls if you'd rather work the throttle yourself.")
            P("Keyboard and controllers:", "A/D or arrows steer, Q/E sharp turn, W/Shift boost, S brake, +/- throttle, Space jump, F item, Esc pause. Controllers work too.")
            P("Before each match", "the camera flies over the map and then settles behind your cycle. Offline, tap the screen to skip it.")
        }
    }
}

// ------------------------------------------------------------------ settings

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun SettingsScreen(app: AppModel) {
    val s = app.save.settings
    var confirmReset by remember { mutableStateOf(false) }
    ScreenFrame("Settings", { app.go(Screen.MAIN) }, right = { Credits(app.save.credits) }) {
        Panel(Modifier.widthIn(max = 720.dp).verticalScroll(rememberScrollState())) {
            Choice("Steering", listOf("drag" to "Touch wheel", "stick" to "Joystick", "tilt" to "Tilt", "buttons" to "Buttons"), s.control) { v -> app.setSettings { it.copy(control = v) }; if (v == "tilt") app.controls.calibrateTilt() }
            Text(when (s.control) { "drag" -> "Drag left and right anywhere on the left half."; "stick" -> "A joystick appears under your thumb: left/right steers, pull back to brake, push forward to accelerate."; "tilt" -> "Hold the phone like a steering wheel."; else -> "Left and right buttons, keyboard style." }, style = Holo.hint)
            Choice("Speed", listOf("auto" to "Automatic", "manual" to "Manual", "throttle" to "Throttle"), s.speed) { v -> app.setSettings { it.copy(speed = v) } }
            Text(when (s.speed) { "auto" -> "Always at top speed. Hold the open side of the screen (or BRAKE) to slow down."; "manual" -> "A slower default speed. Hold ACCEL for top speed, BRAKE to slow down."; else -> "The joystick's up and down, the tilt slider or a controller stick sets your speed." }, style = Holo.hint)
            Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                Box(Modifier.weight(1f)) { LabeledSlider("Steering sensitivity", s.steerSens.toFloat(), 0.6f..1.6f, "%.2f".format(s.steerSens)) { v -> app.setSettings { it.copy(steerSens = v.toDouble()) } } }
                Box(Modifier.weight(1f)) { LabeledSlider("Button size", s.btnScale.toFloat(), 0.8f..1.3f, "%.2f".format(s.btnScale)) { v -> app.setSettings { it.copy(btnScale = v.toDouble()) } } }
            }
            LabeledSwitch("Left-handed layout", s.mirror, "Steer with the right thumb, buttons on the left") { v -> app.setSettings { it.copy(mirror = v) } }
            Row(horizontalArrangement = Arrangement.spacedBy(16.dp), verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.weight(1f)) { LabeledSlider("Tilt sensitivity", s.tiltSens.toFloat(), 0.5f..2f, "%.2f".format(s.tiltSens)) { v -> app.setSettings { it.copy(tiltSens = v.toDouble()) } } }
                HoloButton("Calibrate tilt", small = true) { app.controls.calibrateTilt(); app.say("Tilt centred. Hold the phone how you'll play.") }
            }
            LabeledSwitch("Invert tilt", s.tiltInvert) { v -> app.setSettings { it.copy(tiltInvert = v) } }
            LabeledSwitch("Swipe to turn", s.swipeTurn, "A quick sideways swipe with your right hand is an instant 90° turn") { v -> app.setSettings { it.copy(swipeTurn = v) } }
            LabeledSwitch("Pickups in campaign events", s.campPickups) { v -> app.setSettings { it.copy(campPickups = v) } }
            LabeledSwitch("Vibration", s.haptics) { v -> app.setSettings { it.copy(haptics = v) } }
            LabeledSwitch("Name tags over riders", s.nameTags) { v -> app.setSettings { it.copy(nameTags = v) } }
            LabeledSwitch("Show frame rate", s.showFps) { v -> app.setSettings { it.copy(showFps = v) } }
            Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                Box(Modifier.weight(1f)) { LabeledSlider("Music", s.music.toFloat(), 0f..1f, "${(s.music * 100).toInt()}%") { v -> app.setSettings { it.copy(music = v.toDouble()) } } }
                Box(Modifier.weight(1f)) { LabeledSlider("Effects", s.sfx.toFloat(), 0f..1f, "${(s.sfx * 100).toInt()}%") { v -> app.setSettings { it.copy(sfx = v.toDouble()) } } }
                Box(Modifier.weight(1f)) { LabeledSlider("Motor", s.engine.toFloat(), 0f..1f, "${(s.engine * 100).toInt()}%") { v -> app.setSettings { it.copy(engine = v.toDouble()) } } }
            }
            Choice("Graphics", listOf("low" to "Low", "med" to "Medium", "high" to "High"), s.quality) { v -> app.setSettings { it.copy(quality = v) } }
            Text(when (s.quality) { "low" -> "Fastest: lower resolution and no smoothing of edges. For older phones."; "med" -> "Recommended for phones."; else -> "Full resolution and reflections in the arena deck. Needs a fast GPU." } + " The frame rate is kept steady by lowering the resolution a little when needed.", style = Holo.hint)
            LabeledSlider("Camera distance", s.camDist.toFloat(), 0.75f..1.5f, "%.2f".format(s.camDist)) { v -> app.setSettings { it.copy(camDist = v.toDouble()) } }
            FieldLabel("Updates")
            LabeledSwitch("Check for updates when the app opens", s.autoUpdate, "Asks GitHub at most every few hours") { v -> app.setSettings { it.copy(autoUpdate = v) } }
            val last = AppUpdater.lastChecked(app.ctx)
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                HoloButton("Check for updates now", small = true) { app.checkUpdates(true) }
                Text("Version ${BuildConfig.VERSION_NAME}" + if (last > 0) " · last checked ${android.text.format.DateUtils.getRelativeTimeSpanString(last)}" else "", style = Holo.hint)
            }
            FieldLabel("Custom TURN relay (advanced)")
            Text("Online rooms connect phones directly, with public relays as a fallback. If two players still can't connect, add your own TURN server here on both phones.", style = Holo.hint)
            TextBox(s.turnUrl, "turn:your.server:3478") { v -> app.setSettings { it.copy(turnUrl = v.trim()) } }
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Box(Modifier.weight(1f)) { TextBox(s.turnUser, "username") { v -> app.setSettings { it.copy(turnUser = v.trim()) } } }
                Box(Modifier.weight(1f)) { TextBox(s.turnPass, "password") { v -> app.setSettings { it.copy(turnPass = v.trim()) } } }
            }
            if (!confirmReset) HoloButton("Reset all progress", small = true) { confirmReset = true }
            else FlowRow(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Erase all credits, unlocks and campaign progress?", style = Holo.body.copy(color = Holo.bad), modifier = Modifier.align(Alignment.CenterVertically))
                HoloButton("Erase", small = true) { app.store.update { SaveData.fresh().copy(settings = it.settings) }; confirmReset = false; app.say("Progress erased"); app.go(Screen.MAIN) }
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
        BasicTextField(text, { v -> text = v.take(max); onChange(text) }, singleLine = true, textStyle = Holo.body.copy(fontSize = if (big) 22.sp else 14.sp, fontWeight = if (big) FontWeight.Black else FontWeight.Normal, letterSpacing = if (big) 4.sp else 0.sp), cursorBrush = SolidColor(Holo.cyan), modifier = Modifier.fillMaxWidth())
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

/** An event is open once the one before it is cleared. */
private fun unlocked(save: SaveData, mode: String, id: String): Boolean {
    val all = Campaign.forMode(mode).tiers.flatMap { it.events }
    val i = all.indexOfFirst { it.id == id }
    return i <= 0 || save.cleared(mode, all[i - 1].id)
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun CampaignScreen(app: AppModel) {
    val mode = app.campaignMode
    val c = Campaign.forMode(if (mode == "cast") "arena" else mode)
    var open by remember { mutableStateOf<Pair<Int, CampaignEvent>?>(null) }
    ScreenFrame("Campaign", { app.go(Screen.MAIN) }, right = { Credits(app.save.credits) }) {
        Tabs(listOf("arena" to Campaign.ARENA.name, "race" to Campaign.RACE.name, "cast" to "Cast"), mode) { app.campaignMode = it; app.audio.synth.click() }
        Gap(h = 12.dp)
        if (mode == "cast") { Column(Modifier.verticalScroll(rememberScrollState())) { CastList(app.save) }; return@ScreenFrame }
        Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(14.dp)) {
            c.tiers.forEachIndexed { ti, t ->
                Text(t.name.uppercase() + if (t.reward in app.save.rewards) "  ✓" else "", style = Holo.label)
                Story.CHAPTERS[t.reward]?.let { Text(it, style = Holo.body.copy(color = Holo.dim, fontSize = 13.sp)) }
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    for (e in t.events) {
                        val unl = unlocked(app.save, mode, e.id); val done = app.save.cleared(mode, e.id)
                        val map = if (mode == "arena") Arenas.byId(e.map).name else Tracks.byId(e.map).name
                        Column(Modifier.width(200.dp).background(if (done) Color(0xD60E2A2A) else Holo.panel2).border(1.dp, if (e.rival != null) Holo.orange.copy(alpha = 0.6f) else Holo.line2)
                            .clickable { if (unl) { app.audio.synth.click(); open = ti to e } else app.say("Finish the previous event first") }.padding(12.dp)) {
                            Text((if (unl) "" else "🔒 ") + e.title.uppercase() + if (done) "  ✓" else "", style = Holo.heading.copy(fontSize = 14.sp, color = if (unl) Holo.text else Holo.dim))
                            Text("$map · ${e.bots + 1} riders" + if (e.rival != null) " · Rival" else "", style = Holo.hint)
                            Text(goalText(mode, e), style = Holo.hint)
                        }
                    }
                }
                Text("Tier reward: ${Campaign.REWARD_TEXT[t.reward]}", style = Holo.hint)
            }
        }
    }
    open?.let { (ti, e) ->
        val rv = e.rival?.let { Campaign.RIVALS[it] }
        Modal(onDismiss = { open = null }) {
            Text(e.title.uppercase(), style = Holo.heading.copy(fontSize = 22.sp))
            val map = if (mode == "arena") Arenas.byId(e.map).name else Tracks.byId(e.map).name
            val replay = app.save.cleared(mode, e.id)
            Text("$map · ${goalText(mode, e)} · ${listOf("Street", "Circuit", "Circuit", "Hyper").getOrElse(ti) { "Circuit" }} class · Reward ◈ ${if (replay) "${Math.round(e.credits * 0.3)} (replay)" else e.credits}", style = Holo.hint)
            Text(e.blurb, style = Holo.body)
            Story.BEFORE[e.id]?.let { Dialogue(it, app.save.name) }
            Story.ALLY_RIDES[e.id]?.let { a -> Story.character(a)?.let { Text("${it.name} rides with you in this one.", style = Holo.body.copy(color = Holo.good, fontWeight = FontWeight.Bold)) } }
            if (rv != null) Column(Modifier.fillMaxWidth().background(Holo.panel2).padding(12.dp)) {
                Text("${rv.emblem} ${rv.name}", style = Holo.heading.copy(color = rgb(Paints.rgb(rv.trail)), fontSize = 15.sp))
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
    Box(Modifier.fillMaxSize().background(Color(0xD601050C)).clickable(remember { androidx.compose.foundation.interaction.MutableInteractionSource() }, null) { onDismiss() }, contentAlignment = Alignment.Center) {
        Panel(Modifier.widthIn(max = 520.dp).padding(16.dp).clickable(remember { androidx.compose.foundation.interaction.MutableInteractionSource() }, null) {}.verticalScroll(rememberScrollState()), content = content)
    }
}

