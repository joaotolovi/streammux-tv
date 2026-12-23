package stream.streammux.tv.live

import android.text.format.DateFormat
import android.view.KeyEvent
import android.view.ViewGroup
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.media3.ui.PlayerView
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import coil3.compose.AsyncImage
import coil3.request.ImageRequest
import com.nuvio.tv.R
import com.nuvio.tv.ui.theme.NuvioTheme
import com.nuvio.tv.ui.theme.accentBrush
import java.util.Date

// The look of these pieces and the guide's grid come from Nuvio Arc's live TV branch.

internal val ItemShape = RoundedCornerShape(12.dp)
internal val CellShape = RoundedCornerShape(8.dp)

@Composable
internal fun Modifier.liveFocus(focused: Boolean, shape: Shape): Modifier = when {
    focused -> border(2.dp, NuvioTheme.colors.FocusRing, shape)
    else -> this
}

internal fun isSelect(key: Int) =
    key == KeyEvent.KEYCODE_DPAD_CENTER || key == KeyEvent.KEYCODE_ENTER || key == KeyEvent.KEYCODE_NUMPAD_ENTER

@Composable
internal fun rememberClock(): (Long) -> String {
    val context = LocalContext.current
    val format = remember(context) { DateFormat.getTimeFormat(context) }
    return remember(format) { { seconds -> format.format(Date(seconds * 1000)) } }
}

@Composable
internal fun ChannelLogo(channel: LiveChannel, modifier: Modifier) {
    var failed by remember(channel.logo) { mutableStateOf(channel.logo.isEmpty()) }
    val context = LocalContext.current
    Box(modifier.clip(CellShape).background(NuvioTheme.colors.TextPrimary.copy(alpha = .07f)), contentAlignment = Alignment.Center) {
        if (failed) {
            Text(monogram(channel.name), style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.SemiBold,
                color = NuvioTheme.colors.TextSecondary, maxLines = 1)
        } else {
            val request = remember(channel.logo) { ImageRequest.Builder(context).data(channel.logo).size(192, 108).build() }
            AsyncImage(request, null, Modifier.fillMaxSize().padding(4.dp), contentScale = ContentScale.Fit, onError = { failed = true })
        }
    }
}

internal fun monogram(name: String): String =
    name.split(' ', '-', '.').filter { it.firstOrNull()?.isLetterOrDigit() == true }.take(2).joinToString("") { it.first().uppercase() }.ifEmpty { "TV" }

@Composable
internal fun ProgressLine(fraction: Float, modifier: Modifier) {
    Box(modifier.height(4.dp).clip(RoundedCornerShape(2.dp)).background(NuvioTheme.colors.TextPrimary.copy(alpha = .14f))) {
        Box(Modifier.fillMaxWidth(fraction).fillMaxHeight().background(NuvioTheme.palette.accentBrush()))
    }
}

@Composable
internal fun LiveTag(modifier: Modifier = Modifier) {
    Row(modifier.clip(RoundedCornerShape(6.dp)).background(Color.Black.copy(alpha = .55f)).padding(horizontal = 7.dp, vertical = 2.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(5.dp)) {
        Box(Modifier.size(6.dp).clip(CircleShape).background(NuvioTheme.colors.Error))
        Text(stringResource(R.string.smx_tv_live), style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.SemiBold, color = Color.White, maxLines = 1)
    }
}

/** The same surface in the corner and in full screen: growing it does not interrupt the picture. */
@Composable
internal fun LiveVideo(player: LivePlayer, modifier: Modifier) {
    AndroidView(
        factory = { context ->
            PlayerView(context).apply {
                useController = false
                isFocusable = false
                descendantFocusability = ViewGroup.FOCUS_BLOCK_DESCENDANTS
                setShutterBackgroundColor(android.graphics.Color.BLACK)
                keepScreenOn = true
            }
        },
        update = { it.player = player.player },
        onRelease = { it.player = null },
        modifier = modifier
    )
}
