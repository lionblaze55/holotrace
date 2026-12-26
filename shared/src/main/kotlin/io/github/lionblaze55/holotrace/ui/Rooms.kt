/*
 * The multiplayer menu (host or join a room, online or on the same Wi-Fi) and the lobby where a
 * match is set up.
 */
package io.github.lionblaze55.holotrace.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.lionblaze55.holotrace.core.data.Cycles
import io.github.lionblaze55.holotrace.core.data.Design
import io.github.lionblaze55.holotrace.core.data.Maps
import io.github.lionblaze55.holotrace.core.data.Paints
import io.github.lionblaze55.holotrace.core.data.Rules
import io.github.lionblaze55.holotrace.core.match.BotSkill
import io.github.lionblaze55.holotrace.core.match.LobbyBot
import io.github.lionblaze55.holotrace.core.match.LobbyMode
import io.github.lionblaze55.holotrace.core.match.LobbyPlayer
import io.github.lionblaze55.holotrace.core.match.Teams
import io.github.lionblaze55.holotrace.net.Lan
import io.github.lionblaze55.holotrace.net.RoomCode
import io.github.lionblaze55.holotrace.session.Kind
import io.github.lionblaze55.holotrace.session.Session
import kotlin.math.roundToInt

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun MultiScreen(app: AppModel) {
    var code by remember { mutableStateOf("") }
    var addr by remember { mutableStateOf("") }
    val found = remember { mutableStateListOf<Lan.Found>() }
    var looking by remember { mutableStateOf(false) }
    var stop by remember { mutableStateOf<(() -> Unit)?>(null) }
    DisposableEffect(Unit) { onDispose { stop?.invoke() } }
    ScreenFrame("Multiplayer", { app.go(Screen.MAIN) }) {
        Column(Modifier.widthIn(max = 720.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Panel {
                Text("ONLINE", style = Holo.label)
                Text("Play anyone over the internet with a five-letter room code. Add bots to fill the room.", style = Holo.hint)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    HoloButton("Host a room", primary = true) { app.host(true) }
                    Box(Modifier.width(150.dp)) { TextBox(code, "CODE", big = true, max = 5) { code = RoomCode.clean(it) } }
                    HoloButton("Join") { if (code.length < 4) app.say("Enter the room code") else app.join(true, code) }
                }
            }
            Panel {
                Text("LOCAL NETWORK (WI-FI)", style = Holo.label)
                Text("Everyone on the same Wi-Fi. No internet needed.", style = Holo.hint)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    HoloButton("Host on LAN", primary = true) { app.host(false) }
                    HoloButton(if (looking) "Looking…" else "Find games") {
                        found.clear(); looking = true; stop?.invoke()
                        stop = Lan.discover(app.platform, 8000) { f -> app.platform.post { if (found.none { it.host == f.host && it.port == f.port }) found += f } }
                        app.platform.post(8000) { looking = false }
                    }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.weight(1f)) { TextBox(addr, "or type the host's address, e.g. 192.168.1.20:${Lan.PORT}") { addr = it } }
                    HoloButton("Connect") {
                        var a = addr.trim()
                        if (a.isEmpty()) app.say("Enter the host's address") else { if (':' !in a) a += ":${Lan.PORT}"; app.join(false, a) }
                    }
                }
                for (f in found) Row(Modifier.fillMaxWidth().background(Holo.panel2).padding(10.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(f.name, style = Holo.body.copy(fontWeight = FontWeight.Bold), modifier = Modifier.weight(1f))
                    Text("${f.players} riders · ${f.host}:${f.port}", style = Holo.hint, modifier = Modifier.padding(end = 10.dp))
                    HoloButton("Join", small = true, primary = true) { stop?.invoke(); app.join(false, "${f.host}:${f.port}") }
                }
                if (looking && found.isEmpty()) Text("Looking for games on this Wi-Fi…", style = Holo.hint)
            }
        }
    }
}

