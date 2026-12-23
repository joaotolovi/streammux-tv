package stream.streammux.tv.look

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.tv.material3.Icon
import androidx.tv.material3.Text

/** The time played walks under the bar with the cursor, and what is left stays at its end. */
@Composable
internal fun PlayerTimes(played: String, left: String, at: Float, paused: Boolean) {
    val style = Type.style(11f, 14f, FontWeight.SemiBold).copy(fontFeatureSettings = "tnum")
    Layout(
        content = {
            Text(played, style = style, color = Tone.Info, maxLines = 1)
            Icon(Icons.Rounded.Pause, null, Modifier.size(12.dp), if (paused) Tone.Info else Color.Transparent)
            Text(left, style = style, color = Tone.Info, maxLines = 1)
        },
        modifier = Modifier.fillMaxWidth().padding(top = 6.dp)
    ) { parts, room ->
        val (time, glyph, rest) = parts.map { it.measure(room.copy(minWidth = 0, minHeight = 0)) }
        val height = maxOf(time.height, glyph.height, rest.height)
        val gap = 4.dp.roundToPx()
        layout(room.maxWidth, height) {
            val last = (room.maxWidth - rest.width - glyph.width - time.width - gap * 5).coerceAtLeast(0)
            val x = (room.maxWidth * at - time.width / 2f).toInt().coerceIn(0, last)
            time.place(x, (height - time.height) / 2)
            glyph.place(x + time.width + gap, (height - glyph.height) / 2)
            rest.place(room.maxWidth - rest.width, (height - rest.height) / 2)
        }
    }
}

/** Where the bar shows while seeking with the controls closed: on the very line it has when they are open, over a shade of its own. */
internal object SeekBarPlace {
    private val shade = Brush.verticalGradient(0f to Color.Transparent, .45f to Color.Black.copy(alpha = .36f), 1f to Color.Black.copy(alpha = .62f))
    fun Modifier.seekBar() = background(shade).padding(start = 40.dp, end = 40.dp, top = 72.dp, bottom = 74.dp)
}
