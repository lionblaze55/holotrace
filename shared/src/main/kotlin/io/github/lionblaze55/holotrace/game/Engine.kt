/*
 * The game loop. It runs on the thread that draws (the window calls [frame] for every frame) and
 * owns everything that changes during a match: the simulation (or, for a rider who joined
 * someone else's room, the mirror of it), the renderer, and the HUD's numbers.
 *
 * The UI thread never touches those directly. It sends commands with [post] (run at the start of
 * the next frame) and reads [hud], which the loop replaces every frame. When a match is over the
 * loop calls [onMatchOver] on the UI thread.
 *
 * The simulation steps in fixed ticks of 1/60 s whatever the frame rate; frames draw the cycles
 * between the last two ticks so motion stays smooth.
 */
package io.github.lionblaze55.holotrace.game

import io.github.lionblaze55.holotrace.core.data.mapShapes
import io.github.lionblaze55.holotrace.core.data.Design
import io.github.lionblaze55.holotrace.core.data.Paints
import io.github.lionblaze55.holotrace.core.data.Pickups
import io.github.lionblaze55.holotrace.core.gfx.Gl
import io.github.lionblaze55.holotrace.core.gfx.Quality
import io.github.lionblaze55.holotrace.core.gfx.Renderer
import io.github.lionblaze55.holotrace.core.gfx.ResolutionGovernor
import io.github.lionblaze55.holotrace.core.match.Awards
import io.github.lionblaze55.holotrace.core.match.Championship
import io.github.lionblaze55.holotrace.core.match.Results
import io.github.lionblaze55.holotrace.core.match.Settings
import io.github.lionblaze55.holotrace.core.net.ClientWorld
import io.github.lionblaze55.holotrace.core.net.Codec
import io.github.lionblaze55.holotrace.core.net.Snapshots
import io.github.lionblaze55.holotrace.core.sim.Cycle
import io.github.lionblaze55.holotrace.core.sim.Game
import io.github.lionblaze55.holotrace.core.sim.GameEvent
import io.github.lionblaze55.holotrace.core.sim.Input
import io.github.lionblaze55.holotrace.core.sim.MatchConfig
import io.github.lionblaze55.holotrace.core.sim.Phase
import io.github.lionblaze55.holotrace.core.sim.Physics
import io.github.lionblaze55.holotrace.core.sim.SceneState
import io.github.lionblaze55.holotrace.platform.Buzzer
import io.github.lionblaze55.holotrace.platform.Platform
import io.github.lionblaze55.holotrace.platform.PlayerControls
import io.github.lionblaze55.holotrace.platform.Sound
import io.github.lionblaze55.holotrace.platform.clockMs
import kotlinx.serialization.json.JsonObject
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.ConcurrentLinkedQueue
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/** Sends messages to every rider in the room (the host's side). Must be safe to call from any thread. */
fun interface HostLink { fun broadcast(o: JsonObject) }
/** Sends a message to the host (a joined rider's side). Must be safe to call from any thread. */
fun interface ClientLink { fun send(o: JsonObject) }

class Engine(private val platform: Platform, private val audio: Sound, private val haptics: Buzzer, private val controls: PlayerControls) {
    private val commands = ConcurrentLinkedQueue<Engine.() -> Unit>()

    /** Runs [cmd] on the game thread at the start of the next frame. */
    fun post(cmd: Engine.() -> Unit) { commands += cmd }

    /** The player's settings; set by the UI whenever they change. */
    @Volatile var settings = Settings()
    /** The latest HUD, replaced every frame. */
    @Volatile var hud = HudFrame(); private set
    /** Called on the UI thread when a hosted or offline match ends, with the results. */
    var onMatchOver: (Results) -> Unit = {}
    /** Called on the UI thread when the render resolution should change (fraction of full size). */
    var onScale: (Float) -> Unit = {}

    // ------------------------------------------------------------------ what's running (game thread only)

    /** A match this phone runs: offline, or hosting a room ([host] set). */
    private class Local(val game: Game, val localId: String, val host: HostLink?, val champ: Championship?) {
        val sent = HashMap<String, Int>()
        val netEvents = ArrayList<GameEvent>()
        val awards = Awards()
        var overT = 0.0
        var reported = false
    }
    /** A match on someone else's phone, mirrored here. */
    private class Remote(val world: ClientWorld, val link: ClientLink) {
        var sendT = 0.0
        var lastKey = ""
    }

