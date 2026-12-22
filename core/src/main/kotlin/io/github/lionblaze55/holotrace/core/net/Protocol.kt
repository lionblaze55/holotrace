/*
 * What riders send each other in a multiplayer match, as JSON. The host runs the real match and
 * sends snapshots; riders who joined send their controls.
 *
 * Message types ("t"):
 *   rider -> host   hello   {name, design}               first message after connecting
 *                   cust    {name, design}               only when the rider changes their design
 *                   ready   {v}                           ready or not
 *                   team    {v}                           which side to ride for (1 Red, 2 Blue) in a team lobby
 *                   in      {s,b,k,h,j,i,l,r}            controls, about 30 times a second while they change
 *                   ping    {c}                           round-trip timing
 *                   vote    {v}                           the map this rider votes for
 *   host -> rider   welcome {id}                          the rider's id in the lobby
 *                   lobby   {lobby}                       the lobby, whenever it changes
 *                   vote    {vote, left}                  the map vote: maps, voters, votes, time left, and
 *                                                         once it's over the winner (see MapVote)
 *                   start   {init, champ}                 a match starts: everything needed to set it up
 *                   s       snapshot (see [Snapshots])    20 times a second
 *                   results {r}                           the match is over
 *                   toLobby {lobby}                       back to the lobby
 *                   kick    {}                            removed by the host
 *                   pong    {c}
 *
 * The old web version re-sent a rider's design whenever the lobby echoed it back slightly
 * differently, which made the host and riders rebuild the lobby screen in a loop. Here a design is
 * only sent when the rider changes it ([MsgType.CUST]), never in reply to a lobby update.
 */
package io.github.lionblaze55.holotrace.core.net

import io.github.lionblaze55.holotrace.core.data.Design
import io.github.lionblaze55.holotrace.core.data.Maps
import io.github.lionblaze55.holotrace.core.match.Lobby
import io.github.lionblaze55.holotrace.core.match.LobbyBot
import io.github.lionblaze55.holotrace.core.match.LobbyMode
import io.github.lionblaze55.holotrace.core.match.LobbyPlayer
import io.github.lionblaze55.holotrace.core.sim.Game
import io.github.lionblaze55.holotrace.core.sim.GameEvent
import io.github.lionblaze55.holotrace.core.sim.Input
import io.github.lionblaze55.holotrace.core.sim.MatchConfig
import io.github.lionblaze55.holotrace.core.sim.Mode
import io.github.lionblaze55.holotrace.core.sim.PlayerSlot
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.put
import kotlin.math.roundToInt

/** Message type names. */
object MsgType {
    const val HELLO = "hello"; const val CUST = "cust"; const val READY = "ready"; const val TEAM = "team"; const val IN = "in"; const val PING = "ping"; const val VOTE = "vote"
    const val WELCOME = "welcome"; const val LOBBY = "lobby"; const val START = "start"; const val SNAP = "s"
    const val RESULTS = "results"; const val TO_LOBBY = "toLobby"; const val KICK = "kick"; const val PONG = "pong"
}

/** Small helpers for reading loosely typed JSON. */
object J {
    /** [s] as a JSON object, or null if it isn't one. */
    fun parse(s: String): JsonObject? = try { Json.parseToJsonElement(s) as? JsonObject } catch (e: Exception) { null }
    // Fields read with a fallback instead of throwing, since messages come from other phones:
    // s string, i int, d double, b boolean; on arrays, by index.
    fun JsonObject.s(k: String): String? = (this[k] as? JsonPrimitive)?.takeIf { it !is JsonNull }?.content
    fun JsonObject.i(k: String, d: Int = 0): Int = (this[k] as? JsonPrimitive)?.intOrNull ?: (this[k] as? JsonPrimitive)?.doubleOrNull?.toInt() ?: d
    fun JsonObject.d(k: String, d: Double = 0.0): Double = (this[k] as? JsonPrimitive)?.doubleOrNull ?: d
    fun JsonObject.b(k: String): Boolean = (this[k] as? JsonPrimitive)?.booleanOrNull ?: false
    fun JsonArray.d(i: Int): Double = (getOrNull(i) as? JsonPrimitive)?.doubleOrNull ?: 0.0
    fun JsonArray.i(i: Int): Int = d(i).roundToInt()
    fun JsonArray.s(i: Int): String? = (getOrNull(i) as? JsonPrimitive)?.takeIf { it !is JsonNull }?.content
    /** Rounds to [dp] decimal places, to keep messages short. */
    fun r(v: Double, dp: Int): Double { val k = Math.pow(10.0, dp.toDouble()); return Math.round(v * k) / k }
}

