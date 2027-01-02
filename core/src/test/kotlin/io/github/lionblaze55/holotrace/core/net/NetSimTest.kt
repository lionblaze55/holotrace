/*
 * Network play, simulated. A host runs a real match (the same loop as the app's Engine: 60 ticks a
 * second, a snapshot every third tick) and remote riders join it through simulated connections
 * with latency, jitter, lag spikes and lost messages. Each remote rider runs the real ClientWorld (prediction,
 * smoothing, corrections) and is driven by a simple player that only sees what its screen shows.
 * The host rides too, with the same player, as the no-latency baseline.
 *
 * What it measures, per connection and mode:
 *  - own cycle: how far what you see of yourself is from where the host has you, and how often
 *    it visibly jumps (a correction snap);
 *  - other riders: how far they're drawn from where the host had them, and how often they jump;
 *  - fairness: crashes per rider for remote players against the host's own rider;
 *  - integrity: every shatter, lap and finish arrives, and the results match the host's;
 *  - bandwidth: snapshot and control bytes per second.
 *
 * The full run is long, so it only runs when asked for:
 *   ./gradlew :core:test --tests '*NetSimTest*' -Pholotrace.net=1
 * A short version (one race and one arena match on a mobile-like connection) always runs and
 * checks the basics.
 */
package io.github.lionblaze55.holotrace.core.net

import io.github.lionblaze55.holotrace.core.data.Arenas
import io.github.lionblaze55.holotrace.core.data.Design
import io.github.lionblaze55.holotrace.core.data.Stats
import io.github.lionblaze55.holotrace.core.sim.Game
import io.github.lionblaze55.holotrace.core.sim.GameEvent
import io.github.lionblaze55.holotrace.core.sim.Input
import io.github.lionblaze55.holotrace.core.sim.MatchConfig
import io.github.lionblaze55.holotrace.core.sim.Mode
import io.github.lionblaze55.holotrace.core.sim.Phase
import io.github.lionblaze55.holotrace.core.sim.Physics
import io.github.lionblaze55.holotrace.core.sim.PlayerSlot
import io.github.lionblaze55.holotrace.core.sim.SceneState
import io.github.lionblaze55.holotrace.core.sim.pointInPoly
import io.github.lionblaze55.holotrace.core.sim.segHit
import io.github.lionblaze55.holotrace.core.util.wrapAng
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.util.zip.Deflater
import java.util.zip.DeflaterOutputStream
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin
import kotlin.random.Random

class NetSimTest {
    /**
     * A connection: one-way delay [ms] ± [jitter] ms, now and then a lag spike of [spikeMs], and a share [loss] of
     * packets that never arrive. With [nap], messages wait for the next multiple of that many ms, like Wi-Fi saving power.
     */
    data class Profile(val name: String, val ms: Double, val jitter: Double, val spikeChance: Double = 0.0, val spikeMs: Double = 0.0, val loss: Double = 0.0, val nap: Double = 0.0)

    /** One direction of a connection's fast channel: messages can be late, out of order or lost. */
    class Link(val p: Profile, val rnd: Random) {
        private val q = ArrayList<Pair<Double, String>>()
        var bytes = 0L
        fun send(now: Double, msg: String) {
            val size = packed(msg); bytes += size
            for (packet in 0..size / 1150) if (rnd.nextDouble() < p.loss) return   // losing any of its packets loses the message
            var at = now * 1000 + maxOf(0.0, p.ms + (rnd.nextDouble() * 2 - 1) * p.jitter)
            if (rnd.nextDouble() < p.spikeChance) at += p.spikeMs
            if (p.nap > 0) at = ceil(at / p.nap) * p.nap
            q += at / 1000 to msg
        }
        fun receive(now: Double): List<String> { val due = q.filter { it.first <= now }.sortedBy { it.first }; q.removeAll(due); return due.map { it.second } }
        /** How big [s] is once it's squeezed for sending (see Online.pack). */
        private fun packed(s: String) = ByteArrayOutputStream().also { o -> DeflaterOutputStream(o, Deflater(1)).use { it.write(s.toByteArray()) } }.size()
    }

