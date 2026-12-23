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
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.lionblaze55.holotrace.core.data.Cycles
import io.github.lionblaze55.holotrace.core.data.Maps
import io.github.lionblaze55.holotrace.core.data.Paints
import io.github.lionblaze55.holotrace.core.data.Rules
import io.github.lionblaze55.holotrace.core.match.BotSkill
import io.github.lionblaze55.holotrace.core.match.LobbyMode
import io.github.lionblaze55.holotrace.core.match.LobbyPlayer
import io.github.lionblaze55.holotrace.core.match.Teams
import io.github.lionblaze55.holotrace.net.Lan
import io.github.lionblaze55.holotrace.net.RoomCode
import io.github.lionblaze55.holotrace.session.Kind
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
                    Text(f.name, style = Holo.body.copy(fontWeight = androidx.compose.ui.text.font.FontWeight.Bold), modifier = Modifier.weight(1f))
                    Text("${f.players} riders · ${f.host}:${f.port}", style = Holo.hint, modifier = Modifier.padding(end = 10.dp))
                    HoloButton("Join", small = true, primary = true) { stop?.invoke(); app.join(false, "${f.host}:${f.port}") }
                }
                if (looking && found.isEmpty()) Text("Looking for games on this Wi-Fi…", style = Holo.hint)
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun LobbyScreen(app: AppModel) {
    val s = app.session ?: return
    val L = s.lobby
    val host = s.kind != Kind.CLIENT
    val offline = s.kind == Kind.OFFLINE
    // the session ended from outside (kicked, room closed, couldn't connect): back to the menu with the reason
    LaunchedEffect(s.ended) { s.ended?.let { app.say(it, 4000); app.endSession(); app.go(Screen.MULTI) } }
    val title = when (s.kind) { Kind.OFFLINE -> "Quick Play"; Kind.HOST -> "Your room"; Kind.CLIENT -> "Room" }
    ScreenFrame(title, { app.back() }) {
        Row(horizontalArrangement = Arrangement.spacedBy(14.dp)) {
            Column(Modifier.weight(1f).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                if (!offline) Panel {
                    Text(if (host) "SHARE THIS ROOM CODE" else "ROOM", style = Holo.label)
                    Text(
                        s.address ?: "…",
                        style = Holo.heading.copy(
                            fontSize = if ((s.address?.length ?: 0) > 8) 24.sp else 42.sp,
                            letterSpacing = if ((s.address?.length ?: 0) > 8) 1.sp else 8.sp,
                        ),
                    )
                    s.status?.let { Text(it, style = Holo.hint) }
                }
                Panel {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("RIDERS (${L.size}/${L.maxPlayers})", style = Holo.label, modifier = Modifier.weight(1f))
                        if (host) HoloButton("+ Add bot", small = true, enabled = L.hasRoom) { s.addBot(); app.audio.synth.sfx.click() }
                    }
                    @Composable fun Seat(
                        id: String, name: String, design: io.github.lionblaze55.holotrace.core.data.Design, team: Int, sub: String,
                        right: @Composable () -> Unit,
                    ) =
                        Row(Modifier.fillMaxWidth().background(Holo.panel2)
                            .padding(10.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Dot(if (L.teams) rgb(Teams.rgb(team)) else rgb(Paints.rgb(design.trail)))
                            Column(Modifier.weight(1f)) {
                                Text(
                                    "${design.emblem} $name" + if (id == s.myId) "  (you)" else "",
                                    style = Holo.body.copy(fontWeight = androidx.compose.ui.text.font.FontWeight.ExtraBold),
                                )
                                Text(sub, style = Holo.hint)
                            }
                            right()
                        }
                    @Composable fun PlayerRow(p: LobbyPlayer) = Seat(
                        p.id, p.name, p.design, p.team, Cycles.byId(p.design.chassis).name + if (p.host) " · Host" else "",
                    ) {
                        if (L.teams && (p.id == s.myId || host)) HoloButton("⇄", small = true) { s.setTeam(p.id, if (p.team == 1) 2 else 1) }
                        if (!offline) Text(
                            if (p.host) "HOST" else if (p.ready) "READY" else "NOT READY",
                            style = Holo.hint.copy(color = if (p.ready || p.host) Holo.good else Holo.dim, fontSize = 11.sp),
                        )
                        if (host && !p.host && !offline) HoloButton("✕", small = true) { s.kick(p.id) }
                    }
                    @Composable fun BotRow(b: io.github.lionblaze55.holotrace.core.match.LobbyBot) = Seat(b.id, b.name, b.design, b.team, "Bot · ${Cycles.byId(b.design.chassis).name}") {
                        if (L.teams && host) HoloButton("⇄", small = true) { s.setTeam(b.id, if (b.team == 1) 2 else 1) }
                        if (host) SkillPicker(b.skill) { v -> s.setBotSkill(b.id, v) } else Text(BotSkill.name(b.skill).uppercase(), style = Holo.hint.copy(fontSize = 11.sp))
                        if (host) HoloButton("✕", small = true) { s.removeBot(b.id) }
                    }
                    if (L.teams) for (t in 1..2) {
                        Text("${Teams.name(t).uppercase()} TEAM", style = Holo.label.copy(color = rgb(Teams.rgb(t))))
                        for (p in L.players.filter { it.team == t }) PlayerRow(p)
                        for (b in L.bots.filter { it.team == t }) BotRow(b)
                    } else { for (p in L.players) PlayerRow(p); for (b in L.bots) BotRow(b) }
                    if (L.size < 2 && offline) Text("Add a bot to ride against, or a Normal one joins when you start.", style = Holo.hint)
                    if (s.news.isNotEmpty()) Text(s.news.joinToString(" · "), style = Holo.hint)
                }
            }
            Column(Modifier.weight(1.3f).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Panel {
                    val champ = L.format > 1
                    @Composable fun opt(label: String, options: List<Pair<String, String>>, sel: String, set: (String) -> Unit) =
                        if (host) Choice(label, options, sel, set) else Column {
                            FieldLabel(label); Text(options.firstOrNull { it.first == sel }?.second ?: sel, style = Holo.body)
                        }
                    // the everyday settings
                    if (!champ) {
                        opt("Mode", LobbyMode.entries.map { it.name to it.label }, L.mode.name) { v -> s.setLobby { it.withMode(LobbyMode.valueOf(v)) } }
                        // maps: a pool everyone votes from before each match, or one map
                        val race = L.mode == LobbyMode.RACE
                        opt(
                            "Maps",
                            Maps.POOLS.map { it to Maps.poolLabel(it).removeSuffix(" maps").removeSuffix(" Maps") } + ("" to "Pick one"),
                            L.mapPool,
                        ) { v -> s.setLobby { it.copy(mapPool = v) } }
                        if (L.mapPool.isNotEmpty()) {
                            Text(
                                "Everyone in the room votes from ${Maps.pool(race, L.mapPool).size} ${if (race) "skyways" else "decks"} before each match. Bots don't vote.",
                                style = Holo.hint,
                            )
                        } else {
                            val maps = Maps.all(race).map { it.id to "${it.name} · ${it.size.label}" }
                            opt(if (race) "Skyway" else "Deck", maps, L.map) { v -> s.setLobby { it.copy(map = v) } }
                            Text(Maps.info(L.map, race)?.desc ?: "", style = Holo.hint)
                        }
                        when (L.mode) {
                            LobbyMode.DM -> opt("Time", listOf(2, 3, 5, 8).map { "$it" to "$it min" }, L.time.toString()) { v -> s.setLobby { it.copy(time = v.toInt()) } }
                            LobbyMode.ARENA -> opt("Rounds to win", listOf(1, 2, 3, 5).map { "$it" to "$it" }, L.target.toString()) { v ->
                                s.setLobby { it.copy(target = v.toInt()) }
                            }
                            LobbyMode.RACE -> opt("Laps", (1..5).map { "$it" to "$it" }, L.laps.toString()) { v -> s.setLobby { it.copy(laps = v.toInt()) } }
                        }
                    } else Text("Championship: arena, race and deathmatch events on random maps. Points: 10, 7, 5, 4, 3, 2, 1.", style = Holo.hint)
                    if (host) LabeledSwitch("Teams", L.teams, "Red against Blue. Use ⇄ to change sides.") { v -> s.setLobby { it.withTeams(v) } }
                    else if (L.teams) Text("Team match: Red against Blue", style = Holo.body)
                    opt("Room size", (2..8).map { "$it" to "$it" }, L.maxPlayers.toString()) { v -> s.setMaxPlayers(v.toInt()) }
                    // everything else, folded away
                    var adv by remember { mutableStateOf(false) }
                    Row(Modifier.fillMaxWidth().clickable { adv = !adv }.padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text((if (adv) "▾ " else "▸ ") + "ADVANCED", style = Holo.label)
                        Spacer(Modifier.weight(1f))
                        if (!adv) Text(
                            listOf(
                                Rules.SPEED_CLASSES.firstOrNull { it.id == L.speed }?.name ?: "",
                                if (L.trailEndless) "endless wakes" else "${L.wakeShown()} m wakes",
                                if (L.pickups) "pickups" else "no pickups", if (L.format > 1) "championship" else "",
                            ).filter { it.isNotEmpty() }.joinToString(" · "),
                            style = Holo.hint,
                        )
                    }
                    if (adv) {
                        opt(
                            "Format", listOf("1" to "Single event", "4" to "Championship · 4", "6" to "· 6", "8" to "· 8"),
                            L.format.toString(),
                        ) { v -> s.setLobby { it.copy(format = v.toInt()) } }
                        opt("Speed class", Rules.SPEED_CLASSES.map { it.id to it.name }, L.speed) { v -> s.setLobby { it.copy(speed = v) } }
                        if (host) {
                            LabeledSlider(
                                "Wake length", L.trailLen.toFloat(), 40f..800f, if (L.trailEndless) "Endless" else "${L.wakeShown()} m",
                                steps = 37,
                            ) { v -> s.setLobby { it.copy(trailLen = (v / 20).roundToInt() * 20) } }
                            LabeledSwitch("Endless wakes", L.trailEndless) { v -> s.setLobby { it.copy(trailEndless = v) } }
                        } else Column { FieldLabel("Wake length"); Text(if (L.trailEndless) "Endless" else "${L.wakeShown()} m", style = Holo.body) }
                        Text("How long the wall of light behind each rider lasts. Races use a short tail worked out from it.", style = Holo.hint)
                        opt("Pickups", listOf("true" to "On", "false" to "Off"), L.pickups.toString()) { v -> s.setLobby { it.copy(pickups = v == "true") } }
                    }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    if (host) HoloButton(
                        if (offline) "Ride" else "Start match", Modifier.weight(1f), primary = true, big = true,
                        enabled = offline || s.connected,
                    ) { app.startFromLobby() }
                    else {
                        val me = L.players.firstOrNull { it.id == s.myId }
                        HoloButton(if (me?.ready == true) "Not ready" else "Ready", Modifier.weight(1f), primary = me?.ready != true, big = true) { s.setReady(me?.ready != true) }
                    }
                    HoloButton("Garage", big = true) { app.go(Screen.GARAGE) }
                }
                if (host && !offline) Text("Start whenever you like. Riders who aren't ready still play.", style = Holo.hint)
                if (!host && s.playing) Text("A match is on. You'll ride in the next one.", style = Holo.hint)
            }
        }
    }
    // a joined rider follows the host into the match
    LaunchedEffect(s.playing) { if (s.playing && s.kind == Kind.CLIENT && app.screen == Screen.LOBBY) app.startPlay() }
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
