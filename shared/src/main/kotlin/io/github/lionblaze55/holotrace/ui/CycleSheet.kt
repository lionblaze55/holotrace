/*
 * The driving numbers for a cycle, worked out from its stat bars, for the garage's Cycle tab.
 *
 * This file has no Android parts, so the desktop screenshot tool (:shots) can draw it.
 */
package io.github.lionblaze55.holotrace.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import io.github.lionblaze55.holotrace.core.data.Chassis
import io.github.lionblaze55.holotrace.core.data.Rules
import io.github.lionblaze55.holotrace.core.sim.Physics
import kotlin.math.roundToInt

/** What [chassis]'s stats mean on the track, at the normal speed class. */
@Composable
fun CycleSheet(chassis: Chassis) {
    val s = Rules.computeStats(chassis.id)
    @Composable fun line(label: String, value: String) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text(label, style = Holo.hint, modifier = Modifier.weight(1f))
            Text(value, style = Holo.body.copy(fontWeight = FontWeight.Bold))
        }
    }
    Column(Modifier.fillMaxWidth().background(Holo.panel2).padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(chassis.name.uppercase() + " ON THE TRACK", style = Holo.label)
        line("Top speed", "${(s.vmax * 3.6).roundToInt()} km/h")
        line("Acceleration", "%.1f".format(s.accel))
        line("Turning", "${Math.toDegrees(s.turn).roundToInt()}°/s")
        // the steepest wall you can glance off at full speed, which armor widens
        line("Glance at top speed", "${Math.toDegrees(Physics.glanceLimit(1.0, s.armor)).roundToInt()}°")
        line("Weight in a ram", "%.2f".format(s.mass))
        line("Boost charge", "${s.boostCap.roundToInt()}")
        line("Boost refill", "${(s.boostRefill * 100).roundToInt()}%")
    }
}
