/*
 * The main menu's layout: the logo and every destination in a two-column grid, sized so the whole
 * menu fits a phone held sideways without scrolling. The cycle on its stand shows through on the
 * right (the game view is under the UI).
 *
 * This file has no Android parts, so the desktop screenshot tool (:shots) can draw it. Menus.kt
 * connects it to the app.
 */
package io.github.lionblaze55.holotrace.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/** Where a main menu button goes. */
enum class MenuItem { MULTIPLAYER, CAMPAIGN, QUICK_PLAY, GARAGE, SETTINGS, TRAINING, HOW_TO, QUIT }

/**
 * The main menu. [rider] is the player's emblem and name, drawn in [riderColour]; [cycle] is the
 * name of the cycle they ride. [onPick] is called with the button tapped. The column scrolls only
 * if the screen is shorter than the menu, which a phone's isn't.
 */
@Composable
fun MainMenuView(version: String, rider: AnnotatedString, riderColour: Color, cycle: String, modifier: Modifier = Modifier, onPick: (MenuItem) -> Unit) {
    Box(modifier.fillMaxSize().padding(horizontal = 22.dp, vertical = 12.dp)) {
        HoloButton("Quit", Modifier.align(Alignment.TopEnd), small = true) { onPick(MenuItem.QUIT) }
        Column(Modifier.align(Alignment.CenterStart).widthIn(300.dp, 470.dp).verticalScroll(rememberScrollState()).focusArea(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Logo()
            HoloButton("Multiplayer", Modifier.fillMaxWidth(), primary = true, big = true, sub = "Online room codes and LAN, bots fill empty seats") {
                onPick(MenuItem.MULTIPLAYER)
            }
            // each pair shares a row; IntrinsicSize keeps the two the same height when one line wraps
            Row(Modifier.height(IntrinsicSize.Min), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                HoloButton("Campaign", Modifier.weight(1f).fillMaxHeight(), sub = "Arena League, Skyway Circuit") { onPick(MenuItem.CAMPAIGN) }
                HoloButton("Quick Play", Modifier.weight(1f).fillMaxHeight(), sub = "Any mode against bots") { onPick(MenuItem.QUICK_PLAY) }
            }
            Row(Modifier.height(IntrinsicSize.Min), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                HoloButton("Garage", Modifier.weight(1f).fillMaxHeight(), sub = "Cycle, body, paint, rider") { onPick(MenuItem.GARAGE) }
                HoloButton("Settings", Modifier.weight(1f).fillMaxHeight(), sub = "Controls, sound, graphics") { onPick(MenuItem.SETTINGS) }
            }
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                HoloButton("Training", small = true) { onPick(MenuItem.TRAINING) }
                HoloButton("How to play", small = true) { onPick(MenuItem.HOW_TO) }
                Text(buildAnnotatedString {
                    append("v$version · ")
                    withStyle(SpanStyle(color = riderColour)) { append(rider) }
                    append(" on a $cycle")
                }, style = Holo.hint, maxLines = 1)
            }
        }
    }
}

/** HOLOTRACE in two colours over a thin rule. */
@Composable
fun Logo() {
    Column(Modifier.background(Brush.horizontalGradient(listOf(Color(0xF2030814), Color(0xE6030814), Color(0x00030814))))
        .padding(start = 0.dp, end = 70.dp, top = 4.dp, bottom = 5.dp)) {
        Text(buildAnnotatedString {
            withStyle(SpanStyle(color = Color(0xFFF4F9FF))) { append("HOLO") }
            withStyle(SpanStyle(color = Holo.cyan)) { append("TRACE") }
        }, style = Holo.heading.copy(fontSize = 40.sp, fontWeight = FontWeight.Black, letterSpacing = 2.sp))
        Box(Modifier.padding(vertical = 5.dp).width(280.dp).height(3.dp).background(
            Brush.horizontalGradient(0f to Color(0xFFF4F9FF), 0.3f to Color(0xFFF4F9FF), 0.42f to Holo.cyan, 1f to Color.Transparent)
        ))
        Text("GRID COMBAT RACING", style = Holo.hint.copy(letterSpacing = 6.sp, fontSize = 11.sp))
    }
}
