/*
 * The end of a match: the results table, championship points, and what the player earns.
 */
package io.github.lionblaze55.holotrace.core.match

import io.github.lionblaze55.holotrace.core.data.Campaign
import io.github.lionblaze55.holotrace.core.data.CampaignEvent
import io.github.lionblaze55.holotrace.core.data.Goal
import io.github.lionblaze55.holotrace.core.sim.Game
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.put

/**
 * One line of the results table. [time] is the finishing time in a race, null if they didn't finish.
 * [award] is the line beside their name (see [Awards]).
 */
data class ResultRow(
    val id: String, val name: String, val trail: String, val place: Int, val wins: Int, val kills: Int, val deaths: Int,
    val finished: Boolean, val time: Double?, val isBot: Boolean, val team: Int = 0,
    val award: String? = null,
)

/**
 * A finished match. [champ] is the championship table after this event, if one is running.
 * [teamScores] is set for team matches: (team, score), best first.
 */
data class Results(val race: Boolean, val dm: Boolean, val rows: List<ResultRow>, val champ: Championship? = null, val teamScores: List<Pair<Int, Int>>? = null) {
    /** The winning team in a team match, or 0 for none (a draw, or not a team match). */
    val winningTeam: Int get() = teamScores?.let { if (it.size >= 2 && it[0].second > it[1].second) it[0].first else 0 } ?: 0

    fun toJson(): JsonObject = buildJsonObject {
        put("race", race); put("dm", dm)
        put("rows", JsonArray(rows.map { r -> buildJsonObject {
            put("id", r.id); put("name", r.name); put("trail", r.trail)
            put("place", r.place); put("wins", r.wins); put("kills", r.kills); put("deaths", r.deaths)
            put("finished", r.finished)
            r.time?.let { put("time", it) }
            put("bot", r.isBot); put("team", r.team)
            r.award?.let { put("award", it) }
        } }))
        teamScores?.let { ts -> put("teams", JsonArray(ts.map { (t, v) -> JsonArray(listOf(JsonPrimitive(t), JsonPrimitive(v))) })) }
        champ?.let { c -> put("champ", buildJsonObject {
            put("i", c.index); put("n", c.events.size)
            put("table", JsonArray(c.points.map { (id, e) -> buildJsonObject { put("id", id); put("name", e.name); put("trail", e.trail); put("pts", e.pts) } }))
        }) }
    }

    companion object {
        /** The results of [g] now, with the [awards] counted during it. [champ] is updated with this event's points. */
        fun of(g: Game, champ: Championship?, awards: Awards = Awards()): Results {
            val won = awards.winners(g.cycles.associate { it.id to it.name })
            val rows = g.standings().mapIndexed { i, c ->
                ResultRow(c.id, c.name, c.design.trail, i + 1, c.roundWins, c.kills, c.deaths, c.finished, if (c.finished) c.finishT else null, c.isBot, c.team, won[c.id])
            }
            val ch = champ?.let { c ->
                val pts = c.points.toMutableMap()
                rows.forEachIndexed { i, r -> val e = pts[r.id]; pts[r.id] = ChampEntry(r.name, r.trail, (e?.pts ?: 0) + Championship.POINTS.getOrElse(i) { 0 }) }
                c.copy(points = pts)
            }
            return Results(g.race, g.dm, rows, ch, if (g.cfg.teams) Teams.scores(g.standings(), g.dm, g.race) else null)
        }

        /** Reads results sent by a host (see [toJson]). Championship events aren't sent, only the table. */
        fun fromJson(o: JsonObject): Results {
            fun JsonObject.s(k: String) = (this[k] as? JsonPrimitive)?.content ?: ""
            fun JsonObject.i(k: String) = (this[k] as? JsonPrimitive)?.intOrNull ?: 0
            fun JsonObject.b(k: String) = (this[k] as? JsonPrimitive)?.booleanOrNull ?: false
            val rows = (o["rows"] as? JsonArray)?.mapNotNull { e -> (e as? JsonObject)?.let { r ->
                ResultRow(
                    r.s("id"), r.s("name"), r.s("trail"), r.i("place"), r.i("wins"), r.i("kills"), r.i("deaths"), r.b("finished"),
                    (r["time"] as? JsonPrimitive)?.doubleOrNull, r.b("bot"), r.i("team"),
                    (r["award"] as? JsonPrimitive)?.content,
                )
            } } ?: emptyList()
            val champ = (o["champ"] as? JsonObject)?.let { c ->
                val n = c.i("n")
                val table = (c["table"] as? JsonArray)?.mapNotNull { e ->
                    (e as? JsonObject)?.let { it.s("id") to ChampEntry(it.s("name"), it.s("trail"), it.i("pts")) }
                }?.toMap() ?: emptyMap()
                Championship(List(n) { io.github.lionblaze55.holotrace.core.match.LobbyMode.ARENA to "" }, c.i("i"), table)
            }
            val teams = (o["teams"] as? JsonArray)?.mapNotNull { e ->
                (e as? JsonArray)?.let { a ->
                    ((a.getOrNull(0) as? JsonPrimitive)?.intOrNull ?: 0) to ((a.getOrNull(1) as? JsonPrimitive)?.intOrNull ?: 0)
                }
            }
            return Results(o.b("race"), o.b("dm"), rows, champ, teams)
        }
    }
}

