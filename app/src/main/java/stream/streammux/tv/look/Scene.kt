package stream.streammux.tv.look

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapShader
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Shader
import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.painter.BitmapPainter
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.IntSize
import coil3.SingletonImageLoader
import coil3.compose.asPainter
import coil3.request.ImageRequest
import coil3.request.allowHardware
import coil3.request.allowRgb565
import coil3.size.Precision
import coil3.toBitmap
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.withContext

/** A picture ready to stand behind text, with what is laid over it while the words stand low on the page, or high. */
internal class Scene(val url: String, val picture: Painter, val low: ImageBitmap, val high: ImageBitmap)

/**
 * The scenes lately shown and those of the cards beside the focus, made before they are asked for. A scene once begun is
 * finished even when the focus has moved on, so that coming back to it does not start the download over.
 */
internal object Scenes {
    private const val KEPT = 4
    private val work = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val kept = object : LinkedHashMap<String, Deferred<Scene?>>(KEPT * 2, .75f, true) {
        override fun removeEldestEntry(eldest: Map.Entry<String, Deferred<Scene?>>) = size > KEPT
    }

    @Synchronized
    fun of(context: Context, url: String): Deferred<Scene?> = kept.getOrPut(url) {
        val app = context.applicationContext
        work.async { runCatching { make(app, url) }.getOrNull().also { if (it == null) forget(url) } }
    }

    @Synchronized
    private fun forget(url: String) { kept.remove(url) }

    @Synchronized
    fun clear() = kept.clear()

    private suspend fun make(context: Context, url: String): Scene? {
        val screen = context.resources.displayMetrics
        suspend fun load(from: String) = SingletonImageLoader.get(context).execute(
            ImageRequest.Builder(context).data(from).allowRgb565(false).size(screen.widthPixels, screen.heightPixels).build()
        ).image
        val sharp = sharpest(url)
        val picture = load(sharp) ?: (if (sharp != url) load(url) else null) ?: return null
        // After the picture and not beside it: by now the file is on the disk and is not downloaded twice.
        val soft = stampOf(context, url)?.let(::softened)
        return Scene(url, picture.asPainter(context), veil(soft, Words.Low), veil(soft, Words.High))
    }
}

/** The scene of [url] once every part of it is loaded; the one before stays until then, so nothing ever flashes. "" is no scene. */
@Composable
internal fun rememberScene(url: String?): Scene? {
    val context = LocalContext.current
    var scene by remember { mutableStateOf<Scene?>(null) }
    LaunchedEffect(url) {
        if (url == "") scene = null
        if (url.isNullOrBlank() || url == scene?.url) return@LaunchedEffect
        Scenes.of(context, url).await()?.let { scene = it }
    }
    // The player needs the memory more.
    DisposableEffect(Unit) { onDispose { Scenes.clear() } }
    return scene
}

private val SmallBackdrop = Regex("(?<=image\\.tmdb\\.org/t/p/)w(780|1280)(?=/)")

/** The address of a backdrop as wide as the screen: the catalogs name one of 1280 points, which a television has to stretch. */
internal fun sharpest(url: String): String = SmallBackdrop.replace(url, "w1920_and_h1080_bestv2")

/** Asks for a backdrop at its best: as wide as the screen, and in all its colours, or the skies would show bands. */
internal fun ImageRequest.Builder.backdrop(url: String?) = data(url?.let(::sharpest)).allowRgb565(false)

/** The same picture decoded at the size of a stamp: an out of focus copy that costs nothing to draw, and little to measure. */
private suspend fun stampOf(context: Context, url: String): Bitmap? = SingletonImageLoader.get(context).execute(
    ImageRequest.Builder(context).data(sharpest(url)).size(STAMP_WIDTH, STAMP_HEIGHT).precision(Precision.EXACT)
        .allowHardware(false).memoryCacheKey("$url#stamp").build()
).image?.toBitmap()

