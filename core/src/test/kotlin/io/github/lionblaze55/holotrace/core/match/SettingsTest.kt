/* Settings left over from older versions still load, falling back to today's defaults. */
package io.github.lionblaze55.holotrace.core.match

import org.junit.Assert.assertEquals
import org.junit.Test

class SettingsTest {
    private fun load(settings: String) = SaveData.fromJson("""{"v":6,"settings":{$settings}}""").settings

    @Test fun removedControlsFallBackToTheJoystick() {
        val s = load(""""control":"buttons","speed":"throttle","music":0.2""")
        assertEquals("stick", s.control); assertEquals("the rest is kept", 0.2, s.music, 0.0)
    }

    @Test fun theMasterVolumeIsFullUnlessSet() {
        assertEquals("a save from before it existed", 1.0, load(""""music":0.2""").volume, 0.0)
        assertEquals(0.35, load(""""volume":0.35""").volume, 0.0)
    }

    @Test fun aChosenStyleIsKept() { for (c in listOf("stick", "drag", "tilt")) assertEquals(c, load(""""control":"$c"""").control) }
}
