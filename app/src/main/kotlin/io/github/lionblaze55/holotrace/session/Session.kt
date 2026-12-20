/*
 * A play session: an offline match (quick play or campaign), a room you host, or a room you
 * joined. It owns the lobby, the network connection and the results, and starts matches on the
 * game engine. Everything here runs on the UI thread except the network callbacks, which hop to
 * it with [ui] (controls and snapshots go straight to the engine, which is thread-safe for them).
 */
package io.github.lionblaze55.holotrace.session

import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import io.github.lionblaze55.holotrace.core.data.CampaignEvent
import io.github.lionblaze55.holotrace.core.data.Design
import io.github.lionblaze55.holotrace.core.match.BotSkill
import io.github.lionblaze55.holotrace.core.match.Championship
import io.github.lionblaze55.holotrace.core.match.Lobby
import io.github.lionblaze55.holotrace.core.match.LobbyPlayer
import io.github.lionblaze55.holotrace.core.match.Results
import io.github.lionblaze55.holotrace.core.match.Reward
import io.github.lionblaze55.holotrace.core.match.Rewards
import io.github.lionblaze55.holotrace.core.match.Setup
import io.github.lionblaze55.holotrace.core.net.ClientWorld
import io.github.lionblaze55.holotrace.core.net.Codec
import io.github.lionblaze55.holotrace.core.net.J.i
import io.github.lionblaze55.holotrace.core.net.J.s
import io.github.lionblaze55.holotrace.core.net.MsgType
import io.github.lionblaze55.holotrace.core.sim.Game
import io.github.lionblaze55.holotrace.core.sim.Input
import io.github.lionblaze55.holotrace.core.sim.MatchConfig
import io.github.lionblaze55.holotrace.core.sim.PlayerSlot
import io.github.lionblaze55.holotrace.game.ClientLink
import io.github.lionblaze55.holotrace.game.Engine
import io.github.lionblaze55.holotrace.game.HostLink
import io.github.lionblaze55.holotrace.net.ClientEvents
import io.github.lionblaze55.holotrace.net.ClientTransport
import io.github.lionblaze55.holotrace.net.HostEvents
import io.github.lionblaze55.holotrace.net.HostTransport
import io.github.lionblaze55.holotrace.store.SaveStore
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/** Who runs the match. */
enum class Kind { OFFLINE, HOST, CLIENT }

class Session(val kind: Kind, private val store: SaveStore, private val engine: Engine) {
    private val main = Handler(Looper.getMainLooper())
    private fun ui(f: () -> Unit) { main.post(f) }

    /** This player's id in the lobby and the match. */
    var myId by mutableStateOf(if (kind == Kind.CLIENT) "" else "me"); private set
    var lobby by mutableStateOf(Lobby()); private set
    /** Room code or LAN address to show (hosting), or what we joined. */
    var address by mutableStateOf<String?>(null); private set
    /** Connecting, or the error that ended the session. */
    var status by mutableStateOf<String?>(null); private set
    var connected by mutableStateOf(kind == Kind.OFFLINE); private set
    var playing by mutableStateOf(false); private set
    var results by mutableStateOf<Results?>(null); private set
    var reward by mutableStateOf<Reward?>(null); private set
    var champ by mutableStateOf<Championship?>(null); private set
    /** The campaign event being played: event, mode ("arena"/"race") and tier index. */
    var campaign by mutableStateOf<Triple<CampaignEvent, String, Int>?>(null); private set
    /** Recent comings and goings in the lobby. */
    val news = mutableStateListOf<String>()
    /** Set when the session ended from outside (kicked, host left): the UI goes back with this message. */
    var ended by mutableStateOf<String?>(null); private set

    private var host: HostTransport? = null
    private var client: ClientTransport? = null
    private var lastCfg: MatchConfig? = null

    private fun me(): LobbyPlayer { val s = store.data; return LobbyPlayer(myId, s.name, s.design, s.tune, host = kind != Kind.CLIENT) }
    private fun note(s: String) { news += s; while (news.size > 4) news.removeAt(0) }