    private var local: Local? = null
    private var remote: Remote? = null
    private val state: SceneState? get() = local?.game ?: remote?.world
    private val localId: String? get() = local?.localId ?: remote?.world?.localId

    /** Offline matches can pause. */
    var paused = false; private set
    private var acc = 0.0

    /** A rider on another phone's latest controls, with the time on their clock when they began them (see Codec.input). */
    private class RemoteIn(val inp: Input, val since: Double)
    /** Controls received from riders in the room, by rider id (hosting). */
    private val remoteInputs = ConcurrentHashMap<String, RemoteIn>()
    /** Snapshots received from the host, with the time they arrived (joined). */
    private val snapshots = ConcurrentLinkedQueue<Pair<JsonObject, Double>>()

    /** Records a rider's controls (hosting). Any thread. */
    fun remoteInput(id: String, i: Input, since: Double = -1.0) { remoteInputs[id] = RemoteIn(i, since) }
    /** Queues a snapshot from the host (joined). Any thread. */
    fun snapshot(o: JsonObject) { snapshots += o to now() }
    private fun now() = System.nanoTime() / 1e9

    // ------------------------------------------------------------------ commands (run on the game thread through post)

    /** Starts a match this phone runs. [host] sends snapshots to the room when hosting. */
    fun startLocal(g: Game, me: String, host: HostLink?, champ: Championship?) {
        stopMatch()
        local = Local(g, me, host, champ); remoteInputs.clear()
        renderer?.setVenue(g)
        beginCommon(g.race, g.cfg.map)
    }

    /** Starts mirroring a match hosted elsewhere. */
    fun startRemote(w: ClientWorld, link: ClientLink) {
        stopMatch()
        remote = Remote(w, link); snapshots.clear()
        renderer?.setVenue(w)
        beginCommon(w.race, w.cfg.map)
    }

    private fun beginCommon(race: Boolean, map: String) {
        paused = false
        acc = 0.0
        centre = null
        feed.clear()
        flash = null
        renderer?.exitShowroom()
        // two pieces for each kind of match: which one a map gets is fixed by its name
        audio.synth.music((if (race) "race" else "arena") + if (Math.floorMod(map.hashCode(), 2) == 1) "2" else "")
        if (settings.control == "tilt") controls.calibrateTilt()
    }

    /** Ends whatever match is running and goes back to the menu backdrop. */
    fun stopMatch() {
        local = null; remote = null
        renderer?.clearMatch()
        audio.synth.motor(false, 0f, false)
    }

    /** Shows [d] on the garage pedestal, or leaves the garage with null. */
    fun showroom(d: Design?) { showroomDesign = d; if (d != null) renderer?.setShowroom(d) else renderer?.exitShowroom() }
    private var showroomDesign: Design? = null
    /** Moves the showroom cycle aside for a side panel. */
    fun showroomSide(s: Float) { renderer?.setShowroomSide(s) }

    /** Turns the showroom cycle by [angle] radians while it's dragged; null when it's let go. */
    fun showroomDrag(angle: Float?) { if (angle != null) renderer?.dragShowroom(angle) else renderer?.releaseShowroom() }

    /** Pauses or resumes an offline match. */
    fun setPaused(p: Boolean) { paused = p && local?.host == null && local != null }

    /** Sets the measured round trip to the host (joined rider), for prediction. */
    fun setRtt(rtt: Double) { remote?.world?.rtt = rtt }

    /**
     * Skips the opening flyover to the rez-in. Only for offline matches: in a room every
     * player watches the same intro, so the host's clock decides. Safe to call from any
     * thread and at any time; it does nothing outside the intro.
     */
    fun skipIntro() = post { val l = local ?: return@post; if (l.host == null) l.game.skipIntro() }

    // ------------------------------------------------------------------ GL

    private var renderer: Renderer? = null
    private var w = 1
    private var h = 1
    private var last = 0L
    private val gov = ResolutionGovernor()
    private var fpsN = 0
    private var fpsT = 0.0
    private var fpsWorst = 0.0
    private var fpsText: String? = null

