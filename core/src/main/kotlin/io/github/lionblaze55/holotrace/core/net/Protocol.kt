/*
 * What riders send each other in a multiplayer match, as JSON. The host runs the real match and
 * sends snapshots; riders who joined send their controls.
 *
 * Message types ("t"):
 *   rider -> host   hello   {v, name, design}            first message after connecting; v is the game's version
 *                   cust    {name, design}               only when the rider changes their design
 *                   ready   {v}                           ready or not
 *                   team    {v}                           which side to ride for (1 Red, 2 Blue) in a team lobby
 *                   in      {s,b,k,h,j,i,l,r,c,m,got}    controls, 30 times a second
 *                   ping    {c}                           round-trip timing
 *                   vote    {v}                           the map this rider votes for
 *   host -> rider   welcome {id, v}                       the rider's id in the lobby, and the host's version
 *                   lobby   {lobby}                       the lobby, whenever it changes
 *                   vote    {vote, left}                  the map vote: maps, voters, votes, time left, and
 *                                                         once it's over the winner (see MapVote)
 *                   start   {init, champ}                 a match starts: everything needed to set it up
 *                   s       snapshot (see [SnapshotFeed]) 20 times a second
 *                   results {r}                           the match is over
 *                   toLobby {lobby}                       back to the lobby
 *                   kick    {why}                         turned away or removed: the reason to show
 *                   pong    {c}
 *
 * Controls and snapshots may be lost on the way or arrive out of order: waiting for a lost one to be sent again
 * would hold up the fresher ones behind it. Each message of controls is complete by itself, and says which snapshot
 * the rider last got; each snapshot carries everything since that one. Everything else always arrives, in order.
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
import io.github.lionblaze55.holotrace.core.sim.Cycle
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
    // rider -> host
    const val HELLO = "hello"
    const val CUST = "cust"
    const val READY = "ready"
    const val TEAM = "team"
    const val IN = "in"
    const val PING = "ping"
    // both ways
    const val VOTE = "vote"
    // host -> rider
    const val WELCOME = "welcome"
    const val LOBBY = "lobby"
    const val START = "start"
    const val SNAP = "s"
    const val RESULTS = "results"
    const val TO_LOBBY = "toLobby"
    const val KICK = "kick"
    const val PONG = "pong"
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
    // the same for a snapshot's cycles, by field name
    fun JsonArray.d(f: CycleField): Double = d(f.ordinal)
    fun JsonArray.i(f: CycleField): Int = i(f.ordinal)
    fun JsonArray.s(f: CycleField): String? = s(f.ordinal)
    /** Rounds to [dp] decimal places, to keep messages short. */
    fun r(v: Double, dp: Int): Double {
        val k = Math.pow(10.0, dp.toDouble())
        return Math.round(v * k) / k
    }
    /** A JSON object from its fields: text, numbers, true or false, null, or more JSON. */
    fun of(vararg fields: Pair<String, Any?>): JsonObject = JsonObject(fields.associate { (name, v) ->
        name to when (v) {
            null -> JsonNull
            is JsonElement -> v
            is String -> JsonPrimitive(v)
            is Number -> JsonPrimitive(v)
            is Boolean -> JsonPrimitive(v)
            else -> error("$name is a ${v::class}, which can't go in a message")
        }
    })
    fun <T> list(items: Iterable<T>, each: (T) -> JsonElement) = JsonArray(items.map(each))
}

