package stream.streammux.tv.look

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.tv.material3.Icon
import androidx.tv.material3.Text

/**
 * What lies over the picture of a title to continue: its own lettering on the left and, along the bottom, how far it
 * got and what is left. [note] says what stands there instead when nothing was played yet ("New episode").
 */
@Composable
internal fun UpNextOverlay(card: BoxScope, name: String, logo: String?, episode: String?, note: String?, played: Float?, left: String?) = with(card) {
    Box(Modifier.fillMaxSize().drawWithCache {
        val floor = Brush.verticalGradient(.30f to Color.Transparent, .68f to Color.Black.copy(alpha = .38f), 1f to Color.Black.copy(alpha = .74f))
        onDrawBehind { drawRect(floor) }
    })
    Column(Modifier.align(Alignment.BottomStart).padding(horizontal = 10.dp, vertical = 8.dp), Arrangement.spacedBy(6.dp)) {
        CardLettering(name, logo)
        Row(Modifier.fillMaxWidth().height(12.dp), Arrangement.spacedBy(5.dp), Alignment.CenterVertically) {
            if (played != null) {
                Icon(Icons.Rounded.PlayArrow, null, Modifier.size(11.dp), Tone.Title)
                Box(Modifier.width(34.dp).height(3.dp).drawBehind {
                    val round = CornerRadius(size.height / 2)
                    drawRoundRect(Color.White.copy(alpha = .32f), cornerRadius = round)
                    drawRoundRect(Color.White, size = Size((size.width * played).coerceAtLeast(size.height), size.height), cornerRadius = round)
                })
            }
            listOfNotNull(episode, if (played != null) left else note).joinToString(" · ").takeIf(String::isNotEmpty)?.let {
                Text(it, style = Type.style(9f, 12f, FontWeight.SemiBold), color = Tone.Info, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
    }
}

@Composable
private fun CardLettering(name: String, logo: String?) = Lettering(logo, name, DpSize(92.dp, 28.dp)) {
    Text(name, style = Type.style(11.5f, 14f, FontWeight.Bold), color = Tone.Title, maxLines = 1, overflow = TextOverflow.Ellipsis)
}
