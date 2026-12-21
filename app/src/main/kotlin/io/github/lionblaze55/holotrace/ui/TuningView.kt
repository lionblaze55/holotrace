/*
 * The garage's Tuning tab: the cycle's four stats as bars of ten, each with − and + buttons.
 * Each stat is tied to one other: raising it takes a step from that stat, and lowering it gives the
 * step back (see Tune), so the bars always add up to the same total. Under them, the driving numbers as tuned.
 *
 * This file has no Android parts, so the desktop screenshot tool (:shots) can draw it. Garage.kt
 * connects it to the app.
 */
package io.github.lionblaze55.holotrace.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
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
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.lionblaze55.holotrace.core.data.Chassis
import io.github.lionblaze55.holotrace.core.data.Rules
import io.github.lionblaze55.holotrace.core.data.Tune
import io.github.lionblaze55.holotrace.core.sim.Physics
import kotlin.math.abs
import kotlin.math.roundToInt

/** Short stat names, for "costs" lines. */
private val SHORT = mapOf("top" to "Speed", "accel" to "Accel", "handling" to "Handling", "armor" to "Armor")

/**
 * The tuning bars for [chassis] tuned by [tune]. [onChange] gets the new tune when a button is
 * pressed; [onReset] puts it back to stock.
 */
@Composable
fun TuningPanel(chassis: Chassis, tune: Tune, onChange: (Tune) -> Unit, onReset: () -> Unit) {
    // what the last press did, e.g. "Top speed +1 · Acceleration −1"
    var last by remember { mutableStateOf<String?>(null) }
    fun press(id: String, up: Boolean) {
        val other = (if (up) tune.payer(chassis, id) else tune.taker(chassis, id)) ?: return
        val name = { s: String -> Tune.stat(s).name }
        last = if (up) "${name(id)} +1  ·  ${name(other)} −1" else "${name(id)} −1  ·  ${name(other)} +1"
        onChange(if (up) tune.plus(chassis, id) else tune.minus(chassis, id))
    }
    Column(Modifier.fillMaxWidth().background(Holo.panel2).padding(12.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Text(chassis.name.uppercase() + " TUNING", style = Holo.label)
        Text(last ?: "Every stat is tied to one other: raising it costs that one a step.", style = Holo.hint.copy(color = if (last != null) Holo.text else Holo.dim, fontSize = 12.sp))
        for (st in Tune.STATS) {
            val base = chassis[st.id]; val now = tune.bar(chassis, st.id); val moved = tune[st.id]
            Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                Row(verticalAlignment = Alignment.Bottom, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(st.name, style = Holo.body.copy(fontWeight = FontWeight.Bold, fontSize = 13.sp))
                    Text("+ costs ${SHORT.getValue(st.costs)}: ${st.why}", style = Holo.hint.copy(fontSize = 10.5.sp), maxLines = 1, modifier = Modifier.weight(1f))
                    Text(
                        if (moved == 0) "$now" else "$now (${if (moved > 0) "+" else "−"}${abs(moved)})",
                        style = Holo.body.copy(fontSize = 12.sp, fontWeight = FontWeight.Bold, color = if (moved > 0) Holo.good else if (moved < 0) Holo.orange else Holo.text),
                        textAlign = TextAlign.End,
                    )
                }
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    HoloButton("−", small = true, enabled = tune.taker(chassis, st.id) != null) { press(st.id, false) }
                    StatBar(base, now, Modifier.weight(1f))
                    HoloButton("+", small = true, enabled = tune.payer(chassis, st.id) != null) { press(st.id, true) }
                }
            }
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("Every cycle has 20 points. Each stat moves up to three steps either way, from 0 to 10.", style = Holo.hint.copy(fontSize = 11.5.sp), modifier = Modifier.weight(1f))
            HoloButton("Reset", small = true, enabled = tune != Tune()) { last = null; onReset() }
        }
    }
}

/**
 * Ten segments: the stock bar in cyan, steps gained in green, steps given up as orange outlines.
 * [base] is the chassis's bar and [now] the tuned one.
 */
@Composable
private fun StatBar(base: Int, now: Int, modifier: Modifier) {
    Row(modifier.height(14.dp), horizontalArrangement = Arrangement.spacedBy(3.dp)) {
        for (i in 1..10) {
            val m = Modifier.weight(1f).height(14.dp)
            when {
                i <= minOf(base, now) -> Box(m.background(Holo.cyan))
                i <= now -> Box(m.background(Holo.good))
                i <= base -> Box(m.background(Holo.orange.copy(alpha = 0.18f)).border(1.dp, Holo.orange))
                else -> Box(m.background(Color(0x14FFFFFF)))
            }
        }
    }
}

/**
 * The driving numbers for [chassis] as tuned by [tune], with how far tuning moved each (green
 * where it helps, orange where it costs).
 */
@Composable
fun TuneSheet(chassis: Chassis, tune: Tune) {
    val base = Rules.computeStats(chassis.id, Tune(), false)
    val now = Rules.computeStats(chassis.id, tune, false)
    @Composable fun line(label: String, v: Double, b: Double, fmt: (Double) -> String) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text(label, style = Holo.hint, modifier = Modifier.weight(1f))
            val diff = v - b
            if (abs(diff) > 1e-6) Text((if (diff > 0) "+" else "−") + fmt(abs(diff)) + "  ", style = Holo.hint.copy(color = if (diff > 0) Holo.good else Holo.orange, fontSize = 11.sp))
            Text(fmt(v), style = Holo.body.copy(fontWeight = FontWeight.Bold))
        }
    }
    Column(Modifier.fillMaxWidth().background(Holo.panel2).padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(chassis.name.uppercase() + " AS TUNED", style = Holo.label)
        line("Top speed", now.vmax * 3.6, base.vmax * 3.6) { "${it.roundToInt()} km/h" }
        line("Acceleration", now.accel, base.accel) { "%.1f".format(it) }
        line("Turning", Math.toDegrees(now.turn), Math.toDegrees(base.turn)) { "${it.roundToInt()}°/s" }
        // the steepest wall you can glance off at full speed, which armor widens
        line("Glance at top speed", Math.toDegrees(Physics.glanceLimit(1.0, now.armor)), Math.toDegrees(Physics.glanceLimit(1.0, base.armor))) { "${it.roundToInt()}°" }
        line("Weight in a ram", now.mass, base.mass) { "%.2f".format(it) }
    }
}