/** The shade of a picture that something else draws. */
@Composable
internal fun rememberVeil(url: String?): Veil {
    val context = LocalContext.current
    var veil by remember(url) { mutableStateOf(Veil(null, .4f, .3f)) }
    LaunchedEffect(url) {
        if (!url.isNullOrBlank()) stampOf(context, url)?.let {
            veil = withContext(Dispatchers.Default) { Veil(it.painted(), shadeFor(it), shadeFor(it, .72f, .98f, .74f, .92f)) }
        }
    }
    return veil
}

internal class Veil(val haze: Painter?, val left: Float, val right: Float)

/** What a page that scrolled away from its picture stands on: the picture's colours, far out of focus and dimmed. */
@Composable
internal fun Haze(veil: Veil, shown: () -> Float) {
    val haze = veil.haze ?: return
    Image(
        haze, null, Modifier.fillMaxSize().graphicsLayer { alpha = shown() }
            .drawWithContent { drawContent(); drawRect(Color.Black.copy(alpha = .68f)) },
        contentScale = ContentScale.Crop
    )
}

private fun Bitmap.painted() = BitmapPainter(softened(this).asImageBitmap(), filterQuality = FilterQuality.High)

/** Three box blurs, which together are as good as a round one: without them the stamp's pixels show when it fills the page. */
private fun softened(stamp: Bitmap): Bitmap {
    val w = stamp.width; val h = stamp.height
    var from = IntArray(w * h).also { stamp.getPixels(it, 0, w, 0, 0, w, h) }
    fun pass(count: Int, length: Int, at: (line: Int, i: Int) -> Int) {
        val to = IntArray(from.size)
        for (line in 0 until count) for (i in 0 until length) {
            var r = 0; var g = 0; var b = 0
            for (d in -SOFT..SOFT) {
                val c = from[at(line, (i + d).coerceIn(0, length - 1))]
                r += c shr 16 and 255; g += c shr 8 and 255; b += c and 255
            }
            val n = 2 * SOFT + 1
            to[at(line, i)] = (255 shl 24) or (r / n shl 16) or (g / n shl 8) or (b / n)
        }
        from = to
    }
    repeat(3) { pass(h, w) { y, x -> y * w + x }; pass(w, h) { x, y -> y * w + x } }
    return Bitmap.createBitmap(from, w, h, Bitmap.Config.ARGB_8888)
}

/**
 * How dark the text corner must get for the description, the faintest text, to keep a contrast of 4.5 to 1. A night
 * scene is left almost alone and a snow field is shaded a lot, which is why one gradient never suits both.
 */
private fun shadeFor(stamp: Bitmap, left: Float = 0f, right: Float = .42f, top: Float = .45f, bottom: Float = .90f): Float {
    val corner = ArrayList<Float>()
    for (y in (stamp.height * top).toInt() until (stamp.height * bottom).toInt()) for (x in (stamp.width * left).toInt() until (stamp.width * right).toInt()) {
        val c = stamp.getPixel(x, y)
        corner += .2126f * (c shr 16 and 255) / 255f + .7152f * (c shr 8 and 255) / 255f + .0722f * (c and 255) / 255f
    }
    if (corner.isEmpty()) return .4f
    corner.sort()
    // The bright end of the corner decides, not its average: a lamp behind a word is what makes it unreadable.
    val bright = corner[corner.size * 85 / 100]
    return if (bright <= READABLE) LEAST_SHADE else (1f - READABLE / bright).pow(.9f).coerceIn(LEAST_SHADE, MOST_SHADE)
}

/**
 * The picture that fills the page, out of focus and darkened behind the words only, so its right side stays as sharp
 * and bright as it was shot. On the way down to the rows ([open] going to 0) it draws back into the upper right corner,
 * out of the way of the words and nearly whole, and the lower half turns nearly black for the posters.
 */