    /** What a player sees of their own cycle, and what's around them. */
    class View(val x: Double, val z: Double, val h: Double, val v: Double, val y: Double, val air: Boolean, val alive: Boolean, val si: Int)

    /**
     * A plain player: in races it follows the road, keeps clear of blocks, brakes for tight bits
     * in arenas it steers wherever stays clear longest. It only uses [s] and [me],
     * which for a remote rider is exactly what their screen shows.
     */
    class Driver(val id: String, seed: Int) {
        private val rnd = Random(seed)
        val inp = Input()
        private var wander = 0.0
        /** Where on the track this player last was (its own idea, not the game's). */
        private var at = -1
        /** 90° snap turns taken (arena). */
        var snaps = 0
        fun drive(s: SceneState, me: View, stats: Stats) {
            inp.thr = 1.0; inp.brake = false; inp.boost = false
            if (!me.alive) { inp.steer = 0.0; return }
            val tr = s.track
            if (tr != null) {
                // follow our place along the road; if we're nowhere near that bit of road, find it again
                var si = tr.nearest(me.x, me.z, at)
                if (abs(tr.lat(me.x, me.z, si)) > tr.s[si].hw + 4) si = tr.nearest(me.x, me.z, y = me.y)
                at = si
                val la = maxOf(6, (me.v * 0.45 / tr.step).toInt())
                val q = tr.s[(si + la) % tr.n]
                var aim = 0.0
                // the nearest block in our lane: aim for the open side of it, staying on the road
                var seen = -1
                for (k in 2..(60 / tr.step).toInt()) {
                    if (seen >= 0) break
                    for (b in tr.blockNear[(si + k) % tr.n]) {
                        if (b.i != (si + k) % tr.n) continue
                        val lat = tr.lat(me.x, me.z, b.i)
                        if (abs(lat - b.lat) < b.w / 2 + 2.5) { aim = if (b.lat > 0) b.lat - b.w / 2 - 3 else b.lat + b.w / 2 + 3; seen = k }
                    }
                }
                aim = aim.coerceIn(-q.hw + 2, q.hw - 2)
                val tx = q.x + q.nx * aim; val tz = q.z + q.nz * aim
                inp.steer = (wrapAng(atan2(tz - me.z, tx - me.x) - me.h) * 2.5).coerceIn(-1.0, 1.0)
                var tight = 0.0
                for (k in 2..((me.v * 0.9 + 20) / tr.step).toInt()) tight = maxOf(tight, abs(tr.s[(si + k) % tr.n].curv))
                val blocksAhead = (2..(45 / tr.step).toInt()).any { tr.blockNear[(si + it) % tr.n].isNotEmpty() }
                inp.brake = me.v > Physics.cornerSpeed(stats, tight) * 1.05 || (blocksAhead && me.v > 30)
                inp.boost = !inp.brake && tight < 0.02 && !blocksAhead
                // never lift on the run-up to a gap: too slow and the ramp won't launch you
                if ((0 until (70 / tr.step).toInt()).any { tr.s[(si + it) % tr.n].gap }) { inp.brake = false; inp.boost = true }
            } else {
                val a = s.arena!!
                // try a few steers and keep the one that stays clear longest (with a little wandering)
                var best = 0.0; var bestT = -1.0
                wander += (rnd.nextDouble() - 0.5) * 0.2; wander = wander.coerceIn(-0.4, 0.4)
                for (st in doubleArrayOf(-1.0, -0.5, 0.0, 0.5, 1.0)) {
                    var x = me.x; var z = me.z; var h = me.h; var t = 0.0
                    val tr = Physics.turnRate(stats, me.v)
                    while (t < 1.5) {
                        h += st * tr * 0.1; val nx = x + cos(h) * me.v * 0.1; val nz = z + sin(h) * me.v * 0.1
                        if (!pointInPoly(nx, nz, a.boundary, s.shrink * 0.97)) break
                        if (a.obstacles.any { it.contains(nx, nz, 2.0) }) break
                        if (s.cycles.any { c -> c.segs.any { g -> hypot(g.ax - nx, g.az - nz) < 30 && segHit(x, z, nx, nz, g.ax, g.az, g.bx, g.bz) >= 0 } }) break
                        x = nx; z = nz; t += 0.1
                    }
                    val score = t - abs(st - wander) * 0.05
                    if (score > bestT) { bestT = score; best = st }
                }
                inp.steer = best
                // in a tight spot, sometimes take a 90° snap turn instead, as players do
                if (bestT < 0.7 && !me.air && rnd.nextDouble() < 0.25) {
                    fun clear(h: Double): Double {
                        var x = me.x; var z = me.z; var t = 0.0
                        while (t < 1.5) {
                            val nx = x + cos(h) * me.v * 0.1; val nz = z + sin(h) * me.v * 0.1
                            if (!pointInPoly(nx, nz, a.boundary, s.shrink * 0.97) || a.obstacles.any { it.contains(nx, nz, 2.0) }) break
                            if (s.cycles.any { c -> c.segs.any { g -> hypot(g.ax - nx, g.az - nz) < 30 && segHit(x, z, nx, nz, g.ax, g.az, g.bx, g.bz) >= 0 } }) break
                            x = nx; z = nz; t += 0.1
                        }
                        return t
                    }
                    val l = clear(me.h - PI / 2); val r = clear(me.h + PI / 2)
                    if (maxOf(l, r) > bestT + 0.3) { if (r >= l) inp.snapR++ else inp.snapL++; snaps++ }
                }
                inp.boost = bestT > 1.3 && rnd.nextDouble() < 0.3
                if (bestT < 0.35 && !me.air && rnd.nextDouble() < 0.3) inp.jump++
            }
        }
    }