/** Encoding of lobbies, match setups and controls. */
object Codec {
    /** The lobby, both ways: settings, people and bots. */
    fun lobby(l: Lobby): JsonObject = J.of(
        "mode" to l.mode.name, "map" to l.map, "pool" to l.mapPool,
        "time" to l.time, "target" to l.target, "laps" to l.laps,
        "trailLen" to l.trailLen, "trailEndless" to l.trailEndless,
        "speed" to l.speed, "pickups" to l.pickups,
        "max" to l.maxPlayers, "format" to l.format, "teams" to l.teams,
        "players" to J.list(l.players) { p ->
            J.of("id" to p.id, "name" to p.name, "design" to p.design.toJson(), "host" to p.host, "ready" to p.ready, "team" to p.team)
        },
        "bots" to J.list(l.bots) { b ->
            J.of("id" to b.id, "name" to b.name, "design" to b.design.toJson(), "skill" to b.skill, "team" to b.team)
        },
    )
    fun lobby(o: JsonObject): Lobby = with(J) {
        val d = Lobby()
        Lobby(
            mode = LobbyMode.entries.firstOrNull { it.name == o.s("mode") } ?: d.mode,
            map = o.s("map") ?: d.map,
            mapPool = (o.s("pool") ?: d.mapPool).let { if (it.isEmpty() || it in Maps.POOLS) it else "all" },
            time = o.i("time", d.time).coerceIn(1, 10),
            target = o.i("target", d.target).coerceIn(1, 9),
            laps = o.i("laps", d.laps).coerceIn(1, 9),
            trailLen = o.i("trailLen", d.trailLen).coerceIn(60, 2000),
            trailEndless = o.b("trailEndless"),
            speed = o.s("speed") ?: d.speed,
            pickups = (o["pickups"] as? JsonPrimitive)?.booleanOrNull ?: true,
            maxPlayers = o.i("max", d.maxPlayers).coerceIn(2, 8),
            format = o.i("format", 1).coerceIn(1, 9),
            teams = o.b("teams"),
            players = (o["players"] as? JsonArray)?.mapNotNull { e -> (e as? JsonObject)?.let { p ->
                LobbyPlayer(
                    p.s("id") ?: return@let null, (p.s("name") ?: "Rider").take(16), Design.fromJson(p["design"]), p.b("host"),
                    (p["ready"] as? JsonPrimitive)?.booleanOrNull ?: true, p.i("team").coerceIn(0, 2),
                )
            } } ?: emptyList(),
            bots = (o["bots"] as? JsonArray)?.mapNotNull { e -> (e as? JsonObject)?.let { b ->
                LobbyBot(
                    b.s("id") ?: return@let null, (b.s("name") ?: "Bot").take(16), Design.fromJson(b["design"]),
                    b.d("skill", 0.55).coerceIn(0.1, 1.0), b.i("team").coerceIn(0, 2),
                )
            } } ?: emptyList(),
        )
    }

    /** A match setup, sent with "start": everything a rider needs to set up the host's match locally. */
    fun config(c: MatchConfig): JsonObject = J.of(
        "mode" to c.mode.name, "map" to c.map, "seed" to c.seed,
        "trail" to c.trail, "trailLen" to c.trailLen,
        "laps" to c.laps, "pickups" to c.pickups, "speedMul" to c.speedMul, "target" to c.target,
        "dm" to c.dm, "teams" to c.teams,
        "timeLimit" to c.timeLimit, "maxRounds" to c.maxRounds, "intro" to c.introSeconds,
        "players" to J.list(c.players) { p ->
            J.of("id" to p.id, "name" to p.name, "design" to p.design.toJson(), "bot" to p.isBot, "team" to p.team)
        },
    )
    /** The match setup back from JSON. */
    fun config(o: JsonObject): MatchConfig = with(J) {
        MatchConfig(
            mode = if (o.s("mode") == Mode.RACE.name) Mode.RACE else Mode.ARENA,
            map = o.s("map") ?: "basin",
            players = (o["players"] as? JsonArray)?.mapNotNull { e -> (e as? JsonObject)?.let { p ->
                PlayerSlot(p.s("id") ?: return@let null, (p.s("name") ?: "Rider").take(16), Design.fromJson(p["design"]), isBot = p.b("bot"), team = p.i("team"))
            } } ?: emptyList(),
            seed = o.d("seed").toLong(),
            trail = o.s("trail") ?: "medium",
            trailLen = (o["trailLen"] as? JsonPrimitive)?.doubleOrNull,
            laps = o.i("laps"),
            pickups = o.b("pickups"),
            speedMul = o.d("speedMul", 1.0),
            target = o.i("target", 3),
            dm = o.b("dm"),
            teams = o.b("teams"),
            timeLimit = o.d("timeLimit", 180.0),
            maxRounds = o.i("maxRounds", 99),
            introSeconds = o.d("intro", MatchConfig.INTRO_SECONDS),
        )
    }

