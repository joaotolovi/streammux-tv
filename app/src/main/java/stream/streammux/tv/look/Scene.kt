package stream.streammux.tv.look

import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.ExperimentalCoroutinesApi
import androidx.compose.ui.draw.drawWithCache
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
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Size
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
import androidx.compose.ui.unit.IntOffset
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
    fun of(context: Context, url: String): Deferred<Scene?> {
        val app = context.applicationContext
        val straight = Looks.straightHome(app).value
        val key = "$straight $url"
        return kept.getOrPut(key) {
            work.async { runCatching { make(app, url, straight) }.getOrNull().also { if (it == null) forget(key) } }
        }
    }

    @Synchronized
    private fun forget(key: String) { kept.remove(key) }

    @Synchronized
    fun clear() = kept.clear()

    private suspend fun make(context: Context, url: String, straight: Boolean): Scene? {
        val screen = context.resources.displayMetrics
        suspend fun load(from: String) = SingletonImageLoader.get(context).execute(
            ImageRequest.Builder(context).data(from).allowRgb565(false).size(screen.widthPixels, screen.heightPixels).build()
        ).image
        val sharp = sharpest(url)
        val picture = load(sharp) ?: (if (sharp != url) load(url) else null) ?: return null
        // After the picture and not beside it: by now the file is on the disk and is not downloaded twice.
        Veils.of(context, url)
        if (straight) {
            val stamp = stampOf(context, url, VEIL_WIDTH, VEIL_HEIGHT)
            return Scene(
                url, picture.asPainter(context),
                pageShade(stamp?.let { pixelsOf(overThePage(it, 1f)) }, StageWords, Tone.Body.alpha), cornerShade(stamp?.let { pixelsOf(overThePage(it, Words.High.part)) })
            )
        }
        val soft = stampOf(context, url)?.let { softened(it) }
        return Scene(url, picture.asPainter(context), veil(soft, Words.Low), veil(soft, Words.High))
    }
}

