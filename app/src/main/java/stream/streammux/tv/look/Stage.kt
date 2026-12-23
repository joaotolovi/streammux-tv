package stream.streammux.tv.look

import android.graphics.Bitmap
import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.ChevronRight
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.tv.material3.Text
import coil3.SingletonImageLoader
import coil3.request.ImageRequest
import coil3.request.allowHardware
import coil3.toBitmap
import com.nuvio.tv.R
import com.nuvio.tv.domain.model.Meta
import com.nuvio.tv.domain.model.MetaPreview
import com.nuvio.tv.ui.util.localizedContentType
import com.nuvio.tv.ui.util.localizedGenreLabel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

/** What the first title of the home answers to. */
class StageActions(
    val play: (MetaPreview) -> Unit,
    val details: (MetaPreview) -> Unit,
    val library: (MetaPreview) -> Unit,
    val inLibrary: (MetaPreview) -> Boolean,
    /** The whole sheet of a title whose card came without a synopsis or a picture. */
    val meta: suspend (id: String, type: String, source: String?) -> Meta?
)

/** The words and buttons of the title that fills the home. The picture itself is drawn behind the page, by [Backdrop]. */
@Composable
internal fun Stage(
    items: List<MetaPreview>, start: Int, actions: StageActions, focusRequester: FocusRequester?,
    onShown: (MetaPreview) -> Unit, onFocus: (MetaPreview) -> Unit, visible: () -> Boolean, modifier: Modifier = Modifier
) {
    if (items.isEmpty()) return
    var at by remember { mutableIntStateOf(start.coerceIn(items.indices)) }
    if (at > items.lastIndex) at = 0
    var focused by remember { mutableStateOf(false) }
    var elapsed by remember { mutableIntStateOf(0) }
    var resumed by remember { mutableStateOf(false) }
    val shown by rememberUpdatedState(onShown)
    val focus by rememberUpdatedState(onFocus)
    val seen by rememberUpdatedState(visible)
    LifecycleResumeEffect(Unit) { resumed = true; onPauseOrDispose { resumed = false } }
    LaunchedEffect(at, items) { shown(items[at]) }
    LaunchedEffect(at, focused) { if (focused) focus(items[at]) }
    // The dot fills in steps of one dp: a dozen small draws while a title is up instead of sixty a second.
    LaunchedEffect(at, items.size, resumed) {
        elapsed = 0
        if (items.size < 2 || !resumed) return@LaunchedEffect
        while (elapsed < DOT_STEPS) { delay(TITLE_MS / DOT_STEPS); if (seen()) elapsed++ }
        at = (at + 1) % items.size
    }

    Box(modifier.fillMaxWidth().height(StageHeight).onFocusChanged { focused = it.hasFocus }) {
        Column(Modifier.align(Alignment.BottomStart).padding(start = Gauge.Margin, bottom = StageFoot)) {
            Crossfade(items[at], animationSpec = tween(450), label = "stage") { StageWords(it) }
            Spacer(Modifier.height(17.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
                val item = items[at]
                val saved = actions.inLibrary(item)
                PlayPill(
                    stringResource(R.string.hero_play), { actions.play(item) },
                    // Exactly on the margin: were it further left than the cards, "left" on a first card would come here and not open the menu.
                    if (focusRequester != null) Modifier.focusRequester(focusRequester) else Modifier
                )
                RoundButton(
                    if (saved) Icons.Rounded.Check else Icons.Rounded.Add,
                    stringResource(if (saved) R.string.hero_remove_from_library else R.string.hero_add_to_library), { actions.library(item) }
                )
                RoundButton(Icons.Outlined.Info, stringResource(R.string.cw_action_go_to_details), { actions.details(item) })
                if (items.size > 1) RoundButton(
                    Icons.Rounded.ChevronRight, stringResource(R.string.smx_next_title), { at = (at + 1) % items.size },
                    Modifier.offset(x = (-4).dp), disc = false, glyph = 24.dp
                )
            }
        }
        if (items.size > 1) Dots(items.size, at, { elapsed / DOT_STEPS.toFloat() }, Modifier.align(Alignment.BottomCenter).offset(y = DotsBelow))
    }
}

@Composable
private fun StageWords(item: MetaPreview) {
    val context = LocalContext.current
    val line = remember(item) {
        (listOf(localizedContentType(context, item.apiType)) + item.genres.take(2).map { localizedGenreLabel(context, it) })
            .filter(String::isNotBlank).joinToString(" · ")
    }
    Column {
        TitleArt(item.logo, item.name)
        Spacer(Modifier.height(10.dp))
        GenreLine(line, item.ageRating)
        item.description?.takeIf(String::isNotBlank)?.let {
            Spacer(Modifier.height(8.dp))
            Text(it, Modifier.width(300.dp), style = Type.body, color = Tone.Body, maxLines = 3, overflow = TextOverflow.Ellipsis)
        }
    }
}

/**
 * The title's own lettering, standing on the line below it whatever its height, or its name set large. Lettering drawn
 * for a light poster is black or a deep red and would sink in the shade, so that one is set in white.
 */
@Composable
internal fun TitleArt(logo: String?, name: String, modifier: Modifier = Modifier) = Lettering(logo, name, DpSize(212.dp, 64.dp), modifier) {
    Text(
        name, modifier.width(380.dp), style = Type.style(34f, 38f, FontWeight.Bold), color = Tone.Title,
        maxLines = 2, overflow = TextOverflow.Ellipsis
    )
}

@Composable
internal fun Lettering(logo: String?, name: String, room: DpSize, modifier: Modifier = Modifier, spelled: @Composable () -> Unit) {
    val context = LocalContext.current
    var failed by remember(logo) { mutableStateOf(logo.isNullOrBlank()) }
    var art by remember(logo) { mutableStateOf<Art?>(null) }
    val pixels = with(LocalDensity.current) { room.width.roundToPx() to room.height.roundToPx() }
    LaunchedEffect(logo) {
        if (failed) return@LaunchedEffect
        val image = SingletonImageLoader.get(context).execute(
            ImageRequest.Builder(context).data(logo).size(pixels.first, pixels.second).allowHardware(false).build()
        ).image?.toBitmap()
        if (image == null) failed = true
        else art = withContext(Dispatchers.Default) { trimmed(image).let { Art(it.asImageBitmap(), sinks(it)) } }
    }
    if (failed) spelled() else Box(modifier.size(room)) {
        art?.let {
            Image(
                it.image, name, Modifier.fillMaxSize(), Alignment.BottomStart, ContentScale.Fit,
                colorFilter = if (it.sinks) ColorFilter.tint(Color.White) else null
            )
        }
    }
}

private class Art(val image: ImageBitmap, val sinks: Boolean)

/** Many files carry an empty border, which would push the letters off the margin and away from the line below. */
private fun trimmed(art: Bitmap): Bitmap {
    val w = art.width; val h = art.height
    val all = IntArray(w * h).also { art.getPixels(it, 0, w, 0, 0, w, h) }
    fun inked(x: Int, y: Int) = all[y * w + x] ushr 24 > 24
    val top = (0 until h).firstOrNull { y -> (0 until w).any { inked(it, y) } } ?: return art
    val bottom = (h - 1 downTo top).first { y -> (0 until w).any { inked(it, y) } }
    val left = (0 until w).first { x -> (top..bottom).any { inked(x, it) } }
    val right = (w - 1 downTo left).first { x -> (top..bottom).any { inked(x, it) } }
    return Bitmap.createBitmap(art, left, top, right - left + 1, bottom - top + 1)
}

/** True for dark letters with nothing bright beside them. A filled plate stays as it is: in white it would be a blank box. */
private fun sinks(art: Bitmap): Boolean {
    var inked = 0; var dark = 0; var bright = 0; var seen = 0
    val step = maxOf(1, art.width / 96)
    for (y in 0 until art.height step step) for (x in 0 until art.width step step) {
        seen++
        val c = art.getPixel(x, y)
        if (c ushr 24 < 128) continue
        inked++
        fun light(v: Int) = (v / 255f).let { it * it }
        val l = .2126f * light(c shr 16 and 255) + .7152f * light(c shr 8 and 255) + .0722f * light(c and 255)
        if (l < .16f) dark++ else if (l > .45f) bright++
    }
    return inked > 0 && inked < seen * .72f && dark > inked * .7f && bright < inked * .08f
}

/** Our mark, white like the words, then what the title is, then its age rating in a box. */
@Composable
internal fun GenreLine(text: String, ageRating: String?, modifier: Modifier = Modifier) =
    Row(modifier, Arrangement.spacedBy(6.dp), Alignment.CenterVertically) {
        Image(painterResource(R.drawable.smx_mark), null, Modifier.height(14.dp), colorFilter = ColorFilter.tint(Tone.Title))
        Text(text, style = Type.genres, color = Tone.Title, maxLines = 1)
        ageRating?.takeIf(String::isNotBlank)?.let { Badge(it) }
    }

/** Seven dots at most, the ones at a cut end shrinking; the one on the screen fills as its time runs. */
@Composable
private fun Dots(count: Int, at: Int, filled: () -> Float, modifier: Modifier) {
    val slots = minOf(count, MOST_DOTS)
    val first = (at - slots / 2).coerceIn(0, count - slots)
    Box(
        modifier.size(width = (DOT_PITCH * (slots - 1) + DOT_LONG + 16f).dp, height = 13.dp).glass(PillShape).drawBehind {
            var x = 8.dp.toPx()
            val dim = Color.White.copy(alpha = .27f)
            for (i in first until first + slots) {
                val edge = (i == first && first > 0) || (i == first + slots - 1 && first + slots < count)
                val high = (if (edge) 2.4f else 4.2f).dp.toPx()
                val long = if (i == at) DOT_LONG.dp.toPx() else high
                val top = (size.height - high) / 2
                val round = CornerRadius(high / 2)
                drawRoundRect(dim, Offset(x, top), Size(long, high), round)
                if (i == at) drawRoundRect(Color.White, Offset(x, top), Size(high + (long - high) * filled(), high), round)
                x += (if (i == at) DOT_LONG + DOT_PITCH - 4.2f else DOT_PITCH).dp.toPx()
            }
        }
    )
}

private val StageHeight = 408.dp
private val StageFoot = 21.dp
private val DotsBelow = 31.dp

/** Where the row of buttons sits on the page at rest; the list keeps it there while one of them has the focus. */
internal val StageButtonsTop = StageHeight - StageFoot - Gauge.Control

private const val TITLE_MS = 12_000L
private const val DOT_STEPS = 10
private const val MOST_DOTS = 9
private const val DOT_LONG = 14.2f
private const val DOT_PITCH = 10.5f
