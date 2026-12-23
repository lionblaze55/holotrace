/*
 * The campaign's story: a nobody from the bottom of the city rides a rebuilt scrapyard cycle up
 * through the league that was never meant for them.
 *
 * You start in the Sump, the flooded lowest level of the Grid, where Tilly Brand fixes delivery
 * cycles in a bay that Aurex (the company that owns the league and its champion, Halide) wants
 * for a parking spire. Tilly was a champion once, until Aurex decided she was bad for business.
 * The purse at the top of each league is enough to keep the bay open. Mags Okonkwo starts
 * broadcasting your races from a rooftop antenna, and the whole Sump starts watching.
 *
 * The Arena League is the main thread (Pike, Sable, the Lindqvist Twins, Halide). The Skyway
 * Circuit runs alongside it (Dex, Wren, Marisol, and Halide again), and Wren crosses over to
 * your side after you beat her.
 *
 * Every word here is original. In lines, "{you}" becomes the player's rider name.
 */
package io.github.lionblaze55.holotrace.core.data

/**
 * Someone in the story. [ally] characters are on your side. [rival] links a character to the
 * rival who rides in events. [first] is the event where you meet them (the cast list shows
 * people you've met).
 */
data class Character(
    val id: String, val name: String, val role: String, val hex: String, val emblem: String, val ally: Boolean, val bio: String,
    val first: String, val rival: String? = null,
)

/** One line of dialogue: who says it, and what. */
data class Line(val who: String, val text: String)

object Story {
    val CAST: List<Character> = listOf(
        Character("tilly", "Tilly Brand", "Mechanic, former champion", "#ffb347", "⚙", true,
            "Won the Apex Deck twice before Aurex bought the league and ruled her style of riding \"unbroadcastable\". Now she rebuilds delivery cycles in a flooded bay in the Sump and pretends she doesn't watch the races.", "a1"),
        Character("mags", "Mags Okonkwo", "Pirate broadcaster", "#c6ff4a", "◉", true,
            "Runs Low Signal from a rooftop antenna held up with cable ties. Talks fast, swears she's impartial, isn't.", "a2"),
        Character("wren", "Wren Oduya", "Racer, Aurex academy", "#5effc1", "✿", false,
            "The cleanest lines on the circuit and an Aurex contract she never read properly. Beating her changes her mind about a lot of things.", "r5", rival = "wren"),
        Character("pike", "Pike Morrow", "Rookie deck enforcer", "#ff8a1f", "✚", false,
            "Paid by the deck bosses to keep the rookie decks \"orderly\", which means keeping Sump riders out.", "a1", rival = "pike"),
        Character("sable", "Sable Ines", "Circuit deck star", "#2f7bff", "☾", false,
            "Three seasons on the circuit decks and never once in the place you expected her.", "a5", rival = "sable"),
        Character("twins", "Ada and Ebbe Lindqvist", "Aurex academy pair", "#bfe8ff", "♠", false,
            "Raised by the Aurex academy to ride as one machine. Ebbe has started to wonder whose idea that was.", "a9", rival = "twins"),
        Character("halide", "Halide", "Champion, face of Aurex", "#ff6a13", "★", false,
            "Undefeated in two seasons. On every billboard in the Grid. Has never once been asked what they want.", "a13", rival = "halide"),
        Character("dex", "Dex Calloway", "Loudest rookie on the skyways", "#ff6b6b", "⚡", false,
            "Has a highlight reel, a fan club and a slogan. Does not have a plan for losing.", "r1", rival = "dex"),
        Character("marisol", "Marisol Vane", "Veteran racer", "#ff2d4b", "⬢", false,
            "Old enough to have raced against Tilly. Still races like the rules are a rumour.", "r9", rival = "marisol"),
    )

    fun character(id: String): Character? = CAST.firstOrNull { it.id == id }

    /** Shown at the top of each tier: where the story is. Keyed by the tier's reward id. */
    val CHAPTERS: Map<String, String> = mapOf(
        "arena1" to "Chapter 1 · The Sump. Tilly's bay has thirty days before Aurex takes it. The only money in the Grid big enough to stop that is the league purse.",
        "arena2" to "Chapter 2 · Low Signal. Mags puts your races on the air. People in the Sump start leaving their windows open to hear them.",
        "arena3" to "Chapter 3 · The offer. Aurex notices the ratings. They'd like to buy your cycle, your name and your silence.",
        "arena4" to "Chapter 4 · Apex. One deck, one champion, and the whole Sump on the roofs to watch.",
        "race1" to "Skyways · Above the clouds. The skyway circuit pays in a week what the bay makes in a year. Tilly says you're not ready. Mags says that's never stopped anyone.",
        "race2" to "Skyways · Clean lines. Aurex's academy racers own the circuit, and Wren Oduya is the best of them.",
        "race3" to "Skyways · Old blood. Marisol Vane raced Tilly twenty years ago and still hasn't forgiven her for winning.",
        "race4" to "Skyways · The last word. Halide comes up to the skyways to prove your arena run was a fluke.",
    )

