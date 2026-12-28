package stream.streammux.tv.search

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.VolumeUp
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.Outline
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import androidx.tv.material3.Icon
import androidx.tv.material3.Text
import coil3.compose.AsyncImage
import coil3.request.ImageRequest
import coil3.request.crossfade
import com.nuvio.tv.R
import com.nuvio.tv.data.trailer.TrailerPlaybackSource
import com.nuvio.tv.ui.components.TrailerPlayer
import kotlin.math.max
import stream.streammux.tv.look.Type

internal val CoverWidth = 139.5.dp
internal val CoverHeight = 209.dp
internal val CoverGap = 20.dp
/** A grown cover takes the width of the whole row. */
internal val GrownWidth = 618.dp
internal val GrownHeight = 347.5.dp
private val Rounding = 10.dp
private val GrownRounding = 14.dp
private val Blank = Color(0xFF161618)

/** Always on its way and never past it, and it may be turned around halfway: a critically damped spring of speed [w]. */
internal fun <T> glide(w: Float) = spring<T>(dampingRatio = 1f, stiffness = w * w)

private fun mix(a: Float, b: Float, t: Float) = a + (b - a) * t
internal fun smooth(from: Float, to: Float, at: Float): Float = ((at - from) / (to - from)).coerceIn(0f, 1f).let { it * it * (3 - 2 * it) }

/** What the grown cover shows of itself, for the page around it. */
internal class Growth {
    /** 0 a cover among the others, 1 the wide picture. Read it while drawing only. */
    val value = Animatable(0f)
    /** The cover that is grown, or on its way back; -1 when none is. */
    var at by mutableIntStateOf(-1)
}

/**
 * Four covers in a row, the row of the one under the remote always in the same place. When [grown], that one takes the
 * width of the row: its neighbours make way, the rows below slide down into the dark, and its trailer comes on.
 */
@Composable
internal fun Covers(
    shown: Shown, board: Board, dim: Boolean, top: Dp, growth: Growth, grown: Boolean, trailer: TrailerPlaybackSource?,
    onVisible: (String) -> Unit, onEnded: () -> Unit, modifier: Modifier = Modifier
) {
    val focused = if (board.zone == Zone.COVERS) board.cover else -1
    val row = board.cover / Board.COLUMNS
    val density = LocalDensity.current
    val step = with(density) { (CoverHeight + CoverGap).toPx() }
    val scroll = remember { Animatable(row * step) }
    LaunchedEffect(row, shown.wish) {
        val to = row * step
        // Over a long way there is nothing to see passing by.
        if (kotlin.math.abs(scroll.value - to) > 3 * step) scroll.snapTo(to + step * if (to < scroll.value) 1 else -1)
        scroll.animateTo(to, glide(11f))
    }
    LaunchedEffect(grown, focused) {
        if (grown && focused >= 0) {
            growth.at = focused
            growth.value.animateTo(1f, glide(7.5f))
        } else if (growth.at >= 0) {
            growth.value.animateTo(0f, glide(13f))
            growth.at = -1
        }
    }
    // The covers of another choice come in together, a breath later than the old ones leave.
    val come = remember { Animatable(0f) }
    LaunchedEffect(shown.wish) { come.snapTo(0f); come.animateTo(1f, tween(320)) }
    val fresh by animateFloatAsState(if (dim) .35f else 1f, tween(220), label = "old covers")
    val y by animateDpAsState(top, glide(12f), label = "top of the covers")

    Box(modifier.offset { androidx.compose.ui.unit.IntOffset(0, y.roundToPx()) }.graphicsLayer {
        compositingStrategy = CompositingStrategy.ModulateAlpha
        alpha = come.value * fresh
        translationY = (1f - come.value) * 10.dp.toPx()
    }) {
        val from = ((row - 2) * Board.COLUMNS).coerceAtLeast(0)
        val until = ((row + 4) * Board.COLUMNS).coerceAtMost(shown.titles.size)
        for (i in from until until) key(shown.wish, shown.titles[i].key) {
            Cover(shown.titles[i], i, i == focused, growth, scroll.asState(), Modifier.zIndex(if (i == focused) 2f else 1f))
        }
        val at = growth.at
        shown.titles.getOrNull(at)?.let { title -> key(title.key) { GrownCover(title, at, growth, scroll.asState(), grown, trailer, onVisible, onEnded, Modifier.zIndex(3f)) } }
    }
}

private fun cellX(column: Int, density: Density) = with(density) { column * (CoverWidth + CoverGap).toPx() }