@Composable
fun LobbyScreen(app: AppModel) {
    val s = app.session ?: return
    // the session ended from outside (kicked, room closed, couldn't connect): back to the menu with the reason
    LaunchedEffect(s.ended) { s.ended?.let { app.say(it, 4000); app.endSession(); app.go(Screen.MULTI) } }
    // a joined rider follows the host into the match
    LaunchedEffect(s.playing) { if (s.playing && s.kind == Kind.CLIENT && app.screen == Screen.LOBBY) app.startPlay() }

    val title = when (s.kind) { Kind.OFFLINE -> "Quick Play"; Kind.HOST -> "Your room"; Kind.CLIENT -> "Room" }
    ScreenFrame(title, { app.back() }) {
        Row(horizontalArrangement = Arrangement.spacedBy(14.dp)) {
            Column(Modifier.weight(1f).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                if (s.kind != Kind.OFFLINE) RoomCodePanel(s)
                RidersPanel(app, s)
            }
            Column(Modifier.weight(1.3f).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Panel {
                    MatchSettings(s)
                    AdvancedSettings(s)
                }
                LobbyButtons(app, s)
            }
        }
    }
}

/** True for whoever makes the choices in this lobby: anyone playing offline, or a room's host. */
private val Session.hosting get() = kind != Kind.CLIENT

@Composable
private fun RoomCodePanel(s: Session) {
    val address = s.address ?: "…"
    val long = address.length > 8   // a LAN address rather than a room code
    Panel {
        Text(if (s.hosting) "SHARE THIS ROOM CODE" else "ROOM", style = Holo.label)
        Text(address, style = Holo.heading.copy(fontSize = if (long) 24.sp else 42.sp, letterSpacing = if (long) 1.sp else 8.sp))
        s.status?.let { Text(it, style = Holo.hint) }
    }
}

/** Everyone in the lobby, people first, and by team when there are teams. */
@Composable
private fun RidersPanel(app: AppModel, s: Session) {
    val L = s.lobby
    Panel {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("RIDERS (${L.size}/${L.maxPlayers})", style = Holo.label, modifier = Modifier.weight(1f))
            if (s.hosting) HoloButton("+ Add bot", small = true, enabled = L.hasRoom) { s.addBot(); app.audio.synth.sfx.click() }
        }
        if (L.teams) for (t in 1..2) {
            Text("${Teams.name(t).uppercase()} TEAM", style = Holo.label.copy(color = rgb(Teams.rgb(t))))
            for (p in L.players.filter { it.team == t }) PlayerRow(s, p)
            for (b in L.bots.filter { it.team == t }) BotRow(s, b)
        } else {
            for (p in L.players) PlayerRow(s, p)
            for (b in L.bots) BotRow(s, b)
        }
        if (L.size < 2 && s.kind == Kind.OFFLINE) Text("Add a bot to ride against, or a Normal one joins when you start.", style = Holo.hint)
        if (s.news.isNotEmpty()) Text(s.news.joinToString(" · "), style = Holo.hint)
    }
}

@Composable
private fun PlayerRow(s: Session, p: LobbyPlayer) {
    val name = p.name + if (p.id == s.myId) "  (you)" else ""
    Seat(s.lobby.teams, name, p.design, p.team, Cycles.byId(p.design.chassis).name + if (p.host) " · Host" else "") {
        if (s.lobby.teams && (p.id == s.myId || s.hosting)) SwitchTeam { s.setTeam(p.id, if (p.team == 1) 2 else 1) }
        if (s.kind != Kind.OFFLINE) Text(
            if (p.host) "HOST" else if (p.ready) "READY" else "NOT READY",
            style = Holo.hint.copy(color = if (p.ready || p.host) Holo.good else Holo.dim, fontSize = 11.sp),
        )
        if (s.kind == Kind.HOST && !p.host) HoloButton("✕", small = true) { s.kick(p.id) }
    }
}