@Composable
internal fun Backdrop(url: String?, open: () -> Float, modifier: Modifier = Modifier) {
    val scene = rememberScene(url)
    Crossfade(scene, modifier.fillMaxSize(), tween(320), label = "backdrop") { shown ->
        if (shown == null) return@Crossfade
        Spacer(Modifier.fillMaxSize().drawBehind {
            val at = open()
            // One picture, already in memory, only drawn smaller.
            val part = Words.High.part + (1f - Words.High.part) * at
            val room = Size(size.width * part, size.height * part)
            val own = shown.picture.intrinsicSize
            val scale = maxOf(room.width / own.width, room.height / own.height)
            clipRect(left = size.width - room.width, bottom = room.height) {
                translate(left = size.width - (room.width + own.width * scale) / 2) { with(shown.picture) { draw(own * scale) } }
            }
            val whole = IntSize(size.width.roundToInt(), size.height.roundToInt())
            if (at > 0f) drawImage(shown.low, dstSize = whole, alpha = at)
            if (at < 1f) drawImage(shown.high, dstSize = whole, alpha = 1f - at)
        })
    }
}

/** Drawn with the picture, with no layer of its own. */
internal fun Modifier.shade(strength: Float): Modifier = drawWithCache {
    val brushes = shadeBrushes(size, strength)
    onDrawWithContent { drawContent(); brushes.forEach { drawRect(it) } }
}

internal fun shadeBrushes(size: Size, strength: Float, credits: Float = 0f): List<Brush> = listOfNotNull(
    if (credits > LEAST_SHADE) Brush.radialGradient(
        0f to Color.Black.copy(alpha = credits), .5f to Color.Black.copy(alpha = credits * .6f), 1f to Color.Transparent,
        center = Offset(size.width * .86f, size.height * .86f), radius = (size.width * .24f).coerceAtLeast(1f)
    ) else null,
    Brush.radialGradient(
        0f to Color.Black.copy(alpha = strength), .45f to Color.Black.copy(alpha = strength * .82f),
        .75f to Color.Black.copy(alpha = strength * .36f), 1f to Color.Transparent,
        center = Offset(size.width * .10f, size.height * .68f), radius = (size.width * .52f).coerceAtLeast(1f)
    ),
    Brush.verticalGradient(
        .34f to Color.Transparent, .5f to Color.Black.copy(alpha = .09f), .65f to Color.Black.copy(alpha = .25f),
        .8f to Color.Black.copy(alpha = .47f), .93f to Color.Black.copy(alpha = .69f), 1f to Color.Black.copy(alpha = .78f)
    )
)

/**
 * Where the words stand, in fractions of the page, and how dark the page gets towards its foot. The shade comes in from
 * the whole left side, all of it until [full] and none from [gone] on: any shape of its own would show on a bright picture.
 * The picture takes [part] of the page, from the upper right corner.
 */
private enum class Words(val part: Float, val full: Float, val gone: Float, val left: Float, val top: Float, val right: Float, val bottom: Float, vararg val foot: Pair<Float, Float>) {
    Low(1f, .22f, .84f, .08f, .32f, .42f, .74f, .34f to 0f, .5f to .09f, .65f to .25f, .8f to .47f, .93f to .69f, 1f to .78f),
    High(.70f, .30f, .84f, .08f, .13f, .48f, .48f, .30f to 0f, .44f to .34f, .56f to .62f, .70f to .90f, 1f to .95f);

    fun footAt(v: Float): Float {
        val next = foot.indexOfFirst { it.first >= v }
        if (next <= 0) return if (next == 0) foot[0].second else foot.last().second
        val (a, from) = foot[next - 1]; val (b, to) = foot[next]
        return from + (to - from) * (v - a) / (b - a)
    }
}

