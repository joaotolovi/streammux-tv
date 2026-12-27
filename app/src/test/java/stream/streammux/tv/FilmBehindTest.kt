package stream.streammux.tv

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class FilmBehindTest {
    @Test
    fun `only the player of the film itself is held, and once`() {
        val gate = FilmGate(30_000L)
        FilmGate.leave("https://a/film", gate)
        assertSame(gate, FilmGate.take("https://a/film"))
        assertNull(FilmGate.take("https://a/film"))
        FilmGate.leave("https://a/film", gate)
        assertNull(FilmGate.take("https://a/other"))
        assertNull(FilmGate.take("https://a/film"))
    }

    @Test
    fun `a film that waited for Play starts at its scene until it is watched`() {
        val gate = FilmGate(30_000L)
        assertEquals(30_000L, gate.start())
        assertEquals(30_000L, gate.start())
        gate.watched = true
        assertNull(gate.start())
    }

    @Test
    fun `a film opened by Play is watched, and starts at its scene once`() {
        val gate = FilmGate(30_000L, play = true)
        assertTrue(gate.watched)
        assertTrue(gate.held)
        assertEquals(30_000L, gate.start())
        assertNull(gate.start())
        assertNull(FilmGate(null, play = true).start())
    }
}