/** Encoding of lobbies, match setups and controls. */
object Codec {
    /** The lobby, both ways: settings, people and bots. */
    fun lobby(l: Lobby): JsonObject = buildJsonObject {
        put("mode", l.mode.name); put("map", l.map); put("time", l.time); put("target", l.target); put("laps", l.laps)
        put("trailLen", l.trailLen); put("trailEndless", l.trailEndless); put("speed", l.speed); put("pickups", l.pickups)
        put("max", l.maxPlayers); put("format", l.format); put("teams", l.teams); put("pool", l.mapPool)
        put("players", JsonArray(l.players.map { p -> buildJsonObject {
            put("id", p.id); put("name", p.name); put("design", p.design.toJson()); put("host", p.host); put("ready", p.ready); put("team", p.team)
        } }))
        put("bots", JsonArray(l.bots.map { b -> buildJsonObject { put("id", b.id); put("name", b.name); put("design", b.design.toJson()); put("skill", b.skill); put("team", b.team) } }))
    }
    fun lobby(o: JsonObject): Lobby = with(J) {
        val d = Lobby()
        Lobby(
            mode = LobbyMode.entries.firstOrNull { it.name == o.s("mode") } ?: d.mode, map = o.s("map") ?: d.map, time = o.i("time", d.time).coerceIn(1, 10),
            target = o.i("target", d.target).coerceIn(1, 9), laps = o.i("laps", d.laps).coerceIn(1, 9), trailLen = o.i("trailLen", d.trailLen).coerceIn(60, 2000),
            trailEndless = o.b("trailEndless"), speed = o.s("speed") ?: d.speed, pickups = (o["pickups"] as? JsonPrimitive)?.booleanOrNull ?: true,
            maxPlayers = o.i("max", d.maxPlayers).coerceIn(2, 8), format = o.i("format", 1).coerceIn(1, 9), teams = o.b("teams"), mapPool = (o.s("pool") ?: d.mapPool).let { if (it.isEmpty() || it in Maps.POOLS) it else "all" },
            players = (o["players"] as? JsonArray)?.mapNotNull { e -> (e as? JsonObject)?.let { p ->
                LobbyPlayer(p.s("id") ?: return@let null, (p.s("name") ?: "Rider").take(16), Design.fromJson(p["design"]), p.b("host"), (p["ready"] as? JsonPrimitive)?.booleanOrNull ?: true, p.i("team").coerceIn(0, 2))
            } } ?: emptyList(),
            bots = (o["bots"] as? JsonArray)?.mapNotNull { e -> (e as? JsonObject)?.let { b ->
                LobbyBot(b.s("id") ?: return@let null, (b.s("name") ?: "Bot").take(16), Design.fromJson(b["design"]), b.d("skill", 0.55).coerceIn(0.1, 1.0), b.i("team").coerceIn(0, 2))
            } } ?: emptyList(),
        )
    }

    /** A match setup, sent with "start": everything a rider needs to set up the host's match locally. */
    fun config(c: MatchConfig): JsonObject = buildJsonObject {
        put("mode", c.mode.name); put("map", c.map); put("seed", c.seed); put("trail", c.trail); c.trailLen?.let { put("trailLen", it) }
        put("laps", c.laps); put("pickups", c.pickups); put("speedMul", c.speedMul); put("target", c.target)
        put("dm", c.dm); put("teams", c.teams); put("timeLimit", c.timeLimit); put("maxRounds", c.maxRounds); put("intro", c.introSeconds)
        put("players", JsonArray(c.players.map { p -> buildJsonObject {
            put("id", p.id); put("name", p.name); put("design", p.design.toJson()); put("bot", p.isBot); put("team", p.team)
        } }))
    }
    /** The match setup back from JSON. */
    fun config(o: JsonObject): MatchConfig = with(J) {
        MatchConfig(
            mode = if (o.s("mode") == Mode.RACE.name) Mode.RACE else Mode.ARENA, map = o.s("map") ?: "basin",
            players = (o["players"] as? JsonArray)?.mapNotNull { e -> (e as? JsonObject)?.let { p ->
                PlayerSlot(p.s("id") ?: return@let null, (p.s("name") ?: "Rider").take(16), Design.fromJson(p["design"]), isBot = p.b("bot"), team = p.i("team"))
            } } ?: emptyList(),
            seed = o.d("seed").toLong(), trail = o.s("trail") ?: "medium", trailLen = (o["trailLen"] as? JsonPrimitive)?.doubleOrNull,
            laps = o.i("laps"), pickups = o.b("pickups"), speedMul = o.d("speedMul", 1.0), target = o.i("target", 3),
            dm = o.b("dm"), teams = o.b("teams"), timeLimit = o.d("timeLimit", 180.0), maxRounds = o.i("maxRounds", 99), introSeconds = o.d("intro", MatchConfig.INTRO_SECONDS),
        )
    }