    // ------------------------------------------------------------------ offline

    /** Quick play: you and five Normal bots, to change as you like. */
    fun startQuickPlay() { lobby = Setup.withBots(Lobby(players = listOf(me())), 5) }

    /** Adds a Normal bot, if there's room (host or offline). */
    fun addBot() { if (kind != Kind.CLIENT && lobby.hasRoom) setLobby { it.copy(bots = it.bots + Setup.newBot(it, BotSkill.NORMAL)) } }

    /** Removes bot [id]. */
    fun removeBot(id: String) = setLobby { it.copy(bots = it.bots.filter { b -> b.id != id }) }

    /** Sets bot [id]'s difficulty. */
    fun setBotSkill(id: String, skill: Double) = setLobby { it.copy(bots = it.bots.map { b -> if (b.id == id) b.copy(skill = skill) else b }) }

    /** Sets the room's size; bots beyond it are dropped (people never are). */
    fun setMaxPlayers(n: Int) = setLobby { l ->
        val max = n.coerceIn(maxOf(2, l.players.size), 8)
        l.copy(maxPlayers = max, bots = l.bots.take((max - l.players.size).coerceAtLeast(0)))
    }

    /** Plays campaign event [e] ([mode] "arena"/"race", [tier] index). */
    fun playCampaign(e: CampaignEvent, mode: String, tier: Int) {
        campaign = Triple(e, mode, tier)
        val s = store.data
        val cfg = Setup.campaign(e, mode, tier, PlayerSlot("me", s.name, s.design, s.tune), s.settings.campPickups)
        launch(cfg)
    }

    // ------------------------------------------------------------------ lobby

    /** Changes the lobby options (host or offline). */
    fun setLobby(f: (Lobby) -> Lobby) {
        if (kind == Kind.CLIENT) return
        lobby = f(lobby)
        broadcastLobby()
    }

    /** Your design or name changed: update the lobby (and tell the host, once, if you joined a room). */
    fun myDesignChanged() {
        val m = me()
        if (kind == Kind.CLIENT) {
            client?.send(Codec.msg(MsgType.CUST) { it["name"] = JsonPrimitive(m.name); it["design"] = m.design.toJson(); it["tune"] = Codec.tune(m.tune) })
            return
        }
        lobby = lobby.copy(players = lobby.players.map { if (it.id == myId) m.copy(host = it.host, team = it.team) else it })
        broadcastLobby()
    }

    private fun broadcastLobby() {
        val h = host ?: return
        h.broadcast(Codec.msg(MsgType.LOBBY) { it["lobby"] = Codec.lobby(lobby) })
        h.advertise(store.data.name + "'s room", lobby.players.size)
    }

    /** Starts the match from the lobby (host or offline). */
    fun startFromLobby() {
        if (kind == Kind.CLIENT) return
        if (lobby.format > 1 && champ == null) champ = Championship.make(lobby.format)
        val cfg = Setup.fromLobby(lobby, champ, online = kind == Kind.HOST, avoidTrail = store.data.design.trail)
        host?.broadcast(Codec.msg(MsgType.START) { it["init"] = Codec.config(cfg); champ?.let { c -> it["ci"] = JsonPrimitive(c.index); it["cn"] = JsonPrimitive(c.events.size) } })
        launch(cfg)
    }

    private fun launch(cfg: MatchConfig) {
        lastCfg = cfg; results = null; reward = null; playing = true
        val g = Game(cfg)
        val link = host?.let { h -> HostLink { h.broadcast(it) } }
        val ch = champ
        engine.post { startLocal(g, myId, link, ch) }
    }

    /** The match is over (from the engine, on the UI thread): show results, pay out, tell the room. */
    fun matchOver(r: Results) {
        if (!playing) return
        host?.broadcast(Codec.msg(MsgType.RESULTS) { it["r"] = r.toJson() })
        if (r.champ != null) champ = r.champ
        showResults(r)
    }

    private fun showResults(r: Results) {
        results = r
        var rw: Reward? = null
        store.update { s -> val (n, w) = Rewards.apply(s, r, myId, campaign); rw = w; n }
        reward = rw
    }