@Composable
private fun Cover(title: Title, index: Int, focused: Boolean, growth: Growth, scroll: State<Float>, modifier: Modifier) {
    val column = index % Board.COLUMNS
    val row = index / Board.COLUMNS
    val focus = animateFloatAsState(if (focused) 1f else 0f, glide(16f), label = "focus")
    val shape = remember { RoundedCornerShape(Rounding) }
    Box(
        modifier.size(CoverWidth, CoverHeight).graphicsLayer {
            val x = cellX(column, this)
            val y = row * (CoverHeight + CoverGap).toPx() - scroll.value
            var dx = 0f
            var dy = 0f
            var seen = smooth(-size.height * .75f, -size.height * .05f, y + 1f)
            val grow = growth.value.value.coerceIn(0f, 1f)
            val at = growth.at
            if (at == index) { if (grow > 0f) seen = 0f } else if (at >= 0 && grow > 0f) {
                val itsRow = at / Board.COLUMNS
                val itsColumn = at % Board.COLUMNS
                if (row == itsRow) {
                    // Pushed aside by exactly as much as the other one grows.
                    val itsX = cellX(itsColumn, this)
                    dx = if (column > itsColumn) 1.12f * (mix(itsX + size.width, GrownWidth.toPx(), grow) - itsX - size.width) else 1.12f * (mix(itsX, 0f, grow) - itsX)
                    // Gone before it reaches the words on the left.
                    seen *= (1f - smooth(.15f, .95f, grow)) * smooth(-24.dp.toPx(), 0f, x + dx + 1f)
                } else if (row > itsRow) {
                    dy = grow * (GrownHeight - CoverHeight).toPx()
                    seen *= 1f - .62f * grow
                }
            }
            translationX = x + dx
            translationY = y + dy
            val scale = 1f + .07f * focus.value
            scaleX = scale
            scaleY = scale
            alpha = seen
            shadowElevation = 18.dp.toPx() * focus.value
            this.shape = shape
            clip = true
        }.background(Blank)
    ) {
        Poster(title, Modifier.fillMaxSize())
        Box(Modifier.fillMaxSize().graphicsLayer { alpha = focus.value }.border(1.dp, Color.White.copy(alpha = .34f), shape))
    }
}

@Composable
private fun Poster(title: Title, modifier: Modifier) {
    val context = LocalContext.current
    val density = LocalDensity.current
    val request = remember(title.poster) {
        ImageRequest.Builder(context).data(title.poster).crossfade(160)
            .size(with(density) { CoverWidth.roundToPx() }, with(density) { CoverHeight.roundToPx() }).build()
    }
    AsyncImage(request, title.name, modifier, contentScale = ContentScale.Crop)
}

internal fun widePicture(context: android.content.Context, density: Density, url: String?) =
    ImageRequest.Builder(context).data(url).size(with(density) { GrownWidth.roundToPx() }, with(density) { GrownHeight.roundToPx() }).build()

/** A rounded window at [rect] of whatever it is laid on. */
private data class WindowShape(val rect: Rect, val radius: Float) : Shape {
    override fun createOutline(size: Size, layoutDirection: LayoutDirection, density: Density) = Outline.Rounded(RoundRect(rect, CornerRadius(radius)))
}

/**
 * The cover that grows. Its window goes from the place of the poster to the whole row; what is inside always fills the
 * window, so that nothing is ever stretched, and the poster gives way to the wide picture on the way.
 */
