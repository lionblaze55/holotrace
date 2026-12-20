/*
 * The two campaigns (Arena League and Skyway Circuit), their rivals, and bot names.
 */
package io.github.lionblaze55.holotrace.core.data

/** What a campaign event asks of you. */
enum class Goal {
    /** Win the match (arena: be first to [CampaignEvent.target] rounds). */
    WIN,
    /** Finish at or above place [CampaignEvent.target]. */
    TOP,
}

/**
 * One campaign event.
 * @property map an arena id for arena events, a track id for race events.
 * @property bots how many bots ride against you (a rival counts separately).
 * @property skill bot skill 0..1.
 * @property target rounds to win for [Goal.WIN] arena events; the place to reach for [Goal.TOP].
 * @property dm a deathmatch: respawns, and the most shatters in [time] seconds wins.
 * @property laps race laps.
 * @property trail a wake length id ("long", "endless") instead of the usual medium.
 * @property rival the id of a rival in [Campaign.RIVALS] who rides in this event.
 */
data class CampaignEvent(
    val id: String, val title: String, val map: String, val bots: Int, val skill: Double,
    val goal: Goal, val target: Int, val credits: Int, val blurb: String,
    val dm: Boolean = false, val time: Int = 180, val laps: Int = 3, val trail: String? = null, val rival: String? = null,
)

/** A tier of four events. Clearing them all earns [reward] (see [Campaign.REWARD_TEXT]). */
data class CampaignTier(val name: String, val reward: String, val events: List<CampaignEvent>)

/** A campaign: [mode] is "arena" or "race". */
data class CampaignDef(val mode: String, val name: String, val tiers: List<CampaignTier>)

/**
 * A named opponent with a fixed look and personality.
 * @property aggr aggression 0..1: how hard they hunt and ram.
 * @property pair the twins: two riders on the same team.
 */
data class Rival(
    val id: String, val name: String, val chassis: String, val body: String, val trail: String, val helmet: String, val emblem: String,
    val parts: Map<String, String>, val skill: Double, val aggr: Double, val intro: String, val taunt: String, val pair: Boolean = false,
) {
    /** This rival's cycle and rider as a design. */
    fun design(): Design = Design.normalize(mapOf("chassis" to chassis, "body" to body, "trail" to trail, "helmet" to helmet, "emblem" to emblem, "trailStyle" to "ribbon") + parts)
}

/** Campaign content. */
object Campaign {
    private fun a(id: String, title: String, map: String, bots: Int, skill: Double, goal: Goal, target: Int, credits: Int, blurb: String,
                  dm: Boolean = false, time: Int = 180, trail: String? = null, rival: String? = null) =
        CampaignEvent(id, title, map, bots, skill, goal, target, credits, blurb, dm = dm, time = time, trail = trail, rival = rival)
    private fun r(id: String, title: String, map: String, bots: Int, skill: Double, target: Int, laps: Int, credits: Int, blurb: String,
                  trail: String? = null, rival: String? = null) =
        CampaignEvent(id, title, map, bots, skill, Goal.TOP, target, credits, blurb, laps = laps, trail = trail, rival = rival)

