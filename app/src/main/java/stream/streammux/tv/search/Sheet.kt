package stream.streammux.tv.search

import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.min
import androidx.tv.material3.Text
import coil3.SingletonImageLoader
import coil3.request.ImageRequest
import coil3.request.allowHardware
import coil3.toBitmap
import com.nuvio.tv.R
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import stream.streammux.tv.look.Art
import stream.streammux.tv.look.Badge
import stream.streammux.tv.look.Tone
import stream.streammux.tv.look.Type
import stream.streammux.tv.look.hoursAndMinutes
import stream.streammux.tv.look.sinks
import stream.streammux.tv.look.trimmed

private val LogoWidth = 190.dp
private val LogoHeight = 95.dp

/** All about the title under the remote, in the place of the letters: on the page itself, with nothing drawn behind it. */
@Composable
internal fun Sheet(title: Title, modifier: Modifier = Modifier) = Column(modifier) {
    Lettering(title)
    Spacer(Modifier.height(20.dp))
    val about = listOfNotNull(
        title.year.takeIf(String::isNotEmpty),
        hoursAndMinutes(title.minutes),
        title.seasons.takeIf { it > 0 }?.let { pluralStringResource(R.plurals.smx_seasons, it, it) }
    ).joinToString(" · ")
    val line = Type.style(12.5f, 17.5f, FontWeight.SemiBold)
    if (about.isNotEmpty()) Text(about, style = line, color = Tone.Info, maxLines = 1)
    if (title.genres.isNotEmpty()) Text(title.genres.take(2).joinToString(" · "), style = line, color = Tone.Info, maxLines = 1, overflow = TextOverflow.Ellipsis)
    if (title.dubbed) Badge(stringResource(R.string.smx_dubbed), Modifier.graphicsLayer { translationY = 11.dp.toPx() }, large = true)
    if (title.synopsis.isNotBlank()) {
        Spacer(Modifier.height(if (title.dubbed) 26.dp else 14.dp))
        Text(title.synopsis, Modifier.fillMaxWidth(), style = Type.style(13.5f, 20f, FontWeight.Normal), color = Tone.Synopsis, maxLines = 9, overflow = TextOverflow.Ellipsis)
    }
    if (title.cast.isNotEmpty()) {
        Spacer(Modifier.height(17.dp))
        val names = title.cast.take(3).joinToString(", ")
        val with = stringResource(R.string.smx_with, names)
        val from = with.indexOf(names)
        Text(
            buildAnnotatedString {
                append(with)
                addStyle(SpanStyle(color = Color.White.copy(alpha = .85f), fontWeight = FontWeight.Medium), from, from + names.length)
            },
            style = Type.style(11.5f, 16.7f, FontWeight.Normal), color = Tone.Row, maxLines = 3, overflow = TextOverflow.Ellipsis
        )
    }
}

/** The title's own letters at the top of the sheet, as high as they are; its name where it has none. */
@Composable
private fun Lettering(title: Title) {
    val context = LocalContext.current
    val density = LocalDensity.current
    var art by remember(title.logo) { mutableStateOf<Art?>(null) }
    var spelled by remember(title.logo, title.brief) { mutableStateOf(title.logo == null && !title.brief) }
    LaunchedEffect(title.logo, title.brief) {
        if (title.logo == null) {
            // The whole sheet may still bring one.
            if (title.brief) { kotlinx.coroutines.delay(900); spelled = true }
            return@LaunchedEffect
        }
        art = withTimeoutOrNull(2_500) {
            val size = with(density) { LogoWidth.roundToPx() to LogoHeight.roundToPx() }
            SingletonImageLoader.get(context).execute(ImageRequest.Builder(context).data(title.logo).size(size.first, size.second).allowHardware(false).build())
                .image?.toBitmap()?.let { withContext(Dispatchers.Default) { trimmed(it).let { cut -> Art(cut.asImageBitmap(), sinks(cut)) } } }
        }
        spelled = art == null
    }
    val lettering = art
    when {
        lettering != null -> {
            val shape = lettering.image.width / lettering.image.height.toFloat()
            // A wide name takes the width, a tall one the height, and a small file is not blown up into fog.
            val width = min(LogoWidth, LogoHeight * shape)
            Image(
                lettering.image, title.name, Modifier.size(width, width / shape), Alignment.TopStart, ContentScale.Fit,
                colorFilter = if (lettering.sinks) ColorFilter.tint(Color.White) else null
            )
        }
        spelled -> Text(title.name, Modifier.fillMaxWidth(), style = Type.style(if (title.name.length > 26) 21f else 26f, if (title.name.length > 26) 25f else 30f, FontWeight.Bold), color = Tone.Title, maxLines = 4, overflow = TextOverflow.Ellipsis)
        else -> Box(Modifier.size(LogoWidth, 58.dp))
    }
}