    /** A remote rider: their connection both ways, their copy of the match and their player. */
    class Remote(val id: String, val up: Link, val down: Link, val driver: Driver) {
        lateinit var world: ClientWorld
        var sendT = 0.0
        val events = ArrayList<GameEvent>()
        val ownErr = ArrayList<Double>(); var ownJumps = 0
        /** (time, x, z) where this rider saw their own cycle, judged after the match. */
        val ownSeen = ArrayList<DoubleArray>()
        val otherErr = ArrayList<Double>(); var otherJumps = 0
        var frames = 0; var uneven = 0
        /** How far behind the host others were shown, seconds. */
        val delays = ArrayList<Double>()
        var prevOwn: DoubleArray? = null
        val prevOther = HashMap<String, DoubleArray>()
        /** When each rider last respawned, as this rider heard: appearing at a spawn point isn't a jump. */
        val respawned = HashMap<String, Double>()
    }

    /** Results of one simulated match. */
    class Report(val mode: String, val profile: Profile) {
        val lines = ArrayList<String>()
        var ownP95 = 0.0
        var ownSnapsPerMin = 0.0
        var otherP95 = 0.0
        var otherJumpsPerMin = 0.0
        var remoteCrashesPerMin = 0.0; var hostCrashesPerMin = 0.0
        var eventsOk = true; var resultsOk = true; var kbps = 0.0
        /** Riders killed by a wake their own screen wasn't showing yet, per minute. */
        var unseenPerMin = 0.0
    }

    private val json = Json { ignoreUnknownKeys = true }

    private fun segDist(px: Double, pz: Double, ax: Double, az: Double, bx: Double, bz: Double): Double {
        val dx = bx - ax; val dz = bz - az; val l = dx * dx + dz * dz
        val u = if (l < 1e-9) 0.0 else (((px - ax) * dx + (pz - az) * dz) / l).coerceIn(0.0, 1.0)
        return hypot(px - ax - dx * u, pz - az - dz * u)
    }

    private fun pct(v: List<Double>, p: Double): Double = if (v.isEmpty()) 0.0 else v.sorted()[((v.size - 1) * p).toInt()]

