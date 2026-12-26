/*
 * How the campaign story is shown: lines of dialogue with each speaker's mark and colour, and the
 * cast of people you've met.
 */
package io.github.lionblaze55.holotrace.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.lionblaze55.holotrace.core.data.Campaign
import io.github.lionblaze55.holotrace.core.data.Line
import io.github.lionblaze55.holotrace.core.data.Paints
import io.github.lionblaze55.holotrace.core.data.Story
import io.github.lionblaze55.holotrace.core.match.SaveData

/** A speaker's mark: their emblem in a diamond of their colour. */
@Composable
fun Portrait(id: String, size: Int = 34) {
    val c = Story.character(id)
    val col = rgb(Paints.rgb(Story.speaker(id).second))
    Box(Modifier.size(size.dp), contentAlignment = Alignment.Center) {
        Dot(col.copy(alpha = 0.3f), size.dp)
        Text(emblemText(c?.emblem ?: "◆"), style = Holo.heading.copy(color = col, fontSize = (size * 0.45f).sp))
    }
}

/** A conversation: one line per row, the speaker's name in their colour. */
@Composable
fun Dialogue(lines: List<Line>, you: String) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        for (l in lines) {
            val (name, hex) = Story.speaker(l.who)
            Row(Modifier.fillMaxWidth().background(Holo.panel2).padding(10.dp), horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.Top) {
                Portrait(l.who)
                Column {
                    Text(name.uppercase(), style = Holo.label.copy(color = rgb(Paints.rgb(hex)), fontSize = 11.sp))
                    Text(Story.fill(l.text, you), style = Holo.body.copy(lineHeight = 19.sp))
                }
            }
        }
    }
}

/** True once you've reached the event where you meet [c]. */
fun met(save: SaveData, first: String): Boolean {
    val mode = if (first.startsWith("r")) "race" else "arena"
    val all = Campaign.forMode(mode).tiers.flatMap { it.events }
    val i = all.indexOfFirst { it.id == first }
    return i <= 0 || save.cleared(mode, all[i - 1].id) || save.cleared(mode, first)
}

/** Everyone you've met so far, allies first. People you haven't met yet are shown as unknown. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun CastList(save: SaveData) {
    FlowRow(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        for (c in Story.CAST.sortedBy { if (it.ally) 0 else 1 }) {
            val known = met(save, c.first)
            Column(Modifier.width(260.dp).background(Holo.panel2).padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    if (known) Portrait(c.id, 40) else Box(Modifier.size(40.dp), contentAlignment = Alignment.Center) {
                        Text("?", style = Holo.heading.copy(color = Holo.dim, fontSize = 20.sp))
                    }
                    Column {
                        Text(if (known) c.name.uppercase() else "???", style = Holo.heading.copy(fontSize = 14.sp, color = if (known) rgb(Paints.rgb(c.hex)) else Holo.dim))
                        Text(
                            if (known) c.role + if (c.ally) " · Ally"
                                else if (c.id == "wren" && save.cleared("race", "r8")) " · Ally" else " · Rival" else "Not met yet",
                            style = Holo.hint,
                        )
                    }
                }
                if (known) Text(c.bio, style = Holo.hint)
            }
        }
    }
}