    /**
     * Your controls, and [since]: the time on your own clock (ClientWorld.inputT) when you started
     * holding them. The host echoes it back so your cycle can be checked against the right moment.
     * [match] is the match they're for (its seed) and [got] the tick of the latest snapshot you have.
     */
    fun input(i: Input, since: Double = -1.0, match: Long = 0, got: Int = -1): JsonObject = buildJsonObject {
        put("t", MsgType.IN); put("m", match); put("got", got)
        put("s", J.r(i.steer, 3)); put("h", J.r(i.thr, 2))
        put("b", i.boost); put("k", i.brake)
        put("j", i.jump); put("i", i.item)
        put("l", i.snapL); put("r", i.snapR)
        if (since >= 0) put("c", J.r(since, 3))
    }
    /** The rider's clock time sent with controls (see [input]), or -1 if none. */
    fun inputSince(o: JsonObject) = with(J) { o.d("c", -1.0) }
    /** The match they're for and the latest snapshot the rider has (see [input]). */
    fun inputMatch(o: JsonObject) = with(J) { o.d("m").toLong() }
    fun inputGot(o: JsonObject) = with(J) { o.i("got", -1) }
    /** A rider's controls back from JSON, written over [into] so nothing new is allocated. */
    fun input(o: JsonObject, into: Input) = with(J) {
        into.steer = o.d("s").coerceIn(-1.0, 1.0)
        into.thr = o.d("h").coerceIn(-1.0, 1.0)
        into.boost = o.b("b"); into.brake = o.b("k")
        into.jump = o.i("j"); into.item = o.i("i")
        into.snapL = o.i("l"); into.snapR = o.i("r")
    }

    /** Builds a message of type [t] with fields from [body]. */
    fun msg(t: String, body: (MutableMap<String, JsonElement>) -> Unit = {}): JsonObject {
        val fields = LinkedHashMap<String, JsonElement>()
        fields["t"] = JsonPrimitive(t)
        body(fields)
        return JsonObject(fields)
    }
}

/** Events as JSON, so riders who joined hear and see the same things. */
object Events {
    /** A match event as JSON, for the snapshot it rides in. */
    fun encode(e: GameEvent): JsonObject = when (e) {
        is GameEvent.Countdown -> event("cd", "n" to e.n)
        GameEvent.Intro -> event("intro")
        GameEvent.Go -> event("go")
        is GameEvent.Round -> event("round", "r" to e.r)
        is GameEvent.RoundEnd -> event("roundEnd", "w" to e.winnerId, "wn" to e.winnerName)
        is GameEvent.MatchEnd -> event("matchEnd", "st" to J.list(e.standings) { JsonPrimitive(it) })
        is GameEvent.TimeLeft -> event("tl", "s" to e.secondsLeft)
        is GameEvent.Shatter -> event("sh", "id" to e.id, "by" to e.by, "bn" to e.byName, "x" to cm(e.x), "z" to cm(e.z), "y" to cm(e.y), "h" to J.r(e.h, 3), "v" to J.r(e.v, 1))
        is GameEvent.Respawn -> event("resp", "id" to e.id, "x" to cm(e.x), "z" to cm(e.z))
        is GameEvent.Jump -> event("jump", "id" to e.id)
        is GameEvent.Land -> event("land", "id" to e.id)
        is GameEvent.Launch -> event("ramp", "id" to e.id)
        is GameEvent.BoostPad -> event("pad", "id" to e.id)
        is GameEvent.Snap -> event("snap", "id" to e.id)
        is GameEvent.Ram -> event("ram", "a" to e.a, "b" to e.b, "x" to cm(e.x), "z" to cm(e.z), "p" to J.r(e.power, 2))
        is GameEvent.Glance -> event(
            "gl", "id" to e.id, "by" to e.by, "x" to cm(e.x), "z" to cm(e.z), "y" to cm(e.y),
            "nx" to J.r(e.nx, 3), "nz" to J.r(e.nz, 3), "tx" to J.r(e.tx, 3), "tz" to J.r(e.tz, 3), "p" to J.r(e.power, 2),
        )
        is GameEvent.Scrape -> event("scrape", "id" to e.id, "x" to cm(e.x), "z" to cm(e.z), "y" to cm(e.y), "sd" to e.side)
        is GameEvent.Lap -> event("lap", "id" to e.id, "lap" to e.lap)
        is GameEvent.Finish -> event("fin", "id" to e.id, "p" to e.place)
        is GameEvent.ShieldHit -> event("shield", "id" to e.id)
        is GameEvent.PickupSpawned -> event("pu+", "id" to e.id, "t" to e.type, "x" to cm(e.x), "z" to cm(e.z), "y" to cm(e.y))
        is GameEvent.PickupTaken -> event("pu-", "id" to e.id, "by" to e.by, "t" to e.type)
        is GameEvent.PickupBack -> event("pu=", "id" to e.id)
        is GameEvent.Collapse -> event(
            "col", "id" to e.id, "x" to cm(e.x), "z" to cm(e.z), "r" to e.r,
            "rm" to J.list(e.removed) { (owner, n) -> JsonArray(listOf(JsonPrimitive(owner), JsonPrimitive(n))) },
        )
        is GameEvent.UseItem -> event("use", "id" to e.id, "t" to e.type)
    }