    /** Starts drawing through [gl], a new GL context: anything on the GPU before is gone, so it all gets built again. */
    fun start(gl: Gl) {
        val q = when (settings.quality) { "low" -> Quality.LOW; "high" -> Quality.HIGH; else -> Quality.MEDIUM }
        val r = Renderer(gl, q)
        renderer = r
        state?.let { r.setVenue(it) }
        showroomDesign?.let { r.setShowroom(it) }
        last = 0L
    }

    /** True while the current intro's rez-in sound has already been played. */
    private var rezSounded = false
    private var wasBoosting = false

    /** The size of the picture to draw, in pixels. */
    fun resize(width: Int, height: Int) { w = width; h = height }

    /** Runs the match up to now and draws a frame, into framebuffer [target] (0 is the screen). */
    fun frame(target: Int = 0) {
        val t = System.nanoTime()
        val dtRaw = if (last == 0L) 1 / 60.0 else (t - last) / 1e9
        last = t
        val dt = min(0.1, dtRaw)
        while (true) { val c = commands.poll() ?: break; c(this) }
        val r = renderer ?: return
        r.targetFb = target
        r.cameraOpts.dist = settings.camDist.toFloat(); r.nameTagsOn = settings.nameTags
        val q = when (settings.quality) { "low" -> Quality.LOW; "high" -> Quality.HIGH; else -> Quality.MEDIUM }
        if (q != r.quality) r.quality = q
        val st = simulate(dt)
        r.frame(st, localId, dt.toFloat(), w, h)
        val me = st?.cycles?.firstOrNull { it.id == localId }
        // The rez-in sound starts once, as the flyover hands over to the riders materialising.
        val inRez = st != null && st.phase == Phase.INTRO && st.phaseT <= MatchConfig.REZ_SECONDS
        if (inRez && !rezSounded) audio.synth.sfx.rezIn()
        rezSounded = inRez || (rezSounded && st?.phase == Phase.INTRO)
        if (st != null && me != null) {
            audio.synth.motor(me.alive && st.phase != Phase.MATCH_END && !paused, (me.v / me.stats.vmax).toFloat(), me.boosting || me.surgeT > 0)
            // the kick of the boost, once, as it comes on
            val boosting = me.alive && me.boosting
            if (boosting && !wasBoosting) audio.synth.sfx.boost()
            wasBoosting = boosting
        } else { audio.synth.motor(false, 0f, false); wasBoosting = false }
        publishHud(st, dt)
        if (settings.showFps) {
            fpsN++; fpsT += dtRaw; fpsWorst = max(fpsWorst, dtRaw)
            if (fpsT >= 1) {
                fpsText = "%.0f fps · slowest frame %.1f ms · %.0f%% res".format(fpsN / fpsT, fpsWorst * 1000, gov.scale * 100)
                fpsN = 0; fpsT = 0.0; fpsWorst = 0.0
            }
        } else fpsText = null
        if (st != null && gov.tick(dtRaw.toFloat())) { val s = gov.scale; platform.post { onScale(s) } }
    }

    // ------------------------------------------------------------------ simulation

    private fun simulate(dt: Double): SceneState? {
        local?.let { l ->
            val g = l.game
            val me = g.cycles.firstOrNull { it.id == l.localId }
            val inp = if (!paused) controls.poll(dt) else Input()
            me?.input?.set(inp)
            if (!paused) {
                acc += dt; var n = 0
                while (acc >= Physics.TICK && n < 12) {
                    for ((id, ri) in remoteInputs) g.cycles.firstOrNull { it.id == id }?.let { c ->
                        c.input.set(ri.inp)
                        // note when new controls arrived, so the snapshot can tell the rider how long they've applied
                        if (ri.since != c.inSince) { c.inSince = ri.since; c.inAt = g.t }
                    }
                    g.step(Physics.TICK); acc -= Physics.TICK; n++
                    val evs = g.drainEvents()
                    for (e in evs) { handle(e, g); l.awards.on(e) }
                    if (l.host != null) {
                        l.netEvents += evs
                        if (g.tick % 3 == 0) { l.host.broadcast(Snapshots.encode(g, l.sent, l.netEvents)); l.netEvents.clear() }
                    }
                }
                if (n >= 12) acc = 0.0
            }
            g.interpolate(if (paused) 1.0 else min(1.0, acc / Physics.TICK))
            if (g.phase == Phase.MATCH_END && !l.reported) {
                l.overT += dt
                if (l.overT > 2.2) { l.reported = true; val res = Results.of(g, l.champ, l.awards); platform.post { onMatchOver(res) } }
            }
            return g
        }
        remote?.let { rm ->
            val w = rm.world
            while (true) {
                val (o, at) = snapshots.poll() ?: break
                for (e in w.applySnapshot(o, at)) handle(e, w)
            }
            val inp = controls.poll(dt)
            acc += dt; var n = 0
            while (acc >= Physics.TICK && n < 12) { w.predict(Physics.TICK, inp); acc -= Physics.TICK; n++ }
            if (n >= 12) acc = 0.0
            // controls go to the host up to 30 times a second, and only when they change (or every 0.2 s as a keep-alive)
            rm.sendT += dt
            val key = "%.2f%b%b%d%d%d%d%.1f".format(inp.steer, inp.boost, inp.brake, inp.jump, inp.item, inp.snapL, inp.snapR, inp.thr)
            if (rm.sendT > 1 / 30.0 && (key != rm.lastKey || rm.sendT > 0.2)) { rm.link.send(Codec.input(inp, w.inputT)); rm.lastKey = key; rm.sendT = 0.0 }
            w.alpha = min(1.0, acc / Physics.TICK)
            w.prepareRender(now())
            return w
        }
        return null
    }

