/*
 * Holotrace's look for menus: the colours and type of the game's HUD. Deep navy panels, a cyan
 * edge, an orange corner, bold italic capitals for headings.
 */
package io.github.lionblaze55.holotrace.ui

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp

object Holo {
    val bg = Color(0xFF030814)
    val panel = Color(0xE0040C18)
    val panel2 = Color(0xD60A1A2E)
    val line = Color(0x4750E1FF)
    val line2 = Color(0x14FFFFFF)
    val text = Color(0xFFEEF6FF)
    val dim = Color(0xFF8EA4BC)
    val cyan = Color(0xFF31D8FF)
    val orange = Color(0xFFFF7A1A)
    val gold = Color(0xFFFFD24A)
    val good = Color(0xFF5EFFC1)
    val bad = Color(0xFFFF4D63)

    val heading = TextStyle(fontWeight = FontWeight.ExtraBold, fontStyle = FontStyle.Italic, letterSpacing = 1.2.sp, color = text)
    val label = TextStyle(fontWeight = FontWeight.ExtraBold, fontSize = 12.sp, letterSpacing = 2.4.sp, color = cyan)
    val body = TextStyle(fontSize = 14.sp, color = text)
    val hint = TextStyle(fontSize = 12.5.sp, color = dim, lineHeight = 18.sp)
}

@Composable
fun HoloTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = darkColorScheme(
            primary = Holo.cyan, secondary = Holo.orange, background = Holo.bg, surface = Holo.panel, onPrimary = Color(0xFF04101C),
            onSurface = Holo.text, onBackground = Holo.text,
        ),
        content = content,
    )
}
