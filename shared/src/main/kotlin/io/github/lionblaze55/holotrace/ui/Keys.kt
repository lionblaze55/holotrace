/*
 * Settings, Keys and buttons: which key or controller button does what, and changing it. Only on
 * computers (see PlayerControls.rebindable); a phone's are fixed.
 */
package io.github.lionblaze55.holotrace.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import io.github.lionblaze55.holotrace.core.input.Act
import io.github.lionblaze55.holotrace.core.input.Binds
import io.github.lionblaze55.holotrace.platform.Rebindable

/** One key on the screen: [device]'s key number [slot] for [act]. */
private data class Slot(val device: String, val act: Act, val slot: Int)

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun KeysScreen(app: AppModel) {
    val devices = app.controls.rebindable
    val saved = app.save.settings.binds
    /** The key being changed: the next press on its device takes its place. */
    var waiting by remember { mutableStateOf<Slot?>(null) }
    fun stop() { devices.forEach { it.stopListening() }; waiting = null }
    fun change(d: Rebindable, at: Slot) {
        stop(); waiting = at
        d.listen { code ->
            waiting = null
            if (code == null) return@listen
            val now = Binds.from(app.save.settings.binds[d.id], d.defaults)
            now.act(code)?.takeIf { it != at.act }?.let { app.say("Swapped with ${it.label}") }
            app.setSettings { it.copy(binds = it.binds + (d.id to now.change(at.act, at.slot, code).saved())) }
        }
    }
    DisposableEffect(Unit) { onDispose { stop() } }

    ScreenFrame("Keys and buttons", { app.back() }) {
        Panel(Modifier.widthIn(max = 1040.dp).verticalScroll(rememberScrollState())) {
            Text("Pick one, then press what you want there instead. If that already does something, the two swap. Esc or Start backs out.", style = Holo.hint)
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Text("", Modifier.weight(0.6f), style = Holo.hint)
                for (d in devices) Text(d.label.uppercase(), Modifier.weight(1f), style = Holo.label)
            }
            for (act in Act.entries) Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(act.label, Modifier.weight(0.6f), style = Holo.body)
                for (d in devices) FlowRow(Modifier.weight(1f), horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Binds.from(saved[d.id], d.defaults).codes.getValue(act).forEachIndexed { i, code ->
                        val at = Slot(d.id, act, i)
                        HoloButton(if (waiting == at) "Press one" else d.name(code), small = true, primary = waiting == at) {
                            if (waiting == at) stop() else change(d, at)
                        }
                    }
                }
            }
            Text("The left stick always steers and slows you down, and Esc and Start always pause. Controller buttons go by their names on an Xbox controller.", style = Holo.hint)
            HoloButton("Put the defaults back", small = true, enabled = saved.isNotEmpty()) { stop(); app.setSettings { it.copy(binds = emptyMap()) } }
        }
    }
}