/** The blurred stamp laid out on the page the way the picture itself is, and mirrored where the picture ends. */
private fun overThePage(soft: Bitmap, part: Float): Bitmap {
    val page = Bitmap.createBitmap(VEIL_WIDTH, VEIL_HEIGHT, Bitmap.Config.ARGB_8888)
    val w = VEIL_WIDTH * part; val h = VEIL_HEIGHT * part
    val scale = maxOf(w / soft.width, h / soft.height)
    val at = Matrix().apply { setScale(scale, scale); postTranslate(VEIL_WIDTH - (w + soft.width * scale) / 2, 0f) }
    val tiles = BitmapShader(soft, Shader.TileMode.MIRROR, Shader.TileMode.MIRROR).apply { setLocalMatrix(at) }
    android.graphics.Canvas(page).drawPaint(Paint(Paint.FILTER_BITMAP_FLAG).apply { shader = tiles })
    return page
}

/**
 * The blur and the shade of one place of the words in a single small picture. Both are worked out here once, off the
 * main thread: on the screen they cost the TV one stretched picture and not a blur on every frame.
 */
private fun veil(soft: Bitmap?, words: Words): ImageBitmap {
    val w = VEIL_WIDTH; val h = VEIL_HEIGHT
    val colors = IntArray(w * h)
    soft?.let { overThePage(it, words.part) }?.getPixels(colors, 0, w, 0, 0, w, h)
    val dark = if (soft == null) .6f else behindWords(colors, words)
    for (y in 0 until h) {
        val v = (y + .5f) / h
        val foot = words.footAt(v)
        // Lighter above the words, where there is nothing to read.
        val height = .55f + .45f * eased(v / (words.top + .1f))
        // A picture smaller than the page melts into its own blur before its edges, which are never seen.
        val under = if (words.part < 1f) eased((v - FADE_FROM) / (FADE_TO - FADE_FROM)) else 0f
        for (x in 0 until w) {
            val u = (x + .5f) / w
            val side = 1f - eased((u - words.full) / (words.gone - words.full))
            val blur = when {
                words.part < 1f -> 1f - eased((u - (1f - words.part)) / FADE_WIDTH) * (1f - under)
                soft == null -> 0f
                else -> maxOf(side, (foot * 1.2f).coerceAtMost(1f))
            }
            val light = (1f - dark * side * height) * (1f - foot)
            val alpha = 1f - (1f - blur) * light
            val c = colors[y * w + x]
            val k = if (alpha > 0f) blur * light / alpha else 0f
            colors[y * w + x] = ((alpha * 255f).roundToInt() shl 24) or (((c shr 16 and 255) * k).roundToInt() shl 16) or
                (((c shr 8 and 255) * k).roundToInt() shl 8) or ((c and 255) * k).roundToInt()
        }
    }
    return Bitmap.createBitmap(colors, w, h, Bitmap.Config.ARGB_8888).asImageBitmap()
}

/** From 0 to 1 with no visible beginning or end. */
private fun eased(t: Float): Float = t.coerceIn(0f, 1f).let { it * it * it * (it * (6f * it - 15f) + 10f) }

/** Dark enough for the brightest patch behind the words, once it is out of focus. */
private fun behindWords(page: IntArray, words: Words): Float {
    val lights = ArrayList<Float>()
    for (y in (VEIL_HEIGHT * words.top).toInt() until (VEIL_HEIGHT * words.bottom).toInt() step 2)
        for (x in (VEIL_WIDTH * words.left).toInt() until (VEIL_WIDTH * words.right).toInt() step 2) {
            val c = page[y * VEIL_WIDTH + x]
            lights += .2126f * (c shr 16 and 255) / 255f + .7152f * (c shr 8 and 255) / 255f + .0722f * (c and 255) / 255f
        }
    lights.sort()
    return (1f - QUIET / lights[lights.size * 92 / 100].coerceAtLeast(.01f)).coerceIn(.25f, .86f)
}

private const val VEIL_WIDTH = 320
private const val VEIL_HEIGHT = 180
private const val FADE_WIDTH = .30f
private const val FADE_FROM = .36f
private const val FADE_TO = .68f
private const val QUIET = .21f
private const val STAMP_WIDTH = 96
private const val STAMP_HEIGHT = 54
private const val SOFT = 3
private const val READABLE = .26f
private const val LEAST_SHADE = .12f
private const val MOST_SHADE = .72f
