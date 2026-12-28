/*
 * The top of the UI: picks the screen, and shows toasts and the update popup over everything.
 */
package io.github.lionblaze55.holotrace.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.lionblaze55.holotrace.platform.Release
import io.github.lionblaze55.holotrace.session.Kind
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

@Composable
fun HolotraceUi(app: AppModel) {
    HoloTheme(app.platform.emblemFont) {
        // for getting round the menus with keys or a controller (see Focus.kt)
        val focus = LocalFocusManager.current
        DisposableEffect(focus) { Nav.manager = focus; onDispose { if (Nav.manager === focus) Nav.manager = null } }
        Box(Modifier.fillMaxSize().onFocusChanged { Nav.somethingFocused = it.hasFocus }) {
            // menus sit on a darkened version of the game view; play has nothing in front of it
            if (app.screen != Screen.PLAY && app.screen != Screen.GARAGE && app.screen != Screen.MAIN) Box(Modifier.fillMaxSize().background(Color(0x99030814)))
            when (app.screen) {
                Screen.MAIN -> MainMenu(app)
                Screen.GARAGE -> GarageScreen(app)
                Screen.CAMPAIGN -> CampaignScreen(app)
                Screen.MULTI -> MultiScreen(app)
                Screen.LOBBY -> LobbyScreen(app)
                Screen.SETTINGS -> SettingsScreen(app)
                Screen.KEYS -> KeysScreen(app)
                Screen.HOWTO -> HowTo(app)
                Screen.PLAY -> PlayScreen(app)
            }
            // a match that starts by itself (after the map vote, or the host starting it for a rider who
            // joined) takes over the screen; a rider who joined also follows the host back out
            val s = app.session
            LaunchedEffect(s?.playing) {
                if (s == null) return@LaunchedEffect
                if (s.playing && app.screen != Screen.PLAY) app.startPlay()
                if (!s.playing && app.screen == Screen.PLAY && s.kind == Kind.CLIENT) app.go(Screen.LOBBY)
            }
            // the map vote sits over whatever screen is showing
            s?.vote?.let { MapVoteScreen(app, s, it) }
            app.toast?.let { (msg, until) ->
                LaunchedEffect(msg, until) { delay((until - System.currentTimeMillis()).coerceAtLeast(0)); if (app.toast?.second == until) app.toast = null }
                Box(Modifier.fillMaxSize().padding(bottom = 28.dp), contentAlignment = Alignment.BottomCenter) {
                    Text(msg, style = Holo.body.copy(fontSize = 13.sp), modifier = Modifier.background(Holo.panel).padding(horizontal = 16.dp, vertical = 10.dp))
                }
            }
            app.update?.let { UpdateDialog(app, it) }
        }
    }
}

/** "A new version is out": notes, then download and install. */
@Composable
private fun UpdateDialog(app: AppModel, r: Release) {
    var progress by remember { mutableStateOf<Float?>(null) }
    val scope = rememberCoroutineScope()
    Modal({ if (progress == null) app.update = null }) {
        Text("HOLOTRACE ${r.version} IS OUT", style = Holo.heading.copy(fontSize = 20.sp))
        Text("You have ${app.platform.version}.", style = Holo.hint)
        if (r.notes.isNotBlank()) Text(r.notes, style = Holo.body)
        val p = progress
        if (p != null) LinearProgressIndicator(progress = { p }, modifier = Modifier.fillMaxWidth(), color = Holo.cyan, trackColor = Holo.panel2)
        else Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            HoloButton("Later", Modifier.weight(1f)) { app.update = null }
            HoloButton("Don't ask", Modifier.weight(1f)) { app.setSettings { it.copy(autoUpdate = false) }; app.update = null; app.say("Turn checks back on in Settings") }
            HoloButton("Update", Modifier.weight(1f), primary = true) {
                progress = 0f
                scope.launch {
                    try { app.platform.update(r) { progress = it }; app.update = null }
                    catch (e: Exception) { app.say("The update failed. Try again later."); progress = null }
                }
            }
        }
    }
}
