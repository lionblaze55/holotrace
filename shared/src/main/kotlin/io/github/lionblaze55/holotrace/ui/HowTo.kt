/*
 * How to play: four tabs to glance at. Training is where the game is taught (core/match/Training.kt),
 * so everything here is one short line; the wiki has the details.
 */
package io.github.lionblaze55.holotrace.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import io.github.lionblaze55.holotrace.core.data.Paints
import io.github.lionblaze55.holotrace.core.data.Pickups
import io.github.lionblaze55.holotrace.core.input.Act
import io.github.lionblaze55.holotrace.core.input.Binds
import io.github.lionblaze55.holotrace.core.match.Settings

@Composable
fun HowTo(app: AppModel) {
    var tab by remember { mutableStateOf("basics") }
    ScreenFrame("How to play", { app.go(Screen.MAIN) }, right = {
        HoloButton("Start training", small = true, primary = true) { app.train() }
    }) {
        Tabs(listOf("basics" to "Basics", "controls" to "Controls", "pickups" to "Pickups", "modes" to "Modes"), tab) {
            tab = it; app.audio.synth.sfx.click()
        }
        Panel(Modifier.padding(top = 10.dp).widthIn(max = 760.dp).verticalScroll(rememberScrollState())) {
            when (tab) {
                "basics" -> Basics()
                "controls" -> if (app.platform.touch) TouchControls(app.save.settings) else DesktopControls(app)
                "pickups" -> for (p in Pickups.ALL.values) Line(p.name, p.desc, rgb(Paints.rgb(p.hex)))
                "modes" -> Modes()
            }
        }
    }
}

/** One thing to know: what it is, beside a diamond in [colour], and a few words about it. */
@Composable
private fun Line(name: String, text: String, colour: Color = Holo.cyan) = Row(
    Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically,
) {
    Dot(colour)
    Text(name, Modifier.width(118.dp), style = Holo.body.copy(fontWeight = FontWeight.Black))
    Text(text, Modifier.weight(1f), style = Holo.body)
}

@Composable
private fun Basics() {
    Line("Wakes", "Every rider leaves a wall of light. Hit one and you shatter.", Holo.orange)
    Line("Jump", "Clears any wake, even your own.")
    Line("Glance", "Hit a wall at a shallow angle and you bounce off.")
    Line("Ram", "Hit a rider hard from the side to shatter them.", Holo.orange)
    Line("Slow down", "The slower you ride, the tighter you turn.")
    Line("Boost", "Burns charge. It refills when you let go.")
}

@Composable
private fun TouchControls(s: Settings) {
    val stick = s.control == "stick"
    val steerSide = if (s.mirror) "right" else "left"
    Line("Steer", when (s.control) {
        "tilt" -> "Tip the phone like a steering wheel"
        "drag" -> "Slide your $steerSide thumb sideways"
        else -> "Put your $steerSide thumb down and push sideways"
    })
    Line("Slow down", if (stick) "Pull the stick back" else "Hold BRAKE")
    if (s.swipeTurn) Line("Sharp turn", "Swipe sideways with your other thumb")
    Line("Jump", if (s.shakeJump) "Tap JUMP, or shake the phone" else "Tap JUMP")
    Line("Boost", "Tap BOOST")
    Line("Use a pickup", "Tap the button it shows up on")
    Text("Steering and button size are in Settings.", style = Holo.hint)
}

/** Every key and button as the player has them set. */
@Composable
private fun DesktopControls(app: AppModel) {
    val devices = app.controls.rebindable
    val widths = listOf(150.dp, 190.dp)
    @Composable fun row(cells: List<String>, head: Boolean = false) = Row(Modifier.fillMaxWidth()) {
        cells.forEachIndexed { i, text ->
            val m = if (i < widths.size) Modifier.width(widths[i]) else Modifier.weight(1f)
            Text(text, m, style = if (head) Holo.label else if (i == 0) Holo.body.copy(fontWeight = FontWeight.Black) else Holo.body)
        }
    }
    row(listOf("") + devices.map { it.label.uppercase() }, head = true)
    for (act in Act.entries) row(listOf(act.label) + devices.map { d ->
        val keys = Binds.from(app.save.settings.binds[d.id], d.defaults).codes.getValue(act).joinToString(" or ") { d.name(it) }
        // the stick always does these too
        when { d.id != "pad" -> keys; act == Act.LEFT || act == Act.RIGHT -> "$keys or left stick"; act == Act.SLOW -> "$keys or stick back"; else -> keys }
    })
    row(listOf("Pause", "Esc", "Start"))
    Text("Change any of them in Settings, under Keys and buttons.", style = Holo.hint)
}

@Composable
private fun Modes() {
    Line("Deathmatch", "Most shatters when the clock runs out wins. You respawn.", Holo.orange)
    Line("Arena rounds", "Last rider standing wins. After 70 seconds the edge closes in.", Holo.orange)
    Line("Race", "First to finish the laps wins. Shattering only costs you time.", Holo.orange)
    Text("IN A RACE", style = Holo.label, modifier = Modifier.padding(top = 4.dp))
    Line("Blue chevrons", "A burst of speed")
    Line("Orange ramps", "Big air")
    Line("Blockades", "Jump the low ones, ride round the tall ones")
    Line("Slipstream", "Sit behind another rider for a tow")
}