    /** Plays the same thing again: the same campaign event, or back to the lobby. */
    fun again() {
        val c = campaign
        if (c != null) { playCampaign(c.first, c.second, c.third); return }
        backToLobby()
    }

    /** The next championship event. */
    fun nextEvent() { val c = champ ?: return; champ = c.copy(index = c.index + 1); startFromLobby() }

    /** Ends the match and returns to the lobby (host or offline). */
    fun backToLobby() {
        if (kind == Kind.CLIENT) return
        if (champ?.done == true || results == null) champ = null
        playing = false; results = null
        engine.post { stopMatch() }
        host?.broadcast(Codec.msg(MsgType.TO_LOBBY) { it["lobby"] = Codec.lobby(lobby) })
    }

    /** Ends the championship early and goes back to the lobby. */
    fun endChampionship() { champ = null; backToLobby() }

    /** Leaves for good: closes the room or the connection and stops the match. */
    fun close() {
        playing = false
        engine.post { stopMatch() }
        runCatching { host?.close() }; runCatching { client?.close() }
        host = null; client = null
    }

    // ------------------------------------------------------------------ hosting

    /** Opens a room with [make], which builds the transport given the callbacks. */
    fun host(make: (HostEvents) -> HostTransport) {
        status = "Opening the room…"
        lobby = Setup.withBots(Lobby(players = listOf(me())), 3)
        host = make(object : HostEvents {
            override fun onReady(address: String) = ui { this@Session.address = address; status = null; connected = true; broadcastLobby() }
            override fun onError(message: String) = ui { status = message; ended = message }
            override fun onJoin(id: String) = ui { /* they say hello next */ }
            override fun onLeave(id: String) = ui {
                val p = lobby.players.firstOrNull { it.id == id } ?: return@ui
                lobby = lobby.copy(players = lobby.players.filter { it.id != id }); note("${p.name} left"); broadcastLobby()
            }
            override fun onMessage(id: String, o: JsonObject) {
                when (o.s("t")) {
                    // controls are hot: straight to the engine, no UI hop
                    MsgType.IN -> { val inp = Input(); Codec.input(o, inp); engine.remoteInput(id, inp) }
                    MsgType.PING -> host?.send(id, Codec.msg(MsgType.PONG) { it["c"] = o["c"] ?: JsonPrimitive(0) })
                    MsgType.HELLO, MsgType.CUST -> ui { join(id, o) }
                    MsgType.TEAM -> ui { setTeam(id, (o["v"] as? JsonPrimitive)?.content?.toIntOrNull() ?: 0) }
                    MsgType.READY -> ui { val v = (o["v"] as? JsonPrimitive)?.content == "true"; lobby = lobby.copy(players = lobby.players.map { if (it.id == id) it.copy(ready = v) else it }); broadcastLobby() }
                }
            }
        })
    }

    /** A rider said hello or changed their design. */
    private fun join(id: String, o: JsonObject) {
        val h = host ?: return
        val name = (o.s("name") ?: "Rider").take(16).ifBlank { "Rider" }
        val existing = lobby.players.any { it.id == id }
        val team = lobby.players.firstOrNull { it.id == id }?.team ?: if (lobby.teams) lobby.smallerTeam() else 0
        val p = LobbyPlayer(id, name, Design.fromJson(o["design"]), Codec.tune(o["tune"] as? JsonObject), ready = lobby.players.firstOrNull { it.id == id }?.ready ?: true, team = team)
        if (!existing && !lobby.hasRoom) {
            // a person takes a bot's seat; with no bots left the room is full
            if (lobby.bots.isEmpty() || lobby.players.size >= lobby.maxPlayers) { h.send(id, Codec.msg(MsgType.KICK) { it["why"] = JsonPrimitive("The room is full") }); h.kick(id); return }
            lobby = lobby.copy(bots = lobby.bots.dropLast(1))
        }
        lobby = if (existing) lobby.copy(players = lobby.players.map { if (it.id == id) p else it }) else lobby.copy(players = lobby.players + p)
        if (!existing) {
            h.send(id, Codec.msg(MsgType.WELCOME) { it["id"] = JsonPrimitive(id) })
            note("$name joined")
            // someone joining mid-match waits in the lobby for the next one
        }
        broadcastLobby()
    }

