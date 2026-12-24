package com.nuvio.tv.core.player

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class LetterboxDetectorTest {

    private val width = 64
    private val height = 120
    private val black = 0xFF101010.toInt()
    private val bright = 0xFF8090A0.toInt()

    @Test
    fun `full frame content has no bars`() {
        val bar = LetterboxDetector.detectBar(frame { _, _ -> bright }, width, height)

        assertEquals(0f, bar)
        assertEquals(1f, LetterboxDetector.zoomFor(bar!!))
    }

    @Test
    fun `scope trailer in 16x9 frame detects baked bars`() {
        val pixels = frame { _, y -> if (y < 15 || y >= height - 15) black else bright }

        val bar = LetterboxDetector.detectBar(pixels, width, height)!!

        assertEquals(15f / height + 0.01f, bar, 0.0001f)
        assertEquals(1f / (1f - 2f * bar), LetterboxDetector.zoomFor(bar), 0.0001f)
    }

    @Test
    fun `the bars of a video are the smallest seen in its pictures`() {
        assertEquals(0.128f, LetterboxDetector.barOfAll(listOf(0.128f, 0.19f, 0.128f)))
        assertEquals(0f, LetterboxDetector.barOfAll(listOf(0.122f, 0f, 0f)))
        assertEquals(0.128f, LetterboxDetector.barOfAll(listOf(null, 0.128f, 0.128f)))
        assertNull(LetterboxDetector.barOfAll(listOf(null, null, 0.128f)))
    }

    @Test
    fun `compression noise inside bars is ignored`() {
        val pixels = frame { x, y ->
            val inBar = y < 15 || y >= height - 15
            if (inBar && x != 7) black else bright
        }

        assertEquals(15f / height + 0.01f, LetterboxDetector.detectBar(pixels, width, height)!!, 0.0001f)
    }

    @Test
    fun `dark top of scene without matching bottom bar keeps full frame`() {
        val pixels = frame { _, y -> if (y < 30) black else bright }

        assertEquals(0f, LetterboxDetector.detectBar(pixels, width, height))
    }

    @Test
    fun `black frame is not a valid sample`() {
        assertNull(LetterboxDetector.detectBar(frame { _, _ -> black }, width, height))
    }

    @Test
    fun `logo on black is not a valid sample`() {
        val pixels = frame { _, y -> if (y in 50 until 70) bright else black }

        assertNull(LetterboxDetector.detectBar(pixels, width, height))
    }

    @Test
    fun `full frame intro followed by letterbox zooms in once bars are stable`() {
        val tracker = LetterboxTracker()
        val zooms = (List(6) { 0f } + List(4) { 0.135f }).map(tracker::onSample)

        assertEquals(List(9) { null }, zooms.dropLast(1))
        assertEquals(LetterboxDetector.zoomFor(0.135f), zooms.last()!!, 0.0001f)
    }

    @Test
    fun `stable full frame never zooms`() {
        val tracker = LetterboxTracker()

        val zooms = List(10) { tracker.onSample(0f) }

        assertEquals(List(10) { null }, zooms)
    }

    @Test
    fun `changing dark scene edges never zoom`() {
        val tracker = LetterboxTracker()

        val zooms = listOf(0.06f, 0.12f, 0.04f, 0.15f, 0.08f, 0.18f, 0.05f).map(tracker::onSample)

        assertEquals(List(7) { null }, zooms)
    }

    @Test
    fun `sampling stops after the first part of the trailer`() {
        val end = if (com.nuvio.tv.BuildConfig.STREAMMUX) 72_000L else 24_000L
        assertEquals(false, LetterboxDetector.isSampleWindowOver(positionMs = end - 1_000, durationMs = 120_000))
        assertEquals(true, LetterboxDetector.isSampleWindowOver(positionMs = end, durationMs = 120_000))
        assertEquals(false, LetterboxDetector.isSampleWindowOver(positionMs = 60_000, durationMs = -1))
    }

    @Test
    fun `subtitles on the lower bar are noticed, and a full picture is not taken for them`() {
        val bar = 15f / height + 0.01f
        fun words(color: (Int, Int) -> Int) = LetterboxDetector.hasWordsOnBar(frame(color), width, height, bar)
        val scope = { y: Int -> if (y < 15 || y >= height - 15) black else bright }
        assertEquals(false, words { _, y -> scope(y) })
        assertEquals(true, words { x, y -> if (y in 110..113 && x in 20..44 && x % 2 == 0) bright else scope(y) })
        assertEquals(false, words { _, _ -> bright })
        assertEquals(bar, LetterboxDetector.barFor(LetterboxDetector.zoomFor(bar)), 0.0001f)
        assertEquals(0f, LetterboxDetector.barFor(1f))
    }

    private fun frame(color: (x: Int, y: Int) -> Int): IntArray =
        IntArray(width * height) { index -> color(index % width, index / width) }
}