@Composable
private fun BotRow(s: Session, b: LobbyBot) = Seat(s.lobby.teams, b.name, b.design, b.team, "Bot · ${Cycles.byId(b.design.chassis).name}") {
    if (s.lobby.teams && s.hosting) SwitchTeam { s.setTeam(b.id, if (b.team == 1) 2 else 1) }
    if (s.hosting) SkillPicker(b.skill) { v -> s.setBotSkill(b.id, v) }
    else Text(BotSkill.name(b.skill).uppercase(), style = Holo.hint.copy(fontSize = 11.sp))
    if (s.hosting) HoloButton("✕", small = true) { s.removeBot(b.id) }
}

@Composable
private fun SwitchTeam(onClick: () -> Unit) = HoloButton("⇄", small = true, onClick = onClick)

/** One rider in the list: their colour and name, a line under it ([sub]), and buttons or labels on the right. */
@Composable
private fun Seat(teams: Boolean, name: String, design: Design, team: Int, sub: String, right: @Composable () -> Unit) = Row(
    Modifier.fillMaxWidth().background(Holo.panel2).padding(10.dp),
    verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp),
) {
    Dot(rgb(if (teams) Teams.rgb(team) else Paints.rgb(design.trail)))
    Column(Modifier.weight(1f)) {
        Text(emblemText(design.emblem, name), style = Holo.body.copy(fontWeight = FontWeight.ExtraBold))
        Text(sub, style = Holo.hint)
    }
    right()
}

/** A setting: the host picks from [options], and everyone else sees what was picked. */
@Composable
private fun Setting(s: Session, label: String, options: List<Pair<String, String>>, picked: String, set: (String) -> Unit) {
    if (s.hosting) Choice(label, options, picked, set)
    else Shown(label, options.firstOrNull { it.first == picked }?.second ?: picked)
}

@Composable
private fun Shown(label: String, value: String) = Column {
    FieldLabel(label)
    Text(value, style = Holo.body)
}

/** The everyday settings: mode, maps, length, teams and room size. */
@Composable
private fun MatchSettings(s: Session) {
    val L = s.lobby
    if (L.format > 1) Text("Championship: arena, race and deathmatch events on random maps. Points: 10, 7, 5, 4, 3, 2, 1.", style = Holo.hint)
    else {
        Setting(s, "Mode", LobbyMode.entries.map { it.name to it.label }, L.mode.name) { v -> s.setLobby { it.withMode(LobbyMode.valueOf(v)) } }
        MapSettings(s)
        when (L.mode) {
            LobbyMode.DM -> Setting(s, "Time", listOf(2, 3, 5, 8).map { "$it" to "$it min" }, "${L.time}") { v -> s.setLobby { it.copy(time = v.toInt()) } }
            LobbyMode.ARENA -> Setting(s, "Rounds to win", listOf(1, 2, 3, 5).map { "$it" to "$it" }, "${L.target}") { v -> s.setLobby { it.copy(target = v.toInt()) } }
            LobbyMode.RACE -> Setting(s, "Laps", (1..5).map { "$it" to "$it" }, "${L.laps}") { v -> s.setLobby { it.copy(laps = v.toInt()) } }
        }
    }
    if (s.hosting) LabeledSwitch("Teams", L.teams, "Red against Blue. Use ⇄ to change sides.") { v -> s.setLobby { it.withTeams(v) } }
    else if (L.teams) Text("Team match: Red against Blue", style = Holo.body)
    Setting(s, "Room size", (2..8).map { "$it" to "$it" }, "${L.maxPlayers}") { v -> s.setMaxPlayers(v.toInt()) }
}

/** A pool of maps everyone votes from before each match, or one map. */
@Composable
private fun MapSettings(s: Session) {
    val L = s.lobby
    val race = L.mode == LobbyMode.RACE
    val pools = Maps.POOLS.map { it to Maps.poolLabel(it).removeSuffix(" maps").removeSuffix(" Maps") }
    Setting(s, "Maps", pools + ("" to "Pick one"), L.mapPool) { v -> s.setLobby { it.copy(mapPool = v) } }
    if (L.mapPool.isNotEmpty()) {
        val count = Maps.pool(race, L.mapPool).size
        Text("Everyone in the room votes from $count ${if (race) "skyways" else "decks"} before each match. Bots don't vote.", style = Holo.hint)
    } else {
        val maps = Maps.all(race).map { it.id to "${it.name} · ${it.size.label}" }
        Setting(s, if (race) "Skyway" else "Deck", maps, L.map) { v -> s.setLobby { it.copy(map = v) } }
        Text(Maps.info(L.map, race)?.desc ?: "", style = Holo.hint)
    }
}