    // ------------------------------------------------------------------ events: sound, haptics, HUD messages

    private var centre: Center? = null
    private val feed = ArrayList<FeedLine>()
    private var flash: Triple<Int, Float, Long>? = null
    private var seq = 0L
    private fun ms() = clockMs()
    private fun centreMsg(big: String, small: String? = null, seconds: Double = 1.2) {
        centre = if (big.isEmpty() && small == null) null else Center(++seq, big, small, ms() + (seconds * 1000).toLong())
    }
    private fun feedLine(text: String, bold: String?, color: Int) { feed += FeedLine(++seq, text, bold, color); if (feed.size > 4) feed.removeAt(0) }
    private fun col(c: Cycle?) = if (c == null) 0xffffffff.toInt() else (0xff000000.toInt() or Paints.rgb(c.design.trail))

    private fun handle(e: GameEvent, s: SceneState) {
        renderer?.onEvent(e, s)
        val lid = localId
        val me = s.cycles.firstOrNull { it.id == lid }
        fun cyc(id: String?) = s.cycles.firstOrNull { it.id == id }
        fun near(x: Double, z: Double): Float = if (me == null) 0.6f else max(0.15, 1 - hypot(x - me.x, z - me.z) / 120).toFloat()
        val sy = audio.synth.sfx
        val dm = (s as? Game)?.dm ?: (s as? ClientWorld)?.dm ?: false
        when (e) {
            is GameEvent.Countdown -> { centreMsg(e.n.toString()); sy.beep(false) }
            GameEvent.Go -> {
                centreMsg("GO", seconds = 0.8)
                sy.go()
                audio.synth.drop()
                haptics.buzz(30)
            }
            is GameEvent.TimeLeft -> { centreMsg("${e.secondsLeft}s", "TIME LEFT", 1.4); sy.beep(false) }
            is GameEvent.Respawn -> if (e.id == lid) { centreMsg(""); sy.respawn() }
            is GameEvent.Round -> if (dm) centreMsg("DEATHMATCH", "Most shatters wins", 1.8)
                else if (!s.race) centreMsg("ROUND ${e.r}", if ((local?.champ) != null) "Championship" else null, 1.4)
            is GameEvent.Shatter -> onShatter(e, cyc(e.id), near(e.x, e.z), dm)
            is GameEvent.RoundEnd -> when (e.winnerId) {
                null -> centreMsg("DRAW", seconds = 2.6)
                lid -> { centreMsg("ROUND WON", seconds = 2.6); sy.win() }
                else -> centreMsg(e.winnerName ?: "", "ROUND TO", 2.6)
            }
            is GameEvent.Jump -> if (e.id == lid) sy.jump()
            is GameEvent.Snap -> if (e.id == lid) sy.snap()
            is GameEvent.Land -> if (e.id == lid) sy.land()
            is GameEvent.Launch -> if (e.id == lid) { sy.jump(); haptics.buzz(20) }
            is GameEvent.BoostPad -> if (e.id == lid) sy.pad()
            is GameEvent.PickupTaken -> if (e.by == lid) { sy.pickup(); haptics.buzz(15) }
            is GameEvent.UseItem -> {
                val c = cyc(e.id)
                if (e.id == lid || (c != null && near(c.x, c.z) > 0.5f)) sy.use(e.type)
                if (e.id == lid) haptics.buzz(25)
            }
            is GameEvent.Ram -> if (e.a == lid || e.b == lid) { sy.ram(e.power.toFloat()); haptics.buzz(35); renderer?.shake(0.6f * e.power.toFloat()) }
            is GameEvent.Scrape -> if (e.id == lid) { sy.scrape(); haptics.buzz(8) }
            // the touch: a thump in the hand scaled by how hard it hit (if Vibration is on in Settings)
            is GameEvent.Glance -> if (e.id == lid) {
                val p = e.power.toFloat()
                sy.glance(p); haptics.buzz((14 + p * 46).toInt(), 0.3f + p * 0.7f); renderer?.shake(0.12f + p * 0.45f)
            } else if (near(e.x, e.z) > 0.6f) sy.glance(e.power.toFloat() * 0.4f)
            is GameEvent.ShieldHit -> sy.shield()
            is GameEvent.Lap -> if (e.id == lid) {
                val laps = (s as? Game)?.laps ?: (s as? ClientWorld)?.laps ?: 3
                if (e.lap in 1 until laps) { centreMsg(if (e.lap == laps - 1) "FINAL LAP" else "LAP ${e.lap + 1}"); sy.lap() }
            }
            is GameEvent.Finish -> if (e.id == lid) {
                centreMsg(ordinal(e.place), "FINISHED", 3.0)
                if (e.place == 1) sy.win() else sy.lap()
            } else if (e.place == 1) feedLine("${cyc(e.id)?.name ?: "?"} wins the race", null, col(cyc(e.id)))
            else -> {}
        }
    }