    private fun event(kind: String, vararg fields: Pair<String, Any?>) = J.of("k" to kind, *fields)

    /** A position in metres, to the centimetre. */
    private fun cm(v: Double) = J.r(v, 2)

    /** An event back from JSON; null for anything unknown (a newer version's event, say). */
    fun decode(o: JsonObject): GameEvent? = with(J) {
        val id = o.s("id") ?: ""
        when (o.s("k")) {
            "cd" -> GameEvent.Countdown(o.i("n"))
            "intro" -> GameEvent.Intro
            "go" -> GameEvent.Go
            "round" -> GameEvent.Round(o.i("r"))
            "roundEnd" -> GameEvent.RoundEnd(o.s("w"), o.s("wn"))
            "matchEnd" -> GameEvent.MatchEnd((o["st"] as? JsonArray)?.mapNotNull { (it as? JsonPrimitive)?.content } ?: emptyList())
            "tl" -> GameEvent.TimeLeft(o.i("s"))
            "sh" -> GameEvent.Shatter(id, o.s("by"), o.s("bn"), o.d("x"), o.d("z"), o.d("y"), o.d("h"), o.d("v"))
            "resp" -> GameEvent.Respawn(id, o.d("x"), o.d("z"))
            "jump" -> GameEvent.Jump(id)
            "land" -> GameEvent.Land(id)
            "ramp" -> GameEvent.Launch(id)
            "pad" -> GameEvent.BoostPad(id)
            "snap" -> GameEvent.Snap(id)
            "ram" -> GameEvent.Ram(o.s("a") ?: "", o.s("b") ?: "", o.d("x"), o.d("z"), o.d("p"))
            "gl" -> GameEvent.Glance(id, o.s("by") ?: "wall", o.d("x"), o.d("z"), o.d("y"), o.d("nx"), o.d("nz"), o.d("tx"), o.d("tz"), o.d("p"))
            "scrape" -> GameEvent.Scrape(id, o.d("x"), o.d("z"), o.d("y"), o.d("sd"))
            "lap" -> GameEvent.Lap(id, o.i("lap"))
            "fin" -> GameEvent.Finish(id, o.i("p"))
            "shield" -> GameEvent.ShieldHit(id)
            "pu+" -> GameEvent.PickupSpawned(o.i("id"), o.s("t") ?: "surge", o.d("x"), o.d("z"), o.d("y"))
            "pu-" -> GameEvent.PickupTaken(o.i("id"), o.s("by") ?: "", o.s("t") ?: "surge")
            "pu=" -> GameEvent.PickupBack(o.i("id"))
            "col" -> GameEvent.Collapse(
                id, o.d("x"), o.d("z"), o.d("r"),
                (o["rm"] as? JsonArray)?.mapNotNull { (it as? JsonArray)?.let { a -> (a.s(0) ?: "") to a.i(1) } } ?: emptyList(),
            )
            "use" -> GameEvent.UseItem(id, o.s("t") ?: "")
            else -> null
        }
    }
}

/**
 * What a snapshot says about each cycle: one list of numbers per cycle, in this order. The names here are
 * the only place the order is written down; [Snapshots] fills the list and [ClientWorld] reads it by name.
 */
