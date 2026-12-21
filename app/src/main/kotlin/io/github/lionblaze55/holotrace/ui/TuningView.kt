/*
 * The garage's Tuning tab: a handful of presets to pick from, each trading three steps of one stat
 * for three of its partner (see Tune), the six stat bars as tuned, and the driving numbers.
 *
 * This file has no Android parts, so the desktop screenshot tool (:shots) can draw it. Garage.kt
 * connects it to the app.
 */
package io.github.lionblaze55.holotrace.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.lionblaze55.holotrace.core.data.Chassis
import io.github.lionblaze55.holotrace.core.data.Rules
import io.github.lionblaze55.holotrace.core.data.Tune
import io.github.lionblaze55.holotrace.core.sim.Physics
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * The tuning presets for [chassis], with [tune] picked, and the six stat bars as tuned. [onChange]
 * gets the preset's tune when one is tapped.
 */
@Composable
fun TuningPanel(chassis: Chassis, tune: Tune, onChange: (Tune) -> Unit) {
    val picked = tune.preset
    Column(Modifier.fillMaxWidth().background(Holo.panel2).padding(12.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Text(chassis.name.uppercase() + " TUNING", style = Holo.label)
        // stock on its own, then the presets two to a row, each pair one dial turned either way
        for (row in listOf(Tune.PRESETS.take(1)) + Tune.PRESETS.drop(1).chunked(2)) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                for (p in row) PresetCard(p, p == picked, chassis, Modifier.weight(1f)) { onChange(p.tune) }
            }
        }
        for (st in Tune.STATS) {
            val base = chassis[st.id]; val now = tune.bar(chassis, st.id)
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(st.name, style = Holo.hint.copy(fontSize = 12.sp), modifier = Modifier.width(92.dp))
                StatBar(base, now, Modifier.weight(1f))
                Text("$now", style = Holo.body.copy(fontSize = 12.sp, fontWeight = FontWeight.Bold, color = if (now > base) Holo.good else if (now < base) Holo.orange else Holo.text), textAlign = TextAlign.End, modifier = Modifier.width(22.dp))
            }
        }
    }
}

/** One preset to tap: its name, what it's for and what it trades on [chassis]; outlined when [on]. */
@Composable
private fun PresetCard(p: Tune.Preset, on: Boolean, chassis: Chassis, modifier: Modifier, pick: () -> Unit) {
    val d = Tune.DIALS.firstOrNull { p.tune[it.id] != 0 }
    Column(
        modifier.background(if (on) Holo.cyan.copy(alpha = 0.14f) else Holo.panel).border(if (on) 2.dp else 1.dp, if (on) Holo.cyan else Holo.line2)
            .clickable { pick() }.padding(horizontal = 10.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        Text(p.name.uppercase(), style = Holo.heading.copy(fontSize = 13.sp, color = if (on) Holo.cyan else Holo.text))
        Text(p.desc, style = Holo.hint.copy(fontSize = 11.sp, lineHeight = 14.sp))
        if (d != null) {
            val (up, down) = if (p.tune[d.id] > 0) d.high to d.low else d.low to d.high
            Text(buildAnnotatedString {
                withStyle(SpanStyle(color = Holo.good)) { append("+3 ${Tune.stat(up).name}") }
                append("   ")
                withStyle(SpanStyle(color = Holo.orange)) { append("−3 ${Tune.stat(down).name}") }
            }, style = Holo.hint.copy(fontSize = 11.sp))
        }
    }
}

/** Ten segments: the stock bar in cyan, steps gained in green, steps given up as orange outlines. */
@Composable
private fun StatBar(base: Int, now: Int, modifier: Modifier) {
    Row(modifier.height(12.dp), horizontalArrangement = Arrangement.spacedBy(3.dp)) {
        for (i in 1..10) {
            val m = Modifier.weight(1f).height(12.dp)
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
        line("Boost charge", now.boostCap, base.boostCap) { "${it.roundToInt()}" }
        line("Boost refill", now.boostRefill * 100, base.boostRefill * 100) { "${it.roundToInt()}%" }
    }
}
