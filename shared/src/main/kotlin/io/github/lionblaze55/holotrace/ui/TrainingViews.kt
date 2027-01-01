/*
 * What training shows: the panel for the lesson that's on, and the one at the end. The lessons
 * themselves are in core/match/Training.kt; the words are here because they name the player's own
 * controls.
 */
package io.github.lionblaze55.holotrace.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.lionblaze55.holotrace.core.input.Act
import io.github.lionblaze55.holotrace.core.input.Binds
import io.github.lionblaze55.holotrace.core.match.Lesson
import io.github.lionblaze55.holotrace.game.LessonHud
import io.github.lionblaze55.holotrace.platform.Rebindable

/** What a lesson is called, and what to do. */
private class Words(val title: String, val text: String)

/** The words for [l] on this device. */
private fun words(app: AppModel, l: Lesson): Words {
    val s = app.save.settings
    val touch = app.platform.touch
    /** What does each of [acts] on [d]. */
    fun names(d: Rebindable, vararg acts: Act) = acts.joinToString(" and ") { d.name(Binds.from(s.binds[d.id], d.defaults).codes.getValue(it).first()) }
    fun key(vararg acts: Act) = names(app.controls.rebindable.first(), *acts)
    /** The keyboard's keys for [acts], then the controller's buttons. */
    fun keys(vararg acts: Act) = "${key(*acts)}, or ${names(app.controls.rebindable.last(), *acts)} on a controller"
    return when (l) {
        Lesson.STEER -> Words("Steer", when {
            !touch -> "Turn left, then right, with ${key(Act.LEFT, Act.RIGHT)}, or the left stick on a controller."
            s.control == "tilt" -> "Tip the phone left, then right, like a steering wheel."
            s.control == "drag" -> "Slide your steering thumb left, then right."
            else -> "Put your steering thumb down and push left, then right."
        })
        Lesson.SLOW -> Words("Slow down", "You ride flat out by yourself. " + when {
            !touch -> "Hold ${key(Act.SLOW)}, or pull the left stick back, to slow down for a tight turn."
            s.control == "stick" -> "Pull the stick back to slow down for a tight turn."
            else -> "Hold BRAKE to slow down for a tight turn."
        })
        Lesson.SHARP -> Words("Sharp turns", if (touch) "Swipe sideways with your other thumb for an instant 90° turn. Do three." else "Press ${keys(Act.SHARP_LEFT, Act.SHARP_RIGHT)}, for an instant 90° turn. Do three.")
        Lesson.BOOST -> Words("Boost", (if (touch) "Tap BOOST" else "Hold ${keys(Act.BOOST)},") + " to go past top speed. It burns charge, which refills by itself.")
        Lesson.JUMP -> Words("Jump", "Every rider leaves a wall of light, and riding into one shatters you. " + (if (touch) "Tap JUMP" else "Press ${keys(Act.JUMP)},") + " just before this one.")
        Lesson.GLANCE -> Words("Glance off", "Hit a wall at a shallow angle and you bounce off it. Ride along this one and lean into it gently.")
        Lesson.PICKUP -> Words("Pick something up", "Ride through one of the glowing pickups ahead.")
        Lesson.ITEM -> Words("Use it", "You're holding Surge, a burst of speed. " + if (touch) "Tap the SURGE button." else "Press ${keys(Act.ITEM)}.")
        Lesson.RIVAL -> Words("Shatter a rider", "Your wake is your weapon. Find the other rider on the map, then cut across in front of them, or ram them hard from the side.")
    }
}

/** The lesson that's on: what to do, how much of it is done and how many are left. Sits at the top, between the title and the map. */
@Composable
fun LessonPanel(app: AppModel, l: LessonHud) {
    val w = words(app, l.lesson)
    val done = l.progress >= 1
    val edge = when { done -> Holo.good; l.now -> Holo.orange; else -> Holo.line }
    BoxWithConstraints(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing).padding(top = 10.dp), contentAlignment = Alignment.TopCenter) {
        // the pause button and the map are on the right, so it stays clear of them on a phone
        val width = (maxWidth - 440.dp).coerceIn(280.dp, 460.dp)
        Column(
            Modifier.width(width).background(Color(0xD9030914)).border(if (l.now || done) 2.dp else 1.dp, edge).padding(horizontal = 14.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(5.dp),
        ) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                Text(w.title.uppercase(), style = Holo.heading.copy(fontSize = 18.sp, fontWeight = FontWeight.Black))
                Text("${l.number} / ${l.count}", style = Holo.hint.copy(fontSize = 12.sp))
            }
            Text(
                when {
                    done -> "Done."
                    l.now -> "Now!"
                    else -> w.text
                },
                style = Holo.body.copy(fontSize = 14.sp, lineHeight = 19.sp, fontWeight = if (l.now) FontWeight.Black else FontWeight.Medium),
            )
            Box(Modifier.fillMaxWidth().height(4.dp).background(Color(0x22FFFFFF))) {
                Box(Modifier.fillMaxWidth(l.progress.coerceIn(0f, 1f)).height(4.dp).background(if (done) Holo.good else Holo.cyan))
            }
        }
    }
}

/** After the last lesson. */
@Composable
fun TrainedPanel(app: AppModel) {
    LaunchedEffect(Unit) { app.audio.synth.sfx.win() }
    Box(Modifier.fillMaxSize().background(Color(0x9901050C)), contentAlignment = Alignment.Center) {
        Panel(Modifier.width(460.dp).focusArea(dialog = true)) {
            Text("READY TO RIDE", style = Holo.heading.copy(fontSize = 26.sp, fontWeight = FontWeight.Black))
            Text("That's every move in the game. Try them against bots, or take them online.", style = Holo.body)
            Text("Races add three things: jump the low blockades, ride over the blue chevrons for speed, and sit behind another rider for a tow.", style = Holo.hint)
            HoloButton("Quick Play", Modifier.fillMaxWidth(), primary = true) { app.quickPlay() }
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                HoloButton("Train again", Modifier.weight(1f)) { app.train() }
                HoloButton("Main menu", Modifier.weight(1f)) { app.go(Screen.MAIN) }
            }
        }
    }
}
