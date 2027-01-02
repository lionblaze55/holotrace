/*
 * A play session: an offline match (quick play or campaign), a room you host, or a room you
 * joined. It owns the lobby, the network connection and the results, and starts matches on the
 * game engine. Everything here runs on the UI thread except the network callbacks, which hop to
 * it with [ui] (controls and snapshots go straight to the engine, which is thread-safe for them).
 */
package io.github.lionblaze55.holotrace.session

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import io.github.lionblaze55.holotrace.core.data.CampaignEvent
import io.github.lionblaze55.holotrace.core.data.Design
import io.github.lionblaze55.holotrace.core.data.Maps
import io.github.lionblaze55.holotrace.core.match.BotSkill
import io.github.lionblaze55.holotrace.core.match.Championship
import io.github.lionblaze55.holotrace.core.match.Lesson
import io.github.lionblaze55.holotrace.core.match.Lobby
import io.github.lionblaze55.holotrace.core.match.LobbyMode
import io.github.lionblaze55.holotrace.core.match.LobbyPlayer
import io.github.lionblaze55.holotrace.core.match.MapVote
import io.github.lionblaze55.holotrace.core.match.Results
import io.github.lionblaze55.holotrace.core.match.Reward
import io.github.lionblaze55.holotrace.core.match.Rewards
import io.github.lionblaze55.holotrace.core.match.Setup
import io.github.lionblaze55.holotrace.core.match.TieSpin
import io.github.lionblaze55.holotrace.core.match.Training
import io.github.lionblaze55.holotrace.core.net.ClientWorld
import io.github.lionblaze55.holotrace.core.net.Codec
import io.github.lionblaze55.holotrace.core.net.J.i
import io.github.lionblaze55.holotrace.core.net.J.s
import io.github.lionblaze55.holotrace.core.net.MsgType
import io.github.lionblaze55.holotrace.core.sim.Game
import io.github.lionblaze55.holotrace.core.sim.MatchConfig
import io.github.lionblaze55.holotrace.core.sim.PlayerSlot
import io.github.lionblaze55.holotrace.game.ClientLink
import io.github.lionblaze55.holotrace.game.Engine
import io.github.lionblaze55.holotrace.game.HostLink
import io.github.lionblaze55.holotrace.net.ClientEvents
import io.github.lionblaze55.holotrace.net.ClientTransport
import io.github.lionblaze55.holotrace.net.HostEvents
import io.github.lionblaze55.holotrace.net.HostTransport
import io.github.lionblaze55.holotrace.net.Updates
import io.github.lionblaze55.holotrace.platform.Platform
import io.github.lionblaze55.holotrace.platform.clockMs
import io.github.lionblaze55.holotrace.store.SaveStore
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/**
 * What to tell a rider whose version differs from the host's, or null if they're the same. A version is null
 * if it's from before 2.9.5, when they weren't sent. Rules and maps change between versions, and both sides
 * work out the match from their own, so only the same version can play together.
 */
internal fun versionMismatch(host: String?, rider: String?): String? = when {
    host == rider -> null
    host == null -> "The host has an older Holotrace. They need to update to play with you."
    rider == null || Updates.isNewer(host, rider) -> "The host has Holotrace $host. Update yours to play together."
    else -> "The host has Holotrace $host and you have $rider. They need to update to play with you."
}

/** Who runs the match. */
enum class Kind { OFFLINE, HOST, CLIENT }

class Session(val kind: Kind, private val platform: Platform, private val store: SaveStore, private val engine: Engine) {
    private fun ui(f: () -> Unit) { platform.post(f = f) }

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
    /** Training is over: the last panel is up. */
    var trained by mutableStateOf(false); private set
    /** Nothing's being ridden any more: the results, or training's last panel, are up. */
    val over get() = results != null || trained
    /** The campaign event being played: event, mode ("arena"/"race") and tier index. */
    var campaign by mutableStateOf<Triple<CampaignEvent, String, Int>?>(null); private set
    /** Recent comings and goings in the lobby. */
    val news = mutableStateListOf<String>()
    /**
     * The map vote on screen, or null. Runs on the host (or offline) and is mirrored to riders who
     * joined. [voteEndsAt] is when it closes on this phone's clock.
     */
    var vote by mutableStateOf<MapVote?>(null); private set
    var voteEndsAt by mutableStateOf(0L); private set
    /** Set when the session ended from outside (kicked, host left): the UI goes back with this message. */
    var ended by mutableStateOf<String?>(null); private set