/** Everything else, folded away under a line that sums it up. */
@Composable
private fun AdvancedSettings(s: Session) {
    val L = s.lobby
    val wake = if (L.trailEndless) "Endless" else "${L.wakeShown()} m"
    var open by remember { mutableStateOf(false) }
    Row(Modifier.fillMaxWidth().press { open = !open }.padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
        Text((if (open) "▾ " else "▸ ") + "ADVANCED", style = Holo.label)
        Spacer(Modifier.weight(1f))
        if (!open) Text(
            listOfNotNull(
                Rules.SPEED_CLASSES.firstOrNull { it.id == L.speed }?.name,
                "${wake.lowercase()} wakes",
                if (L.pickups) "pickups" else "no pickups",
                if (L.format > 1) "championship" else null,
            ).joinToString(" · "),
            style = Holo.hint,
        )
    }
    if (!open) return
    val formats = listOf("1" to "Single event", "4" to "Championship · 4", "6" to "· 6", "8" to "· 8")
    Setting(s, "Format", formats, "${L.format}") { v -> s.setLobby { it.copy(format = v.toInt()) } }
    Setting(s, "Speed class", Rules.SPEED_CLASSES.map { it.id to it.name }, L.speed) { v -> s.setLobby { it.copy(speed = v) } }
    if (s.hosting) {
        LabeledSlider("Wake length", L.trailLen.toFloat(), 40f..800f, wake, steps = 37) { v -> s.setLobby { it.copy(trailLen = (v / 20).roundToInt() * 20) } }
        LabeledSwitch("Endless wakes", L.trailEndless) { v -> s.setLobby { it.copy(trailEndless = v) } }
    } else Shown("Wake length", wake)
    Text("How long the wall of light behind each rider lasts. Races use a short tail worked out from it.", style = Holo.hint)
    Setting(s, "Pickups", listOf("true" to "On", "false" to "Off"), "${L.pickups}") { v -> s.setLobby { it.copy(pickups = v == "true") } }
}

@Composable
private fun LobbyButtons(app: AppModel, s: Session) {
    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        if (s.hosting) {
            val offline = s.kind == Kind.OFFLINE
            HoloButton(if (offline) "Ride" else "Start match", Modifier.weight(1f), primary = true, big = true, enabled = offline || s.connected) { app.startFromLobby() }
        } else {
            val ready = s.lobby.players.any { it.id == s.myId && it.ready }
            HoloButton(if (ready) "Not ready" else "Ready", Modifier.weight(1f), primary = !ready, big = true) { s.setReady(!ready) }
        }
        HoloButton("Garage", big = true) { app.go(Screen.GARAGE) }
    }
    if (s.kind == Kind.HOST) Text("Start whenever you like. Riders who aren't ready still play.", style = Holo.hint)
    if (s.kind == Kind.CLIENT && s.playing) Text("A match is on. You'll ride in the next one.", style = Holo.hint)
}

/** A bot's difficulty: a small button that opens a list. */
@Composable
private fun SkillPicker(skill: Double, onPick: (Double) -> Unit) {
    var open by remember { mutableStateOf(false) }
    Box {
        HoloButton(BotSkill.name(skill) + " ▾", small = true) { open = true }
        androidx.compose.material3.DropdownMenu(open, { open = false }, modifier = Modifier.background(Holo.panel)) {
            for ((v, name) in BotSkill.LEVELS) androidx.compose.material3.DropdownMenuItem(
                text = { Text(name, style = Holo.body.copy(color = if (v == skill) Holo.cyan else Holo.text)) },
                onClick = { open = false; onPick(v) },
            )
        }
    }
}
