package stream.streammux.tv.look

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Check
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.tv.material3.Icon
import androidx.tv.material3.Text
import com.nuvio.tv.R

/** What an episode's still carries: how much of it was watched, and nothing else, so the picture is seen whole. */
@Composable
internal fun BoxScope.StillMarks(played: Float?, watched: Boolean, unavailable: String?) {
    if (played == null && !watched && unavailable == null) return
    Box(Modifier.matchParentSize().drawBehind {
        drawRect(Brush.verticalGradient(.62f to Color.Transparent, 1f to Color.Black.copy(alpha = .55f)))
    })
    if (watched) Icon(
        Icons.Rounded.Check, stringResource(R.string.episodes_cd_watched),
        Modifier.align(Alignment.BottomEnd).padding(8.dp).size(15.dp), Tone.Info
    ) else if (played != null) Bar(played, Modifier.align(Alignment.BottomStart).padding(9.dp).fillMaxWidth())
    unavailable?.let { Badge(it, Modifier.align(Alignment.TopEnd).padding(8.dp)) }
}

/** A thin white line of progress. */
@Composable
internal fun Bar(played: Float, modifier: Modifier = Modifier) = Box(modifier.height(3.dp).drawBehind {
    val round = CornerRadius(size.height / 2)
    drawRoundRect(Color.White.copy(alpha = .28f), cornerRadius = round)
    drawRoundRect(Color.White.copy(alpha = .92f), size = Size((size.width * played.coerceIn(0f, 1f)).coerceAtLeast(size.height), size.height), cornerRadius = round)
})

/** The episode's words stand under its still, on the page; the title brightens with the focus. */
@Composable
internal fun EpisodeWords(code: String, title: String, overview: String, facts: List<String>, focused: Boolean, modifier: Modifier = Modifier) =
    Column(modifier.padding(top = 11.dp).padding(horizontal = 2.dp)) {
        Text(code, style = Type.style(9.5f, 12f, FontWeight.SemiBold), color = Tone.Row, maxLines = 1)
        Text(
            title, Modifier.padding(top = 1.dp), style = Type.style(12.5f, 17f, FontWeight.SemiBold),
            color = if (focused) Tone.Title else Tone.Control, maxLines = 1, overflow = TextOverflow.Ellipsis
        )
        if (overview.isNotEmpty()) Text(
            overview, Modifier.padding(top = 2.dp), style = Type.style(10.5f, 14f, FontWeight.Normal), color = Tone.Row,
            maxLines = 3, overflow = TextOverflow.Ellipsis
        )
        if (facts.isNotEmpty()) Text(
            facts.joinToString(" · "), Modifier.padding(top = 5.dp), style = Type.style(10f, 13f, FontWeight.Medium), color = Tone.Label, maxLines = 1
        )
    }