    /** Before each event, as you line up. */
    val BEFORE: Map<String, List<Line>> = mapOf(
        "a1" to listOf(Line("tilly", "Frame's from a scrapped courier, wheels are from two different decades and the capacitor's held on with hope. It'll ride."),
            Line("pike", "Sump plates on the rookie deck? Somebody call the cleaners."),
            Line("tilly", "Ignore him. Win two rounds. That's all today is.")),
        "a2" to listOf(Line("mags", "This is Low Signal, broadcasting illegally from a roof, and tonight we have a local rider on the glass. {you}, say hello to the Sump!"),
            Line("tilly", "Don't wave. Ride.")),
        "a3" to listOf(Line("tilly", "Deathmatch. You'll go down. Everyone does. What counts is how fast you come back."),
            Line("mags", "Odds in the Sump just went from \"no\" to \"maybe\". That's a historic shift, people.")),
        "a4" to listOf(Line("pike", "You think this is about racing? The deck bosses pay me to keep the gate shut. Nothing personal."),
            Line("tilly", "Pike hits hard and turns late. Make him turn.")),
        "a5" to listOf(Line("mags", "Welcome to the circuit decks, where the riders are faster, the lights are brighter and the crowd has opinions."),
            Line("sable", "Oh, you're the Sump one. Cute machine. Is that tape?")),
        "a6" to listOf(Line("tilly", "The high road looks safe. It isn't. Nobody gets boxed in faster than someone who thinks they're above it.")),
        "a7" to listOf(Line("mags", "Low Signal listener count: four thousand. That's more than live in the Sump. Somebody's sharing the feed.")),
        "a8" to listOf(Line("sable", "I'll be honest, I've been watching your races. You ride like you're reading instructions."),
            Line("tilly", "She jumps when she's scared. Make her scared.")),
        "a9" to listOf(Line("mags", "Bad news. Aurex sent a rep to the bay today. Tilly threw a spanner at him. Good news: she missed on purpose."),
            Line("tilly", "They offered to buy your cycle. I told them it isn't mine to sell. Now go and make them regret asking.")),
        "a10" to listOf(Line("ebbe", "You're the one from the Sump. Ada says you're a ratings problem. I said you're a rider. She didn't like that.")),
        "a11" to listOf(Line("mags", "Three minutes of deathmatch in the Narrows. If you win this, I'm putting your face on the antenna.")),
        "a12" to listOf(Line("twins", "Two walls. One exit."),
            Line("ebbe", "...Ada, they're not the enemy."),
            Line("twins", "Ride, Ebbe.")),
        "a13" to listOf(Line("tilly", "I said I'd never ride for this league again. I didn't say anything about riding next to you. Move over."),
            Line("mags", "You heard it here first: Tilly Brand is back on the glass, and she's on our side!")),
        "a14" to listOf(Line("halide", "Endless wakes. Nothing fades, nothing is forgiven. I asked for this one. I wanted to see how you handle it.")),
        "a15" to listOf(Line("mags", "Every roof in the Sump has someone on it tonight. Don't look up, you'll cry, and I can't broadcast crying.")),
        "a16" to listOf(Line("halide", "I have already seen how this ends."),
            Line("tilly", "So have I. Twenty years ago, from the other side. Go and show them, {you}.")),
        "r1" to listOf(Line("tilly", "Skyways are a different animal. No walls to hide behind, just a long drop."),
            Line("dex", "New face! Welcome to my highlight reel. You'll be the blur in the background.")),
        "r2" to listOf(Line("mags", "Low Signal now covers the skyways too, because I found a longer cable.")),
        "r3" to listOf(Line("tilly", "Brake early, boost late. I'll keep saying it until you do it.")),
        "r4" to listOf(Line("dex", "Try to keep my wake in sight. That's the most I can promise you."),
            Line("mags", "Dex has a slogan, a fan club and a sponsor. You have a mechanic and a pirate. Fair fight.")),
        "r5" to listOf(Line("wren", "You took Dex apart on Sunfall. Good. He needed it. Just so you know, I don't make mistakes."),
            Line("tilly", "Watch her lines. Then take a worse one on purpose and see if she follows.")),
        "r6" to listOf(Line("mags", "The Coil. Esses all the way down. I'd tell you a joke but you'd need both hands to laugh.")),
        "r7" to listOf(Line("tilly", "Long wakes. The leaders build the walls; the rest of the grid drives into them. Be a leader.")),
        "r8" to listOf(Line("wren", "Aurex says if I lose to you, my contract has a clause. I've never read the clause."),
            Line("tilly", "She drives perfect lines. Perfect is predictable.")),
        "r9" to listOf(Line("wren", "I read the clause. I'm out. Aurex can find another face. If you're climbing this thing, I'm riding with you, {you}."),
            Line("marisol", "Tilly Brand's kid? Tell her Marisol says hello. Then get out of my way.")),
        "r10" to listOf(Line("wren", "Meridian is where they hold the final. Learn every metre of it, because Halide already has.")),
        "r11" to listOf(Line("mags", "Three holes in the road and a full grid. My insurance doesn't cover this. I don't have insurance.")),
        "r12" to listOf(Line("marisol", "Rubbing is racing, love."),
            Line("tilly", "She raced me like this in the old days. I beat her by letting her hit the wall instead of me.")),
        "r13" to listOf(Line("wren", "I'm on the grid with you today. Same team. I'll hold the inside; you go.")),
        "r14" to listOf(Line("marisol", "Fine. You're not a fluke. Don't let it go to your head."),
            Line("wren", "That's the nicest thing she's ever said to anyone.")),
        "r15" to listOf(Line("mags", "Four laps of Meridian. The Sump has a sweepstake on your finishing position. Everyone picked first.")),
        "r16" to listOf(Line("halide", "Fast is not the same as first."),
            Line("wren", "They're scared. I've ridden with Halide for three years and I've never seen them scared."),
            Line("tilly", "Bring it home.")),
    )