    /** [c] shattered, [near] being how close it was (0 far away, 1 right here). */
    private fun onShatter(e: GameEvent.Shatter, c: Cycle?, near: Float, dm: Boolean) {
        val name = c?.name ?: "?"
        when (e.by) {
            "wall" -> feedLine("$name hit the edge", null, col(c))
            "gate" -> feedLine("$name hit a wall", null, col(c))
            "rail" -> feedLine("$name hit the rail", null, col(c))
            e.id -> feedLine("$name hit their own wake", null, col(c))
            else -> feedLine("$name shattered by", e.byName ?: "?", col(c))
        }
        audio.synth.sfx.shatter(near)
        if (e.id == localId) {
            flash = Triple(0xffffffff.toInt(), 0.7f, ms())
            centreMsg("SHATTERED", if (dm) "Respawning" else null, if (dm) 2.2 else 1.6)
            haptics.buzz(140)
            renderer?.shake(1.6f)
        } else if (e.by == localId) {
            flash = Triple(col(c), 0.25f, ms())
            centreMsg(name, "YOU SHATTERED", 1.2)
            haptics.buzz(40)
            audio.synth.sfx.kill()
        } else if (near > 0.7f) renderer?.shake(0.5f)
    }

    // ------------------------------------------------------------------ HUD

    private var hudT = 0.0
    private var mapT = 0.0
    private var slow = HudFrame()
    private var map: MiniMap? = null

    private fun publishHud(s: SceneState?, dt: Double) {
        if (s == null) { hud = HudFrame(fps = fpsText); return }
        val lid = localId
        val c = s.cycles.firstOrNull { it.id == lid }
        val nowMs = ms()
        hudT += dt; mapT += dt
        if (hudT >= 0.1) { hudT = 0.0; slow = slowParts(s, lid, c) }
        if (mapT >= 0.08) { mapT = 0.0; map = miniMap(s, lid) }
        if (centre?.let { it.until < nowMs } == true) centre = null
        flash?.let { if (nowMs - it.third > 600) flash = null }
        val r = renderer
        hud = slow.copy(
            speed = ((c?.v ?: 0.0) * 3.6).roundToInt(),
            charge = c?.let { (it.boost / it.stats.boostCap).toFloat().coerceIn(0f, 1f) } ?: 0f,
            item = c?.item?.let { Pickups.ALL[it]?.name }, itemColor = c?.item?.let { 0xff000000.toInt() or Paints.rgb(Pickups.ALL[it]?.hex ?: "#ffffff") } ?: 0,
            jumpReady = (c?.jumpT ?: 0.0) <= 0, center = centre, feed = feed.toList(), map = map, flash = flash, fps = fpsText,
            tags = r?.nameTags?.toList() ?: emptyList(), bufW = w, bufH = h,
        )
        val shown = hud
        platform.post { controls.show(shown.charge, shown.jumpReady, shown.item?.let { it to shown.itemColor }) }
    }

