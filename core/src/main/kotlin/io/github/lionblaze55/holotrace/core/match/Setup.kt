/*
 * Setting matches up: lobby options, bots to fill the field, campaign events and championships,
 * turned into a MatchConfig the simulation runs.
 */
package io.github.lionblaze55.holotrace.core.match

import io.github.lionblaze55.holotrace.core.data.Arenas
import io.github.lionblaze55.holotrace.core.data.Maps
import io.github.lionblaze55.holotrace.core.data.Campaign
import io.github.lionblaze55.holotrace.core.data.CampaignEvent
import io.github.lionblaze55.holotrace.core.data.Design
import io.github.lionblaze55.holotrace.core.data.DesignSchema
import io.github.lionblaze55.holotrace.core.data.Goal
import io.github.lionblaze55.holotrace.core.data.Paints
import io.github.lionblaze55.holotrace.core.data.Rules
import io.github.lionblaze55.holotrace.core.data.Tracks
import io.github.lionblaze55.holotrace.core.data.Tune
import io.github.lionblaze55.holotrace.core.sim.MatchConfig
import io.github.lionblaze55.holotrace.core.sim.Mode
import io.github.lionblaze55.holotrace.core.sim.PlayerSlot
import kotlin.math.roundToInt
import kotlin.random.Random

/** What kind of match a lobby runs. */
enum class LobbyMode(val label: String) { DM("Deathmatch"), ARENA("Arena rounds"), RACE("Race") }

/** A player in a lobby: a person (local or online). Bots are added when the match starts. */
/** A bot in a lobby, with its own [skill] (see [BotSkill]) and, in team lobbies, [team]. */
data class LobbyBot(val id: String, val name: String, val design: Design, val skill: Double = BotSkill.NORMAL, val team: Int = 0)

/** Bot difficulty levels: skill value and name. */
object BotSkill {
    const val NORMAL = 0.55
    val LEVELS = listOf(0.3 to "Easy", 0.55 to "Normal", 0.75 to "Hard", 0.92 to "Brutal")
    /** The name for [skill], or the nearest level's. */
    fun name(skill: Double) = LEVELS.minByOrNull { kotlin.math.abs(it.first - skill) }!!.second
}

/** [team] is 1 (Red) or 2 (Blue) in a team lobby, 0 otherwise. */
data class LobbyPlayer(val id: String, val name: String, val design: Design, val tune: Tune, val host: Boolean = false, val ready: Boolean = true, val team: Int = 0)

/**
 * Lobby options.
 * @property time deathmatch length in minutes.
 * @property target rounds to win in arena rounds.
 * @property trailLen arena wake length in metres (races use a short tail worked out from it).
 * @property maxPlayers the most riders the room takes, people and bots together.
 * @property bots the bots riding, each with its own difficulty.
 * @property format 1 for a single match, or the number of events in a championship.
 * @property stock everyone rides stock cycles (garage upgrades ignored).
 * @property teams Red against Blue: players pick a side, bots even the sides up.
 */
data class Lobby(
    val mode: LobbyMode = LobbyMode.DM, val map: String = "basin", val time: Int = 3, val target: Int = 3, val laps: Int = 3,
    val trailLen: Int = 360, val trailEndless: Boolean = false, val speed: String = "circuit", val pickups: Boolean = true,
    val maxPlayers: Int = 8, val stock: Boolean = false, val format: Int = 1, val teams: Boolean = false,
    /** "" to ride [map], or a map pool from [Maps.POOLS] that everyone votes from before each match. */
    val mapPool: String = "all",
    val players: List<LobbyPlayer> = emptyList(),
    val bots: List<LobbyBot> = emptyList(),
) {
    /** Riders in the room: people and bots. */
    val size get() = players.size + bots.size
    /** Whether there's room for one more. */
    val hasRoom get() = size < maxPlayers

    /** True if the next match's map is voted on (a pool, and not a championship, which picks its own maps). */
    val votes: Boolean get() = mapPool.isNotEmpty() && format == 1

    /** The wake length riders really get, for showing in the lobby: races use a short tail. */
    fun wakeShown(): Int = if (mode == LobbyMode.RACE) (trailLen * 0.05).coerceIn(8.0, 70.0).roundToInt() else trailLen

    /** Teams on or off. Turning them on puts everyone on the smaller side, in join order. */
    fun withTeams(on: Boolean): Lobby {
        if (!on) return copy(teams = false, players = players.map { it.copy(team = 0) }, bots = bots.map { it.copy(team = 0) })
        var red = 0; var blue = 0
        fun side(cur: Int): Int { val t = if (cur in 1..2) cur else if (red <= blue) 1 else 2; if (t == 1) red++ else blue++; return t }
        val ps = players.map { it.copy(team = side(it.team)) }
        return copy(teams = true, players = ps, bots = bots.map { it.copy(team = side(it.team)) })
    }

    /** The side a newcomer joins: the smaller one (Red on a tie). */
    fun smallerTeam(): Int = if (players.count { it.team == 1 } + bots.count { it.team == 1 } <= players.count { it.team == 2 } + bots.count { it.team == 2 }) 1 else 2

    /** This lobby switched to [m], with a map that suits it. */
    fun withMode(m: LobbyMode): Lobby {
        val race = m == LobbyMode.RACE
        val okMap = Maps.info(map, race) != null
        return copy(mode = m, map = if (okMap) map else if (race) "sunfall" else "basin")
    }
}