    /** Plays one match of [mode] on [map] with two remote riders on [p], for up to [maxSeconds]. */
    fun play(mode: Mode, map: String, p: Profile, maxSeconds: Double, seed: Int = 1, riders: Int = 2, bots: Int = 5, dm: Boolean = false, teams: Boolean = false): Report {
        val chassis = listOf("dart", "glaive", "trike", "skiff")
        val humans = listOf("h") + (1..riders).map { "p$it" }
        val slots = humans.mapIndexed { i, id -> PlayerSlot(id, id.uppercase(), Design.DEFAULT.with("chassis", chassis[i % 4]), team = if (teams) 1 + i % 2 else 0) } +
            (0 until bots).map {
                PlayerSlot(
                    "b$it", "Bot$it", Design.DEFAULT.with("chassis", chassis[(it + 3) % 4]), isBot = true, skill = 0.7,
                    team = if (teams) 2 - it % 2 else 0,
                )
            }
        val cfg = MatchConfig(mode, map, slots, seed = seed.toLong(), laps = 2, target = 2, dm = dm, teams = teams, introSeconds = 0.0)
        val g = Game(cfg)
        val feed = SnapshotFeed(g)
        val hostDriver = Driver("h", seed * 7)
        val remotes = humans.drop(1).mapIndexed { i, id -> Remote(id, Link(p, Random(seed * 31 + i)), Link(p, Random(seed * 17 + i)), Driver(id, seed * 13 + i)) }
        // every rider builds their copy from the start message, as the app does
        val start = json.parseToJsonElement(Codec.config(cfg).toString()).jsonObject
        for (r in remotes) { r.world = ClientWorld(Codec.config(start), r.id); r.world.rtt = 2 * p.ms / 1000 }
        val hostEvents = ArrayList<GameEvent>()
        // where every cycle really was, for judging what clients draw
        val truth = HashMap<String, ArrayDeque<DoubleArray>>()
        val ownTruth = HashMap<String, ArrayList<DoubleArray>>()
        var hostCrashes = 0; val remoteCrashes = HashMap<String, Int>(); var unseen = 0
        val dt = Physics.TICK
        var t = 0.0; var tick = 0
        var flush = 6
        while ((g.phase != Phase.MATCH_END || flush-- > 0) && t < maxSeconds) {
            // host: controls in from the riders, then a tick
            for (r in remotes) for (m in r.up.receive(t)) {
                val o = json.parseToJsonElement(m).jsonObject; val inp = Input(); Codec.input(o, inp)
                val c = g.cycle(r.id)!!; if (Codec.inputSince(o) >= c.inSince) c.input.set(inp)
                feed.got(r.id, o["got"].toString().toInt()); val since = Codec.inputSince(o); if (since > c.inSince) { c.inSince = since; c.inAt = g.t }
            }
            val hc = g.cycle("h")!!
            hostDriver.drive(g, View(hc.x, hc.z, hc.h, hc.v, hc.y, hc.air, hc.alive, hc.si), hc.stats)
            hc.input.set(hostDriver.inp)
            g.step(dt); tick++
            val evs = g.drainEvents()
            hostEvents += evs; feed.add(evs)

            for (e in evs) if (e is GameEvent.Shatter && g.phase == Phase.PLAY) {
                if (e.id == "h") hostCrashes++ else if (e.id.startsWith("p")) remoteCrashes.merge(e.id, 1, Int::plus)
                // killed by a wake: was that wake on the rider's own screen when it happened?
                val rr = remotes.firstOrNull { it.id == e.id }
                if (rr != null && e.by != null && g.cycle(e.by) != null) {
                    // a wake drawn there, or (head-on) the other cycle itself
                    val near = rr.world.cycles.any { c -> c.segs.any { gg -> segDist(e.x, e.z, gg.ax, gg.az, gg.bx, gg.bz) < 2.5 } } ||
                        rr.world.get(e.by)?.let { k -> hypot(k.rx - e.x, k.rz - e.z) < 6 } == true
                    if (!near) {
                        unseen++
                        if (System.getProperty("holotrace.netdebug") != null) println("UNSEEN ${e.id} by ${e.by} t=%.2f".format(t))
                    }
                }
                if (System.getProperty("holotrace.netdebug") != null && e.id.startsWith("p")) {
                    val hcx = g.cycle(e.id)!!; val cw = remotes.first { it.id == e.id }.world.get(e.id)!!
                    println("CRASH ${e.id} by ${e.by} t=%.1f host si=${hcx.si} v=%.1f y=%.2f air=${hcx.air} | client sees x,z off by %.1f air=${cw.air}".format(
                        t, hcx.v, hcx.y - hcx.groundY, hypot(cw.rx - e.x, cw.rz - e.z),
                    ))
                }
            }
            if (g.tick % 3 == 0) {
                for (r in remotes) r.down.send(t, feed.next(r.id).toString())
            }
            for (c in g.cycles) truth.getOrPut(c.id) { ArrayDeque() }.apply { addLast(doubleArrayOf(t, c.x, c.z)); while (size > 120) removeFirst() }
            for (r in remotes) g.cycle(r.id)!!.let { c -> ownTruth.getOrPut(r.id) { ArrayList() } += doubleArrayOf(t, c.x, c.z, if (c.alive) 1.0 else 0.0) }
            // riders: snapshots in, a prediction tick with their controls, controls out
            for (r in remotes) {
                val w = r.world
                for (m in r.down.receive(t)) w.applySnapshot(json.parseToJsonElement(m).jsonObject, t).forEach { e ->
                    r.events += e
                    if (e is GameEvent.Respawn) r.respawned[e.id] = t
                    if (e is GameEvent.Round) { r.prevOther.clear(); r.prevOwn = null }
                }
                w.alpha = 1.0
                w.prepareRender(t)
                val me = w.get(r.id)!!
                r.driver.drive(w, View(me.rx, me.rz, me.rh, me.v, me.ry, me.air, me.alive, me.si.let { if (it < 0) 0 else it }), me.stats)
                w.predict(dt, r.driver.inp)
                w.prepareRender(t)
                r.sendT += dt
                val inp = r.driver.inp
                if (r.sendT > 1 / 30.0) { r.up.send(t, Codec.input(inp, w.inputT, cfg.seed, w.tick).toString()); r.sendT = 0.0 }
                // what this rider sees, against the truth
                if (w.phase == Phase.PLAY && g.phase == Phase.PLAY) {
                    val host = g.cycle(r.id)!!
                    if (me.alive && host.alive) {
                        r.ownSeen += doubleArrayOf(t, me.rx, me.rz)
                        val pv = r.prevOwn
                        if (pv != null && hypot(me.rx - pv[0], me.rz - pv[1]) > me.v * dt + 2.5) {
                            r.ownJumps++
                            if (System.getProperty("holotrace.netdebug") != null && r.ownJumps < 12) {
                                val recent = r.events.takeLast(30).filter { e ->
                                    (e is GameEvent.Shatter && e.id == r.id) || (e is GameEvent.Respawn && e.id == r.id) || (e is GameEvent.Glance && e.id == r.id)
                                }
                                println("OWNSNAP ${r.id} t=%.2f d=%.1f v=%.1f err=%.1f recent=${recent.map { it::class.simpleName + "@" }}".format(
                                    t, hypot(me.rx - pv[0], me.rz - pv[1]), me.v, hypot(me.rx - host.x, me.rz - host.z),
                                ))
                            }
                        }
                        r.prevOwn = doubleArrayOf(me.rx, me.rz)
                    } else r.prevOwn = null
                    for (c in w.cycles) {
                        if (c.id == r.id || !c.alive) { r.prevOther.remove(c.id); continue }
                        // others are drawn a little in the past: compare with where the host had them then
                        val at = w.shownHostTime(t)
                        r.delays += t - at
                        val hist = truth[c.id] ?: continue
                        val s = hist.minByOrNull { abs(it[0] - at) } ?: continue
                        if (abs(s[0] - at) < 0.05 && g.cycle(c.id)!!.alive) r.otherErr += hypot(c.rx - s[1], c.rz - s[2])
                        val pv = r.prevOther[c.id]
                        val fresh = t - (r.respawned[c.id] ?: -9.0) < w.interpDelay + 0.1
                        if (pv != null && !fresh && hypot(c.rx - pv[0], c.rz - pv[1]) > c.v * dt + 2.5) {
                            r.otherJumps++
                            if (System.getProperty("holotrace.netdebug") != null && r.otherJumps < 25) {
                                val recent = r.events.takeLast(40).filter { e -> (e is GameEvent.Shatter && e.id == c.id) || (e is GameEvent.Respawn && e.id == c.id) }
                                println("JUMP ${r.id} sees ${c.id} t=%.2f d=%.1f v=%.1f host alive=${g.cycle(c.id)!!.alive} recent=$recent".format(
                                    t, hypot(c.rx - pv[0], c.rz - pv[1]), c.v,
                                ))
                            }
                        }
                        // stutter: a frame where it moves well under or over what its speed should give
                        if (pv != null && !fresh && c.v > 8) { r.frames++; val step = hypot(c.rx - pv[0], c.rz - pv[1]) / (c.v * dt); if (step < 0.6 || step > 1.5) r.uneven++ }
                        r.prevOther[c.id] = doubleArrayOf(c.rx, c.rz)
                    }
                }
            }
            t += dt
        }
        // let the last messages arrive
        val end = t + 2
        while (t < end) { for (r in remotes) for (m in r.down.receive(t)) r.events += r.world.applySnapshot(json.parseToJsonElement(m).jsonObject, t); t += dt }

        // your own cycle runs ahead of the host by the time your controls take to get there: judge it
        // against where the host had you once they arrived
        for (r in remotes) {
            val h = ownTruth.getValue(r.id); var k = 0
            for (o in r.ownSeen) {
                val at = o[0] + p.ms / 1000
                while (k < h.size - 1 && h[k + 1][0] <= at) k++
                if (abs(h[k][0] - at) < 0.03 && h[k][3] > 0) r.ownErr += hypot(o[1] - h[k][1], o[2] - h[k][2])
            }
        }
        val rep = Report("${mode.name.lowercase()} $map" + (if (dm) " dm" else "") + (if (teams) " teams" else "") + (if (riders != 2) " ${riders + 1}p" else ""), p)
        val mins = maxOf(g.t, 1.0) / 60
        val own = remotes.flatMap { it.ownErr }; val other = remotes.flatMap { it.otherErr }
        rep.ownP95 = pct(own, 0.95); rep.ownSnapsPerMin = remotes.sumOf { it.ownJumps } / remotes.size / mins
        rep.otherP95 = pct(other, 0.95); rep.otherJumpsPerMin = remotes.sumOf { it.otherJumps } / remotes.size / mins
        rep.unseenPerMin = unseen.toDouble() / remotes.size / mins
        rep.hostCrashesPerMin = hostCrashes / mins; rep.remoteCrashesPerMin = remoteCrashes.values.sum().toDouble() / remotes.size / mins
        rep.kbps = remotes.sumOf { it.down.bytes } / remotes.size / g.t / 1000 * 8
        val upKbps = remotes.sumOf { it.up.bytes } / remotes.size / g.t / 1000 * 8
        // every shatter, lap and finish the host had must have reached each rider
        fun key(e: GameEvent) = when (e) {
            is GameEvent.Shatter -> "sh:${e.id}"
            is GameEvent.Lap -> "lap:${e.id}:${e.lap}"
            is GameEvent.Finish -> "fin:${e.id}"
            is GameEvent.RoundEnd -> "re:${e.winnerId}"
            is GameEvent.MatchEnd -> "end"; else -> null
        }
        val want = hostEvents.mapNotNull { key(it) }.groupingBy { it }.eachCount()
        for (r in remotes) {
            val got = r.events.mapNotNull { key(it) }.groupingBy { it }.eachCount()
            if (got != want) { rep.eventsOk = false; rep.lines += "  ${r.id}: events differ: missing ${want.keys - got.keys}, extra ${got.keys - want.keys}" }
            val end = r.events.filterIsInstance<GameEvent.MatchEnd>().lastOrNull()
            val hostEnd = hostEvents.filterIsInstance<GameEvent.MatchEnd>().lastOrNull()
            if (hostEnd != null && end?.standings != hostEnd.standings) { rep.resultsOk = false; rep.lines += "  ${r.id}: results differ" }
        }
        val shownMs = remotes.flatMap { it.delays }.average() * 1000
        rep.lines.add(0, "%-22s %-8s own p95 %5.2f m, snaps %4.1f/min | others p95 %5.2f m, jumps %4.1f/min, uneven %4.1f%%, shown %3.0f ms behind | crashes/min remote %4.2f host %4.2f unseen %4.2f | snaps %d | down %4.0f kbit/s up %3.0f | events %s results %s".format(
            rep.mode, p.name, rep.ownP95, rep.ownSnapsPerMin, rep.otherP95, rep.otherJumpsPerMin, 100.0 * remotes.sumOf { it.uneven } / remotes.sumOf { it.frames }.coerceAtLeast(1), shownMs, rep.remoteCrashesPerMin,
            rep.hostCrashesPerMin, rep.unseenPerMin, remotes.sumOf { it.driver.snaps }, rep.kbps, upKbps,
            if (rep.eventsOk) "ok" else "BAD", if (rep.resultsOk) "ok" else "BAD"))
        return rep
    }