    /** Rivals by id. */
    val RIVALS: Map<String, Rival> = listOf(
        Rival("pike", "Pike Morrow", "trike", "oxide", "tangerine", "jaw", "✚", mapOf("nose" to "ram", "shoulders" to "heavy", "sides" to "skirts"), 0.55, 1.0,
            "Pike runs the rookie decks and he likes the sound of glass breaking. He will ram you before he outsmarts you.", "Stay out of my lane, rookie."),
        Rival("sable", "Sable Ines", "skiff", "graphite", "cobalt", "hood", "☾", mapOf("tail" to "fin", "visorShape" to "slit", "lines" to "dashed"), 0.72, 0.75,
            "Sable never fights fair, she just never seems to be where your wake is. Watch for her jumps.", "You ride like you are reading instructions."),
        Rival("twins", "The Lindqvist Twins", "dart", "chalk", "ice", "wings", "♠", mapOf("lines" to "double", "visorShape" to "eyes"), 0.82, 0.9,
            "Ada and Ebbe ride as one. One baits you while the other closes the box.", "Two walls. One exit. Guess which.", pair = true),
        Rival("halide", "Halide", "glaive", "jet", "flare", "halo", "★", mapOf("tail" to "wing", "wheel" to "ring", "back" to "spines", "visorShape" to "full", "lights" to "lines"), 0.95, 0.95,
            "Undefeated in two seasons. Halide treats the deck like a chessboard and you like a pawn.", "I have already seen how this ends."),
        Rival("dex", "Dex Calloway", "dart", "sand", "coral", "aerial", "⚡", mapOf("nose" to "spear", "lights" to "dots"), 0.55, 0.8,
            "Dex has won every rookie skyway race this season and tells everyone about it.", "Try to keep my wake in sight."),
        Rival("wren", "Wren Oduya", "glaive", "chalk", "mint", "blade", "✿", mapOf("sides" to "blades", "visorShape" to "tee"), 0.72, 0.6,
            "Wren drives the cleanest lines on the circuit. If you want past, you will have to take risks.", "Clean lines win races."),
        Rival("marisol", "Marisol Vane", "trike", "crimson", "flare", "horns", "⬢", mapOf("nose" to "fangs", "shoulders" to "spikes", "tail" to "twin"), 0.84, 1.0,
            "Marisol races like she fights in the arena. Expect contact.", "Rubbing is racing, love."),
        Rival("halideRace", "Halide", "glaive", "jet", "flare", "halo", "★", mapOf("wheel" to "ring", "back" to "spines", "visorShape" to "full", "lights" to "lines"), 0.96, 0.85,
            "Halide came to the skyways to prove the arena title was no fluke. Meridian is the last word.", "Fast is not the same as first."),
    ).associateBy { it.id }

    /** The Arena League. */
    val ARENA = CampaignDef("arena", "Arena League", listOf(
        CampaignTier("Rookie Decks", "arena1", listOf(
            a("a1", "First Wake", "basin", 1, 0.25, Goal.WIN, 2, 150, "One opponent, one big deck. First to two rounds."),
            a("a2", "Crowded Glass", "basin", 3, 0.3, Goal.WIN, 2, 200, "Free-for-all. Last rider standing takes the round."),
            a("a3", "Four Blocks", "fourfold", 3, 0.35, Goal.TOP, 2, 220, "Deathmatch. Everyone respawns. Finish in the top two on shatters.", dm = true, time = 120),
            a("a4", "Pike's Deck", "fourfold", 2, 0.4, Goal.WIN, 3, 400, "Beat Pike Morrow to leave the rookie decks.", rival = "pike"),
        )),
        CampaignTier("Circuit Decks", "arena2", listOf(
            a("a5", "Ring Road", "halo", 4, 0.45, Goal.WIN, 2, 300, "Circle the core. Do not get boxed in."),
            a("a6", "Causeway", "causeway", 3, 0.5, Goal.TOP, 2, 320, "A high road splits the deck. Finish in the top two."),
            a("a7", "Platform Field", "hive", 5, 0.5, Goal.TOP, 2, 340, "Deathmatch among the platforms. Top two.", dm = true, time = 150),
            a("a8", "Sable's Gambit", "halo", 3, 0.55, Goal.WIN, 3, 600, "Sable Ines is waiting. She jumps more than she steers.", rival = "sable"),
        )),
        CampaignTier("Prime Decks", "arena3", listOf(
            a("a9", "Terraces", "terrace", 5, 0.6, Goal.WIN, 3, 450, "The centre deck is four metres up. Use the ramps, or drop off the edge."),
            a("a10", "The Narrows", "narrows", 5, 0.62, Goal.TOP, 2, 450, "Finish the match in the top two."),
            a("a11", "Collapse", "narrows", 6, 0.66, Goal.TOP, 1, 500, "Three minutes of deathmatch in the Narrows. Win it.", dm = true, time = 180),
            a("a12", "Twin Closure", "lens", 3, 0.7, Goal.WIN, 3, 800, "The Lindqvist Twins ride as a pair.", rival = "twins"),
        )),
        CampaignTier("Apex Deck", "arena4", listOf(
            a("a13", "Ziggurat", "ziggurat", 7, 0.75, Goal.WIN, 3, 600, "Eight riders and two tiers."),
            a("a14", "Endless Wake", "fourfold", 5, 0.78, Goal.WIN, 3, 650, "Wakes never fade in this one.", trail = "endless"),
            a("a15", "Last Light", "starfall", 7, 0.82, Goal.TOP, 1, 700, "Win the whole thing against a full field."),
            a("a16", "Halide", "halo", 3, 0.85, Goal.WIN, 3, 1500, "The champion. Beat Halide and the deck is yours.", rival = "halide"),
        )),
    ))