    private var host: HostTransport? = null
    private var client: ClientTransport? = null
    private var lastCfg: MatchConfig? = null
    /** Held while in a room, so Wi-Fi stays quick. */
    private val wifi = if (kind == Kind.OFFLINE) null else platform.quickWifi()

    private fun me(): LobbyPlayer { val s = store.data; return LobbyPlayer(myId, s.name, s.design, host = kind != Kind.CLIENT) }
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
        val cfg = Setup.campaign(e, mode, tier, PlayerSlot("me", s.name, s.design), s.settings.campPickups)
        launch(cfg)
    }

    /** Starts a training ride through [lessons]. */
    fun train(lessons: List<Lesson>) {
        trained = false
        playing = true
        val s = store.data
        val g = Game(Training.config(PlayerSlot("me", s.name, s.design)))
        val t = Training(g, lessons)
        engine.post { startLocal(g, myId, null, null, t) }
    }

    /** The last lesson is done (from the engine, on the UI thread). */
    fun trainingOver() { trained = true }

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
            client?.send(Codec.msg(MsgType.CUST) { it["name"] = JsonPrimitive(m.name); it["design"] = m.design.toJson() })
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

    /**
     * Starts the match from the lobby (host or offline). With a map pool, this opens the map vote
     * first, and the match starts when the vote is over (see [beginVote]).
     */
    fun startFromLobby() {
        if (kind == Kind.CLIENT || vote != null) return
        if (lobby.votes && champ == null) { beginVote(); return }
        startMatch()
    }

    /** Starts the match on the lobby's current map. */
    private fun startMatch() {
        if (lobby.format > 1 && champ == null) champ = Championship.make(lobby.format)
        val cfg = Setup.fromLobby(lobby, champ, online = kind == Kind.HOST, avoidTrail = store.data.design.trail)
        launch(cfg, Codec.msg(MsgType.START) { it["init"] = Codec.config(cfg); champ?.let { c -> it["ci"] = JsonPrimitive(c.index); it["cn"] = JsonPrimitive(c.events.size) } })
    }

    // ------------------------------------------------------------------ map vote

    /** How long the result stays on screen before the match loads, after any tie spin. */
    private val revealMs = 1500L

    /** Puts every map in the lobby's pool to the vote, for every person in the room. */
    private fun beginVote() {
        val race = lobby.mode == LobbyMode.RACE
        val cands = Maps.candidates(race, lobby.mapPool)
        if (cands.size <= 1) { cands.firstOrNull()?.let { m -> lobby = lobby.copy(map = m) }; startMatch(); return }
        val v = MapVote(race, cands, lobby.players.map { it.id }, seconds = MapVote.secondsFor(cands.size))
        vote = v; voteEndsAt = clockMs() + v.seconds * 1000L
        sendVote()
        platform.post(250, ::voteTick)
    }

    /** Checks the vote four times a second: it ends when everyone has voted or time is up. */
    private fun voteTick() {
        val v = vote ?: return   // the vote was called off
        if (v.over) return
        if (v.allIn || clockMs() >= voteEndsAt) finishVote() else platform.post(250, ::voteTick)
    }

    /** Tells the room where the vote stands. */
    private fun sendVote() {
        val v = vote ?: return
        host?.broadcast(Codec.msg(MsgType.VOTE) { it["vote"] = v.toJson((voteEndsAt - clockMs()).coerceAtLeast(0)) })
    }

    /** Votes for [map]. A rider who joined sends it to the host; the host counts it at once. */
    fun castVote(map: String) {
        if (kind == Kind.CLIENT) {
            vote = vote?.cast(myId, map)   // shows at once; the host's count follows
            client?.send(Codec.msg(MsgType.VOTE) { it["v"] = JsonPrimitive(map) })
            return
        }
        countVote(myId, map)
    }

    private fun countVote(voter: String, map: String) {
        val v = vote ?: return
        val n = v.cast(voter, map)
        if (n == v) return
        vote = n; sendVote()
        if (n.allIn) finishVote()
    }

    /** Closes the vote, shows the winner (spinning between tied maps first), then starts the match. */
    private fun finishVote() {
        val v = vote?.resolve() ?: return
        if (vote?.over == true) return
        vote = v; sendVote()
        val w = v.winner ?: return
        val spin = if (v.tied.size > 1) TieSpin.totalMs(v.tied.size, v.tied.indexOf(w)) else 0L
        platform.post(spin + revealMs) {
            if (vote !== v) return@post
            lobby = lobby.copy(map = w); broadcastLobby()
            vote = null
            startMatch()
        }
    }

    /** A voter left the room. */
    private fun voterLeft(id: String) {
        val v = vote ?: return
        if (v.over) return
        vote = v.without(id); sendVote()
        if (vote?.allIn == true) finishVote()
    }

    /**
     * Starts [cfg] here. [start] tells the room (if there is one). Snapshots name their match, so it doesn't matter
     * if one from the match before arrives after it, or one of this match before it.
     */
    private fun launch(cfg: MatchConfig, start: JsonObject? = null) {
        lastCfg = cfg
        results = null
        reward = null
        playing = true
        val g = Game(cfg)
        val link = host?.let { h -> HostLink(h::sendFast) }
        if (start != null) host?.broadcast(start)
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

    /**
     * Another match straight away with the lobby as it stands: the same map (no second vote) and whoever is
     * in the room now, including anyone who joined during the last match (host or offline). After a
     * championship it starts a new one.
     */
    fun rematch() {
        if (kind == Kind.CLIENT) return
        champ = null
        startMatch()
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
        playing = false; vote = null
        engine.post { stopMatch() }
        runCatching { host?.close() }; runCatching { client?.close() }
        host = null; client = null
        wifi?.close()
    }

    // ------------------------------------------------------------------ hosting

    /** Opens a room with [make], which builds the transport given the callbacks. */
    fun host(make: (HostEvents) -> HostTransport) {
        status = "Opening the room…"
        lobby = Setup.withBots(Lobby(players = listOf(me())), 3)
        host = make(object : HostEvents {
            override fun onReady(address: String) = ui {
                this@Session.address = address
                status = null
                connected = true
                broadcastLobby()
            }
            override fun onError(message: String) = ui { status = message; ended = message }
            override fun onJoin(id: String) = ui { /* they say hello next */ }
            override fun onLeave(id: String) = ui {
                val p = lobby.players.firstOrNull { it.id == id } ?: return@ui
                lobby = lobby.copy(players = lobby.players.filter { it.id != id })
                note("${p.name} left")
                engine.post { riderLeft(id) }
                broadcastLobby()
                voterLeft(id)
            }
            override fun onMessage(id: String, o: JsonObject) {
                when (o.s("t")) {
                    // controls are hot: straight to the engine, no UI hop
                    MsgType.IN -> engine.remoteInput(id, o)
                    MsgType.PING -> host?.send(id, Codec.msg(MsgType.PONG) { it["c"] = o["c"] ?: JsonPrimitive(0) })
                    MsgType.HELLO -> ui { if (sameVersion(id, o)) join(id, o) }
                    MsgType.CUST -> ui { if (lobby.players.any { it.id == id }) join(id, o) }
                    MsgType.VOTE -> ui { o.s("v")?.let { countVote(id, it) } }
                    MsgType.TEAM -> ui { setTeam(id, (o["v"] as? JsonPrimitive)?.content?.toIntOrNull() ?: 0) }
                    MsgType.READY -> ui {
                        val v = (o["v"] as? JsonPrimitive)?.content == "true"
                        lobby = lobby.copy(players = lobby.players.map { if (it.id == id) it.copy(ready = v) else it })
                        broadcastLobby()
                    }
                }
            }
        })
    }

    /** Checks the version in rider [id]'s hello [o]. If it isn't ours, tells them (and the host) why and disconnects them. */
    private fun sameVersion(id: String, o: JsonObject): Boolean {
        val why = versionMismatch(host = platform.version, rider = o.s("v")) ?: return true
        host?.send(id, Codec.msg(MsgType.KICK) { it["why"] = JsonPrimitive(why) }); host?.kick(id)
        note("${riderName(o)} couldn't join: they have ${o.s("v") ?: "an older version"}, you have ${platform.version}")
        return false
    }

    private fun riderName(o: JsonObject) = (o.s("name") ?: "Rider").take(16).ifBlank { "Rider" }

    /** A rider said hello or changed their design. */
    private fun join(id: String, o: JsonObject) {
        val h = host ?: return
        val name = riderName(o)
        val existing = lobby.players.any { it.id == id }
        val team = lobby.players.firstOrNull { it.id == id }?.team ?: if (lobby.teams) lobby.smallerTeam() else 0
        val p = LobbyPlayer(id, name, Design.fromJson(o["design"]), ready = lobby.players.firstOrNull { it.id == id }?.ready ?: true, team = team)
        if (!existing && !lobby.hasRoom) {
            // a person takes a bot's seat; with no bots left the room is full
            if (lobby.bots.isEmpty() || lobby.players.size >= lobby.maxPlayers) {
                h.send(id, Codec.msg(MsgType.KICK) { it["why"] = JsonPrimitive("The room is full") }); h.kick(id); return
            }
            lobby = lobby.copy(bots = lobby.bots.dropLast(1))
        }
        lobby = if (existing) lobby.copy(players = lobby.players.map { if (it.id == id) p else it }) else lobby.copy(players = lobby.players + p)
        if (!existing) {
            h.send(id, Codec.msg(MsgType.WELCOME) { it["id"] = JsonPrimitive(id); it["v"] = JsonPrimitive(platform.version) })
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
        lobby = lobby.copy(players = lobby.players.filter { it.id != id }); broadcastLobby(); voterLeft(id)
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
                client?.send(Codec.msg(MsgType.HELLO) { it["v"] = JsonPrimitive(platform.version); it["name"] = JsonPrimitive(m.name); it["design"] = m.design.toJson() })
            }
            override fun onClose(reason: String) = ui { if (ended == null) { ended = reason; close() } }
            override fun onMessage(o: JsonObject) {
                when (o.s("t")) {
                    MsgType.SNAP -> engine.snapshot(o)
                    MsgType.PONG -> { val rtt = (clockMs() - pingT) / 1000.0; engine.post { setRtt(rtt) } }
                    else -> ui { clientMessage(o) }
                }
            }
        })
    }

    private fun clientMessage(o: JsonObject) {
        when (o.s("t")) {
            MsgType.WELCOME -> {
                myId = o.s("id") ?: myId
                // hosts since 2.9.5 turn other versions away themselves; an older one lets everyone in
                versionMismatch(host = o.s("v"), rider = platform.version)?.let { ended = it; close() }
            }
            MsgType.LOBBY, MsgType.TO_LOBBY -> {
                (o["lobby"] as? JsonObject)?.let { lobby = Codec.lobby(it) }
                if (o.s("t") == MsgType.TO_LOBBY) { playing = false; results = null; engine.post { stopMatch() } }
            }
            MsgType.VOTE -> (o["vote"] as? JsonObject)?.let {
                val v = MapVote.fromJson(it)
                // keep this phone's own pick showing until the host's count includes it
                val mine = vote?.votes?.get(myId)
                vote = if (mine != null && v.votes[myId] == null && !v.over) v.cast(myId, mine) else v
                if (!v.over) voteEndsAt = clockMs() + MapVote.leftMs(it)
            }
            MsgType.START -> {
                vote = null
                val cfg = Codec.config(o["init"] as? JsonObject ?: return)
                if (cfg.players.none { it.id == myId }) { note("A match is on: you'll ride in the next one"); return }
                champ = if (o["cn"] != null) Championship(List(o.i("cn")) { LobbyMode.ARENA to "" }, o.i("ci")) else null
                results = null
                reward = null
                playing = true
                lastCfg = cfg
                val w = ClientWorld(cfg, myId)
                val c = client
                engine.post { startRemote(w, ClientLink { c?.sendFast(it) }) }
                pingT = clockMs(); client?.send(Codec.msg(MsgType.PING) { it["c"] = JsonPrimitive(pingT) })
            }
            MsgType.RESULTS -> (o["r"] as? JsonObject)?.let { val r = Results.fromJson(it); r.champ?.let { c -> champ = c }; showResults(r) }
            MsgType.KICK -> { ended = o.s("why") ?: "Removed from the room"; close() }
        }
    }

}