@Composable
private fun GrownCover(
    title: Title, index: Int, growth: Growth, scroll: State<Float>, open: Boolean, found: TrailerPlaybackSource?,
    onVisible: (String) -> Unit, onEnded: () -> Unit, modifier: Modifier
) {
    val context = LocalContext.current
    val density = LocalDensity.current
    val column = index % Board.COLUMNS
    val row = index / Board.COLUMNS
    fun window(): Rect = with(density) {
        val x = growth.value.value.coerceIn(0f, 1f)
        val focus = 1f + .07f * (1f - x)
        val w = CoverWidth.toPx() * focus
        val h = CoverHeight.toPx() * focus
        val left = cellX(column, this) - (w - CoverWidth.toPx()) / 2
        val top = row * (CoverHeight + CoverGap).toPx() - scroll.value - (h - CoverHeight.toPx()) / 2
        val l = mix(left, 0f, x)
        val t = mix(top, 0f, x)
        Rect(Offset(l, t), Size(mix(w, GrownWidth.toPx(), x), mix(h, GrownHeight.toPx(), x)))
    }
    fun radius() = with(density) { mix(Rounding.toPx() * 1.07f, GrownRounding.toPx(), growth.value.value.coerceIn(0f, 1f)) }

    val wide by remember { derivedStateOf { growth.value.value > .965f } }
    // It is let go as the remote moves on, but stays in the picture until that has faded.
    var trailer by remember { mutableStateOf(found) }
    if (found != null && found != trailer) trailer = found
    val now = trailer
    var playing by remember(now?.videoUrl) { mutableStateOf(false) }
    val video = animateFloatAsState(if (open && wide && playing) 1f else 0f, tween(if (open) 600 else 130), label = "trailer")
    val onScreen by remember { derivedStateOf { video.value > .01f } }
    LaunchedEffect(open && wide && playing) { if (open && wide && playing) now?.let { onVisible(it.videoUrl) } }
    // A picture that stands for long moves a little closer.
    val drift = remember { Animatable(0f) }
    LaunchedEffect(open) { if (open) drift.animateTo(1f, tween(12_000, easing = LinearEasing)) }

    Box(
        modifier.size(GrownWidth, GrownHeight).graphicsLayer {
            shape = WindowShape(window(), radius())
            shadowElevation = 24.dp.toPx()
            clip = true
        }.background(Blank)
    ) {
        AsyncImage(
            remember(title.wide) { widePicture(context, density, title.wide) }, null,
            Modifier.fillMaxSize().graphicsLayer {
                val at = window()
                val x = growth.value.value.coerceIn(0f, 1f)
                translationX = at.center.x - size.width / 2
                translationY = at.center.y - size.height / 2
                scaleX = max(at.width / size.width, at.height / size.height) * (1.1f - .1f * x + .08f * drift.value)
                scaleY = scaleX
            },
            contentScale = ContentScale.Crop
        )
        Box(Modifier.size(CoverWidth, CoverHeight).graphicsLayer {
            val at = window()
            translationX = at.center.x - size.width / 2
            translationY = at.center.y - size.height / 2
            scaleX = max(at.width / size.width, at.height / size.height)
            scaleY = scaleX
            alpha = 1f - smooth(.04f, .5f, growth.value.value)
        }) { Poster(title, Modifier.fillMaxSize()) }
        if (now != null && (open || onScreen)) Box(Modifier.fillMaxSize().graphicsLayer {
            val at = window()
            translationX = at.center.x - size.width / 2
            translationY = at.center.y - size.height / 2
            scaleX = max(at.width / size.width, at.height / size.height)
            scaleY = scaleX
            alpha = video.value
        }) {
            TrailerPlayer(
                trailerUrl = now.videoUrl, trailerAudioUrl = now.audioUrl, isPlaying = true, muted = true,
                onEnded = onEnded, onError = { playing = false }, onFirstFrameRendered = { playing = true },
                cropToFill = true, autoCropLetterbox = true, modifier = Modifier.fillMaxSize(),
                enter = androidx.compose.animation.EnterTransition.None, exit = androidx.compose.animation.ExitTransition.None
            )
        }
        Box(Modifier.fillMaxSize().drawBehind {
            val at = window()
            drawRoundRect(Color.White, at.topLeft, at.size, CornerRadius(radius()), Stroke(2.dp.toPx()), alpha = .34f - .25f * growth.value.value.coerceIn(0f, 1f))
        })
        TrailerWord(open && wide && playing, Modifier.align(Alignment.BottomStart).padding(start = 17.dp, bottom = 14.dp))
    }
}

/** What is playing, told once: the word leaves by itself. */
@Composable
private fun TrailerWord(on: Boolean, modifier: Modifier) {
    val seen = remember { Animatable(0f) }
    LaunchedEffect(on) {
        if (!on) return@LaunchedEffect seen.snapTo(0f)
        seen.animateTo(1f, tween(500))
        kotlinx.coroutines.delay(3_000)
        seen.animateTo(0f, tween(700))
    }
    Row(modifier.graphicsLayer { alpha = seen.value }, Arrangement.spacedBy(6.dp), Alignment.CenterVertically) {
        Icon(Icons.AutoMirrored.Rounded.VolumeUp, null, Modifier.size(14.dp), Color.White)
        Text(stringResource(R.string.detail_tab_trailer), style = Type.style(12f, 15f, FontWeight.SemiBold), color = Color.White)
    }
}

/** Where the covers will be, before the first ones came. */
@Composable
internal fun BlankCovers(top: Dp, modifier: Modifier = Modifier) = Box(modifier.offset(y = top)) {
    for (i in 0 until 2 * Board.COLUMNS) Box(
        Modifier.offset((CoverWidth + CoverGap) * (i % Board.COLUMNS), (CoverHeight + CoverGap) * (i / Board.COLUMNS))
            .size(CoverWidth, CoverHeight).clip(RoundedCornerShape(Rounding)).background(Blank)
    )
}