/** The scene of [url] once every part of it is loaded; the one before stays until then, so nothing ever flashes. "" is no scene. */
@Composable
internal fun rememberScene(url: String?): Scene? {
    val context = LocalContext.current
    var scene by remember { mutableStateOf<Scene?>(null) }
    val straight by Looks.straightHome(context)
    var made by remember { mutableStateOf(straight) }
    LaunchedEffect(url, straight) {
        if (url == "") scene = null
        if (url.isNullOrBlank() || url == scene?.url && made == straight) return@LaunchedEffect
        Scenes.of(context, url).await()?.let { scene = it; made = straight }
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
private suspend fun stampOf(context: Context, url: String, width: Int = STAMP_WIDTH, height: Int = STAMP_HEIGHT): Bitmap? = SingletonImageLoader.get(context).execute(
    ImageRequest.Builder(context).data(sharpest(url)).size(width, height).precision(Precision.EXACT)
        .allowHardware(false).memoryCacheKey("$url#stamp$width").build()
).image?.toBitmap()

/**
 * What the detail page lays over a picture, in each of its looks, made while the picture is still on the home: worked
 * out only once the page is open, it would come half a second after the picture and be seen coming.
 */
internal class Veil(val haze: Painter?, val shade: ImageBitmap, val blur: ImageBitmap?, val ready: Boolean = true)

internal object Veils {
    private const val KEPT = 8
    private val work = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    /** A veil is of one picture and of the strengths it was made with; without a blur when none is to be drawn. */
    private data class Key(val url: String, val shade: Strength, val blur: Strength?)

    private fun keyOf(context: Context, url: String) = Key(
        sharpest(url), Looks.shade(context).value, Looks.blur(context).value.takeIf { Looks.detail(context).value != DetailLook.SHADE }
    )

    private val kept = object : LinkedHashMap<Key, Deferred<Veil?>>(KEPT * 2, .75f, true) {
        override fun removeEldestEntry(eldest: Map.Entry<Key, Deferred<Veil?>>) = size > KEPT
    }

    @Synchronized
    fun of(context: Context, url: String): Deferred<Veil?> {
        val app = context.applicationContext
        val key = keyOf(app, url)
        return kept.getOrPut(key) { work.async { runCatching { make(app, key) }.getOrNull().also { if (it == null) forget(key) } } }
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    @Synchronized
    fun ready(context: Context, url: String?): Veil? =
        url?.let { kept[keyOf(context, it)] }?.takeIf { it.isCompleted && !it.isCancelled }?.getCompleted()

    @Synchronized
    private fun forget(key: Key) { kept.remove(key) }

    private suspend fun make(context: Context, key: Key): Veil? {
        val picture = stampOf(context, key.url, BLUR_WIDTH, BLUR_HEIGHT) ?: return null
        val stamp = Bitmap.createScaledBitmap(picture, STAMP_WIDTH, (STAMP_WIDTH * picture.height / picture.width).coerceAtLeast(1), true)
        val page = onDetailPage(picture)
        val small = Bitmap.createScaledBitmap(page, VEIL_WIDTH, VEIL_HEIGHT, true)
        return Veil(stamp.painted(), pageShade(pixelsOf(small), DetailWords, Tone.Synopsis.alpha, key.shade), key.blur?.let { outOfFocus(page, it) })
    }
}

private val Unveiled by lazy { Veil(null, pageShade(null, DetailWords, Tone.Synopsis.alpha), null, ready = false) }

/** The veil of the picture at [url]; the one before stays until it is made. Not [Veil.ready] only while there is none at all. */
@Composable
internal fun rememberVeil(url: String?): Veil {
    val context = LocalContext.current
    var veil by remember { mutableStateOf(Veils.ready(context, url) ?: Unveiled) }
    LaunchedEffect(url, Looks.detail(context).value, Looks.shade(context).value, Looks.blur(context).value) {
        val made = if (url.isNullOrBlank()) null else withTimeoutOrNull(VEIL_WAIT_MS) { Veils.of(context, url).await() }
        if (made != null) veil = made else if (!veil.ready) {
            // The picture does not wait for long, and the veil still comes when it can.
            veil = Veil(null, Unveiled.shade, null)
            if (!url.isNullOrBlank()) Veils.of(context, url).await()?.let { veil = it }
        }
    }
    return veil
}

/** Draws [veil] in the look that was chosen. [picture] is how much of the picture itself is up: its blur goes with it. */
@Composable
internal fun VeilOver(veil: Veil, picture: () -> Float, alpha: () -> Float) {
    val look by Looks.detail(LocalContext.current)
    Crossfade(veil, Modifier.fillMaxSize(), tween(if (veil.ready) 400 else 0), label = "veil") { shown ->
        Spacer(Modifier.fillMaxSize().drawWithCache {
            val page = IntSize(size.width.roundToInt(), size.height.roundToInt())
            val from = IntOffset(0, (size.height * Defocus.TOP).roundToInt())
            val foot = IntSize(page.width, page.height - from.y)
            onDrawBehind {
                if (look != DetailLook.SHADE) shown.blur?.let {
                    drawImage(it, dstOffset = from, dstSize = foot, alpha = minOf(picture(), alpha()), filterQuality = FilterQuality.Medium)
                }
                // Over a trailer there is no blur, and the buttons still have to be seen.
                val shade = if (look == DetailLook.BLUR) alpha() * (1f - picture()) else alpha()
                if (shade > 0f) drawImage(shown.shade, dstSize = page, alpha = shade, filterQuality = FilterQuality.Medium)
            }
        })
    }
}

private fun pixelsOf(page: Bitmap) = IntArray(page.width * page.height).also { page.getPixels(it, 0, page.width, 0, 0, page.width, page.height) }

/** Laid out as the detail page lays out its picture: filling it, from the upper right corner. */
private fun onDetailPage(picture: Bitmap): Bitmap {
    val page = Bitmap.createBitmap(BLUR_WIDTH, BLUR_HEIGHT, Bitmap.Config.ARGB_8888)
    val scale = maxOf(BLUR_WIDTH / picture.width.toFloat(), BLUR_HEIGHT / picture.height.toFloat())
    val at = Matrix().apply { setScale(scale, scale); postTranslate(BLUR_WIDTH - picture.width * scale, 0f) }
    android.graphics.Canvas(page).drawBitmap(picture, at, Paint(Paint.FILTER_BITMAP_FLAG))
    return page
}

/** The lower part of the page, from [Defocus.TOP] on. */
private fun outOfFocus(page: Bitmap, strength: Strength): ImageBitmap {
    val colors = Defocus.below(pixelsOf(page), page.width, page.height, strength.blur)
    return Bitmap.createBitmap(colors, page.width, colors.size / page.width, Bitmap.Config.ARGB_8888).asImageBitmap()
}

/** Where the synopsis stands, in fractions of the page. */
private class Place(val left: Float, val top: Float, val right: Float, val bottom: Float)
private val DetailWords = Place(.04f, .60f, .39f, .73f)
private val StageWords = Place(.08f, .56f, .42f, .74f)
private val CornerWords = Place(.08f, .30f, .48f, .48f)

/**
 * A straight shade: black from the whole left edge and from the foot, with no shape of its own to be seen. How dark the
 * left gets depends on the picture, so that the synopsis, white at [ink], is always read. Never less than half, though:
 * a dark picture full of small things is readable by the numbers and tiring all the same.
 */
private fun pageShade(page: IntArray?, words: Place, ink: Float, strength: Strength = Strength.MEDIUM): ImageBitmap {
    val side = FloatArray(VEIL_WIDTH) { 1f - gentle(((it + .5f) / VEIL_WIDTH - .16f) / .66f) }
    fun light(dark: Float, foot: FloatArray, x: Int, y: Int) = (1f - dark * side[x]) * (1f - foot[y])
    // Measured at the middle strength whatever the one chosen, or a darker foot would be paid for with a lighter side.
    val middle = Feet.getValue(Strength.MEDIUM)
    val least = if (page == null) LEAST_SIDE else leastFor(page, words, ink, LEAST_SIDE, MOST_SIDE) { dark, x, y -> light(dark, middle, x, y) }
    val dark = if (strength == Strength.LIGHT) least * .65f else least
    val foot = Feet.getValue(strength)
    return blackBut { x, y -> light(dark, foot, x, y) }
}

/** The same over the picture drawn back into its corner, whose left edge and foot melt into the black of the page. */
private fun cornerShade(page: IntArray?): ImageBitmap {
    val foot = FloatArray(VEIL_HEIGHT) { 1f - gentle(((it + .5f) / VEIL_HEIGHT - .30f) / (Words.High.part - .305f)) }
    fun light(push: Float, x: Int, y: Int): Float {
        val u = (x + .5f) / VEIL_WIDTH
        return gentle((u - (1f - Words.High.part) - .004f) / (.36f + .30f * push)).pow(1f + 1.2f * push) * foot[y]
    }
    val push = if (page == null) 0f else leastFor(page, CornerWords, Tone.Control.alpha, 0f, 1f, ::light)
    return blackBut { x, y -> light(push, x, y) }
}

private inline fun blackBut(light: (x: Int, y: Int) -> Float): ImageBitmap {
    val colors = IntArray(VEIL_WIDTH * VEIL_HEIGHT) { ((1f - light(it % VEIL_WIDTH, it / VEIL_WIDTH)) * 255f).roundToInt().coerceIn(0, 255) shl 24 }
    return Bitmap.createBitmap(colors, VEIL_WIDTH, VEIL_HEIGHT, Bitmap.Config.ARGB_8888).asImageBitmap()
}

/** The least shade between [least] and [most] that leaves white at [ink] a contrast of 4.6 to 1 over nearly every spot of [words]. */
private fun leastFor(page: IntArray, words: Place, ink: Float, least: Float, most: Float, light: (Float, Int, Int) -> Float): Float {
    fun read(shade: Float): Boolean {
        val contrasts = ArrayList<Float>()
        for (y in (VEIL_HEIGHT * words.top).toInt() until (VEIL_HEIGHT * words.bottom).toInt())
            for (x in (VEIL_WIDTH * words.left).toInt() until (VEIL_WIDTH * words.right).toInt() step 2) {
                val c = page[y * VEIL_WIDTH + x]
                val left = light(shade, x, y)
                var under = 0f; var letter = 0f
                for ((shift, weight) in Channels) {
                    val v = (c shr shift and 255) * left
                    under += weight * Linear[v.toInt()]
                    letter += weight * Linear[(v + (255f - v) * ink).toInt()]
                }
                contrasts += (letter + .05f) / (under + .05f)
            }
        contrasts.sort()
        return contrasts[contrasts.size / 20] >= 4.6f
    }
    if (read(least)) return least
    var low = least; var high = most
    repeat(5) { ((low + high) / 2).let { if (read(it)) high = it else low = it } }
    return high
}

private val Channels = arrayOf(16 to .2126f, 8 to .7152f, 0 to .0722f)
private val Linear = FloatArray(256) { (it / 255f).let { v -> if (v <= .04045f) v / 12.92f else ((v + .055f) / 1.055f).pow(2.4f) } }

/** How dark each line of the page is towards its foot, with the corners of the curve rounded off. */
private val Feet: Map<Strength, FloatArray> by lazy {
    mapOf(
        Strength.LIGHT to footOf(0f to 0f, .42f to 0f, .55f to .06f, .65f to .15f, .75f to .28f, .85f to .43f, 1f to .60f),
        Strength.MEDIUM to footOf(0f to 0f, .42f to 0f, .55f to .10f, .65f to .25f, .75f to .45f, .85f to .67f, 1f to .88f),
        Strength.STRONG to footOf(0f to 0f, .38f to 0f, .48f to .12f, .58f to .32f, .68f to .54f, .78f to .73f, .88f to .87f, 1f to .95f),
        Strength.MOST to footOf(0f to 0f, .36f to 0f, .46f to .20f, .56f to .47f, .66f to .70f, .76f to .85f, .86f to .93f, 1f to .97f)
    )
}

private fun footOf(vararg points: Pair<Float, Float>): FloatArray {
    var curve = FloatArray(VEIL_HEIGHT) { y ->
        val v = (y + .5f) / VEIL_HEIGHT
        val (from, to) = points.toList().zipWithNext().first { v <= it.second.first }
        from.second + (to.second - from.second) * (v - from.first) / (to.first - from.first)
    }
    repeat(3) { curve = FloatArray(VEIL_HEIGHT) { y -> (-6..6).map { d -> curve[(y + d).coerceIn(0, VEIL_HEIGHT - 1)] }.average().toFloat() } }
    return curve
}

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
private fun softened(stamp: Bitmap, soft: Int = SOFT, times: Int = 3): Bitmap {
    val w = stamp.width; val h = stamp.height
    var from = IntArray(w * h).also { stamp.getPixels(it, 0, w, 0, 0, w, h) }
    fun pass(count: Int, length: Int, at: (line: Int, i: Int) -> Int) {
        val to = IntArray(from.size)
        for (line in 0 until count) for (i in 0 until length) {
            var r = 0; var g = 0; var b = 0
            for (d in -soft..soft) {
                val c = from[at(line, (i + d).coerceIn(0, length - 1))]
                r += c shr 16 and 255; g += c shr 8 and 255; b += c and 255
            }
            val n = 2 * soft + 1
            to[at(line, i)] = (255 shl 24) or (r / n shl 16) or (g / n shl 8) or (b / n)
        }
        from = to
    }
    repeat(times) { pass(h, w) { y, x -> y * w + x }; pass(w, h) { x, y -> y * w + x } }
    return Bitmap.createBitmap(from, w, h, Bitmap.Config.ARGB_8888)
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

/** From 0 to 1 at the calmest slope there is without corners. */
private fun gentle(t: Float): Float = t.coerceIn(0f, 1f).let { it * it * (3f - 2f * it) }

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
private const val BLUR_WIDTH = 640
private const val BLUR_HEIGHT = 360
private const val FADE_WIDTH = .30f
private const val FADE_FROM = .36f
private const val FADE_TO = .68f
private const val QUIET = .21f
private const val STAMP_WIDTH = 96
private const val STAMP_HEIGHT = 54
private const val SOFT = 3
private const val LEAST_SIDE = .50f
private const val VEIL_WAIT_MS = 1_200L
private const val MOST_SIDE = .80f