    private val profiles = listOf(
        Profile("LAN", 3.0, 2.0), Profile("Wi-Fi", 25.0, 8.0), Profile("Mobile", 60.0, 25.0, 0.04, 120.0, loss = 0.06),
        Profile("Hotspot", 50.0, 20.0, 0.02, 100.0, loss = 0.03, nap = 100.0), Profile("Bad", 150.0, 60.0, 0.03, 400.0, loss = 0.1),
    )
    private val matches = listOf("sunfall", "meridian", "glasswater", "lattice", "updraft").map { Mode.RACE to it } +
        Arenas.ALL.map { Mode.ARENA to it.id }

    /** -Pholotrace.net=1 for everything, =arena or =race for one mode, or a map name for that map on LAN. */
    @Test fun everyConnectionAndMode() {
        val only = System.getProperty("holotrace.net") ?: return
        if (only == "dm") {
            for (p in profiles.drop(if (System.getProperty("holotrace.netbad") != null) 4 else 0)) play(Mode.ARENA, "basin", p, 300.0, dm = true).lines.forEach(::println)
            return
        }
        val list = when (only) {
            "1" -> matches
            "arena" -> matches.filter { it.first == Mode.ARENA }
            "race" -> matches.filter { it.first == Mode.RACE }
            else -> matches.filter { it.second == only }
        }
        val profs = if (only == "1" || only == "arena" || only == "race") profiles else profiles.take(1)
        for ((m, map) in list) for (p in profs) play(m, map, p, 300.0).lines.forEach(::println)
        if (only == "1" || only == "arena") {
            // the other ways an arena match is played: free-for-all respawns, teams, a full lobby of people
            for (p in profiles) {
                play(Mode.ARENA, "basin", p, 300.0, dm = true).lines.forEach(::println)
                play(Mode.ARENA, "hive", p, 300.0, teams = true, seed = 2).lines.forEach(::println)
                play(Mode.ARENA, "citadel", p, 300.0, riders = 7, bots = 0, seed = 3).lines.forEach(::println)
            }
        }
    }

    @Test fun mobileConnectionBasics() {
        for (conn in profiles.slice(2..3)) for ((m, map) in listOf(Mode.RACE to "sunfall", Mode.ARENA to "basin")) {
            val r = play(m, map, conn, 240.0)
            r.lines.forEach(::println)
            assertTrue("$map: events went missing", r.eventsOk)
            assertTrue("$map: results differ", r.resultsOk)
            assertTrue("$map: own cycle too far from the host's (p95 ${r.ownP95})", r.ownP95 < 6.0)
            assertTrue("$map: other riders drawn too far off (p95 ${r.otherP95})", r.otherP95 < 4.0)
            assertTrue("$map on ${conn.name}: other riders jump about (${r.otherJumpsPerMin} a minute)", r.otherJumpsPerMin < 2)
        }
    }
}