enum class CycleField {
    ID, X, Z, Y, HEADING, SPEED,
    /** Yes-or-no facts packed into one number: see [CycleFlag]. */
    FLAGS,
    BOOST, STEER,
    /** Where the wake piece still being laid starts, and that piece's number. */
    WAKE_X, WAKE_Z, WAKE_Y, WAKE_N,
    LAP, DISTANCE,
    /** Seconds left: of the jump, of phasing, of respawn protection, of a surge. */
    JUMP_T, PHASE_T, INVULN_T, SURGE_T,
    /** The held item, as a number (see [Snapshots.item]). */
    ITEM,
    ROUND_WINS, KILLS,
    /** Seconds left of a long wake. */
    LONG_T,
    PLACE,
    /** The knock from a bounce, and the speed upward. */
    KNOCK_X, KNOCK_Z, RISE,
    DEATHS, FINISH_T,
}

/** The yes-or-no facts in [CycleField.FLAGS], each its own bit. */
enum class CycleFlag { ALIVE, EMITTING, BOOSTING, SHIELD, FINISHED, DISSOLVING, IN_AIR;
    val bit = 1 shl ordinal
    /** True if this one is set in [flags]. */
    fun inside(flags: Int) = flags and bit != 0
}

/**
 * The host's snapshots of match [g] for each rider. Any of them may get lost, so each one carries the wakes and
 * events since the last snapshot that rider said they [got].
 */
class SnapshotFeed(private val g: Game) {
    /** What a rider has once they've got the snapshot of [tick]: each wake up to which segment, and how many events. */
    private class Mark(val tick: Int, val wakes: Map<String, Int>, val events: Int)
    private class Rider { var has = Mark(-1, emptyMap(), 0); val sent = ArrayDeque<Mark>() }
    private val riders = HashMap<String, Rider>()
    private val events = ArrayList<JsonElement>()

    fun add(all: List<GameEvent>) { for (e in all) events += Events.encode(e) }

    /** The snapshot to send rider [id] now. */
    fun next(id: String): JsonObject {
        val r = riders.getOrPut(id) { Rider() }
        r.sent.addLast(Mark(g.tick, g.cycles.filter { it.segs.isNotEmpty() }.associate { it.id to it.segs.last().n }, events.size))
        if (r.sent.size > KEEP) r.sent.removeFirst()
        return Snapshots.encode(g, r.has.wakes, events.subList(r.has.events, events.size), r.has.events)
    }

    /** Rider [id] says the snapshot of [tick] reached them. */
    fun got(id: String, tick: Int) {
        val r = riders[id] ?: return
        while (r.sent.isNotEmpty() && r.sent.first().tick <= tick) { val m = r.sent.removeFirst(); if (m.tick == tick) r.has = m }
    }

    private companion object {
        /** Ten seconds of snapshots. */
        const val KEEP = 200
    }
}

/** Snapshots of the host's match. */
object Snapshots {
    private val ITEMS = listOf(null, "surge", "phase", "aegis", "collapse", "longwake")

    /** The item name for number [i] in [CycleField.ITEM]. */
    fun item(i: Int): String? = ITEMS.getOrNull(i)

    /**
     * The match now, for a rider who has each cycle's wake up to the segment in [wakes]. [events] are the ones they
     * haven't had, the first of them number [first].
     *
     * Its parts: m the match's seed, tk tick, ph phase, pt phase time, sh how far the arena has closed in, rd round, rt round
     * time, c the cycles, g their wakes, p the pickups, a the controls each rider's cycle is on, e events, en the first one's
     * number.
     */
    fun encode(g: Game, wakes: Map<String, Int>, events: List<JsonElement>, first: Int): JsonObject = buildJsonObject {
        put("t", MsgType.SNAP); put("m", g.cfg.seed); put("tk", g.tick)
        put("ph", g.phase.name); put("pt", J.r(g.phaseT, 2)); put("sh", J.r(g.shrink, 3))
        put("rd", g.round); put("rt", J.r(g.roundT, 1))
        put("c", JsonArray(g.cycles.map { cycle(it) }))
        put("g", buildJsonObject {
            for (q in g.cycles) put(q.id, newWake(q, wakes[q.id] ?: -1))
        })
        put("p", JsonArray(g.pickups.map { p -> buildJsonArray {
            add(JsonPrimitive(p.id)); add(JsonPrimitive(p.type))
            for (v in doubleArrayOf(p.x, p.z, p.y)) add(JsonPrimitive(J.r(v, 2)))
            add(JsonPrimitive(if (p.gone > 0) 1 else 0))
        } }))
        // for each rider's own prediction: the clock time their controls started (their clock) and how long the host has applied them
        val acks = g.cycles.filter { it.inSince >= 0 }
        if (acks.isNotEmpty()) put("a", buildJsonObject {
            for (q in acks) put(q.id, buildJsonArray { add(JsonPrimitive(J.r(q.inSince, 3))); add(JsonPrimitive(J.r(g.t - q.inAt, 3))) })
        })
        if (events.isNotEmpty()) { put("e", JsonArray(events.toList())); put("en", first) }
    }