/**
 * How a match went for the player, for the results screen. [eventCleared] is null outside the
 * campaign; [firstClear] is true the first time a campaign event is cleared (the story moves on);
 * [message] says when a whole tier has just been cleared.
 */
data class Reward(val message: String?, val eventCleared: Boolean?, val firstClear: Boolean = false)

/** Records a finished match in the save: stats and campaign progress. */
object Rewards {
    /** Did [mine] meet campaign event [e]'s goal? */
    fun cleared(e: CampaignEvent, race: Boolean, mine: ResultRow, rows: List<ResultRow> = listOf(mine)): Boolean {
        // an ally finishing ahead of you doesn't count against you
        val place = 1 + rows.count { it.place < mine.place && it.id != Setup.ALLY_ID }
        return when (e.goal) {
            Goal.WIN -> place == 1 && (race || mine.wins >= e.target)
            Goal.TOP -> place <= e.target && (!race || mine.finished)
        }
    }

    /**
     * Applies the end of a match for player [myId] to [save]. [campaign] is the event being played
     * (with its mode and tier) or null for other matches. Returns the new save and how it went.
     */
    fun apply(save: SaveData, r: Results, myId: String, campaign: Triple<CampaignEvent, String, Int>?): Pair<SaveData, Reward> {
        val mine = r.rows.firstOrNull { it.id == myId } ?: return save to Reward(null, null)
        var s = save.copy(stats = save.stats.copy(
            matches = save.stats.matches + 1, wins = save.stats.wins + if (mine.place == 1) 1 else 0,
            shatters = save.stats.shatters + mine.kills,
        ))
        var msg: String? = null; var ok: Boolean? = null; var firstClear = false
        if (campaign != null) {
            val (e, mode, tier) = campaign
            ok = cleared(e, r.race, mine, r.rows)
            if (ok) {
                val first = !s.cleared(mode, e.id)
                firstClear = first
                val camp = s.campaign.toMutableMap(); camp[mode] = (camp[mode] ?: emptyMap()) + (e.id to minOf(mine.place, camp[mode]?.get(e.id) ?: 99))
                s = s.copy(campaign = camp)
                val t = Campaign.forMode(mode).tiers[tier]
                if (first && t.events.all { s.cleared(mode, it.id) }) msg = "${t.name} cleared"
            }
        } else {
            // in a team match, your team winning counts as a win for you
            val won = if (r.teamScores != null) r.winningTeam == mine.team && mine.team != 0 else mine.place == 1
            if (r.teamScores != null && won && mine.place != 1) s = s.copy(stats = s.stats.copy(wins = s.stats.wins + 1))
        }
        return s to Reward(msg, ok, firstClear)
    }
}