    /** Titles, status and the score chips: they change a few times a minute, so they're worked out ten times a second. */
    private fun slowParts(s: SceneState, lid: String?, c: Cycle?): HudFrame {
        val champ = local?.champ?.let { "Event ${it.index + 1}/${it.events.size} · " } ?: ""
        val g = s as? Game; val cw = s as? ClientWorld
        val dm = g?.dm ?: cw?.dm ?: false
        val roundT = g?.roundT ?: cw?.roundT ?: 0.0
        val round = g?.round ?: cw?.round ?: 1
        fun chipCol(q: Cycle) = 0xff000000.toInt() or Paints.rgb(q.design.trail)
        val teams = g?.cfg?.teams ?: cw?.cfg?.teams ?: false
        val base = parts(s, lid, c, champ, g, cw, dm, roundT, round, ::chipCol)
        if (!teams) return base
        // team matches: the running score leads the title
        val order = g?.standings() ?: cw?.standings() ?: s.cycles
        val sc = io.github.lionblaze55.holotrace.core.match.Teams.scores(order, dm, s.race).sortedBy { it.first }
        val mine = c?.team ?: 0
        return base.copy(title = "RED ${sc[0].second} · BLUE ${sc[1].second}" + (
            if (mine != 0) "  (you: ${io.github.lionblaze55.holotrace.core.match.Teams.name(mine)})" else ""
        ) + " · " + base.title)
    }

    private fun parts(
        s: SceneState, lid: String?, c: Cycle?, champ: String, g: Game?, cw: ClientWorld?, dm: Boolean, roundT: Double, round: Int,
        chipCol: (Cycle) -> Int,
    ): HudFrame {
        return when {
            dm -> {
                val limit = g?.timeLimit ?: cw?.cfg?.timeLimit ?: 180.0
                val left = max(0.0, limit - roundT)
                val ord = s.cycles.sortedByDescending { it.kills }
                val pos = ord.indexOfFirst { it.id == lid } + 1
                HudFrame(title = "${champ}Deathmatch · ${fmt(left)}", status = if (pos > 0) "${ordinal(pos)} · ${c?.kills ?: 0} shatters" else fmt(left), warn = left < 10,
                    chips = ord.map { Chip(it.name.take(10), chipCol(it), it.kills.toString(), it.alive, it.id == lid) })
            }
            !s.race -> {
                val alive = s.cycles.count { it.alive }; val warn = s.shrink < 1
                HudFrame(title = "${champ}Round $round", status = if (warn) "Deck collapsing · $alive left" else "$alive riders left · ${fmt(roundT)}", warn = warn,
                    chips = s.cycles.sortedByDescending { it.roundWins }.map { Chip(it.name.take(10), chipCol(it), it.roundWins.toString(), it.alive, it.id == lid) })
            }
            else -> {
                val laps = g?.laps ?: cw?.laps ?: 3
                val ord = s.cycles.sortedWith { a, b -> when {
                    a.finished && b.finished -> a.place.compareTo(b.place); a.finished -> -1; b.finished -> 1
                    else -> (b.lap * 1e5 + b.dist).compareTo(a.lap * 1e5 + a.dist)
                } }
                val pos = ord.indexOfFirst { it.id == lid } + 1
                HudFrame(title = if (c != null) "${champ}Lap ${(c.lap + 1).coerceIn(1, laps)}/$laps · ${ordinal(pos)}" else "", status = fmt(roundT),
                    chips = ord.take(8).mapIndexed { i, q -> Chip("${i + 1}. ${q.name.take(9)}", chipCol(q), "", true, q.id == lid) })
            }
        }
    }

    /** The minimap's fixed parts (outline, obstacles, scale), kept until the map or the arena's size changes. */
    private class MapBase(val key: String, val outline: FloatArray, val shapes: FloatArray, val ox: Double, val oz: Double, val k: Double)
    private var mapBase: MapBase? = null
    /** Scratch space for the minimap's wake lines (grown as needed). */
    private var wakeTmp = FloatArray(256)