    /** The Skyway Circuit. */
    val RACE = CampaignDef("race", "Skyway Circuit", listOf(
        CampaignTier("Rookie Skyways", "race1", listOf(
            r("r1", "Shakedown", "sunfall", 3, 0.25, 3, 2, 150, "Two laps. Finish on the podium."),
            r("r2", "Sunfall Cup", "sunfall", 5, 0.3, 2, 3, 200, "Six riders. Top two."),
            r("r3", "Hairpins", "switchback", 5, 0.35, 3, 3, 220, "Brake early, boost late."),
            r("r4", "Dex Calloway", "sunfall", 4, 0.4, 1, 3, 400, "Beat Dex to the line.", rival = "dex"),
        )),
        CampaignTier("Circuit Skyways", "race2", listOf(
            r("r5", "Glasswater", "glasswater", 5, 0.45, 2, 3, 300, "Hit the ramps at speed and clear the gaps."),
            r("r6", "Coil", "ember", 5, 0.5, 3, 3, 320, "Ember Coil. Watch the esses."),
            r("r7", "Wake Wall", "lattice", 7, 0.5, 3, 3, 340, "Long wakes on the figure of eight. The leaders leave walls behind them.", trail = "long"),
            r("r8", "Wren's Line", "glasswater", 4, 0.55, 1, 3, 600, "Wren Oduya does not make mistakes. Make her.", rival = "wren"),
        )),
        CampaignTier("Prime Skyways", "race3", listOf(
            r("r9", "Updraft", "updraft", 7, 0.6, 2, 2, 450, "Full grid up the spire and back down."),
            r("r10", "Meridian Trial", "meridian", 5, 0.62, 3, 2, 450, "Learn the championship track."),
            r("r11", "Breaker Sprint", "breaker", 7, 0.68, 1, 2, 500, "Two laps, full grid, three holes in the road."),
            r("r12", "Marisol Vane", "switchback", 4, 0.7, 1, 3, 800, "Marisol races with her elbows out.", rival = "marisol"),
        )),
        CampaignTier("Apex Skyway", "race4", listOf(
            r("r13", "Glasswater GP", "glasswater", 7, 0.75, 1, 3, 600, "Win from the back of the grid."),
            r("r14", "Coil GP", "ember", 7, 0.78, 1, 3, 650, "Win the coil against the best."),
            r("r15", "Endurance", "meridian", 7, 0.8, 2, 4, 700, "Four laps of Meridian."),
            r("r16", "Halide", "meridian", 5, 0.85, 1, 3, 1500, "The final race. Halide is on pole.", rival = "halideRace"),
        )),
    ))

    /** What clearing each tier unlocks. */
    val REWARD_TEXT = mapOf(
        "arena1" to "Unlocked: 300 bonus credits", "arena2" to "Unlocked: Halo helmet", "arena3" to "Unlocked: 600 bonus credits", "arena4" to "Unlocked: Prism wake colour and 1000 bonus credits",
        "race1" to "Unlocked: 300 bonus credits", "race2" to "Unlocked: Ember wake style", "race3" to "Unlocked: 600 bonus credits", "race4" to "Unlocked: Solar wake colour and 1000 bonus credits",
    )

    /** Bonus credits for clearing a tier (on top of any item it unlocks). */
    val REWARD_CREDITS = mapOf("arena1" to 300, "arena3" to 600, "arena4" to 1000, "race1" to 300, "race3" to 600, "race4" to 1000)

    /** The campaign for "arena" or "race". */
    fun forMode(mode: String): CampaignDef = if (mode == "race") RACE else ARENA

    /** The event with [id] in either campaign. */
    fun event(id: String): CampaignEvent? = (ARENA.tiers + RACE.tiers).flatMap { it.events }.firstOrNull { it.id == id }

    /** Names bots ride under. */
    val BOT_NAMES = listOf("Ash", "Kestrel", "Juno", "Oro", "Petra", "Rook", "Talon", "Vale", "Wick", "Ysolde", "Brin", "Cato", "Dune", "Ember", "Fen", "Gage",
        "Hollis", "Ivo", "Kit", "Lark", "Moss", "Nyx", "Quill", "Rhee", "Sorrel", "Tamsin", "Umber", "Vex", "Wynn", "Zeke")
}
