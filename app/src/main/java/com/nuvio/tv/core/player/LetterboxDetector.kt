package com.nuvio.tv.core.player

import android.graphics.Bitmap
import android.os.Handler
import android.os.Looper
import android.view.PixelCopy
import android.view.SurfaceView
import android.view.TextureView
import kotlin.coroutines.resume
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlin.math.abs

object LetterboxDetector {

    const val SAMPLE_INTERVAL_MS = 400L

    /** Each look holds up the drawing of the screen for a moment, so it is taken seldom once the bars are known. */
    const val WORDS_INTERVAL_MS = 2_000L
    // Trailers full of logos and dark scenes need longer than Nuvio gives them.
    private val SAMPLE_WINDOW_FRACTION = if (com.nuvio.tv.BuildConfig.STREAMMUX) 0.6f else 0.2f

    const val SAMPLE_WIDTH = 64
    const val SAMPLE_HEIGHT = 120

    private const val DARK_LUMA = 40
    private const val BRIGHT_PIXEL_TOLERANCE = 0.03f
    private const val MIN_BAR_FRACTION = 0.03f
    private const val MAX_BAR_FRACTION = 0.2f
    private const val EDGE_PADDING = 0.01f

    fun detectBar(pixels: IntArray, width: Int, height: Int, padding: Float = EDGE_PADDING): Float? {
        if (width <= 0 || height <= 0 || pixels.size < width * height) return null
        val top = (0 until height).firstOrNull { !isDarkRow(pixels, width, it) } ?: return null
        val bottom = (height - 1 downTo 0).first { !isDarkRow(pixels, width, it) }
        val bar = minOf(top, height - 1 - bottom).toFloat() / height
        return when {
            bar > MAX_BAR_FRACTION -> null
            bar < MIN_BAR_FRACTION -> 0f
            else -> bar + padding
        }
    }

    /** The bar of a video, from pictures of several of its moments; null when too few tell. A dark scene only makes it look larger. */
    fun barOfAll(bars: List<Float?>): Float? = bars.filterNotNull().takeIf { it.size >= 2 }?.min()

    fun isSampleWindowOver(positionMs: Long, durationMs: Long): Boolean =
        durationMs > 0 && positionMs >= durationMs * SAMPLE_WINDOW_FRACTION

    /** Subtitles written on the lower bar, while the upper one stays black: cutting the bars would cut them. */
    fun hasWordsOnBar(pixels: IntArray, width: Int, height: Int, bar: Float): Boolean {
        val rows = ((bar - EDGE_PADDING * 2) * height).toInt()
        if (rows <= 0 || pixels.size < width * height) return false
        return (0 until rows).all { isDarkRow(pixels, width, it) } && (height - rows until height).any { !isDarkRow(pixels, width, it) }
    }

    fun barFor(zoom: Float): Float = if (zoom <= 1f) 0f else (1f - 1f / zoom) / 2f

    fun zoomFor(bar: Float): Float = if (bar <= 0f) 1f else 1f / (1f - 2f * bar)

    private fun isDarkRow(pixels: IntArray, width: Int, row: Int): Boolean {
        val offset = row * width
        val allowedBright = (width * BRIGHT_PIXEL_TOLERANCE).toInt()
        var bright = 0
        for (x in 0 until width) {
            if (luma(pixels[offset + x]) > DARK_LUMA && ++bright > allowedBright) return false
        }
        return true
    }

    private fun luma(color: Int): Int {
        val r = (color shr 16) and 0xFF
        val g = (color shr 8) and 0xFF
        val b = color and 0xFF
        return (r * 299 + g * 587 + b * 114) / 1000
    }
}

class LetterboxSampler {

    private val bitmap = Bitmap.createBitmap(
        LetterboxDetector.SAMPLE_WIDTH,
        LetterboxDetector.SAMPLE_HEIGHT,
        Bitmap.Config.ARGB_8888
    )
    private val pixels = IntArray(LetterboxDetector.SAMPLE_WIDTH * LetterboxDetector.SAMPLE_HEIGHT)

    fun sample(textureView: TextureView): Float? {
        if (!textureView.isAvailable) return null
        textureView.getBitmap(bitmap)
        bitmap.getPixels(pixels, 0, bitmap.width, 0, 0, bitmap.width, bitmap.height)
        return LetterboxDetector.detectBar(pixels, bitmap.width, bitmap.height)
    }

    /** Whether the last picture sampled has words on its lower bar. */
    fun hasWordsOnBar(bar: Float): Boolean = LetterboxDetector.hasWordsOnBar(pixels, bitmap.width, bitmap.height, bar)

    /** The same from a video with a layer of its own, which has to be asked for its picture. */
    suspend fun sample(surfaceView: SurfaceView): Float? {
        if (!surfaceView.holder.surface.isValid) return null
        val copied = suspendCancellableCoroutine { waiting ->
            try {
                PixelCopy.request(surfaceView, bitmap, { result -> waiting.resume(result == PixelCopy.SUCCESS) }, Handler(Looper.getMainLooper()))
            } catch (e: IllegalArgumentException) {
                waiting.resume(false)
            }
        }
        if (!copied) return null
        bitmap.getPixels(pixels, 0, bitmap.width, 0, 0, bitmap.width, bitmap.height)
        return LetterboxDetector.detectBar(pixels, bitmap.width, bitmap.height)
    }

    fun release() {
        bitmap.recycle()
    }
}

class LetterboxTracker {

    private var streakBar: Float? = null
    private var streak = 0

    fun onSample(bar: Float): Float? {
        val current = streakBar
        val stableBar = if (current != null && abs(bar - current) <= STABLE_TOLERANCE) {
            streak++
            minOf(current, bar)
        } else {
            streak = 1
            bar
        }
        streakBar = stableBar
        if (streak < STABLE_SAMPLES || stableBar <= 0f) return null
        return LetterboxDetector.zoomFor(stableBar)
    }

    private companion object {
        const val STABLE_SAMPLES = 4
        const val STABLE_TOLERANCE = 0.015f
    }
}