    /** Cycle [q] as the list [CycleField] describes. */
    private fun cycle(q: Cycle): JsonArray {
        /** [v] rounded to [dp] decimal places. */
        fun n(v: Double, dp: Int) = JsonPrimitive(J.r(v, dp))
        return JsonArray(CycleField.entries.map { f -> when (f) {
            CycleField.ID -> JsonPrimitive(q.id)
            CycleField.X -> n(q.x, 2)
            CycleField.Z -> n(q.z, 2)
            CycleField.Y -> n(q.y, 2)
            CycleField.HEADING -> n(q.h, 3)
            CycleField.SPEED -> n(q.v, 1)
            CycleField.FLAGS -> JsonPrimitive(CycleFlag.entries.sumOf { if (holds(q, it)) it.bit else 0 })
            CycleField.BOOST -> n(q.boost, 0)
            CycleField.STEER -> n(q.steer, 2)
            CycleField.WAKE_X -> n(q.lpx, 2)
            CycleField.WAKE_Z -> n(q.lpz, 2)
            CycleField.WAKE_Y -> n(q.lpy, 2)
            CycleField.WAKE_N -> JsonPrimitive(q.segN)
            CycleField.LAP -> JsonPrimitive(q.lap)
            CycleField.DISTANCE -> n(q.dist, 1)
            CycleField.JUMP_T -> n(q.jumpT, 2)
            CycleField.PHASE_T -> n(q.phaseT, 2)
            CycleField.INVULN_T -> n(q.invulnT, 2)
            CycleField.SURGE_T -> n(q.surgeT, 2)
            CycleField.ITEM -> JsonPrimitive(ITEMS.indexOf(q.item))
            CycleField.ROUND_WINS -> JsonPrimitive(q.roundWins)
            CycleField.KILLS -> JsonPrimitive(q.kills)
            CycleField.LONG_T -> n(q.longT, 2)
            CycleField.PLACE -> JsonPrimitive(q.place)
            CycleField.KNOCK_X -> n(q.kx, 2)
            CycleField.KNOCK_Z -> n(q.kz, 2)
            CycleField.RISE -> n(q.vy, 1)
            CycleField.DEATHS -> JsonPrimitive(q.deaths)
            CycleField.FINISH_T -> n(if (q.finished) q.finishT else 0.0, 2)
        } })
    }

    private fun holds(q: Cycle, f: CycleFlag): Boolean = when (f) {
        CycleFlag.ALIVE -> q.alive
        CycleFlag.EMITTING -> q.emitting
        CycleFlag.BOOSTING -> q.boosting
        CycleFlag.SHIELD -> q.shield
        CycleFlag.FINISHED -> q.finished
        CycleFlag.DISSOLVING -> q.dissolve
        CycleFlag.IN_AIR -> q.air
    }

    /** Cycle [q]'s wake for a rider who has it up to segment [last]: its oldest segment's number, then the new segments. */
    private fun newWake(q: Cycle, last: Int): JsonArray = buildJsonArray {
        add(JsonPrimitive(if (q.segs.isEmpty()) q.segN else q.segs.first().n))
        add(buildJsonArray {
            for (s in q.segs) if (s.n > last && !s.dead) add(buildJsonArray {
                add(JsonPrimitive(s.n))
                for (v in doubleArrayOf(s.ax, s.az, s.ay, s.bx, s.bz, s.by)) add(JsonPrimitive(J.r(v, 2)))
            })
        })
    }
}
