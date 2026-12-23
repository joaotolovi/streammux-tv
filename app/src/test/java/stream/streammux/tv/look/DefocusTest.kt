package stream.streammux.tv.look

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs

class DefocusTest {
    private val w = 160
    private val h = 90
    private val first = 27

    private fun below(most: Float, color: (x: Int, y: Int) -> Int) = Defocus.below(IntArray(w * h) { color(it % w, it / w) }, w, h, most)

    @Test
    fun `one flat colour stays as it is`() {
        val out = below(48f) { _, _ -> 0x3C78B4 }
        assertEquals(w * (h - first), out.size)
        assertTrue(out.all { it and 0xFFFFFF == 0x3C78B4 })
    }

    @Test
    fun `it starts from nothing and only ever grows`() {
        val out = below(18f) { x, _ -> if (x < w / 2) 0 else 0xFFFFFF }
        val cover = (0 until h - first).map { out[it * w] ushr 24 }
        assertTrue(cover.first() < 8)
        assertEquals(255, cover.last())
        assertTrue(cover.zipWithNext().all { (a, b) -> b >= a })
        // How many steps an edge takes from black to white, line by line.
        val spread = (0 until h - first).map { y -> (0 until w).count { x -> abs((out[y * w + x] and 255) - 128) < 120 } }
        assertTrue(spread.zipWithNext().all { (a, b) -> b >= a - 1 })
        assertTrue(spread.last() > spread[spread.size / 2])
    }
}