/** A championship: a run of events with points by place. */
data class Championship(val events: List<Pair<LobbyMode, String>>, val index: Int = 0, val points: Map<String, ChampEntry> = emptyMap()) {
    val done get() = index >= events.size - 1
    companion object {
        /** Points for 1st..8th. */
        val POINTS = intArrayOf(10, 7, 5, 4, 3, 2, 1, 0)

        /** [n] events alternating arenas and tracks, every fourth one a deathmatch. */
        fun make(n: Int, rnd: Random = Random.Default): Championship {
            val ar = Arenas.ALL.shuffled(rnd); val tr = Tracks.ALL.shuffled(rnd)
            val ev = (0 until n).map { i ->
                if (i % 2 == 1) LobbyMode.RACE to tr[((i - 1) / 2) % tr.size].id
                else (if (i % 4 == 2) LobbyMode.DM else LobbyMode.ARENA) to ar[(i / 2) % ar.size].id
            }
            return Championship(ev)
        }
    }
}

/** A rider's running championship total. */
data class ChampEntry(val name: String, val trail: String, val pts: Int)

/** Builds riders and match configs. */
object Setup {
    /** The id an ally rider gets in campaign events. */
    const val ALLY_ID = "ally"

    /** Chassis bots ride (the reward cycles stay special). */
    private val BOT_CHASSIS = listOf("dart", "skiff", "trike", "mono")

    /** A new lobby bot at [skill], named and painted differently from everyone already in [l]. */
    fun newBot(l: Lobby, skill: Double, rnd: Random = Random.Default): LobbyBot {
        val used = (l.players.map { it.name } + l.bots.map { it.name }).toSet()
        val name = Campaign.BOT_NAMES.filter { it !in used }.randomOrNull(rnd) ?: "Bot ${l.bots.size + 1}"
        val taken = (l.players.map { it.design.trail } + l.bots.map { it.design.trail }).toSet()
        var d = botDesign(l.size, null, rnd); var k = 0
        while (k < 8 && d.trail in taken) { d = botDesign(l.size + k + 1, null, rnd); k++ }
        return LobbyBot("bot" + rnd.nextInt(100000, 999999), name, d, skill, if (l.teams) l.smallerTeam() else 0)
    }

    /** A lobby with [n] Normal bots added. */
    fun withBots(l: Lobby, n: Int, rnd: Random = Random.Default): Lobby { var x = l; repeat(n) { if (x.hasRoom) x = x.copy(bots = x.bots + newBot(x, BotSkill.NORMAL, rnd)) }; return x }

    /** A random, complete-looking bot design whose wake isn't [avoid]. */
    fun botDesign(i: Int, avoid: String?, rnd: Random): Design {
        val trails = Paints.ALL.filter { !it.bodyOnly && it.special == null && it.id != avoid }
        val bodies = Paints.ALL.filter { it.special == null }
        fun <T> pick(l: List<T>) = l[rnd.nextInt(l.size)]
        val o = HashMap<String, Any?>(mapOf(
            "chassis" to pick(BOT_CHASSIS), "body" to pick(bodies).id, "trail" to trails[(i * 5 + rnd.nextInt(3)) % trails.size].id,
            "trailStyle" to listOf("ribbon", "ribbon", "twin", "lattice")[rnd.nextInt(4)], "helmet" to pick(DesignSchema.HELMETS).id,
            "emblem" to pick(DesignSchema.EMBLEMS), "bulk" to 0.9 + rnd.nextDouble() * 0.25, "height" to 0.95 + rnd.nextDouble() * 0.12,
        ))
        // every bot wears a few random parts so a full lobby looks like eight different people
        for (g in DesignSchema.BODY_PARTS + DesignSchema.RIDER_PARTS) if (rnd.nextDouble() < 0.4) o[g.key] = pick(g.options).id
        if (rnd.nextDouble() < 0.5) o["body2"] = pick(bodies).id
        return Design.normalize(o)
    }

    /** [players] topped up with bots to [total] riders, each with a different wake colour where possible. */
    fun fillBots(players: List<PlayerSlot>, total: Int, skill: Double, avoidTrail: String?, rnd: Random): List<PlayerSlot> {
        val out = players.toMutableList()
        val used = players.map { it.name }.toSet()
        val names = Campaign.BOT_NAMES.filter { it !in used }.shuffled(rnd)
        val taken = players.map { it.design.trail }.toMutableSet()
        var i = 0
        while (out.size < total) {
            var d = botDesign(out.size, avoidTrail, rnd)
            var k = 0
            while (k < 6 && d.trail in taken) { d = botDesign(out.size + k + 1, avoidTrail, rnd); k++ }
            taken += d.trail
            val s = (skill + (rnd.nextDouble() - 0.5) * 0.12).coerceIn(0.1, 0.97)
            out += PlayerSlot("b${i}_${rnd.nextInt(1000)}", names[i % names.size], d, Tune((skill * 2).roundToInt(), (skill * 2).roundToInt(), 1, 1),
                isBot = true, skill = s, aggr = 0.5 + rnd.nextDouble() * 0.5)
            i++
        }
        return out
    }