    /** After you clear an event for the first time. */
    val AFTER: Map<String, List<Line>> = mapOf(
        "a1" to listOf(Line("tilly", "Huh. It held together. So did you.")),
        "a4" to listOf(Line("pike", "...The bosses aren't going to like this."), Line("tilly", "The bosses can come and complain to me.")),
        "a8" to listOf(Line("sable", "Fine. You're not reading instructions. You're writing them. I hate that."),
            Line("mags", "Listener count: eleven thousand. The Sump is loud tonight.")),
        "a12" to listOf(Line("ebbe", "Ada won't say it, so I will. Good riding."), Line("twins", "...Good riding.")),
        "a16" to listOf(Line("halide", "Nobody has ever asked me what I wanted to do after. I think I'd like to find out."),
            Line("tilly", "The bay's paid off. And the Sump has a champion."),
            Line("mags", "Low Signal, signing off for the night. Go to bed, everybody. Or don't, it's a holiday now.")),
        "r4" to listOf(Line("dex", "That's not going in the highlight reel."), Line("mags", "It's going in mine.")),
        "r8" to listOf(Line("wren", "...You took the worse line on purpose. I followed it. Nobody's ever made me do that.")),
        "r12" to listOf(Line("marisol", "Tilly's kid indeed. Tell her she still owes me a rematch.")),
        "r16" to listOf(Line("halide", "I came up here to prove you were a fluke. I proved something else."),
            Line("wren", "Clean lines win races. So does whatever that was."),
            Line("tilly", "Two leagues. From the Sump. On a cycle I built out of a skip.")),
    )

    /** Extra speakers who aren't in the cast list as their own entry. */
    val SPEAKERS: Map<String, Pair<String, String>> = mapOf("ebbe" to ("Ebbe Lindqvist" to "#bfe8ff"))

    /** The name and colour shown for a speaker id. */
    fun speaker(id: String): Pair<String, String> = character(id)?.let { it.name to it.hex } ?: SPEAKERS[id] ?: (id to "#eef6ff")

    /** [text] with the player's name filled in. */
    fun fill(text: String, you: String) = text.replace("{you}", you)

    /** Allies who ride on your team in some events: event id to ally character id. */
    val ALLY_RIDES: Map<String, String> = mapOf("a13" to "tilly", "r13" to "wren", "r14" to "wren", "r15" to "wren", "r16" to "wren")

    /** The cycle an ally rides. */
    fun allyDesign(id: String): Design = when (id) {
        "tilly" -> Design.normalize(mapOf(
            "chassis" to "trike", "body" to "sand", "body2" to "chalk", "trail" to "amber", "helmet" to "crest", "emblem" to "✦",
            "visorShape" to "wide", "shoulders" to "heavy",
        ))
        else -> Campaign.RIVALS.getValue("wren").design()
    }
}