    /**
     * Your controls, and [since]: the time on your own clock (ClientWorld.inputT) when you started
     * holding them. The host echoes it back so your cycle can be checked against the right moment.
     */
    fun input(i: Input, since: Double = -1.0) = buildJsonObject {
        put("t", MsgType.IN); put("s", J.r(i.steer, 3)); put("b", i.boost); put("k", i.brake); put("h", J.r(i.thr, 2))
        put("j", i.jump); put("i", i.item); put("l", i.snapL); put("r", i.snapR)
        if (since >= 0) put("c", J.r(since, 3))
    }
    /** The rider's clock time sent with controls (see [input]), or -1 if none. */
    fun inputSince(o: JsonObject) = with(J) { o.d("c", -1.0) }
    /** A rider's controls back from JSON, written over [into] so nothing new is allocated. */
    fun input(o: JsonObject, into: Input) = with(J) {
        into.steer = o.d("s").coerceIn(-1.0, 1.0); into.boost = o.b("b"); into.brake = o.b("k"); into.thr = o.d("h").coerceIn(-1.0, 1.0)
        into.jump = o.i("j"); into.item = o.i("i"); into.snapL = o.i("l"); into.snapR = o.i("r")
    }

    /** Builds a message of type [t] with fields from [body]. */
    fun msg(t: String, body: (MutableMap<String, JsonElement>) -> Unit = {}): JsonObject { val m = LinkedHashMap<String, JsonElement>(); m["t"] = JsonPrimitive(t); body(m); return JsonObject(m) }
}

/** Events as JSON, so riders who joined hear and see the same things. */
object Events {
    /** A match event as JSON, for the snapshot it rides in; null for events riders don't need. */
    fun encode(e: GameEvent): JsonObject? = buildJsonObject {
        when (e) {
            is GameEvent.Countdown -> { put("k", "cd"); put("n", e.n) }
            GameEvent.Intro -> put("k", "intro")
            GameEvent.Go -> put("k", "go")
            is GameEvent.Round -> { put("k", "round"); put("r", e.r) }
            is GameEvent.RoundEnd -> { put("k", "roundEnd"); put("w", e.winnerId); put("wn", e.winnerName) }
            is GameEvent.MatchEnd -> { put("k", "matchEnd"); put("st", JsonArray(e.standings.map { JsonPrimitive(it) })) }
            is GameEvent.TimeLeft -> { put("k", "tl"); put("s", e.secondsLeft) }
            is GameEvent.Shatter -> { put("k", "sh"); put("id", e.id); put("by", e.by); put("bn", e.byName); put("x", J.r(e.x, 2)); put("z", J.r(e.z, 2)); put("y", J.r(e.y, 2)); put("h", J.r(e.h, 3)); put("v", J.r(e.v, 1)) }
            is GameEvent.Respawn -> { put("k", "resp"); put("id", e.id); put("x", J.r(e.x, 2)); put("z", J.r(e.z, 2)) }
            is GameEvent.Jump -> { put("k", "jump"); put("id", e.id) }
            is GameEvent.Land -> { put("k", "land"); put("id", e.id) }
            is GameEvent.Launch -> { put("k", "ramp"); put("id", e.id) }
            is GameEvent.BoostPad -> { put("k", "pad"); put("id", e.id) }
            is GameEvent.Snap -> { put("k", "snap"); put("id", e.id) }
            is GameEvent.Ram -> { put("k", "ram"); put("a", e.a); put("b", e.b); put("x", J.r(e.x, 2)); put("z", J.r(e.z, 2)); put("p", J.r(e.power, 2)) }
            is GameEvent.Glance -> { put("k", "gl"); put("id", e.id); put("by", e.by); put("x", J.r(e.x, 2)); put("z", J.r(e.z, 2)); put("y", J.r(e.y, 2)); put("nx", J.r(e.nx, 3)); put("nz", J.r(e.nz, 3)); put("tx", J.r(e.tx, 3)); put("tz", J.r(e.tz, 3)); put("p", J.r(e.power, 2)) }
            is GameEvent.Scrape -> { put("k", "scrape"); put("id", e.id); put("x", J.r(e.x, 2)); put("z", J.r(e.z, 2)); put("y", J.r(e.y, 2)); put("sd", e.side) }
            is GameEvent.Lap -> { put("k", "lap"); put("id", e.id); put("lap", e.lap) }
            is GameEvent.Finish -> { put("k", "fin"); put("id", e.id); put("p", e.place) }
            is GameEvent.ShieldHit -> { put("k", "shield"); put("id", e.id) }
            is GameEvent.PickupSpawned -> { put("k", "pu+"); put("id", e.id); put("t", e.type); put("x", J.r(e.x, 2)); put("z", J.r(e.z, 2)); put("y", J.r(e.y, 2)) }
            is GameEvent.PickupTaken -> { put("k", "pu-"); put("id", e.id); put("by", e.by); put("t", e.type) }
            is GameEvent.PickupBack -> { put("k", "pu="); put("id", e.id) }
            is GameEvent.Collapse -> { put("k", "col"); put("id", e.id); put("x", J.r(e.x, 2)); put("z", J.r(e.z, 2)); put("r", e.r)
                put("rm", buildJsonArray { for ((o, n) in e.removed) add(buildJsonArray { add(JsonPrimitive(o)); add(JsonPrimitive(n)) }) }) }
            is GameEvent.UseItem -> { put("k", "use"); put("id", e.id); put("t", e.type) }
        }
    }