    /** The rival (or rival pair) for a campaign event. */
    fun rivalSlots(key: String): List<PlayerSlot> {
        val rv = Campaign.RIVALS.getValue(key)
        val tune = Tune(2, 2, 2, 2)
        if (rv.pair) {
            val a = PlayerSlot("rv1", "Ada Lindqvist", rv.design(), tune, isBot = true, team = 7, skill = rv.skill, aggr = rv.aggr, rival = key)
            val b = PlayerSlot("rv2", "Ebbe Lindqvist", rv.design().with(mapOf("trail" to "teal", "body" to "graphite")), tune, isBot = true, team = 7, skill = rv.skill, aggr = rv.aggr, rival = key)
            return listOf(a, b)
        }
        return listOf(PlayerSlot("rv1", rv.name, rv.design(), tune, isBot = true, skill = rv.skill, aggr = rv.aggr, rival = key))
    }

    /** The speed multiplier for campaign tier [tier] (0-based): the last tier is faster. */
    fun tierSpeed(tier: Int): Double = listOf(0.85, 1.0, 1.0, 1.25).getOrElse(tier) { 1.0 }

    /** A match config for campaign event [e] in [mode] ("arena"/"race"), tier [tier], with the player [me]. */
    fun campaign(e: CampaignEvent, mode: String, tier: Int, me: PlayerSlot, pickups: Boolean, rnd: Random = Random.Default): MatchConfig {
        val ally = io.github.lionblaze55.holotrace.core.data.Story.ALLY_RIDES[e.id]
        // an ally rides on your team: bots on one team don't hunt each other, and a surviving team wins the round together
        val players = mutableListOf(if (ally != null) me.copy(team = 1) else me)
        if (ally != null) {
            val c = io.github.lionblaze55.holotrace.core.data.Story.character(ally)!!
            players += PlayerSlot(ALLY_ID, c.name, io.github.lionblaze55.holotrace.core.data.Story.allyDesign(ally), Tune(2, 2, 2, 2), isBot = true, team = 1, skill = (e.skill + 0.08).coerceAtMost(0.95), aggr = 0.85)
        }
        e.rival?.let { players += rivalSlots(it) }
        val all = fillBots(players, e.bots + 1 + (if (ally != null) 1 else 0), e.skill, me.design.trail, rnd)
        val race = mode == "race"
        return MatchConfig(
            mode = if (race) Mode.RACE else Mode.ARENA, map = e.map, players = all, seed = rnd.nextLong(1, 1_000_000_000),
            trail = e.trail ?: "medium", pickups = pickups, target = if (!race) (if (e.goal == Goal.WIN) e.target else 3) else 0,
            laps = e.laps, speedMul = tierSpeed(tier), dm = e.dm, timeLimit = e.time.toDouble(), rivalName = e.rival?.let { Campaign.RIVALS[it]?.name },
        )
    }

    /** The match a lobby starts (bots added), or the current championship event's. [online] lobbies don't add a practice bot. */
    fun fromLobby(l: Lobby, champ: Championship?, online: Boolean, avoidTrail: String?, rnd: Random = Random.Default): MatchConfig {
        val people = l.players.map { PlayerSlot(it.id, it.name, it.design, it.tune, team = if (l.teams) it.team.coerceIn(1, 2) else 0) }
        val bots = l.bots.map { b ->
            val lv = (b.skill * 2).roundToInt()
            PlayerSlot(b.id, b.name, b.design, Tune(lv, lv, 1, 1), isBot = true, team = if (l.teams) b.team else 0, skill = b.skill, aggr = 0.5 + rnd.nextDouble() * 0.5)
        }
        var all = (people + bots).take(Rules.MAX_PLAYERS)
        // practice offline with nobody else in: one Normal bot to ride against
        if (all.size < 2) all = fillBots(all, 2, BotSkill.NORMAL, avoidTrail, rnd)
        if (l.teams) all = Teams.assign(all)
        val (mode, map) = champ?.events?.getOrNull(champ.index) ?: (l.mode to l.map)
        return MatchConfig(
            mode = if (mode == LobbyMode.RACE) Mode.RACE else Mode.ARENA, map = map, players = all, seed = rnd.nextLong(1, 1_000_000_000),
            trail = "medium", trailLen = if (l.trailEndless) 99999.0 else l.trailLen.toDouble(),
            speedMul = (Rules.SPEED_CLASSES.firstOrNull { it.id == l.speed } ?: Rules.SPEED_CLASSES[1]).mul,
            pickups = l.pickups, stock = l.stock, target = l.target, laps = l.laps, dm = mode == LobbyMode.DM, teams = l.teams,
            timeLimit = (if (champ != null) 2 else l.time) * 60.0,
        )
    }
}