    private fun mapBase(s: SceneState): MapBase {
        val a = s.arena; val tr = s.track
        val key = (a?.id ?: tr?.def?.id ?: "") + "|" + s.shrink
        mapBase?.let { if (it.key == key) return it }
        val b = if (a != null) {
            val r = a.radius * 1.08; val k = 0.5 / r; val sh = s.shrink
            val outline = FloatArray(a.boundary.size * 2) { i -> val p = a.boundary[i / 2]; ((if (i % 2 == 0) p.x * sh else p.z * sh) * k + 0.5).toFloat() }
            MapBase(key, outline, a.mapShapes(k), 0.0, 0.0, k)
        } else {
            val t = tr!!
            var minx = 1e9; var maxx = -1e9
            var minz = 1e9; var maxz = -1e9
            for (q in t.s) {
                minx = min(minx, q.x); maxx = max(maxx, q.x)
                minz = min(minz, q.z); maxz = max(maxz, q.z)
            }
            val ox = (minx + maxx) / 2; val oz = (minz + maxz) / 2; val k = 0.78 / max(maxx - minx, maxz - minz)
            MapBase(key, FloatArray(t.n * 2) { i -> val q = t.s[i / 2]; ((if (i % 2 == 0) q.x - ox else q.z - oz) * k + 0.5).toFloat() }, FloatArray(0), ox, oz, k)
        }
        mapBase = b
        return b
    }

    /** The minimap in unit-square coordinates. */
    private fun miniMap(s: SceneState, lid: String?): MiniMap {
        val b = mapBase(s); val tr = s.track
        val ox = b.ox; val oz = b.oz; val k = b.k
        fun mx(x: Double) = ((x - ox) * k + 0.5).toFloat()
        fun my(z: Double) = ((z - oz) * k + 0.5).toFloat()
        val wakes = s.cycles.map { c ->
            // at most about 90 points a wake, written straight into floats
            val step = max(1, (c.segs.size + 89) / 90)
            val need = (c.segs.size / step + 2) * 2
            if (wakeTmp.size < need) wakeTmp = FloatArray(need * 2)
            var n = 0; var i = 0
            for (sg in c.segs) { if (i++ % step != 0 || sg.dead) continue; wakeTmp[n++] = mx(sg.bx); wakeTmp[n++] = my(sg.bz) }
            if (c.alive && c.emitting && n > 0) { wakeTmp[n++] = mx(c.x); wakeTmp[n++] = my(c.z) }
            (0xff000000.toInt() or Paints.rgb(c.design.trail)) to wakeTmp.copyOf(n)
        }
        val alive = s.cycles.count { it.alive }
        val riders = FloatArray(alive * 4); val rc = IntArray(alive); var ri = 0
        for (c in s.cycles) if (c.alive) {
            riders[ri * 4] = mx(c.x); riders[ri * 4 + 1] = my(c.z); riders[ri * 4 + 2] = c.h.toFloat()
            riders[ri * 4 + 3] = if (c.id == lid) 1f else 0f; rc[ri++] = 0xff000000.toInt() or Paints.rgb(c.design.trail)
        }
        val live = s.pickups.count { it.gone <= 0 }
        val pk = FloatArray(live * 2); val pc = IntArray(live); var pi = 0
        for (p in s.pickups) if (p.gone <= 0) { pk[pi * 2] = mx(p.x); pk[pi * 2 + 1] = my(p.z); pc[pi++] = 0xff000000.toInt() or Paints.rgb(Pickups.ALL[p.type]?.hex ?: "#ffffff") }
        return MiniMap(b.outline, tr != null, ((tr?.hw ?: 0.0) * 2 * k).toFloat(), b.shapes, wakes, riders, rc, pk, pc, s.shrink < 1)
    }

    companion object {
        fun ordinal(n: Int): String {
            val suf = if (n % 100 in 11..13) "th" else when (n % 10) { 1 -> "st"; 2 -> "nd"; 3 -> "rd"; else -> "th" }
            return "$n$suf"
        }
        fun fmt(t: Double): String { val s = max(0, t.toInt()); return "${s / 60}:${(s % 60).toString().padStart(2, '0')}" }
    }
}