    /** An event back from JSON; null for anything unknown (a newer version's event, say). */
    fun decode(o: JsonObject): GameEvent? = with(J) {
        val id = o.s("id") ?: ""
        when (o.s("k")) {
            "cd" -> GameEvent.Countdown(o.i("n")); "intro" -> GameEvent.Intro; "go" -> GameEvent.Go; "round" -> GameEvent.Round(o.i("r"))
            "roundEnd" -> GameEvent.RoundEnd(o.s("w"), o.s("wn"))
            "matchEnd" -> GameEvent.MatchEnd((o["st"] as? JsonArray)?.mapNotNull { (it as? JsonPrimitive)?.content } ?: emptyList())
            "tl" -> GameEvent.TimeLeft(o.i("s"))
            "sh" -> GameEvent.Shatter(id, o.s("by"), o.s("bn"), o.d("x"), o.d("z"), o.d("y"), o.d("h"), o.d("v"))
            "resp" -> GameEvent.Respawn(id, o.d("x"), o.d("z"))
            "jump" -> GameEvent.Jump(id); "land" -> GameEvent.Land(id); "ramp" -> GameEvent.Launch(id); "pad" -> GameEvent.BoostPad(id); "snap" -> GameEvent.Snap(id)
            "ram" -> GameEvent.Ram(o.s("a") ?: "", o.s("b") ?: "", o.d("x"), o.d("z"), o.d("p"))
            "gl" -> GameEvent.Glance(id, o.s("by") ?: "wall", o.d("x"), o.d("z"), o.d("y"), o.d("nx"), o.d("nz"), o.d("tx"), o.d("tz"), o.d("p"))
            "scrape" -> GameEvent.Scrape(id, o.d("x"), o.d("z"), o.d("y"), o.d("sd"))
            "lap" -> GameEvent.Lap(id, o.i("lap")); "fin" -> GameEvent.Finish(id, o.i("p"))
            "shield" -> GameEvent.ShieldHit(id)
            "pu+" -> GameEvent.PickupSpawned(o.i("id"), o.s("t") ?: "surge", o.d("x"), o.d("z"), o.d("y"))
            "pu-" -> GameEvent.PickupTaken(o.i("id"), o.s("by") ?: "", o.s("t") ?: "surge")
            "pu=" -> GameEvent.PickupBack(o.i("id"))
            "col" -> GameEvent.Collapse(id, o.d("x"), o.d("z"), o.d("r"), (o["rm"] as? JsonArray)?.mapNotNull { (it as? JsonArray)?.let { a -> (a.s(0) ?: "") to a.i(1) } } ?: emptyList())
            "use" -> GameEvent.UseItem(id, o.s("t") ?: "")
            else -> null
        }
    }
}

