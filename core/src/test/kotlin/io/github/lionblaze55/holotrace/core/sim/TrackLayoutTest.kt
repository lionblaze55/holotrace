/*
 * Checks every track's layout: the road never runs into another stretch of itself at the same
 * height, corners are never so tight that the road folds over on its inside, slopes are never
 * steep enough to look like a wall, the start line is on level road, and every blockade leaves a
 * way past. With -Pholotrace.trackdump=<folder> it also writes each track out as JSON
 * for plotting.
 */
package io.github.lionblaze55.holotrace.core.sim

import io.github.lionblaze55.holotrace.core.data.Tracks
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.min

class TrackLayoutTest {
    @Test fun roadNeverMeetsItself() {
        for (d in Tracks.ALL) {
            val t = Track(d); val s = t.s; val n = t.n
            for (i in 0 until n step 3) for (j in 0 until n step 3) {
                val along = min(abs(i - j), n - abs(i - j)) * t.step
                if (along < 150) continue
                val a = s[i]; val b = s[j]
                val apart = hypot(a.x - b.x, a.z - b.z)
                assertTrue("${d.id}: road at ${i * t.step} m runs into itself at ${j * t.step} m (${"%.0f".format(apart)} m apart, ${"%.1f".format(abs(a.y - b.y))} m up)",
                    apart > a.hw + b.hw + 8 || abs(a.y - b.y) > 10)
            }
        }
    }

    @Test fun cornersNeverFoldTheRoad() {
        for (d in Tracks.ALL) {
            val t = Track(d)
            for (q in t.s) assertTrue("${d.id}: at ${q.d} m the corner (radius ${"%.0f".format(1 / abs(q.curv))} m) is tighter than the road is wide", abs(q.curv) * (q.hw + 2) < 1)
        }
    }

    @Test fun slopesNeverLookLikeAWall() {
        for (d in Tracks.ALL) {
            val t = Track(d); val n = t.n
            for (i in 0 until n) {
                val slope = (t.s[(i + 1) % n].y - t.s[(i - 1 + n) % n].y) / (2 * t.step)
                assertTrue("${d.id}: the road is ${"%.0f".format(slope * 100)}% steep at ${i * t.step} m", abs(slope) < 0.21)
            }
        }
    }

    /** The grid, the line and the road just past it are level, so you can see where you're going at the start and the finish. */
    @Test fun theStartLineIsLevel() {
        for (d in Tracks.ALL) {
            val t = Track(d); val n = t.n
            for (m in -40..20 step 2) {
                val up = t.s[((m / 2) + n) % n].y - t.s[0].y
                assertTrue("${d.id}: the road is ${"%.1f".format(up)} m off the line's height at $m m from it", abs(up) < 0.4)
            }
        }
    }

    @Test fun blockadesLeaveAWayPast() {
        val missing = Tracks.ALL.map { Track(it) }.filter { it.blocks.size != it.def.blocks.size }
            .map { t -> "${t.def.id}: placed ${t.blocks.map { it.i * 2 }} of ${t.def.blocks.size}; gaps at ${t.gaps.map { it.i0 * 2 }}, pads ${t.pads.map { it.i * 2 }}" }
        assertTrue("blockades too near a gap, pad, wall or the start:\n" + missing.joinToString("\n"), missing.isEmpty())
        for (d in Tracks.ALL) {
            val t = Track(d)
            for (b in t.blocks) { val hw = t.s[b.i].hw; assertTrue("${d.id}: blockade at ${b.i * t.step} m leaves ${"%.1f".format(2 * hw - b.w)} m", 2 * hw - b.w >= 6.0) }
        }
    }

    @Test fun aDump() {
        val dir = System.getProperty("holotrace.trackdump") ?: return
        File(dir).mkdirs()
        for (d in Tracks.ALL) {
            val t = Track(d)
            val sb = StringBuilder("{\"id\":\"${d.id}\",\"name\":\"${d.name}\",\"len\":${t.len},\"st\":[")
            sb.append(t.s.joinToString(",") { "[%.1f,%.1f,%.1f,%.1f,%.4f,%d]".format(it.x, it.z, it.y, it.hw, it.curv, if (it.gap) 1 else 0) })
            sb.append("],\"blocks\":[").append(t.blocks.joinToString(",") { "[${it.i},%.2f,%.2f,${if (it.tall) 1 else 0}]".format(it.lat, it.w) })
            sb.append("],\"tunnels\":[").append(t.tunnels.joinToString(",") { "[${it.i0},${it.n}]" })
            sb.append("],\"pads\":[").append(t.pads.joinToString(",") { "[${it.i},\"${it.kind}\"]" }).append("]}")
            File(dir, "${d.id}.json").writeText(sb.toString())
        }
    }
}