    /**
     * Moves rider [id] to team [team] (1 Red, 2 Blue). The host can move anyone; a rider who joined
     * asks the host to move them.
     */
    fun setTeam(id: String, team: Int) {
        if (kind == Kind.CLIENT) { if (id == myId) client?.send(Codec.msg(MsgType.TEAM) { it["v"] = JsonPrimitive(team) }); return }
        if (!lobby.teams || team !in 1..2) return
        lobby = lobby.copy(players = lobby.players.map { if (it.id == id) it.copy(team = team) else it }, bots = lobby.bots.map { if (it.id == id) it.copy(team = team) else it })
        broadcastLobby()
    }

    /** Removes a rider from the room. */
    fun kick(id: String) {
        val h = host ?: return
        h.send(id, Codec.msg(MsgType.KICK) { it["why"] = JsonPrimitive("The host removed you") }); h.kick(id)
        lobby = lobby.copy(players = lobby.players.filter { it.id != id }); broadcastLobby()
    }

    // ------------------------------------------------------------------ joining

    private var pingT = 0L

    /** Tells the host you're ready (or not) to ride. */
    fun setReady(v: Boolean) { client?.send(Codec.msg(MsgType.READY) { it["v"] = JsonPrimitive(v) }) }

    /** Joins a room with [make], which builds the transport given the callbacks. [address] is what to show. */
    fun join(address: String, make: (ClientEvents) -> ClientTransport) {
        this.address = address; status = "Connecting…"
        client = make(object : ClientEvents {
            override fun onOpen() = ui {
                status = null; connected = true
                val m = me()
                client?.send(Codec.msg(MsgType.HELLO) { it["name"] = JsonPrimitive(m.name); it["design"] = m.design.toJson(); it["tune"] = Codec.tune(m.tune) })
            }
            override fun onClose(reason: String) = ui { if (ended == null) { ended = reason; close() } }
            override fun onMessage(o: JsonObject) {
                when (o.s("t")) {
                    MsgType.SNAP -> engine.snapshot(o)
                    MsgType.PONG -> { val rtt = (SystemClock.elapsedRealtime() - pingT) / 1000.0; engine.post { setRtt(rtt) } }
                    else -> ui { clientMessage(o) }
                }
            }
        })
    }

    private fun clientMessage(o: JsonObject) {
        when (o.s("t")) {
            MsgType.WELCOME -> myId = o.s("id") ?: myId
            MsgType.LOBBY, MsgType.TO_LOBBY -> {
                (o["lobby"] as? JsonObject)?.let { lobby = Codec.lobby(it) }
                if (o.s("t") == MsgType.TO_LOBBY) { playing = false; results = null; engine.post { stopMatch() } }
            }
            MsgType.START -> {
                val cfg = Codec.config(o["init"] as? JsonObject ?: return)
                if (cfg.players.none { it.id == myId }) { note("A match is on: you'll ride in the next one"); return }
                champ = if (o["cn"] != null) Championship(List(o.i("cn")) { io.github.lionblaze55.holotrace.core.match.LobbyMode.ARENA to "" }, o.i("ci")) else null
                results = null; reward = null; playing = true; lastCfg = cfg
                val w = ClientWorld(cfg, myId)
                val c = client
                engine.post { startRemote(w, ClientLink { c?.send(it) }) }
                pingT = SystemClock.elapsedRealtime(); client?.send(Codec.msg(MsgType.PING) { it["c"] = JsonPrimitive(pingT) })
            }
            MsgType.RESULTS -> (o["r"] as? JsonObject)?.let { val r = Results.fromJson(it); r.champ?.let { c -> champ = c }; showResults(r) }
            MsgType.KICK -> { ended = o.s("why") ?: "Removed from the room"; close() }
        }
    }

}