/** Snapshots of the host's match. */
object Snapshots {
    private val ITEMS = listOf(null, "surge", "phase", "aegis", "collapse", "longwake")

    /**
     * The match now. [sent] remembers, per cycle, the last wake segment each rider already has, so
     * only new segments are sent. [events] are the events since the last snapshot.
     */
    fun encode(g: Game, sent: MutableMap<String, Int>, events: List<GameEvent>): JsonObject = buildJsonObject {
        put("t", MsgType.SNAP); put("tk", g.tick); put("ph", g.phase.name); put("pt", J.r(g.phaseT, 2)); put("sh", J.r(g.shrink, 3)); put("rd", g.round); put("rt", J.r(g.roundT, 1))
        put("c", buildJsonArray {
            for (q in g.cycles) add(buildJsonArray {
                val fl = (if (q.alive) 1 else 0) or (if (q.emitting) 2 else 0) or (if (q.boosting) 4 else 0) or (if (q.shield) 8 else 0) or (if (q.finished) 16 else 0) or (if (q.dissolve) 32 else 0) or (if (q.air) 64 else 0)
                fun n(v: Double, dp: Int) = add(JsonPrimitive(J.r(v, dp)))
                add(JsonPrimitive(q.id)); n(q.x, 2); n(q.z, 2); n(q.y, 2); n(q.h, 3); n(q.v, 1); add(JsonPrimitive(fl)); n(q.boost, 0); n(q.steer, 2)
                n(q.lpx, 2); n(q.lpz, 2); n(q.lpy, 2); add(JsonPrimitive(q.segN)); add(JsonPrimitive(q.lap)); n(q.dist, 1); n(q.jumpT, 2); n(q.phaseT, 2); n(q.invulnT, 2)
                n(q.surgeT, 2); add(JsonPrimitive(ITEMS.indexOf(q.item))); add(JsonPrimitive(q.roundWins)); add(JsonPrimitive(q.kills)); n(q.longT, 2); add(JsonPrimitive(q.place))
                n(q.kx, 2); n(q.kz, 2); n(q.vy, 1); add(JsonPrimitive(q.deaths)); add(JsonPrimitive(if (q.finished) J.r(q.finishT, 2) else 0.0))
            })
        })
        put("g", buildJsonObject {
            for (q in g.cycles) {
                val last = sent[q.id] ?: -1
                put(q.id, buildJsonArray {
                    add(JsonPrimitive(if (q.segs.isEmpty()) q.segN else q.segs.first().n))
                    add(buildJsonArray { for (s in q.segs) if (s.n > last && !s.dead) add(buildJsonArray { add(JsonPrimitive(s.n)); for (v in doubleArrayOf(s.ax, s.az, s.ay, s.bx, s.bz, s.by)) add(JsonPrimitive(J.r(v, 2))) }) })
                })
                if (q.segs.isNotEmpty()) sent[q.id] = q.segs.last().n
            }
        })
        put("p", buildJsonArray { for (p in g.pickups) add(buildJsonArray { add(JsonPrimitive(p.id)); add(JsonPrimitive(p.type)); add(JsonPrimitive(J.r(p.x, 2))); add(JsonPrimitive(J.r(p.z, 2))); add(JsonPrimitive(J.r(p.y, 2))); add(JsonPrimitive(if (p.gone > 0) 1 else 0)) }) })
        // for each rider's own prediction: the clock time their controls started (their clock) and how long the host has applied them
        val acks = g.cycles.filter { it.inSince >= 0 }
        if (acks.isNotEmpty()) put("a", buildJsonObject { for (q in acks) put(q.id, buildJsonArray { add(JsonPrimitive(J.r(q.inSince, 3))); add(JsonPrimitive(J.r(g.t - q.inAt, 3))) }) })
        if (events.isNotEmpty()) put("e", JsonArray(events.mapNotNull { Events.encode(it) }))
    }

    /** The item name at [i] in the snapshot's item list. */
    fun item(i: Int): String? = ITEMS.getOrNull(i)

}
